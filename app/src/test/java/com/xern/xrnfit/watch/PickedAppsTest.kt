package com.xern.xrnfit.watch

import android.app.NotificationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Only apps I pick": off, every app notifies the watch until switched off; on, only the ones switched on. */
class PickedAppsTest {
    private fun note(pkg: String) = NoteFacts(
        packageName = pkg, own = false, ongoing = false, groupSummary = false, localOnly = false,
        importance = NotificationManager.IMPORTANCE_HIGH, media = false, screenOn = false, whenMs = 2_000, lastWhenMs = null, hasText = true,
    )

    private fun goes(pkg: String, switches: AppSwitches) = worthSending(note(pkg).copy(muted = !switches.on(pkg)))

    @Test fun off_by_default_a_new_app_notifies_the_watch_until_switched_off() {
        val switches = AppSwitches()
        assertFalse(switches.pickedOnly)
        assertTrue(goes("org.example.new", switches))
        assertFalse(goes("org.example.new", switches.set("org.example.new", false)))
    }

    @Test fun with_only_apps_i_pick_a_new_app_stays_off_until_switched_on() {
        val switches = AppSwitches(pickedOnly = true)
        assertFalse(goes("org.example.new", switches))
        assertTrue(goes("org.example.new", switches.set("org.example.new", true)))
        assertFalse(goes("org.example.new", switches.set("org.example.new", true).set("org.example.new", false)))
    }

    @Test fun switching_it_either_way_keeps_every_listed_app_as_it_showed() {
        val listed = listOf("org.example.chat", "org.example.news")
        val picking = AppSwitches(muted = setOf("org.example.news")).pickedOnly(true, listed)
        assertEquals(listOf(true, false, false), listOf("org.example.chat", "org.example.news", "org.example.new").map { picking.on(it) })
        // A new app seen while only picked apps went stays off when every app goes again.
        val back = picking.pickedOnly(false, listed + "org.example.shop")
        assertEquals(listOf(true, false, false, true), listOf("org.example.chat", "org.example.news", "org.example.shop", "org.example.other").map { back.on(it) })
    }

    @Test fun a_new_app_kept_off_by_it_is_listed_so_it_can_be_switched_on() {
        val switches = AppSwitches(pickedOnly = true)
        assertTrue(waitsForPick(note("org.example.new"), switches))
        // Even with the phone in hand: the app would notify the watch once picked.
        assertTrue(waitsForPick(note("org.example.new").copy(screenOn = true), switches))
        // Not what never goes to the watch anyway, nor a picked app, nor anything with the switch off.
        assertFalse(waitsForPick(note("org.example.new").copy(ongoing = true), switches))
        assertFalse(waitsForPick(note("org.example.new"), switches.set("org.example.new", true)))
        assertFalse(waitsForPick(note("org.example.new"), AppSwitches()))
    }
}
