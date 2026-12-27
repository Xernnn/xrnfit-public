package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.link.LinkClosed
import com.xern.xrnfit.watch.proto.WatchFace
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A face's way onto the watch from Add and the gallery, against a pretend watch. */
class FacePutTest {
    private val builtIn = listOf(
        WatchFace("1", "Swirl", active = false, canDelete = false),
        WatchFace("2", "Dynamic data", active = false, canDelete = false),
        WatchFace("3", "Step space", active = false, canDelete = false),
    )

    private fun ours(id: String, name: String, active: Boolean = false) = WatchFace(id, name, active, canDelete = true)

    private val ladder = ours("167219103", "xrnfit Ladder", active = true)
    private val edge = ours("167219101", "xrnfit Edge")
    private val stack = ours("167219104", "xrnfit Stack")

    private fun file(id: String, name: String) = FaceFile.read(sampleFace(id = id, name = name.toByteArray()))!!

    private val horizon = file("167219105", "xrnfit Horizon")
    private val bytes = ByteArray(0)

    /**
     * A watch with [faces]: what it was asked, in order. It takes a face's upload unless told to
     * [refuse], and lists it [listsAfter] settles later (as the one showing when it [showsItself]).
     * Like the watch, it lets no built-in face go and not the one showing.
     */
    private class Pretend(var faces: List<WatchFace>) : FaceWatch {
        val asked = mutableListOf<String>()
        var refuse: FaceInstall.Refused? = null
        var listsAfter = 1
        var showsItself = false
        var drops = false
        private var taken: FaceFile? = null

        override suspend fun list(): List<WatchFace> {
            asked += "list"
            return faces
        }

        override suspend fun show(id: String) {
            asked += "show $id"
            faces = faces.map { it.copy(active = it.id == id) }
        }

        override suspend fun delete(id: String) {
            asked += "delete $id"
            if (faces.first { it.id == id }.deletable) faces = faces.filter { it.id != id }
        }

        override suspend fun upload(face: FaceFile, bytes: ByteArray) {
            asked += "upload ${face.id}"
            if (drops) throw LinkClosed("no ack for a face part")
            refuse?.let { throw it }
            taken = face
        }

        override suspend fun settle() {
            asked += "settle"
            val face = taken ?: return
            if (--listsAfter > 0) return
            if (showsItself) faces = faces.map { it.copy(active = false) }
            faces = faces + WatchFace(face.id, face.name, active = showsItself, canDelete = true)
            taken = null
        }
    }

    private fun put(w: Pretend, face: FaceFile, ask: FaceAsk, known: List<WatchFace> = w.faces) = runBlocking { putFace(w, face, bytes, ask, known) }

    private fun showing(w: Pretend) = w.faces.single { it.active }.id

    @Test fun a_face_not_on_the_watch_goes_on_and_is_then_shown() {
        val w = Pretend(builtIn + ladder)
        assertEquals(FacePutResult(FaceOutcome.SHOWN), put(w, horizon, FaceAsk(show = true)))
        assertEquals(listOf("list", "upload ${horizon.id}", "settle", "list", "show ${horizon.id}", "list"), w.asked)
        assertEquals(horizon.id, showing(w))
    }

    @Test fun add_puts_a_face_on_without_showing_it() {
        val w = Pretend(builtIn + ladder)
        assertEquals(FaceOutcome.ADDED, put(w, horizon, FaceAsk(show = false)).outcome)
        assertFalse(w.asked.any { it.startsWith("show") })
        assertEquals(ladder.id, showing(w))
    }

    @Test fun a_face_on_the_watch_already_is_shown_without_sending_it_again() {
        val w = Pretend(builtIn + ladder + edge)
        assertEquals(FaceOutcome.SHOWN, put(w, file(edge.id, edge.name), FaceAsk(show = true)).outcome)
        assertEquals(listOf("list", "show ${edge.id}", "list"), w.asked)
        // Add of one there says so, and sends nothing.
        val add = Pretend(builtIn + ladder + edge)
        assertEquals(FaceOutcome.ALREADY, put(add, file(edge.id, edge.name), FaceAsk(show = false)).outcome)
        assertEquals(listOf("list"), add.asked)
    }

