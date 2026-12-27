package com.xern.xrnfit.ui

import com.xern.xrnfit.sync.RemovedSleeps
import com.xern.xrnfit.sync.RemovedSleep
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.collectAsState
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.SleepSession
import java.time.LocalDate
import kotlinx.serialization.Serializable

/** GET /api/v1/health/sleep */
@Serializable
data class SleepDoc(val from: String, val to: String, val sessions: List<SleepSession> = emptyList())

/** A detail page's top: back, the title, and room for an action or a menu on the right. */
@Composable
internal fun DetailBar(title: String, onBack: () -> Unit, action: (@Composable () -> Unit)? = null) {
    val problem = LocalPageProblem.current
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = colors.text) }
        Text(title, Modifier.weight(1f), style = Type.heading, color = colors.text, maxLines = 1)
        if (problem != null) Text(problem, Modifier.padding(start = 8.dp, end = 4.dp), style = Type.small, color = colors.bad, maxLines = 1)
        action?.invoke()
    }
}

/** The sleeps removed by hand: hidden from the moment they are, before the hub knows. */
@Composable
internal fun rememberRemovedSleeps(): List<RemovedSleep> {
    val context = LocalContext.current
    val changes by RemovedSleeps.changes.collectAsState()
    return remember(changes) { RemovedSleeps(context).all() }
}

/** A ⋮ for a page's rarely needed actions, (label, colour, what it does), in a sheet of rows. */
@Composable
internal fun OverflowMenu(items: List<Triple<String, Color, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    IconButton({ open = true }) { Icon(Icons.Filled.MoreVert, "More", tint = colors.text) }
    if (open) MenuSheet(null, items.map { (label, color, act) -> MenuItem(label, color, act = act) }, { open = false })
}

/**
 * Earlier and later around the day, week or night shown. With [onJump], the title opens a date
 * picker at [at] (xrncal's jump to a date): any day up to today, and the page goes to the day,
 * week, month or year that holds it.
 */
@Composable
internal fun DayStepper(label: String, step: (Long) -> Unit, canForward: Boolean, at: LocalDate? = null, onJump: ((LocalDate) -> Unit)? = null) {
    var picking by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ step(-1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Earlier", tint = colors.text) }
        Box(Modifier.weight(1f), Alignment.Center) {
            if (onJump == null) {
                Text(label, Modifier.fillMaxWidth(), style = Type.cardTitle, color = colors.text, textAlign = TextAlign.Center)
            } else {
                Row(
                    Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClickLabel = "Go to a date") { picking = true }.padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(label, style = Type.cardTitle, color = colors.text, maxLines = 1)
                    Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(20.dp), tint = colors.muted)
                }
            }
        }
        IconButton({ step(1) }, enabled = canForward) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Later", tint = if (canForward) colors.text else colors.faint)
        }
    }
    if (picking && onJump != null) JumpPicker(at ?: LocalDate.now(), LocalDate.now(), { picking = false }, onJump)
}

/** A date picker for any day up to [today], starting at [at]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun JumpPicker(at: LocalDate, today: LocalDate, close: () -> Unit, pick: (LocalDate) -> Unit) {
    val state = rememberJumpState(at, today)
    Sheet(close) {
        DateBody(state, "Go", close) { day ->
            pick(day)
            close()
        }
    }
}

/** The jump's picker state: [at] picked, any day up to [today] to pick. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun rememberJumpState(at: LocalDate, today: LocalDate): DatePickerState {
    val last = today.toEpochDay() * DAY_MS
    return rememberDatePickerState(
        initialSelectedDateMillis = minOf(at, today).toEpochDay() * DAY_MS,
        yearRange = FIRST_YEAR..today.year,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= last
            override fun isSelectableYear(year: Int) = year <= today.year
        },
    )
}

/**
 * A date picker in a sheet: the month (or the typed date, by its toggle), Cancel, and [action] once a
 * day is picked, which gets the day. [headline] shows the day picked large above the month.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateBody(state: DatePickerState, action: String, close: () -> Unit, headline: Boolean = true, pick: (LocalDate) -> Unit) {
    val pickerColors = DatePickerDefaults.colors(
        containerColor = colors.card,
        selectedDayContainerColor = colors.accent,
        todayDateBorderColor = colors.accent,
        todayContentColor = colors.accent,
        selectedYearContainerColor = colors.accent,
    )
    val go = SheetButton(action, PillTone.MAIN, enabled = state.selectedDateMillis != null) {
        state.selectedDateMillis?.let { pick(LocalDate.ofEpochDay(Math.floorDiv(it, DAY_MS))) }
    }
    // Not scrolled: the picker's own year list scrolls inside it.
    SheetBody(null, listOf(cancel(close), go), scroll = false) {
        // The month's seven columns need the sheet's whole width.
        val wide = Modifier.bleed(20.dp).fillMaxWidth()
        if (headline) DatePicker(state, wide, title = null, showModeToggle = true, colors = pickerColors)
        else DatePicker(state, wide, title = null, headline = null, showModeToggle = true, colors = pickerColors)
    }
}

private const val DAY_MS = 86_400_000L

/** The earliest year a picker offers: before any history the hub holds. */
private const val FIRST_YEAR = 2010

@Composable
fun Detail(metric: Metric, onBack: () -> Unit, weighIn: (() -> Unit)? = null) {
    BackHandler(onBack = onBack)
    when (metric) {
        Metric.STEPS -> StepsPage(onBack)
        Metric.HEART -> HeartPage(onBack)
        Metric.SLEEP -> SleepPage(onBack)
        Metric.WEIGHT, Metric.FAT -> WeightPage(metric, onBack, weighIn)
        Metric.SPO2 -> ReadingPage(Reading.SPO2, onBack)
        Metric.STRESS -> ReadingPage(Reading.STRESS, onBack)
        Metric.DISTANCE -> AmountPage(Amount.DISTANCE, onBack)
        Metric.ENERGY -> AmountPage(Amount.ENERGY, onBack)
    }
}

fun sourceName(source: String): String? = when (source) {
    "xrnfit-scale" -> "Scale"
    "xrnfit-watch" -> "Watch"
    "import-renpho" -> "Imported"
    "import-googlefit" -> "Imported"
    "import-mifitness" -> "Imported"
    "gadgetbridge" -> "Watch"
    else -> null
}
