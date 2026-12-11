package com.xern.xrnfit.data

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

// Which day, week or month a page shows, and what it's called. Pure, so it's tested on the JVM.

private val DAY_NAME = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val DAY_MONTH_YEAR = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
private val WEEKDAY = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)
private val MONTH_YEAR = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
private val MONTH_SHORT = DateTimeFormatter.ofPattern("MMM", Locale.ENGLISH)
private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")

/** The Monday-to-Sunday week [day] is in: its Monday and its Sunday. */
fun weekOf(day: LocalDate): Pair<LocalDate, LocalDate> {
    val monday = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    return monday to monday.plusDays(6)
}

/** "Today", "Yesterday", or "Tue 17 Nov". */
fun dayTitle(day: LocalDate, today: LocalDate): String = when (day) {
    today -> "Today"
    today.minusDays(1) -> "Yesterday"
    else -> DAY_NAME.format(day)
}

/** "This week", "Last week", "9 – 15 Nov", or "28 Dec – 3 Jan" across a month, for the week from [monday]. */
fun weekTitle(monday: LocalDate, today: LocalDate): String {
    val thisWeek = weekOf(today).first
    val sunday = monday.plusDays(6)
    return when (monday) {
        thisWeek -> "This week"
        thisWeek.minusWeeks(1) -> "Last week"
        else -> if (monday.month == sunday.month) "${monday.dayOfMonth} – ${DAY_MONTH.format(sunday)}" else "${DAY_MONTH.format(monday)} – ${DAY_MONTH.format(sunday)}"
    }
}

/** Days back from today after stepping [by] days (negative is earlier) from [back]; never past today. */
fun stepBack(back: Long, by: Long): Long = (back - by).coerceAtLeast(0)

/** Days back from [today] to [day], or null for a day that hasn't come yet. */
fun backOf(day: LocalDate, today: LocalDate): Long? = if (day.isAfter(today)) null else ChronoUnit.DAYS.between(day, today)

/**
 * The days a bar chart's Week, Month or Year tab covers, [back] periods before the one [today] is
 * in: a week is Monday to Sunday, a month and a year are the calendar's. The current one runs past
 * today to its end, so its days still to come are empty slots. (Line and range charts end today
 * instead: [windowOf], [twelveMonthsOf].)
 */
fun periodOf(tab: String, today: LocalDate, back: Long): Pair<LocalDate, LocalDate> = when (tab) {
    "week" -> weekOf(today).first.minusWeeks(back).let { it to it.plusDays(6) }
    "month" -> YearMonth.from(today).minusMonths(back).let { it.atDay(1) to it.atEndOfMonth() }
    else -> today.withDayOfYear(1).minusYears(back).let { it to it.plusYears(1).minusDays(1) }
}

/** What a bar chart's period is called above it: "This week", "November 2026", "2026". */
fun periodTitle(tab: String, from: LocalDate, to: LocalDate, today: LocalDate): String = when (tab) {
    "week" -> weekTitle(from, today)
    "month" -> MONTH_YEAR.format(from)
    else -> from.year.toString()
}

/**
 * How many periods before today's the [tab] period holding [date] is ([periodOf]'s back): where a
 * date picked on the title jumps to. A date after today goes to today's period.
 */
fun periodBackOf(tab: String, today: LocalDate, date: LocalDate): Long = when (tab) {
    "week" -> ChronoUnit.WEEKS.between(weekOf(date).first, weekOf(today).first)
    "month" -> ChronoUnit.MONTHS.between(YearMonth.from(date), YearMonth.from(today))
    else -> (today.year - date.year).toLong()
}.coerceAtLeast(0)

/** The [windowOf] back of the window holding [date]: the last 7, 30, 90 or 365 days, or whole windows before. */
fun windowBackOf(tab: String, today: LocalDate, date: LocalDate): Long =
    (ChronoUnit.DAYS.between(date, today) / windowDays(tab)).coerceAtLeast(0)

/** The [twelveMonthsOf] back of the twelve months holding [date]. */
fun twelveMonthsBackOf(today: LocalDate, date: LocalDate): Long =
    (ChronoUnit.MONTHS.between(YearMonth.from(date), YearMonth.from(today)) / 12).coerceAtLeast(0)

/**
 * Which slot of a chart from [from] to [to] holds [date]: its day, or its month when the chart is
 * [monthly]; null when the date is outside the chart.
 */
