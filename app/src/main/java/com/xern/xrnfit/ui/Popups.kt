package com.xern.xrnfit.ui

import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat

/*
 * Every pop-up in the app, drawn the way HyperOS draws its dialogs: a card at the foot of the screen
 * over the dimmed page, inset from the edges, with a short heading, its content, and pill buttons
 * (a quiet Cancel and a coloured main action side by side). Choices are rows with a check on the
 * one chosen. A sheet keeps above the keyboard and the system bars, and goes on back or a tap
 * outside it.
 */

/** How dark the page goes behind a sheet. */
internal const val SHEET_SCRIM = 0.5f

/** The sheet's gap from the screen's edges, the keyboard and the system bars. */
internal val SHEET_GAP = 12.dp

val SHEET_SHAPE = RoundedCornerShape(28.dp)

/** Wider than a phone in portrait: a sheet keeps to this on a tablet or in landscape. */
private val SHEET_MAX_WIDTH = 520.dp

private val SHEET_TITLE = TextStyle(fontFamily = MiSans, fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight.SemiBold)
private val PILL_TEXT = TextStyle(fontFamily = MiSans, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)

/**
 * A sheet over the page in a window of its own. [onDismiss] is asked for on back and on a tap
 * outside it; a sheet that may not go yet (a weighing waiting for Save or Discard) ignores it.
 * [keyboard] brings the keyboard up with it, for a sheet that opens on a text field.
 */
@Composable
fun Sheet(onDismiss: () -> Unit, keyboard: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val dismiss by rememberUpdatedState(onDismiss)
    Dialog(
        onDismissRequest = { dismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val window = (LocalView.current.parent as? DialogWindowProvider)?.window
        DisposableEffect(window, keyboard) {
            window?.run {
                // The dim is drawn here, so it fades in with the sheet; the window's own would double it.
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setWindowAnimations(0)
                // Edge to edge, the keyboard's room comes as an inset (safeDrawingPadding below), never as a pan
                // that would push the sheet's top off the screen.
                setSoftInputMode(
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                        if (keyboard) WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE else WindowManager.LayoutParams.SOFT_INPUT_STATE_UNSPECIFIED,
                )
                WindowCompat.getInsetsController(this, decorView).run {
                    isAppearanceLightStatusBars = false
                    isAppearanceLightNavigationBars = false
                }
            }
            onDispose {}
        }
        val shown = remember { MutableTransitionState(false) }.apply { targetState = true }
        Box(Modifier.fillMaxSize()) {
            AnimatedVisibility(shown, enter = fadeIn(tween(180))) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = SHEET_SCRIM)).pointerInput(Unit) { detectTapGestures { dismiss() } })
            }
            // Not a pointer target itself: a tap beside the sheet reaches the dim above.
            Box(Modifier.fillMaxSize().safeDrawingPadding().padding(SHEET_GAP), Alignment.BottomCenter) {
                AnimatedVisibility(shown, enter = slideInVertically(tween(240)) { it / 3 } + fadeIn(tween(180))) {
                    SheetFrame(content = content)
                }
            }
        }
    }
}

/** The sheet's card: rounded, in the cards' colour; a tap on it stays on it. */
@Composable
fun SheetFrame(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.widthIn(max = SHEET_MAX_WIDTH).fillMaxWidth().clip(SHEET_SHAPE).background(colors.card).pointerInput(Unit) { detectTapGestures() },
        content = content,
    )
}

/** How a sheet's button looks: quiet (Cancel), the main action in the accent, or a main action that destroys something. */
enum class PillTone { QUIET, MAIN, DANGER }

/** One of a sheet's buttons. [color] is a main button's fill, or a quiet one's text, when not the usual. */
class SheetButton(
    val label: String,
    val tone: PillTone = PillTone.QUIET,
    val enabled: Boolean = true,
    val color: Color? = null,
    val onClick: () -> Unit,
)

/**
 * A sheet's layout: [top] (a picture), the heading with [action] at its end (Delete, Clear), [sub]
 * under it, the content, which scrolls when the screen is short, and the buttons at the foot.
 */
