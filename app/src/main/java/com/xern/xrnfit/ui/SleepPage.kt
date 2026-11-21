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
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.DaysDoc
import com.xern.xrnfit.data.HealthDay
import com.xern.xrnfit.data.HeartDoc
import com.xern.xrnfit.data.SleepSession
import com.xern.xrnfit.data.Spo2Doc
import com.xern.xrnfit.data.clockDiff
import com.xern.xrnfit.data.clockOf
import com.xern.xrnfit.data.datesFrom
import com.xern.xrnfit.data.dayShort
import com.xern.xrnfit.data.monthsOf
import com.xern.xrnfit.data.periodOf
import com.xern.xrnfit.data.periodTitle
import com.xern.xrnfit.data.stepBack
import com.xern.xrnfit.data.epochOf
import com.xern.xrnfit.data.hm
import com.xern.xrnfit.data.spansOf
import com.xern.xrnfit.data.stageMinutes
import com.xern.xrnfit.data.usualClock
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

private val TABS = listOf("night" to "Night", "week" to "Week", "month" to "Month", "year" to "Year")

/** What the Sleep page's Night tab shows, so a preview can draw it from made-up data. */
data class NightView(
    val night: SleepSession?,
    /** The nights before it, for the usual bedtime and wake time. */
    val earlier: List<SleepSession>,
    val goalMin: Int,
    val heart: List<Pair<Long, Double>>,
    val spo2: List<Pair<Long, Double>>,
    val canForward: Boolean,
)

@Composable
fun SleepPage(onBack: () -> Unit) {
    val model = LocalModel.current ?: return
    var tab by rememberSaveable { mutableStateOf("night") }
    var back by rememberSaveable { mutableLongStateOf(0) } // nights back on Night, weeks, months or years back on the rest
    val today = LocalDate.now()
    val pick: (String) -> Unit = { tab = it; back = 0 }
    if (tab == "night") {
        val sessions = rememberDoc<SleepDoc>("api/v1/health/sleep?from=${today.minusDays(29)}&to=$today")
        val all = sessions.value?.sessions.orEmpty()
        val i = all.lastIndex - back.toInt()
        val night = all.getOrNull(i)
        val day = night?.day?.takeIf { it.isNotEmpty() }?.let(LocalDate::parse) ?: today
        val heart = rememberDoc<HeartDoc>("api/v1/health/heart-rate?from=${day.minusDays(1)}&to=$day")
        val spo2 = rememberDoc<Spo2Doc>("api/v1/health/spo2?from=${day.minusDays(1)}&to=$day")
        val start = epochOf(night?.start)
        val end = epochOf(night?.end)
        fun inNight(p: Pair<Long, Double>) = start != null && end != null && p.first in start..end
        CompositionLocalProvider(LocalPageProblem provides problemOf(sessions)) {
            SleepContent(
                tab, pick,
                NightView(
                    night, all.take(i.coerceAtLeast(0)).takeLast(14), model.sleepGoalMin,
                    heart.value.points().filter(::inNight), spo2.value.points().filter(::inNight), back > 0,
                ),
                step = { back = (back - it).coerceIn(0, all.lastIndex.coerceAtLeast(0).toLong()) },
                refreshing = sessions.loading, onRefresh = { sessions.refresh(); heart.refresh(); spo2.refresh() }, onBack = onBack,
            )
        }
    } else {
        val (from, to) = periodOf(tab, today, back)
        val days = rememberDoc<DaysDoc>("api/v1/health/days?from=$from&to=${minOf(to, today)}")
        CompositionLocalProvider(LocalPageProblem provides problemOf(days)) {
            SleepContent(
                tab, pick, NightView(null, emptyList(), model.sleepGoalMin, emptyList(), emptyList(), false),
                step = { back = stepBack(back, it) }, from = from, to = to, today = today, days = days.value?.days.orEmpty(),
                canForward = back > 0, refreshing = days.loading, onRefresh = days::refresh, onBack = onBack,
            )
        }
    }
}

