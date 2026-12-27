package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.activity.FileId
import com.xern.xrnfit.watch.activity.Minute
import com.xern.xrnfit.watch.activity.Parsed
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Test

/** The watch's own count of a day, from its minute files, and how soon the next round comes. */
class DayStepsTest {
    private val day = LocalDate.of(2026, 3, 14)
    // Zone +11 h: 44 quarters.
    private fun at(h: Int, m: Int, on: LocalDate = day) = on.atTime(h, m).toEpochSecond(ZoneOffset.ofHours(11))
    private fun file(begun: Long, vararg minutes: Pair<Long, Int>) =
        Parsed.Minutes(FileId(begun, 44, 3, 0, 0, 0), minutes.map { (t, s) -> Minute(t, s, null, null, null, null, null) })

    // The live stats have said 0 while the day's open file held steps.
    @Test fun the_days_open_file_is_its_count_so_far() {
        val open = file(at(0, 0), at(0, 1) to 40, at(0, 2) to 0, at(0, 14) to 71)
        assertEquals(111, DaySteps.of(listOf(open), day))
    }

    @Test fun a_restart_splits_the_day_and_both_files_count() {
        val beforeRestart = file(at(0, 0), at(9, 0) to 3_000, at(10, 30) to 500)
        val afterRestart = file(at(10, 41), at(10, 45) to 120, at(12, 0) to 2_000)
        assertEquals(5_620, DaySteps.of(listOf(beforeRestart, afterRestart), day))
    }

    @Test fun the_day_befores_minutes_are_left_out() {
        val lastNight = file(at(21, 29, day.minusDays(1)), at(23, 50, day.minusDays(1)) to 900, at(23, 59, day.minusDays(1)) to 16)
        val today = file(at(0, 0), at(0, 5) to 30)
        assertEquals(30, DaySteps.of(listOf(lastNight, today), day))
        assertEquals(916, DaySteps.of(listOf(lastNight, today), day.minusDays(1)))
    }

    @Test fun only_recent_minute_files_are_read() {
        val now = at(12, 0)
        val names = listOf(
            "${at(0, 0)}_00_00_00_v3", "${at(0, 0)}_00_00_01_v5", "${at(21, 29, day.minusDays(1))}_00_00_00_v3",
            "${at(0, 0, day.minusDays(3))}_00_00_00_v3", "${at(3, 10)}_00_08_02_v2",
        )
        assertEquals(listOf(names[0], names[2]), DaySteps.recent(names, now))
    }

    // A round an hour, as before, unless the day's count climbs by a walk's worth.
    @Test fun the_next_round_is_sooner_only_while_walking() {
        val hour = 3_600_000L
        assertEquals(DaySteps.WALKING_EVERY_MS, DaySteps.nextRoundIn(day to 2_000, day, 2_400, hour))
        assertEquals(hour, DaySteps.nextRoundIn(day to 2_000, day, 2_050, hour))
        assertEquals(hour, DaySteps.nextRoundIn(null, day, 2_400, hour))
        // A new day: the count began again, nothing to compare with.
        assertEquals(hour, DaySteps.nextRoundIn(day.minusDays(1) to 9_000, day, 300, hour))
    }
}
