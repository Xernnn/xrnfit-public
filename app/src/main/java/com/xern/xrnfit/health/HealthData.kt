package com.xern.xrnfit.health

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.ChangesResponse
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Mass
import java.time.Instant
import java.time.ZoneId
import kotlin.reflect.KClass

/**
 * Whether the hub takes distance and active energy (xrnhub PR #13, deployed 2026-11-16). Off, they
 * stay out of what's read for upload. Turning it on changes the readable kinds, which makes the
 * uploader read everything again, so nothing written meanwhile is missed.
 */
const val HUB_TAKES_ACTIVITY = true

/** The phone's Health Connect, as xrnfit uses it: read what goes to the hub, write weighings and the watch's data. */
class HealthData(private val context: Context) {
    val available: Boolean
        get() = HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

    private val client by lazy { HealthConnectClient.getOrCreate(context) }

    suspend fun granted(): Set<String> = client.permissionController.getGrantedPermissions()

    /** Whether this phone's Health Connect lets an app read while it isn't on screen. */
    fun backgroundReadable(): Boolean =
        client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) ==
            HealthConnectFeatures.FEATURE_STATUS_AVAILABLE

    suspend fun changesToken(): String = client.getChangesToken(ChangesTokenRequest(TYPES))

    suspend fun changes(token: String): ChangesResponse = client.getChanges(token)

    /** Every record of [kind] (one of [KINDS]) since [since], if [readable] allows it, a page at a time in ascending time. */
    suspend fun readAll(kind: String, since: Instant, readable: Set<String>, each: suspend (List<Record>) -> Unit) {
        val type = KINDS[kind] ?: return
        readKind(type, TimeRangeFilter.after(since), readable, each)
    }

    private suspend fun <T : Record> readKind(
        type: KClass<T>,
        filter: TimeRangeFilter,
        readable: Set<String>,
        each: suspend (List<Record>) -> Unit,
    ) {
        if (HealthPermission.getReadPermission(type) !in readable) return
        var page: String? = null
        do {
            val answer = client.readRecords(ReadRecordsRequest(type, filter, pageSize = PAGE, pageToken = page))
            if (answer.records.isNotEmpty()) each(answer.records)
            page = answer.pageToken?.takeIf { it.isNotEmpty() }
        } while (page != null)
    }

    /** A weighing, marked as the scale's, with [clientId] so writing it twice keeps one copy. */
    suspend fun saveWeight(atMs: Long, kg: Double, clientId: String) {
        val at = Instant.ofEpochMilli(atMs)
        val metadata = Metadata.autoRecorded(Device(Device.TYPE_SCALE, "Renpho", "QN-Scale"), clientId, 1)
        client.insertRecords(listOf(WeightRecord(at, ZoneId.systemDefault().rules.getOffset(at), Mass.kilograms(kg), metadata)))
    }

    /** Takes a weighing xrnfit wrote out of Health Connect, by its client id. */
    suspend fun deleteWeight(clientId: String) {
        client.deleteRecords(WeightRecord::class, recordIdsList = emptyList(), clientRecordIdsList = listOf(clientId))
    }

    /**
     * The watch's records; their client ids make a second write of the same data replace the first.
     * Only kinds xrnfit may write go: one record of a kind not allowed would refuse its whole chunk.
     */
    /** Returns the records written: those of the kinds xrnfit may write. */
    suspend fun write(records: List<Record>): List<Record> {
        val allowed = granted()
        val writable = records.filter { HealthPermission.getWritePermission(it::class) in allowed }
        for (part in writable.chunked(WRITE_CHUNK)) client.insertRecords(part)
        return writable
    }

    companion object {
        private const val PAGE = 1000
        private const val WRITE_CHUNK = 500

        /** The kinds a full read for the hub takes, in order, by the names their cursors are kept under. */
        val KINDS: Map<String, KClass<out Record>> = linkedMapOf(
            "steps" to StepsRecord::class,
            "heart" to HeartRateRecord::class,
            "resting" to RestingHeartRateRecord::class,
            "sleep" to SleepSessionRecord::class,
            "weight" to WeightRecord::class,
            "spo2" to OxygenSaturationRecord::class,
            "distance" to DistanceRecord::class,
            "energy" to ActiveCaloriesBurnedRecord::class,
        )

        /** When a record was, for a full read's cursor: its time, or its start. */
        fun timeOf(record: Record): Long = when (record) {
            is StepsRecord -> record.startTime
            is HeartRateRecord -> record.startTime
            is RestingHeartRateRecord -> record.time
            is SleepSessionRecord -> record.startTime
            is WeightRecord -> record.time
            is OxygenSaturationRecord -> record.time
            is DistanceRecord -> record.startTime
            is ActiveCaloriesBurnedRecord -> record.startTime
            else -> Instant.EPOCH
        }.toEpochMilli()

        private val ACTIVITY: Set<KClass<out Record>> = setOf(DistanceRecord::class, ActiveCaloriesBurnedRecord::class)

        /** The kinds read for upload. */
        val TYPES: Set<KClass<out Record>> = setOf(
            StepsRecord::class,
            HeartRateRecord::class,
            RestingHeartRateRecord::class,
            SleepSessionRecord::class,
            WeightRecord::class,
            OxygenSaturationRecord::class,
        ) + (if (HUB_TAKES_ACTIVITY) ACTIVITY else emptySet())
        val READ: Set<String> = TYPES.map { HealthPermission.getReadPermission(it) }.toSet()

        /** Asked for now, so turning [HUB_TAKES_ACTIVITY] on later needs no new permission. */
        private val READ_LATER: Set<String> = ACTIVITY.map { HealthPermission.getReadPermission(it) }.toSet()
        val WRITE_WEIGHT: String = HealthPermission.getWritePermission(WeightRecord::class)

        /** What xrnfit writes for the watch, now that it talks to it itself. */
        val WRITE_WATCH: Set<String> = setOf(
            HealthPermission.getWritePermission(StepsRecord::class),
            HealthPermission.getWritePermission(HeartRateRecord::class),
            HealthPermission.getWritePermission(RestingHeartRateRecord::class),
            HealthPermission.getWritePermission(SleepSessionRecord::class),
            HealthPermission.getWritePermission(DistanceRecord::class),
            HealthPermission.getWritePermission(ActiveCaloriesBurnedRecord::class),
            HealthPermission.getWritePermission(OxygenSaturationRecord::class),
        )
        const val BACKGROUND: String = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
        val ALL: Set<String> = READ + READ_LATER + WRITE_WEIGHT + WRITE_WATCH + BACKGROUND
    }
}

