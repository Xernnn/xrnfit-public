package com.xern.xrnfit.ui

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.xern.xrnfit.data.Charge
import com.xern.xrnfit.data.DASH
import com.xern.xrnfit.data.batteryDaysLeft
import com.xern.xrnfit.data.clock
import com.xern.xrnfit.data.along
import com.xern.xrnfit.data.datesFrom
import com.xern.xrnfit.data.dayPlain
import com.xern.xrnfit.watch.AlarmEdits
import com.xern.xrnfit.watch.AppSwitches
import com.xern.xrnfit.watch.BatteryLog
import com.xern.xrnfit.watch.CallWatcher
import com.xern.xrnfit.watch.WatchEvent
import com.xern.xrnfit.watch.WatchLog
import com.xern.xrnfit.watch.WatchNotifications
import com.xern.xrnfit.watch.WatchNow
import com.xern.xrnfit.watch.WatchPrefs
import com.xern.xrnfit.watch.WatchService
import com.xern.xrnfit.watch.WatchState
import com.xern.xrnfit.watch.alarmDays
import com.xern.xrnfit.watch.alarmTime
import com.xern.xrnfit.watch.proto.Spo2Config
import com.xern.xrnfit.watch.proto.WatchAlarm
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToLong

/** The watch's state in a word or two, for the Devices card and the watch's page. */
fun watchState(w: WatchNow, ready: Boolean): String = when {
    !ready -> "Not set up"
    w.status == WatchNow.Status.CONNECTED -> if (w.syncing) "Syncing" else w.problem ?: "Connected"
    w.status == WatchNow.Status.CONNECTING -> "Connecting"
    else -> w.problem ?: "Away"
}

private val HEART_EVERY = listOf("-1" to "Off", "0" to "Smart", "1" to "1 min", "10" to "10 min", "30" to "30 min")

/** The high heart-rate alert's steps, Mi Fitness's: off, or 100 to 150 beats a minute. */
internal val HIGH_ALERTS = listOf(0, 100, 110, 120, 130, 140, 150)

/** The low heart-rate alert's steps, Mi Fitness's: off, or 40 to 50 beats a minute. */
internal val LOW_ALERTS = listOf(0, 40, 45, 50)

/** An alert's steps, plus what the watch has when that isn't one of them (set elsewhere), so the menu shows it. */
internal fun alertChoices(steps: List<Int>, current: Int?): List<Int> =
    if (current == null || current in steps || current < 0) steps else (steps + current).sorted()

internal fun alertLabel(bpm: Int): String = if (bpm <= 0) "Off" else "$bpm bpm"

/** The SpO2 modes the watch offers, as the Watch page's menu lists them. */
internal fun spo2Choices(s: Spo2Config): List<Int> =
    listOfNotNull(Spo2Config.OFF, Spo2Config.SLEEP, Spo2Config.ALL_DAY.takeIf { s.offersAllDay })

internal fun spo2Label(mode: Int): String = when (mode) {
    Spo2Config.SLEEP -> "Sleep"
    Spo2Config.ALL_DAY -> "All day"
    else -> "Off"
}

private const val WEEK_MS = 7 * 86_400_000L

/** An app whose notifications go to the watch, with today's count and whether it's on. */
data class NoteApp(val pkg: String, val label: String, val today: Int?, val on: Boolean)

/**
 * The Watch page's apps: the ones [seen] notifying lately (oldest first, as WatchPrefs keeps them)
 * newest first, then every one switched the other way from a new app ([AppSwitches.apart]) that they
 * no longer hold, by name. A muted app never notifies the watch again, so it soon drops out of
 * [seen]; listed apart, it can always be switched back on (and, with only picked apps going, a
 * picked one off).
 */
fun noteApps(seen: List<String>, switches: AppSwitches, counts: Map<String, Int>, label: (String) -> String): List<NoteApp> {
    val listed = seen.reversed().map { pkg -> NoteApp(pkg, label(pkg), counts[pkg], switches.on(pkg)) }
    val apart = (switches.apart - seen.toSet()).map { pkg -> NoteApp(pkg, label(pkg), counts[pkg], switches.on(pkg)) }.sortedBy { it.label.lowercase() }
    return listed + apart
}

