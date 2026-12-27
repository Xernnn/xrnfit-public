package com.xern.xrnfit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import com.xern.xrnfit.data.periodBackOf
import com.xern.xrnfit.data.periodOf
import com.xern.xrnfit.data.slotOf
import com.xern.xrnfit.data.periodTitle
import com.xern.xrnfit.data.stepBack
import com.xern.xrnfit.data.epochOf
import com.xern.xrnfit.data.hm
import com.xern.xrnfit.data.spansOf
import com.xern.xrnfit.data.stageMinutes
import com.xern.xrnfit.data.usualClock
import com.xern.xrnfit.data.Regularity
import com.xern.xrnfit.data.regularity
import com.xern.xrnfit.data.asleepIn
import com.xern.xrnfit.data.bedtimeNightOf
import com.xern.xrnfit.data.nightOf
import com.xern.xrnfit.data.sleepDays
import com.xern.xrnfit.sync.hides
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

private val TABS = listOf("night" to "Night", "week" to "Week", "month" to "Month", "year" to "Year")

/** What the Sleep page's Night tab shows, so a preview can draw it from made-up data. */
data class NightView(
    /** The day's sleeps, oldest first: the night and any nap. */
    val sleeps: List<SleepSession>,
    /** The nights before it, for the usual bedtime and wake time. */
    val earlier: List<SleepSession>,
    val goalMin: Int,
    /** Readings from the evening before to the day's end; each sleep shows those in it. */
    val heart: List<Pair<Long, Double>>,
    val spo2: List<Pair<Long, Double>>,
    val canForward: Boolean,
    /** The nights up to and including this one, oldest first, up to 30: the bedtime spread. */
    val recent: List<SleepSession> = emptyList(),
)

