package com.xern.xrnfit

import com.xern.xrnfit.data.DaysDoc
import com.xern.xrnfit.data.HealthNow
import com.xern.xrnfit.data.HubDocs
import com.xern.xrnfit.data.LIVE_MS
import com.xern.xrnfit.data.PAST_MS
import com.xern.xrnfit.data.PageCache
import com.xern.xrnfit.data.YEAR_MS
import com.xern.xrnfit.data.daysOfYears
import com.xern.xrnfit.data.lifeOf
import com.xern.xrnfit.health.SleepUp
import com.xern.xrnfit.health.StepsUp
import com.xern.xrnfit.health.WeightUp
import com.xern.xrnfit.sync.Outcome
import com.xern.xrnfit.sync.Sender
import com.xern.xrnfit.sync.Sent
import com.xern.xrnfit.sync.Uploader
import com.xern.xrnfit.sync.daysOf
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Opening the app nine times in two minutes sent the hub 37 requests a minute: every page asked
 * for each of its documents when it came on screen and again after every upload, sent anything or
 * not, with nothing shared between the pages, the totals' years and Moments.
 */
class HubDocsTest {
    private val dir = Files.createTempDirectory("xrnfit-docs").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val today = LocalDate.of(2026, 12, 16)
    private var nowMs = 1_800_000_000_000L
    private val asked = mutableListOf<String>()
    private var answer: suspend (String) -> String = { path -> days(path) }

    @After fun clean() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun days(path: String): String =
        if (path == HEALTH) """{"today":"$today","steps":4200}""" else """{"from":"x","to":"y","days":[{"date":"$today","steps":4200}]}"""

    private fun docs(disk: PageCache? = PageCache(File(dir, "pages"))) = HubDocs(
        ask = { path ->
            synchronized(asked) { asked += path }
            answer(path)
        },
        disk = disk,
        scope = scope,
        clock = { nowMs },
        today = { today },
    )

    private fun calls() = synchronized(asked) { asked.size }

