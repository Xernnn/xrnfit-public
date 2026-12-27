package com.xern.xrnfit.ui

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import com.xern.xrnfit.data.ago
import com.xern.xrnfit.data.clock
import com.xern.xrnfit.data.count
import com.xern.xrnfit.data.BatterySaver
import com.xern.xrnfit.data.OemAutostart
import com.xern.xrnfit.health.HealthData
import com.xern.xrnfit.scale.Pairing
import com.xern.xrnfit.watch.WatchAssociation
import com.xern.xrnfit.scale.ScalePrefs
import com.xern.xrnfit.sync.Uploader
import com.xern.xrnfit.watch.WatchNow
import com.xern.xrnfit.watch.WatchPrefs
import com.xern.xrnfit.watch.WatchState
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.launch

/** Asks Health Connect for everything xrnfit uses; returns the function that asks. */
@Composable
fun rememberHealthAsk(): () -> Unit {
    val model = LocalModel.current ?: return {}
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        scope.launch {
            model.refreshPermissions()
            model.uploadNow()
        }
    }
    return { launcher.launch(HealthData.ALL) }
}

/** What the Devices tab shows: each device's picture, name, state, battery and last sync. */
data class DevicesView(
    val watchReady: Boolean = false,
    val watchName: String = "Watch",
    /** "Connected", "Connecting", "Away", "Not set up", or what went wrong. */
    val watchStatus: String = "",
    val watchOk: Boolean = false,
    val watchProblem: Boolean = false,
    val battery: Int? = null,
    val charging: Boolean = false,
    val lastSync: Long = 0,
    val scaleAddress: String?,
    /** "78.46 kg · 07:14". */
    val lastWeighing: String?,
    val healthAvailable: Boolean,
    /** Every read, saving weighings, and reading in the background. */
    val healthOk: Boolean,
    val uploading: Boolean,
    val lastUpload: String?,
    /** Why the last upload didn't go through, if it didn't. */
    val problem: String?,
    /** A pairing step to follow, while pairing the scale. */
    val pairing: String? = null,
    /** Records sent to the hub today, by kind. */
    val sentToday: Map<String, Int> = emptyMap(),
    /** HyperOS's Autostart is off. */
    val autostartOff: Boolean = false,
    /** Android saves battery on xrnfit: HyperOS's battery saver isn't on "No restrictions". */
    val batteryRestricted: Boolean = false,
    /** The watch is set up but not xrnfit's companion device. */
    val watchUnlinked: Boolean = false,
)

