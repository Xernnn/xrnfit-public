package com.xern.xrnfit.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MonitorHeart
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xern.xrnfit.AppModel
import com.xern.xrnfit.Landing
import com.xern.xrnfit.R
import com.xern.xrnfit.scale.ScaleNow
import com.xern.xrnfit.scale.ScaleService
import com.xern.xrnfit.scale.ScaleState
import com.xern.xrnfit.watch.WatchBus
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private val TABS = listOf(
    Triple("health", "Health", Icons.Filled.MonitorHeart),
    Triple("devices", "Devices", Icons.Filled.Watch),
    Triple("me", "Me", Icons.Filled.Person),
)

private const val WATCH = "watch"
private const val HUB = "hub"

@Composable
fun App() {
    val model: AppModel = viewModel()
    CompositionLocalProvider(LocalModel provides model) {
        Surface(Modifier.fillMaxSize(), color = colors.bg) {
            if (!model.signedIn) SignIn() else Main()
        }
    }
}

@Composable
private fun Main() {
    val model = LocalModel.current ?: return
    val context = LocalContext.current
    var tab by rememberSaveable { mutableStateOf("health") }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var weighing by rememberSaveable { mutableStateOf(false) }
    val scale by ScaleState.flow.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    // "Weigh in" wherever it's offered: the scale starts listening and the sheet comes up over the page.
    val weighIn: (() -> Unit)? = model.scaleAddress?.let { address ->
        {
            // Straight to "Step on", not whatever the last weighing left behind.
            if (ScaleState.flow.value.let { it !is ScaleNow.Measuring && it !is ScaleNow.Held }) ScaleState.set(ScaleNow.Waiting)
            ScaleService.start(context, address, woken = false)
            weighing = true
        }
    }
    // Someone on the scale with the app open, or a weighing waiting for an answer: the sheet shows it.
    LaunchedEffect(scale) {
        if (scale is ScaleNow.Measuring || scale is ScaleNow.Held) weighing = true
    }
    // A sleep removed: a few seconds to take it back. Another removed meanwhile takes its place.
    LaunchedEffect(model.undoable) {
        val r = model.undoable ?: return@LaunchedEffect
        val left = r.undoUntil - System.currentTimeMillis() - 500
        val answer = withTimeoutOrNull(left.coerceAtLeast(0)) { snackbar.showSnackbar("Sleep removed", "Undo", duration = SnackbarDuration.Indefinite) }
        if (answer == SnackbarResult.ActionPerformed) model.undoRemoval(r)
    }
    // A notification's tab: Me, for an update that's ready.
    val landing by Landing.tab.collectAsState()
    LaunchedEffect(landing) {
        landing?.let {
            tab = it
            // A recap's notification opens Steps, which takes the rest from Landing.
            open = if (Landing.steps != null) Metric.STEPS.name else null
            Landing.done()
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Told as the app comes to the front, before the pages ask for anything, so their stale
    // documents wait for the upload below instead of asking before it and again after.
    DisposableEffect(lifecycle) {
        val back = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_START) model.comingBack() }
        lifecycle.addObserver(back)
        onDispose { lifecycle.removeObserver(back) }
    }
    // Each time xrnfit comes to the front: access may have changed in Health Connect, and an
    // upload with the app on screen always may read.
    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // First, since the pages' stale documents wait for it.
            model.uploadNow()
            model.refreshPermissions()
            // HyperOS turned Autostart off with the update: the first opening after one shows its row.
            if (model.takeUpdated() && model.autostartOff) {
                tab = "devices"
                open = null
            }
            model.lookForUpdate()
        }
    }
    Scaffold(
        containerColor = colors.bg,
        bottomBar = { if (open == null) Tabs(tab) { tab = it } },
        snackbarHost = {
            SnackbarHost(snackbar) { Snackbar(it, containerColor = colors.card2, contentColor = colors.text, actionColor = colors.accent, shape = RoundedCornerShape(16.dp)) }
        },
    ) { padding ->
        Box(Modifier.padding(padding)) {
            val metric = open?.let { name -> Metric.entries.firstOrNull { it.name == name } }
            when {
                metric != null -> Detail(metric, { open = null }, weighIn)
                open == WATCH -> {
                    WatchPageShown()
                    WatchPage { open = null }
                }
                open == HUB -> HubPage { open = null }
                tab == "health" -> HealthTab({ open = it.name }, weighIn) { tab = "devices" }
                tab == "devices" -> DevicesTab({ open = WATCH }, { open = HUB }, weighIn)
                else -> MeTab()
            }
        }
    }
    if (weighing) {
        WeighInSheet { saved ->
            weighing = false
            // The one trace a weighing leaves on the page: a few seconds' note.
            if (saved != null) scope.launch { snackbar.showSnackbar(String.format(Locale.ENGLISH, "%.2f kg saved", saved.kg)) }
        }
    }
}

