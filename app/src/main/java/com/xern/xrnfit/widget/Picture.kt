package com.xern.xrnfit.widget

import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.xern.xrnfit.data.StepTier
import com.xern.xrnfit.data.count
import com.xern.xrnfit.data.dayLetterOf
import com.xern.xrnfit.data.stepTier
import com.xern.xrnfit.data.toNextTier
import com.xern.xrnfit.ui.Palette
import com.xern.xrnfit.ui.dayRing
import com.xern.xrnfit.ui.garnet
import com.xern.xrnfit.ui.heroRing
import com.xern.xrnfit.ui.masterBar
import com.xern.xrnfit.ui.medal
import com.xern.xrnfit.ui.tier
import java.time.LocalDate

/** Draws [block] into a new bitmap of [width] × [height] px. */
fun drawBitmap(width: Int, height: Int, density: Float, block: DrawScope.() -> Unit): Bitmap {
    val image = ImageBitmap(width.coerceAtLeast(1), height.coerceAtLeast(1))
    CanvasDrawScope().draw(Density(density), LayoutDirection.Ltr, Canvas(image), Size(image.width.toFloat(), image.height.toFloat()), block)
    return image.asAndroidBitmap()
}

/** MiSans, as the app's pages use it: bold for figures, regular for the line under them. */
class Faces(val bold: Typeface, val regular: Typeface)

/** What a widget shows today: the day's steps against the goal, and this week, Monday to Sunday (days to come null). */
class Today(val steps: Double?, val goal: Int, val monday: LocalDate, val week: List<Double?>, val today: LocalDate)

/**
 * The four widgets. Each draws only what goes on the card: the card itself is the widget's own
 * background (the layout's), so it fills the home screen's cell whatever size the picture ends up.
 */
enum class Look(val wide: Boolean) {
    /** The day's ring filling the card, the count inside it. */
    RING(false),

    /** Today's medal and count on top, the week's bars under them. */
    COUNT(false),

    /** [RING] at the card's full height, the week's bars beside it. */
    RING_WEEK(true),

    /** Today's medal and a large count on top, the week's rings large across the card. */
    COUNT_WEEK(true),
    ;

    fun draw(scope: DrawScope, p: Palette, faces: Faces, t: Today) = with(scope) {
        when (this@Look) {
            RING -> ring(p, faces, t.steps, t.goal)
            COUNT -> countAndBars(p, faces, t)
            RING_WEEK -> ringAndBars(p, faces, t)
            COUNT_WEEK -> countAndRings(p, faces, t)
        }
    }
}

/** The card the layout puts behind a widget, drawn for the previews and the widget list's pictures. */
fun DrawScope.widgetCard(p: Palette) = drawRoundRect(p.card, cornerRadius = CornerRadius(size.minDimension * 0.11f))

/** A figure's ink outside a composition: master's readable ruby for text. */
private fun Palette.ink(tier: StepTier) = if (tier == StepTier.MASTER) masterInk else tier(tier)

/** Draws [block] in the [w] × [h] box at [left], [top], as if that box were the whole scope. */
private inline fun DrawScope.inBox(left: Float, top: Float, w: Float, h: Float, block: DrawScope.() -> Unit) =
    inset(left, top, size.width - left - w, size.height - top - h, block)

private fun DrawScope.text(s: String, x: Float, baseline: Float, paint: Paint) = drawIntoCanvas { it.nativeCanvas.drawText(s, x, baseline, paint) }

private fun paint(face: Typeface, size: Float, color: Int, align: Paint.Align) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    typeface = face
    textSize = size
    this.color = color
    textAlign = align
    fontFeatureSettings = "tnum"
}

/** The count at [x] (by [align]) on [baseline], in the day's colour; master's in its gradient across the figure. */
private fun DrawScope.countAt(p: Palette, faces: Faces, steps: Double?, goal: Int, x: Float, baseline: Float, big: Float, align: Paint.Align) {
    val tier = stepTier(steps, goal)
    val shown = count(steps ?: 0.0)
    val figure = paint(faces.bold, big, p.ink(tier).toArgb(), align)
    if (tier == StepTier.MASTER) {
        val w = figure.measureText(shown)
        val from = when (align) {
            Paint.Align.LEFT -> x
            Paint.Align.CENTER -> x - w / 2
            else -> x - w
        }
        figure.shader = LinearGradient(from, 0f, from + w, 0f, p.masterText.map { it.toArgb() }.toIntArray(), null, Shader.TileMode.CLAMP)
    }
    text(shown, x, baseline, figure)
}

