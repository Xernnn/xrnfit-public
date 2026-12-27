package com.xern.xrnfit.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.isActive
import com.xern.xrnfit.watch.MenuItem as MenuEntry

// ---- the list ------------------------------------------------------------------------------------------

/** The More title's place among the menu page's rows ([menuRows]); no entry of the watch's has this code. */
internal const val MORE_ROW = "\u0000more"

/** The watch's menu entries ([items] in the menu's order): those of the menu itself, and those in its More section. */
internal fun menuGroups(items: List<MenuEntry>): Pair<List<MenuEntry>, List<MenuEntry>> = items.partition { !it.more }

/** [items] as the watch is sent them: the menu's entries, then More's, each in its order; Settings always shown. */
internal fun menuInOrder(items: List<MenuEntry>): List<MenuEntry> {
    val (menu, more) = menuGroups(items)
    return (menu + more).map { if (it.settings && !it.shown) it.copy(shown = true) else it }
}

/** [code] shown in the watch's menu, or taken out of it; Settings can't be taken out. */
internal fun menuShow(items: List<MenuEntry>, code: String, shown: Boolean): List<MenuEntry> =
    menuInOrder(items.map { if (it.code == code && !it.settings) it.copy(shown = shown) else it })

/** [code] moved [by] places down its group (up when negative), no further than the group's ends. */
internal fun menuMove(items: List<MenuEntry>, code: String, by: Int): List<MenuEntry> {
    val (menu, more) = menuGroups(menuInOrder(items))
    fun step(group: List<MenuEntry>): List<MenuEntry> {
        val from = group.indexOfFirst { it.code == code }
        if (from < 0) return group
        val to = (from + by).coerceIn(0, group.lastIndex)
        return group.toMutableList().apply { add(to, removeAt(from)) }
    }
    return step(menu) + step(more)
}

/** [code] into More, at its top, or out of it, at the menu's foot: either way next to the More title. */
internal fun menuToMore(items: List<MenuEntry>, code: String, more: Boolean): List<MenuEntry> {
    val entry = items.firstOrNull { it.code == code } ?: return menuInOrder(items)
    val (menu, rest) = menuGroups(menuInOrder(items.filter { it.code != code }))
    return menuInOrder(menu + entry.copy(more = more) + rest)
}

/** The menu page's rows top to bottom, by code: the menu's entries, the More title ([MORE_ROW]), More's entries. */
internal fun menuRows(items: List<MenuEntry>): List<String> {
    val (menu, more) = menuGroups(menuInOrder(items))
    return menu.map { it.code } + MORE_ROW + more.map { it.code }
}

/**
 * [code] dropped at [at], its place among the page's other rows ([menuRows], the More title one of
 * them): above the title it is in the menu, under it in More.
 */
internal fun menuDrop(items: List<MenuEntry>, code: String, at: Int): List<MenuEntry> {
    val byCode = items.associateBy { it.code }
    if (code !in byCode) return menuInOrder(items)
    val rows = menuRows(items).filter { it != code }.toMutableList()
    rows.add(at.coerceIn(0, rows.size), code)
    val title = rows.indexOf(MORE_ROW)
    return menuInOrder(rows.mapIndexedNotNull { i, c -> if (c == MORE_ROW) null else byCode.getValue(c).copy(more = i > title) })
}

/**
 * Where the row at [from], dragged to span [top] to [bottom], lands: its place among the other rows.
 * [middles] are every row's, top to bottom, where they lie; a row it passes makes room once the
 * dragged row's leading edge is past its middle.
 */
internal fun dropPlace(middles: List<Float>, from: Int, top: Float, bottom: Float): Int =
    middles.indices.count { i -> i != from && middles[i] < (if (i < from) top else bottom) }

/** Which way the row at [i] makes room while the row at [from] is dragged to [at] (its place among the others): 1 down, -1 up, 0 not. */
internal fun makeRoom(i: Int, from: Int, at: Int): Int = when {
    i < from && i >= at -> 1
    i > from && i - 1 < at -> -1
    else -> 0
}

