package com.xern.xrnfit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.MonitorWeight
import androidx.compose.material.icons.filled.Percent
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.Beat
import com.xern.xrnfit.data.DASH
import com.xern.xrnfit.data.DaysDoc
import com.xern.xrnfit.data.Freshness
import com.xern.xrnfit.data.HealthDay
import com.xern.xrnfit.data.HealthNow
import com.xern.xrnfit.data.HeartDoc
import com.xern.xrnfit.data.Person
import com.xern.xrnfit.data.SleepSession
import com.xern.xrnfit.data.Spo2Doc
import com.xern.xrnfit.data.StepTier
import com.xern.xrnfit.data.streak
import com.xern.xrnfit.data.StepsDoc
import com.xern.xrnfit.data.StressDoc
import com.xern.xrnfit.data.Trend
import com.xern.xrnfit.data.WeightDoc
import com.xern.xrnfit.data.Weighing
import com.xern.xrnfit.data.ago
import com.xern.xrnfit.data.backOf
import com.xern.xrnfit.data.bmi
import com.xern.xrnfit.data.clockOf
import com.xern.xrnfit.data.clockShare
import com.xern.xrnfit.data.count
import com.xern.xrnfit.data.datesFrom
import com.xern.xrnfit.data.dayLetterOf
import com.xern.xrnfit.data.dayTitle
import com.xern.xrnfit.data.epochOf
import com.xern.xrnfit.data.asleepIn
import com.xern.xrnfit.data.nightOf
import com.xern.xrnfit.data.sleepDays
import com.xern.xrnfit.data.fatBand
import com.xern.xrnfit.data.fatEdges
import com.xern.xrnfit.data.fatOf
import com.xern.xrnfit.data.freshness
import com.xern.xrnfit.data.halfHours
import com.xern.xrnfit.data.hm
import com.xern.xrnfit.data.hourlyRanges
import com.xern.xrnfit.data.kg2
import com.xern.xrnfit.data.lastEachDay
import com.xern.xrnfit.data.latestAgainst
import com.xern.xrnfit.data.spansOf
import com.xern.xrnfit.data.stepBack
import com.xern.xrnfit.data.stepTier
import com.xern.xrnfit.data.ticked
import com.xern.xrnfit.data.trendOf
import com.xern.xrnfit.data.weekOf
import com.xern.xrnfit.data.weekTitle
import com.xern.xrnfit.data.weighedWhen
import com.xern.xrnfit.health.HealthData
import com.xern.xrnfit.sync.hides
import com.xern.xrnfit.sync.TodayStore
import com.xern.xrnfit.sync.moreSteps
import com.xern.xrnfit.sync.todaySteps
import com.xern.xrnfit.watch.WatchNow
import com.xern.xrnfit.watch.WatchPrefs
import com.xern.xrnfit.watch.WatchState
import com.xern.xrnfit.watch.WatchSteps
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.coroutines.delay

/** Everything the Health page shows, so it can be drawn from made-up data in a preview. */
data class HealthView(
    val today: LocalDate,
    /** The day the page is showing: today, or one before it picked with the day chooser. */
    val day: LocalDate = today,
    /** How fresh the watch's data is, for the dot in the top bar. */
    val sync: Freshness = Freshness.OFF,
    /** When the watch last synced, for the dot's description; 0 for never. */
    val syncedAt: Long = 0,
    /** Why nothing could be fetched, when nothing could. */
    val problem: String? = null,
    val steps: Double?,
    val stepsGoal: Int,
    /** The night that ended on [day]. */
    val sleep: SleepSession?,
    val sleepGoalMin: Int,
    /** Every sleep that ended on [day], the night and any nap, oldest first. */
    val sleeps: List<SleepSession> = emptyList(),
    val resting: Double?,
    /** The latest beat, today only; another day shows its average. */
    val latest: Beat?,
    val heart: List<Pair<Long, Double>>,
    /** Monday to Sunday of [day]'s week; a day the hub didn't list, or one still to come, is null. */
    val week: List<Pair<LocalDate, HealthDay?>>,
    val weighings: List<Weighing>,
    val needsHealthAccess: Boolean = false,
    val person: Person? = null,
    /** Metres. */
    val distance: Double? = null,
    val energy: Double? = null,
    val spo2: List<Pair<Long, Double>> = emptyList(),
    val stress: List<Pair<Long, Double>> = emptyList(),
    /** The 35 days to [day], for each card's last 7 against the 4 weeks before. */
    val days: List<HealthDay> = emptyList(),
    /** [day]'s steps in each half hour from midnight. */
    val halves: List<Long> = emptyList(),
    val weightGoal: Double? = null,
    /** Where today is up to, as a share of the day; null for a day that's over. */
    val nowShare: Float? = null,
    /** Days in a row on the steps goal up to [day] ([streak]); null when the hub's days don't reach back to it. */
    val streak: Int? = null,
    /** The run goes back past the days fetched for it: "400+". */
    val streakMore: Boolean = false,
)