/** What the watch page shows, so a preview can draw it from made-up data. */
data class WatchView(
    val ready: Boolean,
    val name: String,
    val state: String,
    val ok: Boolean,
    val problem: Boolean = false,
    val syncing: Boolean = false,
    val battery: Int? = null,
    val charging: Boolean = false,
    val lastSync: Long = 0,
    val log: List<Charge> = emptyList(),
    /** null until the watch has said: -1 off, 0 smart, else minutes. */
    val heartEvery: Int? = null,
    /** Advanced sleep monitoring, as the watch has it; null until the watch has said. */
    val advancedSleep: Boolean? = null,
    /** The heart-rate alerts, as the watch has them: 0 off, else beats a minute; null until the watch has said. */
    val alertHigh: Int? = null,
    val alertLow: Int? = null,
    /** SpO2 measuring as the watch has it, with the modes it offers; null until the watch has said. */
    val spo2: Spo2Config? = null,
    /** All-day stress tracking as the watch has it; null until the watch has said. */
    val stressAllDay: Boolean? = null,
    /** The alarms, with changes not yet sent; null until the watch has said. */
    val alarms: List<WatchAlarm>? = null,
    /** How many alarms the watch holds. */
    val maxAlarms: Int = 10,
    val notesAllowed: Boolean = true,
    val notes: Boolean = true,
    /** "Only apps I pick": a new app stays off the watch until switched on. */
    val pickedOnly: Boolean = false,
    val apps: List<NoteApp> = emptyList(),
    val callsAllowed: Boolean = true,
    val calls: Boolean = true,
    val events: List<WatchEvent> = emptyList(),
    val firmware: String? = null,
    val address: String? = null,
    val now: Long = System.currentTimeMillis(),
)

/** What the watch page can change. */
class WatchActions(
    val sync: () -> Unit = {},
    val heartEvery: (Int) -> Unit = {},
    val advancedSleep: (Boolean) -> Unit = {},
    val alertHigh: (Int) -> Unit = {},
    val alertLow: (Int) -> Unit = {},
    val spo2: (Int) -> Unit = {},
    val stressAllDay: (Boolean) -> Unit = {},
    /** The alarm at an index changed, or a new one added (index null). */
    val alarm: (Int?, WatchAlarm) -> Unit = { _, _ -> },
    val removeAlarm: (Int) -> Unit = {},
    val allowNotes: () -> Unit = {},
    val notes: (Boolean) -> Unit = {},
    val pickedOnly: (Boolean) -> Unit = {},
    val app: (String, Boolean) -> Unit = { _, _ -> },
    val allowCalls: () -> Unit = {},
    val calls: (Boolean) -> Unit = {},
    val forget: () -> Unit = {},
)

