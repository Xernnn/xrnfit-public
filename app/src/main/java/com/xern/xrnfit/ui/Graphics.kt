package com.xern.xrnfit.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.BmiBand
import com.xern.xrnfit.data.Span
import com.xern.xrnfit.data.DIAMOND_TIMES
import com.xern.xrnfit.data.GOLD_TIMES
import com.xern.xrnfit.data.MASTER_TIMES
import com.xern.xrnfit.data.niceTicks
import com.xern.xrnfit.data.SILVER_TIMES
import com.xern.xrnfit.data.stepTier
import com.xern.xrnfit.data.ticked
import com.xern.xrnfit.data.lapsOf
import com.xern.xrnfit.data.arcAt
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// Everything drawn by hand on a Canvas: rings, bars, stripes, gauges. No chart library.

/**
 * Concentric progress rings, the outermost first. Past 100% a ring keeps going round, as Google
 * Fit's do: the lap is drawn a shade lighter over the full ring, with a shadow under its head so
 * the two can be told apart.
 */
@Composable
fun Rings(rings: List<Pair<Float, Color>>, modifier: Modifier = Modifier, stroke: Dp = 16.dp, gap: Dp = 6.dp, label: String = "Progress rings") {
    val g = gloss()
    Canvas(modifier.semantics { contentDescription = label }) {
        val w = stroke.toPx()
        rings.forEachIndexed { i, (progress, color) ->
            val inset = w / 2 + i * (w + gap.toPx())
            val box = Size(size.width - inset * 2, size.height - inset * 2)
            if (box.width <= 0) return@forEachIndexed
            val topLeft = Offset(inset, inset)
            if (color == g.black) {
                masterRing(g, Offset(size.width / 2, size.height / 2), box.width / 2, w, progress)
                return@forEachIndexed
            }
            drawArc(color.copy(alpha = 0.18f), 0f, 360f, false, topLeft, box, style = Stroke(w))
            val laps = lapsOf(progress.toDouble())
            if (laps.laps == 0) {
                val sweep = 360f * laps.rest
                if (sweep > 0f) drawArc(color, -90f, max(sweep, 1f), false, topLeft, box, style = Stroke(w, cap = StrokeCap.Round))
                return@forEachIndexed
            }
            drawArc(color, 0f, 360f, false, topLeft, box, style = Stroke(w))
            val lap = lerp(color, Color.White, 0.22f)
            val sweep = 360f * laps.rest
            // The head's shadow first, a little ahead of it, so the lap seems to lie on the ring.
            val r = box.width / 2
            val c = Offset(size.width / 2, size.height / 2)
            val angle = Math.toRadians((-90.0 + max(sweep, 4f)))
            val head = Offset(c.x + (r * kotlin.math.cos(angle)).toFloat(), c.y + (r * kotlin.math.sin(angle)).toFloat())
            val ahead = Math.toRadians((-90.0 + max(sweep, 4f) + 6))
            val shadowAt = Offset(c.x + (r * kotlin.math.cos(ahead)).toFloat(), c.y + (r * kotlin.math.sin(ahead)).toFloat())
            drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent), shadowAt, w * 0.95f), w * 0.95f, shadowAt)
            if (sweep > 0.5f) drawArc(lap, -90f, sweep, false, topLeft, box, style = Stroke(w, cap = StrokeCap.Round))
            drawCircle(lap, w / 2, head)
        }
    }
}

/**
 * A master ring, three goals or more: full and glossy, with the lap past the last whole goal drawn
 * a shade lighter over it and a shadow under its head, as any ring past 100% is.
 */
private fun DrawScope.masterRing(g: Gloss, c: Offset, r: Float, w: Float, progress: Float) {
    masterArc(g, c, r, w, -90f, 360f)
    val sweep = 360f * lapsOf(progress.toDouble()).rest
    if (sweep < 0.5f) return
    val angle = Math.toRadians((-90.0 + max(sweep, 4f) + 6))
    val shadowAt = Offset(c.x + (r * kotlin.math.cos(angle)).toFloat(), c.y + (r * kotlin.math.sin(angle)).toFloat())
    drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent), shadowAt, w * 0.95f), w * 0.95f, shadowAt)
    masterArc(g, c, r, w, -90f, sweep, lighter = true)
}

/**
 * A day's steps ring in its tier's colour, with a tick inside on a gold, diamond or master day only:
 * a ring just past the goal is bronze, not ticked. A [future] day, still to come, is a faint track.
 */
