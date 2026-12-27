package com.xern.xrnfit.ui

import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UnfoldMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.viewModelScope
import com.xern.xrnfit.data.choosePlace
import com.xern.xrnfit.data.placesFrom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.verticalScroll
import com.xern.xrnfit.data.WeatherPlace
import com.xern.xrnfit.data.WeatherStore
import com.xern.xrnfit.data.hubOf
import com.xern.xrnfit.data.pickPlace
import com.xern.xrnfit.data.weatherFrom
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import com.xern.xrnfit.watch.FaceAsk
import com.xern.xrnfit.watch.FaceFile
import com.xern.xrnfit.watch.FacePreview
import com.xern.xrnfit.watch.FaceUpload
import com.xern.xrnfit.watch.GetUp
import com.xern.xrnfit.watch.QuietDuring
import com.xern.xrnfit.watch.askCalendar
import com.xern.xrnfit.sync.TodayStore
import androidx.compose.material.icons.outlined.Delete
import com.xern.xrnfit.watch.ToWatch
import com.xern.xrnfit.watch.WatchBus
import com.xern.xrnfit.watch.proto.WatchFace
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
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
import com.xern.xrnfit.data.count
import com.xern.xrnfit.data.along
import com.xern.xrnfit.data.datesFrom
import com.xern.xrnfit.data.dayPlain
import com.xern.xrnfit.watch.AlarmEdits
import com.xern.xrnfit.watch.AppSwitches
import com.xern.xrnfit.watch.BatteryLog
import com.xern.xrnfit.watch.CallWatcher
import com.xern.xrnfit.watch.NoteKind
import com.xern.xrnfit.watch.NoteKinds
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

internal fun getUpLabel(minutes: Int): String = if (minutes <= 0) "Off" else "$minutes min"

/** The SpO2 modes the watch offers, as the Watch page's menu lists them. */
internal fun spo2Choices(s: Spo2Config): List<Int> =
    listOfNotNull(Spo2Config.OFF, Spo2Config.SLEEP, Spo2Config.ALL_DAY.takeIf { s.offersAllDay })

internal fun spo2Label(mode: Int): String = when (mode) {
    Spo2Config.SLEEP -> "Sleep"
    Spo2Config.ALL_DAY -> "All day"
    else -> "Off"
}

private const val WEEK_MS = 7 * 86_400_000L

/** An app whose notifications go to the watch, with today's count, whether it's on, and the kinds seen from it, by name. */
data class NoteApp(val pkg: String, val label: String, val today: Int?, val on: Boolean, val kinds: List<NoteKind> = emptyList())

/**
 * The Watch page's apps: the ones [seen] notifying lately (oldest first, as WatchPrefs keeps them)
 * newest first, then every one switched the other way from a new app ([AppSwitches.apart]) that they
 * no longer hold, by name. A muted app never notifies the watch again, so it soon drops out of
 * [seen]; listed apart, it can always be switched back on (and, with only picked apps going, a
 * picked one off). So is an app with one of its [kinds] switched off.
 */
fun noteApps(seen: List<String>, switches: AppSwitches, counts: Map<String, Int>, kinds: NoteKinds = NoteKinds(), label: (String) -> String): List<NoteApp> {
    fun app(pkg: String) = NoteApp(pkg, label(pkg), counts[pkg], switches.on(pkg), kinds.of(pkg).sortedBy { it.label.lowercase() })
    val apart = (switches.apart + kinds.apart - seen.toSet()).map(::app).sortedBy { it.label.lowercase() }
    return seen.reversed().map(::app) + apart
}

/** The watch's own count of the day's steps when it is [today]'s; one from an earlier day isn't shown. */
internal fun stepsToday(s: com.xern.xrnfit.watch.WatchSteps?, today: Long): Int? = s?.takeIf { it.epochDay == today }?.steps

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
    /** The watch counts toward the next colour's start (else the goal itself all day). */
    val nextColourGoal: Boolean = true,
    /** "Get up": the minutes without a walk before the watch buzzes; 0 = off. */
    val getUp: Int = GetUp.DEFAULT_MIN,
    /** The calendars whose events hold "Get up" back. */
    val quiet: QuietDuring = QuietDuring(),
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
    /** The place the watch's weather is for; null before one is picked. */
    val weatherPlace: String? = null,
    /** The faces on the watch while it's connected; null otherwise. */
    val faces: List<WatchFace>? = null,
    /** A face going on the watch, or the last that failed to. */
    val faceUpload: FaceUpload? = null,
    /** What xrnfit's own faces show now: today's steps and the watch's battery. */
    val faceNow: FaceNow? = null,
    /** The pictures kept of the watch's faces, by id ([FacePictures]), and of the faces that come with xrnfit. */
    val facePictures: Map<String, ImageBitmap> = emptyMap(),
    /** The faces that come with xrnfit, for the gallery ([FaceGalleryPage]). */
    val shipped: List<ShippedFace> = emptyList(),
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
    /** The watch's own menu ([com.xern.xrnfit.watch.MenuItem]); null until the watch has listed it. */
    val menu: List<com.xern.xrnfit.watch.MenuItem>? = null,
    /** The watch's own count of today's steps, as its files last said it; null when not read today. */
    val watchSteps: Int? = null,
    /** The watch buzzes to be found. */
    val finding: Boolean = false,
    val now: Long = System.currentTimeMillis(),
)

