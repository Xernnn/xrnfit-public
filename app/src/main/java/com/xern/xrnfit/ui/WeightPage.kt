package com.xern.xrnfit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.scale.deletionOf
import com.xern.xrnfit.data.BODY_TYPES
import com.xern.xrnfit.data.Band
import com.xern.xrnfit.data.BmiBand
import com.xern.xrnfit.data.Composition
import com.xern.xrnfit.data.DASH
import com.xern.xrnfit.data.Person
import com.xern.xrnfit.data.Sex
import com.xern.xrnfit.data.WeightDoc
import com.xern.xrnfit.data.Weighing
import com.xern.xrnfit.data.bmi
import com.xern.xrnfit.data.bmiBand
import com.xern.xrnfit.data.bmiBandOf
import com.xern.xrnfit.data.bodyOf
import com.xern.xrnfit.data.bodyTypeIndex
import com.xern.xrnfit.data.changeOver
import com.xern.xrnfit.data.clockOf
import com.xern.xrnfit.data.dayTitle
import com.xern.xrnfit.data.epochOf
import com.xern.xrnfit.data.fatBand
import com.xern.xrnfit.data.fatEdges
import com.xern.xrnfit.data.fatOf
import com.xern.xrnfit.data.goalProgress
import com.xern.xrnfit.data.kg2
import com.xern.xrnfit.data.kgPerWeek
import com.xern.xrnfit.data.lastEachDay
import com.xern.xrnfit.data.metabolicBand
import com.xern.xrnfit.data.muscleBand
import com.xern.xrnfit.data.proteinBand
import com.xern.xrnfit.data.signedKg
import com.xern.xrnfit.data.stepBack
import com.xern.xrnfit.data.visceralBand
import com.xern.xrnfit.data.waterBand
import com.xern.xrnfit.data.weeksToGoal
import com.xern.xrnfit.data.weighedWhen
import com.xern.xrnfit.data.weightTrend
import com.xern.xrnfit.data.windowOf
import com.xern.xrnfit.data.windowBackOf
import com.xern.xrnfit.data.nearestIndex
import com.xern.xrnfit.data.windowTitle
import com.xern.xrnfit.data.whenOf
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

private val RANGES = listOf("week" to "W", "month" to "M", "quarter" to "3M", "year" to "Y", "all" to "All")
private val SHORT_DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val DAY_NAME = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

/**
 * The stretch a weight or body-fat chart shows: its tab, its days (the last 7, 30, 90 or 365 to
 * today, or a whole window further back; All from the first weighing), and how many windows back.
 */
data class WeighRange(
    val range: String,
    val from: LocalDate,
    val to: LocalDate,
    val today: LocalDate,
    val back: Long = 0,
    /** A day picked on the title: its weighing, or the nearest, is shown picked. */
    val focus: LocalDate? = null,
    /** Goes to the window holding a picked day; null for no picker (All). */
    val jump: ((LocalDate) -> Unit)? = null,
) {
    val title: String get() = windowTitle(from, to, today)
}

/** Weight, or body fat ([focus] FAT): two pages, each with its own chart and figures. */
@Composable
fun WeightPage(focus: Metric, onBack: () -> Unit, weighIn: (() -> Unit)?) {
    val model = LocalModel.current ?: return
    var range by rememberSaveable { mutableStateOf("quarter") }
    var back by rememberSaveable { mutableLongStateOf(0) }
    var picked by rememberSaveable { mutableStateOf<Long?>(null) } // epoch day picked on the title
    val today = LocalDate.now()
    val recent = rememberDoc<WeightDoc>("api/v1/health/weight?from=${today.minusDays(120)}&to=$today")
    val period = if (range == "all") null else windowOf(range, today, back)
    val shown = rememberDoc<WeightDoc>("api/v1/health/weight?from=${period?.first ?: "2000-01-01"}&to=${period?.second ?: today}")
    // Deleted here, and gone from the page before the hub has heard.
    var deleted by remember { mutableStateOf(emptySet<String?>()) }
    val weighings = shown.value?.weighings.orEmpty().filter { it.id == null || it.id !in deleted }
    val recentShown = recent.value?.weighings.orEmpty().filter { it.id == null || it.id !in deleted }
    val delete: (Weighing) -> Unit = { w ->
        model.deleteWeighing(w, recentShown)
        deleted = deleted + w.id
    }
    val first = remember(weighings) { lastEachDay(weighings).firstOrNull()?.first }
    val r = WeighRange(
        range, period?.first ?: first ?: today.minusDays(29), period?.second ?: today, today, back,
        focus = picked?.let(LocalDate::ofEpochDay),
        jump = { d -> picked = d.toEpochDay(); back = windowBackOf(range, today, d) },
    )
    val onRange: (String) -> Unit = { range = it; back = 0; picked = null }
    val step: (Long) -> Unit = { back = stepBack(back, it); picked = null }
    val refresh = { recent.refresh(); shown.refresh() }
    CompositionLocalProvider(LocalPageProblem provides problemOf(recent, shown)) {
        if (focus == Metric.FAT) {
            BodyFatContent(recentShown, weighings, r, onRange, step, model.person, recent.loading || shown.loading, refresh, onBack, weighIn)
        } else {
            WeightContent(recentShown, weighings, r, onRange, step, model.person, model.weightGoalKg, recent.loading || shown.loading, refresh, onBack, weighIn, delete = delete)
        }
    }
}

