/*
 * Figures the screens work out from what the hub sends, kept apart from Android so they can be
 * tested on the JVM. None of them is a standard: the sleep score, active minutes and walks are
 * xrnfit's own definitions, written down here.
 */
package com.xern.xrnfit.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val MINUTE_MS = 60_000L
private const val DAY_MIN = 1440

// ---- rings ----------------------------------------------------------------------------------------

/** A goal ring past 100% laps: [laps] full turns, then [rest] of the next (0 ≤ rest < 1). */
data class Laps(val laps: Int, val rest: Float)

fun lapsOf(fraction: Double): Laps {
    if (!fraction.isFinite() || fraction <= 0) return Laps(0, 0f)
    val laps = fraction.toInt()
    return Laps(laps, (fraction - laps).toFloat())
}

/**
 * How a day's steps stand against the goal: short of it, past it (bronze), one and a half times it
 * (silver), twice it (gold), two and a half times it (diamond), or three times it (master). Every
 * steps ring and bar takes its colour from this.
 */
enum class StepTier { UNDER, BRONZE, SILVER, GOLD, DIAMOND, MASTER }

/** Silver from one and a half times the goal. */
const val SILVER_TIMES = 1.5

/** Gold from twice the goal. */
const val GOLD_TIMES = 2.0

/** Diamond from two and a half times the goal. */
const val DIAMOND_TIMES = 2.5

/** Master from three times the goal: the ladder's next half-goal rung after diamond. */
const val MASTER_TIMES = 3.0

/** How many goals a tier starts at: 0 for under the goal, 1 for bronze, up to 3 for master. */
fun timesOf(tier: StepTier): Double = when (tier) {
    StepTier.UNDER -> 0.0
    StepTier.BRONZE -> 1.0
    StepTier.SILVER -> SILVER_TIMES
    StepTier.GOLD -> GOLD_TIMES
    StepTier.DIAMOND -> DIAMOND_TIMES
    StepTier.MASTER -> MASTER_TIMES
}

fun stepTier(steps: Double?, goal: Int): StepTier {
    val s = steps?.takeIf { it.isFinite() } ?: return StepTier.UNDER
    val g = goal.coerceAtLeast(1).toDouble()
    return when {
        s >= MASTER_TIMES * g -> StepTier.MASTER
        s >= DIAMOND_TIMES * g -> StepTier.DIAMOND
        s >= GOLD_TIMES * g -> StepTier.GOLD
        s >= SILVER_TIMES * g -> StepTier.SILVER
        s >= g -> StepTier.BRONZE
        else -> StepTier.UNDER
    }
}

/** The tier above a day's, and the whole steps still to walk to reach it. */
data class ToNext(val tier: StepTier, val steps: Long)

/** What a day of [steps] still needs for the next tier; null once it is master. */
fun toNextTier(steps: Double?, goal: Int): ToNext? {
    val s = steps?.takeIf { it.isFinite() && it > 0 } ?: 0.0
    val now = stepTier(s, goal)
    if (now == StepTier.MASTER) return null
    val next = StepTier.entries[now.ordinal + 1]
    val need = kotlin.math.ceil(timesOf(next) * goal.coerceAtLeast(1) - s).toLong().coerceAtLeast(1)
    return ToNext(next, need)
}

/** How many goals a tier starts at, as the screens say it in place of a name: "2× goal", "1.5× goal"; under it, "under goal". */
fun tierTimes(tier: StepTier): String =
    if (tier == StepTier.UNDER) "under goal" else "${String.format(java.util.Locale.ENGLISH, "%.1f", timesOf(tier)).removeSuffix(".0")}× goal"

/**
 * What a day (or an average day) of [steps] still needs, without naming the tier: "1,840 to", and the
 * screen puts the next tier's medal after it. A master day, with no tier above, says how many goals it
 * walked: "3.2× goal". Tiers are shown by colour only, never by name.
 */
fun toNextText(steps: Double?, goal: Int): String {
    val next = toNextTier(steps, goal) ?: return String.format(java.util.Locale.ENGLISH, "%.1f× goal", (steps ?: 0.0) / goal.coerceAtLeast(1))
    return "${count(next.steps.toDouble())} to"
}

/** Only a gold, diamond or master day gets a tick, on a ring or over a bar; bronze and silver show their colour alone. */
fun ticked(tier: StepTier): Boolean = tier >= StepTier.GOLD

/** The tier a day had reached by the end of each slot, from its steps so far: where the goal fell. */
fun runningTiers(slots: List<Long>, goal: Int): List<StepTier> {
    var total = 0.0
    return slots.map {
        total += it
        stepTier(total, goal)
    }
}

