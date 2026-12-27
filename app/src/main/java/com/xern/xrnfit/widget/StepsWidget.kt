package com.xern.xrnfit.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import android.widget.RemoteViews
import androidx.core.content.res.ResourcesCompat
import com.xern.xrnfit.Landing
import com.xern.xrnfit.R
import com.xern.xrnfit.data.Profile
import com.xern.xrnfit.data.count
import com.xern.xrnfit.data.weekOf
import com.xern.xrnfit.sync.TodayStore
import com.xern.xrnfit.ui.paletteOf
import com.xern.xrnfit.ui.xrnTypeface
import java.time.LocalDate
import kotlin.math.roundToInt

private const val TAG = "xrnfit-widget"

/**
 * The size, in dp, a widget's picture is drawn at: the upright one of the sizes the home screen
 * says the widget has ([sizes], width by height), which is the one tallest for its width; without
 * them the narrowest width by the tallest height ([minWidth], [maxHeight]); without those [fallback].
 * Drawn at the cell's own shape, the picture fills it instead of being shrunk to fit inside.
 */
fun pictureSize(sizes: List<Pair<Float, Float>>, minWidth: Int, maxHeight: Int, fallback: Pair<Float, Float>): Pair<Float, Float> {
    sizes.filter { it.first > 0f && it.second > 0f }.maxByOrNull { it.second / it.first }?.let { return it }
    if (minWidth > 0 && maxHeight > 0) return minWidth.toFloat() to maxHeight.toFloat()
    return fallback
}

/**
 * Today's steps on the home screen, four ways ([Look]): the day's ring, the count with the week's
 * bars, and two wide ones adding the week. All draw from what xrnfit last heard from the hub
 * ([TodayStore]), never fewer than the watch's own count from its files
 * ([com.xern.xrnfit.sync.todaySteps]), so they move when an upload, the app or a reading of the
 * watch brings a new count, and go back to 0 at midnight ([com.xern.xrnfit.sync.Midnight]).
 *
 * Each is one picture on the layout's card, drawn as the app draws its rings, in a dark and a light
 * copy: the home screen shows the one for its own mode (the layout in `layout-night` shows the other).
 */
open class StepsWidget : AppWidgetProvider() {
    protected open val look = Look.RING

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { draw(context, manager, it, look) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        draw(context, manager, id, look)
    }

    companion object {
        private val kinds = listOf(
            StepsWidget::class.java to Look.RING,
            StepsCountWidget::class.java to Look.COUNT,
            StepsWeekWidget::class.java to Look.RING_WEEK,
            StepsCountWeekWidget::class.java to Look.COUNT_WEEK,
        )

        /** Draws every widget again, from [TodayStore]. */
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            for ((kind, look) in kinds) {
                runCatching { manager.getAppWidgetIds(ComponentName(context, kind)) }.getOrNull()?.forEach { draw(context, manager, it, look) }
            }
        }

        private fun sizesOf(options: Bundle): List<Pair<Float, Float>> {
            val list = if (Build.VERSION.SDK_INT >= 33) {
                options.getParcelableArrayList(AppWidgetManager.OPTION_APPWIDGET_SIZES, SizeF::class.java)
            } else {
                @Suppress("DEPRECATION")
                options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
            }
            return list.orEmpty().map { it.width to it.height }
        }

        private fun draw(context: Context, manager: AppWidgetManager, id: Int, look: Look) = runCatching {
            val today = LocalDate.now()
            val state = TodayStore(context).load()
            val goal = Profile(context).stepsGoal
            val steps = state.stepsOn(today)
            val monday = weekOf(today).first
            val week = state.weekOf(monday).toMutableList().also { if (it.size == 7) it[(today.toEpochDay() - monday.toEpochDay()).toInt()] = steps }
            val options = manager.getAppWidgetOptions(id)
            val (wDp, hDp) = pictureSize(
                sizesOf(options),
                options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH),
                options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT),
                if (look.wide) 320f to 160f else 160f to 160f,
            )
            Log.i(TAG, "widget $id ${look.name}: ${wDp.roundToInt()}x${hDp.roundToInt()} dp")
            val density = context.resources.displayMetrics.density
            val w = (wDp * density).roundToInt()
            val h = (hDp * density).roundToInt()
            val faces = Faces(
                xrnTypeface(context, R.font.misans_semibold, 520) ?: android.graphics.Typeface.DEFAULT_BOLD,
                ResourcesCompat.getFont(context, R.font.misans_regular) ?: android.graphics.Typeface.DEFAULT,
            )
            val t = Today(steps, goal, monday, week, today)
            fun picture(dark: Boolean) = drawBitmap(w, h, density) { look.draw(this, paletteOf(dark), faces, t) }
            val views = RemoteViews(context.packageName, R.layout.widget_steps).apply {
                setImageViewBitmap(R.id.widget_light, picture(dark = false))
                setImageViewBitmap(R.id.widget_dark, picture(dark = true))
                val said = "${count(steps ?: 0.0)} steps"
                setContentDescription(R.id.widget_light, said)
                setContentDescription(R.id.widget_dark, said)
                setOnClickPendingIntent(R.id.widget_root, Landing.intent(context, "health", code = 3))
            }
            manager.updateAppWidget(id, views)
        }.onFailure { Log.w(TAG, "widget not drawn: ${it.javaClass.simpleName}") }
    }
}

/** Small: today's medal and count, the week's bars under them. */
class StepsCountWidget : StepsWidget() {
    override val look = Look.COUNT
}

/** Wide: today's ring and the week's bars. */
class StepsWeekWidget : StepsWidget() {
    override val look = Look.RING_WEEK
}

/** Wide: today's count and the week's rings. */
class StepsCountWeekWidget : StepsWidget() {
    override val look = Look.COUNT_WEEK
}
