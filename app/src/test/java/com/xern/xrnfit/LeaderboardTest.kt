package com.xern.xrnfit

import com.xern.xrnfit.data.topDays
import com.xern.xrnfit.data.topMonths
import com.xern.xrnfit.data.topYears
import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test

class LeaderboardTest {
    private fun d(s: String) = LocalDate.parse(s)

    @Test fun best_days_come_highest_first_and_an_equal_day_goes_to_the_earlier() {
        val days = listOf(
            d("2026-01-01") to 8_000.0, d("2026-01-02") to null, d("2026-01-03") to 21_000.0,
            d("2026-01-04") to 0.0, d("2026-01-05") to 8_000.0, d("2026-01-06") to 12_000.0,
        )
        assertEquals(
            listOf(d("2026-01-03") to 21_000.0, d("2026-01-06") to 12_000.0, d("2026-01-01") to 8_000.0),
            topDays(days, 3),
        )
        // Days without a figure are never ranked.
        assertEquals(4, topDays(days).size)
    }

    @Test fun a_month_with_a_few_big_days_is_not_ranked_over_a_full_one() {
        val june = (1..30).map { d("2026-06-01").plusDays(it - 1L) to 11_000.0 }
        val july = (1..2).map { d("2026-07-01").plusDays(it - 1L) to 30_000.0 }
        val may = (1..31).map { d("2026-05-01").plusDays(it - 1L) to if (it % 2 == 0) 14_000.0 else null }
        val ranked = topMonths(june + july + may)
        assertEquals(listOf(YearMonth.of(2026, 5) to 14_000.0, YearMonth.of(2026, 6) to 11_000.0), ranked)
    }

    @Test fun years_rank_by_their_average_day() {
        val a = (0 until 40).map { d("2024-03-01").plusDays(it.toLong()) to 9_000.0 }
        val b = (0 until 40).map { d("2025-03-01").plusDays(it.toLong()) to 10_000.0 }
        val c = (0 until 10).map { d("2026-03-01").plusDays(it.toLong()) to 50_000.0 }
        assertEquals(listOf(2025 to 10_000.0, 2024 to 9_000.0), topYears(a + b + c))
    }
}
