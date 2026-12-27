package com.xern.xrnfit.ui

import com.xern.xrnfit.watch.FaceAsk
import com.xern.xrnfit.watch.FaceOutcome
import com.xern.xrnfit.watch.FaceUpload
import com.xern.xrnfit.watch.proto.WatchFace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The gallery of the faces that come with xrnfit: what it marks and what a tap offers. */
class FaceGalleryTest {
    private val swirl = WatchFace("1", "Swirl", active = false, canDelete = false)
    private val ladder = WatchFace("167219103", "xrnfit Ladder", active = true, canDelete = true)
    private val edge = WatchFace("167219101", "xrnfit Edge", active = false, canDelete = true)
    private val faces = listOf(swirl, ladder, edge)
    private val horizon = "167219105"

    @Test fun each_face_is_marked_as_the_watch_has_it() {
        assertEquals(FaceMark.SHOWING, faceMark(ladder.id, faces))
        assertEquals(FaceMark.ON_WATCH, faceMark(edge.id, faces))
        assertEquals(FaceMark.NONE, faceMark(horizon, faces))
        assertEquals(FaceMark.NONE, faceMark(ladder.id, null))
    }

    @Test fun a_tap_puts_a_face_on_shows_one_there_or_puts_it_on_again() {
        assertEquals(listOf(GalleryAct.PUT_ON), galleryActs(horizon, faces, null))
        assertEquals(listOf(GalleryAct.SHOW, GalleryAct.PUT_ON_AGAIN), galleryActs(edge.id, faces, null))
        // The face showing can be put on again (a newer build), not shown.
        assertEquals(listOf(GalleryAct.PUT_ON_AGAIN), galleryActs(ladder.id, faces, null))
        // One built in with the same id is only shown: it can't go.
        assertEquals(listOf(GalleryAct.SHOW), galleryActs(swirl.id, faces, null))
    }

    @Test fun nothing_is_offered_while_a_face_goes_or_the_watch_is_away() {
        val going = FaceUpload("xrnfit Edge", 3, 40, edge.id)
        assertEquals(emptyList<GalleryAct>(), galleryActs(horizon, faces, going))
        assertEquals(emptyList<GalleryAct>(), galleryActs(edge.id, faces, FaceUpload("xrnfit Horizon", 0, 0, horizon)))
        assertEquals(emptyList<GalleryAct>(), galleryActs(horizon, null, null))
        // One that ended, however it ended, leaves the gallery free.
        assertEquals(listOf(GalleryAct.PUT_ON), galleryActs(horizon, faces, going.copy(outcome = FaceOutcome.DROPPED)))
    }

    @Test fun putting_on_shows_the_face_and_putting_on_again_replaces_it() {
        assertNull(askFor(GalleryAct.SHOW))
        assertEquals(FaceAsk(show = true), askFor(GalleryAct.PUT_ON))
        assertEquals(FaceAsk(show = true, replace = true), askFor(GalleryAct.PUT_ON_AGAIN))
    }

    @Test fun every_end_short_of_the_watch_is_said_and_a_full_watch_has_its_own_choice() {
        fun ended(o: FaceOutcome, code: Int? = null) = FaceUpload("xrnfit Horizon", 10, 40, horizon, o, code)
        assertEquals("Refused · 5", outcomeTitle(ended(FaceOutcome.REFUSED, 5)))
        assertEquals("Refused", outcomeTitle(ended(FaceOutcome.REFUSED)))
        assertEquals("Link lost", outcomeTitle(ended(FaceOutcome.DROPPED)))
        assertEquals("Not listed", outcomeTitle(ended(FaceOutcome.MISSING)))
        assertEquals("Already on the watch", outcomeTitle(ended(FaceOutcome.ALREADY)))
        assertNull(outcomeTitle(ended(FaceOutcome.FULL)))
        assertNull(outcomeTitle(FaceUpload("xrnfit Horizon", 10, 40, horizon)))
        assertNull(outcomeTitle(null))
    }

    @Test fun an_upload_is_going_until_it_has_an_outcome_and_only_a_failure_says_failed() {
        val going = FaceUpload("xrnfit Horizon", 0, 0, horizon)
        assertTrue(going.going)
        assertFalse(going.failed)
        assertTrue(going.copy(outcome = FaceOutcome.FULL).failed)
        assertTrue(going.copy(outcome = FaceOutcome.DROPPED).failed)
        assertFalse(going.copy(outcome = FaceOutcome.ALREADY).failed)
        assertFalse(going.copy(outcome = FaceOutcome.ALREADY).going)
    }
}
