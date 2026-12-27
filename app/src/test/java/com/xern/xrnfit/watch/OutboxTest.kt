package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.proto.WatchNotification
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** Notifications and calls on their way to the watch, and those that wait for it (made-up messages). */
class OutboxTest {
    private val minute = 60_000L
    private var now = 0L
    private val box = Outbox(clock = { now })

    private fun note(id: Int, title: String = "Message $id") =
        ToWatch.Notify(WatchNotification(id, "org.example.chat", "Chat", title, "Hi", "20260101T090000", key = "k$id"))

    private val call = ToWatch.Notify(WatchNotification(0, "phone", "phone", "Sam", "0400 000 000", "20260101T090000", isCall = true))
    private val callOver = ToWatch.Dismiss(0, "phone", null)

    /** What a link gets while it lasts, [during] it, taken as the service takes it. */
    private fun link(during: () -> Unit = {}): List<ToWatch> = runBlocking {
        val got = CopyOnWriteArrayList<ToWatch>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) { box.forLink.collect { got += it } }
        during()
        delay(50)
        box.close()
        job.cancel()
        got
    }

    // Notifications went only while the link was up and the bus kept nothing: a message that came
    // while the watch was a room away, or while it connected, never reached it.
    @Test fun a_message_that_came_while_the_watch_was_away_goes_when_it_connects() {
        box.post(note(1))
        now += minute
        assertEquals(listOf(note(1)), link())
        assertEquals(emptyList<ToWatch>(), link())
    }

    @Test fun the_last_ten_under_five_minutes_old_wait() {
        (1..12).forEach {
            box.post(note(it))
            now += 1_000
        }
        now = 4 * minute
        assertEquals((3..12).map { note(it) }, link())
        box.post(note(13))
        now += 5 * minute
        assertEquals(emptyList<ToWatch>(), link())
    }

    @Test fun one_removed_on_the_phone_meanwhile_does_not_go() {
        box.post(note(1))
        box.post(note(2))
        box.post(ToWatch.Dismiss(1, "org.example.chat", "k1"))
        assertEquals(listOf(note(2)), link())
    }

    @Test fun an_update_waits_in_place_of_the_one_before() {
        box.post(note(1, "Typing"))
        box.post(note(2))
        box.post(note(1, "Sent"))
        assertEquals(listOf(note(2), note(1, "Sent")), link())
    }

    // Sent while the link was dying, a notification the watch never acknowledged was lost with it.
    @Test fun what_the_watch_never_acknowledged_goes_with_the_next_link() {
        var acked = 0L
        val notes = SentNotes { place -> place <= acked }
        notes.sent(note(1), 1)
        acked = 1
        notes.sent(note(2), 3)
        notes.sent(note(3), 4)
        acked = 3
        notes.undelivered().forEach(box::putBack)
        assertEquals(listOf(note(3)), link())
        assertEquals(emptyList<ToWatch.Notify>(), notes.undelivered())
    }

    @Test fun one_taken_back_on_the_phone_before_the_link_ended_does_not_go_again() {
        val notes = SentNotes { false }
        notes.sent(note(1), 1)
        notes.sent(note(2), 2)
        notes.dismissed(1)
        assertEquals(listOf(note(2)), notes.undelivered())
    }

    @Test fun a_call_still_ringing_goes_first_and_one_answered_meanwhile_not_at_all() {
        box.post(note(5))
        box.post(call)
        assertEquals(listOf(call, note(5)), link())
        box.post(call)
        box.post(callOver)
        assertEquals(emptyList<ToWatch>(), link())
    }

    @Test fun with_a_link_everything_goes_as_it_comes_and_after_it_notifications_wait_again() {
        val goal = ToWatch.Goal(4_000.0)
        assertEquals(listOf(note(1), goal, callOver), link { box.post(note(1)); box.post(goal); box.post(callOver) })
        box.post(note(2))
        // The goal and the weather are worked out again on connecting: nothing of them waits.
        box.post(goal)
        assertEquals(listOf(note(2)), link())
    }

    @Test fun one_sent_as_the_link_ended_goes_again_on_the_next() {
        assertEquals(listOf(note(3)), link { box.post(note(3)) })
        box.putBack(note(3))
        assertEquals(listOf(note(3)), link())
    }
}
