package com.xern.xrnfit

import com.xern.xrnfit.data.StepTier
import com.xern.xrnfit.data.runningTiers
import com.xern.xrnfit.data.stepTier
import com.xern.xrnfit.data.ticked
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Blue short of the goal, bronze past it, silver at one and a half times it, gold at twice it. */
class StepTierTest {
    @Test fun a_day_is_blue_until_the_goal_then_bronze_silver_and_gold() {
        assertEquals(StepTier.UNDER, stepTier(5_999.0, 6_000))
        assertEquals(StepTier.BRONZE, stepTier(6_000.0, 6_000))
        assertEquals(StepTier.BRONZE, stepTier(8_999.0, 6_000))
        assertEquals(StepTier.SILVER, stepTier(9_000.0, 6_000))
        assertEquals(StepTier.SILVER, stepTier(11_999.0, 6_000))
        assertEquals(StepTier.GOLD, stepTier(12_000.0, 6_000))
        assertEquals(StepTier.GOLD, stepTier(40_000.0, 6_000))
    }

    @Test fun one_and_a_half_and_twice_an_odd_goal_are_still_exact() {
        assertEquals(StepTier.BRONZE, stepTier(11_251.0, 7_501))
        assertEquals(StepTier.SILVER, stepTier(11_251.5, 7_501))
        assertEquals(StepTier.SILVER, stepTier(15_001.0, 7_501))
        assertEquals(StepTier.GOLD, stepTier(15_002.0, 7_501))
    }

    @Test fun no_steps_or_no_figure_is_short_of_the_goal() {
        assertEquals(StepTier.UNDER, stepTier(null, 6_000))
        assertEquals(StepTier.UNDER, stepTier(0.0, 6_000))
        assertEquals(StepTier.UNDER, stepTier(Double.NaN, 6_000))
    }

    @Test fun a_goal_of_nothing_counts_as_one_step() {
        assertEquals(StepTier.UNDER, stepTier(0.0, 0))
        assertEquals(StepTier.GOLD, stepTier(2.0, 0))
    }

    @Test fun only_a_gold_day_is_ticked() {
        assertFalse(ticked(StepTier.UNDER))
        assertFalse(ticked(StepTier.BRONZE))
        assertFalse(ticked(StepTier.SILVER))
        assertTrue(ticked(StepTier.GOLD))
        // Just past the ring is bronze: coloured, not ticked.
        assertFalse(ticked(stepTier(6_100.0, 6_000)))
        assertTrue(ticked(stepTier(12_000.0, 6_000)))
    }

    @Test fun each_half_hour_takes_the_tier_the_day_had_reached_by_then() {
        assertEquals(
            listOf(StepTier.UNDER, StepTier.UNDER, StepTier.BRONZE, StepTier.SILVER, StepTier.SILVER, StepTier.GOLD),
            runningTiers(listOf(0, 4_000, 2_500, 3_000, 0, 3_000), 6_000),
        )
    }
}
