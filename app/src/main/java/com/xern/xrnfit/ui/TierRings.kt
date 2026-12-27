package com.xern.xrnfit.ui

import android.graphics.BlurMaskFilter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.MASTER_TIMES
import com.xern.xrnfit.data.StepTier
import com.xern.xrnfit.data.lapsOf
import com.xern.xrnfit.data.stepTier
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

// The steps rings. The day's big ring: an engraved track, the laps at full width with a soft glow
// under them, a rim from the goal on, and dots then stars round it the higher the tier. A day's
// small ring: the goal ring, and one thin ring outside it filling from the goal to master's 3×.

/** The big ring's glow by tier ([StepTier.ordinal]): its alpha, and its blur as a share of the stroke. */
private val HERO_GLOW = listOf(0f, 0.2f, 0.26f, 0.34f, 0.42f, 0.5f)
private val HERO_BLUR = listOf(0f, 0.2f, 0.26f, 0.35f, 0.42f, 0.52f)

/** A small ring's glow, fainter, so a week of them doesn't blur together. */
private val DAY_GLOW = listOf(0f, 0.08f, 0.1f, 0.13f, 0.16f, 0.2f)

/** How many marks ring the big ring by tier, and whether they are stars (else dots). */
private fun marksOf(tier: StepTier): Pair<Int, Boolean> = when (tier) {
    StepTier.SILVER -> 4 to false
    StepTier.GOLD -> 8 to false
    StepTier.DIAMOND -> 12 to true
    StepTier.MASTER -> 16 to true
    else -> 0 to false
}

/** A blurred stroke under an arc, from 12 o'clock for [sweep] degrees, in [color] or the garnet. */
private fun DrawScope.glow(g: Garnet, color: Color, c: Offset, r: Float, w: Float, sweep: Float, alpha: Float, blur: Float) {
    if (alpha <= 0f || blur <= 0f || sweep <= 0f) return
    drawIntoCanvas { canvas ->
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = w
            strokeCap = if (sweep < 360f) android.graphics.Paint.Cap.ROUND else android.graphics.Paint.Cap.BUTT
            maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
            if (color == g.base) {
                shader = android.graphics.SweepGradient(c.x, c.y, g.stops.map { it.toArgb() }.toIntArray(), null)
            } else {
                this.color = color.toArgb()
            }
            this.alpha = (alpha * 255).toInt().coerceIn(0, 255)
        }
        canvas.nativeCanvas.drawArc(c.x - r, c.y - r, c.x + r, c.y + r, -90f, sweep.coerceAtMost(360f), false, paint)
    }
}

/**
 * A ring of [progress] goals round [c]: past 100% it keeps going round, as Google Fit's do, the lap
 * a shade lighter over the full ring with a shadow under its head so the two can be told apart.
 */
private fun DrawScope.laps(g: Garnet, color: Color, c: Offset, r: Float, w: Float, progress: Float, shadow: Float) {
    val topLeft = Offset(c.x - r, c.y - r)
    val box = Size(r * 2, r * 2)
    val brush = ringBrush(g, color, c)
    val laps = lapsOf(progress.toDouble())
    if (laps.laps == 0) {
        val sweep = 360f * laps.rest
        if (sweep > 0f) drawArc(brush, -90f, max(sweep, 1f), false, topLeft, box, style = Stroke(w, cap = StrokeCap.Round))
        return
    }
    drawArc(brush, 0f, 360f, false, topLeft, box, style = Stroke(w))
    val sweep = 360f * laps.rest
    if (sweep <= 0.5f) return
    val head = Math.toRadians(-90.0 + max(sweep, 4f))
    val ahead = Math.toRadians(-90.0 + max(sweep, 4f) + 6)
    val shadowAt = Offset(c.x + (r * cos(ahead)).toFloat(), c.y + (r * sin(ahead)).toFloat())
    drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = shadow), Color.Transparent), shadowAt, w * 0.95f), w * 0.95f, shadowAt)
    val lap = ringBrush(g, color, c, lighter = 0.22f)
    drawArc(lap, -90f, sweep, false, topLeft, box, style = Stroke(w, cap = StrokeCap.Round))
    val headAt = Offset(c.x + (r * cos(head)).toFloat(), c.y + (r * sin(head)).toFloat())
    drawCircle(if (color == g.base) garnetAt(g, (-90f + max(sweep, 4f))).let { lerp(it, Color.White, 0.22f) } else lerp(color, Color.White, 0.22f), w / 2, headAt)
}

/**
 * The day's big steps ring, [steps] against [goal] in its tier's colour, [stroke] wide. The ring
 * itself sits inside the box with room round it for the rim and the marks; [content] goes in the middle.
 */
@Composable
fun HeroRing(steps: Double?, goal: Int, modifier: Modifier = Modifier, stroke: Dp = 18.dp, label: String = "Steps", content: @Composable BoxScope.() -> Unit = {}) {
    val p = colors
    Box(modifier, Alignment.Center) {
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = label }) { heroRing(p, steps, goal, stroke.toPx()) }
        content()
    }
}

