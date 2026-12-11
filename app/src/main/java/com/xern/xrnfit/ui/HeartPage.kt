package com.xern.xrnfit.ui

import androidx.compose.foundation.background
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.DASH
import com.xern.xrnfit.data.DaysDoc
import com.xern.xrnfit.data.HealthDay
import com.xern.xrnfit.data.HeartDoc
import com.xern.xrnfit.data.SleepSession
import com.xern.xrnfit.data.Zone
import com.xern.xrnfit.data.clock
import com.xern.xrnfit.data.datesFrom
import com.xern.xrnfit.data.dayTitle
import com.xern.xrnfit.data.monthsOf
import com.xern.xrnfit.data.twelveMonthsOf
import com.xern.xrnfit.data.windowOf
import com.xern.xrnfit.data.windowTitle
import com.xern.xrnfit.data.stepBack
import com.xern.xrnfit.data.backOf
import com.xern.xrnfit.data.slotOf
import com.xern.xrnfit.data.twelveMonthsBackOf
import com.xern.xrnfit.data.windowBackOf
import com.xern.xrnfit.data.epochOf
import com.xern.xrnfit.data.hm
import com.xern.xrnfit.data.maxHeartRate
import com.xern.xrnfit.data.merged
import com.xern.xrnfit.data.sleepShares
import com.xern.xrnfit.data.slotSpreads
import com.xern.xrnfit.data.toSpread3
import com.xern.xrnfit.data.slotRanges
import com.xern.xrnfit.data.zones
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val TABS = listOf("day" to "Day", "week" to "Week", "month" to "Month", "year" to "Year")

/** What the Heart rate page's Day tab shows, so a preview can draw it from made-up data. */
data class HeartView(
    val day: LocalDate,
    val today: LocalDate,
    val samples: List<Pair<Long, Double>>,
    /** The day itself, for its resting, average, low and high. */
    val stats: HealthDay?,
    /** The sleeps that end on [day] (the night and any nap), to shade on the chart. */
    val sleeps: List<SleepSession>,
    /** The 30 days to [day], for the resting trend. */
    val month: List<HealthDay>,
    val age: Int?,
)

@Composable
fun HeartPage(onBack: () -> Unit) {
    val model = LocalModel.current ?: return
    var tab by rememberSaveable { mutableStateOf("day") }
    var back by rememberSaveable { mutableLongStateOf(0) }
    val today = LocalDate.now()
    // The day picked on a period's title, as an epoch day: its window is shown with it picked.
    var focus by rememberSaveable { mutableStateOf<Long?>(null) }
    val pick: (String) -> Unit = { tab = it; back = 0; focus = null }
    val step: (Long) -> Unit = { back = stepBack(back, it) }
    val jumpDay: (LocalDate) -> Unit = { back = backOf(it, today) ?: 0 }
    if (tab == "day") {
        val day = today.minusDays(back)
        val samples = rememberDoc<HeartDoc>("api/v1/health/heart-rate?from=$day&to=$day")
        val month = rememberDoc<DaysDoc>("api/v1/health/days?from=${day.minusDays(29)}&to=$day")
        val night = rememberDoc<SleepDoc>("api/v1/health/sleep?from=$day&to=$day")
        val days = month.value?.days.orEmpty()
        val view = HeartView(day, today, samples.value.points(), days.firstOrNull { it.date == day.toString() }, night.value?.sessions.orEmpty(), days, model.person?.age)
        CompositionLocalProvider(LocalPageProblem provides problemOf(samples, month, night)) {
            HeartDayContent(view, tab, pick, step, samples.loading || month.loading, { samples.refresh(); month.refresh(); night.refresh() }, onBack, onJump = jumpDay)
        }
    } else {
        val (from, to) = if (tab == "year") twelveMonthsOf(today, back) else windowOf(tab, today, back)
        val days = rememberDoc<DaysDoc>("api/v1/health/days?from=$from&to=$to")
        CompositionLocalProvider(LocalPageProblem provides problemOf(days)) {
            HeartPeriodContent(tab, from, to, today, days.value?.days.orEmpty(), pick, step, back > 0, days.loading, days::refresh, onBack,
                initialPick = focus?.let { slotOf(from, to, LocalDate.ofEpochDay(it), monthly = tab == "year") },
                jumpAt = focus?.let(LocalDate::ofEpochDay) ?: to,
                onJump = { d -> focus = d.toEpochDay(); back = if (tab == "year") twelveMonthsBackOf(today, d) else windowBackOf(tab, today, d) },
            )
        }
    }
}