/** The tab, the period's arrows, and what the chart's figure is while nothing is touched. */
@Composable
private fun RangeHead(r: WeighRange, onRange: (String) -> Unit, step: (Long) -> Unit) {
    Segments(RANGES, r.range, onRange)
    Spacer(Modifier.height(4.dp))
    if (r.range == "all") {
        Text(r.title, Modifier.fillMaxWidth().padding(vertical = 12.dp), style = Type.cardTitle, color = colors.text, textAlign = TextAlign.Center)
    } else {
        DayStepper(r.title, step, r.back > 0, r.focus ?: r.to, r.jump)
    }
}

@Composable
fun WeightContent(
    recent: List<Weighing>,
    shown: List<Weighing>,
    r: WeighRange,
    onRange: (String) -> Unit = {},
    step: (Long) -> Unit = {},
    person: Person? = null,
    goalKg: Double? = null,
    refreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    onBack: () -> Unit = {},
    weighIn: (() -> Unit)? = null,
    initialPick: Int? = null,
    delete: ((Weighing) -> Unit)? = null,
) {
    var listOpen by rememberSaveable { mutableStateOf(false) }
    val recentDays = remember(recent) { lastEachDay(recent) }
    val kgDays = recentDays.map { (d, w) -> d to w.kg }
    val latest = recent.maxByOrNull { epochOf(it.at) ?: 0L }
    val sinceLast = weightTrend(recent).sincePrevious
    Page(refreshing, onRefresh) {
        item {
            DetailBar("Weight", onBack) {
                if (weighIn != null) SmallAction("Weigh in", colors.weight, onClick = weighIn)
            }
        }
        item { GoalCard(latest, kgDays, goalKg, sinceLast, r.today) }
        item { WeightChart(shown, r, onRange, step, goalKg, initialPick, listOpen) { listOpen = !listOpen } }
        if (listOpen) item { WeighingList(shown, person, delete) }
        item { WeightFigures(kgDays, shown, goalKg, latest?.kg) }
        if (person != null && latest != null) bmi(latest.kg, person.heightCm)?.let { b -> item { BmiCard(b) } }
    }
}

/**
 * Renpho's gauge, filled for the way from the first weighing of the last four months to the goal,
 * with the latest weight and when it was. Under it: what's left to the goal, the weeks to it at the
 * last 30 days' pace, and the change since the weighing before.
 */
