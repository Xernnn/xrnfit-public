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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.BuildConfig
import com.xern.xrnfit.data.DASH
import com.xern.xrnfit.data.ENERGY_GOALS
import com.xern.xrnfit.data.Held
import com.xern.xrnfit.data.HealthNow
import com.xern.xrnfit.data.Sex
import com.xern.xrnfit.data.UpdateState
import com.xern.xrnfit.data.WeightDoc
import com.xern.xrnfit.data.ageOf
import com.xern.xrnfit.data.count
import com.xern.xrnfit.data.epochOf
import com.xern.xrnfit.data.hm
import java.net.URI
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

data class MeView(
    val user: String,
    val server: String,
    val stepsGoal: Int,
    val sleepGoalMin: Int,
    val heightCm: Int,
    val birthYear: Int = 0,
    val birthDate: LocalDate? = null,
    val sex: Sex? = null,
    val weightGoal: Double? = null,
    /** The latest weight, where a new weight goal starts. */
    val latestKg: Double? = null,
    /** What the hub holds, from GET /api/v1/health. */
    val held: Held? = null,
    val today: LocalDate = LocalDate.now(),
    /** A new build from the hub: ready, being fetched, or how the last look went. */
    val update: UpdateState? = null,
    /** The watch's calorie goal, and whether the owner set it rather than it following [stepsGoal]. */
    val energyGoal: Int = 0,
    val energyGoalSet: Boolean = false,
)

/** What Me can change. */
class MeActions(
    val setStepsGoal: (Int) -> Unit = {},
    val setSleepGoal: (Int) -> Unit = {},
    /** The watch's calorie goal; null follows the steps goal. */
    val setEnergyGoal: (Int?) -> Unit = {},
    val setWeightGoal: (Double?) -> Unit = {},
    val setHeight: (Int) -> Unit = {},
    val setBirthDate: (LocalDate) -> Unit = {},
    val setSex: (Sex) -> Unit = {},
    val signOut: () -> Unit = {},
    /** Installs the ready build, or looks for one. */
    val update: () -> Unit = {},
)

private val BIRTHDAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

@Composable
fun MeTab() {
    val model = LocalModel.current ?: return
    val today = LocalDate.now()
    val weights = rememberDoc<WeightDoc>("api/v1/health/weight?from=${today.minusDays(30)}&to=$today")
    val now = rememberDoc<HealthNow>("api/v1/health")
    val update by model.updates.state.collectAsState()
    MeContent(
        MeView(
            user = model.user,
            server = runCatching { URI(model.address).host }.getOrNull().orEmpty(),
            stepsGoal = model.stepsGoal,
            sleepGoalMin = model.sleepGoalMin,
            energyGoal = model.energyGoal,
            energyGoalSet = model.energyGoalSet,
            heightCm = model.heightCm,
            birthYear = model.birthYear,
            birthDate = model.birthDate,
            sex = model.sex,
            weightGoal = model.weightGoalKg,
            latestKg = weights.value?.weighings.orEmpty().maxByOrNull { epochOf(it.at) ?: 0L }?.kg,
            held = now.value?.held,
            today = today,
            update = update,
        ),
        MeActions(
            setStepsGoal = model::changeStepsGoal,
            setSleepGoal = model::changeSleepGoal,
            setEnergyGoal = model::changeEnergyGoal,
            setWeightGoal = model::changeWeightGoal,
            setHeight = model::changeHeight,
            setBirthDate = model::changeBirthDate,
            setSex = model::changeSex,
            signOut = model::signOut,
            update = model::tapUpdate,
        ),
    )
}

/** Me → Update's value, and whether it's as it should be (nothing to tap for). */
fun updateRow(state: UpdateState): Pair<String, Boolean> = when (state) {
    UpdateState.Unknown -> "Check" to false
    UpdateState.Checking -> "Checking" to true
    is UpdateState.Downloading -> "${state.percent}%" to true
    UpdateState.UpToDate -> "Up to date" to true
    is UpdateState.Ready -> "Install ${state.versionName}" to false
    UpdateState.Installing -> "Installing" to true
    is UpdateState.Failed -> state.label to false
}

/** Which row is being changed, so its picker is up. */
private enum class Editing { STEPS, ENERGY, SLEEP, WEIGHT, SEX, BIRTHDAY, HEIGHT }