    @Test fun the_list_read_now_counts_over_one_kept_from_a_watch_that_had_just_restarted() {
        // Kept: only the built-in faces, as a watch lists them for a while after a restart.
        val w = Pretend(builtIn + ladder + edge)
        assertEquals(FaceOutcome.SHOWN, put(w, file(edge.id, edge.name), FaceAsk(show = true), known = builtIn).outcome)
        assertFalse(w.asked.any { it.startsWith("upload") })
    }

    @Test fun putting_a_face_on_again_deletes_the_old_build_first() {
        val w = Pretend(builtIn + ladder + edge)
        assertEquals(FaceOutcome.SHOWN, put(w, file(edge.id, edge.name), FaceAsk(show = true, replace = true)).outcome)
        assertEquals(listOf("list", "delete ${edge.id}", "list", "upload ${edge.id}", "settle", "list", "show ${edge.id}", "list"), w.asked)
        assertEquals(edge.id, showing(w))
    }

    @Test fun putting_the_face_showing_on_again_shows_a_built_in_one_meanwhile() {
        // The watch lets no face go while it shows it.
        val w = Pretend(builtIn + ladder + edge)
        assertEquals(FaceOutcome.SHOWN, put(w, file(ladder.id, ladder.name), FaceAsk(show = true, replace = true)).outcome)
        assertEquals("show 1", w.asked[1])
        assertTrue(w.asked.indexOf("show 1") < w.asked.indexOf("delete ${ladder.id}"))
        assertEquals(ladder.id, showing(w))
        assertEquals(1, w.faces.count { it.id == ladder.id })
    }

    @Test fun a_built_in_face_is_never_put_on_again() {
        val w = Pretend(builtIn.map { if (it.id == "1") it.copy(active = true) else it })
        assertEquals(FaceOutcome.REFUSED, put(w, file("2", "Dynamic data"), FaceAsk(show = true, replace = true)).outcome)
        assertFalse(w.asked.any { it.startsWith("delete") || it.startsWith("upload") })
    }

    @Test fun a_full_watch_is_said_before_anything_is_sent() {
        val w = Pretend(builtIn + ladder + edge + stack)
        assertEquals(FacePutResult(FaceOutcome.FULL), put(w, horizon, FaceAsk(show = true)))
        assertEquals(listOf("list"), w.asked)
    }

    @Test fun a_face_picked_to_make_room_goes_first_then_the_new_one_goes_on() {
        val w = Pretend(builtIn + ladder + edge + stack)
        assertEquals(FaceOutcome.SHOWN, put(w, horizon, FaceAsk(show = true, remove = stack.id)).outcome)
        assertTrue(w.asked.indexOf("delete ${stack.id}") < w.asked.indexOf("upload ${horizon.id}"))
        assertEquals(listOf(ladder.id, edge.id, horizon.id), addedFaces(w.faces).map { it.id })
    }

    @Test fun neither_a_built_in_face_nor_the_one_showing_is_taken_off_to_make_room() {
        for (remove in listOf("1", ladder.id)) {
            val w = Pretend(builtIn + ladder + edge + stack)
            assertEquals(remove, FaceOutcome.REFUSED, put(w, horizon, FaceAsk(show = true, remove = remove)).outcome)
            assertFalse(remove, w.asked.any { it.startsWith("delete") || it.startsWith("upload") })
        }
    }

    @Test fun the_faces_offered_to_make_room_are_added_ones_not_showing() {
        assertEquals(listOf(edge, stack), removableFaces(builtIn + ladder + edge + stack))
        assertEquals(emptyList<WatchFace>(), removableFaces(builtIn + ladder))
    }

