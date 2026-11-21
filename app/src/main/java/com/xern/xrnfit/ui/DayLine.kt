package com.xern.xrnfit.ui

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.decimalsFor
import com.xern.xrnfit.data.niceStep
import com.xern.xrnfit.data.niceTicks
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Room on a line chart's right for its scale's numbers; the axis under it leaves the same. */
val SCALE_GUTTER = 34.dp

private val DAY_NAME = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

/** A stretch of values drawn faintly behind a line chart, such as body fat's Low, Standard and High. */
data class ChartBand(val from: Double, val to: Double, val color: Color, val name: String? = null)

/**
 * One value a day as a line across the days [from] to [to]: each point sits in the middle of its
 * day, so a week without a figure shows as a long stretch, and a run is broken where two points are
 * more than [gapDays] apart. The scale's round values are on the right ([scale]), the goal is a
 * faint dashed line when it falls inside the values' range (the range isn't stretched for it), and
 * [bands] lie behind. The latest point is marked.
 *
 * With [onPick], a finger reads it ([pickSlot]): a guide down the nearest day with a point, the point
 * ringed, and its value and [caption] above. [picked] is an index into [points].
 */
@Composable
fun DayLine(
    points: List<Pair<LocalDate, Double>>,
    from: LocalDate,
    to: LocalDate,
    color: Color,
    modifier: Modifier = Modifier,
    picked: Int? = null,
    onPick: ((Int?) -> Unit)? = null,
    value: (Double) -> String = { whole(it) },
    caption: (Int) -> String = { i -> DAY_NAME.format(points[i].first) },
    goal: Double? = null,
    bands: List<ChartBand> = emptyList(),
    gapDays: Long = Long.MAX_VALUE,
    fill: Boolean = true,
    scale: Boolean = true,
    minSpan: Double = 1.0,
    stroke: Float = 2.2f,
) {
    val measurer = rememberTextMeasurer()
    val grid = colors.line
    val muted = colors.muted
    val text = colors.text
    val card = colors.card
    val bubble = colors.card2
    val tiny = Type.tiny
    val small = Type.small
    val days = (ChronoUnit.DAYS.between(from, to) + 1).toInt().coerceAtLeast(1)
    val gutter = if (scale) SCALE_GUTTER else 0.dp
    fun nearest(slot: Int): Int? {
        if (points.isEmpty()) return null
        val day = from.plusDays(slot.toLong())
        return points.indices.minByOrNull { abs(ChronoUnit.DAYS.between(points[it].first, day)) }
    }
    val touch = if (onPick != null) Modifier.pickSlot(days, picked, onPick, axisRight = gutter, snap = ::nearest) else Modifier
    Canvas(modifier.then(touch).semantics { contentDescription = "Line chart" }) {
        if (points.isEmpty()) return@Canvas
        val right = gutter.toPx()
        val plotW = size.width - right
        val top = if (onPick != null) 26.dp.toPx() else 4.dp.toPx()
        val bottom = 4.dp.toPx()
        val plotH = (size.height - top - bottom).coerceAtLeast(1f)
        var lo = points.minOf { it.second }
        var hi = points.maxOf { it.second }
        if (hi - lo < minSpan) {
            val mid = (hi + lo) / 2
            lo = mid - minSpan / 2
            hi = mid + minSpan / 2
        }
        val pad = (hi - lo) * 0.12
        val yLo = lo - pad
        val yHi = hi + pad
        fun y(v: Double) = top + plotH * (1 - ((v - yLo) / (yHi - yLo)).toFloat())
        fun x(d: LocalDate) = ((ChronoUnit.DAYS.between(from, d) + 0.5f) / days) * plotW
        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))

        bands.forEach { b ->
            val a = max(b.from, yLo)
            val c = min(b.to, yHi)
            if (c <= a) return@forEach
            drawRect(b.color.copy(alpha = 0.10f), Offset(0f, y(c)), Size(plotW, y(a) - y(c)))
            if (b.name != null && y(a) - y(c) >= 16.dp.toPx()) {
                val layout = measurer.measure(b.name, tiny.copy(color = b.color.copy(alpha = 0.85f)))
                drawText(layout, topLeft = Offset(4.dp.toPx(), y(c) + 2.dp.toPx()))
            }
        }
        if (scale) {
            // At least three gridlines, so a value can be read off between them.
            val n = listOf(3, 5, 8).firstOrNull { niceTicks(yLo, yHi, it).size >= 3 } ?: 8
            val decimals = decimalsFor(niceStep(yLo, yHi, n))
            niceTicks(yLo, yHi, n).forEach { v ->
                val ly = y(v)
                drawLine(grid, Offset(0f, ly), Offset(plotW, ly), 1f, pathEffect = dash)
                val layout = measurer.measure(String.format(Locale.ENGLISH, "%.${decimals}f", v), tiny.copy(color = muted))
                drawText(layout, topLeft = Offset(size.width - layout.size.width, (ly - layout.size.height / 2f).coerceIn(0f, size.height - layout.size.height)))
            }
        }
        if (goal != null && goal in yLo..yHi) {
            val gy = y(goal)
            drawLine(color.copy(alpha = 0.55f), Offset(0f, gy), Offset(plotW, gy), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())))
            if (scale) {
                val layout = measurer.measure("Goal", tiny.copy(color = color))
                drawText(layout, topLeft = Offset(4.dp.toPx(), (gy - layout.size.height - 1.dp.toPx()).coerceAtLeast(top)))
            }
        }

        val runs = mutableListOf(mutableListOf(points.first()))
        for (i in 1 until points.size) {
            if (ChronoUnit.DAYS.between(points[i - 1].first, points[i].first) > gapDays) runs += mutableListOf(points[i]) else runs.last() += points[i]
        }
        val width = stroke.dp.toPx()
        for (run in runs) {
            if (run.size == 1) {
                drawCircle(color, width * 1.3f, Offset(x(run[0].first), y(run[0].second)))
                continue
            }
            val path = Path()
            run.forEachIndexed { i, (d, v) -> if (i == 0) path.moveTo(x(d), y(v)) else path.lineTo(x(d), y(v)) }
            if (fill) {
                val area = Path().apply {
                    addPath(path)
                    lineTo(x(run.last().first), top + plotH)
                    lineTo(x(run.first().first), top + plotH)
                    close()
                }
                drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.24f), color.copy(alpha = 0.02f)), startY = top, endY = top + plotH))
            }
            drawPath(path, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        // The latest point: where things stand now.
        val last = points.last()
        val lastAt = Offset(x(last.first), y(last.second))
        drawCircle(card, width * 2.6f, lastAt)
        drawCircle(color, width * 1.7f, lastAt)

        points.getOrNull(picked ?: -1)?.let { (d, v) ->
            val c = Offset(x(d), y(v))
            drawLine(muted, Offset(c.x, top - 4.dp.toPx()), Offset(c.x, size.height), 1.dp.toPx())
            drawCircle(card, 7.dp.toPx(), c)
            drawCircle(color, 5.dp.toPx(), c)
            if (onPick != null) {
                val label: AnnotatedString = buildAnnotatedString {
                    withStyle(SpanStyle(color = text, fontWeight = FontWeight.SemiBold)) { append(value(v)) }
                    withStyle(SpanStyle(color = muted)) { append("  " + caption(picked!!)) }
                }
                val layout = measurer.measure(label, small)
                val padX = 8.dp.toPx()
                val w = layout.size.width + 2 * padX
                val h = layout.size.height + 4.dp.toPx()
                val bx = (c.x - w / 2).coerceIn(0f, (size.width - w).coerceAtLeast(0f))
                drawRoundRect(bubble, Offset(bx, 0f), Size(w, h), CornerRadius(h / 2))
                drawText(layout, topLeft = Offset(bx + padX, 2.dp.toPx()))
            }
        }
    }
}
