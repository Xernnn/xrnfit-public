package com.xern.xrnfit

import com.xern.xrnfit.sync.FullRead
import com.xern.xrnfit.sync.Kept
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** "Send all again" is longer than a job may run: a stopped one goes on where each kind got to. */
class FullReadTest {
    private class Memory : Kept {
        val values = HashMap<String, String>()
        override fun get(key: String): String? = values[key]
        override fun put(values: Map<String, String?>) = values.forEach { (k, v) -> if (v == null) this.values.remove(k) else this.values[k] = v }
    }

    /** Records as their times: [kind] has one a minute from [from], served three to a page. */
    private val held = mapOf("steps" to (0L until 10L).map { 60_000 * it }, "heart" to (0L until 4L).map { 60_000 * it + 30_000 })

    private suspend fun read(kind: String, from: Long, each: suspend (List<Long>) -> Unit) {
        held.getValue(kind).filter { it >= from }.chunked(3).forEach { each(it) }
    }

    private class Stopped : CancellationException("the job's time is up")

    @Test fun a_read_stopped_part_way_goes_on_from_each_kinds_cursor_and_keeps_its_first_token() = runBlocking {
        val kept = Memory()
        var tokens = 0
        val sent = mutableListOf<Long>()
        val full = FullRead<Long>(kept) { it }
        try {
            full.run("steps,heart", listOf("steps", "heart"), 0, { "token-${++tokens}" }, ::read) { page ->
                if (sent.size >= 6) throw Stopped()
                sent += page
            }
            fail("stopped")
        } catch (_: Stopped) {
            // JobScheduler stopped the job: its coroutine is cancelled mid-send.
        }
        assertEquals((0L until 6L).map { 60_000 * it }, sent)
        sent.clear()
        val token = full.run("steps,heart", listOf("steps", "heart"), 0, { "token-${++tokens}" }, ::read) { sent += it }
        assertEquals("token-1", token)
        assertEquals(1, tokens)
        // Only the last minute sent before is sent again.
        assertEquals((5L until 10L).map { 60_000 * it } + held.getValue("heart"), sent)
        assertTrue(kept.values.isEmpty())
    }

    @Test fun a_finished_kind_isnt_read_again() = runBlocking {
        val kept = Memory()
        val read = mutableListOf<String>()
        val full = FullRead<Long>(kept) { it }
        try {
            full.run("steps,heart", listOf("steps", "heart"), 0, { "t" }, { kind, from, each -> read += kind; read(kind, from, each) }) { page ->
                if (page.first() == 30_000L) throw Stopped()
            }
        } catch (_: Stopped) {
        }
        read.clear()
        full.run("steps,heart", listOf("steps", "heart"), 0, { "t" }, { kind, from, each -> read += kind; read(kind, from, each) }) {}
        assertEquals(listOf("heart"), read)
    }

    @Test fun starting_over_or_a_different_set_of_kinds_reads_from_day_one() = runBlocking {
        val kept = Memory()
        val full = FullRead<Long>(kept) { it }
        val stop: suspend (List<Long>) -> Unit = { throw Stopped() }
        runCatching { full.run("steps", listOf("steps"), 0, { "old" }, ::read, stop) }
        full.forget(listOf("steps"))
        val sent = mutableListOf<Long>()
        assertEquals("new", full.run("steps", listOf("steps"), 0, { "new" }, ::read) { sent += it })
        assertEquals(held.getValue("steps"), sent)

        runCatching { full.run("steps", listOf("steps"), 0, { "old" }, ::read, stop) }
        sent.clear()
        assertEquals("other", full.run("steps,heart", listOf("steps", "heart"), 0, { "other" }, ::read) { sent += it })
        assertEquals(held.getValue("steps") + held.getValue("heart"), sent)
    }
}
