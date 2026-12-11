package com.xern.xrnfit.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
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
import com.xern.xrnfit.data.DaysDoc
import com.xern.xrnfit.data.HealthDay
import com.xern.xrnfit.data.HealthNow
import com.xern.xrnfit.data.count
import com.xern.xrnfit.data.datesFrom
import com.xern.xrnfit.data.monthlyMeans
import com.xern.xrnfit.data.records
import com.xern.xrnfit.data.periodBackOf
import com.xern.xrnfit.data.periodOf
import com.xern.xrnfit.data.slotOf
import com.xern.xrnfit.data.periodTitle
import com.xern.xrnfit.data.stepBack
import com.xern.xrnfit.data.stepTier
import com.xern.xrnfit.data.tierTally
import com.xern.xrnfit.data.toNextText
import com.xern.xrnfit.data.yearSpans
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CancellationException

/** A daily amount the hub sums: steps, distance or active energy. */
enum class Amount(val title: String, val unit: String?) {
    STEPS("Steps", null),
    DISTANCE("Distance", "km"),
    ENERGY("Active energy", "kcal"),
    ;

    fun of(d: HealthDay): Double? = when (this) {
        STEPS -> d.steps
        DISTANCE -> d.distance
        ENERGY -> d.activeEnergy
    }?.takeIf { it > 0 }

    /** The number alone; distance comes in metres and shows in kilometres. */
    fun text(v: Double?): String = when (this) {
        DISTANCE -> km(v)
        else -> count(v)
    }

    /** The number with its unit, for a sentence or a list. */
    fun said(v: Double?): String = when (this) {
        STEPS -> "${count(v)} steps"
        DISTANCE -> "${km(v)} km"
        ENERGY -> "${count(v)} kcal"
    }
}

@Composable
fun Amount.color(): Color = when (this) {
    Amount.STEPS -> colors.steps
    Amount.DISTANCE -> colors.steps
    Amount.ENERGY -> colors.energy
}

val PERIOD_TABS = listOf("week" to "Week", "month" to "Month", "year" to "Year", "all" to "All")
private val MONTH = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)
private val SHORT_DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val DAY_LONG = DateTimeFormatter.ofPattern("EEE d MMM yyyy", Locale.ENGLISH)
private val DAY_NAME = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

/** A distance or active-energy page: Week, Month, Year and All, from the hub's days. */
@Composable
fun AmountPage(amount: Amount, onBack: () -> Unit) {
    val model = LocalModel.current ?: return
    var tab by rememberSaveable { mutableStateOf("week") }
    var back by rememberSaveable { mutableLongStateOf(0) }
    val goal = if (amount == Amount.STEPS) model.stepsGoal else null
    TotalsTab(amount, tab, PERIOD_TABS, back, goal, { tab = it; back = 0 }, { back = stepBack(back, it) }, onBack) { back = it }
}