@Composable
fun DayRing(steps: Double?, goal: Int, modifier: Modifier = Modifier, stroke: Dp = 4.dp, future: Boolean = false) {
    val tier = stepTier(steps, goal)
    val color = if (future) colors.faint else tierColor(tier)
    val ink = if (future) colors.faint else tierInk(tier)
    val share = if (future) 0f else ((steps ?: 0.0) / goal.coerceAtLeast(1)).toFloat()
    Box(modifier, Alignment.Center) {
        Rings(listOf(share to color), Modifier.fillMaxSize(), stroke, gap = 0.dp, label = "${(share * 100).toInt()} percent of the goal")
        if (!future && ticked(tier)) {
            Canvas(Modifier.fillMaxSize(0.46f)) { tick(size.width / 2, size.height / 2, size.width / 2, ink, 2.2.dp.toPx()) }
        }
    }
}

/**
 * Bars for a run of slots (days, months), with the goal as a dashed line, as Google Fit's trend
 * cards draw them. [highlight] is drawn full colour, the rest a little paler. For steps ([tiers]):
 * a tick over each gold, diamond or master bar only, and the goal (1×), silver (1.5×), gold (2×),
 * diamond (2.5×) and master (3×) lines each in its tier's colour, so they tell apart; the higher ones
 * only when a bar reaches that high, as the axis isn't stretched to show them. A bar tinted master's
 * black is drawn glossy with sparks ([masterBar]).
 */
@Composable
fun GoalBars(
    values: List<Double?>,
    color: Color,
    modifier: Modifier = Modifier,
    goal: Double? = null,
    highlight: Int? = values.lastIndex,
    checks: Boolean = goal != null,
    selected: Int? = null,
    /** Each bar's own colour (a day's step tier), in place of [color]. */
    tints: List<Color?>? = null,
    tiers: Boolean = false,
) {
    val faint = colors.faint
    val bronze = colors.bronze
    val silver = colors.silver
    val gold = colors.gold
    val diamond = colors.diamond
    val g = gloss()
    val masterInk = colors.masterInk
    Canvas(modifier.semantics { contentDescription = "Bar chart" }) {
        val n = values.size.coerceAtLeast(1)
        val top = (values.filterNotNull() + listOfNotNull(goal)).maxOrNull()?.takeIf { it > 0 } ?: 1.0
        val headroom = if (checks) 16.dp.toPx() else 4.dp.toPx()
        val plot = size.height - headroom
        val slot = size.width / n
        val bar = (slot * 0.42f).coerceIn(3.dp.toPx(), 22.dp.toPx())
        fun lineAt(v: Double) = size.height - (v / top * plot).toFloat()
        val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))
        if (tiers && goal != null) {
            listOf(SILVER_TIMES to silver, GOLD_TIMES to gold, DIAMOND_TIMES to diamond, MASTER_TIMES to masterInk).forEach { (times, c) ->
                val v = goal * times
                if (v <= top) drawLine(c.copy(alpha = 0.85f), Offset(0f, lineAt(v)), Offset(size.width, lineAt(v)), 1.dp.toPx(), pathEffect = dash)
            }
            // Master's line ends in a spark, so it isn't taken for silver's.
            val m = goal * MASTER_TIMES
            if (m <= top && g.black != masterInk) spark(Offset(size.width - 3.dp.toPx(), lineAt(m)), 3.5.dp.toPx())
        }
        values.forEachIndexed { i, v ->
            val x = i * slot + (slot - bar) / 2
            val h = if (v == null || v <= 0) 2.dp.toPx() else (v / top * plot).toFloat().coerceAtLeast(3.dp.toPx())
            val own = tints?.getOrNull(i) ?: color
            val master = own == g.black && v != null && v > 0
            val ink = if (own == g.black) masterInk else own
            val tint = when {
                v == null || v <= 0 -> faint
                selected != null -> if (i == selected) own else own.copy(alpha = 0.32f)
                highlight == null || i == highlight -> own
                else -> own.copy(alpha = 0.75f)
            }
            if (selected == i) drawRoundRect(ink.copy(alpha = 0.12f), Offset(i * slot, 0f), Size(slot, size.height), CornerRadius(6.dp.toPx()))
            if (master) {
                masterBar(g, Offset(x, size.height - h), Size(bar, h), CornerRadius(bar / 2, bar / 2), tint.alpha)
            } else {
                drawRoundRect(tint, Offset(x, size.height - h), Size(bar, h), CornerRadius(bar / 2, bar / 2))
            }
            if (checks && goal != null && v != null && v >= GOLD_TIMES * goal) {
                val cx = x + bar / 2
                val cy = size.height - h - 9.dp.toPx()
                tick(cx, cy, 5.dp.toPx(), ink)
            }
        }
        if (goal != null) drawLine(if (tiers) bronze.copy(alpha = 0.85f) else faint, Offset(0f, lineAt(goal)), Offset(size.width, lineAt(goal)), 1.dp.toPx(), pathEffect = dash)
    }
}

