/*
 * Ported from Gadgetbridge's SleepSessionProvider.kt sanitizeStages and the query in its
 * XiaomiSleepSessionProvider.kt (AGPL-3.0, https://codeberg.org/Freeyourgadget/Gadgetbridge,
 * commit 3c30da0). Differs: stages that aren't sleep (GB's UNKNOWN: "not sleep" and N/A) are
 * cleaned up with the rest, so they still end the stage before them, and are then left out
 * instead of kept as UNKNOWN spans.
 */
package com.xern.xrnfit.watch.activity

enum class SleepStage { AWAKE, LIGHT, DEEP, REM }

/** Epoch seconds. */
data class StageSpan(val start: Long, val end: Long, val stage: SleepStage)

data class Night(val bedTime: Long, val wakeTime: Long, val stages: List<StageSpan>, val heartRate: List<Pair<Long, Int>>, val awake: Boolean)

/** A stage change as the watch reports it: from [at] (epoch seconds) on, the stage is [stage]; null is not sleep or unknown. */
internal data class StagePoint(val at: Long, val stage: SleepStage?)

/** GB's stage codes, which the sleep stages file stores as they are and decodeStage produces. */
internal fun gbStage(code: Int): SleepStage? = when (code) {
    2 -> SleepStage.DEEP
    3 -> SleepStage.LIGHT
    4 -> SleepStage.REM
    5 -> SleepStage.AWAKE
    else -> null // 0 not sleep, 1 N/A
}

/**
 * Turns stage changes into spans: each stage ends where the next starts and the last at
 * [wakeTime]; a gap between [bedTime] and the first change is light sleep; touching spans of the
 * same stage merge. With no changes at all the whole night is light sleep, as in GB.
 */
internal fun stageSpans(points: List<StagePoint>, bedTime: Long, wakeTime: Long): List<StageSpan> {
    if (wakeTime <= bedTime) return emptyList()
    // GB only reads back the stages stored between bed and wake time, oldest first.
    val stages = points.filter { it.at in bedTime..wakeTime }.sortedBy { it.at }

    class Span(val stage: SleepStage?, val start: Long, val end: Long)
    val spans = ArrayList<Span>(stages.size + 1)
    val first = stages.firstOrNull()?.at
    if (first != null && first > bedTime) spans += Span(SleepStage.LIGHT, bedTime, first)
    for ((i, point) in stages.withIndex()) {
        val end = if (i < stages.lastIndex) stages[i + 1].at else wakeTime
        val start = maxOf(point.at, spans.lastOrNull()?.end ?: point.at)
        if (start >= end) continue
        val last = spans.lastOrNull()
        if (last != null && last.stage == point.stage && last.end == start) {
            spans[spans.lastIndex] = Span(point.stage, last.start, end)
        } else {
            spans += Span(point.stage, start, end)
        }
    }
    if (spans.isEmpty()) spans += Span(SleepStage.LIGHT, bedTime, wakeTime)
    return spans.mapNotNull { s -> s.stage?.let { StageSpan(s.start, s.end, it) } }
}
