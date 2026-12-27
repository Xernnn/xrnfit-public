package com.xern.xrnfit.watch

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

class FacePreviewTest {
    @Test fun a_face_from_easyface_shows_the_picture_it_was_built_from() {
        val face = javaClass.getResource("/faces/cards.face")!!.readBytes()
        val png = ImageIO.read(javaClass.getResource("/faces/cards-preview.png")!!)
        val p = FacePreview.read(face)!!
        assertEquals(180 to 216, p.width to p.height)
        val want = IntArray(p.width * p.height) { png.getRGB(it % p.width, it / p.width) }
        assertArrayEquals(want, p.argb)
    }

    @Test fun a_face_in_rgb565_and_alpha_reads_strip_by_strip_through_each_row_filter() {
        val w = 5
        val h = 7
        val colours = IntArray(w * h) { i -> rgb565(i * 3 % 32, (i * 7) % 64, 31 - i % 32) }
        val alpha = IntArray(w * h) { i -> if (i % 4 == 0) 0 else 255 - i }
        val raw = ByteArray(w * h * 3).also { b ->
            for (i in 0 until w * h) {
                b[3 * i] = colours[i].toByte()
                b[3 * i + 1] = (colours[i] ushr 8).toByte()
                b[3 * i + 2] = alpha[i].toByte()
            }
        }
        // Every filter, so each is undone; strips of three rows, so the later ones read on from the earlier.
        val face = watchFace(w, h, raw, bytesPer = 3, format = 0x4C, bits = 0x18, filters = listOf(0, 1, 2, 3, 4, 1, 2), stripRows = 3)
        val p = FacePreview.read(face)!!
        val want = IntArray(w * h) { i ->
            val v = colours[i]
            (alpha[i] shl 24) or ((v ushr 11 and 31) * 255 / 31 shl 16) or ((v ushr 5 and 63) * 255 / 63 shl 8) or ((v and 31) * 255 / 31)
        }
        assertArrayEquals(want, p.argb)
    }

    @Test fun a_face_with_a_palette_reads_each_pixel_through_it() {
        val palette = intArrayOf(0xFF000000.toInt(), 0xFF5B9BFF.toInt(), 0x80D81B4A.toInt())
        val indices = ByteArray(4 * 3) { (it % 3).toByte() }
        val face = watchFace(4, 3, indices, bytesPer = 1, format = 0x43, bits = 0x08, filters = listOf(0, 2, 1), stripRows = 2, palette = palette)
        assertArrayEquals(IntArray(12) { palette[it % 3] }, FacePreview.read(face)!!.argb)
    }

    @Test fun a_preview_stored_some_other_way_shows_nothing() {
        val face = watchFace(2, 2, ByteArray(12), bytesPer = 3, format = 0x99, bits = 0x18, filters = listOf(0, 0), stripRows = 2)
        assertNull(FacePreview.read(face))
        assertNull(FacePreview.read(sampleFace()))
    }

    private fun rgb565(r: Int, g: Int, b: Int) = (r shl 11) or (g shl 5) or b

