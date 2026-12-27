package com.xern.xrnfit.sync

import com.xern.xrnfit.health.ReadingsUp

/**
 * The stress records the hub has, as each one's id and a print of its samples: the newest [KEEP],
 * a few days' hours. A record queued again as it was sent needn't go again.
 */
internal object StressPrints {
    const val KEEP = 500

    fun printOf(r: ReadingsUp): Int = r.samples.hashCode()

    /** The records in [waiting] the hub doesn't have as they are. */
    fun unsent(waiting: List<ReadingsUp>, prints: Map<String, Int>): List<ReadingsUp> = waiting.filter { prints[it.id] != printOf(it) }

    /** [prints] with [sent]'s, the newest last, at most [keep]. */
    fun add(prints: Map<String, Int>, sent: List<ReadingsUp>, keep: Int = KEEP): Map<String, Int> {
        val next = LinkedHashMap(prints)
        for (r in sent) {
            next.remove(r.id)
            next[r.id] = printOf(r)
        }
        while (next.size > keep) next.remove(next.keys.first())
        return next
    }

    /** "id=print;id=print": an id is only letters, digits and ._:- ([com.xern.xrnfit.health.clean]). */
    fun format(prints: Map<String, Int>): String = prints.entries.joinToString(";") { "${it.key}=${it.value}" }

    fun parse(text: String?): Map<String, Int> = text.orEmpty().split(';').mapNotNull { part ->
        val eq = part.lastIndexOf('=')
        if (eq <= 0) null else part.substring(eq + 1).toIntOrNull()?.let { part.substring(0, eq) to it }
    }.toMap(LinkedHashMap())
}
