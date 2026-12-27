package com.xern.xrnfit.ui

import com.xern.xrnfit.watch.MenuItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The watch's own menu as its page changes it: each change is the whole list the watch is sent. */
class WatchMenuTest {
    private val menu = listOf(
        MenuItem("workout", "Workout"),
        MenuItem("heart", "Heart rate"),
        MenuItem("weather", "Weather", shown = false),
        MenuItem("settings", "Settings", settings = true),
        MenuItem("timer", "Timer", more = true),
        MenuItem("torch", "Flashlight", more = true),
        MenuItem("music", "Music", shown = false, more = true),
    )

    private fun codes(items: List<MenuItem>) = items.map { it.code }
    private fun moreOf(items: List<MenuItem>) = items.filter { it.more }.map { it.code }

    @Test fun the_menu_comes_before_more_each_in_its_own_order() {
        val mixed = listOf(menu[4], menu[0], menu[5], menu[1])
        assertEquals(listOf("workout", "heart", "timer", "torch"), codes(menuInOrder(mixed)))
        assertEquals(listOf("workout", "heart", "weather", "settings", MORE_ROW, "timer", "torch", "music"), menuRows(menu))
    }

    @Test fun an_entry_is_shown_or_taken_out_but_settings_always_stays() {
        assertTrue(menuShow(menu, "weather", true).first { it.code == "weather" }.shown)
        assertEquals(false, menuShow(menu, "heart", false).first { it.code == "heart" }.shown)
        assertEquals(true, menuShow(menu, "settings", false).first { it.code == "settings" }.shown)
        // A watch that says its Settings is out of the menu is sent it back in.
        val hidden = menu.map { if (it.settings) it.copy(shown = false) else it }
        assertEquals(true, menuInOrder(hidden).first { it.settings }.shown)
        assertEquals(codes(menu), codes(menuShow(menu, "weather", true)))
    }

    @Test fun moving_up_or_down_stays_within_the_entry_s_group() {
        assertEquals(listOf("heart", "workout", "weather", "settings", "timer", "torch", "music"), codes(menuMove(menu, "heart", -1)))
        assertEquals(listOf("workout", "heart", "weather", "settings", "torch", "timer", "music"), codes(menuMove(menu, "timer", 1)))
        // At a group's end it goes no further: the top of More doesn't climb into the menu.
        assertEquals(codes(menu), codes(menuMove(menu, "timer", -1)))
        assertEquals(codes(menu), codes(menuMove(menu, "settings", 1)))
        assertEquals(codes(menu), codes(menuMove(menu, "music", 5)))
        assertEquals(listOf("torch", "timer", "music"), moreOf(menuMove(menu, "timer", 1)))
        assertEquals(codes(menu), codes(menuMove(menu, "nothing", 1)))
    }

    @Test fun into_more_goes_to_its_top_and_out_of_more_to_the_menu_s_foot() {
        val into = menuToMore(menu, "heart", true)
        assertEquals(listOf("workout", "weather", "settings", "heart", "timer", "torch", "music"), codes(into))
        assertEquals(listOf("heart", "timer", "torch", "music"), moreOf(into))
        val out = menuToMore(menu, "torch", false)
        assertEquals(listOf("workout", "heart", "weather", "settings", "torch", "timer", "music"), codes(out))
        assertEquals(listOf("timer", "music"), moreOf(out))
        // Settings may go into More; it stays shown there.
        assertEquals(listOf("settings", "timer", "torch", "music"), moreOf(menuToMore(menu, "settings", true)))
        assertEquals(menuInOrder(menu), menuToMore(menu, "timer", true))
    }

    @Test fun a_row_dropped_above_the_more_title_is_in_the_menu_and_under_it_in_more() {
        // The other rows of "heart": workout, weather, settings, More, timer, torch, music.
        assertEquals(listOf("heart", "workout", "weather", "settings", "timer", "torch", "music"), codes(menuDrop(menu, "heart", 0)))
        val under = menuDrop(menu, "heart", 4)
        assertEquals(listOf("workout", "weather", "settings", "heart", "timer", "torch", "music"), codes(under))
        assertTrue(under.first { it.code == "heart" }.more)
        val last = menuDrop(menu, "heart", 99)
        assertEquals("heart", last.last().code)
        assertTrue(last.last().more)
        // From More back over the title: the place just above it is the menu's foot.
        val back = menuDrop(menu, "music", 4)
        assertEquals(listOf("workout", "heart", "weather", "settings", "music", "timer", "torch"), codes(back))
        assertEquals(false, back.first { it.code == "music" }.more)
        // Dropped where it was taken from, nothing changes; just over the title, it leaves More.
        assertEquals(menuInOrder(menu), menuDrop(menu, "timer", 5))
        assertEquals(menuInOrder(menu), menuDrop(menu, "workout", 0))
        val over = menuDrop(menu, "timer", 4)
        assertEquals(codes(menu), codes(over))
        assertEquals(false, over.first { it.code == "timer" }.more)
    }

    @Test fun the_whole_menu_can_go_into_more_and_come_back() {
        var items = menu
        for (code in listOf("workout", "heart", "weather", "settings")) items = menuToMore(items, code, true)
        assertEquals(listOf(MORE_ROW), menuRows(items).take(1))
        assertTrue(items.all { it.more })
        items = menuDrop(items, "settings", 0)
        assertEquals(listOf("settings", MORE_ROW), menuRows(items).take(2))
    }

    @Test fun a_dragged_row_passes_another_once_its_edge_is_past_that_one_s_middle() {
        // Four rows, the first 58 high and the others 59 (a divider above each), the second held.
        val middles = listOf(29f, 87.5f, 146.5f, 205.5f)
        assertEquals(1, dropPlace(middles, 1, 58f, 117f))
        // Down: past the third row's middle with its bottom edge, not before.
        assertEquals(1, dropPlace(middles, 1, 58f + 29f, 117f + 29f))
        assertEquals(2, dropPlace(middles, 1, 58f + 30f, 117f + 30f))
        assertEquals(3, dropPlace(middles, 1, 58f + 89f, 117f + 89f))
        // Up: past the first row's middle with its top edge.
        assertEquals(1, dropPlace(middles, 1, 58f - 28f, 117f - 28f))
        assertEquals(0, dropPlace(middles, 1, 58f - 30f, 117f - 30f))
        assertEquals(0, dropPlace(middles, 1, -500f, -441f))
        assertEquals(3, dropPlace(middles, 1, 900f, 959f))
    }

    @Test fun the_rows_passed_make_room_for_the_dragged_one() {
        // Row 1 dragged down to place 3: rows 2 and 3 move up, the rest stay.
        assertEquals(listOf(0, 0, -1, -1, 0), (0..4).map { makeRoom(it, 1, 3) })
        // Row 3 dragged up to place 1: rows 1 and 2 move down.
        assertEquals(listOf(0, 1, 1, 0, 0), (0..4).map { makeRoom(it, 3, 1) })
        assertEquals(listOf(0, 0, 0, 0, 0), (0..4).map { makeRoom(it, 2, 2) })
    }

    @Test fun the_page_scrolls_only_near_its_ends_and_faster_nearer() {
        assertEquals(0f, edgeScroll(400f, 0f, 800f, 100f, 20f))
        assertEquals(-20f, edgeScroll(-10f, 0f, 800f, 100f, 20f))
        assertEquals(-10f, edgeScroll(50f, 0f, 800f, 100f, 20f))
        assertEquals(10f, edgeScroll(750f, 0f, 800f, 100f, 20f))
        assertEquals(20f, edgeScroll(900f, 0f, 800f, 100f, 20f))
    }
}
