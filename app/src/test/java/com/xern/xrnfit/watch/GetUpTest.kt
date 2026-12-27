package com.xern.xrnfit.watch

import com.xern.xrnfit.sync.StepRow
import com.xern.xrnfit.ui.getUpLabel
import com.xern.xrnfit.ui.quietSummary
import com.xern.xrnfit.watch.activity.ActivityFile
import com.xern.xrnfit.watch.activity.DaySummary
import com.xern.xrnfit.watch.activity.FileId
import com.xern.xrnfit.watch.activity.Fixtures
import com.xern.xrnfit.watch.activity.Minute
import com.xern.xrnfit.watch.activity.Parsed
import com.xern.xrnfit.watch.proto.Command
import com.xern.xrnfit.watch.proto.Pb
import com.xern.xrnfit.watch.proto.Reports
import com.xern.xrnfit.watch.proto.WatchBody
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Get up", on a pretend clock, watch, phone and hub. */
class GetUpTest {
    private val min = 60_000L
    private val sydney = ZoneId.of("Australia/Sydney")
    private val day = LocalDate.of(2026, 3, 11)

    private fun at(time: String, on: LocalDate = day, zone: ZoneId = sydney): Long =
        LocalDateTime.parse("${on}T$time").atZone(zone).toInstant().toEpochMilli()

    private class End : CancellationException("the end")

    /** A day at a desk: walks as the watch and the phone saw them, and what the watch, the hub and the owner say. */
    private inner class World(override var now: Long, val zone0: ZoneId = sydney) : GetUpHands {
        val watchWalks = ArrayList<Long>()
        val phoneWalks = ArrayList<Long>()
        var offWrist: (Long) -> Boolean = { false }
        var state: (Long) -> WatchBody? = { WatchBody(charging = false, worn = true, asleep = false) }
        var events: List<Busy>? = emptyList()
        override var quiet = QuietDuring(known = setOf("Garden", "Work"))
        var roundsWork = true
        var after = 50
        /** Things that happen at a time, waking the wait as the service does. */
        val happenings = ArrayList<Pair<Long, () -> Unit>>()
        val buzzes = ArrayList<Pair<Long, Int>>()
        val rounds = ArrayList<Long>()
        val asked = ArrayList<Long>()
        var known = Sitting(startedAt = now)
        private var until = 0L

        /** The watch's minutes up to [end], a heart rate every ten. */
        private fun minutes(end: Long): Parsed.Minutes {
            val from = day.minusDays(1).atStartOfDay(zone0).toEpochSecond()
            val n = ((end / 1000 - from) / 60).toInt()
            return Parsed.Minutes(FileId(from, 44, 3, 0, 0, 0), List(n) { i ->
                val t = from + i * 60L
                val steps = if (watchWalks.any { it / 60_000 == t / 60 }) 60 else if (i % 47 == 0) 8 else 0
                Minute(t, steps, if (i % 10 == 0 && !offWrist(t * 1000)) 72 else null, null, null, null, null)
            })
        }

        fun fetched() {
            watch = GetUp.seen(listOf(minutes(now)), heartEvery)
        }

        override val zone get() = zone0
        override val afterMin get() = after
        override var watch: WatchSeen? = null
        override val heartEvery = 10
        override var notNow = false
        override suspend fun phoneWalk() = phoneWalks.filter { it <= now }.maxOrNull() ?: 0L
        override suspend fun body() = state(now)
        override suspend fun calendar(): List<Busy>? {
            asked += now
            return events
        }
        override suspend fun round() {
            rounds += now
            if (roundsWork) fetched()
        }
        override fun buzz(minutes: Int, at: Long) {
            buzzes += at to minutes
        }
        override suspend fun wait(ms: Long?) {
            val next = happenings.minByOrNull { it.first }
            val end = if (ms == null) Long.MAX_VALUE else now + ms
            if (next != null && next.first <= end) {
                if (next.first > until) throw End()
                now = maxOf(now, next.first)
                happenings.remove(next)
                next.second()
                return
            }
            if (end > until) throw End()
            now = end
        }
        override fun log(text: String) = Unit

        /** One link, from now to [end]: its first round, then [followSitting]. */
        fun link(end: Long) {
            until = end
            if (roundsWork) fetched()
            var steps = 0
            try {
                runBlocking { followSitting(this@World, { known }, { known = it; check(++steps < 5_000) { "it spins" } }) }
            } catch (_: End) {
            }
            now = end
        }

        val times get() = buzzes.map { it.first }
    }

