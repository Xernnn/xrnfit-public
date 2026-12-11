package com.xern.xrnfit.data

import android.app.AppOpsManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings

/**
 * HyperOS's Autostart switch, as xrnrule's OemAutostart reads it. Off, HyperOS refuses to start the
 * watch's service after a reboot or an update ("Reject service") and won't bind the notification
 * listener, with every permission granted; and every install turns it off again. Only Xiaomi's can
 * be read: it's an app op of its own (10008), which Android's public API has no name for.
 */
object OemAutostart {
    /** Whether Autostart is on, or null where the phone won't say. */
    fun enabled(context: Context): Boolean? {
        if ("xiaomi" !in Build.MANUFACTURER.lowercase()) return null
        return runCatching {
            val check = AppOpsManager::class.java.getMethod("checkOpNoThrow", Int::class.java, Int::class.java, String::class.java)
            opAllows(check.invoke(context.getSystemService(AppOpsManager::class.java), MIUI_AUTOSTART_OP, Process.myUid(), context.packageName) as? Int)
        }.getOrNull()
    }

    /** An app op's mode as on or off; null for one that leaves it to something else. */
    fun opAllows(mode: Int?): Boolean? = when (mode) {
        AppOpsManager.MODE_ALLOWED -> true
        AppOpsManager.MODE_IGNORED, AppOpsManager.MODE_ERRORED -> false
        else -> null
    }

    /** HyperOS's Autostart page, or the app's details page where that isn't there. */
    fun open(context: Context) {
        val pages = listOf(
            Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
            Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.MainActivity")),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")),
        )
        for (page in pages) {
            try {
                context.startActivity(page.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: ActivityNotFoundException) {
                // The next page.
            } catch (_: SecurityException) {
                // Not exported on this build.
            }
        }
    }

    private const val MIUI_AUTOSTART_OP = 10008
}
