package com.xern.xrnfit.ui

import com.xern.xrnfit.data.HeartDoc
import com.xern.xrnfit.data.SleepScore
import com.xern.xrnfit.data.SleepSession
import com.xern.xrnfit.data.Spo2Doc
import com.xern.xrnfit.data.StepMinute
import com.xern.xrnfit.data.StepsDoc
import com.xern.xrnfit.data.StressDoc
import com.xern.xrnfit.data.epochOf
import com.xern.xrnfit.data.sleepScore
import com.xern.xrnfit.data.spansOf
import com.xern.xrnfit.data.stageMinutes
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToLong

// What several pages work out the same way from the hub's answers.

fun StepsDoc?.minutes(): List<StepMinute> = this?.buckets.orEmpty().mapNotNull { b -> if (b.size >= 2) StepMinute(b[0], b[1]) else null }

fun HeartDoc?.points(): List<Pair<Long, Double>> = this?.samples.orEmpty().mapNotNull { s -> epochOf(s.at)?.let { it to s.bpm } }

fun Spo2Doc?.points(): List<Pair<Long, Double>> = this?.samples.orEmpty().mapNotNull { s -> epochOf(s.at)?.let { it to s.percent } }

fun StressDoc?.points(): List<Pair<Long, Double>> = this?.samples.orEmpty().mapNotNull { s -> epochOf(s.at)?.let { it to s.level } }

fun midnightOf(day: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Long = day.atStartOfDay(zone).toInstant().toEpochMilli()

fun dayOf(ms: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()

/** Minutes after midnight of [ms]. */
fun clockMinutes(ms: Long, zone: ZoneId = ZoneId.systemDefault()): Int = Instant.ofEpochMilli(ms).atZone(zone).toLocalTime().let { it.hour * 60 + it.minute }

fun clockText(minutes: Int): String = String.format(Locale.ENGLISH, "%02d:%02d", Math.floorMod(minutes, 1440) / 60, Math.floorMod(minutes, 1440) % 60)

/** What a night's score is from its stages, or null for a night too thin to judge. */
fun scoreOf(night: SleepSession?, goalMin: Int): SleepScore? {
    night ?: return null
    val start = epochOf(night.start) ?: return null
    val end = epochOf(night.end) ?: return null
    val inBed = (end - start) / 60_000.0
    val spans = spansOf(night)
    val by = stageMinutes(spans)
    val awake = by["awake"] ?: 0.0
    val asleep = if (night.minutes > 0) night.minutes else inBed - awake
    val staged = spans.any { it.stage == "deep" || it.stage == "rem" || it.stage == "light" }
    return sleepScore(asleep, inBed, by["deep"] ?: 0.0, by["rem"] ?: 0.0, awake, goalMin, staged)
}

/** "5.5" for metres, in kilometres. */
fun km(metres: Double?): String = if (metres == null || !metres.isFinite()) com.xern.xrnfit.data.DASH else String.format(Locale.ENGLISH, "%.1f", metres / 1000)

fun whole(n: Double?): String = if (n == null || !n.isFinite()) com.xern.xrnfit.data.DASH else n.roundToLong().toString()
