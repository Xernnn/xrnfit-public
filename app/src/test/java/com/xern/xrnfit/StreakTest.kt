package com.xern.xrnfit

import com.xern.xrnfit.data.streak
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** The current streak beside the steps ring: days in a row on the goal, Google Fit's way. */
class StreakTest {
    private fun d(s: String) = LocalDate.parse(s)

    // Made-up days, a goal of 6,000: on goal from the 10th to the 13th, then the 14th short.
    private val days = mapOf(
        d("2026-11-08") to 7000.0,
        d("2026-11-09") to 2000.0,
        d("2026-11-10") to 6000.0,
        d("2026-11-11") to 9000.0,
        d("2026-11-12") to 15000.0,
        d("2026-11-13") to 6400.0,
        d("2026-11-14") to 3100.0,
    )

    @Test fun a_day_still_going_does_not_break_the_run_until_it_is_over() {
        // The 14th is today and 3,100 so far: the four days before still stand.
        assertEquals(4, streak(days, 6000, d("2026-11-14"), today = d("2026-11-14")))
        // Once on goal, today counts too.
        assertEquals(5, streak(days + (d("2026-11-14") to 6100.0), 6000, d("2026-11-14"), today = d("2026-11-14")))
        // Seen the next day, the 14th was short: no run.
        assertEquals(0, streak(days, 6000, d("2026-11-14"), today = d("2026-11-15")))
    }

    @Test fun a_day_before_today_counts_the_run_that_ended_on_it() {
        assertEquals(3, streak(days, 6000, d("2026-11-12"), today = d("2026-11-14")))
        assertEquals(1, streak(days, 6000, d("2026-11-08"), today = d("2026-11-14")))
        assertEquals(0, streak(days, 6000, d("2026-11-09"), today = d("2026-11-14")))
    }

    @Test fun a_day_without_a_figure_breaks_the_run() {
        // The hub didn't list the 11th (the watch was off), or listed it without steps.
        assertEquals(2, streak(days - d("2026-11-11"), 6000, d("2026-11-13"), today = d("2026-11-13")))
        assertEquals(2, streak(days + (d("2026-11-11") to null), 6000, d("2026-11-13"), today = d("2026-11-13")))
        assertEquals(0, streak(emptyMap(), 6000, d("2026-11-13"), today = d("2026-11-13")))
    }

    @Test fun a_day_counts_from_the_goal_itself_as_the_bronze_tier_does() {
        assertEquals(1, streak(mapOf(d("2026-11-10") to 6000.0), 6000, d("2026-11-10"), today = d("2026-11-11")))
        assertEquals(0, streak(mapOf(d("2026-11-10") to 5999.0), 6000, d("2026-11-10"), today = d("2026-11-11")))
    }
}