    /** Sat down at 10:01 after a walk, linked since, xrnfit running since 8:00. */
    private fun desk() = World(at("10:01")).apply {
        watchWalks += at("10:00")
        known = Sitting(startedAt = at("08:00"))
    }

    private fun assertAbout(want: Long, got: Long) = assertTrue("${(got - want) / 1000} s off", got - want in 0..2 * min)

    // ---- when it buzzes ---------------------------------------------------------------------------

    @Test fun fifty_minutes_at_the_desk_buzz_once_after_one_round() {
        val w = desk()
        w.link(at("10:58"))
        assertEquals(1, w.buzzes.size)
        assertAbout(at("10:51"), w.times[0])
        assertEquals(50, w.buzzes[0].second)
        assertEquals(1, w.rounds.size)
    }

    @Test fun still_nothing_buzzes_again_fifty_minutes_later_with_the_whole_time_sat() {
        val w = desk()
        w.link(at("12:00"))
        assertEquals(2, w.buzzes.size)
        assertTrue(w.times[1] - w.times[0] in 50 * min..52 * min)
        assertTrue("${w.buzzes[1].second}", w.buzzes[1].second in 100..102)
        assertEquals(2, w.rounds.size)
    }

    // The phone lay on the desk: only the watch's minutes know of the walk, and only a round brings them.
    @Test fun a_walk_without_the_phone_is_found_by_the_round_and_starts_the_count_again() {
        val w = desk()
        w.watchWalks += at("10:30")
        w.link(at("11:15"))
        assertEquals(emptyList<Long>(), w.times)
        assertEquals(1, w.rounds.size)
        w.link(at("11:40"))
        assertEquals(1, w.buzzes.size)
        assertAbout(at("11:21"), w.times[0])
    }

    @Test fun a_walk_only_the_phone_counted_puts_it_off_without_a_round() {
        val w = desk()
        w.phoneWalks += at("10:40")
        w.link(at("11:29"))
        assertEquals(0, w.buzzes.size)
        assertEquals(0, w.rounds.size)
    }

    // ---- when it doesn't --------------------------------------------------------------------------

    @Test fun never_on_the_phones_word_alone() {
        val w = desk().apply { roundsWork = false; phoneWalks += at("10:00") }
        w.link(at("15:00"))
        assertEquals(0, w.buzzes.size)
        // One failed round for each 50 quiet minutes, no more.
        assertTrue(w.rounds.zipWithNext().all { (a, b) -> b - a >= 50 * min })
        assertTrue("${w.rounds.size}", w.rounds.size in 4..6)
    }

    @Test fun a_watch_off_the_wrist_is_left_alone_and_the_count_begins_when_it_is_back() {
        val w = desk().apply {
            offWrist = { it in at("10:10") until at("13:00") }
            state = { WatchBody(charging = false, worn = !offWrist(it), asleep = false) }
        }
        w.link(at("13:00"))
        assertEquals(0, w.buzzes.size)
        assertEquals("no round for a watch that says it's off", 0, w.rounds.size)
        w.link(at("15:00"))
        assertTrue(w.buzzes.isNotEmpty())
        assertTrue(w.times[0] >= at("13:50"))
        assertTrue(w.buzzes[0].second < 100)
    }

    @Test fun a_watch_that_never_says_is_judged_by_its_heart_rates() {
        val base = Sitting(
            startedAt = at("08:00"), phoneAt = at("11:00"), bodyAt = at("11:00"), busyAt = at("11:00"), busy = emptyList(), heartEvery = 10, quiet = QuietDuring(chosen = setOf("Work")),
        )
        fun next(heartAt: Long, heart: Int?, resting: Int?, every: Int? = 10) =
            GetUp.next(base.copy(heartEvery = every, watch = WatchSeen(at("10:59"), at("10:00"), heartAt, heart, resting)), at("11:00"), 50, sydney)
        assertEquals(Step.Buzz(60), next(at("10:55"), 70, 58))
        assertTrue("as low as asleep", next(at("10:55"), 60, 58) is Step.Wait)
        assertTrue("no resting rate to hold it against", next(at("10:55"), 70, null) is Step.Wait)
        assertTrue("off the wrist", next(at("10:20"), 70, 58) is Step.Wait)
        assertTrue("measuring is off", next(at("10:55"), 70, 58, every = -1) is Step.Wait)
    }