@Composable
fun SheetBody(
    title: String?,
    buttons: List<SheetButton> = emptyList(),
    sub: String? = null,
    top: (@Composable () -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
    scroll: Boolean = true,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (top != null) {
            top()
            Spacer(Modifier.height(14.dp))
        }
        if (title != null || action != null) {
            Box(Modifier.fillMaxWidth().heightIn(min = 32.dp), Alignment.Center) {
                if (title != null) {
                    Text(
                        title,
                        Modifier.padding(horizontal = if (action != null) 64.dp else 0.dp),
                        style = SHEET_TITLE,
                        color = colors.text,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (action != null) Box(Modifier.align(Alignment.CenterEnd)) { action() }
            }
        }
        if (sub != null) Text(sub, Modifier.padding(top = 2.dp), style = Type.label, color = colors.muted, textAlign = TextAlign.Center, maxLines = 2)
        if (content != null) {
            if (title != null || sub != null || top != null) Spacer(Modifier.height(16.dp))
            Column(
                Modifier.fillMaxWidth().weight(1f, fill = false).then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                content = content,
            )
        }
        if (buttons.isNotEmpty()) {
            Spacer(Modifier.height(if (content != null) 20.dp else 22.dp))
            SheetButtons(buttons)
        }
    }
}

/** Two buttons side by side, equal; three or more one above the other, the first on top. */
@Composable
fun SheetButtons(buttons: List<SheetButton>) {
    if (buttons.size <= 2) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            buttons.forEach { SheetPill(it, Modifier.weight(1f)) }
        }
    } else {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            buttons.forEach { SheetPill(it, Modifier.fillMaxWidth()) }
        }
    }
}

@Composable
private fun SheetPill(b: SheetButton, modifier: Modifier) {
    val (fill, ink) = when {
        b.tone == PillTone.QUIET -> colors.card2 to (if (b.enabled) b.color ?: colors.text else colors.faint)
        !b.enabled -> colors.card2 to colors.faint
        b.tone == PillTone.DANGER -> (b.color ?: colors.bad) to Color.White
        else -> (b.color ?: colors.accent) to Color.White
    }
    Box(
        modifier
            .height(50.dp)
            .clip(RoundedCornerShape(25.dp))
            .background(fill)
            .clickable(enabled = b.enabled, role = Role.Button, onClick = b.onClick)
            .padding(horizontal = 12.dp),
        Alignment.Center,
    ) {
        Text(b.label, style = PILL_TEXT, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Cancel, as every sheet has it. */
fun cancel(onDismiss: () -> Unit) = SheetButton("Cancel", onClick = onDismiss)

// ---- rows --------------------------------------------------------------------------------------------

/** Rows grouped in one rounded block, in the raised colour, as a sheet's list of choices. */
@Composable
fun SheetRows(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.card2), content = content)
}

/** The line between two [SheetRows] rows: the sheet's own colour, so it reads in light and dark. */
@Composable
fun SheetDivider() {
    Box(Modifier.fillMaxWidth().height(1.dp).background(colors.card))
}

/**
 * A row of [SheetRows]: a choice when [chosen] isn't null (the chosen one in the accent with a
 * check), else an action, in [color].
 */
@Composable
fun SheetRow(
    label: String,
    sub: String? = null,
    color: Color = colors.text,
    chosen: Boolean? = null,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) {
    val on = chosen == true
    val tap = if (chosen != null) Modifier.selectable(on, role = Role.RadioButton, onClick = onClick) else Modifier.clickable(role = Role.Button, onClick = onClick)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 54.dp).then(tap).padding(horizontal = 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(22.dp), tint = color)
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(label, style = Type.body, color = if (on) colors.accent else color, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub != null) Text(sub, style = Type.small, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (on) {
            Spacer(Modifier.width(10.dp))
            Icon(Icons.Filled.Check, "Chosen", Modifier.size(20.dp), tint = colors.accent)
        }
    }
}

// ---- the kinds of sheet ------------------------------------------------------------------------------

/**
 * A question with one answer besides Cancel: "Forget watch?" and Forget. The main button is red
 * when [danger]. [onAction] closes the sheet itself, as the caller decides.
 */
