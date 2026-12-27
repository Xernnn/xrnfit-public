package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.proto.Command
import com.xern.xrnfit.watch.proto.Commands
import com.xern.xrnfit.watch.proto.Reports
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun hex(s: String): ByteArray = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

private fun ByteArray.hex(): String = joinToString("") { "%02X".format(it) }

/**
 * The watch's own menu (Gadgetbridge's display items, 2/29 and 2/30). The byte strings were made by
 * protoc (`protoc --encode=xiaomi.Command`) from a copy of the fields of Gadgetbridge's xiaomi.proto
 * and wear_system.proto these messages use, with made-up entries.
 */
class WatchMenuTest {
    /** 2/29's answer: Today, Heart rate, Sleep (hidden), Alarm (in More), Settings, and "timer" with no name. */
    private val answer = Command(
        hex(
            "0802101D229101528E010A160A05746F6461791205546F64617918002000280130000A1B0A056865617274120A4865617274207261746518002000" +
                "280130000A160A05736C6565701205536C65657018012000280130000A160A05616C61726D1205416C61726D18002000280130010A1C0A087365" +
                "7474696E6773120853657474696E677318002001280130000A090A0574696D65722801",
        ),
    )

    private val listed = listOf(
        MenuItem("today", "Today"),
        MenuItem("heart", "Heart rate"),
        MenuItem("sleep", "Sleep", shown = false),
        MenuItem("alarm", "Alarm", more = true),
        MenuItem("settings", "Settings", settings = true),
        MenuItem("timer", "timer"),
    )

    @Test fun the_menu_is_asked_for_as_gadgetbridge_asks() {
        assertEquals("0802101D", Commands.menuGet().hex())
    }

    @Test fun the_watchs_answer_reads_as_its_menu_in_order() {
        assertEquals(2 to 29, answer.type to answer.subtype)
        assertEquals(listed, Reports.menu(answer.system))
        // An answer without a list says nothing of the menu.
        assertNull(Reports.menu(Command(hex("0802101D")).system))
    }

    @Test fun a_menu_goes_out_as_gadgetbridge_sets_it() {
        // The page's order, mixed: the main entries go first, then More's, then the hidden ones.
        val wanted = listOf(
            MenuItem("today", "Today", more = true),
            MenuItem("heart", "Heart rate"),
            MenuItem("alarm", "Alarm", shown = false, more = true),
            MenuItem("settings", "Settings"),
            MenuItem("sleep", "Sleep", more = true),
            MenuItem("timer", "Timer", shown = false),
        )
        assertNull(menuRefusal(listed, wanted))
        val out = menuForWatch(listed, wanted)
        assertEquals(listOf("heart", "settings", "today", "sleep", "alarm", "timer"), out.map { it.code })
        // The names and the Settings mark are the watch's own; a hidden entry is in no section.
        assertEquals(MenuItem("timer", "timer", shown = false), out.last())
        assertEquals(MenuItem("settings", "Settings", settings = true), out[1])
        assertEquals(
            "0802101E2284015281010A150A056865617274120A4865617274207261746528010A180A0873657474696E6773120853657474696E677320012801" +
                "0A120A05746F6461791205546F646179280130010A120A05736C6565701205536C656570280130010A120A05616C61726D1205416C61726D1801" +
                "28010A120A0574696D6572120574696D657218012801",
            Commands.menuSet(out).hex(),
        )
        // What goes is what comes back as the menu.
        assertEquals(out, Reports.menu(Command(Commands.menuSet(out)).system))
    }

    // Without its Settings entry the watch would have no way left to its own settings.
    @Test fun a_menu_without_its_settings_is_never_sent() {
        val hidden = listed.map { if (it.code == "settings") it.copy(shown = false) else it }
        assertEquals("Settings hidden", menuRefusal(listed, hidden))
        // However the page marks it: the watch's own mark counts.
        assertEquals("Settings hidden", menuRefusal(listed, hidden.map { it.copy(settings = false) }))
    }

    @Test fun only_the_watchs_own_entries_go_back_to_it() {
        assertEquals("not the watch's entries", menuRefusal(listed, listed.dropLast(1)))
        assertEquals("not the watch's entries", menuRefusal(listed, listed + MenuItem("radio", "Radio")))
        assertEquals("not the watch's entries", menuRefusal(listed, listed.dropLast(1) + MenuItem("radio", "Radio")))
        assertEquals("an entry twice", menuRefusal(listed, listed + listed.first()))
        assertEquals("the watch hasn't listed its menu", menuRefusal(null, listed))
        assertEquals("the watch hasn't listed its menu", menuRefusal(emptyList(), listed))
        assertNull(menuRefusal(listed, listed.reversed()))
    }

    @Test fun a_menu_read_back_shows_whether_the_watch_took_it() {
        val sent = menuForWatch(listed, listed)
        // The watch lists More's entries among the rest: the order within each part is what counts.
        assertTrue(menuTook(sent, listed))
        assertFalse(menuTook(sent, listed.map { if (it.code == "alarm") it.copy(more = false) else it }))
        assertFalse(menuTook(sent, listed.map { if (it.code == "sleep") it.copy(shown = true) else it }))
        assertFalse(menuTook(sent, listed.reversed()))
    }

    // This watch may never answer 2/29: each request then holds the link's others back for its wait.
    @Test fun a_watch_that_doesnt_list_its_menu_is_asked_once_a_connection() {
        val asks = MenuAsks()
        val first = Any()
        assertTrue(asks.mayAsk(first))
        asks.unanswered(first)
        assertFalse(asks.mayAsk(first))
        assertTrue(asks.silent)
        val next = Any()
        assertTrue(asks.mayAsk(next))
        asks.answered()
        assertTrue(asks.mayAsk(next))
        assertFalse(asks.silent)
    }

    @Test fun a_connection_reads_the_menu_once_until_the_watch_proves_silent() {
        fun reads(pageOpen: Boolean = false, menuKnown: Boolean, menuSilent: Boolean) =
            settingsReads(pageOpen, measuringPending = false, measuringKnown = true, alarmEdits = false, alarmsKnown = true, unfinishedFace = false, menuKnown = menuKnown, menuSilent = menuSilent).menu
        assertTrue(reads(menuKnown = false, menuSilent = false))
        assertFalse(reads(menuKnown = true, menuSilent = false))
        assertFalse(reads(menuKnown = false, menuSilent = true))
        assertTrue(reads(pageOpen = true, menuKnown = true, menuSilent = true))
    }
}
