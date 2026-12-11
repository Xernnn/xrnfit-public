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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.StepTier
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

// The master tier's look, drawn by hand: glossy black with a sheen across it and small four-point
// white sparks on it. Nothing moves, as no other tier does.

/** The master tier's colours, from the palette: the black, its sheen, the rim that keeps it apart from a dark card. */
class Gloss(val black: Color, val sheen: Color, val rim: Color)

@Composable
fun gloss(): Gloss = Gloss(colors.master, colors.masterSheen, colors.masterRim)

/** A four-point star of [r] at [c]: four thin points, pinched in between, with a soft glow under it. */
fun DrawScope.spark(c: Offset, r: Float, alpha: Float = 1f) {
    if (r <= 0f) return
    drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.45f * alpha), Color.Transparent), c, r * 1.1f), r * 1.1f, c)
    val pinch = r * 0.2f
    val p = Path().apply {
        moveTo(c.x, c.y - r)
        quadraticTo(c.x + pinch * 0.35f, c.y - pinch * 0.35f, c.x + r, c.y)
        quadraticTo(c.x + pinch * 0.35f, c.y + pinch * 0.35f, c.x, c.y + r)
        quadraticTo(c.x - pinch * 0.35f, c.y + pinch * 0.35f, c.x - r, c.y)
        quadraticTo(c.x - pinch * 0.35f, c.y - pinch * 0.35f, c.x, c.y - r)
        close()
    }
    drawPath(p, Color.White.copy(alpha = alpha))
}

/** The glossy fill for a box from [from] to [to]: black, a narrow sheen near the top, then black on. */
private fun glossBrush(g: Gloss, from: Offset, to: Offset): Brush = Brush.linearGradient(
    0f to lerp(g.black, g.sheen, 0.35f), 0.22f to g.sheen, 0.42f to g.black, 1f to g.black,
    start = from, end = to,
)

/**
 * A master bar: glossy black with a thin rim, and a spark or two near its top (only when the bar is
 * tall enough to hold one). [alpha] fades it as a faded bar of any other tier.
 */
fun DrawScope.masterBar(g: Gloss, topLeft: Offset, size: Size, corner: CornerRadius, alpha: Float = 1f) {
    drawRoundRect(g.rim, topLeft, size, corner, alpha = alpha)
    val inset = min(1.dp.toPx(), size.width / 4)
    val inner = Size((size.width - inset * 2).coerceAtLeast(0f), (size.height - inset * 2).coerceAtLeast(0f))
    val innerTop = Offset(topLeft.x + inset, topLeft.y + inset)
    drawRoundRect(
        glossBrush(g, innerTop, Offset(innerTop.x + inner.width, innerTop.y + min(inner.height, inner.width * 4))),
        innerTop, inner, CornerRadius((corner.x - inset).coerceAtLeast(0f), (corner.y - inset).coerceAtLeast(0f)), alpha = alpha,
    )
    val r = (size.width * 0.42f).coerceIn(1.5.dp.toPx(), 5.dp.toPx())
    if (size.height >= r * 3) spark(Offset(topLeft.x + size.width * 0.62f, topLeft.y + r * 1.4f), r, alpha)
    if (size.height >= r * 9) spark(Offset(topLeft.x + size.width * 0.36f, topLeft.y + size.height * 0.5f), r * 0.6f, alpha)
}

/**
 * A master ring of stroke [w] round [center] at radius [radius], from [start] degrees for [sweep]:
 * a rim, the glossy black inside it with two sheens round the circle, and sparks along it.
 */
