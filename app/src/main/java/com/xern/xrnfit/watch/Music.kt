/*
 * The phone's music on the watch, after Gadgetbridge's XiaomiMusicService, MediaManager,
 * GBMusicControlReceiver, VolumeChangeReceiver and NotificationListener (AGPL-3.0,
 * https://codeberg.org/Freeyourgadget/Gadgetbridge, commit 3c30da0).
 *
 * The watch's music screen shows the title, artist, position and duration, playing or paused, and
 * the phone's media volume (18/1, [com.xern.xrnfit.watch.proto.Commands.music]). It asks with 18/0
 * when the screen opens, and the phone tells it again whenever that changes: a burst of changes
 * (a new track) as one message, and only a real change. Its buttons come as 18/2: play, pause,
 * previous and next go to the player's session, as Gadgetbridge's media control does; volume up
 * and down step the phone's media volume, and the new volume goes straight back.
 *
 * The player is read through the notification listener's access, as Gadgetbridge does: no other
 * permission. Where xrnfit differs from Gadgetbridge:
 * - it follows the session that's playing, not only the first one Android lists;
 * - the position is where the track is now, not where the player last reported it, so a position
 *   that only moved on with the music isn't a change;
 * - an unknown duration goes as 0, not -1;
 * - buffering, skipping and seeking count as playing, so the watch's button doesn't flicker;
 * - a volume button asking for the volume the phone already has changes nothing (Gadgetbridge
 *   lowers it).
 */
package com.xern.xrnfit.watch

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.xern.xrnfit.watch.proto.MediaKey
import com.xern.xrnfit.watch.proto.WatchMusic
import kotlin.math.abs
import kotlin.math.roundToInt

private const val TAG = "xrnfit-watch"

/** What the watch's play button should show for a player in [playbackState]; nothing without a track. */
fun musicState(playbackState: Int?, hasMetadata: Boolean): WatchMusic.State = when {
    playbackState == null || !hasMetadata -> WatchMusic.State.NOTHING
    playbackState in PLAYING_STATES -> WatchMusic.State.PLAYING
    else -> WatchMusic.State.PAUSED
}

private val PLAYING_STATES = setOf(
    PlaybackState.STATE_PLAYING,
    PlaybackState.STATE_BUFFERING,
    PlaybackState.STATE_CONNECTING,
    PlaybackState.STATE_FAST_FORWARDING,
    PlaybackState.STATE_REWINDING,
    PlaybackState.STATE_SKIPPING_TO_NEXT,
    PlaybackState.STATE_SKIPPING_TO_PREVIOUS,
    PlaybackState.STATE_SKIPPING_TO_QUEUE_ITEM,
)

/** Which of Android's active sessions (most important first) the watch follows: the first playing one, else the first. */
fun pickSession(playbackStates: List<Int?>): Int? {
    if (playbackStates.isEmpty()) return null
    val playing = playbackStates.indexOfFirst { it in PLAYING_STATES }
    return if (playing >= 0) playing else 0
}

/**
 * Where the track is now, in seconds: a player reports its position with the time it did
 * ([updatedAtMs], elapsed-realtime), and while playing it has moved on since at [speed].
 */
fun positionNow(positionMs: Long, updatedAtMs: Long, speed: Float, playing: Boolean, nowMs: Long, durationS: Int): Int {
    if (positionMs < 0) return 0
    val ms = if (playing && updatedAtMs > 0 && nowMs > updatedAtMs) positionMs + ((nowMs - updatedAtMs) * speed).toLong() else positionMs
    val s = (ms / 1000).toInt().coerceAtLeast(0)
    return if (durationS > 0) s.coerceAtMost(durationS) else s
}

/** The media volume as the watch shows it, 0-100, rounded as Gadgetbridge rounds it. */
fun volumePercent(level: Int, max: Int): Int = if (max <= 0) 0 else (100f * level / max).roundToInt().coerceIn(0, 100)

/**
 * A volume button: the watch sends the volume it wants; the phone steps one notch towards it
 * (+1 up, -1 down, 0 none). No volume on the message is 0, proto's default, as in Gadgetbridge.
 */
