package com.xern.xrnfit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xern.xrnfit.data.DaysDoc
import com.xern.xrnfit.data.HealthDay
import com.xern.xrnfit.data.StepTier
import com.xern.xrnfit.data.count
import com.xern.xrnfit.data.datesFrom
import com.xern.xrnfit.data.longestSpan
import com.xern.xrnfit.data.stepTier
import com.xern.xrnfit.data.timesShort
import com.xern.xrnfit.data.yearRecap
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val SHORT = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)
private val MONTH = DateTimeFormatter.ofPattern("MMMM", Locale.ENGLISH)

/** The tiers from the top down, as a year's days are counted. */
private val TOP_DOWN = StepTier.entries.reversed()

/** A year in steps, from the Year tab's card and New Year's Eve's notification. */
@Composable
fun RecapPage(year: Int, goal: Int, onBack: () -> Unit, onOpen: (tab: String, date: LocalDate) -> Unit) {
    val today = LocalDate.now()
    val from = LocalDate.of(year, 1, 1)
    val to = minOf(LocalDate.of(year, 12, 31), today)
    val days = rememberDoc<DaysDoc>("api/v1/health/days?from=$from&to=$to")
    val before = rememberDoc<DaysDoc>("api/v1/health/days?from=${from.minusYears(1)}&to=${from.minusDays(1)}")
    CompositionLocalProvider(LocalPageProblem provides problemOf(days)) {
        RecapContent(year, days.value?.days.orEmpty(), before.value?.days.orEmpty(), goal, today, days.loading, { days.refresh(); before.refresh() }, onBack, onOpen)
    }
}

@Composable
fun RecapContent(
    year: Int,
    days: List<HealthDay>,
    before: List<HealthDay>,
    goal: Int,
    today: LocalDate,
    refreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    onBack: () -> Unit = {},
    onOpen: (tab: String, date: LocalDate) -> Unit = { _, _ -> },
) {
    val from = LocalDate.of(year, 1, 1)
    val to = minOf(LocalDate.of(year, 12, 31), today)
    val byDate = days.associateBy { it.date }
    val byBefore = before.associateBy { it.date }
    val pairs = if (to < from) emptyList() else datesFrom(from, to).map { it to byDate[it.toString()]?.steps }
    val last = datesFrom(from.minusYears(1), from.minusDays(1)).map { it to byBefore[it.toString()]?.steps }
    val r = yearRecap(pairs, last, goal, year)
    val tally = r.recap.tally
    val span = longestSpan(pairs, goal)
    val steps = pairs.toMap()
    Page(refreshing, onRefresh) {
        item { DetailBar("$year", onBack) }
        item {
            FitCard {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(count(r.recap.total), style = Type.hero.copy(fontSize = 36.sp, lineHeight = 42.sp), color = colors.text, maxLines = 1)
                    Spacer(Modifier.width(8.dp))
                    Text("steps", Modifier.padding(bottom = 6.dp), style = Type.unit, color = colors.muted)
                }
                Spacer(Modifier.size(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(count(r.recap.average), style = Type.value.copy(fontSize = 20.sp), color = tierInk(tally.tier), maxLines = 1)
                    Spacer(Modifier.width(10.dp))
                    Text("a day", Modifier.weight(1f), style = Type.label, color = colors.muted)
                    r.recap.change?.let { ChangePill(it) }
                    if (r.recap.change != null) {
                        Spacer(Modifier.width(8.dp))
                        Text("${year - 1}", style = Type.small, color = colors.faint)
                    }
                }
            }
        }
        item {
            FitCard(padding = 16.dp) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                    TOP_DOWN.forEach { t ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Medal(t, Modifier.size(26.dp))
                            Spacer(Modifier.size(4.dp))
                            Text(timesShort(t).ifEmpty { "under" }, style = Type.tiny, color = colors.faint, maxLines = 1)
                            Text("${tally.of(t)}", style = Type.number.copy(fontSize = 18.sp), color = colors.text, maxLines = 1)
                        }
                    }
                }
            }
        }
        val best = tally.best
        val month = r.bestMonth
        if (best != null || month != null) {
            item {
                RowsCard {
                    best?.let { (d, v) ->
                        BestRow("Best day", d.format(DAY), v, false, stepTier(v, goal)) { onOpen("day", d) }
                    }
                    if (best != null && month != null) RowDivider()
                    month?.let { (m, v) ->
                        BestRow("Best month", m.atDay(1).format(MONTH), v, true, stepTier(v, goal)) { onOpen("month", m.atDay(1)) }
                    }
                }
            }
        }
        item {
            FitCard(padding = 0.dp) {
                Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("Goal streak", Modifier.weight(1f).padding(bottom = 4.dp), style = Type.body, color = colors.text)
                        val run = span?.let { (a, b) -> (b.toEpochDay() - a.toEpochDay() + 1).toInt() } ?: 0
                        Text("$run", style = Type.big.copy(fontSize = 28.sp), color = if (run > 0) tierInk(StepTier.BRONZE) else colors.faint, maxLines = 1)
                        Spacer(Modifier.width(8.dp))
                        Text("days", Modifier.padding(bottom = 4.dp), style = Type.label, color = colors.muted)
                    }
                    span?.let { (a, b) ->
                        Text(if (a == b) a.format(SHORT) else "${a.format(SHORT)} – ${b.format(SHORT)}", Modifier.fillMaxWidth(), style = Type.small, color = colors.faint, textAlign = TextAlign.End)
                    }
                }
                Spacer(Modifier.size(12.dp))
                RowDivider(0.dp)
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalArrangement = Arrangement.SpaceAround) {
                    r.runs.forEach { run ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Medal(run.tier, Modifier.size(20.dp))
                            Spacer(Modifier.size(4.dp))
                            Text("${run.longest}", style = Type.number.copy(fontSize = 17.sp), color = if (run.longest > 0) colors.text else colors.faint, maxLines = 1)
                        }
                    }
                }
            }
        }
        item { YearDotsCard(year, steps, goal, today) { onOpen("day", it) } }
    }
}

