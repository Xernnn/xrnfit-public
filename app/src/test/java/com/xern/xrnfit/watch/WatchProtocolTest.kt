package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.link.AuthFailed
import com.xern.xrnfit.watch.link.Handshake
import com.xern.xrnfit.watch.link.Parsed
import com.xern.xrnfit.watch.link.SendWindow
import com.xern.xrnfit.watch.link.V1
import com.xern.xrnfit.watch.link.V2
import com.xern.xrnfit.watch.link.WatchCrypto
import com.xern.xrnfit.watch.proto.Command
import com.xern.xrnfit.watch.proto.Commands
import com.xern.xrnfit.watch.proto.HeartRateConfig
import com.xern.xrnfit.watch.proto.wantedHeartRate
import com.xern.xrnfit.watch.proto.Pb
import com.xern.xrnfit.watch.proto.Pr
import com.xern.xrnfit.watch.proto.ProtoError
import com.xern.xrnfit.watch.proto.WatchNotification
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.engines.AESEngine
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.modes.CCMBlockCipher
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random

private fun hex(s: String): ByteArray = s.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

private fun ByteArray.hex(): String = joinToString("") { "%02X".format(it) }

/** The pieces of the watch link that need no Bluetooth: messages, frames, the send window, crypto, auth. */
class WatchProtocolTest {
    // ---- messages -------------------------------------------------------------------------------

    @Test fun messages_keep_fields_that_are_zero_as_proto2_does() {
        // Gadgetbridge's find-watch "start": findDevice = 0 is on the wire.
        assertEquals("0802101222022800", Pb().uint(1, 2).uint(2, 18).msg(4, Pb().uint(5, 0)).build().hex())
    }

    @Test fun commands_are_the_bytes_gadgetbridge_sends() {
        assertEquals("08081001520 42A020800".replace(" ", ""), Commands.filesToday().hex())
        assertEquals("08081002", Commands.filesPast().hex())
        val id = hex("C51B6F6A2C0300")
        assertEquals("0808100352091207C51B6F6A2C0300", Commands.fetchFile(id).hex())
        assertEquals("08081005520 91A07C51B6F6A2C0300".replace(" ", ""), Commands.ackFile(id).hex())
        assertEquals("08071001 4A0D 220B 0A09 0800 1205 70686F6E65".replace(" ", ""), Commands.dismiss(0, "phone", null).hex())
        val nonce = ByteArray(16) { it.toByte() }
        assertEquals("0801101A1A15F201120A10" + nonce.hex(), Commands.nonce(nonce).hex())
    }

    @Test fun the_answer_to_the_watches_music_question_is_nothing_playing() {
        // 18/1, music (field 20) { musicInfo { state 0, volume 50 } }: the watch stops asking every second.
        assertEquals("08121001A201060A0408001032", Commands.nothingPlaying(50).hex())
    }

    @Test fun a_call_alert_says_it_is_a_call_and_a_notification_offers_open_on_phone() {
        val call = Command(Commands.notify(WatchNotification(0, "phone", "phone", "Alex", "+61400000000", "20261115T221500", isCall = true)))
        val three = call.notification!!.msg(3)!!.msg(1)!!
        assertEquals(true, three.bool(8))
        assertEquals("Alex", three.string(3))
        assertEquals(false, three.has(12))
        val note = Command(Commands.notify(WatchNotification(7, "org.example.chat", "Chat", "Sam", "", "20261115T221500", key = "0|org.example.chat|7|null|10001")))
        val n = note.notification!!.msg(3)!!.msg(1)!!
        assertEquals("", n.string(5)) // the body is sent even when empty, or the watch shows nothing
        assertEquals(true, n.bool(13))
        assertEquals(false, n.has(8))
    }

