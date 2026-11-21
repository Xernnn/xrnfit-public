package com.xern.xrnfit.watch.activity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DailySummaryTest {
    private fun day(file: ByteArray) = (ActivityFile.parse(file) as Parsed.Summary).day

    @Test fun the_evening_summary_has_its_steps_and_heart_rates() {
        val day = day(Fixtures.load(Fixtures.EVENING_SUMMARY))
        assertEquals(DaySummary(Fixtures.EVENING_START, steps = 236, restingHeartRate = 68, minHeartRate = 64, maxHeartRate = 92, avgHeartRate = 76), day)
    }

    @Test fun the_slot_table_lines_up_with_the_watchs_v5_layout() {
        // The SpO2 slots come after 30 bytes of others; their times landing at the end of the
        // details' SpO2 minutes, 98 (20:50) and 95 (21:00), says every slot before took its width.
        val file = Fixtures.load(Fixtures.EVENING_SUMMARY)
        val values = DailySummary.decode(FileId.parse(file), file)!!
        assertEquals(Fixtures.evening("20:31:00"), values[5]) // max heart rate time
        assertEquals(Fixtures.evening("21:11:00"), values[7]) // min heart rate time
        assertEquals(98L, values[16])
        assertEquals(Fixtures.evening("20:51:00"), values[17])
        assertEquals(95L, values[18])
        assertEquals(Fixtures.evening("21:01:00"), values[19])
        // The watch writes 30 slots: bits 30 and 31 are clear and the body ends there.
        assertNull(values[30])
        assertNull(values[31])
    }

    @Test fun a_summary_with_nothing_measured_has_zero_steps_and_no_heart_rates() {
        for (name in listOf(Fixtures.SHORT_SUMMARY)) {
            val day = day(Fixtures.load(name))
            assertEquals(name, 0L, day.steps)
            assertNull(name, day.restingHeartRate)
            assertNull(name, day.minHeartRate)
            assertNull(name, day.maxHeartRate)
            assertNull(name, day.avgHeartRate)
        }
    }

    // Gadgetbridge's DailySummaryParserTest bodies, with a CRC added: every slot a recognisable value.
    private fun v5Body(restingHr: Int = 60) = Fixtures.le(57) {
        putInt(12345) // 0 steps
        putShort(250) // 1 active calories
        put(75) // 2 reserved
        put(restingHr.toByte()) // 3 resting HR
        put(180.toByte()) // 4 max HR
        putInt(1700001000) // 5 max HR time
        put(55) // 6 min HR
        putInt(1700002000) // 7 min HR time
        put(80) // 8 avg HR
        put(40) // 9 avg stress
        put(90) // 10 max stress
        put(10) // 11 min stress
        put(byteArrayOf(1, 1, 1)) // 12 standing
        putShort(2200) // 13 calories
        putShort(480) // 14 recovery hours
        put(96) // 15 reserved
        put(99) // 16 max SpO2
        putInt(1700003000) // 17 max SpO2 time
        put(92) // 18 min SpO2
        putInt(1700004000) // 19 min SpO2 time
        put(95) // 20 avg SpO2
        putShort(130) // 21 training load, day
        putShort(700) // 22 training load, week
        put(2) // 23 training load level
        put(5) // 24 vitality, light
        put(25) // 25 vitality, moderate
        put(40) // 26 vitality, high
        putShort(280) // 27 vitality, current
        put(3) // 28 reserved
        put(30) // 29 reserved
        putShort(7) // 30 reserved
        putShort(65) // 31 reserved
    }
    private fun v3Body() = v5Body().copyOf(41)
    private fun id(version: Int) = FileId(1700000000, tzQuarters = 4, version = version, type = 0, subtype = 0, detail = 1)
    private fun put(id: FileId, bitmap: ByteArray, body: ByteArray) = Fixtures.file(id, bitmap + body)

    @Test fun v3_with_every_bit_set_reads_slots_0_to_20() {
        val file = put(id(3), byteArrayOf(-1, -1, -1), v3Body())
        assertEquals(DaySummary(1700000000, steps = 12345, restingHeartRate = 60, minHeartRate = 55, maxHeartRate = 180, avgHeartRate = 80), day(file))
        val values = DailySummary.decode(id(3), file)!!
        assertEquals(1700002000L, values[7])
        assertEquals(0x010101L, values[12])
        assertEquals(95L, values[20])
        assertTrue((21..31).all { values[it] == null })
    }

    @Test fun v3_with_one_bit_set_reads_only_that_slot() {
        // Slot 4, max heart rate: byte 0, bit 1 << (7 - 4).
        val day = day(put(id(3), byteArrayOf(0x08, 0, 0), v3Body()))
        assertEquals(DaySummary(1700000000, steps = null, restingHeartRate = null, minHeartRate = null, maxHeartRate = 180, avgHeartRate = null), day)
    }

    @Test fun v4_reads_like_v3() {
        assertEquals(day(put(id(3), byteArrayOf(-1, -1, -1), v3Body())), day(put(id(4), byteArrayOf(-1, -1, -1), v3Body())))
    }

    @Test fun v5_with_every_bit_set_reads_all_32_slots() {
        val file = put(id(5), byteArrayOf(-1, -1, -1, -1), v5Body())
        val values = DailySummary.decode(id(5), file)!!
        assertEquals(280L, values[27])
        assertEquals(65L, values[31])
        assertEquals(60, day(file).restingHeartRate)
    }

    @Test fun a_resting_heart_rate_of_0_or_255_is_null() {
        for (hr in listOf(0, 255)) assertNull(day(put(id(5), byteArrayOf(-1, -1, -1, -1), v5Body(restingHr = hr))).restingHeartRate)
    }

    @Test fun garbage_under_clear_bits_is_ignored() {
        val day = day(put(id(5), ByteArray(4), ByteArray(57) { -1 }))
        assertEquals(DaySummary(1700000000, null, null, null, null, null), day)
    }

    @Test fun an_unknown_summary_version_is_unsupported() {
        val parsed = ActivityFile.parse(put(id(99), ByteArray(4), v5Body()))
        assertTrue(parsed is Parsed.Unsupported)
    }
}