/** A year's change on the one before: "↑12%" in green, "↓4%" in red. */
@Composable
private fun ChangePill(change: Double) {
    val up = change >= 0
    val c = if (up) colors.good else colors.bad
    Text(
        "${if (up) "↑" else "↓"}${(abs(change) * 100).roundToInt()}%",
        Modifier.clip(RoundedCornerShape(10.dp)).background(c.copy(alpha = 0.14f)).padding(horizontal = 9.dp, vertical = 3.dp),
        style = Type.label.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
        color = c,
        maxLines = 1,
    )
}

@Composable
private fun BestRow(label: String, said: String, value: Double, perDay: Boolean, tier: StepTier, onClick: () -> Unit) {
    val figure: TextStyle = if (tier == StepTier.MASTER) Type.number.copy(fontSize = 18.sp, brush = Brush.linearGradient(colors.masterText)) else Type.number.copy(fontSize = 18.sp, color = tierInk(tier))
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "Open", onClick = onClick).heightIn(min = 56.dp).padding(start = 18.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = Type.body, color = colors.text, maxLines = 1)
            Text(said, style = Type.small, color = colors.muted, maxLines = 1)
        }
        Text(count(value), style = figure, maxLines = 1)
        if (perDay) {
            Spacer(Modifier.width(6.dp))
            Text("a day", style = Type.small, color = colors.muted, maxLines = 1)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.padding(start = 4.dp).size(20.dp), tint = colors.faint)
    }
}

/** The Year tab's way into its recap: the year, its medal and its steps. */
@Composable
fun RecapLink(year: Int, total: Double, tier: StepTier, onClick: () -> Unit) {
    FitCard(onClick = onClick, padding = 0.dp) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 18.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Medal(tier, Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Text("$year", Modifier.weight(1f), style = Type.cardTitle, color = colors.text, maxLines = 1)
            Text(count(total), style = Type.number, color = colors.text, maxLines = 1)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.padding(start = 4.dp).size(20.dp), tint = colors.faint)
        }
    }
}