@Composable
fun MeContent(v: MeView, a: MeActions = MeActions()) {
    var editing by rememberSaveable { mutableStateOf<Editing?>(null) }
    val age = ageOf(v.birthYear, v.birthDate, v.today)
    Page(false, {}) {
        item { Box(Modifier.padding(start = 2.dp, top = 15.dp)) { AppTile(30.dp) } }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(60.dp).clip(CircleShape).background(colors.accent), Alignment.Center) {
                    Text(v.user.take(1).uppercase().ifEmpty { "?" }, style = Type.heading, color = Color.White)
                }
                Spacer(Modifier.width(14.dp))
                Column {
                    Text(v.user.ifEmpty { "Signed out" }, style = Type.heading, color = colors.text)
                    Text(v.server, style = Type.small, color = colors.muted)
                }
            }
        }
        item { SectionTitle("Goals") }
        item {
            RowsCard {
                ValueRow("Steps", count(v.stepsGoal.toDouble()), colors.steps) { editing = Editing.STEPS }
                RowDivider()
                if (v.energyGoal > 0) {
                    ValueRow("Calories", "${count(v.energyGoal.toDouble())} kcal", colors.energy) { editing = Editing.ENERGY }
                    RowDivider()
                }
                ValueRow("Sleep", hm(v.sleepGoalMin.toDouble()), colors.sleep) { editing = Editing.SLEEP }
                RowDivider()
                ValueRow("Weight", v.weightGoal?.let { String.format(Locale.ENGLISH, "%.1f kg", it) } ?: DASH, colors.weight) { editing = Editing.WEIGHT }
            }
        }
        item { SectionTitle("About you") }
        item {
            RowsCard {
                ValueRow("Sex", when (v.sex) { Sex.MALE -> "Male"; Sex.FEMALE -> "Female"; null -> DASH }) { editing = Editing.SEX }
                RowDivider()
                val born = v.birthDate?.format(BIRTHDAY) ?: v.birthYear.takeIf { it > 0 }?.toString()
                ValueRow("Birthday", born?.let { b -> listOfNotNull(b, age?.let { "$it y" }).joinToString(" · ") } ?: DASH) { editing = Editing.BIRTHDAY }
                RowDivider()
                ValueRow("Height", v.heightCm.takeIf { it > 0 }?.let { "$it cm" } ?: DASH) { editing = Editing.HEIGHT }
            }
        }
        v.held?.let { held ->
            item { SectionTitle("On your hub") }
            item {
                FitCard(padding = 16.dp) {
                    val days = held.first?.let { f -> held.last?.let { l -> runCatching { java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(f), LocalDate.parse(l)) + 1 }.getOrNull() } }
                    Row(Modifier.fillMaxWidth()) {
                        Stat(days?.let { count(it.toDouble()) } ?: DASH, "days", Modifier.weight(1f), colors.steps)
                        Stat(count(held.sleep.toDouble()), "nights", Modifier.weight(1f), colors.sleep)
                        Stat(count(held.weight.toDouble()), "weighings", Modifier.weight(1f), colors.weight)
                    }
                    held.first?.let { Text("Since " + runCatching { LocalDate.parse(it).format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)) }.getOrDefault(it), Modifier.fillMaxWidth().padding(top = 8.dp), style = Type.small, color = colors.muted, textAlign = TextAlign.Center) }
                }
            }
        }
        v.update?.let { state ->
            item {
                RowsCard {
                    val (value, fine) = updateRow(state)
                    SettingRow("Update", onClick = a.update) {
                        if (state is UpdateState.Ready) SmallAction(value, onClick = a.update)
                        else Text(value, style = Type.label, color = if (fine) colors.muted else colors.accent)
                    }
                }
            }
        }
        item { RowsCard { SettingRow("Sign out", labelColor = colors.bad, onClick = a.signOut) } }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                AppTile(20.dp)
                Spacer(Modifier.width(8.dp))
                Text(BuildConfig.VERSION_NAME, style = Type.tiny, color = colors.muted)
            }
        }
    }
    val done = { editing = null }
    when (editing) {
        Editing.STEPS -> NumberPicker("Steps", v.stepsGoal, 2_000..30_000, 500, colors.steps, { count(it.toDouble()) }, done) { a.setStepsGoal(it) }
        // Cleared, it follows the steps goal again: what walking it burns.
        Editing.ENERGY -> NumberPicker(
            "Calories", v.energyGoal, ENERGY_GOALS, 10, colors.energy, { "${count(it.toDouble())} kcal" }, done,
            clear = if (v.energyGoalSet) ({ a.setEnergyGoal(null) }) else null,
        ) { a.setEnergyGoal(it) }
        Editing.SLEEP -> NumberPicker("Sleep", v.sleepGoalMin, 300..600, 15, colors.sleep, { hm(it.toDouble()) }, done) { a.setSleepGoal(it) }
        Editing.WEIGHT -> {
            val start = ((v.weightGoal ?: v.latestKg?.let { Math.round(it * 2) / 2.0 } ?: 70.0) * 10).toInt()
            NumberPicker(
                "Weight", start, 300..1500, 5, colors.weight, { String.format(Locale.ENGLISH, "%.1f kg", it / 10.0) }, done,
                clear = if (v.weightGoal != null) ({ a.setWeightGoal(null) }) else null,
            ) { a.setWeightGoal(it / 10.0) }
        }
        Editing.HEIGHT -> NumberPicker("Height", v.heightCm.takeIf { it > 0 } ?: 170, 100..250, 1, colors.text, { "$it cm" }, done) { a.setHeight(it) }
        Editing.SEX -> SexPicker(v.sex, done, a.setSex)
        Editing.BIRTHDAY -> BirthdayPicker(v.birthDate ?: v.birthYear.takeIf { it > 0 }?.let { LocalDate.of(it, 1, 1) }, v.today, done, a.setBirthDate)
        null -> Unit
    }
}