@Composable
private fun GoalCard(latest: Weighing?, kgDays: List<Pair<LocalDate, Double>>, goal: Double?, sinceLast: Double?, today: LocalDate) {
    val lastMonth = kgDays.filter { latest != null && !it.first.isBefore(kgDays.last().first.minusDays(30)) }
    val pace = kgPerWeek(lastMonth.map { (d, v) -> midnightOf(d) to v })
    val weeks = if (goal != null && latest != null) weeksToGoal(latest.kg, goal, pace) else null
    val start = kgDays.firstOrNull()?.second
    val fraction = if (goal != null && latest != null && start != null) goalProgress(start, latest.kg, goal) else 0f
    FitCard(tint = colors.weight) {
        Box(Modifier.fillMaxWidth().height(196.dp), Alignment.Center) {
            GoalGauge(fraction, colors.weight, Modifier.size(196.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                ValueUnit(latest?.let { String.format(Locale.ENGLISH, "%.2f", it.kg) } ?: DASH, "kg", color = colors.text, style = Type.hero)
                Text(latest?.let { w -> epochOf(w.at)?.let { weighedWhen(it, today) } } ?: DASH, style = Type.small, color = colors.muted)
                if (goal != null) Text("Goal ${String.format(Locale.ENGLISH, "%.1f", goal)}", Modifier.padding(top = 2.dp), style = Type.label, color = colors.weight)
            }
        }
        Row(Modifier.fillMaxWidth()) {
            if (goal != null && latest != null) {
                Stat(String.format(Locale.ENGLISH, "%.2f", abs(latest.kg - goal)), "kg to go", Modifier.weight(1f))
                Stat(weeks?.let { "~${it.roundToLong()} wk" } ?: DASH, "at this pace", Modifier.weight(1f))
            } else {
                Stat(signedKg(changeOver(kgDays, 7)), "7 days", Modifier.weight(1f))
                Stat(signedKg(changeOver(kgDays, 30)), "30 days", Modifier.weight(1f))
            }
            Stat(signedKg(sinceLast), "since last", Modifier.weight(1f))
        }
    }
}

/**
 * The weight over the period, one point a day (its last weighing), spaced by date, with the goal
 * when it's in range. A finger on it reads that day's weighing: when, the weight, and the change
 * since the day before it; the figure above returns to the period's change when it lifts.
 */
@Composable
private fun WeightChart(
    shown: List<Weighing>,
    r: WeighRange,
    onRange: (String) -> Unit,
    step: (Long) -> Unit,
    goal: Double?,
    initialPick: Int?,
    listOpen: Boolean,
    toggleList: () -> Unit,
) {
    val daily = remember(shown) { lastEachDay(shown) }
    val points = daily.map { (d, w) -> d to w.kg }
    var picked by remember(r.range, r.from, r.focus, daily.isEmpty()) { mutableStateOf(r.focus?.let { f -> nearestIndex(daily.map { it.first }, f) } ?: initialPick) }
    FitCard(padding = 16.dp) {
        RangeHead(r, onRange, step)
        val p = picked?.let { i -> daily.getOrNull(i)?.let { i to it } }
        if (p != null) {
            val (i, dw) = p
            val before = daily.getOrNull(i - 1)
            Headline(
                "${dayTitle(dw.first, r.today)} · ${clockOf(dw.second.at)}", kg2(dw.second.kg), "kg", colors.weight, picked = true,
                trailing = before?.let { "${signedKg(dw.second.kg - it.second.kg)} since ${it.first.format(SHORT_DAY)}" },
            )
        } else if (points.size >= 2) {
            Headline(
                "Since ${points.first().first.format(SHORT_DAY)}", signedKg(points.last().second - points.first().second), "kg", colors.weight,
                trailing = "${kg2(points.first().second)} → ${kg2(points.last().second)}",
            )
        } else {
            Headline("Latest", kg2(points.lastOrNull()?.second), "kg", colors.weight)
        }
        Spacer(Modifier.height(10.dp))
        if (points.isEmpty()) {
            Empty("No weighings")
        } else {
            DayLine(
                points, r.from, r.to, colors.weight, Modifier.bleed(CHART_BLEED).fillMaxWidth().height(220.dp),
                picked = picked, onPick = { picked = it },
                value = { "${kg2(it)} kg" }, caption = { i -> points[i].first.format(DAY_NAME) },
                goal = goal, minSpan = 1.0,
            )
            DayAxis(r.from, r.to, r.today, Modifier.bleed(CHART_BLEED).padding(end = SCALE_GUTTER))
        }
        Spacer(Modifier.height(6.dp))
        ExpandRow("All weighings", "${shown.size}", listOpen, padded = false, onClick = toggleList)
    }
}

/**
 * The figures that matter for a weight: the change over 7, 30 and 90 days to the latest, the pace
 * a week over the last 30 days, and the lowest and highest of the period shown. Changes towards
 * the goal are green, away from it amber.
 */
@Composable
private fun WeightFigures(kgDays: List<Pair<LocalDate, Double>>, shown: List<Weighing>, goal: Double?, latest: Double?) {
    val shownDays = lastEachDay(shown).map { (d, w) -> d to w.kg }
    val lowest = shownDays.minByOrNull { it.second }
    val highest = shownDays.maxByOrNull { it.second }
    val last30 = kgDays.filter { kgDays.isNotEmpty() && !it.first.isBefore(kgDays.last().first.minusDays(30)) }
    val pace = kgPerWeek(last30.map { (d, v) -> midnightOf(d) to v })
    val good = colors.good
    val warn = colors.warn
    fun tint(change: Double?): Color? {
        if (change == null || goal == null || latest == null || abs(change) < 0.005) return null
        return if ((change < 0) == (latest > goal)) good else warn
    }
    val c7 = changeOver(kgDays, 7)
    val c30 = changeOver(kgDays, 30)
    val c90 = changeOver(kgDays, 90)
    FactGrid(
        listOf(
            Triple(signedKg(c7), "7 days", tint(c7)),
            Triple(signedKg(c30), "30 days", tint(c30)),
            Triple(signedKg(c90), "90 days", tint(c90)),
            Triple(signedKg(pace), "kg a week", tint(pace)),
            Triple(kg2(lowest?.second), lowest?.let { "Lowest · ${it.first.format(SHORT_DAY)}" } ?: "Lowest", null),
            Triple(kg2(highest?.second), highest?.let { "Highest · ${it.first.format(SHORT_DAY)}" } ?: "Highest", null),
        ),
    )
}

/** "+0.4", "−0.2", "0.0": a change to a tenth with its sign, never "−0.0". */
private fun signedTenth(change: Double): String = when {
    abs(change) < 0.05 -> "0.0"
    change > 0 -> String.format(Locale.ENGLISH, "+%.1f", change)
    else -> String.format(Locale.ENGLISH, "−%.1f", -change)
}

/** BMI on its four bands. */
@Composable
private fun BmiCard(value: Double) {
    val band = bmiBand(value)
    val tint = when (band) {
        BmiBand.UNDER -> colors.rem
        BmiBand.NORMAL -> colors.good
        BmiBand.OVER -> colors.warn
        BmiBand.OBESE -> colors.bad
    }
    FitCard(padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("BMI", Modifier.weight(1f), style = Type.cardTitle, color = colors.text)
            Text(String.format(Locale.ENGLISH, "%.1f", value), style = Type.number, color = colors.text)
            Spacer(Modifier.width(8.dp))
            Pill(band.label, tint)
        }
        Spacer(Modifier.height(12.dp))
        BmiScale(value, Modifier.fillMaxWidth())
    }
}

