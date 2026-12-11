package com.xern.xrnfit.watch

import android.content.Context
import android.util.AtomicFile
import com.xern.xrnfit.data.Sealed
import com.xern.xrnfit.data.fileLock
import com.xern.xrnfit.watch.activity.FileId
import com.xern.xrnfit.watch.link.WatchCrypto
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.time.LocalDate

/** The watch's settings: which one, its auth key (sealed by the keystore), and what to do with it. */
class WatchPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("watch", Context.MODE_PRIVATE)

    var address: String?
        get() = prefs.getString("address", null)
        set(value) = prefs.edit().putString("address", value).apply()

    var name: String?
        get() = prefs.getString("name", null)
        set(value) = prefs.edit().putString("name", value).apply()

    /** The 16-byte auth key, or null when it isn't set or can't be opened. */
    fun key(): ByteArray? = prefs.getString("key", null)?.let { runCatching { WatchCrypto.parseKey(Sealed.open(it)) }.getOrNull() }

    /** Keeps [hex] if it's a valid key. */
    fun setKey(hex: String): Boolean {
        if (WatchCrypto.parseKey(hex) == null) return false
        prefs.edit().putString("key", Sealed.seal(hex.trim())).apply()
        return true
    }

    val ready: Boolean get() = address != null && prefs.contains("key")

    /** How often the watch measures heart rate: null = leave it as it is, -1 = off, 0 = smart, else minutes. */
    var heartRateEvery: Int?
        get() = prefs.getInt("heartRateEvery", UNSET).takeIf { it != UNSET }
        set(value) = prefs.edit().putInt("heartRateEvery", value ?: UNSET).apply()

    /** Advanced sleep monitoring on the watch: null = leave it as it is. */
    var advancedSleep: Boolean?
        get() = prefs.getInt("advancedSleep", UNSET).takeIf { it != UNSET }?.let { it == 1 }
        set(value) = prefs.edit().putInt("advancedSleep", value?.let { if (it) 1 else 0 } ?: UNSET).apply()

    /** The high heart-rate alert in beats a minute: null = leave it as it is, 0 = off. */
    var alertHigh: Int?
        get() = prefs.getInt("alertHigh", UNSET).takeIf { it != UNSET }
        set(value) = prefs.edit().putInt("alertHigh", value ?: UNSET).apply()

    /** The low heart-rate alert in beats a minute: null = leave it as it is, 0 = off. */
    var alertLow: Int?
        get() = prefs.getInt("alertLow", UNSET).takeIf { it != UNSET }
        set(value) = prefs.edit().putInt("alertLow", value ?: UNSET).apply()

    /** The watch's SpO2 measuring: null = leave it as it is, else Spo2Config's OFF, SLEEP or ALL_DAY. */
    var spo2Mode: Int?
        get() = prefs.getInt("spo2Mode", UNSET).takeIf { it != UNSET }
        set(value) = prefs.edit().putInt("spo2Mode", value ?: UNSET).apply()

    /** The watch's all-day stress tracking: null = leave it as it is. */
    var stressAllDay: Boolean?
        get() = prefs.getInt("stressAllDay", UNSET).takeIf { it != UNSET }?.let { it == 1 }
        set(value) = prefs.edit().putInt("stressAllDay", value?.let { if (it) 1 else 0 } ?: UNSET).apply()

    /** Alarm changes made on the Watch page that the watch hasn't been sent yet; null when there are none. */
    val alarmEdits: AlarmEdits?
        get() = prefs.getString("alarmEdits", null)?.let { runCatching { com.xern.xrnfit.data.docJson.decodeFromString(AlarmEdits.serializer(), it) }.getOrNull() }

    @Synchronized
    fun setAlarmEdits(edits: AlarmEdits) {
        prefs.edit().putString("alarmEdits", com.xern.xrnfit.data.docJson.encodeToString(AlarmEdits.serializer(), edits)).apply()
    }

    /** The watch took [sent]; edits made since stay for the next round. */
    @Synchronized
    fun sentAlarmEdits(sent: AlarmEdits) {
        if (alarmEdits == sent) prefs.edit().remove("alarmEdits").apply()
    }

    var notifications: Boolean
        get() = prefs.getBoolean("notifications", true)
        set(value) = prefs.edit().putBoolean("notifications", value).apply()

    var calls: Boolean
        get() = prefs.getBoolean("calls", true)
        set(value) = prefs.edit().putBoolean("calls", value).apply()

    var lastSync: Long
        get() = prefs.getLong("lastSync", 0)
        set(value) = prefs.edit().putLong("lastSync", value).apply()

    /** Which re-read of the archive has run ([WatchService] reads it once per version that keeps more). */
    var archiveRead: Int
        get() = prefs.getInt("archiveRead", 0)
        set(value) = prefs.edit().putInt("archiveRead", value).apply()

    /** The Watch page's switches: apps switched off, apps switched on, and "Only apps I pick". */
    val switches: AppSwitches
        get() = AppSwitches(
            muted = prefs.getStringSet("mutedApps", emptySet()).orEmpty().toSet(),
            picked = prefs.getStringSet("pickedApps", emptySet()).orEmpty().toSet(),
            pickedOnly = prefs.getBoolean("pickedOnly", false),
        )

    private fun save(s: AppSwitches) {
        prefs.edit().putStringSet("mutedApps", s.muted).putStringSet("pickedApps", s.picked).putBoolean("pickedOnly", s.pickedOnly).apply()
    }

    @Synchronized
    fun setApp(packageName: String, on: Boolean) = save(switches.set(packageName, on))

    /** Every app listed on the Watch page keeps the switch it showed. */
    @Synchronized
    fun setPickedOnly(on: Boolean) = save(switches.pickedOnly(on, seenApps))

    /** How many notifications each app sent the watch today. */
    fun sentToday(today: LocalDate = LocalDate.now()): Map<String, Int> {
        if (prefs.getString("countsDay", null) != today.toString()) return emptyMap()
        return prefs.getString("counts", "").orEmpty().split(';').mapNotNull { part ->
            val (pkg, n) = part.split('=').takeIf { it.size == 2 } ?: return@mapNotNull null
            n.toIntOrNull()?.let { pkg to it }
        }.toMap()
    }

    /** Apps seen sending notifications lately, newest last, so the Watch page can list them. */
    val seenApps: List<String> get() = prefs.getString("seenApps", "").orEmpty().split(';').filter { it.isNotEmpty() }

    @Synchronized
    fun countSent(packageName: String, today: LocalDate = LocalDate.now()) {
        val counts = sentToday(today).toMutableMap()
        counts[packageName] = (counts[packageName] ?: 0) + 1
        val seen = (seenApps - packageName + packageName).takeLast(MAX_SEEN)
        prefs.edit()
            .putString("countsDay", today.toString())
            .putString("counts", counts.entries.joinToString(";") { "${it.key}=${it.value}" })
            .putString("seenApps", seen.joinToString(";"))
            .apply()
    }

    /** An app that notified but isn't picked: listed on the Watch page, without a count. */
    @Synchronized
    fun sawUnpicked(packageName: String) {
        prefs.edit().putString("seenApps", (seenApps - packageName + packageName).takeLast(MAX_SEEN).joinToString(";")).apply()
    }

    fun forget() = prefs.edit().clear().apply()

    private companion object {
        const val UNSET = Int.MIN_VALUE
        const val MAX_SEEN = 12
    }
}

