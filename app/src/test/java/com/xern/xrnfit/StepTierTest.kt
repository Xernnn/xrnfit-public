package com.xern.xrnfit

import com.xern.xrnfit.data.StepTier
import com.xern.xrnfit.data.ToNext
import com.xern.xrnfit.data.tierTimes
import com.xern.xrnfit.data.timesOf
import com.xern.xrnfit.data.toNextText
import com.xern.xrnfit.data.toNextTier
import com.xern.xrnfit.data.runningTiers
import com.xern.xrnfit.data.stepTier
import com.xern.xrnfit.data.ticked
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Blue short of the goal, bronze past it, silver at one and a half times it, gold at twice it, diamond at two and a half times it, master at three times it. */
class StepTierTest {
    @Test fun a_day_is_blue_until_the_goal_then_bronze_silver_gold_and_diamond() {
        assertEquals(StepTier.UNDER, stepTier(5_999.0, 6_000))
        assertEquals(StepTier.BRONZE, stepTier(6_000.0, 6_000))
        assertEquals(StepTier.BRONZE, stepTier(8_999.0, 6_000))
        assertEquals(StepTier.SILVER, stepTier(9_000.0, 6_000))
        assertEquals(StepTier.SILVER, stepTier(11_999.0, 6_000))
        assertEquals(StepTier.GOLD, stepTier(12_000.0, 6_000))
        assertEquals(StepTier.GOLD, stepTier(14_999.0, 6_000))
        // Gold stopped at twice the goal; a day of two and a half times it is diamond.
        assertEquals(StepTier.DIAMOND, stepTier(15_000.0, 6_000))
        assertEquals(StepTier.DIAMOND, stepTier(17_999.0, 6_000))
        // Diamond stops at three times the goal; past it is master, however far.
        assertEquals(StepTier.MASTER, stepTier(18_000.0, 6_000))
        assertEquals(StepTier.MASTER, stepTier(40_000.0, 6_000))
    }

    @Test fun one_and_a_half_and_twice_an_odd_goal_are_still_exact() {
        assertEquals(StepTier.BRONZE, stepTier(11_251.0, 7_501))
        assertEquals(StepTier.SILVER, stepTier(11_251.5, 7_501))
        assertEquals(StepTier.SILVER, stepTier(15_001.0, 7_501))
        assertEquals(StepTier.GOLD, stepTier(15_002.0, 7_501))
        assertEquals(StepTier.GOLD, stepTier(18_752.0, 7_501))
        assertEquals(StepTier.DIAMOND, stepTier(18_752.5, 7_501))
        assertEquals(StepTier.DIAMOND, stepTier(22_502.0, 7_501))
        assertEquals(StepTier.MASTER, stepTier(22_503.0, 7_501))
    }

    @Test fun no_steps_or_no_figure_is_short_of_the_goal() {
        assertEquals(StepTier.UNDER, stepTier(null, 6_000))
        assertEquals(StepTier.UNDER, stepTier(0.0, 6_000))
        assertEquals(StepTier.UNDER, stepTier(Double.NaN, 6_000))
    }

    @Test fun a_goal_of_nothing_counts_as_one_step() {
        assertEquals(StepTier.UNDER, stepTier(0.0, 0))
        assertEquals(StepTier.GOLD, stepTier(2.0, 0))
        assertEquals(StepTier.DIAMOND, stepTier(2.5, 0))
        assertEquals(StepTier.MASTER, stepTier(3.0, 0))
    }

    @Test fun only_a_gold_diamond_or_master_day_is_ticked() {
        assertFalse(ticked(StepTier.UNDER))
        assertFalse(ticked(StepTier.BRONZE))
        assertFalse(ticked(StepTier.SILVER))
        assertTrue(ticked(StepTier.GOLD))
        assertTrue(ticked(StepTier.DIAMOND))
        assertTrue(ticked(StepTier.MASTER))
        // Just past the ring is bronze: coloured, not ticked.
        assertFalse(ticked(stepTier(6_100.0, 6_000)))
        assertTrue(ticked(stepTier(12_000.0, 6_000)))
    }

    @Test fun each_half_hour_takes_the_tier_the_day_had_reached_by_then() {
        assertEquals(
            listOf(StepTier.UNDER, StepTier.UNDER, StepTier.BRONZE, StepTier.SILVER, StepTier.SILVER, StepTier.GOLD, StepTier.DIAMOND, StepTier.MASTER),
            runningTiers(listOf(0, 4_000, 2_500, 3_000, 0, 3_000, 3_000, 3_000), 6_000),
        )
    }

    @Test fun the_ladder_climbs_half_a_goal_a_rung() {
        val rungs = StepTier.entries.drop(1).map { timesOf(it) }
        assertEquals(listOf(1.0, 1.5, 2.0, 2.5, 3.0), rungs)
    }

    @Test fun a_day_knows_how_far_the_next_tier_is() {
        assertEquals(ToNext(StepTier.BRONZE, 6_000), toNextTier(null, 6_000))
        assertEquals(ToNext(StepTier.BRONZE, 1), toNextTier(5_999.0, 6_000))
        assertEquals(ToNext(StepTier.SILVER, 3_000), toNextTier(6_000.0, 6_000))
        // 10,160 is silver; gold is at 12,000.
        assertEquals(ToNext(StepTier.GOLD, 1_840), toNextTier(10_160.0, 6_000))
        assertEquals(ToNext(StepTier.DIAMOND, 1), toNextTier(14_999.0, 6_000))
        assertEquals(ToNext(StepTier.MASTER, 3_000), toNextTier(15_000.0, 6_000))
        assertNull(toNextTier(18_000.0, 6_000))
        assertNull(toNextTier(52_000.0, 6_000))
    }

    @Test fun half_a_step_still_to_walk_rounds_up_to_one() {
        // Silver at 1.5 × 7,501 = 11,251.5: from 11,251 the day needs a whole step more.
        assertEquals(ToNext(StepTier.SILVER, 1), toNextTier(11_251.0, 7_501))
        assertEquals(ToNext(StepTier.GOLD, 3_751), toNextTier(11_251.5, 7_501))
    }

    @Test fun the_way_to_the_next_tier_reads_in_figures_and_never_names_a_tier() {
        assertEquals("1,840 to", toNextText(10_160.0, 6_000))
        assertEquals("6,000 to", toNextText(null, 6_000))
        assertEquals("3.2× goal", toNextText(19_480.0, 6_000))
        assertEquals("under goal", tierTimes(StepTier.UNDER))
        assertEquals("1× goal", tierTimes(StepTier.BRONZE))
        assertEquals("1.5× goal", tierTimes(StepTier.SILVER))
        assertEquals("2.5× goal", tierTimes(StepTier.DIAMOND))
        assertEquals("3× goal", tierTimes(StepTier.MASTER))
        val names = StepTier.entries.map { it.name.lowercase() }
        for (steps in listOf(null, 0.0, 5_000.0, 6_000.0, 9_500.0, 12_100.0, 15_000.0, 17_999.0, 18_000.0, 40_000.0)) {
            val said = (toNextText(steps, 6_000) + " " + tierTimes(stepTier(steps, 6_000))).lowercase()
            names.filter { it != "under" }.forEach { assertFalse("$steps says $it: $said", it in said) }
        }
    }
}