@Composable
private fun Pill(text: String, tint: Color) {
    Text(
        text,
        Modifier.clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.16f)).padding(horizontal = 9.dp, vertical = 2.dp),
        style = Type.tiny,
        color = tint,
        maxLines = 1,
    )
}

// ---- body fat ---------------------------------------------------------------------------------------

/** A body figure for the tiles: its name, how it's shown, its band and that band's edges, and its days. */
private data class Measure(
    val name: String,
    val value: String,
    val unit: String,
    val band: Band?,
    val v: Double,
    val low: Double?,
    val high: Double?,
    val days: List<Pair<LocalDate, Double>>,
)

private fun measures(b: Composition, p: Person?, comp: List<Pair<LocalDate, Composition>>): List<Measure> {
    fun f(v: Double, d: Int) = if (v.isNaN()) DASH else String.format(Locale.ENGLISH, "%.${d}f", v)
    fun days(of: (Composition) -> Double) = comp.map { (d, c) -> d to of(c) }.filter { it.second.isFinite() }
    val male = p?.sex != Sex.FEMALE
    return listOf(
        Measure("Muscle", f(b.muscleKg, 1), "kg", p?.let { muscleBand(b.muscleKg, it.heightCm, it.sex) }, b.muscleKg, null, null, days { it.muscleKg }),
        Measure("Water", f(b.waterPercent, 1), "%", p?.let { waterBand(b.waterPercent, it.sex) }, b.waterPercent, if (male) 50.0 else 45.0, if (male) 66.0 else 61.0, days { it.waterPercent }),
        Measure("Visceral fat", f(b.visceral, 0), "", visceralBand(b.visceral), b.visceral, null, 10.0, days { it.visceral }),
        Measure("Protein", f(b.proteinPercent, 1), "%", proteinBand(b.proteinPercent), b.proteinPercent, 16.0, 20.1, days { it.proteinPercent }),
        Measure("Bone", f(b.boneKg, 1), "kg", null, b.boneKg, null, null, days { it.boneKg }),
        Measure("Met. age", f(b.metabolicAge, 0), "y", p?.let { metabolicBand(b.metabolicAge, it.age) }, b.metabolicAge, null, null, days { it.metabolicAge }),
    )
}