/** How far back the current streak is counted: the most days the hub's /days gives in one answer. */
const val STREAK_DAYS = 400L

/**
 * The cards' days, [from] to [to], out of the streak's days (from [streakFrom]); null when the
 * streak's don't reach back to [from], and the cards ask for their own.
 */
fun cardDays(streak: List<HealthDay>?, streakFrom: LocalDate, from: LocalDate, to: LocalDate): List<HealthDay>? {
    if (from < streakFrom) return null
    val (first, last) = from.toString() to to.toString()
    return streak?.filter { it.date >= first && it.date <= last }
}

enum class Metric { STEPS, HEART, SLEEP, WEIGHT, FAT, SPO2, STRESS, DISTANCE, ENERGY }

fun dayLetter(day: LocalDate): String = dayLetterOf(day)

/**
 * What the phone itself knows of today's steps beside the hub's figure: the watch's own count from
 * its files or the phone's latest count, whichever is more, as the watch's faces have it. The watch
 * service's, or, until it has them in this process, those kept with today's figures.
 */
@Composable
fun rememberOwnSteps(): WatchSteps? {
    val context = LocalContext.current
    val said by WatchState.flow.collectAsState()
    val kept = remember { runCatching { TodayStore(context).load() }.getOrNull() }
    return moreSteps(said.watchSteps ?: kept?.watch, said.localSteps ?: kept?.local)
}