private fun DrawScope.tick(cx: Float, cy: Float, r: Float, color: Color, width: Float = 2.dp.toPx()) {
    val p = Path().apply {
        moveTo(cx - r, cy)
        lineTo(cx - r * 0.25f, cy + r * 0.7f)
        lineTo(cx + r, cy - r * 0.7f)
    }
    drawPath(p, color, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** A day of heart rate as 24 thin capsules from each hour's low to its high; Mi Fitness's stripes. */
@Composable
fun HourStripes(ranges: List<Pair<Double, Double>?>, color: Color, modifier: Modifier = Modifier) {
    val faint = colors.faint
    Canvas(modifier.semantics { contentDescription = "Heart rate by hour" }) {
        val seen = ranges.filterNotNull()
        val lo = (seen.minOfOrNull { it.first } ?: 50.0) - 5
        val hi = (seen.maxOfOrNull { it.second } ?: 100.0) + 5
        val slot = size.width / ranges.size.coerceAtLeast(1)
        val w = (slot * 0.55f).coerceAtLeast(2.dp.toPx())
        val least = size.height / 3
        ranges.forEachIndexed { i, r ->
            val x = i * slot + (slot - w) / 2
            if (r == null) {
                drawRoundRect(faint.copy(alpha = 0.35f), Offset(x, 0f), Size(w, size.height), CornerRadius(w / 2, w / 2))
            } else {
                var y1 = (size.height * (1 - (r.second - lo) / (hi - lo))).toFloat()
                var y2 = (size.height * (1 - (r.first - lo) / (hi - lo))).toFloat()
                if (y2 - y1 < least) {
                    val mid = (y1 + y2) / 2
                    y1 = (mid - least / 2).coerceIn(0f, size.height - least)
                    y2 = y1 + least
                }
                drawRoundRect(color, Offset(x, y1), Size(w, y2 - y1), CornerRadius(w / 2, w / 2))
            }
        }
    }
}

/** A night on one row: each stage a block in its colour, across bedtime to waking. */
@Composable
fun StageStrip(spans: List<Span>, start: Long, end: Long, modifier: Modifier = Modifier) {
    val tints = spans.map { stageColor(it.stage) }
    Canvas(modifier.semantics { contentDescription = "Sleep stages" }) {
        val total = (end - start).coerceAtLeast(1).toFloat()
        val corner = CornerRadius(3.dp.toPx())
        spans.forEachIndexed { i, s ->
            val x = (s.start - start) / total * size.width
            val w = ((s.end - s.start) / total * size.width).coerceAtLeast(1.5f)
            drawRoundRect(tints[i], Offset(x, 0f), Size(w, size.height), corner)
        }
    }
}

private val ROWS = listOf("awake", "rem", "light", "deep")

/** A hypnogram: awake on top, deep at the bottom, the night across. */
@Composable
fun Hypnogram(spans: List<Span>, start: Long, end: Long, modifier: Modifier = Modifier) {
    val tints = spans.map { stageColor(it.stage) }
    val grid = colors.line
    Canvas(modifier.semantics { contentDescription = "Sleep stages through the night" }) {
        val total = (end - start).coerceAtLeast(1).toFloat()
        val rowH = size.height / ROWS.size
        for (r in 1 until ROWS.size) drawLine(grid, Offset(0f, r * rowH), Offset(size.width, r * rowH), 1f)
        // Thin steps from each stage to the next, so the night reads as one line going up and down.
        fun rowOf(stage: String) = ROWS.indexOf(if (stage == "asleep") "light" else stage).coerceAtLeast(0)
        spans.zipWithNext().forEach { (a, b) ->
            val x = (b.start - start) / total * size.width
            drawLine(grid, Offset(x, rowOf(a.stage) * rowH + rowH / 2), Offset(x, rowOf(b.stage) * rowH + rowH / 2), 1.5f)
        }
        spans.forEachIndexed { i, s ->
            val row = ROWS.indexOf(if (s.stage == "asleep") "light" else s.stage).coerceAtLeast(0)
            val x = (s.start - start) / total * size.width
            val w = ((s.end - s.start) / total * size.width).coerceAtLeast(1.5f)
            drawRoundRect(tints[i], Offset(x, row * rowH + rowH * 0.15f), Size(w, rowH * 0.7f), CornerRadius(min(4.dp.toPx(), rowH * 0.2f)))
        }
    }
}

/** Renpho's gauge: an arc open at the bottom, filled to [fraction]. */
@Composable
fun Gauge(fraction: Float, color: Color, modifier: Modifier = Modifier, stroke: Dp = 14.dp) {
    val track = colors.card2
    Canvas(modifier.semantics { contentDescription = "Gauge" }) {
        val w = stroke.toPx()
        val side = min(size.width, size.height * 2f)
        val box = Size(side - w, side - w)
        val topLeft = Offset((size.width - box.width) / 2, w / 2)
        drawArc(track, 180f, 180f, false, topLeft, box, style = Stroke(w, cap = StrokeCap.Round))
        drawArc(color, 180f, 180f * fraction.coerceIn(0.02f, 1f), false, topLeft, box, style = Stroke(w, cap = StrokeCap.Round))
    }
}

/** BMI on its bands, with a marker at [bmi]. */
@Composable
fun BmiScale(bmi: Double, modifier: Modifier = Modifier) {
    val bands = listOf(BmiBand.UNDER to colors.rem, BmiBand.NORMAL to colors.good, BmiBand.OVER to colors.warn, BmiBand.OBESE to colors.bad)
    val marker = colors.text
    val lo = 15.0
    val hi = 35.0
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(16.dp).semantics { contentDescription = "BMI scale" }) {
            val barH = 8.dp.toPx()
            val y = size.height - barH
            var from = lo
            bands.forEachIndexed { i, (band, color) ->
                val to = min(band.upTo, hi)
                val x1 = ((from - lo) / (hi - lo) * size.width).toFloat()
                val x2 = ((to - lo) / (hi - lo) * size.width).toFloat()
                val gap = if (i < bands.lastIndex) 2.dp.toPx() else 0f
                drawRoundRect(color, Offset(x1, y), Size(x2 - x1 - gap, barH), CornerRadius(barH / 2))
                from = to
            }
            val mx = ((bmi.coerceIn(lo, hi) - lo) / (hi - lo) * size.width).toFloat()
            val tri = Path().apply {
                moveTo(mx - 5.dp.toPx(), 0f)
                lineTo(mx + 5.dp.toPx(), 0f)
                lineTo(mx, y - 1.dp.toPx())
                close()
            }
            drawPath(tri, marker)
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            listOf("18.5", "25", "30").forEachIndexed { i, t ->
                val share = (listOf(18.5, 25.0, 30.0)[i] - lo) / (hi - lo)
                val prev = if (i == 0) 0.0 else (listOf(18.5, 25.0, 30.0)[i - 1] - lo) / (hi - lo)
                Text(t, Modifier.weight((share - prev).toFloat().coerceAtLeast(0.01f)), style = Type.tiny, color = colors.muted, textAlign = TextAlign.End)
            }
            Text("", Modifier.weight(((hi - 30.0) / (hi - lo)).toFloat()))
        }
    }
}