    @Test fun the_clock_is_sent_in_quarter_hours_with_the_zone_name() {
        val now = ZonedDateTime.of(2026, 11, 15, 22, 5, 9, 250_000_000, ZoneId.of("Australia/Sydney"))
        val clock = Command(Commands.clock(now, twentyFourHour = true)).system!!.msg(4)!!
        assertEquals(2026, clock.msg(1)!!.int(1))
        assertEquals(11, clock.msg(1)!!.int(2))
        assertEquals(250, clock.msg(2)!!.int(4))
        val zone = clock.msg(3)!!
        assertEquals(40, zone.sint(1)) // UTC+10 standard time
        assertEquals(4, zone.sint(2)) // plus an hour of daylight saving in November
        assertEquals("Australia/Sydney", zone.string(3))
        assertEquals(false, clock.bool(4))
        val west = Command(Commands.clock(now.withZoneSameInstant(ZoneId.of("America/Sao_Paulo")), true)).system!!.msg(4)!!.msg(3)!!
        assertEquals(-12, west.sint(1))
    }

    @Test fun changing_the_heart_rate_interval_keeps_the_watches_other_settings() {
        val reported = Pb().msg(8, Pb().bool(1, false).uint(2, 10).bool(3, true).uint(4, 150).msg(5, Pb().bool(1, true)).uint(9, 1).uint(10, 2))
        val current = HeartRateConfig.from(Pr(reported.build()))!!
        assertEquals(10, current.intervalMin)
        val set = Command(Commands.heartRateSet(current, 1)).health!!.msg(8)!!
        assertEquals(false, set.bool(1))
        assertEquals(1, set.int(2))
        assertEquals(150, set.int(4))
        assertEquals(true, set.msg(5)!!.bool(1))
        assertEquals(1, set.int(9))
        assertEquals(2, set.int(10))
        assertEquals(false, set.has(11)) // the watch didn't report it, so it isn't set
        assertEquals(true, Command(Commands.heartRateSet(current, null)).health!!.msg(8)!!.bool(1))
    }

    @Test fun turning_advanced_sleep_on_changes_only_that_and_leaves_the_rest_as_the_watch_has_it() {
        // As Mi Fitness left the owner's watch: every 10 minutes, advanced sleep monitoring off.
        val reported = Pb().msg(8, Pb().bool(1, false).uint(2, 10).bool(3, true).uint(4, 150).msg(5, Pb().bool(1, false)).uint(9, 2))
        val current = HeartRateConfig.from(Pr(reported.build()))!!
        assertEquals(false, current.sleepDetection)
        // Nothing chosen on the Watch page: nothing to send.
        assertEquals(current, wantedHeartRate(current, null, null))
        val on = wantedHeartRate(current, null, true)
        assertEquals(10, on.intervalMin)
        val set = Command(Commands.heartRateSet(on)).health!!.msg(8)!!
        assertEquals(true, set.msg(5)!!.bool(1))
        assertEquals(10, set.int(2))
        assertEquals(150, set.int(4))
        assertEquals(2, set.int(9))
        assertEquals(false, set.has(10))
        // Both at once, and "off" for the interval.
        val both = wantedHeartRate(current, -1, true)
        assertEquals(null, both.intervalMin)
        assertEquals(true, both.sleepDetection)
        assertEquals(current, wantedHeartRate(current, 10, false))
    }

    @Test fun heart_rate_alerts_are_set_as_gadgetbridges_proto_has_them_and_nothing_else_moves() {
        // Alerts off, as Mi Fitness can leave them: the switches off with a threshold still stored.
        val reported = Pb().msg(8, Pb().bool(1, false).uint(2, 10).bool(3, false).uint(4, 150).msg(5, Pb().bool(1, false)).uint(7, 1).msg(8, Pb().bool(1, false).uint(2, 40)).uint(9, 2))
        val current = HeartRateConfig.from(Pr(reported.build()))!!
        assertEquals(0, current.alarmHigh)
        assertEquals(0, current.alarmLow)
        // Nothing picked on the Watch page: nothing to send.
        assertEquals(current, wantedHeartRate(current, null, null, null, null))
        val on = wantedHeartRate(current, null, null, 120, 45)
        assertEquals(10, on.intervalMin)
        assertEquals(false, on.sleepDetection)
        // HeartRate { disabled 1, interval 2, alarmHighEnabled 3, alarmHighThreshold 4, advancedMonitoring 5 { enabled 1 },
        // unknown7 7, heartRateAlarmLow 8 { alarmLowEnabled 1, alarmLowThreshold 2 }, breathingScore 9 }, in that order.
        val set = Command(Commands.heartRateSet(on)).health!!.bytes(8)!!
        assertEquals("0800" + "100A" + "1801" + "2078" + "2A020800" + "3801" + "42040801102D" + "4802", set.hex())
        // Off again: both switches off, thresholds 0, as Gadgetbridge sends "off".
        val off = Command(Commands.heartRateSet(wantedHeartRate(on, null, null, 0, 0))).health!!.msg(8)!!
        assertEquals(false, off.bool(3))
        assertEquals(0, off.int(4))
        assertEquals(false, off.msg(8)!!.bool(1))
        assertEquals(0, off.msg(8)!!.int(2))
        // What it sends reads back as what was picked.
        assertEquals(on, HeartRateConfig.from(Command(Commands.heartRateSet(on)).health))
    }

