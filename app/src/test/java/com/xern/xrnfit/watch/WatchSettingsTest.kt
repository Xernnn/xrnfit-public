package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.proto.Command
import com.xern.xrnfit.watch.proto.Commands
import com.xern.xrnfit.watch.proto.Pb
import com.xern.xrnfit.watch.proto.Pr
import com.xern.xrnfit.watch.proto.Spo2Config
import com.xern.xrnfit.watch.proto.StressConfig
import com.xern.xrnfit.watch.proto.WatchAlarm
import com.xern.xrnfit.watch.proto.wantedSpo2
import com.xern.xrnfit.watch.proto.wantedStress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun hex(s: String): ByteArray = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

private fun ByteArray.hex(): String = joinToString("") { "%02X".format(it) }

/**
 * SpO2 and stress measuring and the alarms. Every expected byte string here was made by protoc
 * from Gadgetbridge's own xiaomi.proto (wear_fitness.proto, wear_clock.proto; commit 73640f9) with
 * `protoc --encode=xiaomi.Command`, from the message Gadgetbridge's setSpo2Config, setStressConfig
 * and onSetAlarms build for the same case, so they are the watch's message shapes, not xrnfit's
 * own idea of them.
 */
class WatchSettingsTest {
    // ---- SpO2 and stress ----------------------------------------------------------------------

    @Test fun the_questions_are_gadgetbridges() {
        assertEquals("08081008", Commands.spo2Get().hex())
        assertEquals("0808100E", Commands.stressGet().hex())
        assertEquals("08111000", Commands.alarmsGet().hex())
    }

    @Test fun spo2_all_day_on_a_watch_with_the_mode_choice_changes_only_the_mode() {
        // health { spo2 { allDayCapable 1, mode SLEEP_ONLY, interval 10, alarmLow { on, 90 } } }
        val reported = Spo2Config.from(Command(hex("08081008520E3A0C08011001180A22040801105A")).health)!!
        assertEquals(Spo2Config(1, Spo2Config.SLEEP, 10, true, 90), reported)
        assertTrue(reported.modeChoice)
        assertTrue(reported.offersAllDay)
        // Nothing picked: nothing to send.
        assertEquals(reported, wantedSpo2(reported, null))
        val allDay = wantedSpo2(reported, Spo2Config.ALL_DAY)
        assertEquals("08081009520E3A0C08011002180A22040801105A", Commands.spo2Set(allDay).hex())
        // What goes out reads back as what was picked.
        assertEquals(allDay, Spo2Config.from(Command(Commands.spo2Set(allDay)).health))
    }

    @Test fun spo2_on_a_watch_with_the_plain_switch_is_off_or_all_day_and_the_low_alert_goes_as_gadgetbridge_sends_it() {
        // No interval and no low alert reported: the plain all-day switch.
        val reported = Spo2Config.from(Command(hex("0808100852083A06080110001800")).health)!!
        assertEquals(false, reported.modeChoice)
        assertNull(reported.alarmLowEnabled)
        // Sleep only isn't one of its choices; all day is.
        assertEquals(reported, wantedSpo2(reported, Spo2Config.SLEEP))
        val on = wantedSpo2(reported, Spo2Config.ALL_DAY)
        assertEquals("08081009520C3A0A08011002180022020800", Commands.spo2Set(on).hex())
    }

    @Test fun a_watch_without_all_day_spo2_is_not_sent_it() {
        val reported = Spo2Config(allDayCapable = 0, mode = Spo2Config.SLEEP, interval = 10)
        assertEquals(reported, wantedSpo2(reported, Spo2Config.ALL_DAY))
        assertEquals(Spo2Config.OFF, wantedSpo2(reported, Spo2Config.OFF).mode)
        assertEquals(listOf(Spo2Config.OFF, Spo2Config.SLEEP), com.xern.xrnfit.ui.spo2Choices(reported))
        assertEquals(listOf(Spo2Config.OFF, Spo2Config.SLEEP, Spo2Config.ALL_DAY), com.xern.xrnfit.ui.spo2Choices(reported.copy(allDayCapable = 1)))
    }

    @Test fun stress_all_day_keeps_the_relax_reminder_as_the_watch_has_it() {
        val reported = StressConfig.from(Command(hex("0808100E520A52080800120408001000")).health)!!
        assertEquals(StressConfig(allDay = false, relaxReminder = false, relaxUnknown2 = 0), reported)
        assertEquals(reported, wantedStress(reported, null))
        assertEquals("0808100F520A52080801120408001000", Commands.stressSet(wantedStress(reported, true)).hex())
        // A relax reminder the watch has on stays on.
        val relaxing = reported.copy(relaxReminder = true)
        assertEquals(true, StressConfig.from(Command(Commands.stressSet(wantedStress(relaxing, true))).health)!!.relaxReminder)
    }