/**
 * While the Watch page shows, the watch's measuring, alarms and faces are read when it connects, and
 * once as it opens. Only while xrnfit is on screen ([ShownWhileStarted]): the page stays composed with
 * the app in the background.
 */
@Composable
private fun WatchPageShown() {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val shown = ShownWhileStarted(WatchBus::pageOpened, WatchBus::pageClosed)
        lifecycle.addObserver(shown)
        onDispose {
            lifecycle.removeObserver(shown)
            shown.leave()
        }
    }
}

/**
 * Counts a page as showing only while the app is started, that is on screen: [opened] at ON_START
 * (at once when added to a lifecycle already started), [closed] at ON_STOP and when the page goes
 * ([leave]), each once.
 */
internal class ShownWhileStarted(private val opened: () -> Unit, private val closed: () -> Unit) : LifecycleEventObserver {
    private var showing = false

    override fun onStateChanged(source: LifecycleOwner, event: Lifecycle.Event) {
        when (event) {
            Lifecycle.Event.ON_START -> if (!showing) {
                showing = true
                opened()
            }
            Lifecycle.Event.ON_STOP -> leave()
            else -> Unit
        }
    }

    fun leave() {
        if (!showing) return
        showing = false
        closed()
    }
}

/** The tabs, as icons without words: a tab's name is its icon's, for a screen reader. */
@Composable
private fun Tabs(current: String, pick: (String) -> Unit) {
    NavigationBar(containerColor = colors.bg, tonalElevation = 0.dp) {
        TABS.forEach { (id, label, icon) ->
            NavigationBarItem(
                selected = current == id,
                onClick = { pick(id) },
                icon = { Icon(icon, label, Modifier.size(26.dp)) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = colors.accent,
                    indicatorColor = Color.Transparent,
                    unselectedIconColor = colors.muted,
                ),
            )
        }
    }
}

/**
 * An xrn app's tile, drawn from its launcher layers (the colour crossed by the xrn stroke, then the
 * white glyph) and cut to the family's rounded square, so it is the launcher icon exactly. A layer
 * is 108 units with the tile in the middle 72, hence drawn at 1.5 times the tile and cut.
 */
@Composable
fun XrnTile(@DrawableRes background: Int, @DrawableRes foreground: Int, name: String, size: Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(percent = 24)).semantics { contentDescription = name }, Alignment.Center) {
        Image(painterResource(background), null, Modifier.requiredSize(size * 1.5f))
        Image(painterResource(foreground), null, Modifier.requiredSize(size * 1.5f))
    }
}

/** xrnfit's own tile: it stands for the app's name wherever the name would be a title. */
@Composable
fun AppTile(size: Dp = 64.dp) = XrnTile(R.drawable.ic_launcher_background, R.drawable.ic_launcher_foreground, "xrnfit", size)

/** xrnhub's tile, for the hub the app sends to. */
@Composable
fun HubTile(size: Dp = 36.dp) = XrnTile(R.drawable.xrnhub_background, R.drawable.xrnhub_foreground, "xrnhub", size)
