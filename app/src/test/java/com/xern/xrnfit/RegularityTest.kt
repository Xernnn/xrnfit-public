package com.xern.xrnfit

import com.xern.xrnfit.data.Regularity
import com.xern.xrnfit.data.SleepSession
import com.xern.xrnfit.data.clockSpread
import com.xern.xrnfit.data.regularity
import com.xern.xrnfit.ui.clockTimes
import com.xern.xrnfit.ui.spreadText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** The Sleep page's regularity: how far bedtimes and wake times stray over 7 and 30 nights. */
class RegularityTest {
    private fun at(h: Int, m: Int) = h * 60 + m

    @Test fun the_same_time_every_night_has_no_spread() {
        assertEquals(0, clockSpread(List(7) { at(23, 10) }))
    }

    @Test fun the_spread_is_the_standard_deviation_round_the_usual_time() {
        // 40 minutes either side of 23:00, half the nights each way: ± 40.
        assertEquals(40, clockSpread(listOf(at(22, 20), at(23, 40), at(22, 20), at(23, 40))))
        // 0, ±30, ±60 about 06:30: sqrt((0 + 2·900 + 2·3600) / 5) = 42.4.
        assertEquals(42, clockSpread(listOf(at(6, 30), at(6, 0), at(7, 0), at(5, 30), at(7, 30))))
    }

    @Test fun bedtimes_either_side_of_midnight_are_close_not_a_day_apart() {
        // 23:30 and 00:30 are 30 minutes either side of midnight, not 23 hours apart.
        assertEquals(30, clockSpread(listOf(at(23, 30), at(0, 30), at(23, 30), at(0, 30))))
        // Wake times either side of noon don't split there either.
        assertEquals(20, clockSpread(listOf(at(11, 40), at(12, 20), at(11, 40), at(12, 20))))
    }

    @Test fun too_few_nights_have_no_figure() {
        assertNull(clockSpread(listOf(at(23, 0), at(23, 30))))
        assertNull(clockSpread(emptyList()))
    }

    @Test fun seven_and_thirty_nights_are_the_last_ones() {
        // Twenty-three wild bedtimes, then a steady week; up at 07:00 throughout.
        val wild = List(23) { i -> (if (i % 2 == 0) at(21, 0) else at(2, 0)) to at(7, 0) }
        val steady = List(7) { at(23, 0) to at(7, 0) }
        val r = regularity(wild + steady)
        assertEquals(listOf(7, 30), r.map { it.nights })
        assertEquals(Regularity(7, 0, 0), r[0])
        assertEquals(true, r[1].bedtime!! > 60)
        assertEquals(0, r[1].wake)
        // More than 30 nights: still the last 30.
        assertEquals(30, regularity(List(40) { at(23, 0) to at(7, 0) })[1].nights)
    }

    @Test fun under_eight_nights_show_one_column_of_however_many_there_are() {
        assertEquals(listOf(5), regularity(List(5) { at(23, 0) to at(7, 0) }).map { it.nights })
        assertEquals(listOf(Regularity(2, null, null)), regularity(List(2) { at(23, 0) to at(7, 0) }))
    }

    @Test fun nights_give_their_bedtime_and_wake_time_on_the_phones_clock() {
        val zone = ZoneId.systemDefault()
        val day = LocalDate.of(2026, 11, 15)
        fun iso(d: LocalDate, h: Int, m: Int) = d.atTime(h, m).atZone(zone).toOffsetDateTime().toString()
        val night = SleepSession(day.toString(), iso(day.minusDays(1), 23, 40), iso(day, 6, 55), 420.0)
        assertEquals(listOf(at(23, 40) to at(6, 55)), clockTimes(listOf(night, night.copy(start = "not a time"))))
    }

    @Test fun spreads_read_as_plus_or_minus_minutes() {
        assertEquals("± 40m", spreadText(40))
        assertEquals("± 1h 5m", spreadText(65))
        assertEquals(com.xern.xrnfit.data.DASH, spreadText(null))
    }
}