// ---- steps ----------------------------------------------------------------------------------------

/** Brisk walking or more: a minute with at least this many steps counts as active. */
const val ACTIVE_STEPS_A_MINUTE = 100

/** One minute's steps: [at] is the minute's start in epoch ms. */
data class StepMinute(val at: Long, val steps: Long)

fun activeMinutes(minutes: List<StepMinute>): Int = minutes.count { it.steps >= ACTIVE_STEPS_A_MINUTE }

data class Walk(val start: Long, val end: Long, val steps: Long) {
    val minutes: Int get() = ((end - start) / MINUTE_MS).toInt()
}

/**
 * Walks: at least [shortest] minutes of [cadence] steps a minute or more, allowing pauses of up to
 * [pause] minutes (a crossing, a door) inside one walk.
 */
fun walks(minutes: List<StepMinute>, cadence: Long = 60, shortest: Int = 10, pause: Int = 2): List<Walk> {
    val moving = minutes.filter { it.steps >= cadence }.sortedBy { it.at }
    val out = mutableListOf<Walk>()
    var start = -1L
    var last = -1L
    var steps = 0L
    fun close() {
        if (start >= 0 && (last + MINUTE_MS - start) / MINUTE_MS >= shortest) {
            val inside = minutes.filter { it.at in start..last }.sumOf { it.steps }
            out += Walk(start, last + MINUTE_MS, max(steps, inside))
        }
    }
    for (m in moving) {
        if (start >= 0 && m.at - last <= (pause + 1) * MINUTE_MS) {
            last = m.at
            steps += m.steps
        } else {
            close()
            start = m.at
            last = m.at
            steps = m.steps
        }
    }
    close()
    return out
}

/** Steps in each of [day]'s 48 half hours by the clock ([clockSlot]), from minute (or any finer-than-half-hour) buckets. */
fun halfHours(buckets: List<StepMinute>, day: LocalDate, zone: ZoneId = ZoneId.systemDefault()): LongArray {
    val out = LongArray(48)
    for (b in buckets) {
        val slot = clockSlot(b.at, day, zone, 48) ?: continue
        out[slot] += b.steps
    }
    return out
}

/**
 * Steps a usual day of the same weekday has by this time: the mean, over the same weekdays before
 * [today] in [buckets] (half-hour or finer), of their steps up to [now]'s time of day. Null without
 * at least [fewest] such days.
 */
fun usualByNow(buckets: List<StepMinute>, now: Long, zone: ZoneId, fewest: Int = 3): Double? {
    val nowAt = Instant.ofEpochMilli(now).atZone(zone)
    val today = nowAt.toLocalDate()
    val cutoff = nowAt.toLocalTime().toSecondOfDay()
    val byDay = buckets.groupBy { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() }
        .filterKeys { it.isBefore(today) && it.dayOfWeek == today.dayOfWeek }
    if (byDay.size < fewest) return null
    return byDay.values.map { day ->
        day.filter { Instant.ofEpochMilli(it.at).atZone(zone).toLocalTime().toSecondOfDay() < cutoff }.sumOf { it.steps }
    }.average()
}

// ---- heart rate -----------------------------------------------------------------------------------

/** Heart-rate zones as shares of the usual estimate of maximum heart rate, 220 − age. */
enum class Zone(val from: Double) { LIGHT(0.5), MODERATE(0.6), HARD(0.7), PEAK(0.85) }

fun maxHeartRate(age: Int): Int = 220 - age.coerceIn(5, 110)

/**
 * Time in each zone, in ms. A sample stands for the time until the next one, at most [longest]
 * (the watch measures every 10 minutes; a gap longer than that is time it didn't measure).
 */
fun zones(samples: List<Pair<Long, Double>>, age: Int, longest: Long = 10 * MINUTE_MS): Map<Zone, Long> {
    val top = maxHeartRate(age).toDouble()
    val sorted = samples.sortedBy { it.first }
    val out = Zone.entries.associateWith { 0L }.toMutableMap()
    sorted.forEachIndexed { i, (t, bpm) ->
        val next = sorted.getOrNull(i + 1)?.first ?: (t + longest)
        val zone = Zone.entries.lastOrNull { bpm >= it.from * top } ?: return@forEachIndexed
        out[zone] = out.getValue(zone) + min(next - t, longest)
    }
    return out
}

