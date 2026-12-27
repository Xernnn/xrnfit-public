package com.xern.xrnfit.watch

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.xern.xrnfit.Landing
import com.xern.xrnfit.R
import com.xern.xrnfit.data.Charge
import com.xern.xrnfit.data.batteryDaysLeft
import com.xern.xrnfit.data.clock
import java.time.Instant
import java.time.ZoneId

/** When the watch's battery is worth a notification, from its log. */
internal object BatteryNotes {
    /** From 20:00 there is still time to charge it before bed. */
    const val EVENING_HOUR = 20

    /** What the night has to reach. */
    const val MORNING_HOUR = 8

    /** Without a rate to go by (soon after a charge, a fresh install), as little as this is low. */
    const val LOW = 10

    /** The battery at [level], and when it runs out at the rate it falls; null when that isn't known. */
    data class Low(val level: Int, val emptyAt: Long?)

    /** The evening's notice, when the last reading says the watch won't last to the morning; [toldOn] is the day one was last given. */
    fun low(log: List<Charge>, zone: ZoneId, toldOn: Long): Low? {
        val last = log.maxByOrNull { it.at } ?: return null
        val at = Instant.ofEpochMilli(last.at).atZone(zone)
        if (last.charging || at.hour < EVENING_HOUR || at.toLocalDate().toEpochDay() == toldOn) return null
        val emptyAt = batteryDaysLeft(log)?.let { last.at + (it * DAY_MS).toLong() }
        val morning = at.toLocalDate().plusDays(1).atTime(MORNING_HOUR, 0).atZone(zone).toInstant().toEpochMilli()
        return Low(last.level, emptyAt).takeIf { if (emptyAt != null) emptyAt < morning else last.level <= LOW }
    }

    /**
     * Full on the charger. A full watch may say it no longer charges, so a reading that did within
     * [ON_CHARGER_MS] counts too.
     */
    fun full(log: List<Charge>): Boolean {
        val last = log.maxByOrNull { it.at } ?: return false
        return last.level >= 100 && log.any { it.charging && last.at - it.at <= ON_CHARGER_MS }
    }

    /** Whether being full was told, after [level]: forgotten once it has been used, so the next charge tells again. */
    fun stillTold(told: Boolean, level: Int): Boolean = told && level >= 95

    private const val DAY_MS = 86_400_000.0
    private const val ON_CHARGER_MS = 30 * 60_000L

    private const val CHANNEL = "watch-battery"
    private const val TAG = "watch-battery"
    private const val LOW_ID = 1
    private const val FULL_ID = 2

    /** After each reading: the notices it calls for, and the ones it ends. */
    fun look(context: Context) {
        val log = BatteryLog(context).all().map { Charge(it.at, it.level, it.charging) }
        val last = log.maxByOrNull { it.at } ?: return
        val prefs = WatchPrefs(context)
        val zone = ZoneId.systemDefault()
        val manager = NotificationManagerCompat.from(context)
        if (last.charging) manager.cancel(TAG, LOW_ID)
        if (last.level < 100) manager.cancel(TAG, FULL_ID)
        low(log, zone, prefs.lowToldOn)?.let {
            prefs.lowToldOn = Instant.ofEpochMilli(last.at).atZone(zone).toLocalDate().toEpochDay()
            show(context, LOW_ID, "Watch ${it.level}%", it.emptyAt?.let { at -> "Until ${clock(at, zone)}" })
        }
        val told = stillTold(prefs.fullTold, last.level)
        val full = !told && full(log)
        if (full) show(context, FULL_ID, "Watch 100%", "Charged")
        if ((told || full) != prefs.fullTold) prefs.fullTold = told || full
    }

    private fun show(context: Context, id: Int, title: String, text: String?) {
        // Android drops a note without POST_NOTIFICATIONS; checked here so lint sees the check.
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val notes = NotificationManagerCompat.from(context)
        notes.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_DEFAULT).setName("Watch battery").build(),
        )
        val note = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(Landing.intent(context, "devices", code = 7))
            .setAutoCancel(true)
            .build()
        notes.notify(TAG, id, note)
    }
}
