package com.xern.xrnfit.data

import com.xern.xrnfit.watch.replaceWhole
import java.io.File
import java.security.MessageDigest

/**
 * The hub's last answer to each page's question, on disk in the app's own files, so the Health tab
 * and the detail pages show the last figures when the hub can't be reached or the app was stopped,
 * instead of nothing. At most [keep] answers, the oldest going first; cleared on signing out.
 *
 * Each answer's time is kept beside it ([fetchedAt]), so one that is still fresh after a restart
 * (a past year's days, say) isn't asked for again. 0 is "too old to go by": an upload that changed
 * its days sets it ([markOld]), and an answer kept before the times were has it.
 *
 * The times are kept for the app's [version] (its versionCode): an update may read the answers
 * differently, or come with a hub that counts days anew, so after one every answer kept is too old
 * to go by, though still there to show until the hub's comes.
 */
class PageCache(private val dir: File, private val keep: Int = 200, private val version: Int = 0) {
    private val indexFile = File(dir, INDEX)
    private var times: MutableMap<String, Long>? = null

    fun read(path: String): String? = file(path).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }

    /** When [path]'s answer was fetched, in epoch ms; 0 when that isn't known or it's too old to go by. */
    @Synchronized
    fun fetchedAt(path: String): Long = index()[path] ?: 0L

    /** Keeps [answer] to [path], fetched [at]; not when [still], asked on its turn, says no (a [clear] came first). */
    @Synchronized
    fun write(path: String, answer: String, at: Long = System.currentTimeMillis(), still: () -> Boolean = { true }) {
        if (!still()) return
        replaceWhole(file(path), answer.toByteArray())
        val index = index()
        index[path] = at
        val kept = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
        if (kept.size > keep) {
            kept.sortedByDescending { it.lastModified() }.drop(keep).forEach { it.delete() }
            index.keys.retainAll { file(it).isFile }
        }
        saveIndex(index)
    }

    /** Every answer kept whose path [which] picks becomes too old to go by; the answers stay, to show. */
    @Synchronized
    fun markOld(which: (String) -> Boolean) {
        val index = index()
        var changed = false
        for (entry in index.entries) {
            if (entry.value != 0L && which(entry.key)) {
                entry.setValue(0L)
                changed = true
            }
        }
        if (changed) saveIndex(index)
    }

    @Synchronized
    fun clear() {
        dir.deleteRecursively()
        times = HashMap()
    }

    /** A path's file: its SHA-256, so any query string makes a safe name. */
    private fun file(path: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(path.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, "$hash.json")
    }

    /**
     * "time TAB path", a line each, after a first line naming the version they were kept by; a path
     * never holds a tab or a line break. Kept by another version (or by one from before the line was
     * written), none counts.
     */
    private fun index(): MutableMap<String, Long> = times ?: run {
        val lines = runCatching { indexFile.readLines() }.getOrDefault(emptyList())
        val keptBy = lines.firstOrNull()?.takeIf { it.startsWith(VERSION) }?.substring(VERSION.length)?.toIntOrNull()
        if (keptBy != version) return@run HashMap<String, Long>().also { times = it }
        lines.drop(1).mapNotNull { line ->
            val tab = line.indexOf('\t')
            if (tab <= 0) null else line.substring(0, tab).toLongOrNull()?.let { line.substring(tab + 1) to it }
        }.toMap(HashMap()).also { times = it }
    }

    private fun saveIndex(index: Map<String, Long>) {
        val text = "$VERSION$version\n" + index.entries.joinToString("") { "${it.value}\t${it.key}\n" }
        runCatching { replaceWhole(indexFile, text.toByteArray()) }
    }

    private companion object {
        const val INDEX = "times.txt"
        const val VERSION = "version\t"
    }
}
