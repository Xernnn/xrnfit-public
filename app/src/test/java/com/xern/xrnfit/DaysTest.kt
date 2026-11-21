package com.xern.xrnfit

import com.xern.xrnfit.data.Freshness
import com.xern.xrnfit.data.backOf
import com.xern.xrnfit.data.dayTitle
import com.xern.xrnfit.data.freshness
import com.xern.xrnfit.data.periodOf
import com.xern.xrnfit.data.periodTitle
import com.xern.xrnfit.data.shareOf
import com.xern.xrnfit.data.stepBack
import com.xern.xrnfit.data.weekOf
import com.xern.xrnfit.data.weekTitle
import com.xern.xrnfit.data.twelveMonthsOf
import com.xern.xrnfit.data.weighedWhen
import com.xern.xrnfit.data.windowOf
import com.xern.xrnfit.data.windowTitle
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The day chooser, the weeks and months the pages step through, and what they're called. */
class DaysTest {
    private val zone = ZoneId.of("Australia/Sydney")
    private fun d(s: String) = LocalDate.parse(s)
    private val friday = d("2026-11-20")

    @Test fun a_day_is_today_yesterday_or_its_name() {
        assertEquals("Today", dayTitle(friday, friday))
        assertEquals("Yesterday", dayTitle(d("2026-11-19"), friday))
        assertEquals("Tue 17 Nov", dayTitle(d("2026-11-17"), friday))
        assertEquals("Sun 15 Nov", dayTitle(d("2026-11-15"), friday))
    }

    @Test fun stepping_goes_back_through_days_but_never_past_today() {
        assertEquals(1, stepBack(0, -1))
        assertEquals(8, stepBack(1, -7))
        assertEquals(0, stepBack(1, 1))
        assertEquals(0, stepBack(0, 1))
        assertEquals(0, stepBack(3, 7))
        assertEquals(3L, backOf(d("2026-11-17"), friday))
        assertNull(backOf(d("2026-11-21"), friday))
    }

    @Test fun a_week_runs_monday_to_sunday() {
        assertEquals(d("2026-11-16") to d("2026-11-22"), weekOf(friday))
        assertEquals(d("2026-11-16") to d("2026-11-22"), weekOf(d("2026-11-16")))
        assertEquals(d("2026-11-16") to d("2026-11-22"), weekOf(d("2026-11-22")))
        assertEquals(d("2026-12-28") to d("2027-01-03"), weekOf(d("2027-01-01")))
    }

    @Test fun weeks_are_this_week_last_week_then_their_dates() {
        assertEquals("This week", weekTitle(d("2026-11-16"), friday))
        assertEquals("Last week", weekTitle(d("2026-11-09"), friday))
        assertEquals("2 – 8 Nov", weekTitle(d("2026-11-02"), friday))
        assertEquals("26 Oct – 1 Nov", weekTitle(d("2026-10-26"), friday))
    }

    @Test fun a_bar_charts_week_tab_steps_through_calendar_weeks() {
        assertEquals(d("2026-11-16") to d("2026-11-22"), periodOf("week", friday, 0))
        assertEquals(d("2026-11-09") to d("2026-11-15"), periodOf("week", friday, 1))
        assertEquals(d("2026-11-01") to d("2026-11-30"), periodOf("month", friday, 0))
        assertEquals(d("2026-10-01") to d("2026-10-31"), periodOf("month", friday, 1))
        assertEquals(d("2026-01-01") to d("2026-12-31"), periodOf("year", friday, 0))
        assertEquals(d("2025-01-01") to d("2025-12-31"), periodOf("year", friday, 1))
    }

    @Test fun a_line_charts_window_ends_today_and_fills_the_chart() {
        for ((tab, days) in listOf("week" to 7L, "month" to 30L, "quarter" to 90L, "year" to 365L)) {
            val (from, to) = windowOf(tab, friday, 0)
            assertEquals(tab, friday, to)
            assertEquals(tab, days, ChronoUnit.DAYS.between(from, to) + 1)
            // Today is the last slot: nothing is left empty after it.
            assertEquals(tab, 1f - 0.5f / days, shareOf(friday, from, to), 1e-6f)
        }
        assertEquals(d("2026-10-22") to d("2026-11-20"), windowOf("month", friday, 0))
        // A step back is a whole window.
        assertEquals(d("2026-09-22") to d("2026-10-21"), windowOf("month", friday, 1))
        assertEquals(d("2026-11-07") to d("2026-11-13"), windowOf("week", friday, 1))
        assertEquals(d("2026-05-25") to d("2026-08-22"), windowOf("quarter", friday, 1))
    }

    @Test fun a_range_charts_year_is_the_twelve_months_to_this_one() {
        assertEquals(d("2025-12-01") to friday, twelveMonthsOf(friday, 0))
        assertEquals(d("2024-12-01") to d("2025-11-30"), twelveMonthsOf(friday, 1))
    }

    @Test fun windows_are_named_by_their_dates() {
        assertEquals("14 – 20 Nov", windowTitle(d("2026-11-14"), friday, friday))
        assertEquals("22 Oct – 20 Nov", windowTitle(d("2026-10-22"), friday, friday))
        assertEquals("21 Nov 2025 – 20 Nov 2026", windowTitle(d("2025-11-21"), friday, friday))
        assertEquals("22 Sep – 21 Oct 2025", windowTitle(d("2025-09-22"), d("2025-10-21"), friday))
        assertEquals("Dec 2025 – Nov 2026", windowTitle(d("2025-12-01"), friday, friday, monthly = true))
    }

    @Test fun periods_are_named_as_they_read() {
        assertEquals("This week", periodTitle("week", d("2026-11-16"), d("2026-11-22"), friday))
        assertEquals("November 2026", periodTitle("month", d("2026-11-01"), d("2026-11-30"), friday))
        assertEquals("2026", periodTitle("year", d("2026-01-01"), d("2026-12-31"), friday))
    }

    @Test fun a_weighing_says_today_yesterday_its_weekday_or_its_date() {
        fun at(day: String, h: Int, m: Int) = d(day).atTime(h, m).atZone(zone).toInstant().toEpochMilli()
        assertEquals("Today 07:30", weighedWhen(at("2026-11-20", 7, 30), friday, zone))
        assertEquals("Yesterday 07:05", weighedWhen(at("2026-11-19", 7, 5), friday, zone))
        assertEquals("Tue", weighedWhen(at("2026-11-17", 7, 5), friday, zone))
        assertEquals("Sat", weighedWhen(at("2026-11-14", 7, 5), friday, zone))
        assertEquals("13 Nov", weighedWhen(at("2026-11-13", 7, 5), friday, zone))
        assertEquals("3 Nov 2025", weighedWhen(at("2025-11-03", 7, 5), friday, zone))
    }

    @Test fun the_sync_dot_is_green_lately_amber_after_ninety_minutes_and_grey_without_the_watch() {
        val now = 10_000_000_000L
        assertEquals(Freshness.FRESH, freshness(true, now - 5 * 60_000L, now))
        assertEquals(Freshness.FRESH, freshness(true, now - 90 * 60_000L, now))
        assertEquals(Freshness.STALE, freshness(true, now - 91 * 60_000L, now))
        assertEquals(Freshness.STALE, freshness(true, 0, now))
        assertEquals(Freshness.OFF, freshness(false, now - 60_000L, now))
    }
}
