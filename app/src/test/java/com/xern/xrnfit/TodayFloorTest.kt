package com.xern.xrnfit

import com.xern.xrnfit.data.StepTier
import com.xern.xrnfit.data.momentsDue
import com.xern.xrnfit.data.watchGoal
import com.xern.xrnfit.sync.TodayState
import com.xern.xrnfit.sync.todaySteps
import com.xern.xrnfit.watch.FaceSteps
import com.xern.xrnfit.watch.WatchSteps
import com.xern.xrnfit.watch.WatchWeather
import com.xern.xrnfit.watch.WeatherSent
import com.xern.xrnfit.watch.raisesToday
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * Today's steps never fewer than the watch's own count from its files: the hub has the watch's
 * minutes only once an upload has carried them, and the count is the watch's at once. Made-up figures.
 */
class TodayFloorTest {
    private val today = LocalDate.of(2026, 12, 17)
    private fun watch(steps: Int, day: LocalDate = today, at: Long = 0L) = WatchSteps(day.toEpochDay(), steps, at)

    @Test fun the_watchs_own_count_is_a_floor_under_the_hubs() {
        assertEquals(7_400.0, todaySteps(6_100.0, watch(7_400), today)!!, 0.0)
        // The phone counted more (the watch was off for a while): the hub's stands.
        assertEquals(9_000.0, todaySteps(9_000.0, watch(7_400), today)!!, 0.0)
        // Nothing from the hub yet today.
        assertEquals(1_200.0, todaySteps(null, watch(1_200), today)!!, 0.0)
        assertEquals(6_100.0, todaySteps(6_100.0, null, today)!!, 0.0)
        assertNull(todaySteps(null, watch(0), today))
    }

    @Test fun a_reading_from_another_day_says_nothing_of_today() {
        assertEquals(300.0, todaySteps(300.0, watch(15_000, today.minusDays(1)), today)!!, 0.0)
        assertNull(todaySteps(null, watch(15_000, today.minusDays(1)), today))
    }

    // The widgets, the watch's goal and its faces read today through stepsOn: they showed the
    // phone's count all day while the watch's own climbed past it.
    @Test fun todays_figure_is_never_fewer_than_the_watchs_own() {
        val s = TodayState(day = today.toString(), steps = 4_000.0, watch = watch(5_250))
        assertEquals(5_250.0, s.stepsOn(today)!!, 0.0)
        // At midnight the new day starts at nothing, whatever the watch said the day before.
        assertNull(s.stepsOn(today.plusDays(1)))
        // The hub hasn't been asked today yet: the watch's count alone.
        assertEquals(5_250.0, s.copy(day = today.minusDays(1).toString()).stepsOn(today)!!, 0.0)
    }

    @Test fun the_days_highest_reading_stands() {
        val s = TodayState(day = today.toString(), steps = 1_000.0).withWatch(watch(6_000, at = 1L))
        // A watch that restarted may count from nothing again: the steps walked stay counted.
        val after = s.withWatch(watch(2_000, at = 2L))
        assertEquals(watch(6_000, at = 2L), after.watch)
        assertEquals(watch(6_500, at = 3L), after.withWatch(watch(6_500, at = 3L)).watch)
        // A new day's reading replaces the last day's, however low.
        assertEquals(watch(40, today.plusDays(1), 4L), after.withWatch(watch(40, today.plusDays(1), 4L)).watch)
    }

    @Test fun only_a_reading_that_raises_today_moves_anything() {
        val before = TodayState(day = today.toString(), steps = 8_000.0, watch = watch(7_000))
        assertFalse(raisesToday(before, before.withWatch(watch(7_900)), today))
        assertTrue(raisesToday(before, before.withWatch(watch(8_300)), today))
    }

    // The faces show what goes with the weather: a reading that raises today sends "now" again,
    // without waiting for the half hour.
    @Test fun a_raised_count_sends_the_faces_weather_again() {
        val at = ZonedDateTime.of(2026, 12, 17, 15, 0, 0, 0, ZoneOffset.ofHours(11))
        val before = TodayState(day = today.toString(), steps = 6_100.0)
        val after = before.withWatch(watch(7_400))
        val sent = WeatherSent()
        val link = Any()
        val first = WatchWeather.plan(null, at, FaceSteps.of(before.stepsOn(today)))
        sent.sent(link, first, 0L, sent.due(link, first, 0L))
        val next = WatchWeather.plan(null, at, FaceSteps.of(after.stepsOn(today)))
        assertEquals(7_400, next.now.steps)
        assertTrue(sent.due(link, next, 60_000L).now)
    }

    @Test fun the_medals_and_the_watchs_goal_go_by_the_watchs_count() {
        val steps = todaySteps(9_000.0, watch(10_400), today)
        val (due, _) = momentsDue(today, steps, 10_000, emptyList(), com.xern.xrnfit.data.Marked())
        // The goal reached on the watch's count, though the hub's is short of it.
        assertEquals(StepTier.BRONZE, due.single().tier)
        assertEquals(10_400L, due.single().steps)
        // The watch counts on toward the next colour, one and a half goals.
        assertEquals(15_000, watchGoal(steps, 10_000, nextColour = true))
    }
}
