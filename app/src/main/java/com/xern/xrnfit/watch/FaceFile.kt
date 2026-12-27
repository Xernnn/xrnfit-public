package com.xern.xrnfit.watch

/**
 * A watch face file, read as Gadgetbridge's XiaomiFWHelper reads one (AGPL-3.0, commit 3c30da0):
 * magic 5A A5, the id at 0x28 (digits, up to a zero byte), the name at 0x68 (or a table of names
 * when that reads FF FF FF FF), and the preview's record at the offset stored at 0x20:
 * type, compression, a u16, width, height and size.
 *
 * xrnfit installs only a face whose preview is stored as this watch's faces store it (type 0x28,
 * compression 0x0C, 180 × 216 as EasyFace writes it or 320 × 385 as Xiaomi's own faces have it): a
 * face built for another model, or by a compiler that writes the preview another way, is what made
 * these watches restart when it was picked (Mi Create issue 140), so such a file is refused before
 * anything is sent ([problem]).
 */
data class FaceFile(
    val id: String,
    val name: String,
    val size: Int,
    val previewType: Int,
    val previewCompression: Int,
    val previewWidth: Int,
    val previewHeight: Int,
) {
    /** Why this face mustn't go on this watch, or null when it may. */
    val problem: String?
        get() = when {
            previewType != PREVIEW_TYPE || previewCompression != PREVIEW_COMPRESSION -> "Not built for this watch"
            (previewWidth to previewHeight) !in PREVIEW_SIZES -> "Not built for this watch"
            size > MAX_SIZE -> "Too big"
            else -> null
        }

    companion object {
        const val PREVIEW_TYPE = 0x28
        const val PREVIEW_COMPRESSION = 0x0C

        /** The preview sizes this watch's faces have: EasyFace's, and the screen's own (Xiaomi's faces). */
        val PREVIEW_SIZES = setOf(180 to 216, 320 to 385)

        /** Faces for this watch are under half a megabyte; it has room for little more than one. */
        const val MAX_SIZE = 2_000_000

        /** The face in [b], or null when it isn't a watch face file at all. */
        fun read(b: ByteArray): FaceFile? {
            if (b.size < 0x80 || b[0] != 0x5A.toByte() || b[1] != 0xA5.toByte()) return null
            val id = untilZero(b, 0x28, 32)?.takeIf { it.matches(Regex("^\\d+$")) } ?: return null
            val name = if ((0 until 4).all { b[0x68 + it] == 0xFF.toByte() }) "" else untilZero(b, 0x68, 64).orEmpty()
            val at = u32(b, 0x20)
            if (at <= 0 || at.toLong() + 12 > b.size) return FaceFile(id, name, b.size, -1, -1, 0, 0)
            return FaceFile(
                id, name, b.size,
                previewType = b[at].toInt() and 0xFF,
                previewCompression = b[at + 1].toInt() and 0xFF,
                previewWidth = u16(b, at + 4),
                previewHeight = u16(b, at + 6),
            )
        }

        private fun u16(b: ByteArray, at: Int) = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

        private fun u32(b: ByteArray, at: Int) = u16(b, at) or (u16(b, at + 2) shl 16)

        private fun untilZero(b: ByteArray, at: Int, max: Int): String? {
            val end = (at until minOf(b.size, at + max)).firstOrNull { b[it] == 0.toByte() } ?: return null
            return String(b, at, end - at, Charsets.UTF_8).takeIf { it.isNotEmpty() }
        }
    }
}