fun DrawScope.masterArc(g: Gloss, center: Offset, radius: Float, w: Float, start: Float, sweep: Float, lighter: Boolean = false) {
    val topLeft = Offset(center.x - radius, center.y - radius)
    val box = Size(radius * 2, radius * 2)
    val round = sweep < 360f
    val cap = if (round) androidx.compose.ui.graphics.StrokeCap.Round else androidx.compose.ui.graphics.StrokeCap.Butt
    drawArc(g.rim, start, sweep, false, topLeft, box, style = Stroke(w, cap = cap))
    val black = if (lighter) lerp(g.black, g.sheen, 0.3f) else g.black
    val sheen = Brush.sweepGradient(
        0f to black, 0.12f to g.sheen, 0.26f to black, 0.6f to black, 0.7f to lerp(black, g.sheen, 0.7f), 0.82f to black, 1f to black,
        center = center,
    )
    drawArc(sheen, start, sweep, false, topLeft, box, style = Stroke((w - 2.dp.toPx()).coerceAtLeast(w * 0.5f), cap = cap))
    // Sparks at fixed places round the ring, only where the arc runs.
    val big = (w * 0.34f).coerceAtMost(7.dp.toPx())
    listOf(-58f to big, 22f to big * 0.55f, 96f to big * 0.8f, 168f to big * 0.45f, 214f to big, 300f to big * 0.6f).forEach { (deg, r) ->
        val along = Math.floorMod((deg - start).toInt(), 360).toFloat()
        if (along > sweep) return@forEach
        val a = Math.toRadians(deg.toDouble())
        spark(Offset(center.x + radius * cos(a).toFloat(), center.y + radius * sin(a).toFloat()), r)
    }
}

/** A tier's short name on screen: "Master", "Gold"; a day under the goal is "None". */
fun tierLabel(tier: StepTier): String = com.xern.xrnfit.data.tierWord(tier)

/**
 * A tier's medal: a coin in its metal with a light from the top left, master glossy black with
 * sparks, and a day under the goal an empty ring. [dim] for the period before, drawn in grey.
 */
@Composable
fun Medal(tier: StepTier, modifier: Modifier = Modifier, dim: Boolean = false) {
    val c = tierColor(tier)
    val g = gloss()
    val faint = colors.faint
    val muted = colors.muted
    Canvas(modifier.semantics { contentDescription = tierLabel(tier) }) {
        val r = size.minDimension / 2
        val o = Offset(size.width / 2, size.height / 2)
        val light = Offset(o.x - r * 0.45f, o.y - r * 0.5f)
        when {
            tier == StepTier.UNDER -> drawCircle(faint, r - 1.dp.toPx(), o, style = Stroke(1.5.dp.toPx()))
            dim -> {
                drawCircle(Brush.radialGradient(listOf(lerp(muted, Color.White, 0.25f), muted), light, r * 1.6f), r, o, alpha = 0.55f)
                drawCircle(lerp(muted, Color.Black, 0.2f), r - 0.75.dp.toPx(), o, style = Stroke(1.5.dp.toPx()), alpha = 0.55f)
                if (tier == StepTier.MASTER) spark(Offset(o.x + r * 0.22f, o.y - r * 0.24f), r * 0.42f, 0.7f)
            }
            tier == StepTier.MASTER -> {
                drawCircle(g.rim, r, o)
                drawCircle(Brush.radialGradient(listOf(g.sheen, g.black, g.black), light, r * 1.5f), r - 1.dp.toPx(), o)
                spark(Offset(o.x + r * 0.22f, o.y - r * 0.24f), r * 0.5f)
                spark(Offset(o.x - r * 0.36f, o.y + r * 0.34f), r * 0.24f)
                spark(Offset(o.x + r * 0.42f, o.y + r * 0.42f), r * 0.15f)
            }
            else -> {
                drawCircle(Brush.radialGradient(listOf(lerp(c, Color.White, 0.55f), c, lerp(c, Color.Black, 0.28f)), light, r * 1.7f), r, o)
                drawCircle(lerp(c, Color.Black, 0.22f), r - 0.75.dp.toPx(), o, style = Stroke(1.5.dp.toPx()))
                drawCircle(lerp(c, Color.White, 0.35f).copy(alpha = 0.7f), r * 0.66f, o, style = Stroke(1.dp.toPx()))
            }
        }
    }
}
