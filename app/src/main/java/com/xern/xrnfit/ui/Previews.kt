package com.xern.xrnfit.ui

import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import com.xern.xrnfit.widget.widgetCard
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.tooling.preview.Preview
import com.xern.xrnfit.data.Beat
import com.xern.xrnfit.data.HealthDay
import com.xern.xrnfit.data.HeartDay
import com.xern.xrnfit.data.SleepDay
import com.xern.xrnfit.data.SleepSession
import com.xern.xrnfit.data.StageSpan
import com.xern.xrnfit.data.Weighing
import com.xern.xrnfit.data.datesFrom
import com.xern.xrnfit.data.periodOf
import com.xern.xrnfit.data.twelveMonthsOf
import com.xern.xrnfit.data.windowOf
import com.xern.xrnfit.data.weekOf
import com.xern.xrnfit.watch.GetUp
import com.xern.xrnfit.watch.QuietDuring
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.sin

// Made-up data for drawing the screens without a phone (android preview render). The addresses
// are from RFC 7042's documentation range.

private val zone: ZoneId = ZoneId.of("Australia/Sydney")
private val today: LocalDate = LocalDate.of(2026, 11, 15)

private fun iso(day: LocalDate, h: Int, m: Int) = day.atTime(h, m).atZone(zone).toOffsetDateTime().toString()

private fun sampleNight(day: LocalDate, minutes: Double = 412.0): SleepSession {
    val stages = mutableListOf<StageSpan>()
    var t = day.minusDays(1).atTime(23, 10)
    val cycle = listOf("light" to 25L, "deep" to 30L, "light" to 15L, "rem" to 20L)
    var i = 0
    while (t.isBefore(day.atTime(6, 30))) {
        val (stage, len) = if (i % 9 == 8) "awake" to 6L else cycle[i % cycle.size]
        val end = t.plusMinutes(len)
        stages += StageSpan(t.atZone(zone).toOffsetDateTime().toString(), end.atZone(zone).toOffsetDateTime().toString(), stage)
        t = end
        i++
    }
    return SleepSession(day.toString(), iso(day.minusDays(1), 23, 10), iso(day, 6, 40), minutes, "gadgetbridge", stages)
}

private fun sampleDay(d: LocalDate, back: Int): HealthDay {
    val k = back % 7
    // Short of the 6,000 goal, past it, one and a half, twice, two and a half and three times it, so every tier shows.
    val steps = if (back == 0) 8240.0 else listOf(8120.0, 5230.0, 12940.0, 9800.0, 3105.0, 17330.0, 6220.0)[k] + (back % 11) * 180
    return HealthDay(
        d.toString(),
        steps = steps,
        sleep = SleepDay(minutes = 380.0 + k * 14, deep = 70.0 + k * 3, light = 220.0, rem = 75.0 + k * 4, awake = 18.0, start = iso(d.minusDays(1), 23, 10), end = iso(d, 6, 40)),
        heartRate = HeartDay(min = 49.0 + k, avg = 68.0 + k, max = 118.0 + k * 6, resting = 56.0 + k % 3 + (back % 13) / 6),
        weightKg = if (back % 3 == 0) 79.1 - (29 - back) * 0.022 else null,
        distance = steps * 0.72,
        activeEnergy = steps * 0.045,
        spo2 = com.xern.xrnfit.data.Spread(min = 92.0 + k % 4, avg = 96.0 + k % 3, max = 99.0),
        stress = com.xern.xrnfit.data.Spread(min = 8.0 + k, avg = 24.0 + k * 5, max = 46.0 + k * 7),
    )
}

/** A nap after the night, as the watch reports one: no stages. */
private val sampleNap = SleepSession(today.toString(), iso(today, 11, 35), iso(today, 12, 20), 45.0, "xrnfit-watch")

private val sampleDays: List<HealthDay> = (34 downTo 0).map { back -> sampleDay(today.minusDays(back.toLong()), back) }

private val sampleYear: List<HealthDay> = (364 downTo 0).map { back -> sampleDay(today.minusDays(back.toLong()), back) }

/** Steps back to 2019, thinner years before the watch, as the hub holds them. */
private val sampleAll: List<HealthDay> = generateSequence(LocalDate.of(2019, 12, 14)) { it.plusDays(1) }.takeWhile { !it.isAfter(today) }.map { d ->
    val back = java.time.temporal.ChronoUnit.DAYS.between(d, today).toInt()
    val base = when (d.year) { 2019 -> 4800.0; 2020 -> 4300.0; 2021 -> 1300.0; 2022 -> 2600.0; 2023 -> 1850.0; 2024 -> 1750.0; 2025 -> 1500.0; else -> 8600.0 }
    val seen = d.year >= 2022 || back % 9 == 0
    HealthDay(d.toString(), steps = if (seen) base * (0.6 + ((back * 37) % 80) / 100.0) else null)
}.toList()

private val sampleHeart: List<Pair<Long, Double>> = (0 until 20 * 12).map { i ->
    val at = today.atStartOfDay(zone).toInstant().toEpochMilli() + i * 5 * 60_000L
    val h = i / 12.0
    at to (60 + 18 * sin((h - 9) / 24 * 2 * PI) + (if (h in 17.0..18.0) 40.0 else 0.0) + (i % 5))
}

/**
 * Four months of weighings, most mornings every few days, with ten days away in October, an evening
 * weighing after a morning one (the evening's is the day's), and two this morning.
 */
private val sampleWeighings: List<Weighing> = (119 downTo 0).filter { b -> (b % 3 == 0 || b % 7 == 1) && b !in 40..49 }.map { b ->
    val d = today.minusDays(b.toLong())
    val kg = 79.6 - (119 - b) * 0.009 + 0.18 * sin(b / 4.0)
    Weighing(iso(d, 7, 5 + b % 20), Math.round(kg * 100) / 100.0, 510.0 + b % 9, "xrnfit-scale")
} + listOf(
    Weighing(iso(today.minusDays(6), 21, 40), 79.25, 506.0, "xrnfit-scale"),
    Weighing(iso(today, 7, 30), 78.45, 512.0, "xrnfit-scale", body = mapOf("fat" to 17.5)), // the scale's own body fat
)

private fun at(h: Int, m: Int): Long = today.atTime(h, m).atZone(zone).toInstant().toEpochMilli()

// 8,240 steps: three walks, a few steps between.
private val sampleMinutes: List<com.xern.xrnfit.data.StepMinute> =
    (0 until 32).map { com.xern.xrnfit.data.StepMinute(at(8, 10 + it), if (it < 24) 112 else 66) } +
        (0 until 14).map { com.xern.xrnfit.data.StepMinute(at(12, 5 + it), 73) } +
        (0 until 53).map { com.xern.xrnfit.data.StepMinute(at(17, 35) + it * 60_000L, 73) } +
        listOf(at(7, 2), at(10, 20), at(14, 40), at(19, 10)).map { com.xern.xrnfit.data.StepMinute(it, 31) }

private val sampleSpo2 = (0 until 40).map { at(0, 30) + it * 10 * 60_000L to (95.0 + (it % 3) - if (it == 17) 3 else 0) }
private val sampleStress = (0 until 20 * 6).map { at(0, 0) + it * 10 * 60_000L to (20.0 + 25 * sin(it / 18.0) + (it % 7) * 3).coerceIn(5.0, 90.0) }

private val samplePerson = com.xern.xrnfit.data.Person(181, 34, com.xern.xrnfit.data.Sex.MALE)

private val sampleWeek = datesFrom(weekOf(today).first, weekOf(today).second).map { d -> d to sampleDays.firstOrNull { it.date == d.toString() } }