/** A heart-rate alert as the Watch page's log names it: "off" or "120 bpm". */
fun alertText(bpm: Int): String = if (bpm <= 0) "off" else "$bpm bpm"

/** SpO2 measuring as the Watch page's log names it: "off", "sleep" or "all day". */
fun spo2Text(mode: Int): String = when (mode) {
    com.xern.xrnfit.watch.proto.Spo2Config.SLEEP -> "sleep"
    com.xern.xrnfit.watch.proto.Spo2Config.ALL_DAY -> "all day"
    else -> "off"
}

/** What the Devices tab and the service's notification show about the watch. */
data class WatchNow(
    val status: Status = Status.NOT_SET_UP,
    val battery: Int? = null,
    val charging: Boolean = false,
    val firmware: String? = null,
    val heartRateEvery: Int? = null,
    /** Advanced sleep monitoring as the watch last reported it. */
    val advancedSleep: Boolean? = null,
    /** The heart-rate alerts as the watch last reported them: 0 off, else beats a minute. */
    val alertHigh: Int? = null,
    val alertLow: Int? = null,
    /** The SpO2 setting as the watch last reported it. */
    val spo2: com.xern.xrnfit.watch.proto.Spo2Config? = null,
    /** All-day stress tracking as the watch last reported it. */
    val stressAllDay: Boolean? = null,
    /** The watch's alarms as it last reported them, and how many it holds. */
    val alarms: List<com.xern.xrnfit.watch.proto.WatchAlarm>? = null,
    val maxAlarms: Int? = null,
    val problem: String? = null,
    val syncing: Boolean = false,
) {
    enum class Status { NOT_SET_UP, CONNECTING, CONNECTED, WAITING }
}

