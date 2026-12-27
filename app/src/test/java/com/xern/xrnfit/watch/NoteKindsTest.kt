package com.xern.xrnfit.watch

import android.app.NotificationManager
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One kind of an app's notifications switched off for the watch, and the kinds the Watch page lists. */
class NoteKindsTest {
    private val shop = "org.example.shop"
    private val note = NoteFacts(
        packageName = shop, own = false, ongoing = false, groupSummary = false, localOnly = false,
        importance = NotificationManager.IMPORTANCE_HIGH, media = false, screenOn = false, whenMs = 2_000, lastWhenMs = null, hasText = true,
    )
    private val seen = NoteKinds().saw(shop, "orders", "Orders").saw(shop, "offers", "Offers")

    @Test fun a_new_kind_goes_to_the_watch_until_switched_off() {
        assertTrue(NoteKinds().on(shop, "offers"))
        assertTrue(seen.on(shop, "offers"))
        val muted = seen.set(shop, "offers", false)
        assertFalse(muted.on(shop, "offers"))
        // Only that kind, and only of that app.
        assertTrue(muted.on(shop, "orders"))
        assertTrue(muted.on("org.example.news", "offers"))
        assertTrue(muted.set(shop, "offers", true).on(shop, "offers"))
    }

    @Test fun an_app_switched_off_sends_none_of_its_kinds() {
        val off = AppSwitches().set(shop, false)
        assertTrue(kindMuted(note, off, seen, "offers"))
        assertTrue(kindMuted(note, off, seen, null))
        assertFalse(kindMuted(note, AppSwitches(), seen, "offers"))
        assertTrue(kindMuted(note, AppSwitches(), seen.set(shop, "offers", false), "offers"))
        assertFalse(kindMuted(note, AppSwitches(), seen.set(shop, "offers", false), "orders"))
        // Switched on again, its kinds are as they were left.
        assertTrue(kindMuted(note, off.set(shop, true), seen.set(shop, "offers", false), "offers"))
    }

    @Test fun a_kind_is_known_from_a_notification_kept_off_the_watch_too() {
        assertTrue(showsKind(note))
        assertTrue(showsKind(note.copy(muted = true)))
        assertTrue(showsKind(note.copy(screenOn = true)))
        // Not one that never goes there, whatever its switch says.
        assertFalse(showsKind(note.copy(ongoing = true)))
        assertFalse(showsKind(note.copy(importance = NotificationManager.IMPORTANCE_LOW)))
        assertFalse(showsKind(note.copy(own = true)))
    }

    @Test fun a_kind_goes_by_its_own_name_or_its_id_without_one() {
        assertEquals(SeenKind("orders", "Orders"), kindOf("orders", "Orders", null))
        assertEquals(SeenKind("orders", null), kindOf("orders", " ", ""))
        assertNull(kindOf(null, "Orders", null))
        assertEquals("orders", NoteKind("orders").label)
        assertEquals("Orders", NoteKind("orders", "Orders").label)
    }

    @Test fun conversations_are_one_kind_under_the_channel_they_belong_to() {
        val a = kindOf("messages:alex", "Alex", "messages")!!
        val b = kindOf("messages:group", "Climbing", "messages")!!
        assertEquals(SeenKind("messages", null), a)
        assertEquals(a, b)
        val kinds = NoteKinds().saw("org.example.chat", a.id, a.name).saw("org.example.chat", b.id, b.name)
        assertEquals(listOf(NoteKind("messages")), kinds.of("org.example.chat"))
        // Its name once known stays when a conversation comes again.
        val named = kinds.saw("org.example.chat", "messages", "Messages")
        assertEquals(listOf(NoteKind("messages", "Messages")), named.saw("org.example.chat", a.id, a.name).of("org.example.chat"))
    }

    @Test fun a_kind_renamed_by_its_app_keeps_its_switch() {
        val kinds = seen.set(shop, "offers", false).saw(shop, "offers", "Deals")
        assertEquals(listOf(NoteKind("orders", "Orders"), NoteKind("offers", "Deals", on = false)), kinds.of(shop))
    }

    @Test fun past_the_most_kept_the_first_seen_goes_but_never_one_switched_off() {
        var kinds = seen.set(shop, "orders", false)
        repeat(NoteKinds.MAX_KINDS) { kinds = kinds.saw(shop, "k$it", null) }
        assertEquals(NoteKinds.MAX_KINDS, kinds.of(shop).size)
        assertFalse(kinds.on(shop, "orders"))
        assertTrue(kinds.of(shop).none { it.id == "offers" })
        assertEquals("k${NoteKinds.MAX_KINDS - 1}", kinds.of(shop).last().id)

        repeat(NoteKinds.MAX_APPS) { kinds = kinds.saw("org.example.app$it", "news", null) }
        assertEquals(NoteKinds.MAX_APPS, kinds.byApp.size)
        assertFalse(kinds.on(shop, "orders"))
        assertEquals(setOf(shop), kinds.apart)
    }

    @Test fun the_app_switches_kept_before_kinds_mean_what_they_did() {
        val prefs = Kept(mapOf("mutedApps" to setOf(shop), "pickedApps" to setOf("org.example.chat"), "pickedOnly" to true, "seenApps" to "$shop;org.example.chat"))
        assertEquals(AppSwitches(muted = setOf(shop), picked = setOf("org.example.chat"), pickedOnly = true), prefs.appSwitches())
        assertEquals(NoteKinds(), prefs.noteKinds())
        prefs.changeKinds { it.saw(shop, "offers", "Offers").set(shop, "offers", false) }
        assertEquals(listOf(NoteKind("offers", "Offers", on = false)), prefs.noteKinds().of(shop))
        assertEquals(AppSwitches(muted = setOf(shop), picked = setOf("org.example.chat"), pickedOnly = true), prefs.appSwitches())
    }

    /** Preferences in memory. */
    private class Kept(start: Map<String, Any?>) : SharedPreferences {
        private val values = start.toMutableMap()

        override fun getAll(): Map<String, *> = values
        override fun getString(key: String, def: String?) = values[key] as String? ?: def
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, def: Set<String>?) = values[key] as Set<String>? ?: def
        override fun getInt(key: String, def: Int) = values[key] as Int? ?: def
        override fun getLong(key: String, def: Long) = values[key] as Long? ?: def
        override fun getFloat(key: String, def: Float) = values[key] as Float? ?: def
        override fun getBoolean(key: String, def: Boolean) = values[key] as Boolean? ?: def
        override fun contains(key: String) = key in values
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) = Unit

        override fun edit() = object : SharedPreferences.Editor {
            override fun putString(key: String, value: String?) = also { values[key] = value }
            override fun putStringSet(key: String, value: Set<String>?) = also { values[key] = value }
            override fun putInt(key: String, value: Int) = also { values[key] = value }
            override fun putLong(key: String, value: Long) = also { values[key] = value }
            override fun putFloat(key: String, value: Float) = also { values[key] = value }
            override fun putBoolean(key: String, value: Boolean) = also { values[key] = value }
            override fun remove(key: String) = also { values.remove(key) }
            override fun clear() = also { values.clear() }
            override fun commit() = true
            override fun apply() = Unit
        }
    }
}
