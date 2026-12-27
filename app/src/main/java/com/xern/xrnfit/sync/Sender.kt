package com.xern.xrnfit.sync

import com.xern.xrnfit.data.Refused
import com.xern.xrnfit.health.AmountUp
import com.xern.xrnfit.health.HeartUp
import com.xern.xrnfit.health.ReadingsUp
import com.xern.xrnfit.health.RestingUp
import com.xern.xrnfit.health.SleepUp
import com.xern.xrnfit.health.StepsUp
import com.xern.xrnfit.health.Up
import com.xern.xrnfit.health.WeightUp
import com.xern.xrnfit.health.batches
import com.xern.xrnfit.health.clean
import com.xern.xrnfit.health.payload
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private const val BAD_REQUEST = 400
private const val DELETES_PER_POST = 1000

/**
 * What went to the hub: counts, and the [days] its records fall on, so only the documents about
 * those days go stale. A deletion doesn't say its day: it changes [anyDay].
 */
data class Sent(
    val upserted: Int = 0,
    val deleted: Int = 0,
    val skipped: Int = 0,
    val days: Set<LocalDate> = emptySet(),
    val anyDay: Boolean = false,
) {
    operator fun plus(o: Sent) = Sent(upserted + o.upserted, deleted + o.deleted, skipped + o.skipped, days + o.days, anyDay || o.anyDay)

    /** Whether the hub took anything, so its answers may have changed. */
    val any: Boolean get() = upserted + deleted > 0
}

/** The days [records] fall on in [zone]: a stretch's from its start to just before its end, a series' each sample's. */
fun daysOf(records: List<Up>, zone: ZoneId = ZoneId.systemDefault()): Set<LocalDate> {
    val out = HashSet<LocalDate>()
    fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
    fun stretch(start: Long, end: Long) {
        var d = day(start)
        val last = day(maxOf(start, end - 1))
        while (d <= last) {
            out += d
            d = d.plusDays(1)
        }
    }
    for (r in records) {
        when (r) {
            is StepsUp -> stretch(r.start, r.end)
            is AmountUp -> stretch(r.start, r.end)
            is SleepUp -> stretch(r.start, r.end)
            is HeartUp -> r.samples.forEach { out += day(it.first) }
            is ReadingsUp -> r.samples.forEach { out += day(it.first) }
            is RestingUp -> out += day(r.at)
            is WeightUp -> out += day(r.at)
        }
    }
    return out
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
    /** Everything the hub has taken through this sender, also when a later send failed. */
    var total = Sent()
        private set

    fun send(source: String, records: List<Up>, deletes: List<String> = emptyList()): Sent {
        val ready = clean(records, now())
        var sent = Sent(skipped = records.size - ready.size.coerceAtMost(records.size))
        total += Sent(skipped = sent.skipped)
        for (batch in batches(ready)) sent += sendSplitting(source, batch)
        for (part in deletes.distinct().chunked(DELETES_PER_POST)) {
            post(payload(source, delete = part))
            sent += Sent(deleted = part.size, anyDay = true).also { total += it }
        }
        return sent
    }

    /** What the hub took another way than by a post here, counted with the rest. */
    fun took(sent: Sent): Sent = sent.also { total += it }

    private fun sendSplitting(source: String, batch: List<Up>): Sent {
        try {
            post(payload(source, upsert = batch))
            return Sent(upserted = batch.size, days = daysOf(batch)).also { total += it }
        } catch (e: Refused) {
            if (e.code != BAD_REQUEST) throw e
            if (batch.size == 1) return Sent(skipped = 1).also { total += it }
            val half = batch.size / 2
            return sendSplitting(source, batch.subList(0, half)) + sendSplitting(source, batch.subList(half, batch.size))
        }
    }
}
