package com.xern.xrnfit

import com.xern.xrnfit.data.Daily
import com.xern.xrnfit.data.ChartSpan
import com.xern.xrnfit.data.Weighing
import com.xern.xrnfit.data.changeOver
import com.xern.xrnfit.data.decimalsFor
import com.xern.xrnfit.data.lastEachDay
import com.xern.xrnfit.data.niceStep
import com.xern.xrnfit.data.niceTicks
import com.xern.xrnfit.data.perDay
import com.xern.xrnfit.data.shareOf
import com.xern.xrnfit.data.spanOf
import com.xern.xrnfit.data.ticksFor
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a chart over days marks on its axes, and one value a day. */
class ChartsTest {
    private val zone = ZoneId.of("Australia/Sydney")
    private fun d(s: String) = LocalDate.parse(s)
    private fun at(day: String, h: Int, m: Int) = d(day).atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private fun iso(day: String, h: Int, m: Int) = d(day).atTime(h, m).atZone(zone).toOffsetDateTime().toString()

    @Test fun a_week_marks_every_day_with_its_letter_over_its_date() {
        val ticks = ticksFor(d("2026-11-16"), d("2026-11-22"))
        assertEquals(listOf("M", "T", "W", "T", "F", "S", "S"), ticks.map { it.label })
        assertEquals(listOf("16", "17", "18", "19", "20", "21", "22"), ticks.map { it.sub })
    }

    @Test fun a_calendar_month_marks_the_1st_8th_15th_22nd_and_29th() {
        val ticks = ticksFor(d("2026-11-01"), d("2026-11-30"))
        assertEquals(listOf("1", "8", "15", "22", "29"), ticks.map { it.label })
        assertTrue(ticks.all { it.major })
        // February has no 29th in 2026.
        assertEquals(listOf("1", "8", "15", "22"), ticksFor(d("2026-02-01"), d("2026-02-28")).map { it.label })
    }

    @Test fun thirty_days_across_two_months_name_the_month_where_it_starts() {
        val ticks = ticksFor(d("2026-10-21"), d("2026-11-19"))
        assertEquals(listOf("22 Oct", "29", "1 Nov", "8", "15"), ticks.map { it.label })
        assertEquals(listOf(true, false, true, false, false), ticks.map { it.major })
    }

    @Test fun three_months_mark_each_month_and_its_15th() {
        val ticks = ticksFor(d("2026-09-01"), d("2026-11-30"))
        assertEquals(listOf("Sep", "15", "Oct", "15", "Nov", "15"), ticks.map { it.label })
    }

    @Test fun a_year_marks_each_month_and_a_new_year_with_its_number() {
        assertEquals(
            listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"),
            ticksFor(d("2026-01-01"), d("2026-12-31")).map { it.label },
        )
        val rolling = ticksFor(d("2025-11-21"), d("2026-11-20"))
        assertEquals("Dec", rolling.first().label)
        assertEquals("2026", rolling.first { it.label == "Jan" }.sub)
    }

    @Test fun years_of_history_mark_each_year() {
        assertEquals(listOf("2020", "2021", "2022", "2023", "2024", "2025", "2026"), ticksFor(d("2019-12-14"), d("2026-11-20")).map { it.label })
        // Past twelve years, every other one.
        assertEquals(listOf("2000", "2002", "2004"), ticksFor(d("1999-06-01"), d("2014-01-01")).map { it.label }.take(3))
        // Under two years, the quarters' months.
        assertEquals(listOf("Jan", "Apr", "Jul", "Oct", "Jan"), ticksFor(d("2025-01-01"), d("2026-02-01")).map { it.label })
    }

    @Test fun never_only_a_first_and_a_last_date() {
        for ((from, to) in listOf("2026-10-13" to "2026-11-15", "2026-08-17" to "2026-11-15", "2025-11-16" to "2026-11-15")) {
            assertTrue("$from to $to", ticksFor(d(from), d(to)).size >= 3)
        }
    }