@Composable
fun SleepContent(
    tab: String,
    onTab: (String) -> Unit,
    v: NightView,
    step: (Long) -> Unit = {},
    from: LocalDate = LocalDate.now(),
    to: LocalDate = LocalDate.now(),
    today: LocalDate = LocalDate.now(),
    days: List<HealthDay> = emptyList(),
    canForward: Boolean = false,
    refreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    onBack: () -> Unit = {},
    initialPick: Int? = null,
) {
    var picked by remember(tab, from) { mutableStateOf(initialPick) }
    Page(refreshing, onRefresh) {
        item { DetailBar("Sleep", onBack) }
        item { Segments(TABS, tab, onTab) }
        if (tab == "night") night(v, step) else period(tab, from, to, today, days, v.goalMin, picked, { picked = it }, step, canForward)
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.night(v: NightView, step: (Long) -> Unit) {
    val n = v.night
    val start = epochOf(n?.start)
    val end = epochOf(n?.end)
    val spans = spansOf(n)
    val score = scoreOf(n, v.goalMin)
    val usualBed = usualClock(v.earlier.mapNotNull { epochOf(it.start)?.let(::clockMinutes) })
    val usualWake = usualClock(v.earlier.mapNotNull { epochOf(it.end)?.let(::clockMinutes) })
    item {
        FitCard {
            DayStepper(n?.let { if (it.day == LocalDate.now().toString()) "Last night" else "Night to ${dayShort(it.day.ifEmpty { LocalDate.now().toString() })}" } ?: "No sleep yet", step, v.canForward)
            if (n != null && start != null && end != null) {
                Box(Modifier.fillMaxWidth().height(260.dp), Alignment.Center) {
                    ClockDial(clockMinutes(start), clockMinutes(end), colors.sleep, Modifier.size(260.dp), usualBed, usualWake)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(hm(n.minutes), style = Type.big, color = colors.text)
                        if (score != null) {
                            Text(
                                "${score.score} · ${score.label}",
                                Modifier.padding(top = 4.dp).clip(RoundedCornerShape(12.dp)).background(colors.sleep.copy(alpha = 0.18f)).padding(horizontal = 12.dp, vertical = 3.dp),
                                style = Type.label,
                                color = colors.sleep,
                            )
                        }
                    }
                }
            } else {
                CenteredNote(com.xern.xrnfit.data.DASH)
            }
        }
    }
    if (n == null || start == null || end == null) return
    if (spans.isNotEmpty()) {
        item {
            FitCard {
                Row {
                    Column(Modifier.width(48.dp).height(164.dp), verticalArrangement = Arrangement.SpaceAround) {
                        listOf("Awake", "REM", "Light", "Deep").forEach { Text(it, style = Type.tiny, color = colors.muted) }
                    }
                    Hypnogram(spans, start, end, Modifier.weight(1f).height(164.dp))
                }
                Row(Modifier.fillMaxWidth().padding(start = 48.dp, top = 4.dp)) {
                    Text(clockOf(n.start), Modifier.weight(1f), style = Type.tiny, color = colors.muted)
                    Text(clockOf(n.end), style = Type.tiny, color = colors.muted)
                }
            }
        }
        val minutes = stageMinutes(spans)
        val asleep = (minutes.filterKeys { it != "awake" }.values.sum()).coerceAtLeast(1.0)
        item {
            FitCard {
                StageNorm("Deep", minutes["deep"] ?: 0.0, asleep, 0.2, 0.4, colors.deep)
                StageNorm("Light", (minutes["light"] ?: 0.0) + (minutes["asleep"] ?: 0.0), asleep, 0.2, 0.6, colors.light)
                StageNorm("REM", minutes["rem"] ?: 0.0, asleep, 0.1, 0.3, colors.rem)
                StageNorm("Awake", minutes["awake"] ?: 0.0, (end - start) / 60_000.0, 0.0, 0.05, colors.awake)
            }
        }
    }
    val inBed = (end - start) / 60_000.0
    val bed = clockMinutes(start)
    val wake = clockMinutes(end)
    item {
        FitCard(padding = 16.dp) {
            Row(Modifier.fillMaxWidth()) {
                Fact("Bedtime", clockText(bed), usualBed?.let { offBy(clockDiff(bed, it)) }, usualBed?.let { abs(clockDiff(bed, it)) > 20 } == true, Modifier.weight(1f))
                Fact("Woke up", clockText(wake), usualWake?.let { offBy(clockDiff(wake, it)) }, usualWake?.let { abs(clockDiff(wake, it)) > 20 } == true, Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth()) {
                Fact("In bed", hm(inBed), "${((n.minutes / inBed) * 100).roundToLong().coerceIn(0, 100)}% asleep", false, Modifier.weight(1f))
                Fact("Goal", hm(v.goalMin.toDouble()), hm(abs(n.minutes - v.goalMin)).let { if (n.minutes >= v.goalMin) "+$it" else "−$it" }, n.minutes < v.goalMin, Modifier.weight(1f))
            }
            if (v.heart.isNotEmpty() || v.spo2.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth()) {
                    Fact("Heart rate", v.heart.map { it.second }.takeIf { it.isNotEmpty() }?.let { "${it.average().roundToLong()} bpm" } ?: "—", v.heart.minOfOrNull { it.second }?.let { "Low ${it.roundToLong()}" }, false, Modifier.weight(1f), colors.heart)
                    Fact("Blood oxygen", v.spo2.map { it.second }.takeIf { it.isNotEmpty() }?.let { "${it.average().roundToLong()}%" } ?: "—", v.spo2.minOfOrNull { it.second }?.let { "Low ${it.roundToLong()}" }, false, Modifier.weight(1f), colors.spo2)
                }
            }
        }
    }
}

/** "+33 min", "on time", "−1 h 10 min": how far a time is from the usual. */
private fun offBy(minutes: Int): String = when {
    abs(minutes) <= 10 -> "On time"
    else -> (if (minutes > 0) "+" else "−") + hm(abs(minutes).toDouble())
}

@Composable
private fun Fact(label: String, value: String, sub: String?, flag: Boolean, modifier: Modifier, color: Color = colors.text) {
    Column(modifier) {
        Text(label, style = Type.small, color = colors.muted)
        Text(value, style = Type.value, color = color)
        if (sub != null) Text(sub, style = Type.small, color = if (flag) colors.warn else colors.muted)
    }
}

/** A stage's share of the night, over the band that's normal for it. */
@Composable
private fun StageNorm(name: String, minutes: Double, of: Double, low: Double, high: Double, color: Color) {
    val share = (minutes / of).coerceIn(0.0, 1.0)
    Column(Modifier.padding(vertical = 7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Key(color, name)
            Text(
                "  " + if (low == 0.0) "under ${(high * 100).roundToLong()}%" else "${(low * 100).roundToLong()}–${(high * 100).roundToLong()}%",
                Modifier.weight(1f), style = Type.tiny, color = colors.muted,
            )
            Text(hm(minutes), style = Type.number, color = colors.text)
            Text("  ${(share * 100).roundToLong()}%", Modifier.width(44.dp), style = Type.small, color = colors.muted, textAlign = androidx.compose.ui.text.style.TextAlign.End)
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(colors.card2)) {
            Row(Modifier.fillMaxWidth()) {
                if (low > 0) Spacer(Modifier.weight(low.toFloat()))
                Box(Modifier.weight((high - low).toFloat()).height(10.dp).background(colors.faint.copy(alpha = 0.5f)))
                Spacer(Modifier.weight((1 - high).toFloat().coerceAtLeast(0.001f)))
            }
            Box(Modifier.fillMaxWidth(share.toFloat().coerceAtLeast(0.01f)).height(10.dp).clip(RoundedCornerShape(5.dp)).background(color))
        }
    }
}

/** A slot of the period chart: one night, or a month's average night. */
private data class NightSlot(val label: String, val asleep: Double?, val deep: Double, val light: Double, val rem: Double, val awake: Double, val bed: String?, val up: String?)

private val DAY_NAME = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
private val MONTH_YEAR = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)

