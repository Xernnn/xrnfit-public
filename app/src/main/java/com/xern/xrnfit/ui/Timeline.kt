package com.xern.xrnfit.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.DASH
import com.xern.xrnfit.data.STRESS_TIERS
import com.xern.xrnfit.data.SPO2_TIERS
import com.xern.xrnfit.data.SleepSession
import com.xern.xrnfit.data.Spread3
import com.xern.xrnfit.data.along
import com.xern.xrnfit.data.count
import com.xern.xrnfit.data.epochOf
import com.xern.xrnfit.data.runningTiers
import com.xern.xrnfit.data.slotSpreads
import com.xern.xrnfit.data.tierOf
import java.time.LocalDate
import kotlin.math.roundToLong

private const val SLOTS = 48
private const val DAY_MS = 86_400_000L

/** What the day's timeline draws, so a preview can draw it from made-up data. */
data class TimelineView(
    val day: LocalDate,
    /** Steps in each half hour from midnight. */
    val halves: List<Long>,
    val heart: List<Pair<Long, Double>>,
    val spo2: List<Pair<Long, Double>>,
    val stress: List<Pair<Long, Double>>,
    val night: SleepSession?,
    /** Where today is up to, as a share of the day; null for a day that's over. */
    val nowShare: Float?,
    /** The steps goal, to colour each half hour by the tier the day had reached by then. */
    val stepsGoal: Int? = null,
    /** "Today", "Yesterday" or the day's name. */
    val title: String = "Today",
)

/**
 * The day on one time axis: steps, heart rate, blood oxygen and stress by the half hour, one row
 * each, with the night before shaded behind them all. A finger on any row reads every row at that time.
 */
@Composable
fun TodayTimeline(v: TimelineView, open: (Metric) -> Unit, initialPick: Int? = null) {
    var picked by remember(v.day) { mutableStateOf(initialPick) }
    val midnight = midnightOf(v.day)
    val heart = slotSpreads(v.heart, midnight)
    val spo2 = slotSpreads(v.spo2, midnight)
    val stress = slotSpreads(v.stress, midnight)
    val nightStart = epochOf(v.night?.start)
    val nightEnd = epochOf(v.night?.end)
    val night = if (nightStart != null && nightEnd != null) along(nightStart, midnight, midnight + DAY_MS)..along(nightEnd, midnight, midnight + DAY_MS) else null
    val shade = night?.takeIf { it.endInclusive > it.start }
    val stressTints = listOf(colors.rem, colors.good, colors.warn, colors.bad)
    val spo2Tints = listOf(colors.bad, colors.warn, colors.spo2)
    val stepTints = v.stepsGoal?.let { goal -> runningTiers(v.halves, goal).map { tierColor(it) } }
    val p = picked
    fun span(s: Spread3?, unit: String) = when {
        s == null -> DASH
        s.min.roundToLong() == s.max.roundToLong() -> "${s.avg.roundToLong()}$unit"
        else -> "${s.min.roundToLong()}–${s.max.roundToLong()}$unit"
    }
    FitCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(v.title, Modifier.weight(1f), style = Type.cardTitle, color = colors.text)
            if (p != null) Text("${clockText(p * 30)}–${clockText(p * 30 + 30)}", style = Type.label, color = colors.text)
        }
        Spacer(Modifier.height(10.dp))
        Column(Modifier.fillMaxWidth().pickSlot(SLOTS, picked, { picked = it })) {
            StripHead("Steps", if (p != null) count(v.halves.getOrNull(p)?.toDouble()) else count(v.halves.sum().toDouble()), colors.steps) { open(Metric.STEPS) }
            Strip(
                v.halves.map { if (it > 0) 0.0 to it.toDouble() else null }, colors.steps, 0.0, (v.halves.maxOrNull() ?: 1L).coerceAtLeast(1L).toDouble(),
                bars = true, selected = p, night = shade, now = v.nowShare, tints = stepTints,
            )
            StripHead("Heart rate", if (p != null) span(heart.getOrNull(p), " bpm") else span(merged(heart), " bpm"), colors.heart) { open(Metric.HEART) }
            Strip(heart.map { s -> s?.let { it.min to it.max } }, colors.heart, 40.0, 160.0, selected = p, night = shade, now = v.nowShare)
            StripHead("Blood oxygen", if (p != null) span(spo2.getOrNull(p), "%") else span(merged(spo2), "%"), colors.spo2) { open(Metric.SPO2) }
            Strip(spo2.map { s -> s?.let { it.min to it.max } }, colors.spo2, 85.0, 100.0, selected = p, night = shade, now = v.nowShare, tints = spo2.map { s -> s?.let { spo2Tints[tierOf(it.min, SPO2_TIERS)] } })
            StripHead("Stress", if (p != null) span(stress.getOrNull(p), "") else span(merged(stress), ""), colors.stress) { open(Metric.STRESS) }
            Strip(stress.map { s -> s?.let { it.min to it.max } }, colors.stress, 0.0, 100.0, selected = p, night = shade, now = v.nowShare, tints = stress.map { s -> s?.let { stressTints[tierOf(it.avg, STRESS_TIERS)] } })
        }
        HourAxis()
    }
}

