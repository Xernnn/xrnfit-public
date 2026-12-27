package com.xern.xrnfit.ui

import com.xern.xrnfit.data.periodBackOf
import com.xern.xrnfit.Landing
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Timer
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.DASH
import com.xern.xrnfit.data.DaysDoc
import com.xern.xrnfit.data.HealthDay
import com.xern.xrnfit.data.StepMinute
import com.xern.xrnfit.data.StepsDoc
import com.xern.xrnfit.data.Walk
import com.xern.xrnfit.data.activeMinutes
import com.xern.xrnfit.data.backOf
import com.xern.xrnfit.data.clock
import com.xern.xrnfit.data.count
import com.xern.xrnfit.data.halfHours
import com.xern.xrnfit.data.runningTiers
import com.xern.xrnfit.data.dayTitle
import com.xern.xrnfit.data.stepBack
import com.xern.xrnfit.data.stepTier
import com.xern.xrnfit.data.ticked
import com.xern.xrnfit.data.usualByNow
import com.xern.xrnfit.data.walks
import com.xern.xrnfit.sync.todaySteps
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.roundToLong

private val TABS = listOf("day" to "Day") + PERIOD_TABS

/** What the Day tab shows, so a preview can draw it from made-up data. */
data class StepsDayView(
    val day: LocalDate,
    val today: LocalDate,
    val minutes: List<StepMinute>,
    val total: Double?,
    val goal: Int,
    /** Metres. */
    val distance: Double?,
    val energy: Double?,
    /** Usual steps by this time of day on the same weekday; null when there isn't enough history. */
    val usual: Double?,
    val now: Long,
)

@Composable
fun StepsPage(onBack: () -> Unit) {
    val model = LocalModel.current ?: return
    val today = LocalDate.now()
    // A recap's notification lands here on its week, or on its year's recap.
    val landed = remember { Landing.takeSteps() }
    val landedYear = landed?.removePrefix("recap:")?.toIntOrNull()
    var tab by rememberSaveable { mutableStateOf(if (landed == "week") "week" else if (landedYear != null) "year" else "day") }
    var back by rememberSaveable { mutableLongStateOf(landedYear?.let { (today.year - it).toLong().coerceAtLeast(0) } ?: 0) } // how many days, weeks, months or years back
    var recap by rememberSaveable { mutableStateOf(landedYear) }
    recap?.let { year ->
        BackHandler { recap = null }
        RecapPage(year, model.stepsGoal, onBack = { recap = null }) { t, d ->
            recap = null
            if (t == "day") {
                tab = "day"
                back = backOf(d, today) ?: 0
            } else {
                tab = t
                back = periodBackOf(t, today, d)
            }
        }
        return
    }
    val pick: (String) -> Unit = { tab = it; back = 0 }
    val step: (Long) -> Unit = { back = stepBack(back, it) }
    val jump: (LocalDate) -> Unit = { back = backOf(it, today) ?: 0 }
    when (tab) {
        "day" -> {
            val day = today.minusDays(back)
            val minutes = rememberDoc<StepsDoc>("api/v1/health/steps?from=$day&to=$day&every=1")
            val days = rememberDoc<DaysDoc>("api/v1/health/days?from=$day&to=$day")
            val history = rememberDoc<StepsDoc>("api/v1/health/steps?from=${day.minusDays(56)}&to=${day.minusDays(1)}&every=30", everyMs = 60 * 60_000L)
            val now = if (day == today) System.currentTimeMillis() else midnightOf(day.plusDays(1)) - 1
            val d = days.value?.days?.firstOrNull()
            // Today never fewer than the watch's own count, as the Health page has it.
            val ownSteps = rememberOwnSteps()
            val total = if (day == today) todaySteps(d?.steps, ownSteps, today) else d?.steps
            val view = StepsDayView(
                day, today, minutes.value.minutes(), total, model.stepsGoal, d?.distance, d?.activeEnergy,
                usualByNow(history.value.minutes(), now, ZoneId.systemDefault()), now,
            )
            CompositionLocalProvider(LocalPageProblem provides problemOf(minutes, days)) {
                StepsDayContent(view, tab, pick, step, minutes.loading, { minutes.refresh(); days.refresh() }, onBack, jump)
            }
        }
        else -> TotalsTab(Amount.STEPS, tab, TABS, back, model.stepsGoal, pick, step, onBack, { back = it }, openDay = { d ->
            tab = "day"
            back = backOf(d, today) ?: 0
        }, onRecap = { recap = it })
    }
}

