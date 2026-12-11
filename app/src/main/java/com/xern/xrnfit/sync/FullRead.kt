package com.xern.xrnfit.sync

/** A few named values that outlive the process: the upload's SharedPreferences, or a map in tests. */
interface Kept {
    fun get(key: String): String?

    /** Written at once and together; a null value removes its key. */
    fun put(values: Map<String, String?>)
}

/**
 * Sending everything Health Connect holds ("Send all again", a newly allowed kind, an expired
 * changes token), which after a year is some 400,000 records: longer than a job may run. Each kind
 * keeps where it has been sent up to after every page, so a job that's stopped carries on from
 * there next time instead of from day one. The changes token is taken before the first page and
 * kept with the cursors, so nothing written meanwhile is missed when the read is done.
 *
 * Health Connect gives each kind in ascending time, so a kind's cursor is the time of the last
 * record it sent; it starts again a millisecond before that, and the few records sent twice are
 * replaced on the hub by id.
 */
class FullRead<T>(private val kept: Kept, private val timeOf: (T) -> Long) {
    /**
     * Reads [kinds] (each from [sinceMs], or from where a stopped read of the same [what] got to)
     * and sends every page; returns the changes token [begin] gave at the start.
     */
    suspend fun run(
        what: String,
        kinds: List<String>,
        sinceMs: Long,
        begin: suspend () -> String,
        read: suspend (kind: String, fromMs: Long, each: suspend (List<T>) -> Unit) -> Unit,
        send: suspend (List<T>) -> Unit,
    ): String {
        val resuming = kept.get(FOR) == what && kept.get(TOKEN) != null
        if (!resuming) {
            val token = begin()
            kept.put(cleared(kinds) + mapOf(FOR to what, TOKEN to token, SINCE to sinceMs.toString()))
        }
        val token = kept.get(TOKEN)!!
        val since = kept.get(SINCE)?.toLongOrNull() ?: sinceMs
        for (kind in kinds) {
            if (kind in done()) continue
            val from = kept.get(at(kind))?.toLongOrNull()?.let { maxOf(since, it - 1) } ?: since
            read(kind, from) { page ->
                send(page)
                page.maxOfOrNull(timeOf)?.let { last -> kept.put(mapOf(at(kind) to last.toString())) }
            }
            kept.put(mapOf(DONE to (done() + kind).joinToString(",")))
        }
        forget(kinds)
        return token
    }

    /** "Send all again": the next read starts from day one. */
    fun forget(kinds: List<String>) = kept.put(cleared(kinds))

    private fun cleared(kinds: List<String>): Map<String, String?> = mapOf(FOR to null, TOKEN to null, SINCE to null, DONE to null) + kinds.associate { at(it) to null }

    private fun done(): Set<String> = kept.get(DONE).orEmpty().split(',').filter { it.isNotEmpty() }.toSet()

    private fun at(kind: String) = "full.at.$kind"

    private companion object {
        const val FOR = "full.for"
        const val TOKEN = "full.token"
        const val SINCE = "full.since"
        const val DONE = "full.done"
    }
}
