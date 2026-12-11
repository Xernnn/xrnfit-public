package com.xern.xrnfit.ui

import com.xern.xrnfit.watch.AppSwitches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** The Watch page's list of apps that notify the watch, each with its switch. */
class NoteAppsTest {
    private fun label(pkg: String) = pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }

    @Test fun the_apps_seen_lately_come_newest_first_with_todays_count() {
        val apps = noteApps(listOf("org.example.mail", "org.example.chat"), AppSwitches(), mapOf("org.example.chat" to 3)) { label(it) }
        assertEquals(listOf("Chat", "Mail"), apps.map { it.label })
        assertEquals(listOf(3, null), apps.map { it.today })
        assertEquals(listOf(true, true), apps.map { it.on })
    }

    // A muted app never reaches the watch again, so twelve other apps notifying pushed it out of the
    // apps seen lately (WatchPrefs keeps 12), and with it its switch: it stayed off for good.
    @Test fun an_app_switched_off_stays_listed_after_twelve_others_have_notified() {
        val others = (1..12).map { "org.example.app$it" }
        val apps = noteApps(others, AppSwitches(muted = setOf("org.example.bank")), emptyMap()) { label(it) }
        val bank = apps.single { it.pkg == "org.example.bank" }
        assertFalse(bank.on)
        assertEquals("Bank", bank.label)
        assertEquals(13, apps.size)
        assertEquals("org.example.bank", apps.last().pkg)
    }

    @Test fun a_muted_app_still_among_those_seen_is_listed_once_and_off() {
        val apps = noteApps(listOf("org.example.chat", "org.example.news"), setOf("org.example.news", "org.example.bank", "org.example.ads")) { label(it) }
        assertEquals(listOf("org.example.news", "org.example.chat", "org.example.ads", "org.example.bank"), apps.map { it.pkg })
        assertEquals(listOf(false, true, false, false), apps.map { it.on })
    }

    // With only picked apps going, a new app is off; a picked one that hasn't notified lately stays
    // listed, so it can be switched off; one switched off is just like a new app, so it isn't.
    @Test fun with_only_picked_apps_the_picked_ones_stay_listed() {
        val switches = AppSwitches(muted = setOf("org.example.ads"), picked = setOf("org.example.chat", "org.example.bank"), pickedOnly = true)
        val apps = noteApps(listOf("org.example.chat", "org.example.shop"), switches, emptyMap()) { label(it) }
        assertEquals(listOf("org.example.shop", "org.example.chat", "org.example.bank"), apps.map { it.pkg })
        assertEquals(listOf(false, true, true), apps.map { it.on })
    }

    private fun noteApps(seen: List<String>, muted: Set<String>, label: (String) -> String) = noteApps(seen, AppSwitches(muted = muted), emptyMap(), label)
}