private val sampleHealth = HealthView(
    today = today,
    sync = com.xern.xrnfit.data.Freshness.FRESH,
    syncedAt = at(19, 15),
    steps = 8240.0,
    stepsGoal = 6000,
    sleep = sampleNight(today),
    sleepGoalMin = 480,
    sleeps = listOf(sampleNight(today), sampleNap),
    resting = 56.0,
    latest = Beat(iso(today, 19, 50), 72.0),
    heart = sampleHeart,
    week = sampleWeek,
    weighings = sampleWeighings,
    person = samplePerson,
    distance = 5520.0,
    energy = 352.0,
    spo2 = sampleSpo2,
    stress = sampleStress,
    days = sampleDays,
    halves = com.xern.xrnfit.data.halfHours(sampleMinutes, today, zone).toList(),
    weightGoal = 76.0,
    nowShare = 0.83f,
    streak = 12,
)

/** The Health page on a day before today: that day's figures, and the week with it picked. */
private fun sampleHealthOn(day: LocalDate): HealthView {
    val d = sampleDays.first { it.date == day.toString() }
    val shift = java.time.temporal.ChronoUnit.DAYS.between(day, today) * 86_400_000L
    fun back(points: List<Pair<Long, Double>>) = points.map { it.first - shift to it.second }
    return sampleHealth.copy(
        day = day,
        sync = com.xern.xrnfit.data.Freshness.STALE,
        steps = d.steps,
        sleep = sampleNight(day, d.sleep!!.minutes),
        sleeps = listOf(sampleNight(day, d.sleep!!.minutes)),
        resting = d.heartRate?.resting,
        latest = null,
        heart = back(sampleHeart).map { it.first to it.second + 4 },
        distance = d.distance,
        energy = d.activeEnergy,
        spo2 = back(sampleSpo2),
        stress = back(sampleStress),
        days = sampleDays.filter { !LocalDate.parse(it.date).isAfter(day) },
        // The same walks, scaled to the day's total.
        halves = com.xern.xrnfit.data.halfHours(sampleMinutes.map { it.copy(at = it.at - shift, steps = it.steps * d.steps!!.toLong() / 8231) }, day, zone).toList(),
        nowShare = null,
    )
}

@Composable
private fun Frame(dark: Boolean = true, content: @Composable () -> Unit) {
    FitTheme(dark) { Box(Modifier.fillMaxSize().background(colors.bg)) { content() } }
}

@Preview(name = "Health dark", widthDp = 393, heightDp = 2000)
@Composable
fun HealthDarkPreview() = Frame { HealthContent(sampleHealth, weighIn = {}) }

@Preview(name = "Health light", widthDp = 393, heightDp = 2000)
@Composable
fun HealthLightPreview() = Frame(dark = false) { HealthContent(sampleHealth, weighIn = {}) }

@Preview(name = "Health yesterday", widthDp = 393, heightDp = 2000)
@Composable
fun HealthYesterdayPreview() = Frame { HealthContent(sampleHealthOn(today.minusDays(1)), weighIn = {}) }

/** A master day: past three times the goal, the ring glossy black with sparks, the timeline's last bars too. */
@Preview(name = "Health master day", widthDp = 393, heightDp = 1500)
@Composable
fun HealthMasterPreview() = Frame {
    HealthContent(sampleHealth.copy(steps = 19_480.0, halves = sampleHealth.halves.map { it * 19_480 / 8_231 }), weighIn = {})
}

@Preview(name = "Health master day light", widthDp = 393, heightDp = 700)
@Composable
fun HealthMasterLightPreview() = Frame(dark = false) {
    HealthContent(sampleHealth.copy(steps = 19_480.0, halves = sampleHealth.halves.map { it * 19_480 / 8_231 }), weighIn = {})
}

@Preview(name = "Health long streak", widthDp = 393, heightDp = 700)
@Composable
fun HealthLongStreakPreview() = Frame(dark = false) { HealthContent(sampleHealth.copy(streak = 400, streakMore = true), weighIn = {}) }

@Preview(name = "Health empty", widthDp = 393, heightDp = 1900)
@Composable
fun HealthEmptyPreview() = Frame {
    HealthContent(
        HealthView(
            today = today, steps = null, stepsGoal = 6000, sleep = null, sleepGoalMin = 480, resting = null, latest = null, heart = emptyList(),
            week = datesFrom(weekOf(today).first, weekOf(today).second).map { it to null }, weighings = emptyList(), needsHealthAccess = true,
            problem = "Can't reach the server",
        ),
    )
}

/**
 * A sheet over a page as [Sheet] draws it: the page dimmed, the sheet at its foot, inset from the
 * edges, and above the keyboard when [keyboard] is up.
 */
@Composable
private fun SheetOver(
    dark: Boolean = true,
    keyboard: androidx.compose.ui.unit.Dp = 0.dp,
    page: @Composable () -> Unit = {},
    body: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) = Frame(dark) {
    page()
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = SHEET_SCRIM)))
    androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().padding(SHEET_GAP), androidx.compose.ui.Alignment.BottomCenter) { SheetFrame(content = body) }
        if (keyboard > 0.dp) Keyboard(Modifier.fillMaxWidth().height(keyboard))
    }
}

/** A keyboard's room, drawn plainly: three rows of keys and a space bar. */
@Composable
private fun Keyboard(modifier: Modifier) {
    val bg = if (colors.dark) Color(0xFF1A1A1D) else Color(0xFFD3D6DC)
    val key = if (colors.dark) Color(0xFF38383E) else Color.White
    androidx.compose.foundation.Canvas(modifier.background(bg)) {
        val gap = 6.dp.toPx()
        val side = 4.dp.toPx()
        val top = 10.dp.toPx()
        val rowH = (size.height - top - 34.dp.toPx()) / 4
        val w = (size.width - 2 * side) / 10
        fun keyAt(x: Float, y: Float, kw: Float) = drawRoundRect(
            key, androidx.compose.ui.geometry.Offset(x + gap / 2, y + gap / 2),
            androidx.compose.ui.geometry.Size(kw - gap, rowH - gap), androidx.compose.ui.geometry.CornerRadius(6.dp.toPx()),
        )
        listOf(10 to 0f, 9 to 0.5f, 7 to 1.5f).forEachIndexed { r, (n, indent) ->
            repeat(n) { i -> keyAt(side + (indent + i) * w, top + r * rowH, w) }
        }
        val y = top + 3 * rowH
        keyAt(side, y, 1.5f * w)
        keyAt(side + 1.5f * w, y, w)
        keyAt(side + 2.5f * w, y, 5f * w)
        keyAt(side + 7.5f * w, y, w)
        keyAt(side + 8.5f * w, y, 1.5f * w)
    }
}

/** The weigh-in sheet over the Health page, at one of its steps. */
@Composable
private fun WeighInOver(state: com.xern.xrnfit.scale.ScaleNow, dark: Boolean = true) =
    SheetOver(dark, page = { HealthContent(sampleHealth, weighIn = {}) }) { WeighInBody(state, samplePerson, 78.65) }

private val sampleWeighed = com.xern.xrnfit.scale.Weighed("scale-1", at(7, 12), 78.45, 512, 510, fat = 17.5)

@Preview(name = "Weigh in: step on", widthDp = 393, heightDp = 850)
@Composable
fun WeighInWaitingPreview() = WeighInOver(com.xern.xrnfit.scale.ScaleNow.Waiting)

@Preview(name = "Weigh in: live", widthDp = 393, heightDp = 850)
@Composable
fun WeighInLivePreview() = WeighInOver(com.xern.xrnfit.scale.ScaleNow.Measuring(78.4))

@Preview(name = "Weigh in: result", widthDp = 393, heightDp = 850)
@Composable
fun WeighInResultPreview() = WeighInOver(com.xern.xrnfit.scale.ScaleNow.Held(sampleWeighed))

@Preview(name = "Weigh in: result light", widthDp = 393, heightDp = 850)
@Composable
fun WeighInResultLightPreview() = WeighInOver(com.xern.xrnfit.scale.ScaleNow.Held(sampleWeighed), dark = false)

@Preview(name = "Weigh in: failed", widthDp = 393, heightDp = 850)
@Composable
fun WeighInFailedPreview() = WeighInOver(com.xern.xrnfit.scale.ScaleNow.Failed("The scale didn't answer. Step on it to wake it."))

