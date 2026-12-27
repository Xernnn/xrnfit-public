package com.xern.xrnfit.data

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlinx.coroutines.CancellationException
import kotlin.math.max
import kotlin.math.min

// What the history pages work out from the hub's days and samples. Pure, so it's tested on the JVM.

/** A low, mean and high: a slot's readings, a day's spread, or a month of days. */
data class Spread3(val min: Double, val avg: Double, val max: Double)

fun Spread.toSpread3(): Spread3? {
    val avg = avg ?: return null
    return Spread3(min ?: avg, avg, max ?: avg)
}

fun HeartDay.toSpread3(): Spread3? {
    val avg = avg ?: return null
    return Spread3(min ?: avg, avg, max ?: avg)
}

/**
 * Which of [slots] equal parts of [day]'s clock [t] is in, or null when it's on another day. By the
 * clock, not by the time since midnight: the day daylight saving starts has 23 hours and the day it
 * ends 25, and counting from midnight put everything after the change an hour out (and in April left
 * the day's last hour off the chart).
 */
fun clockSlot(t: Long, day: LocalDate, zone: ZoneId, slots: Int): Int? {
    val local = Instant.ofEpochMilli(t).atZone(zone)
    if (local.toLocalDate() != day) return null
    return (local.toLocalTime().toSecondOfDay().toLong() * slots / 86_400L).toInt()
}

/** Where [t] is on [day]'s clock, 0 at midnight to 1 at the next ([clockSlot]); 0 before the day, 1 after it. */
fun clockShare(t: Long, day: LocalDate, zone: ZoneId): Float {
    val local = Instant.ofEpochMilli(t).atZone(zone)
    val date = local.toLocalDate()
    return when {
        date.isBefore(day) -> 0f
        date.isAfter(day) -> 1f
        else -> local.toLocalTime().toSecondOfDay() / 86_400f
    }
}

/**
 * Each of [slots] equal slots of [day]'s clock: the lowest, mean and highest reading in it, or null
 * for a slot without one. Readings on other days are left out.
 */
fun slotSpreads(samples: List<Pair<Long, Double>>, day: LocalDate, zone: ZoneId = ZoneId.systemDefault(), slots: Int = 48): List<Spread3?> {
    val sums = DoubleArray(slots)
    val counts = IntArray(slots)
    val lows = DoubleArray(slots) { Double.MAX_VALUE }
    val highs = DoubleArray(slots) { -Double.MAX_VALUE }
    for ((t, v) in samples) {
        val slot = clockSlot(t, day, zone, slots) ?: continue
        sums[slot] += v
        counts[slot] += 1
        lows[slot] = min(lows[slot], v)
        highs[slot] = max(highs[slot], v)
    }
    return (0 until slots).map { i -> if (counts[i] == 0) null else Spread3(lows[i], sums[i] / counts[i], highs[i]) }
}

/** Several spreads as one: the lowest low, the mean of the means (each day counts once), the highest high. */
fun merged(spreads: List<Spread3?>): Spread3? {
    val seen = spreads.filterNotNull()
    if (seen.isEmpty()) return null
    return Spread3(seen.minOf { it.min }, seen.map { it.avg }.average(), seen.maxOf { it.max })
}

/** Every date from [from] to [to], both included. */
fun datesFrom(from: LocalDate, to: LocalDate): List<LocalDate> =
    if (to.isBefore(from)) emptyList() else (0..ChronoUnit.DAYS.between(from, to)).map { from.plusDays(it) }

/** The months [from] to [to] cover, in order, each with its dates. */
fun monthsOf(from: LocalDate, to: LocalDate): List<Pair<YearMonth, List<LocalDate>>> =
    datesFrom(from, to).groupBy { YearMonth.from(it) }.toList()

/**
 * Calendar years from the year of [first] to the year of [today], each from 1 January (or [first]'s
 * year start) to 31 December, the last cut at [today]. A year is at most 366 days, within the hub's
 * 400 a request, and the same year always gives the same request, so it's fetched once.
 */
fun yearSpans(first: LocalDate, today: LocalDate): List<Pair<LocalDate, LocalDate>> =
    (first.year..today.year).map { y ->
        val from = LocalDate.of(y, 1, 1)
        from to minOf(LocalDate.of(y, 12, 31), today)
    }

