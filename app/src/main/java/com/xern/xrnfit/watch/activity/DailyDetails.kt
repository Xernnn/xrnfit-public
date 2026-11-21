/*
 * Ported from Gadgetbridge's DailyDetailsParser.java (AGPL-3.0,
 * https://codeberg.org/Freeyourgadget/Gadgetbridge, commit 3c30da0). Differs: a truncated last
 * record keeps the complete minutes before it (GB's buffer underflow loses the whole file); a
 * header with no groups is refused (GB loops forever on it); readings outside their range (heart
 * rate 1..250, SpO2 and stress 1..100, which drops GB's "not measured" 0 and stress's invalid 255)
 * are null here, where GB stores them and filters later; energy and the unknown groups are read
 * and dropped; distance is metres (GB stores the same value ×100 as centimetres).
 */
package com.xern.xrnfit.watch.activity

import java.nio.BufferUnderflowException
import java.nio.ByteBuffer

/** One minute of daily details. [at] is epoch seconds (file timestamp + i*60, as GB). Null = not measured / not in the file. */
data class Minute(val at: Long, val steps: Int, val heartRate: Int?, val spo2: Int?, val stress: Int?, val activeKcal: Int?, val distanceM: Int?)

internal object DailyDetails {
    fun parse(id: FileId, file: ByteArray): Parsed {
        val headerSize = when (id.version) {
            1, 2 -> 4
            3 -> 5
            4 -> 6
            else -> return Parsed.Unsupported(id, "daily details version ${id.version} is unknown")
        }
        val buf = body(file)
        if (buf.remaining() < headerSize) return Parsed.Unsupported(id, "daily details too short for its header")
        val header = ByteArray(headerSize).also { buf.get(it) }
        val groups = ComplexGroups(header, buf)

        val samples = ArrayList<Minute>()
        while (buf.hasRemaining()) {
            val start = buf.position()
            val minute = try {
                read(buf, groups, id.version, id.timestamp + samples.size * 60L)
            } catch (_: BufferUnderflowException) {
                break // the last record is cut short; keep the ones before it
            }
            // A header with no groups would make empty records and never reach the end.
            if (buf.position() == start) return Parsed.Unsupported(id, "daily details header ${hex(header)} has no fields")
            samples += minute
        }
        return Parsed.Minutes(id, samples)
    }

    private fun read(buf: ByteBuffer, groups: ComplexGroups, version: Int, at: Long): Minute {
        groups.reset()
        var steps = 0
        var activeKcal: Int? = null
        var distanceM: Int? = null
        var heartRate: Int? = null
        var spo2: Int? = null
        var stress: Int? = null

        var extraByte = 0
        if (groups.nextGroup(16)) {
            // GB: "TODO what's the first bit?"
            if (groups.hasSecond()) extraByte = groups.get(1, 1)
            if (groups.hasThird()) steps = groups.get(2, 14)
        }
        if (groups.nextGroup(8)) {
            // The first 2 bits may be the activity type (GB's TODO).
            if (groups.hasSecond()) activeKcal = groups.get(2, 6)
        }
        groups.nextGroup(8) // unknown
        if (groups.nextGroup(16)) {
            if (groups.hasFirst()) distanceM = groups.get(0, 16)
        }
        if (groups.nextGroup(8)) {
            if (groups.hasFirst()) heartRate = heartRateOrNull(groups.get(0, 8))
        }
        groups.nextGroup(8) // energy
        groups.nextGroup(16) // unknown
        if (version >= 3) {
            if (groups.nextGroup(8)) {
                if (groups.hasFirst()) spo2 = percentOrNull(groups.get(0, 8))
            }
            if (groups.nextGroup(8)) {
                if (groups.hasFirst()) stress = percentOrNull(groups.get(0, 8))
            }
        }
        if (extraByte == 1) {
            // GB, from feedback in its issue #4625: a byte is always there when this bit is set.
            buf.get()
        }
        if (version >= 4) {
            groups.nextGroup(16) // light
            groups.nextGroup(16) // body momentum
        }
        return Minute(at, steps, heartRate, spo2, stress, activeKcal, distanceM)
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
}
