package com.xern.xrnfit.watch

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A settings change the watch didn't take, tried again on the same link; and the archive's one re-read. */
class SettingsRetryTest {
    private val waits = listOf(10L, 20L, 30L)

    // A settings round that failed (an alarm edit the watch didn't take, a reading that didn't come)
    // waited for the next connection, days away for a watch that stays connected, and said nothing.
    @Test fun a_round_that_fails_is_tried_again_and_each_failure_is_told() = runBlocking {
        var rounds = 0
        val told = mutableListOf<Int>()
        val went = retrying(waits, { true }, { _, n -> told += n }) {
            if (++rounds < 3) throw SettingsFailed(listOf("Alarms"))
        }
        assertTrue(went)
        assertEquals(3, rounds)
        assertEquals(listOf(1, 2), told)
    }

    @Test fun it_stops_after_four_tries() = runBlocking {
        var rounds = 0
        val told = mutableListOf<Int>()
        assertFalse(retrying(waits, { true }, { _, n -> told += n }) { rounds++; error("no") })
        assertEquals(4, rounds)
        assertEquals(listOf(1, 2, 3, 4), told)
    }

    @Test fun it_stops_when_the_link_ends() = runBlocking {
        var rounds = 0
        var linked = true
        assertFalse(retrying(waits, { linked }, { _, _ -> linked = false }) { rounds++; error("no") })
        assertEquals(1, rounds)
    }

    @Test fun after_a_first_try_that_failed_it_goes_on_from_the_second() = runBlocking {
        val told = mutableListOf<Int>()
        assertFalse(retrying(waits, { true }, { _, n -> told += n }, from = 2) { error("no") })
        assertEquals(listOf(2, 3, 4), told)
    }

    // The stress queue's failure was ignored and the re-read marked done: the stress of the days
    // before the update, which only the archive still had, never reached the hub.
    @Test fun the_archive_reread_is_done_only_when_its_stress_was_queued() = runBlocking {
        val logged = mutableListOf<String>()
        assertFalse(archiveReread({}, { throw java.io.IOException("disk full") }) { logged += it })
        assertEquals(1, logged.size)
        var queued = false
        assertFalse(archiveReread({ throw SecurityException("not allowed") }, { queued = true }) {})
        assertFalse(queued)
        assertTrue(archiveReread({}, { queued = true }) {})
        assertTrue(queued)
    }
}
