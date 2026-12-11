package com.xern.xrnfit

import com.xern.xrnfit.data.SleepSession
import com.xern.xrnfit.data.StepMinute
import com.xern.xrnfit.data.clockShare
import com.xern.xrnfit.data.halfHours
import com.xern.xrnfit.data.hourlyRanges
import com.xern.xrnfit.data.sleepShares
import com.xern.xrnfit.data.slotRanges
import com.xern.xrnfit.data.slotSpreads
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * A day's charts by the half hour and the hour, on the two days a year Sydney's clocks change: the
 * first Sunday in October has 23 hours, the first Sunday in April 25. Every slot was counted from
 * midnight in elapsed time, so after the change each reading sat an hour from its own time, and in
 * April the day's last hour fell off the chart.
 */
class DaylightSavingTest {
    private val zone = ZoneId.of("Australia/Sydney")
    private val autumn = LocalDate.of(2027, 4, 4) // 03:00 goes back to 02:00
    private val spring = LocalDate.of(2026, 10, 4) // 02:00 goes forward to 03:00
    private fun at(day: LocalDate, hh: Int, mm: Int) = day.atTime(hh, mm).atZone(zone).toInstant().toEpochMilli()

    @Test fun a_reading_after_the_clocks_go_back_sits_under_its_own_half_hour() {
        val slots = slotSpreads(listOf(at(autumn, 10, 5) to 96.0, at(autumn, 23, 45) to 97.0), autumn, zone)
        assertNotNull(slots[20]) // 10:00–10:30
        assertNull(slots[22])
        assertNotNull(slots[47]) // 23:30–24:00, an hour past 24 h of elapsed time
    }

    @Test fun a_reading_after_the_clocks_go_forward_sits_under_its_own_half_hour() {
        val ranges = slotRanges(listOf(at(spring, 10, 5) to 72.0, at(spring, 23, 50) to 64.0), spring, zone)
        assertEquals(72.0 to 72.0, ranges[20])
        assertNull(ranges[18])
        assertEquals(64.0 to 64.0, ranges[47])
    }

    @Test fun steps_go_in_their_own_half_hour_and_the_last_hour_still_counts() {
        val halves = halfHours(listOf(StepMinute(at(autumn, 8, 10), 40), StepMinute(at(autumn, 23, 40), 25)), autumn, zone)
        assertEquals(40L, halves[16])
        assertEquals(25L, halves[47])
        assertEquals(65L, halves.sum())
        assertEquals(30L, halfHours(listOf(StepMinute(at(spring, 8, 10), 30)), spring, zone)[16])
    }

    @Test fun heart_rate_goes_in_its_own_hour() {
        val hours = hourlyRanges(listOf(at(spring, 10, 30) to 88.0, at(autumn, 10, 30) to 61.0), spring, zone)
        assertEquals(88.0 to 88.0, hours[10])
        assertNull(hours[9])
        assertEquals(61.0 to 61.0, hourlyRanges(listOf(at(autumn, 10, 30) to 61.0), autumn, zone)[10])
    }

    @Test fun a_nap_is_shaded_where_the_clock_says_it_was() {
        fun iso(hh: Int, mm: Int) = autumn.atTime(hh, mm).atZone(zone).toOffsetDateTime().toString()
        val shares = sleepShares(listOf(SleepSession(autumn.toString(), iso(13, 0), iso(14, 0), 60.0)), autumn, zone)
        assertEquals(13 / 24f, shares.single().start, 1e-4f)
        assertEquals(14 / 24f, shares.single().endInclusive, 1e-4f)
    }

    @Test fun the_now_line_is_at_the_clocks_time() {
        assertEquals(18 / 24f, clockShare(at(autumn, 18, 0), autumn, zone), 1e-4f)
        assertEquals(18 / 24f, clockShare(at(spring, 18, 0), spring, zone), 1e-4f)
        assertEquals(0f, clockShare(at(autumn.minusDays(1), 23, 0), autumn, zone), 0f)
        assertEquals(1f, clockShare(at(autumn.plusDays(1), 0, 30), autumn, zone), 0f)
    }
}