fun volumeStep(requested: Int?, current: Int): Int {
    val wanted = requested ?: 0
    return when {
        wanted > current -> 1
        wanted < current -> -1
        else -> 0
    }
}

/**
 * Whether [now] tells the watch something [sent] (sent [elapsedMs] ago) didn't. A playing track's
 * position moves on by itself, so only a jump of more than [SEEK_S] seconds from where it should be
 * counts, Gadgetbridge's tolerance (MusicStateSpec).
 */
fun musicChanged(sent: WatchMusic?, now: WatchMusic, elapsedMs: Long): Boolean {
    if (sent == null) return true
    if (sent.copy(positionS = 0) != now.copy(positionS = 0)) return true
    if (now.state == WatchMusic.State.NOTHING) return false
    val expected = sent.positionS + if (sent.state == WatchMusic.State.PLAYING) (elapsedMs / 1000).toInt() else 0
    val clamped = if (now.durationS > 0) expected.coerceAtMost(now.durationS) else expected
    return abs(now.positionS - clamped) > SEEK_S
}

private const val SEEK_S = 2

/**
 * What the watch was last told about music on this connection. [send] runs inside the lock, so two
 * senders (the watch's question, a change) can't overtake each other with older news.
 */
class MusicSent {
    private var last: WatchMusic? = null
    private var at = 0L

    /** Sends [now] when the watch [asked], or when it's a real change; returns whether it went. */
    @Synchronized
    fun offer(now: WatchMusic, atMs: Long, asked: Boolean, send: (WatchMusic) -> Unit): Boolean {
        if (!asked && !musicChanged(last, now, atMs - at)) return false
        send(now)
        last = now
        at = atMs
        return true
    }
}

/** The phone's side: the player now, its buttons, and word when either changes. */
class PhoneMusic(private val context: Context) {
    private val sessions: MediaSessionManager? = context.getSystemService(MediaSessionManager::class.java)
    private val audio: AudioManager? = context.getSystemService(AudioManager::class.java)

    /** getActiveSessions takes an enabled notification listener's name in place of a permission. */
    private val listener = ComponentName(context, WatchNotifications::class.java)
    private val main = Handler(Looper.getMainLooper())

    fun volume(): Int {
        val a = audio ?: return 0
        return volumePercent(a.getStreamVolume(AudioManager.STREAM_MUSIC), a.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
    }

    /** The players' sessions; none without notification access. */
    private fun active(): List<MediaController> =
        try {
            sessions?.getActiveSessions(listener).orEmpty()
        } catch (e: SecurityException) {
            emptyList()
        }

    /** The player the watch follows; with none active, the one a media button would reach (Gadgetbridge's fallback). */
    private fun controller(): MediaController? {
        val list = active()
        pickSession(list.map { runCatching { it.playbackState?.state }.getOrNull() })?.let { return list[it] }
        return runCatching { sessions?.mediaKeyEventSession?.let { MediaController(context, it) } }.getOrNull()
    }

    /** What the watch's music screen should show now. */
    fun now(): WatchMusic {
        val volume = volume()
        val nothing = WatchMusic(WatchMusic.State.NOTHING, volume)
        val c = controller() ?: return nothing
        val meta = runCatching { c.metadata }.getOrNull()
        val playback = runCatching { c.playbackState }.getOrNull()
        val state = musicState(playback?.state, meta != null)
        if (meta == null || playback == null || state == WatchMusic.State.NOTHING) return nothing
        val durationMs = meta.getLong(MediaMetadata.METADATA_KEY_DURATION)
        val durationS = if (durationMs > 0) (durationMs / 1000).toInt() else 0
        return WatchMusic(
            state = state,
            volume = volume,
            track = clean(meta.getString(MediaMetadata.METADATA_KEY_TITLE) ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)),
            artist = clean(
                meta.getString(MediaMetadata.METADATA_KEY_ARTIST)
                    ?: meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
                    ?: meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
            ),
            positionS = positionNow(
                playback.position,
                playback.lastPositionUpdateTime,
                playback.playbackSpeed,
                state == WatchMusic.State.PLAYING,
                SystemClock.elapsedRealtime(),
                durationS,
            ),
            durationS = durationS,
        )
    }

