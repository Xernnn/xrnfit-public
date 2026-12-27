package com.xern.xrnfit.watch

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/**
 * The picture a watch face file carries of itself, so the Watch page can show a face the watch
 * names but never pictures. The watch's list of faces holds only ids and names.
 *
 * The preview record (at the offset stored at 0x20) is type, compression, a u16, width, height and
 * size, then the image:
 *
 * - 0: the unpacked size (u32), 8: the packed size (u32, big end first), 12: the format (0x43 08:
 *   one byte a pixel into a palette of ARGB colours, u32 each as LVGL keeps them; 0x4C 18: three,
 *   RGB565 then alpha), 16: width
 *   and 18: height (u16, big end first), 20: the palette's length shifted left 8 (u32);
 * - the palette;
 * - rows a strip and parts less one (u16 each, big end first), then where each part after the
 *   first starts, counted from byte 8 (u32 each, big end first);
 * - the parts. The first is the Huffman table of one deflate block with dynamic codes, without the
 *   block's three header bits. Each other part is a strip of rows: those three bits (final, dynamic),
 *   then the strip coded with that table. A strip may copy from the strips before it.
 *
 * Unpacked, each row is a filter byte and the row's pixels, filtered as PNG filters them (none, sub,
 * up, average, Paeth). Read from EasyFace's compiler (which writes the palette kind) and checked
 * against faces made by Xiaomi's own tools (the RGB565 kind), pixel for pixel against the pictures
 * they were made from.
 */
object FacePreview {
    /** A picture as ARGB pixels, row by row. */
    class Picture(val width: Int, val height: Int, val argb: IntArray)

    /** The preview in [face], or null when it has none this can read. */
    fun read(face: ByteArray): Picture? = runCatching { decode(face) }.getOrNull()

    private const val PALETTE = 0x43
    private const val RGB565_ALPHA = 0x4C

