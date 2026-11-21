/*
 * Ported from Gadgetbridge's XiaomiActivityParser.java (AGPL-3.0,
 * https://codeberg.org/Freeyourgadget/Gadgetbridge, commit 3c30da0): the choice of parser for a
 * file id, and validData. Differs: a bad CRC is refused instead of repaired (GB's fixAndWrap mends
 * files saved by an old GB bug, which xrnfit never wrote), every parser stops before the CRC, and
 * nothing throws: a file that can't be read comes back as Unsupported with the reason.
 */
package com.xern.xrnfit.watch.activity

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

sealed interface Parsed {
    /** Daily details. */
    data class Minutes(val id: FileId, val samples: List<Minute>) : Parsed

    /** Daily summary. */
    data class Summary(val id: FileId, val day: DaySummary) : Parsed

    /** Sleep details (subtype 0x08) or sleep stages (0x03). */
    data class Sleep(val id: FileId, val night: Night) : Parsed

    /** Manual samples. */
    data class Manual(val id: FileId, val samples: List<ManualSample>) : Parsed

    /** Bad CRC, too short, unknown type/subtype/version, malformed. */
    data class Unsupported(val id: FileId?, val why: String) : Parsed
}

object ActivityFile {
    private const val TYPE_ACTIVITY = 0
    private const val SUBTYPE_DAILY = 0x00
    private const val SUBTYPE_SLEEP_STAGES = 0x03
    private const val SUBTYPE_MANUAL_SAMPLES = 0x06
    private const val SUBTYPE_SLEEP = 0x08
    private const val DETAILS = 0
    private const val SUMMARY = 1

    /** File id, pad byte and CRC: the least any file can be. */
    private const val MIN_SIZE = FileId.SIZE + 1 + 4

    fun crcOk(file: ByteArray): Boolean {
        if (file.size < 4) return false
        val crc = CRC32().apply { update(file, 0, file.size - 4) }.value
        val stored = ByteBuffer.wrap(file, file.size - 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xffffffffL
        return crc == stored
    }

    /** Never throws. */
    fun parse(file: ByteArray): Parsed {
        val id = if (file.size >= FileId.SIZE) FileId.parse(file) else null
        if (id == null || file.size < MIN_SIZE) return Parsed.Unsupported(id, "too short: ${file.size} bytes")
        if (!crcOk(file)) return Parsed.Unsupported(id, "bad CRC")
        return try {
            dispatch(id, file)
        } catch (e: Exception) {
            // The parsers read lengths and counts out of the file; one that points past the end
            // (or anything else unexpected) means a layout we don't understand.
            Parsed.Unsupported(id, "malformed ${id.name}: $e")
        }
    }

    private fun dispatch(id: FileId, file: ByteArray): Parsed {
        if (id.type != TYPE_ACTIVITY) return Parsed.Unsupported(id, "workout files (type ${id.type}) aren't parsed")
        return when {
            id.subtype == SUBTYPE_DAILY && id.detail == DETAILS -> DailyDetails.parse(id, file)
            id.subtype == SUBTYPE_DAILY && id.detail == SUMMARY -> DailySummary.parse(id, file)
            id.subtype == SUBTYPE_SLEEP_STAGES && id.detail == DETAILS -> SleepStages.parse(id, file)
            id.subtype == SUBTYPE_MANUAL_SAMPLES && id.detail == DETAILS -> ManualSamples.parse(id, file)
            // GB takes every detail type here: version 2 came as details, 4 and 5 as summaries.
            id.subtype == SUBTYPE_SLEEP -> SleepDetails.parse(id, file)
            else -> Parsed.Unsupported(id, "unknown activity file subtype %02X detail %02X".format(id.subtype, id.detail))
        }
    }
}

/** The bytes between the file id's pad byte and the CRC, little-endian. */
internal fun body(file: ByteArray): ByteBuffer =
    ByteBuffer.wrap(file, FileId.SIZE + 1, file.size - FileId.SIZE - 1 - 4).order(ByteOrder.LITTLE_ENDIAN)

/** The pad byte after the file id; GB only warns when it isn't 0. */
internal fun padding(file: ByteArray): Int = file[FileId.SIZE].toInt() and 0xff

/** Whether bit [i] of a validity bitmap is set, most significant bit first (GB's validData). */
internal fun validData(header: ByteArray, i: Int): Boolean = header[i / 8].toInt() and (1 shl (7 - i % 8)) != 0

internal fun ByteBuffer.u8(): Int = get().toInt() and 0xff
internal fun ByteBuffer.u16(): Int = short.toInt() and 0xffff
internal fun ByteBuffer.u32(): Long = int.toLong() and 0xffffffffL
internal fun ByteBuffer.skip(n: Int) {
    position(position() + n)
}

/** 0 is "not measured" and 255 a bad reading; Health Connect wants 1..300, and a wrist doesn't beat faster than 250. */
internal fun heartRateOrNull(v: Long): Int? = v.takeIf { it in 1..250 }?.toInt()
internal fun heartRateOrNull(v: Int): Int? = heartRateOrNull(v.toLong())

/** SpO2 and stress are percentages; 0 is "not measured" (GB's providers drop it) and stress 255 is invalid. */
internal fun percentOrNull(v: Int): Int? = v.takeIf { it in 1..100 }
