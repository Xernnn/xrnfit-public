package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.activity.FileId
import com.xern.xrnfit.watch.proto.WatchFace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Putting the owner's face back after the watch restarted, and not into a restart loop. */
class FaceRestoreTest {
    /** +11 h, in the quarter hours a file id carries. */
    private val zone = 44

    /** Midnight at the start of a made-up local day, in seconds. */
    private val midnight = 20_000L * 86_400 - zone * 900L

    private fun dayFile(startS: Long, detail: Int = 0) = FileId(startS, zone, 3, type = 0, subtype = 0, detail = detail)
    private fun sleepFile(startS: Long) = FileId(startS, zone, 2, type = 0, subtype = 8, detail = 0)
    private fun at(hour: Int, minute: Int = 0) = (midnight + hour * 3600L + minute * 60L) * 1000

    private val swirl = WatchFace("120", "Swirl", active = true, canDelete = false)
    private val dynamic = WatchFace("121", "Dynamic data", active = false, canDelete = false)
    private fun ours(id: String, active: Boolean = false) = WatchFace(id, "Face $id", active, canDelete = true)

    @Test
    fun todaysDayFileMeansARestart() {
        // Began at midnight, closed by a restart at 20:03.
        assertTrue(FaceRestore.restarted(listOf(dayFile(midnight)), at(20, 3)))
        // Began at an earlier restart today (19:38), closed by this one.
        assertTrue(FaceRestore.restarted(listOf(dayFile(midnight + 19 * 3600 + 38 * 60), dayFile(midnight + 19 * 3600 + 38 * 60, detail = 1)), at(20, 3)))
    }

    @Test
    fun yesterdaysDayFileIsMidnightNotARestart() {
        val yesterday = midnight - 86_400
        assertFalse(FaceRestore.restarted(listOf(dayFile(yesterday)), at(0, 2)))
        // Began at a restart yesterday afternoon, closed at midnight.
        assertFalse(FaceRestore.restarted(listOf(dayFile(yesterday + 15 * 3600)), at(7, 30)))
    }

    @Test
    fun otherFilesSayNothing() {
        assertFalse(FaceRestore.restarted(emptyList(), at(12)))
        assertFalse(FaceRestore.restarted(listOf(sleepFile(midnight + 3 * 3600)), at(7)))
        assertFalse(FaceRestore.restarted(listOf(dayFile(midnight, detail = 1)), at(12)))
    }

    @Test
    fun theDayIsTheFilesOwn() {
        // 23:30 local is the same day in the file's zone, though UTC has moved on by then.
        assertTrue(FaceRestore.restarted(listOf(dayFile(midnight)), at(23, 30)))
        assertFalse(FaceRestore.restarted(listOf(dayFile(midnight)), at(24, 1)))
    }

    @Test
    fun theFaceGoesBackAfterARestart() {
        val faces = listOf(swirl, dynamic, ours("7"), ours("8"))
        assertEquals("7", FaceRestore.toPutBack("7", faces, restarted = true, putBack = emptyMap(), now = at(12)))
    }

    @Test
    fun nothingGoesBackWithoutARestart() {
        // The owner picked Swirl on the watch while the phone was away.
        val faces = listOf(swirl, dynamic, ours("7"))
        assertNull(FaceRestore.toPutBack("7", faces, restarted = false, putBack = emptyMap(), now = at(12)))
    }

    @Test
    fun nothingGoesBackWhenNothingNeedsIt() {
        val nothingBefore = listOf(swirl, ours("7"))
        assertNull(FaceRestore.toPutBack(null, nothingBefore, true, emptyMap(), at(12)))
        // Gone from the watch.
        assertNull(FaceRestore.toPutBack("9", nothingBefore, true, emptyMap(), at(12)))
        // Showing already.
        val showing = listOf(swirl.copy(active = false), ours("7", active = true))
        assertNull(FaceRestore.toPutBack("7", showing, true, emptyMap(), at(12)))
        // Another added face showing: the watch didn't fall back to a built-in one.
        val other = listOf(swirl.copy(active = false), ours("7"), ours("8", active = true))
        assertNull(FaceRestore.toPutBack("7", other, true, emptyMap(), at(12)))
        // A built-in face can't have been "before": only added faces are remembered.
        assertNull(FaceRestore.toPutBack("121", listOf(swirl, dynamic), true, emptyMap(), at(12)))
    }

    @Test
    fun aFaceThatRestartsTheWatchAgainStaysOff() {
        val faces = listOf(swirl, ours("7"))
        val putBack = mapOf("7" to at(12))
        assertNull(FaceRestore.toPutBack("7", faces, true, putBack, at(12, 5)))
        assertNull(FaceRestore.toPutBack("7", faces, true, putBack, at(17, 59)))
        assertEquals("7", FaceRestore.toPutBack("7", faces, true, putBack, at(18, 1)))
        // Another face isn't held back by it.
        assertEquals("8", FaceRestore.toPutBack("8", faces + ours("8"), true, putBack, at(12, 5)))
    }
}
