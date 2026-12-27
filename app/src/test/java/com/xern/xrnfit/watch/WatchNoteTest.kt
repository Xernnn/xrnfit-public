package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.WatchNow.Status
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** The watch service's own notification, which stays in the shade while the link lasts. */
class WatchNoteTest {
    private val connected = WatchNow(status = Status.CONNECTED, battery = 80)

    // Every start of the service (Sync now, a settings change, the hourly job) posted "Connecting to
    // the watch", which then stayed while connected until the state next changed.
    @Test fun a_start_while_connected_says_connected() {
        assertEquals("Watch connected · 80%", startNoteText(connected, ready = true))
        assertEquals("Watch out of reach", startNoteText(WatchNow(status = Status.WAITING), ready = true))
        assertEquals("Bluetooth is off", startNoteText(WatchNow(status = Status.WAITING, problem = "Bluetooth is off"), ready = true))
    }

    @Test fun a_process_just_started_with_a_watch_set_up_is_connecting() {
        assertEquals("Connecting to the watch", startNoteText(WatchNow(), ready = true))
        assertEquals("Watch not set up", startNoteText(WatchNow(), ready = false))
    }

    // Each part of a face's upload changes the state, as does every sync and setting; each change
    // posted the notification again, and made its channel again: hundreds of posts for one face.
    @Test fun the_notification_goes_again_only_when_it_reads_differently() = runBlocking {
        val upload = (1..300).map { connected.copy(faceUpload = FaceUpload("Cards", it, 300)) }
        val states = listOf(connected) + upload + connected.copy(syncing = true) + connected.copy(battery = 79) + connected.copy(battery = 79, firmware = "1.0")
        assertEquals(listOf("Watch connected · 80%", "Watch connected · 79%"), noteTexts(states.asFlow()).toList())
    }
}
