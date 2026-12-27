package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.activity.FileId
import com.xern.xrnfit.watch.proto.WatchFace

/**
 * Putting the owner's face back after the watch restarted. A restart drops the face that was
 * showing for a built-in one (seen on 17 Dec: each time it came back on Swirl), and nothing on the
 * watch says it restarted. What does: the watch lists a day's activity file only once the file is
 * closed, which is at midnight, or when it restarts. So today's file in the first round after a
 * connection means a restart, not the owner picking a face on the watch while it was out of reach
 * (that one is left as it is).
 *
 * The face put back may be what restarted the watch, so a face is put back at most once in
 * [AGAIN_AFTER_MS], unless the owner shows it again from the Watch page: if the watch restarts
 * again on it, it stays on the built-in one.
 */
internal object FaceRestore {
    /** How long after a face was put back it isn't put back again. */
    const val AGAIN_AFTER_MS = 6 * 60 * 60_000L

    private const val DAY_S = 86_400L

    /**
     * Whether the watch restarted: it lists the activity file of the day it is now ([now], ms), in
     * the file's own zone. That file's time is when it began (midnight, or an earlier restart), so it
     * says nothing about when this restart was.
     */
    fun restarted(files: List<FileId>, now: Long): Boolean =
        files.any { f -> f.type == 0 && f.subtype == 0 && f.detail == 0 && day(f.timestamp, f.tzQuarters) == day(now / 1000, f.tzQuarters) }

    private fun day(seconds: Long, quarters: Int): Long = Math.floorDiv(seconds + quarters * 900L, DAY_S)

    /**
     * The face to show again: [before] (the added face showing when the link went), when the watch
     * [restarted], lists it still, and shows a built-in face instead; unless it was put back less
     * than [AGAIN_AFTER_MS] ago ([putBack], by id, ms). Null otherwise.
     */
    fun toPutBack(before: String?, faces: List<WatchFace>, restarted: Boolean, putBack: Map<String, Long>, now: Long): String? {
        if (before == null || !restarted) return null
        val face = faces.firstOrNull { it.id == before } ?: return null
        if (face.active || !face.canDelete) return null
        val showing = faces.firstOrNull { it.active } ?: return null
        if (showing.canDelete) return null
        val last = putBack[before]
        if (last != null && now - last < AGAIN_AFTER_MS) return null
        return before
    }
}