@Composable
fun WatchPage(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val prefs = remember { WatchPrefs(context) }
    val watch by WatchState.flow.collectAsState()
    val logged by WatchLog.changes.collectAsState()
    var changes by remember { mutableIntStateOf(0) } // read again after a setting changes
    val ready = remember(changes) { prefs.ready }
    val askCalls = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        changes++
        WatchService.settingsChanged(context)
    }
    fun changed() {
        changes++
        WatchService.settingsChanged(context)
    }
    val battery by produceState(emptyList(), watch.battery) { value = withContext(Dispatchers.IO) { BatteryLog(context).all() } }
    val events by produceState(emptyList(), logged, changes) { value = withContext(Dispatchers.IO) { WatchLog(context).all().sortedByDescending { it.at } } }
    val notesAllowed = remember(changes) { WatchNotifications.allowed(context) }
    val view = remember(watch, changes, logged, battery, events) {
        val counts = prefs.sentToday()
        val switches = prefs.switches
        WatchView(
            ready = ready,
            name = prefs.name ?: "Watch",
            state = watchState(watch, ready),
            ok = watch.status == WatchNow.Status.CONNECTED,
            problem = watch.problem != null,
            syncing = watch.syncing,
            battery = watch.battery,
            charging = watch.charging,
            lastSync = prefs.lastSync,
            log = battery.map { Charge(it.at, it.level, it.charging) },
            heartEvery = watch.heartRateEvery ?: prefs.heartRateEvery,
            advancedSleep = watch.advancedSleep ?: prefs.advancedSleep,
            alertHigh = watch.alertHigh ?: prefs.alertHigh,
            alertLow = watch.alertLow ?: prefs.alertLow,
            spo2 = watch.spo2?.let { s -> if (watch.status == WatchNow.Status.CONNECTED) s else s.copy(mode = prefs.spo2Mode ?: s.mode) },
            stressAllDay = watch.stressAllDay?.let { if (watch.status == WatchNow.Status.CONNECTED) it else prefs.stressAllDay ?: it },
            alarms = (prefs.alarmEdits?.alarms ?: watch.alarms),
            maxAlarms = watch.maxAlarms ?: 10,
            notesAllowed = notesAllowed,
            notes = prefs.notifications,
            pickedOnly = switches.pickedOnly,
            apps = noteApps(prefs.seenApps, switches, counts) { appLabel(context, it) },
            callsAllowed = CallWatcher.allowed(context),
            calls = prefs.calls,
            events = events,
            firmware = watch.firmware,
            address = prefs.address,
        )
    }
    WatchContent(
        view,
        WatchActions(
            sync = { WatchService.sync(context) },
            heartEvery = {
                prefs.heartRateEvery = it
                changed()
            },
            advancedSleep = {
                prefs.advancedSleep = it
                changed()
            },
            alertHigh = {
                prefs.alertHigh = it
                changed()
            },
            alertLow = {
                prefs.alertLow = it
                changed()
            },
            spo2 = {
                prefs.spo2Mode = it
                changed()
            },
            stressAllDay = {
                prefs.stressAllDay = it
                changed()
            },
            alarm = { i, alarm ->
                prefs.setAlarmEdits(AlarmEdits.from(watch.alarms.orEmpty(), prefs.alarmEdits).put(i, alarm))
                changed()
            },
            removeAlarm = { i ->
                prefs.setAlarmEdits(AlarmEdits.from(watch.alarms.orEmpty(), prefs.alarmEdits).remove(i))
                changed()
            },
            allowNotes = { runCatching { context.startActivity(WatchNotifications.settings(context)) }.also { changes++ } },
            notes = {
                prefs.notifications = it
                changes++
            },
            pickedOnly = {
                prefs.setPickedOnly(it)
                changes++
            },
            app = { pkg, on ->
                prefs.setApp(pkg, on)
                changes++
            },
            allowCalls = { askCalls.launch(CallWatcher.PERMISSIONS) },
            calls = {
                prefs.calls = it
                changes++
            },
            forget = {
                WatchService.stop(context)
                prefs.forget()
                changes++
            },
        ),
        onBack = onBack,
    ) { SetUp(prefs, onSaved = { changed(); WatchService.start(context) }) }
}

