/*
 * The phone's notifications on the watch, after Gadgetbridge's NotificationListener and
 * XiaomiNotificationService (AGPL-3.0, commit 3c30da0), with Gadgetbridge's default rules and only
 * a switch for each app and each of its kinds ([NoteKinds]): no ongoing, silent, media or
 * group-summary notifications, none of xrnfit's own, no repeats, and nothing while the phone's
 * screen is on (it's in your hand).
 * A notification removed on the phone goes from the watch too, and one dismissed on the watch goes
 * from the phone; "Open on phone" on the watch opens it. While the watch is away the last few wait
 * for it ([Outbox]).
 */
package com.xern.xrnfit.watch

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.xern.xrnfit.watch.proto.WatchNotification
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

private const val TAG = "xrnfit-watch"

/** What decides whether a notification goes to the watch; [worthSending] is the rule. */
data class NoteFacts(
    val packageName: String,
    val own: Boolean,
    val ongoing: Boolean,
    val groupSummary: Boolean,
    val localOnly: Boolean,
    val importance: Int,
    val media: Boolean,
    val screenOn: Boolean,
    val whenMs: Long,
    val lastWhenMs: Long?,
    val hasText: Boolean,
    /** Switched off on the Watch page, the app or this kind of its notifications, or not switched on while only picked apps go ([kindMuted]). */
    val muted: Boolean = false,
)

/** Packages whose notifications are the phone's own business: system UI, and dialers (calls go separately). */
private val SKIPPED = setOf("android", "com.android.systemui", "com.android.dialer", "com.google.android.dialer", "com.android.incallui")

fun worthSending(f: NoteFacts): Boolean =
    !f.own && !f.muted && f.packageName !in SKIPPED && !f.ongoing && !f.groupSummary && !f.localOnly && !f.media && !f.screenOn &&
        f.importance >= NotificationManager.IMPORTANCE_DEFAULT && f.hasText && (f.lastWhenMs == null || f.whenMs > f.lastWhenMs)

/**
 * The Watch page's switches for apps: [muted] switched off, [picked] switched on. Every app goes to
 * the watch until switched off; with [pickedOnly] ("Only apps I pick") only the ones switched on go.
 */
data class AppSwitches(val muted: Set<String> = emptySet(), val picked: Set<String> = emptySet(), val pickedOnly: Boolean = false) {
    /** Whether [pkg]'s notifications go to the watch. */
    fun on(pkg: String): Boolean = if (pickedOnly) pkg in picked else pkg !in muted

    /** [pkg] switched [on] on the Watch page. */
    fun set(pkg: String, on: Boolean): AppSwitches =
        if (on) copy(muted = muted - pkg, picked = picked + pkg) else copy(muted = muted + pkg, picked = picked - pkg)

    /** "Only apps I pick" switched to [only]: every app in [listed] keeps the switch it showed, and only a new app's changes. */
    fun pickedOnly(only: Boolean, listed: Collection<String>): AppSwitches =
        if (only == pickedOnly) this else listed.fold(this) { s, pkg -> s.set(pkg, on(pkg)) }.copy(pickedOnly = only)

    /** The apps whose switch isn't what a new app gets: listed on the Watch page even when they haven't notified lately. */
    val apart: Set<String> get() = if (pickedOnly) picked else muted
}

/**
 * A notification kept off the watch only because its app isn't picked: the app goes on the Watch
 * page's list, so it can be switched on. The phone being in hand doesn't matter for that.
 */
fun waitsForPick(f: NoteFacts, switches: AppSwitches): Boolean =
    switches.pickedOnly && !switches.on(f.packageName) && worthSending(f.copy(muted = false, screenOn = false))

/** The watch's timestamp format: local time, yyyyMMdd'T'HHmmss. */
fun watchTime(ms: Long): String = SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.ROOT).format(Date(ms))

/**
 * How "Open on phone" lends xrnfit's right to start activities from the background (a companion
 * app's) to the notification's PendingIntent. Android 16 split the old ALLOWED in two:
 * ALLOW_IF_VISIBLE, which never applies here because xrnfit isn't on screen when the watch asks,
 * and ALLOW_ALWAYS, the mode meant for companion apps answering their device. 14 and 15 know only
 * ALLOWED.
 */
@SuppressLint("InlinedApi") // an int the compiler copies in, asked for only from 36
fun openOnPhoneStartMode(sdk: Int): Int =
    if (sdk >= 36) ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
    else @Suppress("DEPRECATION") ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED

