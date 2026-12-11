package com.xern.xrnfit.watch

/**
 * When the hourly round's alarm should ring, [since] ms after the last round ended; null when the
 * round is due now.
 *
 * A coroutine's delay doesn't count the phone's deep sleep, so at night the hourly round came after
 * 1.5 to 2.3 hours; an alarm on Android's elapsed-realtime clock does count it. It's inexact (no
 * exact-alarm permission), and Android may deliver an inexact alarm up to 75% of its lead late: it
 * wakes a sleeping phone for it only at the end of that window. So the alarm is set for the time
 * that, delivered as late as allowed, is still the hour. On a phone that's awake it comes at its
 * start, too early: then it's set again for the rest, until the round is within [slack] of due.
 */
internal fun hourAlarmIn(since: Long, every: Long = HOUR_MS, slack: Long = HOUR_SLACK_MS): Long? {
    val rest = every - since
    if (rest <= slack) return null
    // Delivered as late as Android may (75% of the lead after it), it still rings at [every].
    return rest * 4 / 7
}

internal const val HOUR_MS = 60 * 60_000L
internal const val HOUR_SLACK_MS = 5 * 60_000L
