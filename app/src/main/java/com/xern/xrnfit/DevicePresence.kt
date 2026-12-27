package com.xern.xrnfit

import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.util.Log
import com.xern.xrnfit.scale.ScalePrefs
import com.xern.xrnfit.scale.ScaleService
import com.xern.xrnfit.watch.Near
import com.xern.xrnfit.watch.WatchPrefs
import com.xern.xrnfit.watch.WatchService
import com.xern.xrnfit.watch.nearDevice
import java.util.Locale

/**
 * Android calls this when a device xrnfit is the companion of comes near, even with xrnfit closed:
 * the scale lighting up (a weighing), or the watch's Bluetooth connecting (the link, started or tried
 * at once). One service for both, told apart by address, since Android gives these callbacks only
 * to an app's primary CompanionDeviceService. Android 16 added onDevicePresenceEvent, but 16 and 17
 * still send this one beside it whatever the app targets (CDM's DevicePresenceProcessor sends both),
 * and 14 and 15 send only this, so overriding just this one acts once a wake on every version.
 */
class DevicePresence : CompanionDeviceService() {
    @Deprecated("Android 16's onDevicePresenceEvent comes as well; this one alone reaches 14 and 15")
    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        val address = associationInfo.deviceMacAddress?.toString()?.uppercase(Locale.ROOT) ?: return
        when (nearDevice(address, WatchPrefs(this).address, ScalePrefs(this).address)) {
            Near.WATCH -> {
                Log.i("xrnfit-watch", "watch near")
                WatchService.near(this)
            }
            Near.SCALE -> {
                Log.i("xrnfit-scale", "scale appeared")
                ScaleService.start(this, address, woken = true)
            }
            null -> Log.i("xrnfit-scale", "a device no longer set up appeared")
        }
    }
}
