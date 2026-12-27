package com.xern.xrnfit.watch

import androidx.health.connect.client.records.Record
import com.xern.xrnfit.health.ReadingsUp
import com.xern.xrnfit.watch.activity.ActivityFile
import com.xern.xrnfit.watch.activity.FileId
import com.xern.xrnfit.watch.activity.Parsed
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Writes the watch's files to Health Connect, and keeps at the ones it couldn't.
 *
 * The watch deletes a file once it's acked, and the ack goes before the write, so a write Health
 * Connect refused, or the app stopped between the two, lost the file's records from Health Connect
 * and so from the hub. So the [Archive] puts each file on its "not written yet" list as it keeps it,
 * before the ack, and a file comes off only once Health Connect has taken every record it gives and
 * its stress is queued for the hub. Each round writes its own files and, when [round]'s `retry`
 * says Health Connect would take them all, every one still on the list. Writing a file's records
 * again only replaces them: their client ids are stable.
 */
class WatchWriter(
    private val archive: Archive,
    private val written: WrittenRecords,
    /** Health Connect's write: returns the records it took (those of kinds xrnfit may write). */
    private val write: suspend (List<Record>) -> List<Record>,
    private val queueStress: (List<ReadingsUp>) -> Unit,
    private val log: (String) -> Unit = {},
) {
    /** What a round parsed (this round's files first), how many records it wrote, and how many files are still to write. */
    class Result(val parsed: List<Parsed>, val records: Int, val left: Int)

    suspend fun round(fetched: List<Pair<FileId, ByteArray>>, retry: Boolean, now: Long): Result {
        val names = fetched.map { it.first.name }.toSet()
        val earlier = if (retry) archive.unwritten().filter { it !in names } else emptyList()
        val files = fetched.map { (id, file) -> id.name to ActivityFile.parse(file) } +
            earlier.mapNotNull { name -> archive.read(name)?.let { name to ActivityFile.parse(it) } }
        // Oldest file first: the watch sends a night again, longer, under the same record id, so
        // where two files give one record the later file's is written last, and is the one kept.
        // A file whose records can't be made stays listed, and the round goes on without it.
        val fresh = files.sortedWith(compareBy({ it.first.substringBefore('_').toLongOrNull() ?: 0L }, { it.first }))
            .mapNotNull { (name, p) ->
                try {
                    name to written.fresh(listOf(p), now)
                } catch (e: IllegalArgumentException) {
                    log("$name: records not made: ${e.message}")
                    null
                }
            }
        val records = fresh.flatMap { it.second }
        val taken = Collections.newSetFromMap(IdentityHashMap<Record, Boolean>())
        var refused = false
        if (records.isNotEmpty()) {
            try {
                taken += write(records.map { it.first })
                written.wrote(records.filter { it.first in taken })
            } catch (e: Exception) {
                refused = true
                log("Health Connect refused: ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        val parsed = files.map { it.second }
        val queued = try {
            queueStress(Extras.stress(parsed))
            true
        } catch (e: Exception) {
            log("stress not queued: ${e.javaClass.simpleName}")
            false
        }
        val done = if (refused || !queued) emptyList() else fresh.filter { (_, rs) -> rs.all { it.first in taken } }.map { it.first }
        archive.wrote(done)
        val left = archive.unwritten().size
        if (earlier.isNotEmpty() || left > 0) log("wrote ${done.size} files, ${earlier.size} of them from before; $left still to write")
        return Result(parsed, taken.size, left)
    }
}