/** Stacked bars, each slot a list of (value, colour) bottom to top. */
@Composable
fun StackedBars(stacks: List<List<Pair<Double, Color>>>, modifier: Modifier = Modifier, goal: Double? = null, selected: Int? = null) {
    val faint = colors.faint
    val pickShade = colors.text.copy(alpha = 0.08f)
    Canvas(modifier.semantics { contentDescription = "Stacked bar chart" }) {
        val totals = stacks.map { s -> s.sumOf { it.first } }
        val top = (totals + listOfNotNull(goal)).maxOrNull()?.takeIf { it > 0 } ?: 1.0
        val slot = size.width / stacks.size.coerceAtLeast(1)
        val bar = (slot * 0.5f).coerceIn(3.dp.toPx(), 22.dp.toPx())
        val seam = 1.5.dp.toPx()
        stacks.forEachIndexed { i, parts ->
            val x = i * slot + (slot - bar) / 2
            var y = size.height
            val dim = selected != null && i != selected
            if (selected == i) drawRoundRect(pickShade, Offset(i * slot, 0f), Size(slot, size.height), CornerRadius(6.dp.toPx()))
            if (parts.sumOf { it.first } <= 0) {
                drawRoundRect(faint, Offset(x, size.height - 2.dp.toPx()), Size(bar, 2.dp.toPx()), CornerRadius(bar / 2))
            }
            val shown = parts.filter { it.first > 0 }
            shown.forEachIndexed { k, (v, c) ->
                val h = (v / top * size.height).toFloat()
                val r = if (k == shown.lastIndex) CornerRadius(bar / 2) else CornerRadius.Zero
                drawRoundRect(if (dim) c.copy(alpha = 0.32f) else c, Offset(x, y - h + if (k == shown.lastIndex) 0f else seam), Size(bar, (h - if (k == shown.lastIndex) 0f else seam).coerceAtLeast(1f)), r)
                y -= h
            }
        }
        if (goal != null) {
            val gy = size.height - (goal / top * size.height).toFloat()
            drawLine(faint, Offset(0f, gy), Offset(size.width, gy), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())))
        }
    }
}

