package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.proto.Command
import com.xern.xrnfit.watch.proto.Commands
import com.xern.xrnfit.watch.proto.Pb
import com.xern.xrnfit.watch.proto.Reports
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

private fun ByteArray.hex() = joinToString("") { "%02X".format(it) }

/** App icons for the watch's notifications: pixel formats, the upload's framing, the commands. */
class WatchIconTest {
    private val red = 0xFFFF0000.toInt()
    private val blue = 0x800000FF.toInt() // half transparent

    @Test fun pixels_come_out_in_the_format_the_watch_asks_for() {
        assertEquals("00F8", IconPixels.encode(intArrayOf(red), IconPixels.RGB565_LE)!!.hex())
        assertEquals("F800", IconPixels.encode(intArrayOf(red), IconPixels.RGB565_BE)!!.hex())
        // Blue keeps its top five bits (Gadgetbridge kept the low five).
        assertEquals("1F00", IconPixels.encode(intArrayOf(blue), IconPixels.RGB565_LE)!!.hex())
        assertEquals("0000FFFF", IconPixels.encode(intArrayOf(red), IconPixels.ARGB8888_LE)!!.hex())
        assertEquals("00F8FF", IconPixels.encode(intArrayOf(red), IconPixels.ARGB8565_LE)!!.hex())
        assertEquals("1F0080", IconPixels.encode(intArrayOf(blue), IconPixels.ARGB8565_LE)!!.hex())
        assertEquals("00F880", IconPixels.encode(intArrayOf(blue), IconPixels.ABGR8565_LE)!!.hex()) // blue in the top bits: 0xF800, little-endian
        assertNull(IconPixels.encode(intArrayOf(red), 5))
    }

    @Test fun an_upload_is_type_md5_length_pixels_and_a_crc_in_numbered_parts() {
        val pixels = ByteArray(25) { it.toByte() }
        val parts = Upload.parts(Upload.TYPE_NOTIFICATION_ICON, pixels, 0, chunkSize = 14)
        val payload = parts.fold(ByteArray(0)) { all, p -> all + p.copyOfRange(4, p.size) }
        assertEquals(2 + 16 + 4 + 25 + 4, payload.size)
        parts.forEachIndexed { i, p ->
            val head = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(parts.size, head.short.toInt())
            assertEquals(i + 1, head.short.toInt())
            assertTrue(p.size <= 14)
        }
        assertEquals(0, payload[0].toInt())
        assertEquals(50, payload[1].toInt())
        assertArrayEquals(Upload.md5(pixels), payload.copyOfRange(2, 18))
        assertEquals(25, ByteBuffer.wrap(payload, 18, 4).order(ByteOrder.LITTLE_ENDIAN).int)
        assertArrayEquals(pixels, payload.copyOfRange(22, 47))
        val crc = CRC32().apply { update(payload, 0, 47) }.value.toInt()
        assertEquals(crc, ByteBuffer.wrap(payload, 47, 4).order(ByteOrder.LITTLE_ENDIAN).int)
    }

    @Test fun an_upload_resumes_where_the_watch_says() {
        val pixels = ByteArray(25) { it.toByte() }
        val payload = Upload.parts(50, pixels, 10, 2048).single().let { it.copyOfRange(4, it.size) }
        assertEquals(25, ByteBuffer.wrap(payload, 18, 4).order(ByteOrder.LITTLE_ENDIAN).int) // the whole length still
        assertArrayEquals(pixels.copyOfRange(10, 25), payload.copyOfRange(22, 37))
    }

    @Test fun the_icon_conversation_in_bytes() {
        val query = Pb().string(1, "com.android.shell").build()
        // 7/15, notification (9) { notificationIconReply (14) = the watch's own query }
        val reply = Command(Commands.iconReply(query))
        assertEquals(7 to 15, reply.type to reply.subtype)
        assertArrayEquals(query, reply.notification!!.bytes(14))
        val request = Command(Commands.uploadRequest(50, ByteArray(16), 1600)).dataUpload!!.msg(1)!!
        assertEquals(listOf(50, 1600), listOf(request.int(1), request.int(3)))
        val fromWatch = Command(Pb().uint(1, 7).uint(2, 15).msg(9, Pb().msg(15, Pb().uint(1, 0).uint(2, 7).uint(3, 40))).build())
        assertEquals(Triple(0, 7, 40), Reports.iconRequest(fromWatch.notification))
        val ack = Command(Pb().uint(1, 22).uint(2, 0).msg(24, Pb().msg(2, Pb().uint(2, 0).uint(4, 0).uint(5, 4096))).build())
        assertEquals(Triple(0, 0, 4096), Reports.uploadAck(ack))
    }
}