@Composable
fun WatchContent(v: WatchView, a: WatchActions = WatchActions(), onBack: () -> Unit = {}, setUp: @Composable () -> Unit = {}) {
    var settingUp by rememberSaveable { mutableStateOf(false) }
    var forgetting by remember { mutableStateOf(false) }
    var earlier by rememberSaveable { mutableStateOf(false) }
    Page(false, {}) {
        item {
            DetailBar("Watch", onBack) {
                if (v.ready) {
                    OverflowMenu(
                        listOf(
                            Triple("Set up again", colors.text) { settingUp = !settingUp },
                            Triple("Forget watch", colors.bad) { forgetting = true },
                        ),
                    )
                }
            }
        }
        item { WatchHead(v, a.sync) }
        if (!v.ready || settingUp) {
            item { SectionTitle("Set up") }
            item { setUp() }
        }
        if (v.ready) {
            if (v.log.count { v.now - it.at < WEEK_MS } >= 2) {
                item { SectionTitle("Battery") }
                item { BatteryCard(v.log, v.now) }
            }
            item { SectionTitle("Heart rate") }
            item {
                FitCard(padding = 8.dp) {
                    Segments(HEART_EVERY, v.heartEvery?.toString() ?: "", { a.heartEvery(it.toInt()) })
                }
            }
            if (v.advancedSleep != null || v.alertHigh != null || v.alertLow != null) {
                item { Spacer(Modifier.height(8.dp)) }
                item {
                    RowsCard {
                        listOfNotNull<@Composable () -> Unit>(
                            v.advancedSleep?.let { on -> { SettingRow("Advanced sleep") { Toggle(on, a.advancedSleep) } } },
                            v.alertHigh?.let { bpm -> { PickRow("High alert", bpm, alertChoices(HIGH_ALERTS, bpm), a.alertHigh) } },
                            v.alertLow?.let { bpm -> { PickRow("Low alert", bpm, alertChoices(LOW_ALERTS, bpm), a.alertLow) } },
                        ).forEachIndexed { i, row ->
                            if (i > 0) RowDivider()
                            row()
                        }
                    }
                }
            }
            if (v.spo2 != null || v.stressAllDay != null) {
                item { SectionTitle("Monitoring") }
                item {
                    RowsCard {
                        listOfNotNull<@Composable () -> Unit>(
                            v.spo2?.let { s ->
                                {
                                    // A watch with the plain switch has only off and all day.
                                    if (s.modeChoice) PickRow("Blood oxygen", s.mode, spo2Choices(s), a.spo2, ::spo2Label)
                                    else if (s.offersAllDay) SettingRow("Blood oxygen") { Toggle(s.mode == Spo2Config.ALL_DAY) { on -> a.spo2(if (on) Spo2Config.ALL_DAY else Spo2Config.OFF) } }
                                }
                            },
                            v.stressAllDay?.let { on -> { SettingRow("Stress") { Toggle(on, a.stressAllDay) } } },
                        ).forEachIndexed { i, row ->
                            if (i > 0) RowDivider()
                            row()
                        }
                    }
                }
            }
            v.alarms?.let { alarms ->
                item { SectionTitle("Alarms") }
                item { AlarmsCard(alarms, v.maxAlarms, a) }
            }
            item { SectionTitle("Notifications") }
            item {
                RowsCard {
                    SettingRow("Show on watch") {
                        if (v.notesAllowed) Toggle(v.notes, a.notes) else SmallAction("Allow", onClick = a.allowNotes)
                    }
                    if (v.notesAllowed && v.notes) {
                        RowDivider()
                        SettingRow("Only apps I pick") { Toggle(v.pickedOnly, a.pickedOnly) }
                        v.apps.forEach { app ->
                            RowDivider(start = 60.dp)
                            SettingRow(app.label, app.today?.let { "$it today" }, leading = { AppDot(app.label) }) {
                                Toggle(app.on) { a.app(app.pkg, it) }
                            }
                        }
                    }
                }
            }
            item { SectionTitle("Calls") }
            item {
                RowsCard {
                    SettingRow("Call alerts") {
                        if (v.callsAllowed) Toggle(v.calls, a.calls) else SmallAction("Allow", onClick = a.allowCalls)
                    }
                }
            }
            if (v.events.isNotEmpty()) {
                val today = dayOf(v.now)
                val todays = v.events.filter { dayOf(it.at) == today }
                val older = v.events.filter { dayOf(it.at) != today }
                item { SectionTitle("Log") }
                item {
                    RowsCard {
                        todays.take(8).forEachIndexed { i, e ->
                            if (i > 0) RowDivider(start = 40.dp)
                            EventRow(e, clock(e.at))
                        }
                        if (older.isNotEmpty()) {
                            if (todays.isNotEmpty()) RowDivider()
                            SettingRow(if (earlier) "Hide earlier" else "Earlier", labelColor = colors.accent, onClick = { earlier = !earlier })
                            if (earlier) {
                                older.take(60).forEach { e ->
                                    RowDivider(start = 40.dp)
                                    EventRow(e, "${dayPlain(dayOf(e.at).toString())} ${clock(e.at)}")
                                }
                            }
                        }
                    }
                }
            }
            item { SectionTitle("Device") }
            item {
                RowsCard {
                    SettingRow("Firmware") { Text(v.firmware ?: DASH, style = Type.number, color = colors.muted) }
                    RowDivider()
                    SettingRow("Bluetooth") { Text(v.address?.takeLast(5)?.let { "…$it" } ?: DASH, style = Type.number, color = colors.muted) }
                }
            }
        }
    }
    if (forgetting) {
        AlertDialog(
            onDismissRequest = { forgetting = false },
            title = { Text("Forget watch?", style = Type.heading, color = colors.text) },
            confirmButton = {
                TextButton({
                    forgetting = false
                    settingUp = false
                    a.forget()
                }) { Text("Forget", style = Type.cardTitle, color = colors.bad) }
            },
            dismissButton = { TextButton({ forgetting = false }) { Text("Cancel", style = Type.cardTitle, color = colors.text) } },
            containerColor = colors.card,
        )
    }
}

