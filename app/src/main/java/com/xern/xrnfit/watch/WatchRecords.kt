/*
 * The watch's parsed files as Health Connect records, the way Gadgetbridge's Health Connect export
 * makes them (AGPL-3.0, commit 3c30da0), so the history on the hub lines up across the switch:
 * - steps: one record per minute that has steps, [the minute, +60 s); distance and active energy
 *   the same way, for the minutes that have them;
 * - blood oxygen: one record per reading, the phone's own copy (the hub gets it from [Extras]);
 * - heart rate: one series per hour of each file; a single sample ends a second after it starts;
 * - resting heart rate: the day's figure from the daily summary;
 * - sleep: the night with its stages, and its heart rate as series.
 *
 * Every record carries a client id. The watch's file for today grows all day and is fetched again
 * and again; the same ids then replace the earlier records instead of adding to them. Heart-rate
 * series are per file and hour, so two files that share an hour don't overwrite each other.
 * Times are in the zone the watch recorded the file in.
 */
package com.xern.xrnfit.watch

import android.content.Context
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Percentage
import com.xern.xrnfit.health.WATCH_SOURCE
import com.xern.xrnfit.sync.RemovedSleep
import com.xern.xrnfit.watch.activity.FileId
import com.xern.xrnfit.watch.activity.ManualKind
import com.xern.xrnfit.watch.activity.Minute
import com.xern.xrnfit.watch.activity.Parsed
import com.xern.xrnfit.watch.activity.SleepStage
import java.time.Instant
import java.time.ZoneOffset

/**
 * What was last written to Health Connect under each record id, so today's file, fetched again and
 * again, writes (and so sends to the hub) only the minutes and hours that changed. Kept for the
 * process's life, at most [max] ids, the least recently seen going first.
 */
class WrittenRecords(
    private val max: Int = 20_000,
    private val sleepMinutesFrom: Long = 0,
    /** The sleeps the owner removed: never written again. */
    private val removed: () -> List<RemovedSleep> = { emptyList() },
) {
    private val last = object : LinkedHashMap<String, Int>(1024, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>) = size > max
    }

    /** [parsed] as records at [version], each with a key for its content, leaving out the ones written before as they are. */
    @Synchronized
    fun fresh(parsed: List<Parsed>, version: Long, upTo: Long = System.currentTimeMillis() / 1000): List<Pair<Record, Int>> {
        // The same records at one fixed version: their hash then depends on what they hold, not when.
        val gone = removed()
        val keys = WatchRecords.of(parsed, version = 0, sleepMinutesFrom, upTo, gone).map { it.hashCode() }
        return WatchRecords.of(parsed, version, sleepMinutesFrom, upTo, gone).zip(keys).filter { (r, key) ->
            val id = r.metadata.clientRecordId
            id == null || last[id] != key
        }
    }

    /** Health Connect took [written] (of what [fresh] gave). */
    @Synchronized
    fun wrote(written: List<Pair<Record, Int>>) {
        for ((r, key) in written) r.metadata.clientRecordId?.let { last[it] = key }
    }
}

/**
 * From when (epoch seconds) a sleep's record id is its bed minute rather than its bed hour
 * ([WatchRecords.sleepId]): the first time a version with minute ids ran. A sleep written under its
 * hour id before then keeps it, so writing it again replaces that copy instead of adding a second.
 * Kept apart from [WatchPrefs], which Forget watch clears: a sleep must never change its id.
 */
fun sleepIdsByMinuteFrom(context: Context, now: Long = System.currentTimeMillis() / 1000): Long {
    val prefs = context.getSharedPreferences("watch-records", Context.MODE_PRIVATE)
    if (!prefs.contains(SLEEP_MINUTES_FROM)) prefs.edit().putLong(SLEEP_MINUTES_FROM, now).commit()
    return prefs.getLong(SLEEP_MINUTES_FROM, now)
}

private const val SLEEP_MINUTES_FROM = "sleepMinutesFrom"

object WatchRecords {
    /** Blood oxygen the hub and Health Connect accept, in percent. */
    val SPO2_RANGE = 50..100
    private const val MAX_METRES_A_MINUTE = 1_000
    private const val MAX_KCAL_A_MINUTE = 100

