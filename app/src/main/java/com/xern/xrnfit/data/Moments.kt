/*
 * The moments xrnfit marks without being opened: a day reaching a new colour, a day entering the top
 * 10 or beating the best, the week's and the year's recaps, and the goal the watch counts toward.
 * Pure figures, so they can be tested on the JVM; sync/Moments.kt fetches and posts.
 */
package com.xern.xrnfit.data

import java.time.DayOfWeek
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import kotlin.math.ceil

// ---- record alerts ------------------------------------------------------------------------------

enum class MomentKind { COLOUR, TOP, BEST }

/** One alert: what it marks, the day's tier (its colour), its steps, and its place for [MomentKind.TOP]. */
data class Moment(val kind: MomentKind, val tier: StepTier, val steps: Long, val place: Int? = null)

/** What was already marked on [day]: the tiers reached, whether it entered the top 10, whether it beat the best. */
@Serializable
data class Marked(val day: String = "", val tiers: Set<StepTier> = emptySet(), val top: Boolean = false, val best: Boolean = false)

/** Fewest days ranked before a place among them means anything: with less history every day is "top 10". */
const val LEAST_RANKED = 10

/**
 * The alerts due for [day]'s [steps] so far, and what is marked after them. [top] is the ten best
 * days before [day], highest first ([day] itself is left out if it is there).
 *
 * - A new colour once a day each. When an hour took the day past two of them, only the higher is sent.
 * - Entering the top 10, once a day, with its place.
 * - Beating the best day, once a day; it stands in for the top-10 alert when both come at once.
 */
fun momentsDue(day: LocalDate, steps: Double?, goal: Int, top: List<Pair<LocalDate, Double>>, marked: Marked): Pair<List<Moment>, Marked> {
    var m = if (marked.day == day.toString()) marked else Marked(day.toString())
    val s = steps?.takeIf { it.isFinite() && it > 0 } ?: return emptyList<Moment>() to m
    val out = ArrayList<Moment>()
    val tier = stepTier(s, goal)
    val whole = s.toLong()
    if (tier != StepTier.UNDER && tier !in m.tiers) {
        out += Moment(MomentKind.COLOUR, tier, whole)
        m = m.copy(tiers = m.tiers + StepTier.entries.filter { it != StepTier.UNDER && it <= tier })
    }
    val before = top.filter { it.first != day }.sortedByDescending { it.second }
    if (before.size >= LEAST_RANKED) {
        if (s > before.first().second) {
            if (!m.best) out += Moment(MomentKind.BEST, tier, whole, 1)
            m = m.copy(best = true, top = true)
        } else {
            // An equal day already there ranks higher: it came first.
            val place = before.count { it.second >= s } + 1
            if (place <= 10 && !m.top) {
                out += Moment(MomentKind.TOP, tier, whole, place)
                m = m.copy(top = true)
            }
        }
    }
    return out to m
}

// ---- recaps -------------------------------------------------------------------------------------

/** From this hour on the recap's day, it is due. */
const val RECAP_HOUR = 20

/** The Monday of the week whose recap is due at [now] (Sunday from 20:00), or null when none is. */
fun weekRecapDue(now: LocalDateTime, lastSent: String?): LocalDate? {
    if (now.dayOfWeek != DayOfWeek.SUNDAY || now.hour < RECAP_HOUR) return null
    val monday = now.toLocalDate().minusDays(6)
    return monday.takeIf { it.toString() != lastSent }
}

/** The year whose recap is due at [now] (31 December from 20:00), or null when none is. */
fun yearRecapDue(now: LocalDateTime, lastSent: Int?): Int? {
    if (now.monthValue != 12 || now.dayOfMonth != 31 || now.hour < RECAP_HOUR) return null
    return now.year.takeIf { it != lastSent }
}

/** A week (or a year) in steps: its tiers, best day, average day, and the change from the one before as a share. */
data class Recap(val tally: TierTally, val best: Pair<LocalDate, Double>?, val average: Double?, val total: Double, val change: Double?)

fun recapOf(days: List<Pair<LocalDate, Double?>>, before: List<Pair<LocalDate, Double?>>, goal: Int): Recap {
    val tally = tierTally(days, goal)
    val prior = tierTally(before, goal).average
    val change = if (tally.average != null && prior != null && prior > 0) (tally.average - prior) / prior else null
    val total = days.sumOf { it.second?.takeIf { v -> v.isFinite() && v > 0 } ?: 0.0 }
    return Recap(tally, tally.best, tally.average, total, change)
}

/** A whole year in steps, for its recap page. */
data class YearRecap(
    val year: Int,
    val recap: Recap,
    val bestMonth: Pair<YearMonth, Double>?,
    /** Each colour's longest run inside the year, 1× first. */
    val runs: List<TierRun>,
)