/** The watch at the top of its page: picture, name, state, battery, last sync, and Sync. */
@Composable
private fun WatchHead(v: WatchView, sync: () -> Unit) {
    val days = batteryDaysLeft(v.log.filter { v.now - it.at < WEEK_MS }.sortedBy { it.at })
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        WatchPicture(Modifier.size(width = 84.dp, height = 112.dp))
        Spacer(Modifier.height(10.dp))
        Text(v.name, style = Type.cardTitle, color = colors.text)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(v.ok)
            Spacer(Modifier.width(6.dp))
            Text(v.state, style = Type.small, color = if (v.problem) colors.bad else colors.muted, maxLines = 1)
        }
        if (v.ready) {
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Figure(Modifier.weight(1f), v.battery?.let { "$it%" } ?: DASH, "battery") { v.battery?.let { BatteryGlyph(it, v.charging) } }
                Figure(Modifier.weight(1f), days?.let { "~${it.roundToLong()}" } ?: DASH, "days left")
                Figure(Modifier.weight(1f), if (v.lastSync > 0) clock(v.lastSync) else DASH, "synced")
            }
            Spacer(Modifier.height(12.dp))
            SmallAction(if (v.syncing) "Syncing" else "Sync now", colors.steps, enabled = !v.syncing, onClick = sync)
        }
    }
}

@Composable
private fun Figure(modifier: Modifier, value: String, label: String, glyph: (@Composable () -> Unit)? = null) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            glyph?.let {
                it()
                Spacer(Modifier.width(6.dp))
            }
            Text(value, style = Type.cardTitle, color = colors.text)
        }
        Text(label, style = Type.tiny, color = colors.muted)
    }
}

private fun appLabel(context: android.content.Context, pkg: String): String = runCatching {
    val pm = context.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
}.getOrDefault(pkg)

@Composable
private fun AppDot(label: String) {
    val tints = listOf(colors.steps, colors.spo2, colors.heart, colors.sleep, colors.active, colors.weight)
    val c = tints[Math.floorMod(label.hashCode(), tints.size)]
    Box(Modifier.size(28.dp).clip(CircleShape).background(c.copy(alpha = 0.22f)), Alignment.Center) {
        Text(label.take(1).uppercase(), style = Type.label, color = c)
    }
}

@Composable
private fun EventRow(e: WatchEvent, time: String) {
    val tint = when (e.kind) {
        WatchEvent.Kind.SYNCED -> colors.steps
        WatchEvent.Kind.CONNECTED -> colors.good
        WatchEvent.Kind.AWAY -> colors.bad
        WatchEvent.Kind.NOTIFICATION -> colors.active
        WatchEvent.Kind.SETTING -> colors.sleep
    }
    SettingRow(e.text, time, leading = { Box(Modifier.size(8.dp).clip(CircleShape).background(tint)) }) {
        Text(e.detail, style = Type.small, color = colors.muted)
    }
}

