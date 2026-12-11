package com.xern.xrnfit.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The hub's health answers (xrnhub docs/api.md, "Health"), as far as the app reads them. Numbers are
 * Double because Python sends whichever of 3 and 3.5 it has; anything that may be missing is
 * nullable and shows as a dash.
 */
val docJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
}

private val fileLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()

/**
 * The one lock for [file] in the whole process. The small JSON stores are made anew by every caller
 * (the notification listener, the service, the uploader), so locking the instance kept nothing out.
 */
fun fileLock(file: java.io.File): Any = fileLocks.getOrPut(file.absoluteFile.normalize().path) { Any() }

@Serializable
data class StageSpan(val start: String, val end: String, val stage: String)

@Serializable
data class SleepSession(
    val day: String = "",
    val start: String,
    val end: String,
    val minutes: Double = 0.0,
    val source: String = "",
    val stages: List<StageSpan> = emptyList(),
)

@Serializable
data class Beat(val at: String, val bpm: Double)

@Serializable
data class HeartNow(val latest: Beat? = null, val resting: Double? = null)

@Serializable
data class Weighing(
    val at: String,
    val kg: Double,
    val impedance: Double? = null,
    val source: String = "",
    /** The record's id under [source], which deleting it needs; a hub from before 2026-11-27 leaves it out. */
    val id: String? = null,
    /**
     * Body figures (xrnhub "body"): the old scale app's whole panel, brought by the history
     * importer, or since 0.7.0 the scale's own body fat alone ("fat").
     */
    val body: Map<String, Double>? = null,
)

@Serializable
data class Held(
    val steps: Long = 0,
    val heartRate: Long = 0,
    val sleep: Long = 0,
    val weight: Long = 0,
    val spo2: Long = 0,
    val stress: Long = 0,
    val distance: Long = 0,
    val activeEnergy: Long = 0,
    val first: String? = null,
    val last: String? = null,
)

@Serializable
data class Spo2Now(val at: String, val percent: Double)

@Serializable
data class StressNow(val at: String, val level: Double)

/** GET /api/v1/health */
@Serializable
data class HealthNow(
    val today: String,
    val steps: Double? = null,
    val sleep: SleepSession? = null,
    val heartRate: HeartNow? = null,
    val weight: Weighing? = null,
    val held: Held = Held(),
    /** Metres today. */
    val distance: Double? = null,
    /** Kilocalories from moving today. */
    val activeEnergy: Double? = null,
    val spo2: Spo2Now? = null,
    val stress: StressNow? = null,
)

/** A day's low, average and high of readings like blood oxygen or stress. */
@Serializable
data class Spread(val min: Double? = null, val avg: Double? = null, val max: Double? = null)

@Serializable
data class SleepDay(
    val minutes: Double = 0.0,
    val deep: Double = 0.0,
    val light: Double = 0.0,
    val rem: Double = 0.0,
    val awake: Double = 0.0,
    val asleep: Double = 0.0,
    val start: String? = null,
    val end: String? = null,
)

@Serializable
data class HeartDay(val min: Double? = null, val avg: Double? = null, val max: Double? = null, val resting: Double? = null)

@Serializable
data class HealthDay(
    val date: String,
    val steps: Double? = null,
    val sleep: SleepDay? = null,
    val heartRate: HeartDay? = null,
    val weightKg: Double? = null,
    val distance: Double? = null,
    val activeEnergy: Double? = null,
    val spo2: Spread? = null,
    val stress: Spread? = null,
)

/** GET /api/v1/health/days */
@Serializable
data class DaysDoc(val from: String, val to: String, val days: List<HealthDay> = emptyList())

/** GET /api/v1/health/steps?from=&to=&every= : step sums in buckets of [every] minutes from local midnight. */
@Serializable
data class StepsDoc(val from: String, val to: String, val every: Int = 60, val buckets: List<List<Long>> = emptyList())

@Serializable
data class Percent(val at: String, val percent: Double)

@Serializable
data class Level(val at: String, val level: Double)

/** GET /api/v1/health/spo2 */
@Serializable
data class Spo2Doc(val from: String, val to: String, val samples: List<Percent> = emptyList())

/** GET /api/v1/health/stress */
@Serializable
data class StressDoc(val from: String, val to: String, val samples: List<Level> = emptyList())

/** GET /api/v1/health/heart-rate */
@Serializable
data class HeartDoc(val from: String, val to: String, val samples: List<Beat> = emptyList())

/** GET /api/v1/health/weight */
@Serializable
data class WeightDoc(val from: String, val to: String, val weighings: List<Weighing> = emptyList())
