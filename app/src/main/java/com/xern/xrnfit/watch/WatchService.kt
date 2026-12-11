package com.xern.xrnfit.watch

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.text.format.DateFormat
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.xern.xrnfit.R
import com.xern.xrnfit.data.ageOf
import com.xern.xrnfit.data.Profile
import com.xern.xrnfit.data.Sex
import com.xern.xrnfit.health.HealthData
import com.xern.xrnfit.scale.ScalePrefs
import com.xern.xrnfit.sync.UploadJob
import com.xern.xrnfit.sync.openApp
import com.xern.xrnfit.watch.activity.ActivityFile
import com.xern.xrnfit.watch.activity.Parsed
import com.xern.xrnfit.watch.link.AuthFailed
import com.xern.xrnfit.watch.link.WatchLink
import com.xern.xrnfit.watch.proto.Command
import com.xern.xrnfit.watch.proto.Commands
import com.xern.xrnfit.watch.proto.HeartRateConfig
import com.xern.xrnfit.watch.proto.Spo2Config
import com.xern.xrnfit.watch.proto.StressConfig
import com.xern.xrnfit.watch.proto.WatchAlarm
import com.xern.xrnfit.watch.proto.wantedHeartRate
import com.xern.xrnfit.watch.proto.wantedSpo2
import com.xern.xrnfit.watch.proto.wantedStress
import com.xern.xrnfit.watch.proto.MediaKey
import com.xern.xrnfit.watch.proto.Reports
import com.xern.xrnfit.watch.proto.Type
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.Locale
import java.util.UUID

private const val TAG = "xrnfit-watch"
private const val CHANNEL = "watch"
private const val NOTE = 20
private val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805f9b34fb")

/**
 * Keeps xrnfit connected to the watch, as Gadgetbridge's device service did: a foreground service
 * (Android keeps a Bluetooth conversation going only for one) that reconnects after a drop, sets
 * the watch's clock and the owner's profile on each connect, fetches its activity files on
 * connect, hourly (an alarm, so the phone's deep sleep counts), on unlock and on request, carries
 * notifications and calls both ways, and shows the phone's music on the watch, whose buttons
 * control it.
 */
class WatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null
    private val syncNow = Channel<Unit>(Channel.CONFLATED)
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val backoff = Backoff()

    /** Waiting out [backoff] after a failed or lost connection (not for a permission or a key). */
    @Volatile private var backingOff = false
    private val fetching = Mutex()

    /** When the last fetch round ended, on the clock that counts deep sleep ([hourRang]). */
    @Volatile private var roundEndedAt = 0L

    /** Held through a fetch round: the hourly alarm keeps the phone awake only while its broadcast runs. */
    private val awake by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "xrnfit:round").apply { setReferenceCounted(false) }
    }

    /** Rounds in a row each watch file has failed to come; see [Fetcher]. */
    private val strikes = HashMap<String, Int>()

    /** From when a sleep's record id is its bed minute rather than its hour ([WatchRecords.sleepId]). */
    private val sleepMinutesFrom by lazy { sleepIdsByMinuteFrom(this) }

    /** What the last rounds wrote to Health Connect, so an unchanged minute isn't written and sent again. */
    private val written by lazy { WrittenRecords(sleepMinutesFrom = sleepMinutesFrom) }

    @Volatile private var link: WatchLink? = null
    private var heartRate: HeartRateConfig? = null
    @Volatile private var iconPackage: String? = null
    private val uploading = Mutex()

    /** One settings round at a time: two quick changes on the Watch page would otherwise both add a new alarm. */
    private val settingUp = Mutex()
    private val calls by lazy { CallWatcher(this) }
    private val music by lazy { PhoneMusic(this) }

    /** What this connection's watch was last told about music. */
    @Volatile private var musicSent = MusicSent()
    private val archive by lazy { Archive(File(getExternalFilesDir(null) ?: filesDir, "watch-raw"), File(filesDir, "watch-unwritten.txt")) }
    private val writer by lazy {
        WatchWriter(archive, written, { HealthData(this).write(it) }, { StressQueue(this).add(it) }, { Log.i(TAG, it) })
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED ->
                    if (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, 0) == BluetoothAdapter.STATE_ON) {
                        backoff.reset()
                        wake.trySend(Unit)
                    }
                Intent.ACTION_USER_PRESENT -> {
                    if (System.currentTimeMillis() - WatchPrefs(c).lastSync > UNLOCK_SYNC_MS) syncNow.trySend(Unit)
                    mayBeNear()
                }
                BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_BOND_STATE_CHANGED ->
                    if (intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)?.address == WatchPrefs(c).address) mayBeNear()
                // A Bluetooth write can block; not on the main thread.
                Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED -> link?.let { l -> scope.launch(Dispatchers.IO) { setClock(l) } }
                ACTION_HOUR -> hourRang()
            }
        }
    }

    /**
     * The phone is in use, or the watch's Bluetooth just showed up: while waiting, try now, and from
     * 2 s again. Not while connecting or connected: xrnfit's own connection raises the watch's
     * ACL_CONNECTED too, and resetting then would undo the wait after a link that dropped at once.
     */
    private fun mayBeNear() {
        if (!backingOff && !unpaired) return
        backoff.reset()
        wake.trySend(Unit)
    }

    /** Waiting for the watch to be paired in Android's Bluetooth settings. */
    @Volatile private var unpaired = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(NOTE, note("Connecting to the watch"), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: RuntimeException) {
            // Android 14 refuses a connected-device service without the Nearby devices permission.
            Log.w(TAG, "can't run in the foreground: ${e.javaClass.simpleName}")
            WatchState.update { it.copy(status = WatchNow.Status.WAITING, problem = "Allow xrnfit to use nearby devices") }
            stopSelf()
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SYNC -> {
                syncNow.trySend(Unit)
                // Out of reach, the loop may be waiting up to 15 minutes: Sync tries the watch now.
                if (link == null) {
                    backoff.reset()
                    wake.trySend(Unit)
                }
            }
            ACTION_SETTINGS -> {
                // The phone permission may just have been granted: call alerts start without waiting for a restart.
                calls.start()
                link?.let { l -> scope.launch { runCatching { applySettings(l) } } } ?: wake.trySend(Unit)
            }
        }
        if (loop?.isActive != true) loop = scope.launch { run() }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        runCatching { unregisterReceiver(receiver) }
        disarmHour()
        if (awake.isHeld) awake.release()
        calls.stop()
        link?.close()
        scope.cancel()
        WatchState.update { it.copy(status = if (WatchPrefs(this).ready) WatchNow.Status.WAITING else WatchNow.Status.NOT_SET_UP, syncing = false) }
        super.onDestroy()
    }

    // ---- the connection ---------------------------------------------------------------------------

    /** Once per service, however often [run] is started again. */
    private var prepared = false

    private suspend fun run() {
        if (!prepared) {
            prepared = true
            val filter = IntentFilter().apply {
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(Intent.ACTION_TIMEZONE_CHANGED)
                addAction(Intent.ACTION_TIME_CHANGED)
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                addAction(ACTION_HOUR)
            }
            ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            calls.start()
            scope.launch { WatchState.flow.collect { runCatching { notes().notify(NOTE, note(describe(it))) } } }
        }
        while (scope.isActive) {
            val prefs = WatchPrefs(this)
            val key = prefs.key()
            val address = prefs.address
            if (key == null || address == null) {
                WatchState.update { WatchNow() }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return
            }
            val adapter = getSystemService(BluetoothManager::class.java)?.adapter
            when {
                checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED -> {
                    waiting("Allow xrnfit to use nearby devices")
                    withTimeoutOrNull(LONG_WAIT_MS) { wake.receive() }
                    continue
                }
                adapter == null || !adapter.isEnabled -> {
                    waiting("Bluetooth is off")
                    wake.receive()
                    continue
                }
                // Unpaired, the secure connect fails, or raises a pairing prompt, on every try.
                !paired(adapter, address) -> {
                    waiting(NOT_PAIRED)
                    unpaired = true
                    withTimeoutOrNull(LONG_WAIT_MS) { wake.receive() }
                    unpaired = false
                    continue
                }
            }
            WatchState.update { it.copy(status = WatchNow.Status.CONNECTING, problem = null) }
            var connectedAt = 0L
            try {
                session(adapter.getRemoteDevice(address), key) { connectedAt = SystemClock.elapsedRealtime() }
            } catch (e: AuthFailed) {
                Log.w(TAG, "auth failed: ${e.message}")
                waiting("The watch doesn't accept the auth key")
                withTimeoutOrNull(LONG_WAIT_MS) { wake.receive() }
                continue
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Only the service stopping ends the loop; a timeout inside the session is a dropped link.
                currentCoroutineContext().ensureActive()
                Log.i(TAG, "link ended: ${e.javaClass.simpleName}: ${e.message}")
            } catch (e: Exception) {
                Log.i(TAG, "link ended: ${e.javaClass.simpleName}: ${e.message}")
            }
            if (connectedAt > 0) backoff.linkEnded(SystemClock.elapsedRealtime() - connectedAt)
            waiting(null)
            backingOff = true
            withTimeoutOrNull(backoff.take()) { wake.receive() }
            backingOff = false
        }
    }

    @SuppressLint("MissingPermission") // checked in run() first
    private fun paired(adapter: BluetoothAdapter, address: String): Boolean =
        runCatching { adapter.getRemoteDevice(address).bondState == BluetoothDevice.BOND_BONDED }.getOrDefault(true)

    private fun waiting(problem: String?) =
        WatchState.update { it.copy(status = WatchNow.Status.WAITING, problem = problem, syncing = false) }

    @SuppressLint("MissingPermission") // checked in run()
    private suspend fun session(device: BluetoothDevice, key: ByteArray, onConnected: () -> Unit) {
        val socket = device.createRfcommSocketToServiceRecord(SPP)
        try {
            withContext(Dispatchers.IO) { socket.connect() }
            val l = WatchLink(socket.inputStream, socket.outputStream, scope, log = { Log.i(TAG, it) })
            try {
                val region = Locale.getDefault().language.take(2).uppercase(Locale.ROOT)
                l.open(key, Commands.companionDevice(Build.VERSION.SDK_INT, Build.MODEL, region))
                link = l
                musicSent = MusicSent()
                onConnected()
                setUp(l)
                WatchState.update { it.copy(status = WatchNow.Status.CONNECTED, problem = null) }
                logConnected()
                coroutineScope {
                    val jobs = listOf(
                        launch { l.events.eachKeepingOn({ Log.w(TAG, "event from the watch failed: $it") }) { onEvent(l, it) } },
                        launch { WatchBus.toWatch.collect { forward(l, it) } },
                        launch { pushMusic(l) },
                        launch {
                            fetchRounds(syncNow, SYNC_EVERY_MS) {
                                fetch(l)
                                roundEnded()
                            }
                        },
                        launch {
                            while (true) {
                                delay(BATTERY_EVERY_MS)
                                battery(l)
                            }
                        },
                    )
                    val why = l.closed.await()
                    Log.i(TAG, "link closed: ${why.message}")
                    lostAt = System.currentTimeMillis()
                    jobs.forEach { it.cancel() }
                }
            } finally {
                link = null
                l.close()
                disarmHour()
            }
        } finally {
            runCatching { socket.close() }
        }
    }

    // ---- what happens on a connection --------------------------------------------------------------

    private suspend fun setUp(l: WatchLink) {
        setClock(l)
        runCatching { Reports.deviceInfo(l.request(Commands.deviceInfo()).system) }.getOrNull()?.let { (firmware, model) ->
            Log.i(TAG, "watch: $model, firmware $firmware")
            WatchState.update { it.copy(firmware = firmware) }
        }
        battery(l)
        applySettings(l)
    }

    /** The zone offset the watch's clock was last set with. */
    @Volatile private var clockOffset: java.time.ZoneOffset? = null

    private fun setClock(l: WatchLink) {
        val now = ZonedDateTime.now()
        runCatching { l.send(Commands.clock(now, DateFormat.is24HourFormat(this))) }.onSuccess { clockOffset = now.offset }
    }

    /**
     * The owner's profile, the heart-rate interval, advanced sleep monitoring, the heart-rate alerts,
     * SpO2 and stress measuring, and the alarms, as set in xrnfit.
     */
    private suspend fun applySettings(l: WatchLink) = settingUp.withLock {
        applyProfileAndHeartRate(l)
        runCatching { applySpo2AndStress(l) }.onFailure { Log.i(TAG, "SpO2 and stress settings: ${it.message}") }
        runCatching { applyAlarms(l) }.onFailure { Log.i(TAG, "alarms: ${it.message}") }
    }

    private suspend fun applyProfileAndHeartRate(l: WatchLink) {
        val profile = Profile(this)
        val kg = ScalePrefs(this).lastKg
        if (profile.heightCm in 100..250 && profile.birthYear > 1900 && kg != null) {
            val today = LocalDate.now()
            val age = ageOf(profile.birthYear, profile.birthDate, today) ?: (today.year - profile.birthYear)
            val birthday = profile.birthDate?.let { it.year * 10_000 + it.monthValue * 100 + it.dayOfMonth } ?: (profile.birthYear * 10_000 + 101)
            l.send(Commands.userInfo(profile.heightCm, kg.toFloat(), birthday, profile.sex == Sex.FEMALE, age, profile.stepsGoal))
        }
        val current = runCatching { HeartRateConfig.from(l.request(Commands.heartRateGet()).health) }.getOrNull()
        heartRate = current
        if (current != null) {
            val prefs = WatchPrefs(this)
            val wanted = wantedHeartRate(current, prefs.heartRateEvery, prefs.advancedSleep, prefs.alertHigh, prefs.alertLow)
            if (wanted != current) {
                l.send(Commands.heartRateSet(wanted))
                heartRate = wanted
                val now = System.currentTimeMillis()
                if (wanted.intervalMin != current.intervalMin) {
                    val every = when (val interval = wanted.intervalMin) { null -> "off"; 0 -> "smart"; else -> "$interval min" }
                    runCatching { WatchLog(this).add(WatchEvent(now, WatchEvent.Kind.SETTING, "Heart rate $every", "Set")) }
                }
                if (wanted.sleepDetection != current.sleepDetection) {
                    runCatching { WatchLog(this).add(WatchEvent(now, WatchEvent.Kind.SETTING, "Advanced sleep ${if (wanted.sleepDetection) "on" else "off"}", "Set")) }
                }
                if (wanted.alarmHigh != current.alarmHigh) {
                    runCatching { WatchLog(this).add(WatchEvent(now, WatchEvent.Kind.SETTING, "High alert ${alertText(wanted.alarmHigh)}", "Set")) }
                }
                if (wanted.alarmLow != current.alarmLow) {
                    runCatching { WatchLog(this).add(WatchEvent(now, WatchEvent.Kind.SETTING, "Low alert ${alertText(wanted.alarmLow)}", "Set")) }
                }
            }
        }
        WatchState.update {
            it.copy(
                heartRateEvery = heartRate?.let { hr -> hr.intervalMin ?: -1 },
                advancedSleep = heartRate?.sleepDetection,
                alertHigh = heartRate?.alarmHigh,
                alertLow = heartRate?.alarmLow,
            )
        }
    }

    private fun logSetting(text: String, detail: String = "Set") {
        runCatching { WatchLog(this).add(WatchEvent(System.currentTimeMillis(), WatchEvent.Kind.SETTING, text, detail)) }
    }

    /** SpO2 and stress measuring as picked on the Watch page; each left as the watch has it until picked. */
    private suspend fun applySpo2AndStress(l: WatchLink) {
        val prefs = WatchPrefs(this)
        var spo2 = runCatching { Spo2Config.from(l.request(Commands.spo2Get()).health) }.getOrNull()
        if (spo2 != null) {
            val wanted = wantedSpo2(spo2, prefs.spo2Mode)
            if (wanted != spo2) {
                l.send(Commands.spo2Set(wanted))
                logSetting("SpO₂ ${spo2Text(wanted.mode)}")
                spo2 = wanted
            }
        }
        var stress = runCatching { StressConfig.from(l.request(Commands.stressGet()).health) }.getOrNull()
        if (stress != null) {
            val wanted = wantedStress(stress, prefs.stressAllDay)
            if (wanted != stress) {
                l.send(Commands.stressSet(wanted))
                logSetting("Stress all day ${if (wanted.allDay) "on" else "off"}")
                stress = wanted
            }
        }
        WatchState.update { it.copy(spo2 = spo2, stressAllDay = stress?.allDay) }
    }

    /**
     * The alarms changed on the Watch page, sent as edits, deletions and new alarms ([AlarmPlan.steps]),
     * then read back so the page shows what the watch holds, ids and all. The edits waiting are
     * cleared only when every new alarm was answered; otherwise they stay for the next connection,
     * whose plan leaves out what did reach the watch (a new alarm the watch now has isn't made twice).
     */
    private suspend fun applyAlarms(l: WatchLink) {
        val prefs = WatchPrefs(this)
        var (onWatch, max) = WatchAlarm.list(l.request(Commands.alarmsGet()).schedule) ?: return
        val pending = prefs.alarmEdits
        if (pending != null) {
            val plan = alarmPlan(onWatch, pending, max)
            var answered = true
            plan.steps.forEach { step ->
                when (step) {
                    is AlarmStep.Edit -> {
                        l.send(Commands.alarmEdit(step.alarm))
                        logSetting("Alarm ${alarmTime(step.alarm)}", alarmEditNote(onWatch.firstOrNull { w -> w.id == step.alarm.id }, step.alarm))
                    }
                    is AlarmStep.Delete -> {
                        l.send(Commands.alarmDelete(step.ids))
                        step.ids.forEach { id -> onWatch.firstOrNull { it.id == id }?.let { logSetting("Alarm ${alarmTime(it)}", "Deleted") } }
                    }
                    is AlarmStep.Create -> {
                        // The watch answers 17/1 with the new id; only then is it "Added".
                        if (runCatching { l.request(Commands.alarmCreate(step.alarm)) }.isSuccess) {
                            logSetting("Alarm ${alarmTime(step.alarm)}", "Added")
                        } else {
                            answered = false
                        }
                    }
                }
            }
            if (answered) prefs.sentAlarmEdits(pending)
            if (!plan.isEmpty) {
                WatchAlarm.list(l.request(Commands.alarmsGet()).schedule)?.let { (list, m) ->
                    onWatch = list
                    max = m ?: max
                }
            }
        }
        WatchState.update { it.copy(alarms = onWatch, maxAlarms = max) }
    }

    private suspend fun battery(l: WatchLink) {
        val (level, charging) = runCatching { Reports.battery(l.request(Commands.battery()).system) }.getOrNull() ?: return
        gotBattery(level, charging)
    }

    private fun gotBattery(level: Int, charging: Boolean) {
        WatchState.update { it.copy(battery = level, charging = charging) }
        runCatching { BatteryLog(this).add(BatteryReading(System.currentTimeMillis(), level, charging)) }
    }

    /** When the link last went, so the next connection can say how long the watch was away. */
    private var lostAt = 0L

    private fun logConnected() {
        val now = System.currentTimeMillis()
        val away = if (lostAt > 0) now - lostAt else 0
        val log = WatchLog(this)
        runCatching {
            if (away >= AWAY_WORTH_LOGGING_MS) log.add(WatchEvent(lostAt, WatchEvent.Kind.AWAY, "Out of reach", minutesText(away)))
            else if (lostAt == 0L) log.add(WatchEvent(now, WatchEvent.Kind.CONNECTED, "Connected"))
        }
    }

    private fun minutesText(ms: Long): String = (ms / 60_000).let { if (it < 60) "$it min" else "${it / 60} h ${it % 60} min" }

    private suspend fun onEvent(l: WatchLink, c: Command) {
        when {
            c.type == Type.SYSTEM && c.subtype == Commands.DEVICE_STATE_EVENT -> battery(l)
            c.type == Type.SYSTEM && c.subtype == Commands.BATTERY -> Reports.battery(c.system)?.let { (level, charging) -> gotBattery(level, charging) }
            c.type == Type.NOTIFICATION && c.subtype == Commands.DISMISS ->
                c.notification?.msg(4)?.msgs(1)?.mapNotNull { it.int(1) }?.filter { it != 0 }?.forEach { WatchNotifications.instance?.dismissedOnWatch(it) }
            c.type == Type.NOTIFICATION && c.subtype == Commands.CALL_REJECT -> calls.reject()
            c.type == Type.NOTIFICATION && c.subtype == Commands.CALL_MUTE -> calls.mute()
            c.type == Type.NOTIFICATION && c.subtype == Commands.OPEN_ON_PHONE ->
                c.notification?.msg(2)?.int(1)?.let { WatchNotifications.instance?.openedOnWatch(it) }
            c.type == Type.MUSIC && c.subtype == Commands.MUSIC_GET -> sendMusic(l, asked = true)
            c.type == Type.MUSIC && c.subtype == Commands.MUSIC_KEY -> musicKey(l, c)
            c.type == Type.NOTIFICATION && c.subtype == Commands.ICON_QUERY -> {
                val query = c.notification?.bytes(16) ?: return
                val asked = c.notification?.msg(16)?.string(1) ?: return
                iconPackage = WatchNotifications.instance?.packageFor(asked) ?: return Unit.also { Log.i(TAG, "no icon for $asked") }
                l.send(Commands.iconReply(query))
            }
            c.type == Type.NOTIFICATION && c.subtype == Commands.ICON -> {
                val (status, format, size) = Reports.iconRequest(c.notification) ?: return
                val pkg = iconPackage
                if (status == 0 && pkg != null && size in 1..256) uploadIcon(l, pkg, format, size)
            }
            else -> Log.i(TAG, "from the watch: $c")
        }
    }

    private fun forward(l: WatchLink, item: ToWatch) {
        when (item) {
            is ToWatch.Notify -> {
                l.send(Commands.notify(item.n))
                Log.i(TAG, "to the watch: ${if (item.n.isCall) "call" else "notification"} ${item.n.id} from ${item.n.packageName}")
            }
            is ToWatch.Dismiss -> l.send(Commands.dismiss(item.id, item.packageName, item.key))
        }
    }

    /** The app's icon, drawn at the size the watch asked for, in its pixel format; one upload at a time. */
    private suspend fun uploadIcon(l: WatchLink, pkg: String, format: Int, size: Int) = uploading.withLock {
        val pixels = runCatching {
            val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
            val icon = packageManager.getApplicationIcon(pkg)
            icon.setBounds(0, 0, size, size)
            icon.draw(android.graphics.Canvas(bitmap))
            IntArray(size * size).also { bitmap.getPixels(it, 0, size, 0, 0, size, size) }
        }.getOrNull() ?: return@withLock
        val bytes = IconPixels.encode(pixels, format) ?: return@withLock Unit.also { Log.i(TAG, "icon format $format isn't one xrnfit knows") }
        val (error, resumeAt, chunk) = Reports.uploadAck(l.request(Commands.uploadRequest(Upload.TYPE_NOTIFICATION_ICON, Upload.md5(bytes), bytes.size)))
        if (error != 0) return@withLock Unit.also { Log.i(TAG, "the watch won't take the icon (error $error)") }
        Upload.parts(Upload.TYPE_NOTIFICATION_ICON, bytes, resumeAt, chunk ?: Upload.DEFAULT_CHUNK).forEach(l::sendData)
        Log.i(TAG, "icon for $pkg sent, ${size}x$size format $format")
    }

    // ---- music -------------------------------------------------------------------------------------

    /**
     * What's playing, to the watch: always when it [asked], otherwise only when it changed. Small and
     * never waited on, so it can go in the middle of a fetch: the link writes frames in order.
     */
    private fun sendMusic(l: WatchLink, asked: Boolean) {
        val now = music.now()
        musicSent.offer(now, SystemClock.elapsedRealtime(), asked) { l.send(Commands.music(it)) }
    }

    /** A music button on the watch. A new volume goes straight back; a player's change comes through [pushMusic]. */
    private fun musicKey(l: WatchLink, c: Command) {
        val (code, volume) = Reports.mediaKey(c) ?: return
        val key = MediaKey.of(code) ?: return Unit.also { Log.i(TAG, "music button $code isn't one xrnfit knows") }
        Log.i(TAG, "music button from the watch: ${key.name.lowercase()}")
        music.press(key, volume)
        if (key == MediaKey.VOLUME) sendMusic(l, asked = true)
    }

    /**
     * Tells the watch whenever the phone's music changes, for as long as the link lasts. A new track
     * comes as several callbacks within a moment, so it waits [MUSIC_SETTLE_MS] and sends once; and
     * only a real change goes ([musicChanged]). Nothing here may fail the session.
     */
    private suspend fun pushMusic(l: WatchLink) {
        val changes = Channel<Unit>(Channel.CONFLATED)
        val stop = runCatching { music.listen { changes.trySend(Unit) } }
            .onFailure { Log.w(TAG, "can't follow the phone's music: ${it.javaClass.simpleName}: ${it.message}") }
            .getOrNull() ?: return
        try {
            for (change in changes) {
                delay(MUSIC_SETTLE_MS)
                changes.tryReceive()
                try {
                    sendMusic(l, asked = false)
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    Log.w(TAG, "music to the watch failed: ${e.javaClass.simpleName}: ${e.message}")
                }
            }
        } finally {
            stop()
        }
    }

    /**
     * Parses every archived file again and writes what it gives, once per [ARCHIVE_READ]. 0.5.0 keeps
     * what earlier versions dropped (distance, active energy, blood oxygen, stress). The watch deletes
     * a file once it's acked, so for the days before the update the archive is the only copy. It
     * waits until Health Connect lets xrnfit write every kind, so it isn't used up with half of them
     * refused. Writing a file's records again only replaces them: their client ids are stable.
     */
    private suspend fun readArchiveOnce() {
        val prefs = WatchPrefs(this)
        if (prefs.archiveRead >= ARCHIVE_READ) return
        val health = HealthData(this)
        val allowed = runCatching { health.granted() }.getOrDefault(emptySet())
        if (!allowed.containsAll(HealthData.WRITE_WATCH)) return
        val parsed = archive.all().mapNotNull { f -> runCatching { ActivityFile.parse(f.readBytes()) }.getOrNull() }
        val records = WatchRecords.of(parsed, sleepMinutesFrom = sleepMinutesFrom)
        try {
            health.write(records)
        } catch (e: Exception) {
            Log.w(TAG, "re-reading the archive: Health Connect refused: ${e.javaClass.simpleName}: ${e.message}")
            return
        }
        runCatching { StressQueue(this).add(Extras.stress(parsed)) }
        prefs.archiveRead = ARCHIVE_READ
        Log.i(TAG, "read ${parsed.size} archived files again: ${records.size} records")
    }

    // ---- the hourly round ---------------------------------------------------------------------------

    /** A round ended: the next is an hour away, and the alarm brings it even with the phone asleep. */
    private fun roundEnded() {
        roundEndedAt = SystemClock.elapsedRealtime()
        hourAlarmIn(0, SYNC_EVERY_MS)?.let(::armHour)
    }

    /** The hourly alarm rang: the round if it's due, else the alarm again for the rest of the hour. */
    private fun hourRang() {
        // Away, the round on connecting sets it again; mid-round, the round does.
        if (link == null || fetching.isLocked) return
        val wait = hourAlarmIn(SystemClock.elapsedRealtime() - roundEndedAt, SYNC_EVERY_MS)
        if (wait != null) return armHour(wait)
        // The alarm keeps the phone awake only while this runs: the round takes over from here.
        awake.acquire(ROUND_AWAKE_MS)
        syncNow.trySend(Unit)
    }

    private fun hourIntent(): PendingIntent =
        PendingIntent.getBroadcast(this, 0, Intent(ACTION_HOUR).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Inexact and allowed while idle: no exact-alarm permission, and it still rings in Doze. */
    private fun armHour(inMs: Long) {
        runCatching { getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + inMs, hourIntent()) }
            .onFailure { Log.w(TAG, "can't set the hourly alarm: ${it.javaClass.simpleName}") }
    }

    private fun disarmHour() {
        runCatching { getSystemService(AlarmManager::class.java).cancel(hourIntent()) }
    }

    /** Fetch, archive, parse, write to Health Connect, upload. */
    private suspend fun fetch(l: WatchLink) = fetching.withLock {
        awake.acquire(ROUND_AWAKE_MS)
        // A daylight-saving change sends neither TIME_CHANGED nor TIMEZONE_CHANGED: the hourly round sets the clock.
        if (clockStale(clockOffset, ZonedDateTime.now())) setClock(l)
        readArchiveOnce()
        val prefs = WatchPrefs(this)
        WatchState.update { it.copy(syncing = true) }
        try {
            val round = Fetcher(l, archive, strikes, { Log.i(TAG, it) }).fetchAll()
            val fetched = round.files
            // Files from rounds Health Connect refused are tried again once it would take every kind.
            val retry = runCatching { HealthData(this).granted().containsAll(HealthData.WRITE_WATCH) }.getOrDefault(false)
            val wrote = writer.round(fetched, retry, System.currentTimeMillis())
            val parsed = wrote.parsed.take(fetched.size)
            parsed.filterIsInstance<Parsed.Unsupported>().forEach { Log.w(TAG, "kept but not read: ${it.id?.name}: ${it.why}") }
            val now = System.currentTimeMillis()
            // A round that stopped at a file isn't a sync: "Synced" stays at the last whole one, and unlocking tries again.
            if (!round.cutShort) prefs.lastSync = now
            if (round.skipped.isNotEmpty()) WatchState.update { it.copy(problem = "Bad watch file skipped") }
            archive.prune(now)
            Log.i(TAG, "fetched ${fetched.size} files, ${wrote.records} records" + if (round.cutShort) ", stopped early" else "")
            if (fetched.isNotEmpty()) {
                val night = parsed.any { it is Parsed.Sleep }
                runCatching {
                    WatchLog(this).add(
                        WatchEvent(now, WatchEvent.Kind.SYNCED, if (night) "Synced the night" else "Synced", if (fetched.size == 1) "1 file" else "${fetched.size} files"),
                    )
                }
            }
            UploadJob.now(this)
        } catch (e: IOException) {
            Log.i(TAG, "fetch stopped: ${e.message}")
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Log.i(TAG, "fetch timed out")
        } finally {
            WatchState.update { it.copy(syncing = false) }
            if (awake.isHeld) awake.release()
        }
    }

    // ---- the service's own notification -----------------------------------------------------------

    private fun describe(w: WatchNow): String = when (w.status) {
        WatchNow.Status.CONNECTED -> listOfNotNull("Watch connected", w.battery?.let { "$it%" }).joinToString(" · ")
        WatchNow.Status.CONNECTING -> "Connecting to the watch"
        WatchNow.Status.WAITING -> w.problem ?: "Watch out of reach"
        WatchNow.Status.NOT_SET_UP -> "Watch not set up"
    }

    private fun notes(): NotificationManagerCompat = NotificationManagerCompat.from(this).also {
        it.createNotificationChannel(NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_MIN).setName("Watch connection").build())
    }

    private fun note(text: String): Notification {
        notes()
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openApp(this))
            .build()
    }

    companion object {
        private const val ACTION_SYNC = "com.xern.xrnfit.watch.SYNC"
        private const val ACTION_SETTINGS = "com.xern.xrnfit.watch.SETTINGS"
        private const val ACTION_STOP = "com.xern.xrnfit.watch.STOP"
        private const val ACTION_HOUR = "com.xern.xrnfit.watch.HOUR"
        private const val LONG_WAIT_MS = 30 * 60_000L
        private const val SYNC_EVERY_MS = HOUR_MS

        /** The longest a round keeps the phone awake; the watch's files take seconds. */
        private const val ROUND_AWAKE_MS = 5 * 60_000L
        private const val BATTERY_EVERY_MS = 15 * 60_000L
        private const val UNLOCK_SYNC_MS = 10 * 60_000L
        private const val AWAY_WORTH_LOGGING_MS = 3 * 60_000L
        private const val MUSIC_SETTLE_MS = 300L
        const val NOT_PAIRED = "Watch not paired"

        /** Raised when a version keeps more from the watch's files than the one before it. */
        private const val ARCHIVE_READ = 1

        /** Whether this process has the service; false in one HyperOS started anew after killing the last. */
        @Volatile var running = false
            private set

        /** The watch is set up and xrnfit may talk to it: the service should be running. */
        fun wanted(context: Context): Boolean =
            WatchPrefs(context).ready && context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

        /** False when it wasn't wanted, or Android refused (from the background, without an exemption). */
        private fun send(context: Context, action: String?): Boolean {
            if (!wanted(context)) return false
            return runCatching { context.startForegroundService(Intent(context, WatchService::class.java).setAction(action)) }
                .onFailure { Log.w(TAG, "can't start: ${it.javaClass.simpleName}") }
                .isSuccess
        }

        fun start(context: Context) = send(context, null)

        fun sync(context: Context) = send(context, ACTION_SYNC)

        /** The profile or the heart-rate interval changed: tell the watch. */
        fun settingsChanged(context: Context) = send(context, ACTION_SETTINGS)

        fun stop(context: Context) {
            runCatching { context.startService(Intent(context, WatchService::class.java).setAction(ACTION_STOP)) }
        }
    }
}