/** The Week, Month, Year or All tab of an amount's page, fetched and drawn. */
@Composable
fun TotalsTab(
    amount: Amount,
    tab: String,
    tabs: List<Pair<String, String>>,
    back: Long,
    goal: Int?,
    onTab: (String) -> Unit,
    step: (Long) -> Unit,
    onBack: () -> Unit,
    /** Sets how many periods back, for a date picked on the title. */
    setBack: (Long) -> Unit,
) {
    val today = LocalDate.now()
    // The day picked on the title, as an epoch day: its period is shown with it picked.
    var focus by rememberSaveable(tab) { mutableStateOf<Long?>(null) }
    val (from, to) = periodOf(tab, today, back)
    var picked by remember(tab, back, focus) { mutableStateOf(focus?.let { slotOf(from, to, LocalDate.ofEpochDay(it), monthly = tab == "year") }) }
    val jump: (LocalDate) -> Unit = { d ->
        focus = d.toEpochDay()
        setBack(periodBackOf(tab, today, d))
    }
    if (tab == "all") {
        val now = rememberDoc<HealthNow>("api/v1/health")
        val first = now.value?.held?.first?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val all = rememberAllDays(first, today)
        CompositionLocalProvider(LocalPageProblem provides problemOf(now, all)) {
            TotalsContent(
                amount, tab, tabs, first ?: today, today, today, all.value.orEmpty(), goal, picked, { picked = it },
                onTab, step, false, all.loading, all::refresh, onBack,
            )
        }
    } else {
        val days = rememberDoc<DaysDoc>("api/v1/health/days?from=$from&to=${minOf(to, today)}")
        // The period before, for its tiers in grey; only steps have tiers.
        val (beforeFrom, beforeTo) = periodOf(tab, today, back + 1)
        val before = if (goal != null && amount == Amount.STEPS) rememberDoc<DaysDoc>("api/v1/health/days?from=$beforeFrom&to=$beforeTo") else null
        CompositionLocalProvider(LocalPageProblem provides problemOf(days)) {
            TotalsContent(
                amount, tab, tabs, from, to, today, days.value?.days.orEmpty(), goal, picked, { picked = it },
                onTab, step, back > 0, days.loading, { days.refresh(); before?.refresh() }, onBack,
                jumpAt = focus?.let(LocalDate::ofEpochDay) ?: minOf(to, today), onJump = jump,
                before = before?.value?.days, beforeFrom = beforeFrom, beforeTo = beforeTo,
            )
        }
    }
}

/**
 * Every day from [first]'s year to [today], a calendar year a request (the hub gives at most 400
 * days at once). Past years are asked for once a session; this year again after each upload.
 */
@Composable
fun rememberAllDays(first: LocalDate?, today: LocalDate): Doc<List<HealthDay>> {
    val model = LocalModel.current ?: return remember { Doc(null) }
    val spans = remember(first, today) { first?.let { yearSpans(it, today) }.orEmpty() }
    val doc = remember(spans) {
        Doc(spans.mapNotNull { (from, to) -> model.cached<DaysDoc>("api/v1/health/days?from=$from&to=$to") }.flatMap { it.days }.takeIf { it.isNotEmpty() })
    }
    LaunchedEffect(spans, doc.asks, model.uploads) {
        if (spans.isEmpty()) return@LaunchedEffect
        doc.loading = doc.asks > 0
        val got = ArrayList<HealthDay>()
        for ((from, to) in spans) {
            val path = "api/v1/health/days?from=$from&to=$to"
            val old = model.cached<DaysDoc>(path)
            val fresh = if (old != null && to.year < today.year) {
                old
            } else {
                try {
                    model.fetch(path, DaysDoc.serializer())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    doc.failed = e.message
                    old
                }
            }
            fresh?.let { got += it.days }
        }
        doc.value = got
        doc.loading = false
    }
    return doc
}

/** A slot of a totals chart: its name when picked, and its figure. */
private data class Slot(val label: String, val value: Double?)

