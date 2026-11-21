package com.xern.xrnfit.watch.activity

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ActivityFileTest {
    @Test fun every_fixture_passes_its_crc() {
        for (name in Fixtures.ALL) assertTrue(name, ActivityFile.crcOk(Fixtures.load(name)))
    }

    @Test fun a_flipped_byte_fails_the_crc_and_the_file_is_unsupported() {
        for (name in Fixtures.ALL) {
            val good = Fixtures.load(name)
            for (at in listOf(0, 7, 8, good.size / 2, good.size - 5, good.size - 1)) {
                val bad = good.copyOf().also { it[at] = (it[at].toInt() xor 0x01).toByte() }
                assertFalse("$name byte $at", ActivityFile.crcOk(bad))
                val parsed = ActivityFile.parse(bad)
                assertTrue("$name byte $at: $parsed", parsed is Parsed.Unsupported)
                assertEquals("bad CRC", (parsed as Parsed.Unsupported).why)
            }
        }
    }

    @Test fun every_fixture_parses() {
        for (name in Fixtures.ALL) {
            val parsed = ActivityFile.parse(Fixtures.load(name))
            val what = when (parsed) {
                is Parsed.Minutes -> "${parsed.samples.size} minutes, ${parsed.samples.count { it.steps > 0 }} with steps, " +
                    "${parsed.samples.count { it.heartRate != null }} heart rates, ${parsed.samples.count { it.spo2 != null }} SpO2, " +
                    "${parsed.samples.count { it.stress != null }} stress"
                is Parsed.Summary -> parsed.day.toString()
                is Parsed.Manual -> parsed.samples.toString()
                is Parsed.Sleep -> parsed.night.toString()
                is Parsed.Unsupported -> throw AssertionError("$name: ${parsed.why}")
            }
            println("$name: $what")
        }
    }

    @Test fun the_fixtures_give_the_kind_of_result_their_ids_say() {
        val minutes = mapOf(Fixtures.WINTER_DETAILS to 300, Fixtures.SHORT_DETAILS to 2, Fixtures.EVENING_DETAILS to 200)
        for ((name, count) in minutes) assertEquals(name, count, (ActivityFile.parse(Fixtures.load(name)) as Parsed.Minutes).samples.size)
        for (name in listOf(Fixtures.WINTER_SUMMARY, Fixtures.SHORT_SUMMARY, Fixtures.EVENING_SUMMARY)) {
            assertTrue(name, ActivityFile.parse(Fixtures.load(name)) is Parsed.Summary)
        }
        for (name in listOf(Fixtures.SPO2_CHECK, Fixtures.STRESS_CHECK, Fixtures.HEART_CHECK)) {
            assertEquals(name, 1, (ActivityFile.parse(Fixtures.load(name)) as Parsed.Manual).samples.size)
        }
        for (name in listOf(Fixtures.NIGHT, Fixtures.NIGHT_LATER)) {
            assertTrue(name, ActivityFile.parse(Fixtures.load(name)) is Parsed.Sleep)
        }
    }

    @Test fun a_file_shorter_than_an_id_is_unsupported_without_an_id() {
        for (size in 0..6) {
            val parsed = ActivityFile.parse(ByteArray(size)) as Parsed.Unsupported
            assertNull(parsed.id)
        }
        assertFalse(ActivityFile.crcOk(ByteArray(3)))
    }

    @Test fun a_file_with_no_room_for_pad_and_crc_is_unsupported_with_its_id() {
        val file = Fixtures.load(Fixtures.SPO2_CHECK).copyOf(11)
        val parsed = ActivityFile.parse(file) as Parsed.Unsupported
        assertEquals(FileId.parse(file), parsed.id)
    }

    @Test fun workout_files_and_unknown_subtypes_are_unsupported() {
        val workout = FileId(Fixtures.EVENING_START, 44, version = 3, type = 1, subtype = 8, detail = 0)
        assertTrue(ActivityFile.parse(Fixtures.file(workout, ByteArray(20))) is Parsed.Unsupported)
        val unknown = FileId(Fixtures.EVENING_START, 44, version = 1, type = 0, subtype = 0x0a, detail = 0)
        assertTrue(ActivityFile.parse(Fixtures.file(unknown, ByteArray(20))) is Parsed.Unsupported)
        val manualSummary = FileId(Fixtures.EVENING_START, 44, version = 1, type = 0, subtype = 6, detail = 1)
        assertTrue(ActivityFile.parse(Fixtures.file(manualSummary, ByteArray(20))) is Parsed.Unsupported)
    }

    @Test fun unknown_versions_are_unsupported_and_say_so() {
        val cases = listOf(0x00 to 0 to 5, 0x00 to 1 to 6, 0x03 to 0 to 3, 0x06 to 0 to 3, 0x08 to 0 to 6)
        for ((kind, version) in cases) {
            val (subtype, detail) = kind
            val id = FileId(Fixtures.EVENING_START, 44, version, type = 0, subtype = subtype, detail = detail)
            val parsed = ActivityFile.parse(Fixtures.file(id, ByteArray(64))) as Parsed.Unsupported
            assertTrue(parsed.why, parsed.why.contains("version $version"))
        }
    }

    @Test fun no_file_makes_the_parser_throw() {
        // Every fixture cut at every length, then random bodies for every parser and version.
        for (name in Fixtures.ALL) {
            val good = Fixtures.load(name)
            for (size in 0 until good.size) ActivityFile.parse(Fixtures.withCrc(good.copyOf(size)))
        }
        val random = Random(20261115)
        val kinds = listOf(0x00 to 0, 0x00 to 1, 0x03 to 0, 0x06 to 0, 0x08 to 0, 0x08 to 1)
        repeat(2000) {
            val (subtype, detail) = kinds[random.nextInt(kinds.size)]
            val id = FileId(Fixtures.EVENING_START, 44, version = random.nextInt(0, 7), type = 0, subtype = subtype, detail = detail)
            ActivityFile.parse(Fixtures.file(id, random.nextBytes(random.nextInt(0, 300))))
        }
    }
}
