package com.xern.xrnfit

import com.xern.xrnfit.data.SPO2_TIERS
import com.xern.xrnfit.data.STRESS_TIERS
import com.xern.xrnfit.data.Spread
import com.xern.xrnfit.data.Spread3
import com.xern.xrnfit.data.latestAgainst
import com.xern.xrnfit.data.merged
import com.xern.xrnfit.data.monthlyMeans
import com.xern.xrnfit.data.monthsOf
import com.xern.xrnfit.data.records
import com.xern.xrnfit.data.SleepSession
import com.xern.xrnfit.data.arcAt
import com.xern.xrnfit.data.asleepIn
import com.xern.xrnfit.data.bedtimeNightOf
import com.xern.xrnfit.data.nightOf
import com.xern.xrnfit.data.sleepDays
import com.xern.xrnfit.data.sleepShares
import com.xern.xrnfit.data.sleepSpans
import com.xern.xrnfit.data.slotSpreads
import com.xern.xrnfit.data.splitByNight
import com.xern.xrnfit.data.tierCounts
import com.xern.xrnfit.data.tierOf
import com.xern.xrnfit.data.toSpread3
import com.xern.xrnfit.data.trendOf
import com.xern.xrnfit.data.wholeShares
import com.xern.xrnfit.data.yearSpans
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class HistoryTest {
    private val zone = ZoneId.of("Australia/Sydney")
    private val day = LocalDate.parse("2026-11-16")
    private val midnight = day.atStartOfDay(zone).toInstant().toEpochMilli()
    private fun at(hh: Int, mm: Int) = day.atTime(hh, mm).atZone(zone).toInstant().toEpochMilli()
    private fun d(s: String) = LocalDate.parse(s)

    @Test fun readings_fall_in_half_hour_slots_with_their_low_mean_and_high() {
        val slots = slotSpreads(listOf(at(0, 5) to 96.0, at(0, 25) to 98.0, at(13, 40) to 92.0, at(23, 59) to 97.0), day, zone)
        assertEquals(48, slots.size)
        assertEquals(Spread3(96.0, 97.0, 98.0), slots[0])
        assertEquals(Spread3(92.0, 92.0, 92.0), slots[27])
        assertEquals(Spread3(97.0, 97.0, 97.0), slots[47])
        assertEquals(45, slots.count { it == null })
    }

    @Test fun readings_before_midnight_or_after_the_day_are_left_out() {
        val slots = slotSpreads(listOf(midnight - 60_000 to 50.0, midnight + 86_400_000L to 60.0), day, zone)
        assertEquals(48, slots.count { it == null })
    }

    @Test fun days_merge_into_a_month_counting_each_day_once() {
        val month = merged(listOf(Spread3(95.0, 97.0, 99.0), null, Spread3(91.0, 95.0, 98.0)))
        assertEquals(Spread3(91.0, 96.0, 99.0), month)
        assertNull(merged(listOf(null, null)))
    }

    @Test fun a_spread_without_low_or_high_uses_its_mean() {
        assertEquals(Spread3(40.0, 40.0, 40.0), Spread(avg = 40.0).toSpread3())
        assertNull(Spread(min = 1.0, max = 2.0).toSpread3())
    }

    @Test fun tiers_take_each_value_to_the_first_band_above_it() {
        assertEquals(0, tierOf(89.0, SPO2_TIERS))
        assertEquals(1, tierOf(90.0, SPO2_TIERS))
        assertEquals(1, tierOf(94.0, SPO2_TIERS))
        assertEquals(2, tierOf(95.0, SPO2_TIERS))
        assertEquals(2, tierOf(100.0, SPO2_TIERS))
        assertEquals(0, tierOf(39.0, STRESS_TIERS))
        assertEquals(1, tierOf(40.0, STRESS_TIERS))
        assertEquals(3, tierOf(80.0, STRESS_TIERS))
        assertArrayEquals(intArrayOf(2, 1, 0, 1), tierCounts(listOf(12.0, 24.0, 46.0, 95.0), STRESS_TIERS))
    }

    @Test fun readings_split_into_asleep_and_awake_by_the_night() {
        val (asleep, awake) = splitByNight(listOf(at(1, 0) to 97.0, at(7, 59) to 96.0, at(8, 0) to 99.0, at(12, 0) to 98.0), listOf(at(0, 0) to at(8, 0)))
        assertEquals(listOf(97.0, 96.0), asleep)
        assertEquals(listOf(99.0, 98.0), awake)
    }

    @Test fun years_are_whole_calendar_years_cut_at_today() {
        val spans = yearSpans(d("2019-09-04"), d("2026-11-17"))
        assertEquals(8, spans.size)
        assertEquals(d("2019-01-01") to d("2019-12-31"), spans.first())
        assertEquals(d("2024-01-01") to d("2024-12-31"), spans[5])
        assertEquals(d("2026-01-01") to d("2026-11-17"), spans.last())
    }

    @Test fun months_split_a_range_in_order() {
        val months = monthsOf(d("2026-01-30"), d("2026-03-01"))
        assertEquals(listOf(YearMonth.of(2026, 1), YearMonth.of(2026, 2), YearMonth.of(2026, 3)), months.map { it.first })
        assertEquals(2, months[0].second.size)
        assertEquals(28, months[1].second.size)
    }

    @Test fun records_find_the_best_day_the_total_and_runs_on_the_goal() {
        val days = listOf(
            d("2026-11-10") to 7000.0,
            d("2026-11-11") to 9000.0,
            d("2026-11-12") to 12000.0,
            d("2026-11-13") to null, // the watch was off: the run breaks
            d("2026-11-14") to 6500.0,
            d("2026-11-15") to 3000.0,
            d("2026-11-16") to 8000.0,
        )
        val r = records(days, 6000.0)
        assertEquals(d("2026-11-12") to 12000.0, r.best)
        assertEquals(45500.0, r.total, 0.0)
        assertEquals(6, r.counted)
        assertEquals(5, r.onGoal)
        assertEquals(3, r.longestRun)
        assertEquals(1, r.currentRun)
        assertEquals(45500.0 / 6, r.average!!, 1e-9)
    }

    @Test fun records_of_nothing_have_no_average() {
        val r = records(listOf(d("2026-11-10") to null, d("2026-11-11") to 0.0), 6000.0)
        assertNull(r.best)
        assertNull(r.average)
        assertEquals(0, r.longestRun)
    }

    @Test fun monthly_means_count_only_days_with_a_figure() {
        val means = monthlyMeans(listOf(d("2026-10-31") to 4000.0, d("2026-11-01") to 6000.0, d("2026-11-02") to null, d("2026-11-03") to 8000.0))
        assertEquals(listOf(YearMonth.of(2026, 10) to 4000.0, YearMonth.of(2026, 11) to 7000.0), means)
    }

    @Test fun a_trend_sets_the_last_week_against_the_four_before() {
        val today = d("2026-11-17")
        val values = (0L..34L).map { back -> today.minusDays(back) to if (back < 7) 9000.0 else 6000.0 } + (today.minusDays(40) to 99999.0)
        val t = trendOf(values, today)
        assertEquals(9000.0, t.recent!!, 0.0)
        assertEquals(6000.0, t.before!!, 0.0)
        assertEquals(0.5, t.share!!, 1e-9)
    }

    @Test fun a_trend_without_earlier_days_has_no_change() {
        val today = d("2026-11-17")
        val t = trendOf(listOf(today to 97.0, today.minusDays(1) to 98.0), today)
        assertEquals(97.5, t.recent!!, 1e-9)
        assertNull(t.change)
    }

    @Test fun a_weight_is_set_against_the_last_one_four_weeks_before() {
        val today = d("2026-11-17")
        val values = listOf(d("2026-10-01") to 78.9, d("2026-10-18") to 78.5, d("2026-11-11") to 77.6, d("2026-11-17") to 78.2)
        val t = latestAgainst(values, today)
        assertEquals(78.2, t.recent!!, 0.0)
        assertEquals(78.5, t.before!!, 0.0)
        assertEquals(-0.3, t.change!!, 1e-9)
    }

    @Test fun a_single_weighing_has_nothing_to_compare_with() {
        val t = latestAgainst(listOf(d("2026-11-17") to 78.2), d("2026-11-17"))
        assertEquals(78.2, t.recent!!, 0.0)
        assertNull(t.before)
    }

    @Test fun shares_in_whole_percent_add_up_to_a_hundred() {
        // 39 and 1 of 40 are 97.5% and 2.5%: plain rounding says 98% and 3%, 101 in all.
        val shares = wholeShares(intArrayOf(0, 1, 39))
        assertEquals(100, shares.sum())
        assertEquals(0, shares[0])
        assertEquals(97.5, shares[2].toDouble(), 0.5)
        assertEquals(100, wholeShares(intArrayOf(1, 1, 1)).sum())
        assertArrayEquals(intArrayOf(0, 0), wholeShares(intArrayOf(0, 0)))
    }

    @Test fun a_nap_after_the_night_is_shaded_with_it_and_counts_as_asleep() {
        // A late night, 01:20–06:50, then a nap 11:35–12:20 without stages. Taking only the last
        // sleep shaded the nap and called the whole night awake.
        fun iso(hh: Int, mm: Int) = day.atTime(hh, mm).atZone(zone).toOffsetDateTime().toString()
        val sleeps = listOf(
            SleepSession(day.toString(), iso(1, 20), iso(6, 50), 330.0, "xrnfit-watch"),
            SleepSession(day.toString(), iso(11, 35), iso(12, 20), 45.0, "xrnfit-watch"),
        )
        val shares = sleepShares(sleeps, day, zone)
        assertEquals(2, shares.size)
        assertEquals((1 * 60 + 20) / 1440f, shares[0].start, 1e-4f)
        assertEquals((6 * 60 + 50) / 1440f, shares[0].endInclusive, 1e-4f)
        assertEquals((11 * 60 + 35) / 1440f, shares[1].start, 1e-4f)
        val (asleep, awake) = splitByNight(listOf(at(3, 0) to 97.0, at(8, 30) to 98.0, at(12, 0) to 96.0), sleepSpans(sleeps))
        assertEquals(listOf(97.0, 96.0), asleep)
        assertEquals(listOf(98.0), awake)
    }

    @Test fun a_sleep_from_before_midnight_is_shaded_from_the_left_edge() {
        val shares = sleepShares(listOf(SleepSession(day.toString(), day.minusDays(1).atTime(23, 30).atZone(zone).toOffsetDateTime().toString(), day.atTime(6, 0).atZone(zone).toOffsetDateTime().toString(), 390.0)), day, zone)
        assertEquals(0f, shares.single().start, 0f)
        assertEquals(0.25f, shares.single().endInclusive, 1e-4f)
    }

    @Test fun a_days_sleeps_go_together_and_its_time_asleep_is_all_of_them() {
        // The Night tab stepped through each sleep on its own, so a nap after the night showed as a
        // night of 45 minutes, and the night behind it. A day is now the night and its naps, the
        // night the longest, and the day's figure both together.
        fun iso(d: LocalDate, hh: Int, mm: Int) = d.atTime(hh, mm).atZone(zone).toOffsetDateTime().toString()
        val before = day.minusDays(1)
        val sessions = listOf(
            SleepSession(before.toString(), iso(before, 0, 10), iso(before, 7, 0), 380.0),
            SleepSession(day.toString(), iso(day, 13, 40), iso(day, 14, 25), 45.0),
            SleepSession(day.toString(), iso(before, 23, 50), iso(day, 7, 10), 410.0),
        )
        val days = sleepDays(sessions)
        assertEquals(2, days.size)
        assertEquals(listOf(380.0), days[0].map { it.minutes })
        assertEquals(listOf(410.0, 45.0), days[1].map { it.minutes }) // oldest first: the night, then the nap
        assertEquals(410.0, nightOf(days[1])!!.minutes, 0.0)
        assertEquals(455.0, asleepIn(days[1])!!, 0.0)
        assertNull(nightOf(emptyList()))
        assertNull(asleepIn(emptyList()))
    }

    @Test fun a_day_with_only_a_nap_has_no_night_for_the_bedtimes() {
        fun iso(d: LocalDate, hh: Int, mm: Int) = d.atTime(hh, mm).atZone(zone).toOffsetDateTime().toString()
        val before = day.minusDays(1)
        val nap = SleepSession(day.toString(), iso(day, 14, 0), iso(day, 14, 50), 50.0)
        // The watch was off at night: the nap is the day's longest, but no bedtime.
        assertEquals(nap, nightOf(listOf(nap)))
        assertNull(bedtimeNightOf(listOf(nap), zone))
        // A short night is still a night by when it starts; a long day sleep by its length.
        val short = SleepSession(day.toString(), iso(day, 2, 30), iso(day, 4, 40), 125.0)
        assertEquals(short, bedtimeNightOf(listOf(short, nap), zone))
        val late = SleepSession(day.toString(), iso(before, 22, 0), iso(before, 23, 30), 90.0)
        assertEquals(late, bedtimeNightOf(listOf(late), zone))
        val dayShift = SleepSession(day.toString(), iso(day, 9, 0), iso(day, 15, 0), 350.0)
        assertEquals(dayShift, bedtimeNightOf(listOf(dayShift), zone))
        assertNull(bedtimeNightOf(emptyList(), zone))
    }

    @Test fun a_tap_on_the_dial_finds_the_sleep_under_it() {
        val night = (23 * 60 + 50) to (7 * 60 + 10) // across midnight
        val nap = (13 * 60 + 40) to (14 * 60 + 25)
        val arcs = listOf(night, nap)
        assertEquals(0, arcAt(3 * 60, arcs, 30))
        assertEquals(0, arcAt(23 * 60 + 55, arcs, 30))
        assertEquals(1, arcAt(14 * 60, arcs, 30))
        assertEquals(1, arcAt(13 * 60 + 15, arcs, 30)) // short of the nap, within the slack
        assertEquals(0, arcAt(7 * 60 + 35, arcs, 30)) // past waking, within the slack
        assertNull(arcAt(10 * 60, arcs, 30))
        assertNull(arcAt(19 * 60, arcs, 30))
        // Two sleeps close together: the one whose middle is nearer.
        val close = listOf((12 * 60) to (12 * 60 + 30), (13 * 60) to (13 * 60 + 30))
        assertEquals(0, arcAt(12 * 60 + 40, close, 30))
        assertEquals(1, arcAt(12 * 60 + 50, close, 30))
    }
}
