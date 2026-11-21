package com.xern.xrnfit.watch

import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import com.xern.xrnfit.watch.activity.ActivityFile
import com.xern.xrnfit.watch.activity.FileId
import com.xern.xrnfit.watch.activity.Fixtures
import com.xern.xrnfit.watch.activity.Minute
import com.xern.xrnfit.watch.activity.Night
import com.xern.xrnfit.watch.activity.Parsed
import com.xern.xrnfit.watch.activity.SleepStage
import com.xern.xrnfit.watch.activity.StageSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** The made-up evening's files as Health Connect records: what the hub then gets. */
class WatchRecordsTest {
    private val parsed = listOf(Fixtures.EVENING_DETAILS, Fixtures.EVENING_SUMMARY).map { ActivityFile.parse(Fixtures.load(it)) }
    private val records = WatchRecords.of(parsed, version = 1)

    @Test fun steps_are_a_record_per_minute_that_has_steps_on_the_minute() {
        val steps = records.filterIsInstance<StepsRecord>().sortedBy { it.startTime }
        assertEquals(listOf(41L, 63L, 58L, 12L, 35L, 27L), steps.map { it.count })
        // Gadgetbridge's rows on the hub start on the minute too: 18:27:00 for the sample at 18:27:01.
        assertEquals(Instant.ofEpochSecond(Fixtures.evening("18:27:00")), steps[0].startTime)
        assertEquals(60, steps[0].endTime.epochSecond - steps[0].startTime.epochSecond)
        assertEquals(11 * 3600, steps[0].startZoneOffset!!.totalSeconds) // the zone the watch recorded in
        assertEquals("xw-steps-${Fixtures.evening("18:27:00") / 60}", steps[0].metadata.clientRecordId)
    }

    @Test fun heart_rate_is_one_series_per_hour_of_the_file() {
        val hearts = records.filterIsInstance<HeartRateRecord>().sortedBy { it.startTime }
        assertEquals(listOf(listOf(81L), listOf(66L, 70L, 74L), listOf(92L, 88L), listOf(64L)), hearts.map { h -> h.samples.map { it.beatsPerMinute } })
        assertEquals(Instant.ofEpochSecond(Fixtures.evening("18:32:01")), hearts[0].startTime)
        assertEquals(1, hearts[0].endTime.epochSecond - hearts[0].startTime.epochSecond) // one sample: a second long
        assertTrue(hearts.all { it.metadata.clientRecordId!!.startsWith("xw-hr-${Fixtures.EVENING_START}-") })
    }

    @Test fun resting_heart_rate_comes_from_the_day_summary() {
        assertEquals(listOf(68L), records.filterIsInstance<RestingHeartRateRecord>().map { it.beatsPerMinute })
    }

    @Test fun fetching_the_growing_file_again_gives_the_same_ids_so_records_are_replaced() {
        val again = WatchRecords.of(parsed, version = 2)
        assertEquals(records.map { it.metadata.clientRecordId }, again.map { it.metadata.clientRecordId })
        assertTrue(again.all { it.metadata.clientRecordVersion == 2L })
    }

    // Each fetch of today's file used to write every minute again, so every record went to the hub again.
    @Test fun fetching_the_same_file_again_writes_only_what_changed() {
        val written = WrittenRecords()
        val first = written.fresh(parsed, version = 1)
        assertEquals(records.size, first.size)
        written.wrote(first)
        assertEquals(emptyList<Any>(), written.fresh(parsed, version = 2))
        val minutes = parsed.filterIsInstance<Parsed.Minutes>().single()
        val walked = minutes.samples.first { it.steps in 1..100_000 }
        val grown = parsed.map { p ->
            if (p === minutes) minutes.copy(samples = minutes.samples.map { if (it === walked) it.copy(steps = it.steps + 5) else it }) else p
        }
        val changed = written.fresh(grown, version = 3)
        assertEquals(listOf("xw-steps-${walked.at / 60}"), changed.map { it.first.metadata.clientRecordId })
        assertEquals(3L, changed.single().first.metadata.clientRecordVersion)
    }

    @Test fun a_night_without_stage_data_is_written_without_stages() {
        val bed = Fixtures.evening("23:00:00")
        val wake = bed + 7 * 3600
        val id = FileId(bed, 44, 5, 0, 8, 1)
        val filler = Parsed.Sleep(id, Night(bed, wake, listOf(StageSpan(bed, wake, SleepStage.LIGHT)), emptyList(), false))
        val session = WatchRecords.of(listOf(filler)).filterIsInstance<SleepSessionRecord>().single()
        assertTrue(session.stages.isEmpty())
        val real = Parsed.Sleep(id, Night(bed, wake, listOf(StageSpan(bed, bed + 3600, SleepStage.LIGHT), StageSpan(bed + 3600, wake, SleepStage.DEEP)), emptyList(), false))
        assertEquals(2, WatchRecords.of(listOf(real)).filterIsInstance<SleepSessionRecord>().single().stages.size)
    }

    @Test fun distance_energy_and_blood_oxygen_come_per_minute_with_stable_ids() {
        val id = (parsed.first() as Parsed.Minutes).id
        val at = Fixtures.EVENING_START // 18:20:01, so the records start on the minute
        val p = Parsed.Minutes(id, listOf(
            Minute(at, steps = 90, heartRate = 100, spo2 = 97, stress = 30, activeKcal = 4, distanceM = 62),
            Minute(at + 60, steps = 0, heartRate = null, spo2 = 0, stress = null, activeKcal = 0, distanceM = 0),
            Minute(at + 120, steps = 5, heartRate = null, spo2 = 120, stress = null, activeKcal = 500, distanceM = 5000),
        ))
        val r = WatchRecords.of(listOf(p), version = 1)
        val dist = r.filterIsInstance<DistanceRecord>().single()
        assertEquals(62.0, dist.distance.inMeters, 1e-9)
        assertEquals("xw-dist-${(at - at % 60) / 60}", dist.metadata.clientRecordId)
        assertEquals(at - at % 60, dist.startTime.epochSecond)
        val kcal = r.filterIsInstance<ActiveCaloriesBurnedRecord>().single()
        assertEquals(4.0, kcal.energy.inKilocalories, 1e-9)
        assertEquals("xw-kcal-${(at - at % 60) / 60}", kcal.metadata.clientRecordId)
        // 0 means not measured; 120% and 5 km in a minute aren't possible: none of them become records.
        assertEquals(listOf(97.0), r.filterIsInstance<OxygenSaturationRecord>().map { it.percentage.value })
    }
}