@Preview(name = "Steps day", widthDp = 393, heightDp = 1300)
@Composable
fun StepsPreview() = Frame {
    StepsDayContent(StepsDayView(today, today, sampleMinutes, 8240.0, 6000, 5520.0, 352.0, 5560.0, at(19, 50)))
}

@Preview(name = "Steps week", widthDp = 393, heightDp = 1100)
@Composable
fun StepsWeekPreview() = Frame {
    val (from, to) = periodOf("week", today, 0)
    val (bf, bt) = periodOf("week", today, 1)
    TotalsContent(Amount.STEPS, "week", PERIOD_TABS, from, to, today, sampleDays, 6000, before = sampleDays, beforeFrom = bf, beforeTo = bt, onJump = {})
}

/** A week jumped to with the title's picker: that week, the picked day's figures and tier. */
@Preview(name = "Steps week jumped to a day", widthDp = 393, heightDp = 1100)
@Composable
fun StepsWeekJumpedPreview() = Frame {
    val (from, to) = periodOf("week", today, 2)
    val (bf, bt) = periodOf("week", today, 3)
    TotalsContent(Amount.STEPS, "week", PERIOD_TABS, from, to, today, sampleDays, 6000, picked = 2, canForward = true, before = sampleDays, beforeFrom = bf, beforeTo = bt, onJump = {})
}

@Preview(name = "Steps year", widthDp = 393, heightDp = 2600)
@Composable
fun StepsYearPreview() = Frame(dark = false) {
    val (from, to) = periodOf("year", today, 0)
    val (bf, bt) = periodOf("year", today, 1)
    TotalsContent(Amount.STEPS, "year", PERIOD_TABS, from, to, today, sampleYear, 6000, before = sampleAll, beforeFrom = bf, beforeTo = bt, onJump = {}, onOpen = { _, _ -> }, streaks = sampleRuns, onRecap = {})
}