@Composable
fun HealthTab(open: (Metric) -> Unit, weighIn: (() -> Unit)?, openDevices: () -> Unit = {}) {
    val model = LocalModel.current ?: return
    val context = LocalContext.current
    var back by rememberSaveable { mutableLongStateOf(0) }
    val today = LocalDate.now()
    val day = today.minusDays(back)
    val isToday = back == 0L
    val (monday, sunday) = weekOf(day)
    val now = rememberDoc<HealthNow>("api/v1/health")
    // The current streak's days, keyed on today; today comes from the live answer.
    val streakFrom = today.minusDays(STREAK_DAYS - 1)
    val streakDays = rememberDoc<DaysDoc>("api/v1/health/days?from=$streakFrom&to=$today")
    // The cards' days, from 35 before the week to its end: taken out of the streak's while they're in
    // it, so stepping through the weeks asks for nothing new; asked for apart only further back.
    val weekFrom = monday.minusDays(35)
    val weekTo = minOf(sunday, today)
    val ownDays = if (weekFrom < streakFrom) rememberDoc<DaysDoc>("api/v1/health/days?from=$weekFrom&to=$weekTo") else null
    val daysDoc = ownDays ?: streakDays
    val shownDays = remember(daysDoc.value, weekFrom, weekTo) {
        if (ownDays != null) ownDays.value?.days else cardDays(streakDays.value?.days, streakFrom, weekFrom, weekTo)
    }
    val heart = rememberDoc<HeartDoc>("api/v1/health/heart-rate?from=$day&to=$day")
    val weights = rememberDoc<WeightDoc>("api/v1/health/weight?from=${monday.minusDays(90)}&to=$today")
    val minutes = rememberDoc<StepsDoc>("api/v1/health/steps?from=$day&to=$day&every=1")
    val spo2 = rememberDoc<Spo2Doc>("api/v1/health/spo2?from=$day&to=$day")
    val stress = rememberDoc<StressDoc>("api/v1/health/stress?from=$day&to=$day")
    val nights = rememberDoc<SleepDoc>("api/v1/health/sleep?from=$day&to=$day")
    val allowHealth = rememberHealthAsk()
    val watch by WatchState.flow.collectAsState()
    val watchPrefs = remember(watch) { WatchPrefs(context) }
    // The dot turns amber with time, so the page looks again every minute.
    val clockNow by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(60_000)
            value = System.currentTimeMillis()
        }
    }
    val doc = now.value
    val byDate = shownDays.orEmpty().associateBy { it.date }
    val shown = byDate[day.toString()]
    // An answer kept from another day isn't today's.
    val docToday = doc?.takeIf { it.today == today.toString() }
    val live = if (isToday) docToday else null
    // Today's count is never fewer than the watch's own, as the widgets and the watch's faces have it.
    val ownSteps = rememberOwnSteps()
    val todayCount = todaySteps(docToday?.steps ?: byDate[today.toString()]?.steps, ownSteps, today)
    val stepsByDate = remember(streakDays.value, shownDays, doc, ownSteps) {
        buildMap<LocalDate, Double?> {
            (streakDays.value?.days.orEmpty() + shownDays.orEmpty()).forEach { d ->
                runCatching { LocalDate.parse(d.date) }.getOrNull()?.let { put(it, d.steps) }
            }
            todaySteps(docToday?.steps ?: get(today), ownSteps, today)?.let { put(today, it) }
        }
    }
    val run = if (day < streakFrom || (streakDays.value == null && shownDays == null)) null else streak(stepsByDate, model.stepsGoal, day, today)
    // Where the run starts: back from the day, or from the day before while today isn't on goal yet.
    val runEnd = if (day == today && stepTier(stepsByDate[day], model.stepsGoal) == StepTier.UNDER) day.minusDays(1) else day
    val removed = rememberRemovedSleeps()
    val daySleeps = sleepDays(nights.value?.sessions.orEmpty().filter { it.day == day.toString() && !removed.hides(it) }).firstOrNull().orEmpty()
    val linked = watchPrefs.ready && (watch.status == WatchNow.Status.CONNECTED || watch.status == WatchNow.Status.CONNECTING)
    val view = HealthView(
        today = today,
        day = day,
        sync = freshness(linked, watchPrefs.lastSync, clockNow),
        syncedAt = watchPrefs.lastSync,
        problem = problemOf(now, daysDoc),
        steps = if (isToday) todayCount else shown?.steps,
        stepsGoal = model.stepsGoal,
        sleep = live?.sleep?.takeIf { it.day == day.toString() && !removed.hides(it) } ?: nightOf(daySleeps),
        sleepGoalMin = model.sleepGoalMin,
        sleeps = daySleeps,
        resting = live?.heartRate?.resting ?: shown?.heartRate?.resting,
        latest = live?.heartRate?.latest,
        heart = heart.value.points(),
        // Today's ring in the week is today's live figure, as the big ring is.
        week = datesFrom(monday, sunday).map { d ->
            val hd = byDate[d.toString()]
            d to if (d == today && todayCount != null) (hd ?: HealthDay(d.toString())).copy(steps = todayCount) else hd
        },
        weighings = weights.value?.weighings.orEmpty(),
        // Until every kind is allowed, including the ones this version added, so nothing waits unseen.
        needsHealthAccess = model.health.available && !model.granted.containsAll(HealthData.READ + HealthData.WRITE_WATCH),
        person = model.person,
        distance = live?.distance ?: shown?.distance,
        energy = live?.activeEnergy ?: shown?.activeEnergy,
        spo2 = spo2.value.points(),
        stress = stress.value.points(),
        days = shownDays.orEmpty(),
        halves = halfHours(minutes.value.minutes(), day).toList(),
        weightGoal = model.weightGoalKg,
        nowShare = if (isToday) clockShare(clockNow, today, ZoneId.systemDefault()) else null,
        streak = run,
        streakMore = run != null && run > 0 && runEnd.minusDays(run - 1L) <= streakFrom,
    )
    HealthContent(
        view,
        refreshing = now.loading,
        onRefresh = {
            model.syncWatch()
            model.uploadNow()
            listOfNotNull(now, ownDays, heart, weights, minutes, spo2, stress, nights, streakDays).forEach { it.refresh() }
        },
        open = open,
        allowHealth = allowHealth,
        weighIn = weighIn,
        step = { back = stepBack(back, it) },
        pickDay = { d -> backOf(d, today)?.let { back = it } },
        openDevices = openDevices,
    )
}