@Composable
fun BodyFatContent(
    recent: List<Weighing>,
    shown: List<Weighing>,
    r: WeighRange,
    onRange: (String) -> Unit = {},
    step: (Long) -> Unit = {},
    person: Person? = null,
    refreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    onBack: () -> Unit = {},
    weighIn: (() -> Unit)? = null,
    initialPick: Int? = null,
) {
    var open by rememberSaveable { mutableStateOf<String?>(null) } // a tile, "type" or "all"
    val body = recent.filter { bodyOf(it, person) != null }.maxByOrNull { epochOf(it.at) ?: 0L }?.let { bodyOf(it, person) }
    // Each day's last weighing with body figures, and those figures.
    val comp = remember(shown, person) { lastEachDay(shown.filter { bodyOf(it, person) != null }).mapNotNull { (d, w) -> bodyOf(w, person)?.let { d to (w to it.first) } } }
    Page(refreshing, onRefresh) {
        item {
            DetailBar("Body fat", onBack) {
                if (weighIn != null) SmallAction("Weigh in", colors.weight, onClick = weighIn)
            }
        }
        item { FatHead(recent, person, r.today) }
        item { FatChart(comp, person, r, onRange, step, initialPick) }
        if (comp.isNotEmpty()) item { MassCard(comp, r) }
        if (body != null) {
            val list = measures(body.first, person, comp.map { (d, wc) -> d to wc.second })
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    list.chunked(3).forEach { row ->
                        Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { m -> MeasureTile(m, r, open == m.name, Modifier.weight(1f).fillMaxHeight()) { open = if (open == m.name) null else m.name } }
                        }
                        row.firstOrNull { it.name == open }?.let { MeasureDetail(it) }
                    }
                }
            }
            item {
                RowsCard {
                    val type = if (person != null) bodyTypeIndex(fatBand(body.first.fatPercent, person.sex), muscleBand(body.first.muscleKg, person.heightCm, person.sex)) else null
                    ExpandRow("Body type", type?.let { BODY_TYPES[it] } ?: DASH, open == "type") { open = if (open == "type") null else "type" }
                    if (open == "type" && type != null) BodyTypeGrid(type)
                    RowDivider()
                    ExpandRow("All 12 measures", if (body.second) "Old scale app" else "", open == "all") { open = if (open == "all") null else "all" }
                    if (open == "all") AllMeasures(body.first, person)
                }
            }
        }
    }
}