@Preview(name = "Steps day master", widthDp = 393, heightDp = 700)
@Composable
fun StepsMasterDayPreview() = Frame {
    StepsDayContent(StepsDayView(today, today, sampleMinutes.map { it.copy(steps = it.steps * 19_480 / 8_231) }, 19_480.0, 6000, 13_400.0, 830.0, 9_100.0, at(19, 50)), onJump = {})
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Preview(name = "Jump to a date", widthDp = 393, heightDp = 850)
@Composable
fun JumpPickerPreview() = SheetOver(page = { StepsPreviewPage() }) { DateBody(rememberJumpState(today.minusDays(40), today), "Go", {}) {} }

@Composable
private fun StepsPreviewPage() = HealthContent(sampleHealth, weighIn = {})

@Preview(name = "Steps this week, midweek", widthDp = 393, heightDp = 900)
@Composable
fun StepsMidweekPreview() = Frame {
    val wed = today.minusDays(4)
    val (from, to) = periodOf("week", wed, 0)
    TotalsContent(Amount.STEPS, "week", PERIOD_TABS, from, to, wed, sampleDays.filter { !LocalDate.parse(it.date).isAfter(wed) }, 6000, picked = 1)
}

@Preview(name = "Steps week light", widthDp = 393, heightDp = 900)
@Composable
fun StepsWeekLightPreview() = Frame(dark = false) {
    val (from, to) = periodOf("week", today, 0)
    TotalsContent(Amount.STEPS, "week", PERIOD_TABS, from, to, today, sampleDays, 6000)
}

@Preview(name = "Steps month", widthDp = 393, heightDp = 1200)
@Composable
fun StepsMonthPreview() = Frame {
    val (from, to) = periodOf("month", today, 0)
    val (bf, bt) = periodOf("month", today, 1)
    TotalsContent(Amount.STEPS, "month", PERIOD_TABS, from, to, today, sampleDays, 6000, picked = 11, before = sampleDays, beforeFrom = bf, beforeTo = bt, onJump = {})
}

@Preview(name = "Steps all", widthDp = 393, heightDp = 1300)
@Composable
fun StepsAllPreview() = Frame {
    TotalsContent(Amount.STEPS, "all", PERIOD_TABS, LocalDate.of(2019, 12, 14), today, today, sampleAll, 6000, onOpen = { _, _ -> })
}

@Preview(name = "Distance week", widthDp = 393, heightDp = 900)
@Composable
fun DistanceWeekPreview() = Frame {
    val (from, to) = periodOf("week", today, 0)
    TotalsContent(Amount.DISTANCE, "week", PERIOD_TABS, from, to, today, sampleDays, null)
}

@Preview(name = "Energy year", widthDp = 393, heightDp = 1100)
@Composable
fun EnergyYearPreview() = Frame {
    val (from, to) = periodOf("year", today, 0)
    TotalsContent(Amount.ENERGY, "year", PERIOD_TABS, from, to, today, sampleYear, 400, picked = 8)
}

@Preview(name = "SpO2 day", widthDp = 393, heightDp = 1500)
@Composable
fun Spo2DayPreview() = Frame {
    ReadingDayContent(ReadingDayView(Reading.SPO2, today, today, sampleSpo2, listOf(sampleNight(today), sampleNap)), initialPick = 9)
}

@Preview(name = "Stress day", widthDp = 393, heightDp = 1500)
@Composable
fun StressDayPreview() = Frame {
    ReadingDayContent(ReadingDayView(Reading.STRESS, today, today, sampleStress, listOf(sampleNight(today), sampleNap)))
}

@Preview(name = "Stress month", widthDp = 393, heightDp = 1200)
@Composable
fun StressMonthPreview() = Frame {
    val (from, to) = windowOf("month", today, 0)
    ReadingPeriodContent(Reading.STRESS, "month", from, to, today, sampleDays, initialPick = 9)
}

@Preview(name = "SpO2 year", widthDp = 393, heightDp = 1200)
@Composable
fun Spo2YearPreview() = Frame {
    val (from, to) = twelveMonthsOf(today, 0)
    ReadingPeriodContent(Reading.SPO2, "year", from, to, today, sampleYear)
}

@Preview(name = "Heart year", widthDp = 393, heightDp = 1300)
@Composable
fun HeartYearPreview() = Frame {
    val (from, to) = twelveMonthsOf(today, 0)
    HeartPeriodContent("year", from, to, today, sampleYear, initialPick = 9)
}

@Preview(name = "Heart month", widthDp = 393, heightDp = 1300)
@Composable
fun HeartMonthPreview() = Frame {
    val (from, to) = windowOf("month", today, 0)
    HeartPeriodContent("month", from, to, today, sampleDays)
}

@Preview(name = "Sleep month", widthDp = 393, heightDp = 1000)
@Composable
fun SleepMonthPreview() = Frame {
    val (from, to) = periodOf("month", today, 0)
    SleepContent("month", {}, NightView(emptyList(), emptyList(), 480, emptyList(), emptyList(), false), from = from, to = to, today = today, days = sampleDays)
}

@Preview(name = "Sleep week", widthDp = 393, heightDp = 1000)
@Composable
fun SleepWeekPreview() = Frame {
    val (from, to) = periodOf("week", today, 1)
    SleepContent("week", {}, NightView(emptyList(), emptyList(), 480, emptyList(), emptyList(), false), from = from, to = to, today = today, days = sampleDays, canForward = true, initialPick = 2)
}

@Preview(name = "Heart day", widthDp = 393, heightDp = 1900)
@Composable
fun HeartPreview() = Frame {
    HeartDayContent(HeartView(today, today, sampleHeart, sampleDays.last(), listOf(sampleNight(today), sampleNap), sampleDays.takeLast(30), 30), initialPick = 34)
}

@Preview(name = "Sleep night", widthDp = 393, heightDp = 1700)
@Composable
fun SleepPreview() = Frame {
    val earlier = (14 downTo 1).map { sampleNight(today.minusDays(it.toLong())) }
    SleepContent("night", {}, NightView(listOf(sampleNight(today), sampleNap), earlier, 480, sampleHeart, sampleSpo2, false))
}

@Preview(name = "Sleep night light", widthDp = 393, heightDp = 1000)
@Composable
fun SleepLightPreview() = Frame(dark = false) {
    val earlier = (14 downTo 1).map { sampleNight(today.minusDays(it.toLong())) }
    SleepContent("night", {}, NightView(listOf(sampleNight(today), sampleNap), earlier, 480, sampleHeart, sampleSpo2, false))
}

/** Thirty nights whose bedtimes wander about 40 minutes either side of 23:20, and wake times less. */
private val sampleRecent = (29 downTo 0).map { back ->
    val day = today.minusDays(back.toLong())
    val bed = day.minusDays(1).atTime(23, 20).plusMinutes((sin(back * 1.7) * 45).toLong())
    val wake = day.atTime(6, 40).plusMinutes((sin(back * 2.3) * 20).toLong())
    SleepSession(day.toString(), bed.atZone(zone).toOffsetDateTime().toString(), wake.atZone(zone).toOffsetDateTime().toString(), 412.0, "gadgetbridge")
}

@Preview(name = "Sleep night regularity", widthDp = 393, heightDp = 1800)
@Composable
fun SleepRegularityPreview() = Frame {
    val earlier = (14 downTo 1).map { sampleNight(today.minusDays(it.toLong())) }
    SleepContent("night", {}, NightView(listOf(sampleNight(today), sampleNap), earlier, 480, sampleHeart, sampleSpo2, false, recent = sampleRecent))
}

@Preview(name = "Sleep night, five nights", widthDp = 393, heightDp = 1800)
@Composable
fun SleepRegularityFewPreview() = Frame(dark = false) {
    val earlier = (14 downTo 1).map { sampleNight(today.minusDays(it.toLong())) }
    SleepContent("night", {}, NightView(listOf(sampleNight(today)), earlier, 480, sampleHeart, sampleSpo2, false, recent = sampleRecent.takeLast(5)))
}

/** The same day with its nap tapped: the nap's own time and readings. */
@Preview(name = "Sleep nap", widthDp = 393, heightDp = 1000)
@Composable
fun SleepNapPreview() = Frame {
    val earlier = (14 downTo 1).map { sampleNight(today.minusDays(it.toLong())) }
    SleepContent("night", {}, NightView(listOf(sampleNight(today), sampleNap), earlier, 480, sampleHeart, sampleSpo2, false), initialSleep = 1)
}

/** Removing the nap tapped, from the page's menu. */
@Preview(name = "Sleep, a nap being removed", widthDp = 393, heightDp = 1000)
@Composable
fun SleepRemovePreview() = SheetOver(page = { SleepContent("night", {}, NightView(listOf(sampleNight(today), sampleNap), emptyList(), 480, sampleHeart, sampleSpo2, false), initialSleep = 1) }) {
    ConfirmBody(removalTitle(sampleNap, sampleNight(today)), "Remove", {}, {}, danger = true, sub = removalSub(sampleNap))
}

private fun weighRange(range: String): WeighRange {
    val (from, to) = windowOf(range, today, 0)
    return WeighRange(range, from, to, today)
}

private fun weighedIn(r: WeighRange) = sampleWeighings.filter { w -> com.xern.xrnfit.data.epochOf(w.at)!!.let { it >= r.from.atStartOfDay(zone).toInstant().toEpochMilli() } }

@Preview(name = "Weight", widthDp = 393, heightDp = 1700)
@Composable
fun WeightPreview() = Frame {
    val r = weighRange("quarter")
    WeightContent(sampleWeighings, weighedIn(r), r, person = samplePerson, goalKg = 76.0, weighIn = {})
}

@Preview(name = "Weight month, touched", widthDp = 393, heightDp = 1000)
@Composable
fun WeightTouchedPreview() = Frame {
    val r = weighRange("month")
    // The eleventh day with a weighing in the last 30: 9 Nov, the evening's 79.25 after the morning's.
    WeightContent(sampleWeighings, weighedIn(r), r, person = samplePerson, goalKg = 76.0, weighIn = {}, initialPick = 10)
}

@Preview(name = "Weight week", widthDp = 393, heightDp = 1000)
@Composable
fun WeightWeekPreview() = Frame {
    val r = weighRange("week")
    WeightContent(sampleWeighings, weighedIn(r), r, person = samplePerson, goalKg = 76.0, weighIn = {})
}

@Preview(name = "Body fat", widthDp = 393, heightDp = 2000)
@Composable
fun BodyFatPreview() = Frame {
    val r = weighRange("quarter")
    BodyFatContent(sampleWeighings, weighedIn(r), r, person = samplePerson, weighIn = {})
}

@Preview(name = "Body fat touched", widthDp = 393, heightDp = 1100)
@Composable
fun BodyFatTouchedPreview() = Frame {
    val r = weighRange("month")
    BodyFatContent(sampleWeighings, weighedIn(r), r, person = samplePerson, weighIn = {}, initialPick = 2)
}

private val sampleSent = mapOf("steps" to 488, "heart" to 20, "sleep" to 1, "weight" to 1, "distance" to 96, "active_energy" to 96, "spo2" to 14, "stress" to 18)

@Preview(name = "Devices", widthDp = 393, heightDp = 900)
@Composable
fun DevicesPreview() = Frame {
    DevicesContent(
        DevicesView(
            watchReady = true, watchName = "Redmi Watch 5 Active", watchStatus = "Connected", watchOk = true, battery = 87,
            lastSync = at(19, 15), scaleAddress = "00:00:5E:00:53:01", lastWeighing = "78.45 kg · 07:12",
            healthAvailable = true, healthOk = true, uploading = false, lastUpload = "2 min ago", problem = null,
            sentToday = sampleSent,
        ),
    )
}

@Preview(name = "Devices to set up", widthDp = 393, heightDp = 900)
@Composable
fun DevicesSetUpPreview() = Frame(dark = false) {
    DevicesContent(
        DevicesView(
            watchStatus = "Not set up", scaleAddress = null, lastWeighing = null, healthAvailable = true, healthOk = false,
            uploading = false, lastUpload = null, problem = "Can't reach the server", pairing = "Step on the scale, then pick QN-Scale",
            autostartOff = true, batteryRestricted = true, watchUnlinked = true,
        ),
    )
}

@Preview(name = "Hub", widthDp = 393, heightDp = 800)
@Composable
fun HubPreview() = Frame { HubContent(HubView("home.example", "sam", false, "2 min ago", null, sampleSent)) }

private val sampleEvents = listOf(
    com.xern.xrnfit.watch.WatchEvent(at(19, 15), com.xern.xrnfit.watch.WatchEvent.Kind.SYNCED, "Synced", "3 files"),
    com.xern.xrnfit.watch.WatchEvent(at(18, 2), com.xern.xrnfit.watch.WatchEvent.Kind.NOTIFICATION, "Messages", "2"),
    com.xern.xrnfit.watch.WatchEvent(at(12, 40), com.xern.xrnfit.watch.WatchEvent.Kind.CONNECTED, "Connected"),
    com.xern.xrnfit.watch.WatchEvent(at(12, 31), com.xern.xrnfit.watch.WatchEvent.Kind.AWAY, "Away", "9 min"),
    com.xern.xrnfit.watch.WatchEvent(at(7, 5) - 86_400_000L, com.xern.xrnfit.watch.WatchEvent.Kind.SETTING, "Heart rate", "10 min"),
)

private val sampleBattery = (0 until 7 * 24 step 2).map { h ->
    val t = at(19, 0) - (7 * 24 - h) * 3_600_000L
    com.xern.xrnfit.data.Charge(t, (100 - (h % 120) * 0.6).toInt().coerceIn(20, 100), false)
}

/** The watch's own menu, made up: nine entries in the menu, Settings among them, and seven in More, two of each taken out. */
private val sampleMenu = listOf(
    com.xern.xrnfit.watch.MenuItem("workout", "Workout"),
    com.xern.xrnfit.watch.MenuItem("heart", "Heart rate"),
    com.xern.xrnfit.watch.MenuItem("spo2", "Blood oxygen"),
    com.xern.xrnfit.watch.MenuItem("sleep", "Sleep"),
    com.xern.xrnfit.watch.MenuItem("stress", "Stress", shown = false),
    com.xern.xrnfit.watch.MenuItem("weather", "Weather"),
    com.xern.xrnfit.watch.MenuItem("alarm", "Alarm"),
    com.xern.xrnfit.watch.MenuItem("notice", "Notifications", shown = false),
    com.xern.xrnfit.watch.MenuItem("settings", "Settings", settings = true),
    com.xern.xrnfit.watch.MenuItem("stopwatch", "Stopwatch", more = true),
    com.xern.xrnfit.watch.MenuItem("timer", "Timer", more = true),
    com.xern.xrnfit.watch.MenuItem("torch", "Flashlight", more = true),
    com.xern.xrnfit.watch.MenuItem("music", "Music", shown = false, more = true),
    com.xern.xrnfit.watch.MenuItem("phone", "Find phone", more = true),
    com.xern.xrnfit.watch.MenuItem("breathe", "Breathing", more = true),
    com.xern.xrnfit.watch.MenuItem("events", "Events", shown = false, more = true),
)

private val sampleKinds = listOf(
    com.xern.xrnfit.watch.NoteKind("offers", "Offers", on = false),
    com.xern.xrnfit.watch.NoteKind("orders", "Orders"),
    com.xern.xrnfit.watch.NoteKind("support_v2"),
)

private val sampleApps = listOf(NoteApp("a", "Messages", 12, true), NoteApp("b", "Mail", 4, true, sampleKinds), NoteApp("c", "Chat", null, false))

/** The Watch page with everything the watch has said: its own steps, faces (one going on), alarms and its menu. */
@Preview(name = "Watch", widthDp = 393, heightDp = 1330)
@Composable
fun WatchPreview() = Frame {
    WatchContent(
        WatchView(
            ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true, battery = 87, lastSync = at(19, 15),
            log = sampleBattery, heartEvery = 10, advancedSleep = true, alertHigh = 0, alertLow = 0, weatherPlace = "Testville",
            alarms = sampleAlarms, apps = sampleApps, events = sampleEvents, firmware = "2.2.110", address = "00:00:5E:00:53:02",
            faces = sampleFaces, faceNow = sampleFaceNow, facePictures = samplePictures(sampleFaces), shipped = sampleShipped(),
            faceUpload = com.xern.xrnfit.watch.FaceUpload("xrnfit Ladder", 41, 63, OwnFace.LADDER.id),
            menu = sampleMenu, watchSteps = 8_231, quiet = sampleQuiet, now = at(19, 50),
        ),
    )
}

/** The ⋮ gives way to Stop while the watch buzzes. */
@Preview(name = "Watch, being found", widthDp = 393, heightDp = 960)
@Composable
fun WatchFindingPreview() = Frame {
    WatchContent(WatchView(ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true, battery = 64, log = sampleBattery, firmware = "2.2.110", finding = true, now = at(19, 50)))
}

/** Light, away: no faces, no steps of the watch's own today, a menu never listed, the alarms all off. */
@Preview(name = "Watch away, light", widthDp = 393, heightDp = 960)
@Composable
fun WatchAwayLightPreview() = Frame(dark = false) {
    WatchContent(
        WatchView(
            ready = true, name = "Redmi Watch 5 Active", state = "Away", ok = false, battery = 64, lastSync = at(15, 2),
            log = sampleBattery, heartEvery = 10, nextColourGoal = false,
            alarms = sampleAlarms.map { it.copy(on = false) }, notes = false, firmware = "2.2.110", now = at(19, 50),
        ),
    )
}

@Preview(name = "Watch menu", widthDp = 393, heightDp = 1300)
@Composable
fun WatchMenuPreview() = Frame {
    WatchMenuPage(WatchView(ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true, menu = sampleMenu, now = at(19, 50)))
}

@Preview(name = "Watch menu, light", widthDp = 393, heightDp = 1300)
@Composable
fun WatchMenuLightPreview() = Frame(dark = false) {
    WatchMenuPage(WatchView(ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true, menu = sampleMenu, now = at(19, 50)))
}

/** Heart rate held by its handle and dragged down past two rows: they have moved up to make room. */
@Preview(name = "Watch menu, a row dragged", widthDp = 393, heightDp = 900)
@Composable
fun WatchMenuDragPreview() = Frame {
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { 104.dp.toPx() }
    WatchMenuPage(
        WatchView(ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true, menu = sampleMenu, now = at(19, 50)),
        held = MenuHeld("heart", px),
    )
}

/** A tap on an entry of More: up, down, and out of More. */
@Preview(name = "Watch menu, an entry tapped", widthDp = 393, heightDp = 850)
@Composable
fun WatchMenuSheetPreview() = SheetOver(page = { WatchMenuPage(WatchView(ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true, menu = sampleMenu)) }) {
    MenuEntryBody(sampleMenu.first { it.code == "torch" }, sampleMenu, {}) {}
}

@Preview(name = "Watch alarms", widthDp = 393, heightDp = 600)
@Composable
fun WatchAlarmsPreview() = Frame {
    AlarmsPage(WatchView(ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true, alarms = sampleAlarms, now = at(19, 50)))
}

@Preview(name = "Watch device", widthDp = 393, heightDp = 850)
@Composable
fun WatchDevicePreview() = Frame {
    DevicePage(
        WatchView(
            ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true, log = sampleBattery, events = sampleEvents,
            firmware = "2.2.110", address = "00:00:5E:00:53:02", now = at(19, 50),
        ),
    )
}

@Preview(name = "Watch notifications", widthDp = 393, heightDp = 900)
@Composable
fun WatchNotificationsPreview() = Frame {
    NotificationsPage(
        WatchView(ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true, pickedOnly = true, now = at(19, 50), apps = sampleApps),
    )
}

/** A tap on an app: the kinds of its notifications, one without a name of its own. */
@Preview(name = "Watch notification kinds", widthDp = 393, heightDp = 500)
@Composable
fun WatchNoteKindsPreview() = Frame {
    NoteKindsPage(NoteApp("a", "Shop", 3, true, sampleKinds))
}

private val sampleQuiet = QuietDuring(known = setOf("Garden", "Homework", "Team meetings", "Work"))

/** The calendars that hold "Get up" back, before any was picked. */
@Preview(name = "Watch quiet during", widthDp = 393, heightDp = 500)
@Composable
fun WatchQuietDuringPreview() = Frame {
    QuietDuringPage(WatchView(ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true, quiet = sampleQuiet))
}

@Preview(name = "Watch log", widthDp = 393, heightDp = 900)
@Composable
fun WatchLogPreview() = Frame {
    LogPage(WatchView(ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true, events = sampleEvents, now = at(19, 50)))
}

@Preview(name = "Watch heart alerts", widthDp = 393, heightDp = 600)
@Composable
fun WatchHeartAlertsPreview() = Frame(dark = false) {
    MonitoringPage(
        WatchView(
            ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true, battery = 87, lastSync = at(19, 15),
            heartEvery = 10, advancedSleep = true, alertHigh = 120, alertLow = 45, weatherPlace = "Testville", now = at(19, 50),
        ),
    )
}

private val sampleAlarms = listOf(
    com.xern.xrnfit.watch.proto.WatchAlarm(1, 6, 30, 0b0011111, on = true),
    com.xern.xrnfit.watch.proto.WatchAlarm(2, 8, 0, 0b1100000, on = false),
    com.xern.xrnfit.watch.proto.WatchAlarm(3, 13, 45, 0, on = true),
)

/** The watch's three built-in faces (no pictures: the watch sends none), and xrnfit's Edge and Cards, Cards showing. */
private val sampleFaces = listOf(
    com.xern.xrnfit.watch.proto.WatchFace("1000001", "Swirl", active = false, canDelete = false),
    com.xern.xrnfit.watch.proto.WatchFace(OwnFace.EDGE.id, "xrnfit Edge", active = false, canDelete = true),
    com.xern.xrnfit.watch.proto.WatchFace("1000002", "Dynamic data", active = false, canDelete = false),
    com.xern.xrnfit.watch.proto.WatchFace(OwnFace.CARDS.id, "xrnfit Cards", active = true, canDelete = true),
    com.xern.xrnfit.watch.proto.WatchFace("1000003", "Step space", active = false, canDelete = false),
)

private val sampleFaceNow = FaceNow(java.time.LocalDateTime.of(2026, 3, 9, 19, 50), 16_400.0, 10_000, battery = 87)

/** A made-up picture of a face that isn't xrnfit's: a glow in [glow] behind a large time. */
private fun sampleFacePicture(glow: Color, time: String): androidx.compose.ui.graphics.ImageBitmap {
    val bmp = androidx.compose.ui.graphics.ImageBitmap(320, 385)
    val canvas = androidx.compose.ui.graphics.Canvas(bmp)
    androidx.compose.ui.graphics.drawscope.CanvasDrawScope().draw(
        androidx.compose.ui.unit.Density(1f), androidx.compose.ui.unit.LayoutDirection.Ltr, canvas, androidx.compose.ui.geometry.Size(320f, 385f),
    ) {
        drawRect(Color.Black)
        drawCircle(
            androidx.compose.ui.graphics.Brush.radialGradient(listOf(glow, Color.Transparent), center = androidx.compose.ui.geometry.Offset(200f, 170f), radius = 190f),
            radius = 190f, center = androidx.compose.ui.geometry.Offset(200f, 170f),
        )
        drawIntoCanvas {
            it.nativeCanvas.drawText(time, 160f, 230f, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.WHITE; textSize = 120f; textAlign = android.graphics.Paint.Align.CENTER
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            })
        }
    }
    return bmp
}