    @Test fun the_log_names_spo2_modes() {
        assertEquals("off", spo2Text(Spo2Config.OFF))
        assertEquals("sleep", spo2Text(Spo2Config.SLEEP))
        assertEquals("all day", spo2Text(Spo2Config.ALL_DAY))
    }

    // ---- alarms -------------------------------------------------------------------------------

    private val weekdays = WatchAlarm(1, 6, 30, 0b0011111, on = true, smart = WatchAlarm.NORMAL)
    private val daily = WatchAlarm(2, 8, 0, WatchAlarm.EVERY_DAY, on = false, smart = WatchAlarm.SMART)
    private val once = WatchAlarm(4, 13, 45, 0, on = true, smart = WatchAlarm.NORMAL)

    @Test fun the_watchs_alarm_list_reads_with_its_ids_days_and_room() {
        // schedule { alarms { alarm { 1, weekly 31 }, alarm { 2, daily, off, smart }, alarm { 4, once }, maxAlarms 10, 0, 1 } }
        val reply = hex(
            "081110009A01400A3E0A120801120E12040806101E1805201F280138020A100802120C1204080810001801280038010A100804120C1204080D102D180028013802100A18002001",
        )
        val (alarms, max) = WatchAlarm.list(Command(reply).schedule)!!
        assertEquals(listOf(weekdays, daily, once), alarms)
        assertEquals(10, max)
        assertNull(WatchAlarm.list(null))
    }

    @Test fun alarms_are_created_edited_and_deleted_with_gadgetbridges_bytes() {
        assertEquals("081110019A0110120E12040806101E1805201F28013802", Commands.alarmCreate(weekdays.copy(id = null)).hex())
        // Every day goes as daily with no days, as Gadgetbridge sends ALARM_DAILY; smart off is 2.
        assertEquals("081110029A01121A100802120C120408081000180128003802", Commands.alarmEdit(daily.copy(smart = WatchAlarm.NORMAL)).hex())
        assertEquals("081110019A010E120C1204080D102D180028013802", Commands.alarmCreate(once.copy(id = null)).hex())
        // deleteAlarm's ids are a repeated field, one entry each.
        assertEquals("081110049A01062A0408010803", Commands.alarmDelete(listOf(1, 3)).hex())
    }

    @Test fun what_goes_out_reads_back_as_the_same_alarm() {
        for (a in listOf(weekdays, daily, once, WatchAlarm(7, 23, 59, 0b1010101, on = false))) {
            // The AlarmInfo of an edit, put in an alarm list as the watch reports one.
            val info = Command(Commands.alarmEdit(a)).schedule!!.bytes(3)!!
            val list = Pr(Pb().msg(1, Pb().bytes(1, info)).build())
            assertEquals(listOf(a), WatchAlarm.list(list)!!.first)
        }
    }

    @Test fun nothing_changed_sends_nothing() {
        val onWatch = listOf(weekdays, daily)
        assertTrue(alarmPlan(onWatch, AlarmEdits(onWatch)).isEmpty)
    }

    @Test fun the_plan_edits_by_id_creates_new_ones_and_deletes_only_what_was_taken_off() {
        val onWatch = listOf(weekdays, daily, once)
        val edits = AlarmEdits(onWatch)
            .put(0, weekdays.copy(hour = 6, minute = 45)) // moved
            .put(1, daily.copy(on = true)) // switched on
            .remove(2) // taken off
            .put(null, WatchAlarm(hour = 21, minute = 0, days = 0b1000000)) // new, Sundays
        val plan = alarmPlan(onWatch, edits, max = 10)
        assertEquals(listOf(weekdays.copy(minute = 45), daily.copy(on = true)), plan.edits)
        assertEquals(listOf(WatchAlarm(null, 21, 0, 0b1000000)), plan.creates)
        assertEquals(listOf(4), plan.deletes)
        // An edit keeps the watch's id and its smart setting.
        assertEquals(WatchAlarm.SMART, plan.edits[1].smart)
    }