@Composable
fun StepsDayContent(
    v: StepsDayView,
    tab: String = "day",
    onTab: (String) -> Unit = {},
    step: (Long) -> Unit = {},
    refreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    onBack: () -> Unit = {},
    onJump: ((LocalDate) -> Unit)? = null,
) {
    val zone = ZoneId.systemDefault()
    val halves = halfHours(v.minutes, v.day, zone)
    val total = v.total ?: v.minutes.sumOf { it.steps }.toDouble()
    val walked = walks(v.minutes)
    var picked by remember(v.day) { mutableStateOf<Int?>(null) }
    Page(refreshing, onRefresh) {
        item { DetailBar("Steps", onBack) }
        item { Segments(TABS, tab, onTab) }
        item {
            FitCard {
                DayStepper(dayTitle(v.day, v.today), step, v.day < v.today, v.day, onJump)
                val slot = picked
                if (slot != null) {
                    Headline("${clockText(slot * 30)}–${clockText(slot * 30 + 30)}", count(halves[slot].toDouble()), "steps", colors.steps, picked = true, trailing = "${count(halves.take(slot + 1).sum().toDouble())} by then")
                } else {
                    val tier = stepTier(total, v.goal)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(count(total), Modifier.weight(1f), style = Type.hero, color = tierInk(tier))
                        if (ticked(tier)) Icon(Icons.Filled.Check, tierLabel(tier), Modifier.padding(start = 4.dp, bottom = 8.dp).size(16.dp), tint = tierInk(tier))
                    }
                    TierLine(total, v.goal, Modifier.padding(top = 2.dp))
                }
                Spacer(Modifier.height(14.dp))
                GoalBars(
                    halves.map { it.toDouble() }, colors.steps,
                    Modifier.fillMaxWidth().height(150.dp).pickSlot(halves.size, picked, { picked = it }),
                    goal = null, highlight = null, checks = false, selected = picked,
                    // Each half hour in the tier the day had reached by then, so the bars turn where the goal fell.
                    tints = runningTiers(halves.toList(), v.goal).map { tierColor(it) },
                )
                HourAxis()
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Tile(Icons.Filled.Route, colors.steps, km(v.distance), "km", "Distance", Modifier.weight(1f))
                    Tile(Icons.Filled.LocalFireDepartment, colors.energy, whole(v.energy), "kcal", "Active energy", Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Tile(Icons.Filled.Bolt, colors.active, activeMinutes(v.minutes).toString(), "min", "Active", Modifier.weight(1f))
                    Tile(Icons.Filled.Timer, colors.steps, walked.maxOfOrNull { it.minutes }?.toString() ?: DASH, "min", "Longest walk", Modifier.weight(1f))
                }
            }
        }
        if (v.usual != null && v.usual > 0) item { ByNow(total, v.usual, if (v.day == v.today) "By ${clock(v.now)}" else "The whole day") }
        if (walked.isNotEmpty()) item { Walks(walked.reversed()) }
    }
}

@Composable
private fun Tile(icon: ImageVector, color: Color, value: String, unit: String, label: String, modifier: Modifier) {
    FitCard(modifier, padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(22.dp), tint = color)
            Spacer(Modifier.width(10.dp))
            Column {
                ValueUnit(value, unit, color = color, style = Type.value)
                Text(label, style = Type.small, color = colors.muted, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ByNow(today: Double, usual: Double, title: String) {
    val change = (today - usual) / usual
    val top = maxOf(today, usual).coerceAtLeast(1.0)
    FitCard(padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = Type.cardTitle, color = colors.text)
            Text(String.format(Locale.ENGLISH, "%+d%%", (change * 100).roundToLong()), style = Type.label, color = if (change >= 0) colors.good else colors.warn)
        }
        Spacer(Modifier.height(12.dp))
        CompareBar("Today", today, top, colors.steps)
        Spacer(Modifier.height(8.dp))
        CompareBar("Usual", usual, top, colors.faint)
    }
}

@Composable
private fun CompareBar(label: String, value: Double, top: Double, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(52.dp), style = Type.small, color = colors.muted)
        Box(Modifier.weight(1f).height(10.dp).clip(RoundedCornerShape(5.dp)).background(colors.card2)) {
            Box(Modifier.fillMaxWidth((value / top).toFloat().coerceIn(0.01f, 1f)).height(10.dp).clip(RoundedCornerShape(5.dp)).background(color))
        }
        Text(count(value), Modifier.width(56.dp), style = Type.number, color = colors.text, textAlign = TextAlign.End)
    }
}

@Composable
private fun Walks(list: List<Walk>) {
    RowsCard {
        Text("Walks", Modifier.padding(start = 18.dp, top = 14.dp, bottom = 4.dp), style = Type.cardTitle, color = colors.text)
        list.forEachIndexed { i, w ->
            if (i > 0) RowDivider()
            SettingRow("${clock(w.start)} · ${w.minutes} min", null) {
                Text(count(w.steps.toDouble()), style = Type.number, color = colors.steps)
            }
        }
    }
}
