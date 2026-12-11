package com.xern.xrnfit.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.DASH
import com.xern.xrnfit.data.DaysDoc
import com.xern.xrnfit.data.HealthDay
import com.xern.xrnfit.data.SPO2_TIERS
import com.xern.xrnfit.data.STRESS_TIERS
import com.xern.xrnfit.data.SleepSession
import com.xern.xrnfit.data.Spo2Doc
import com.xern.xrnfit.data.Spread3
import com.xern.xrnfit.data.StressDoc
import com.xern.xrnfit.data.Tier
import com.xern.xrnfit.data.clock
import com.xern.xrnfit.data.dayTitle
import com.xern.xrnfit.data.twelveMonthsOf
import com.xern.xrnfit.data.windowOf
import com.xern.xrnfit.data.windowTitle
import com.xern.xrnfit.data.stepBack
import com.xern.xrnfit.data.backOf
import com.xern.xrnfit.data.slotOf
import com.xern.xrnfit.data.twelveMonthsBackOf
import com.xern.xrnfit.data.windowBackOf
import com.xern.xrnfit.data.merged
import com.xern.xrnfit.data.monthsOf
import com.xern.xrnfit.data.sleepShares
import com.xern.xrnfit.data.sleepSpans
import com.xern.xrnfit.data.slotSpreads
import com.xern.xrnfit.data.splitByNight
import com.xern.xrnfit.data.tierCounts
import com.xern.xrnfit.data.tierOf
import com.xern.xrnfit.data.toSpread3
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

/** Something the watch measures now and then through the day, on a scale with tiers: SpO₂ or stress. */
enum class Reading(val title: String, val unit: String?, val low: Double, val high: Double, val marks: List<Double>, val tiers: List<Tier>, val ranges: List<String>) {
    SPO2("Blood oxygen", "%", 85.0, 100.0, listOf(85.0, 90.0, 95.0, 100.0), SPO2_TIERS, listOf("under 90%", "90–94%", "95–100%")),
    STRESS("Stress", null, 0.0, 100.0, listOf(0.0, 40.0, 60.0, 80.0, 100.0), STRESS_TIERS, listOf("1–39", "40–59", "60–79", "80–100")),
    ;

    fun of(d: HealthDay): Spread3? = when (this) {
        SPO2 -> d.spo2?.toSpread3()
        STRESS -> d.stress?.toSpread3()
    }

    fun text(v: Double?): String = if (v == null || !v.isFinite()) DASH else v.roundToLong().toString()

    fun span(s: Spread3?): String = when {
        s == null -> DASH
        s.min.roundToLong() == s.max.roundToLong() -> text(s.avg)
        else -> "${text(s.min)}–${text(s.max)}"
    }
}

@Composable
fun Reading.color(): Color = when (this) {
    Reading.SPO2 -> colors.spo2
    Reading.STRESS -> colors.stress
}

/** Each tier's colour, lowest first: for SpO₂ low is bad; for stress high is. */
@Composable
fun Reading.tints(): List<Color> = when (this) {
    Reading.SPO2 -> listOf(colors.bad, colors.warn, colors.spo2)
    Reading.STRESS -> listOf(colors.rem, colors.good, colors.warn, colors.bad)
}

private val DAY_TABS = listOf("day" to "Day", "week" to "Week", "month" to "Month", "year" to "Year")
private val MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
private val SHORT_DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val DAY_NAME = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

/** What a reading's Day tab shows, so a preview can draw it from made-up data. */
data class ReadingDayView(
    val reading: Reading,
    val day: LocalDate,
    val today: LocalDate,
    val samples: List<Pair<Long, Double>>,
    /** The sleeps that end on [day] (the night and any nap), to shade and to split asleep from awake. */
    val sleeps: List<SleepSession>,
)

