package com.xern.xrnfit.sync

import com.xern.xrnfit.health.PHONE_SOURCE
import com.xern.xrnfit.health.WATCH_SOURCE

/** One step record of Health Connect's: [source] by the hub's name for it, [origin] the package that wrote it. */
data class StepRow(val source: String, val origin: String, val start: Long, val end: Long, val steps: Long)

private const val QUARTER_MS = 15 * 60_000L
private val WATCHES = listOf(WATCH_SOURCE, "gadgetbridge")
private val CARRIED = WATCHES + PHONE_SOURCE

/**
 * A day's steps from the phone's own Health Connect, counted as the hub counts them (xrnhub
 * hublib/health.py, `winners`): for each quarter hour from [midnight] the source with more in it,
 * the watch or the phone, never the two added. The records are the ones the upload takes to the hub,
 * so the hub comes to the same figure once it has them; this is only sooner. A record belongs to the
 * day it starts on, and one across a quarter hour's edge is shared out by time. Null when neither
 * the watch nor the phone has a record that day: another app's steps are for the hub to weigh.
 */
fun countHere(rows: List<StepRow>, midnight: Long, nextMidnight: Long): Double? {
    val ofDay = rows.filter { it.source in CARRIED && it.start in midnight until nextMidnight && it.steps >= 0 }
    if (ofDay.isEmpty()) return null
    val sums = HashMap<Pair<Long, String>, Double>()
    for ((source, own) in ofDay.groupBy { it.source }) {
        // The phone's counter changes its package with Health Connect's updates: a record under two of them is one.
        val once = if (own.distinctBy { it.origin }.size > 1) own.distinctBy { Triple(it.start, it.end, it.steps) } else own
        for (r in once) {
            val end = maxOf(r.end, r.start + 1)
            var lo = midnight + (r.start - midnight) / QUARTER_MS * QUARTER_MS
            while (lo < end) {
                val part = minOf(end, lo + QUARTER_MS) - maxOf(r.start, lo)
                sums.merge(lo to source, r.steps.toDouble() * part / (end - r.start), Double::plus)
                lo += QUARTER_MS
            }
        }
    }
    return sums.entries.groupBy({ it.key.first }, { it.value }).values.sumOf { it.max() }
}
