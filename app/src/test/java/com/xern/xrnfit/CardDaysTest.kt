package com.xern.xrnfit

import com.xern.xrnfit.data.HealthDay
import com.xern.xrnfit.ui.STREAK_DAYS
import com.xern.xrnfit.ui.cardDays
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Health tab asked for the week's 35 days before it apart from the streak's 400, which hold them. */
class CardDaysTest {
    private val today = LocalDate.of(2026, 12, 16)
    private val streakFrom = today.minusDays(STREAK_DAYS - 1)
    private val streak = (0 until STREAK_DAYS.toInt()).map { HealthDay(streakFrom.plusDays(it.toLong()).toString(), steps = it * 10.0) }

    @Test fun a_week_inside_the_streak_comes_out_of_its_days() {
        val from = LocalDate.of(2026, 11, 2)
        val days = cardDays(streak, streakFrom, from, today)!!
        assertEquals(from.toString(), days.first().date)
        assertEquals(today.toString(), days.last().date)
        assertEquals(45, days.size)
    }

    @Test fun a_week_further_back_asks_for_its_own() {
        assertNull(cardDays(streak, streakFrom, streakFrom.minusDays(1), streakFrom.plusDays(40)))
    }
}
