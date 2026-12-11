package com.xern.xrnfit.watch

import androidx.health.connect.client.records.SleepSessionRecord
import com.xern.xrnfit.watch.activity.ActivityFile
import com.xern.xrnfit.watch.activity.FileId
import com.xern.xrnfit.watch.activity.Fixtures
import com.xern.xrnfit.watch.activity.Night
import com.xern.xrnfit.watch.activity.Parsed
import com.xern.xrnfit.watch.activity.SleepStage
import com.xern.xrnfit.watch.activity.StageSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** Which sleeps are one record in Health Connect, and so on the hub: the client id decides. */
class SleepIdsTest {
    private fun at(time: String) = Fixtures.sydney("2026-03-15T$time")

    private fun sleep(bed: Long, wake: Long) =
        Parsed.Sleep(FileId(wake, 44, 2, 0, 8, 0), Night(bed, wake, listOf(StageSpan(bed, wake - 60, SleepStage.LIGHT), StageSpan(wake - 60, wake, SleepStage.DEEP)), emptyList(), false))

    private fun sessions(parsed: List<Parsed>, minutesFrom: Long = 0) =
        WatchRecords.of(parsed, version = 1, sleepMinutesFrom = minutesFrom).filterIsInstance<SleepSessionRecord>()

    // A nap split by a short wake, 13:05 to 13:25 and 13:35 to 14:10: both started in the 13:00 hour,
    // so both were "xw-sleep-<hour>" and Health Connect kept only the second half.
    @Test fun two_sleeps_that_start_in_the_same_hour_are_two_records() {
        val ids = sessions(listOf(sleep(at("13:05:00"), at("13:25:00")), sleep(at("13:35:00"), at("14:10:00")))).map { it.metadata.clientRecordId }
        assertEquals(2, ids.distinct().size)
    }

    @Test fun a_night_the_watch_sends_again_longer_replaces_the_first_copy() {
        val parsed = listOf(Fixtures.NIGHT, Fixtures.NIGHT_LATER).map { ActivityFile.parse(Fixtures.load(it)) }
        val nights = sessions(parsed)
        assertEquals(1, nights.map { it.metadata.clientRecordId }.distinct().size)
        assertEquals(at("07:31:00"), nights.last().endTime.epochSecond / 60 * 60)
    }

    // Nights written before the switch went to Health Connect and the hub under the hour id; written
    // again (the watch re-sending one, the archive read again), they must replace that copy.
    @Test fun a_sleep_from_before_the_switch_keeps_its_hour_id_and_one_after_it_its_minute() {
        val bed = at("13:05:00")
        val switched = at("13:30:00")
        val (before, after) = sessions(listOf(sleep(bed, at("13:25:00")), sleep(at("13:35:00"), at("14:10:00"))), minutesFrom = switched)
        assertEquals("xw-sleep-${bed / 3600}", before.metadata.clientRecordId)
        assertEquals("xw-sleep-m${at("13:35:00") / 60}", after.metadata.clientRecordId)
        assertNotEquals(before.metadata.clientRecordId, after.metadata.clientRecordId)
    }

    @Test fun the_round_that_writes_only_what_changed_uses_the_same_ids() {
        val written = WrittenRecords(sleepMinutesFrom = at("13:30:00"))
        val nap = listOf(sleep(at("13:35:00"), at("14:10:00")))
        val first = written.fresh(nap, version = 1)
        assertEquals(sessions(nap, minutesFrom = at("13:30:00")).map { it.metadata.clientRecordId }, first.map { it.first.metadata.clientRecordId }.filter { it!!.startsWith("xw-sleep") })
    }
}
