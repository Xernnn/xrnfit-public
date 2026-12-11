package com.xern.xrnfit.scale

import android.content.Context
import android.util.AtomicFile
import com.xern.xrnfit.data.Weighing
import com.xern.xrnfit.data.docJson
import com.xern.xrnfit.data.epochOf
import com.xern.xrnfit.data.fileLock
import com.xern.xrnfit.health.SCALE_SOURCE
import com.xern.xrnfit.watch.replaceWhole
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * A weighing on its way to the hub. [id] stays the same however often it's sent. [fat] is the
 * scale's own body fat, in percent; weighings kept before 0.7.0 don't have it.
 */
@Serializable
data class Weighed(val id: String, val at: Long, val kg: Double, val impedance: Int? = null, val impedance2: Int? = null, val fat: Double? = null)

/** What the scale is doing, for the screen: one at a time, kept in the app's process. */
sealed interface ScaleNow {
    data object Idle : ScaleNow
    data object Waiting : ScaleNow
    data class Measuring(val kg: Double) : ScaleNow
    data class Saved(val weighed: Weighed) : ScaleNow
    /** Waiting for "Save" or "Discard": far from the owner's last weight ([Whose]), or weighed with the sheet open. */
    data class Held(val weighed: Weighed) : ScaleNow
    data class Failed(val why: String) : ScaleNow
}

object ScaleState {
    private val now = MutableStateFlow<ScaleNow>(ScaleNow.Idle)
    val flow: StateFlow<ScaleNow> = now.asStateFlow()
    fun set(value: ScaleNow) {
        now.value = value
    }

    /**
     * Whether the weigh-in sheet is on screen. A weighing then waits there for Save or Discard,
     * with no notification, instead of being saved unseen.
     */
    @Volatile
    var watched: Boolean = false
}

/**
 * Weighings the hub hasn't confirmed yet, in a file, so one taken offline or while the server was
 * down still gets there. The upload job empties it.
 */
class ScaleQueue(context: Context) {
    private val path = File(context.filesDir, "weighings.json")
    private val file = AtomicFile(path)
    private val list = ListSerializer(Weighed.serializer())
    private val lock = fileLock(path)

    fun all(): List<Weighed> = synchronized(lock) {
        runCatching { docJson.decodeFromString(list, file.readFully().decodeToString()) }.getOrDefault(emptyList())
    }

    // The lock is re-entrant, so all() inside is fine.
    fun add(w: Weighed) = synchronized(lock) { write(all().filter { it.id != w.id } + w) }

    fun remove(ids: Set<String>) = synchronized(lock) { write(all().filter { it.id !in ids }) }

    private fun write(items: List<Weighed>) {
        val out = file.startWrite()
        try {
            out.write(docJson.encodeToString(list, items).toByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
            throw e
        }
    }
}

/** A record to take off the hub: [id] under [source]. */
@Serializable
data class Deletion(val source: String, val id: String) {
    /** xrnfit wrote it to Health Connect too, under the same id as its client id. */
    val inHealthConnect: Boolean get() = source == SCALE_SOURCE
}

/** What deleting [w] takes, or null for a weighing without an id (from a hub before 2026-11-27). */
fun deletionOf(w: Weighing): Deletion? = w.id?.takeIf { it.isNotEmpty() && w.source.isNotEmpty() }?.let { Deletion(w.source, it) }

/** The weighing that is the last one once [deleted] is gone: the newest of the rest of [all]. */
fun lastKept(deleted: Weighing, all: List<Weighing>): Weighing? =
    all.filter { it.id != deleted.id || it.source != deleted.source }.maxByOrNull { epochOf(it.at) ?: 0L }

/**
 * Weighings deleted on the phone that the hub hasn't deleted yet, in a file, so one deleted
 * offline still goes. The upload job empties it.
 */
class DeleteQueue(private val path: File) {
    constructor(context: Context) : this(File(context.filesDir, "deletes.json"))

    private val list = ListSerializer(Deletion.serializer())
    private val lock = fileLock(path)

    fun all(): List<Deletion> = synchronized(lock) { runCatching { docJson.decodeFromString(list, path.readText()) }.getOrDefault(emptyList()) }

    fun add(d: Deletion) = synchronized(lock) { write(all().filter { it != d } + d) }

    fun remove(done: Collection<Deletion>) = synchronized(lock) { write(all() - done.toSet()) }

    private fun write(items: List<Deletion>) = replaceWhole(path, docJson.encodeToString(list, items).toByteArray())
}

/** Which scale is paired, and when it last weighed, so a scale still lit up isn't read twice. */
class ScalePrefs(context: Context) {
    private val prefs = context.getSharedPreferences("scale", Context.MODE_PRIVATE)

    var address: String?
        get() = prefs.getString("address", null)
        set(value) = prefs.edit().putString("address", value).apply()

    var lastWeighedAt: Long
        get() = prefs.getLong("lastWeighedAt", 0)
        set(value) = prefs.edit().putLong("lastWeighedAt", value).apply()

    var lastKg: Double?
        get() = prefs.getString("lastKg", null)?.toDoubleOrNull()
        set(value) = prefs.edit().putString("lastKg", value?.toString()).apply()

    /** The last weighing read, saved or held; [lastWeighedAt] is the last saved. */
    var lastReadAt: Long
        get() = prefs.getLong("lastReadAt", 0)
        set(value) = prefs.edit().putLong("lastReadAt", value).apply()

    /** The weighing waiting for "Save" or "Not me", kept here so it outlives the service. */
    var held: Weighed?
        get() = prefs.getString("held", null)?.let { runCatching { docJson.decodeFromString(Weighed.serializer(), it) }.getOrNull() }
        set(value) = prefs.edit().putString("held", value?.let { docJson.encodeToString(Weighed.serializer(), it) }).apply()
}
