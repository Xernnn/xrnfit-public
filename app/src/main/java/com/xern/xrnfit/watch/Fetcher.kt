/*
 * Fetching the watch's activity files, after Gadgetbridge's XiaomiActivityFileFetcher and
 * XiaomiHealthService (AGPL-3.0, commit 3c30da0), with one change: a file is acked (which deletes
 * it on the watch) only after its CRC passed and it's in the archive. Gadgetbridge acks first, so a
 * file it then fails to parse is gone.
 *
 * Every file is acked: the Redmi Watch 5 Active sends nothing more until the last one was (found on
 * the watch, 2026-11-16; Gadgetbridge warns its "keep data on the device" option stalls syncing).
 * So a file that doesn't arrive ends the round; the next round asks again. One that fails
 * [GIVE_UP_AFTER] rounds in a row (corrupt on the watch, or never sent) would stop every round
 * there for good, so its raw bytes are kept apart as ".bad" and it's acked, and the rest comes.
 *
 * 8/1 lists "today's" files and 8/2 the older ones, as 7-byte ids. Each is asked for with 8/3 and
 * arrives on the activity channel in chunks: u16 LE count, u16 LE index from 1, then data. The
 * whole file ends in a CRC-32 of the rest.
 */
package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.activity.ActivityFile
import com.xern.xrnfit.watch.activity.FileId
import com.xern.xrnfit.watch.link.WatchLink
import com.xern.xrnfit.watch.proto.Commands
import com.xern.xrnfit.watch.proto.Reports
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withTimeoutOrNull

/** Where fetched files go before they're acked: [Archive] on the phone. */
interface FileStore {
    fun save(id: FileId, file: ByteArray)

    /** The raw bytes of a file given up on, kept where nothing parses them. */
    fun saveBad(id: FileId, raw: ByteArray)
}

class Fetcher(
    private val link: WatchLink,
    private val archive: FileStore,
    /** Rounds in a row each file id has failed; kept by the caller from one round to the next. */
    private val strikes: MutableMap<String, Int>,
    private val log: (String) -> Unit,
    private val fileMs: Long = FILE_MS,
) {
    /** What a round got: the files now in the archive, as fetched; the ones given up on; and whether it stopped early. */
    class Round(val files: List<Pair<FileId, ByteArray>>, val skipped: List<FileId>, val cutShort: Boolean)

    /** Fetches every file the watch lists. */
    suspend fun fetchAll(): Round {
        val today = FileId.list(Reports.fileIds(link.request(Commands.filesToday()).health))
        val past = FileId.list(Reports.fileIds(link.request(Commands.filesPast()).health))
        val ids = (today + past).distinct().sortedWith(compareBy({ it.timestamp }, { it.type }, { it.subtype }, { it.detail }, { it.version }))
        log("the watch has ${ids.size} files")
        val fetched = ArrayList<Pair<FileId, ByteArray>>()
        val skipped = ArrayList<FileId>()
        for (id in ids) {
            drain(link.activity)
            link.send(Commands.fetchFile(id.bytes()))
            val got = java.io.ByteArrayOutputStream()
            val file = withTimeoutOrNull(fileMs) { assemble(link.activity, got) }
            val why = when {
                file == null -> "didn't arrive"
                !ActivityFile.crcOk(file) -> "bad CRC"
                else -> null
            }
            if (why == null) {
                archive.save(id, file!!)
                link.send(Commands.ackFile(id.bytes()))
                strikes.remove(id.name)
                log("${id.name}: ${file.size} bytes")
                fetched += id to file
                continue
            }
            val n = (strikes[id.name] ?: 0) + 1
            strikes.clear()
            if (n < GIVE_UP_AFTER) {
                strikes[id.name] = n
                log("${id.name}: $why ($n of $GIVE_UP_AFTER), left on the watch")
                return Round(fetched, skipped, cutShort = true)
            }
            archive.saveBad(id, file ?: got.toByteArray())
            link.send(Commands.ackFile(id.bytes()))
            log("${id.name}: $why $n times, kept as bad and acked")
            skipped += id
        }
        return Round(fetched, skipped, cutShort = false)
    }

    /** Into [out], so what came of a file that timed out can still be kept. */
    private suspend fun assemble(chunks: ReceiveChannel<ByteArray>, out: java.io.ByteArrayOutputStream): ByteArray {
        while (true) {
            val chunk = chunks.receive()
            if (chunk.size < 4) continue
            val total = (chunk[0].toInt() and 0xFF) or ((chunk[1].toInt() and 0xFF) shl 8)
            val index = (chunk[2].toInt() and 0xFF) or ((chunk[3].toInt() and 0xFF) shl 8)
            if (index == 1) out.reset()
            out.write(chunk, 4, chunk.size - 4)
            if (index == total) return out.toByteArray()
        }
    }

    /** Chunks left over from a file that timed out would corrupt the next one. */
    private fun drain(chunks: ReceiveChannel<ByteArray>) {
        while (chunks.tryReceive().isSuccess) Unit
    }

    companion object {
        private const val FILE_MS = 20_000L
        const val GIVE_UP_AFTER = 3
    }
}
