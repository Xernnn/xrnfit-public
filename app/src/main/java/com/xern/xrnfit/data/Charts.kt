package com.xern.xrnfit.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

// What a chart over days puts on its axes, and how readings become one value a day. Pure, so it's
// tested on the JVM.

private val MONTH_SHORT = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)

/**
 * A label under a chart at [date]: [label], and [sub] on a second line (a week's dates under its
 * letters). When labels crowd, [major] ones are kept first and the others only where they fit.
 */
data class Tick(val date: LocalDate, val label: String, val sub: String? = null, val major: Boolean = true)

/** How long a chart's stretch of days is, which decides its ticks. */
enum class ChartSpan { WEEK, MONTH, QUARTER, YEAR, ALL }

fun spanOf(from: LocalDate, to: LocalDate): ChartSpan {
    val days = ChronoUnit.DAYS.between(from, to) + 1
    return when {
        days <= 8 -> ChartSpan.WEEK
        days <= 35 -> ChartSpan.MONTH
        days <= 100 -> ChartSpan.QUARTER
        days <= 370 -> ChartSpan.YEAR
        else -> ChartSpan.ALL
    }
}

fun dayLetterOf(day: LocalDate): String = day.dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.ENGLISH)

/** The days of the month a month's chart marks. */
private val MONTH_DAYS = setOf(1, 8, 15, 22, 29)

/**
 * The ticks for a chart of the days [from] to [to], both included:
 * - a week: every day, its letter over its date;
 * - a month: days 1, 8, 15, 22 and 29, with the month's name where a month starts in the stretch;
 * - three months: each month's name at its 1st, and "15" in between;
 * - a year: each month's short name at its 1st (January with the year when the stretch crosses one);
 * - longer: each year at its 1 January (every other year past twelve), or each quarter's month
 *   under two years.
 */
fun ticksFor(from: LocalDate, to: LocalDate): List<Tick> {
    if (to.isBefore(from)) return emptyList()
    val dates = datesFrom(from, to)
    val crossesYear = from.year != to.year
    return when (spanOf(from, to)) {
        ChartSpan.WEEK -> dates.map { Tick(it, dayLetterOf(it), it.dayOfMonth.toString()) }
        ChartSpan.MONTH -> {
            val oneMonth = from.year == to.year && from.month == to.month
            dates.filter { it.dayOfMonth in MONTH_DAYS }.mapIndexed { i, d ->
                val named = !oneMonth && (i == 0 || d.dayOfMonth == 1)
                Tick(d, if (named) "${d.dayOfMonth} ${MONTH_SHORT.format(d)}" else d.dayOfMonth.toString(), major = oneMonth || named)
            }
        }
        ChartSpan.QUARTER -> dates.filter { it.dayOfMonth == 1 || it.dayOfMonth == 15 }.map { d ->
            if (d.dayOfMonth == 1) Tick(d, MONTH_SHORT.format(d)) else Tick(d, "15", major = false)
        }
        ChartSpan.YEAR -> dates.filter { it.dayOfMonth == 1 }.map { d ->
            Tick(d, MONTH_SHORT.format(d), sub = if (crossesYear && d.monthValue == 1) d.year.toString() else null, major = d.monthValue % 3 == 1)
        }
        ChartSpan.ALL -> {
            val years = to.year - from.year
            if (years < 2) {
                dates.filter { it.dayOfMonth == 1 && it.monthValue % 3 == 1 }.map { d ->
                    Tick(d, MONTH_SHORT.format(d), sub = if (d.monthValue == 1) d.year.toString() else null, major = d.monthValue == 1)
                }
            } else {
                val every = if (years > 12) 2 else 1
                dates.filter { it.dayOfYear == 1 && it.year % every == 0 }.map { Tick(it, it.year.toString()) }
            }
        }
    }
}

/** Where [day] sits across a chart of [from] to [to], from 0 to 1: the middle of its day's slot. */
fun shareOf(day: LocalDate, from: LocalDate, to: LocalDate): Float {
    val days = ChronoUnit.DAYS.between(from, to) + 1
    if (days <= 0) return 0f
    return ((ChronoUnit.DAYS.between(from, day) + 0.5) / days).toFloat()
}

/**
 * Round values for a chart's gridlines from [lo] to [hi]: about [n] of them, a step of 1, 2 or 5
 * times a power of ten apart, all inside the range.
 */
fun niceTicks(lo: Double, hi: Double, n: Int = 3): List<Double> {
    if (!lo.isFinite() || !hi.isFinite()) return emptyList()
    if (hi <= lo) return listOf(lo)
    val step = niceStep(lo, hi, n)
    val first = ceil(lo / step - 1e-9) * step
    return generateSequence(first) { it + step }.takeWhile { it <= hi + step * 1e-9 }.map { (it / step).let(Math::round) * step }.toList()
}

/** The gridlines' step for [lo] to [hi] (see [niceTicks]). */
fun niceStep(lo: Double, hi: Double, n: Int = 3): Double {
    val raw = (hi - lo) / n.coerceAtLeast(1)
    val magnitude = 10.0.pow(floor(log10(raw)))
    return listOf(1.0, 2.0, 5.0, 10.0).map { it * magnitude }.first { it >= raw - 1e-12 }
}

/** How many decimals a gridline label needs at [step]: none for whole steps, else enough for the step. */
fun decimalsFor(step: Double): Int = when {
    step >= 1 -> 0
    step >= 0.1 -> 1
    else -> 2
}

/** How a day's readings become its one value: the last of the day, their mean, or their sum. */
enum class Daily { LAST, MEAN, SUM }

/** [points] (epoch ms, value) as one value a local day, oldest first. */
fun perDay(points: List<Pair<Long, Double>>, how: Daily, zone: ZoneId = ZoneId.systemDefault()): List<Pair<LocalDate, Double>> =
    points.sortedBy { it.first }
        .groupBy { Instant.ofEpochMilli(it.first).atZone(zone).toLocalDate() }
        .toSortedMap()
        .map { (day, ps) ->
            day to when (how) {
                Daily.LAST -> ps.last().second
                Daily.MEAN -> ps.map { it.second }.average()
                Daily.SUM -> ps.sumOf { it.second }
            }
        }

/** Each day's last weighing, oldest first: a chart over days shows one weight a day. */
fun lastEachDay(weighings: List<Weighing>, zone: ZoneId = ZoneId.systemDefault()): List<Pair<LocalDate, Weighing>> =
    weighings.mapNotNull { w -> epochOf(w.at)?.let { it to w } }
        .sortedBy { it.first }
        .groupBy { Instant.ofEpochMilli(it.first).atZone(zone).toLocalDate() }
        .toSortedMap()
        .map { (day, ws) -> day to ws.last().second }

/**
 * The latest of [daily] against the one on or before [days] days earlier (or, when the series starts
 * later than that, its first day): the change over that many days. Null with fewer than two days.
 */
fun changeOver(daily: List<Pair<LocalDate, Double>>, days: Long): Double? {
    val latest = daily.lastOrNull() ?: return null
    val cut = latest.first.minusDays(days)
    val from = daily.lastOrNull { !it.first.isAfter(cut) } ?: daily.firstOrNull()?.takeIf { it !== latest } ?: return null
    return latest.second - from.second
}