    private val WATCH = Device(Device.TYPE_WATCH, "Xiaomi", "Redmi Watch 5 Active")

    private fun meta(id: String, version: Long) = Metadata.autoRecorded(WATCH, id, version)

    private fun zoneOf(id: FileId): ZoneOffset = runCatching { ZoneOffset.ofTotalSeconds(id.tzQuarters * 15 * 60) }.getOrDefault(ZoneOffset.UTC)

    /**
     * [sleepMinutesFrom]: sleeps from this time (epoch seconds) on go by their bed minute, those
     * before it by their bed hour ([sleepId]).
     *
     * Nothing that starts after [upTo] (epoch seconds, now) becomes a record. On Android 14 and later
     * a record checks itself against Health Connect's rules as it's made, and one timed in the future
     * throws: on 17 Dec a summary the watch stamped an hour ahead, just after it restarted, threw
     * before the write, so the link ended, and the file, kept to be written again, ended every link
     * after it for the hour. What the watch says happens later than now is wrong, not early.
     *
     * A sleep among [removed] leaves only its heart rate.
     */
    fun of(
        parsed: List<Parsed>,
        version: Long = System.currentTimeMillis(),
        sleepMinutesFrom: Long = 0,
        upTo: Long = System.currentTimeMillis() / 1000,
        removed: List<RemovedSleep> = emptyList(),
    ): List<Record> = parsed.flatMap { p ->
        when (p) {
            is Parsed.Minutes -> minutes(p.id, p.samples.filter { it.at <= upTo }, version)
            is Parsed.Summary -> listOfNotNull(
                p.day.restingHeartRate?.takeIf { it in 1..250 && p.day.at <= upTo }?.let { bpm ->
                    val at = Instant.ofEpochSecond(p.day.at)
                    RestingHeartRateRecord(at, zoneOf(p.id), bpm.toLong(), meta("xw-rest-${p.id.timestamp}", version))
                },
            )
            is Parsed.Sleep -> if (p.night.bedTime > upTo) emptyList() else sleep(p, version, sleepMinutesFrom, upTo, removed)
            is Parsed.Manual -> p.samples.filter { it.at <= upTo }.mapNotNull {
                when {
                    it.kind == ManualKind.HEART_RATE && it.value in 1..250 -> heart("xw-hr-m${it.at}", listOf(it.at to it.value), zoneOf(p.id), version)
                    it.kind == ManualKind.SPO2 && it.value in SPO2_RANGE -> spo2("xw-spo2-m${it.at}", it.at, it.value, zoneOf(p.id), version)
                    else -> null
                }
            }
            is Parsed.Unsupported -> emptyList()
        }
    }

    private fun minutes(id: FileId, samples: List<Minute>, version: Long): List<Record> {
        val zone = zoneOf(id)
        val steps = samples.filter { it.steps in 1..100_000 }.map { m ->
            val start = m.at - m.at % 60
            StepsRecord(Instant.ofEpochSecond(start), zone, Instant.ofEpochSecond(start + 60), zone, m.steps.toLong(), meta("xw-steps-${start / 60}", version))
        }
        val distance = samples.filter { (it.distanceM ?: 0) in 1..MAX_METRES_A_MINUTE }.map { m ->
            val start = m.at - m.at % 60
            DistanceRecord(Instant.ofEpochSecond(start), zone, Instant.ofEpochSecond(start + 60), zone, Length.meters(m.distanceM!!.toDouble()), meta("xw-dist-${start / 60}", version))
        }
        val energy = samples.filter { (it.activeKcal ?: 0) in 1..MAX_KCAL_A_MINUTE }.map { m ->
            val start = m.at - m.at % 60
            ActiveCaloriesBurnedRecord(Instant.ofEpochSecond(start), zone, Instant.ofEpochSecond(start + 60), zone, Energy.kilocalories(m.activeKcal!!.toDouble()), meta("xw-kcal-${start / 60}", version))
        }
        val oxygen = samples.filter { (it.spo2 ?: 0) in SPO2_RANGE }.map { m -> spo2("xw-spo2-${m.at / 60}", m.at, m.spo2!!, zone, version) }
        val beats = samples.mapNotNull { m -> m.heartRate?.takeIf { it in 1..250 }?.let { m.at to it } }
        val hearts = beats.groupBy { it.first / 3600 }.map { (hour, inHour) -> heart("xw-hr-${id.timestamp}-$hour", inHour, zone, version) }
        return buildList {
            addAll(steps)
            addAll(distance)
            addAll(energy)
            addAll(oxygen)
            addAll(hearts)
        }
    }

