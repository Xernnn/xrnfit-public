package com.xern.xrnfit.sync

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.xern.xrnfit.watch.ToWatch
import com.xern.xrnfit.watch.WatchBus
import com.xern.xrnfit.widget.StepsWidget
import java.time.LocalDate
import java.time.ZoneId

/**
 * Just after midnight: the widgets go back to 0 and the watch's goal back to the first colour's.
 * Inexact, so Android may bring it a little late; the next upload puts things right either way.
 */
class Midnight : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        StepsWidget.refresh(context)
        WatchBus.post(ToWatch.Goal(null))
        arm(context)
    }

    companion object {
        /** Sets the alarm for the coming midnight; setting it again moves it, never adds one. */
        fun arm(context: Context) {
            val at = LocalDate.now().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + 60_000
            val wake = PendingIntent.getBroadcast(context, 0, Intent(context, Midnight::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            runCatching { context.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, wake) }
                .onFailure { Log.w("xrnfit-midnight", "no alarm: ${it.javaClass.simpleName}") }
        }
    }
}