/** Body fat's head: the latest figure on its bands, with the masses it splits the weight into. */
@Composable
private fun FatHead(recent: List<Weighing>, person: Person?, today: LocalDate) {
    val timed = recent.mapNotNull { w -> epochOf(w.at)?.let { t -> fatOf(w, person)?.let { Triple(t, it, w) } } }.sortedBy { it.first }
    val last = timed.lastOrNull()
    val fat = last?.second
    val band = if (fat != null && person != null) fatBand(fat, person.sex) else null
    val daily = lastEachDay(timed.map { it.third }).mapNotNull { (d, w) -> fatOf(w, person)?.let { d to it } }
    val (low, high) = fatEdges(person?.sex ?: Sex.MALE)
    FitCard(tint = colors.awake) {
        Row(verticalAlignment = Alignment.Bottom) {
            ValueUnit(fat?.let { String.format(Locale.ENGLISH, "%.1f", it) } ?: DASH, "%", Modifier.weight(1f), colors.text, Type.hero)
            if (band != null) Box(Modifier.padding(bottom = 12.dp)) { Pill(band.label, bandColor(band)) }
        }
        Text(last?.let { weighedWhen(it.first, today) } ?: DASH, style = Type.small, color = colors.muted)
        if (fat != null) {
            Spacer(Modifier.height(14.dp))
            RangeBar(fat, low, high, Modifier.fillMaxWidth().height(20.dp))
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Text("Low", Modifier.weight(1f), style = Type.tiny, color = colors.muted, textAlign = TextAlign.Center)
                Text("Standard ${low.roundToLong()}–${high.roundToLong()}", Modifier.weight(1f), style = Type.tiny, color = colors.muted, textAlign = TextAlign.Center)
                Text("High", Modifier.weight(1f), style = Type.tiny, color = colors.muted, textAlign = TextAlign.Center)
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth()) {
            val kg = last?.third?.kg
            Stat(if (fat != null && kg != null) String.format(Locale.ENGLISH, "%.1f", kg * fat / 100) else DASH, "fat kg", Modifier.weight(1f))
            Stat(if (fat != null && kg != null) String.format(Locale.ENGLISH, "%.1f", kg * (100 - fat) / 100) else DASH, "lean kg", Modifier.weight(1f))
            Stat(changeOver(daily, 30)?.let(::signedTenth) ?: DASH, "30 days", Modifier.weight(1f))
        }
    }
}

/** Body fat a day over the period, on its Low, Standard and High bands. */
@Composable
private fun FatChart(comp: List<Pair<LocalDate, Pair<Weighing, Composition>>>, person: Person?, r: WeighRange, onRange: (String) -> Unit, step: (Long) -> Unit, initialPick: Int?) {
    val points = comp.map { (d, wc) -> d to wc.second.fatPercent }
    var picked by remember(r.range, r.from, r.focus, comp.isEmpty()) { mutableStateOf(r.focus?.let { f -> nearestIndex(comp.map { it.first }, f) } ?: initialPick) }
    val (low, high) = fatEdges(person?.sex ?: Sex.MALE)
    val bands = if (person == null) emptyList() else listOf(
        ChartBand(0.0, low, colors.rem, "Low"),
        ChartBand(low, high, colors.good, "Standard"),
        ChartBand(high, 100.0, colors.warn, "High"),
    )
    FitCard(padding = 16.dp) {
        RangeHead(r, onRange, step)
        val p = picked?.let { i -> comp.getOrNull(i) }
        if (p != null) {
            val (d, wc) = p
            Headline(
                "${dayTitle(d, r.today)} · ${clockOf(wc.first.at)}", String.format(Locale.ENGLISH, "%.1f", wc.second.fatPercent), "%", colors.awake, picked = true,
                trailing = person?.let { fatBand(wc.second.fatPercent, it.sex).label },
            )
        } else if (points.size >= 2) {
            Headline(
                "Since ${points.first().first.format(SHORT_DAY)}", signedTenth(points.last().second - points.first().second), "%", colors.awake,
                trailing = String.format(Locale.ENGLISH, "%.1f → %.1f", points.first().second, points.last().second),
            )
        } else {
            Headline("Latest", points.lastOrNull()?.let { String.format(Locale.ENGLISH, "%.1f", it.second) } ?: DASH, "%", colors.awake)
        }
        Spacer(Modifier.height(10.dp))
        if (points.isEmpty()) {
            Empty("No body fat yet")
        } else {
            DayLine(
                points, r.from, r.to, colors.awake, Modifier.bleed(CHART_BLEED).fillMaxWidth().height(200.dp),
                picked = picked, onPick = { picked = it },
                value = { String.format(Locale.ENGLISH, "%.1f %%", it) }, caption = { i -> points[i].first.format(DAY_NAME) },
                bands = bands, minSpan = 2.0, fill = false,
            )
            DayAxis(r.from, r.to, r.today, Modifier.bleed(CHART_BLEED).padding(end = SCALE_GUTTER))
        }
    }
}

