package com.xern.xrnfit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.ChartSpan
import com.xern.xrnfit.data.Tier
import com.xern.xrnfit.data.shareOf
import com.xern.xrnfit.data.spanOf
import com.xern.xrnfit.data.ticksFor
import java.time.LocalDate
import kotlin.math.abs
import com.xern.xrnfit.data.wholeShares

// Reading a chart with a finger, and the figures above and below a chart.

/**
 * Lets a finger read a chart of [count] equal slots (a slot is a day, a half hour or a month):
 * - pressing and holding, or dragging sideways, picks the slot under the finger and follows it,
 *   with a tick each time it lands on a new one, and lets go when the finger lifts;
 * - a tap picks a slot and keeps it (the same slot again lets go), to read it without a finger over it.
 *
 * Up-and-down drags are left to the page, so it still scrolls. [snap] turns a slot into what is
 * picked (a line chart's nearest point), or null for nothing there. [axisRight] is room on the right
 * that isn't slots, such as a scale's numbers.
 */
@Composable
fun Modifier.pickSlot(count: Int, picked: Int?, onPick: (Int?) -> Unit, axisRight: Dp = 0.dp, snap: (Int) -> Int? = { it }): Modifier {
    if (count <= 0) return this
    val haptics = LocalHapticFeedback.current
    val current by rememberUpdatedState(picked)
    val pick by rememberUpdatedState(onPick)
    val snapTo by rememberUpdatedState(snap)
    return this.pointerInput(count, axisRight) {
        val axis = axisRight.toPx()
        fun at(x: Float): Int? = snapTo(((x / (size.width - axis).coerceAtLeast(1f)) * count).toInt().coerceIn(0, count - 1))
        val slop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            var lifted = false
            var taken = false // the lift went to something inside, such as a row that opens a page
            var scrolling = false
            // Until the finger has held still long enough, gone sideways, gone up or down, or lifted.
            val sideways: Boolean? = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                var moved = Offset.Zero
                var verdict: Boolean? = null
                while (verdict == null) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                    when {
                        change == null || !change.pressed -> {
                            lifted = true
                            taken = change?.isConsumed == true
                            verdict = false
                        }
                        change.isConsumed -> {
                            scrolling = true
                            verdict = false
                        }
                        else -> {
                            moved += change.positionChange()
                            if (abs(moved.x) > slop && abs(moved.x) > abs(moved.y)) {
                                change.consume()
                                verdict = true
                            } else if (abs(moved.y) > slop) {
                                scrolling = true
                                verdict = false
                            }
                        }
                    }
                }
                verdict
            }
            when {
                scrolling || taken -> return@awaitEachGesture
                lifted -> {
                    val i = at(down.position.x)
                    pick(if (i == current) null else i)
                }
                else -> {
                    // Held still (sideways == null) or dragged sideways: follow the finger until it lifts.
                    var last = at(down.position.x)
                    if (sideways == null) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    pick(last)
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        val i = at(change.position.x)
                        if (i != last) {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            last = i
                            pick(i)
                        }
                        change.consume()
                    }
                    pick(null)
                }
            }
        }
    }
}

/** A sideways swipe across this steps [step]: −1 (earlier) for a swipe to the right, +1 for one to the left. */
@Composable
fun Modifier.swipeStep(step: (Long) -> Unit): Modifier {
    val go by rememberUpdatedState(step)
    return this.pointerInput(Unit) {
        val far = 56.dp.toPx()
        var total = 0f
        detectHorizontalDragGestures(
            onDragStart = { total = 0f },
            onDragEnd = {
                if (abs(total) > far) go(if (total > 0) -1 else 1)
                total = 0f
            },
            onDragCancel = { total = 0f },
        ) { change, delta ->
            total += delta
            change.consume()
        }
    }
}

/**
 * A chart's figure: what it is over the number, as the fitness apps head a chart. While a finger has
 * picked a slot, [caption] names that slot and is drawn brighter.
 */
@Composable
fun Headline(
    caption: String,
    value: String,
    unit: String?,
    color: Color,
    modifier: Modifier = Modifier,
    picked: Boolean = false,
    trailing: String? = null,
    /** Drawn before [trailing], such as a day's medal. */
    badge: (@Composable () -> Unit)? = null,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Text(caption, style = Type.label, color = if (picked) colors.text else colors.muted, maxLines = 1)
            ValueUnit(value, unit, color = color, style = Type.big)
        }
        if (trailing != null || badge != null) {
            Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                badge?.invoke()
                if (trailing != null) Text(trailing, Modifier.padding(start = if (badge != null) 6.dp else 0.dp), style = Type.label, color = colors.muted, maxLines = 1)
            }
        }
    }
}

/**
 * How readings shared out over tiers: one bar split by share, then a row per tier with its range,
 * share and count. [tints] go with [tiers], lowest first; the rows are listed highest first.
 */
