package com.xern.xrnfit.watch

import android.content.Context
import android.util.Log

/**
 * The hourly upload job's look at the watch's service: started again when HyperOS has killed it
 * (Autostart off, nothing else brings it back until the app is opened), a few times with growing
 * waits, then left alone until the app is opened.
 *
 * What lets a job in the background start a foreground service on Android 15: a companion-device
 * association, the scale's or the watch's ([WatchAssociation]). Android exempts an app with one that
 * holds REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND or REQUEST_COMPANION_RUN_IN_BACKGROUND
 * (ActiveServices, REASON_COMPANION_DEVICE_MANAGER). It needs the association only, not the device
 * nearby. Without one the start throws and counts as a try like any other. The watch's association
 * also brings the service back by itself when the watch comes near, without waiting for this job.
 *
 * [tries] are starts in a row that didn't hold: one that did is running at the next look, which
 * clears them. So a service HyperOS kills again each time is tried [MAX_TRIES] times, not every hour.
 */
internal data class Revival(val tries: Int = 0, val lastAt: Long = 0L) {
    enum class Do { NOTHING, START, WAIT, GIVEN_UP }

    /** What to do at [now] about a service that is [running] or not, the watch being set up ([wanted]); and what to keep. */
    fun next(wanted: Boolean, running: Boolean, now: Long): Pair<Do, Revival> = when {
        !wanted || running -> Do.NOTHING to Revival()
        tries >= MAX_TRIES -> Do.GIVEN_UP to this
        // A clock set back can't make it wait for ever.
        tries > 0 && now >= lastAt && now - lastAt < waitAfter(tries) - SLACK_MS -> Do.WAIT to this
        else -> Do.START to Revival(tries + 1, now)
    }

    companion object {
        const val MAX_TRIES = 4

        /** The hourly job's window: a job due in an hour may come this much early. */
        const val SLACK_MS = 15 * 60_000L

        /** After the first try an hour, then two, then four. */
        fun waitAfter(tries: Int): Long = HOUR_MS shl (tries - 1).coerceIn(0, 10)
    }
}

/** Where the [Revival] is kept between job runs; its own file, since the process is gone between them. */
internal object WatchRevive {
    private const val TAG = "xrnfit-watch"
    private const val TRIES = "tries"
    private const val LAST_AT = "lastAt"

    private fun prefs(context: Context) = context.getSharedPreferences("watch-revive", Context.MODE_PRIVATE)

    private fun read(context: Context) = prefs(context).let { Revival(it.getInt(TRIES, 0), it.getLong(LAST_AT, 0L)) }

    private fun keep(context: Context, r: Revival) {
        prefs(context).edit().putInt(TRIES, r.tries).putLong(LAST_AT, r.lastAt).apply()
    }

    /** From the hourly job: start the watch's service if it should run and doesn't. */
    fun check(context: Context, now: Long = System.currentTimeMillis()) {
        val (step, next) = read(context).next(WatchService.wanted(context), WatchService.running, now)
        keep(context, next)
        when (step) {
            Revival.Do.START -> {
                val asked = WatchService.start(context)
                Log.i(TAG, "service not running: start ${if (asked) "asked" else "refused"}, try ${next.tries} of ${Revival.MAX_TRIES}")
                val text = if (asked) "Link started again" else "Link start refused"
                val kind = if (asked) WatchEvent.Kind.CONNECTED else WatchEvent.Kind.AWAY
                runCatching { WatchLog(context).add(WatchEvent(now, kind, text, "${next.tries} of ${Revival.MAX_TRIES}")) }
                    .onFailure { Log.w(TAG, "can't write the Watch page's log: ${it.javaClass.simpleName}") }
            }
            Revival.Do.WAIT -> Log.i(TAG, "service not running: next try later")
            Revival.Do.GIVEN_UP -> Log.i(TAG, "service not running: left until the app is opened")
            Revival.Do.NOTHING -> Unit
        }
    }

    /** The app was opened: it starts the service itself, and the job may try again from scratch. */
    fun reset(context: Context) = keep(context, Revival())
}
