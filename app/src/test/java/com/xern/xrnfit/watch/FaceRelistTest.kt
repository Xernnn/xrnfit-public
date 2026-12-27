package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.proto.WatchFace
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The face list kept fresh on a link. A watch that had just restarted listed only its built-in faces
 * on connecting, though it still held one of xrnfit's; the list stayed so until the next face change.
 */
class FaceRelistTest {
    private val builtIn = listOf("Pulse", "Rings", "Digits")

    /** The watch: what it lists at each try. */
    private class Watch(vararg val lists: List<String>) {
        var listed = 0
        fun list(): List<String> = lists[minOf(listed++, lists.size - 1)]
    }

    @Test fun a_list_read_on_connecting_is_read_again_and_the_later_longer_one_replaces_it() = runBlocking {
        val watch = Watch(builtIn, builtIn + "Edge")
        val nudges = Channel<Unit>(Channel.CONFLATED)
        var shown = watch.list()
        val keeping = launch { keepFacesListed(nudges, firstAfterMs = 20, listedEarly = { true }, settleMs = 5, failed = {}) { shown = watch.list() } }
        delay(150)
        keeping.cancel()
        assertEquals(builtIn + "Edge", shown)
        assertEquals(2, watch.listed)
    }

    @Test fun a_list_not_read_on_connecting_is_left_to_whoever_needs_it() = runBlocking {
        val watch = Watch(builtIn)
        val nudges = Channel<Unit>(Channel.CONFLATED)
        val keeping = launch { keepFacesListed(nudges, firstAfterMs = 20, listedEarly = { false }, settleMs = 5, failed = {}) { watch.list() } }
        delay(100)
        keeping.cancel()
        assertEquals(0, watch.listed)
    }

    @Test fun faces_changing_on_the_watch_list_them_again_once_for_a_burst() = runBlocking {
        val watch = Watch(builtIn, builtIn + "Edge")
        val nudges = Channel<Unit>(Channel.CONFLATED)
        var shown: List<String>? = null
        val keeping = launch { keepFacesListed(nudges, firstAfterMs = 60_000, listedEarly = { true }, settleMs = 30, failed = {}) { shown = watch.list() } }
        repeat(3) { nudges.trySend(Unit) }
        delay(15)
        nudges.trySend(Unit)
        delay(150)
        assertEquals(1, watch.listed)
        assertEquals(builtIn, shown)
        nudges.trySend(Unit)
        delay(150)
        keeping.cancel()
        assertEquals(builtIn + "Edge", shown)
    }

    @Test fun a_listing_that_fails_waits_for_the_next_nudge() = runBlocking {
        var tries = 0
        val failures = mutableListOf<String>()
        val nudges = Channel<Unit>(Channel.CONFLATED)
        val keeping = launch {
            keepFacesListed(nudges, firstAfterMs = 60_000, listedEarly = { true }, settleMs = 5, failed = { failures += it.message.orEmpty() }) {
                if (++tries == 1) throw java.io.IOException("no answer")
            }
        }
        nudges.trySend(Unit)
        delay(80)
        nudges.trySend(Unit)
        delay(80)
        keeping.cancel()
        assertEquals(2, tries)
        assertEquals(listOf("no answer"), failures)
    }

    // A link the watch's restart cut short mid-upload came back to a list without the half face, and
    // xrnfit forgot it at once: picking it later restarts the watch.
    @Test fun an_unfinished_face_missing_from_an_early_list_is_kept_until_a_settled_one() {
        assertEquals(Unfinished.KEEP, unfinishedFace(null, settled = false))
        assertEquals(Unfinished.FORGET, unfinishedFace(null, settled = true))
        val half = WatchFace("2000042", "Edge", active = false, canDelete = true)
        assertEquals(Unfinished.DELETE, unfinishedFace(half, settled = false))
        assertEquals(Unfinished.KEEP, unfinishedFace(half.copy(active = true), settled = true))
    }
}
