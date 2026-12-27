package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.activity.Parsed
import java.time.LocalDate

/**
 * The watch's own count of a day's steps, from its minute files (type 0/0/0). The watch lists the
 * day's file while it's still open, growing a minute at a time, so every round's fetch has the
 * count so far; a restart closes one file and opens the next, so a day is the sum of its files.
 * (Its live stats, 8/47, count only from when they're started: they said 0
 * while the day's open file held steps.)
 */
internal object DaySteps {
    /** A round this soon after one whose day count rose by [WALKING] steps or more. */
    const val WALKING_EVERY_MS = 20 * 60_000L
    const val WALKING = 100

    /** What a day summary's name holds where a minute file's holds `_00_00_00_`. */
    const val SUMMARIES = "_00_00_01_"

    /**
     * Kept files' [names] that may hold minutes of today: minute files ([kind]; [SUMMARIES] for the
     * day summaries) begun within the last day and a half.
     */
    fun recent(names: List<String>, nowS: Long, kind: String = "_00_00_00_"): List<String> = names.filter { n ->
        kind in n && n.substringBefore('_').toLongOrNull()?.let { it in nowS - 36 * 3_600L..nowS + 2 * 3_600L } == true
    }

    /** The steps of [files]' minutes that fall on [day], each in its file's own zone. */
    fun of(files: List<Parsed>, day: LocalDate): Int = files.filterIsInstance<Parsed.Minutes>().sumOf { p ->
        p.samples.filter { Math.floorDiv(it.at + p.id.tzQuarters * 900L, 86_400L) == day.toEpochDay() }.sumOf { it.steps }
    }

    /**
     * How long until the next round: [WALKING_EVERY_MS] while the day's count climbs (from [before]
     * to [now], both of [day]'s), else [every]. A walk shows within 20 minutes; a night or a desk
     * costs no more than it did, a round an hour.
     */
    fun nextRoundIn(before: Pair<LocalDate, Int>?, day: LocalDate, now: Int, every: Long): Long =
        if (before != null && before.first == day && now - before.second >= WALKING) WALKING_EVERY_MS else every
}
