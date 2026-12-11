package com.xern.xrnfit.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xern.xrnfit.data.DASH
import com.xern.xrnfit.data.Person
import com.xern.xrnfit.data.bmi
import com.xern.xrnfit.data.clock
import com.xern.xrnfit.data.kgShort
import com.xern.xrnfit.data.scaleFat
import com.xern.xrnfit.data.signedKg
import com.xern.xrnfit.scale.ScaleAnswer
import com.xern.xrnfit.scale.ScaleNow
import com.xern.xrnfit.scale.ScalePrefs
import com.xern.xrnfit.scale.ScaleService
import com.xern.xrnfit.scale.ScaleState
import com.xern.xrnfit.scale.Weighed
import java.util.Locale

/** What a weighing comes to: its weight, the scale's body fat, BMI, and the change since the last saved one. */
data class WeighResult(val kg: Double, val fat: Double?, val bmi: Double?, val change: Double?, val at: Long)

/** The scale's own body fat when it sent one; else the same algorithm on its impedance. */
fun resultOf(w: Weighed, person: Person?, lastKg: Double?): WeighResult = WeighResult(
    kg = w.kg,
    fat = w.fat ?: w.impedance?.let { imp -> person?.let { scaleFat(w.kg, imp.toDouble(), it) } },
    bmi = person?.let { bmi(w.kg, it.heightCm) },
    change = lastKg?.let { w.kg - it },
    at = w.at,
)

/**
 * The weigh-in, start to end, over whichever page it was opened from: step on, the live weight,
 * then the result with Save or Discard. While it's on screen a weighing waits here instead of being
 * saved unseen ([ScaleState.watched]); a result can't be swiped away, only saved or discarded.
 * [onClose] gets the weighing when it was saved.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WeighInSheet(onClose: (Weighed?) -> Unit) {
    val context = LocalContext.current
    val model = LocalModel.current
    val state by ScaleState.flow.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> ScaleState.watched = true
                Lifecycle.Event.ON_STOP -> {
                    ScaleState.watched = false
                    // Left with a result unanswered: the notification asks instead.
                    (ScaleState.flow.value as? ScaleNow.Held)?.let { ScaleAnswer.ask(context, it.weighed) }
                }
                else -> Unit
            }
        }
        ScaleState.watched = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            ScaleState.watched = false
        }
    }
    val sheet = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        // No half-open stop: what rememberModalBottomSheetState(skipPartiallyExpanded = true) gave.
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
        confirmValueChange = { it != SheetValue.Hidden || ScaleState.flow.value !is ScaleNow.Held },
    )
    val lastKg = remember(state) { ScalePrefs(context).lastKg }
    fun answer(w: Weighed, save: Boolean) {
        // Idle first, so the sheet doesn't open again for the weighing just answered.
        ScaleState.set(ScaleNow.Idle)
        context.sendBroadcast(ScaleAnswer.intent(context, w.id, save, quiet = true))
        onClose(w.takeIf { save })
    }
    fun dismiss() {
        when (ScaleState.flow.value) {
            ScaleNow.Idle, ScaleNow.Waiting -> ScaleService.stop(context)
            is ScaleNow.Failed, is ScaleNow.Saved -> ScaleState.set(ScaleNow.Idle)
            else -> Unit // still measuring: it finishes on its own
        }
        onClose(null)
    }
    ModalBottomSheet(::dismiss, sheetState = sheet, containerColor = colors.card) {
        WeighInBody(
            state, model?.person, lastKg,
            save = { (state as? ScaleNow.Held)?.let { answer(it.weighed, true) } },
            discard = { (state as? ScaleNow.Held)?.let { answer(it.weighed, false) } },
            retry = {
                model?.scaleAddress?.let {
                    ScaleState.set(ScaleNow.Waiting)
                    ScaleService.start(context, it, woken = false)
                }
            },
            close = ::dismiss,
        )
    }
}

/** The sheet's content for each step, drawn on its own so a preview can show each. */
@Composable
fun WeighInBody(
    state: ScaleNow,
    person: Person?,
    lastKg: Double?,
    save: () -> Unit = {},
    discard: () -> Unit = {},
    retry: () -> Unit = {},
    close: () -> Unit = {},
) {
    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().heightIn(min = 250.dp), Alignment.Center) {
            when (state) {
                ScaleNow.Idle, ScaleNow.Waiting -> StepOn()
                is ScaleNow.Measuring -> Live(state.kg)
                is ScaleNow.Held -> Result(resultOf(state.weighed, person, lastKg))
                is ScaleNow.Saved -> Result(resultOf(state.weighed, person, null))
                is ScaleNow.Failed -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Filled.ErrorOutline, null, Modifier.size(40.dp), tint = colors.bad)
                    Spacer(Modifier.height(12.dp))
                    Text(state.why, style = Type.body, color = colors.text, textAlign = TextAlign.Center)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        when (state) {
            is ScaleNow.Held -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    discard,
                    Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.text),
                ) { Text("Discard", style = Type.cardTitle) }
                Box(Modifier.weight(1f)) { Action("Save", color = colors.weight, onClick = save) }
            }
            is ScaleNow.Failed -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(
                    close,
                    Modifier.weight(1f).height(48.dp),
                    shape = RoundedCornerShape(24.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.text),
                ) { Text("Close", style = Type.cardTitle) }
                Box(Modifier.weight(1f)) { Action("Try again", color = colors.weight, onClick = retry) }
            }
            is ScaleNow.Saved -> Action("Done", color = colors.weight, onClick = close)
            is ScaleNow.Measuring -> Spacer(Modifier.height(48.dp))
            else -> OutlinedButton(
                close,
                Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(24.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.text),
            ) { Text("Cancel", style = Type.cardTitle) }
        }
    }
}