    @Test fun the_span_follows_the_number_of_days() {
        assertEquals(ChartSpan.WEEK, spanOf(d("2026-11-16"), d("2026-11-22")))
        assertEquals(ChartSpan.MONTH, spanOf(d("2026-11-01"), d("2026-11-30")))
        assertEquals(ChartSpan.QUARTER, spanOf(d("2026-09-01"), d("2026-11-30")))
        assertEquals(ChartSpan.YEAR, spanOf(d("2026-01-01"), d("2026-12-31")))
        assertEquals(ChartSpan.ALL, spanOf(d("2019-12-14"), d("2026-11-20")))
    }

    @Test fun a_day_sits_in_the_middle_of_its_slot() {
        assertEquals(0.5f / 7, shareOf(d("2026-11-16"), d("2026-11-16"), d("2026-11-22")), 1e-6f)
        assertEquals(6.5f / 7, shareOf(d("2026-11-22"), d("2026-11-16"), d("2026-11-22")), 1e-6f)
    }

    @Test fun gridlines_are_round_values_inside_the_range() {
        assertEquals(listOf(78.5, 79.0, 79.5), niceTicks(78.2, 79.6))
        assertEquals(listOf(13.0, 13.5, 14.0), niceTicks(13.0, 14.0))
        assertEquals(listOf(50.0, 100.0, 150.0), niceTicks(42.0, 160.0))
        assertEquals(0.5, niceStep(78.2, 79.6), 1e-9)
        assertEquals(1, decimalsFor(0.5))
        assertEquals(0, decimalsFor(50.0))
        assertEquals(listOf(3.0), niceTicks(3.0, 3.0))
    }

    @Test fun one_value_a_day_is_the_last_the_mean_or_the_sum() {
        val points = listOf(
            at("2026-11-14", 23, 50) to 10.0,
            at("2026-11-15", 0, 10) to 20.0, // after midnight: the next day
            at("2026-11-15", 7, 0) to 30.0,
            at("2026-11-15", 21, 0) to 40.0,
        )
        assertEquals(listOf(d("2026-11-14") to 10.0, d("2026-11-15") to 40.0), perDay(points, Daily.LAST, zone))
        assertEquals(listOf(d("2026-11-14") to 10.0, d("2026-11-15") to 30.0), perDay(points, Daily.MEAN, zone))
        assertEquals(listOf(d("2026-11-14") to 10.0, d("2026-11-15") to 90.0), perDay(points, Daily.SUM, zone))
        // Out of order in, oldest first out.
        assertEquals(perDay(points, Daily.LAST, zone), perDay(points.reversed(), Daily.LAST, zone))
    }

    @Test fun a_day_with_several_weighings_shows_its_last() {
        val ws = listOf(
            Weighing(iso("2026-11-15", 7, 30), 78.45),
            Weighing(iso("2026-11-15", 7, 5), 78.80),
            Weighing(iso("2026-11-15", 21, 40), 79.10),
            Weighing(iso("2026-11-13", 7, 2), 78.70),
        )
        val days = lastEachDay(ws, zone)
        assertEquals(listOf(d("2026-11-13"), d("2026-11-15")), days.map { it.first })
        assertEquals(listOf(78.70, 79.10), days.map { it.second.kg })
    }

    @Test fun the_change_over_days_is_against_the_day_on_or_before_the_cut() {
        val daily = listOf(d("2026-10-01") to 79.5, d("2026-11-07") to 79.0, d("2026-11-08") to 78.9, d("2026-11-15") to 78.5)
        assertEquals(-0.4, changeOver(daily, 7)!!, 1e-9) // against 8 Nov
        assertEquals(-1.0, changeOver(daily, 30)!!, 1e-9) // against 1 Oct, the last on or before 16 Oct
        // A series that starts within the stretch counts from its first day.
        assertEquals(-1.0, changeOver(daily, 90)!!, 1e-9)
        assertNull(changeOver(daily.takeLast(1), 7))
        assertNull(changeOver(emptyList(), 7))
    }
}