/** Each slot of [day]'s clock ([clockSlot]): its lowest and highest reading, for capsule charts; null for a slot without readings. */
fun slotRanges(samples: List<Pair<Long, Double>>, day: LocalDate, zone: ZoneId = ZoneId.systemDefault(), slots: Int = 48): List<Pair<Double, Double>?> {
    val out = MutableList<Pair<Double, Double>?>(slots) { null }
    for ((t, v) in samples) {
        val slot = clockSlot(t, day, zone, slots) ?: continue
        val r = out[slot]
        out[slot] = if (r == null) v to v else min(r.first, v) to max(r.second, v)
    }
    return out
}

// ---- sleep ----------------------------------------------------------------------------------------

data class SleepScore(val score: Int, val label: String)

private fun inRangeScore(share: Double, low: Double, high: Double, points: Double): Double = when {
    share < low -> points * share / low
    share > high -> points * max(0.0, 1 - (share - high) / (high - low))
    else -> points
}

/**
 * xrnfit's sleep score, 0–100: time asleep against the goal (50 points), deep sleep at 20–40% of
 * sleep (15), REM at 10–30% (15), being asleep for 85% or more of the time in bed (10), and little
 * time awake (10, gone after an hour awake). A night without stages is scored on the rest alone.
 */
fun sleepScore(asleepMin: Double, inBedMin: Double, deepMin: Double, remMin: Double, awakeMin: Double, goalMin: Int, staged: Boolean): SleepScore? {
    if (asleepMin <= 0 || inBedMin <= 0 || goalMin <= 0) return null
    val duration = 50 * min(1.0, asleepMin / goalMin)
    val efficiency = 10 * ((asleepMin / inBedMin - 0.7) / 0.15).coerceIn(0.0, 1.0)
    val awake = 10 * (1 - awakeMin / 60).coerceIn(0.0, 1.0)
    val score = if (staged) {
        duration + inRangeScore(deepMin / asleepMin, 0.2, 0.4, 15.0) + inRangeScore(remMin / asleepMin, 0.1, 0.3, 15.0) + efficiency + awake
    } else {
        (duration + efficiency + awake) / 70 * 100
    }
    val s = score.roundToInt().coerceIn(0, 100)
    return SleepScore(s, sleepLabel(s))
}

fun sleepLabel(score: Int): String = when {
    score < 60 -> "Poor"
    score < 75 -> "Fair"
    score < 90 -> "Good"
    else -> "Excellent"
}

/**
 * The usual of some clock times (minutes after midnight), as a median that knows 23:50 and 00:10
 * are 20 minutes apart: times are counted from noon, so a night's bedtimes don't split at midnight.
 */
fun usualClock(times: List<Int>): Int? {
    if (times.isEmpty()) return null
    val fromNoon = times.map { Math.floorMod(it - 720, DAY_MIN) }.sorted()
    val mid = fromNoon.size / 2
    val median = if (fromNoon.size % 2 == 1) fromNoon[mid] else (fromNoon[mid - 1] + fromNoon[mid]) / 2
    return Math.floorMod(median + 720, DAY_MIN)
}

/** [a] − [b] in minutes, the short way round the clock: 23:38 against 23:05 is +33. */
fun clockDiff(a: Int, b: Int): Int = Math.floorMod(a - b + 720, DAY_MIN) - 720

/**
 * How far some clock times (minutes after midnight) stray from their own average: the standard
 * deviation in minutes, Mi Fitness's "regularity" and the sleep-regularity studies' measure. The
 * average is taken round the clock, so 23:30 and 00:30 average to midnight and stray 30 minutes
 * each, and wake times around noon don't split either. Null with fewer than [MIN_NIGHTS] times.
 */
fun clockSpread(times: List<Int>): Int? {
    if (times.size < MIN_NIGHTS) return null
    val angles = times.map { it * 2 * Math.PI / DAY_MIN }
    val mean = Math.floorMod(Math.round(Math.atan2(angles.sumOf { Math.sin(it) }, angles.sumOf { Math.cos(it) }) * DAY_MIN / (2 * Math.PI)).toInt(), DAY_MIN)
    val offs = times.map { clockDiff(it, mean).toDouble() }
    val avg = offs.average()
    return Math.sqrt(offs.sumOf { (it - avg) * (it - avg) } / offs.size).roundToInt()
}

/** The fewest nights a spread is worth giving for. */
const val MIN_NIGHTS = 3

/** The spread of bedtimes and of wake times over the last [nights] of a run of nights. */
data class Regularity(val nights: Int, val bedtime: Int?, val wake: Int?)

/**
 * Bedtime and wake-time spread over the last 7 and the last 30 of [nights] (oldest first, one a
 * day: the night, not its naps), each a bedtime and a wake time in clock minutes. The 30 is however
 * many there are, up to 30; it's left out when that's no more than the 7.
 */