@Composable
fun HeartDayContent(
    v: HeartView,
    tab: String = "day",
    onTab: (String) -> Unit = {},
    step: (Long) -> Unit = {},
    refreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    onBack: () -> Unit = {},
    initialPick: Int? = null,
    onJump: ((LocalDate) -> Unit)? = null,
) {
    var picked by remember(v.day) { mutableStateOf(initialPick) }
    val last = v.samples.maxByOrNull { it.first }
    val low = v.samples.minByOrNull { it.second }
    val high = v.samples.maxByOrNull { it.second }
    val shades = sleepShares(v.sleeps, v.day)
    Page(refreshing, onRefresh) {
        item { DetailBar("Heart rate", onBack) }
        item { Segments(TABS, tab, onTab) }
        item {
            FitCard {
                DayStepper(dayTitle(v.day, v.today), step, v.day < v.today, v.day, onJump)
                val spreads = slotSpreads(v.samples, v.day)
                val slot = picked?.let { i -> spreads.getOrNull(i)?.let { i to it } }
                if (slot != null) {
                    val (i, s) = slot
                    val span = if (s.min.roundToLong() == s.max.roundToLong()) whole(s.avg) else "${whole(s.min)}–${whole(s.max)}"
                    Headline("${clockText(i * 30)}–${clockText(i * 30 + 30)}", span, "bpm", colors.heart, picked = true, trailing = "mean ${whole(s.avg)}")
                } else {
                    Headline(last?.let { "Latest · ${clock(it.first)}" } ?: "Latest", last?.second?.roundToLong()?.toString() ?: DASH, "bpm", colors.heart)
                }
                Spacer(Modifier.height(14.dp))
                DayCapsules(
                    slotRanges(v.samples, v.day), colors.heart,
                    Modifier.bleed(CHART_BLEED).fillMaxWidth().height(190.dp).pickSlot(48, picked, { picked = it }, axisRight = 28.dp),
                    nights = shades, selected = picked,
                )
                HourAxis(Modifier.bleed(CHART_BLEED).padding(end = 28.dp))
            }
        }
        item {
            FactGrid(
                listOf(
                    Triple(whole(v.stats?.heartRate?.resting), "Resting", colors.heart),
                    Triple(whole(v.stats?.heartRate?.avg ?: v.samples.map { it.second }.takeIf { it.isNotEmpty() }?.average()), "Average", null),
                    Triple(whole(low?.second), low?.let { "Lowest · ${clock(it.first)}" } ?: "Lowest", null),
                    Triple(whole(high?.second), high?.let { "Highest · ${clock(it.first)}" } ?: "Highest", null),
                ),
            )
        }
        if (v.age != null && v.samples.isNotEmpty()) item { Zones(v.samples, v.age) }
        item { RestingTrend(v.month, v.day.minusDays(29), v.day, v.today) }
    }
}

/**
 * Week, Month or Year: each day's (a year: each month's) range as a capsule with its resting rate,
 * over the last 7 or 30 days, or the twelve months, to today ([windowOf], [twelveMonthsOf]).
 */
@Composable
fun HeartPeriodContent(
    tab: String,
    from: LocalDate,
    to: LocalDate,
    today: LocalDate,
    days: List<HealthDay>,
    onTab: (String) -> Unit = {},
    step: (Long) -> Unit = {},
    canForward: Boolean = false,
    refreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    onBack: () -> Unit = {},
    initialPick: Int? = null,
    jumpAt: LocalDate? = null,
    onJump: ((LocalDate) -> Unit)? = null,
) {
    var picked by remember(tab, from, initialPick) { mutableStateOf(initialPick) }
    val yearly = tab == "year"
    // Only the window's days, whatever the answer held.
    val days = days.filter { it.date >= from.toString() && it.date <= to.toString() }
    val byDate = days.associateBy { it.date }
    val months = monthsOf(from, to)
    // A slot a day, or a month in a year; the days still to come are empty slots.
    val slotDays: List<List<HealthDay?>> = if (yearly) months.map { (_, ds) -> ds.map { byDate[it.toString()] } } else datesFrom(from, to).map { listOf(byDate[it.toString()]) }
    val ranges = slotDays.map { ds -> merged(ds.map { it?.heartRate?.toSpread3() })?.let { it.min to it.max } }
    val dots = slotDays.map { ds -> ds.mapNotNull { it?.heartRate?.resting }.takeIf { it.isNotEmpty() }?.average() }
    val names = if (yearly) months.map { (m, _) -> m.atDay(1).format(MONTH_YEAR) } else datesFrom(from, to).map { it.format(DAY_NAME) }
    val resting = days.mapNotNull { it.heartRate?.resting }
    val nowMonth = if (yearly) months.indexOfFirst { it.first == YearMonth.from(today) }.takeIf { it >= 0 } else null
    Page(refreshing, onRefresh) {
        item { DetailBar("Heart rate", onBack) }
        item { Segments(TABS, tab, onTab) }
        item {
            FitCard {
                DayStepper(windowTitle(from, to, today, monthly = yearly), step, canForward, jumpAt, onJump)
                val i = picked?.takeIf { it in ranges.indices }
                if (i != null) {
                    val r = ranges[i]
                    Headline(names[i] + " · resting", whole(dots[i]), "bpm", colors.heart, picked = true, trailing = r?.let { "range ${whole(it.first)}–${whole(it.second)}" })
                } else {
                    Headline("Resting · mean", whole(resting.takeIf { it.isNotEmpty() }?.average()), "bpm", colors.heart, trailing = ranges.filterNotNull().takeIf { it.isNotEmpty() }?.let { r -> "range ${whole(r.minOf { it.first })}–${whole(r.maxOf { it.second })}" })
                }
                Spacer(Modifier.height(16.dp))
                RangeBars(
                    ranges, dots, colors.heart,
                    Modifier.bleed(CHART_BLEED).fillMaxWidth().height(200.dp).pickSlot(ranges.size, picked, { picked = it }, axisRight = RANGE_GUTTER),
                    selected = picked, scale = true,
                )
                val axis = Modifier.bleed(CHART_BLEED).padding(end = RANGE_GUTTER)
                if (yearly) SlotAxis(months.map { it.first.month.name.take(1) }, axis, nowMonth) else DayAxis(from, to, today, axis)
            }
        }
        item {
            FactGrid(
                listOf(
                    Triple(whole(resting.minOrNull()), "Lowest resting", colors.heart),
                    Triple(whole(resting.maxOrNull()), "Highest resting", null),
                    Triple(whole(days.mapNotNull { it.heartRate?.min }.minOrNull()), "Lowest reading", null),
                    Triple(whole(days.mapNotNull { it.heartRate?.max }.maxOrNull()), "Highest reading", null),
                ),
            )
        }
        if (tab != "week") item { RestingTrend(days, from, to, today) }
    }
}


