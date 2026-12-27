package com.xern.xrnfit.sync

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Paint
import android.graphics.Typeface
import android.widget.RemoteViews
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.xern.xrnfit.Landing
import com.xern.xrnfit.R
import com.xern.xrnfit.data.Moment
import com.xern.xrnfit.data.Recap
import com.xern.xrnfit.data.StepTier
import com.xern.xrnfit.data.YearRecap
import com.xern.xrnfit.data.count
import com.xern.xrnfit.data.momentText
import com.xern.xrnfit.data.weekSpan
import com.xern.xrnfit.ui.medal
import com.xern.xrnfit.ui.paletteOf
import com.xern.xrnfit.ui.xrnTypeface
import com.xern.xrnfit.watch.ToWatch
import com.xern.xrnfit.watch.WatchBus
import com.xern.xrnfit.widget.drawBitmap
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private const val RECORDS = "records"
private const val RECAPS = "recaps"
private val WEEKDAY = DateTimeFormatter.ofPattern("EEE", Locale.ENGLISH)

/** Tiers from the top down, as a week's medals are listed. */
private val DOWN = StepTier.entries.reversed().filter { it != StepTier.UNDER }

/**
 * The phone's notifications for a day's colours and places and for the recaps, figures only:
 * "20,480" over "2×", "#4" or "Best", with the day's medal. A record goes to the watch as well,
 * with its medal as the app's icon ([ToWatch.Medal]).
 */
object Records {
    fun moment(context: Context, m: Moment) {
        val (title, text) = momentText(m)
        WatchBus.post(ToWatch.Medal(m.tier, title, text))
        val notes = notes(context) ?: return
        val note = NotificationCompat.Builder(context, RECORDS)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(text)
            .setLargeIcon(medalPicture(context, m.tier))
            .setContentIntent(Landing.intent(context, "health", code = 4))
            .setAutoCancel(true)
            .build()
        runCatching { notes.notify("moment", m.kind.ordinal * 10 + m.tier.ordinal, note) }
    }

    /** Sunday evening's: the week's name, its medals with their days, and its best day. */
    fun week(context: Context, monday: LocalDate, recap: Recap, goal: Int) {
        val title = weekSpan(monday)
        val best = recap.best?.let { "${it.first.format(WEEKDAY)} ${count(it.second)}" }.orEmpty()
        WatchBus.post(ToWatch.Medal(recap.tally.tier, title, best))
        val notes = notes(context) ?: return
        val strip = RemoteViews(context.packageName, R.layout.notification_recap).apply {
            setTextViewText(R.id.recap_title, title)
            setImageViewBitmap(R.id.recap_strip, medalStrip(context, recap, best))
            setContentDescription(R.id.recap_strip, best)
        }
        val note = NotificationCompat.Builder(context, RECAPS)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(best)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(strip)
            .setContentIntent(Landing.intent(context, "steps:week", code = 5))
            .setAutoCancel(true)
            .build()
        runCatching { notes.notify("recap", 1, note) }
    }

    /** New Year's Eve's: the year, its steps, and its average day's medal; it opens the year's page. */
    fun year(context: Context, recap: YearRecap, goal: Int) {
        val title = "${recap.year}"
        val text = count(recap.recap.total)
        WatchBus.post(ToWatch.Medal(recap.recap.tally.tier, title, text))
        val notes = notes(context) ?: return
        val note = NotificationCompat.Builder(context, RECAPS)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(title)
            .setContentText(text)
            .setLargeIcon(medalPicture(context, recap.recap.tally.tier))
            .setContentIntent(Landing.intent(context, "steps:recap:${recap.year}", code = 6))
            .setAutoCancel(true)
            .build()
        runCatching { notes.notify("recap", 2, note) }
    }

    /** The manager, with the channels made; null when Android would drop the notification anyway. */
    private fun notes(context: Context): NotificationManagerCompat? {
        // Checked here so lint sees the check: Android drops a notification without POST_NOTIFICATIONS.
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return null
        val notes = NotificationManagerCompat.from(context)
        if (!notes.areNotificationsEnabled()) return null
        notes.createNotificationChannel(NotificationChannelCompat.Builder(RECORDS, NotificationManagerCompat.IMPORTANCE_DEFAULT).setName("Records").build())
        notes.createNotificationChannel(NotificationChannelCompat.Builder(RECAPS, NotificationManagerCompat.IMPORTANCE_DEFAULT).setName("Recaps").build())
        return notes
    }

    private fun dark(context: Context) =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    /** A tier's medal, as the app draws it, for a notification's picture. */
    fun medalPicture(context: Context, tier: StepTier, sizeDp: Int = 64, dark: Boolean = dark(context)): android.graphics.Bitmap {
        val density = context.resources.displayMetrics.density
        val px = (sizeDp * density).roundToInt()
        return drawBitmap(px, px, density) { medal(paletteOf(dark), tier) }
    }

    /** A week's medals, highest first, each with its days, then its best day: "● 1  ● 2 · Fri 33,000". */
    private fun medalStrip(context: Context, recap: Recap, best: String): android.graphics.Bitmap {
        val density = context.resources.displayMetrics.density
        val p = paletteOf(dark(context))
        val h = 22 * density
        val coin = 16 * density
        val face = xrnTypeface(context, R.font.misans_medium, 380) ?: Typeface.DEFAULT
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = face
            textSize = 14 * density
            color = p.text.toArgb()
            fontFeatureSettings = "tnum"
        }
        val reached = DOWN.filter { recap.tally.of(it) > 0 }
        val gap = 5 * density
        val space = 12 * density
        val tail = if (best.isEmpty()) "" else if (reached.isEmpty()) best else "· $best"
        val width = reached.sumOf { (coin + gap + ink.measureText("${recap.tally.of(it)}") + space).toDouble() }.toFloat() + ink.measureText(tail) + 2
        return drawBitmap(width.roundToInt().coerceAtLeast(1), h.roundToInt(), density) {
            var x = 0f
            val base = size.height / 2 + ink.textSize * 0.35f
            reached.forEach { t ->
                inset(x, (size.height - coin) / 2, size.width - x - coin, (size.height - coin) / 2) { medal(p, t) }
                x += coin + gap
                val n = "${recap.tally.of(t)}"
                drawIntoCanvas { it.nativeCanvas.drawText(n, x, base, ink) }
                x += ink.measureText(n) + space
            }
            ink.color = p.muted.toArgb()
            drawIntoCanvas { it.nativeCanvas.drawText(tail, x, base, ink) }
        }
    }
}