object WatchState {
    private val state = MutableStateFlow(WatchNow())
    val flow: StateFlow<WatchNow> = state.asStateFlow()

    fun update(change: (WatchNow) -> WatchNow) {
        state.value = change(state.value)
    }
}

/** What the phone wants shown on the watch: notifications, calls, and taking them back. */
sealed interface ToWatch {
    data class Notify(val n: com.xern.xrnfit.watch.proto.WatchNotification) : ToWatch
    data class Dismiss(val id: Int, val packageName: String, val key: String?) : ToWatch
}

object WatchBus {
    private val out = MutableSharedFlow<ToWatch>(extraBufferCapacity = 64)
    val toWatch: SharedFlow<ToWatch> = out

    fun post(item: ToWatch) {
        out.tryEmit(item)
    }
}

/**
 * Every file fetched from the watch, kept as it came (id, pad, body, CRC) before it's acked, so a
 * file that fails to parse can be parsed again once the parser is fixed. Kept 60 days, in the app's
 * own folder on shared storage (other apps can't read it; adb can, for test fixtures), as
 * Gadgetbridge kept its own.
 *
 * [unwrittenList] names the files whose records Health Connect hasn't taken yet ([WatchWriter]):
 * a file goes on it as it's kept, before the ack, and comes off once it's written. It's in the
 * app's private files, apart from the archive.
 */
class Archive(private val dir: File, private val unwrittenList: File) : FileStore {
    private val lock = fileLock(unwrittenList)

    override fun save(id: FileId, file: ByteArray) {
        replaceWhole(File(dir, id.name + ".bin"), file)
        synchronized(lock) { writeNames(readNames() + id.name) }
    }

    override fun saveBad(id: FileId, raw: ByteArray) = replaceWhole(File(dir, id.name + ".bad"), raw)

    fun all(): List<File> = dir.listFiles { f -> f.name.endsWith(".bin") }?.sortedBy { it.name }.orEmpty()

    /** The kept file [name], or null when it's gone. */
    fun read(name: String): ByteArray? = File(dir, "$name.bin").takeIf { it.isFile }?.let { runCatching { it.readBytes() }.getOrNull() }

    /** Kept files whose records aren't all in Health Connect yet, oldest first. */
    fun unwritten(): List<String> = synchronized(lock) { readNames() }.sorted()

    /** Health Connect has every record of [names]. */
    fun wrote(names: Collection<String>) {
        if (names.isEmpty()) return
        synchronized(lock) { writeNames(readNames() - names.toSet()) }
    }

