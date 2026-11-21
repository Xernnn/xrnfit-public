/*
 * The little protobuf the watch speaks, written by hand for the few messages xrnfit uses.
 *
 * Xiaomi's messages are proto2 (Gadgetbridge's xiaomi.proto, AGPL-3.0): a field that was set is on
 * the wire even when it's 0, false or "", and the watch can tell the difference. So [Pb] writes
 * every field it's given, in the order given; callers give them in field-number order, which is
 * what protobuf's own encoder does, so the bytes match Gadgetbridge's.
 */
package com.xern.xrnfit.watch.proto

import java.io.ByteArrayOutputStream

class ProtoError(message: String) : Exception(message)

/** A message being written. */
class Pb {
    private val out = ByteArrayOutputStream()

    private fun key(field: Int, wire: Int) = varint((field.toLong() shl 3) or wire.toLong())

    private fun varint(value: Long) {
        var v = value
        while (v and 0x7FL.inv() != 0L) {
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
        out.write(v.toInt())
    }

    fun uint(field: Int, value: Long): Pb = apply {
        key(field, 0)
        varint(value)
    }

    fun uint(field: Int, value: Int): Pb = uint(field, value.toLong() and 0xFFFFFFFFL)

    fun bool(field: Int, value: Boolean): Pb = uint(field, if (value) 1L else 0L)

    /** sint32: zigzag, so small negative numbers stay short. */
    fun sint(field: Int, value: Int): Pb = uint(field, ((value shl 1) xor (value shr 31)).toLong() and 0xFFFFFFFFL)

    fun float(field: Int, value: Float): Pb = apply {
        key(field, 5)
        val bits = java.lang.Float.floatToIntBits(value)
        for (i in 0 until 4) out.write((bits ushr (8 * i)) and 0xFF)
    }

    fun bytes(field: Int, value: ByteArray): Pb = apply {
        key(field, 2)
        varint(value.size.toLong())
        out.write(value)
    }

    fun string(field: Int, value: String): Pb = bytes(field, value.toByteArray(Charsets.UTF_8))

    fun msg(field: Int, value: Pb): Pb = bytes(field, value.build())

    fun build(): ByteArray = out.toByteArray()
}

/** A message read back. Fields keep their wire order; a repeated field has several entries. */
class Pr(bytes: ByteArray) {
    private class Field(val number: Int, val wire: Int, val num: Long, val data: ByteArray?)

    private val fields: List<Field> = parse(bytes)

    private fun parse(b: ByteArray): List<Field> {
        val list = ArrayList<Field>()
        var i = 0
        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (true) {
                if (i >= b.size) throw ProtoError("varint runs past the end")
                val c = b[i++].toInt() and 0xFF
                result = result or ((c and 0x7F).toLong() shl shift)
                if (c and 0x80 == 0) return result
                shift += 7
                if (shift > 63) throw ProtoError("varint too long")
            }
        }
        while (i < b.size) {
            val key = varint()
            val number = (key ushr 3).toInt()
            when (val wire = (key and 7).toInt()) {
                0 -> list += Field(number, wire, varint(), null)
                1 -> {
                    if (i + 8 > b.size) throw ProtoError("fixed64 runs past the end")
                    var v = 0L
                    for (k in 0 until 8) v = v or ((b[i + k].toLong() and 0xFF) shl (8 * k))
                    i += 8
                    list += Field(number, wire, v, null)
                }
                2 -> {
                    val len = varint()
                    if (len < 0 || i + len > b.size) throw ProtoError("field $number runs past the end")
                    list += Field(number, wire, 0, b.copyOfRange(i, i + len.toInt()))
                    i += len.toInt()
                }
                5 -> {
                    if (i + 4 > b.size) throw ProtoError("fixed32 runs past the end")
                    var v = 0L
                    for (k in 0 until 4) v = v or ((b[i + k].toLong() and 0xFF) shl (8 * k))
                    i += 4
                    list += Field(number, wire, v, null)
                }
                else -> throw ProtoError("wire type $wire isn't one the watch uses")
            }
        }
        return list
    }

    private fun first(n: Int) = fields.firstOrNull { it.number == n }

    fun has(n: Int): Boolean = first(n) != null

    fun uint(n: Int): Long? = first(n)?.takeIf { it.wire == 0 }?.num

    fun int(n: Int): Int? = uint(n)?.toInt()

    fun bool(n: Int): Boolean? = uint(n)?.let { it != 0L }

    fun sint(n: Int): Int? = uint(n)?.toInt()?.let { (it ushr 1) xor -(it and 1) }

    fun float(n: Int): Float? = first(n)?.takeIf { it.wire == 5 }?.let { java.lang.Float.intBitsToFloat(it.num.toInt()) }

    fun bytes(n: Int): ByteArray? = first(n)?.data

    fun string(n: Int): String? = bytes(n)?.toString(Charsets.UTF_8)

    fun msg(n: Int): Pr? = bytes(n)?.let(::Pr)

    fun msgs(n: Int): List<Pr> = fields.filter { it.number == n && it.data != null }.map { Pr(it.data!!) }
}
