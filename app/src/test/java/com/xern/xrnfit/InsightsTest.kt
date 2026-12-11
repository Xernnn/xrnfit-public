package com.xern.xrnfit

import com.xern.xrnfit.data.ACTIVE_STEPS_A_MINUTE
import com.xern.xrnfit.data.BODY_TYPES
import com.xern.xrnfit.data.Band
import com.xern.xrnfit.data.Charge
import com.xern.xrnfit.data.Laps
import com.xern.xrnfit.data.Sex
import com.xern.xrnfit.data.StepMinute
import com.xern.xrnfit.data.Zone
import com.xern.xrnfit.data.activeMinutes
import com.xern.xrnfit.data.batteryDaysLeft
import com.xern.xrnfit.data.bodyTypeIndex
import com.xern.xrnfit.data.clockDiff
import com.xern.xrnfit.data.goalProgress
import com.xern.xrnfit.data.halfHours
import com.xern.xrnfit.data.kgPerWeek
import com.xern.xrnfit.data.lapsOf
import com.xern.xrnfit.data.muscleBand
import com.xern.xrnfit.data.sleepScore
import com.xern.xrnfit.data.slotRanges
import com.xern.xrnfit.data.usualByNow
import com.xern.xrnfit.data.usualClock
import com.xern.xrnfit.data.walks
import com.xern.xrnfit.data.weeksToGoal
import com.xern.xrnfit.data.zones
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class InsightsTest {
    private val zone = ZoneId.of("Australia/Sydney")
    private fun at(day: String, hh: Int, mm: Int) = LocalDate.parse(day).atTime(hh, mm).atZone(zone).toInstant().toEpochMilli()
    private val min = 60_000L

    @Test fun a_ring_past_its_goal_laps_and_keeps_the_rest() {
        assertEquals(Laps(0, 0.72f), lapsOf(0.72))
        assertEquals(1, lapsOf(1.37).laps)
        assertEquals(0.37f, lapsOf(1.37).rest, 1e-5f)
        assertEquals(2, lapsOf(2.5).laps)
        assertEquals(Laps(0, 0f), lapsOf(Double.NaN))
        assertEquals(Laps(0, 0f), lapsOf(-1.0))
    }

    @Test fun active_minutes_are_minutes_of_brisk_walking() {
        val m = listOf(StepMinute(0, 99), StepMinute(min, ACTIVE_STEPS_A_MINUTE.toLong()), StepMinute(2 * min, 130))
        assertEquals(2, activeMinutes(m))
    }

    @Test fun a_walk_rides_over_a_short_pause_but_not_a_long_one() {
        val start = at("2026-11-15", 8, 10)
        // 12 minutes walking, a 2-minute pause at a crossing, 6 more: one walk of 20 minutes.
        val walking = (0 until 12).map { StepMinute(start + it * min, 100) } +
            listOf(StepMinute(start + 12 * min, 10), StepMinute(start + 13 * min, 0)) +
            (14 until 20).map { StepMinute(start + it * min, 90) }
        val one = walks(walking)
        assertEquals(1, one.size)
        assertEquals(20, one[0].minutes)
        assertEquals(12 * 100L + 10 + 6 * 90, one[0].steps)
        // A ten-minute stop splits it, and the 6-minute tail is too short to count.
        val split = (0 until 12).map { StepMinute(start + it * min, 100) } + (22 until 28).map { StepMinute(start + it * min, 90) }
        assertEquals(listOf(12), walks(split).map { it.minutes })
    }

    @Test fun half_hours_add_up_the_minutes_inside_them() {
        val day = LocalDate.parse("2026-11-15")
        val h = halfHours(listOf(StepMinute(at("2026-11-15", 8, 10), 40), StepMinute(at("2026-11-15", 8, 29), 2), StepMinute(at("2026-11-15", 8, 30), 5)), day, zone)
        assertEquals(42L, h[16])
        assertEquals(5L, h[17])
        assertEquals(47L, h.sum())
    }

    @Test fun the_usual_by_now_is_the_mean_of_the_same_weekday_up_to_this_time() {
        // Sundays 1, 8 and 15 Nov; it's 15 Nov 19:50.
        val b = listOf(
            StepMinute(at("2026-11-01", 9, 0), 3000), StepMinute(at("2026-11-01", 20, 0), 9000),
            StepMinute(at("2026-11-08", 12, 0), 5000),
            StepMinute(at("2026-10-25", 19, 30), 1000),
            StepMinute(at("2026-11-14", 10, 0), 99999), // a Saturday: not counted
            StepMinute(at("2026-11-15", 8, 0), 4321), // today: not counted
        )
        assertEquals((3000 + 5000 + 1000) / 3.0, usualByNow(b, at("2026-11-15", 19, 50), zone)!!, 1e-9)
        assertNull(usualByNow(b.take(3), at("2026-11-15", 19, 50), zone))
    }

    @Test fun heart_rate_zones_count_each_reading_until_the_next_at_most_ten_minutes() {
        val t = at("2026-11-15", 18, 0)
        // Age 30: maximum 190, light from 95, moderate from 114, hard from 133.
        val z = zones(listOf(t to 100.0, t + 10 * min to 118.0, t + 15 * min to 80.0, t + 60 * min to 140.0), age = 30)
        assertEquals(10 * min, z[Zone.LIGHT])
        assertEquals(5 * min, z[Zone.MODERATE])
        assertEquals(10 * min, z[Zone.HARD]) // the last reading counts its ten minutes
        assertEquals(0L, z[Zone.PEAK])
    }

    @Test fun slot_ranges_hold_each_half_hours_lowest_and_highest() {
        val day = LocalDate.parse("2026-11-15")
        val r = slotRanges(listOf(at("2026-11-15", 18, 10) to 92.0, at("2026-11-15", 18, 20) to 118.0, at("2026-11-15", 3, 40) to 49.0), day, zone)
        assertEquals(92.0 to 118.0, r[36])
        assertEquals(49.0 to 49.0, r[7])
        assertNull(r[0])
    }

    @Test fun a_full_night_in_the_normal_ranges_scores_excellent() {
        val s = sleepScore(asleepMin = 480.0, inBedMin = 495.0, deepMin = 120.0, remMin = 100.0, awakeMin = 15.0, goalMin = 480, staged = true)!!
        assertEquals(98, s.score)
        assertEquals("Excellent", s.label)
    }

    @Test fun a_short_night_with_little_deep_sleep_scores_lower() {
        val s = sleepScore(asleepMin = 300.0, inBedMin = 380.0, deepMin = 30.0, remMin = 40.0, awakeMin = 70.0, goalMin = 480, staged = true)!!
        // 31.25 duration + 7.5 deep (10%) + 15 REM (13%) + 6 efficiency (79%) + 0 awake = 60
        assertEquals(60, s.score)
        assertEquals("Fair", s.label)
    }

    @Test fun a_night_without_stages_is_scored_on_the_rest() {
        val s = sleepScore(asleepMin = 480.0, inBedMin = 480.0, deepMin = 0.0, remMin = 0.0, awakeMin = 0.0, goalMin = 480, staged = false)!!
        assertEquals(100, s.score)
        assertNull(sleepScore(0.0, 0.0, 0.0, 0.0, 0.0, 480, true))
    }

    @Test fun usual_bedtime_doesnt_split_at_midnight() {
        // 23:40, 23:55, 00:10, 00:25, 23:50 → median 23:55.
        assertEquals(23 * 60 + 55, usualClock(listOf(23 * 60 + 40, 23 * 60 + 55, 10, 25, 23 * 60 + 50)))
        assertEquals(6 * 60 + 45, usualClock(listOf(6 * 60 + 40, 6 * 60 + 50)))
        assertNull(usualClock(emptyList()))
        assertEquals(33, clockDiff(23 * 60 + 38, 23 * 60 + 5))
        assertEquals(-20, clockDiff(23 * 60 + 50, 10))
    }

    @Test fun weight_pace_is_the_trend_in_kg_a_week_and_gives_weeks_to_the_goal() {
        val t0 = at("2026-10-19", 7, 0)
        val week = 7 * 86_400_000L
        val pace = kgPerWeek(listOf(t0 to 78.9, t0 + week to 78.75, t0 + 2 * week to 78.6, t0 + 3 * week to 78.45))!!
        assertEquals(-0.15, pace, 1e-9)
        assertEquals(10.0, weeksToGoal(78.45, 76.95, pace)!!, 1e-9)
        assertNull(weeksToGoal(78.45, 80.0, pace)) // gaining towards a lower goal: no date
        assertNull(kgPerWeek(listOf(t0 to 1.0, t0 + 1 to 2.0)))
        assertEquals(0.5f, goalProgress(80.0, 78.5, 77.0), 1e-6f)
        assertEquals(1f, goalProgress(80.0, 76.0, 77.0), 1e-6f)
    }

    @Test fun body_type_comes_from_the_fat_and_muscle_bands() {
        assertEquals(Band.STANDARD, muscleBand(53.14, 175, Sex.MALE))
        assertEquals(Band.LOW, muscleBand(45.0, 175, Sex.MALE))
        assertEquals("Standard", BODY_TYPES[bodyTypeIndex(Band.STANDARD, Band.STANDARD)])
        assertEquals("Hidden fat", BODY_TYPES[bodyTypeIndex(Band.VERY_HIGH, Band.LOW)])
        assertEquals("Very muscular", BODY_TYPES[bodyTypeIndex(Band.LOW, Band.HIGH)])
    }

    @Test fun battery_days_left_follow_the_fall_since_the_last_charge() {
        val h = 3_600_000L
        val log = listOf(
            Charge(0, 30, false), Charge(2 * h, 28, false), // before the charge: ignored
            Charge(3 * h, 60, true), Charge(4 * h, 92, false),
            Charge(16 * h, 87, false), Charge(28 * h, 82, false), // 10% a day
        )
        assertEquals(8.2, batteryDaysLeft(log)!!, 1e-9)
        assertEquals(8.7, batteryDaysLeft(log.take(5))!!, 1e-9)
        assertNull(batteryDaysLeft(listOf(Charge(0, 90, false), Charge(h, 89, false)))) // an hour is too short to tell
    }
}