@Composable
fun TierShares(title: String, tiers: List<Tier>, counts: IntArray, tints: List<Color>, unitWord: String, ranges: List<String>) {
    val total = counts.sum()
    FitCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = Type.cardTitle, color = colors.text)
            Text("$total $unitWord", style = Type.small, color = colors.muted)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            if (total == 0) Box(Modifier.weight(1f).height(14.dp).background(colors.card2))
            tiers.indices.forEach { i ->
                if (counts[i] > 0) Box(Modifier.weight(counts[i].toFloat()).height(14.dp).background(tints[i]))
            }
        }
        Spacer(Modifier.height(6.dp))
        val shares = wholeShares(counts)
        tiers.indices.reversed().forEach { i ->
            val share = shares[i]
            Row(Modifier.fillMaxWidth().padding(top = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Key(tints[i], tiers[i].label)
                Text("  ${ranges[i]}", Modifier.weight(1f), style = Type.tiny, color = colors.muted, maxLines = 1)
                Text("${counts[i]}", Modifier.width(44.dp), style = Type.small, color = colors.muted, textAlign = TextAlign.End)
                Text("$share%", Modifier.width(52.dp), style = Type.number, color = colors.text, textAlign = TextAlign.End)
            }
        }
    }
}

/** Four figures in a two-by-two grid, each a value over its label. */
@Composable
fun FactGrid(facts: List<Triple<String, String, Color?>>) {
    FitCard {
        facts.chunked(2).forEachIndexed { r, row ->
            if (r > 0) Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth()) {
                row.forEach { (value, label, tint) -> Stat(value, label, Modifier.weight(1f), tint ?: colors.text) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** A label under a chart at [at] (0 is the left edge, 1 the right), with an optional second line. */
data class AxisMark(val at: Float, val label: String, val sub: String? = null, val major: Boolean = true, val bright: Boolean = false)

/**
 * Labels under a chart, each centred on its share of the width and kept inside it: "00" sits at the
 * left edge and "24" at the right, not a fifth in. Labels that would touch are left out, the minor
 * ones first, so the axis never smudges. A [AxisMark.bright] label is drawn in the text colour.
 */
@Composable
fun PlacedAxis(marks: List<AxisMark>, modifier: Modifier = Modifier) {
    Layout(
        content = {
            marks.forEach { m ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(m.label, style = Type.tiny, color = if (m.bright) colors.text else colors.muted, maxLines = 1)
                    if (m.sub != null) Text(m.sub, style = Type.tiny, color = if (m.bright) colors.text else colors.faint, maxLines = 1)
                }
            }
        },
        modifier = modifier.fillMaxWidth().padding(top = 6.dp),
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val placeables = measurables.map { it.measure(loose) }
        val width = constraints.maxWidth
        val height = placeables.maxOfOrNull { it.height } ?: 0
        val gap = 4.dp.roundToPx()
        val xs = placeables.mapIndexed { i, pl -> (marks[i].at * width - pl.width / 2f).toInt().coerceIn(0, (width - pl.width).coerceAtLeast(0)) }
        val kept = mutableListOf<Int>()
        fun fits(i: Int) = kept.none { k -> xs[i] < xs[k] + placeables[k].width + gap && xs[k] < xs[i] + placeables[i].width + gap }
        // Bright ones first (now), then the majors, then whatever minors still fit.
        for (pass in 0..2) {
            marks.indices.filter { i ->
                when (pass) {
                    0 -> marks[i].bright
                    1 -> !marks[i].bright && marks[i].major
                    else -> !marks[i].bright && !marks[i].major
                }
            }.forEach { if (fits(it)) kept += it }
        }
        layout(width, height) { kept.forEach { i -> placeables[i].place(xs[i], 0) } }
    }
}

/** Plain labels at shares of the width. */
@Composable
@JvmName("placedAxisOf")
fun PlacedAxis(marks: List<Pair<Float, String>>, modifier: Modifier = Modifier, highlight: Int? = null) =
    PlacedAxis(marks.mapIndexed { i, (at, t) -> AxisMark(at, t, bright = i == highlight) }, modifier)

/**
 * The axis under a chart of the days [from] to [to] (a slot or a point each), with the ticks that
 * suit how long that is ([ticksFor]). Today is marked when it's in the stretch: its letter and date
 * brighter in a week, a "Today" in its place in anything longer.
 */
@Composable
fun DayAxis(from: LocalDate, to: LocalDate, today: LocalDate?, modifier: Modifier = Modifier) {
    val ticks = ticksFor(from, to)
    val week = spanOf(from, to) == ChartSpan.WEEK
    val now = today?.takeIf { !it.isBefore(from) && !it.isAfter(to) }
    val marks = ticks.filter { week || it.date != now }.map { t -> AxisMark(shareOf(t.date, from, to), t.label, t.sub, t.major, bright = week && t.date == now) } +
        listOfNotNull(now?.takeIf { !week }?.let { AxisMark(shareOf(it, from, to), "Today", bright = true) })
    PlacedAxis(marks, modifier)
}

/** 00, 06, 12, 18 and 24 at their places under a day's chart. */
@Composable
fun HourAxis(modifier: Modifier = Modifier) = PlacedAxis(listOf(0f to "00", 0.25f to "06", 0.5f to "12", 0.75f to "18", 1f to "24"), modifier)

/** One label a slot (a month, a year), under its middle, with [now]'s brighter. */
@Composable
fun SlotAxis(labels: List<String>, modifier: Modifier = Modifier, now: Int? = null) =
    PlacedAxis(labels.mapIndexed { i, t -> AxisMark(slotCentre(i, labels.size), t, bright = i == now) }, modifier)

/** Where slot [i] of [count] has its middle, as a share of the width. */
fun slotCentre(i: Int, count: Int): Float = if (count <= 0) 0f else (i + 0.5f) / count