    @Test fun asleep_or_charging_by_the_watchs_own_word_is_no_buzz() {
        for (body in listOf(WatchBody(false, true, true), WatchBody(true, true, false))) {
            val w = desk().apply { state = { body } }
            w.link(at("14:00"))
            assertEquals(0, w.buzzes.size)
            assertEquals(0, w.rounds.size)
        }
    }

    @Test fun not_in_do_not_disturb_or_a_call_and_soon_after() {
        val w = desk().apply { notNow = true }
        w.happenings += at("11:20") to { w.notNow = false }
        w.link(at("11:50"))
        assertEquals(1, w.buzzes.size)
        assertTrue(w.times[0] in at("11:20")..at("11:36"))
    }

    // ---- the calendar -----------------------------------------------------------------------------

    @Test fun a_meeting_is_waited_out_and_five_minutes_more() {
        val w = desk().apply { events = listOf(Busy(at("10:30"), at("11:30"), "Work")) }
        w.link(at("12:00"))
        assertEquals(1, w.buzzes.size)
        assertAbout(at("11:35"), w.times[0])
        assertEquals("no round during it", 1, w.rounds.size)
    }

    @Test fun back_to_back_events_are_one() {
        val w = desk().apply {
            events = listOf(Busy(at("10:30"), at("11:00"), "Work"), Busy(at("11:00"), at("12:00"), "Work"), Busy(at("12:09"), at("12:30"), "Work"))
        }
        w.link(at("13:00"))
        assertAbout(at("12:35"), w.times[0])
    }

    @Test fun the_five_minutes_before_an_event_are_its_own() {
        val events = listOf(Busy(at("11:00"), at("11:10"), "Work"))
        assertEquals(at("10:54"), GetUp.freeAt(events, at("10:54")))
        assertEquals(at("11:15"), GetUp.freeAt(events, at("10:55")))
        assertEquals(at("11:15"), GetUp.freeAt(events, at("11:14")))
        assertEquals(at("11:15"), GetUp.freeAt(events, at("11:15")))
    }

    @Test fun a_silent_hub_is_no_buzz_until_it_answers() {
        val w = desk().apply { events = null }
        w.happenings += at("12:00") to { w.events = emptyList() }
        w.link(at("11:59"))
        assertEquals(0, w.buzzes.size)
        assertEquals("and no round", 0, w.rounds.size)
        assertTrue(w.asked.zipWithNext().all { (a, b) -> b - a >= GetUp.AGAIN_MS })
        w.link(at("12:30"))
        assertEquals(1, w.buzzes.size)
    }

    @Test fun an_event_made_during_the_wait_is_seen() {
        val w = desk()
        w.happenings += at("10:45") to { w.events = listOf(Busy(at("10:45"), at("11:15"), "Work")) }
        w.link(at("11:40"))
        assertAbout(at("11:20"), w.times[0])
    }

    // ---- quiet during -------------------------------------------------------------------------------

    @Test fun an_event_of_another_calendar_does_not_hold_it_back() {
        val w = desk().apply { events = listOf(Busy(at("09:00"), at("18:00"), "Garden")) }
        w.link(at("10:58"))
        assertAbout(at("10:51"), w.times.single())
    }

    @Test fun of_two_at_once_only_the_quiet_ones_time_counts() {
        val w = desk().apply { events = listOf(Busy(at("09:00"), at("18:00"), "Garden"), Busy(at("10:30"), at("11:30"), "Work")) }
        w.link(at("11:50"))
        assertAbout(at("11:35"), w.times.single())
    }

    @Test fun until_picked_the_names_decide_by_whole_words() {
        for (name in listOf("Work", "my WORK trips", "Uni", "Team-meetings", "Exam: maths", "School")) assertTrue(name, QuietDuring.byName(name))
        for (name in listOf("Homework", "Classic films", "Reunion", "Garden", "")) assertFalse(name, QuietDuring.byName(name))
    }

