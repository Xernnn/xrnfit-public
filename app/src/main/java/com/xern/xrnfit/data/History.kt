package com.xern.xrnfit.data

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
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
 * Each of [slots] equal slots of the day from [dayStart]: the lowest, mean and highest reading in it,
 * or null for a slot without one. Readings before [dayStart] or after the day are left out.
 */
fun slotSpreads(samples: List<Pair<Long, Double>>, dayStart: Long, slots: Int = 48): List<Spread3?> {
    val width = DAY_MS / slots
    val sums = DoubleArray(slots)
    val counts = IntArray(slots)
    val lows = DoubleArray(slots) { Double.MAX_VALUE }
    val highs = DoubleArray(slots) { -Double.MAX_VALUE }
    for ((t, v) in samples) {
        if (t < dayStart) continue
        val slot = ((t - dayStart) / width).toInt()
        if (slot !in 0 until slots) continue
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

/** Each sleep that falls on the day from [dayStart], as shares of the day (0 to 1), for shading a chart. */
fun sleepShares(sessions: List<SleepSession>, dayStart: Long): List<ClosedFloatingPointRange<Float>> =
    sleepSpans(sessions).map { (a, b) -> along(a, dayStart, dayStart + DAY_MS)..along(b, dayStart, dayStart + DAY_MS) }
        .filter { it.endInclusive > it.start }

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

private const val DAY_MS = 86_400_000L
