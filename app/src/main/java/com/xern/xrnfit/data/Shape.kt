package com.xern.xrnfit.data

import android.content.Context
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.pow

// What the screens draw, worked out from the hub's answers. Pure, so it's tested on the JVM.

/** One sleep stage span in epoch ms. */
data class Span(val start: Long, val end: Long, val stage: String)

fun spansOf(session: SleepSession?): List<Span> = session?.stages.orEmpty().mapNotNull { s ->
    val a = epochOf(s.start) ?: return@mapNotNull null
    val b = epochOf(s.end) ?: return@mapNotNull null
    if (b > a) Span(a, b, s.stage) else null
}

/** Minutes in each stage; "asleep" (a source that didn't say) counts with light. */
fun stageMinutes(spans: List<Span>): Map<String, Double> {
    val out = linkedMapOf("deep" to 0.0, "light" to 0.0, "rem" to 0.0, "awake" to 0.0)
    for (s in spans) {
        val key = if (s.stage == "asleep") "light" else s.stage
        out[key] = (out[key] ?: 0.0) + (s.end - s.start) / 60_000.0
    }
    return out
}

/** The last [n] days ending [today], oldest first; a day the hub didn't list is null. */
fun lastDays(days: List<HealthDay>, today: LocalDate, n: Int = 7): List<Pair<LocalDate, HealthDay?>> {
    val byDate = days.associateBy { it.date }
    return (n - 1 downTo 0).map { back -> today.minusDays(back.toLong()).let { it to byDate[it.toString()] } }
}

/** Each hour of [day]'s clock ([clockSlot]): the lowest and highest heart rate in it, or null for an hour without one. */
fun hourlyRanges(samples: List<Pair<Long, Double>>, day: LocalDate, zone: ZoneId = ZoneId.systemDefault()): List<Pair<Double, Double>?> {
    val hours = Array<MutableList<Double>>(24) { mutableListOf() }
    for ((at, bpm) in samples) {
        val h = clockSlot(at, day, zone, 24) ?: continue
        hours[h] += bpm
    }
    return hours.map { if (it.isEmpty()) null else it.min() to it.max() }
}

data class WeightTrend(
    val latest: Weighing?,
    /** Since the weighing before the latest. */
    val sincePrevious: Double?,
    /** The latest against the earliest within the 7 days before it. */
    val week: Double?,
    val month: Double?,
)

fun weightTrend(weighings: List<Weighing>): WeightTrend {
    val timed = weighings.mapNotNull { w -> epochOf(w.at)?.let { it to w } }.sortedBy { it.first }
    val (latestAt, latest) = timed.lastOrNull() ?: return WeightTrend(null, null, null, null)
    fun changeOver(days: Long): Double? {
        val from = timed.firstOrNull { it.first >= latestAt - days * 86_400_000L && it.first < latestAt } ?: return null
        return latest.kg - from.second.kg
    }
    val previous = timed.getOrNull(timed.size - 2)?.second
    return WeightTrend(latest, previous?.let { latest.kg - it.kg }, changeOver(7), changeOver(30))
}

fun bmi(kg: Double, heightCm: Int): Double? =
    if (heightCm in 100..250 && kg > 0) kg / (heightCm / 100.0).pow(2) else null

/** The usual adult bands: under 18.5, under 25, under 30, and above. */
enum class BmiBand(val label: String, val upTo: Double) {
    UNDER("Underweight", 18.5), NORMAL("Normal", 25.0), OVER("Overweight", 30.0), OBESE("Obese", Double.MAX_VALUE)
}

fun bmiBand(bmi: Double): BmiBand = BmiBand.entries.first { bmi < it.upTo }

/** "+0.40", "−0.70", "0.00": kilograms with their sign, as a change reads. */
fun signedKg(change: Double?): String = when {
    change == null || !change.isFinite() -> DASH
    abs(change) < 0.005 -> "0.00"
    change > 0 -> String.format(java.util.Locale.ENGLISH, "+%.2f", change)
    else -> String.format(java.util.Locale.ENGLISH, "−%.2f", -change)
}

