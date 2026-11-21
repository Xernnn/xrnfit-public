package com.xern.xrnfit.sync

import com.xern.xrnfit.data.Refused
import com.xern.xrnfit.health.Up
import com.xern.xrnfit.health.batches
import com.xern.xrnfit.health.clean
import com.xern.xrnfit.health.payload

private const val BAD_REQUEST = 400
private const val DELETES_PER_POST = 1000

data class Sent(val upserted: Int = 0, val deleted: Int = 0, val skipped: Int = 0) {
    operator fun plus(o: Sent) = Sent(upserted + o.upserted, deleted + o.deleted, skipped + o.skipped)
}

/**
 * Sends records to the hub's POST /api/health through [post], which throws as Hub.post does.
 *
 * A 400 means something in the batch is one the hub won't take, and it takes nothing then. Halving
 * finds it: the halves that are fine go in, and a single record the hub refuses is skipped and
 * counted, so it can't hold up everything after it. Any other failure stops the send, so the caller
 * keeps its place and tries again later.
 */
class Sender(private val post: (String) -> Unit, private val now: () -> Long = System::currentTimeMillis) {
    fun send(source: String, records: List<Up>, deletes: List<String> = emptyList()): Sent {
        val ready = clean(records, now())
        var sent = Sent(skipped = records.size - ready.size.coerceAtMost(records.size))
        for (batch in batches(ready)) sent += sendSplitting(source, batch)
        for (part in deletes.distinct().chunked(DELETES_PER_POST)) {
            post(payload(source, delete = part))
            sent += Sent(deleted = part.size)
        }
        return sent
    }

    private fun sendSplitting(source: String, batch: List<Up>): Sent {
        try {
            post(payload(source, upsert = batch))
            return Sent(upserted = batch.size)
        } catch (e: Refused) {
            if (e.code != BAD_REQUEST) throw e
            if (batch.size == 1) return Sent(skipped = 1)
            val half = batch.size / 2
            return sendSplitting(source, batch.subList(0, half)) + sendSplitting(source, batch.subList(half, batch.size))
        }
    }
}
