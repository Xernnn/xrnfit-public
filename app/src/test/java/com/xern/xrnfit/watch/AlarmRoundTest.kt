package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.link.LinkClosed
import com.xern.xrnfit.watch.proto.WatchAlarm
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One connection's alarms against a pretend watch that keeps its own (made-up alarms). */
class AlarmRoundTest {
    private val weekdays = WatchAlarm(1, 6, 30, 0b0011111)
    private val daily = WatchAlarm(2, 8, 0, WatchAlarm.EVERY_DAY, on = false)
    private val once = WatchAlarm(3, 13, 45, 0)

    private val logged = mutableListOf<String>()

    private fun round(watch: AlarmWatch, pending: AlarmEdits?) = runBlocking {
        alarmRound(pending, { watch.request(it) }, watch::send) { text, detail -> logged += "$text · $detail" }
    }

    /** Daily moved to 09:00 and switched on, the 13:45 deleted, a Sunday alarm added. */
    private val edits = AlarmEdits(listOf(weekdays, daily, once))
        .put(1, daily.copy(hour = 9, on = true))
        .remove(2)
        .put(null, WatchAlarm(hour = 21, minute = 0, days = 0b1000000))

    // Edits and deletions go without an answer, yet the edits waiting were cleared once every new
    // alarm was answered: a watch that didn't take them kept its old alarms, and the phone forgot
    // the changes for good while the log said "Set" and "Deleted".
    /** [edits] with the new 21:00 under the id the watch gave it. */
    private fun withNewAs(id: Int) = edits.copy(alarms = edits.alarms.map { if (it.id == null) it.copy(id = id) else it })

    @Test fun edits_the_watch_did_not_take_stay_waiting_and_are_not_logged() {
        val watch = AlarmWatch(listOf(weekdays, daily, once)).apply { ignores = true }
        val r = round(watch, edits)!!
        // The new alarm it did make waits under its id there.
        assertEquals(withNewAs(4), r.left)
        assertEquals(listOf("Alarm 21:00 · Added"), logged)
        assertEquals(listOf(weekdays, daily, once), r.alarms.take(3))
    }

    @Test fun edits_the_list_read_back_shows_are_done_and_logged() {
        val watch = AlarmWatch(listOf(weekdays, daily, once))
        val r = round(watch, edits)!!
        assertNull(r.left)
        // The watch gave the new alarm the id the deleted one had.
        assertEquals(listOf(weekdays, daily.copy(hour = 9, on = true), WatchAlarm(3, 21, 0, 0b1000000)), r.alarms)
        assertEquals(listOf("Alarm 21:00 · Added", "Alarm 09:00 · Set", "Alarm 13:45 · Deleted"), logged)
        assertEquals(setOf(3), r.deleted)
        assertNull(editsAfterRound(edits, edits, r.left, r.deleted, r.alarms))
    }

    // Edits made on the page during a round are built on the ones it sent, deletions and all.
    @Test fun edits_made_during_a_round_stay_less_the_deletions_that_took() {
        val watch = AlarmWatch(listOf(weekdays, daily, once))
        val r = round(watch, edits)!!
        val meanwhile = edits.put(0, weekdays.copy(minute = 45))
        val kept = editsAfterRound(meanwhile, edits, r.left, r.deleted, r.alarms)!!
        assertEquals(meanwhile.alarms.map { if (it.id == null) it.copy(id = 3) else it }, kept.alarms)
        assertEquals(emptySet<Int>(), kept.removed)
        // The next round moves the 06:30 and leaves the new alarm, which has id 3, alone.
        val next = alarmPlan(watch.alarms, kept, 10)
        assertEquals(listOf(weekdays.copy(minute = 45)), next.edits)
        assertTrue(next.deletes.isEmpty() && next.creates.isEmpty())
    }

    // A deletion kept waiting after it took would take off a new alarm given the same id.
    @Test fun what_is_left_for_the_next_round_leaves_out_the_deletions_that_took() {
        val watch = AlarmWatch(listOf(weekdays, daily, once)).apply { ignoresEdits = true }
        val left = round(watch, edits)!!.left!!
        // The 13:45 went and the 21:00 came, with the 13:45's id; daily is still 08:00.
        assertEquals(emptySet<Int>(), left.removed)
        assertEquals(withNewAs(3).alarms, left.alarms)
        val next = alarmPlan(watch.alarms, left, 10)
        assertEquals(listOf(daily.copy(hour = 9, on = true)), next.edits)
        assertTrue(next.deletes.isEmpty())
        assertTrue(next.creates.isEmpty())
    }