    @Test fun reading_skips_unknown_fields_and_refuses_broken_ones() {
        val b = Pb().uint(1, 7).sint(3, -12).float(4, 65.5f).msg(5, Pb().string(1, "a")).msg(5, Pb().string(1, "b")).build() +
            hex("31 0102030405060708") // field 6, fixed64: not one we read
        val r = Pr(b)
        assertEquals(7, r.int(1))
        assertEquals(-12, r.sint(3))
        assertEquals(65.5f, r.float(4))
        assertEquals(listOf("a", "b"), r.msgs(5).map { it.string(1) })
        try {
            Pr(hex("0A05616263"))
            fail("a field longer than the message")
        } catch (e: ProtoError) {
            // expected
        }
    }

    // ---- frames ---------------------------------------------------------------------------------

    @Test fun the_checksum_is_crc16_arc() {
        assertEquals(0xBB3D, V2.crc16("123456789".toByteArray()))
        assertEquals(0, V2.crc16(ByteArray(0)))
    }

    @Test fun the_session_start_is_the_frame_gadgetbridge_sends() {
        assertEquals("A5A50200160 01D4D010103000100000202000 0FC0302002000040200102 7".replace(" ", ""), V2.sessionStart().hex())
    }

    @Test fun captured_acks_and_nacks_parse() {
        val ack = V2.parse(hex("A5A501F200000000"), 8) as Parsed.Ok
        assertEquals(V2.ACK, ack.value.type)
        assertEquals(0xF2, ack.value.seq)
        val nack = V2.parse(hex("A5A500F600000000"), 8) as Parsed.Ok
        assertEquals(V2.NACK, nack.value.type)
        assertEquals(0xF6, nack.value.seq)
    }

    @Test fun short_bad_and_stray_bytes_are_handled() {
        assertEquals(Parsed.NeedMore, V2.parse(hex("A5A501"), 3))
        assertEquals(Parsed.NeedMore, V2.parse(hex("A5A503010600 0000".replace(" ", "")), 8))
        assertEquals(Parsed.Bad(10), V2.parse(hex("A5A503010200FFFF0102"), 10))
        assertEquals(Parsed.Skip(2), V2.parse(hex("0011A5A501000000 0000".replace(" ", "")), 10))
    }

    @Test fun data_frames_carry_channel_opcode_and_body() {
        val frame = V2.frame(V2.DATA, 5, V2.data(V2.CHANNEL_ACTIVITY, V2.ENCRYPTED, hex("010203")))
        val p = (V2.parse(frame, frame.size) as Parsed.Ok).value
        assertEquals(V2.CHANNEL_ACTIVITY, p.channel)
        assertEquals(V2.ENCRYPTED, p.opcode)
        assertArrayEquals(hex("010203"), p.body)
    }

    @Test fun the_version_answer_comes_in_v1_framing() {
        val reply = hex("BADCFE 00 80 0400 02 00 00 02 EF".replace(" ", ""))
        val f = (V1.parse(reply, reply.size) as Parsed.Ok).value
        assertEquals(0, f.channel)
        assertArrayEquals(byteArrayOf(2), f.payload)
        assertEquals(Parsed.NeedMore, V1.parse(V1.VERSION_REQUEST, 10))
    }

    // A length too small for the header threw, and the read loop closed the link over it.
    @Test fun a_v1_frame_whose_length_is_shorter_than_its_header_is_skipped() {
        val junk = hex("BADCFE 00 80 0100 02 EF 0000".replace(" ", ""))
        assertTrue(V1.parse(junk, junk.size) is Parsed.Skip)
    }

