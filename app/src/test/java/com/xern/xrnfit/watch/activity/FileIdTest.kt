package com.xern.xrnfit.watch.activity

import com.xern.xrnfit.watch.activity.Fixtures.hex
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Gadgetbridge's XiaomiActivityFileIdTest vectors, and the watch's own ids. */
class FileIdTest {
    @Test fun a_sports_id_decodes_as_gadgetbridge_reads_it() {
        assertEquals(FileId(1697182497, tzQuarters = 4, version = 3, type = 1, subtype = 8, detail = 0), FileId.parse(hex("21F328650403A0")))
    }

    @Test fun an_id_encodes_to_gadgetbridges_bytes() {
        // GB builds this from odd arguments (type 3, detail 8) that its shifts fold into flags 8c.
        val id = FileId(1697182497, tzQuarters = 4, version = 0, type = 1, subtype = 3, detail = 0)
        assertArrayEquals(hex("21F3286504008C"), id.bytes())
        assertEquals(id, FileId.parse(hex("21F3286504008C")))
    }

    @Test fun a_list_of_two_ids_decodes_and_encodes_back() {
        val bytes = hex("21F328650403A021F3286504008C")
        val ids = FileId.list(bytes)
        assertEquals(2, ids.size)
        assertArrayEquals(bytes, ids.flatMap { it.bytes().toList() }.toByteArray())
    }

    @Test fun a_list_that_isnt_whole_ids_is_empty() {
        assertTrue(FileId.list(hex("21F328650403A021F3286504008C").copyOf(13)).isEmpty())
        assertTrue(FileId.list(ByteArray(0)).isEmpty())
    }

    @Test fun ids_with_no_timestamp_and_no_version_are_skipped() {
        val zero = FileId.parse(ByteArray(7))
        assertEquals(0L, zero.timestamp)
        assertEquals(0, zero.version)
        assertEquals(listOf(FileId.parse(hex("21F328650403A0"))), FileId.list(ByteArray(7) + hex("21F328650403A0")))
    }

    @Test fun the_watchs_ids_round_trip_and_name_their_files_by_epoch_seconds() {
        for (name in Fixtures.ALL) {
            val raw = Fixtures.load(name).copyOf(7)
            val id = FileId.parse(raw)
            assertArrayEquals(name, raw, id.bytes())
            // GB's name is local time; ours keeps GB's type, subtype, detail and version part.
            assertTrue(name, name.endsWith(id.name.substringAfter('_') + ".bin"))
        }
        assertEquals("1773472801_00_00_00_v3", FileId.parse(Fixtures.load(Fixtures.EVENING_DETAILS)).name)
        assertEquals("1773478817_00_06_00_v1", FileId.parse(Fixtures.load(Fixtures.SPO2_CHECK)).name)
    }

    @Test fun a_time_zone_west_of_utc_is_negative_and_encodes_back() {
        // From Gadgetbridge's ManualSamplesParserTest: f4 is UTC-3.
        val id = FileId.parse(hex("EFB9856AF40118"))
        assertEquals(-12, id.tzQuarters)
        assertEquals(1, id.version)
        assertEquals(6, id.subtype)
        assertArrayEquals(hex("EFB9856AF40118"), id.bytes())
    }

    @Test fun an_id_is_read_at_an_offset() {
        assertEquals(FileId.parse(hex("21F3286504008C")), FileId.parse(hex("21F328650403A021F3286504008C"), 7))
    }

    @Test fun a_timestamp_past_2038_stays_positive() {
        val id = FileId.parse(hex("FFFFFFFF000300"))
        assertEquals(0xffffffffL, id.timestamp)
        assertArrayEquals(hex("FFFFFFFF000300"), id.bytes())
    }
}