@Composable
private fun BatteryCard(log: List<Charge>, now: Long) {
    val shown = log.filter { now - it.at < WEEK_MS }.sortedBy { it.at }
    if (shown.size < 2) return
    FitCard(padding = 16.dp) {
        TouchLine(
            shown.map { it.at to it.level.toDouble() }, now - WEEK_MS, now, colors.good, Modifier.fillMaxWidth().height(110.dp),
            gapMs = 2 * 60 * 60_000L, format = { "${it.roundToLong()}%" }, label = { "${dayPlain(dayOf(it).toString())} ${clock(it)}" },
        )
        // Each day's letter and date under its noon, today's brighter.
        val start = now - WEEK_MS
        val today = dayOf(now)
        PlacedAxis(
            datesFrom(dayOf(start), today).map { d ->
                AxisMark(along(midnightOf(d) + 43_200_000L, start, now), dayLetter(d), d.dayOfMonth.toString(), bright = d == today)
            }.filter { it.at in 0.02f..0.98f || it.bright },
        )
    }
}

@Composable
private fun Toggle(on: Boolean, set: (Boolean) -> Unit) {
    var value by remember(on) { mutableStateOf(on) }
    Switch(value, {
        value = it
        set(it)
    }, colors = SwitchDefaults.colors(checkedTrackColor = colors.accent))
}

/** A row whose value is picked from a menu, Mi Fitness's settings rows: the label, the value and a chevron. */
@Composable
private fun PickRow(label: String, current: Int, choices: List<Int>, set: (Int) -> Unit, name: (Int) -> String = ::alertLabel) {
    // Shown as picked at once; the watch's own answer replaces it once the setting is sent.
    var value by remember(current) { mutableIntStateOf(current) }
    var open by remember { mutableStateOf(false) }
    SettingRow(label, onClick = { open = true }) {
        Box {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name(value), style = Type.label, color = if (value > 0) colors.text else colors.muted, maxLines = 1)
                Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(20.dp), tint = colors.muted)
            }
            DropdownMenu(open, { open = false }, containerColor = colors.card2) {
                choices.forEach { bpm ->
                    DropdownMenuItem(
                        text = { Text(name(bpm), style = Type.body, color = if (bpm == value) colors.accent else colors.text) },
                        onClick = {
                            open = false
                            value = bpm
                            set(bpm)
                        },
                    )
                }
            }
        }
    }
}

/** Which bonded watch, and its auth key (from Mi Fitness's log). */
@SuppressLint("MissingPermission") // bonded devices need Nearby devices, which the scale already asked for
@Composable
private fun SetUp(prefs: WatchPrefs, onSaved: () -> Unit) {
    val context = LocalContext.current
    val watches = remember {
        runCatching {
            context.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty()
                .filter { (it.name ?: "").contains("Watch", ignoreCase = true) }
                .map { (it.name ?: it.address) to it.address }
        }.getOrDefault(emptyList())
    }
    var address by rememberSaveable { mutableStateOf(prefs.address) }
    var key by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf<String?>(null) }
    RowsCard {
        if (watches.isEmpty()) {
            SettingRow("No watch paired") {
                SmallAction("Bluetooth") { runCatching { context.startActivity(android.content.Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) } }
            }
        }
        watches.forEachIndexed { i, (name, mac) ->
            if (i > 0) RowDivider()
            SettingRow(name, "…" + mac.takeLast(5), onClick = { address = mac }) {
                if (address == mac) Icon(Icons.Filled.Check, "Chosen", Modifier.size(20.dp), tint = colors.accent)
            }
        }
        RowDivider()
        Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
            OutlinedTextField(
                key,
                { key = it.trim() },
                Modifier.fillMaxWidth(),
                label = { Text("Auth key") },
                placeholder = { if (prefs.key() != null) Text("••••••••") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            note?.let { Text(it, Modifier.padding(top = 6.dp), style = Type.small, color = colors.muted) }
            Spacer(Modifier.padding(top = 10.dp))
            Action("Save", enabled = address != null && (key.isNotEmpty() || prefs.key() != null)) {
                val chosen = address ?: return@Action
                if (key.isNotEmpty() && !prefs.setKey(key)) {
                    note = "Not a key: 32 hex digits"
                    return@Action
                }
                prefs.address = chosen
                prefs.name = watches.firstOrNull { it.second == chosen }?.first
                key = ""
                note = "Saved"
                onSaved()
            }
        }
    }
}

