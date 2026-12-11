package com.xern.xrnfit.data

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import android.os.PowerManager
import android.provider.Settings

/**
 * Android's battery optimisation for xrnfit, which HyperOS's battery saver sets for each app: its
 * "No restrictions" takes xrnfit off it. Held back, HyperOS stops the watch's service in the
 * background as surely as with Autostart off ([OemAutostart]).
 */
object BatterySaver {
    /** Whether Android saves battery on xrnfit, or null where the phone won't say. */
    fun restricts(context: Context): Boolean? = restricts(
        runCatching { context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) }.getOrNull(),
    )

    /** From [PowerManager.isIgnoringBatteryOptimizations]: not ignoring means held back. */
    fun restricts(ignoring: Boolean?): Boolean? = ignoring?.not()

    /** A settings page to try, as plain data so the order can be tested without Android. */
    data class Page(
        val component: Pair<String, String>? = null,
        val action: String? = null,
        val data: String? = null,
        val extras: Map<String, String> = emptyMap(),
    ) {
        fun intent(): Intent {
            val i = if (action != null) Intent(action) else Intent()
            component?.let { (pkg, cls) -> i.component = ComponentName(pkg, cls) }
            data?.let { i.data = it.toUri() }
            extras.forEach { (k, v) -> i.putExtra(k, v) }
            return i
        }
    }

    /**
     * HyperOS's battery saver page for the app (No restrictions, Battery saver, Restrict background
     * activity), then Android's list of apps it optimises, then the app's details page.
     */
    fun pages(packageName: String, label: String): List<Page> = listOf(
        Page(
            component = "com.miui.powerkeeper" to "com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
            extras = mapOf("package_name" to packageName, "package_label" to label),
        ),
        Page(action = Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        Page(action = Settings.ACTION_APPLICATION_DETAILS_SETTINGS, data = "package:$packageName"),
    )

    fun open(context: Context) {
        val label = runCatching { context.applicationInfo.loadLabel(context.packageManager).toString() }.getOrDefault("xrnfit")
        for (page in pages(context.packageName, label)) {
            try {
                context.startActivity(page.intent().addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: ActivityNotFoundException) {
                // The next page.
            } catch (_: SecurityException) {
                // Not exported on this build.
            }
        }
    }
}
