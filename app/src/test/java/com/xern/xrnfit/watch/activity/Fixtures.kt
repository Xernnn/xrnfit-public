package com.xern.xrnfit.watch.activity

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.CRC32

/**
 * Made-up files in the watch's own formats (src/test/resources/sample/watch, written by
 * tools/make_samples.py; its README says what each holds), and builders for others.
 */
internal object Fixtures {
    const val EVENING_DETAILS = "20260314T182001_00_00_00_v3.bin"
    const val EVENING_SUMMARY = "20260314T182001_00_00_01_v5.bin"
    const val SHORT_DETAILS = "20260314T180512_00_00_00_v3.bin"
    const val SHORT_SUMMARY = "20260314T180512_00_00_01_v5.bin"
    const val WINTER_DETAILS = "20260702T000000_00_00_00_v3.bin"
    const val WINTER_SUMMARY = "20260702T000000_00_00_01_v5.bin"
    const val SPO2_CHECK = "20260314T200017_00_06_00_v1.bin"
    const val STRESS_CHECK = "20260314T200140_00_06_00_v1.bin"
    const val HEART_CHECK = "20260315T075230_00_06_00_v1.bin"
    const val NIGHT = "20260315T064700_00_08_00_v2.bin"
    const val NIGHT_LATER = "20260315T073100_00_08_00_v2.bin"
    val ALL = listOf(
        EVENING_DETAILS, EVENING_SUMMARY, SHORT_DETAILS, SHORT_SUMMARY, WINTER_DETAILS, WINTER_SUMMARY,
        SPO2_CHECK, STRESS_CHECK, HEART_CHECK, NIGHT, NIGHT_LATER,
    )

    /** The evening file's timestamp: 2026-03-14 18:20:01 in Sydney. */
    const val EVENING_START = 1773472801L

    fun load(name: String): ByteArray = Fixtures::class.java.getResource("/sample/watch/$name")!!.readBytes()

    fun hex(text: String): ByteArray = text.replace(" ", "").chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    /** Epoch seconds of a wall-clock time on 2026-03-14, the made-up evening, in Sydney. */
    fun evening(time: String): Long = sydney("2026-03-14T$time")

    fun sydney(dateTime: String): Long = LocalDateTime.parse(dateTime).atZone(ZoneId.of("Australia/Sydney")).toEpochSecond()

    /** A whole file: id, pad byte, [body], CRC. */
    fun file(id: FileId, body: ByteArray, pad: Int = 0): ByteArray = withCrc(id.bytes() + byteArrayOf(pad.toByte()) + body)

    fun withCrc(bytes: ByteArray): ByteArray {
        val crc = CRC32().apply { update(bytes) }.value
        return bytes + ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(crc.toInt()).array()
    }

    /** [file] with its CRC recomputed, after the test changed bytes before it. */
    fun reCrc(file: ByteArray): ByteArray = withCrc(file.copyOfRange(0, file.size - 4))

    /** Little-endian bytes, the way the files are written. */
    fun le(size: Int, fill: ByteBuffer.() -> Unit): ByteArray =
        ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(fill).let { it.array().copyOf(it.position()) }
}
