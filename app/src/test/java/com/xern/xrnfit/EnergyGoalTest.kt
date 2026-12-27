package com.xern.xrnfit

import com.xern.xrnfit.data.HealthDay
import com.xern.xrnfit.data.energyGoalFor
import com.xern.xrnfit.data.energyPerStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The watch's calorie goal: the owner's, else what walking the steps goal burns. */
class EnergyGoalTest {
    private fun day(steps: Double?, kcal: Double?) = HealthDay("2026-03-01", steps = steps, activeEnergy = kcal)

    // It was Gadgetbridge's 350 kcal whatever the owner walked.
    @Test fun without_a_goal_set_it_follows_the_steps_goal() {
        assertEquals(320, energyGoalFor(null, 8_000, null))
        assertEquals(400, energyGoalFor(null, 10_000, null))
        assertEquals(450, energyGoalFor(null, 10_000, 0.045))
    }

    @Test fun a_goal_set_stands_whatever_the_steps() {
        assertEquals(600, energyGoalFor(600, 8_000, 0.05))
        assertEquals(2_000, energyGoalFor(9_000, 8_000, null))
    }

    @Test fun it_stays_within_what_can_be_set() {
        assertEquals(100, energyGoalFor(null, 1_000, 0.02))
        assertEquals(2_000, energyGoalFor(null, 50_000, 0.1))
        assertEquals(240, energyGoalFor(null, 6_000, Double.NaN))
    }

    @Test fun a_step_costs_what_the_days_with_both_say() {
        val days = listOf(day(8_000.0, 360.0), day(10_000.0, 420.0), day(6_000.0, 220.0))
        assertEquals(1_000.0 / 24_000.0, energyPerStep(days)!!, 1e-9)
    }

    @Test fun days_without_a_walk_or_a_figure_are_left_out() {
        val days = listOf(
            day(8_000.0, 360.0), day(10_000.0, 420.0), day(6_000.0, 220.0),
            day(400.0, 90.0), day(9_000.0, null), day(null, 300.0), day(7_000.0, 0.0),
        )
        assertEquals(1_000.0 / 24_000.0, energyPerStep(days)!!, 1e-9)
    }

    @Test fun under_three_days_says_nothing() {
        assertNull(energyPerStep(listOf(day(8_000.0, 360.0), day(10_000.0, 420.0))))
        assertNull(energyPerStep(emptyList()))
    }

    @Test fun a_garbled_day_cant_set_an_absurd_rate() {
        assertEquals(0.1, energyPerStep(List(3) { day(1_000.0, 5_000.0) })!!, 1e-9)
        assertEquals(0.02, energyPerStep(List(3) { day(30_000.0, 1.0) })!!, 1e-9)
    }
}