@Composable
fun ReadingPage(reading: Reading, onBack: () -> Unit) {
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
        val path = if (reading == Reading.SPO2) "spo2" else "stress"
        val night = rememberDoc<SleepDoc>("api/v1/health/sleep?from=$day&to=$day")
        val points = if (reading == Reading.SPO2) {
            rememberDoc<Spo2Doc>("api/v1/health/$path?from=$day&to=$day").let { it.value.points() to it }
        } else {
            rememberDoc<StressDoc>("api/v1/health/$path?from=$day&to=$day").let { it.value.points() to it }
        }
        CompositionLocalProvider(LocalPageProblem provides problemOf(points.second, night)) {
            ReadingDayContent(
                ReadingDayView(reading, day, today, points.first, night.value?.sessions.orEmpty()),
                tab, pick, step, points.second.loading, { points.second.refresh(); night.refresh() }, onBack, onJump = jumpDay,
            )
        }
    } else {
        val (from, to) = if (tab == "year") twelveMonthsOf(today, back) else windowOf(tab, today, back)
        val days = rememberDoc<DaysDoc>("api/v1/health/days?from=$from&to=$to")
        CompositionLocalProvider(LocalPageProblem provides problemOf(days)) {
            ReadingPeriodContent(reading, tab, from, to, today, days.value?.days.orEmpty(), pick, step, back > 0, days.loading, days::refresh, onBack,
                initialPick = focus?.let { slotOf(from, to, LocalDate.ofEpochDay(it), monthly = tab == "year") },
                jumpAt = focus?.let(LocalDate::ofEpochDay) ?: to,
                onJump = { d -> focus = d.toEpochDay(); back = if (tab == "year") twelveMonthsBackOf(today, d) else windowBackOf(tab, today, d) },
            )
        }
    }
}

@Composable
fun ReadingDayContent(
    v: ReadingDayView,
    tab: String = "day",
    onTab: (String) -> Unit = {},
    step: (Long) -> Unit = {},
    refreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    onBack: () -> Unit = {},
    initialPick: Int? = null,
    onJump: ((LocalDate) -> Unit)? = null,
) {
    val r = v.reading
    val color = r.color()
    val tints = r.tints()
    val slots = slotSpreads(v.samples, v.day)
    var picked by remember(v.day) { mutableStateOf(initialPick) }
    val last = v.samples.maxByOrNull { it.first }
    val low = v.samples.minByOrNull { it.second }
    val high = v.samples.maxByOrNull { it.second }
    val values = v.samples.map { it.second }
    val shades = sleepShares(v.sleeps, v.day)
    val (asleep, awake) = splitByNight(v.samples, sleepSpans(v.sleeps))
    Page(refreshing, onRefresh) {
        item { DetailBar(r.title, onBack) }
        item { Segments(DAY_TABS, tab, onTab) }
        item {
            FitCard {
                DayStepper(dayTitle(v.day, v.today), step, v.day < v.today, v.day, onJump)
                val slot = picked?.let { i -> slots.getOrNull(i)?.let { i to it } }
                if (slot != null) {
                    val (i, s) = slot
                    Headline("${clockText(i * 30)}–${clockText(i * 30 + 30)} · ${r.tiers[tierOf(s.avg, r.tiers)].label}", r.span(s), r.unit, tints[tierOf(s.avg, r.tiers)], picked = true, trailing = "mean ${r.text(s.avg)}")
                } else {
                    Headline(last?.let { "Latest · ${clock(it.first)}" } ?: "Latest", r.text(last?.second), r.unit, color, trailing = if (values.isEmpty()) null else "${values.size} readings")
                }
                Spacer(Modifier.height(14.dp))
                DayCapsules(
                    slots.map { s -> s?.let { it.min to it.max } }, color,
                    Modifier.bleed(CHART_BLEED).fillMaxWidth().height(190.dp).pickSlot(slots.size, picked, { picked = it }, axisRight = 28.dp),
                    low = r.low, high = r.high, nights = shades, selected = picked,
                    tints = slots.map { s -> s?.let { tints[tierOf(it.avg, r.tiers)] } }, marks = r.marks,
                )
                HourAxis(Modifier.bleed(CHART_BLEED).padding(end = 28.dp))
            }
        }
        item {
            FactGrid(
                listOf(
                    Triple(r.text(values.takeIf { it.isNotEmpty() }?.average()), "Average", color),
                    Triple("${values.size}", "Readings", null),
                    Triple(r.text(low?.second), low?.let { "Lowest · ${clock(it.first)}" } ?: "Lowest", null),
                    Triple(r.text(high?.second), high?.let { "Highest · ${clock(it.first)}" } ?: "Highest", null),
                ),
            )
        }
        if (asleep.isNotEmpty()) {
            item {
                FactGrid(
                    listOf(
                        Triple(r.text(asleep.average()), "Asleep · mean", colors.sleep),
                        Triple(r.text(awake.takeIf { it.isNotEmpty() }?.average()), "Awake · mean", color),
                        Triple(r.text(asleep.minOrNull()), "Asleep · lowest", null),
                        Triple(r.text(awake.minOrNull()), "Awake · lowest", null),
                    ),
                )
            }
        }
        item { TierShares("Readings by level", r.tiers, tierCounts(values, r.tiers), tints, "readings", r.ranges) }
    }
}

