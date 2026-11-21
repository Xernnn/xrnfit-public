/*
 * Ported from Gadgetbridge's SleepStagesParser.java (AGPL-3.0,
 * https://codeberg.org/Freeyourgadget/Gadgetbridge, commit 3c30da0). Differs: a file with no sleep
 * in it (bed time, wake time or duration 0, which GB quietly skips) is Unsupported with that
 * reason; a cut-short last stage change is dropped instead of failing the file; the stage-minute
 * totals are read and dropped, since the spans give them.
 */
package com.xern.xrnfit.watch.activity

internal object SleepStages {
    fun parse(id: FileId, file: ByteArray): Parsed {
        if (id.version != 2) return Parsed.Unsupported(id, "sleep stages version ${id.version} is unknown")
        val buf = body(file)
        buf.skip(7) // unknown; the first two bytes are always ff ff (GB)
        val sleepMinutes = buf.short.toInt()
        val bedTime = buf.u32() // when the watch counts real sleep from; can be after the first change
        val wakeTime = buf.u32()
        buf.skip(3) // unknown
        buf.skip(8) // u16 minutes of deep, light, REM and awake
        if (bedTime == 0L || wakeTime == 0L || sleepMinutes == 0) {
            return Parsed.Unsupported(id, "sleep stages file holds no sleep")
        }
        buf.get() // unknown

        // u32 time of the change, u8 stage in GB's codes: 2 deep, 3 light, 4 REM, 5 awake.
        val points = ArrayList<StagePoint>()
        while (buf.remaining() >= 5) points += StagePoint(buf.u32(), gbStage(buf.u8()))
        return Parsed.Sleep(id, Night(bedTime, wakeTime, stageSpans(points, bedTime, wakeTime), emptyList(), awake = false))
    }
}