    @Test fun once_picked_exactly_those_are_quiet() {
        val named = QuietDuring(known = setOf("Garden", "Homework", "School", "Work"))
        val picked = named.copy(chosen = named.set("Garden", true))
        assertEquals(setOf("Garden", "School", "Work"), picked.chosen)
        val less = picked.copy(chosen = picked.set("Work", false))
        assertFalse(less.holds("Work"))
        assertFalse("a new one isn't", less.holds("Exams"))
        assertFalse(less.none)
        assertTrue(QuietDuring(chosen = emptySet(), known = setOf("Work")).none)
        assertFalse("names not known may hold one", QuietDuring().none)
        assertTrue(QuietDuring(known = setOf("Garden")).none)
    }

    @Test fun with_nothing_quiet_a_silent_hub_is_not_asked_and_holds_nothing() {
        val w = desk().apply { events = null; quiet = QuietDuring(chosen = emptySet(), known = setOf("Work")) }
        w.link(at("10:58"))
        assertEquals(1, w.buzzes.size)
        assertEquals(0, w.asked.size)
    }

    @Test fun another_choice_during_an_event_ends_its_pause() {
        val w = desk().apply { events = listOf(Busy(at("10:30"), at("13:00"), "Work")) }
        w.happenings += at("11:10") to { w.quiet = w.quiet.copy(chosen = setOf("Garden")) }
        w.link(at("11:12"))
        assertAbout(at("11:10"), w.times.single())
    }

    @Test fun another_choice_does_not_end_a_pause_of_another_kind() {
        val w = desk().apply { state = { WatchBody(charging = false, worn = it >= at("11:00"), asleep = false) } }
        w.happenings += at("11:05") to { w.quiet = w.quiet.copy(chosen = emptySet()) }
        w.link(at("11:35"))
        assertEquals(0, w.buzzes.size)
    }

    @Test fun an_event_from_last_night_holds_until_it_ends() {
        val w = World(at("08:30")).apply {
            watchWalks += at("06:00")
            known = Sitting(startedAt = at("05:00"))
            events = listOf(Busy(at("22:00", day.minusDays(1)), at("09:40"), "Work"), Busy(at("20:00"), at("02:00", day.plusDays(1)), "Work"))
        }
        w.link(at("10:00"))
        assertAbout(at("09:45"), w.times.single())
    }

    // ---- days and clocks --------------------------------------------------------------------------

    @Test fun only_from_nine_to_nine_and_no_alarm_storm_through_midnight() {
        val w = World(at("20:30")).apply {
            watchWalks += at("20:20")
            known = Sitting(startedAt = at("08:00"))
        }
        w.link(at("08:59", day.plusDays(1)))
        assertEquals(0, w.buzzes.size)
        assertEquals(0, w.rounds.size)
        w.link(at("09:10", day.plusDays(1)))
        assertAbout(at("09:00", day.plusDays(1)), w.times[0])
    }

    @Test fun nine_oclock_is_the_walls_through_a_clock_change() {
        // Sydney's clocks went back at 3:00 on 5 April 2026 and on at 2:00 on 4 October.
        for ((night, hours) in listOf(LocalDate.of(2026, 4, 4) to 13L, LocalDate.of(2026, 10, 3) to 11L)) {
            val evening = at("21:00", night)
            assertEquals(evening + hours * 60 * min, GetUp.inHours(evening, sydney))
            assertEquals(at("09:00", night.plusDays(1)), GetUp.inHours(evening, sydney))
        }
        assertEquals(at("20:59"), GetUp.inHours(at("20:59"), sydney))
        assertEquals(at("09:00"), GetUp.inHours(at("00:00"), sydney))
    }

    @Test fun a_clock_set_back_does_not_silence_it() {
        val k = Sitting(startedAt = at("18:00"), buzzedAt = at("18:30"), phoneWalk = at("18:10"), phoneAt = at("18:30"))
        assertEquals(Step.Phone, GetUp.next(k, at("11:00"), 50, sydney))
    }

    // ---- the setting, the link and restarts ------------------------------------------------------

    @Test fun a_new_setting_counts_from_the_same_walk() {
        val w = desk()
        w.happenings += at("10:20") to { w.after = 30 }
        w.link(at("10:40"))
        assertAbout(at("10:31"), w.times[0])
        val longer = desk()
        longer.happenings += at("10:40") to { longer.after = 90 }
        longer.link(at("11:45"))
        assertAbout(at("11:31"), longer.times.single())
    }

    @Test fun off_asks_nothing_and_on_again_goes_on() {
        val w = desk().apply { after = 0 }
        w.happenings += at("10:30") to { w.after = 50 }
        w.link(at("10:29"))
        assertEquals(0, w.asked.size + w.rounds.size)
        w.link(at("11:00"))
        assertEquals(1, w.buzzes.size)
    }

