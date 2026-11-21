package com.xern.xrnfit.watch.activity

import com.xern.xrnfit.watch.activity.Fixtures.hex
import com.xern.xrnfit.watch.activity.Fixtures.evening as at
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The made-up evening (see the sample README); the owner's real files get the same checks in the private repo's real.RealWatchFilesTest. */
class DailyDetailsTest {
    private fun minutes(file: ByteArray) = (ActivityFile.parse(file) as Parsed.Minutes).samples
    private val evening by lazy { minutes(Fixtures.load(Fixtures.EVENING_DETAILS)) }

    @Test fun the_evening_file_has_exactly_its_steps() {
        assertEquals(
            listOf(at("18:27:01") to 41, at("18:35:01") to 63, at("18:36:01") to 58, at("19:48:01") to 12, at("20:40:01") to 35, at("20:41:01") to 27),
            evening.filter { it.steps != 0 }.map { it.at to it.steps },
        )
    }

    @Test fun the_evening_file_has_exactly_its_heart_rates() {
        assertEquals(
            listOf(
                at("18:32:01") to 81, at("19:20:01") to 66, at("19:55:01") to 70, at("19:56:01") to 74,
                at("20:30:01") to 92, at("20:31:01") to 88, at("21:10:01") to 64,
            ),
            evening.filter { it.heartRate != null }.map { it.at to it.heartRate },
        )
    }

    @Test fun the_evening_minutes_add_up_to_the_evening_summary() {
        val summary = (ActivityFile.parse(Fixtures.load(Fixtures.EVENING_SUMMARY)) as Parsed.Summary).day
        assertEquals(summary.steps, evening.sumOf { it.steps }.toLong())
        assertEquals(summary.maxHeartRate, evening.mapNotNull { it.heartRate }.max())
        assertEquals(summary.minHeartRate, evening.mapNotNull { it.heartRate }.min())
    }

    @Test fun minutes_follow_each_other_from_the_file_timestamp() {
        assertEquals(200, evening.size)
        assertEquals(Fixtures.EVENING_START, evening.first().at)
        assertEquals(at("18:20:01"), evening.first().at)
        evening.forEachIndexed { i, m -> assertEquals(Fixtures.EVENING_START + i * 60L, m.at) }
    }

    @Test fun the_spot_checks_appear_in_their_minutes() {
        // The manual-sample files: SpO2 96 taken at 20:00:17, stress 42 at 20:01:40.
        assertEquals(96, evening.single { it.at == at("20:00:01") }.spo2)
        assertEquals(42, evening.single { it.at == at("20:01:01") }.stress)
        assertTrue(evening.mapNotNull { it.spo2 }.all { it in 90..100 })
        assertTrue(evening.mapNotNull { it.stress }.all { it in 1..100 })
    }

    @Test fun walking_minutes_carry_distance_and_calories() {
        val walk = evening.single { it.at == at("18:27:01") }
        assertEquals(29, walk.distanceM)
        assertEquals(0, walk.activeKcal)
        assertEquals(2, evening.single { it.at == at("20:40:01") }.activeKcal)
    }

    @Test fun a_minute_with_nothing_measured_has_null_readings() {
        val quiet = evening.first()
        assertEquals(0, quiet.steps)
        assertNull(quiet.heartRate) // stored 0
        assertNull(quiet.spo2) // stored 0
        assertNull(quiet.stress) // stored 255
        assertEquals(0, quiet.distanceM) // the header has distance, so 0 is a reading
    }

    @Test fun a_cut_short_last_record_keeps_the_minutes_before_it() {
        val file = Fixtures.load(Fixtures.EVENING_DETAILS)
        val cut = Fixtures.withCrc(file.copyOf(file.size - 4 - 4)) // 4 of the last record's 9 bytes gone
        val kept = minutes(cut)
        assertEquals(199, kept.size)
        assertEquals(evening.take(199), kept)
    }

    @Test fun the_other_details_files_parse_whole() {
        val short = minutes(Fixtures.load(Fixtures.SHORT_DETAILS))
        assertEquals(2, short.size)
        assertTrue(short.all { it.steps == 0 && it.heartRate == null && it.spo2 == null && it.stress == null })
        val winter = minutes(Fixtures.load(Fixtures.WINTER_DETAILS))
        assertEquals(300, winter.size)
        // UTC+10 in July: the walk from 03:20 to 03:49, thirty minutes of steps.
        val walk = winter.filter { it.steps > 0 }
        assertEquals(Fixtures.sydney("2026-07-02T03:20:00"), walk.first().at)
        assertEquals(30, walk.size)
        assertEquals((winter.mapNotNull { it.heartRate }).max(), 104)
    }

    @Test fun the_extra_byte_bit_takes_one_more_byte_after_the_record() {
        // Version 2, only the first group (steps word) present and valid.
        val id = FileId(Fixtures.EVENING_START, 44, version = 2, type = 0, subtype = 0, detail = 0)
        // 0x4064: the extra-byte bit and 100 steps, then the extra byte; 0x0005: 5 steps.
        val file = Fixtures.file(id, hex("F0000000" + "6440" + "AA" + "0500"))
        assertEquals(listOf(100, 5), minutes(file).map { it.steps })
    }

    @Test fun version_4_reads_two_more_groups_after_stress() {
        // Steps word, HR, SpO2, stress, then the light and body-momentum words.
        val id = FileId(Fixtures.EVENING_START, 44, version = 4, type = 0, subtype = 0, detail = 0)
        val header = "B" + "0" + "0" + "0" + "C" + "0" + "0" + "C" + "C" + "8" + "8" + "0"
        val record = "0A00" + "48" + "61" + "1E" + "FFFF" + "FFFF"
        val m = minutes(Fixtures.file(id, hex(header + record + record)))
        assertEquals(2, m.size)
        assertEquals(Minute(Fixtures.EVENING_START, steps = 10, heartRate = 72, spo2 = 97, stress = 30, activeKcal = null, distanceM = null), m[0])
        assertEquals(m[0].copy(at = Fixtures.EVENING_START + 60), m[1])
    }

    @Test fun a_header_with_no_groups_is_unsupported_rather_than_endless() {
        val id = FileId(Fixtures.EVENING_START, 44, version = 3, type = 0, subtype = 0, detail = 0)
        assertTrue(ActivityFile.parse(Fixtures.file(id, hex("0000000000" + "0102030405"))) is Parsed.Unsupported)
    }

    @Test fun heart_rates_of_255_are_null() {
        val id = FileId(Fixtures.EVENING_START, 44, version = 2, type = 0, subtype = 0, detail = 0)
        // Only the heart-rate group (the fifth) present.
        val m = minutes(Fixtures.file(id, hex("0000" + "C000" + "FF" + "00" + "48")))
        assertEquals(listOf(null, null, 72), m.map { it.heartRate })
    }
}
