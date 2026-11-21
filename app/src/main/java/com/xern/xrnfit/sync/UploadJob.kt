package com.xern.xrnfit.sync

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.xern.xrnfit.R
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
private const val TAG = "xrnfit-upload"

/**
 * Uploads every hour while the app is closed, and right after a weighing.
 *
 * JobScheduler rather than WorkManager, as in xrnhub: while the app's process is alive, even idle,
 * WorkManager runs due work inside it instead of as a job, and Android blocks the network for idle
 * apps, so the upload fails.
 */
class UploadJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = ConcurrentHashMap<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        running[params.jobId] = scope.launch {
            val again = try {
                when (val outcome = Uploader(this@UploadJob).run()) {
                    Outcome.NotSignedIn -> {
                        signedOut(this@UploadJob)
                        false
                    }
                    is Outcome.Failed -> true
                    else -> {
                        Log.i(TAG, Uploader.describe(outcome))
                        false
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "job stopped: ${e.javaClass.simpleName}")
                false
            }
            jobFinished(params, again)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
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

        fun now(context: Context) {
            jobs(context).schedule(job(context, NOW).build())
        }

        fun stop(context: Context) = jobs(context).cancelAll()

        private fun signedOut(context: Context) {
            stop(context)
            val notes = NotificationManagerCompat.from(context)
            if (!notes.areNotificationsEnabled()) return
            notes.createNotificationChannel(
                NotificationChannelCompat.Builder("account", NotificationManagerCompat.IMPORTANCE_DEFAULT).setName("Sign-in").build(),
            )
            val note = NotificationCompat.Builder(context, "account")
                .setSmallIcon(R.drawable.ic_notify)
                .setContentTitle("Sign in to xrnfit again")
                .setContentText("Nothing goes to the hub until you do")
                .setContentIntent(openApp(context))
                .setAutoCancel(true)
                .build()
            runCatching { notes.notify(SIGNED_OUT, 1, note) }
        }
    }
}

fun openApp(context: Context): PendingIntent {
    val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent()
    return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
}