/**
 * Ranges (low to high) as capsules, one a slot, with a dot for each slot's [dots] figure (a day's
 * resting rate, or its mean). [tints] colour each capsule; [low] and [high] fix the scale, else it
 * fits the ranges. [selected] is drawn full colour and the rest faded. With [scale], round values
 * are marked on the right, in [RANGE_GUTTER].
 */
@Composable
fun RangeBars(
    ranges: List<Pair<Double, Double>?>,
    dots: List<Double?>,
    color: Color,
    modifier: Modifier = Modifier,
    selected: Int? = null,
    tints: List<Color?>? = null,
    low: Double? = null,
    high: Double? = null,
    scale: Boolean = false,
) {
    val faint = colors.faint
    val dotColor = colors.text
    val grid = colors.line
    val labels = colors.muted
    val measurer = rememberTextMeasurer()
    val tiny = Type.tiny
    Canvas(modifier.semantics { contentDescription = "Range by day" }) {
        val seen = ranges.filterNotNull()
        val lo = low ?: ((seen.minOfOrNull { it.first } ?: 50.0) - 5).coerceAtLeast(0.0)
        val hi = high ?: ((seen.maxOfOrNull { it.second } ?: 120.0) + 5)
        val gutter = if (scale) RANGE_GUTTER.toPx() else 0f
        val plotW = size.width - gutter
        val slot = plotW / ranges.size.coerceAtLeast(1)
        val w = (slot * 0.4f).coerceIn(3.dp.toPx(), 16.dp.toPx())
        fun y(v: Double) = (size.height * (1 - (v.coerceIn(lo, hi) - lo) / (hi - lo))).toFloat()
        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
        if (scale) {
            niceTicks(lo, hi).forEach { v ->
                drawLine(grid, Offset(0f, y(v)), Offset(plotW, y(v)), 1f, pathEffect = dash)
                val layout = measurer.measure(v.toLong().toString(), tiny.copy(color = labels))
                drawText(layout, topLeft = Offset(size.width - layout.size.width, (y(v) - layout.size.height / 2f).coerceIn(0f, size.height - layout.size.height)))
            }
        } else {
            for (k in 0..2) drawLine(grid, Offset(0f, size.height * k / 2f), Offset(plotW, size.height * k / 2f), 1f, pathEffect = dash)
        }
        ranges.forEachIndexed { i, r ->
            val x = i * slot + (slot - w) / 2
            val dim = selected != null && i != selected
            if (selected == i) drawRoundRect(color.copy(alpha = 0.12f), Offset(i * slot, 0f), Size(slot, size.height), CornerRadius(6.dp.toPx()))
            if (r == null) {
                drawRoundRect(faint.copy(alpha = 0.4f), Offset(x, size.height - 2.dp.toPx()), Size(w, 2.dp.toPx()), CornerRadius(w / 2))
            } else {
                val top = y(r.second)
                val tint = tints?.getOrNull(i) ?: color
                drawRoundRect(if (dim) tint.copy(alpha = 0.3f) else tint, Offset(x, top), Size(w, (y(r.first) - top).coerceAtLeast(w)), CornerRadius(w / 2))
            }
            dots.getOrNull(i)?.let { drawCircle(if (dim) dotColor.copy(alpha = 0.35f) else dotColor, 3.dp.toPx(), Offset(x + w / 2, y(it))) }
        }
    }
}

/** Room on a range chart's right for its scale's numbers. */
val RANGE_GUTTER = 28.dp

/**
 * A line over time that a finger can read: press or drag to see the nearest point's value. Points
 * further apart than [gapMs] aren't joined.
 */
