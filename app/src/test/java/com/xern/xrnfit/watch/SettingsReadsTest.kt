package com.xern.xrnfit.watch

import org.junit.Assert.assertEquals
import org.junit.Test

/** What a connection asks the watch beyond the profile and heart rate, each request a wait in its set-up. */
class SettingsReadsTest {
    private fun reads(
        pageOpen: Boolean = false,
        measuringPending: Boolean = false,
        measuringKnown: Boolean = true,
        alarmEdits: Boolean = false,
        alarmsKnown: Boolean = true,
        unfinishedFace: Boolean = false,
    ) = settingsReads(pageOpen, measuringPending, measuringKnown, alarmEdits, alarmsKnown, unfinishedFace)

    // Every connection asked for SpO2, stress, the alarms and the faces, one after another, though
    // nothing waited for them: four more waits after every drop, for a page nobody had open.
    @Test fun with_the_page_closed_and_nothing_waiting_nothing_more_is_read() {
        assertEquals(SettingsReads(measuring = false, alarms = false, faces = false), reads())
    }

    @Test fun with_the_page_open_everything_it_shows_is_read() {
        assertEquals(SettingsReads.ALL, reads(pageOpen = true))
    }

    @Test fun a_pick_waiting_to_go_is_read_and_sent() {
        assertEquals(SettingsReads(measuring = true, alarms = false, faces = false), reads(measuringPending = true))
        assertEquals(SettingsReads(measuring = false, alarms = true, faces = false), reads(alarmEdits = true))
    }

    // The page shows SpO2, stress and the alarms from the last reading while the watch is away, and
    // a change made there goes at the next connection: so each is read once to have something.
    @Test fun what_the_page_has_never_had_is_read_once() {
        assertEquals(SettingsReads(measuring = true, alarms = true, faces = false), reads(measuringKnown = false, alarmsKnown = false))
    }

    @Test fun a_face_cut_short_has_the_faces_read_to_delete_it() {
        assertEquals(SettingsReads(measuring = false, alarms = false, faces = true), reads(unfinishedFace = true))
    }
}
