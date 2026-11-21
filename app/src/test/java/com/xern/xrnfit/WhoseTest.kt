package com.xern.xrnfit

import com.xern.xrnfit.scale.Weighed
import com.xern.xrnfit.scale.Whose
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Anyone can step on the scale: a weighing far from the owner's last one is asked about, not saved. */
class WhoseTest {
    private val t0 = 1_763_400_000_000L
    private val hour = 60 * 60_000L

    private fun w(kg: Double, at: Long = t0) = Weighed("scale-$at", at, kg, 512, 486)

    @Test fun the_first_weighing_is_saved_when_there_is_no_last_weight() {
        val first = w(81.3)
        val v = Whose.weighed(first, lastKg = null, held = null, now = t0)
        assertEquals(first, v.save)
        assertNull(v.held)
    }

    @Test fun a_weighing_under_3_kg_from_the_last_is_saved() {
        for (kg in listOf(72.4, 75.39, 69.41)) {
            val v = Whose.weighed(w(kg), lastKg = 72.4, held = null, now = t0)
            assertEquals(kg, v.save?.kg)
            assertNull(v.held)
        }
    }

    @Test fun on_the_weigh_in_sheet_even_a_close_weighing_waits_for_save_or_discard() {
        val now = w(72.6)
        val v = Whose.weighed(now, lastKg = 72.4, held = null, now = t0, asked = true)
        assertNull(v.save)
        assertEquals(now, v.held)
        // Save on the sheet then keeps it as it was weighed.
        assertEquals(now, Whose.answered(now.id, save = true, held = v.held, now = t0 + 5_000).save)
    }

    @Test fun a_weighing_5_kg_off_is_held_not_saved() {
        val guest = w(77.4)
        val v = Whose.weighed(guest, lastKg = 72.4, held = null, now = t0)
        assertNull(v.save)
        assertEquals(guest, v.held)
    }

    @Test fun exactly_3_kg_off_as_the_scale_shows_it_is_held_either_way() {
        // 64.1 - 61.1 is 2.999999999999993 in doubles; the scale shows 3.00.
        assertNull(Whose.weighed(w(64.1), lastKg = 61.1, held = null, now = t0).save)
        assertNull(Whose.weighed(w(61.1), lastKg = 64.1, held = null, now = t0).save)
        assertEquals(64.09, Whose.weighed(w(64.09), lastKg = 61.1, held = null, now = t0).save?.kg)
    }

    @Test fun save_saves_the_held_weighing_with_its_own_time_and_impedance() {
        val guest = w(80.15, at = t0)
        val held = Whose.weighed(guest, lastKg = 72.4, held = null, now = t0).held
        val v = Whose.answered(guest.id, save = true, held = held, now = t0 + 2 * hour)
        assertEquals(Weighed("scale-$t0", t0, 80.15, 512, 486), v.save)
        assertNull(v.held)
    }

    @Test fun not_me_saves_nothing_and_lets_it_go() {
        val guest = w(80.15)
        val first = Whose.weighed(guest, lastKg = 72.4, held = null, now = t0)
        assertNull(first.save)
        val v = Whose.answered(guest.id, save = false, held = first.held, now = t0 + hour)
        assertNull(v.save)
        assertNull(v.held)
    }

    @Test fun a_newer_held_weighing_replaces_the_older_one() {
        val older = w(80.15, at = t0)
        val newer = w(58.2, at = t0 + hour)
        val held = Whose.weighed(older, lastKg = 72.4, held = null, now = t0).held
        val v = Whose.weighed(newer, lastKg = 72.4, held = held, now = t0 + hour)
        assertNull(v.save)
        assertEquals(newer, v.held)
        // Answering the older one's notification, had it been left, touches neither.
        val stale = Whose.answered(older.id, save = true, held = v.held, now = t0 + hour)
        assertNull(stale.save)
        assertEquals(newer, stale.held)
    }

    @Test fun the_owners_weighing_leaves_a_held_one_waiting() {
        val guest = w(80.15, at = t0)
        val held = Whose.weighed(guest, lastKg = 72.4, held = null, now = t0).held
        val owner = w(72.6, at = t0 + hour)
        val v = Whose.weighed(owner, lastKg = 72.4, held = held, now = t0 + hour)
        assertEquals(owner, v.save)
        assertEquals(guest, v.held)
    }

    @Test fun a_held_weighing_never_answered_is_dropped_after_24_hours() {
        val guest = w(80.15, at = t0)
        val held = Whose.weighed(guest, lastKg = 72.4, held = null, now = t0).held
        assertEquals(guest, Whose.live(held, t0 + 24 * hour - 1))
        assertNull(Whose.live(held, t0 + 24 * hour))
        val late = Whose.answered(guest.id, save = true, held = held, now = t0 + 24 * hour)
        assertNull(late.save)
        assertNull(late.held)
        val next = Whose.weighed(w(72.5, at = t0 + 25 * hour), lastKg = 72.4, held = held, now = t0 + 25 * hour)
        assertEquals(72.5, next.save?.kg)
        assertNull(next.held)
    }
}
