package com.xern.xrnfit.watch

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The waits between tries at the watch, which must end on time with the phone asleep. */
class RetryWaitTest {
    private val minute = 60_000L

    private class Alarm : RetryWait.Alarm {
        val set = mutableListOf<Long>()
        var cancelled = 0
        override fun set(inMs: Long) {
            set += inMs
        }
        override fun cancel() {
            cancelled++
        }
    }

    private class Awake : RetryWait.Awake {
        var held: Long? = null
        override fun hold(ms: Long) {
            held = ms
        }
        override fun release() {
            held = null
        }
    }

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val alarm = Alarm()
    private val awake = Awake()
    private val waits = RetryWait(wake, alarm, awake)

    // The waits ran on a coroutine's timer, which stops while the phone is in deep sleep, and the
    // link's end took down the only alarm: with the watch away and the screen off, a 15-minute wait
    // lasted until something else woke the phone.
    @Test fun a_long_wait_ends_when_its_alarm_rings_though_its_timer_has_not_run_out() = runBlocking {
        val waiting = launch { waits.wait(15 * minute) }
        delay(50)
        assertEquals(listOf(15 * minute), alarm.set)
        // Android rings it on the clock that counts the sleep.
        waits.rang()
        withTimeout(2_000) { waiting.join() }
        assertEquals(1, alarm.cancelled)
    }

    // The alarm keeps the phone awake only while its broadcast runs: the try would stop half way.
    @Test fun the_phone_stays_awake_from_the_alarm_until_the_try_is_set_up() = runBlocking {
        val waiting = launch { waits.wait(30 * minute) }
        delay(50)
        waits.rang()
        withTimeout(2_000) { waiting.join() }
        assertEquals(60_000L, awake.held)
        waits.settled()
        assertNull(awake.held)
    }

    @Test fun a_try_that_failed_lets_the_phone_sleep_as_the_next_wait_begins() = runBlocking {
        waits.rang()
        wake.tryReceive()
        assertEquals(60_000L, awake.held)
        val waiting = launch { waits.wait(2 * minute) }
        delay(50)
        assertNull(awake.held)
        waiting.cancel()
    }

    @Test fun a_wait_ended_by_bluetooth_or_an_unlock_takes_its_alarm_back() = runBlocking {
        val waiting = launch { waits.wait(15 * minute) }
        delay(50)
        wake.trySend(Unit)
        withTimeout(2_000) { waiting.join() }
        assertEquals(1, alarm.cancelled)
        assertNull(awake.held)
    }

    @Test fun the_backoffs_first_waits_set_no_alarm() = runBlocking {
        withTimeout(5_000) { waits.wait(200) }
        val waiting = launch { waits.wait(minute) }
        delay(50)
        wake.trySend(Unit)
        withTimeout(2_000) { waiting.join() }
        assertTrue(alarm.set.isEmpty())
        assertEquals(64_000L, Backoff().apply { repeat(5) { take() } }.take())
        val longer = launch { waits.wait(64_000L) }
        delay(50)
        assertEquals(listOf(64_000L), alarm.set)
        longer.cancel()
    }

    @Test fun with_bluetooth_off_it_waits_for_bluetooth_alone() = runBlocking {
        val waiting = launch { waits.wait(null) }
        delay(50)
        assertTrue(waiting.isActive)
        wake.trySend(Unit)
        withTimeout(2_000) { waiting.join() }
        assertTrue(alarm.set.isEmpty())
    }
}
