package com.xern.xrnfit.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackoffTest {
    // A watch left at home: tries every 64 s all day cost battery and Bluetooth airtime.
    @Test fun the_wait_doubles_to_about_fifteen_minutes_and_stays_there() {
        val b = Backoff()
        val waits = (1..14).map { b.take() }
        assertEquals(2_000L, waits.first())
        assertTrue(waits.zipWithNext().all { (a, c) -> c == minOf(a * 2, waits.last()) })
        assertEquals(15 * 60_000L, waits.last())
        assertEquals(15 * 60_000L, b.take())
    }

    // A watch that takes the connection and drops it at once (at the edge of its range, or busy with
    // another phone) was tried again 2 s later, every time, all day: each try a handshake and a sync.
    @Test fun a_link_that_dropped_at_once_waits_longer_each_time() {
        val b = Backoff()
        val waits = (1..6).map {
            b.linkEnded(upMs = 3_000)
            b.take()
        }
        assertEquals(listOf(2_000L, 4_000L, 8_000L, 16_000L, 32_000L, 64_000L), waits)
    }

    @Test fun a_link_that_held_a_minute_or_more_starts_again_from_two_seconds() {
        val b = Backoff()
        repeat(8) { b.take() }
        b.linkEnded(upMs = 60_000)
        assertEquals(2_000L, b.take())
        repeat(8) { b.take() }
        b.linkEnded(upMs = 59_000)
        assertEquals(15 * 60_000L, b.take())
    }

    @Test fun a_reset_starts_again_from_two_seconds() {
        val b = Backoff()
        repeat(10) { b.take() }
        b.reset()
        assertEquals(2_000L, b.take())
        assertEquals(4_000L, b.take())
    }
}
