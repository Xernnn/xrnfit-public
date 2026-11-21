/*
 * Ported from Gadgetbridge's DailySummaryParser.java (AGPL-3.0,
 * https://codeberg.org/Freeyourgadget/Gadgetbridge, commit 3c30da0): the same slot table and
 * per-version header sizes. Differs: reading stops at the CRC. The Redmi Watch 5 Active's v5
 * files carry 30 slots, not 32 (bits 30 and 31 are clear), and GB reads its last two reserved
 * slots out of the CRC; here slots past the end of the body are simply absent. Steps are read
 * unsigned. Only steps and heart rates are kept; heart rates of 0 or 255 are null.
 */
package com.xern.xrnfit.watch.activity

data class DaySummary(val at: Long, val steps: Long?, val restingHeartRate: Int?, val minHeartRate: Int?, val maxHeartRate: Int?, val avgHeartRate: Int?)

internal object DailySummary {
    /**
     * Byte widths of GB's slots, in file order; slot i's validity is bit i of the header. Every
     * slot takes its bytes; the bit only says whether the value counts. All are little-endian.
     */
    private val SLOT_BYTES = intArrayOf(
        4, // 0 steps
        2, // 1 active calories
        1, // 2 reserved
        1, // 3 resting heart rate
        1, // 4 max heart rate
        4, // 5 max heart rate time
        1, // 6 min heart rate
        4, // 7 min heart rate time
        1, // 8 average heart rate
        1, // 9 average stress
        1, // 10 max stress
        1, // 11 min stress
        3, // 12 standing hours, one bit per hour from midnight
        2, // 13 calories
        2, // 14 recovery hours
        1, // 15 reserved
        1, // 16 max SpO2
        4, // 17 max SpO2 time
        1, // 18 min SpO2
        4, // 19 min SpO2 time
        1, // 20 average SpO2
        2, // 21 training load, day
        2, // 22 training load, week
        1, // 23 training load level
        1, // 24 vitality, light
        1, // 25 vitality, moderate
        1, // 26 vitality, high
        2, // 27 vitality, current
        1, // 28 reserved
        1, // 29 reserved
        2, // 30 reserved
        2, // 31 reserved
    )
    private const val STEPS = 0
    private const val RESTING_HR = 3
    private const val MAX_HR = 4
    private const val MIN_HR = 6
    private const val AVG_HR = 8

    fun parse(id: FileId, file: ByteArray): Parsed {
        val values = decode(id, file) ?: return Parsed.Unsupported(id, "daily summary version ${id.version} is unknown")
        return Parsed.Summary(
            id,
            DaySummary(
                at = id.timestamp,
                steps = values[STEPS],
                restingHeartRate = values[RESTING_HR]?.let { heartRateOrNull(it) },
                minHeartRate = values[MIN_HR]?.let { heartRateOrNull(it) },
                maxHeartRate = values[MAX_HR]?.let { heartRateOrNull(it) },
                avgHeartRate = values[AVG_HR]?.let { heartRateOrNull(it) },
            ),
        )
    }

    /** Each slot's value, or null when its bit is clear or the file ends before it; null for an unknown version. */
    fun decode(id: FileId, file: ByteArray): Array<Long?>? {
        val (headerSize, slotCount) = when (id.version) {
            3, 4 -> 3 to 21 // Smart Band 8 Active, Band 9 Active
            5 -> 4 to 32 // Band 10 and later, Redmi Watch 5 Active
            else -> return null
        }
        val buf = body(file)
        val header = ByteArray(headerSize).also { buf.get(it) }
        val values = arrayOfNulls<Long>(SLOT_BYTES.size)
        for (i in 0 until slotCount) {
            val n = SLOT_BYTES[i]
            if (buf.remaining() < n) break
            var v = 0L
            for (k in 0 until n) v = v or (buf.u8().toLong() shl (8 * k))
            if (validData(header, i)) values[i] = v
        }
        return values
    }
}