/** What the watch page can change. */
class WatchActions(
    val sync: () -> Unit = {},
    val heartEvery: (Int) -> Unit = {},
    val nextColourGoal: (Boolean) -> Unit = {},
    val getUp: (Int) -> Unit = {},
    val quiet: (String, Boolean) -> Unit = { _, _ -> },
    /** Reads the calendars' names from the hub; false when it didn't give them. */
    val readCalendars: suspend () -> Boolean = { true },
    val advancedSleep: (Boolean) -> Unit = {},
    val alertHigh: (Int) -> Unit = {},
    val alertLow: (Int) -> Unit = {},
    val spo2: (Int) -> Unit = {},
    val stressAllDay: (Boolean) -> Unit = {},
    /** The alarm at an index changed, or a new one added (index null). */
    val alarm: (Int?, WatchAlarm) -> Unit = { _, _ -> },
    val removeAlarm: (Int) -> Unit = {},
    /** Places named like the words (null: the server can't reach them). */
    val findPlaces: suspend (String) -> List<WeatherPlace>? = { emptyList() },
    /** Makes the place the weather's (null: none); false when the hub didn't keep it. */
    val weatherPlace: suspend (WeatherPlace?) -> Boolean = { true },
    /** Show a face on the watch, or delete one. */
    val face: (String) -> Unit = {},
    val deleteFace: (String) -> Unit = {},
    /** Put a face file on the watch (already checked with [FaceFile]). */
    val addFace: (ByteArray) -> Unit = {},
    /** Put one of the faces that come with xrnfit on the watch, as asked. */
    val putFace: (ShippedFace, FaceAsk) -> Unit = { _, _ -> },
    /** The watch was full: take this face off, then put the last one on. */
    val makeRoom: (String) -> Unit = {},
    /** The last face's outcome was seen. */
    val faceSeen: () -> Unit = {},
    /** A face's picture was kept or dropped: read them again. */
    val picturesChanged: () -> Unit = {},
    val allowNotes: () -> Unit = {},
    val notes: (Boolean) -> Unit = {},
    val pickedOnly: (Boolean) -> Unit = {},
    val app: (String, Boolean) -> Unit = { _, _ -> },
    /** One kind of an app's notifications, by the app and the kind's id. */
    val kind: (String, String, Boolean) -> Unit = { _, _, _ -> },
    val allowCalls: () -> Unit = {},
    val calls: (Boolean) -> Unit = {},
    /** Set the watch's own menu to this list, in this order. */
    val menu: (List<com.xern.xrnfit.watch.MenuItem>) -> Unit = {},
    /** The watch buzzes until told to stop. */
    val find: (Boolean) -> Unit = {},
    val forget: () -> Unit = {},
)