    @Test fun a_watch_that_says_no_to_a_face_is_full_while_it_holds_one_to_take_off() {
        val w = Pretend(builtIn + ladder + edge).apply { refuse = FaceInstall.Refused("face", 5) }
        assertEquals(FacePutResult(FaceOutcome.FULL, 5), put(w, horizon, FaceAsk(show = true)))
        val upload = Pretend(builtIn + ladder + edge).apply { refuse = FaceInstall.Refused("upload", 1) }
        assertEquals(FacePutResult(FaceOutcome.FULL, 1), put(upload, horizon, FaceAsk(show = true)))
        // Only the face showing: nothing to take off, so it's a no.
        val alone = Pretend(builtIn + ladder).apply { refuse = FaceInstall.Refused("face", 5) }
        assertEquals(FacePutResult(FaceOutcome.REFUSED, 5), put(alone, horizon, FaceAsk(show = true)))
    }

    @Test fun a_no_after_a_face_was_taken_off_for_room_is_a_no_not_full_again() {
        // Else each no would offer one more face to take off.
        val w = Pretend(builtIn + ladder + edge + stack).apply { refuse = FaceInstall.Refused("face", 5) }
        assertEquals(FacePutResult(FaceOutcome.REFUSED, 5), put(w, horizon, FaceAsk(show = true, remove = stack.id)))
        val again = Pretend(builtIn + ladder + edge).apply { refuse = FaceInstall.Refused("face", 5) }
        assertEquals(FaceOutcome.REFUSED, put(again, file(edge.id, edge.name), FaceAsk(show = true, replace = true)).outcome)
    }

    @Test fun a_watch_that_says_it_has_the_face_shows_it() {
        val w = Pretend(builtIn + ladder).apply { refuse = FaceInstall.Refused("face", 2) }
        // It held the face all along; its list lacked it.
        val held = WatchFace(horizon.id, horizon.name, active = false, canDelete = true)
        val watch = object : FaceWatch by w {
            var listed = 0
            override suspend fun list(): List<WatchFace> = w.list().let { if (listed++ == 0) it else it + held }
        }
        val r = runBlocking { putFace(watch, horizon, bytes, FaceAsk(show = true), w.faces) }
        assertEquals(FaceOutcome.SHOWN, r.outcome)
        assertTrue(w.asked.contains("show ${horizon.id}"))
        val add = Pretend(builtIn + ladder).apply { refuse = FaceInstall.Refused("face", 2) }
        assertEquals(FaceOutcome.ALREADY, put(add, horizon, FaceAsk(show = false)).outcome)
    }

    @Test fun a_link_that_goes_on_the_way_is_said() {
        val w = Pretend(builtIn + ladder).apply { drops = true }
        assertEquals(FaceOutcome.DROPPED, put(w, horizon, FaceAsk(show = true)).outcome)
    }

    @Test fun a_face_the_watch_is_slow_to_list_is_looked_for_twice_then_said_missing() {
        val slow = Pretend(builtIn + ladder).apply { listsAfter = 2 }
        assertEquals(FaceOutcome.SHOWN, put(slow, horizon, FaceAsk(show = true)).outcome)
        assertEquals(2, slow.asked.count { it == "settle" })
        val never = Pretend(builtIn + ladder).apply { listsAfter = 9 }
        assertEquals(FaceOutcome.MISSING, put(never, horizon, FaceAsk(show = true)).outcome)
        assertFalse(never.asked.any { it.startsWith("show") })
    }

    @Test fun a_face_the_watch_shows_by_itself_is_not_shown_again() {
        val w = Pretend(builtIn + ladder).apply { showsItself = true }
        assertEquals(FaceOutcome.SHOWN, put(w, horizon, FaceAsk(show = true)).outcome)
        assertFalse(w.asked.any { it.startsWith("show") })
    }
}