/**
 * A connection's fetch rounds: one now, then one after [every], or sooner when [nudges] asks (Sync
 * now, an unlock). A nudge from before a round starts is that round's: Sync now or an unlock while
 * the watch was away would otherwise fetch twice the moment it came back.
 */
internal suspend fun fetchRounds(nudges: ReceiveChannel<Unit>, every: Long, round: suspend () -> Unit): Nothing {
    while (true) {
        nudges.tryReceive()
        round()
        withTimeoutOrNull(every) { nudges.receive() }
    }
}

/** Whether the watch's clock, set with [setWith], is off by a daylight-saving change at [now]. */
internal fun clockStale(setWith: java.time.ZoneOffset?, now: ZonedDateTime): Boolean = setWith != null && setWith != now.offset

/** Starts the watch's service after a reboot or an update of xrnfit. */
class WatchBoot : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) WatchService.start(context)
    }
}

/**
 * Runs [handle] for each item. One that fails, or times out waiting for the watch, is logged and
 * the next one still runs: a cancellation that isn't the collector's own is only a timeout.
 */
internal suspend fun <T> Flow<T>.eachKeepingOn(log: (String) -> Unit, handle: suspend (T) -> Unit) = collect {
    try {
        handle(it)
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        log("${e.javaClass.simpleName}: ${e.message}")
    }
}

/**
 * How long to wait before trying the watch again: doubling from [first] up to [last], and back to
 * [first] when it may be near, or after a link that held for [steady].
 */
internal class Backoff(private val first: Long = 2_000L, private val last: Long = 15 * 60_000L, private val steady: Long = 60_000L) {
    private var next = first

    @Synchronized
    fun take(): Long = next.also { next = minOf(it * 2, last) }

    @Synchronized
    fun reset() {
        next = first
    }

    /**
     * A link that was up for [upMs] has ended. One that held is back to [first]; one the watch
     * dropped at once (at the edge of its range, say) keeps the wait growing, or every try would be
     * a handshake and a sync, 2 s apart, all day.
     */
    @Synchronized
    fun linkEnded(upMs: Long) {
        if (upMs >= steady) next = first
    }
}
