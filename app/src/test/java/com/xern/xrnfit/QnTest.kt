package com.xern.xrnfit

import com.xern.xrnfit.scale.QnEvent
import com.xern.xrnfit.scale.QnSession
import com.xern.xrnfit.scale.Reading
import com.xern.xrnfit.scale.ScaleProfile
import com.xern.xrnfit.scale.Target
import com.xern.xrnfit.scale.ADDRESS_TYPE_PUBLIC
import com.xern.xrnfit.scale.connectAddressType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A made-up weighing in the QN frames' own layout (src/test/resources/sample/qn-weighing.jsonl,
 * written by tools/make_samples.py), and frames made up to the same rules. They follow a weighing
 * captured from the owner's scale, which the private repo checks in real.RealScaleTest.
 */
class QnTest {
    private fun hex(text: String) = text.split(" ").map { it.toInt(16).toByte() }.toByteArray()
    private fun ByteArray.text() = joinToString(" ") { "%02x".format(it) }

    // The clock the sample ran at: the scale was sent de e5 46 31 for its time.
    private val captureSeconds = 0x3146e5deL + 946_702_800L
    private fun session() = QnSession { captureSeconds }

    /** 0x12, scale info: protocol ff, the address backwards (00:00:5E:00:53:01), 17 at byte 10 for tenths. */
    private val scaleInfo = "12 12 ff 01 53 00 5e 00 00 03 17 14 00 01 05 9f 30 d8"

    private fun sample(kind: String) = javaClass.getResource("/sample/qn-weighing.jsonl")!!.readText().lines()
        .filter { "\"kind\": \"$kind\"" in it }
        .map { Regex("\"hex\": \"([0-9a-f ]+)\"").find(it)!!.groupValues[1] }

    private fun writes(events: List<QnEvent>) = events.filterIsInstance<QnEvent.Write>().map { it.target to it.bytes.text() }

    @Test fun scale_info_sends_kilograms_and_the_time() {
        val events = session().onFrame(hex(scaleInfo))
        assertEquals(
            listOf(Target.CONFIG to "13 09 ff 01 10 00 00 00 2c", Target.TIME to "02 de e5 46 31"),
            writes(events),
        )
    }

    @Test fun scale_info_twice_configures_once() {
        val s = session()
        s.onFrame(hex(scaleInfo))
        assertTrue(s.onFrame(hex(scaleInfo)).isEmpty())
    }

    @Test fun the_scale_asking_the_time_gets_it_with_a_checksum() {
        val s = session()
        s.onFrame(hex(scaleInfo))
        // The sample's log sent df (a second later); the clock here is fixed, so de and sum 61.
        assertEquals(listOf(Target.CONFIG to "20 08 ff de e5 46 31 61"), writes(s.onFrame(hex("14 0b ff 00 00 01 00 00 00 00 1f"))))
    }

    @Test fun the_handshake_answers_as_openscale_does_then_asks_for_stored_records() {
        val s = session()
        s.onFrame(hex(scaleInfo))
        assertEquals(
            listOf(
                Target.CONFIG to "a0 0d 04 fe 00 00 00 00 00 00 00 00 af",
                Target.CONFIG to "a0 0d 02 01 00 08 00 21 06 b8 04 02 9d",
                Target.CONFIG to "22 06 ff 00 03 2a",
            ),
            writes(s.onFrame(hex("21 06 ff 01 3d 64"))),
        )
    }

    @Test fun a_whole_weighing_ends_with_the_weight_both_impedances_and_an_ack() {
        val s = session()
        val seen = sample("frame").flatMap { s.onFrame(hex(it)) }
        val done = seen.filterIsInstance<QnEvent.Done>()
        assertEquals(listOf(Reading(78.45, 512, 510)), done.map { it.reading })
        // The ack comes right before Done, and once: later final frames are ignored.
        val i = seen.indexOf(done.single())
        assertEquals("1f 05 ff 10 33", (seen[i - 1] as QnEvent.Write).bytes.text())
        assertEquals(1, seen.count { it is QnEvent.Write && it.bytes[0] == 0x1F.toByte() })
    }

    private fun handshakeWrites(s: QnSession): List<String> {
        s.onFrame(hex(scaleInfo))
        return writes(s.onFrame(hex("21 06 ff 01 3d 64"))).map { it.second }
    }

    private fun weighAll(s: QnSession): Reading = sample("frame")
        .flatMap { s.onFrame(hex(it)) }
        .filterIsInstance<QnEvent.Done>().single().reading

    @Test fun every_write_is_what_the_log_sent_bar_the_clock_and_then_the_ack() {
        val s = session()
        val wrote = sample("frame").flatMap { s.onFrame(hex(it)) }.filterIsInstance<QnEvent.Write>().map { it.bytes.text() }
        val sent = sample("sent").map { if (it == "20 08 ff df e5 46 31 62") "20 08 ff de e5 46 31 61" else it }
        assertEquals(sent + "1f 05 ff 10 33", wrote)
    }

    // The scale works body fat out itself, for the profile in this frame: sex, age, height in mm.
    @Test fun with_a_profile_the_scale_is_told_who_is_weighing() {
        assertEquals("a0 0d 02 01 00 08 00 22 07 12 04 02 f9", handshakeWrites(QnSession(ScaleProfile(female = false, age = 34, heightCm = 181)) { captureSeconds })[1])
        assertEquals("a0 0d 02 01 00 08 01 1c 07 3a 04 02 1c", handshakeWrites(QnSession(ScaleProfile(female = true, age = 28, heightCm = 185)) { captureSeconds })[1])
    }