/** Fat mass and lean mass a day, each on its own scale so both changes show, read together by one finger. */
@Composable
private fun MassCard(comp: List<Pair<LocalDate, Pair<Weighing, Composition>>>, r: WeighRange) {
    var picked by remember(r.range, r.from) { mutableStateOf<Int?>(null) }
    val fat = comp.map { (d, wc) -> d to wc.second.fatKg }
    val lean = comp.map { (d, wc) -> d to wc.second.leanKg }
    val i = picked?.takeIf { it in comp.indices } ?: comp.lastIndex
    fun kg(v: Double?) = v?.let { String.format(Locale.ENGLISH, "%.1f", it) } ?: DASH
    FitCard(padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Mass", Modifier.weight(1f), style = Type.cardTitle, color = colors.text)
            Text(comp.getOrNull(i)?.first?.let { dayTitle(it, r.today) } ?: "", style = Type.label, color = if (picked != null) colors.text else colors.muted)
        }
        listOf(Triple("Fat", fat, colors.awake), Triple("Lean", lean, colors.weight)).forEach { (name, pts, tint) ->
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Key(tint, name)
                Spacer(Modifier.weight(1f))
                ValueUnit(kg(pts.getOrNull(i)?.second), "kg", color = colors.text, style = Type.number)
                Spacer(Modifier.width(10.dp))
                Text(
                    if (pts.size >= 2) signedTenth(pts.last().second - pts.first().second) else DASH,
                    Modifier.width(44.dp), style = Type.small, color = colors.muted, textAlign = TextAlign.End,
                )
            }
            Spacer(Modifier.height(4.dp))
            DayLine(
                pts, r.from, r.to, tint, Modifier.bleed(CHART_BLEED).fillMaxWidth().height(96.dp),
                picked = picked, onPick = { picked = it },
                value = { "${kg(it)} kg" }, caption = { k -> pts[k].first.format(DAY_NAME) }, minSpan = 0.6, fill = false,
            )
        }
        DayAxis(r.from, r.to, r.today, Modifier.bleed(CHART_BLEED).padding(end = SCALE_GUTTER))
    }
}

@Composable
private fun ExpandRow(label: String, value: String, open: Boolean, padded: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 52.dp).padding(horizontal = if (padded) 18.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = Type.body, color = colors.text)
        Text(value, style = Type.label, color = colors.muted)
        Icon(if (open) Icons.Filled.KeyboardArrowDown else Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = colors.muted)
    }
}

@Composable
private fun bandColor(band: Band?): Color = when (band) {
    Band.STANDARD -> colors.good
    Band.LOW -> colors.rem
    Band.HIGH -> colors.warn
    Band.VERY_HIGH -> colors.bad
    null -> colors.muted
}

@Composable
private fun MeasureTile(m: Measure, r: WeighRange, open: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val tint = bandColor(m.band)
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(colors.card)
            .then(if (open) Modifier.border(1.5.dp, tint, RoundedCornerShape(16.dp)) else Modifier)
            .clickable(onClick = onClick).padding(12.dp).heightIn(min = 64.dp),
    ) {
        Text(m.name, style = Type.small, color = colors.muted, maxLines = 1)
        ValueUnit(m.value, m.unit.ifEmpty { null }, color = colors.text, style = Type.cardTitle)
        if (m.band != null) {
            Spacer(Modifier.height(4.dp))
            Pill(if (m.name == "Met. age" && m.band == Band.STANDARD) "Younger" else m.band.label, tint)
        }
        if (m.days.size >= 2) {
            Spacer(Modifier.height(8.dp))
            DayLine(m.days, r.from, r.to, if (m.band != null) tint else colors.muted, Modifier.fillMaxWidth().height(24.dp), scale = false, fill = false, minSpan = 0.0001, stroke = 1.6f)
        }
    }
}

