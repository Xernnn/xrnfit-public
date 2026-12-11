package com.xern.xrnfit

import com.xern.xrnfit.data.nearestIndex
import com.xern.xrnfit.data.periodBackOf
import com.xern.xrnfit.data.periodOf
import com.xern.xrnfit.data.slotOf
import com.xern.xrnfit.data.twelveMonthsBackOf
import com.xern.xrnfit.data.twelveMonthsOf
import com.xern.xrnfit.data.windowBackOf
import com.xern.xrnfit.data.windowOf
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A date picked on a chart's title: the period that holds it, and the slot it is in there. */
class JumpTest {
    private fun d(s: String) = LocalDate.parse(s)
    private val wednesday = d("2026-12-09")

    private fun holds(range: Pair<LocalDate, LocalDate>, day: LocalDate) = !day.isBefore(range.first) && !day.isAfter(range.second)

    @Test fun a_picked_date_lands_in_the_week_month_or_year_that_holds_it() {
        for (tab in listOf("week", "month", "year")) {
            for (day in listOf("2026-12-09", "2026-12-07", "2026-12-06", "2026-11-30", "2026-02-28", "2025-12-31", "2024-02-29", "2019-12-14")) {
                val back = periodBackOf(tab, wednesday, d(day))
                assertTrue("$tab $day", holds(periodOf(tab, wednesday, back), d(day)))
            }
        }
        assertEquals(0, periodBackOf("week", wednesday, d("2026-12-07"))) // this week's Monday
        assertEquals(1, periodBackOf("week", wednesday, d("2026-12-06"))) // last week's Sunday
        assertEquals(1, periodBackOf("month", wednesday, d("2026-11-01")))
        assertEquals(12, periodBackOf("month", wednesday, d("2025-12-31")))
        assertEquals(7, periodBackOf("year", wednesday, d("2019-12-14")))
    }

    @Test fun a_date_after_today_stays_on_today() {
        assertEquals(0, periodBackOf("week", wednesday, d("2026-12-20")))
        assertEquals(0, windowBackOf("month", wednesday, d("2027-01-02")))
        assertEquals(0, twelveMonthsBackOf(wednesday, d("2027-03-01")))
    }

    @Test fun a_picked_date_lands_in_the_window_that_holds_it() {
        for (tab in listOf("week", "month", "quarter", "year")) {
            for (day in listOf("2026-12-09", "2026-12-03", "2026-12-02", "2026-11-10", "2026-09-10", "2025-12-09", "2021-06-01")) {
                assertTrue("$tab $day", holds(windowOf(tab, wednesday, windowBackOf(tab, wednesday, d(day))), d(day)))
            }
        }
        assertEquals(0, windowBackOf("week", wednesday, d("2026-12-03"))) // the 7 days to today
        assertEquals(1, windowBackOf("week", wednesday, d("2026-12-02")))
        for (day in listOf("2026-12-09", "2025-12-31", "2025-12-01", "2025-11-30", "2019-12-14")) {
            assertTrue(day, holds(twelveMonthsOf(wednesday, twelveMonthsBackOf(wednesday, d(day))), d(day)))
        }
    }

    @Test fun the_picked_day_or_month_is_the_slot_it_sits_in() {
        val (from, to) = periodOf("week", wednesday, 0)
        assertEquals(0, slotOf(from, to, d("2026-12-07")))
        assertEquals(2, slotOf(from, to, wednesday))
        assertEquals(6, slotOf(from, to, d("2026-12-13")))
        assertNull(slotOf(from, to, d("2026-12-06")))
        assertNull(slotOf(from, to, d("2026-12-14")))
        val (y0, y1) = periodOf("year", wednesday, 1)
        assertEquals(1, slotOf(y0, y1, d("2025-02-28"), monthly = true))
        assertEquals(11, slotOf(y0, y1, d("2025-12-31"), monthly = true))
        val (t0, t1) = twelveMonthsOf(wednesday, 0) // Jan 2026 – Dec 2026
        assertEquals(10, slotOf(t0, t1, d("2026-11-15"), monthly = true))
    }

    @Test fun a_weighing_is_picked_by_its_date_or_the_nearest_one() {
        val days = listOf(d("2026-11-02"), d("2026-11-05"), d("2026-11-09"), d("2026-11-10"))
        assertEquals(1, nearestIndex(days, d("2026-11-05")))
        assertEquals(1, nearestIndex(days, d("2026-11-06")))
        // Two days from the 5th and two from the 9th: the earlier.
        assertEquals(1, nearestIndex(days, d("2026-11-07")))
        assertEquals(0, nearestIndex(days, d("2026-10-01")))
        assertEquals(3, nearestIndex(days, d("2026-12-01")))
        assertNull(nearestIndex(emptyList(), d("2026-11-05")))
    }
}