    // ---- send window (Gadgetbridge's XiaomiSppProtocolV2Test, Redmi Watch 6 captures) -------------

    private fun seqs(frames: List<ByteArray>?) = frames!!.map { it[3].toInt() and 0xFF }

    @Test fun a_nack_resends_from_the_frame_the_watch_expects() {
        val w = SendWindow()
        repeat(21) { w.send(byteArrayOf(1, 2, it.toByte())) }
        w.acked(8)
        w.acked(9)
        assertEquals((17..20).toList(), seqs(w.nacked(17)))
        w.acked(17)
        assertEquals((18..20).toList(), seqs(w.nacked(18)))
    }

    @Test fun it_counts_the_frames_queued_and_those_the_watch_has() {
        val w = SendWindow(window = 2)
        repeat(5) { w.send(byteArrayOf(1, 2, it.toByte())) }
        assertEquals(5L, w.queued)
        assertEquals(0L, w.delivered)
        w.acked(0)
        assertEquals(1L, w.delivered)
        // A nack for 3 says 1 and 2 came.
        w.nacked(3)
        assertEquals(3L, w.delivered)
        w.timedOut()
        assertEquals(3L, w.delivered)
    }

    @Test fun a_nack_for_nothing_pending_resends_nothing() {
        val w = SendWindow()
        repeat(3) { w.send(byteArrayOf(1, 2)) }
        assertTrue(w.nacked(3).isEmpty())
        assertTrue(!w.hasInFlight)
    }

    @Test fun frames_lost_on_the_way_out_are_resent_on_a_nack_for_the_first() {
        val w = SendWindow()
        repeat(3) { w.send(byteArrayOf(1, 2)) }
        assertEquals(listOf(0, 1, 2), seqs(w.nacked(0)))
    }

    @Test fun three_timeouts_without_an_ack_give_up_and_an_ack_starts_the_count_again() {
        val w = SendWindow()
        repeat(2) { w.send(byteArrayOf(1, 2)) }
        assertEquals(listOf(0, 1), seqs(w.timedOut()))
        assertEquals(listOf(0, 1), seqs(w.timedOut()))
        w.acked(0)
        assertEquals(listOf(1), seqs(w.timedOut()))
        assertEquals(listOf(1), seqs(w.timedOut()))
        assertNull(w.timedOut())
        val quiet = SendWindow()
        repeat(3) { quiet.send(byteArrayOf(1, 2)) }
        quiet.acked(2)
        assertTrue(quiet.timedOut()!!.isEmpty())
    }

    @Test fun no_more_than_the_announced_window_is_in_flight_and_numbers_wrap() {
        val w = SendWindow()
        val first = (0 until 40).flatMap { w.send(byteArrayOf(1, 2)) }
        assertEquals((0 until 32).toList(), seqs(first))
        assertEquals((32 until 40).toList(), seqs(w.acked(9)))
        val wrap = SendWindow(window = 300)
        val all = (0 until 260).flatMap { wrap.send(byteArrayOf(1, 2)) }
        assertEquals(listOf(254, 255, 0, 1), seqs(all).subList(254, 258))
    }

    // ---- crypto ---------------------------------------------------------------------------------

    @Test fun hkdf_matches_rfc_5869_case_1() {
        val okm = WatchCrypto.hkdf(hex("000102030405060708090a0b0c"), ByteArray(22) { 0x0b }, hex("f0f1f2f3f4f5f6f7f8f9"), 42)
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", okm.hex().lowercase())
    }

    private fun bcCcm(encrypt: Boolean, key: ByteArray, nonce: ByteArray, input: ByteArray): ByteArray {
        val ccm = CCMBlockCipher.newInstance(AESEngine.newInstance())
        ccm.init(encrypt, AEADParameters(KeyParameter(key), 32, nonce))
        val out = ByteArray(ccm.getOutputSize(input.size))
        val n = ccm.processBytes(input, 0, input.size, out, 0)
        ccm.doFinal(out, n)
        return out
    }

