package com.xern.xrnfit.data

/** The kilocalories the watch's calorie goal can be set to. */
val ENERGY_GOALS = 100..2000

/** Kilocalories from moving a step, when there are too few days of the watch's own to go by. */
const val ENERGY_PER_STEP = 0.04

/**
 * The watch's calorie goal: the owner's [set], else what walking [stepsGoal] burns at [perStep]
 * kilocalories a step ([energyPerStep]), to the nearest 10. Its calorie ring then fills with the
 * step ring, where it had Gadgetbridge's 350 kcal for everyone.
 */
fun energyGoalFor(set: Int?, stepsGoal: Int, perStep: Double?): Int {
    set?.let { return it.coerceIn(ENERGY_GOALS) }
    val rate = perStep?.takeIf { it.isFinite() && it > 0 } ?: ENERGY_PER_STEP
    return (Math.round(stepsGoal * rate / 10.0) * 10).toInt().coerceIn(ENERGY_GOALS)
}

/**
 * Kilocalories from moving per step over [days], going by the days with both and with a walk's
 * worth of steps (1,000 or more: a day the watch lay on a desk says nothing of a step's cost). Null
 * with fewer than 3 such days. Kept to 0.02..0.1, the span of people walking, so a garbled day
 * can't set a goal of 5 kcal or 5,000.
 */
fun energyPerStep(days: List<HealthDay>): Double? {
    val used = days.mapNotNull { d ->
        val steps = d.steps ?: return@mapNotNull null
        val kcal = d.activeEnergy ?: return@mapNotNull null
        (steps to kcal).takeIf { steps >= 1_000 && kcal > 0 && kcal.isFinite() }
    }
    if (used.size < 3) return null
    return (used.sumOf { it.second } / used.sumOf { it.first }).coerceIn(0.02, 0.1)
}