@Composable
fun WatchPage(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val model = LocalModel.current
    val scope = rememberCoroutineScope()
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
    var picturesChanged by remember { mutableIntStateOf(0) }
    val shipped by produceState(emptyList<ShippedFace>()) {
        value = withContext(Dispatchers.IO) { runCatching { loadShippedFaces(context) }.getOrDefault(emptyList()) }
    }
    val facePictures by produceState(emptyMap(), watch.faces, picturesChanged, shipped) {
        val ids = watch.faces.orEmpty().map { it.id }
        // A face that came with xrnfit has its file's picture, as the gallery shows it; any other the one kept for it.
        val bundled = shipped.mapNotNull { f -> f.picture?.let { f.id to it } }.toMap()
        value = facePicturesFor(ids, bundled, withContext(Dispatchers.IO) { FacePictures(context).load(ids) })
    }
    val view = remember(watch, changes, logged, battery, events, facePictures, shipped) {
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
            nextColourGoal = prefs.nextColourGoal,
            getUp = prefs.getUp,
            quiet = prefs.quietDuring,
            weatherPlace = WeatherStore(context).load()?.place?.name,
            advancedSleep = watch.advancedSleep ?: prefs.advancedSleep,
            alertHigh = watch.alertHigh ?: prefs.alertHigh,
            alertLow = watch.alertLow ?: prefs.alertLow,
            spo2 = watch.spo2?.let { s -> if (watch.status == WatchNow.Status.CONNECTED) s else s.copy(mode = prefs.spo2Mode ?: s.mode) },
            stressAllDay = watch.stressAllDay?.let { if (watch.status == WatchNow.Status.CONNECTED) it else prefs.stressAllDay ?: it },
            alarms = (prefs.alarmEdits?.alarms ?: watch.alarms),
            maxAlarms = watch.maxAlarms ?: 10,
            faces = watch.faces?.takeIf { watch.status == WatchNow.Status.CONNECTED },
            faceUpload = watch.faceUpload,
            facePictures = facePictures,
            shipped = shipped,
            faceNow = TodayStore(context).load().let { t ->
                FaceNow(java.time.LocalDateTime.now(), t.stepsOn(java.time.LocalDate.now()) ?: 0.0, t.goal.takeIf { it > 0 } ?: 10_000, watch.battery)
            },
            notesAllowed = notesAllowed,
            notes = prefs.notifications,
            pickedOnly = switches.pickedOnly,
            apps = noteApps(prefs.seenApps, switches, counts, prefs.kinds) { appLabel(context, it) },
            callsAllowed = CallWatcher.allowed(context),
            calls = prefs.calls,
            events = events,
            firmware = watch.firmware,
            address = prefs.address,
            // Changes reach only a connected watch, as with the faces.
            menu = watch.menu?.takeIf { watch.status == WatchNow.Status.CONNECTED },
            watchSteps = stepsToday(watch.watchSteps, java.time.LocalDate.now().toEpochDay()),
            finding = watch.finding,
        )
    }
    WatchContent(
        view,
        WatchActions(
            sync = { WatchService.sync(context) },
            find = { WatchBus.post(ToWatch.Find(it)) },
            heartEvery = {
                prefs.heartRateEvery = it
                changed()
            },
            nextColourGoal = {
                prefs.nextColourGoal = it
                changed()
            },
            getUp = {
                prefs.getUp = it
                changed()
            },
            quiet = { name, on ->
                prefs.setQuiet(name, on)
                changed()
            },
            readCalendars = {
                try {
                    (askCalendar(context) != null).also { changes++ }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                }
            },
            findPlaces = { words ->
                val hub = withContext(Dispatchers.IO) { hubOf(context) }
                try {
                    hub?.let { placesFrom(it, words) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
            },
            weatherPlace = { place ->
                // In the app's scope, not the page's: a place the hub kept reaches the phone's copy and the
                // watch even when the page is left before the weather for it comes.
                (model?.viewModelScope ?: scope).async {
                    val hub = withContext(Dispatchers.IO) { hubOf(context) } ?: return@async false
                    val store = WeatherStore(context)
                    choosePlace(
                        place,
                        keep = { p -> withContext(Dispatchers.IO) { pickPlace(hub, p) } },
                        fetch = { withContext(Dispatchers.IO) { weatherFrom(hub) } },
                        load = store::load,
                        save = { weather ->
                            store.save(weather)
                            changed()
                            WatchBus.post(ToWatch.Weather)
                        },
                    )
                }.await()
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
            face = { WatchBus.post(ToWatch.Face(it)) },
            deleteFace = { WatchBus.post(ToWatch.Face(it, delete = true)) },
            addFace = { WatchBus.post(ToWatch.AddFace(it)) },
            putFace = { face, ask ->
                scope.launch {
                    val bytes = withContext(Dispatchers.IO) { shippedBytes(context, face.file) } ?: return@launch
                    // Its file's picture, over any kept from an older build.
                    withContext(Dispatchers.IO) { FacePreview.read(bytes)?.let { FacePictures(context).save(face.id, it) } }
                    picturesChanged++
                    WatchBus.post(ToWatch.AddFace(bytes, ask))
                }
            },
            makeRoom = { id ->
                WatchBus.post(ToWatch.MakeRoom(id))
                scope.launch {
                    withContext(Dispatchers.IO) { FacePictures(context).delete(id) }
                    picturesChanged++
                }
            },
            faceSeen = { WatchState.update { it.copy(faceUpload = it.faceUpload?.takeIf { u -> u.going }) } },
            picturesChanged = { picturesChanged++ },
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
            kind = { pkg, id, on ->
                prefs.setKind(pkg, id, on)
                changes++
            },
            allowCalls = { askCalls.launch(CallWatcher.PERMISSIONS) },
            calls = {
                prefs.calls = it
                changes++
            },
            menu = { WatchBus.post(ToWatch.Menu(it)) },
            forget = {
                WatchService.stop(context)
                prefs.forget()
                changes++
            },
        ),
        onBack = onBack,
    ) { SetUp(prefs, onSaved = { changed(); WatchService.start(context) }) }
}

/** What the watch's own step ring counts toward: the goal, or the next colour's start. */
private val GOAL_ON_WATCH = listOf("goal" to "Your goal", "next" to "Next colour")

/**
 * The watch's page, Mi Fitness's device page: the watch with its state and figures, its faces, then
 * short rows that open pages of their own (health monitoring, notifications, alarms, the watch's own
 * menu, the device) or pick a value in a sheet (steps goal, get up, weather), and Forget watch at its foot.
 */
@Composable
fun WatchContent(v: WatchView, a: WatchActions = WatchActions(), onBack: () -> Unit = {}, setUp: @Composable () -> Unit = {}) {
    var forgetting by remember { mutableStateOf(false) }
    var sub by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(v.menu) { if (sub == MENU && v.menu.isNullOrEmpty()) sub = null }
    when (sub) {
        HEALTH -> return MonitoringPage(v, a) { sub = null }
        NOTES -> return NotificationsPage(v, a) { sub = null }
        QUIET -> return QuietDuringPage(v, a) { sub = null }
        ALARMS -> return AlarmsPage(v, a) { sub = null }
        MENU -> if (!v.menu.isNullOrEmpty()) return WatchMenuPage(v, a) { sub = null }
        DEVICE -> return DevicePage(v, setUp, openLog = { sub = LOG }) { sub = null }
        LOG -> return LogPage(v) { sub = DEVICE }
        FACES -> return FaceGalleryPage(v, a) { sub = null }
    }
    Page(false, {}) {
        item {
            DetailBar("Watch", onBack) {
                // Nothing can go to the watch beside a face on its way.
                if (v.finding) SmallAction("Stop", colors.bad) { a.find(false) }
                else if (v.ready && v.ok && v.faceUpload?.going != true) OverflowMenu(listOf(Triple("Find watch", colors.text) { a.find(true) }))
            }
        }
        item { WatchHead(v, a.sync) }
        if (!v.ready) {
            item { SectionTitle("Set up") }
            item { setUp() }
        }
        if (v.ready) {
            v.faces?.takeIf { it.isNotEmpty() }?.let { faces ->
                item { FacesTitle(v.shipped.size) { sub = FACES } }
                item { FacesCard(faces, v.faceUpload, v.faceNow, v.facePictures, v.shipped, a) }
            }
            item {
                RowsCard {
                    NextRow("Health monitoring", null) { sub = HEALTH }
                    RowDivider()
                    NextRow("Notifications", notesSummary(v)) { sub = NOTES }
                    v.alarms?.let { alarms ->
                        RowDivider()
                        NextRow("Alarms", alarmsSummary(alarms)) { sub = ALARMS }
                    }
                    if (!v.menu.isNullOrEmpty()) {
                        RowDivider()
                        NextRow("Watch menu", null) { sub = MENU }
                    }
                }
            }
            item {
                RowsCard {
                    GoalRow(v.nextColourGoal, a.nextColourGoal)
                    RowDivider()
                    PickRow("Get up", v.getUp, GetUp.CHOICES, a.getUp, ::getUpLabel)
                    if (v.getUp > 0) {
                        RowDivider()
                        NextRow("Quiet during", quietSummary(v.quiet)) { sub = QUIET }
                    }
                    RowDivider()
                    PlaceRow(v.weatherPlace, a.findPlaces, a.weatherPlace)
                }
            }
            item { RowsCard { NextRow("Device", v.firmware) { sub = DEVICE } } }
            item {
                FitCard(padding = 0.dp, onClick = { forgetting = true }) {
                    Text(
                        "Forget watch",
                        Modifier.fillMaxWidth().padding(vertical = 18.dp),
                        style = Type.body,
                        color = colors.bad,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
    if (v.ready) FaceOutcomeDialogs(v, a)
    if (forgetting) {
        ConfirmSheet(
            "Forget watch?", "Forget",
            onAction = {
                forgetting = false
                a.forget()
            },
            onDismiss = { forgetting = false },
            danger = true,
        )
    }
}

/** What the Alarms row says: how many are on, or Off when none is. */
internal fun alarmsSummary(alarms: List<WatchAlarm>): String? = when {
    alarms.isEmpty() -> null
    alarms.none { it.on } -> "Off"
    else -> "${alarms.count { it.on }} on"
}

/** The watch's step ring's goal, picked in a sheet: the goal itself, or the next colour's start. */
@Composable
private fun GoalRow(next: Boolean, set: (Boolean) -> Unit) {
    var value by remember(next) { mutableStateOf(if (next) "next" else "goal") }
    var open by remember { mutableStateOf(false) }
    SettingRow("Steps goal", onClick = { open = true }) { ChoiceValue(GOAL_ON_WATCH.first { it.first == value }.second, on = true) }
    if (open) {
        PickSheet("Steps goal", GOAL_ON_WATCH.map { it.first }, value, { id -> GOAL_ON_WATCH.first { it.first == id }.second }, onPick = {
            value = it
            set(it == "next")
        }, onDismiss = { open = false })
    }
}

/** Heart rate, its alerts, advanced sleep, blood oxygen and stress: a page of their own off the Watch page. */
@Composable
internal fun MonitoringPage(v: WatchView, a: WatchActions = WatchActions(), onBack: () -> Unit = {}) {
    BackHandler(onBack = onBack)
    Page(false, {}) {
        item { DetailBar("Health monitoring", onBack) }
        item { SectionTitle("Heart rate") }
        item {
            FitCard(padding = 8.dp) {
                Segments(HEART_EVERY, v.heartEvery?.toString() ?: "", { a.heartEvery(it.toInt()) })
            }
        }
        rowsCard(
            v.alertHigh?.let { bpm -> { PickRow("High alert", bpm, alertChoices(HIGH_ALERTS, bpm), a.alertHigh) } },
            v.alertLow?.let { bpm -> { PickRow("Low alert", bpm, alertChoices(LOW_ALERTS, bpm), a.alertLow) } },
        )
        rowsCard(
            v.advancedSleep?.let { on -> { SettingRow("Advanced sleep") { Toggle(on, a.advancedSleep) } } },
            v.spo2?.let { s ->
                {
                    // A watch with the plain switch has only off and all day.
                    if (s.modeChoice) PickRow("Blood oxygen", s.mode, spo2Choices(s), a.spo2, ::spo2Label)
                    else if (s.offersAllDay) SettingRow("Blood oxygen") { Toggle(s.mode == Spo2Config.ALL_DAY) { on -> a.spo2(if (on) Spo2Config.ALL_DAY else Spo2Config.OFF) } }
                }
            },
            v.stressAllDay?.let { on -> { SettingRow("Stress") { Toggle(on, a.stressAllDay) } } },
        )
    }
}

/** A card of the [rows] the watch has said, divided; none when it has said none. */
private fun androidx.compose.foundation.lazy.LazyListScope.rowsCard(vararg rows: (@Composable () -> Unit)?) {
    val shown = rows.filterNotNull()
    if (shown.isEmpty()) return
    item {
        RowsCard {
            shown.forEachIndexed { i, row ->
                if (i > 0) RowDivider()
                row()
            }
        }
    }
}

/** What the Quiet during row says: the one calendar, how many, or None; nothing before the hub has named any. */
internal fun quietSummary(q: QuietDuring): String? {
    val quiet = q.listed.filter(q::holds)
    return when {
        quiet.size == 1 -> quiet[0]
        quiet.isNotEmpty() -> "${quiet.size} calendars"
        q.chosen == null && q.known == null -> null
        else -> "None"
    }
}

/** The calendars whose events hold "Get up" back, each with a switch; the last known ones until the hub answers. */
@Composable
internal fun QuietDuringPage(v: WatchView, a: WatchActions = WatchActions(), onBack: () -> Unit = {}) {
    BackHandler(onBack = onBack)
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { failed = !a.readCalendars() }
    val names = v.quiet.listed
    Page(false, {}) {
        item { DetailBar("Quiet during", onBack) }
        if (names.isNotEmpty()) {
            item {
                RowsCard {
                    names.forEachIndexed { i, name ->
                        if (i > 0) RowDivider()
                        SettingRow(name) { Toggle(v.quiet.holds(name)) { a.quiet(name, it) } }
                    }
                }
            }
        } else if (failed) {
            item { PlaceNote("Can't reach the server", colors.bad) }
        } else if (v.quiet.known != null) {
            item { PlaceNote("No calendars", colors.muted) }
        }
    }
}

/** The watch's alarms, a page of their own off the Watch page. */
@Composable
internal fun AlarmsPage(v: WatchView, a: WatchActions = WatchActions(), onBack: () -> Unit = {}) {
    BackHandler(onBack = onBack)
    Page(false, {}) {
        item { DetailBar("Alarms", onBack) }
        v.alarms?.let { alarms -> item { AlarmsCard(alarms, v.maxAlarms, a) } }
    }
}

/** The watch itself: its battery's week, firmware and Bluetooth, the log, and setting it up again. */
@Composable
internal fun DevicePage(v: WatchView, setUp: @Composable () -> Unit = {}, openLog: () -> Unit = {}, onBack: () -> Unit = {}) {
    BackHandler(onBack = onBack)
    var settingUp by rememberSaveable { mutableStateOf(false) }
    Page(false, {}) {
        item { DetailBar("Device", onBack) }
        if (v.log.count { v.now - it.at < WEEK_MS } >= 2) {
            item { SectionTitle("Battery") }
            item { BatteryCard(v.log, v.now) }
        }
        item {
            RowsCard {
                SettingRow("Firmware") { Text(v.firmware ?: DASH, style = Type.number, color = colors.muted) }
                RowDivider()
                SettingRow("Bluetooth") { Text(v.address?.takeLast(5)?.let { "…$it" } ?: DASH, style = Type.number, color = colors.muted) }
            }
        }
        item {
            RowsCard {
                if (v.events.isNotEmpty()) {
                    NextRow("Log", v.events.count { dayOf(it.at) == dayOf(v.now) }.let { if (it > 0) "$it today" else null }, openLog)
                    RowDivider()
                }
                SettingRow("Set up again", labelColor = colors.accent, onClick = { settingUp = !settingUp })
            }
        }
        if (settingUp) item { setUp() }
    }
}

/** The watch at the top of its page: picture, name, state, battery, days left, last sync, its own steps today, and Sync. */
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
                // A 0 is no figure: the watch said nothing of its day yet, or it just began.
                v.watchSteps?.takeIf { it > 0 }?.let { Figure(Modifier.weight(1f), count(it.toDouble()), "steps") }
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
internal fun Toggle(on: Boolean, set: (Boolean) -> Unit) = Toggle(on, enabled = true, set)

@Composable
private fun Toggle(on: Boolean, enabled: Boolean, set: (Boolean) -> Unit) {
    var value by remember(on) { mutableStateOf(on) }
    Switch(value, {
        value = it
        set(it)
    }, enabled = enabled, colors = SwitchDefaults.colors(checkedTrackColor = colors.accent))
}

/** A row whose value is picked from a menu, Mi Fitness's settings rows: the label, the value and a chevron. */
/** The weather's place: a tap searches the server's places by name, or turns it off. */
internal sealed interface Picked {
    data class Refused(val why: String) : Picked
    data object OnWatch : Picked
    data object Add : Picked
}

/** What a picked face file leads to: every outcome but [Picked.Add] is said, so a pick never seems to do nothing. */
internal fun pickedFace(face: FaceFile?, onWatch: List<WatchFace>): Picked = when {
    face == null -> Picked.Refused("Not a watch face")
    onWatch.any { it.id == face.id } -> Picked.OnWatch
    face.problem != null -> Picked.Refused(face.problem!!)
    else -> Picked.Add
}

private const val HEALTH = "health"
private const val NOTES = "notes"
private const val QUIET = "quiet"
private const val ALARMS = "alarms"
private const val MENU = "menu"
private const val DEVICE = "device"
private const val LOG = "log"
private const val FACES = "faces"

/** What the Notifications row says: off, on, or how many apps it shows when only picked ones go. */
internal fun notesSummary(v: WatchView): String = when {
    !v.notesAllowed || !v.notes -> "Off"
    v.pickedOnly -> "${v.apps.count { it.on }} apps"
    else -> "On"
}

/** A row that opens a page of its own: its label, what it holds now, and an arrow. */
@Composable
private fun NextRow(label: String, value: String?, open: () -> Unit) {
    SettingRow(label, onClick = open) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (value != null) Text(value, style = Type.label, color = colors.muted, maxLines = 1)
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = colors.muted)
        }
    }
}

/** Notifications and calls on the watch, a page of their own off the Watch page. */
@Composable
internal fun NotificationsPage(v: WatchView, a: WatchActions = WatchActions(), onBack: () -> Unit = {}) {
    var shown by rememberSaveable { mutableStateOf<String?>(null) }
    v.apps.firstOrNull { it.pkg == shown }?.let { app -> return NoteKindsPage(app, a) { shown = null } }
    BackHandler(onBack = onBack)
    Page(false, {}) {
        item { DetailBar("Notifications", onBack) }
        item {
            RowsCard {
                SettingRow("Show on watch") {
                    if (v.notesAllowed) Toggle(v.notes, a.notes) else SmallAction("Allow", onClick = a.allowNotes)
                }
                if (v.notesAllowed && v.notes) {
                    RowDivider()
                    SettingRow("Only apps I pick") { Toggle(v.pickedOnly, a.pickedOnly) }
                }
            }
        }
        if (v.notesAllowed && v.notes && v.apps.isNotEmpty()) {
            item { SectionTitle("Apps") }
            item {
                RowsCard {
                    v.apps.forEachIndexed { i, app ->
                        if (i > 0) RowDivider(start = 60.dp)
                        SettingRow(app.label, noteAppSub(app), onClick = { shown = app.pkg }.takeIf { app.kinds.isNotEmpty() }, leading = { AppDot(app.label) }) {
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
    }
}

/** Under an app's name: what it sent today, and how many of its kinds are switched off. */
internal fun noteAppSub(app: NoteApp): String? =
    listOfNotNull(app.today?.let { "$it today" }, app.kinds.count { !it.on }.takeIf { it > 0 }?.let { "$it off" }).joinToString(" · ").ifEmpty { null }

/** The kinds of notification seen from an app, by their own names, each with a switch; an app switched off sends none. */
@Composable
internal fun NoteKindsPage(app: NoteApp, a: WatchActions = WatchActions(), onBack: () -> Unit = {}) {
    BackHandler(onBack = onBack)
    Page(false, {}) {
        item { DetailBar(app.label, onBack) }
        item {
            RowsCard {
                app.kinds.forEachIndexed { i, kind ->
                    if (i > 0) RowDivider()
                    SettingRow(kind.label) { Toggle(kind.on, enabled = app.on) { a.kind(app.pkg, kind.id, it) } }
                }
            }
        }
    }
}

/** The watch's log, a page of its own: a card a day, newest first. */
@Composable
internal fun LogPage(v: WatchView, onBack: () -> Unit = {}) {
    BackHandler(onBack = onBack)
    val today = dayOf(v.now)
    val days = remember(v.events) { v.events.sortedByDescending { it.at }.groupBy { dayOf(it.at) } }
    Page(false, {}) {
        item { DetailBar("Log", onBack) }
        days.forEach { (day, events) ->
            item(key = "title $day") { SectionTitle(if (day == today) "Today" else dayPlain(day.toString())) }
            item(key = "day $day") {
                RowsCard {
                    events.forEachIndexed { i, e ->
                        if (i > 0) RowDivider(start = 40.dp)
                        EventRow(e, clock(e.at))
                    }
                }
            }
        }
    }
}

/** A row whose value is picked in a sheet: the label, the value and the up-and-down mark HyperOS gives such rows. */
@Composable
private fun ChoiceValue(value: String, on: Boolean, busy: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(14.dp), color = colors.muted, strokeWidth = 2.dp)
            Spacer(Modifier.width(8.dp))
        }
        Text(value, style = Type.label, color = if (on) colors.text else colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(2.dp))
        Icon(Icons.Filled.UnfoldMore, null, Modifier.size(18.dp), tint = colors.muted)
    }
}

/**
 * The weather's place: a tap opens the search ([PlaceSheet]). A place picked shows at once, with a
 * spinner until the hub has kept it and the weather there has come; the row says so when the hub
 * couldn't be reached, and goes back to what it was.
 */
@Composable
private fun PlaceRow(current: String?, find: suspend (String) -> List<WeatherPlace>?, pick: suspend (WeatherPlace?) -> Boolean) {
    var open by remember { mutableStateOf(false) }
    // What was picked while the hub has it (Off as a null place); null when nothing is on its way.
    var saving by remember { mutableStateOf<Saving?>(null) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val shown = saving?.let { it.place?.name } ?: current.takeIf { saving == null }
    SettingRow("Weather", sub = if (failed) "Can't reach the server" else null, subColor = colors.bad, onClick = { open = true }) {
        ChoiceValue(shown ?: "Off", on = shown != null, busy = saving != null)
    }
    if (open) {
        PlaceSheet(shown, find, pick = { place ->
            open = false
            failed = false
            saving = Saving(place)
            scope.launch {
                failed = !pick(place)
                saving = null
            }
        }) { open = false }
    }
}

/** A place on its way to the hub (null: Off). */
private class Saving(val place: WeatherPlace?)

/**
 * The weather's place, searched for by name: the field with the keyboard up, the places found right
 * under it and above the keyboard, the place picked now checked when nothing is typed, and Off when
 * there is one.
 */
@Composable
internal fun PlaceSheet(current: String?, find: suspend (String) -> List<WeatherPlace>?, pick: (WeatherPlace?) -> Unit, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val finding by rememberUpdatedState(find)
    val search = remember { PlaceSearch(scope) { finding(it) } }
    val found by search.state.collectAsState()
    var words by remember { mutableStateOf("") }
    Sheet(close, keyboard = true) {
        // In the sheet's own window: its field and keyboard are there.
        val focus = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current
        LaunchedEffect(Unit) {
            withFrameNanos {}
            runCatching { focus.requestFocus() }
            keyboard?.show()
        }
        PlaceBody(current, words, { words = it; search.type(it) }, found, pick, close, Modifier.focusRequester(focus)) {
            search.now()
            keyboard?.hide()
        }
    }
}

/** What [PlaceSheet] shows, apart from its window, so a preview can draw it. */
@Composable
internal fun PlaceBody(
    current: String?,
    words: String,
    type: (String) -> Unit,
    found: PlaceFind,
    pick: (WeatherPlace?) -> Unit,
    close: () -> Unit,
    field: Modifier = Modifier,
    done: () -> Unit = {},
) {
    val buttons = listOfNotNull(cancel(close), current?.let { SheetButton("Off", color = colors.bad) { pick(null) } })
    SheetBody("Weather", buttons, scroll = false) {
        SheetField(
            words, type, "Place", field,
            leading = Icons.Filled.Search,
            trailing = {
                when {
                    found.looking -> Box(Modifier.size(40.dp), Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(18.dp), color = colors.accent, strokeWidth = 2.dp)
                    }
                    words.isNotEmpty() -> IconButton({ type("") }) { Icon(Icons.Filled.Close, "Clear", Modifier.size(18.dp), tint = colors.muted) }
                }
            },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { done() }),
        )
        Column(Modifier.weight(1f, fill = false).padding(top = 12.dp).verticalScroll(rememberScrollState())) {
            when {
                found.unreached -> PlaceNote("Can't reach the server", colors.bad)
                found.places.isNotEmpty() -> SheetRows {
                    found.places.forEachIndexed { i, place ->
                        if (i > 0) SheetDivider()
                        SheetRow(place.name, sub = listOfNotNull(place.area, place.country).joinToString(", ").ifEmpty { null }) { pick(place) }
                    }
                }
                found.none -> PlaceNote("No places", colors.muted)
                words.isBlank() && current != null -> SheetRows { SheetRow(current, chosen = true, onClick = close) }
            }
        }
    }
}

@Composable
private fun PlaceNote(text: String, color: Color) {
    Text(text, Modifier.fillMaxWidth().padding(vertical = 14.dp), style = Type.body, color = color, textAlign = TextAlign.Center)
}

/** A setting picked from a few choices, in a sheet with the one the watch has checked. */
@Composable
private fun PickRow(label: String, current: Int, choices: List<Int>, set: (Int) -> Unit, name: (Int) -> String = ::alertLabel) {
    // Shown as picked at once; the watch's own answer replaces it once the setting is sent.
    var value by remember(current) { mutableIntStateOf(current) }
    var open by remember { mutableStateOf(false) }
    SettingRow(label, onClick = { open = true }) { ChoiceValue(name(value), on = value > 0) }
    if (open) {
        PickSheet(label, choices, value, name, onPick = {
            value = it
            set(it)
        }, onDismiss = { open = false })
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
            AlarmRow(alarm, onClick = { editing = i }, delete = { a.removeAlarm(i) }) { on -> a.alarm(i, alarm.copy(on = on)) }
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
private fun AlarmRow(alarm: WatchAlarm, onClick: () -> Unit, delete: () -> Unit, set: (Boolean) -> Unit) {
    var asking by remember { mutableStateOf(false) }
    SettingRow(alarmTime(alarm), alarmDays(alarm.days), labelColor = if (alarm.on) colors.text else colors.muted, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ asking = true }) { Icon(Icons.Outlined.Delete, "Delete", tint = colors.muted) }
            Toggle(alarm.on, set)
        }
    }
    if (asking) {
        ConfirmSheet(
            "Delete ${alarmTime(alarm)}?", "Delete",
            onAction = {
                asking = false
                delete()
            },
            onDismiss = { asking = false },
            danger = true,
            sub = alarmDays(alarm.days),
        )
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun AlarmDialog(start: WatchAlarm, onSave: (WatchAlarm) -> Unit, onDelete: (() -> Unit)?, onClose: () -> Unit) {
    val context = LocalContext.current
    val time = androidx.compose.material3.rememberTimePickerState(start.hour, start.minute, android.text.format.DateFormat.is24HourFormat(context))
    var days by remember { mutableIntStateOf(start.days) }
    Sheet(onClose) {
        AlarmBody(time, days, { days = it }, onDelete, onClose) { onSave(start.copy(hour = time.hour, minute = time.minute, days = days, on = true)) }
    }
}

/** The alarm's sheet: Alarm (or Add alarm) with Delete at its end for one there already, the editor, Cancel and Save. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun AlarmBody(
    time: androidx.compose.material3.TimePickerState,
    days: Int,
    setDays: (Int) -> Unit,
    onDelete: (() -> Unit)?,
    onClose: () -> Unit,
    onSave: () -> Unit,
) {
    SheetBody(
        if (onDelete != null) "Alarm" else "Add alarm",
        listOf(cancel(onClose), SheetButton("Save", PillTone.MAIN, onClick = onSave)),
        action = onDelete?.let { delete -> { IconButton(delete) { Icon(Icons.Outlined.Delete, "Delete", tint = colors.bad) } } },
    ) { AlarmEditor(time, days, setDays) }
}

/** The alarm being edited: the clock, and a letter a weekday, none picked for once. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AlarmEditor(time: androidx.compose.material3.TimePickerState, days: Int, setDays: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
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
