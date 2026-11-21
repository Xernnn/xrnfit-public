package com.xern.xrnfit.watch

import com.xern.xrnfit.health.Reading
import com.xern.xrnfit.watch.activity.FileId
import com.xern.xrnfit.watch.activity.ManualKind
import com.xern.xrnfit.watch.activity.ManualSample
import com.xern.xrnfit.watch.activity.Minute
import com.xern.xrnfit.watch.activity.Parsed
import org.junit.Assert.assertEquals
import org.junit.Test

class WatchExtrasTest {
    private val id = FileId.parse(byteArrayOf(0x45, 0x1B, 0xF9.toByte(), 0x6A, 0x2C, 0x03, 0x00))

    private fun minute(at: Long, stress: Int?) = Minute(at, steps = 0, heartRate = null, spo2 = null, stress = stress, activeKcal = null, distanceM = null)

    @Test fun stress_is_one_record_per_file_and_hour_without_the_watchs_zeros() {
        val hour = 1794729600L // on the hour
        val p = Parsed.Minutes(id, listOf(minute(hour + 60, 30), minute(hour + 120, 0), minute(hour + 3600, 44), minute(hour + 3660, null), minute(hour + 3720, 130)))
        val records = Extras.stress(listOf(p))
        assertEquals(listOf("xw-stress-${id.timestamp}-${hour / 3600}", "xw-stress-${id.timestamp}-${hour / 3600 + 1}"), records.map { it.id })
        assertEquals(listOf((hour + 60) * 1000 to 30L), records[0].samples)
        // 130 is past the hub's 100: held to it rather than refusing the batch.
        assertEquals(listOf((hour + 3600) * 1000 to 44L, (hour + 3720) * 1000 to 100L), records[1].samples)
        assertEquals(setOf(Reading.STRESS), records.map { it.reading }.toSet())
    }

    @Test fun a_manual_stress_reading_is_its_own_record() {
        val p = Parsed.Manual(id, listOf(ManualSample(1794730000, ManualKind.STRESS, 52), ManualSample(1794730100, ManualKind.HEART_RATE, 70), ManualSample(1794730200, ManualKind.STRESS, 0)))
        val records = Extras.stress(listOf(p))
        assertEquals(listOf("xw-stress-m1794730000"), records.map { it.id })
        assertEquals(listOf(1794730000L * 1000 to 52L), records[0].samples)
    }
}
