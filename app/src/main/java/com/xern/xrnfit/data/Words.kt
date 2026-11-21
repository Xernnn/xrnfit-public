package com.xern.xrnfit.data

import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

// How numbers and times read, in one place.

const val DASH = "–"
private const val DAY_MS = 86_400_000L
private const val WEEK_DAYS = 7

private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")
private val DAY_MONTH = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val WEEKDAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

fun count(n: Double?): String = if (n == null || !n.isFinite()) DASH else NumberFormat.getIntegerInstance(Locale.ENGLISH).format(n.roundToLong())

fun kg(n: Double?): String = if (n == null || !n.isFinite()) DASH else String.format(Locale.ENGLISH, "%.2f kg", n)

fun kg2(n: Double?): String = if (n == null || !n.isFinite()) DASH else String.format(Locale.ENGLISH, "%.2f", n)

fun kgShort(n: Double?): String = if (n == null || !n.isFinite()) DASH else String.format(Locale.ENGLISH, "%.1f", n)

fun bpm(n: Double?): String = if (n == null || !n.isFinite()) DASH else "${n.roundToLong()} bpm"

/** 412 minutes reads "6 h 52 min"; under an hour, "45 min". */
fun hoursMinutes(minutes: Double?): String {
    if (minutes == null || !minutes.isFinite() || minutes < 0) return DASH
    val total = minutes.roundToLong()
    val h = total / 60
    val m = total % 60
    return if (h == 0L) "$m min" else "$h h $m min"
}

fun hours(minutes: Double): String = String.format(Locale.ENGLISH, "%.1f h", minutes / 60)

/** An API time ("2026-11-15T06:40:00+11:00") as epoch ms, or null. */
fun epochOf(iso: String?): Long? = iso?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }

fun clockOf(iso: String?, zone: ZoneId = ZoneId.systemDefault()): String =
    epochOf(iso)?.let { CLOCK.format(Instant.ofEpochMilli(it).atZone(zone)) } ?: DASH

fun clock(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String = CLOCK.format(Instant.ofEpochMilli(ms).atZone(zone))

fun dayPlain(iso: String): String = runCatching { DAY_MONTH.format(LocalDate.parse(iso)) }.getOrDefault(iso)

fun dayShort(iso: String): String = runCatching { WEEKDAY.format(LocalDate.parse(iso)) }.getOrDefault(iso)

/** "Today 07:05", "Yesterday 07:05", or "3 Nov 07:05", for a moment from the API. */
fun whenOf(iso: String?, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    val ms = epochOf(iso) ?: return DASH
    val at = Instant.ofEpochMilli(ms).atZone(zone)
    val day = when (at.toLocalDate()) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> DAY_MONTH.format(at)
    }
    return "$day ${CLOCK.format(at)}"
}

/** How long ago, roughly, for "Uploaded 5 min ago". */
fun ago(ms: Long, now: Long = System.currentTimeMillis()): String {
    val s = (now - ms) / 1000
    return when {
        s < 60 -> "just now"
        s < 3600 -> "${s / 60} min ago"
        s < 86_400 -> "${s / 3600} h ago"
        else -> "${s / 86_400} days ago"
    }
}

/** A chart's axis: times across two days or less, dates beyond that. */
fun timeLabel(ms: Long, span: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    if (span <= 2 * DAY_MS) clock(ms, zone) else DAY_MONTH.format(Instant.ofEpochMilli(ms).atZone(zone))

/** A chart's readout, which has room for both when the span needs them. */
fun tipTime(ms: Long, span: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val date = Instant.ofEpochMilli(ms).atZone(zone)
    return when {
        span <= DAY_MS -> CLOCK.format(date)
        span <= WEEK_DAYS * DAY_MS + DAY_MS -> "${DAY_MONTH.format(date)} ${CLOCK.format(date)}"
        else -> DAY_MONTH.format(date)
    }
}
