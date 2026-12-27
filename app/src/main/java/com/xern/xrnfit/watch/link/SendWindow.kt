/*
 * Which DATA frames are on their way to the watch, after Gadgetbridge's XiaomiSppV2SendWindow and
 * XiaomiSppProtocolV2 (AGPL-3.0, commit 3c30da0), with one change: at most [window] frames are in
 * flight, the number the phone announces in its session config (Gadgetbridge doesn't hold to it).
 *
 * Sequence numbers are 8 bits and given when a frame is written, not when it's queued. The watch
 * acks cumulatively; a NACK names the frame it expects next, and everything from there is resent
 * (go-back-N). Nothing here keeps time: the link calls [timedOut] when its resend timer fires.
 */
package com.xern.xrnfit.watch.link

class SendWindow(private val window: Int = V2.WINDOW, private val maxTimeouts: Int = 3) {
    private var nextSeq = 0
    private val waiting = ArrayDeque<ByteArray>()
    private val inFlight = ArrayDeque<Pair<Int, ByteArray>>()
    private var timeouts = 0

    val hasInFlight: Boolean get() = inFlight.isNotEmpty()

    /** How many payloads were ever queued: the last one's place, counting from 1. */
    var queued = 0L
        private set

    /** How many of them the watch has acked. Frames go and are acked in order, so the one at place n is acked once this is n. */
    var delivered = 0L
        private set

    /** Queues a DATA payload; returns the frames to write now. */
    fun send(payload: ByteArray): List<ByteArray> {
        waiting.addLast(payload)
        queued++
        return fill()
    }

    /** The watch has every frame up to [seq]. Returns frames that now fit in the window. */
    fun acked(seq: Int): List<ByteArray> {
        if (release(seq)) timeouts = 0
        return fill()
    }

    /** The watch expects [seq] next: it has the ones before, and everything from [seq] is resent. */
    fun nacked(seq: Int): List<ByteArray> {
        if (release((seq - 1) and 0xFF)) timeouts = 0
        val resend = if (inFlight.firstOrNull()?.first == seq) inFlight.map { it.second } else emptyList()
        return resend + fill()
    }

    /** The resend timer fired with frames unacked: everything in flight again, or null to give up. */
    fun timedOut(): List<ByteArray>? {
        if (inFlight.isEmpty()) return emptyList()
        if (++timeouts >= maxTimeouts) return null
        return inFlight.map { it.second }
    }

    /** Releases every frame up to and including [seq], if [seq] is one in flight. */
    private fun release(seq: Int): Boolean {
        if (inFlight.none { it.first == seq }) return false
        while (inFlight.isNotEmpty()) {
            val (s, _) = inFlight.removeFirst()
            delivered++
            if (s == seq) break
        }
        return true
    }

    private fun fill(): List<ByteArray> {
        val out = ArrayList<ByteArray>()
        while (waiting.isNotEmpty() && inFlight.size < window) {
            val frame = V2.frame(V2.DATA, nextSeq, waiting.removeFirst())
            inFlight.addLast(nextSeq to frame)
            nextSeq = (nextSeq + 1) and 0xFF
            out += frame
        }
        return out
    }
}
