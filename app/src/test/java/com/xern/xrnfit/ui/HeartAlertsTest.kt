package com.xern.xrnfit.ui

import com.xern.xrnfit.watch.alertText
import org.junit.Assert.assertEquals
import org.junit.Test

/** The Watch page's heart-rate alert rows: Mi Fitness's steps, and the watch's own value kept in the menu. */
class HeartAlertsTest {
    @Test fun the_menus_hold_off_and_mi_fitness_steps() {
        assertEquals(listOf(0, 100, 110, 120, 130, 140, 150), alertChoices(HIGH_ALERTS, 0))
        assertEquals(listOf(0, 40, 45, 50), alertChoices(LOW_ALERTS, 45))
    }

    @Test fun a_value_set_elsewhere_stays_in_the_menu_in_its_place() {
        // Gadgetbridge offers other steps; the watch keeps whatever was sent last.
        assertEquals(listOf(0, 100, 110, 115, 120, 130, 140, 150), alertChoices(HIGH_ALERTS, 115))
        assertEquals(listOf(0, 35, 40, 45, 50), alertChoices(LOW_ALERTS, 35))
        assertEquals(LOW_ALERTS, alertChoices(LOW_ALERTS, null))
    }

    @Test fun off_and_beats_read_as_short_labels() {
        assertEquals("Off", alertLabel(0))
        assertEquals("120 bpm", alertLabel(120))
        assertEquals("off", alertText(0))
        assertEquals("45 bpm", alertText(45))
    }
}
