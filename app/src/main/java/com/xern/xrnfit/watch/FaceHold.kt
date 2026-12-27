package com.xern.xrnfit.watch

/**
 * What waits while a face's parts go to the watch. The watch writes each part to its storage before
 * it acks it, and a part goes only once nothing else is in flight; but a notification, a call, a
 * medal or the music sent meanwhile went out beside the part in flight, the one thing the paced
 * upload is there to stop (Gadgetbridge PR 7456). The service's own reads (the battery, the music,
 * an icon) skip a turn while [on]; the rest wait under its locks. Held items go once the upload ends,
 * in the order they came: a notification updated meanwhile goes once, as its latest, and one taken
 * back meanwhile doesn't go at all (the taking back still does, for an earlier one the watch shows).
 */
internal class FaceHold {
    private val held = ArrayList<ToWatch>()

    @Volatile var on = false
        private set

    @Synchronized
    fun start() {
        on = true
    }

    /** True when [item] is kept for after the upload rather than sent now. */
    @Synchronized
    fun hold(item: ToWatch): Boolean {
        if (!on) return false
        when (item) {
            is ToWatch.Notify -> {
                held.removeAll { it is ToWatch.Notify && it.n.id == item.n.id }
                held += item
            }
            is ToWatch.Dismiss -> {
                held.removeAll { it is ToWatch.Notify && it.n.id == item.id }
                held += item
            }
            is ToWatch.Medal, is ToWatch.PhoneFound -> held += item
            else -> return false
        }
        return true
    }

    /** The upload ended: what was held, to send now. */
    @Synchronized
    fun end(): List<ToWatch> {
        on = false
        return held.toList().also { held.clear() }
    }
}
