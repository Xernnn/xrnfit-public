package com.xern.xrnfit.watch

import com.xern.xrnfit.sync.StepRow
import com.xern.xrnfit.sync.TodayState
import com.xern.xrnfit.sync.countHere
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The faces' count during a walk, on a pretend clock. */
class StepsSoonerTest {
    private val min = 60_000L

    /** Runs [followWalks] on a clock of its own until [until]; [moves] are when the motion sensor would ring. */
    private fun follow(moves: List<Long>, until: Long, late: Double = 1.0, look: (Long) -> Boolean): List<Long> {
        var now = 0L
        val looks = ArrayList<Long>()
        fun to(at: Long) {
            if (at > until) throw CancellationException("the end")
            now = at
        }
        try {
            runBlocking {
                followWalks(
                    moved = { to(moves.firstOrNull { it >= now } ?: Long.MAX_VALUE) },
                    pause = { to(now + (it * late).toLong()) },
                    rest = { to(now + it) },
                    look = { looks += now; look(now) },
                )
            }
        } catch (_: CancellationException) {
        }
        return looks
    }

    // The faces' count came back from the hub after an upload, up to an hour later. A walk of 100
    // steps a minute, a record a minute, the hub's figure standing still at 1,000 all along.
    @Test fun a_walk_reaches_the_faces_within_two_and_a_half_minutes_without_an_upload() {
        val today = LocalDate.of(2026, 12, 23)
        val midnight = today.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val walk = 10 * min..40 * min
        fun rows(now: Long) = (0 until 30).map { StepRow("phone", "p", midnight + (10 + it) * min, midnight + (11 + it) * min, 100) }
            .filter { it.end <= midnight + now } + StepRow("phone", "p", midnight, midnight + min, 1_000)
        val sent = WeatherSent()
        val link = Any()
        val sends = ArrayList<Pair<Long, Int>>()
        var state = TodayState(day = today.toString(), steps = 1_000.0)
        val at = ZonedDateTime.of(2026, 12, 23, 9, 0, 0, 0, ZoneOffset.UTC)
        WatchWeather.plan(null, at, 1_000).let { sent.sent(link, it, 0L, sent.due(link, it, 0L)) }
        follow(listOf(10 * min + 10_000), 70 * min, late = 1.75) { now ->
            val was = state
            val count = countHere(rows(now), midnight, midnight + 24 * 60 * min)!!.roundToInt()
            state = state.copy(local = WatchSteps(today.toEpochDay(), count, now))
            val plan = WatchWeather.plan(null, at, FaceSteps.of(state.stepsOn(today)))
            if (raisesToday(was, state, today)) {
                val due = sent.due(link, plan, 0L)
                assertTrue(due.now)
                sent.sent(link, plan, 0L, due)
                sends += now to plan.now.steps
            }
            count > (was.local?.steps ?: 0)
        }
        for (m in 13..40) {
            val shown = sends.last { it.first <= m * min }.second
            val walked = 1_000 + (m * min - walk.first).toInt() / min.toInt() * 100
            assertTrue("$m min: $shown of $walked", walked - shown <= 250)
        }
        assertEquals(4_000, sends.last().second)
        // Never two sends closer than a look apart, nor one that says the same.
        assertTrue(sends.zipWithNext().all { (a, b) -> b.first - a.first >= StepsSooner.LOOK_EVERY_MS && b.second > a.second })
        assertTrue(sends.last().first < 43 * min)
    }

    @Test fun nothing_is_looked_at_while_the_phone_lies_still() {
        assertEquals(emptyList<Long>(), follow(emptyList(), 600 * min) { true })
    }

    @Test fun a_walk_ends_after_five_looks_without_a_step() {
        val looks = follow(listOf(0L), 600 * min) { it < 10 * min }
        assertEquals(StepsSooner.QUIET_LOOKS, looks.count { it >= 10 * min })
    }

    // The motion sensor rings in a car too: it rests between, so an hour's ride isn't an hour of looks.
    @Test fun a_ride_without_steps_is_looked_at_half_the_time_at_most() {
        val looks = follow((0..3_600L).map { it * 1_000 }, 60 * min) { false }
        assertTrue("${looks.size}", looks.size <= 42)
        assertTrue(looks.zipWithNext().any { (a, b) -> b - a >= StepsSooner.NO_STEPS_REST_MS })
    }

    @Test fun a_long_walk_asks_for_the_watchs_files_before_the_hour() {
        assertTrue(StepsSooner.roundDue(1_000, 1_100, 20 * min))
        assertFalse(StepsSooner.roundDue(1_000, 1_099, 50 * min))
        assertFalse(StepsSooner.roundDue(1_000, 3_000, 19 * min))
        assertFalse(StepsSooner.roundDue(null, 3_000, 60 * min))
    }
}
