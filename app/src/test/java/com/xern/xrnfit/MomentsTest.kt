package com.xern.xrnfit

import com.xern.xrnfit.data.Marked
import com.xern.xrnfit.data.Moment
import com.xern.xrnfit.data.MomentKind
import com.xern.xrnfit.data.StepTier
import com.xern.xrnfit.data.TierRun
import com.xern.xrnfit.data.longestSpan
import com.xern.xrnfit.data.momentText
import com.xern.xrnfit.data.momentsDue
import com.xern.xrnfit.data.weekSpan
import com.xern.xrnfit.data.recapOf
import com.xern.xrnfit.data.tierStreaks
import com.xern.xrnfit.data.watchGoal
import com.xern.xrnfit.data.weekRecapDue
import com.xern.xrnfit.data.yearRecap
import com.xern.xrnfit.data.yearRecapDue
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MomentsTest {
    private val day = LocalDate.of(2026, 12, 15)
    private val goal = 10_000

    /** Ten past days from 20,000 down to 11,000. */
    private val top = (0 until 10).map { LocalDate.of(2026, 6, 1).plusDays(it.toLong()) to 20_000.0 - it * 1_000 }

    private fun run(vararg steps: Double, start: Marked = Marked()): List<List<Moment>> {
        var m = start
        return steps.map { s -> momentsDue(day, s, goal, top, m).also { m = it.second }.first }
    }

    @Test fun each_colour_is_marked_once_and_a_jump_sends_only_the_higher() {
        val sent = run(4_000.0, 10_500.0, 10_900.0, 22_000.0, 25_500.0, 25_600.0)
        assertEquals(emptyList<Moment>(), sent[0])
        assertEquals(listOf(Moment(MomentKind.COLOUR, StepTier.BRONZE, 10_500)), sent[1])
        assertEquals(emptyList<Moment>(), sent[2])
        // 1.5× and 2× passed in one hour: one alert, for 2×. 22,000 is also past the best day.
        assertEquals(listOf(Moment(MomentKind.COLOUR, StepTier.GOLD, 22_000), Moment(MomentKind.BEST, StepTier.GOLD, 22_000, 1)), sent[3])
        assertEquals(listOf(Moment(MomentKind.COLOUR, StepTier.DIAMOND, 25_500)), sent[4])
        assertEquals(emptyList<Moment>(), sent[5])
    }

    @Test fun entering_the_top_ten_is_marked_once_with_its_place() {
        val sent = run(11_500.0, 15_500.0, 19_500.0)
        // 11,500 beats only 11,000 of the ten: 10th. Moving up later sends nothing more.
        assertEquals(Moment(MomentKind.TOP, StepTier.BRONZE, 11_500, 10), sent[0].single { it.kind == MomentKind.TOP })
        assertEquals(emptyList<Moment>(), sent[1].filter { it.kind == MomentKind.TOP })
        assertEquals(emptyList<Moment>(), sent[2].filter { it.kind == MomentKind.TOP })
    }

    @Test fun an_equal_day_ranks_after_the_one_already_there() {
        val (sent, _) = momentsDue(day, 12_000.0, goal, top, Marked())
        assertEquals(10, sent.single { it.kind == MomentKind.TOP }.place) // 12,000 is there already: this one comes after it
        val (none, _) = momentsDue(day, 10_999.0, goal, top, Marked())
        assertEquals(emptyList<Moment>(), none.filter { it.kind == MomentKind.TOP })
    }

    @Test fun a_new_day_starts_unmarked() {
        val (_, marked) = momentsDue(day, 21_000.0, goal, top, Marked())
        val (sent, _) = momentsDue(day.plusDays(1), 10_200.0, goal, top, marked)
        assertEquals(listOf(Moment(MomentKind.COLOUR, StepTier.BRONZE, 10_200)), sent)
    }

    @Test fun with_little_history_nothing_is_ranked() {
        val (sent, _) = momentsDue(day, 30_000.0, goal, top.take(3), Marked())
        assertEquals(listOf(MomentKind.COLOUR), sent.map { it.kind })
    }

    @Test fun today_is_kept_out_of_the_days_it_is_ranked_against() {
        // A list fetched while today was already 25,000 holds today: it isn't its own best to beat.
        val (sent, _) = momentsDue(day, 30_000.0, goal, top + (day to 25_000.0), Marked())
        assertEquals(MomentKind.BEST, sent.last().kind)
    }

    @Test fun the_week_recap_is_due_on_sunday_evening_once() {
        val sunday = LocalDateTime.of(2026, 12, 20, 20, 5)
        assertEquals(LocalDate.of(2026, 12, 14), weekRecapDue(sunday, null))
        assertNull(weekRecapDue(sunday, "2026-12-14"))
        assertNull(weekRecapDue(sunday.withHour(19), null))
        assertNull(weekRecapDue(sunday.plusDays(1).withHour(9), null))
    }

    @Test fun the_year_recap_is_due_on_new_years_eve_once() {
        assertEquals(2026, yearRecapDue(LocalDateTime.of(2026, 12, 31, 21, 0), 2025))
        assertNull(yearRecapDue(LocalDateTime.of(2026, 12, 31, 21, 0), 2026))
        assertNull(yearRecapDue(LocalDateTime.of(2026, 12, 31, 12, 0), null))
        assertNull(yearRecapDue(LocalDateTime.of(2026, 12, 30, 22, 0), null))
    }

    @Test fun a_recap_compares_its_average_day_with_the_one_before() {
        val week = (0 until 7).map { day.plusDays(it.toLong()) to 12_000.0 }
        val before = (1..7).map { day.minusDays(it.toLong()) to if (it == 3) null else 10_000.0 }
        val r = recapOf(week, before, goal)
        assertEquals(0.2, r.change!!, 1e-9)
        assertEquals(84_000.0, r.total, 0.0)
        assertEquals(7, r.tally.of(StepTier.BRONZE))
    }

    @Test fun each_colour_has_its_own_run_and_today_unfinished_breaks_none() {
        val d = { n: Int -> LocalDate.of(2026, 12, n) }
        val steps = mapOf(
            d(8) to 31_000.0, d(9) to 22_000.0, d(10) to 16_000.0, d(11) to null, d(12) to 21_000.0,
            d(13) to 20_500.0, d(14) to 15_200.0, d(15) to 3_000.0,
        )
        val runs = tierStreaks(steps, goal, d(15)).associateBy { it.tier }
        assertEquals(TierRun(StepTier.BRONZE, 3, 3), runs[StepTier.BRONZE]) // 12–14, today not yet there; 8–10 was 3 too
        assertEquals(TierRun(StepTier.SILVER, 3, 3), runs[StepTier.SILVER])
        assertEquals(TierRun(StepTier.GOLD, 0, 2), runs[StepTier.GOLD]) // 14 was 1.5×: the run to 13 ended
        assertEquals(TierRun(StepTier.MASTER, 0, 1), runs[StepTier.MASTER])
    }

    @Test fun a_missing_day_breaks_a_run() {
        val d = { n: Int -> LocalDate.of(2026, 12, n) }
        val runs = tierStreaks(mapOf(d(1) to 12_000.0, d(3) to 12_000.0), goal, d(3))
        assertEquals(TierRun(StepTier.BRONZE, 1, 1), runs.first())
    }

    @Test fun a_year_recap_has_its_best_month_and_the_year_before_to_compare() {
        val days = (0 until 365).map { LocalDate.of(2026, 1, 1).plusDays(it.toLong()) }
            .map { it to if (it.monthValue == 8) 14_000.0 else 10_000.0 }
        val before = (0 until 365).map { LocalDate.of(2025, 1, 1).plusDays(it.toLong()) to 9_000.0 }
        val r = yearRecap(days, before, goal, 2026)
        assertEquals(YearMonth.of(2026, 8), r.bestMonth!!.first)
        assertEquals(365, r.recap.tally.days)
        assertEquals(TierRun(StepTier.BRONZE, 365, 365), r.runs.first())
        assertEquals(0, r.runs.first { it.tier == StepTier.SILVER }.longest) // August's 14,000 is 1.4×: still 1×
        assertEquals((10_000.0 + 31 * 4_000.0 / 365) / 9_000.0 - 1, r.recap.change!!, 1e-9)
    }

    @Test fun the_watch_counts_toward_the_next_colour() {
        assertEquals(10_000, watchGoal(null, goal, true))
        assertEquals(10_000, watchGoal(9_999.0, goal, true))
        assertEquals(15_000, watchGoal(10_000.0, goal, true))
        assertEquals(20_000, watchGoal(17_000.0, goal, true))
        assertEquals(30_000, watchGoal(26_000.0, goal, true))
        assertEquals(30_000, watchGoal(41_000.0, goal, true)) // the top colour stays
        assertEquals(10_000, watchGoal(26_000.0, goal, false))
        assertEquals(11_252, watchGoal(7_600.0, 7_501, true)) // 1.5 × 7,501 = 11,251.5, rounded up
    }

    @Test fun an_alert_says_figures_only() {
        assertEquals("20,480" to "2×", momentText(Moment(MomentKind.COLOUR, StepTier.GOLD, 20_480)))
        assertEquals("16,000" to "1.5×", momentText(Moment(MomentKind.COLOUR, StepTier.SILVER, 16_000)))
        assertEquals("26,910" to "#4", momentText(Moment(MomentKind.TOP, StepTier.DIAMOND, 26_910, 4)))
        assertEquals("34,050" to "Best", momentText(Moment(MomentKind.BEST, StepTier.MASTER, 34_050, 1)))
    }

    @Test fun a_week_is_named_by_its_days() {
        assertEquals("7–13 Dec", weekSpan(LocalDate.of(2026, 12, 7)))
        assertEquals("28 Dec – 3 Jan", weekSpan(LocalDate.of(2026, 12, 28)))
    }

    @Test fun the_longest_run_on_goal_has_its_first_and_last_day() {
        val d = { n: Int -> LocalDate.of(2026, 7, n) }
        val days = listOf(d(1) to 12_000.0, d(2) to 11_000.0, d(3) to 5_000.0, d(4) to 10_000.0, d(5) to 10_500.0, d(7) to 31_000.0)
        assertEquals(d(1) to d(2), longestSpan(days, goal))
        assertEquals(d(7) to d(7), longestSpan(days, goal, StepTier.MASTER))
        assertNull(longestSpan(listOf(d(1) to 900.0), goal))
    }
}