/** Control characters make the watch show boxes; Gadgetbridge strips them too. */
fun clean(text: CharSequence?): String = text?.toString()?.filter { it == '\n' || !it.isISOControl() }?.trim().orEmpty()

/**
 * The phone's notifications on the watch, by the number the watch knows each by: its key, to take it
 * back, and what tapping it on the phone does ([T], a PendingIntent). Bounded: the oldest are
 * forgotten, though a key keeps its number until the phone removes it. The listener changes this on
 * the main thread and the watch's link on its own, so every change holds one lock.
 */
internal class OnWatch<T>(private val nextId: () -> Int, private val max: Int = 128) {
    private class Note<T>(val key: String, val open: T?)

    /** Not the whole StatusBarNotification, whose extras can hold large icons and pictures. */
    private val byId = object : LinkedHashMap<Int, Note<T>>(64, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Note<T>>?) = size > max
    }
    private val idByKey = HashMap<String, Int>()

    /** A notification going to the watch: the number it went with before, or a new one. */
    @Synchronized
    fun sent(key: String, open: T?): Int {
        val id = idByKey[key] ?: nextId().also { idByKey[key] = it }
        byId[id] = Note(key, open)
        return id
    }

    /** Removed on the phone: the number to take off the watch, or null when it never went there. */
    @Synchronized
    fun removedOnPhone(key: String): Int? = idByKey.remove(key)?.also { byId.remove(it) }

    /** Dismissed on the watch: the key to cancel on the phone, or null when it's forgotten. */
    @Synchronized
    fun dismissedOnWatch(id: Int): String? = byId.remove(id)?.key?.also { idByKey.remove(it) }

    /** What tapping notification [id] on the phone does. */
    @Synchronized
    fun opener(id: Int): T? = byId[id]?.open
}

class WatchNotifications : NotificationListenerService() {
    /** On the main thread when posted or removed, on the watch link's when dismissed there. */
    private val onWatch = OnWatch<PendingIntent>({ nextId.incrementAndGet() })

    /** The apps whose notifications went to the watch lately: it asks for icons by package, sometimes cut short. */
    private val recentPackages = ArrayDeque<String>()
    private val lastWhen = HashMap<String, Long>()

    /** Kinds seen, and apps seen but not picked, written one at a time off the main thread; the service counts what reaches the watch. */
    private val disk = Executors.newSingleThreadExecutor()

    override fun onListenerConnected() {
        instance = this
    }

    override fun onListenerDisconnected() {
        instance = null
    }