/**
 * How far the page scrolls in a frame with a dragged row's middle at [y]: toward the end it is within
 * [edge] of ([top] or [bottom], the part shown), faster the nearer, up to [fastest]; else not at all.
 */
internal fun edgeScroll(y: Float, top: Float, bottom: Float, edge: Float, fastest: Float): Float = when {
    y < top + edge -> -fastest * ((top + edge - y) / edge).coerceIn(0f, 1f)
    y > bottom - edge -> fastest * ((y - (bottom - edge)) / edge).coerceIn(0f, 1f)
    else -> 0f
}

// ---- the page ------------------------------------------------------------------------------------------

/** The list's key on its page, so a drag can find it there to scroll. */
private const val MENU_LIST = "menu"

/** A row held by its handle, for a preview: its code and how far it has been dragged, in pixels. */
internal data class MenuHeld(val code: String, val by: Float)

/**
 * The watch's own menu, a page of its own off the Watch page, as HyperOS lists a watch's apps: each
 * entry by the watch's name for it, with a switch (none for Settings) and a handle to drag it by;
 * More's entries under their title, and a drag across the title moves one in or out. A tap on a row
 * offers the same moves one step at a time. Each change goes to the watch at once.
 */
@Composable
internal fun WatchMenuPage(v: WatchView, a: WatchActions = WatchActions(), held: MenuHeld? = null, onBack: () -> Unit = {}) {
    BackHandler(onBack = onBack)
    // Shown as changed at once; the watch's own list replaces it once it has been read again.
    var items by remember(v.menu) { mutableStateOf(menuInOrder(v.menu.orEmpty())) }
    var tapped by remember { mutableStateOf<String?>(null) }
    val set: (List<MenuEntry>) -> Unit = { changed ->
        if (changed != items) {
            items = changed
            a.menu(changed)
        }
    }
    val list = rememberLazyListState()
    Page(false, {}, state = list) {
        item { DetailBar("Watch menu", onBack) }
        item(key = MENU_LIST) { MenuList(items, list, set, { tapped = it }, held) }
    }
    tapped?.let { code -> items.firstOrNull { it.code == code } }?.let { entry ->
        Sheet({ tapped = null }) { MenuEntryBody(entry, items, set) { tapped = null } }
    }
}

/** A tapped entry's sheet: up, down, and into or out of More. */
@Composable
internal fun MenuEntryBody(entry: MenuEntry, items: List<MenuEntry>, set: (List<MenuEntry>) -> Unit, close: () -> Unit) {
    val group = menuGroups(items).let { (menu, more) -> if (entry.more) more else menu }
    val at = group.indexOfFirst { it.code == entry.code }
    MenuBody(
        entry.name,
        listOfNotNull(
            MenuItem("Move up", icon = Icons.Filled.ArrowUpward) { set(menuMove(items, entry.code, -1)) }.takeIf { at > 0 },
            MenuItem("Move down", icon = Icons.Filled.ArrowDownward) { set(menuMove(items, entry.code, 1)) }.takeIf { at in 0 until group.lastIndex },
            if (entry.more) {
                MenuItem("Out of More", icon = Icons.Filled.Menu) { set(menuToMore(items, entry.code, false)) }
            } else {
                MenuItem("Into More", icon = Icons.Filled.MoreHoriz) { set(menuToMore(items, entry.code, true)) }
            },
        ),
        close,
    )
}

/**
 * The entries as two cards with the More title between, each row drawn on its own so a dragged one
 * can float over the others: they make room as it passes, and the page scrolls when it nears an end.
 */