    @Test fun without_a_profile_it_answers_as_openscale_captured_and_the_frames_stay_the_same() {
        val plain = handshakeWrites(session())
        val told = handshakeWrites(QnSession(ScaleProfile(false, 34, 181)) { captureSeconds })
        assertEquals("a0 0d 02 01 00 08 00 21 06 b8 04 02 9d", plain[1])
        assertEquals(plain[0], told[0])
        assertEquals(plain[2], told[2])
    }

    // The sample's final frame ends 00 d0: 20.8%, for the profile it was sent.
    @Test fun the_final_frame_carries_the_scales_own_body_fat() {
        assertEquals(Reading(78.45, 512, 510, 20.8), weighAll(QnSession(ScaleProfile(false, 33, 172)) { captureSeconds }))
    }

    @Test fun without_a_profile_the_scales_body_fat_is_someone_elses_and_is_dropped() {
        assertNull(weighAll(session()).fat)
    }

    @Test fun a_weighing_without_impedance_has_no_body_fat() {
        val s = QnSession(ScaleProfile(false, 34, 181)) { captureSeconds }
        s.onFrame(hex(scaleInfo))
        s.onFrame(hex("10 0e ff 01 01 1e a5 00 00 00 00 00 00 e2"))
        assertEquals(Reading(78.45, null, null), s.fallback())
        // A classic QN scale's frame has no body fat at all.
        val classic = QnSession(ScaleProfile(false, 34, 181)) { captureSeconds }
        classic.onFrame(hex("12 12 01 00 00 00 00 00 00 00 01 00"))
        assertNull(classic.onFrame(hex("10 0b 01 1c 3e 01 01 f4 01 f0 00")).filterIsInstance<QnEvent.Done>().single().reading.fat)
    }

    @Test fun live_numbers_show_while_it_settles_and_state_one_is_not_the_end() {
        val s = session()
        s.onFrame(hex(scaleInfo))
        assertEquals(listOf(QnEvent.Live(78.45)), s.onFrame(hex("10 0e ff 01 00 1e a5 00 00 00 00 00 00 e1")))
        assertEquals(listOf(QnEvent.Live(78.45)), s.onFrame(hex("10 0e ff 01 01 1e a5 00 00 00 00 00 00 e2")))
        // Stepping off before the impedance still keeps the weight.
        assertEquals(Reading(78.45, null, null), s.fallback())
    }

    @Test fun nothing_settled_means_nothing_to_keep() {
        val s = session()
        s.onFrame(hex(scaleInfo))
        s.onFrame(hex("10 0e ff 01 00 1e a5 00 00 00 00 00 00 e1"))
        assertNull(s.fallback())
    }

    @Test fun after_the_end_there_is_no_fallback_to_save_twice() {
        val s = session()
        s.onFrame(hex(scaleInfo))
        s.onFrame(hex("10 0e ff 01 02 1e a5 02 00 01 fe 00 d0 b4"))
        assertNull(s.fallback())
        assertTrue(s.onFrame(hex("10 0e ff 01 02 1e a5 02 00 01 fe 00 d0 b4")).isEmpty())
    }

    @Test fun the_original_layout_reads_weight_from_bytes_three_and_four() {
        val s = session()
        // A classic QN scale: 0x12 says hundredths, weight 72.30 at 3-4, stable at 5, R1 = 500.
        s.onFrame(hex("12 12 01 00 00 00 00 00 00 00 01 00"))
        val events = s.onFrame(hex("10 0b 01 1c 3e 01 01 f4 01 f0 00"))
        assertEquals(Reading(72.30, 500, 496), events.filterIsInstance<QnEvent.Done>().single().reading)
        assertFalse(events.any { it is QnEvent.Write }) // only the 0xFF family wants the ack
    }

    @Test fun short_frames_are_ignored() {
        assertTrue(session().onFrame(hex("10 0e")).isEmpty())
        assertTrue(session().onFrame(hex("10 0e ff 01 02 19")).isEmpty())
    }

    // Three or four bytes of a weight frame threw past the length check and ended the weighing.
    @Test fun a_weight_frame_cut_short_is_ignored_and_the_weighing_goes_on() {
        val s = session()
        s.onFrame(hex("12 12 01 00 00 00 00 00 00 00 01 00"))
        assertTrue(s.onFrame(hex("10 0b 01")).isEmpty())
        assertTrue(s.onFrame(hex("10 0b 01 1c")).isEmpty())
        val events = s.onFrame(hex("10 0b 01 1c 3e 01 01 f4 01 f0 00"))
        assertEquals(Reading(72.30, 500, 496), events.filterIsInstance<QnEvent.Done>().single().reading)
    }

    @Test fun the_scale_is_reached_by_the_address_type_the_scan_saw_else_public() {
        // The owner's scale has an address whose top bits say random static, yet it is public:
        // forcing "random" made every connection time out on the phone (Connection Accept Timeout, 2026-11-15).
        assertEquals(ADDRESS_TYPE_PUBLIC, connectAddressType(null))
        assertEquals(1, connectAddressType(1))
    }
}