@Composable
fun DevicesTab(openWatch: () -> Unit = {}, openHub: () -> Unit = {}, weighIn: (() -> Unit)? = null) {
    val model = LocalModel.current ?: return
    val context = LocalContext.current
    val askHealth = rememberHealthAsk()
    var pairing by remember { mutableStateOf<String?>(null) }
    val pairLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {}
    fun pair() {
        // Android's own pairing scan finds nothing with Location off, and its dialog doesn't say so.
        val location = context.getSystemService(android.location.LocationManager::class.java)
        if (location?.isLocationEnabled == false) {
            pairing = "Turn on Location to pair, then off again"
            runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
            return
        }
        pairing = "Step on the scale, then pick QN-Scale"
        Pairing.start(
            context,
            onPending = { pairLauncher.launch(IntentSenderRequest.Builder(it).build()) },
            onPaired = {
                model.scalePaired(it)
                pairing = null
            },
            onFailed = { pairing = it },
        )
    }
    val nearby = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { pair() }
    val linkLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { model.watchAssociationChanged() }
    fun linkWatch() = WatchAssociation.start(
        context,
        onPending = { linkLauncher.launch(IntentSenderRequest.Builder(it).build()) },
        onDone = model::watchAssociationChanged,
        onFailed = { model.watchAssociationChanged() },
    )
    val prefs = ScalePrefs(context)
    val watch by WatchState.flow.collectAsState()
    val watchPrefs = remember(watch) { WatchPrefs(context) }
    val view = DevicesView(
        watchReady = watchPrefs.ready,
        watchName = watchPrefs.name ?: "Watch",
        watchStatus = watchState(watch, watchPrefs.ready),
        watchOk = watch.status == WatchNow.Status.CONNECTED,
        watchProblem = watch.problem != null,
        battery = watch.battery,
        charging = watch.charging,
        lastSync = watchPrefs.lastSync,
        scaleAddress = model.scaleAddress,
        lastWeighing = prefs.lastWeighedAt.takeIf { it > 0 }?.let { at -> listOfNotNull(prefs.lastKg?.let { String.format(Locale.ENGLISH, "%.2f kg", it) }, clock(at)).joinToString(" · ") },
        healthAvailable = model.health.available,
        healthOk = model.granted.containsAll(HealthData.READ + HealthData.WRITE_WATCH) && HealthData.WRITE_WEIGHT in model.granted && HealthData.BACKGROUND in model.granted,
        uploading = model.uploading,
        lastUpload = model.lastUpload.takeIf { it > 0 }?.let(::ago),
        problem = model.uploadNote?.takeUnless(Uploader::fine),
        pairing = pairing,
        sentToday = remember(model.uploads, model.uploading) { Uploader(context).sentToday() },
        autostartOff = model.autostartOff,
        batteryRestricted = model.batteryRestricted,
        watchUnlinked = model.watchUnlinked,
    )
    // Set up or forgotten on the Watch page: the row comes or goes.
    LaunchedEffect(view.watchReady) { model.watchAssociationChanged() }
    DevicesContent(
        view,
        weighIn = weighIn ?: {},
        pair = { nearby.launch(arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.POST_NOTIFICATIONS)) },
        forgetScale = model::forgetScale,
        allowHealth = askHealth,
        openHealthConnect = { runCatching { context.startActivity(HealthConnectClient.getHealthConnectManageDataIntent(context)) } },
        openAutostart = { runCatching { OemAutostart.open(context) } },
        openBatterySaver = { runCatching { BatterySaver.open(context) } },
        linkWatch = ::linkWatch,
        onRefresh = {
            model.syncWatch()
            model.uploadNow()
        },
        openWatch = openWatch,
        openHub = openHub,
    )
}

@Composable
fun DevicesContent(
    v: DevicesView,
    weighIn: () -> Unit = {},
    pair: () -> Unit = {},
    forgetScale: () -> Unit = {},
    allowHealth: () -> Unit = {},
    openHealthConnect: () -> Unit = {},
    openAutostart: () -> Unit = {},
    openBatterySaver: () -> Unit = {},
    linkWatch: () -> Unit = {},
    onRefresh: () -> Unit = {},
    openWatch: () -> Unit = {},
    openHub: () -> Unit = {},
) {
    Page(v.uploading, onRefresh) {
        item { PageTitle("Devices", tile = true) }
        item { WatchCard(v, openWatch) }
        item { ScaleCard(v, weighIn, pair, forgetScale) }
        item { HubCard(v, openHub) }
        item {
            RowsCard {
                SettingRow("Health Connect", leading = { StatusDot(v.healthOk) }) {
                    if (v.healthAvailable) {
                        if (v.healthOk) SmallAction("Open", onClick = openHealthConnect) else SmallAction("Allow", onClick = allowHealth)
                    } else {
                        Text("—", style = Type.label, color = colors.muted)
                    }
                }
                if (v.autostartOff) {
                    SettingRow("Autostart", leading = { StatusDot(ok = false, warn = true) }) {
                        SmallAction("Allow", onClick = openAutostart)
                    }
                }
                if (v.batteryRestricted) {
                    SettingRow("Battery saver", leading = { StatusDot(ok = false, warn = true) }) {
                        SmallAction("Allow", onClick = openBatterySaver)
                    }
                }
                if (v.watchUnlinked) {
                    SettingRow("Watch companion", leading = { StatusDot(ok = false, warn = true) }) {
                        SmallAction("Allow", onClick = linkWatch)
                    }
                }
            }
        }
    }
}

@Composable
fun StatusDot(ok: Boolean, warn: Boolean = false) {
    Box(Modifier.size(9.dp).clip(CircleShape).background(if (ok) colors.good else if (warn) colors.warn else colors.faint))
}

/** A device's state line: a dot and a short word. */
@Composable
private fun StateLine(ok: Boolean, text: String, bad: Boolean = false, warn: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        StatusDot(ok, warn)
        Spacer(Modifier.width(6.dp))
        Text(text, style = Type.small, color = if (bad) colors.bad else colors.muted, maxLines = 1)
    }
}