/**
 * Every day [paths] (a year each, [yearSpans]) hold, in order, each year asked for through [fetch];
 * one that fails gives its last answer ([kept]) instead, and the failure's message comes back beside
 * the days. [force] (a pull) has every year asked for again, past ones too: a past year can change on
 * the hub by other ways than this phone's uploads (the laptop's history import, a deletion there).
 */
suspend fun daysOfYears(
    paths: List<String>,
    force: Boolean,
    fetch: suspend (path: String, force: Boolean) -> DaysDoc,
    kept: suspend (path: String) -> DaysDoc?,
): Pair<List<HealthDay>, String?> {
    val got = ArrayList<HealthDay>()
    var failed: String? = null
    for (path in paths) {
        val doc = try {
            fetch(path, force)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = e.message
            kept(path)
        }
        doc?.let { got += it.days }
    }
    return got to failed
}

/** One tier of readings: values from the tier before up to, not including, [below]. */
data class Tier(val label: String, val below: Double)

/** Which tier [value] is in: the first whose [Tier.below] is above it, else the last. */
fun tierOf(value: Double, tiers: List<Tier>): Int = tiers.indexOfFirst { value < it.below }.let { if (it < 0) tiers.lastIndex else it }

/** How many of [values] fall in each tier. */
fun tierCounts(values: List<Double>, tiers: List<Tier>): IntArray {
    val out = IntArray(tiers.size)
    for (v in values) out[tierOf(v, tiers)] += 1
    return out
}

/** Blood oxygen: 95 and over is normal, 90 to 94 a little low, under 90 low. Lowest tier first. */
val SPO2_TIERS = listOf(Tier("Low", 90.0), Tier("A little low", 95.0), Tier("Normal", 101.0))

/** The watch's stress bands. */
val STRESS_TIERS = listOf(Tier("Relaxed", 40.0), Tier("Mild", 60.0), Tier("Moderate", 80.0), Tier("High", 101.0))

/** Each sleep's start and end in epoch ms: the night and any nap, in the hub's order. */
fun sleepSpans(sessions: List<SleepSession>): List<Pair<Long, Long>> = sessions.mapNotNull { s ->
    val a = epochOf(s.start) ?: return@mapNotNull null
    val b = epochOf(s.end) ?: return@mapNotNull null
    if (b > a) a to b else null
}

/** Each sleep that falls on [day], as shares of its clock (0 to 1, [clockShare]), for shading a chart. */
fun sleepShares(sessions: List<SleepSession>, day: LocalDate, zone: ZoneId = ZoneId.systemDefault()): List<ClosedFloatingPointRange<Float>> =
    sleepSpans(sessions).map { (a, b) -> clockShare(a, day, zone)..clockShare(b, day, zone) }
        .filter { it.endInclusive > it.start }

/**
 * The sleeps a day at a time, oldest day first: each day's (the day it ended on, as the hub files it)
 * night and naps, oldest first.
 */
fun sleepDays(sessions: List<SleepSession>): List<List<SleepSession>> =
    sessions.groupBy { it.day }.toSortedMap().values.map { sleeps -> sleeps.sortedBy { epochOf(it.start) ?: 0L } }

/** A day's night: the longest of its sleeps. The others are naps. */
fun nightOf(sleeps: List<SleepSession>): SleepSession? = sleeps.maxByOrNull { it.minutes }

/** A sleep this long counts as a night whenever it starts. */
const val NIGHT_MINUTES = 180.0

/**
 * A day's night for the bedtime figures (regularity): its longest sleep, if that looks like a night,
 * three hours or more, or starting between 18:00 and 06:00. A day the watch caught only a nap has
 * none, so a 14:00 "bedtime" doesn't spread the usual one by hours.
 */
fun bedtimeNightOf(sleeps: List<SleepSession>, zone: ZoneId = ZoneId.systemDefault()): SleepSession? =
    nightOf(sleeps)?.takeIf { s ->
        s.minutes >= NIGHT_MINUTES || epochOf(s.start)?.let { Instant.ofEpochMilli(it).atZone(zone).hour.let { h -> h >= 18 || h < 6 } } == true
    }

/** Minutes asleep in all of a day's sleeps, the night and the naps; null without any. */
fun asleepIn(sleeps: List<SleepSession>): Double? = sleeps.takeIf { it.isNotEmpty() }?.sumOf { it.minutes }

/**
 * Which of [arcs] (minutes after midnight, from and to, round the clock) a tap at [minute] lands on,
 * counting [slack] minutes past either end so a short nap is easy to hit; where two reach it, the one
 * whose middle is nearer. Null for none.
 */