fun slotOf(from: LocalDate, to: LocalDate, date: LocalDate, monthly: Boolean = false): Int? {
    if (date.isBefore(from) || date.isAfter(to)) return null
    return if (monthly) ChronoUnit.MONTHS.between(YearMonth.from(from), YearMonth.from(date)).toInt() else ChronoUnit.DAYS.between(from, date).toInt()
}

/**
 * For a line of dated points (oldest first), the one on [date], else the nearest to it (the earlier
 * of two as near); null for no points. A weighing picked by its date on the title.
 */
fun nearestIndex(dates: List<LocalDate>, date: LocalDate): Int? =
    dates.indices.minByOrNull { kotlin.math.abs(ChronoUnit.DAYS.between(dates[it], date)) }

/** How many days a line chart's tab spans: a week, 30 days, 90 days, a year. */
fun windowDays(tab: String): Long = when (tab) {
    "week" -> 7
    "month" -> 30
    "quarter" -> 90
    else -> 365
}

/**
 * The days a line or range chart's tab covers: the last 7, 30, 90 or 365 days ending today, or
 * [back] whole windows before. A line never runs past today, so it always fills its chart.
 */
fun windowOf(tab: String, today: LocalDate, back: Long): Pair<LocalDate, LocalDate> {
    val days = windowDays(tab)
    val to = today.minusDays(back * days)
    return to.minusDays(days - 1) to to
}

/**
 * A range chart's year, drawn a month a slot: the twelve months ending with today's (to today), or
 * [back] twelves before (to the end of their last month).
 */
fun twelveMonthsOf(today: LocalDate, back: Long): Pair<LocalDate, LocalDate> {
    val last = YearMonth.from(today).minusMonths(12 * back)
    return last.minusMonths(11).atDay(1) to if (back == 0L) today else last.atEndOfMonth()
}

/**
 * What a window is called above its chart: its dates, "14 – 20 Nov", "22 Oct – 20 Nov", with the
 * years when it crosses one or isn't this year's ("21 Nov 2025 – 20 Nov 2026"); a [monthly] one by
 * its months, "Dec 2025 – Nov 2026".
 */
fun windowTitle(from: LocalDate, to: LocalDate, today: LocalDate, monthly: Boolean = false): String {
    if (monthly) return "${MONTH_SHORT.format(from)} ${from.year} – ${MONTH_SHORT.format(to)} ${to.year}"
    return when {
        from.year != to.year -> "${DAY_MONTH_YEAR.format(from)} – ${DAY_MONTH_YEAR.format(to)}"
        from.month == to.month -> "${from.dayOfMonth} – ${DAY_MONTH.format(to)}" + if (to.year != today.year) " ${to.year}" else ""
        else -> "${DAY_MONTH.format(from)} – ${DAY_MONTH.format(to)}" + if (to.year != today.year) " ${to.year}" else ""
    }
}

/** When a weighing was, as the weight card says it: "Today 07:30", "Yesterday 07:30", "Tue", "3 Nov", "3 Nov 2025". */
fun weighedWhen(at: Long, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): String {
    val time = Instant.ofEpochMilli(at).atZone(zone)
    val day = time.toLocalDate()
    return when {
        day == today -> "Today ${CLOCK.format(time)}"
        day == today.minusDays(1) -> "Yesterday ${CLOCK.format(time)}"
        !day.isAfter(today) && day.isAfter(today.minusDays(7)) -> WEEKDAY.format(day)
        day.year == today.year -> DAY_MONTH.format(day)
        else -> DAY_MONTH_YEAR.format(day)
    }
}

/** How fresh the watch's data is: synced lately, not lately, or the watch is away or not set up. */
enum class Freshness { FRESH, STALE, OFF }

/**
 * The watch fetches its files every hour while connected, so a last sync older than one missed round
 * and a half (90 minutes) is stale.
 */
const val STALE_AFTER_MS = 90 * 60_000L

/** [linked]: the watch is connected or reconnecting; [lastSync] the last whole fetch, 0 for never. */
fun freshness(linked: Boolean, lastSync: Long, now: Long): Freshness = when {
    !linked -> Freshness.OFF
    lastSync <= 0 || now - lastSync > STALE_AFTER_MS -> Freshness.STALE
    else -> Freshness.FRESH
}