@Composable
fun TouchLine(
    points: List<Pair<Long, Double>>,
    from: Long,
    to: Long,
    color: Color,
    modifier: Modifier = Modifier,
    gapMs: Long = Long.MAX_VALUE,
    fill: Boolean = true,
    dots: Boolean = false,
    format: (Double) -> String = { it.toLong().toString() },
    label: (Long) -> String = { "" },
) {
    var shown by remember(points) { mutableIntStateOf(-1) }
    val measurer = rememberTextMeasurer()
    val grid = colors.line
    val text = colors.text
    val card = colors.card
    val muted = colors.muted
    val small = Type.small
    fun nearest(x: Float, width: Float): Int {
        if (points.isEmpty()) return -1
        val t = from + (x / width) * (to - from)
        return points.indices.minByOrNull { abs(points[it].first - t) } ?: -1
    }
    Canvas(
        modifier
            .semantics { contentDescription = "Line chart" }
            .pointerInput(points) { detectTapGestures { shown = nearest(it.x, size.width.toFloat()) } }
            .pointerInput(points) {
                detectDragGestures(onDragEnd = { shown = -1 }) { change, _ -> shown = nearest(change.position.x, size.width.toFloat()) }
            },
    ) {
        if (points.isEmpty()) return@Canvas
        val lo = points.minOf { it.second }
        val hi = points.maxOf { it.second }
        val pad = ((hi - lo) * 0.15).coerceAtLeast(1.0)
        val yLo = lo - pad
        val yHi = hi + pad
        val top = 22.dp.toPx()
        val plot = size.height - top
        fun xy(p: Pair<Long, Double>) = Offset(
            ((p.first - from).toFloat() / (to - from).coerceAtLeast(1)) * size.width,
            top + plot * (1 - ((p.second - yLo) / (yHi - yLo)).toFloat()),
        )
        for (k in 0..2) drawLine(grid, Offset(0f, top + plot * k / 2f), Offset(size.width, top + plot * k / 2f), 1f)
        val runs = mutableListOf(mutableListOf(points.first()))
        for (i in 1 until points.size) {
            if (points[i].first - points[i - 1].first > gapMs) runs += mutableListOf(points[i]) else runs.last() += points[i]
        }
        for (run in runs) {
            val path = Path()
            run.forEachIndexed { i, p -> xy(p).let { if (i == 0) path.moveTo(it.x, it.y) else path.lineTo(it.x, it.y) } }
            if (fill && run.size > 1) {
                val area = Path().apply {
                    addPath(path)
                    lineTo(xy(run.last()).x, size.height)
                    lineTo(xy(run.first()).x, size.height)
                    close()
                }
                drawPath(area, color.copy(alpha = 0.16f))
            }
            if (run.size == 1) drawCircle(color, 2.5.dp.toPx(), xy(run[0]))
            drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            if (dots) run.forEach { drawCircle(color, 3.dp.toPx(), xy(it)) }
        }
        points.getOrNull(shown)?.let { p ->
            val c = xy(p)
            drawLine(muted, Offset(c.x, top), Offset(c.x, size.height), 1.dp.toPx())
            drawCircle(card, 6.dp.toPx(), c)
            drawCircle(color, 4.5.dp.toPx(), c)
            val caption = "${format(p.second)}  ${label(p.first)}".trim()
            val layout = measurer.measure(caption, small.copy(color = text))
            val bx = (c.x - layout.size.width / 2f).coerceIn(0f, size.width - layout.size.width)
            drawText(layout, topLeft = Offset(bx, 2.dp.toPx()))
        }
    }
}

/**
 * Renpho's goal gauge: a 270° arc open at the bottom, filled to [fraction] of the way to the goal.
 */
@Composable
fun GoalGauge(fraction: Float, color: Color, modifier: Modifier = Modifier, stroke: Dp = 13.dp) {
    val track = color.copy(alpha = 0.22f)
    Canvas(modifier.semantics { contentDescription = "${(fraction * 100).toInt()} percent of the way to the goal" }) {
        val w = stroke.toPx()
        val side = min(size.width, size.height) - w
        val topLeft = Offset((size.width - side) / 2, (size.height - side) / 2)
        val box = Size(side, side)
        drawArc(track, 135f, 270f, false, topLeft, box, style = Stroke(w, cap = StrokeCap.Round))
        val sweep = 270f * fraction.coerceIn(0f, 1f)
        if (sweep > 0) drawArc(color, 135f, max(sweep, 1f), false, topLeft, box, style = Stroke(w, cap = StrokeCap.Round))
    }
}

/**
 * A day on a 24-hour dial, midnight at the top, as Google Fit draws a night: each of [arcs] (minutes
 * after midnight, from and to: the night and any nap) as a thick arc, the [focus]ed one bright and
 * the others faded while one is, and the usual night as a thin line outside them. An arc with
 * [stages] (the same order as [arcs]) is drawn as them, each stage in its colour as the hypnogram
 * has it; one without is plain [color]. A tap on an arc gives [onTap] its index, a tap anywhere
 * else null.
 */
