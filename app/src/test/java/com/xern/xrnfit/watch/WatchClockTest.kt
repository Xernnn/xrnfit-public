package com.xern.xrnfit.watch

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** Daylight saving ends in Sydney at 03:00 on 4 Apr 2027, and the phone says nothing about it. */
class WatchClockTest {
    private val sydney = ZoneId.of("Australia/Sydney")
    private val setAt = LocalDateTime.parse("2027-04-04T01:30").atZone(sydney)

    @Test fun the_clock_set_before_the_change_is_set_again_after_it() {
        assertFalse(clockStale(setAt.offset, LocalDateTime.parse("2027-04-04T02:45").atZone(sydney)))
        assertTrue(clockStale(setAt.offset, LocalDateTime.parse("2027-04-04T03:30").atZone(sydney)))
    }

    @Test fun a_clock_never_set_is_left_to_the_connection() {
        assertFalse(clockStale(null, setAt))
    }
}