private val GIANT = Type.hero.copy(fontSize = 64.sp, lineHeight = 70.sp)

@Composable
private fun StepOn() {
    val pulse by rememberInfiniteTransition(label = "waiting").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1600), RepeatMode.Restart), label = "pulse",
    )
    val ring = colors.weight
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(150.dp), Alignment.Center) {
            Canvas(Modifier.size(150.dp)) {
                val r = size.minDimension / 2
                drawCircle(ring.copy(alpha = 0.12f), r * 0.82f)
                drawCircle(ring.copy(alpha = 0.5f * (1 - pulse)), r * (0.82f + 0.16f * pulse), style = Stroke(3.dp.toPx()))
            }
            ScalePicture(Modifier.size(84.dp), "0.0")
        }
        Spacer(Modifier.height(16.dp))
        Text("Step on", style = Type.heading, color = colors.text)
    }
}

@Composable
private fun Live(kg: Double) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.semantics(mergeDescendants = true) { contentDescription = "${kgShort(kg)} kilograms" }) {
            Text(kgShort(kg), style = GIANT, color = colors.weight)
            Spacer(Modifier.width(6.dp))
            Text("kg", Modifier.padding(bottom = 12.dp), style = Type.cardTitle, color = colors.muted)
        }
        Spacer(Modifier.height(18.dp))
        LinearProgressIndicator(Modifier.width(160.dp).height(4.dp), color = colors.weight, trackColor = colors.card2)
    }
}

@Composable
private fun Result(r: WeighResult) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(String.format(Locale.ENGLISH, "%.2f", r.kg), style = GIANT, color = colors.weight)
            Spacer(Modifier.width(6.dp))
            Text("kg", Modifier.padding(bottom = 12.dp), style = Type.cardTitle, color = colors.muted)
        }
        Text(clock(r.at), style = Type.small, color = colors.muted)
        Spacer(Modifier.height(22.dp))
        Row(Modifier.fillMaxWidth()) {
            Stat(r.fat?.let { String.format(Locale.ENGLISH, "%.1f", it) } ?: DASH, "Body fat", Modifier.weight(1f), colors.awake, unit = r.fat?.let { "%" })
            Stat(r.bmi?.let { String.format(Locale.ENGLISH, "%.1f", it) } ?: DASH, "BMI", Modifier.weight(1f))
            Stat(signedKg(r.change), "Since last", Modifier.weight(1f))
        }
    }
}

/** The scale, drawn plainly: a rounded square with its display, so no maker's picture is needed. */
@Composable
fun ScalePicture(modifier: Modifier = Modifier, display: String? = null) {
    val glass = if (colors.dark) androidx.compose.ui.graphics.Color(0xFF2A2A30) else androidx.compose.ui.graphics.Color(0xFFE3E5EA)
    val screen = androidx.compose.ui.graphics.Color(0xFF08080A)
    val digits = colors.weight
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    Canvas(modifier.semantics { contentDescription = "The scale" }) {
        drawRoundRect(glass, Offset.Zero, size, androidx.compose.ui.geometry.CornerRadius(size.width * 0.24f))
        val sw = size.width * 0.44f
        val sh = size.height * 0.20f
        val top = Offset((size.width - sw) / 2, size.height * 0.14f)
        drawRoundRect(screen, top, androidx.compose.ui.geometry.Size(sw, sh), androidx.compose.ui.geometry.CornerRadius(sh * 0.3f))
        if (display != null) {
            val layout = measurer.measure(display, TextStyle(fontFamily = MiSans, fontSize = (sh * 0.62f).toSp(), color = digits))
            drawText(layout, topLeft = Offset(top.x + (sw - layout.size.width) / 2, top.y + (sh - layout.size.height) / 2))
        }
    }
}