    override fun onDestroy() {
        disk.shutdown()
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        val prefs = WatchPrefs(this)
        // Not only while connected: one that comes while the watch is away waits for it ([Outbox]).
        if (!prefs.notifications || !prefs.ready) {
            Log.d(TAG, "not for the watch: ${sbn.packageName} (switched off or no watch)")
            return
        }
        val n = sbn.notification
        val extras = n.extras
        val title = clean(extras.getCharSequence(Notification.EXTRA_TITLE))
        val body = clean(extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
        val switches = prefs.switches
        val ranking = Ranking()
        val ranked = currentRanking?.getRanking(sbn.key, ranking) == true
        val importance = if (ranked) ranking.importance else NotificationManager.IMPORTANCE_DEFAULT
        val seen = NoteFacts(
            packageName = sbn.packageName,
            own = sbn.packageName == packageName,
            ongoing = sbn.isOngoing || n.flags and Notification.FLAG_FOREGROUND_SERVICE != 0,
            groupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            localOnly = n.flags and Notification.FLAG_LOCAL_ONLY != 0,
            importance = importance,
            media = n.category == Notification.CATEGORY_TRANSPORT || extras.containsKey(Notification.EXTRA_MEDIA_SESSION),
            screenOn = getSystemService(PowerManager::class.java)?.isInteractive == true,
            whenMs = n.`when`,
            lastWhenMs = lastWhen[sbn.packageName],
            hasText = title.isNotEmpty() || body.isNotEmpty(),
        )
        // Ongoing ones update every second: their kind isn't looked up.
        val channel = if (ranked) ranking.channel else null
        val kind = if (showsKind(seen)) kindOf(channel?.id ?: n.channelId, channel?.name, channel?.parentChannelId) else null
        val kinds = if (kind != null) prefs.kinds else NoteKinds()
        val facts = seen.copy(muted = kindMuted(seen, switches, kinds, kind?.id))
        if (kind != null) sawKind(sbn, kind, kinds)
        if (!worthSending(facts)) {
            if (waitsForPick(facts, switches)) onDisk(sbn.packageName) { it.sawUnpicked(sbn.packageName) }
            // Ongoing ones update every second (a VPN's, music's): not worth a line each.
            if (!facts.ongoing) Log.d(TAG, "not for the watch: ${sbn.packageName} $facts")
            return
        }
        lastWhen[sbn.packageName] = n.`when`
        synchronized(recentPackages) {
            recentPackages.remove(sbn.packageName)
            recentPackages.addFirst(sbn.packageName)
            while (recentPackages.size > 32) recentPackages.removeLast()
        }
        val id = onWatch.sent(sbn.key, n.contentIntent)
        val app = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrNull()
        WatchBus.post(
            ToWatch.Notify(
                WatchNotification(
                    id = id,
                    packageName = sbn.packageName,
                    appName = app ?: sbn.packageName,
                    title = title.ifEmpty { app.orEmpty() },
                    body = body,
                    timestamp = watchTime(n.`when`.takeIf { it > 0 } ?: System.currentTimeMillis()),
                    key = sbn.key,
                ),
            ),
        )
    }

    /** Keeps [kind] for the Watch page's list when it's new there or has a new name. */
    private fun sawKind(sbn: StatusBarNotification, kind: SeenKind, kinds: NoteKinds) {
        val known = kinds.of(sbn.packageName).firstOrNull { it.id == kind.id }
        if (known != null && (kind.name == null && known.name != null || kind.name != null && kind.name == known.name)) return
        onDisk(sbn.packageName) { it.sawKind(sbn.packageName, kind.id, kind.name ?: channelName(sbn, kind.id)) }
    }

    /** The name of a conversation's parent channel, which Android tells a companion app; null when it won't. */
    private fun channelName(sbn: StatusBarNotification, id: String): String? =
        runCatching { getNotificationChannels(sbn.packageName, sbn.user).firstOrNull { it.id == id } }.getOrNull()
            ?.let { kindOf(id, it.name, null)?.name }

    /** What the Watch page lists of [packageName], written off the main thread. */
    private fun onDisk(packageName: String, write: (WatchPrefs) -> Unit) {
        runCatching {
            disk.execute {
                runCatching { write(WatchPrefs(this)) }.onFailure { Log.w(TAG, "can't list $packageName: ${it.javaClass.simpleName}") }
            }
        }.onFailure { Log.d(TAG, "the listener is going: ${it.javaClass.simpleName}") }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        val id = onWatch.removedOnPhone(sbn.key) ?: return
        WatchBus.post(ToWatch.Dismiss(id, sbn.packageName, sbn.key))
    }

    /** The installed app the watch means by [name], which it may have cut short. */
    fun packageFor(name: String): String? {
        val installed = { p: String -> runCatching { packageManager.getApplicationInfo(p, 0) }.isSuccess }
        if (installed(name)) return name
        return synchronized(recentPackages) { recentPackages.firstOrNull { it.startsWith(name) } }
    }

    /** Dismissed on the watch: dismiss it on the phone too. */
    fun dismissedOnWatch(id: Int) {
        val key = onWatch.dismissedOnWatch(id) ?: return
        runCatching { cancelNotification(key) }.onFailure { Log.i(TAG, "can't take the notification off the phone: ${it.javaClass.simpleName}") }
    }

    /** "Open on phone" on the watch: what tapping it on the phone does. */
    fun openedOnWatch(id: Int) {
        val intent = onWatch.opener(id) ?: return
        try {
            val options = ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(openOnPhoneStartMode(Build.VERSION.SDK_INT))
            intent.send(this, 0, null, null, null, null, options.toBundle())
        } catch (e: PendingIntent.CanceledException) {
            Log.i(TAG, "the notification's app took it back")
        }
    }

    companion object {
        @Volatile var instance: WatchNotifications? = null
            private set

        /** The watch knows notifications by a number; Gadgetbridge counts up from the time in seconds. */
        private val nextId = AtomicInteger((System.currentTimeMillis() / 1000).toInt())

        fun allowed(context: Context): Boolean =
            context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

        fun settings(context: Context): Intent =
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(context, WatchNotifications::class.java).flattenToString())
    }
}