    fun prune(nowMs: Long, keepMs: Long = 60L * 86_400_000L) {
        val kept = dir.listFiles { f -> f.name.endsWith(".bin") || f.name.endsWith(".bad") }.orEmpty()
        kept.filter { nowMs - it.lastModified() > keepMs }.forEach { it.delete() }
        // A file pruned before it could be written is gone for good; trying it every round would do nothing.
        synchronized(lock) {
            val names = readNames()
            val left = names.filterTo(LinkedHashSet()) { File(dir, "$it.bin").isFile }
            if (left.size != names.size) writeNames(left)
        }
    }

    private fun readNames(): Set<String> =
        runCatching { unwrittenList.readLines() }.getOrDefault(emptyList()).map { it.trim() }.filterTo(LinkedHashSet()) { it.isNotEmpty() }

    private fun writeNames(names: Set<String>) = replaceWhole(unwrittenList, names.joinToString("\n").toByteArray())
}

/**
 * [bytes] as the whole of [target], or [target] left as it was: written to a new file, synced, then
 * moved over it, as android.util.AtomicFile does (and so the JVM tests can run it).
 */
internal fun replaceWhole(target: File, bytes: ByteArray) {
    target.parentFile?.mkdirs()
    val fresh = File(target.path + ".new")
    try {
        java.io.FileOutputStream(fresh).use { out ->
            out.write(bytes)
            out.fd.sync()
        }
        java.nio.file.Files.move(fresh.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    } catch (e: java.io.IOException) {
        fresh.delete()
        throw e
    }
}

/** A small list kept as JSON in the app's files, written whole and atomically. */
private class JsonList<T>(private val file: AtomicFile, private val serializer: KSerializer<T>) {
    private val list = ListSerializer(serializer)

    fun read(): List<T> = runCatching { com.xern.xrnfit.data.docJson.decodeFromString(list, file.readFully().decodeToString()) }.getOrDefault(emptyList())

    fun write(items: List<T>) {
        val out = file.startWrite()
        try {
            out.write(com.xern.xrnfit.data.docJson.encodeToString(list, items).toByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }
}

private const val WEEK_MS = 7L * 86_400_000L

@Serializable
data class BatteryReading(val at: Long, val level: Int, val charging: Boolean = false)

/** The watch's battery over the last week, read every 15 minutes and whenever it changes. */
class BatteryLog(context: Context) {
    private val path = File(context.filesDir, "watch-battery.json")
    private val store = JsonList(AtomicFile(path), BatteryReading.serializer())
    private val lock = fileLock(path)

    fun all(): List<BatteryReading> = synchronized(lock) { store.read() }

    fun add(r: BatteryReading) {
        synchronized(lock) {
            val kept = store.read().filter { r.at - it.at < WEEK_MS }
            val last = kept.lastOrNull()
            // The same level again within ten minutes adds nothing to the chart.
            if (last != null && last.level == r.level && last.charging == r.charging && r.at - last.at < 600_000) return
            store.write(kept + r)
        }
    }
}

@Serializable
data class WatchEvent(val at: Long, val kind: Kind, val text: String, val detail: String = "") {
    enum class Kind { SYNCED, CONNECTED, AWAY, NOTIFICATION, SETTING }
}

/** What the watch link did, for the Watch page's history: a week, at most [MAX] events. */
class WatchLog(context: Context) {
    private val path = File(context.filesDir, "watch-log.json")
    private val store = JsonList(AtomicFile(path), WatchEvent.serializer())
    private val lock = fileLock(path)

    fun all(): List<WatchEvent> = synchronized(lock) { store.read() }

    fun add(e: WatchEvent) {
        synchronized(lock) { store.write((store.read() + e).filter { e.at - it.at < WEEK_MS }.takeLast(MAX)) }
        changes.value = e.at
    }

    companion object {
        const val MAX = 400

        /** Moves on each new event, so an open Watch page reads the log again. */
        val changes = MutableStateFlow(0L)
    }
}
