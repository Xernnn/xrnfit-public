package com.xern.xrnfit.sync

/**
 * What was last shown of today somewhere, so an answer that changes nothing redraws nothing:
 * [widgets] for the home-screen widgets (the day, its steps, the goal and the week), [watch] for
 * the watch's goal and its faces' count (the day, its steps and the goal).
 */
class Shown {
    private var last: List<Any?>? = null

    /** Whether [key] differs from the last one asked about; it is the last one from now on. */
    @Synchronized
    fun changed(vararg key: Any?): Boolean {
        val next = key.toList()
        if (next == last) return false
        last = next
        return true
    }

    companion object {
        val widgets = Shown()
        val watch = Shown()
    }
}
