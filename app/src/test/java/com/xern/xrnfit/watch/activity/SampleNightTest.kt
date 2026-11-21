package com.xern.xrnfit.watch.activity

import androidx.health.connect.client.records.SleepSessionRecord
import com.xern.xrnfit.watch.WatchRecords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A made-up night in the watch's own sleep files (src/test/resources/sample/watch): two files, the
 * night up to 06:47, then the same night again up to 07:31 after a stretch awake, as the watch
 * writes them when someone dozes off again.
 */
class SampleNightTest {
    private fun at(dateTime: String) = Fixtures.sydney(dateTime)

    private fun night(name: String) = (ActivityFile.parse(Fixtures.load(name)) as Parsed.Sleep).night

    private fun minutes(n: Night) = n.stages.groupBy { it.stage }.mapValues { (_, spans) -> spans.sumOf { it.end - it.start } / 60 }

    @Test fun the_first_file_is_the_night_to_six_forty_seven() {
        val n = night(Fixtures.NIGHT)
        assertEquals(at("2026-03-14T23:05:00"), n.bedTime - n.bedTime % 60)
        assertEquals(at("2026-03-15T06:47:00"), n.wakeTime - n.wakeTime % 60)
        assertEquals(mapOf(SleepStage.LIGHT to 280L, SleepStage.DEEP to 120L, SleepStage.REM to 55L, SleepStage.AWAKE to 7L), minutes(n))
        // The stages fill the night: each starts where the last ended, the last at the wake time.
        assertTrue(n.stages.zipWithNext().all { (a, b) -> a.end == b.start })
        assertEquals(n.wakeTime, n.stages.last().end)
        // No heart-rate series in the watch's files; the SpO2 series and the other packets are stepped over.
        assertTrue(n.heartRate.isEmpty())
        assertEquals(false, n.awake)
    }

    @Test fun the_second_file_carries_on_to_seven_thirty_one_with_the_time_awake() {
        val n = night(Fixtures.NIGHT_LATER)
        assertEquals(night(Fixtures.NIGHT).bedTime, n.bedTime)
        assertEquals(at("2026-03-15T07:31:00"), n.wakeTime - n.wakeTime % 60)
        assertEquals(mapOf(SleepStage.LIGHT to 302L, SleepStage.DEEP to 120L, SleepStage.REM to 55L, SleepStage.AWAKE to 29L), minutes(n))
    }

    @Test fun both_files_are_one_night_in_health_connect_and_the_later_one_wins() {
        val parsed = listOf(Fixtures.NIGHT, Fixtures.NIGHT_LATER).map { ActivityFile.parse(Fixtures.load(it)) }
        val sessions = WatchRecords.of(parsed).filterIsInstance<SleepSessionRecord>()
        assertEquals(1, sessions.map { it.metadata.clientRecordId }.distinct().size)
        assertEquals(at("2026-03-15T07:31:00"), sessions.last().endTime.epochSecond - sessions.last().endTime.epochSecond % 60)
        assertEquals(13, sessions.last().stages.size)
    }

    @Test fun the_morning_spot_check() {
        val check = (ActivityFile.parse(Fixtures.load(Fixtures.HEART_CHECK)) as Parsed.Manual).samples.single()
        assertEquals(ManualKind.HEART_RATE to 71, check.kind to check.value)
    }
}
