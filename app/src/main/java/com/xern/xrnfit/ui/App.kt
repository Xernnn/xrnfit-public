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
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xern.xrnfit.AppModel
import com.xern.xrnfit.Landing
import com.xern.xrnfit.R
import com.xern.xrnfit.scale.ScaleNow
import com.xern.xrnfit.scale.ScaleService
import com.xern.xrnfit.scale.ScaleState
import java.util.Locale
import kotlinx.coroutines.launch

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
            if (model.session == null) SignIn() else Main()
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
    // A notification's tab: Me, for an update that's ready.
    val landing by Landing.tab.collectAsState()
    LaunchedEffect(landing) {
        landing?.let {
            tab = it
            open = null
            Landing.done()
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Each time xrnfit comes to the front: access may have changed in Health Connect, and an
    // upload with the app on screen always may read.
    LaunchedEffect(Unit) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            model.refreshPermissions()
            // HyperOS turned Autostart off with the update: the first opening after one shows its row.
            if (model.takeUpdated() && model.autostartOff) {
                tab = "devices"
                open = null
            }
            model.uploadNow()
            model.lookForUpdate()
        }
    }
    Scaffold(
        containerColor = colors.bg,
        bottomBar = { if (open == null) Tabs(tab) { tab = it } },
        snackbarHost = {
            SnackbarHost(snackbar) { Snackbar(it, containerColor = colors.card2, contentColor = colors.text, shape = RoundedCornerShape(16.dp)) }
        },
    ) { padding ->
        Box(Modifier.padding(padding)) {
            val metric = open?.let { name -> Metric.entries.firstOrNull { it.name == name } }
            when {
                metric != null -> Detail(metric, { open = null }, weighIn)
                open == WATCH -> WatchPage { open = null }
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

@Composable
private fun Tabs(current: String, pick: (String) -> Unit) {
    NavigationBar(containerColor = colors.bg, tonalElevation = 0.dp) {
        TABS.forEach { (id, label, icon) ->
            NavigationBarItem(
                selected = current == id,
                onClick = { pick(id) },
                icon = { Icon(icon, null) },
                label = { Text(label, style = Type.label) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = colors.accent,
                    selectedTextColor = colors.accent,
                    indicatorColor = Color.Transparent,
                    unselectedIconColor = colors.muted,
                    unselectedTextColor = colors.muted,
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