/** What [nextAt] says: "1,840 to" before the next medal, or the times of the goal once at the top. */
private fun nextSaid(steps: Double?, goal: Int): String {
    val next = toNextTier(steps, goal) ?: return String.format(java.util.Locale.ENGLISH, "%.1f×", (steps ?: 0.0) / goal.coerceAtLeast(1))
    return "${count(next.steps.toDouble())} to"
}

/** How wide [nextAt]'s line is at [small]. */
private fun nextWidth(faces: Faces, steps: Double?, goal: Int, small: Float): Float {
    val line = paint(faces.regular, small, 0, Paint.Align.LEFT).measureText(nextSaid(steps, goal))
    return if (toNextTier(steps, goal) != null) line + small * 1.45f else line
}

/** "1,840 to" and the next medal, from [x] or centred on it ([align]), on [baseline]. */
private fun DrawScope.nextAt(p: Palette, faces: Faces, steps: Double?, goal: Int, x: Float, baseline: Float, small: Float, align: Paint.Align) {
    val next = toNextTier(steps, goal)
    val line = paint(faces.regular, small, p.muted.toArgb(), Paint.Align.LEFT)
    val wide = nextWidth(faces, steps, goal, small)
    val left = if (align == Paint.Align.CENTER) x - wide / 2 else x
    text(nextSaid(steps, goal), left, baseline, line)
    if (next != null) {
        val m = small * 1.1f
        inBox(left + wide - m, baseline - small * 0.36f - m / 2, m, m) { medal(p, next.tier) }
    }
}

/** The day's big ring filling this scope's square, the count large inside it and the way to the next colour. */
private fun DrawScope.ring(p: Palette, faces: Faces, steps: Double?, goal: Int) {
    val s = size.minDimension
    inBox((size.width - s) / 2, (size.height - s) / 2, s, s) { heroRing(p, steps, goal, s * 0.082f) }
    val c = Offset(size.width / 2, size.height / 2)
    countAt(p, faces, steps, goal, c.x, c.y + s * 0.045f, s * 0.165f, Paint.Align.CENTER)
    nextAt(p, faces, steps, goal, c.x, c.y + s * 0.165f, s * 0.072f, Paint.Align.CENTER)
}

/** The week's bars in their colours, Monday on the left, between [l] and [r], [top] to [bottom], the letters under. */
private fun DrawScope.weekBars(p: Palette, faces: Faces, t: Today, l: Float, r: Float, top: Float, bottom: Float, letter: Float) {
    val slot = (r - l) / 7
    val bar = slot * 0.5f
    val most = (t.week.filterNotNull() + t.goal.toDouble()).max()
    val plot = bottom - top
    val ink = paint(faces.regular, letter, p.muted.toArgb(), Paint.Align.CENTER)
    for (i in 0 until 7) {
        val day = t.monday.plusDays(i.toLong())
        val v = if (day > t.today) null else t.week.getOrNull(i)
        val x = l + slot * i + (slot - bar) / 2
        val tier = stepTier(v, t.goal)
        when {
            v == null || v <= 0 -> drawRoundRect(p.card2, Offset(x, bottom - bar), Size(bar, bar), CornerRadius(bar / 2))
            tier == StepTier.MASTER -> {
                val h = (v / most * plot).toFloat().coerceAtLeast(bar)
                masterBar(p.garnet, Offset(x, bottom - h), Size(bar, h), CornerRadius(bar / 2))
            }
            else -> {
                val h = (v / most * plot).toFloat().coerceAtLeast(bar)
                val color = if (tier == StepTier.UNDER) p.tier(tier).copy(alpha = 0.55f) else p.tier(tier)
                drawRoundRect(color, Offset(x, bottom - h), Size(bar, h), CornerRadius(bar / 2))
            }
        }
        ink.color = (if (day == t.today) p.text else if (day > t.today) p.faint else p.muted).toArgb()
        ink.typeface = if (day == t.today) faces.bold else faces.regular
        text(dayLetterOf(day), l + slot * i + slot / 2, bottom + letter * 1.45f, ink)
    }
}