/** The pictures the Watch page has for [faces]: xrnfit's from their files, as WatchPage finds them. */
@Composable
private fun samplePictures(faces: List<com.xern.xrnfit.watch.proto.WatchFace>): Map<String, androidx.compose.ui.graphics.ImageBitmap> {
    val bundled = sampleShipped().mapNotNull { f -> f.picture?.let { f.id to it } }.toMap()
    return facePicturesFor(faces.map { it.id }, bundled, emptyMap())
}

@Preview(name = "Watch monitoring", widthDp = 393, heightDp = 700)
@Composable
fun WatchMonitoringPreview() = Frame {
    MonitoringPage(
        WatchView(
            ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true, battery = 87, lastSync = at(19, 15),
            heartEvery = 10, advancedSleep = true, alertHigh = 0, alertLow = 0,
            spo2 = com.xern.xrnfit.watch.proto.Spo2Config(allDayCapable = 1, mode = com.xern.xrnfit.watch.proto.Spo2Config.ALL_DAY, interval = 10),
            stressAllDay = true, now = at(19, 50),
        ),
    )
}

/** The thirteen faces that come with the app, as their files picture them; made-up pictures when the preview can't read the assets. */
@Composable
private fun sampleShipped(): List<ShippedFace> {
    val context = androidx.compose.ui.platform.LocalContext.current
    return androidx.compose.runtime.remember {
        // The renderer can't list the assets, but may open them by name.
        val names = listOf("edge", "cards", "ladder", "stack", "horizon", "dial", "gauge", "spoken", "ink", "prism", "stars", "lantern", "marquee")
        runCatching { loadShippedFaces(context, names.map { "xrnfit-$it.face" }) }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: listOf("Edge", "Cards", "Ladder", "Stack", "Horizon", "Dial", "Gauge", "Spoken", "Ink", "Prism", "Stars", "Lantern", "Marquee")
                .mapIndexed { i, name ->
                    val glow = listOf(Color(0xFF5B9BFF), Color(0xFFE04E9A), Color(0xFFD9A441), Color(0xFF3FBF8F))[i % 4]
                    ShippedFace("1672191%02d".format(i + 1), name, "xrnfit-${name.lowercase()}.face", 100 + 25 * i, sampleFacePicture(glow, "%02d".format(i + 8)))
                }
    }
}

