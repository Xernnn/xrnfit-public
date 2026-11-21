package com.xern.xrnfit

import com.xern.xrnfit.data.BmiBand
import com.xern.xrnfit.data.HealthDay
import com.xern.xrnfit.data.SleepSession
import com.xern.xrnfit.data.StageSpan
import com.xern.xrnfit.data.Weighing
import com.xern.xrnfit.data.bmi
import com.xern.xrnfit.data.bmiBand
import com.xern.xrnfit.data.hm
import com.xern.xrnfit.data.hourlyRanges
import com.xern.xrnfit.data.lastDays
import com.xern.xrnfit.data.signedKg
import com.xern.xrnfit.data.spansOf
import com.xern.xrnfit.data.stageMinutes
import com.xern.xrnfit.data.weightTrend
import java.time.LocalDate
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShapeTest {
    private val zone = ZoneOffset.ofHours(11)

    @Test fun the_week_is_the_last_seven_days_with_gaps_as_nulls() {
        val today = LocalDate.of(2026, 11, 15)
        val week = lastDays(listOf(HealthDay("2026-11-15", steps = 10.0), HealthDay("2026-11-10", steps = 5.0)), today)
        assertEquals(7, week.size)
        assertEquals(LocalDate.of(2026, 11, 9), week.first().first)
        assertEquals(10.0, week.last().second!!.steps)
        assertEquals(5.0, week[1].second!!.steps)
        assertNull(week[0].second)
    }

    @Test fun heart_rate_is_grouped_into_each_hours_low_and_high() {
        val day = LocalDate.of(2026, 11, 15)
        val midnight = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val samples = listOf(midnight + 60_000L to 58.0, midnight + 1_800_000L to 64.0, midnight + 7_200_000L + 1 to 90.0, midnight - 1 to 99.0)
        val hours = hourlyRanges(samples, day, zone)
        assertEquals(24, hours.size)
        assertEquals(58.0 to 64.0, hours[0])
        assertNull(hours[1])
        assertEquals(90.0 to 90.0, hours[2])
    }

    @Test fun stages_add_up_with_unnamed_sleep_counted_as_light() {
        val s = SleepSession(
            start = "2026-11-14T23:00:00+11:00", end = "2026-11-15T07:00:00+11:00",
            stages = listOf(
                StageSpan("2026-11-14T23:00:00+11:00", "2026-11-15T00:00:00+11:00", "light"),
                StageSpan("2026-11-15T00:00:00+11:00", "2026-11-15T01:30:00+11:00", "deep"),
                StageSpan("2026-11-15T01:30:00+11:00", "2026-11-15T02:00:00+11:00", "asleep"),
                StageSpan("2026-11-15T02:00:00+11:00", "2026-11-15T02:10:00+11:00", "awake"),
                StageSpan("bad", "2026-11-15T03:00:00+11:00", "rem"),
            ),
        )
        assertEquals(mapOf("deep" to 90.0, "light" to 90.0, "rem" to 0.0, "awake" to 10.0), stageMinutes(spansOf(s)))
    }

    @Test fun weight_changes_read_as_renpho_shows_them() {
        val w = listOf(
            Weighing("2026-10-20T07:00:00+11:00", 79.4),
            Weighing("2026-11-09T07:00:00+11:00", 79.05),
            Weighing("2026-11-14T07:00:00+11:00", 77.95),
            Weighing("2026-11-15T07:00:00+11:00", 78.35),
        )
        val t = weightTrend(w.shuffled())
        assertEquals(78.35, t.latest!!.kg, 0.0)
        assertEquals("+0.40", signedKg(t.sincePrevious))
        assertEquals("−0.70", signedKg(t.week))
        assertEquals("−1.05", signedKg(t.month))
        assertNull(weightTrend(emptyList()).latest)
        assertNull(weightTrend(listOf(w[0])).sincePrevious)
    }

    @Test fun bmi_needs_a_height_and_falls_in_the_usual_bands() {
        assertNull(bmi(78.0, 0))
        assertEquals(23.8, bmi(78.0, 181)!!, 0.05)
        assertEquals(BmiBand.NORMAL, bmiBand(21.2))
        assertEquals(BmiBand.UNDER, bmiBand(18.4))
        assertEquals(BmiBand.OVER, bmiBand(25.0))
        assertEquals(BmiBand.OBESE, bmiBand(31.0))
    }

    @Test fun durations_read_short() {
        assertEquals("6h 52m", hm(412.0))
        assertEquals("45m", hm(45.0))
        assertEquals("0.00", signedKg(0.001))
    }
}
