package com.xern.xrnfit.watch

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The watch service's waits between tries at the watch: the backoff after a lost link (up to 15
 * minutes) and the half hour before looking again at a permission, a pairing or a key.
 *
 * A coroutine's timer runs on the clock that stops while the phone is in deep sleep (as the hourly
 * round's did, [hourAlarmIn]), and the session's end takes down the hourly alarm, so with the watch
 * away and the screen off a 15-minute wait lasted until something else woke the phone. A wait over
 * [alarmFrom] also sets an [Alarm] on the clock that counts deep sleep, which ends it through the
 * same [wake] as Bluetooth coming on. Android keeps the phone awake for an alarm only while its
 * broadcast runs, so [rang] holds it awake ([Awake]) for up to [awakeMs], until the try that follows
 * has set the watch up or failed ([settled]).
 */
internal class RetryWait(
    private val wake: Channel<Unit>,
    private val alarm: Alarm,
    private val awake: Awake,
    private val alarmFrom: Long = ALARM_FROM_MS,
    private val awakeMs: Long = AWAKE_MS,
) {
    /** An alarm on the clock that counts deep sleep, ringing [rang]. */
    interface Alarm {
        fun set(inMs: Long)
        fun cancel()
    }

    /** A partial wake lock: held for at most the time given, released early by [release]. */
    interface Awake {
        fun hold(ms: Long)
        fun release()
    }

    /** Waits [ms], or until woken; null waits only for a wake (Bluetooth coming on). The try before it is over: the phone may sleep. */
    suspend fun wait(ms: Long?) {
        settled()
        if (ms == null) {
            wake.receive()
            return
        }
        val armed = ms > alarmFrom
        if (armed) alarm.set(ms)
        try {
            withTimeoutOrNull(ms) { wake.receive() }
        } finally {
            if (armed) alarm.cancel()
        }
    }

    /** The alarm rang: keep the phone awake for the try, which starts now. */
    fun rang() {
        awake.hold(awakeMs)
        wake.trySend(Unit)
    }

    /** The try has set the watch up, or failed: the phone may sleep again. */
    fun settled() = awake.release()

    companion object {
        /** Shorter waits, the backoff's first few, are left to the timer: the phone is likely awake. */
        const val ALARM_FROM_MS = 60_000L

        /** Enough to connect and set up; a try that takes longer has failed anyway. */
        const val AWAKE_MS = 60_000L
    }
}