/** The watch's three built-in faces, Ladder showing and an older Edge, as the gallery sees them. */
private val galleryFaces = listOf(
    com.xern.xrnfit.watch.proto.WatchFace("1000001", "Swirl", active = false, canDelete = false),
    com.xern.xrnfit.watch.proto.WatchFace("1000002", "Dynamic data", active = false, canDelete = false),
    com.xern.xrnfit.watch.proto.WatchFace("1000003", "Step space", active = false, canDelete = false),
    com.xern.xrnfit.watch.proto.WatchFace(OwnFace.LADDER.id, "xrnfit Ladder", active = true, canDelete = true),
    com.xern.xrnfit.watch.proto.WatchFace(OwnFace.EDGE.id, "xrnfit Edge", active = false, canDelete = true),
)

@Preview(name = "Face gallery", widthDp = 393, heightDp = 1180)
@Composable
fun FaceGalleryPreview() = Frame {
    FaceGalleryPage(
        WatchView(
            ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true, now = at(19, 50),
            faces = galleryFaces, shipped = sampleShipped(),
            faceUpload = com.xern.xrnfit.watch.FaceUpload("xrnfit Horizon", 41, 63, "167219105"),
        ),
    )
}

@Preview(name = "Face gallery, light, away", widthDp = 393, heightDp = 600)
@Composable
fun FaceGalleryAwayPreview() = Frame(dark = false) {
    FaceGalleryPage(WatchView(ready = true, name = "Redmi Watch 5 Active", state = "Out of reach", ok = false, now = at(19, 50), shipped = sampleShipped()))
}

/** A full watch: the faces that may come off, one picked; Ladder shows, so it isn't offered. */
@Preview(name = "Watch full", widthDp = 393, heightDp = 850)
@Composable
fun WatchFullPreview() {
    val faces = galleryFaces + com.xern.xrnfit.watch.proto.WatchFace(OwnFace.STACK.id, "xrnfit Stack", active = false, canDelete = true)
    SheetOver(page = { FaceGalleryPreviewPage() }) {
        FullBody(com.xern.xrnfit.watch.removableFaces(faces), OwnFace.STACK.id, sampleFaceNow, samplePictures(faces), {}, {}) {}
    }
}

@Composable
private fun FaceGalleryPreviewPage() = FaceGalleryPage(
    WatchView(ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true, now = at(19, 50), faces = galleryFaces, shipped = sampleShipped()),
)

/** A tap on a face of the gallery that isn't on the watch: Put on, beside Cancel. */
@Preview(name = "Face gallery, a face picked", widthDp = 393, heightDp = 850)
@Composable
fun FaceGallerySheetPreview() {
    val face = sampleShipped().first { it.name == "Stars" }
    SheetOver(page = { FaceGalleryPreviewPage() }) { GalleryBody(face, FaceMark.NONE, listOf(GalleryAct.PUT_ON), {}) {} }
}