    @Test fun ccm_matches_bouncycastle_and_refuses_a_changed_tag() {
        val rnd = Random(7)
        for (len in listOf(0, 1, 15, 16, 17, 31, 32, 33, 100)) {
            val key = rnd.nextBytes(16)
            val nonce = rnd.nextBytes(12)
            val plain = rnd.nextBytes(len)
            val mine = WatchCrypto.ccmEncrypt(key, nonce, plain)
            assertArrayEquals("length $len", bcCcm(true, key, nonce, plain), mine)
            assertArrayEquals(plain, WatchCrypto.ccmDecrypt(key, nonce, mine))
            mine[mine.size - 1] = (mine[mine.size - 1].toInt() xor 1).toByte()
            assertNull(WatchCrypto.ccmDecrypt(key, nonce, mine))
        }
    }

    @Test fun v2_traffic_is_ctr_with_the_key_as_iv_and_undoes_itself() {
        val key = Random(3).nextBytes(16)
        val data = Random(4).nextBytes(40)
        val once = WatchCrypto.ctr(key, data)
        assertArrayEquals(data, WatchCrypto.ctr(key, once))
        val firstBlock = javax.crypto.Cipher.getInstance("AES/ECB/NoPadding").apply {
            init(javax.crypto.Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(key, "AES"))
        }.doFinal(key)
        for (i in 0 until 16) assertEquals((data[i].toInt() xor firstBlock[i].toInt()).toByte(), once[i])
    }

    @Test fun the_auth_key_is_read_as_mi_fitness_logs_it() {
        assertEquals(16, WatchCrypto.parseKey("0x00112233445566778899aabbccddeeff")!!.size)
        assertEquals(0xFF.toByte(), WatchCrypto.parseKey("00112233445566778899AABBCCDDEEFF")!![15])
        assertNull(WatchCrypto.parseKey("0011"))
        assertNull(WatchCrypto.parseKey("zz112233445566778899aabbccddeeff"))
    }

    // ---- auth, against a watch built on BouncyCastle ---------------------------------------------

    private class FakeWatch(val secret: ByteArray) {
        val nonce = Random(11).nextBytes(16)
        lateinit var keys: ByteArray

        fun answer(nonceCommand: ByteArray): ByteArray {
            val phoneNonce = Command(nonceCommand).auth!!.msg(30)!!.bytes(1)!!
            val gen = HKDFBytesGenerator(SHA256Digest())
            gen.init(HKDFParameters(secret, phoneNonce + nonce, "miwear-auth".toByteArray()))
            keys = ByteArray(64).also { gen.generateBytes(it, 0, 64) }
            val hmac = WatchCrypto.hmac(keys.copyOfRange(0, 16), nonce, phoneNonce)
            return Pb().uint(1, 1).uint(2, 26).msg(3, Pb().msg(31, Pb().bytes(1, nonce).bytes(2, hmac))).build()
        }
    }

    @Test fun the_handshake_agrees_with_an_independent_watch() {
        val secret = Random(5).nextBytes(16)
        val phoneNonce = Random(6).nextBytes(16)
        val watch = FakeWatch(secret)
        val hs = Handshake(secret, phoneNonce)
        val info = Commands.companionDevice(35, "Phone", "EN")
        val (confirm, keys) = hs.answer(Command(watch.answer(hs.start())), info)
        assertArrayEquals(watch.keys.copyOfRange(0, 16), keys.decrypt)
        assertArrayEquals(watch.keys.copyOfRange(16, 32), keys.encrypt)
        val c = Command(confirm).auth!!.msg(32)!!
        assertArrayEquals(WatchCrypto.hmac(keys.encrypt, phoneNonce, watch.nonce), c.bytes(1))
        val nonce = watch.keys.copyOfRange(36, 40) + ByteArray(8)
        assertArrayEquals(info, bcCcm(false, watch.keys.copyOfRange(16, 32), nonce, c.bytes(2)!!))
    }

    @Test fun a_watch_that_does_not_know_the_key_is_refused() {
        val hs = Handshake(Random(5).nextBytes(16))
        try {
            hs.answer(Command(FakeWatch(Random(9).nextBytes(16)).answer(hs.start())), ByteArray(4))
            fail("a wrong key must not pass")
        } catch (e: AuthFailed) {
            // expected
        }
    }
}
