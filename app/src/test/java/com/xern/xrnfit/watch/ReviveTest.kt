package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.Revival.Do
import org.junit.Assert.assertEquals
import org.junit.Test

/** The hourly job starting the watch's service again after HyperOS killed it, without a loop. */
class ReviveTest {
    private val minute = 60_000L
    private val hour = 60 * minute

    /**
     * A day of hourly jobs, each up to the job's window early or late, with the service killed
     * again after every start: what each job did.
     */
    private fun dayOfKills(jobs: Int = 24): List<Pair<Long, Do>> {
        var r = Revival()
        var at = 0L
        val out = mutableListOf<Pair<Long, Do>>()
        repeat(jobs) { i ->
            val (step, next) = r.next(wanted = true, running = false, now = at)
            out += at to step
            r = next
            at += hour + if (i % 2 == 0) -Revival.SLACK_MS else Revival.SLACK_MS
        }
        return out
    }

    @Test fun a_killed_service_is_started_at_the_next_job() {
        val (step, kept) = Revival().next(wanted = true, running = false, now = 5 * hour)
        assertEquals(Do.START, step)
        assertEquals(Revival(1, 5 * hour), kept)
    }

    @Test fun a_service_killed_after_every_start_is_tried_four_times_with_growing_waits_then_left() {
        val starts = dayOfKills().filter { it.second == Do.START }.map { it.first }
        assertEquals(Revival.MAX_TRIES, starts.size)
        // An hour, then two, then four (give or take the job's window).
        val gaps = starts.zipWithNext { a, b -> b - a }
        assertEquals(listOf(1L, 2L, 4L), gaps.map { (it + 30 * minute) / hour })
        assertEquals(Do.GIVEN_UP, dayOfKills().last().second)
    }

    @Test fun given_up_it_stays_given_up_however_long_it_waits() {
        val r = Revival(Revival.MAX_TRIES, 0L)
        assertEquals(Do.GIVEN_UP, r.next(true, false, 30 * 24 * hour).first)
    }

    @Test fun opening_the_app_lets_it_try_again() {
        // WatchRevive.reset keeps a fresh Revival.
        assertEquals(Do.START, Revival().next(true, false, 100 * hour).first)
    }

    @Test fun a_start_that_held_clears_the_tries() {
        val (step, kept) = Revival(3, 0L).next(wanted = true, running = true, now = hour)
        assertEquals(Do.NOTHING, step)
        assertEquals(Revival(), kept)
        // Killed much later, it's a first try again, not a fourth.
        assertEquals(Revival(1, 9 * hour), kept.next(true, false, 9 * hour).second)
    }

    @Test fun nothing_is_started_for_a_watch_that_isnt_set_up() {
        val (step, kept) = Revival(2, 0L).next(wanted = false, running = false, now = 10 * hour)
        assertEquals(Do.NOTHING, step)
        assertEquals(Revival(), kept)
    }

    @Test fun a_running_service_is_left_alone() {
        assertEquals(Do.NOTHING, Revival().next(true, true, 0L).first)
    }

    @Test fun a_job_early_by_its_window_still_counts_as_due() {
        val r = Revival(1, 0L)
        assertEquals(Do.WAIT, r.next(true, false, hour - Revival.SLACK_MS - minute).first)
        assertEquals(Do.START, r.next(true, false, hour - Revival.SLACK_MS).first)
    }

    @Test fun a_clock_set_back_does_not_make_it_wait_for_ever() {
        assertEquals(Do.START, Revival(1, 50 * hour).next(true, false, 10 * hour).first)
    }

    @Test fun the_waits_double() {
        assertEquals(listOf(hour, 2 * hour, 4 * hour), (1..3).map(Revival::waitAfter))
    }
}
