package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.proto.WatchAlarm
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** The clock app's alarms on a pretend watch, beside the owner's own (all made up). */
class LentAlarmsTest {
    private val zone = ZoneId.of("Australia/Sydney")
    private fun at(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private val night = at("2026-12-20T22:00")
    private val seven = at("2026-12-21T07:03") // a Monday
    private val eight = at("2026-12-21T08:00")

    private val weekdays = WatchAlarm(1, 6, 30, 0b0011111)
    private val off = WatchAlarm(2, 9, 0, WatchAlarm.EVERY_DAY, on = false)
    private var kept = LentAlarms()

    private fun round(watch: AlarmWatch, lent: LentAlarms = kept, now: Long = night): LentAlarms {
        kept = lent
        return runBlocking { lentRound(lent, watch.alarms.toList(), now, zone, { watch.request(it) }, watch::send) { kept = it } }.first
    }

    private fun AlarmWatch.shows() = alarms.map { "%02d:%02d%s".format(it.hour, it.minute, if (it.on) "" else " off") }

    @Test fun an_alarm_is_made_held_and_taken_off_again() {
        val watch = AlarmWatch(listOf(weekdays, off))
        val asked = LentAlarms(listOf(seven))
        assertTrue(asked.waits(night, zone))
        val made = round(watch, asked)
        assertEquals(listOf("06:30", "09:00 off", "07:03"), watch.shows())
        assertEquals(listOf(seven), made.held); assertEquals(1, made.ours.size); assertEquals(made, kept); assertFalse(made.waits(night, zone))
        // The phone's alarm was stopped in time.
        val stopped = made.copy(times = emptyList())
        assertTrue(stopped.waits(seven - 60_000, zone))
        assertTrue(round(watch, stopped, seven - 60_000).ours.isEmpty())
        assertEquals(listOf(weekdays, off), watch.alarms)
    }

    @Test fun an_alarm_of_the_owners_at_that_moment_is_enough_and_stays() {
        val own = WatchAlarm(1, 7, 3, 0b0000001)
        val watch = AlarmWatch(listOf(own))
        val r = round(watch, LentAlarms(listOf(seven)))
        assertEquals(listOf(own), watch.alarms); assertEquals(listOf(seven), r.held); assertTrue(r.ours.isEmpty())
        round(watch, r.copy(times = emptyList()))
        assertEquals(listOf(own), watch.alarms)
        // One that rings on other days, or is off, isn't.
        for (no in listOf(own.copy(days = 0b1000000), own.copy(on = false))) assertEquals(2, AlarmWatch(listOf(no)).also { round(it, LentAlarms(listOf(seven))) }.alarms.size)
    }

    @Test fun one_that_has_rung_is_off_and_goes_away_without_being_set_again() {
        val watch = AlarmWatch(emptyList())
        val r = round(watch, LentAlarms(listOf(seven)))
        watch.alarms[0] = watch.alarms[0].copy(on = false)
        val still = round(watch, r, seven + 60_000)
        assertEquals(listOf("07:03 off"), watch.shows())
        assertTrue(still.waits(seven + 16 * 60_000, zone))
        round(watch, still, seven + 16 * 60_000)
        assertTrue(watch.alarms.isEmpty())
    }

    @Test fun one_that_rang_yesterday_is_switched_on_for_the_same_time_today() {
        val watch = AlarmWatch(emptyList())
        val r = round(watch, LentAlarms(listOf(seven)))
        watch.alarms[0] = watch.alarms[0].copy(on = false)
        val tomorrow = seven + 24 * 60 * 60_000
        val again = r.copy(times = listOf(tomorrow))
        assertTrue(again.waits(seven + 3 * 60 * 60_000, zone))
        assertEquals(listOf(tomorrow), round(watch, again, seven + 3 * 60 * 60_000).held)
        assertEquals(listOf("07:03"), watch.shows())
    }

    @Test fun nothing_is_asked_of_the_watch_too_late_or_a_day_ahead() {
        val watch = AlarmWatch(emptyList())
        for (now in listOf(seven - 5_000, seven - 24 * 60 * 60_000)) { assertFalse(LentAlarms(listOf(seven)).waits(now, zone)); round(watch, LentAlarms(listOf(seven)), now) }
        assertTrue(watch.alarms.isEmpty())
    }

    @Test fun a_connection_that_drops_while_it_is_made_leaves_it_known() {
        val watch = AlarmWatch(listOf(weekdays)).apply { listsAnswered = 1 }
        runCatching { round(watch, LentAlarms(listOf(seven))) }
        assertEquals(listOf("06:30", "07:03"), watch.shows()); assertTrue(kept.waits(night, zone))
        watch.listsAnswered = Int.MAX_VALUE
        // By the next connection it isn't wanted any more.
        round(watch, kept.copy(times = emptyList()))
        assertEquals(listOf(weekdays), watch.alarms)
        assertFalse(kept.waits(night, zone))
    }

    @Test fun ids_given_anew_are_found_by_their_time() {
        val watch = AlarmWatch(listOf(weekdays))
        val r = round(watch, LentAlarms(listOf(seven, eight)))
        watch.alarms.replaceAll { it.copy(id = it.id!! + 5) }
        round(watch, r.copy(times = listOf(eight)))
        assertEquals(listOf("06:30", "08:00"), watch.shows())
    }

    @Test fun a_full_watch_holds_none_and_says_so() {
        val full = AlarmWatch(List(10) { WatchAlarm(it + 1, it, 0, WatchAlarm.EVERY_DAY) })
        val r = round(full, LentAlarms(listOf(seven)))
        assertEquals(10, full.alarms.size); assertTrue(r.held.isEmpty())
    }

    @Test fun one_the_owner_sets_themselves_is_theirs() {
        val r = round(AlarmWatch(emptyList()), LentAlarms(listOf(seven)))
        assertTrue(r.without(AlarmEdits(listOf(WatchAlarm(null, 7, 3)))).ours.isEmpty())
        assertEquals(r, r.without(AlarmEdits(listOf(WatchAlarm(null, 7, 4))))); assertEquals(r, r.without(null))
    }

    @Test fun a_journey_moves_it_on_the_watchs_clock() {
        val watch = AlarmWatch(emptyList())
        val r = round(watch, LentAlarms(listOf(eight)))
        val hanoi = ZoneId.of("Asia/Ho_Chi_Minh")
        assertTrue(r.waits(night, hanoi))
        runBlocking { lentRound(r, watch.alarms.toList(), night, hanoi, { watch.request(it) }, watch::send) { } }
        assertEquals(listOf("04:00"), watch.shows())
    }

    @Test fun the_watch_is_near_only_when_it_would_be_felt() {
        val on = WatchNow(status = WatchNow.Status.CONNECTED, battery = 60)
        assertTrue(nearby(on)); assertFalse(nearby(on.copy(charging = true))); assertFalse(nearby(on.copy(battery = 1))); assertFalse(nearby(on.copy(status = WatchNow.Status.WAITING)))
    }
}
