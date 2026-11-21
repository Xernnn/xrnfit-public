package com.xern.xrnfit.watch.activity

import com.xern.xrnfit.watch.activity.Fixtures.hex
import com.xern.xrnfit.watch.activity.Fixtures.le
import com.xern.xrnfit.watch.activity.SleepStage.AWAKE
import com.xern.xrnfit.watch.activity.SleepStage.DEEP
import com.xern.xrnfit.watch.activity.SleepStage.LIGHT
import com.xern.xrnfit.watch.activity.SleepStage.REM
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

/**
 * Made-up files in Gadgetbridge's sleep formats, built field by field, for the layouts and versions
 * the watch's own files don't show. A whole made-up night as the watch writes it is in
 * SampleNightTest.
 */
class SleepTest {
    private val bed = 1794780000L
    private fun min(m: Int) = bed + m * 60L

    private fun night(file: ByteArray) = (ActivityFile.parse(file).also { assertTrue("$it", it is Parsed.Sleep) } as Parsed.Sleep).night

    /** Magic, header length 17, u64 LE time, parity, type, u16 BE length (flags for some types), data. */
    private fun packet(type: Int, ts: Long, data: ByteArray = ByteArray(0), length: Int = data.size) =
        hex("FBFAFCFF") + byteArrayOf(17) + le(8) { putLong(ts) } + byteArrayOf(0, type.toByte(), (length shr 8).toByte(), length.toByte()) + data

    /** Stage changes as the watch writes them: its stage code (0 awake, 1 light, 2 deep, 3 REM, 4 not sleep) and minutes until the next. */
    private fun stagePacket(ts: Long, vararg changes: Pair<Int, Int>) =
        packet(17, ts, ByteBuffer.allocate(changes.size * 2).apply { changes.forEach { (s, m) -> putShort((s shl 12 or m).toShort()) } }.array())

    /** Type 16: sleep index and wake count, u16 BE total, awake, light, REM and deep minutes, flags, a last byte. */
    private val summaryPacket = packet(16, bed, hex("31" + "00F0" + "0005" + "0082" + "0019" + "003C" + "05" + "00"))

    private fun sleepDetails(version: Int, body: ByteArray) =
        Fixtures.file(FileId(bed, 44, version = version, type = 0, subtype = 8, detail = if (version >= 4) 1 else 0), body)

    @Test fun sleep_details_v2_decode_stages_and_keep_heart_rates() {
        val body = byteArrayOf(0xF8.toByte()) + // awake flag, bed, wake, heart-rate and SpO2 series all there
            le(9) { put(0); putInt(bed.toInt()); putInt(min(240).toInt()) } +
            le(12) { putShort(60); putShort(4); putInt(bed.toInt()); put(byteArrayOf(58, 0, -1, 61)) } +
            le(10) { putShort(300); putShort(2); putInt(bed.toInt()); put(byteArrayOf(97, 98)) } +
            hex("0011") + // noise before the first packet
            packet(2, bed, length = 1) + // a flags-only packet: no data follows
            summaryPacket +
            packet(1, bed * 1000, hex("5A5B5C5D5E")) + // RR intervals, stepped over
            stagePacket(min(10), 1 to 30, 1 to 20, 2 to 60, 3 to 25, 0 to 5, 1 to 40, 4 to 10, 1 to 0)
        val night = night(sleepDetails(2, body))
        assertEquals(bed, night.bedTime)
        assertEquals(min(240), night.wakeTime)
        assertFalse(night.awake)
        assertEquals(
            listOf(
                StageSpan(bed, min(60), LIGHT), // the 10 minutes before the first change are light, and merge with it
                StageSpan(min(60), min(120), DEEP),
                StageSpan(min(120), min(145), REM),
                StageSpan(min(145), min(150), AWAKE),
                StageSpan(min(150), min(190), LIGHT),
                StageSpan(min(200), min(240), LIGHT), // not sleep from 190 to 200 is left out
            ),
            night.stages,
        )
        assertEquals(listOf(bed to 58, min(3) to 61), night.heartRate)
    }

    @Test fun sleep_details_v5_skip_the_quality_and_metadata_fields() {
        for (quality in listOf(true, false)) {
            // Bits: 0-2 awake/bed/wake, 3 quality, 4-8 the v5 metadata, 9 heart rate, 10 SpO2, 11 snore.
            val header = byteArrayOf(if (quality) 0xFF.toByte() else 0xEF.toByte(), 0xF0.toByte())
            val body = header +
                le(9) { put(1); putInt(bed.toInt()); putInt(min(180).toInt()) } +
                (if (quality) byteArrayOf(80) else ByteArray(0)) +
                ByteArray(9) + le(8) { putInt(min(-30).toInt()); putInt(min(180).toInt()) } +
                le(10) { putShort(60); putShort(2); putInt(min(1).toInt()); put(byteArrayOf(70, 66)) } +
                le(4) { putShort(60); putShort(0) } +
                le(12) { putShort(60); putShort(1); putInt(bed.toInt()); putFloat(0.5f) } +
                stagePacket(bed, 2 to 120, 3 to 0)
            val night = night(sleepDetails(5, body))
            assertTrue(night.awake)
            assertEquals(listOf(StageSpan(bed, min(120), DEEP), StageSpan(min(120), min(180), REM)), night.stages)
            assertEquals(listOf(min(1) to 70, min(2) to 66), night.heartRate)
        }
    }