fun yearRecap(days: List<Pair<LocalDate, Double?>>, before: List<Pair<LocalDate, Double?>>, goal: Int, year: Int): YearRecap {
    val inYear = days.filter { it.first.year == year }
    val lastYear = before.filter { it.first.year == year - 1 }
    val steps = inYear.associate { it.first to it.second }
    val end = inYear.maxOfOrNull { it.first } ?: LocalDate.of(year, 12, 31)
    return YearRecap(year, recapOf(inYear, lastYear, goal), topMonths(inYear, 1).firstOrNull(), tierStreaks(steps, goal, end))
}

// ---- a streak for each colour -------------------------------------------------------------------

/** Days in a row at [tier] or higher: the run up to now, and the longest. */
data class TierRun(val tier: StepTier, val current: Int, val longest: Int)

/**
 * For each colour from 1× to 3×, the days in a row at it or higher. The current run ends at [today]
 * once today is there, else at the day before, as [streak] counts: an unfinished today doesn't break
 * it. A day missing from [steps] breaks a run, as a day short of the colour does.
 */
fun tierStreaks(steps: Map<LocalDate, Double?>, goal: Int, today: LocalDate): List<TierRun> {
    val dates = steps.keys.filter { it <= today }.sorted()
    return StepTier.entries.filter { it != StepTier.UNDER }.map { t ->
        fun at(d: LocalDate) = stepTier(steps[d], goal) >= t
        var d = if (!at(today)) today.minusDays(1) else today
        var current = 0
        while (at(d)) {
            current += 1
            d = d.minusDays(1)
        }
        var longest = 0
        var run = 0
        var last: LocalDate? = null
        for (date in dates) {
            run = if (at(date)) (if (last != null && last.plusDays(1) == date && run > 0) run + 1 else 1) else 0
            last = date
            longest = maxOf(longest, run)
        }
        TierRun(t, current, maxOf(longest, current))
    }
}

// ---- the goal the watch counts toward -----------------------------------------------------------

/**
 * The steps goal to give the watch for a day of [steps] so far. With [nextColour], the next colour's
 * start ([goal] at first, 1.5× once there, up to 3×, which stays), so the watch's own step ring counts
 * to it and its goal buzz comes at each colour; otherwise the [goal] itself.
 */
fun watchGoal(steps: Double?, goal: Int, nextColour: Boolean): Int {
    val g = goal.coerceAtLeast(1)
    if (!nextColour) return g
    val next = toNextTier(steps, g)?.tier ?: StepTier.MASTER
    return ceil(timesOf(next) * g).toInt()
}

// ---- what an alert says ---------------------------------------------------------------------------

/** A tier as goals, short: "2×", "1.5×"; nothing under the goal. */
fun timesShort(tier: StepTier): String =
    if (tier == StepTier.UNDER) "" else "${String.format(java.util.Locale.ENGLISH, "%.1f", timesOf(tier)).removeSuffix(".0")}×"

/** An alert's title and text: the day's steps, then "2×", "#4" or "Best". Figures only. */
fun momentText(m: Moment): Pair<String, String> = count(m.steps.toDouble()) to when (m.kind) {
    MomentKind.COLOUR -> timesShort(m.tier)
    MomentKind.TOP -> "#${m.place}"
    MomentKind.BEST -> "Best"
}

private val DAY_MONTH = java.time.format.DateTimeFormatter.ofPattern("d MMM", java.util.Locale.ENGLISH)

/** A week's name in a recap: "7–13 Dec", or "29 Dec – 4 Jan" across months. */
fun weekSpan(monday: LocalDate): String {
    val sunday = monday.plusDays(6)
    return if (monday.month == sunday.month) "${monday.dayOfMonth}–${sunday.format(DAY_MONTH)}" else "${monday.format(DAY_MONTH)} – ${sunday.format(DAY_MONTH)}"
}

/** The longest run of days at [tier] or higher in [days], first and last day; the earliest when two are as long. */
fun longestSpan(days: List<Pair<LocalDate, Double?>>, goal: Int, tier: StepTier = StepTier.BRONZE): Pair<LocalDate, LocalDate>? {
    var best: Pair<LocalDate, LocalDate>? = null
    var bestLength = 0L
    var start: LocalDate? = null
    var last: LocalDate? = null
    for ((d, v) in days.sortedBy { it.first }) {
        val at = stepTier(v, goal) >= tier
        if (at && start != null && last != null && last.plusDays(1) == d) {
            last = d
        } else if (at) {
            start = d
            last = d
        } else {
            start = null
            last = null
        }
        if (start != null && last != null) {
            val length = last.toEpochDay() - start.toEpochDay() + 1
            if (length > bestLength) {
                bestLength = length
                best = start to last
            }
        }
    }
    return best
}
