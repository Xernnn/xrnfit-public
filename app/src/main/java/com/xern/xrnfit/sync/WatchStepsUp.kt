package com.xern.xrnfit.sync

import android.content.Context
import android.util.Log
import com.xern.xrnfit.data.Hub
import com.xern.xrnfit.data.SessionStore
import com.xern.xrnfit.watch.WatchSteps
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "xrnfit-moments"

/**
 * The watch's own count of today's steps to the hub (POST api/health/live), so its day figure, and
 * the laptop's bar with it, is never fewer than the watch's either, before an upload has carried
 * the minutes it came from. The count is a floor for the day, not a record: it has no time of day,
 * and the file's records replace nothing of it.
 */
object WatchStepsUp {
    private val lock = Mutex()

    /**
     * What a watch round sends waits this long after the last count sent: a round every 20 minutes
     * of a walk would otherwise wake the phone's mobile radio each time. The uploads' own runs
     * ([Moments]) send it whenever it's new, as they're on the network anyway.
     */
    const val SPACED_MS = 30 * 60_000L

    suspend fun send(context: Context, spacedMs: Long = 0L) = lock.withLock {
        withContext(Dispatchers.IO) {
            val store = TodayStore(context)
            val due = watchStepsDue(store.load(), LocalDate.now(), spacedMs) ?: return@withContext
            val session = SessionStore(context).load() ?: return@withContext
            runCatching { Hub(session.address, session.cookie, session.token).post("api/health/live", liveBody(due)) }
                .onSuccess { store.update { it.copy(watchSent = due) } }
                .onFailure { Log.i(TAG, "watch steps not sent: ${it.javaClass.simpleName}") }
        }
    }
}

/**
 * The watch's count of [today] when the hub hasn't had it, or had less; else null. With [spacedMs],
 * a count read within that of the one sent last today waits too; the day's first never does.
 */
internal fun watchStepsDue(state: TodayState, today: LocalDate, spacedMs: Long = 0L): WatchSteps? {
    val now = state.watch?.takeIf { it.epochDay == today.toEpochDay() && it.steps > 0 } ?: return null
    val sent = state.watchSent?.takeIf { it.epochDay == now.epochDay } ?: return now
    return now.takeIf { it.steps > sent.steps && it.at - sent.at >= spacedMs }
}

internal fun liveBody(s: WatchSteps): String = """{"day":"${LocalDate.ofEpochDay(s.epochDay)}","steps":${s.steps},"at":${s.at}}"""