private val DAY_NAME = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val MONTH_YEAR = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)

@Composable
private fun Zones(samples: List<Pair<Long, Double>>, age: Int) {
    val time = zones(samples, age)
    val total = time.values.sum().coerceAtLeast(1)
    val top = maxHeartRate(age)
    val tints = listOf(lerp(colors.heart, colors.card, 0.45f), colors.heart, lerp(colors.heart, colors.bg, 0.25f), lerp(colors.heart, colors.bg, 0.55f))
    FitCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Zones", Modifier.weight(1f), style = Type.cardTitle, color = colors.text)
            Text("max $top", style = Type.small, color = colors.muted)
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Zone.entries.forEachIndexed { i, z ->
                val share = time.getValue(z).toFloat() / total
                if (share > 0f) Box(Modifier.weight(share).height(12.dp).background(tints[i]))
            }
            if (time.values.sum() == 0L) Box(Modifier.weight(1f).height(12.dp).background(colors.card2))
        }
        Spacer(Modifier.height(6.dp))
        Zone.entries.forEachIndexed { i, z ->
            val from = (z.from * top).roundToInt()
            val to = Zone.entries.getOrNull(i + 1)?.let { (it.from * top).roundToInt() }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Key(tints[i], z.name.lowercase().replaceFirstChar { it.uppercase() })
                Text(if (to != null) "  $from–$to" else "  $from+", Modifier.weight(1f), style = Type.small, color = colors.muted)
                Text(hm(time.getValue(z) / 60_000.0), style = Type.number, color = colors.text)
            }
        }
    }
}

/**
 * Resting heart rate a day from [from] to [to], and how far it moved from the first week to the last.
 * Days without a figure leave a gap.
 */
@Composable
private fun RestingTrend(days: List<HealthDay>, from: LocalDate, to: LocalDate, today: LocalDate) {
    val points = days.mapNotNull { d -> d.heartRate?.resting?.let { LocalDate.parse(d.date) to it } }.filter { !it.first.isBefore(from) && !it.first.isAfter(to) }.sortedBy { it.first }
    if (points.size < 2) return
    var picked by remember(points) { mutableStateOf<Int?>(null) }
    val first = points.take(7).map { it.second }.average()
    val last = points.takeLast(7).map { it.second }.average()
    val change = (last - first).roundToLong()
    FitCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Resting", Modifier.weight(1f), style = Type.cardTitle, color = colors.text)
            Text(if (change == 0L) "Steady" else String.format(Locale.ENGLISH, "%+d bpm", change), style = Type.label, color = if (change <= 0) colors.good else colors.warn)
        }
        Spacer(Modifier.height(8.dp))
        DayLine(
            points, from, to, colors.heart, Modifier.bleed(CHART_BLEED).fillMaxWidth().height(140.dp),
            picked = picked, onPick = { picked = it }, value = { "${it.roundToLong()} bpm" }, gapDays = 2, fill = false, minSpan = 4.0,
        )
        DayAxis(from, to, today, Modifier.bleed(CHART_BLEED).padding(end = SCALE_GUTTER))
    }
}