@Composable
fun ReadingPeriodContent(
    r: Reading,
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
    val color = r.color()
    val tints = r.tints()
    // Only the window's days, whatever the answer held.
    val days = days.filter { it.date >= from.toString() && it.date <= to.toString() }
    val byDate = days.associateBy { it.date }
    var picked by remember(tab, from, initialPick) { mutableStateOf(initialPick) }
    val perDay = monthsOf(from, to).flatMap { it.second }.map { d -> d to byDate[d.toString()]?.let(r::of) }
    // A year is drawn by month: each month's lowest, mean of its days, and highest.
    val slots: List<Pair<String, Spread3?>> = if (tab == "year") {
        monthsOf(from, to).map { (m, ds) -> m.atDay(1).format(MONTH) to merged(ds.map { d -> byDate[d.toString()]?.let(r::of) }) }
    } else {
        perDay.map { (d, s) -> d.format(DAY_NAME) to s }
    }
    val title = windowTitle(from, to, today, monthly = tab == "year")
    val nowMonth = if (tab == "year") monthsOf(from, to).indexOfFirst { it.first == java.time.YearMonth.from(today) }.takeIf { it >= 0 } else null
    val measured = perDay.mapNotNull { (d, s) -> s?.let { d to it } }
    val whole = merged(measured.map { it.second })
    val lowDay = measured.minByOrNull { it.second.min }
    val highDay = measured.maxByOrNull { it.second.max }
    val pick = picked?.let { slots.getOrNull(it) }
    Page(refreshing, onRefresh) {
        item { DetailBar(r.title, onBack) }
        item { Segments(DAY_TABS, tab, onTab) }
        item {
            FitCard {
                DayStepper(title, step, canForward, jumpAt, onJump)
                val s = pick?.second
                if (pick != null) {
                    Headline(pick.first, r.text(s?.avg), r.unit, s?.let { tints[tierOf(it.avg, r.tiers)] } ?: color, picked = true, trailing = s?.let { "range ${r.span(it)}" })
                } else {
                    Headline("Average", r.text(whole?.avg), r.unit, color, trailing = whole?.let { "range ${r.span(it)}" })
                }
                Spacer(Modifier.height(14.dp))
                RangeBars(
                    slots.map { (_, sp) -> sp?.let { it.min to it.max } },
                    slots.map { it.second?.avg },
                    color,
                    Modifier.bleed(CHART_BLEED).fillMaxWidth().height(200.dp).pickSlot(slots.size, picked, { picked = it }, axisRight = RANGE_GUTTER),
                    selected = picked, scale = true,
                    tints = slots.map { (_, sp) -> sp?.let { tints[tierOf(it.avg, r.tiers)] } },
                    low = if (r == Reading.SPO2) minOf(r.low, (whole?.min ?: r.low) - 1) else r.low,
                    high = r.high,
                )
                val axis = Modifier.bleed(CHART_BLEED).padding(end = RANGE_GUTTER)
                if (tab == "year") {
                    SlotAxis(monthsOf(from, to).map { it.first.month.name.take(1) }, axis, nowMonth)
                } else {
                    DayAxis(from, to, today, axis)
                }
            }
        }
        item {
            FactGrid(
                listOf(
                    Triple(r.text(lowDay?.second?.min), lowDay?.let { "Lowest · ${it.first.format(SHORT_DAY)}" } ?: "Lowest", null),
                    Triple(r.text(highDay?.second?.max), highDay?.let { "Highest · ${it.first.format(SHORT_DAY)}" } ?: "Highest", null),
                    Triple("${measured.size}", "Days measured", color),
                    Triple(r.text(measured.map { it.second.avg }.minOrNull()), "Calmest day mean".takeIf { r == Reading.STRESS } ?: "Lowest day mean", null),
                ),
            )
        }
        item { TierShares("Days by level", r.tiers, tierCounts(measured.map { it.second.avg }, r.tiers), tints, "days", r.ranges) }
    }
}