@Composable
fun ConfirmSheet(
    title: String,
    action: String,
    onAction: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = false,
    sub: String? = null,
    enabled: Boolean = true,
    top: (@Composable () -> Unit)? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) = Sheet(onDismiss) { ConfirmBody(title, action, onAction, onDismiss, danger, sub, enabled, top, content) }

@Composable
fun ConfirmBody(
    title: String,
    action: String,
    onAction: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = false,
    sub: String? = null,
    enabled: Boolean = true,
    top: (@Composable () -> Unit)? = null,
    content: (@Composable ColumnScope.() -> Unit)? = null,
) = SheetBody(
    title,
    listOf(cancel(onDismiss), SheetButton(action, if (danger) PillTone.DANGER else PillTone.MAIN, enabled, onClick = onAction)),
    sub = sub,
    top = top,
    content = content,
)

/** Something said, with OK: a face the watch refused. */
@Composable
fun NoticeSheet(title: String, onDismiss: () -> Unit, sub: String? = null) = Sheet(onDismiss) {
    SheetBody(title, listOf(SheetButton("OK", PillTone.MAIN, onClick = onDismiss)), sub = sub)
}

/** One of [choices] to pick, [chosen] checked; a tap picks and closes. */
@Composable
fun <T> PickSheet(title: String, choices: List<T>, chosen: T?, label: (T) -> String, onPick: (T) -> Unit, onDismiss: () -> Unit) =
    Sheet(onDismiss) { PickBody(title, choices, chosen, label, onPick, onDismiss) }

@Composable
fun <T> PickBody(title: String, choices: List<T>, chosen: T?, label: (T) -> String, onPick: (T) -> Unit, onDismiss: () -> Unit) {
    SheetBody(title, listOf(cancel(onDismiss))) {
        SheetRows {
            choices.forEachIndexed { i, c ->
                if (i > 0) SheetDivider()
                SheetRow(label(c), chosen = c == chosen) {
                    onDismiss()
                    onPick(c)
                }
            }
        }
    }
}

/** One thing a [MenuSheet] does. */
class MenuItem(val label: String, val color: Color? = null, val icon: ImageVector? = null, val act: () -> Unit)

/** What can be done with something, as rows; a tap closes the sheet and does it. */
@Composable
fun MenuSheet(title: String?, items: List<MenuItem>, onDismiss: () -> Unit, sub: String? = null, top: (@Composable () -> Unit)? = null) =
    Sheet(onDismiss) { MenuBody(title, items, onDismiss, sub, top) }

@Composable
fun MenuBody(title: String?, items: List<MenuItem>, onDismiss: () -> Unit, sub: String? = null, top: (@Composable () -> Unit)? = null) {
    val rows: @Composable ColumnScope.() -> Unit = {
        SheetRows {
            items.forEachIndexed { i, item ->
                if (i > 0) SheetDivider()
                SheetRow(item.label, color = item.color ?: colors.text, icon = item.icon) {
                    onDismiss()
                    item.act()
                }
            }
        }
    }
    SheetBody(title, listOf(cancel(onDismiss)), sub = sub, top = top, content = rows.takeIf { items.isNotEmpty() })
}

/** A sheet's text field: filled, rounded, with [leading] and [trailing] inside it. */
@Composable
fun SheetField(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    leading: ImageVector? = null,
    trailing: (@Composable () -> Unit)? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val style = Type.body.copy(fontSize = 16.sp, color = colors.text)
    BasicTextField(
        value,
        onChange,
        modifier.fillMaxWidth(),
        textStyle = style,
        singleLine = true,
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        decorationBox = { field ->
            Row(
                Modifier.fillMaxWidth().height(52.dp).clip(RoundedCornerShape(16.dp)).background(colors.card2).padding(start = 14.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (leading != null) {
                    Icon(leading, null, Modifier.size(20.dp), tint = colors.muted)
                    Spacer(Modifier.width(10.dp))
                }
                Box(Modifier.weight(1f), Alignment.CenterStart) {
                    if (value.isEmpty()) Text(placeholder, style = style, color = colors.muted, maxLines = 1)
                    field()
                }
                trailing?.invoke()
            }
        },
    )
}
