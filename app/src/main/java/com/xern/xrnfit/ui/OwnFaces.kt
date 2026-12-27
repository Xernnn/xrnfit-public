package com.xern.xrnfit.ui

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.res.ResourcesCompat
import com.xern.xrnfit.R
import com.xern.xrnfit.data.StepTier
import com.xern.xrnfit.data.stepTier
import com.xern.xrnfit.data.timesOf
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToLong

/**
 * xrnfit's own watch faces, drawn here as tools/watchface/make_faces.py draws them for the watch,
 * so the Watch page shows each with today's figures. The watch knows them by their ids, which the
 * tool writes into each face file.
 */
enum class OwnFace(val id: String) {
    EDGE("167219101"),
    CARDS("167219102"),
    LADDER("167219103"),
    STACK("167219104"),
    ;

    companion object {
        fun of(id: String): OwnFace? = entries.firstOrNull { it.id == id }
    }
}

/** What a face shows: the time, the date, today's steps against the goal, and what the watch measures. */
data class FaceNow(
    val time: LocalDateTime,
    val steps: Double,
    val goal: Int,
    val battery: Int? = null,
    val heart: Int? = null,
    val sleep: Int? = null,
)

/** The fonts and icons the faces draw with. */
class FaceInk(val bold: Typeface, val semi: Typeface, val medium: Typeface, val heart: Painter, val moon: Painter)

@Composable
fun faceInk(): FaceInk {
    val c = LocalContext.current
    fun font(id: Int, or: Typeface) = runCatching { ResourcesCompat.getFont(c, id) }.getOrNull() ?: or
    return FaceInk(
        font(R.font.misans_bold, Typeface.DEFAULT_BOLD),
        font(R.font.misans_semibold, Typeface.DEFAULT_BOLD),
        font(R.font.misans_medium, Typeface.DEFAULT),
        rememberVectorPainter(Icons.Filled.Favorite),
        rememberVectorPainter(Icons.Filled.Bedtime),
    )
}

/** The watch's screen in this scope's size: 320 × 385 pixels with 80-pixel corners. */
const val FACE_W = 320f
const val FACE_H = 385f
private const val CORNER = 80f

/** [face] as the watch shows it at [now], filling this scope (which should have the screen's shape). */
fun DrawScope.drawFace(face: OwnFace, k: FaceInk, now: FaceNow) {
    val p = paletteOf(dark = true)
    val u = size.width / FACE_W
    val shape = Path().apply { addRoundRect(RoundRect(Rect(0f, 0f, size.width, size.height), CornerRadius(CORNER * u))) }
    drawPath(shape, Color.Black)
    clipPath(shape) {
        val f = Faces(p, k, u, now)
        when (face) {
            OwnFace.EDGE -> f.edge(this)
            OwnFace.CARDS -> f.cards(this)
            OwnFace.LADDER -> f.ladder(this)
            OwnFace.STACK -> f.stack(this)
        }
    }
}

/** Where today stands: under the goal a blue share; from the goal on that colour, the next one filling over it; garnet at 3×. */
private class Lap(steps: Double, goal: Int) {
    val times = steps / goal.coerceAtLeast(1)
    val tier = stepTier(steps, goal)
    val next = StepTier.entries.getOrNull(tier.ordinal + 1)?.takeIf { tier != StepTier.MASTER }
    val share: Float = if (next == null) 1f else ((times - timesOf(tier)) / (timesOf(next) - timesOf(tier))).coerceIn(0.0, 1.0).toFloat()

    fun base(p: Palette): Color = if (tier == StepTier.UNDER) lerp(Color.Black, p.tier(StepTier.UNDER), 0.22f) else p.tier(tier)
    fun fill(p: Palette): Color = if (tier == StepTier.UNDER) p.tier(StepTier.UNDER) else p.tier(next ?: tier)
}

