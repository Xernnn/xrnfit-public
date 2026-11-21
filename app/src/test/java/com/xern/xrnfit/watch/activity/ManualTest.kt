package com.xern.xrnfit.watch.activity

import com.xern.xrnfit.watch.activity.Fixtures.hex
import com.xern.xrnfit.watch.activity.Fixtures.evening
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualTest {
    private fun samples(file: ByteArray) = (ActivityFile.parse(file) as Parsed.Manual).samples

    @Test fun the_watchs_e0_header_files_parse() {
        assertEquals(listOf(ManualSample(evening("20:00:17"), ManualKind.SPO2, 96)), samples(Fixtures.load(Fixtures.SPO2_CHECK)))
        assertEquals(listOf(ManualSample(evening("20:01:40"), ManualKind.STRESS, 42)), samples(Fixtures.load(Fixtures.STRESS_CHECK)))
        assertEquals(listOf(ManualSample(Fixtures.sydney("2026-03-15T07:52:30"), ManualKind.HEART_RATE, 71)), samples(Fixtures.load(Fixtures.HEART_CHECK)))
    }

    // Gadgetbridge's ManualSamplesParserTest packets: real v1 files with an ff header (and a good CRC).
    private val spo297 = "EFB9856AF4011800FFEFB9856A0261511E4648"
    private val stress40 = "65C0856AF4011800FF65C0856A03288CA20578"
    private val stress27 = "D1C3856AF4011800FFD1C3856A031BFBF91375"

    @Test fun gadgetbridges_v1_files_parse() {
        assertEquals(listOf(ManualSample(1787148783, ManualKind.SPO2, 97)), samples(hex(spo297)))
        assertEquals(listOf(ManualKind.STRESS to 40), samples(hex(stress40)).map { it.kind to it.value })
        assertEquals(listOf(ManualKind.STRESS to 27), samples(hex(stress27)).map { it.kind to it.value })
    }

    private fun v1(header: Int, records: String) =
        Fixtures.file(FileId(1773478817, 44, version = 1, type = 0, subtype = 6, detail = 0), byteArrayOf(header.toByte()) + hex(records))

    @Test fun a_v1_header_missing_the_time_type_or_value_bit_gives_no_samples() {
        for (header in listOf(0x00, 0x60, 0xA0, 0xC0)) assertTrue(samples(v1(header, "A123B5690260")).isEmpty())
        assertEquals(1, samples(v1(0xE0, "A123B5690260")).size)
        assertEquals(1, samples(v1(0xFF, "A123B5690260")).size)
    }

    @Test fun v1_heart_rate_is_read_and_odd_records_are_dropped_alone() {
        val got = samples(v1(0xE0, "A123B5690148" + "A223B5690441" + "A323B5690265" + "A423B5690300" + "A523B569032A"))
        assertEquals(
            listOf(ManualSample(1773478817, ManualKind.HEART_RATE, 72), ManualSample(1773478821, ManualKind.STRESS, 42)),
            got,
        )
    }

    @Test fun a_v1_body_that_isnt_whole_records_is_unsupported() {
        assertTrue(ActivityFile.parse(v1(0xE0, "A123B56902")) is Parsed.Unsupported)
        assertTrue(ActivityFile.parse(v1(0xE0, "")) is Parsed.Unsupported)
    }

    @Test fun a_v1_file_with_a_nonzero_pad_byte_is_unsupported() {
        val id = FileId(1773478817, 44, version = 1, type = 0, subtype = 6, detail = 0)
        assertTrue(ActivityFile.parse(Fixtures.file(id, hex("E0A123B5690260"), pad = 1)) is Parsed.Unsupported)
    }

    private fun v2(records: String) = Fixtures.file(FileId(1705611402, 0, version = 2, type = 0, subtype = 6, detail = 0), hex(records))

    @Test fun v2_reads_spo2_and_stress_and_skips_zero_values_and_temperature() {
        // Gadgetbridge's decodeVersion2 vector; GB keeps the temperature, xrnfit has no use for it.
        val got = samples(v2("8A90A965" + "12" + "63" + "C793A965" + "13" + "00" + "9698A965" + "13" + "1C" + "E79CA965" + "44" + "5A0E0000"))
        assertEquals(listOf(ManualSample(0x65A9908A, ManualKind.SPO2, 99), ManualSample(0x65A99896, ManualKind.STRESS, 28)), got)
    }

    @Test fun v2_two_byte_heart_rate_is_read() {
        assertEquals(listOf(ManualSample(0x65A9908A, ManualKind.HEART_RATE, 72)), samples(v2("8A90A965" + "21" + "4800")))
    }

    @Test fun v2_skips_unknown_types_by_their_length() {
        assertEquals(listOf(ManualKind.SPO2 to 98), samples(v2("8A90A965" + "65" + "780050003C00" + "9698A965" + "12" + "62")).map { it.kind to it.value })
    }

    @Test fun v2_keeps_samples_before_a_cut_short_record() {
        assertEquals(listOf(99), samples(v2("8A90A965" + "12" + "63" + "9698A965" + "44" + "5A0E")).map { it.value })
    }

    @Test fun values_outside_each_kinds_range_are_dropped() {
        assertTrue(samples(v1(0xFF, "A123B5690265")).isEmpty()) // SpO2 101
        assertTrue(samples(v1(0xFF, "A123B56901FF")).isEmpty()) // heart rate 255
        assertTrue(samples(v2("8A90A965" + "21" + "2C01")).isEmpty()) // heart rate 300
    }
}
