package com.xern.xrnfit

import android.app.AppOpsManager
import com.xern.xrnfit.data.OemAutostart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** HyperOS's Autostart switch, read as xrnrule reads it: off is what the Devices tab warns about. */
class OemAutostartTest {
    @Test fun the_switch_reads_as_on_off_or_unknown() {
        assertEquals(true, OemAutostart.opAllows(AppOpsManager.MODE_ALLOWED))
        assertEquals(false, OemAutostart.opAllows(AppOpsManager.MODE_IGNORED))
        assertEquals(false, OemAutostart.opAllows(AppOpsManager.MODE_ERRORED))
        assertNull(OemAutostart.opAllows(AppOpsManager.MODE_DEFAULT))
        assertNull(OemAutostart.opAllows(null))
    }
}
