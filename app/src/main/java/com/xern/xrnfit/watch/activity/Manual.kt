/*
 * Ported from Gadgetbridge's ManualSamplesParser.java (AGPL-3.0,
 * https://codeberg.org/Freeyourgadget/Gadgetbridge, commit 3c30da0). Differs in version 1: GB
 * only takes a header byte of ff, but the Redmi Watch 5 Active writes e0, so the header is read
 * as a validity bitmap (bit 0 time, 1 type, 2 value, most significant first), which ff and e0
 * both pass; a record of an unknown type or with an out-of-range value is dropped on its own
 * instead of failing the file; heart rate (type 1) is read too. In both versions temperature
 * and blood pressure are skipped, and values outside each kind's range (heart rate 1..250,
 * SpO2 and stress 1..100) are dropped.
 */
package com.xern.xrnfit.watch.activity

import java.nio.ByteBuffer

enum class ManualKind { HEART_RATE, SPO2, STRESS }

data class ManualSample(val at: Long, val kind: ManualKind, val value: Int)

internal object ManualSamples {
    private const val V1_RECORD = 6

    fun parse(id: FileId, file: ByteArray): Parsed = when (id.version) {
        1 -> version1(id, file)
        2 -> Parsed.Manual(id, version2(body(file)))
        else -> Parsed.Unsupported(id, "manual samples version ${id.version} is unknown")
    }

    /** Header byte, then 6-byte records: u32 time, u8 type, u8 value. */
    private fun version1(id: FileId, file: ByteArray): Parsed {
        if (padding(file) != 0) return Parsed.Unsupported(id, "manual samples v1 pad byte is ${padding(file)}")
        val buf = body(file)
        if (!buf.hasRemaining()) return Parsed.Unsupported(id, "manual samples v1 has no header")
        val header = byteArrayOf(buf.get())
        if (buf.remaining() == 0 || buf.remaining() % V1_RECORD != 0) {
            return Parsed.Unsupported(id, "manual samples v1 body of ${buf.remaining()} bytes isn't whole records")
        }
        // Each record is there either way; without all three bits they say nothing usable.
        val usable = validData(header, 0) && validData(header, 1) && validData(header, 2)
        val samples = ArrayList<ManualSample>()
        while (buf.hasRemaining()) {
            val at = buf.u32()
            val type = buf.u8()
            val value = buf.u8()
            if (usable) sample(at, type, value)?.let { samples += it }
        }
        return Parsed.Manual(id, samples)
    }

    /** No header: u32 time, then a byte of value length (high nibble) and type (low), then the value. */
    private fun version2(buf: ByteBuffer): List<ManualSample> {
        val samples = ArrayList<ManualSample>()
        while (buf.remaining() >= 5) {
            val at = buf.u32()
            val typeAndLength = buf.u8()
            val length = typeAndLength shr 4
            val type = typeAndLength and 0x0f
            if (length > buf.remaining()) break // cut short; keep what came before
            val value = when {
                type !in 1..3 -> null // 4 temperature, 5 blood pressure, unknown
                length == 1 -> buf.u8()
                length == 2 -> buf.u16()
                else -> null
            }
            if (value == null) {
                buf.skip(length)
                continue
            }
            sample(at, type, value)?.let { samples += it }
        }
        return samples
    }

    private fun sample(at: Long, type: Int, value: Int): ManualSample? {
        val (kind, ok) = when (type) {
            1 -> ManualKind.HEART_RATE to (heartRateOrNull(value) != null)
            2 -> ManualKind.SPO2 to (percentOrNull(value) != null)
            3 -> ManualKind.STRESS to (percentOrNull(value) != null)
            else -> return null
        }
        return if (ok) ManualSample(at, kind, value) else null
    }
}
