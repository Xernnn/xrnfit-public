package com.xern.xrnfit

import com.xern.xrnfit.sync.StepRow
import com.xern.xrnfit.sync.TodayState
import com.xern.xrnfit.sync.countHere
import com.xern.xrnfit.sync.moreSteps
import com.xern.xrnfit.watch.WatchSteps
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The day's steps counted on the phone, by the hub's own rule (xrnhub hublib/health.py, `winners`). Made-up figures. */
class CountHereTest {
    private val min = 60_000L
    private val day0 = 1_766_000_000_000L
    private val day1 = day0 + 24 * 60 * min

    private fun row(source: String, from: Long, to: Long, steps: Long, origin: String = source) =
        StepRow(source, origin, day0 + from * min, day0 + to * min, steps)

    private fun count(vararg rows: StepRow) = countHere(rows.toList(), day0, day1)

    @Test fun each_quarter_hour_counts_the_higher_and_never_both() {
        assertEquals(
            900.0 + 700.0,
            count(
                row("phone", 0, 10, 900), row("xrnfit-watch", 0, 10, 800),
                row("phone", 15, 20, 100), row("xrnfit-watch", 16, 20, 700),
            )!!,
            0.001,
        )
    }

    @Test fun a_record_across_a_quarter_hours_edge_is_shared_out_by_time() {
        // 10 of its 30 minutes in the first quarter: 100 of 300, where the watch has 250.
        assertEquals(250.0 + 150.0 + 50.0, count(row("phone", 5, 35, 300), row("xrnfit-watch", 0, 5, 250))!!, 0.001)
    }

    @Test fun only_records_that_start_in_the_day_count() {
        assertEquals(40.0, count(row("phone", -5, 5, 500), row("phone", 6, 7, 40), row("phone", 24 * 60, 24 * 60 + 1, 9))!!, 0.001)
    }

    @Test fun the_phones_counter_under_two_package_names_counts_a_record_once() {
        assertEquals(130.0, count(row("phone", 0, 1, 100, "a"), row("phone", 0, 1, 100, "b"), row("phone", 1, 2, 30, "b"))!!, 0.001)
    }

    @Test fun another_apps_steps_are_left_to_the_hub() {
        assertNull(count(row("com.example.steps", 0, 10, 5_000)))
        assertEquals(20.0, count(row("com.example.steps", 0, 10, 5_000), row("phone", 0, 1, 20))!!, 0.001)
    }

    private val today = LocalDate.of(2026, 12, 23)
    private fun steps(n: Int, day: LocalDate = today) = WatchSteps(day.toEpochDay(), n, 0L)

    // The widgets, and the count the faces get with the weather, read stepsOn: during a walk it stood
    // at the hub's figure from the last upload.
    @Test fun todays_figure_follows_the_phones_count_before_the_hub_has_it() {
        val s = TodayState(day = today.toString(), steps = 4_000.0, watch = steps(3_200), local = steps(4_650))
        assertEquals(4_650.0, s.stepsOn(today)!!, 0.0)
        // Once the hub has more (it had the watch's file), its figure stands.
        assertEquals(4_800.0, s.copy(steps = 4_800.0).stepsOn(today)!!, 0.0)
        assertNull(s.stepsOn(today.plusDays(1)))
    }

    @Test fun the_pages_take_the_later_day_then_the_higher_count() {
        assertEquals(steps(500), moreSteps(steps(500), steps(400)))
        assertEquals(steps(3), moreSteps(steps(9_000, today.minusDays(1)), steps(3)))
        assertEquals(steps(7), moreSteps(null, steps(7)))
        assertNull(moreSteps(null, null))
    }
}
