package com.xern.xrnfit.ui

import com.xern.xrnfit.watch.proto.WatchFace
import org.junit.Assert.assertEquals
import org.junit.Test

/** The Faces row on the Watch page: names, order, pictures and what a tap on a face offers. */
class FacesRowTest {
    private val swirl = WatchFace("1000001", "Swirl", active = false, canDelete = false)
    private val edge = WatchFace(OwnFace.EDGE.id, "xrnfit Edge", active = false, canDelete = true)
    private val horizon = WatchFace("167219105", "xrnfit Horizon", active = true, canDelete = true)
    private val added = WatchFace("2000001", "Neon", active = false, canDelete = true)
    private val xrnfits = setOf(OwnFace.EDGE.id, "167219105")

    @Test fun xrnfits_faces_are_named_without_xrnfit() {
        assertEquals("Edge", faceLabel("xrnfit Edge"))
        assertEquals("Swirl", faceLabel("Swirl"))
        assertEquals("xrnfit", faceLabel("xrnfit"))
        assertEquals("xrnfit ", faceLabel("xrnfit "))
    }

    @Test fun the_face_showing_comes_first_then_the_added_ones_then_the_built_in_ones() {
        val dynamic = WatchFace("1000002", "Dynamic data", active = false, canDelete = false)
        assertEquals(listOf(horizon, edge, added, swirl, dynamic), facesInRow(listOf(swirl, dynamic, edge, horizon, added)))
        assertEquals(listOf(edge, swirl), facesInRow(listOf(swirl, edge)))
        // A built-in face showing still comes first.
        val showingSwirl = swirl.copy(active = true)
        assertEquals(listOf(showingSwirl, edge, added, dynamic), facesInRow(listOf(dynamic, edge, showingSwirl, added)))
    }

    @Test fun tiles_that_all_fit_keep_their_width() {
        assertEquals(88f, peekTile(width = 372f, count = 3, base = 88f, gap = 12f), 0.001f)
        assertEquals(88f, peekTile(width = 340f, count = 3, base = 88f, gap = 12f), 0.001f)
    }

    @Test fun a_row_that_goes_on_shows_the_last_tile_it_can_cut_in_half() {
        // A phone's row: 372 wide, seven tiles (six faces and Add). Three whole and half of the fourth.
        val tile = peekTile(width = 372f, count = 7, base = 88f, gap = 12f)
        assertEquals(96f, tile, 0.001f)
        assertEquals(372f, 3 * (tile + 12f) + tile / 2, 0.001f)
        // 88 wide tiles would have ended the fourth just past the edge, which looks like the row's end.
        for (width in listOf(260f, 300f, 340f, 372f, 420f, 520f)) {
            val t = peekTile(width, count = 9, base = 88f, gap = 12f)
            val step = t + 12f
            val seen = (width / step) % 1f
            assertEquals("width $width", (t / 2) / step, seen, 0.001f)
            assertEquals("width $width", 88f, t, 88f * 0.3f)
        }
    }

    @Test fun a_tap_offers_show_picture_for_others_faces_and_delete_for_one_that_may_go() {
        assertEquals(listOf(FaceAct.SHOW, FaceAct.PICTURE), faceActs(swirl, xrnfits))
        assertEquals(listOf(FaceAct.SHOW, FaceAct.DELETE), faceActs(edge, xrnfits))
        assertEquals(listOf(FaceAct.SHOW, FaceAct.PICTURE, FaceAct.DELETE), faceActs(added, xrnfits))
        // Showing, and xrnfit's: nothing to offer, as the one showing can't be deleted.
        assertEquals(emptyList<FaceAct>(), faceActs(horizon, xrnfits))
    }

    @Test fun xrnfits_faces_show_their_files_picture_over_one_kept_and_others_the_kept_one() {
        val bundled = mapOf(edge.id to "edge file", horizon.id to "horizon file", "167219110" to "not on the watch")
        val kept = mapOf(edge.id to "old photo", added.id to "neon photo", "3000001" to "gone")
        val ids = listOf(swirl, edge, horizon, added).map { it.id }
        assertEquals(
            mapOf(edge.id to "edge file", horizon.id to "horizon file", added.id to "neon photo"),
            facePicturesFor(ids, bundled, kept),
        )
    }
}