    /**
     * A face file whose preview is packed as the watch's faces pack theirs: the rows PNG-filtered,
     * one Huffman table for the whole picture, then each strip coded with it (literals only).
     */
    private fun watchFace(
        w: Int, h: Int, pixels: ByteArray, bytesPer: Int, format: Int, bits: Int,
        filters: List<Int>, stripRows: Int, palette: IntArray = IntArray(0),
    ): ByteArray {
        val stride = w * bytesPer
        val rows = (0 until h).map { y -> filterRow(pixels, y, stride, bytesPer, filters[y]) }
        val strips = rows.chunked(stripRows).map { strip ->
            val out = Bits()
            out.put(0b101, 3)
            strip.forEach { row -> row.forEach { out.code(literal(it.toInt() and 0xFF)) } }
            out.code(literal(256))
            out.bytes()
        }
        val d = ByteArrayOutputStream()
        fun le32(v: Int) = d.write(byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte()))
        fun be16(v: Int) = d.write(byteArrayOf((v ushr 8).toByte(), v.toByte()))
        fun be32(v: Int) = d.write(byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte()))
        le32(w * h * bytesPer)
        le32(0)
        be32(0)
        d.write(byteArrayOf(format.toByte(), bits.toByte(), 0x20, 0))
        be16(w)
        be16(h)
        le32(palette.size shl 8)
        palette.forEach { le32(it) }
        be16(stripRows)
        be16(strips.size)
        val table = TABLE
        var at = d.size() + 4 * strips.size + table.size - 8
        strips.forEach { be32(at); at += it.size }
        d.write(table)
        strips.forEach { d.write(it) }
        val preview = d.toByteArray()
        val face = ByteArray(0x80 + 12 + preview.size)
        face[0] = 0x5A
        face[1] = 0xA5.toByte()
        "1672191".toByteArray().copyInto(face, 0x28)
        face[0x20] = 0x80.toByte()
        val record = byteArrayOf(0x28, 0x0C, 0, 0, w.toByte(), (w ushr 8).toByte(), h.toByte(), (h ushr 8).toByte(),
            preview.size.toByte(), (preview.size ushr 8).toByte(), (preview.size ushr 16).toByte(), 0)
        record.copyInto(face, 0x80)
        preview.copyInto(face, 0x80 + 12)
        return face
    }

    private fun filterRow(px: ByteArray, y: Int, stride: Int, bpp: Int, filter: Int): ByteArray {
        fun at(yy: Int, i: Int) = if (yy < 0 || i < 0) 0 else px[yy * stride + i].toInt() and 0xFF
        val out = ByteArray(stride + 1)
        out[0] = filter.toByte()
        for (i in 0 until stride) {
            val a = at(y, i - bpp)
            val b = at(y - 1, i)
            val c = at(y - 1, i - bpp)
            val predict = when (filter) {
                0 -> 0
                1 -> a
                2 -> b
                3 -> (a + b) / 2
                else -> {
                    val p = a + b - c
                    val pa = kotlin.math.abs(p - a)
                    val pb = kotlin.math.abs(p - b)
                    val pc = kotlin.math.abs(p - c)
                    if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
                }
            }
            out[i + 1] = (at(y, i) - predict).toByte()
        }
        return out
    }

    /** Literal codes: 0..254 take 8 bits (codes 0..254), 255 and 256 take 9 (510, 511). */
    private fun literal(s: Int) = if (s < 255) s to 8 else (510 + (s - 255)) to 9

    private class Bits {
        private val out = ByteArrayOutputStream()
        private var acc = 0
        private var n = 0
        fun put(v: Int, count: Int) {
            for (i in 0 until count) {
                acc = acc or ((v ushr i and 1) shl n)
                if (++n == 8) {
                    out.write(acc); acc = 0; n = 0
                }
            }
        }
        /** A Huffman code, its first bit first. */
        fun code(c: Pair<Int, Int>) {
            for (i in c.second - 1 downTo 0) put(c.first ushr i and 1, 1)
        }
        fun bytes(): ByteArray = out.toByteArray().let { if (n > 0) it + acc.toByte() else it }
    }

    private companion object {
        /**
         * The Huffman table, without the block's header bits: 257 literal codes (8 bits for 0..254,
         * 9 for 255 and 256), one distance code, and the code lengths coded with 8 → 0, 1 → 10, 9 → 11.
         */
        val TABLE: ByteArray = Bits().run {
            put(0, 5) // 257 literal/length codes
            put(0, 5) // 1 distance code
            put(18 - 4, 4) // 18 code-length codes, in deflate's order, up to symbol 1
            val order = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1)
            order.forEach { s -> put(when (s) { 8 -> 1; 9, 1 -> 2; else -> 0 }, 3) }
            repeat(255) { code(0 to 1) }
            repeat(2) { code(3 to 2) }
            code(2 to 2)
            bytes()
        }
    }
}