private class Faces(val p: Palette, val k: FaceInk, val u: Float, val now: FaceNow) {
    val lap = Lap(now.steps, now.goal)
    val garnet: Color get() = p.garnet.stops.first()
    val magenta: Color get() = p.garnet.stops[p.garnet.stops.size / 2]
    val weekday = now.time.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).uppercase()
    val month = now.time.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).uppercase()
    val steps = now.steps.coerceAtLeast(0.0).roundToLong().toString()
    val hh = "%02d".format(now.time.hour)
    val mm = "%02d".format(now.time.minute)

    private fun paint(face: Typeface, size: Float, color: Color, align: Paint.Align) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = face; textSize = size * u; this.color = color.toArgb(); textAlign = align; fontFeatureSettings = "tnum"
    }

    fun DrawScope.say(s: String, x: Float, y: Float, face: Typeface, size: Float, color: Color, align: Paint.Align = Paint.Align.LEFT) =
        drawIntoCanvas { it.nativeCanvas.drawText(s, x * u, y * u, paint(face, size, color, align)) }

    fun width(s: String, face: Typeface, size: Float) = paint(face, size, Color.White, Paint.Align.LEFT).measureText(s) / u

    fun DrawScope.glyph(icon: Painter, x: Float, y: Float, s: Float, c: Color) =
        translate(x * u, y * u) { with(icon) { draw(Size(s * u, s * u), colorFilter = ColorFilter.tint(c)) } }

    fun DrawScope.medalAt(x: Float, y: Float, s: Float) =
        inset(x * u, y * u, size.width - (x + s) * u, size.height - (y + s) * u) { medal(p, lap.tier) }

    fun DrawScope.date(x: Float, y: Float, size: Float, centre: Boolean = false, withMonth: Boolean = false) {
        val rest = " ${now.time.dayOfMonth}" + if (withMonth) " $month" else ""
        val w = width(weekday, k.semi, size) + width(rest, k.medium, size)
        val left = if (centre) x - w / 2 else x
        say(weekday, left, y, k.semi, size, p.accent)
        say(rest, left + width(weekday, k.semi, size), y, k.medium, size, p.text)
    }

    fun DrawScope.battery(x: Float, y: Float, right: Boolean = false, size: Float = 26f) {
        val level = now.battery
        val n = level?.toString() ?: "--"
        val bw = size * 1.15f
        val bh = bw * 0.54f
        val gap = size * 0.28f
        val left = if (right) x - width(n, k.semi, size) - gap - bw else x
        val top = y - size * 0.36f - bh / 2
        drawRoundRect(p.muted, Offset(left * u, top * u), Size((bw - 3) * u, bh * u), CornerRadius(3.5f * u), style = Stroke(2.2f * u))
        drawRoundRect(p.muted, Offset((left + bw - 2) * u, (top + bh * 0.3f) * u), Size(2.6f * u, bh * 0.4f * u), CornerRadius(1.2f * u))
        if (level != null) {
            val lv = (level / 20) * 20
            drawRoundRect(p.text, Offset((left + 3.5f) * u, (top + 3.5f) * u), Size((bw - 10) * lv / 100f * u, (bh - 7) * u), CornerRadius(1.5f * u))
        }
        say(n, left + bw + gap, y, k.semi, size, p.text)
    }

    fun DrawScope.heart(x: Float, y: Float, right: Boolean = false, size: Float = 26f) {
        val n = now.heart?.toString() ?: "--"
        val s = size * 0.95f
        val left = if (right) x - width(n, k.semi, size) - 6 - s else x
        glyph(k.heart, left, y - size * 0.36f - s / 2, s, p.heart)
        say(n, left + s + 6, y, k.semi, size, p.text)
    }

    /** The medal and the steps centred together on the screen. */
    fun DrawScope.stepsCentred(y: Float, size: Float, m: Float, gap: Float) {
        val w = m + gap + width(steps, k.semi, size)
        val left = 160 - w / 2
        medalAt(left, y - size * 0.36f - m / 2, m)
        say(steps, left + m + gap, y, k.semi, size, Color.White)
    }

    fun DrawScope.bar(l: Float, t: Float, r: Float, b: Float, vertical: Boolean = false) {
        val rad = CornerRadius((if (vertical) r - l else b - t) / 2 * u)
        if (lap.tier == StepTier.MASTER) {
            val n = 4
            for (i in 0 until n) {
                val c = lerp(garnet, magenta, i / (n - 1f))
                if (vertical) drawRect(c, Offset(l * u, (b - (b - t) * (i + 1) / n) * u), Size((r - l) * u, (b - t) / n * u))
                else drawRect(c, Offset((l + (r - l) * i / n) * u, t * u), Size((r - l) / n * u, (b - t) * u))
            }
            return
        }
        drawRoundRect(lap.base(p), Offset(l * u, t * u), Size((r - l) * u, (b - t) * u), rad)
        if (lap.share > 0f) {
            if (vertical) {
                val hh = maxOf((b - t) * lap.share, r - l)
                drawRoundRect(lap.fill(p), Offset(l * u, (b - hh) * u), Size((r - l) * u, hh * u), rad)
            } else {
                drawRoundRect(lap.fill(p), Offset(l * u, t * u), Size(maxOf((r - l) * lap.share, b - t) * u, (b - t) * u), rad)
            }
        }
    }

    fun edge(s: DrawScope) = with(s) {
        val stroke = 14f
        val c = 6 + stroke / 2
        val path = Path().apply {
            val l = c * u
            val t = c * u
            val r = (FACE_W - c) * u
            val b = (FACE_H - c) * u
            val rad = (CORNER - c) * u
            val cx = (l + r) / 2
            moveTo(cx, t)
            lineTo(r - rad, t)
            arcTo(Rect(r - 2 * rad, t, r, t + 2 * rad), -90f, 90f, false)
            lineTo(r, b - rad)
            arcTo(Rect(r - 2 * rad, b - 2 * rad, r, b), 0f, 90f, false)
            lineTo(l + rad, b)
            arcTo(Rect(l, b - 2 * rad, l + 2 * rad, b), 90f, 90f, false)
            lineTo(l, t + rad)
            arcTo(Rect(l, t, l + 2 * rad, t + 2 * rad), 180f, 90f, false)
            lineTo(cx, t)
        }
        val m = PathMeasure().apply { setPath(path, false) }
        fun part(from: Float, to: Float) = Path().also { m.getSegment(m.length * from, m.length * to, it, true) }
        if (lap.tier == StepTier.MASTER) {
            for (i in 0 until 4) drawPath(part(i / 4f, (i + 1) / 4f), lerp(garnet, magenta, i / 3f), style = Stroke(stroke * u))
        } else {
            drawPath(path, lap.base(p), style = Stroke(stroke * u))
            if (lap.share > 0f) drawPath(part(0f, lap.share), lap.fill(p), style = Stroke(stroke * u, cap = StrokeCap.Round))
        }
        date(160f, 104f, 26f, centre = true)
        say("$hh:$mm", 160f, 194f, k.bold, 90f, Color.White, Paint.Align.CENTER)
        stepsCentred(250f, 42f, 30f, 10f)
        heart(150f, 312f, right = true)
        battery(172f, 312f)
    }

    fun cards(s: DrawScope) = with(s) {
        val card = p.card
        drawRoundRect(card, Offset(12 * u, 172 * u), Size(296 * u, 100 * u), CornerRadius(26 * u))
        drawRoundRect(card, Offset(12 * u, 280 * u), Size(144 * u, 130 * u), CornerRadius(24 * u))
        drawRoundRect(card, Offset(164 * u, 280 * u), Size(144 * u, 130 * u), CornerRadius(24 * u))
        date(30f, 50f, 26f)
        battery(292f, 50f, right = true)
        say("$hh:$mm", 160f, 150f, k.bold, 94f, Color.White, Paint.Align.CENTER)
        medalAt(28f, 187f, 32f)
        say(steps, 70f, 216f, k.semi, 44f, Color.White)
        bar(28f, 238f, 292f, 254f)
        glyph(k.heart, 30f, 296f, 24f, p.heart)
        say(now.heart?.toString() ?: "--", 30f, 358f, k.semi, 46f, Color.White)
        glyph(k.moon, 182f, 296f, 24f, p.sleep)
        say(now.sleep?.toString() ?: "--", 182f, 358f, k.semi, 46f, Color.White)
    }

    fun ladder(s: DrawScope) = with(s) {
        say("$hh:$mm", 160f, 128f, k.bold, 96f, Color.White, Paint.Align.CENTER)
        date(160f, 176f, 26f, centre = true, withMonth = true)
        stepsCentred(254f, 60f, 38f, 12f)
        val tiers = listOf(StepTier.BRONZE, StepTier.SILVER, StepTier.GOLD, StepTier.DIAMOND, StepTier.MASTER)
        val edges = listOf(0.0) + tiers.map { timesOf(it) }
        val x0 = 26f
        val x1 = 294f
        val gap = 5f
        val first = 104f
        val seg = (x1 - x0 - first - gap * 4) / 4
        val top = 276f
        val h = 18f
        var x = x0
        var notch: Float? = null
        tiers.forEachIndexed { i, t ->
            val w = if (i == 0) first else seg
            val rad = CornerRadius(h / 2 * u)
            if (lap.tier == StepTier.MASTER) {
                drawRoundRect(lerp(garnet, magenta, i / 4f), Offset(x * u, top * u), Size(w * u, h * u), rad)
            } else {
                val col = if (t == StepTier.MASTER) garnet else p.tier(t)
                drawRoundRect(lerp(Color.Black, col, 0.25f), Offset(x * u, top * u), Size(w * u, h * u), rad)
                val share = ((lap.times - edges[i]) / (edges[i + 1] - edges[i])).coerceIn(0.0, 1.0).toFloat()
                if (share > 0f) {
                    val fill = if (i == 0 && lap.times < 1.0) p.tier(StepTier.UNDER) else col
                    drawRoundRect(fill, Offset(x * u, top * u), Size(maxOf(w * share, h) * u, h * u), rad)
                    if (share < 1f) notch = x + maxOf(w * share, h)
                }
            }
            x += w + gap
        }
        notch?.let { drawRoundRect(Color.White, Offset((it - 2) * u, (top - 6) * u), Size(4 * u, (h + 12) * u), CornerRadius(2 * u)) }
        heart(28f, 340f)
        battery(292f, 340f, right = true)
    }

    fun stack(s: DrawScope) = with(s) {
        say(hh, 22f, 130f, k.bold, 134f, Color.White)
        say(mm, 22f, 252f, k.bold, 134f, Color(0xFF8E8E96))
        bar(262f, 34f, 292f, 250f, vertical = true)
        date(28f, 300f, 26f)
        battery(292f, 300f, right = true)
        medalAt(28f, 350f - 13 - 14, 28f)
        say(steps, 65f, 350f, k.semi, 36f, Color.White)
        heart(292f, 350f, right = true, size = 28f)
    }
}