    internal fun decode(face: ByteArray): Picture {
        val at = le32(face, 0x20)
        val width = le16(face, at + 4)
        val height = le16(face, at + 6)
        val size = le32(face, at + 8)
        require(width in 1..1024 && height in 1..1024 && at + 12 + size <= face.size)
        val d = face.copyOfRange(at + 12, at + 12 + size)
        val kind = d[12].toInt() and 0xFF
        val bytesPer = when (kind) {
            PALETTE -> 1
            RGB565_ALPHA -> 3
            else -> error("format $kind")
        }
        require(be16(d, 16) == width && be16(d, 18) == height)
        val colours = le32(d, 20) ushr 8
        val palette = IntArray(colours) { i -> le32(d, 24 + 4 * i) }
        val table = 24 + 4 * colours
        val parts = be16(d, table + 2) + 1
        require(parts >= 2)
        val starts = listOf(table + 4 + 4 * (parts - 1)) + (0 until parts - 1).map { 8 + be32(d, table + 4 + 4 * it) }
        val chunks = starts.indices.map { i -> d.copyOfRange(starts[i], if (i + 1 < starts.size) starts[i + 1] else d.size) }
        val tree = chunks[0]
        val treeBits = huffmanTableBits(tree)
        val rows = ByteArrayOutputStream()
        for (strip in chunks.drop(1)) {
            val inflater = Inflater(true)
            try {
                val sofar = rows.toByteArray()
                if (sofar.isNotEmpty()) {
                    val n = minOf(sofar.size, 32_768)
                    inflater.setDictionary(sofar, sofar.size - n, n)
                }
                inflater.setInput(joinBits(tree, treeBits, strip))
                val buf = ByteArray(65_536)
                while (!inflater.finished()) {
                    val got = inflater.inflate(buf)
                    if (got == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                    rows.write(buf, 0, got)
                }
            } finally {
                inflater.end()
            }
        }
        val pixels = unfilter(rows.toByteArray(), width, height, bytesPer)
        val argb = IntArray(width * height) { i ->
            if (kind == PALETTE) {
                palette.getOrElse(u8(pixels, i)) { 0 }
            } else {
                val v = u8(pixels, 3 * i) or (u8(pixels, 3 * i + 1) shl 8)
                val r = (v ushr 11 and 31) * 255 / 31
                val g = (v ushr 5 and 63) * 255 / 63
                val b = (v and 31) * 255 / 31
                (u8(pixels, 3 * i + 2) shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        return Picture(width, height, argb)
    }

    /** Undoes PNG's row filters: each row is a filter byte, then [width] × [bytesPer] bytes. */
    internal fun unfilter(rows: ByteArray, width: Int, height: Int, bytesPer: Int): ByteArray {
        val stride = width * bytesPer
        require(rows.size >= height * (stride + 1))
        val out = ByteArray(height * stride)
        for (y in 0 until height) {
            val filter = u8(rows, y * (stride + 1))
            val from = y * (stride + 1) + 1
            val row = y * stride
            for (i in 0 until stride) {
                val a = if (i >= bytesPer) u8(out, row + i - bytesPer) else 0
                val b = if (y > 0) u8(out, row - stride + i) else 0
                val c = if (y > 0 && i >= bytesPer) u8(out, row - stride + i - bytesPer) else 0
                val add = when (filter) {
                    0 -> 0
                    1 -> a
                    2 -> b
                    3 -> (a + b) / 2
                    4 -> paeth(a, b, c)
                    else -> error("filter $filter")
                }
                out[row + i] = (u8(rows, from + i) + add).toByte()
            }
        }
        return out
    }

    private fun paeth(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = kotlin.math.abs(p - a)
        val pb = kotlin.math.abs(p - b)
        val pc = kotlin.math.abs(p - c)
        return if (pa <= pb && pa <= pc) a else if (pb <= pc) b else c
    }

    /** How many bits a dynamic block's code lengths take, without the block's three header bits. */
    internal fun huffmanTableBits(t: ByteArray): Int {
        val r = BitReader(t, 0)
        val lit = r.bits(5) + 257
        val dist = r.bits(5) + 1
        val lengthCodes = r.bits(4) + 4
        val lengths = IntArray(19)
        for (i in 0 until lengthCodes) lengths[ORDER[i]] = r.bits(3)
        val codes = canonical(lengths)
        var n = 0
        while (n < lit + dist) {
            var code = 0
            var len = 0
            var symbol: Int
            while (true) {
                code = (code shl 1) or r.bit()
                len++
                require(len <= 7)
                symbol = codes[(len shl 16) or code] ?: continue
                break
            }
            n += when (symbol) {
                in 0..15 -> 1
                16 -> 3 + r.bits(2)
                17 -> 3 + r.bits(3)
                else -> 11 + r.bits(7)
            }
        }
        return r.at
    }

    private val ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)

    /** Deflate's canonical codes for [lengths]: (length shl 16 or code) → symbol. */
    private fun canonical(lengths: IntArray): Map<Int, Int> {
        val out = HashMap<Int, Int>()
        var code = 0
        for (len in 1..15) {
            for (s in lengths.indices) if (lengths[s] == len) out[(len shl 16) or code++] = s
            code = code shl 1
        }
        return out
    }

    /** A whole deflate block: the header bits (final, dynamic), the table's bits, and the strip after its own header. */
    internal fun joinBits(tree: ByteArray, treeBits: Int, strip: ByteArray): ByteArray {
        val w = BitWriter(1 + (treeBits + strip.size * 8) / 8 + 1)
        w.put(0b101, 3)
        val t = BitReader(tree, 0)
        repeat(treeBits) { w.put(t.bit(), 1) }
        val s = BitReader(strip, 3)
        while (s.at < strip.size * 8) w.put(s.bit(), 1)
        return w.bytes()
    }

    private class BitReader(val b: ByteArray, var at: Int) {
        fun bit(): Int = (u8(b, at ushr 3) ushr (at and 7) and 1).also { at++ }
        fun bits(n: Int): Int {
            var v = 0
            for (i in 0 until n) v = v or (bit() shl i)
            return v
        }
    }

    private class BitWriter(capacity: Int) {
        private val out = ByteArray(capacity)
        private var at = 0
        fun put(v: Int, n: Int) {
            for (i in 0 until n) {
                if (v ushr i and 1 == 1) out[at ushr 3] = (out[at ushr 3].toInt() or (1 shl (at and 7))).toByte()
                at++
            }
        }
        fun bytes(): ByteArray = out.copyOf((at + 7) / 8)
    }

    private fun u8(b: ByteArray, i: Int) = b[i].toInt() and 0xFF
    private fun le16(b: ByteArray, i: Int) = u8(b, i) or (u8(b, i + 1) shl 8)
    private fun le32(b: ByteArray, i: Int) = le16(b, i) or (le16(b, i + 2) shl 16)
    private fun be16(b: ByteArray, i: Int) = (u8(b, i) shl 8) or u8(b, i + 1)
    private fun be32(b: ByteArray, i: Int) = (be16(b, i) shl 16) or be16(b, i + 2)
}