fun arcAt(minute: Int, arcs: List<Pair<Int, Int>>, slack: Int): Int? {
    fun apart(a: Int, b: Int) = Math.floorMod(a - b, 1440).let { min(it, 1440 - it) }
    return arcs.indices.filter { i ->
        val (from, to) = arcs[i]
        Math.floorMod(minute - from + slack, 1440) <= Math.floorMod(to - from, 1440) + 2 * slack
    }.minByOrNull { i ->
        val (from, to) = arcs[i]
        apart(minute, from + Math.floorMod(to - from, 1440) / 2)
    }
}

/**
 * Readings split by whether they fell in one of [nights] (epoch ms start to end): (asleep, awake).
 */
fun splitByNight(samples: List<Pair<Long, Double>>, nights: List<Pair<Long, Long>>): Pair<List<Double>, List<Double>> {
    val asleep = ArrayList<Double>()
    val awake = ArrayList<Double>()
    for ((t, v) in samples) if (nights.any { t >= it.first && t < it.second }) asleep += v else awake += v
    return asleep to awake
}

/** The best and the total of a run of daily amounts, and how often the goal was met. */
data class Records(
    val best: Pair<LocalDate, Double>?,
    val total: Double,
    /** Days with a figure. */
    val counted: Int,
    val onGoal: Int,
    /** Most days in a row on the goal; a day without a figure breaks a run. */
    val longestRun: Int,
    /** Days in a row on the goal up to the last day with a figure. */
    val currentRun: Int,
) {
    val average: Double? get() = if (counted == 0) null else total / counted
}

fun records(days: List<Pair<LocalDate, Double?>>, goal: Double?): Records {
    var best: Pair<LocalDate, Double>? = null
    var total = 0.0
    var counted = 0
    var onGoal = 0
    var run = 0
    var longest = 0
    for ((date, v) in days.sortedBy { it.first }) {
        if (v == null || v <= 0) {
            run = 0
            continue
        }
        total += v
        counted += 1
        if (best == null || v > best.second) best = date to v
        if (goal != null && v >= goal) {
            onGoal += 1
            run += 1
            longest = max(longest, run)
        } else {
            run = 0
        }
    }
    return Records(best, total, counted, onGoal, longest, run)
}

/**
 * A run of days by step tier: how many days reached each tier ([counts], by [StepTier.ordinal]; a day
 * under the goal counts as [StepTier.UNDER], a day without a figure not at all), the period's own
 * tier from its average day (its total against the goal times the days with a figure), and its best day.
 */
data class TierTally(val counts: List<Int>, val average: Double?, val tier: StepTier, val best: Pair<LocalDate, Double>?) {
    fun of(tier: StepTier): Int = counts[tier.ordinal]

    /** Days with a figure. */
    val days: Int get() = counts.sum()
}

fun tierTally(days: List<Pair<LocalDate, Double?>>, goal: Int): TierTally {
    val seen = days.mapNotNull { (d, v) -> v?.takeIf { it.isFinite() && it > 0 }?.let { d to it } }
    val counts = IntArray(StepTier.entries.size)
    seen.forEach { counts[stepTier(it.second, goal).ordinal] += 1 }
    val average = seen.takeIf { it.isNotEmpty() }?.map { it.second }?.average()
    return TierTally(counts.toList(), average, average?.let { stepTier(it, goal) } ?: StepTier.UNDER, seen.maxByOrNull { it.second })
}

/**
 * Days in a row on the steps goal up to [day], the current streak beside the steps ring. [day]
 * counts once it's on the goal; while it's [today] and not there yet, the run up to the day before
 * stands, as the day isn't over (so the streak doesn't drop to 0 every morning, as
 * [Records.currentRun] would). A day missing from [steps] or without a figure breaks the run, as a
 * day short of the goal does.
 */
fun streak(steps: Map<LocalDate, Double?>, goal: Int, day: LocalDate, today: LocalDate): Int {
    fun onGoal(d: LocalDate) = stepTier(steps[d], goal) != StepTier.UNDER
    var d = if (!onGoal(day) && day == today) day.minusDays(1) else day
    var run = 0
    while (onGoal(d)) {
        run += 1
        d = d.minusDays(1)
    }
    return run
}