    /** A button on the watch; [requestedVolume] is what a volume button asks for. */
    fun press(key: MediaKey, requestedVolume: Int?) {
        if (key == MediaKey.VOLUME) {
            val step = volumeStep(requestedVolume, volume())
            if (step == 0) return
            val direction = if (step > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
            runCatching { audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, 0) }
                .onFailure { Log.i(TAG, "can't change the volume: ${it.javaClass.simpleName}") }
            return
        }
        val c = controller()
        if (c == null) {
            // No session to talk to: a media key, which Android hands to the player that last had one.
            val code = when (key) {
                MediaKey.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
                MediaKey.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
                MediaKey.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                MediaKey.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
                MediaKey.VOLUME -> return
            }
            val at = SystemClock.uptimeMillis()
            runCatching {
                audio?.dispatchMediaKeyEvent(KeyEvent(at, at, KeyEvent.ACTION_DOWN, code, 0))
                audio?.dispatchMediaKeyEvent(KeyEvent(at, at, KeyEvent.ACTION_UP, code, 0))
            }.onFailure { Log.i(TAG, "can't send the media key: ${it.javaClass.simpleName}") }
            return
        }
        runCatching {
            val t = c.transportControls
            when (key) {
                MediaKey.PLAY -> t.play()
                MediaKey.PAUSE -> t.pause()
                MediaKey.PREVIOUS -> t.skipToPrevious()
                MediaKey.NEXT -> t.skipToNext()
                MediaKey.VOLUME -> Unit
            }
        }.onFailure { Log.i(TAG, "the player took no ${key.name.lowercase()}: ${it.javaClass.simpleName}") }
    }

    /**
     * Calls [changed] whenever what [now] says may have changed: a player's state or track, players
     * coming and going, the media volume. Callbacks come on the main thread, so [changed] must be
     * quick. Returns the function that stops it.
     */
    fun listen(changed: () -> Unit): () -> Unit {
        val callback = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) = changed()

            override fun onMetadataChanged(metadata: MediaMetadata?) = changed()

            override fun onSessionDestroyed() = changed()
        }
        val followed = ArrayList<MediaController>()
        fun follow(list: List<MediaController>) = synchronized(followed) {
            followed.forEach { c -> runCatching { c.unregisterCallback(callback) }.onFailure { Log.d(TAG, "a player went already: ${it.javaClass.simpleName}") } }
            followed.clear()
            list.forEach { c -> if (runCatching { c.registerCallback(callback, main) }.isSuccess) followed += c }
        }
        val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { list ->
            follow(list.orEmpty())
            changed()
        }
        val listening = try {
            sessions?.addOnActiveSessionsChangedListener(sessionsChanged, listener, main)
            follow(active())
            sessions != null
        } catch (e: SecurityException) {
            // No notification access: the watch still gets an answer when it asks.
            Log.i(TAG, "music: no notification access, so no updates")
            false
        }
        val volumeChanged = object : BroadcastReceiver() {
            override fun onReceive(c: Context, intent: Intent) {
                if (intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1) == AudioManager.STREAM_MUSIC) changed()
            }
        }
        ContextCompat.registerReceiver(context, volumeChanged, IntentFilter(VOLUME_CHANGED_ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        return {
            runCatching { context.unregisterReceiver(volumeChanged) }.onFailure { Log.d(TAG, "volume: ${it.javaClass.simpleName}") }
            if (listening) {
                runCatching { sessions?.removeOnActiveSessionsChangedListener(sessionsChanged) }.onFailure { Log.d(TAG, "players: ${it.javaClass.simpleName}") }
            }
            follow(emptyList())
        }
    }

    private companion object {
        // AudioManager's own, hidden from apps; Gadgetbridge's VolumeChangeReceiver listens the same way.
        const val VOLUME_CHANGED_ACTION = "android.media.VOLUME_CHANGED_ACTION"
        const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
    }
}