@Composable
fun ClockDial(
    arcs: List<Pair<Int, Int>>,
    color: Color,
    modifier: Modifier = Modifier,
    usualFrom: Int? = null,
    usualTo: Int? = null,
    stroke: Dp = 18.dp,
    focus: Int? = null,
    onTap: ((Int?) -> Unit)? = null,
    stages: List<List<Span>> = emptyList(),
) {
    val track = colors.card2
    val pieces = stages.map { spans -> spans.map { Triple(clockMinutes(it.start), clockMinutes(it.end), stageColor(it.stage)) } }
    val usual = colors.faint
    val labels = colors.muted
    val measurer = rememberTextMeasurer()
    val tiny = Type.tiny
    val said = arcs.joinToString(", ") { (from, to) -> "${from / 60}:${"%02d".format(from % 60)} to ${to / 60}:${"%02d".format(to % 60)}" }
    val taps = if (onTap == null) Modifier else Modifier.pointerInput(arcs, onTap) {
        detectTapGestures { o ->
            val w = stroke.toPx()
            val ringR = min(size.width, size.height) / 2f - 16.dp.toPx() - 8.dp.toPx() - w / 2
            val dx = o.x - size.width / 2f
            val dy = o.y - size.height / 2f
            val onRing = abs(kotlin.math.hypot(dx, dy) - ringR) <= w * 1.5f
            // Degrees from three o'clock, back to minutes from midnight at the top.
            val minute = Math.floorMod(((Math.toDegrees(kotlin.math.atan2(dy, dx).toDouble()) + 90) / 360 * 1440).roundToInt(), 1440)
            onTap(if (onRing) arcAt(minute, arcs, ARC_SLACK) else null)
        }
    }
    Canvas(modifier.then(taps).semantics { contentDescription = "Asleep $said" }) {
        val w = stroke.toPx()
        val labelRoom = 16.dp.toPx()
        val outer = min(size.width, size.height) / 2 - labelRoom
        val ringR = outer - 8.dp.toPx() - w / 2
        val c = Offset(size.width / 2, size.height / 2)
        fun sweepOf(a: Int, b: Int) = (Math.floorMod(b - a, 1440) / 1440f) * 360f
        fun startOf(a: Int) = a / 1440f * 360f - 90f
        drawCircle(track, ringR, c, style = Stroke(w))
        val ring = Offset(c.x - ringR, c.y - ringR)
        val ringSize = Size(ringR * 2, ringR * 2)
        fun pointAt(minute: Int): Offset {
            val a = Math.toRadians(startOf(minute).toDouble())
            return Offset(c.x + (ringR * kotlin.math.cos(a)).toFloat(), c.y + (ringR * kotlin.math.sin(a)).toFloat())
        }
        arcs.forEachIndexed { i, (from, to) ->
            val parts = pieces.getOrNull(i).orEmpty()
            val faded = focus != null && i != focus
            // Faded as one layer, so where the stages and the ends overlap doesn't show darker.
            if (faded) drawContext.canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { alpha = 0.35f })
            if (parts.isEmpty()) {
                drawArc(color, startOf(from), max(sweepOf(from, to), 1f), false, ring, ringSize, style = Stroke(w, cap = StrokeCap.Round))
            } else {
                // Round ends in the first and last stage's colours; between them the stages butt
                // against each other, over the sleep's own colour for any time between stages.
                drawCircle(parts.first().third, w / 2, pointAt(from))
                drawCircle(parts.last().third, w / 2, pointAt(to))
                drawArc(color, startOf(from), sweepOf(from, to), false, ring, ringSize, style = Stroke(w, cap = StrokeCap.Butt))
                parts.forEach { (a, b, ink) ->
                    if (a != b) drawArc(ink, startOf(a), sweepOf(a, b), false, ring, ringSize, style = Stroke(w, cap = StrokeCap.Butt))
                }
            }
            if (faded) drawContext.canvas.restore()
        }
        if (usualFrom != null && usualTo != null) {
            val ur = outer - 2.dp.toPx()
            drawArc(usual, startOf(usualFrom), sweepOf(usualFrom, usualTo), false, Offset(c.x - ur, c.y - ur), Size(ur * 2, ur * 2), style = Stroke(3.dp.toPx(), cap = StrokeCap.Round))
        }
        listOf("00" to -90.0, "06" to 0.0, "12" to 90.0, "18" to 180.0).forEach { (t, deg) ->
            val layout = measurer.measure(t, tiny.copy(color = labels))
            val a = Math.toRadians(deg)
            val lr = outer + labelRoom / 2
            val p = Offset(c.x + (lr * kotlin.math.cos(a)).toFloat() - layout.size.width / 2f, c.y + (lr * kotlin.math.sin(a)).toFloat() - layout.size.height / 2f)
            drawText(layout, topLeft = p)
        }
    }
}