    private fun spo2(clientId: String, at: Long, percent: Int, zone: ZoneOffset, version: Long) =
        OxygenSaturationRecord(Instant.ofEpochSecond(at), zone, Percentage(percent.toDouble()), meta(clientId, version))

    private fun heart(clientId: String, beats: List<Pair<Long, Int>>, zone: ZoneOffset, version: Long): HeartRateRecord {
        val sorted = beats.sortedBy { it.first }
        val start = Instant.ofEpochSecond(sorted.first().first)
        val end = Instant.ofEpochSecond(sorted.last().first + 1)
        return HeartRateRecord(start, zone, end, zone, sorted.map { HeartRateRecord.Sample(Instant.ofEpochSecond(it.first), it.second.toLong()) }, meta(clientId, version))
    }

    private fun sleep(p: Parsed.Sleep, version: Long, sleepMinutesFrom: Long, upTo: Long, removed: List<RemovedSleep>): List<Record> {
        val n = p.night
        if (n.wakeTime <= n.bedTime) return emptyList()
        val zone = zoneOf(p.id)
        // A night without stage data comes out of the parser as one light span, bed to wake: that's
        // filler, not light sleep, so the night goes without stages.
        val filler = n.stages.size == 1 && n.stages[0].stage == SleepStage.LIGHT && n.stages[0].start == n.bedTime && n.stages[0].end == n.wakeTime
        val stages = (if (filler) emptyList() else n.stages).filter { it.end > it.start && it.start >= n.bedTime && it.end <= n.wakeTime }.map {
            SleepSessionRecord.Stage(Instant.ofEpochSecond(it.start), Instant.ofEpochSecond(it.end), stageType(it.stage))
        }
        val session = SleepSessionRecord(
            Instant.ofEpochSecond(n.bedTime), zone, Instant.ofEpochSecond(n.wakeTime), zone,
            metadata = meta(sleepId(n.bedTime, sleepMinutesFrom), version), stages = stages,
        )
        val beats = n.heartRate.filter { it.second in 1..250 && it.first <= upTo }
        val hearts = beats.groupBy { it.first / 3600 }.map { (hour, inHour) -> heart("xw-hr-s${n.bedTime}-$hour", inHour, zone, version) }
        // Its heart rate was measured all the same.
        if (removed.any { it.matches(WATCH_SOURCE, n.bedTime * 1000, n.wakeTime * 1000) }) return hearts
        return listOf<Record>(session) + hearts
    }

    /**
     * A sleep's record id. The watch sends a night again, longer, with the same bedtime to the
     * second, and that copy must replace the first; so the id is the bed minute. It was the bed hour,
     * so two sleeps starting in one hour (a nap split by a short wake) were one record, and the
     * second half replaced the first. A sleep from before [minutesFrom] keeps its hour id: written
     * again (a re-sent night, the archive read again), it replaces its copy instead of doubling it.
     */
    fun sleepId(bedTime: Long, minutesFrom: Long): String =
        if (bedTime >= minutesFrom) "xw-sleep-m${bedTime / 60}" else "xw-sleep-${bedTime / 3600}"

    private fun stageType(s: SleepStage): Int = when (s) {
        SleepStage.AWAKE -> SleepSessionRecord.STAGE_TYPE_AWAKE
        SleepStage.LIGHT -> SleepSessionRecord.STAGE_TYPE_LIGHT
        SleepStage.DEEP -> SleepSessionRecord.STAGE_TYPE_DEEP
        SleepStage.REM -> SleepSessionRecord.STAGE_TYPE_REM
    }
}
