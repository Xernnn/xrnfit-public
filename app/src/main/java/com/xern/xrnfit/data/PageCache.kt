package com.xern.xrnfit.data

import com.xern.xrnfit.watch.replaceWhole
import java.io.File
import java.security.MessageDigest

/**
 * The hub's last answer to each page's question, on disk in the app's own files, so the Health tab
 * and the detail pages show the last figures when the hub can't be reached or the app was stopped,
 * instead of nothing. At most [keep] answers, the oldest going first; cleared on signing out.
 */
class PageCache(private val dir: File, private val keep: Int = 200) {
    fun read(path: String): String? = file(path).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }

    fun write(path: String, answer: String) {
        replaceWhole(file(path), answer.toByteArray())
        val kept = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
        if (kept.size > keep) kept.sortedByDescending { it.lastModified() }.drop(keep).forEach { it.delete() }
    }

    fun clear() {
        dir.deleteRecursively()
    }

    /** A path's file: its SHA-256, so any query string makes a safe name. */
    private fun file(path: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(path.toByteArray()).joinToString("") { "%02x".format(it) }
        return File(dir, "$hash.json")
    }
}