/** Minutes past either end of an arc on the dial that a tap still reaches: a 45-minute nap is a thin arc. */
private const val ARC_SLACK = 30

/**
 * A value on three bands (low, standard, high) with a ring marking it, as Renpho shows a body figure:
 * [lowUpTo] and [standardUpTo] are the edges, [from] and [to] the ends drawn.
 */
@Composable
fun RangeBar(value: Double, lowUpTo: Double, standardUpTo: Double, modifier: Modifier = Modifier, from: Double = lowUpTo - (standardUpTo - lowUpTo), to: Double = standardUpTo + (standardUpTo - lowUpTo)) {
    val bands = listOf(colors.rem, colors.good, colors.warn)
    val ring = colors.card
    val dot = colors.text
    Canvas(modifier.semantics { contentDescription = "On the range" }) {
        val barH = 6.dp.toPx()
        val y = (size.height - barH) / 2
        val gap = 3.dp.toPx()
        // The three bands share the width equally, as Renpho draws them, whatever their numbers.
        val third = (size.width - 2 * gap) / 3
        bands.forEachIndexed { i, c -> drawRoundRect(c, Offset(i * (third + gap), y), Size(third, barH), CornerRadius(barH / 2)) }
        val x = when {
            value < lowUpTo -> ((value - from) / (lowUpTo - from)).coerceIn(0.0, 1.0) * third
            value < standardUpTo -> third + gap + (value - lowUpTo) / (standardUpTo - lowUpTo) * third
            else -> 2 * (third + gap) + ((value - standardUpTo) / (to - standardUpTo)).coerceIn(0.0, 1.0) * third
        }.toFloat()
        drawCircle(ring, 8.dp.toPx(), Offset(x, size.height / 2))
        drawCircle(dot, 5.dp.toPx(), Offset(x, size.height / 2))
    }
}

/**
 * A day of readings as capsules from each slot's low to its high, with each sleep shaded behind
 * ([nights] as shares of the day: the night and any nap) and the scale's numbers on the right: Mi Fitness's day chart.
 * [marks] are the scale's lines (evenly spaced from [low] to [high] by default); [tints] colour each
 * capsule; [selected] is drawn full colour with a line through it, the rest faded.
 */
@Composable
fun DayCapsules(
    ranges: List<Pair<Double, Double>?>,
    color: Color,
    modifier: Modifier = Modifier,
    low: Double = 40.0,
    high: Double = 160.0,
    nights: List<ClosedFloatingPointRange<Float>> = emptyList(),
    selected: Int? = null,
    tints: List<Color?>? = null,
    marks: List<Double>? = null,
) {
    val grid = colors.line
    val shade = colors.sleep.copy(alpha = 0.12f)
    val labels = colors.muted
    val pickLine = colors.muted
    val measurer = rememberTextMeasurer()
    val tiny = Type.tiny
    Canvas(modifier.semantics { contentDescription = "Readings through the day" }) {
        val axis = 28.dp.toPx()
        val plotW = size.width - axis
        nights.forEach { n -> drawRoundRect(shade, Offset(n.start * plotW, 0f), Size((n.endInclusive - n.start) * plotW, size.height), CornerRadius(6.dp.toPx())) }
        fun y(v: Double) = (size.height * (1 - (v.coerceIn(low, high) - low) / (high - low))).toFloat()
        val lines = marks ?: (0..3).map { k -> high - (high - low) * k / 3 }
        lines.forEach { v ->
            val ly = y(v)
            drawLine(grid, Offset(0f, ly), Offset(plotW, ly), 1f, pathEffect = if (v == low) null else PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
            val layout = measurer.measure(v.toLong().toString(), tiny.copy(color = labels))
            drawText(layout, topLeft = Offset(size.width - layout.size.width, (ly - layout.size.height / 2f).coerceIn(0f, size.height - layout.size.height)))
        }
        val slot = plotW / ranges.size.coerceAtLeast(1)
        val w = (slot * 0.55f).coerceIn(2.dp.toPx(), 8.dp.toPx())
        if (selected != null) {
            val cx = selected * slot + slot / 2
            drawLine(pickLine, Offset(cx, 0f), Offset(cx, size.height), 1.dp.toPx())
        }
        ranges.forEachIndexed { i, r ->
            if (r == null) return@forEachIndexed
            val x = i * slot + (slot - w) / 2
            val top = y(r.second)
            val tint = tints?.getOrNull(i) ?: color
            drawRoundRect(if (selected != null && i != selected) tint.copy(alpha = 0.35f) else tint, Offset(x, top), Size(w, (y(r.first) - top).coerceAtLeast(w)), CornerRadius(w / 2))
        }
    }
}
