package com.xern.xrnfit

import com.xern.xrnfit.data.StepTier
import com.xern.xrnfit.data.tierTally
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A week, month or year of days by step tier: each tier's days, the period's own tier, its best day. */
class TierTallyTest {
    private val monday = LocalDate.parse("2026-11-30")
    private fun week(vararg steps: Double?) = steps.mapIndexed { i, s -> monday.plusDays(i.toLong()) to s }

    @Test fun each_day_counts_once_in_the_tier_it_reached() {
        // 6,000 goal: none, bronze, silver, gold, diamond, master, master.
        val t = tierTally(week(5_000.0, 6_000.0, 9_000.0, 12_000.0, 15_000.0, 18_000.0, 31_000.0), 6_000)
        assertEquals(listOf(1, 1, 1, 1, 1, 2), t.counts)
        assertEquals(2, t.of(StepTier.MASTER))
        assertEquals(1, t.of(StepTier.UNDER))
        assertEquals(7, t.days)
    }

    @Test fun a_day_without_a_figure_is_in_no_tier() {
        val t = tierTally(week(null, 0.0, 7_000.0, null, null, null, null), 6_000)
        assertEquals(listOf(0, 1, 0, 0, 0, 0), t.counts)
        assertEquals(1, t.days)
        assertEquals(7_000.0, t.average!!, 0.0)
    }

    @Test fun the_period_takes_the_tier_of_its_average_day() {
        // 84,000 over 7 days is 12,000 a day: twice the goal, gold, though no single day was gold.
        val t = tierTally(week(9_000.0, 9_000.0, 9_000.0, 9_000.0, 18_000.0, 15_000.0, 15_000.0), 6_000)
        assertEquals(0, t.of(StepTier.GOLD))
        assertEquals(StepTier.GOLD, t.tier)
        // Days the watch wasn't worn don't pull it down.
        assertEquals(StepTier.GOLD, tierTally(week(12_000.0, null, null, null, null, null, null), 6_000).tier)
    }

    @Test fun the_best_day_is_the_highest_and_the_first_of_a_tie() {
        val t = tierTally(week(9_000.0, 21_000.0, 21_000.0, null, null, null, null), 6_000)
        assertEquals(monday.plusDays(1) to 21_000.0, t.best)
    }

    @Test fun no_days_is_no_tier_no_average_and_no_best() {
        val t = tierTally(week(null, null, null, null, null, null, null), 6_000)
        assertEquals(StepTier.UNDER, t.tier)
        assertNull(t.average)
        assertNull(t.best)
        assertEquals(0, t.days)
    }
}
