/*
 * What the watch measures that Health Connect has no kind for: its stress score. It goes straight
 * to the hub, the way the scale's weighings do, through a small queue the uploader empties.
 *
 * One record per watch file and hour (`xw-stress-<file ts>-<hour>`), like heart rate: the file for
 * today grows all day and comes again and again, and the same ids then replace what was sent before.
 * The watch writes 0 for "not measured", so those are left out; the rest is held to the hub's 1–100.
 */
package com.xern.xrnfit.watch

import android.content.Context
import com.xern.xrnfit.data.docJson
import com.xern.xrnfit.data.fileLock
import com.xern.xrnfit.health.Reading
import com.xern.xrnfit.health.ReadingsUp
import com.xern.xrnfit.watch.activity.ManualKind
import com.xern.xrnfit.watch.activity.Parsed
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

object Extras {
    fun stress(parsed: List<Parsed>): List<ReadingsUp> = parsed.flatMap { p ->
        when (p) {
            is Parsed.Minutes -> hourly("xw-stress-${p.id.timestamp}", p.samples.mapNotNull { m -> m.stress?.let { m.at to it } })
            is Parsed.Manual -> p.samples.filter { it.kind == ManualKind.STRESS }.let { manual ->
                manual.mapNotNull { s -> keep(s.value)?.let { ReadingsUp("xw-stress-m${s.at}", Reading.STRESS, listOf(s.at * 1000 to it)) } }
            }
            else -> emptyList()
        }
    }

    private fun keep(v: Int): Long? = v.takeIf { it > 0 }?.coerceIn(Reading.STRESS.range)?.toLong()

    /** [samples] are epoch seconds and the watch's score. */
    private fun hourly(prefix: String, samples: List<Pair<Long, Int>>): List<ReadingsUp> =
        samples.mapNotNull { (t, v) -> keep(v)?.let { t to it } }
            .groupBy { it.first / 3600 }
            .toSortedMap()
            .map { (hour, inHour) -> ReadingsUp("$prefix-$hour", Reading.STRESS, inHour.sortedBy { it.first }.map { it.first * 1000 to it.second }) }
}

@Serializable
data class Queued(val id: String, val kind: String, val samples: List<List<Long>>)

/**
 * Stress records waiting for the hub; a record queued again replaces the waiting one. Written whole
 * and atomically, as the scale's deletions are ([replaceWhole]).
 */
class StressQueue(private val path: File) {
    constructor(context: Context) : this(File(context.filesDir, "stress.json"))

    private val list = ListSerializer(Queued.serializer())
    private val lock = fileLock(path)

    fun all(): List<ReadingsUp> = synchronized(lock) { read() }.map { q -> ReadingsUp(q.id, Reading.STRESS, q.samples.map { it[0] to it[1] }) }

    fun add(records: List<ReadingsUp>) {
        if (records.isEmpty()) return
        val ids = records.map { it.id }.toSet()
        synchronized(lock) { write(read().filter { it.id !in ids } + records.map(::queued)) }
    }

    /**
     * Takes [sent] off the queue, each only as it was sent. The watch's file for today comes again
     * every round, so the same hour can be queued again, fuller, while an upload is on its way; that
     * newer copy stays for the next upload.
     */
    fun removeSent(sent: List<ReadingsUp>) {
        if (sent.isEmpty()) return
        val gone = sent.map(::queued).toSet()
        synchronized(lock) { write(read().filter { it !in gone }) }
    }

    private fun queued(r: ReadingsUp) = Queued(r.id, r.reading.kind, r.samples.map { listOf(it.first, it.second) })

    private fun read(): List<Queued> = runCatching { docJson.decodeFromString(list, path.readText()) }.getOrDefault(emptyList())

    private fun write(items: List<Queued>) = replaceWhole(path, docJson.encodeToString(list, items).toByteArray())
}
