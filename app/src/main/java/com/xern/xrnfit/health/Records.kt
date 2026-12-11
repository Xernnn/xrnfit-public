package com.xern.xrnfit.health

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// What xrnfit sends the hub (POST /api/health, xrnhub docs/api.md "Sending health records"), apart
// from Health Connect, so it can be tested on the JVM. The limits are the hub's: a record it would
// refuse is left out here, because one bad record refuses its whole batch.

const val DAY_MS = 86_400_000L
private const val YEAR_2000_MS = 946_684_800_000L
const val MAX_SAMPLES = 2000
private const val MAX_STAGES = 200

/** One record for the hub. Times are epoch milliseconds. */
sealed interface Up {
    val id: String
}

data class StepsUp(override val id: String, val start: Long, val end: Long, val count: Long) : Up
data class HeartUp(override val id: String, val samples: List<Pair<Long, Long>>) : Up
data class RestingUp(override val id: String, val at: Long, val bpm: Long) : Up
data class Stage(val start: Long, val end: Long, val name: String)
data class SleepUp(override val id: String, val start: Long, val end: Long, val stages: List<Stage>) : Up
/** A weighing; [fat] is the scale's own body fat, sent as the hub's `body.fat`. */
data class WeightUp(override val id: String, val at: Long, val kg: Double, val impedance: Int? = null, val fat: Double? = null) : Up

/** An amount over a stretch of time, shaped like steps: metres walked, or kilocalories from moving. */
enum class Amount(val kind: String, val most: Double) { DISTANCE("distance", 200_000.0), ACTIVE_ENERGY("active_energy", 10_000.0) }
data class AmountUp(override val id: String, val amount: Amount, val start: Long, val end: Long, val value: Double) : Up

/** Readings shaped like heart rate: blood oxygen in percent, or the watch's stress score. */
enum class Reading(val kind: String, val range: IntRange) { SPO2("spo2", 50..100), STRESS("stress", 1..100) }
data class ReadingsUp(override val id: String, val reading: Reading, val samples: List<Pair<Long, Long>>) : Up

const val GADGETBRIDGE = "nodomain.freeyourgadget.gadgetbridge"
const val SCALE_SOURCE = "xrnfit-scale"

/** What xrnfit writes for the watch it talks to itself (it used to be Gadgetbridge's). */
const val WATCH_SOURCE = "xrnfit-watch"

/** The phone's own step counter, which Health Connect names under a package that changes with each of its updates. */
const val PHONE_SOURCE = "phone"
private const val PHONE_PACKAGE = "com.android.healthconnect.phone"
private val NOT_SOURCE = Regex("[^a-z0-9.-]")
private val ID = Regex("[A-Za-z0-9._:-]{1,100}")

/**
 * The hub's name for whoever wrote a record: `gadgetbridge` for any of its builds, so the hub's
 * "watch first" day rule finds it, `xrnfit-watch` for xrnfit's own watch records, `phone` for the
 * phone's own step counter, and the package name otherwise. Null for xrnfit's own weighings, which
 * went to the hub directly with their impedance.
 */
fun sourceOf(packageName: String, own: String, weight: Boolean = false): String? = when {
    packageName == own -> if (weight) null else WATCH_SOURCE
    packageName.startsWith(GADGETBRIDGE) -> "gadgetbridge"
    packageName.startsWith(PHONE_PACKAGE) -> PHONE_SOURCE
    else -> packageName.lowercase().replace(NOT_SOURCE, "-").let { if (it.firstOrNull()?.isLetter() == true) it else "app-$it" }.take(60)
}

/** Health Connect's sleep stage numbers (SleepSessionRecord.STAGE_TYPE_*) as the hub names them. */
fun stageName(type: Int): String = when (type) {
    1, 3, 7 -> "awake" // awake, out of bed, awake in bed
    4 -> "light"
    5 -> "deep"
    6 -> "rem"
    else -> "asleep" // sleeping, unknown
}

private fun timeOk(t: Long, now: Long) = t in YEAR_2000_MS..(now + DAY_MS)

/**
 * The records as the hub will take them: impossible ones dropped, impossible heart-rate samples and
 * sleep stages left out of their record, and long heart-rate series cut into the hub's 2,000.
 * The pieces of a cut series are `id`, `id:1`, `id:2`…, so a delete has to name each ([idsOf]).
 */
