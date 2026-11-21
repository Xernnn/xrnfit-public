package com.xern.xrnfit.scale

import kotlin.math.abs
import kotlin.math.roundToLong

/** What to save now, and the one weighing left waiting for "Save" or "Not me". */
data class Verdict(val save: Weighed?, val held: Weighed?)

/**
 * Whose weighing it is. Anyone can step on the scale, even with xrnfit closed, and nothing in a
 * reading says who did, so one [ASK_KG] or more from the owner's last saved weight is held and
 * asked about instead of saved as theirs. One is held at a time: a newer one takes its place.
 */
object Whose {
    const val ASK_KG = 3.0
    const val HELD_MS = 24 * 60 * 60_000L

    /**
     * A new weighing: saved, unless there's a last weight and it's [ASK_KG] or more from it, or the
     * owner is watching it on the weigh-in sheet ([asked]) and will say Save or Discard there.
     */
    fun weighed(w: Weighed, lastKg: Double?, held: Weighed?, now: Long, asked: Boolean = false): Verdict =
        if (!asked && (lastKg == null || hundredths(abs(w.kg - lastKg)) < hundredths(ASK_KG))) Verdict(w, live(held, now)) else Verdict(null, w)

    /** "Save" or "Not me" on held weighing [id]. One replaced since, or expired, saves nothing. */
    fun answered(id: String, save: Boolean, held: Weighed?, now: Long): Verdict {
        val current = live(held, now)
        return if (current == null || current.id != id) Verdict(null, current) else Verdict(current.takeIf { save }, null)
    }

    /** The held weighing, until it's [HELD_MS] old. */
    fun live(held: Weighed?, now: Long): Weighed? = held?.takeIf { now - it.at < HELD_MS }

    // The scale shows hundredths: 64.10 after 61.10 is 3 kg, though the doubles differ by 2.99999...
    private fun hundredths(kg: Double): Long = (kg * 100).roundToLong()
}
