package com.xern.xrnfit.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.stepTier
import java.time.LocalDate
import kotlin.math.ceil

/** The columns a year's calendar needs: its weeks, Monday on top, from the week of 1 January. */
fun weekColumns(year: Int): Int {
    val jan1 = LocalDate.of(year, 1, 1)
    return ceil((jan1.dayOfWeek.value - 1 + jan1.lengthOfYear()) / 7.0).toInt()
}

/** Where [day] sits in its year's calendar: its week column and its row (Monday 0). */
fun dotOf(day: LocalDate): Pair<Int, Int> {
    val lead = LocalDate.of(day.year, 1, 1).dayOfWeek.value - 1
    val k = day.dayOfYear - 1 + lead
    return k / 7 to k % 7
}

/** The day at a calendar's [col] and [row], or null where the year has none. */
fun dayAt(year: Int, col: Int, row: Int): LocalDate? {
    if (row !in 0..6 || col < 0) return null
    val jan1 = LocalDate.of(year, 1, 1)
    val k = col * 7 + row - (jan1.dayOfWeek.value - 1)
    return if (k in 0 until jan1.lengthOfYear()) jan1.plusDays(k.toLong()) else null
}

/**
 * A year as dots, a column a week and Monday on top, each day in its steps colour (master's
 * garnet shading across the year), a day without steps in the card's line colour and a day still
 * to come fainter. The months' initials go above when [months]. A tap on a day opens it.
 */
@Composable
fun YearDots(year: Int, steps: Map<LocalDate, Double?>, goal: Int, today: LocalDate, modifier: Modifier = Modifier, months: Boolean = true, onPick: ((LocalDate) -> Unit)? = null) {
    val p = colors
    val cols = weekColumns(year)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val wide = maxWidth
        val pitch = wide / cols
        Column {
            if (months) MonthInitials(year, pitch)
            Canvas(
                Modifier.width(wide).height(pitch * 7)
                    .semantics { contentDescription = "$year by colour" }
                    .then(
                        if (onPick == null) {
                            Modifier
                        } else {
                            Modifier.pointerInput(year, today) {
                                detectTapGestures { at ->
                                    val step = size.width.toFloat() / cols
                                    dayAt(year, (at.x / step).toInt(), (at.y / step).toInt())?.takeIf { it <= today }?.let(onPick)
                                }
                            }
                        },
                    ),
            ) {
                val step = size.width / cols
                val r = step * 0.36f
                val g = p.garnet
                var day = LocalDate.of(year, 1, 1)
                while (day.year == year) {
                    val (col, row) = dotOf(day)
                    val v = steps[day]?.takeIf { it.isFinite() && it > 0 }
                    val ink = when {
                        day > today -> p.card2
                        v == null -> p.line
                        else -> {
                            val t = stepTier(v, goal)
                            if (t == com.xern.xrnfit.data.StepTier.MASTER) garnetAt(g, col.toFloat() / cols * 360f) else p.tier(t)
                        }
                    }
                    drawCircle(ink, r, Offset(col * step + step / 2, row * step + step / 2))
                    day = day.plusDays(1)
                }
            }
        }
    }
}

/** The months' initials over a year's dots, each over its first day's column. */
@Composable
private fun MonthInitials(year: Int, pitch: Dp) {
    Box(Modifier.fillMaxWidth().height(14.dp)) {
        for (m in 1..12) {
            val (col, _) = dotOf(LocalDate.of(year, m, 1))
            Text("JFMAMJJASOND"[m - 1].toString(), Modifier.offset(x = pitch * col), style = Type.tiny, color = colors.faint, maxLines = 1)
        }
    }
}

/** The Year tab's calendar card. */
@Composable
fun YearDotsCard(year: Int, steps: Map<LocalDate, Double?>, goal: Int, today: LocalDate, onPick: (LocalDate) -> Unit) {
    FitCard(padding = 16.dp) { YearDots(year, steps, goal, today, onPick = onPick) }
}

/** The All tab's: a strip a year, oldest on top, with the months' initials over the first. */
@Composable
fun YearStripsCard(years: List<Int>, steps: Map<LocalDate, Double?>, goal: Int, today: LocalDate, onPick: (LocalDate) -> Unit) {
    val label = 38.dp
    FitCard(padding = 16.dp) {
        years.forEachIndexed { i, y ->
            Row(Modifier.padding(top = if (i == 0) 0.dp else 8.dp)) {
                Text("$y", Modifier.width(label).padding(top = if (i == 0) 14.dp else 0.dp), style = Type.tiny, color = colors.muted, maxLines = 1)
                YearDots(y, steps, goal, today, months = i == 0, onPick = onPick)
            }
        }
    }
}