@Composable
fun HealthContent(
    v: HealthView,
    refreshing: Boolean = false,
    onRefresh: () -> Unit = {},
    open: (Metric) -> Unit = {},
    allowHealth: () -> Unit = {},
    weighIn: (() -> Unit)? = null,
    /** Moves the day chooser by that many days: −1 is the day before. */
    step: (Long) -> Unit = {},
    pickDay: (LocalDate) -> Unit = {},
    openDevices: () -> Unit = {},
) {
    val trends = remember(v.days, v.day, v.weighings, v.weightGoal) { trendsOf(v) }
    val endOfDay = midnightOf(v.day.plusDays(1))
    // Weight and body fat as they stood at the end of the day shown.
    val asOf = remember(v.weighings, v.day) { v.weighings.filter { (epochOf(it.at) ?: Long.MAX_VALUE) < endOfDay } }
    Page(refreshing, onRefresh) {
        item { HealthBar(v, step, pickDay, openDevices) }
        if (v.needsHealthAccess) item { AllowHealthCard(allowHealth) }
        item { Hero(v, step) { open(Metric.STEPS) } }
        item { WeekGoals(v, step, pickDay) { open(Metric.STEPS) } }
        item {
            CardPair(
                { m -> HeartCard(v, trends[Metric.HEART], m) { open(Metric.HEART) } },
                { m -> SleepCard(v, trends[Metric.SLEEP], m) { open(Metric.SLEEP) } },
            )
        }
        item {
            CardPair(
                { m -> AmountCard(Amount.DISTANCE, v, trends[Metric.DISTANCE], m) { open(Metric.DISTANCE) } },
                { m -> AmountCard(Amount.ENERGY, v, trends[Metric.ENERGY], m) { open(Metric.ENERGY) } },
            )
        }
        if (v.spo2.isNotEmpty() || v.stress.isNotEmpty() || v.days.any { it.spo2 != null || it.stress != null }) {
            item {
                CardPair(
                    { m -> Spo2Card(v, trends[Metric.SPO2], m) { open(Metric.SPO2) } },
                    { m -> StressCard(v, trends[Metric.STRESS], m) { open(Metric.STRESS) } },
                )
            }
        }
        item {
            CardPair(
                { m -> WeightCard(v, asOf, trends[Metric.WEIGHT], weighIn, m) { open(Metric.WEIGHT) } },
                { m -> FatCard(v, asOf, m) { open(Metric.FAT) } },
            )
        }
        item {
            TodayTimeline(
                TimelineView(v.day, v.halves, v.heart, v.spo2, v.stress, v.sleeps.ifEmpty { listOfNotNull(v.sleep?.takeIf { it.day == v.day.toString() }) }, v.nowShare, v.stepsGoal, dayTitle(v.day, v.today)),
                open,
            )
        }
    }
}

/**
 * The page's top: the xrnfit tile where the name would be, the day chooser in the middle, and a dot
 * for how fresh the watch's data is (green, amber when stale, grey without the watch), which opens Devices.
 */
@Composable
private fun HealthBar(v: HealthView, step: (Long) -> Unit, pickDay: (LocalDate) -> Unit, openDevices: () -> Unit) {
    var month by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(52.dp).padding(start = 2.dp), Alignment.CenterStart) { AppTile(30.dp) }
            Row(Modifier.weight(1f).swipeStep(step), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                IconButton({ step(-1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Day before", tint = colors.text) }
                Box {
                    Row(
                        Modifier.widthIn(min = 104.dp).clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Show the month") { month = true }
                            .padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Text(dayTitle(v.day, v.today), style = Type.cardTitle, color = colors.text, textAlign = TextAlign.Center, maxLines = 1)
                        Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(20.dp), tint = colors.muted)
                    }
                    MonthDrop(month, { month = false }, v.day, v.today, v.stepsGoal, v.week.associate { (d, hd) -> d to hd?.steps }, pickDay)
                }
                val later = v.day < v.today
                IconButton({ step(1) }, enabled = later) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Day after", tint = if (later) colors.text else colors.faint)
                }
            }
            Box(Modifier.width(52.dp).height(48.dp).clip(CircleShape).clickable(onClick = openDevices), Alignment.Center) { SyncDot(v.sync, v.syncedAt) }
        }
        if (v.problem != null) Text(v.problem, Modifier.fillMaxWidth(), style = Type.small, color = colors.bad, textAlign = TextAlign.Center, maxLines = 1)
    }
}

