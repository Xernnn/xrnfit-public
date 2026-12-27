package com.xern.xrnfit.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.xern.xrnfit.AppModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.serializer

val LocalModel = staticCompositionLocalOf<AppModel?> { null }

const val REFRESH_MS = 5 * 60_000L
val CARD_SHAPE = RoundedCornerShape(24.dp)

// ---- documents ------------------------------------------------------------------------------------

/** A page's copy of one API answer. The last copy stays up while the next is on its way. */
class Doc<T : Any>(initial: T?) {
    var value by mutableStateOf(initial)
    var failed by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    var asks by mutableIntStateOf(0)
    fun refresh() {
        asks += 1
    }
}

/** Why a page has nothing to show, set by the page around its content; its [DetailBar] shows it. */
val LocalPageProblem = compositionLocalOf<String?> { null }

/** What the hub said to the first of [docs] that failed with no earlier copy to show, e.g. "Can't reach the server". */
fun problemOf(vararg docs: Doc<*>): String? = docs.firstOrNull { it.failed != null && it.value == null }?.failed

/** How long a page waits after its question changes (a day stepped to) before asking: only the day it stops at is asked for. */
const val SETTLE_MS = 250L

/** How long to wait before asking for [path] when [before] was the page's last question: none for the first. */
fun settleMs(before: String, path: String): Long = if (before != path) SETTLE_MS else 0L

/**
 * Keeps a document fresh while the app is on screen. The copy kept shows at once; the hub is asked
 * only when it's stale ([com.xern.xrnfit.data.HubDocs]), again every [everyMs] if it's stale by
 * then, and as soon as an upload makes it stale. A pull ([Doc.refresh]) asks in any case.
 */
@Composable
fun <T : Any> rememberDocOf(path: String, serializer: KSerializer<T>, everyMs: Long): Doc<T> {
    val model = LocalModel.current ?: return remember { Doc(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val doc = remember(path) { Doc<T>(model.cached(path, serializer)) }
    val last = remember { arrayOf(path) }
    LaunchedEffect(path, doc.asks, everyMs) {
        val settle = settleMs(last[0], path)
        last[0] = path
        // Without a copy in memory, the last answer from disk rather than an empty page.
        if (doc.value == null) model.kept(path, serializer)?.let { if (doc.value == null) doc.value = it }
        // Stepping through days asks only for the one it stops at: the effect is gone before this ends.
        delay(settle)
        var force = doc.asks > 0
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                val seen = model.docs.changes.value
                doc.loading = doc.asks > 0
                try {
                    // A page with something to show lets the upload opening the app go first.
                    doc.value = model.fetch(path, serializer, force, afterUpload = doc.value != null)
                    doc.failed = null
                    force = false
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    doc.failed = e.message ?: "Something went wrong"
                }
                doc.loading = false
                withTimeoutOrNull(everyMs) { model.docs.changes.first { it != seen && !model.docs.isFresh(path) } }
            }
        }
    }
    return doc
}

@Composable
inline fun <reified T : Any> rememberDoc(path: String, everyMs: Long = REFRESH_MS): Doc<T> =
    rememberDocOf(path, serializer<T>(), everyMs)

// ---- page ---------------------------------------------------------------------------------------------

/** A scrolling page with a 16 dp gutter, which a pull refreshes; [state] for a page that scrolls itself. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(refreshing: Boolean, onRefresh: () -> Unit, state: LazyListState = rememberLazyListState(), content: LazyListScope.() -> Unit) {
    PullToRefreshBox(refreshing, onRefresh, Modifier.fillMaxSize()) {
        LazyColumn(
            Modifier.fillMaxSize(),
            state = state,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

/** The page's big light title, with a line under it and room for an action on the right. A tab's page has the xrnfit tile before it ([tile]). */
@Composable
fun PageTitle(title: String, sub: String? = null, tile: Boolean = false, action: @Composable (RowScope.() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (tile) {
            AppTile(30.dp)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.title, color = colors.text)
            if (sub != null) Text(sub, style = Type.label, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        action?.invoke(this)
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(text.uppercase(), Modifier.padding(start = 6.dp, top = 10.dp, bottom = 2.dp), style = Type.label, color = colors.muted)
}

@Composable
fun Empty(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(vertical = 6.dp), style = Type.body, color = colors.muted)
}

// ---- cards ----------------------------------------------------------------------------------------------

/** A rounded card; [tint] colours it faintly, as Renpho's dashboard does. */
@Composable
fun FitCard(
    modifier: Modifier = Modifier,
    tint: Color? = null,
    onClick: (() -> Unit)? = null,
    padding: Dp = 18.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val base = colors.card
    val bg = if (tint == null) base else tint.copy(alpha = if (colors.dark) 0.16f else 0.10f).compositeOver(base)
    val shaped = modifier.fillMaxWidth().clip(CARD_SHAPE).background(bg)
    Column((if (onClick != null) shaped.clickable(onClick = onClick) else shaped).padding(padding), content = content)
}

/**
 * Lets a chart reach past its card's padding by [by] on each side, so the plot spans the card's
 * width with only a small margin left. Put it before the size modifiers.
 */
fun Modifier.bleed(by: Dp): Modifier = layout { measurable, constraints ->
    val side = by.roundToPx()
    val wide = if (constraints.hasBoundedWidth) constraints.copy(minWidth = constraints.minWidth + 2 * side, maxWidth = constraints.maxWidth + 2 * side) else constraints
    val placeable = measurable.measure(wide)
    layout((placeable.width - 2 * side).coerceAtLeast(0), placeable.height) { placeable.place(-side, 0) }
}

/** How far a chart reaches past a card's padding (see [bleed]): 6 dp of margin are left of the 18. */
val CHART_BLEED = 12.dp

private fun Color.compositeOver(under: Color): Color {
    val a = alpha
    return Color(red * a + under.red * (1 - a), green * a + under.green * (1 - a), blue * a + under.blue * (1 - a), 1f)
}

/** A coloured circle with a white symbol, the way Mi Fitness marks each kind of data. */
@Composable
fun IconBadge(icon: ImageVector, color: Color, size: Dp = 34.dp) {
    Box(Modifier.size(size).clip(CircleShape).background(color), Alignment.Center) {
        Icon(icon, null, Modifier.size(size * 0.58f), tint = Color.White)
    }
}

/** A card's head: badge, title, and a chevron when it opens something. */
@Composable
fun CardHead(icon: ImageVector, color: Color, title: String, trailing: String? = null, chevron: Boolean = true) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconBadge(icon, color, 30.dp)
        Spacer(Modifier.width(10.dp))
        Text(title, Modifier.weight(1f), style = Type.cardTitle, color = colors.text, maxLines = 1)
        if (trailing != null) Text(trailing, style = Type.small, color = colors.muted)
        if (chevron) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = colors.muted)
    }
}

