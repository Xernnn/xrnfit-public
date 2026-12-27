package com.xern.xrnfit.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The watch as a companion device beside the scale: which one came near, and what Forget scale ends. */
class WatchAssociationTest {
    private val watch = "00:00:5E:00:53:0A"
    private val scale = "00:00:5E:00:53:01"

    // One service hears both. It used to start the scale's service for any device that came near.
    @Test fun a_device_coming_near_is_told_apart_by_address() {
        assertEquals(Near.WATCH, nearDevice(watch, watch, scale))
        assertEquals(Near.SCALE, nearDevice(scale, watch, scale))
        // Android may write the address in lower case; xrnfit keeps it in upper.
        assertEquals(Near.WATCH, nearDevice(watch.lowercase(), watch, scale))
        assertNull(nearDevice("00:00:5E:00:53:FF", watch, scale))
        assertNull(nearDevice(scale, watch, null))
        assertNull(nearDevice(null, watch, scale))
    }

    // Forget scale ended every association xrnfit had, which would take the watch's with it.
    @Test fun forget_scale_leaves_the_watchs_association() {
        val associations = listOf(scale, watch.lowercase(), null)
        assertEquals(listOf(scale, null), notTheWatch(associations, { it }, watch))
        assertEquals(associations, notTheWatch(associations, { it }, null))
    }

    // The scale counted as paired with any association, so the watch's alone would make it so.
    @Test fun the_scale_is_paired_only_by_its_own_association() {
        assertFalse(isAssociated(listOf(watch), scale))
        assertTrue(isAssociated(listOf(watch, scale.lowercase()), scale))
        assertFalse(isAssociated(listOf(watch), null))
    }

    @Test fun the_devices_tab_offers_it_for_a_set_up_watch_until_its_made() {
        assertTrue(offerAssociation(ready = true, associated = false))
        assertFalse(offerAssociation(ready = true, associated = true))
        assertFalse(offerAssociation(ready = false, associated = false))
    }
}