/** Green when the watch synced lately, amber when not, grey when it's away or not set up. */
@Composable
private fun SyncDot(f: Freshness, at: Long) {
    val color = when (f) {
        Freshness.FRESH -> colors.good
        Freshness.STALE -> colors.warn
        Freshness.OFF -> colors.faint
    }
    val said = when (f) {
        Freshness.OFF -> "Watch not connected"
        else -> if (at > 0) "Watch synced ${ago(at)}" else "Watch not synced yet"
    }
    Box(
        Modifier.size(12.dp).clip(CircleShape).background(color.copy(alpha = 0.25f)).semantics { contentDescription = said },
        Alignment.Center,
    ) { Box(Modifier.size(8.dp).clip(CircleShape).background(color)) }
}

@Composable
private fun CardPair(left: @Composable (Modifier) -> Unit, right: @Composable (Modifier) -> Unit) {
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        left(Modifier.weight(1f).fillMaxHeight())
        right(Modifier.weight(1f).fillMaxHeight())
    }
}

// ---- the last 7 days against the 4 weeks before, on each card ---------------------------------------

/** Which way is better for a measure, to colour its change. */
private enum class Better { UP, DOWN, NEITHER }

/** A card's change: "↑12%", "↓1", "→", which way it went (null for steady), and which way is better. */
private data class Change(val text: String, val up: Boolean?, val better: Better)

private fun trendsOf(v: HealthView): Map<Metric, Change> {
    val byDate = v.days.associateBy { it.date }
    val dates = (34L downTo 0L).map { v.day.minusDays(it) }
    fun series(f: (HealthDay) -> Double?) = dates.map { d -> d to byDate[d.toString()]?.let(f)?.takeIf { it > 0 } }
    fun share(t: Trend, better: Better): Change? = t.share?.let { s ->
        if (abs(s) < 0.005) Change("→", null, better) else Change((if (s > 0) "↑" else "↓") + "${(abs(s) * 100).roundToLong()}%", s > 0, better)
    }
    fun plus(t: Trend, better: Better, least: Double = 0.5, f: (Double) -> String): Change? = t.change?.let { c ->
        if (abs(c) < least) Change("→", null, better) else Change((if (c > 0) "↑" else "↓") + f(abs(c)), c > 0, better)
    }
    val weightDays: List<Pair<LocalDate, Double?>> = lastEachDay(v.weighings).map { (d, w) -> d to w.kg }
    val wTrend = latestAgainst(weightDays, v.day)
    val towards = v.weightGoal?.let { g -> wTrend.recent?.let { if (it > g) Better.DOWN else Better.UP } } ?: Better.NEITHER
    return buildMap {
        share(trendOf(series { it.distance }, v.day), Better.UP)?.let { put(Metric.DISTANCE, it) }
        share(trendOf(series { it.activeEnergy }, v.day), Better.UP)?.let { put(Metric.ENERGY, it) }
        plus(trendOf(series { it.sleep?.minutes }, v.day), Better.UP) { hm(it) }?.let { put(Metric.SLEEP, it) }
        plus(trendOf(series { it.heartRate?.resting }, v.day), Better.DOWN) { "${it.roundToLong()}" }?.let { put(Metric.HEART, it) }
        plus(trendOf(series { it.spo2?.avg }, v.day), Better.UP) { "${it.roundToLong()}" }?.let { put(Metric.SPO2, it) }
        plus(trendOf(series { it.stress?.avg }, v.day), Better.DOWN) { "${it.roundToLong()}" }?.let { put(Metric.STRESS, it) }
        plus(wTrend, towards, least = 0.05) { String.format(Locale.ENGLISH, "%.1f", it) }?.let { put(Metric.WEIGHT, it) }
    }
}

@Composable
private fun ChangePill(c: Change?) {
    c ?: return
    val color = when {
        c.up == null || c.better == Better.NEITHER -> colors.muted
        c.up == (c.better == Better.UP) -> colors.good
        else -> colors.warn
    }
    Text(
        c.text,
        Modifier.clip(RoundedCornerShape(10.dp)).background(color.copy(alpha = 0.14f)).padding(horizontal = 7.dp, vertical = 2.dp)
            .semantics { contentDescription = "Last 7 days ${c.text}" },
        style = Type.tiny,
        color = color,
        maxLines = 1,
    )
}