    @Test fun sleep_details_v1_time_the_heart_rates_from_bed_time() {
        val body = byteArrayOf(0xF0.toByte()) + // v1: no first-sample time in the series
            le(9) { put(0); putInt(bed.toInt()); putInt(min(60).toInt()) } +
            le(6) { putShort(120); putShort(2); put(byteArrayOf(55, 56)) }
        val night = night(sleepDetails(1, body))
        assertEquals(listOf(bed to 55, min(2) to 56), night.heartRate)
        assertEquals(listOf(StageSpan(bed, min(60), LIGHT)), night.stages) // no stages: light, as GB shows it
    }

    @Test fun a_cut_short_packet_keeps_the_stages_before_it() {
        val body = byteArrayOf(0xE0.toByte()) +
            le(9) { put(0); putInt(bed.toInt()); putInt(min(90).toInt()) } +
            stagePacket(bed, 2 to 30, 3 to 0) +
            stagePacket(min(60), 1 to 10).copyOf(18) // says 2 bytes of data, has 1
        assertEquals(listOf(StageSpan(bed, min(30), DEEP), StageSpan(min(30), min(90), REM)), night(sleepDetails(2, body)).stages)
    }

    @Test fun a_series_running_past_the_end_is_unsupported() {
        val body = byteArrayOf(0xF0.toByte()) + le(9) { put(0); putInt(bed.toInt()); putInt(min(60).toInt()) } +
            le(8) { putShort(60); putShort(500); putInt(bed.toInt()) } + ByteArray(10)
        assertTrue(ActivityFile.parse(sleepDetails(2, body)) is Parsed.Unsupported)
    }

    private fun sleepStages(sleepMinutes: Int, points: ByteArray) = Fixtures.file(
        FileId(bed, 44, version = 2, type = 0, subtype = 3, detail = 0),
        hex("FFFF0000000000") + le(10) { putShort(sleepMinutes.toShort()); putInt(bed.toInt()); putInt(min(180).toInt()) } +
            ByteArray(3) + le(8) { putShort(30); putShort(60); putShort(30); putShort(5) } + ByteArray(1) + points,
    )

    private fun point(at: Long, stage: Int) = le(5) { putInt(at.toInt()); put(stage.toByte()) }

    @Test fun sleep_stages_v2_take_gadgetbridges_codes_and_clean_up_the_same_way() {
        val points = point(min(-10), 5) + // before bed time: GB never reads it back
            point(bed, 3) + point(min(30), 2) + point(min(90), 4) + point(min(120), 5) +
            point(min(125), 1) + // N/A: ends the awake span and is left out
            point(min(200), 3) + // after wake time
            hex("6AF98D") // a cut-short last change
        val night = night(sleepStages(150, points))
        assertEquals(
            listOf(StageSpan(bed, min(30), LIGHT), StageSpan(min(30), min(90), DEEP), StageSpan(min(90), min(120), REM), StageSpan(min(120), min(125), AWAKE)),
            night.stages,
        )
        assertEquals(min(180), night.wakeTime)
        assertTrue(night.heartRate.isEmpty())
        assertFalse(night.awake)
    }

    @Test fun a_sleep_stages_file_without_sleep_is_unsupported() {
        val parsed = ActivityFile.parse(sleepStages(0, point(bed, 3)))
        assertTrue(parsed is Parsed.Unsupported)
    }

    // The clean-up on its own.
    private fun spans(vararg points: Pair<Int, SleepStage?>, wake: Int = 100) =
        stageSpans(points.map { (m, s) -> StagePoint(min(m), s) }, bed, min(wake))

    @Test fun each_stage_ends_where_the_next_starts_and_the_last_at_wake_time() {
        assertEquals(
            listOf(StageSpan(bed, min(40), DEEP), StageSpan(min(40), min(100), REM)),
            spans(0 to DEEP, 40 to REM),
        )
    }

    @Test fun a_gap_before_the_first_stage_is_light_sleep() {
        assertEquals(listOf(StageSpan(bed, min(15), LIGHT), StageSpan(min(15), min(100), DEEP)), spans(15 to DEEP))
    }

    @Test fun touching_spans_of_the_same_stage_merge() {
        assertEquals(listOf(StageSpan(bed, min(50), DEEP), StageSpan(min(50), min(100), LIGHT)), spans(0 to DEEP, 20 to DEEP, 50 to LIGHT, 70 to LIGHT))
    }

    @Test fun stages_that_arent_sleep_cut_a_gap_instead_of_extending_the_one_before() {
        assertEquals(listOf(StageSpan(bed, min(30), DEEP), StageSpan(min(60), min(100), DEEP)), spans(0 to DEEP, 30 to null, 60 to DEEP))
    }

    @Test fun out_of_order_and_repeated_changes_are_sorted_and_the_later_wins() {
        assertEquals(listOf(StageSpan(bed, min(30), REM), StageSpan(min(30), min(100), DEEP)), spans(30 to DEEP, 0 to LIGHT, 0 to REM))
    }

    @Test fun no_changes_make_one_light_span_and_no_night_makes_none() {
        assertEquals(listOf(StageSpan(bed, min(100), LIGHT)), spans())
        assertEquals(emptyList<StageSpan>(), spans(0 to DEEP, wake = 0))
        assertEquals(emptyList<StageSpan>(), spans(0 to null))
    }
}