/** 412 minutes reads "6h 52m". */
fun hm(minutes: Double?): String {
    if (minutes == null || !minutes.isFinite() || minutes < 0) return DASH
    val total = Math.round(minutes)
    return if (total < 60) "${total}m" else "${total / 60}h ${total % 60}m"
}

/** The owner's goals and height, kept on the phone only. */
class Profile(context: Context) {
    private val prefs = context.getSharedPreferences("profile", Context.MODE_PRIVATE)

    var stepsGoal: Int
        get() = prefs.getInt("stepsGoal", 6000)
        set(value) = prefs.edit().putInt("stepsGoal", value.coerceIn(1000, 50_000)).apply()

    var sleepGoalMin: Int
        get() = prefs.getInt("sleepGoalMin", 480)
        set(value) = prefs.edit().putInt("sleepGoalMin", value.coerceIn(240, 720)).apply()

    /** The watch's calorie goal as the owner set it; null follows the steps goal ([energyGoalNow]). */
    var energyGoal: Int?
        get() = prefs.getInt("energyGoal", 0).takeIf { it > 0 }
        set(value) = prefs.edit().putInt("energyGoal", value?.coerceIn(ENERGY_GOALS) ?: 0).apply()

    /** Kilocalories from moving a step, over the two weeks before [energyPerStepDay] ([energyPerStep]); null until known. */
    var energyPerStep: Double?
        get() = prefs.getFloat("energyPerStep", 0f).toDouble().takeIf { it > 0 }
        set(value) = prefs.edit().putFloat("energyPerStep", value?.toFloat() ?: 0f).apply()

    /** The day [energyPerStep] was last worked out, so it is once a day. */
    var energyPerStepDay: String
        get() = prefs.getString("energyPerStepDay", "") ?: ""
        set(value) = prefs.edit().putString("energyPerStepDay", value).apply()

    /** The watch's calorie goal: the owner's, else what walking the steps goal burns ([energyGoalFor]). */
    val energyGoalNow: Int get() = energyGoalFor(energyGoal, stepsGoal, energyPerStep)

    /** 0 until set. */
    var heightCm: Int
        get() = prefs.getInt("heightCm", 0)
        set(value) = prefs.edit().putInt("heightCm", value).apply()

    /** 0 until set; kept with [birthDate], and all there is for an owner who only gave the year. */
    var birthYear: Int
        get() = prefs.getInt("birthYear", 0)
        set(value) = prefs.edit().putInt("birthYear", value).apply()

    /** Null until set. */
    var birthDate: LocalDate?
        get() = prefs.getString("birthDate", null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        set(value) = prefs.edit().putString("birthDate", value?.toString()).putInt("birthYear", value?.year ?: birthYear).apply()

    var sex: Sex?
        get() = prefs.getString("sex", null)?.let { runCatching { Sex.valueOf(it) }.getOrNull() }
        set(value) = prefs.edit().putString("sex", value?.name).apply()

    /** Null until set. */
    var weightGoalKg: Double?
        get() = prefs.getFloat("weightGoalKg", 0f).toDouble().takeIf { it > 0 }
        set(value) = prefs.edit().putFloat("weightGoalKg", value?.coerceIn(30.0, 250.0)?.toFloat() ?: 0f).apply()

    /** Height, age and sex together, or null until all three are set. */
    fun person(today: LocalDate = LocalDate.now()): Person? = personOf(heightCm, birthYear, sex, today, birthDate)
}

/** Whole years on [today]: from the birthday when it's known (as the scale's app counts), else from the year. */
fun ageOf(birthYear: Int, birthDate: LocalDate?, today: LocalDate): Int? = when {
    birthDate != null && !birthDate.isAfter(today) -> java.time.Period.between(birthDate, today).years
    birthYear in 1900..today.year -> today.year - birthYear
    else -> null
}

/** The person body composition needs, or null until height, birthday (or its year) and sex are all set. */
fun personOf(heightCm: Int, birthYear: Int, sex: Sex?, today: LocalDate = LocalDate.now(), birthDate: LocalDate? = null): Person? {
    val age = ageOf(birthYear, birthDate, today)?.takeIf { it >= 5 } ?: return null
    return if (heightCm in 100..250 && sex != null) Person(heightCm, age, sex) else null
}
