/*
 * Putting a face on the watch, after Gadgetbridge's XiaomiWatchfaceService (AGPL-3.0, commit
 * 3c30da0), with one change from Gadgetbridge PR 7456: one part in flight at a time.
 */
package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.link.WatchLink
import com.xern.xrnfit.watch.proto.Commands
import com.xern.xrnfit.watch.proto.Reports

/**
 * 4/4 with the face's id and size, which the watch answers 0 to go ahead; then a type-16 upload
 * ([Upload]), each part sent once the one before is acked ([WatchLink.sendDataPaced]). The face
 * isn't shown, and the watch never says it went in: the caller lists the faces afterwards.
 */
object FaceInstall {
    /** The watch said no: to the face ([at] "face": 2 when it has it already) or to the upload. */
    class Refused(val at: String, val code: Int?) : Exception("the watch refused the $at ($code)")

    suspend fun run(l: WatchLink, face: FaceFile, bytes: ByteArray, progress: (sent: Int, total: Int) -> Unit) {
        val status = Reports.faceInstallStatus(l.request(Commands.faceInstall(face.id, bytes.size)))
        if (status != 0) throw Refused("face", status)
        val (error, resumeAt, chunk) = Reports.uploadAck(l.request(Commands.uploadRequest(Upload.TYPE_WATCHFACE, Upload.md5(bytes), bytes.size)))
        if (error != 0) throw Refused("upload", error)
        val parts = Upload.parts(Upload.TYPE_WATCHFACE, bytes, resumeAt, chunk ?: Upload.DEFAULT_CHUNK)
        progress(0, parts.size)
        parts.forEachIndexed { i, part ->
            l.sendDataPaced(part)
            progress(i + 1, parts.size)
        }
    }
}
