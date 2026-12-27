package com.xern.xrnfit.watch

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import java.time.ZoneId

/**
 * Where the owner's clock app, xrnclk, asks for alarms on the watch ([LentAlarms]): `set` with `times`, all it wants there, in
 * milliseconds. The answer says whether the watch is `near` (connected, on the wrist rather than its charger, and with battery
 * left) and at which of those times it was last seen to hold an alarm (`held`); what's new goes to it after that, so the app
 * asks again before it relies on one. Nothing else of the watch can be read or changed here.
 *
 * The app is signed with another key than xrnfit, so it's granted [PERMISSION] by that key's certificate (knownSigner,
 * res/values/clock.xml), and has to be that app as well.
 */
class LentAlarmsProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val context = context!!
        if (Binder.getCallingUid() != Process.myUid() && (context.checkCallingPermission(PERMISSION) != PackageManager.PERMISSION_GRANTED || callingPackage != CLOCK)) throw SecurityException("needs $PERMISSION")
        if (method != SET) return null
        return set(context, extras?.getLongArray("times")?.toList().orEmpty(), System.currentTimeMillis())
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, args: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?) = 0

    companion object {
        const val PERMISSION = "com.xern.xrnfit.permission.ALARMS"
        private const val CLOCK = "com.xern.xrntool"
        private const val SET = "set"

        private fun set(context: Context, times: List<Long>, now: Long): Bundle {
            val prefs = WatchPrefs(context)
            val lent = prefs.lend { it.copy(times = times.filter { t -> t > 0 }.distinct().sorted().take(LentAlarms.MOST)) }
            if (lent.waits(now, ZoneId.systemDefault())) WatchService.settingsChanged(context)
            return Bundle().apply {
                putBoolean("near", nearby(WatchState.flow.value))
                putLongArray("held", lent.held.filter { it in lent.times }.toLongArray())
            }
        }
    }
}

/** Whether an alarm on the watch would be felt, as far as the phone can tell. */
internal fun nearby(w: WatchNow): Boolean = w.status == WatchNow.Status.CONNECTED && !w.charging && (w.battery ?: 100) > 2
