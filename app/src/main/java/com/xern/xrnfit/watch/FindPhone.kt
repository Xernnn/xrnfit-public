/*
 * "Find phone" on the watch, after Gadgetbridge's XiaomiSystemService (AGPL-3.0, commit 73640f9,
 * CMD_FIND_PHONE): the watch asks the phone to ring (2/17, findDevice 0) and to stop (findDevice 1),
 * and is told when the phone was found. The phone rings as an alarm does, so silent mode doesn't
 * keep it quiet, at the alarm volume's loudest; the volume is put back after.
 */
package com.xern.xrnfit.watch

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.xern.xrnfit.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val TAG = "xrnfit-watch"

/**
 * One ring at a time: from the watch's asking until it says stop, a tap on the phone, or [forMs]
 * later. [found] tells the watch, unless it was the watch that stopped it.
 */
internal class FindPhone(
    private val scope: CoroutineScope,
    private val ringer: Ringer,
    private val forMs: Long = RING_MS,
    private val found: () -> Unit,
) {
    interface Ringer {
        fun start()
        fun stop()
    }

    private var ring: Job? = null

    /** The watch asked. Asked again while it rings, the minute isn't begun anew. */
    @Synchronized
    fun start() {
        if (ring != null) return
        ringer.start()
        ring = scope.launch {
            delay(forMs)
            stop(byWatch = false)
        }
    }

    @Synchronized
    fun stop(byWatch: Boolean) {
        val going = ring ?: return
        ring = null
        going.cancel()
        ringer.stop()
        if (!byWatch) found()
    }

    companion object {
        const val RING_MS = 60_000L
    }
}

/** The alarm sound over and over, and a notification whose tap ([stop]) ends it. */
internal class AlarmRinger(private val context: Context, private val stop: PendingIntent) : FindPhone.Ringer {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val prefs = context.getSharedPreferences("find-phone", Context.MODE_PRIVATE)
    private var player: MediaPlayer? = null
    private var tone: ToneGenerator? = null

    override fun start() {
        loudest()
        player = listOf(RingtoneManager.TYPE_ALARM, RingtoneManager.TYPE_RINGTONE, RingtoneManager.TYPE_NOTIFICATION).firstNotNullOfOrNull(::play)
        if (player == null) {
            // No sound of the phone's can be played: the plain ring needs no file.
            tone = runCatching { ToneGenerator(AudioManager.STREAM_ALARM, ToneGenerator.MAX_VOLUME).apply { startTone(ToneGenerator.TONE_SUP_RINGTONE) } }
                .onFailure { Log.w(TAG, "find phone: no sound: ${it.javaClass.simpleName}") }
                .getOrNull()
        }
        show()
    }

    override fun stop() {
        player?.let { p -> runCatching { p.stop() }.onFailure { Log.d(TAG, "find phone: ${it.javaClass.simpleName}") } }
        player?.release()
        player = null
        tone?.release()
        tone = null
        volumeBack()
        NotificationManagerCompat.from(context).cancel(NOTE)
    }

    private fun play(type: Int): MediaPlayer? {
        val sound = RingtoneManager.getDefaultUri(type) ?: return null
        val p = MediaPlayer()
        return runCatching {
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            p.setDataSource(context, sound)
            p.isLooping = true
            p.prepare()
            p.start()
            p
        }.onFailure {
            Log.i(TAG, "find phone: sound $type not played: ${it.javaClass.simpleName}")
            p.release()
        }.getOrNull()
    }

    private fun loudest() {
        runCatching {
            val was = audio.getStreamVolume(AudioManager.STREAM_ALARM)
            val most = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            if (was == most) return
            prefs.edit().putInt(VOLUME, was).commit()
            audio.setStreamVolume(AudioManager.STREAM_ALARM, most, 0)
        }.onFailure { Log.i(TAG, "find phone: the volume stays: ${it.javaClass.simpleName}") }
    }

    /** The alarm volume as it was, unless it was changed meanwhile; also as the service starts, when the app was stopped mid-ring. */
    fun volumeBack() {
        val was = prefs.getInt(VOLUME, -1)
        if (was < 0) return
        prefs.edit().remove(VOLUME).commit()
        runCatching {
            if (audio.getStreamVolume(AudioManager.STREAM_ALARM) == audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)) audio.setStreamVolume(AudioManager.STREAM_ALARM, was, 0)
        }.onFailure { Log.w(TAG, "find phone: can't put the volume back: ${it.javaClass.simpleName}") }
    }

    private fun show() {
        // Android drops a note without POST_NOTIFICATIONS; checked here so lint sees the check.
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val notes = NotificationManagerCompat.from(context)
        // High, so it comes down over whatever is on screen; its sound is the ring's own.
        notes.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH).setName("Find phone").setSound(null, null).build(),
        )
        val note = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("Find phone")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setContentIntent(stop)
            .setDeleteIntent(stop)
            .addAction(0, "Stop", stop)
            .setTimeoutAfter(FindPhone.RING_MS)
            .build()
        runCatching { notes.notify(NOTE, note) }.onFailure { Log.w(TAG, "find phone: no notification: ${it.javaClass.simpleName}") }
    }

    private companion object {
        const val CHANNEL = "find-phone"
        const val NOTE = 21
        const val VOLUME = "alarmVolume"
    }
}