@Composable
fun SleepPage(onBack: () -> Unit) {
    val model = LocalModel.current ?: return
    var tab by rememberSaveable { mutableStateOf("night") }
    var back by rememberSaveable { mutableLongStateOf(0) } // days with sleep back on Night, weeks, months or years back on the rest
    val today = LocalDate.now()
    // The day picked on a period's title, as an epoch day: its week, month or year is shown with it picked.
    var focus by rememberSaveable { mutableStateOf<Long?>(null) }
    val pick: (String) -> Unit = { tab = it; back = 0; focus = null }
    if (tab == "night") {
        val sessions = rememberDoc<SleepDoc>("api/v1/health/sleep?from=${today.minusDays(29)}&to=$today")
        // A day at a time, the night and its naps together.
        val removed = rememberRemovedSleeps()
        val days = sleepDays(sessions.value?.sessions.orEmpty().filterNot(removed::hides))
        val i = days.lastIndex - back.toInt()
        val sleeps = days.getOrNull(i).orEmpty()
        val day = sleeps.firstOrNull()?.day?.takeIf { it.isNotEmpty() }?.let(LocalDate::parse) ?: today
        val heart = rememberDoc<HeartDoc>("api/v1/health/heart-rate?from=${day.minusDays(1)}&to=$day")
        val spo2 = rememberDoc<Spo2Doc>("api/v1/health/spo2?from=${day.minusDays(1)}&to=$day")
        CompositionLocalProvider(LocalPageProblem provides problemOf(sessions)) {
            SleepContent(
                tab, pick,
                NightView(
                    sleeps, days.take(i.coerceAtLeast(0)).takeLast(14).mapNotNull(::nightOf), model.sleepGoalMin,
                    heart.value.points(), spo2.value.points(), back > 0,
                    recent = days.take(i + 1).takeLast(30).mapNotNull { bedtimeNightOf(it) },
                ),
                step = { back = (back - it).coerceIn(0, days.lastIndex.coerceAtLeast(0).toLong()) },
                refreshing = sessions.loading, onRefresh = { sessions.refresh(); heart.refresh(); spo2.refresh() }, onBack = onBack,
                onRemove = model::removeSleep,
            )
        }
    } else {
        val (from, to) = periodOf(tab, today, back)
        val days = rememberDoc<DaysDoc>("api/v1/health/days?from=$from&to=${minOf(to, today)}")
        val focused = focus?.let(LocalDate::ofEpochDay)
        CompositionLocalProvider(LocalPageProblem provides problemOf(days)) {
            SleepContent(
                tab, pick, NightView(emptyList(), emptyList(), model.sleepGoalMin, emptyList(), emptyList(), false),
                step = { back = stepBack(back, it) }, from = from, to = to, today = today, days = days.value?.days.orEmpty(),
                canForward = back > 0, refreshing = days.loading, onRefresh = days::refresh, onBack = onBack,
                initialPick = focused?.let { slotOf(from, to, it, monthly = tab == "year") },
                jumpAt = focused ?: minOf(to, today),
                onJump = { d -> focus = d.toEpochDay(); back = periodBackOf(tab, today, d) },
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
    /** On Night, the sleep of the day shown at first; null for the day's whole. */
    initialSleep: Int? = null,
    jumpAt: LocalDate? = null,
    onJump: ((LocalDate) -> Unit)? = null,
    onRemove: (SleepSession) -> Unit = {},
) {
    var picked by remember(tab, from, initialPick) { mutableStateOf(initialPick) }
    var sleepPick by remember(tab, v.sleeps.firstOrNull()?.day) { mutableStateOf(initialSleep) }
    var removing by remember { mutableStateOf<SleepSession?>(null) }
    // The sleep shown: the one tapped, else the night.
    val night = if (tab == "night") nightOf(v.sleeps) else null
    val shown = sleepPick?.takeIf { tab == "night" }?.let(v.sleeps::getOrNull) ?: night
    removing?.let { s ->
        ConfirmSheet(
            removalTitle(s, night), "Remove",
            onAction = {
                removing = null
                sleepPick = null
                onRemove(s)
            },
            onDismiss = { removing = null },
            danger = true,
            sub = removalSub(s),
        )
    }
    Page(refreshing, onRefresh) {
        item {
            DetailBar("Sleep", onBack) {
                // One without a source can't be told apart from another when it comes back.
                shown?.takeIf { it.source.isNotEmpty() }?.let { s ->
                    OverflowMenu(listOf(Triple(if (s == night) "Remove night" else "Remove nap", colors.bad) { removing = s }))
                }
            }
        }
        item { Segments(TABS, tab, onTab) }
        if (tab == "night") night(v, sleepPick, { sleepPick = it }, step) else period(tab, from, to, today, days, v.goalMin, picked, { picked = it }, step, canForward, jumpAt, onJump)
    }
}

internal fun removalTitle(s: SleepSession, night: SleepSession?) = if (s == night) "Remove this night?" else "Remove this nap?"

internal fun removalSub(s: SleepSession) = "${clockOf(s.start)}–${clockOf(s.end)}"

/**
 * A day's sleep: the night and any nap on the dial, the time asleep in all of them in its middle,
 * and the night's stages and times below. A tap on a sleep, on the dial or its chip, shows that
 * one's instead; another tap on it goes back to the whole day.
 */
private fun androidx.compose.foundation.lazy.LazyListScope.night(v: NightView, picked: Int?, onPick: (Int?) -> Unit, step: (Long) -> Unit) {
    val sleeps = v.sleeps
    val night = nightOf(sleeps)
    val nightAt = sleeps.indexOf(night)
    val pick = picked?.takeIf { it in sleeps.indices }
    val n = pick?.let(sleeps::get) ?: night
    val nap = pick != null && pick != nightAt
    val total = asleepIn(sleeps) ?: 0.0
    val start = epochOf(n?.start)
    val end = epochOf(n?.end)
    val spans = spansOf(n)
    val score = scoreOf(night, v.goalMin)
    val usualBed = usualClock(v.earlier.mapNotNull { epochOf(it.start)?.let(::clockMinutes) })
    val usualWake = usualClock(v.earlier.mapNotNull { epochOf(it.end)?.let(::clockMinutes) })
    val drawn = sleeps.mapNotNull { s -> epochOf(s.start)?.let { a -> epochOf(s.end)?.let { b -> (clockMinutes(a) to clockMinutes(b)) to spansOf(s) } } }
    val arcs = drawn.map { it.first }
    val toggle: (Int?) -> Unit = { i -> onPick(if (i == pick) null else i) }
    item {
        FitCard {
            DayStepper(night?.let { if (it.day == LocalDate.now().toString()) "Last night" else "Night to ${dayShort(it.day.ifEmpty { LocalDate.now().toString() })}" } ?: "No sleep yet", step, v.canForward)
            if (n != null && start != null && end != null) {
                Box(Modifier.fillMaxWidth().height(260.dp), Alignment.Center) {
                    ClockDial(
                        arcs, colors.sleep, Modifier.size(260.dp), usualBed, usualWake,
                        // Indexes of arcs are the sleeps' only while every sleep has its times.
                        focus = pick, onTap = if (arcs.size > 1 && arcs.size == sleeps.size) toggle else null,
                        stages = drawn.map { it.second },
                    )
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(hm(if (pick == null) total else n.minutes), style = Type.big, color = colors.text)
                        val tag = if (nap) "${clockOf(n.start)}–${clockOf(n.end)}" else score?.let { "${it.score} · ${it.label}" }
                        if (tag != null) {
                            Text(
                                tag,
                                Modifier.padding(top = 4.dp).clip(RoundedCornerShape(12.dp)).background(colors.sleep.copy(alpha = 0.18f)).padding(horizontal = 12.dp, vertical = 3.dp),
                                style = Type.label,
                                color = colors.sleep,
                            )
                        }
                    }
                }
                if (sleeps.size > 1) {
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                        sleeps.forEachIndexed { i, s -> SleepChip(if (i == nightAt) "Night" else "Nap", hm(s.minutes), i == pick) { toggle(i) } }
                    }
                }
            } else {
                CenteredNote(com.xern.xrnfit.data.DASH)
            }
        }
    }
    if (n == null || start == null || end == null) return
    fun within(p: Pair<Long, Double>) = p.first in start..end
    val heart = v.heart.filter(::within)
    val spo2 = v.spo2.filter(::within)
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
    // A nap's times aren't held against the usual night's.
    val usualFrom = usualBed.takeIf { !nap }
    val usualTo = usualWake.takeIf { !nap }
    item {
        FitCard(padding = 16.dp) {
            Row(Modifier.fillMaxWidth()) {
                Fact(if (nap) "Fell asleep" else "Bedtime", clockText(bed), usualFrom?.let { offBy(clockDiff(bed, it)) }, usualFrom?.let { abs(clockDiff(bed, it)) > 20 } == true, Modifier.weight(1f))
                Fact("Woke up", clockText(wake), usualTo?.let { offBy(clockDiff(wake, it)) }, usualTo?.let { abs(clockDiff(wake, it)) > 20 } == true, Modifier.weight(1f))
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth()) {
                Fact("In bed", hm(inBed), "${((n.minutes / inBed) * 100).roundToLong().coerceIn(0, 100)}% asleep", false, Modifier.weight(1f))
                // The goal is the day's: the night and its naps.
                Fact("Goal", hm(v.goalMin.toDouble()), hm(abs(total - v.goalMin)).let { if (total >= v.goalMin) "+$it" else "−$it" }, total < v.goalMin, Modifier.weight(1f))
            }
            if (heart.isNotEmpty() || spo2.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth()) {
                    Fact("Heart rate", heart.map { it.second }.takeIf { it.isNotEmpty() }?.let { "${it.average().roundToLong()} bpm" } ?: "—", heart.minOfOrNull { it.second }?.let { "Low ${it.roundToLong()}" }, false, Modifier.weight(1f), colors.heart)
                    Fact("Blood oxygen", spo2.map { it.second }.takeIf { it.isNotEmpty() }?.let { "${it.average().roundToLong()}%" } ?: "—", spo2.minOfOrNull { it.second }?.let { "Low ${it.roundToLong()}" }, false, Modifier.weight(1f), colors.spo2)
                }
            }
        }
    }
    val regular = regularity(clockTimes(v.recent))
    if (regular.any { it.bedtime != null }) {
        item { SectionTitle("Regularity") }
        item { RegularityCard(regular) }
    }
}

