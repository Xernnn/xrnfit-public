package com.xern.xrnfit.ui

import com.xern.xrnfit.watch.FaceFile
import com.xern.xrnfit.watch.WatchSteps
import com.xern.xrnfit.watch.proto.WatchAlarm
import com.xern.xrnfit.watch.proto.WatchFace
import org.junit.Assert.assertEquals
import org.junit.Test

class WatchSubPagesTest {
    private val view = WatchView(ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true)
    private val apps = listOf(NoteApp("a", "Messages", 3, true), NoteApp("b", "Mail", null, true), NoteApp("c", "Chat", null, false))

    @Test
    fun the_notifications_row_says_off_on_or_how_many_apps_go() {
        assertEquals("Off", notesSummary(view.copy(notesAllowed = false)))
        assertEquals("Off", notesSummary(view.copy(notes = false, apps = apps)))
        assertEquals("On", notesSummary(view.copy(apps = apps)))
        assertEquals("2 apps", notesSummary(view.copy(pickedOnly = true, apps = apps)))
    }

    @Test
    fun the_alarms_row_says_how_many_are_on() {
        val alarms = listOf(WatchAlarm(1, 6, 30, 0b0011111, on = true), WatchAlarm(2, 8, 0, 0b1100000, on = false), WatchAlarm(3, 13, 45, 0, on = true))
        assertEquals("2 on", alarmsSummary(alarms))
        assertEquals("Off", alarmsSummary(alarms.map { it.copy(on = false) }))
        assertEquals(null, alarmsSummary(emptyList()))
    }

    @Test
    fun the_head_shows_the_watch_s_own_steps_only_for_today() {
        val today = 20_440L
        assertEquals(8_231, stepsToday(WatchSteps(today, 8_231, 0), today))
        assertEquals(null, stepsToday(WatchSteps(today - 1, 12_004, 0), today))
        assertEquals(null, stepsToday(null, today))
    }

    @Test
    fun a_face_already_on_the_watch_is_said_rather_than_doing_nothing() {
        val ok = FaceFile("167219101", "Edge", 274_548, FaceFile.PREVIEW_TYPE, FaceFile.PREVIEW_COMPRESSION, 180, 216)
        val onWatch = listOf(WatchFace("167219101", "Edge", active = false, canDelete = true), WatchFace("1", "Swirl", active = true, canDelete = false))
        assertEquals(Picked.OnWatch, pickedFace(ok, onWatch))
        assertEquals(Picked.Add, pickedFace(ok, onWatch.drop(1)))
        assertEquals(Picked.Refused("Not a watch face"), pickedFace(null, onWatch))
        assertEquals(Picked.Refused("Too big"), pickedFace(ok.copy(size = FaceFile.MAX_SIZE + 1), emptyList()))
    }
}