// ---- the top --------------------------------------------------------------------------------------

/**
 * The day's steps ring: it laps past the goal, in the day's tier colour, with a rim from the goal
 * on and dots then stars round it the higher the tier ([HeroRing]). A swipe across it goes to the
 * day before or after.
 */
@Composable
private fun Hero(v: HealthView, step: (Long) -> Unit, onClick: () -> Unit) {
    val steps = v.steps ?: 0.0
    val tier = stepTier(steps, v.stepsGoal)
    val ink = tierInk(tier)
    // The top tier's figure is drawn in its garnet, as its ring is.
    val figure = if (tier == StepTier.MASTER) Type.hero.copy(brush = Brush.linearGradient(colors.masterText)) else Type.hero.copy(color = ink)
    Box(Modifier.fillMaxWidth().swipeStep(step)) {
        HeroRing(
            steps, v.stepsGoal,
            Modifier.align(Alignment.Center).size(256.dp).clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick),
            label = "Steps ${count(steps)} of ${count(v.stepsGoal.toDouble())}",
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(count(steps), style = figure)
                ToNextLine(steps, v.stepsGoal, Type.label, colors.muted, 14.dp, Modifier.padding(top = 2.dp))
            }
        }
        v.streak?.takeIf { it > 0 }?.let { n ->
            Column(Modifier.align(Alignment.BottomEnd).padding(end = 4.dp, bottom = 4.dp), horizontalAlignment = Alignment.End) {
                Text(if (v.streakMore) "$n+" else "$n", style = Type.value, color = colors.steps, maxLines = 1)
                Text("day streak", style = Type.small, color = colors.muted, maxLines = 1)
            }
        }
    }
}

/**
 * The week of the day shown, Monday to Sunday, a ring a day in its tier colour ([DayRing]),
 * with each tier's days as small medals. A ring picks its day; the arrows and a swipe go a week back or on.
 */
