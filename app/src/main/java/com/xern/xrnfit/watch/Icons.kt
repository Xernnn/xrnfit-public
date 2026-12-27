/*
 * App icons for the watch's notifications, after Gadgetbridge's XiaomiBitmapUtils and
 * XiaomiDataUploadService (AGPL-3.0, commit 3c30da0).
 *
 * The watch asks for an app's icon after showing one of its notifications: the size and a pixel
 * format. The icon goes over the data channel as an "upload" of type 50:
 *   [0, type][MD5 of the pixels][u32 LE length][pixels from the resume point][CRC-32 LE of all that]
 * cut into parts of (chunk size − 4) bytes, each led by u16 LE part count and u16 LE part number.
 *
 * Unlike Gadgetbridge, RGB565 takes the top five bits of blue (Gadgetbridge took the low five,
 * skewing every colour) and the big-endian format is big-endian (Gadgetbridge wrote it little).
 */
package com.xern.xrnfit.watch

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.zip.CRC32

object IconPixels {
    const val RGB565_LE = 0
    const val RGB565_BE = 1
    const val XRGB8888_LE = 2
    const val ARGB8888_LE = 3
    const val ARGB8565_LE = 7
    const val ABGR8565_LE = 8

    /** [argb] row by row, as Bitmap.getPixels gives them; null for a format the watch never asked for here. */
    fun encode(argb: IntArray, format: Int): ByteArray? {
        fun r5(p: Int) = (p ushr 19) and 0x1F
        fun g6(p: Int) = (p ushr 10) and 0x3F
        fun b5(p: Int) = (p ushr 3) and 0x1F
        return when (format) {
            RGB565_LE, RGB565_BE -> {
                val buf = ByteBuffer.allocate(argb.size * 2).order(if (format == RGB565_LE) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN)
                argb.forEach { p -> buf.putShort(((r5(p) shl 11) or (g6(p) shl 5) or b5(p)).toShort()) }
                buf.array()
            }
            XRGB8888_LE, ARGB8888_LE -> {
                val buf = ByteBuffer.allocate(argb.size * 4).order(ByteOrder.LITTLE_ENDIAN)
                argb.forEach(buf::putInt)
                buf.array()
            }
            ARGB8565_LE, ABGR8565_LE -> {
                val swap = format == ABGR8565_LE
                val buf = ByteBuffer.allocate(argb.size * 3).order(ByteOrder.LITTLE_ENDIAN)
                argb.forEach { p ->
                    val (first, last) = if (swap) b5(p) to r5(p) else r5(p) to b5(p)
                    buf.putShort(((first shl 11) or (g6(p) shl 5) or last).toShort())
                    buf.put((p ushr 24).toByte())
                }
                buf.array()
            }
            else -> null
        }
    }
}

object Upload {
    const val TYPE_NOTIFICATION_ICON = 50
    const val TYPE_WATCHFACE = 16
    const val DEFAULT_CHUNK = 2048

    fun md5(bytes: ByteArray): ByteArray = MessageDigest.getInstance("MD5").digest(bytes)

    /** The parts to send on the data channel, once the watch has said where to resume and how big a part may be. */
    fun parts(type: Int, bytes: ByteArray, resumeAt: Int, chunkSize: Int): List<ByteArray> {
        val rest = bytes.copyOfRange(resumeAt.coerceIn(0, bytes.size), bytes.size)
        val head = ByteBuffer.allocate(2 + 16 + 4 + rest.size).order(ByteOrder.LITTLE_ENDIAN)
            .put(0).put(type.toByte()).put(md5(bytes)).putInt(bytes.size).put(rest).array()
        val crc = CRC32().apply { update(head) }.value
        val payload = head + ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(crc.toInt()).array()
        val partSize = (chunkSize - 4).coerceAtLeast(1)
        val total = (payload.size + partSize - 1) / partSize
        return (0 until total).map { i ->
            val body = payload.copyOfRange(i * partSize, minOf((i + 1) * partSize, payload.size))
            ByteBuffer.allocate(4 + body.size).order(ByteOrder.LITTLE_ENDIAN).putShort(total.toShort()).putShort((i + 1).toShort()).put(body).array()
        }
    }
}