/** A row with its value on the right; tapping it opens the value's picker. */
@Composable
private fun ValueRow(label: String, value: String, color: Color = colors.text, onClick: () -> Unit) {
    SettingRow(label, onClick = onClick) {
        Text(value, style = Type.number, color = if (value == DASH) colors.muted else color)
    }
}

/** A figure to pick: shown large, set with a slider, nudged by a step either way; [clear] at the heading's end when it can go. */
@Composable
private fun NumberPicker(
    title: String,
    initial: Int,
    range: IntRange,
    step: Int,
    color: Color,
    format: (Int) -> String,
    close: () -> Unit,
    clear: (() -> Unit)? = null,
    save: (Int) -> Unit,
) {
    var value by rememberSaveable { mutableIntStateOf(initial.coerceIn(range)) }
    Sheet(close) {
        NumberBody(title, value, { value = it }, range, step, color, format, close, clear?.let { { it(); close() } }) {
            save(value)
            close()
        }
    }
}

/** What [NumberPicker] shows, apart from its window, so a preview can draw it. */
@Composable
internal fun NumberBody(
    title: String,
    value: Int,
    set: (Int) -> Unit,
    range: IntRange,
    step: Int,
    color: Color,
    format: (Int) -> String,
    close: () -> Unit,
    clear: (() -> Unit)? = null,
    done: () -> Unit,
) {
    fun snap(v: Int) = (Math.round(v / step.toDouble()) * step).toInt().coerceIn(range.first, range.last)
    SheetBody(
        title,
        listOf(cancel(close), SheetButton("Done", PillTone.MAIN, onClick = done)),
        action = clear?.let { { SmallAction("Clear", colors.bad, onClick = it) } },
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(format(value), style = Type.big, color = color)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton({ set(snap(value - step)) }) { Icon(Icons.Filled.Remove, "Less", tint = colors.muted) }
                Slider(
                    value.toFloat(),
                    { set(snap(it.toInt())) },
                    Modifier.weight(1f),
                    valueRange = range.first.toFloat()..range.last.toFloat(),
                    colors = SliderDefaults.colors(thumbColor = color, activeTrackColor = color, inactiveTrackColor = colors.card2),
                )
                IconButton({ set(snap(value + step)) }) { Icon(Icons.Filled.Add, "More", tint = colors.muted) }
            }
        }
    }
}

@Composable
private fun SexPicker(current: Sex?, close: () -> Unit, save: (Sex) -> Unit) {
    PickSheet("Sex", listOf(Sex.MALE, Sex.FEMALE), current, { if (it == Sex.MALE) "Male" else "Female" }, save, close)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BirthdayPicker(current: LocalDate?, today: LocalDate, close: () -> Unit, save: (LocalDate) -> Unit) {
    val state = rememberDatePickerState(
        initialSelectedDateMillis = current?.toEpochDay()?.times(86_400_000L),
        initialDisplayedMonthMillis = (current ?: today.minusYears(30)).withDayOfMonth(1).toEpochDay() * 86_400_000L,
        yearRange = 1900..today.year,
    )
    Sheet(close) {
        DateBody(state, "Done", close, headline = false) { day ->
            save(day)
            close()
        }
    }
}

const val PRIVACY = "Your data stays on this phone and your own server. No analytics, nothing else."

/** Health Connect's "why does xrnfit want this" page. */
@Composable
fun Rationale(onDone: () -> Unit) {
    Page(false, {}) {
        item { PageTitle("Your data") }
        item {
            FitCard {
                Text(
                    "xrnfit reads steps, heart rate, sleep and weight from Health Connect, saves your scale's weighings, and sends them to your own server.",
                    style = Type.body,
                    color = colors.text,
                )
                Spacer(Modifier.height(10.dp))
                Text(PRIVACY, style = Type.body, color = colors.muted)
                Spacer(Modifier.height(14.dp))
                Action("Done", onClick = onDone)
            }
        }
    }
}