/** [HeroRing]'s drawing, filling this scope, with [p]'s colours and a stroke [w] px wide. */
fun DrawScope.heroRing(p: Palette, steps: Double?, goal: Int, w: Float) {
    val tier = stepTier(steps, goal)
    val color = p.tier(tier)
    val g = p.garnet
    val dark = p.dark
    val progress = ((steps ?: 0.0) / goal.coerceAtLeast(1)).toFloat()
    val c = Offset(size.width / 2, size.height / 2)
    val r = size.minDimension / 2 - w / 2 - w * 1.22f - 1.dp.toPx()
    val base = if (color == g.base) g.base else color
    // The engraved track: the colour sunk into the card, a fine line at each edge.
    drawCircle(lerp(base, p.card, if (dark) 0.82f else 0.86f), r, c, style = Stroke(w))
    val edge = if (dark) lerp(base, Color.White, 0.25f) else lerp(base, Color.Black, 0.1f)
    val hair = 1.dp.toPx()
    drawCircle(edge, r + w / 2 - hair / 2, c, alpha = 0.35f, style = Stroke(hair))
    drawCircle(edge, r - w / 2 + hair / 2, c, alpha = 0.35f, style = Stroke(hair))
    val sweep = if (progress >= 1f) 360f else 360f * progress
    val i = tier.ordinal
    glow(g, color, c, r, w * 1.5f, sweep, HERO_GLOW[i] * (if (dark) 1f else 0.7f), HERO_BLUR[i] * w)
    laps(g, color, c, r, w, progress, if (dark) 0.55f else 0.3f)
    if (tier >= StepTier.BRONZE) {
        drawCircle(ringBrush(g, color, c), r + w / 2 + w * 0.35f, c, alpha = 0.85f, style = Stroke(w * 0.15f))
    }
    val (n, stars) = marksOf(tier)
    val at = r + w / 2 + w * 0.95f
    repeat(n) { k ->
        val deg = -90f + (k + 0.5f) * 360f / n
        val a = Math.toRadians(deg.toDouble())
        val pt = Offset(c.x + at * cos(a).toFloat(), c.y + at * sin(a).toFloat())
        val ink = if (color == g.base) garnetAt(g, deg) else color
        if (stars) star(pt, w * 0.27f, ink) else drawCircle(ink, w * 0.12f, pt)
    }
}

/**
 * A day's small steps ring: the goal ring in the day's tier colour, and past the goal one thin ring
 * outside it that fills from the goal to three times it (master's), with a faint glow. A day still to
 * come, or one without steps, is a flat faint ring. [content] goes in the middle, such as the date.
 */
@Composable
fun DayRing(steps: Double?, goal: Int, modifier: Modifier = Modifier, stroke: Dp = 3.5.dp, future: Boolean = false, content: @Composable BoxScope.() -> Unit = {}) {
    val p = colors
    val share = if (future) 0f else ((steps ?: 0.0) / goal.coerceAtLeast(1)).toFloat()
    Box(modifier, Alignment.Center) {
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = "${(share * 100).toInt()} percent of the goal" }) {
            dayRing(p, steps, goal, stroke.toPx(), future)
        }
        content()
    }
}

/** [DayRing]'s drawing, filling this scope, with [p]'s colours and a goal ring [w] px wide. */
fun DrawScope.dayRing(p: Palette, steps: Double?, goal: Int, w: Float, future: Boolean = false, empty: Color = if (future) p.card2 else p.line) {
    val tier = stepTier(steps, goal)
    val color = p.tier(tier)
    val g = p.garnet
    val share = if (future) 0f else ((steps ?: 0.0) / goal.coerceAtLeast(1)).toFloat()
    val ow = max(w * 0.5f, 1.5.dp.toPx())
    val gap = w * 0.4f
    val c = Offset(size.width / 2, size.height / 2)
    val ro = size.minDimension / 2 - ow / 2
    val r = ro - ow / 2 - gap - w / 2
    if (share <= 0f) {
        drawCircle(empty, r, c, style = Stroke(w))
        return
    }
    val base = if (color == g.base) g.base else color
    drawCircle(base.copy(alpha = 0.18f), r, c, style = Stroke(w))
    val inner = 360f * share.coerceAtMost(1f)
    glow(g, color, c, r, w * 1.5f, inner, DAY_GLOW[tier.ordinal], w * 0.8f)
    val brush = ringBrush(g, color, c)
    val box = Size(r * 2, r * 2)
    val topLeft = Offset(c.x - r, c.y - r)
    if (share >= 1f) drawArc(brush, 0f, 360f, false, topLeft, box, style = Stroke(w))
    else drawArc(brush, -90f, max(inner, 1f), false, topLeft, box, style = Stroke(w, cap = StrokeCap.Round))
    if (share >= 1f) {
        drawCircle(base.copy(alpha = 0.18f), ro, c, style = Stroke(ow))
        val past = ((share - 1f) / (MASTER_TIMES.toFloat() - 1f)).coerceIn(0f, 1f) * 360f
        val obox = Size(ro * 2, ro * 2)
        val otl = Offset(c.x - ro, c.y - ro)
        if (past >= 360f) drawArc(brush, 0f, 360f, false, otl, obox, style = Stroke(ow))
        else if (past > 0f) drawArc(brush, -90f, max(past, 1f), false, otl, obox, style = Stroke(ow, cap = StrokeCap.Round))
    }
}