@Composable
fun TotalsContent(
    amount: Amount,
    tab: String,
    tabs: List<Pair<String, String>>,
    from: LocalDate,
    to: LocalDate,
    today: LocalDate,
    days: List<HealthDay>,
    goal: Int?,
    picked: Int? = null,
    onPick: (Int?) -> Unit = {},
    onTab: (String) -> Unit = {},
    step: (Long) -> Unit = {},
    canForward: Boolean = false,
    refreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    onBack: () -> Unit = {},
    jumpAt: LocalDate? = null,
    onJump: ((LocalDate) -> Unit)? = null,
    /** The period before's days, for its tiers in grey; null while not known (and on All). */
    before: List<HealthDay>? = null,
    beforeFrom: LocalDate? = null,
    beforeTo: LocalDate? = null,
) {
    val color = amount.color()
    val byDate = days.associateBy { it.date }
    // All starts at the first year that has this amount at all.
    val firstSeen = if (tab == "all") days.filter { amount.of(it) != null }.minOfOrNull { it.date }?.let(LocalDate::parse) else null
    val start = when {
        tab != "all" -> from
        firstSeen != null -> firstSeen.withDayOfYear(1)
        else -> today.withDayOfYear(1)
    }
    val dates = datesFrom(start, if (tab == "all") today else to)
    val daily = dates.map { it to byDate[it.toString()]?.let(amount::of) }
    val shown = daily.filter { !it.first.isAfter(today) }
    val rec = records(shown, goal?.toDouble())
    val slots: List<Slot> = when (tab) {
        "week", "month" -> daily.map { (d, v) -> Slot(d.format(DAY_NAME), v) }
        "year" -> monthlyMeans(daily).map { (m, v) -> Slot("${m.atDay(1).format(MONTH)} · a day", v) }
        else -> daily.groupBy { it.first.year }.toSortedMap().map { (y, ds) ->
            Slot("$y · a day", ds.mapNotNull { it.second }.takeIf { it.isNotEmpty() }?.average())
        }
    }
    val labels = when (tab) {
        "year" -> monthlyMeans(daily).map { it.first.month.name.take(1) }
        else -> slots.map { it.label.take(4) }
    }
    val title = if (tab == "all") "Since ${start.year}" else periodTitle(tab, from, to, today)
    val nowSlot = when (tab) {
        "week", "month" -> dates.indexOf(today)
        "year" -> monthlyMeans(daily).indexOfFirst { it.first == YearMonth.from(today) }
        else -> slots.lastIndex
    }.takeIf { it >= 0 && !to.isBefore(today) }
    val pick = picked?.let { slots.getOrNull(it) }
    Page(refreshing, onRefresh) {
        item { DetailBar(amount.title, onBack) }
        item { Segments(tabs, tab, onTab) }
        item {
            FitCard {
                if (tab == "all") {
                    Text(title, Modifier.fillMaxWidth().padding(vertical = 12.dp), style = Type.cardTitle, color = colors.text, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                } else {
                    DayStepper(title, step, canForward, jumpAt, onJump)
                }
                if (pick != null) {
                    val tiered = amount == Amount.STEPS && goal != null && pick.value != null
                    val pickColor = if (tiered) tierInk(stepTier(pick.value, goal!!)) else color
                    if (tiered) {
                        Headline(
                            pick.label, amount.text(pick.value), "steps", pickColor, picked = true,
                            trailing = toNextText(pick.value, goal!!), badge = { Medal(stepTier(pick.value, goal), Modifier.size(18.dp)) },
                        )
                    } else {
                        Headline(pick.label, amount.text(pick.value), amount.unit ?: "steps", pickColor, picked = true, trailing = goal?.let { g -> pick.value?.let { ofGoal(it, g) } })
                    }
                } else {
                    Headline("Daily average", amount.text(rec.average), amount.unit ?: "steps", color, trailing = "${amount.text(rec.total)} in all")
                }
                Spacer(Modifier.height(14.dp))
                GoalBars(
                    slots.map { it.value }, color,
                    Modifier.bleed(CHART_BLEED).fillMaxWidth().height(190.dp).pickSlot(slots.size, picked, onPick),
                    goal = goal?.toDouble(), highlight = nowSlot, checks = tab == "week", selected = picked,
                    // Steps bars by tier: a day's own, a month's or year's by its average day.
                    tints = if (amount == Amount.STEPS && goal != null) slots.map { tierColor(stepTier(it.value, goal)) } else null,
                    tiers = amount == Amount.STEPS && goal != null,
                )
                when (tab) {
                    "week", "month" -> DayAxis(from, to, today, Modifier.bleed(CHART_BLEED))
                    else -> SlotAxis(labels, Modifier.bleed(CHART_BLEED), nowSlot)
                }
            }
        }
        if (amount == Amount.STEPS && goal != null) {
            val beforeTally = if (before != null && beforeFrom != null && beforeTo != null) {
                val byBefore = before.associateBy { it.date }
                tierTally(datesFrom(beforeFrom, beforeTo).map { it to byBefore[it.toString()]?.let(amount::of) }, goal)
            } else {
                null
            }
            item {
                TierCard(
                    tierTally(shown, goal), goal, beforeTally,
                    if (beforeFrom != null && beforeTo != null) periodTitle(tab, beforeFrom, beforeTo, today) else null,
                )
            }
        }
        item {
            FactGrid(
                listOfNotNull(
                    Triple(amount.text(rec.best?.second), rec.best?.let { "best · ${it.first.format(SHORT_DAY)}" } ?: "best day", goal?.let { g -> rec.best?.let { inkOf(tierColor(stepTier(it.second, g))) } }),
                    goal?.let { Triple("${rec.longestRun}", "longest run on goal", null) },
                    // With tiers, the tier counts add up to the days measured.
                    if (goal == null) Triple("${rec.counted}", "days measured", null) else null,
                ),
            )
        }
        if (tab == "year" || tab == "all") item { Bests(amount, daily, rec.best, tab == "all") }
        if (tab == "all") {
            val months = monthlyMeans(daily).mapNotNull { (m, v) -> v?.let { m to it } }
            if (months.size >= 2) item { MonthlyLine(amount, months, today) }
        }
    }
}

/** The best day, month and year, with when. */
@Composable
private fun Bests(amount: Amount, daily: List<Pair<LocalDate, Double?>>, best: Pair<LocalDate, Double>?, years: Boolean) {
    val bestMonth = monthlyMeans(daily).filter { it.second != null }.maxByOrNull { it.second!! }
    val bestYear = daily.groupBy { it.first.year }.mapValues { (_, ds) -> ds.mapNotNull { it.second }.takeIf { it.isNotEmpty() }?.average() }
        .filterValues { it != null }.maxByOrNull { it.value!! }
    RowsCard {
        Text("Records", Modifier.padding(start = 18.dp, top = 14.dp, bottom = 4.dp), style = Type.cardTitle, color = colors.text)
        SettingRow("Best day", best?.first?.format(DAY_LONG)) { Text(amount.said(best?.second), style = Type.number, color = amount.color()) }
        RowDivider()
        SettingRow("Best month", bestMonth?.first?.atDay(1)?.format(MONTH)) { Text(amount.said(bestMonth?.second) + " a day", style = Type.number, color = colors.text) }
        if (years) {
            RowDivider()
            SettingRow("Best year", bestYear?.key?.toString()) { Text(amount.said(bestYear?.value) + " a day", style = Type.number, color = colors.text) }
        }
    }
}

/** Every month's average day since the start, a point a month at its middle, which a finger can read. */
@Composable
private fun MonthlyLine(amount: Amount, months: List<Pair<YearMonth, Double>>, today: LocalDate) {
    var picked by remember(months) { mutableStateOf<Int?>(null) }
    val points = months.map { (m, v) -> m.atDay(15) to v }
    val from = months.first().first.atDay(1)
    val monthName = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)
    FitCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Month by month", Modifier.weight(1f), style = Type.cardTitle, color = colors.text)
            Text(picked?.let { months.getOrNull(it) }?.let { (m, v) -> "${m.atDay(1).format(monthName)} · ${amount.said(v)}" } ?: "a day", style = Type.small, color = if (picked != null) colors.text else colors.muted)
        }
        Spacer(Modifier.height(8.dp))
        DayLine(
            points, from, today, amount.color(), Modifier.bleed(CHART_BLEED).fillMaxWidth().height(160.dp),
            picked = picked, onPick = { picked = it },
            value = { amount.said(it) }, caption = { i -> months[i].first.atDay(1).format(monthName) },
            gapDays = 40,
        )
        DayAxis(from, today, today, Modifier.bleed(CHART_BLEED).padding(end = SCALE_GUTTER))
    }
}

/** How a day's figure stands to the goal: "73% of goal" short of it, "1.4× goal" past it. */
fun ofGoal(value: Double, goal: Int): String =
    if (value < goal) "${(value * 100 / goal.coerceAtLeast(1)).toInt()}% of goal" else String.format(Locale.ENGLISH, "%.1f× goal", value / goal.coerceAtLeast(1))
