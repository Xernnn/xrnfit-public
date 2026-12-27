package com.xern.xrnfit.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A made-up face file with the layout the watch's own faces have: magic, the preview's offset at
 * 0x20, the id at 0x28, the name at 0x68, and a preview record (type, compression, width, height).
 */
internal fun sampleFace(
    body: ByteArray = ByteArray(4_000),
    id: String = "2000042",
    name: ByteArray = "Steps".toByteArray(),
    type: Int = FaceFile.PREVIEW_TYPE,
    compression: Int = FaceFile.PREVIEW_COMPRESSION,
    width: Int = 180,
    height: Int = 216,
): ByteArray {
    val preview = 0x200
    val b = ByteBuffer.allocate(preview + 12 + body.size).order(ByteOrder.LITTLE_ENDIAN)
    b.put(0, 0x5A).put(1, 0xA5.toByte()).putInt(0x20, preview)
    id.toByteArray().copyInto(b.array(), 0x28)
    name.copyInto(b.array(), 0x68)
    b.put(preview, type.toByte()).put(preview + 1, compression.toByte())
        .putShort(preview + 4, width.toShort()).putShort(preview + 6, height.toShort()).putInt(preview + 8, body.size)
    body.copyInto(b.array(), preview + 12)
    return b.array()
}

class FaceFileTest {
    @Test fun it_reads_the_id_name_and_preview() {
        val f = FaceFile.read(sampleFace())!!
        assertEquals("2000042", f.id)
        assertEquals("Steps", f.name)
        assertEquals(180 to 216, f.previewWidth to f.previewHeight)
        assertNull(f.problem)
    }

    @Test fun a_face_whose_name_is_a_table_reads_without_a_name() {
        assertEquals("", FaceFile.read(sampleFace(name = byteArrayOf(-1, -1, -1, -1)))!!.name)
    }

    @Test fun a_file_that_is_no_face_reads_as_none() {
        assertNull(FaceFile.read(ByteArray(4_000)))
        assertNull(FaceFile.read(sampleFace(id = "steps")))
        assertNull(FaceFile.read(sampleFace().copyOf(0x40)))
    }

    @Test fun a_face_built_for_another_watch_or_another_way_is_refused() {
        // The preview as the Redmi Watch 5 Active's faces store it, or the face is for another model
        // or from a compiler that writes it otherwise: the kind that restarted these watches.
        val other = listOf(
            sampleFace(type = 0x10),
            sampleFace(compression = 0x08),
            sampleFace(width = 336, height = 480),
        )
        other.forEach { assertEquals("Not built for this watch", FaceFile.read(it)!!.problem) }
        assertEquals("Too big", FaceFile.read(sampleFace(body = ByteArray(FaceFile.MAX_SIZE)))!!.problem)
    }

    @Test fun a_face_made_by_xiaomis_own_tools_may_go_on() {
        // Xiaomi's faces for this watch carry a preview the screen's size, not EasyFace's 180 × 216.
        assertNull(FaceFile.read(sampleFace(width = 320, height = 385))!!.problem)
    }

    @Test fun a_face_with_no_preview_is_refused() {
        val b = sampleFace()
        ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).putInt(0x20, 0)
        assertEquals("Not built for this watch", FaceFile.read(b)!!.problem)
    }
}
