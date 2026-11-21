package com.xern.xrnfit.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.SleepSession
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

/** A ⋮ menu for a page's rarely needed actions: (label, colour, what it does). */
@Composable
internal fun OverflowMenu(items: List<Triple<String, Color, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(Icons.Filled.MoreVert, "More", tint = colors.text) }
        DropdownMenu(open, { open = false }, containerColor = colors.card2) {
            items.forEach { (label, color, act) ->
                DropdownMenuItem(
                    text = { Text(label, style = Type.body, color = color) },
                    onClick = {
                        open = false
                        act()
                    },
                )
            }
        }
    }
}

/** Earlier and later around the day, week or night shown. */
@Composable
internal fun DayStepper(label: String, step: (Long) -> Unit, canForward: Boolean) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton({ step(-1) }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Earlier", tint = colors.text) }
        Text(label, Modifier.weight(1f), style = Type.cardTitle, color = colors.text, textAlign = TextAlign.Center)
        IconButton({ step(1) }, enabled = canForward) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Later", tint = if (canForward) colors.text else colors.faint)
        }
    }
}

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