@Composable
private fun WeekGoals(v: HealthView, step: (Long) -> Unit, pickDay: (LocalDate) -> Unit, onClick: () -> Unit) {
    val tiers = v.week.filter { it.first <= v.today }.groupingBy { stepTier(it.second?.steps, v.stepsGoal) }.eachCount()
    val monday = v.week.firstOrNull()?.first ?: weekOf(v.day).first
    val later = weekOf(v.today).first > monday
    FitCard(padding = 16.dp, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(weekTitle(monday, v.today), Modifier.weight(1f), style = Type.cardTitle, color = colors.text, maxLines = 1)
            MedalCounts(tiers)
            Spacer(Modifier.width(6.dp))
            SmallArrow(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Week before", true) { step(-7) }
            SmallArrow(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Week after", later) { step(7) }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().swipeStep { step(it * 7) }, horizontalArrangement = Arrangement.SpaceBetween) {
            v.week.forEach { (day, d) ->
                val future = day > v.today
                val chosen = day == v.day
                Column(
                    Modifier.clip(RoundedCornerShape(14.dp))
                        .background(if (chosen) colors.card2 else Color.Transparent)
                        .clickable(enabled = !future) { pickDay(day) }
                        .padding(horizontal = 5.dp, vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    DayRing(d?.steps, v.stepsGoal, Modifier.size(36.dp), future = future)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        dayLetter(day),
                        style = Type.tiny.copy(fontWeight = if (day == v.today) FontWeight.Bold else FontWeight.Normal),
                        color = when {
                            chosen || day == v.today -> colors.text
                            future -> colors.faint
                            else -> colors.muted
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SmallArrow(icon: ImageVector, said: String, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(34.dp).clip(CircleShape).clickable(enabled = enabled, onClick = onClick), Alignment.Center) {
        Icon(icon, said, Modifier.size(22.dp), tint = if (enabled) colors.text else colors.faint)
    }
}

// ---- the cards ------------------------------------------------------------------------------------

@Composable
private fun SmallCard(
    icon: ImageVector,
    color: Color,
    title: String,
    value: String,
    unit: String?,
    sub: String?,
    change: Change?,
    modifier: Modifier,
    onClick: () -> Unit,
    bottom: (@Composable () -> Unit)? = null,
    chart: @Composable () -> Unit,
) {
    FitCard(modifier, onClick = onClick, padding = 14.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBadge(icon, color, 28.dp)
            Spacer(Modifier.width(8.dp))
            Text(title, style = Type.cardTitle, color = colors.text, maxLines = 1)
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            ValueUnit(value, unit, color = color, style = Type.value)
            Spacer(Modifier.weight(1f))
            ChangePill(change)
        }
        Text(sub ?: " ", style = Type.small, color = colors.muted, maxLines = 1)
        Spacer(Modifier.height(12.dp))
        Spacer(Modifier.weight(1f))
        chart()
        bottom?.invoke()
    }
}

@Composable
private fun HeartCard(v: HealthView, change: Change?, modifier: Modifier, onClick: () -> Unit) {
    val lo = v.heart.minOfOrNull { it.second }
    val hi = v.heart.maxOfOrNull { it.second }
    // Today the latest beat; a day that's over, its average.
    val shown = v.latest?.bpm ?: v.heart.map { it.second }.takeIf { it.isNotEmpty() }?.average()
    SmallCard(
        Icons.Filled.Favorite, colors.heart, "Heart rate",
        shown?.roundToLong()?.toString() ?: DASH, "bpm",
        listOfNotNull(v.resting?.let { "Resting ${it.roundToLong()}" }, if (lo != null && hi != null) "${lo.roundToLong()}–${hi.roundToLong()}" else null).joinToString(" · "),
        change, modifier, onClick,
    ) { HourStripes(hourlyRanges(v.heart, v.day), colors.heart, Modifier.fillMaxWidth().height(40.dp)) }
}

@Composable
private fun SleepCard(v: HealthView, change: Change?, modifier: Modifier, onClick: () -> Unit) {
    val s = v.sleep
    val spans = spansOf(s)
    val start = epochOf(s?.start)
    val end = epochOf(s?.end)
    val score = scoreOf(s, v.sleepGoalMin)
    SmallCard(
        Icons.Filled.Bedtime, colors.sleep, "Sleep",
        // The day's time asleep, naps and all; the times and stages are the night's.
        hm(asleepIn(v.sleeps) ?: s?.minutes), null,
        s?.let { listOfNotNull("${clockOf(it.start)}–${clockOf(it.end)}", score?.score?.toString()).joinToString(" · ") } ?: DASH,
        change, modifier, onClick,
    ) {
        if (start != null && end != null && spans.isNotEmpty()) {
            Hypnogram(spans, start, end, Modifier.fillMaxWidth().height(40.dp))
        } else {
            StageStrip(emptyList(), 0, 1, Modifier.fillMaxWidth().height(40.dp))
        }
    }
}

/** Distance or active energy: the day's figure, and the 7 days to it as bars. */
@Composable
private fun AmountCard(amount: Amount, v: HealthView, change: Change?, modifier: Modifier, onClick: () -> Unit) {
    val byDate = v.days.associateBy { it.date }
    val shown = if (amount == Amount.DISTANCE) v.distance else v.energy
    val week = (6L downTo 1L).map { v.day.minusDays(it) }.map { d -> byDate[d.toString()]?.let(amount::of) } + shown?.takeIf { it > 0 }
    val avg = week.filterNotNull().takeIf { it.isNotEmpty() }?.average()
    SmallCard(
        if (amount == Amount.DISTANCE) Icons.Filled.Route else Icons.Filled.LocalFireDepartment, amount.color(), amount.title,
        amount.text(shown), amount.unit,
        avg?.let { "Avg ${amount.text(it)}" },
        change, modifier, onClick,
    ) { GoalBars(week, amount.color(), Modifier.fillMaxWidth().height(40.dp), highlight = 6, checks = false) }
}

@Composable
private fun Spo2Card(v: HealthView, change: Change?, modifier: Modifier, onClick: () -> Unit) {
    val last = v.spo2.maxByOrNull { it.first }
    val low = v.spo2.minOfOrNull { it.second }
    val shown = if (v.day == v.today) last?.second else v.spo2.map { it.second }.takeIf { it.isNotEmpty() }?.average()
    SmallCard(
        Icons.Filled.WaterDrop, colors.spo2, "SpO₂",
        whole(shown), "%",
        low?.let { "Low ${it.roundToLong()}" },
        change, modifier, onClick,
    ) { HourStripes(hourlyRanges(v.spo2, v.day), colors.spo2, Modifier.fillMaxWidth().height(40.dp)) }
}

@Composable
private fun StressCard(v: HealthView, change: Change?, modifier: Modifier, onClick: () -> Unit) {
    val avg = v.stress.map { it.second }.takeIf { it.isNotEmpty() }?.average()
    SmallCard(
        Icons.Filled.Waves, colors.stress, "Stress",
        whole(avg), null,
        avg?.let { stressWord(it) },
        change, modifier, onClick,
    ) { HourStripes(hourlyRanges(v.stress, v.day), colors.stress, Modifier.fillMaxWidth().height(40.dp)) }
}

/**
 * The latest weight as of the day shown, its change, when it was weighed, and its last 30 days as
 * a line, one point a day, with the goal faintly when it's in range.
 */
@Composable
private fun WeightCard(v: HealthView, asOf: List<Weighing>, change: Change?, weighIn: (() -> Unit)?, modifier: Modifier, onClick: () -> Unit) {
    val daily = remember(asOf) { lastEachDay(asOf) }
    val latest = daily.lastOrNull()?.second
    val from = v.day.minusDays(29)
    val month = daily.filter { !it.first.isBefore(from) }.map { (d, w) -> d to w.kg }
    SmallCard(
        Icons.Filled.MonitorWeight, colors.weight, "Weight",
        kg2(latest?.kg), "kg",
        latest?.let { w -> epochOf(w.at)?.let { weighedWhen(it, v.today) } },
        change, modifier, onClick,
        bottom = weighIn?.let { start -> { WeighInButton(start) } },
    ) {
        if (month.isNotEmpty()) {
            DayLine(month, from, v.day, colors.weight, Modifier.fillMaxWidth().height(44.dp), goal = v.weightGoal, scale = false, minSpan = 0.6, stroke = 2f)
        } else {
            Spacer(Modifier.height(44.dp))
        }
    }
}

@Composable
private fun WeighInButton(onClick: () -> Unit) {
    Spacer(Modifier.height(10.dp))
    Text(
        "Weigh in",
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.weight.copy(alpha = 0.18f))
            .clickable(onClick = onClick).padding(vertical = 8.dp),
        style = Type.label,
        color = colors.weight,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun FatCard(v: HealthView, asOf: List<Weighing>, modifier: Modifier, onClick: () -> Unit) {
    val latest = asOf.sortedBy { epochOf(it.at) ?: 0L }.lastOrNull { fatOf(it, v.person) != null }
    val fat = latest?.let { fatOf(it, v.person) }
    val band = if (fat != null && v.person != null) fatBand(fat, v.person.sex) else null
    val bmi = latest?.let { w -> v.person?.let { bmi(w.kg, it.heightCm) } }
    SmallCard(
        Icons.Filled.Percent, colors.awake, "Body fat",
        fat?.let { String.format(Locale.ENGLISH, "%.1f", it) } ?: DASH, "%",
        listOfNotNull(band?.label, bmi?.let { String.format(Locale.ENGLISH, "BMI %.1f", it) }).joinToString(" · ").ifEmpty { null },
        null, modifier, onClick,
    ) {
        if (fat != null && v.person != null) {
            val (low, high) = fatEdges(v.person.sex)
            RangeBar(fat, low, high, Modifier.fillMaxWidth().height(20.dp))
        }
    }
}

/** The watch's own bands for its stress score. */
fun stressWord(score: Double): String = when {
    score < 40 -> "Relaxed"
    score < 60 -> "Mild"
    score < 80 -> "Moderate"
    else -> "High"
}

/** Shown until Health Connect access is allowed. */
@Composable
fun AllowHealthCard(allow: () -> Unit) {
    FitCard(tint = colors.accent) {
        Text("Allow Health Connect", style = Type.cardTitle, color = colors.text)
        Spacer(Modifier.height(12.dp))
        Action("Allow access", onClick = allow)
    }
}

@Composable
fun CenteredNote(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(vertical = 24.dp), style = Type.body, color = colors.muted, textAlign = TextAlign.Center)
}
