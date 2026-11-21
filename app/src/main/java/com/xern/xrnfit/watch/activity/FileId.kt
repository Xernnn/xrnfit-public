/*
 * Ported from Gadgetbridge's XiaomiActivityFileId.java (AGPL-3.0,
 * https://codeberg.org/Freeyourgadget/Gadgetbridge, commit 3c30da0), and the id-list loop in its
 * XiaomiHealthService.java. Differs: the timestamp is read unsigned, and [name] is the epoch
 * seconds rather than GB's local-time file name, so it doesn't change with the phone's time zone.
 */
package com.xern.xrnfit.watch.activity

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/** The 7-byte id the watch gives each activity file: u32 LE epoch seconds, i8 timezone in quarter hours, i8 version, u8 flags = type<<7 | subtype<<2 | detail. */
data class FileId(val timestamp: Long, val tzQuarters: Int, val version: Int, val type: Int, val subtype: Int, val detail: Int) {
    /** The 7 bytes back. */
    fun bytes(): ByteArray = ByteBuffer.allocate(SIZE).order(ByteOrder.LITTLE_ENDIAN)
        .putInt(timestamp.toInt())
        .put(tzQuarters.toByte())
        .put(version.toByte())
        .put((type shl 7 or (subtype shl 2) or detail).toByte())
        .array()

    /** Stable archive file name, e.g. "1773472801_00_00_00_v3". */
    val name: String
        get() = String.format(Locale.ROOT, "%d_%02X_%02X_%02X_v%d", timestamp, type, subtype, detail, version)

    companion object {
        const val SIZE = 7

        fun parse(b: ByteArray, off: Int = 0): FileId {
            require(off >= 0 && b.size - off >= SIZE) { "a file id is $SIZE bytes, ${b.size - off} given" }
            val buf = ByteBuffer.wrap(b, off, SIZE).order(ByteOrder.LITTLE_ENDIAN)
            val ts = buf.int.toLong() and 0xffffffffL
            val tz = buf.get().toInt()
            val version = buf.get().toInt()
            val flags = buf.get().toInt() and 0xff
            return FileId(ts, tz, version, type = flags shr 7, subtype = (flags and 0x7f) shr 2, detail = flags and 3)
        }

        /** The watch's list reply: N×7 bytes. Empty when the length isn't a multiple of 7; ids with timestamp 0 and version 0 are skipped (as GB does). */
        fun list(bytes: ByteArray): List<FileId> {
            if (bytes.size % SIZE != 0) return emptyList()
            return (0 until bytes.size / SIZE)
                .map { parse(bytes, it * SIZE) }
                .filterNot { it.timestamp == 0L && it.version == 0 }
        }
    }
}
