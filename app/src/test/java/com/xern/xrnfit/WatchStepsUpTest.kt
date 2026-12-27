package com.xern.xrnfit

import com.xern.xrnfit.sync.TodayState
import com.xern.xrnfit.sync.liveBody
import com.xern.xrnfit.sync.watchStepsDue
import com.xern.xrnfit.watch.WatchSteps
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** When the watch's own count of today goes to the hub, and what it says. */
class WatchStepsUpTest {
    private val today = LocalDate.of(2026, 3, 14)
    private fun reading(steps: Int, day: LocalDate = today, at: Long = 1_000L) = WatchSteps(day.toEpochDay(), steps, at)

    @Test
    fun aNewCountGoes() {
        assertEquals(reading(6200), watchStepsDue(TodayState(watch = reading(6200)), today))
    }

    @Test
    fun onlyWhenItClimbedSinceTheLastSent() {
        assertNull(watchStepsDue(TodayState(watch = reading(6200), watchSent = reading(6200)), today))
        assertNull(watchStepsDue(TodayState(watch = reading(6100), watchSent = reading(6200)), today))
        assertEquals(reading(6300), watchStepsDue(TodayState(watch = reading(6300), watchSent = reading(6200)), today))
    }

    @Test
    fun yesterdaysSentSaysNothingOfToday() {
        val sent = reading(15_000, today.minusDays(1))
        assertEquals(reading(800), watchStepsDue(TodayState(watch = reading(800), watchSent = sent), today))
    }

    @Test
    fun nothingGoesForAnotherDayOrNoSteps() {
        assertNull(watchStepsDue(TodayState(), today))
        assertNull(watchStepsDue(TodayState(watch = reading(9000, today.minusDays(1))), today))
        assertNull(watchStepsDue(TodayState(watch = reading(0)), today))
    }

    @Test
    fun theBodyNamesTheWatchsDay() {
        assertEquals("""{"day":"2026-03-14","steps":6200,"at":1000}""", liveBody(reading(6200)))
    }

    // A read every 10 minutes of a walk would otherwise wake the mobile radio each time.
    @Test
    fun aLiveReadWaitsHalfAnHourAfterTheLastSent() {
        val sent = reading(6200, at = 1_000L)
        val spaced = 30 * 60_000L
        assertNull(watchStepsDue(TodayState(watch = reading(6900, at = 1_000L + 10 * 60_000L), watchSent = sent), today, spaced))
        assertEquals(
            reading(7400, at = 1_000L + spaced),
            watchStepsDue(TodayState(watch = reading(7400, at = 1_000L + spaced), watchSent = sent), today, spaced),
        )
        // The uploads' own runs send it whenever it's new.
        assertEquals(
            reading(6900, at = 1_000L + 10 * 60_000L),
            watchStepsDue(TodayState(watch = reading(6900, at = 1_000L + 10 * 60_000L), watchSent = sent), today),
        )
    }

    @Test
    fun theDaysFirstCountGoesAtOnce() {
        val yesterday = reading(9000, today.minusDays(1), at = 900L)
        assertEquals(reading(300, at = 1_000L), watchStepsDue(TodayState(watch = reading(300, at = 1_000L), watchSent = yesterday), today, 30 * 60_000L))
        assertEquals(reading(300, at = 1_000L), watchStepsDue(TodayState(watch = reading(300, at = 1_000L)), today, 30 * 60_000L))
    }
}