/** The week's day rings across [l]..[r] from [top], today's on a lighter patch, the letters under. */
private fun DrawScope.weekRings(p: Palette, faces: Faces, t: Today, l: Float, r: Float, top: Float, ring: Float, letter: Float) {
    val col = (r - l) / 7
    val ink = paint(faces.regular, letter, p.muted.toArgb(), Paint.Align.CENTER)
    for (i in 0 until 7) {
        val day = t.monday.plusDays(i.toLong())
        val future = day > t.today
        val cx = l + col * i + col / 2
        if (day == t.today) {
            drawRoundRect(p.card2, Offset(cx - col * 0.47f, top - ring * 0.14f), Size(col * 0.94f, ring * 1.28f + letter * 1.5f), CornerRadius(ring * 0.3f))
        }
        inBox(cx - ring / 2, top, ring, ring) { dayRing(p, if (future) null else t.week.getOrNull(i), t.goal, ring * 0.1f, future) }
        ink.color = (if (day == t.today) p.text else if (future) p.faint else p.muted).toArgb()
        ink.typeface = if (day == t.today) faces.bold else faces.regular
        text(dayLetterOf(day), cx, top + ring + letter * 1.3f, ink)
    }
}

/** Small: today's medal and count on top, the week's bars under them. */
private fun DrawScope.countAndBars(p: Palette, faces: Faces, t: Today) {
    val s = size.minDimension
    val pad = s * 0.085f
    val left = (size.width - s) / 2
    val m = s * 0.15f
    inBox(left + pad, pad + s * 0.02f, m, m) { medal(p, stepTier(t.steps, t.goal)) }
    countAt(p, faces, t.steps, t.goal, left + pad + m + s * 0.045f, pad + s * 0.02f + m * 0.88f, s * 0.175f, Paint.Align.LEFT)
    nextAt(p, faces, t.steps, t.goal, left + pad + m + s * 0.05f, pad + m + s * 0.115f, s * 0.07f, Paint.Align.LEFT)
    weekBars(p, faces, t, pad * 0.7f, size.width - pad * 0.7f, size.height * 0.47f, size.height * 0.8f, s * 0.068f)
}

/** Wide: the ring at the card's full height on the left, the week's bars beside it. */
private fun DrawScope.ringAndBars(p: Palette, faces: Faces, t: Today) {
    val h = size.height
    inset(0f, 0f, (size.width - h).coerceAtLeast(0f), 0f) { ring(p, faces, t.steps, t.goal) }
    weekBars(p, faces, t, h * 0.98f, size.width - h * 0.07f, h * 0.13f, h * 0.76f, h * 0.068f)
}

/** Wide: today's medal and a large count on top with the way to the next colour, the week's rings large under them. */
private fun DrawScope.countAndRings(p: Palette, faces: Faces, t: Today) {
    val h = size.height
    val w = size.width
    val pad = h * 0.08f
    val m = h * 0.23f
    inBox(pad, pad, m, m) { medal(p, stepTier(t.steps, t.goal)) }
    val baseline = pad + m * 0.88f
    countAt(p, faces, t.steps, t.goal, pad + m + h * 0.06f, baseline, h * 0.26f, Paint.Align.LEFT)
    val small = h * 0.08f
    nextAt(p, faces, t.steps, t.goal, w - pad - nextWidth(faces, t.steps, t.goal, small), baseline, small, Paint.Align.LEFT)
    val letter = h * 0.068f
    val ring = minOf((w - 1.2f * pad) / 7 * 0.84f, h * 0.36f)
    // The rings and their letters, centred in what is left under the count.
    val block = ring + letter * 1.3f
    val from = pad + m + h * 0.04f
    weekRings(p, faces, t, pad * 0.6f, w - pad * 0.6f, from + (h - pad * 0.7f - from - block) / 2, ring, letter)
}