/** The bedtimes and wake times of [nights], as clock minutes, for [regularity]. */
internal fun clockTimes(nights: List<SleepSession>): List<Pair<Int, Int>> =
    nights.mapNotNull { n -> epochOf(n.start)?.let { a -> epochOf(n.end)?.let { b -> clockMinutes(a) to clockMinutes(b) } } }

/** "± 40m": a spread; a dash with too few nights. */
internal fun spreadText(minutes: Int?): String = minutes?.let { "± ${hm(it.toDouble())}" } ?: com.xern.xrnfit.data.DASH

/** A spread past an hour, which the sleep-regularity studies count as irregular. */
private const val IRREGULAR_MIN = 60

/** Bedtime and wake-time spread over 7 and 30 nights, Mi Fitness's regularity. */
@Composable
private fun RegularityCard(r: List<Regularity>) {
    FitCard(padding = 16.dp) {
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.weight(1f))
            r.forEach { Text("${it.nights} nights", Modifier.weight(1f), style = Type.small, color = colors.muted) }
        }
        listOf<Pair<String, (Regularity) -> Int?>>("Bedtime" to { it.bedtime }, "Wake" to { it.wake }).forEach { (name, of) ->
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f), style = Type.small, color = colors.muted)
                r.forEach {
                    val spread = of(it)
                    Text(spreadText(spread), Modifier.weight(1f), style = Type.value, color = if ((spread ?: 0) > IRREGULAR_MIN) colors.warn else colors.text)
                }
            }
        }
    }
}

/** One of a day's sleeps under the dial: "Night 6 h 45 min", "Nap 47 min"; a tap shows it alone. */
@Composable
private fun SleepChip(name: String, time: String, on: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(14.dp)).background(if (on) colors.sleep.copy(alpha = 0.22f) else colors.card2).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(name, style = Type.small, color = if (on) colors.sleep else colors.muted)
        Text("  $time", style = Type.label, color = if (on) colors.sleep else colors.text)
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
    jumpAt: LocalDate?,
    onJump: ((LocalDate) -> Unit)?,
) {
    val yearly = tab == "year"
    val days = days.filter { it.date >= from.toString() && it.date <= to.toString() }
    val asleep = days.mapNotNull { it.sleep?.minutes?.takeIf { m -> m > 0 } }
    val slots = nightSlots(from, to, days, yearly)
    val nowMonth = if (yearly) monthsOf(from, to).indexOfFirst { it.first == YearMonth.from(today) }.takeIf { it >= 0 } else null
    item {
        FitCard {
            DayStepper(periodTitle(tab, from, to, today), step, canForward, jumpAt, onJump)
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
            if (yearly) SlotAxis(monthsOf(from, to).map { it.first.month.name.take(1) }, Modifier.bleed(CHART_BLEED), nowMonth) else DayAxis(from, to, today, Modifier.bleed(CHART_BLEED))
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
