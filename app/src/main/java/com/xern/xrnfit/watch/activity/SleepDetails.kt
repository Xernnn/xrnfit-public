/*
 * Ported from Gadgetbridge's SleepDetailsParser.java (AGPL-3.0,
 * https://codeberg.org/Freeyourgadget/Gadgetbridge, commit 3c30da0). Differs: the heart-rate
 * series GB skips is kept; the SpO2 and snore series, the type-16 summary, RR-interval (1),
 * breathing (0x0a) and sentinel (0x65) packets are stepped over, since nothing here uses them;
 * a cut-short packet keeps the stages of the complete packets before it (GB then saves no stages
 * at all); series sample counts and intervals are read unsigned; reading stops at the CRC.
 */
package com.xern.xrnfit.watch.activity

import java.nio.BufferUnderflowException
import java.nio.ByteBuffer

internal object SleepDetails {
    /** fb fa fc ff, read little-endian: the start of every packet after the series. */
    private const val PACKET_MAGIC = 0xfffcfafb.toInt()
    private const val PACKET_HEADER = 17
    private const val TYPE_STAGES = 17

    /** Packet types whose length bytes seem to be flags: no data follows them (GB). */
    private val NO_DATA_TYPES = setOf(0x2, 0x3, 0x9, 0xc, 0xd, 0xe, 0xf, 0x12)

    fun parse(id: FileId, file: ByteArray): Parsed {
        // GB: version 2 came as details, 4 and 5 as summaries.
        val headerSize = when (id.version) {
            1, 2, 3, 4 -> 1
            5 -> 2
            else -> return Parsed.Unsupported(id, "sleep details version ${id.version} is unknown")
        }
        val buf = body(file)
        val header = ByteArray(headerSize).also { buf.get(it) }
        // The header bit of each field; it only moves on past fields this version has.
        var field = 0

        val isAwake = buf.u8() // GB: 0/1, more truly "sleep not finished"
        field++
        val bedTime = buf.u32()
        field++
        val wakeTime = buf.u32()
        field++
        if (id.version >= 4) {
            if (validData(header, field)) buf.get() // sleep quality
            field++
        }
        if (id.version >= 5) {
            buf.skip(9) // unverified metadata (GB)
            buf.u32() // into-bed time, ~30 min before bedTime
            buf.u32() // wake time again
            field += 5
        }

        val heartRate = ArrayList<Pair<Long, Int>>()
        if (validData(header, field)) {
            series(buf, id.version, bedTime) { first, unit, count ->
                for (i in 0 until count) {
                    heartRateOrNull(buf.u8())?.let { heartRate += (first + unit * i.toLong()) to it }
                }
            }
        }
        field++
        if (validData(header, field)) {
            series(buf, id.version, bedTime) { _, _, count -> buf.skip(count) } // SpO2, one byte each
        }
        field++
        if (id.version >= 3) {
            if (validData(header, field)) {
                series(buf, id.version, bedTime) { _, _, count -> buf.skip(count * 4) } // snore, floats
            }
            field++
        }

        val points = ArrayList<StagePoint>()
        try {
            while (buf.remaining() >= PACKET_HEADER) {
                if (!findPacket(buf)) break
                buf.get() // header length, always 17
                // Seconds for stages; GB saw nanoseconds in some other packet types.
                val ts = buf.long
                buf.get() // parity
                val type = buf.u8()
                val dataLen = (buf.u8() shl 8) or buf.u8() // big-endian, unlike the rest
                if (type in NO_DATA_TYPES) continue
                val data = ByteArray(dataLen).also { buf.get(it) }
                if (type == TYPE_STAGES) points += stages(data, ts)
            }
        } catch (_: BufferUnderflowException) {
            // A packet runs past the end; the complete ones before it stand.
        }
        return Parsed.Sleep(id, Night(bedTime, wakeTime, stageSpans(points, bedTime, wakeTime), heartRate, isAwake == 1))
    }

    /**
     * A sample series: u16 interval in seconds, u16 count, then (from version 2) u32 time of the
     * first sample, which before that was the bed time; [samples] reads the samples themselves.
     */
    private inline fun series(buf: ByteBuffer, version: Int, bedTime: Long, samples: (first: Long, unit: Long, count: Int) -> Unit) {
        val unit = buf.u16().toLong()
        val count = buf.u16()
        if (count > 0) {
            val first = if (version >= 2) buf.u32() else bedTime
            samples(first, unit, count)
        }
    }

    /** Moves past the next packet's magic; false when there is none. */
    private fun findPacket(buf: ByteBuffer): Boolean {
        while (buf.remaining() >= PACKET_HEADER) {
            if (buf.int == PACKET_MAGIC) return true
            buf.position(buf.position() - 3)
        }
        return false
    }

    /** Big-endian u16 each: stage in the top 4 bits, minutes until the next change in the rest. */
    private fun stages(data: ByteArray, start: Long): List<StagePoint> {
        val d = ByteBuffer.wrap(data)
        var t = start
        return List(data.size / 2) {
            val v = d.short.toInt() and 0xffff
            StagePoint(t, gbStage(decodeStage(v shr 12))).also { t += (v and 0xfff) * 60L }
        }
    }

    /** The watch's stage to GB's code. */
    private fun decodeStage(raw: Int): Int = when (raw) {
        0 -> 5 // awake
        1 -> 3 // light
        2 -> 2 // deep
        3 -> 4 // REM
        4 -> 0 // not sleep
        else -> 1 // N/A
    }
}
