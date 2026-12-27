package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.proto.WatchFace
import java.io.IOException

/** How a face's way onto the watch ended ([putFace]). */
enum class FaceOutcome {
    /** On the watch and showing. */
    SHOWN,

    /** On the watch; not asked to show. */
    ADDED,

    /** The watch has it already; not asked to show or put on again. */
    ALREADY,

    /** No room: nothing was sent, or the watch said no with nothing taken off first. */
    FULL,

    /** The watch said no, or wouldn't let the old one go. */
    REFUSED,

    /** The link went on the way. */
    DROPPED,

    /** Sent whole, but the watch doesn't list it. */
    MISSING,
}

/** What the owner asked: [show] the face once it's on, [replace] the build on the watch, take [remove] off first to make room. */
data class FaceAsk(val show: Boolean, val replace: Boolean = false, val remove: String? = null)

/** How [putFace] ended, with the code the watch said no with. */
data class FacePutResult(val outcome: FaceOutcome, val code: Int? = null)

/** What [putFace] asks of the watch; the service's link, or a test's pretend watch. */
interface FaceWatch {
    /** The faces on the watch now (4/0), or null when its answer held no list. */
    suspend fun list(): List<WatchFace>?

    /** 4/1: show [id]. */
    suspend fun show(id: String)

    /** 4/2: delete [id]. */
    suspend fun delete(id: String)

    /** 4/4 and the upload ([FaceInstall]); throws [FaceInstall.Refused] when the watch says no. */
    suspend fun upload(face: FaceFile, bytes: ByteArray)

    /** The wait while the watch checks a face it has just taken. */
    suspend fun settle()
}

/**
 * The faces the watch holds that it can let go: the ones added to it, never its built-in ones
 * (Gadgetbridge's userWatchfaces).
 */
fun addedFaces(faces: List<WatchFace>): List<WatchFace> = faces.filter { it.canDelete }

/** The faces the owner may take off to make room: added ones, not the one showing. Never a built-in one. */
fun removableFaces(faces: List<WatchFace>): List<WatchFace> = faces.filter { it.deletable }

/**
 * How many added faces the watch holds besides its built-in ones: Xiaomi's figure for the Redmi
 * Watch 5 Active (three built in, three more), not yet seen on the watch. Gadgetbridge has no answer
 * for a full watch (4/4 is documented only as 0, go ahead, and 2, there already), so a full watch is
 * not left to say so: a fourth upload is never started.
 */
const val FACE_ROOM = 3

/** 4/4's answer for a face the watch has already. */
private const val ALREADY_THERE = 2

/**
 * Puts [face] on the watch as [ask] says, one step after another, and says how it ended:
 *
 * 1. The faces as the watch lists them now: the list kept from earlier may be one read just after a
 *    restart, which lacks the faces added.
 * 2. A face there already is shown (or left, for Add), unless it's to be put on again: then it's
 *    deleted first, with a built-in face shown meanwhile if it was the one showing, as the watch
 *    lets no face showing go.
 * 3. [FaceAsk.remove] is deleted, only one that may go ([removableFaces]): never a built-in face,
 *    never the one showing.
 * 4. With [room] added faces on the watch, [FaceOutcome.FULL], and nothing is sent.
 * 5. The upload. A watch that says no with nothing taken off first may be full ([FaceOutcome.FULL]
 *    when there's a face to take off); with a face taken off for it, it's [FaceOutcome.REFUSED],
 *    so the owner isn't led to take off one face after another. 2 (there already) counts as on.
 * 6. Listed again after [FaceWatch.settle] (twice, as the watch can be slow to list it), then shown.
 *
 * A link that goes on the way is [FaceOutcome.DROPPED]; the service deletes a face cut short
 * once it's listed ([unfinishedFace]).
 */
suspend fun putFace(w: FaceWatch, face: FaceFile, bytes: ByteArray, ask: FaceAsk, known: List<WatchFace>, room: Int = FACE_ROOM): FacePutResult {
    try {
        var faces = w.list() ?: known
        suspend fun relist() {
            faces = w.list() ?: faces
        }
        suspend fun showIt(): FacePutResult {
            if (faces.firstOrNull { it.id == face.id }?.active != true) {
                w.show(face.id)
                relist()
            }
            return FacePutResult(FaceOutcome.SHOWN)
        }

        val there = faces.firstOrNull { it.id == face.id }
        if (there != null) {
            if (!ask.replace) return if (ask.show) showIt() else FacePutResult(FaceOutcome.ALREADY)
            // A built-in face with this id can't go.
            if (!there.canDelete) return FacePutResult(FaceOutcome.REFUSED)
            if (there.active) {
                val meanwhile = faces.firstOrNull { !it.canDelete } ?: return FacePutResult(FaceOutcome.REFUSED)
                w.show(meanwhile.id)
                relist()
            }
            w.delete(face.id)
            relist()
            if (faces.any { it.id == face.id }) return FacePutResult(FaceOutcome.REFUSED)
        }
        var tookOff = false
        ask.remove?.takeIf { it != face.id }?.let { id ->
            val gone = faces.firstOrNull { it.id == id }
            if (gone != null) {
                if (!gone.deletable) return FacePutResult(FaceOutcome.REFUSED)
                w.delete(id)
                relist()
                tookOff = true
            }
        }
        if (addedFaces(faces).size >= room) return FacePutResult(FaceOutcome.FULL)
        try {
            w.upload(face, bytes)
        } catch (e: FaceInstall.Refused) {
            if (e.at == "face" && e.code == ALREADY_THERE) {
                relist()
                return if (ask.show) showIt() else FacePutResult(FaceOutcome.ALREADY)
            }
            val full = !tookOff && there == null && removableFaces(faces).isNotEmpty()
            return FacePutResult(if (full) FaceOutcome.FULL else FaceOutcome.REFUSED, e.code)
        }
        for (look in 1..2) {
            w.settle()
            relist()
            if (faces.any { it.id == face.id }) break
        }
        if (faces.none { it.id == face.id }) return FacePutResult(FaceOutcome.MISSING)
        return if (ask.show) showIt() else FacePutResult(FaceOutcome.ADDED)
    } catch (e: IOException) {
        return FacePutResult(FaceOutcome.DROPPED)
    }
}