private fun merged(slots: List<Spread3?>): Spread3? = com.xern.xrnfit.data.merged(slots)

@Composable
private fun StripHead(label: String, value: String, color: Color, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = Type.small, color = colors.muted)
        Text(value, style = Type.number, color = color)
    }
}

/**
 * One row of the timeline: a capsule (or, for [bars], a bar from the bottom) per half hour on the
 * scale [low] to [high], the night shaded, the hours after now left blank.
 */
@Composable
private fun Strip(
    ranges: List<Pair<Double, Double>?>,
    color: Color,
    low: Double,
    high: Double,
    bars: Boolean = false,
    selected: Int? = null,
    night: ClosedFloatingPointRange<Float>? = null,
    now: Float? = null,
    tints: List<Color?>? = null,
) {
    val shade = colors.sleep.copy(alpha = 0.12f)
    val track = colors.card2
    val pickLine = colors.muted
    Canvas(Modifier.fillMaxWidth().height(36.dp).semantics { contentDescription = "Half hours through the day" }) {
        drawRoundRect(track.copy(alpha = 0.5f), Offset.Zero, size, CornerRadius(6.dp.toPx()))
        if (now != null && now < 1f) drawLine(pickLine.copy(alpha = 0.5f), Offset(now * size.width, 0f), Offset(now * size.width, size.height), 1.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
        if (night != null) drawRoundRect(shade, Offset(night.start * size.width, 0f), Size((night.endInclusive - night.start) * size.width, size.height), CornerRadius(6.dp.toPx()))
        val slot = size.width / SLOTS
        val w = (slot * 0.6f).coerceAtLeast(2.dp.toPx())
        fun y(v: Double) = (size.height * (1 - (v.coerceIn(low, high) - low) / (high - low))).toFloat()
        if (selected != null) {
            val cx = selected * slot + slot / 2
            drawLine(pickLine, Offset(cx, 0f), Offset(cx, size.height), 1.dp.toPx())
        }
        ranges.forEachIndexed { i, r ->
            if (r == null) return@forEachIndexed
            val x = i * slot + (slot - w) / 2
            val tint = (tints?.getOrNull(i) ?: color).let { if (selected != null && i != selected) it.copy(alpha = 0.35f) else it }
            if (bars) {
                // From the bottom up, at least a dot's height, never below the row.
                val h = (size.height - y(r.second)).coerceAtLeast(w)
                drawRoundRect(tint, Offset(x, size.height - h), Size(w, h), CornerRadius(w / 2))
            } else {
                val top = y(r.second)
                val h = (y(r.first) - top).coerceAtLeast(w)
                drawRoundRect(tint, Offset(x, (top).coerceAtMost(size.height - h)), Size(w, h), CornerRadius(w / 2))
            }
        }
    }
}
