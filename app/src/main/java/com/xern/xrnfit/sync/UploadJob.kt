package com.xern.xrnfit.sync

import android.Manifest
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.xern.xrnfit.R
import com.xern.xrnfit.data.AppUpdater
import com.xern.xrnfit.data.SessionStore
import com.xern.xrnfit.watch.WatchRevive
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private const val HOURLY = 1
private const val NOW = 2
private const val EVERY_MS = 60 * 60_000L
private const val WINDOW_MS = 15 * 60_000L
private const val RETRY_AFTER_MS = 5 * 60_000L
private const val SIGNED_OUT = "signed-out"
private const val SIGN_IN_CHANNEL = "sign-in"
private const val TAG = "xrnfit-upload"

/**
 * Uploads every hour while the app is closed, and right after a weighing; then looks for a new build
 * on the hub (data/Updates.kt), which says so in a notification once it's downloaded and checked.
 * The hourly one also starts the watch's service again if HyperOS killed it ([WatchRevive]).
 *
 * JobScheduler rather than WorkManager, as in xrnhub: while the app's process is alive, even idle,
 * WorkManager runs due work inside it instead of as a job, and Android blocks the network for idle
 * apps, so the upload fails.
 */
class UploadJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = ConcurrentHashMap<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val now = params.jobId == NOW
        if (now) turns.began()
        running[params.jobId] = scope.launch {
            // HyperOS kills the watch's service with Autostart off, and nothing else brings it back.
            if (params.jobId == HOURLY) {
                runCatching { WatchRevive.check(this@UploadJob) }.onFailure { Log.w(TAG, "watch look failed: ${it.javaClass.simpleName}") }
            }
            var again: Boolean
            // Asked for while this one ran: once more here, since scheduling it would have stopped this one.
            do {
                again = upload(hourly = params.jobId == HOURLY)
            } while (now && !again && turns.next())
            if (now && again) turns.ended()
            jobFinished(params, again)
        }
        return true
    }

    /** One upload, then a look for a new build; true when it's worth trying again soon. */
    private suspend fun upload(hourly: Boolean): Boolean = try {
        val outcome = Uploader(this@UploadJob).run()
        Log.i(TAG, Uploader.describe(outcome))
        // Today as the hub now has it: the widgets, the watch's goal, and any record or recap due.
        // With nothing sent the hub's figures are as they were: the hourly one still brings the weather.
        if (outcome is Outcome.Done) {
            when {
                outcome.sent.any || Moments.due(this@UploadJob) -> Moments.run(this@UploadJob)
                hourly -> Moments.weather(this@UploadJob)
            }
        }
        if (outcome != Outcome.NotSignedIn && outcome != Outcome.LoginRefused) lookForUpdate()
        when (afterUpload(outcome)) {
            After.RETRY -> true
            After.DONE -> false
            After.STOP -> {
                stop(this@UploadJob)
                false
            }
            After.STOP_AND_TELL -> {
                signedOut(this@UploadJob)
                false
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "job stopped: ${e.javaClass.simpleName}")
        false
    }

    /** Its own failure is the update's: the upload's outcome still decides what the job does next. */
    private suspend fun lookForUpdate() {
        try {
            AppUpdater.of(this).checkIfDue()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "update look stopped: ${e.javaClass.simpleName}")
        }
    }

    override fun onStopJob(params: JobParameters): Boolean {
        if (params.jobId == NOW) turns.ended()
        running.remove(params.jobId)?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** What the job does after an upload. */
    enum class After { DONE, RETRY, STOP, STOP_AND_TELL }

    companion object {
        private val turns = NowTurns()

        /**
         * Only the upload that met the hub's refusal tells: once, silently. With no sign-in kept
         * (forgotten then, or signed out in Me) every later job only stops, so each watch round
         * doesn't post "Sign in again" anew.
         */
        fun afterUpload(outcome: Outcome): After = when (outcome) {
            Outcome.LoginRefused -> After.STOP_AND_TELL
            Outcome.NotSignedIn -> After.STOP
            is Outcome.Failed -> if (outcome.retry) After.RETRY else After.DONE
            else -> After.DONE
        }

        private fun jobs(context: Context) = context.getSystemService(JobScheduler::class.java)

        private fun job(context: Context, id: Int) =
            JobInfo.Builder(id, ComponentName(context, UploadJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(RETRY_AFTER_MS, JobInfo.BACKOFF_POLICY_LINEAR)

        /** Signing in starts it; scheduling it again would restart the hour every time the app opens. */
        fun start(context: Context) {
            if (jobs(context).getPendingJob(HOURLY) == null) {
                jobs(context).schedule(job(context, HOURLY).setPeriodic(EVERY_MS, WINDOW_MS).setPersisted(true).build())
            }
            NotificationManagerCompat.from(context).cancel(SIGNED_OUT, 1)
        }

        /**
         * Whether a watch round left anything for the hub: records Health Connect took
         * ([recordsWritten]), or stress records the hub doesn't have as they are ([stressUnsent]).
         * A round that brought nothing new (no file, or today's file again as it was) uploads nothing.
         */
        fun uploadAfterRound(recordsWritten: Int, stressUnsent: Int): Boolean = recordsWritten > 0 || stressUnsent > 0

        /** After a watch round that wrote [recordsWritten] records: an upload, when there's anything new for the hub. */
        fun afterRound(context: Context, recordsWritten: Int) {
            val stress = if (recordsWritten > 0) 0 else runCatching { Uploader(context).unsentStress() }.getOrDefault(1)
            if (uploadAfterRound(recordsWritten, stress)) now(context)
        }

        /** Not while signed out: nothing would go, and there's nothing new to say. While one runs, it goes again after. */
        fun now(context: Context) {
            if (!SessionStore(context).signedIn) return
            if (turns.ask()) jobs(context).schedule(job(context, NOW).build())
        }

        fun stop(context: Context) = jobs(context).cancelAll()

        private fun signedOut(context: Context) {
            stop(context)
            // Android drops a note without POST_NOTIFICATIONS; checked here so lint sees the check.
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            val notes = NotificationManagerCompat.from(context)
            if (!notes.areNotificationsEnabled()) return
            // The old channel rang; a channel's importance can't be lowered once it's made.
            notes.deleteNotificationChannel("account")
            notes.createNotificationChannel(
                NotificationChannelCompat.Builder(SIGN_IN_CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW).setName("Sign-in").build(),
            )
            val note = NotificationCompat.Builder(context, SIGN_IN_CHANNEL)
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("Sign in again")
                .setContentIntent(openApp(context))
                .setSilent(true)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .build()
            runCatching { notes.notify(SIGNED_OUT, 1, note) }
        }
    }
}

/**
 * The "now" upload's turns. JobScheduler stops a running job when one with its id is scheduled, so
 * asking while one runs doesn't schedule another: the running one goes once more when it's done.
 */
internal class NowTurns {
    private var running = false
    private var again = false

    /** An upload is asked for: true when a job must be scheduled for it. */
    @Synchronized
    fun ask(): Boolean {
        if (running) again = true
        return !running
    }

    /** The job started. */
    @Synchronized
    fun began() {
        running = true
        again = false
    }

    /** The job's upload is done: true to go once more (asked for meanwhile); false, and it's no longer running. */
    @Synchronized
    fun next(): Boolean {
        if (again) {
            again = false
            return true
        }
        running = false
        return false
    }

    /** It ended otherwise: stopped by Android, or due again later. */
    @Synchronized
    fun ended() {
        running = false
        again = false
    }
}

fun openApp(context: Context): PendingIntent {
    val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent()
    return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
}