fun regularity(nights: List<Pair<Int, Int>>): List<Regularity> {
    fun over(n: Int): Regularity {
        val last = nights.takeLast(n)
        return Regularity(last.size, clockSpread(last.map { it.first }), clockSpread(last.map { it.second }))
    }
    val week = over(7)
    val month = over(30)
    return if (month.nights > week.nights) listOf(week, month) else listOf(week)
}

// ---- weight ---------------------------------------------------------------------------------------

/** The least-squares trend of [points] (epoch ms, kg) in kg a week, or null with fewer than three. */
fun kgPerWeek(points: List<Pair<Long, Double>>): Double? {
    if (points.size < 3) return null
    val t0 = points.minOf { it.first }
    val xs = points.map { (it.first - t0) / (7.0 * DAY_MIN * MINUTE_MS) }
    val ys = points.map { it.second }
    val mx = xs.average()
    val my = ys.average()
    val den = xs.sumOf { (it - mx) * (it - mx) }
    if (den == 0.0) return null
    return xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) } / den
}

/** Weeks to [goal] at [perWeek], or null when the trend isn't heading there. */
fun weeksToGoal(current: Double, goal: Double, perWeek: Double?): Double? {
    if (perWeek == null || perWeek == 0.0) return null
    val weeks = (goal - current) / perWeek
    return weeks.takeIf { it > 0 && it.isFinite() }
}

/** How far from [start] to [goal] [current] has come, 0–1. */
fun goalProgress(start: Double, current: Double, goal: Double): Float {
    if (start == goal) return 1f
    return ((start - current) / (start - goal)).coerceIn(0.0, 1.0).toFloat()
}

/** Muscle mass bands as Mi Fit draws them, by height and sex (bodymiscale's table). */
fun muscleBand(muscleKg: Double, heightCm: Int, sex: Sex): Band {
    val (low, high) = if (sex == Sex.MALE) {
        when {
            heightCm < 160 -> 38.5 to 46.5
            heightCm < 170 -> 44.0 to 52.4
            else -> 49.4 to 59.4
        }
    } else {
        when {
            heightCm < 150 -> 21.9 to 34.7
            heightCm < 160 -> 32.9 to 37.5
            else -> 36.5 to 42.5
        }
    }
    return when {
        muscleKg < low -> Band.LOW
        muscleKg > high -> Band.HIGH
        else -> Band.STANDARD
    }
}

/** The nine body types, rows by fat (high, standard, low), columns by muscle (low, standard, high). */
val BODY_TYPES = listOf(
    "Hidden fat", "Overfat", "Solidly built",
    "Under-exercised", "Standard", "Standard muscular",
    "Thin", "Thin and muscular", "Very muscular",
)

/** Where a body falls in [BODY_TYPES]. */
fun bodyTypeIndex(fat: Band, muscle: Band): Int {
    val row = when (fat) {
        Band.HIGH, Band.VERY_HIGH -> 0
        Band.STANDARD -> 1
        Band.LOW -> 2
    }
    val col = when (muscle) {
        Band.LOW -> 0
        Band.STANDARD -> 1
        Band.HIGH, Band.VERY_HIGH -> 2
    }
    return row * 3 + col
}

// ---- watch battery --------------------------------------------------------------------------------

data class Charge(val at: Long, val level: Int, val charging: Boolean)

/**
 * Days until the battery runs out at the rate it has fallen since it last charged, or null without
 * at least [span] of falling since then.
 */
fun batteryDaysLeft(log: List<Charge>, span: Long = 6 * 60 * MINUTE_MS): Double? {
    val sorted = log.sortedBy { it.at }
    // The discharge since the last charge: the readings after the last one that was charging or rose.
    var from = 0
    for (i in 1 until sorted.size) if (sorted[i].charging || sorted[i].level > sorted[i - 1].level) from = i
    val run = sorted.drop(from).filter { !it.charging }
    if (run.size < 2) return null
    val first = run.first()
    val last = run.last()
    if (last.at - first.at < span) return null
    val perDay = (first.level - last.level) / ((last.at - first.at) / (DAY_MIN.toDouble() * MINUTE_MS))
    if (perDay <= 0.1) return null
    return last.level / perDay
}

/** A day's share of the time between the two, for placing a mark on a time axis; 0 to 1. */
fun along(t: Long, start: Long, end: Long): Float = if (end <= start) 0f else ((t - start).toDouble() / (end - start)).coerceIn(0.0, 1.0).toFloat()