/** A slot a date from [from] to [to] (a night without a figure is empty), or a month a slot in a year. */
private fun nightSlots(from: LocalDate, to: LocalDate, days: List<HealthDay>, yearly: Boolean): List<NightSlot> {
    val byDate = days.associateBy { it.date }
    fun one(date: LocalDate, d: HealthDay?): NightSlot {
        val s = d?.sleep
        return NightSlot(
            date.format(DAY_NAME), s?.minutes?.takeIf { it > 0 }, s?.deep ?: 0.0, (s?.light ?: 0.0) + (s?.asleep ?: 0.0), s?.rem ?: 0.0, s?.awake ?: 0.0,
            s?.start?.let { clockOf(it) }, s?.end?.let { clockOf(it) },
        )
    }
    if (!yearly) return datesFrom(from, to).map { one(it, byDate[it.toString()]) }
    // A year by month: each month's average night, of the nights that were measured.
    return monthsOf(from, to).map { (month, dates) ->
        val nights = dates.mapNotNull { d -> byDate[d.toString()]?.takeIf { (it.sleep?.minutes ?: 0.0) > 0 }?.let { one(d, it) } }
        fun mean(f: (NightSlot) -> Double) = if (nights.isEmpty()) 0.0 else nights.map(f).average()
        NightSlot(
            month.atDay(1).format(MONTH_YEAR) + " · a night",
            nights.mapNotNull { it.asleep }.takeIf { it.isNotEmpty() }?.average(),
            mean { it.deep }, mean { it.light }, mean { it.rem }, mean { it.awake }, null, null,
        )
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.period(
    tab: String,
    from: LocalDate,
    to: LocalDate,
    today: LocalDate,
    days: List<HealthDay>,
    goalMin: Int,
    picked: Int?,
    onPick: (Int?) -> Unit,
    step: (Long) -> Unit,
    canForward: Boolean,
) {
    val yearly = tab == "year"
    val days = days.filter { it.date >= from.toString() && it.date <= to.toString() }
    val asleep = days.mapNotNull { it.sleep?.minutes?.takeIf { m -> m > 0 } }
    val slots = nightSlots(from, to, days, yearly)
    val nowMonth = if (yearly) monthsOf(from, to).indexOfFirst { it.first == YearMonth.from(today) }.takeIf { it >= 0 } else null
    item {
        FitCard {
            DayStepper(periodTitle(tab, from, to, today), step, canForward)
            val p = picked?.let { slots.getOrNull(it) }
            if (p != null) {
                Headline(p.label, hm(p.asleep), null, colors.sleep, picked = true, trailing = if (p.bed != null && p.up != null) "${p.bed}–${p.up}" else null)
            } else {
                Headline(if (yearly) "Average night" else "Average asleep", hm(asleep.takeIf { it.isNotEmpty() }?.average()), null, colors.sleep, trailing = "goal ${hm(goalMin.toDouble())}")
            }
            Spacer(Modifier.height(16.dp))
            StackedBars(
                slots.map { s -> listOf(s.deep to colors.deep, s.light to colors.light, s.rem to colors.rem, s.awake to colors.awake) },
                Modifier.bleed(CHART_BLEED).fillMaxWidth().height(200.dp).pickSlot(slots.size, picked, onPick),
                goal = goalMin.toDouble(),
                selected = picked,
            )
            if (yearly) SlotAxis(monthsOf(from, to).map { it.first.month.name.take(1) }, nowMonth, Modifier.bleed(CHART_BLEED)) else DayAxis(from, to, today, Modifier.bleed(CHART_BLEED))
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                listOf(Triple(colors.deep, "Deep", p?.deep), Triple(colors.light, "Light", p?.light), Triple(colors.rem, "REM", p?.rem), Triple(colors.awake, "Awake", p?.awake)).forEach { (c, name, minutes) ->
                    Column(Modifier.weight(1f)) {
                        Key(c, name)
                        if (p != null) Text(hm(minutes), Modifier.padding(start = 15.dp, top = 2.dp), style = Type.number, color = colors.text)
                    }
                }
            }
        }
    }
    item {
        val nights = days.filter { (it.sleep?.minutes ?: 0.0) > 0 }
        val deep = nights.mapNotNull { it.sleep?.deep }.takeIf { it.isNotEmpty() }?.average()
        FactGrid(
            listOf(
                Triple("${asleep.count { it >= goalMin }}/${asleep.size}", "nights on goal", colors.sleep),
                Triple(hm(asleep.maxOrNull()), "longest", null),
                Triple(hm(asleep.minOrNull()), "shortest", null),
                Triple(hm(deep), "deep · a night", colors.deep),
            ),
        )
    }
}