@Composable
private fun MeasureDetail(m: Measure) {
    FitCard(padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(m.name, Modifier.weight(1f), style = Type.cardTitle, color = colors.text)
            Text("${m.value} ${m.unit}".trim(), style = Type.number, color = bandColor(m.band))
        }
        if (m.low != null && m.high != null && !m.v.isNaN()) {
            Spacer(Modifier.height(12.dp))
            RangeBar(m.v, m.low, m.high, Modifier.fillMaxWidth().height(20.dp))
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Text("Low", Modifier.weight(1f), style = Type.tiny, color = colors.muted, textAlign = TextAlign.Center)
                Text("Standard", Modifier.weight(1f), style = Type.tiny, color = colors.good, textAlign = TextAlign.Center)
                Text("High", Modifier.weight(1f), style = Type.tiny, color = colors.muted, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun BodyTypeGrid(mine: Int) {
    Column(Modifier.padding(horizontal = 18.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        BODY_TYPES.chunked(3).forEachIndexed { r, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(listOf("High fat", "Fat", "Low fat")[r], Modifier.width(52.dp), style = Type.tiny, color = colors.muted)
                row.forEachIndexed { c, name ->
                    val me = r * 3 + c == mine
                    Text(
                        name,
                        Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                            .background(if (me) colors.good.copy(alpha = 0.16f) else colors.card2)
                            .then(if (me) Modifier.border(1.5.dp, colors.good, RoundedCornerShape(10.dp)) else Modifier)
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                        style = Type.tiny,
                        color = if (me) colors.good else colors.muted,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                    )
                }
            }
        }
        Row(Modifier.padding(start = 56.dp)) {
            listOf("Low muscle", "Muscle", "High muscle").forEach { Text(it, Modifier.weight(1f), style = Type.tiny, color = colors.muted, textAlign = TextAlign.Center) }
        }
    }
}

@Composable
private fun AllMeasures(b: Composition, p: Person?) {
    val f = { v: Double, d: Int -> if (v.isNaN()) DASH else String.format(Locale.ENGLISH, "%.${d}f", v) }
    Column(Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) {
        listOf(
            Triple("Body fat", "${f(b.fatPercent, 1)} %", p?.let { fatBand(b.fatPercent, it.sex) }),
            Triple("Fat mass", "${f(b.fatKg, 2)} kg", null),
            Triple("Fat-free mass", "${f(b.leanKg, 2)} kg", null),
            Triple("Muscle mass", "${f(b.muscleKg, 2)} kg", p?.let { muscleBand(b.muscleKg, it.heightCm, it.sex) }),
            Triple("Skeletal muscle", "${f(b.skeletalPercent, 1)} %", null),
            Triple("Body water", "${f(b.waterPercent, 1)} %", p?.let { waterBand(b.waterPercent, it.sex) }),
            Triple("Protein", "${f(b.proteinPercent, 1)} %", proteinBand(b.proteinPercent)),
            Triple("Bone mass", "${f(b.boneKg, 2)} kg", null),
            Triple("Visceral fat", f(b.visceral, 0), visceralBand(b.visceral)),
            Triple("BMI", f(b.bmi, 1), bmiBandOf(b.bmi)),
            Triple("Basal metabolism", "${f(b.bmr, 0)} kcal", null),
            Triple("Metabolic age", f(b.metabolicAge, 0), p?.let { metabolicBand(b.metabolicAge, it.age) }),
        ).forEach { (name, value, band) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f), style = Type.body, color = colors.text)
                Text(value, style = Type.number, color = if (band != null) bandColor(band) else colors.text)
            }
        }
    }
}

@Composable
private fun WeighingList(shown: List<Weighing>, person: Person?, delete: ((Weighing) -> Unit)? = null) {
    val ordered = shown.sortedByDescending { epochOf(it.at) ?: 0 }
    var asking by remember { mutableStateOf<Weighing?>(null) }
    RowsCard {
        ordered.take(60).forEachIndexed { i, w ->
            if (i > 0) RowDivider()
            val fat = fatOf(w, person)
            // A tap offers Delete, for a weighing the hub can name (a guest's that was saved as the owner's).
            val canDelete = delete != null && deletionOf(w) != null
            SettingRow(whenOf(w.at), fat?.let { String.format(Locale.ENGLISH, "%.1f%%", it) }, onClick = if (canDelete) ({ asking = w }) else null) {
                Box {
                    Column(horizontalAlignment = Alignment.End) {
                        Text("${kg2(w.kg)} kg", style = Type.number, color = colors.text)
                        Text(signedKg(ordered.getOrNull(i + 1)?.let { w.kg - it.kg }), style = Type.small, color = colors.muted)
                    }
                    DropdownMenu(asking == w, { asking = null }, containerColor = colors.card2) {
                        DropdownMenuItem(
                            text = { Text("Delete", style = Type.body, color = colors.bad) },
                            onClick = {
                                asking = null
                                delete?.invoke(w)
                            },
                        )
                    }
                }
            }
        }
    }
}