    // A new alarm the round made stayed without an id in what waited for the next round, and the
    // Watch page lists those: its delete button then named no alarm to delete, and the watch kept it.
    @Test fun a_new_alarm_made_in_a_round_that_left_edits_waiting_can_be_deleted() {
        val watch = AlarmWatch(listOf(weekdays, daily, once)).apply { ignoresEdits = true }
        val left = round(watch, edits)!!.left!!
        val gone = left.remove(left.alarms.indexOfFirst { it.hour == 21 })
        watch.ignoresEdits = false
        assertNull(round(watch, gone)!!.left)
        assertEquals(listOf(weekdays, daily.copy(hour = 9, on = true)), watch.alarms)
    }

    @Test fun a_new_alarm_made_in_a_round_that_left_edits_waiting_is_changed_in_place() {
        val watch = AlarmWatch(listOf(weekdays, daily, once)).apply { ignoresEdits = true }
        val left = round(watch, edits)!!.left!!
        val i = left.alarms.indexOfFirst { it.hour == 21 }
        val moved = left.put(i, left.alarms[i].copy(hour = 22))
        watch.ignoresEdits = false
        assertNull(round(watch, moved)!!.left)
        assertEquals(listOf(weekdays, daily.copy(hour = 9, on = true), WatchAlarm(3, 22, 0, 0b1000000)), watch.alarms)
    }

    // Taken off the page while the round that made it ran, it stayed on the watch.
    @Test fun a_new_alarm_taken_off_while_its_round_ran_is_deleted_by_the_next() {
        val watch = AlarmWatch(listOf(weekdays, daily, once))
        val r = round(watch, edits)!!
        val meanwhile = edits.remove(edits.alarms.indexOfFirst { it.hour == 21 })
        val kept = editsAfterRound(meanwhile, edits, r.left, r.deleted, r.alarms)!!
        assertNull(round(watch, kept)!!.left)
        assertEquals(listOf(weekdays, daily.copy(hour = 9, on = true)), watch.alarms)
    }

    @Test fun a_new_alarm_changed_while_its_round_ran_ends_as_changed_and_only_once() {
        val watch = AlarmWatch(listOf(weekdays, daily, once))
        val r = round(watch, edits)!!
        val i = edits.alarms.indexOfFirst { it.hour == 21 }
        val meanwhile = edits.put(i, edits.alarms[i].copy(hour = 22))
        val kept = editsAfterRound(meanwhile, edits, r.left, r.deleted, r.alarms)!!
        assertNull(round(watch, kept)!!.left)
        assertEquals(listOf(weekdays, daily.copy(hour = 9, on = true)), watch.alarms.take(2))
        assertEquals(listOf(WatchAlarm(hour = 22, minute = 0, days = 0b1000000)), watch.alarms.drop(2).map { it.copy(id = null) })
    }

    @Test fun a_list_read_back_that_does_not_come_leaves_the_edits_waiting() {
        val watch = AlarmWatch(listOf(weekdays, daily, once)).apply { listsAnswered = 1 }
        assertTrue(runCatching { round(watch, edits) }.exceptionOrNull() is LinkClosed)
    }

    @Test fun a_new_alarm_the_watch_made_without_answering_counts_as_made() {
        val watch = AlarmWatch(listOf(weekdays)).apply { answersCreate = false }
        val r = round(watch, AlarmEdits(listOf(weekdays)).put(null, WatchAlarm(hour = 21, minute = 0)))!!
        assertNull(r.left)
        assertEquals(2, r.alarms.size)
    }

    @Test fun with_nothing_waiting_the_list_is_read_once_and_nothing_sent() {
        val watch = AlarmWatch(listOf(weekdays, daily)).apply { ignores = true }
        val r = round(watch, null)!!
        assertNull(r.left)
        assertEquals(1, watch.lists)
        assertEquals(listOf(weekdays, daily), r.alarms)
        assertEquals(10, r.max)
    }
}
