/*
 * Ported from Gadgetbridge's XiaomiComplexActivityParser.java (AGPL-3.0,
 * https://codeberg.org/Freeyourgadget/Gadgetbridge, commit 3c30da0). Same logic; only the names
 * are Kotlin's.
 */
package com.xern.xrnfit.watch.activity

import java.nio.ByteBuffer

/**
 * Reads a record made of groups, as daily details are. The header has one nibble per group: bit 3
 * says the group is in the record, bits 2..0 say whether its first, second and third values are
 * valid. A group that isn't there takes no bytes.
 */
internal class ComplexGroups(private val header: ByteArray, private val buf: ByteBuffer) {
    private var group = -1
    private var groupBits = 0
    private var value = 0

    fun reset() {
        group = -1
        groupBits = 0
        value = 0
    }

    /** Moves to the next group, [bits] wide, and reads it if the record has it. */
    fun nextGroup(bits: Int): Boolean {
        group++
        if (group >= header.size * 2) {
            // GB's error state: still consume, so a caller's loop keeps moving.
            consume(bits)
            return false
        }
        if (nibble() and 8 == 0) return false
        groupBits = bits
        value = consume(bits)
        return true
    }

    fun hasFirst() = isValid(0)
    fun hasSecond() = isValid(1)
    fun hasThird() = isValid(2)

    private fun isValid(idx: Int): Boolean = nibble() and (1 shl (2 - idx)) != 0

    /** [bits] bits of the group's value, starting [idx] bits from its most significant end. */
    fun get(idx: Int, bits: Int): Int {
        val shift = groupBits - idx - bits
        return (value and (((1 shl bits) - 1) shl shift)) ushr shift
    }

    private fun consume(bits: Int): Int = when (bits) {
        8 -> buf.u8()
        16 -> buf.u16()
        32 -> buf.int
        else -> throw IllegalArgumentException("unsupported group width $bits")
    }

    private fun nibble(): Int {
        val b = header[group / 2].toInt()
        return if (group % 2 == 0) (b and 0xf0) shr 4 else b and 0x0f
    }
}