/** The watch's alarms: time, days and switch, Mi Fitness's alarm list; a tap edits one, "Add alarm" adds one while the watch has room. */
@Composable
private fun AlarmsCard(alarms: List<WatchAlarm>, max: Int, a: WatchActions) {
    var editing by remember { mutableStateOf<Int?>(null) }
    var adding by remember { mutableStateOf(false) }
    RowsCard {
        alarms.forEachIndexed { i, alarm ->
            if (i > 0) RowDivider()
            AlarmRow(alarm, onClick = { editing = i }) { on -> a.alarm(i, alarm.copy(on = on)) }
        }
        if (alarms.size < max) {
            if (alarms.isNotEmpty()) RowDivider()
            SettingRow("Add alarm", labelColor = colors.accent, onClick = { adding = true })
        }
    }
    val open = editing?.let { alarms.getOrNull(it) }
    if (open != null || adding) {
        val close = {
            editing = null
            adding = false
        }
        val at = editing
        AlarmDialog(
            open ?: WatchAlarm(hour = 7, minute = 0, days = 0b0011111),
            onSave = {
                a.alarm(at, it)
                close()
            },
            onDelete = at?.let { i -> { a.removeAlarm(i); close() } },
            onClose = close,
        )
    }
}

@Composable
private fun AlarmRow(alarm: WatchAlarm, onClick: () -> Unit, set: (Boolean) -> Unit) {
    SettingRow(alarmTime(alarm), alarmDays(alarm.days), labelColor = if (alarm.on) colors.text else colors.muted, onClick = onClick) {
        Toggle(alarm.on, set)
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun AlarmDialog(start: WatchAlarm, onSave: (WatchAlarm) -> Unit, onDelete: (() -> Unit)?, onClose: () -> Unit) {
    val context = LocalContext.current
    val time = androidx.compose.material3.rememberTimePickerState(start.hour, start.minute, android.text.format.DateFormat.is24HourFormat(context))
    var days by remember { mutableIntStateOf(start.days) }
    AlertDialog(
        onDismissRequest = onClose,
        text = { AlarmEditor(time, days) { days = it } },
        confirmButton = {
            TextButton({ onSave(start.copy(hour = time.hour, minute = time.minute, days = days, on = true)) }) {
                Text("Save", style = Type.cardTitle, color = colors.accent)
            }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onDelete) { Text("Delete", style = Type.cardTitle, color = colors.bad) }
                TextButton(onClose) { Text("Cancel", style = Type.cardTitle, color = colors.muted) }
            }
        },
        containerColor = colors.card,
    )
}

/** The alarm being edited: the clock, and a letter a weekday, none picked for once. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AlarmEditor(time: androidx.compose.material3.TimePickerState, days: Int, setDays: (Int) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        androidx.compose.material3.TimePicker(
            time,
            colors = androidx.compose.material3.TimePickerDefaults.colors(
                clockDialColor = colors.card2,
                selectorColor = colors.accent,
                containerColor = colors.card,
                periodSelectorBorderColor = colors.line,
                timeSelectorSelectedContainerColor = colors.accent.copy(alpha = 0.22f),
                timeSelectorSelectedContentColor = colors.text,
                clockDialSelectedContentColor = colors.text,
            ),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween) {
            WEEKDAY_LETTERS.forEachIndexed { i, letter ->
                val bit = 1 shl i
                val on = days and bit != 0
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(if (on) colors.accent else colors.card2)
                        .clickable(onClickLabel = WEEKDAYS[i]) { setDays(days xor bit) },
                    Alignment.Center,
                ) {
                    Text(letter, style = Type.label, color = if (on) androidx.compose.ui.graphics.Color.White else colors.muted)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(alarmDays(days), style = Type.small, color = colors.muted)
    }
}

private val WEEKDAY_LETTERS = listOf("M", "T", "W", "T", "F", "S", "S")
private val WEEKDAYS = listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
