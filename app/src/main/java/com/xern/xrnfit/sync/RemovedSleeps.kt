package com.xern.xrnfit.sync

import android.content.Context
import com.xern.xrnfit.data.SleepSession
import com.xern.xrnfit.data.docJson
import com.xern.xrnfit.data.epochOf
import com.xern.xrnfit.data.fileLock
import com.xern.xrnfit.health.SleepUp
import com.xern.xrnfit.health.Up
import com.xern.xrnfit.watch.replaceWhole
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import kotlin.math.abs

/**
 * A sleep the owner removed: the watch made it up. The watch sends its files again and Health
 * Connect may be read again from the start, so it is kept for good, to know it when it comes back.
 * Times are epoch milliseconds. Until [undoUntil] nothing but this entry exists, so Undo is only
 * its removal; [hub] and [health] say where the sleep itself is gone since.
 */
@Serializable
data class RemovedSleep(
    val source: String,
    val start: Long,
    val end: Long,
    val undoUntil: Long = 0,
    val hub: Boolean = false,
    val health: Boolean = false,
) {
    /**
     * Whether a sleep from [source] is this one come back: the same start, and no more than
     * [GROWTH_MS] longer. The watch sends a night again as it goes on, under the same bedtime, so
     * one removed at 23:10 as wrong that is a whole night by morning is not this one, and stays.
     */
    fun matches(source: String, start: Long, end: Long): Boolean =
        source == this.source && abs(start - this.start) <= SAME_START_MS && end <= this.end + GROWTH_MS

    /** A real sleep that only began like this one. */
    fun outgrown(source: String, start: Long, end: Long): Boolean =
        source == this.source && abs(start - this.start) <= SAME_START_MS && end > this.end + GROWTH_MS

    /** What its marker in Health Connect says ([HealthData.removeSleep][com.xern.xrnfit.health.HealthData.removeSleep]). */
    val note: String get() = "$NOTE$start:$end:$source"

    /** The hub's POST /api/health/delete for it. */
    fun hubBody(): String = buildJsonObject {
        put("source", source)
        put("kind", "sleep")
        put("at", JsonPrimitive(start))
    }.toString()

    companion object {
        const val SAME_START_MS = 60_000L
        const val GROWTH_MS = 30 * 60_000L
        const val UNDO_MS = 10_000L
        private const val NOTE = "xrnfit-removed:"

        fun isNote(notes: String?): Boolean = notes?.startsWith(NOTE) == true

        /**
         * The removal a marker's [notes] tell of, after a reinstall. Health Connect is looked through
         * again; the hub isn't asked again: its copy went before the marker was made, and a night
         * there now with the same start is a real one.
         */
        fun ofNote(notes: String?): RemovedSleep? {
            if (!isNote(notes)) return null
            val parts = notes!!.removePrefix(NOTE).split(':', limit = 3)
            val start = parts.getOrNull(0)?.toLongOrNull() ?: return null
            val end = parts.getOrNull(1)?.toLongOrNull() ?: return null
            return RemovedSleep(parts.getOrNull(2)?.takeIf { it.isNotEmpty() } ?: return null, start, end, hub = true)
        }

        /** Null for one that can't be told apart: no times, or no source. */
        fun of(s: SleepSession, now: Long): RemovedSleep? {
            val start = epochOf(s.start) ?: return null
            val end = epochOf(s.end) ?: return null
            return if (s.source.isEmpty()) null else RemovedSleep(s.source, start, end, undoUntil = now + UNDO_MS)
        }
    }
}

fun List<RemovedSleep>.hides(s: SleepSession): Boolean {
    if (isEmpty()) return false
    val start = epochOf(s.start) ?: return false
    val end = epochOf(s.end) ?: return false
    return any { it.matches(s.source, start, end) }
}

/** [ups] from [source] without the sleeps removed: Health Connect may still hold one, or hold it again. */
fun withoutRemoved(source: String, ups: List<Up>, removed: List<RemovedSleep>): List<Up> =
    if (removed.isEmpty()) ups else ups.filter { u -> u !is SleepUp || removed.none { it.matches(source, u.start, u.end) } }

/** The removed sleeps, in a file of their own: Forget watch and signing out don't clear it. */
class RemovedSleeps(private val path: File) {
    constructor(context: Context) : this(File(context.filesDir, "removed-sleeps.json"))

    @Serializable
    private data class Doc(val seeded: Boolean = false, val sleeps: List<RemovedSleep> = emptyList())

    private val lock = fileLock(path)

    private fun read(): Doc = runCatching { docJson.decodeFromString(Doc.serializer(), path.readText()) }.getOrDefault(Doc())

    private fun change(to: (Doc) -> Doc) = synchronized(lock) {
        val was = read()
        val now = to(was)
        if (now != was) {
            replaceWhole(path, docJson.encodeToString(Doc.serializer(), now).toByteArray())
            changes.value++
        }
    }

    fun all(): List<RemovedSleep> = synchronized(lock) { read().sleeps }

    /** Those past undoing. */
    fun settled(now: Long): List<RemovedSleep> = all().filter { it.undoUntil <= now }

    fun add(r: RemovedSleep) = change { d -> d.copy(sleeps = d.sleeps.filterNot { it.same(r) } + r) }

    /** Takes [r] back; false once its time is up, when it may be gone from the hub already. */
    fun undo(r: RemovedSleep, now: Long): Boolean {
        if (now >= r.undoUntil) return false
        change { d -> d.copy(sleeps = d.sleeps.filterNot { it.same(r) }) }
        return true
    }

    fun goneFromHub(r: RemovedSleep) = change { d -> d.copy(sleeps = d.sleeps.map { if (it.same(r)) it.copy(hub = true) else it }) }

    fun goneFromHealth(r: RemovedSleep) = change { d -> d.copy(sleeps = d.sleeps.map { if (it.same(r)) it.copy(health = true) else it }) }

    /** Whether Health Connect's markers were read into this list since the app was installed. */
    val seeded: Boolean get() = synchronized(lock) { read().seeded }

    fun seed(found: List<RemovedSleep>) = change { d -> Doc(seeded = true, sleeps = d.sleeps + found.filter { f -> d.sleeps.none { it.same(f) } }) }

    private fun RemovedSleep.same(o: RemovedSleep) = source == o.source && start == o.start && end == o.end

    companion object {
        /** Counts up as the list changes, for the pages. */
        val changes = MutableStateFlow(0)
    }
}