@Preview(name = "Watch monitoring, plain switch", widthDp = 393, heightDp = 700)
@Composable
fun WatchMonitoringLightPreview() = Frame(dark = false) {
    MonitoringPage(
        WatchView(
            ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true, battery = 87, lastSync = at(19, 15),
            heartEvery = 10, advancedSleep = true, alertHigh = 0, alertLow = 0,
            spo2 = com.xern.xrnfit.watch.proto.Spo2Config(allDayCapable = 1, mode = com.xern.xrnfit.watch.proto.Spo2Config.OFF, interval = 0),
            stressAllDay = false, alarms = sampleAlarms.take(1), now = at(19, 50),
        ),
    )
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Preview(name = "Alarm editor", widthDp = 393, heightDp = 850)
@Composable
fun AlarmEditorPreview() = SheetOver(page = { WatchPagePreviewPage() }) {
    val time = androidx.compose.material3.rememberTimePickerState(6, 30, true)
    AlarmBody(time, 0b0011111, {}, onDelete = {}, onClose = {}) {}
}

@Preview(name = "Watch to set up", widthDp = 393, heightDp = 800)
@Composable
fun WatchSetUpPreview() = Frame {
    WatchContent(WatchView(ready = false, name = "Watch", state = "Not set up", ok = false, now = at(19, 50))) {
        RowsCard { SettingRow("No watch paired") { SmallAction("Bluetooth") {} } }
    }
}

private val sampleMe = MeView(
    "sam", "home.example", 6000, 480, 181, 1992, LocalDate.of(1992, 8, 21), com.xern.xrnfit.data.Sex.MALE,
    weightGoal = 76.0, latestKg = 78.45, held = com.xern.xrnfit.data.Held(steps = 2400, sleep = 700, weight = 520, first = "2019-12-14", last = "2026-11-15"),
    today = today, update = com.xern.xrnfit.data.UpdateState.UpToDate, energyGoal = 240,
)

@Preview(name = "Me", widthDp = 393, heightDp = 1100)
@Composable
fun MePreview() = Frame { MeContent(sampleMe) }

@Preview(name = "Me light", widthDp = 393, heightDp = 1100)
@Composable
fun MeLightPreview() = Frame(dark = false) { MeContent(sampleMe) }

@Preview(name = "Me update ready", widthDp = 393, heightDp = 1200)
@Composable
fun MeUpdatePreview() = Frame { MeContent(sampleMe.copy(update = com.xern.xrnfit.data.UpdateState.Ready("1.3.0"))) }

@Preview(name = "Sign in", widthDp = 393, heightDp = 700)
@Composable
fun SignInPreview() = Frame { SignInScreen("https://home.example", "sam") { _, _, _, _ -> null } }

/** The month in its sheet from the Health page's day chooser. */
@Preview(name = "Month drop", widthDp = 393, heightDp = 850)
@Composable
fun MonthDropPreview() = SheetOver(page = { StepsPreviewPage() }) {
    val month = java.time.YearMonth.from(today)
    val steps = sampleDays.mapNotNull { d -> runCatching { LocalDate.parse(d.date) }.getOrNull()?.let { it to d.steps } }.toMap() +
        (1..today.dayOfMonth).associate { n -> month.atDay(n) to listOf(4_200.0, 6_400.0, 9_300.0, 12_600.0, 15_400.0, 19_800.0, 7_100.0, 0.0)[n % 8] }
    MonthBody(month, today, today.minusDays(2), steps, 6000, {}, {}) {}
}

/** Every tier's big ring and small ring side by side: under the goal, then 1×, 1.5×, 2×, 2.5× and 3×. */
@Preview(name = "Tier rings", widthDp = 393, heightDp = 760)
@Composable
fun TierRingsPreview() = Frame {
    val shares = listOf(0.62, 1.2, 1.7, 2.2, 2.7, 3.3)
    androidx.compose.foundation.layout.Column(Modifier.padding(12.dp)) {
        shares.chunked(2).forEach { row ->
            androidx.compose.foundation.layout.Row {
                row.forEach { s ->
                    HeroRing(s * 10_000, 10_000, Modifier.size(184.dp), stroke = 13.dp) {
                        Text(com.xern.xrnfit.data.count(s * 10_000), style = Type.value, color = tierInk(com.xern.xrnfit.data.stepTier(s * 10_000, 10_000)))
                    }
                }
            }
        }
        androidx.compose.foundation.layout.Row(Modifier.padding(top = 12.dp)) {
            (shares + listOf(0.0, 1.0)).forEach { s ->
                DayRing(s * 10_000, 10_000, Modifier.padding(4.dp).size(36.dp), future = s == 0.0)
            }
        }
    }
}

/**
 * The four home-screen widgets as the phone draws them, at the home screen's own cell sizes (203 dp
 * a 2×2), on a dark and a light home screen. The widget list's pictures are cut from this.
 */
@Preview(name = "Widgets", widthDp = 478, heightDp = 1402)
@Composable
fun WidgetPreview() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val faces = com.xern.xrnfit.widget.Faces(
        runCatching { androidx.core.content.res.ResourcesCompat.getFont(context, com.xern.xrnfit.R.font.misans_semibold) }.getOrNull() ?: android.graphics.Typeface.DEFAULT_BOLD,
        runCatching { androidx.core.content.res.ResourcesCompat.getFont(context, com.xern.xrnfit.R.font.misans_regular) }.getOrNull() ?: android.graphics.Typeface.DEFAULT,
    )
    val monday = weekOf(today).first
    val shares = listOf(1.24, 0.86, 2.21, 1.72, 3.3, 0.7, 1.816)
    val week = (0 until 7).map { i -> monday.plusDays(i.toLong()).takeIf { it <= today }?.let { shares[i] * 10_000 } }
    val t = com.xern.xrnfit.widget.Today(week[(today.toEpochDay() - monday.toEpochDay()).toInt()], 10_000, monday, week, today)
    androidx.compose.foundation.layout.Column {
        for (dark in listOf(true, false)) {
            val p = paletteOf(dark)
            @Composable fun Widget(look: com.xern.xrnfit.widget.Look) = androidx.compose.foundation.Canvas(Modifier.size(if (look.wide) 406.dp else 203.dp, 203.dp)) {
                widgetCard(p)
                look.draw(this, p, faces, t)
            }
            androidx.compose.foundation.layout.Column(
                Modifier.background(if (dark) androidx.compose.ui.graphics.Color(0xFF1E2A3E) else androidx.compose.ui.graphics.Color(0xFFD9E4F2)).padding(26.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(20.dp),
            ) {
                androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(20.dp)) {
                    Widget(com.xern.xrnfit.widget.Look.RING)
                    Widget(com.xern.xrnfit.widget.Look.COUNT)
                }
                Widget(com.xern.xrnfit.widget.Look.RING_WEEK)
                Widget(com.xern.xrnfit.widget.Look.COUNT_WEEK)
            }
        }
    }
}

private val sampleRuns = listOf(
    com.xern.xrnfit.data.TierRun(com.xern.xrnfit.data.StepTier.BRONZE, 8, 41),
    com.xern.xrnfit.data.TierRun(com.xern.xrnfit.data.StepTier.SILVER, 6, 8),
    com.xern.xrnfit.data.TierRun(com.xern.xrnfit.data.StepTier.GOLD, 2, 3),
    com.xern.xrnfit.data.TierRun(com.xern.xrnfit.data.StepTier.DIAMOND, 0, 2),
    com.xern.xrnfit.data.TierRun(com.xern.xrnfit.data.StepTier.MASTER, 0, 1),
)

/** Each colour's streak, dark and light. */
@Preview(name = "Streaks", widthDp = 393, heightDp = 360)
@Composable
fun StreaksPreview() = androidx.compose.foundation.layout.Column {
    for (dark in listOf(true, false)) {
        FitTheme(dark) { Box(Modifier.background(colors.bg).padding(16.dp)) { StreakCard(sampleRuns) } }
    }
}

/** A year's colour calendar, dark and light, and every year's on All. */
@Preview(name = "Year dots", widthDp = 393, heightDp = 760)
@Composable
fun YearDotsPreview() = androidx.compose.foundation.layout.Column {
    val year = sampleYear.mapNotNull { d -> runCatching { LocalDate.parse(d.date) }.getOrNull()?.let { it to d.steps } }.toMap()
    val all = sampleAll.mapNotNull { d -> runCatching { LocalDate.parse(d.date) }.getOrNull()?.let { it to d.steps } }.toMap()
    for (dark in listOf(true, false)) {
        FitTheme(dark) { Box(Modifier.background(colors.bg).padding(16.dp)) { YearDotsCard(today.year, year, 6000, today) {} } }
    }
    FitTheme(true) { Box(Modifier.background(colors.bg).padding(16.dp)) { YearStripsCard((2019..today.year).toList(), all, 2000, today) {} } }
}

/** A year's recap. */
@Preview(name = "Recap", widthDp = 393, heightDp = 1100)
@Composable
fun RecapPreview() = Frame { RecapContent(today.year, sampleYear, sampleAll, 6000, today) }


// ---- pop-ups ----------------------------------------------------------------------------------------