    @Test fun a_dropped_link_neither_starts_again_nor_buzzes_twice() {
        val w = desk()
        w.link(at("10:40"))
        w.now = at("10:45")
        w.link(at("10:55"))
        assertAbout(at("10:51"), w.times.single())
        w.now = at("10:57")
        w.link(at("11:40"))
        assertEquals(1, w.buzzes.size)
    }

    // The round on connecting has the minutes: a second one right after would bring nothing.
    @Test fun back_after_the_time_it_buzzes_on_the_connects_own_round() {
        val w = desk()
        w.link(at("10:40"))
        w.now = at("11:10")
        w.link(at("11:20"))
        assertEquals(1, w.buzzes.size)
        assertEquals(0, w.rounds.size)
    }

    @Test fun an_app_started_again_does_not_buzz_at_once_or_twice() {
        val w = desk()
        w.link(at("10:55"))
        assertEquals(1, w.buzzes.size)
        // Started again: only the last buzz is kept.
        w.known = Sitting(startedAt = w.now, buzzedAt = w.known.buzzedAt)
        w.watch = null
        w.link(at("11:44"))
        assertEquals(1, w.buzzes.size)
        w.link(at("11:50"))
        assertEquals(2, w.buzzes.size)
    }

    @Test fun a_day_at_the_desk_costs_at_most_a_round_for_each_fifty_minutes() {
        val w = World(at("09:00")).apply { known = Sitting(startedAt = at("06:00")) }
        w.link(at("21:30"))
        assertTrue("${w.rounds.size}", w.rounds.size <= 15)
        assertTrue(w.times.all { it < at("21:00") })
    }

    // ---- what a walk is ---------------------------------------------------------------------------

    private fun file(vararg steps: Int, heart: (Int) -> Int? = { 70 }) =
        Parsed.Minutes(FileId(1_000_000L, 44, 3, 0, 0, 0), steps.mapIndexed { i, s -> Minute(1_000_000L + i * 60, s, heart(i), null, null, null, null) })

    private fun minuteEnd(i: Int) = (1_000_000L + i * 60 + 60) * 1000

    @Test fun reaching_for_something_is_not_getting_up() {
        val seen = GetUp.seen(listOf(file(40, 0, 12, 0, 7, 0, 19, 0)), 1)!!
        assertEquals(minuteEnd(0), seen.since)
        assertEquals(minuteEnd(7), seen.until)
    }

    @Test fun a_short_walk_across_two_minutes_is() {
        assertEquals(minuteEnd(3), GetUp.seen(listOf(file(40, 0, 11, 12, 0)), 1)!!.since)
    }

    @Test fun the_made_up_evening_counts_its_crossings_and_not_its_dozen_steps() {
        val evening = ActivityFile.parse(Fixtures.load(Fixtures.EVENING_DETAILS)) as Parsed.Minutes
        fun upTo(time: String) = GetUp.seen(listOf(evening.copy(samples = evening.samples.filter { it.at < Fixtures.evening(time) })), 60)!!
        // 63 and 58 steps at 18:35 and 18:36; 12 at 19:48.
        assertEquals(Fixtures.evening("18:37:01") * 1000, upTo("19:20:00").since)
        assertEquals(66, upTo("19:48:30").heart)
        val summary = ActivityFile.parse(Fixtures.load(Fixtures.EVENING_SUMMARY))
        assertEquals(68, GetUp.seen(listOf(evening, summary), 10)!!.resting)
    }

    @Test fun the_newest_summary_with_a_resting_rate_counts() {
        fun summary(at: Long, resting: Int?) = Parsed.Summary(FileId(at, 44, 5, 0, 0, 1), DaySummary(at, 0, resting, null, null, null))
        assertEquals(61, GetUp.seen(listOf(file(0), summary(3, null), summary(1, 58), summary(2, 61)), 10)!!.resting)
        assertNull(GetUp.seen(listOf(summary(1, 58)), 10))
    }

    @Test fun only_the_phones_own_records_are_the_phones_walk() {
        val rows = listOf(
            StepRow("phone", "p", 0, 60_000, 25), StepRow("phone", "p", 60_000, 120_000, 6), StepRow("xrnfit-watch", "x", 120_000, 900_000, 300),
        )
        assertEquals(60_000, GetUp.phoneWalk(rows))
        assertEquals(0, GetUp.phoneWalk(emptyList()))
    }