@Composable
private fun MenuList(items: List<MenuEntry>, list: LazyListState, set: (List<MenuEntry>) -> Unit, tap: (String) -> Unit, held: MenuHeld?) {
    val rows = menuRows(items)
    val byCode = items.associateBy { it.code }
    val (menu, more) = menuGroups(menuInOrder(items))
    val heights = remember { mutableStateMapOf<String, Int>() }
    var dragging by remember { mutableStateOf(held?.code) }
    var dragY by remember { mutableFloatStateOf(held?.by ?: 0f) }
    val tops = rows.runningFold(0f) { top, row -> top + (heights[row] ?: 0) }
    val middles = rows.indices.map { tops[it] + (heights[rows[it]] ?: 0) / 2f }
    val from = dragging?.let { rows.indexOf(it) }?.takeIf { it >= 0 }
    val at = from?.let { f -> dropPlace(middles, f, tops[f] + dragY, tops[f + 1] + dragY) }
    val heldHeight = dragging?.let { heights[it] } ?: 0
    val drop by rememberUpdatedState {
        val code = dragging
        if (code != null && at != null) set(menuDrop(items, code, at))
        dragging = null
        dragY = 0f
    }
    val heldMiddle by rememberUpdatedState(from?.let { middles[it] })
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(dragging) {
        if (dragging == null) return@LaunchedEffect
        val edge = with(density) { 72.dp.toPx() }
        val fastest = with(density) { 14.dp.toPx() }
        while (isActive) {
            withFrameNanos {}
            val middle = heldMiddle ?: continue
            val info = list.layoutInfo
            val shown = info.visibleItemsInfo.firstOrNull { it.key == MENU_LIST } ?: continue
            val by = edgeScroll(shown.offset + middle + dragY, info.viewportStartOffset.toFloat(), info.viewportEndOffset.toFloat(), edge, fastest)
            // The list moves under the finger: the row keeps up with it.
            if (by != 0f) dragY += list.scrollBy(by)
        }
    }
    Column(Modifier.fillMaxWidth()) {
        rows.forEachIndexed { i, row ->
            key(row) {
                val lift = when {
                    row == dragging -> dragY
                    from != null && at != null -> makeRoom(i, from, at) * heldHeight.toFloat()
                    else -> 0f
                }
                val place = Modifier
                    .onSizeChanged { heights[row] = it.height }
                    .zIndex(if (row == dragging) 1f else 0f)
                    .graphicsLayer { translationY = lift }
                if (row == MORE_ROW) {
                    Box(place.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp)) { SectionTitle("More") }
                } else {
                    val entry = byCode.getValue(row)
                    val group = if (entry.more) more else menu
                    val n = group.indexOfFirst { it.code == row }
                    val handle = Modifier.pointerInput(row) {
                        detectDragGestures(
                            onDragStart = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                dragging = row
                                dragY = 0f
                            },
                            onDragEnd = { drop() },
                            onDragCancel = {
                                dragging = null
                                dragY = 0f
                            },
                        ) { change, amount ->
                            change.consume()
                            dragY += amount.y
                        }
                    }
                    MenuRow(
                        entry, first = n == 0, last = n == group.lastIndex, held = row == dragging, modifier = place, handle = handle,
                        show = { set(menuShow(items, row, it)) },
                        tap = { tap(row) },
                    )
                }
            }
        }
    }
}

/** An entry: its name (quiet when out of the menu), its switch, and the handle; a card's corners at its group's ends, all four while held. */
@Composable
private fun MenuRow(
    entry: MenuEntry,
    first: Boolean,
    last: Boolean,
    held: Boolean,
    modifier: Modifier,
    handle: Modifier,
    show: (Boolean) -> Unit,
    tap: () -> Unit,
) {
    val r = 24.dp
    val shape = if (held) {
        RoundedCornerShape(r)
    } else {
        RoundedCornerShape(if (first) r else 0.dp, if (first) r else 0.dp, if (last) r else 0.dp, if (last) r else 0.dp)
    }
    Column(
        modifier
            .fillMaxWidth()
            .then(if (held) Modifier.shadow(12.dp, shape) else Modifier)
            .clip(shape)
            .background(if (held) colors.card2 else colors.card)
            .clickable(onClick = tap),
    ) {
        if (!first && !held) RowDivider()
        Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(start = 18.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                entry.name,
                Modifier.weight(1f),
                style = Type.body,
                color = if (entry.shown) colors.text else colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!entry.settings) Toggle(entry.shown, show)
            Icon(Icons.Filled.DragHandle, "Move", handle.size(48.dp).padding(12.dp), tint = colors.muted)
        }
    }
}