/** The watch: its picture, name, state, battery and last sync; the card opens its page. */
@Composable
private fun WatchCard(v: DevicesView, open: () -> Unit) {
    FitCard(padding = 16.dp, onClick = open) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            WatchPicture(Modifier.size(width = 64.dp, height = 86.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(v.watchName, style = Type.cardTitle, color = colors.text, maxLines = 1)
                Spacer(Modifier.height(4.dp))
                StateLine(v.watchOk, v.watchStatus, bad = v.watchProblem)
                if (v.watchReady && (v.battery != null || v.lastSync > 0)) {
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        v.battery?.let { level ->
                            BatteryGlyph(level, v.charging)
                            Text(" $level%", style = Type.number, color = colors.text)
                            Spacer(Modifier.width(14.dp))
                        }
                        if (v.lastSync > 0) {
                            Icon(Icons.Filled.Sync, "Synced", Modifier.size(15.dp), tint = colors.muted)
                            Text(" ${clock(v.lastSync)}", style = Type.number, color = colors.muted)
                        }
                    }
                }
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(22.dp), tint = colors.muted)
        }
    }
}

/** A small battery drawn to its level: green, red at 20% and under. */
@Composable
fun BatteryGlyph(level: Int, charging: Boolean = false) {
    val shell = colors.muted
    val fill = if (charging) colors.steps else if (level > 20) colors.good else colors.bad
    Canvas(Modifier.size(width = 22.dp, height = 12.dp).semantics { contentDescription = "Battery $level percent" }) {
        val nub = 2.dp.toPx()
        val w = size.width - nub
        drawRoundRect(shell, Offset.Zero, Size(w, size.height), CornerRadius(3.dp.toPx()), style = androidx.compose.ui.graphics.drawscope.Stroke(1.4.dp.toPx()))
        drawRoundRect(shell, Offset(w, size.height * 0.3f), Size(nub, size.height * 0.4f), CornerRadius(1.dp.toPx()))
        val inset = 2.5.dp.toPx()
        drawRoundRect(fill, Offset(inset, inset), Size((w - 2 * inset) * level.coerceIn(0, 100) / 100f, size.height - 2 * inset), CornerRadius(1.5.dp.toPx()))
    }
}

/** A plain drawing of a square watch, the Redmi Watch 5 Active's shape, so no maker's picture is needed. */
@Composable
fun WatchPicture(modifier: Modifier = Modifier, time: String? = null) {
    val strap = colors.card2
    val case = colors.line
    val screen = Color(0xFF08080A)
    val text = Color(0xFFF5F5F7)
    val measurer = rememberTextMeasurer()
    val style = Type.cardTitle
    val shown = time ?: clock(System.currentTimeMillis())
    Canvas(modifier.semantics { contentDescription = "The watch" }) {
        val w = size.width
        val h = size.height
        drawRoundRect(strap, Offset(w * 0.24f, 0f), Size(w * 0.52f, h * 0.24f), CornerRadius(w * 0.08f))
        drawRoundRect(strap, Offset(w * 0.24f, h * 0.76f), Size(w * 0.52f, h * 0.24f), CornerRadius(w * 0.08f))
        drawRoundRect(case, Offset(w * 0.06f, h * 0.15f), Size(w * 0.86f, h * 0.70f), CornerRadius(w * 0.24f))
        drawRoundRect(case, Offset(w * 0.90f, h * 0.40f), Size(w * 0.06f, h * 0.13f), CornerRadius(w * 0.03f))
        drawRoundRect(screen, Offset(w * 0.12f, h * 0.20f), Size(w * 0.74f, h * 0.60f), CornerRadius(w * 0.19f))
        val layout = measurer.measure(shown, style.copy(color = text, fontSize = style.fontSize * (w / 92.dp.toPx()).coerceAtMost(1f)))
        drawText(layout, topLeft = Offset((w * 0.98f - layout.size.width) / 2, (h - layout.size.height) / 2))
    }
}