/** A big number with its unit set smaller beside it: "78.45 kg". */
@Composable
fun ValueUnit(value: String, unit: String?, modifier: Modifier = Modifier, color: Color = colors.text, style: TextStyle = Type.value) {
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        Text(value, style = style, color = color, maxLines = 1)
        if (!unit.isNullOrEmpty()) {
            Spacer(Modifier.width(4.dp))
            Text(unit, Modifier.padding(bottom = 4.dp), style = Type.unit, color = colors.muted, maxLines = 1)
        }
    }
}

/** A figure over its label, centred: one of a row of three under a ring or a gauge. */
@Composable
fun Stat(value: String, label: String, modifier: Modifier = Modifier, color: Color = colors.text, unit: String? = null) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        ValueUnit(value, unit, color = color, style = Type.value)
        Text(label, style = Type.small, color = colors.muted, textAlign = TextAlign.Center, maxLines = 1)
    }
}

/** A row of choices, one pressed: Day, Week, Month. */
@Composable
fun Segments(options: List<Pair<String, String>>, current: String, onPick: (String) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colors.card).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEach { (id, label) ->
            val on = id == current
            Text(
                label,
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (on) colors.card2 else Color.Transparent)
                    .clickable { onPick(id) }
                    .padding(vertical = 8.dp),
                style = Type.label,
                color = if (on) colors.text else colors.muted,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun Action(text: String, enabled: Boolean = true, color: Color = colors.accent, onClick: () -> Unit) {
    Button(
        onClick,
        Modifier.fillMaxWidth().height(48.dp),
        enabled = enabled,
        shape = RoundedCornerShape(24.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = Color.White),
    ) {
        Text(text, style = Type.cardTitle)
    }
}

@Composable
fun Link(text: String, color: Color = colors.accent, onClick: () -> Unit) {
    Text(
        text,
        Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp),
        style = Type.label,
        color = color,
    )
}

@Composable
fun PairRow(label: String, value: String, valueColor: Color = colors.text) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = Type.body, color = colors.muted)
        Text(value, style = Type.number, color = valueColor, textAlign = TextAlign.End)
    }
}

/** A coloured key and a figure, for a chart's legend. */
@Composable
fun Key(color: Color, label: String, value: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(6.dp))
        Text(label, style = Type.small, color = colors.muted)
        if (value != null) {
            Spacer(Modifier.width(5.dp))
            Text(value, style = Type.number, color = colors.text)
        }
    }
}

// ---- settings rows --------------------------------------------------------------------------------------

/** A card of plain one-line rows, Mi Fitness's profile list: label on the left, value or control on the right. */
@Composable
fun RowsCard(content: @Composable ColumnScope.() -> Unit) = FitCard(padding = 0.dp, content = content)

@Composable
fun SettingRow(
    label: String,
    sub: String? = null,
    labelColor: Color = colors.text,
    subColor: Color = colors.muted,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val base = Modifier.fillMaxWidth()
    Row(
        (if (onClick != null) base.clickable(onClick = onClick) else base)
            .heightIn(min = 58.dp)
            .padding(horizontal = 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(label, style = Type.body, color = labelColor, maxLines = 1)
            if (sub != null) Text(sub, style = Type.small, color = subColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

/** The hairline between two rows of a [RowsCard], starting under the text. */
@Composable
fun RowDivider(start: Dp = 18.dp) {
    Box(Modifier.padding(start = start).fillMaxWidth().height(1.dp).background(colors.line))
}

/** A small tinted pill button for the end of a row; it looks 32 dp tall and takes touches over 48 dp. */
@Composable
fun SmallAction(text: String, color: Color = colors.accent, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        text,
        Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(16.dp))
            .background(color.copy(alpha = if (enabled) 0.18f else 0.08f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 7.dp),
        style = Type.label,
        color = if (enabled) color else colors.muted,
        maxLines = 1,
    )
}