    // ---- the hub's answer --------------------------------------------------------------------------

    private fun answer(vararg events: String, ready: Boolean = true) =
        """{"from":"2026-03-11","to":"2026-03-12","ready":$ready,"calendars":[{"name":"Work","color":null},{"name":"Garden","color":"#fff"}],"events":[${events.joinToString()}]}"""

    private fun event(start: String, end: String, calendar: String = "Work", allDay: Boolean = false) =
        """{"title":"Made up","calendar":"$calendar","allDay":$allDay,"start":"$start","end":"$end","location":"","description":""}"""

    @Test fun the_hubs_events_keep_their_times_and_calendar() {
        val got = GetUp.calendarFrom(answer(
            event("2026-03-11T11:00:00+11:00", "2026-03-11T12:30:00+11:00"),
            event("2026-03-11", "2026-03-12", allDay = true),
            event("2026-03-11T03:00:00+00:00", "2026-03-11T04:00:00+00:00", "Garden"),
        ))!!
        assertEquals(setOf("Work", "Garden"), got.names)
        assertEquals(listOf(Busy(at("11:00"), at("12:30"), "Work"), Busy(at("14:00"), at("15:00"), "Garden")), got.events)
        assertEquals("api/v1/calendar?from=2026-12-31&to=2027-01-01", GetUp.calendarPath(LocalDate.of(2026, 12, 31)))
    }

    // Sydney's clocks went back an hour at 3:00 on 5 April 2026.
    @Test fun an_event_across_a_clock_change_is_as_long_as_it_was() {
        val sunday = LocalDate.of(2026, 4, 5)
        val got = GetUp.calendarFrom(answer(event("2026-04-04T23:00:00+11:00", "2026-04-05T09:30:00+10:00")))!!.events
        assertEquals(11 * 60 * min + 30 * min, got[0].end - got[0].start)
        assertEquals(at("09:35", sunday), GetUp.freeAt(got, at("09:00", sunday)))
    }

    @Test fun an_answer_that_cannot_be_gone_by_is_none() {
        assertNull("no calendar read yet", GetUp.calendarFrom(answer(ready = false)))
        assertNull(GetUp.calendarFrom("""{"ready":true}"""))
        assertNull(GetUp.calendarFrom("<html>"))
        assertNull("a time that can't be read", GetUp.calendarFrom(answer(event("later", "2026-03-11T12:30:00+11:00"))))
        assertEquals(emptyList<Busy>(), GetUp.calendarFrom(answer())!!.events)
    }

    // ---- the rest ------------------------------------------------------------------------------------

    @Test fun a_long_wait_ends_in_time_even_when_android_is_as_late_as_it_may_be() {
        val nap = GetUp.napMs(50 * min)
        assertTrue(nap + nap * 3 / 4 <= 50 * min)
        assertEquals(6 * min, GetUp.napMs(6 * min))
        assertEquals(1_000L, GetUp.napMs(0))
    }

    @Test fun the_watch_says_worn_and_asleep() {
        fun state(content: Pb) = Reports.deviceState(Command(Pb().uint(1, 2).uint(2, 78).msg(4, Pb().msg(48, content)).build()).system)
        assertEquals(WatchBody(false, true, false), state(Pb().bool(1, false).uint(2, 80).bool(3, true).bool(4, false)))
        assertEquals(WatchBody(true, false, null), state(Pb().bool(1, true).bool(3, false)))
        assertNull(Reports.deviceState(null))
    }

    @Test fun the_row_reads_off_or_minutes() {
        assertEquals(listOf("Off", "30 min", "45 min", "50 min", "60 min", "90 min"), GetUp.CHOICES.map(::getUpLabel))
        assertTrue(GetUp.DEFAULT_MIN in GetUp.CHOICES)
        val names = setOf("Garden", "Team meetings", "Work")
        assertEquals("2 calendars", quietSummary(QuietDuring(known = names)))
        assertEquals("Garden", quietSummary(QuietDuring(setOf("Garden"), names)))
        assertEquals("None", quietSummary(QuietDuring(emptySet(), names)))
        assertNull(quietSummary(QuietDuring()))
        assertFalse(GetUp.noteId(at("10:00")) == GetUp.noteId(at("10:50")))
    }
}
