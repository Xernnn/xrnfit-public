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

    @Test fun a_reset_starts_again_from_two_seconds() {
        val b = Backoff()
        repeat(10) { b.take() }
        b.reset()
        assertEquals(2_000L, b.take())
        assertEquals(4_000L, b.take())
    }
}