/** A Health Connect record as the hub takes it, or null for a kind xrnfit doesn't send. */
fun upOf(record: Record): Up? {
    val id = record.metadata.id
    return when (record) {
        is StepsRecord -> StepsUp(id, record.startTime.toEpochMilli(), record.endTime.toEpochMilli(), record.count)
        is HeartRateRecord -> HeartUp(id, record.samples.map { it.time.toEpochMilli() to it.beatsPerMinute })
        is RestingHeartRateRecord -> RestingUp(id, record.time.toEpochMilli(), record.beatsPerMinute)
        is SleepSessionRecord -> SleepUp(
            id,
            record.startTime.toEpochMilli(),
            record.endTime.toEpochMilli(),
            record.stages.map { Stage(it.startTime.toEpochMilli(), it.endTime.toEpochMilli(), stageName(it.stage)) },
        )
        is WeightRecord -> WeightUp(id, record.time.toEpochMilli(), record.weight.inKilograms)
        is OxygenSaturationRecord -> ReadingsUp(id, Reading.SPO2, listOf(record.time.toEpochMilli() to Math.round(record.percentage.value)))
        is DistanceRecord -> if (HUB_TAKES_ACTIVITY) AmountUp(id, Amount.DISTANCE, record.startTime.toEpochMilli(), record.endTime.toEpochMilli(), record.distance.inMeters) else null
        is ActiveCaloriesBurnedRecord ->
            if (HUB_TAKES_ACTIVITY) AmountUp(id, Amount.ACTIVE_ENERGY, record.startTime.toEpochMilli(), record.endTime.toEpochMilli(), record.energy.inKilocalories) else null
        else -> null
    }
}