    @Test fun an_alarm_made_on_the_wrist_meanwhile_is_left_alone_and_one_deleted_there_is_not_made_again() {
        val edits = AlarmEdits(listOf(weekdays, daily)).put(1, daily.copy(hour = 9))
        // Since the page last saw it, the wrist deleted alarm 2 and added alarm 5.
        val made = WatchAlarm(5, 10, 0, 0)
        val plan = alarmPlan(listOf(weekdays, made), edits)
        assertTrue(plan.isEmpty)
    }

    @Test fun a_new_alarm_the_watch_already_has_is_not_made_twice() {
        // The connection dropped after the create went out, before the edits were cleared.
        val edits = AlarmEdits(listOf(weekdays)).put(null, WatchAlarm(hour = 21, minute = 0))
        val plan = alarmPlan(listOf(weekdays, WatchAlarm(2, 21, 0, 0)), edits)
        assertTrue(plan.isEmpty)
    }

    @Test fun no_more_alarms_are_made_than_the_watch_holds() {
        val full = (1..9).map { WatchAlarm(it, it, 0, 0) }
        val edits = AlarmEdits(full).put(null, WatchAlarm(hour = 20, minute = 0)).put(null, WatchAlarm(hour = 21, minute = 0))
        assertEquals(1, alarmPlan(full, edits, max = 10).creates.size)
        // One taken off in the same round makes room for the second.
        assertEquals(2, alarmPlan(full, edits.remove(0), max = 10).creates.size)
    }

    /** A watch that holds at most [max] alarms and refuses a new one past that, numbering new ones after the highest id. */
    private fun fullWatchRuns(onWatch: List<WatchAlarm>, steps: List<AlarmStep>, max: Int): List<WatchAlarm> {
        val held = onWatch.toMutableList()
        for (step in steps) when (step) {
            is AlarmStep.Edit -> held.replaceAll { if (it.id == step.alarm.id) step.alarm else it }
            is AlarmStep.Delete -> held.removeAll { it.id in step.ids }
            is AlarmStep.Create -> if (held.size < max) held += step.alarm.copy(id = (held.maxOfOrNull { it.id ?: 0 } ?: 0) + 1)
        }
        return held
    }

    @Test fun on_a_full_watch_the_deletion_goes_before_the_new_alarm_so_it_fits() {
        // Ten of ten on the watch; one taken off and one added in the same round.
        val full = (1..10).map { WatchAlarm(it, it, 0, 0) }
        val edits = AlarmEdits(full).remove(0).put(2, full[3].copy(minute = 30)).put(null, WatchAlarm(hour = 21, minute = 0))
        val plan = alarmPlan(full, edits, max = 10)
        assertEquals(1, plan.creates.size)
        // Edits, then the deletion, then the new alarm: sent new-first, the watch at 10 refused it.
        assertEquals(listOf(AlarmStep.Edit::class, AlarmStep.Delete::class, AlarmStep.Create::class), plan.steps.map { it::class })
        val after = fullWatchRuns(full, plan.steps, max = 10)
        assertEquals(10, after.size)
        assertTrue(after.any { it.hour == 21 })
        assertTrue(after.none { it.id == 1 })
        assertTrue(after.any { it.id == 4 && it.minute == 30 })
    }

    @Test fun edits_survive_being_kept_as_json() {
        val edits = AlarmEdits(listOf(weekdays, WatchAlarm(hour = 21, minute = 0)), setOf(4))
        val json = com.xern.xrnfit.data.docJson.encodeToString(AlarmEdits.serializer(), edits)
        assertEquals(edits, com.xern.xrnfit.data.docJson.decodeFromString(AlarmEdits.serializer(), json))
        // The watch's list is where the next change starts when nothing is waiting.
        assertEquals(AlarmEdits(listOf(once)), AlarmEdits.from(listOf(once), null))
        assertEquals(edits, AlarmEdits.from(listOf(once), edits))
    }

    @Test fun days_and_times_read_as_short_labels() {
        assertEquals("Once", alarmDays(0))
        assertEquals("Every day", alarmDays(WatchAlarm.EVERY_DAY))
        assertEquals("Weekdays", alarmDays(0b0011111))
        assertEquals("Weekends", alarmDays(0b1100000))
        assertEquals("Mon Wed Fri", alarmDays(0b0010101))
        assertEquals("06:05", alarmTime(WatchAlarm(hour = 6, minute = 5)))
        assertEquals("On", alarmEditNote(daily, daily.copy(on = true)))
        assertEquals("Off", alarmEditNote(weekdays, weekdays.copy(on = false)))
        assertEquals("Set", alarmEditNote(weekdays, weekdays.copy(hour = 7)))
    }
}