/** The mean of each month's days that have a figure, or null for a month without any. */
fun monthlyMeans(days: List<Pair<LocalDate, Double?>>): List<Pair<YearMonth, Double?>> =
    days.groupBy { YearMonth.from(it.first) }.toSortedMap().map { (m, ds) ->
        m to ds.mapNotNull { it.second?.takeIf { v -> v > 0 } }.takeIf { it.isNotEmpty() }?.average()
    }

/** The last 7 days against the 28 before them, each the mean of the days with a figure. */
data class Trend(val recent: Double?, val before: Double?) {
    /** recent − before, or null when either is missing. */
    val change: Double? get() = if (recent == null || before == null) null else recent - before

    /** The change as a share of before. */
    val share: Double? get() = change?.let { c -> before?.takeIf { it != 0.0 }?.let { c / it } }
}

fun trendOf(values: List<Pair<LocalDate, Double?>>, today: LocalDate): Trend {
    val recentFrom = today.minusDays(6)
    val beforeFrom = today.minusDays(34)
    val recent = values.filter { !it.first.isBefore(recentFrom) && !it.first.isAfter(today) }.mapNotNull { it.second }
    val before = values.filter { !it.first.isBefore(beforeFrom) && it.first.isBefore(recentFrom) }.mapNotNull { it.second }
    return Trend(recent.takeIf { it.isNotEmpty() }?.average(), before.takeIf { it.isNotEmpty() }?.average())
}

/** For a weight: the latest figure, against the latest at least 28 days earlier (or the earliest there is). */
fun latestAgainst(values: List<Pair<LocalDate, Double?>>, today: LocalDate): Trend {
    val seen = values.filter { it.second != null && !it.first.isAfter(today) }.sortedBy { it.first }
    val latest = seen.lastOrNull() ?: return Trend(null, null)
    val cut = latest.first.minusDays(28)
    val before = seen.lastOrNull { !it.first.isAfter(cut) } ?: seen.firstOrNull()?.takeIf { it !== latest }
    return Trend(latest.second, before?.second)
}

/** Each count's share in whole percent, adding up to 100 (the largest remainders round up). */
fun wholeShares(counts: IntArray): IntArray {
    val total = counts.sum()
    if (total == 0) return IntArray(counts.size)
    val exact = counts.map { it * 100.0 / total }
    val out = exact.map { it.toInt() }.toIntArray()
    val short = 100 - out.sum()
    exact.indices.sortedByDescending { exact[it] - out[it] }.take(short).forEach { out[it] += 1 }
    return out
}


// ---- leaderboards ---------------------------------------------------------------------------------

/** The [n] highest days, highest first; of two equal days the earlier ranks higher. */
fun topDays(days: List<Pair<LocalDate, Double?>>, n: Int = 10): List<Pair<LocalDate, Double>> =
    days.mapNotNull { (d, v) -> v?.takeIf { it.isFinite() && it > 0 }?.let { d to it } }
        .sortedWith(compareByDescending<Pair<LocalDate, Double>> { it.second }.thenBy { it.first })
        .take(n)

/** Fewest days with a figure a month needs to be ranked, so a month of two big days can't top it. */
const val LEAST_DAYS_A_MONTH = 7

/** Fewest days with a figure a year needs to be ranked. */
const val LEAST_DAYS_A_YEAR = 30

/** The [n] months with the highest average day, highest first; a month needs [least] days with a figure. */
fun topMonths(days: List<Pair<LocalDate, Double?>>, n: Int = 10, least: Int = LEAST_DAYS_A_MONTH): List<Pair<YearMonth, Double>> =
    ranked(days, n, least) { YearMonth.from(it) }

/** The [n] years with the highest average day, highest first; a year needs [least] days with a figure. */
fun topYears(days: List<Pair<LocalDate, Double?>>, n: Int = 10, least: Int = LEAST_DAYS_A_YEAR): List<Pair<Int, Double>> =
    ranked(days, n, least) { it.year }

private fun <K : Comparable<K>> ranked(days: List<Pair<LocalDate, Double?>>, n: Int, least: Int, key: (LocalDate) -> K): List<Pair<K, Double>> =
    days.mapNotNull { (d, v) -> v?.takeIf { it.isFinite() && it > 0 }?.let { d to it } }
        .groupBy { key(it.first) }
        .filterValues { it.size >= least }
        .map { (k, ds) -> k to ds.map { it.second }.average() }
        .sortedWith(compareByDescending<Pair<K, Double>> { it.second }.thenBy { it.first })
        .take(n)