    private fun at(day: LocalDate, hour: Int) = day.atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test fun two_callers_asking_for_one_path_at_once_share_one_request() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        answer = { path ->
            gate.await()
            days(path)
        }
        val docs = docs()
        val both = (1..2).map { async { docs.get(THIS_WEEK, DaysDoc.serializer()) } }
        withTimeout(5_000) { while (calls() == 0) delay(5) }
        delay(100)
        gate.complete(Unit)
        val got = both.awaitAll()
        assertEquals(1, calls())
        assertEquals(got[0], got[1])
    }

    @Test fun an_answer_within_a_minute_is_used_again_and_after_it_is_asked_for() = runBlocking {
        val docs = docs()
        docs.get(HEALTH, HealthNow.serializer())
        nowMs += LIVE_MS - 1_000
        docs.get(HEALTH, HealthNow.serializer())
        docs.get(HEALTH, HealthNow.serializer())
        assertEquals(1, calls())
        nowMs += 2_000
        docs.get(HEALTH, HealthNow.serializer())
        assertEquals(2, calls())
    }

    @Test fun an_upload_that_sent_nothing_makes_nothing_stale() = runBlocking {
        val docs = docs()
        docs.get(HEALTH, HealthNow.serializer())
        docs.get(THIS_WEEK, DaysDoc.serializer())
        val before = docs.changes.value
        val sender = Sender({ error("nothing to post") }, { nowMs })
        sender.send("xrnfit-watch", emptyList())
        Uploader.touch(docs, sender.total)
        Uploader.touch(docs, Sent())
        assertEquals(before, docs.changes.value)
        docs.get(HEALTH, HealthNow.serializer())
        docs.get(THIS_WEEK, DaysDoc.serializer())
        assertEquals(2, calls())
    }

    // An upload without Health Connect access returned before telling the documents what it had
    // sent: a weighing, a deletion or the watch's stress that went in the same run left the pages'
    // answers fresh, so the Weight page showed the hub's old weighings for up to a day.
    @Test fun what_went_before_health_connect_turned_out_unreadable_still_makes_its_days_stale() = runBlocking {
        val docs = docs()
        docs.get(THIS_WEEK, DaysDoc.serializer())
        docs.get(LAST_WEEK, DaysDoc.serializer())
        val sender = Sender({}, { at(today, 12) })
        val outcome = Uploader.upload(
            sender,
            docs,
            direct = { sender.send("xrnfit-scale", listOf(WeightUp("scale-1", at(today, 7), 70.4))) },
            healthConnect = { null },
            blocked = { Outcome.NoPermission },
        )
        assertEquals(Outcome.NoPermission, outcome)
        assertFalse(docs.isFresh(THIS_WEEK))
        assertTrue(docs.isFresh(LAST_WEEK))
    }

    @Test fun todays_upload_leaves_a_past_range_alone_and_makes_todays_stale() = runBlocking {
        val docs = docs()
        docs.get(LAST_WEEK, DaysDoc.serializer())
        docs.get(THIS_WEEK, DaysDoc.serializer())
        docs.get(HEALTH, HealthNow.serializer())
        assertEquals(3, calls())
        val sender = Sender({}, { at(today, 12) })
        sender.send("xrnfit-watch", listOf(StepsUp("s1", at(today, 10), at(today, 10) + 60_000, 120)))
        Uploader.touch(docs, sender.total)
        assertFalse(docs.isFresh(THIS_WEEK))
        assertTrue(docs.isFresh(LAST_WEEK))
        docs.get(LAST_WEEK, DaysDoc.serializer())
        assertEquals(3, calls())
        docs.get(THIS_WEEK, DaysDoc.serializer())
        docs.get(HEALTH, HealthNow.serializer())
        assertEquals(5, calls())
    }

    @Test fun an_upload_about_a_past_day_makes_the_ranges_holding_it_stale() = runBlocking {
        val docs = docs()
        docs.get(LAST_WEEK, DaysDoc.serializer())
        docs.touched(setOf(LocalDate.of(2026, 12, 9)))
        docs.get(LAST_WEEK, DaysDoc.serializer())
        assertEquals(2, calls())
        // A deletion doesn't say its day: everything goes stale.
        docs.touched(emptySet(), all = true)
        docs.get(LAST_WEEK, DaysDoc.serializer())
        assertEquals(3, calls())
    }

    @Test fun a_past_year_comes_from_disk_after_a_restart() = runBlocking {
        docs().get(YEAR_2024, DaysDoc.serializer())
        assertEquals(1, calls())
        nowMs += 6 * PAST_MS
        val again = docs()
        val got = again.get(YEAR_2024, DaysDoc.serializer())
        assertEquals(1, calls())
        assertEquals(4200.0, got.days.single().steps!!, 0.0)
        // A range of past days that isn't a whole year lasts a day.
        again.get(LAST_WEEK, DaysDoc.serializer())
        nowMs += PAST_MS + 1
        docs().get(LAST_WEEK, DaysDoc.serializer())
        assertEquals(3, calls())
    }

    // A past year was kept for good, so 2025's days imported from the laptop, or a hub update that
    // counts days anew, never showed in the totals, the streaks or the top 10 until signing out.
    @Test fun a_past_year_is_asked_for_again_after_a_week() = runBlocking {
        docs().get(YEAR_2024, DaysDoc.serializer())
        nowMs += YEAR_MS + 1
        val again = docs()
        assertFalse(again.isFresh(YEAR_2024))
        again.get(YEAR_2024, DaysDoc.serializer())
        assertEquals(2, calls())
    }

    @Test fun after_an_update_every_answer_kept_is_asked_for_again_and_shows_meanwhile() = runBlocking {
        docs(PageCache(File(dir, "pages"), version = 41)).get(YEAR_2024, DaysDoc.serializer())
        val updated = docs(PageCache(File(dir, "pages"), version = 42))
        assertEquals(4200.0, updated.kept(YEAR_2024, DaysDoc.serializer())!!.days.single().steps!!, 0.0)
        assertFalse(updated.isFresh(YEAR_2024))
        updated.get(YEAR_2024, DaysDoc.serializer())
        assertEquals(2, calls())
        // Asked for by the new version, it lasts its week again.
        docs(PageCache(File(dir, "pages"), version = 42)).get(YEAR_2024, DaysDoc.serializer())
        assertEquals(2, calls())
    }

    @Test fun a_past_year_an_upload_changed_is_asked_for_again_even_after_a_restart() = runBlocking {
        val docs = docs()
        docs.get(YEAR_2024, DaysDoc.serializer())
        docs.touched(setOf(LocalDate.of(2024, 3, 3)))
        docs().get(YEAR_2024, DaysDoc.serializer())
        assertEquals(2, calls())
    }

    // A pull on the totals asked the hub only for this year, so a past year that changed there by
    // another way than this phone's uploads couldn't be brought up to date at all.
    @Test fun a_pull_asks_for_every_year_and_a_year_that_fails_shows_its_last_answer() = runBlocking {
        val docs = docs()
        val years = listOf(YEAR_2024, YEAR_2025, "api/v1/health/days?from=2026-01-01&to=2026-12-16")
        val fetch: suspend (String, Boolean) -> DaysDoc = { path, force -> docs.get(path, DaysDoc.serializer(), force) }
        val kept: suspend (String) -> DaysDoc? = { path -> docs.kept(path, DaysDoc.serializer()) }
        assertEquals(3, daysOfYears(years, false, fetch, kept).first.size)
        daysOfYears(years, false, fetch, kept)
        assertEquals(3, calls())
        daysOfYears(years, true, fetch, kept)
        assertEquals(6, calls())
        assertEquals(years, synchronized(asked) { asked.drop(3) })
        answer = { path -> if (path == YEAR_2025) throw com.xern.xrnfit.data.Unreachable() else days(path) }
        val (got, failed) = daysOfYears(years, true, fetch, kept)
        assertEquals(3, got.size)
        assertEquals(com.xern.xrnfit.data.Unreachable().message, failed)
    }

    @Test fun the_last_answer_shows_from_disk_while_a_fresh_one_is_on_its_way() = runBlocking {
        docs().get(THIS_WEEK, DaysDoc.serializer())
        nowMs += 2 * LIVE_MS
        val after = docs()
        assertNull(after.cached(THIS_WEEK, DaysDoc.serializer()))
        val kept = after.kept(THIS_WEEK, DaysDoc.serializer())
        assertEquals(today.toString(), kept!!.days.single().date)
        assertEquals(1, calls())
        assertFalse(after.isFresh(THIS_WEEK))
    }

    @Test fun a_request_nobody_waits_for_is_cancelled_and_one_still_wanted_goes_on() = runBlocking {
        val started = AtomicInteger()
        val stopped = AtomicInteger()
        val gate = CompletableDeferred<Unit>()
        answer = { path ->
            started.incrementAndGet()
            try {
                if (path == STEPS_DAY) awaitCancellation()
                gate.await()
                days(path)
            } finally {
                if (!gate.isCompleted) stopped.incrementAndGet()
            }
        }
        val docs = docs()
        val alone = launch { docs.get(STEPS_DAY, DaysDoc.serializer()) }
        val first = launch { docs.get(THIS_WEEK, DaysDoc.serializer()) }
        val second = async { docs.get(THIS_WEEK, DaysDoc.serializer()) }
        withTimeout(5_000) { while (started.get() < 2) delay(5) }
        alone.cancelAndJoin()
        first.cancelAndJoin()
        withTimeout(5_000) { while (stopped.get() < 1) delay(5) }
        delay(100)
        // The day stepped away from was cut off; the week another caller still wants wasn't.
        assertEquals(1, stopped.get())
        gate.complete(Unit)
        assertEquals(today.toString(), second.await().days.single().date)
        assertEquals(2, calls())
    }

    @Test fun at_most_three_requests_go_at_once() = runBlocking {
        val running = AtomicInteger()
        var most = 0
        val gate = CompletableDeferred<Unit>()
        answer = { path ->
            val n = running.incrementAndGet()
            synchronized(this@HubDocsTest) { most = maxOf(most, n) }
            gate.await()
            running.decrementAndGet()
            days(path)
        }
        val docs = docs()
        val all = (1..6).map { i -> async { docs.get("api/v1/health/heart-rate?from=2026-12-0$i&to=2026-12-0$i", DaysDoc.serializer()) } }
        withTimeout(5_000) { while (calls() < 3) delay(5) }
        delay(100)
        assertEquals(3, calls())
        gate.complete(Unit)
        all.awaitAll()
        assertEquals(6, calls())
        assertEquals(3, most)
    }

    @Test fun an_answer_on_its_way_when_an_upload_changed_its_days_is_asked_for_again() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        answer = { path ->
            gate.await()
            days(path)
        }
        val docs = docs()
        val first = async { docs.get(THIS_WEEK, DaysDoc.serializer()) }
        withTimeout(5_000) { while (calls() == 0) delay(5) }
        docs.touched(setOf(today))
        gate.complete(Unit)
        first.await()
        assertFalse(docs.isFresh(THIS_WEEK))
        docs.get(THIS_WEEK, DaysDoc.serializer())
        assertEquals(2, calls())
    }

    private fun daysWith(steps: Int) = """{"from":"x","to":"y","days":[{"date":"$today","steps":$steps}]}"""

    /** Each request waits for its own gate, the first for the first, and answers 4200 steps before the upload and 5000 after. */
    private fun twoRequests(): List<CompletableDeferred<Unit>> {
        val gates = listOf(CompletableDeferred<Unit>(), CompletableDeferred<Unit>())
        val n = AtomicInteger()
        answer = { _ ->
            val i = n.getAndIncrement()
            gates[i].await()
            daysWith(if (i == 0) 4200 else 5000)
        }
        return gates
    }

    // The week's timer started a request; a watch round's upload landed while it waited its turn on
    // the hub; the streaks, woken by the upload, joined that request and got the answer from before
    // it, and then waited for the next upload that sent something.
    @Test fun a_caller_after_an_upload_does_not_join_a_request_from_before_it() = runBlocking {
        val gates = twoRequests()
        val docs = docs()
        val before = async { docs.get(THIS_WEEK, DaysDoc.serializer()) }
        withTimeout(5_000) { while (calls() == 0) delay(5) }
        docs.touched(setOf(today))
        val after = async { docs.get(THIS_WEEK, DaysDoc.serializer()) }
        withTimeout(5_000) { while (calls() < 2) delay(5) }
        gates.forEach { it.complete(Unit) }
        assertEquals(4200.0, before.await().days.single().steps!!, 0.0)
        assertEquals(5000.0, after.await().days.single().steps!!, 0.0)
        assertEquals(5000.0, docs.cached(THIS_WEEK, DaysDoc.serializer())!!.days.single().steps!!, 0.0)
        assertTrue(docs.isFresh(THIS_WEEK))
    }

    @Test fun an_answer_from_before_an_upload_coming_last_does_not_replace_the_newer_one() = runBlocking {
        val gates = twoRequests()
        val docs = docs()
        val before = async { docs.get(THIS_WEEK, DaysDoc.serializer()) }
        withTimeout(5_000) { while (calls() == 0) delay(5) }
        docs.touched(setOf(today))
        val after = async { docs.get(THIS_WEEK, DaysDoc.serializer()) }
        withTimeout(5_000) { while (calls() < 2) delay(5) }
        gates[1].complete(Unit)
        after.await()
        gates[0].complete(Unit)
        before.await()
        assertEquals(5000.0, docs.cached(THIS_WEEK, DaysDoc.serializer())!!.days.single().steps!!, 0.0)
        assertTrue(docs.isFresh(THIS_WEEK))
        assertEquals(5000.0, docs().get(THIS_WEEK, DaysDoc.serializer()).days.single().steps!!, 0.0)
        assertEquals(2, calls())
    }

    // An upload landing between an answer's write to memory and its write to disk left the copy on
    // disk "fresh": after a restart a past year the upload had changed wasn't asked for again.
    @Test fun an_upload_between_keeping_an_answer_and_writing_it_down_leaves_it_old_on_disk() = runBlocking {
        var docs: HubDocs? = null
        val armed = java.util.concurrent.atomic.AtomicBoolean(false)
        // The upload comes just as the answer is to go to disk, its write to memory done.
        val io = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                if (armed.compareAndSet(true, false)) docs!!.touched(setOf(LocalDate.of(2024, 3, 3)))
                Dispatchers.IO.dispatch(context, block)
            }
        }
        docs = HubDocs(
            ask = { path ->
                synchronized(asked) { asked += path }
                days(path).also { armed.set(true) }
            },
            disk = PageCache(File(dir, "pages")),
            scope = scope,
            clock = { nowMs },
            today = { today },
            io = io,
        )
        docs.get(YEAR_2024, DaysDoc.serializer())
        assertFalse(docs.isFresh(YEAR_2024))
        docs().get(YEAR_2024, DaysDoc.serializer())
        assertEquals(2, calls())
    }

    // A request that had its answer as everything was cleared (signing out, or in to another
    // account) still kept it, so the old account's answer showed after.
    @Test fun a_request_answering_as_everything_is_cleared_keeps_its_answer_out() = runBlocking {
        var docs: HubDocs? = null
        val armed = java.util.concurrent.atomic.AtomicBoolean(false)
        docs = HubDocs(
            ask = { path ->
                synchronized(asked) { asked += path }
                days(path).also { armed.set(true) }
            },
            disk = PageCache(File(dir, "pages")),
            scope = scope,
            // Read as the answer is in, just before it's kept: the clear comes then.
            clock = {
                if (armed.compareAndSet(true, false)) runBlocking { docs!!.clear() }
                nowMs
            },
            today = { today },
        )
        runCatching { docs.get(THIS_WEEK, DaysDoc.serializer()) }
        delay(100)
        assertNull(docs.cached(THIS_WEEK, DaysDoc.serializer()))
        assertNull(docs.kept(THIS_WEEK, DaysDoc.serializer()))
        assertNull(docs().kept(THIS_WEEK, DaysDoc.serializer()))
    }

    @Test fun a_write_that_comes_after_the_disk_was_cleared_is_left_out() {
        val cache = PageCache(File(dir, "pages"))
        cache.write(THIS_WEEK, "{}", 1_000L) { false }
        assertNull(cache.read(THIS_WEEK))
        assertEquals(0L, cache.fetchedAt(THIS_WEEK))
    }

    @Test fun how_long_each_answer_stays_fresh() {
        assertEquals(LIVE_MS, lifeOf(HEALTH, today))
        assertEquals(LIVE_MS, lifeOf(THIS_WEEK, today))
        assertEquals(LIVE_MS, lifeOf("api/v1/health/days?from=2026-01-01&to=2026-12-31", today))
        assertEquals(PAST_MS, lifeOf(LAST_WEEK, today))
        assertEquals(PAST_MS, lifeOf("api/v1/health/days?from=2026-01-01&to=2026-12-15", today))
        assertEquals(YEAR_MS, lifeOf(YEAR_2024, today))
    }

    @Test fun an_upload_names_the_days_its_records_fall_on() {
        val night = SleepUp("n", at(today.minusDays(1), 23), at(today, 7), emptyList())
        val toMidnight = StepsUp("s", at(today.minusDays(2), 23), at(today.minusDays(1), 0), 300)
        assertEquals(setOf(today.minusDays(1), today), daysOf(listOf(night)))
        assertEquals(setOf(today.minusDays(2)), daysOf(listOf(toMidnight)))
    }

    @Test fun a_send_that_stops_part_way_still_says_what_the_hub_took() {
        var posts = 0
        val sender = Sender({ if (++posts > 1) throw com.xern.xrnfit.data.Unreachable() }, { at(today, 12) })
        val first = (0 until 500).map { StepsUp("a$it", at(today, 9), at(today, 9) + 60_000, 1) }
        val second = (0 until 10).map { StepsUp("b$it", at(today.minusDays(3), 9), at(today.minusDays(3), 9) + 60_000, 1) }
        runCatching { sender.send("xrnfit-watch", first + second) }
        assertEquals(500, sender.total.upserted)
        assertEquals(setOf(today), sender.total.days)
    }

    private companion object {
        const val HEALTH = "api/v1/health"
        const val THIS_WEEK = "api/v1/health/days?from=2026-11-09&to=2026-12-16"
        const val LAST_WEEK = "api/v1/health/days?from=2026-12-07&to=2026-12-13"
        const val YEAR_2024 = "api/v1/health/days?from=2024-01-01&to=2024-12-31"
        const val YEAR_2025 = "api/v1/health/days?from=2025-01-01&to=2025-12-31"
        const val STEPS_DAY = "api/v1/health/steps?from=2026-12-15&to=2026-12-15&every=1"
    }
}