private val sampleWatchView = WatchView(
    ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true, battery = 87, lastSync = at(19, 15),
    log = sampleBattery, heartEvery = 10, advancedSleep = true, alertHigh = 120, alertLow = 0, weatherPlace = "Testville", now = at(19, 50),
)

@Composable
private fun WatchPagePreviewPage() = WatchContent(sampleWatchView)

/** A question with a red answer, over the Watch page. */
@Preview(name = "Sheet: confirm", widthDp = 393, heightDp = 850)
@Composable
fun SheetConfirmPreview() = SheetOver(page = { WatchPagePreviewPage() }) {
    ConfirmBody("Forget watch?", "Forget", {}, {}, danger = true)
}

@Preview(name = "Sheet: confirm, light", widthDp = 393, heightDp = 850)
@Composable
fun SheetConfirmLightPreview() = SheetOver(dark = false, page = { WatchPagePreviewPage() }) {
    ConfirmBody("Delete 06:30?", "Delete", {}, {}, danger = true, sub = "Weekdays")
}

/** A setting picked from its choices, the watch's checked. */
@Preview(name = "Sheet: picker", widthDp = 393, heightDp = 850)
@Composable
fun SheetPickerPreview() = SheetOver(page = { WatchPagePreviewPage() }) {
    PickBody("High alert", alertChoices(HIGH_ALERTS, 120), 120, ::alertLabel, {}, {})
}

/** "Get up": the minutes without a walk before the watch buzzes. */
@Preview(name = "Sheet: get up", widthDp = 393, heightDp = 850)
@Composable
fun SheetGetUpPreview() = SheetOver(page = { WatchPagePreviewPage() }) {
    PickBody("Get up", GetUp.CHOICES, GetUp.DEFAULT_MIN, ::getUpLabel, {}, {})
}

@Preview(name = "Sheet: picker, light", widthDp = 393, heightDp = 850)
@Composable
fun SheetPickerLightPreview() = SheetOver(dark = false, page = { MeContent(sampleMe) }) {
    PickBody("Sex", listOf(com.xern.xrnfit.data.Sex.MALE, com.xern.xrnfit.data.Sex.FEMALE), com.xern.xrnfit.data.Sex.MALE, { if (it == com.xern.xrnfit.data.Sex.MALE) "Male" else "Female" }, {}, {})
}

/** What a tap on one of the watch's built-in faces offers, over the Watch page. */
@Preview(name = "Sheet: face menu", widthDp = 393, heightDp = 850)
@Composable
fun SheetFaceMenuPreview() = SheetOver(page = { WatchMonitoringPreviewPage() }) {
    val face = sampleFaces.first { it.id == "1000002" }
    FaceMenuBody(face, null, sampleFaceNow, faceActs(face, emptySet()), {}) {}
}

/** A sheet of rows: a tap on an entry of the watch's menu, the top one, so it can't go up. */
@Preview(name = "Sheet: menu, light", widthDp = 393, heightDp = 850)
@Composable
fun SheetMenuLightPreview() = SheetOver(dark = false, page = { WatchMenuPage(WatchView(ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true, menu = sampleMenu)) }) {
    MenuEntryBody(sampleMenu.first(), sampleMenu, {}) {}
}

/** A figure picked with the slider, with Clear at the heading's end. */
@Preview(name = "Sheet: number", widthDp = 393, heightDp = 850)
@Composable
fun SheetNumberPreview() = SheetOver(page = { MeContent(sampleMe) }) {
    NumberBody("Weight", 760, {}, 300..1500, 5, colors.weight, { String.format(java.util.Locale.ENGLISH, "%.1f kg", it / 10.0) }, {}, clear = {}) {}
}

private val samplePlaces = listOf(
    com.xern.xrnfit.data.WeatherPlace("Testville", -33.87, 151.21, "New South Wales", "Australia"),
    com.xern.xrnfit.data.WeatherPlace("Testville Heights", -33.9, 151.1, "New South Wales", "Australia"),
    com.xern.xrnfit.data.WeatherPlace("Testville", 40.71, -74.0, "Ohio", "United States"),
    com.xern.xrnfit.data.WeatherPlace("Testvale", 51.5, -0.12, "England", "United Kingdom"),
    com.xern.xrnfit.data.WeatherPlace("Testville Bay", -41.3, 174.8, "Wellington", "New Zealand"),
)

/** The weather's place search with the keyboard up: the places found right under the field, above it. */
@Preview(name = "Place search", widthDp = 393, heightDp = 850)
@Composable
fun PlaceSearchPreview() = SheetOver(keyboard = 300.dp, page = { WatchPagePreviewPage() }) {
    PlaceBody("Testville", "Testv", {}, PlaceFind("Testv", samplePlaces), {}, {})
}

/** Before anything is typed: the place there now, checked, and Off. */
@Preview(name = "Place search, nothing typed", widthDp = 393, heightDp = 850)
@Composable
fun PlaceSearchIdlePreview() = SheetOver(keyboard = 300.dp, page = { WatchPagePreviewPage() }) {
    PlaceBody("Testville", "", {}, PlaceFind(), {}, {})
}

/** Still looking, then the server out of reach. */
@Preview(name = "Place search, looking", widthDp = 393, heightDp = 850)
@Composable
fun PlaceSearchLookingPreview() = SheetOver(dark = false, keyboard = 300.dp, page = { WatchPagePreviewPage() }) {
    PlaceBody(null, "Testv", {}, PlaceFind("Test", samplePlaces.take(2), looking = true), {}, {})
}

@Preview(name = "Place search, unreached", widthDp = 393, heightDp = 850)
@Composable
fun PlaceSearchUnreachedPreview() = SheetOver(keyboard = 300.dp, page = { WatchPagePreviewPage() }) {
    PlaceBody(null, "Testville", {}, PlaceFind("Testville", unreached = true), {}, {})
}

@Composable
private fun WatchMonitoringPreviewPage() = WatchContent(
    WatchView(
        ready = true, name = "Redmi Watch 5 Active", state = "Connected", ok = true, battery = 87, lastSync = at(19, 15),
        heartEvery = 10, now = at(19, 50), faces = sampleFaces, faceNow = sampleFaceNow, facePictures = samplePictures(sampleFaces), shipped = sampleShipped(),
    ),
)

/** The Faces card alone, light: xrnfit's faces by their files' pictures, the built-in ones quiet, Add at the end. */
@Preview(name = "Faces card, light", widthDp = 393, heightDp = 260)
@Composable
fun FacesCardLightPreview() = Frame(dark = false) {
    androidx.compose.foundation.layout.Column(Modifier.padding(16.dp)) {
        FacesTitle(13) {}
        FacesCard(sampleFaces, null, sampleFaceNow, samplePictures(sampleFaces), sampleShipped(), WatchActions())
    }
}

/** A made-up photo of a watch on a desk: grey around a dark screen with a ring and a figure. */
private fun samplePhoto(): androidx.compose.ui.graphics.ImageBitmap {
    val img = androidx.compose.ui.graphics.ImageBitmap(1200, 900)
    val c = androidx.compose.ui.graphics.Canvas(img)
    val p = androidx.compose.ui.graphics.Paint()
    p.color = Color(0xFF6B6F76); c.drawRect(0f, 0f, 1200f, 900f, p)
    p.color = Color(0xFF2B2D31); c.drawRoundRect(560f, 260f, 860f, 640f, 70f, 70f, p)
    p.color = Color.Black; c.drawRoundRect(590f, 290f, 830f, 610f, 56f, 56f, p)
    p.color = Color(0xFFFF8A3D); c.drawCircle(androidx.compose.ui.geometry.Offset(710f, 420f), 70f, p)
    p.color = Color.Black; c.drawCircle(androidx.compose.ui.geometry.Offset(710f, 420f), 52f, p)
    p.color = Color.White; c.drawRect(660f, 530f, 760f, 556f, p)
    return img
}

@Preview(name = "Face photo frame", widthDp = 393, heightDp = 640)
@Composable
fun FacePhotoFramePreview() = Frame { SheetFrame { PhotoFrameBody("Swirl", samplePhoto(), {}, {}) } }