fun clean(records: List<Up>, now: Long): List<Up> = records.flatMap { r ->
    if (!ID.matches(r.id)) return@flatMap emptyList()
    when (r) {
        is StepsUp -> listOfNotNull(r.takeIf {
            timeOk(it.start, now) && timeOk(it.end, now) && it.end > it.start && it.end - it.start <= DAY_MS && it.count in 0..100_000
        })
        is HeartUp -> r.samples.filter { (t, bpm) -> timeOk(t, now) && bpm in 20..250 }
            .chunked(MAX_SAMPLES)
            .mapIndexed { i, part -> HeartUp(if (i == 0) r.id else "${r.id}:$i", part) }
            .filter { ID.matches(it.id) }
        is RestingUp -> listOfNotNull(r.takeIf { timeOk(it.at, now) && it.bpm in 20..200 })
        is SleepUp -> {
            if (!timeOk(r.start, now) || !timeOk(r.end, now) || r.end <= r.start || r.end - r.start > DAY_MS) {
                emptyList()
            } else {
                val inside = r.stages.filter { it.start >= r.start && it.end <= r.end && it.start < it.end }
                listOf(r.copy(stages = if (inside.size > MAX_STAGES) emptyList() else inside))
            }
        }
        is WeightUp -> listOfNotNull(
            r.takeIf { timeOk(it.at, now) && it.kg in 2.0..300.0 && it.kg.isFinite() }
                ?.let { w -> if (w.impedance != null && w.impedance !in 0..5000) w.copy(impedance = null) else w }
                // The hub keeps a body fat from 1 to 75%; one outside that would refuse the whole batch.
                ?.let { w -> if (w.fat != null && !(w.fat >= 1.0 && w.fat <= 75.0)) w.copy(fat = null) else w },
        )
        is AmountUp -> listOfNotNull(r.takeIf {
            timeOk(it.start, now) && timeOk(it.end, now) && it.end > it.start && it.end - it.start <= DAY_MS &&
                it.value.isFinite() && it.value in 0.0..it.amount.most
        })
        is ReadingsUp -> r.samples.filter { (t, v) -> timeOk(t, now) && v in r.reading.range.first.toLong()..r.reading.range.last.toLong() }
            .chunked(MAX_SAMPLES)
            .mapIndexed { i, part -> ReadingsUp(if (i == 0) r.id else "${r.id}:$i", r.reading, part) }
            .filter { ID.matches(it.id) }
    }
}

/** Every id the hub may hold for a Health Connect record, so a delete reaches a cut series too. */
fun idsOf(id: String, pieces: Int = 6): List<String> = listOf(id) + (1 until pieces).map { "$id:$it" }

fun toJson(r: Up): JsonObject = buildJsonObject {
    put("id", r.id)
    when (r) {
        is StepsUp -> {
            put("kind", "steps")
            put("start", r.start)
            put("end", r.end)
            put("value", r.count)
        }
        is HeartUp -> {
            put("kind", "heart_rate")
            put("samples", buildJsonArray { r.samples.forEach { (t, bpm) -> add(JsonArray(listOf(JsonPrimitive(t), JsonPrimitive(bpm)))) } })
        }
        is RestingUp -> {
            put("kind", "resting_heart_rate")
            put("start", r.at)
            put("value", r.bpm)
        }
        is SleepUp -> {
            put("kind", "sleep")
            put("start", r.start)
            put("end", r.end)
            put("stages", buildJsonArray { r.stages.forEach { add(JsonArray(listOf(JsonPrimitive(it.start), JsonPrimitive(it.end), JsonPrimitive(it.name)))) } })
        }
        is WeightUp -> {
            put("kind", "weight")
            put("start", r.at)
            put("value", r.kg)
            r.impedance?.let { put("impedance", it) }
            r.fat?.let { fat -> put("body", buildJsonObject { put("fat", fat) }) }
        }
        is AmountUp -> {
            put("kind", r.amount.kind)
            put("start", r.start)
            put("end", r.end)
            put("value", r.value)
        }
        is ReadingsUp -> {
            put("kind", r.reading.kind)
            put("samples", buildJsonArray { r.samples.forEach { (t, v) -> add(JsonArray(listOf(JsonPrimitive(t), JsonPrimitive(v)))) } })
        }
    }
}

fun payload(source: String, upsert: List<Up> = emptyList(), delete: List<String> = emptyList()): String = buildJsonObject {
    put("source", source)
    if (upsert.isNotEmpty()) put("upsert", JsonArray(upsert.map(::toJson)))
    if (delete.isNotEmpty()) put("delete", JsonArray(delete.map(::JsonPrimitive)))
}.toString()

/**
 * Batches the hub takes: at most [maxRecords] records and about [maxBytes] of JSON each (the hub's
 * limit is 1,000 and 256 KB). A record bigger than [maxBytes] goes alone.
 */
fun batches(records: List<Up>, maxRecords: Int = 500, maxBytes: Int = 200_000): List<List<Up>> {
    val out = mutableListOf<List<Up>>()
    var current = mutableListOf<Up>()
    var bytes = 0
    for (r in records) {
        val size = toJson(r).toString().length + 1
        if (current.isNotEmpty() && (current.size >= maxRecords || bytes + size > maxBytes)) {
            out += current
            current = mutableListOf()
            bytes = 0
        }
        current += r
        bytes += size
    }
    if (current.isNotEmpty()) out += current
    return out
}
