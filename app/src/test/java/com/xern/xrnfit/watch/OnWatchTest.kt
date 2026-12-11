package com.xern.xrnfit.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Which phone notifications are on the watch, by the number the watch knows each by. */
class OnWatchTest {
    private val ids = AtomicInteger(1000)
    private val onWatch = OnWatch<String>({ ids.incrementAndGet() })

    @Test fun an_update_of_a_notification_keeps_its_number() {
        val first = onWatch.sent("0|org.example.chat|7|null|10123", "open chat")
        val again = onWatch.sent("0|org.example.chat|7|null|10123", "open chat, newer")
        assertEquals(first, again)
        assertEquals("open chat, newer", onWatch.opener(first))
    }

    @Test fun dismissed_on_the_watch_it_is_cancelled_on_the_phone_once() {
        val id = onWatch.sent("k1", "open")
        assertEquals("k1", onWatch.dismissedOnWatch(id))
        // Cancelling it on the phone comes back as a removal, which mustn't go to the watch again.
        assertNull(onWatch.removedOnPhone("k1"))
        assertNull(onWatch.dismissedOnWatch(id))
    }

    @Test fun removed_on_the_phone_it_is_taken_off_the_watch_once() {
        val id = onWatch.sent("k1", "open")
        assertEquals(id, onWatch.removedOnPhone("k1"))
        assertNull(onWatch.removedOnPhone("k1"))
        assertNull(onWatch.opener(id))
        assertNull(onWatch.dismissedOnWatch(id))
    }

    @Test fun the_oldest_are_forgotten_but_a_key_still_reaches_the_watch_when_removed() {
        val small = OnWatch<String>({ ids.incrementAndGet() }, max = 2)
        val first = small.sent("a", "open a")
        small.sent("b", "open b")
        small.sent("c", "open c")
        assertNull(small.opener(first))
        assertEquals(first, small.removedOnPhone("a"))
    }

    // The listener posts and removes on the main thread while the watch's link dismisses on its own.
    // Every note must be taken back exactly once: dismissed on the watch, or else still known when the
    // phone removes it. (A race this rare doesn't show in a run: with the old unguarded map this
    // passed too. It holds the rule for whatever guards the maps next.)
    @Test fun posted_and_dismissed_from_two_threads_each_note_is_taken_back_once() {
        val n = 20_000
        val pool = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        val dismissed = AtomicInteger()
        val posting = pool.submit {
            start.await()
            for (i in 0 until n) onWatch.sent("k$i", "open $i")
        }
        val watch = pool.submit {
            start.await()
            var id = 1001
            while (id < 1001 + n) {
                when {
                    onWatch.dismissedOnWatch(id) != null -> dismissed.incrementAndGet().also { id += 2 }
                    id <= ids.get() -> id += 2 // given out and already forgotten (the oldest go after 128)
                }
            }
        }
        start.countDown()
        posting.get(30, TimeUnit.SECONDS)
        watch.get(30, TimeUnit.SECONDS)
        pool.shutdown()
        val removedOnPhone = (0 until n).count { onWatch.removedOnPhone("k$it") != null }
        assertEquals(n, dismissed.get() + removedOnPhone)
    }
}
