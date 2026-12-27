package com.xern.xrnfit

import com.xern.xrnfit.data.StepTier
import com.xern.xrnfit.sync.TodayState
import com.xern.xrnfit.ui.dayAt
import com.xern.xrnfit.ui.dotOf
import com.xern.xrnfit.ui.weekColumns
import com.xern.xrnfit.watch.medalOf
import com.xern.xrnfit.watch.medalPackage
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TodayTest {
    @Test fun a_new_day_starts_at_nothing_and_a_new_week_empty() {
        val s = TodayState(day = "2026-12-15", steps = 12_000.0, monday = "2026-12-14", week = listOf(9_000.0, 12_000.0, null, null, null, null, null))
        assertEquals(12_000.0, s.stepsOn(LocalDate.of(2026, 12, 15))!!, 0.0)
        assertNull(s.stepsOn(LocalDate.of(2026, 12, 16)))
        assertEquals(9_000.0, s.weekOf(LocalDate.of(2026, 12, 14))[0]!!, 0.0)
        assertEquals(List(7) { null }, s.weekOf(LocalDate.of(2026, 12, 21)))
    }

    @Test fun each_colour_has_its_own_made_up_app_on_the_watch() {
        StepTier.entries.forEach { assertEquals(it, medalOf(medalPackage(it))) }
        assertEquals(StepTier.entries.size, StepTier.entries.map(::medalPackage).toSet().size)
        assertNull(medalOf("com.xern.xrnfit"))
        assertNull(medalOf("com.example.chat"))
    }

    @Test fun a_year_calendar_puts_monday_on_top() {
        // 1 January 2026 is a Thursday: the fourth row of the first column.
        assertEquals(0 to 3, dotOf(LocalDate.of(2026, 1, 1)))
        assertEquals(1 to 0, dotOf(LocalDate.of(2026, 1, 5)))
        assertEquals(LocalDate.of(2026, 1, 5), dayAt(2026, 1, 0))
        assertNull(dayAt(2026, 0, 0)) // 29 December 2025
        assertEquals(53, weekColumns(2026))
        assertEquals(54, weekColumns(2040)) // a leap year starting on a Sunday
        var d = LocalDate.of(2040, 1, 1)
        while (d.year == 2040) {
            val (col, row) = dotOf(d)
            assertEquals(d, dayAt(2040, col, row))
            d = d.plusDays(1)
        }
        assertNull(dayAt(2026, 52, 6)) // 3 January 2027
    }
}
