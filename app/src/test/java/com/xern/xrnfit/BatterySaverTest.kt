package com.xern.xrnfit

import android.provider.Settings
import com.xern.xrnfit.data.BatterySaver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The Devices tab's battery row: shown while Android saves battery on xrnfit, and where its tap goes. */
class BatterySaverTest {
    @Test fun the_row_shows_only_while_xrnfit_is_held_back() {
        assertEquals(true, BatterySaver.restricts(ignoring = false))
        assertEquals(false, BatterySaver.restricts(ignoring = true))
        assertNull(BatterySaver.restricts(ignoring = null))
    }

    @Test fun the_tap_opens_hyperos_battery_saver_for_xrnfit_first_then_androids_pages() {
        val pages = BatterySaver.pages("com.example.fit", "Fit")
        val hyperOs = pages[0]
        assertEquals("com.miui.powerkeeper" to "com.miui.powerkeeper.ui.HiddenAppsConfigActivity", hyperOs.component)
        assertEquals(mapOf("package_name" to "com.example.fit", "package_label" to "Fit"), hyperOs.extras)
        assertEquals(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS, pages[1].action)
        assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pages[2].action)
        assertEquals("package:com.example.fit", pages[2].data)
        assertEquals(3, pages.size)
    }
}