@Composable
private fun ScaleCard(v: DevicesView, weighIn: () -> Unit, pair: () -> Unit, forget: () -> Unit) {
    val paired = v.scaleAddress != null
    FitCard(padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScalePicture(Modifier.size(width = 64.dp, height = 64.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text("Scale", style = Type.cardTitle, color = colors.text)
                Spacer(Modifier.height(4.dp))
                StateLine(paired, if (paired) v.lastWeighing ?: "Paired" else "Not paired")
            }
            if (paired) {
                SmallAction("Weigh in", colors.weight, onClick = weighIn)
                OverflowMenu(listOf(Triple("Forget scale", colors.bad, forget)))
            } else {
                SmallAction("Pair", colors.weight, onClick = pair)
            }
        }
        if (v.pairing != null) Text(v.pairing, Modifier.padding(top = 10.dp), style = Type.small, color = colors.text)
    }
}

/** The hub: last sent and today's count; sending is automatic. The card opens its page. */
@Composable
private fun HubCard(v: DevicesView, open: () -> Unit) {
    val ok = v.problem == null && v.lastUpload != null
    FitCard(padding = 16.dp, onClick = open) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(64.dp), Alignment.Center) { HubTile(48.dp) }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text("Hub", style = Type.cardTitle, color = colors.text)
                Spacer(Modifier.height(4.dp))
                StateLine(ok, v.problem ?: if (v.uploading) "Sending" else v.lastUpload ?: "Not sent yet", bad = v.problem != null, warn = !ok)
            }
            val today = v.sentToday.values.sum()
            if (today > 0) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(count(today.toDouble()), style = Type.number, color = colors.text)
                    Text("today", style = Type.tiny, color = colors.muted)
                }
                Spacer(Modifier.width(4.dp))
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(22.dp), tint = colors.muted)
        }
    }
}

/** What the hub page shows. */
data class HubView(
    val host: String,
    val user: String,
    val uploading: Boolean,
    val lastUpload: String?,
    val problem: String?,
    val sentToday: Map<String, Int>,
)

/** The hub's page: where it is, how the last send went, and today's records by kind. */
@Composable
fun HubPage(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val model = LocalModel.current ?: return
    val context = LocalContext.current
    HubContent(
        HubView(
            host = runCatching { URI(model.address).host }.getOrNull().orEmpty(),
            user = model.user,
            uploading = model.uploading,
            lastUpload = model.lastUpload.takeIf { it > 0 }?.let(::ago),
            problem = model.uploadNote?.takeUnless(Uploader::fine),
            sentToday = remember(model.uploads, model.uploading) { Uploader(context).sentToday() },
        ),
        sendAll = model::startOver,
        onRefresh = model::uploadNow,
        onBack = onBack,
    )
}

private val KINDS = listOf(
    "steps" to "Steps", "heart" to "Heart rate", "sleep" to "Sleep", "weight" to "Weight",
    "distance" to "Distance", "active_energy" to "Energy", "spo2" to "SpO₂", "stress" to "Stress",
)

@Composable
fun HubContent(v: HubView, sendAll: () -> Unit = {}, onRefresh: () -> Unit = {}, onBack: () -> Unit = {}) {
    val ok = v.problem == null && v.lastUpload != null
    Page(v.uploading, onRefresh) {
        // Sending everything again is for mending the hub; it lives out of the way.
        item { DetailBar("Hub", onBack) { OverflowMenu(listOf(Triple("Send all again", colors.text, sendAll))) } }
        item {
            Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                HubTile(64.dp)
                Spacer(Modifier.height(10.dp))
                Text(v.host.ifEmpty { "Hub" }, style = Type.cardTitle, color = colors.text)
                Text(v.user, style = Type.small, color = colors.muted)
                Spacer(Modifier.height(8.dp))
                StateLine(ok, v.problem ?: if (v.uploading) "Sending" else v.lastUpload ?: "Not sent yet", bad = v.problem != null, warn = !ok)
            }
        }
        item { SectionTitle("Sent today") }
        item {
            FitCard(padding = 16.dp) {
                KINDS.chunked(4).forEachIndexed { i, row ->
                    if (i > 0) Spacer(Modifier.height(14.dp))
                    Row(Modifier.fillMaxWidth()) {
                        row.forEach { (kind, label) ->
                            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(count((v.sentToday[kind] ?: 0).toDouble()), style = Type.cardTitle, color = colors.text)
                                Text(label, style = Type.tiny, color = colors.muted, maxLines = 1, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
        }
    }
}
