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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.StepTier

// The master tier's look: garnet, a gradient from ruby into deep magenta, drawn round a ring, up a
// bar or across a medal. Nothing moves, as no other tier does.

/** The garnet's stops round a ring ([Palette.masterStops]), and its ruby, which stands for it as a colour. */
class Garnet(val base: Color, val stops: List<Color>)

@Composable
fun garnet(): Garnet = colors.garnet

/** [this] palette's garnet. */
val Palette.garnet: Garnet get() = Garnet(master, masterStops)

/** The garnet round [center], the seam at 3 o'clock where the last stop meets the first. */
fun garnetBrush(g: Garnet, center: Offset, lighter: Float = 0f): Brush =
    Brush.sweepGradient(g.stops.map { if (lighter > 0f) lerp(it, Color.White, lighter) else it }, center)

/** [color] as a brush, or the garnet round [center] when [color] is master's. */
fun ringBrush(g: Garnet, color: Color, center: Offset, lighter: Float = 0f): Brush =
    if (color == g.base) garnetBrush(g, center, lighter) else SolidColor(if (lighter > 0f) lerp(color, Color.White, lighter) else color)

/** The garnet's colour at [degrees] round a ring (0 at 3 o'clock, clockwise), for a mark drawn on it. */
fun garnetAt(g: Garnet, degrees: Float): Color {
    val t = (((degrees % 360f) + 360f) % 360f) / 360f * (g.stops.size - 1)
    val i = t.toInt().coerceAtMost(g.stops.size - 2)
    return lerp(g.stops[i], g.stops[i + 1], t - i)
}

/** A four-point star of [r] at [c]: four thin points, pinched in between. */
fun DrawScope.star(c: Offset, r: Float, color: Color, alpha: Float = 1f) {
    if (r <= 0f) return
    val pinch = r * 0.2f * 0.35f
    val p = Path().apply {
        moveTo(c.x, c.y - r)
        quadraticTo(c.x + pinch, c.y - pinch, c.x + r, c.y)
        quadraticTo(c.x + pinch, c.y + pinch, c.x, c.y + r)
        quadraticTo(c.x - pinch, c.y + pinch, c.x - r, c.y)
        quadraticTo(c.x - pinch, c.y - pinch, c.x, c.y - r)
        close()
    }
    drawPath(p, color, alpha = alpha)
}

/** A master bar: the garnet from its top down. [alpha] fades it as a faded bar of any other tier. */
fun DrawScope.masterBar(g: Garnet, topLeft: Offset, size: Size, corner: CornerRadius, alpha: Float = 1f) {
    drawRoundRect(
        Brush.verticalGradient(g.stops.take(5), startY = topLeft.y, endY = topLeft.y + size.height.coerceAtLeast(1f)),
        topLeft, size, corner, alpha = alpha,
    )
}

/** What a medal says to a screen reader: the goals its tier starts at ("2× goal"), never a name. */
fun tierLabel(tier: StepTier): String = com.xern.xrnfit.data.tierTimes(tier)

/**
 * A tier's medal: a coin in its metal with a light from the top left, master's in garnet, and a day
 * under the goal an empty ring. [dim] for the period before, drawn in grey.
 */
@Composable
fun Medal(tier: StepTier, modifier: Modifier = Modifier, dim: Boolean = false) {
    val p = colors
    Canvas(modifier.semantics { contentDescription = tierLabel(tier) }) { medal(p, tier, dim) }
}

/** [Medal], drawn to fill this scope with [p]'s colours. */
fun DrawScope.medal(p: Palette, tier: StepTier, dim: Boolean = false) {
    val c = p.tier(tier)
    val g = p.garnet
    val r = size.minDimension / 2
    val o = Offset(size.width / 2, size.height / 2)
    val light = Offset(o.x - r * 0.45f, o.y - r * 0.5f)
    when {
        tier == StepTier.UNDER -> drawCircle(p.faint, r - 1.dp.toPx(), o, style = Stroke(1.5.dp.toPx()))
        dim -> {
            drawCircle(Brush.radialGradient(listOf(lerp(p.muted, Color.White, 0.25f), p.muted), light, r * 1.6f), r, o, alpha = 0.55f)
            drawCircle(lerp(p.muted, Color.Black, 0.2f), r - 0.75.dp.toPx(), o, style = Stroke(1.5.dp.toPx()), alpha = 0.55f)
        }
        tier == StepTier.MASTER -> {
            drawCircle(garnetBrush(g, o), r, o)
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.6f), Color.Transparent), light, r), r, o)
            drawCircle(lerp(g.base, Color.Black, 0.25f), r - 0.75.dp.toPx(), o, style = Stroke(1.5.dp.toPx()))
        }
        else -> {
            drawCircle(Brush.radialGradient(listOf(lerp(c, Color.White, 0.55f), c, lerp(c, Color.Black, 0.28f)), light, r * 1.7f), r, o)
            drawCircle(lerp(c, Color.Black, 0.22f), r - 0.75.dp.toPx(), o, style = Stroke(1.5.dp.toPx()))
            drawCircle(lerp(c, Color.White, 0.35f).copy(alpha = 0.7f), r * 0.66f, o, style = Stroke(1.dp.toPx()))
        }
    }
}
