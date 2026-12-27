package com.xern.xrnfit.watch

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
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
import android.hardware.SensorManager
import android.media.AudioManager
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
import com.xern.xrnfit.data.WeatherStore
import com.xern.xrnfit.data.count
import com.xern.xrnfit.data.watchGoal
import com.xern.xrnfit.sync.RemovedSleeps
import com.xern.xrnfit.sync.TodayState
import com.xern.xrnfit.sync.TodayStore
import com.xern.xrnfit.sync.WatchStepsUp
import com.xern.xrnfit.sync.countHere
import com.xern.xrnfit.sync.todaySteps
import com.xern.xrnfit.widget.StepsWidget
import com.xern.xrnfit.ui.medal
import com.xern.xrnfit.ui.paletteOf
import com.xern.xrnfit.widget.drawBitmap
import com.xern.xrnfit.watch.proto.WatchBody
import com.xern.xrnfit.watch.proto.WatchNotification
import com.xern.xrnfit.health.HealthData
import com.xern.xrnfit.scale.ScalePrefs
import com.xern.xrnfit.sync.UploadJob
import com.xern.xrnfit.sync.openApp
import com.xern.xrnfit.watch.activity.ActivityFile
import com.xern.xrnfit.watch.activity.FileId
import com.xern.xrnfit.watch.activity.Parsed
import com.xern.xrnfit.watch.link.AuthFailed
import com.xern.xrnfit.watch.link.LinkClosed
import com.xern.xrnfit.watch.link.WatchLink
import com.xern.xrnfit.watch.proto.Command
import com.xern.xrnfit.watch.proto.Commands
import com.xern.xrnfit.watch.proto.HeartRateConfig
import com.xern.xrnfit.watch.proto.Spo2Config
import com.xern.xrnfit.watch.proto.StressConfig
import com.xern.xrnfit.watch.proto.WatchAlarm
import com.xern.xrnfit.watch.proto.WatchFace
import com.xern.xrnfit.watch.proto.wantedHeartRate
import com.xern.xrnfit.watch.proto.wantedSpo2
import com.xern.xrnfit.watch.proto.wantedStress
import com.xern.xrnfit.watch.proto.MediaKey
import com.xern.xrnfit.watch.proto.Reports
import com.xern.xrnfit.watch.proto.Type
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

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

    /** Held from a reconnect alarm until that try has set the watch up or failed ([RetryWait]). */
    private val retryAwake by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "xrnfit:reconnect").apply { setReferenceCounted(false) }
    }

    /** The waits between tries, which an alarm ends even with the phone asleep. */
    private val retry by lazy {
        RetryWait(
            wake,
            object : RetryWait.Alarm {
                override fun set(inMs: Long) {
                    runCatching { getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + inMs, retryIntent()) }
                        .onFailure { Log.w(TAG, "can't set the reconnect alarm: ${it.javaClass.simpleName}") }
                }

                override fun cancel() {
                    runCatching { getSystemService(AlarmManager::class.java).cancel(retryIntent()) }
                        .onFailure { Log.w(TAG, "can't take back the reconnect alarm: ${it.javaClass.simpleName}") }
                }
            },
            object : RetryWait.Awake {
                override fun hold(ms: Long) = retryAwake.acquire(ms)

                override fun release() {
                    if (retryAwake.isHeld) retryAwake.release()
                }
            },
        )
    }

    /** Held through one look at the steps ([lookAtSteps]). */
    private val stepAwake by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "xrnfit:steps").apply { setReferenceCounted(false) }
    }

    /** The waits between looks during a walk; their alarm is set only then ([followWalks]). */
    private val stepWait by lazy {
        RetryWait(
            Channel(Channel.CONFLATED),
            object : RetryWait.Alarm {
                override fun set(inMs: Long) {
                    runCatching { getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + inMs, stepsIntent()) }
                        .onFailure { Log.w(TAG, "can't set the steps alarm: ${it.javaClass.simpleName}") }
                }

                override fun cancel() {
                    runCatching { getSystemService(AlarmManager::class.java).cancel(stepsIntent()) }
                        .onFailure { Log.w(TAG, "can't take back the steps alarm: ${it.javaClass.simpleName}") }
                }
            },
            object : RetryWait.Awake {
                override fun hold(ms: Long) = stepAwake.acquire(ms)

                override fun release() {
                    if (stepAwake.isHeld) stepAwake.release()
                }
            },
            alarmFrom = 0L,
            awakeMs = StepsSooner.AWAKE_MS,
        )
    }

    /** Held through each of "Get up"'s looks ([followSitting]). */
    private val getUpAwake by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "xrnfit:getup").apply { setReferenceCounted(false) }
    }

    /** Ends "Get up"'s wait early: the setting or the clock changed, or a round brought minutes. */
    private val getUpWake = Channel<Unit>(Channel.CONFLATED)

    private val getUpWait by lazy {
        RetryWait(
            getUpWake,
            object : RetryWait.Alarm {
                override fun set(inMs: Long) {
                    runCatching { getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + inMs, getUpIntent()) }
                        .onFailure { Log.w(TAG, "can't set the get-up alarm: ${it.javaClass.simpleName}") }
                }

                override fun cancel() {
                    runCatching { getSystemService(AlarmManager::class.java).cancel(getUpIntent()) }
                        .onFailure { Log.w(TAG, "can't take back the get-up alarm: ${it.javaClass.simpleName}") }
                }
            },
            object : RetryWait.Awake {
                override fun hold(ms: Long) = getUpAwake.acquire(ms)

                override fun release() {
                    if (getUpAwake.isHeld) getUpAwake.release()
                }
            },
            alarmFrom = 0L,
        )
    }

    /** What "Get up" knows, kept from link to link; the last buzz over restarts too. */
    private val sitting = AtomicReference<Sitting>()

    /** What the watch's minutes said after the last round. */
    @Volatile private var watchSeen: WatchSeen? = null

    /** The buzz still showing on the watch, by its time; 0 when none is. */
    private val getUpShown = AtomicLong()

    /** Held while a face goes on the watch, a few minutes with the screen likely off. */
    private val faceAwake by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "xrnfit:face").apply { setReferenceCounted(false) }
    }

    /** Rounds in a row each watch file has failed to come; see [Fetcher]. */
    private val strikes = HashMap<String, Int>()

    /** From when a sleep's record id is its bed minute rather than its hour ([WatchRecords.sleepId]). */
    private val sleepMinutesFrom by lazy { sleepIdsByMinuteFrom(this) }

    /** What the last rounds wrote to Health Connect, so an unchanged minute isn't written and sent again. */
    private val written by lazy { WrittenRecords(sleepMinutesFrom = sleepMinutesFrom) { removedSleeps.settled(System.currentTimeMillis()) } }
    private val removedSleeps by lazy { RemovedSleeps(this) }

    @Volatile private var link: WatchLink? = null

    /** The requests the watch answers, kept from link to link ([WatchLink.request]). */
    private val answeredKinds: MutableSet<Int> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private var heartRate: HeartRateConfig? = null
    @Volatile private var iconPackage: String? = null
    private val uploading = Mutex()

    /** One settings round at a time: two quick changes on the Watch page would otherwise both add a new alarm. */
    private val settingUp = Mutex()
    private val calls by lazy { CallWatcher(this) }
    private val music by lazy { PhoneMusic(this) }

    private val ringer by lazy { AlarmRinger(this, foundIntent()) }

    /** Keeps the phone awake through the ring, so its minute ends it on time. */
    private val findAwake by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "xrnfit:find").apply { setReferenceCounted(false) }
    }
    private val findPhone by lazy {
        val awake = object : FindPhone.Ringer {
            override fun start() {
                findAwake.acquire(FindPhone.RING_MS + 5_000)
                ringer.start()
            }

            override fun stop() {
                ringer.stop()
                if (findAwake.isHeld) findAwake.release()
            }
        }
        FindPhone(scope, awake) { WatchBus.post(ToWatch.PhoneFound) }
    }

    private val findWatch = FindWatch { on -> WatchState.update { it.copy(finding = on) } }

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
                    // In hand, and likely looked at beside the watch: the count now rather than at the next walk.
                    if (link != null) scope.launch { lookAtSteps() }
                    mayBeNear()
                }
                BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_BOND_STATE_CHANGED ->
                    if (intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)?.address == WatchPrefs(c).address) mayBeNear()
                // A Bluetooth write can block; not on the main thread.
                Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED -> {
                    link?.let { l -> scope.launch(Dispatchers.IO) { setClock(l) } }
                    getUpWake.trySend(Unit)
                }
                ACTION_HOUR -> hourRang()
                ACTION_RETRY -> retry.rang()
                ACTION_STEPS -> stepWait.rang()
                ACTION_GET_UP -> getUpWait.rang()
                ACTION_FOUND -> findPhone.stop(byWatch = false)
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
        // Awake until the set-up ends: a broadcast or a presence callback keeps the phone up only while it runs.
        retry.rang()
    }

    /** Waiting for the watch to be paired in Android's Bluetooth settings. */
    @Volatile private var unpaired = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        val buzzed = WatchPrefs(this).getUpBuzzed
        sitting.set(Sitting(startedAt = System.currentTimeMillis(), buzzedAt = buzzed))
        getUpShown.set(buzzed)
        ringer.volumeBack()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(NOTE, note(startNoteText(WatchState.flow.value, WatchPrefs(this).ready)), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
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
            // The watch's association says it's near (DevicePresence): a link waiting for it tries now.
            ACTION_NEAR -> mayBeNear()
            ACTION_SETTINGS -> {
                // The phone permission may just have been granted: call alerts start without waiting for a restart.
                calls.start()
                getUpWake.trySend(Unit)
                link?.let { l -> retrySettings(l, from = 1) } ?: wake.trySend(Unit)
            }
        }
        if (loop?.isActive != true) loop = scope.launch { run() }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        // Registered only once run() began.
        runCatching { unregisterReceiver(receiver) }.onFailure { Log.d(TAG, "nothing to unregister: ${it.javaClass.simpleName}") }
        disarmHour()
        retry.settled()
        if (awake.isHeld) awake.release()
        calls.stop()
        findPhone.stop(byWatch = true)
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
                addAction(ACTION_RETRY)
                addAction(ACTION_STEPS)
                addAction(ACTION_GET_UP)
                addAction(ACTION_FOUND)
            }
            ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            // The watch's own count read before the app was last stopped, for the Watch page until the next read.
            val kept = runCatching { TodayStore(this).load().watch }.getOrNull()
            WatchState.update { it.copy(watchSteps = it.watchSteps ?: kept) }
            calls.start()
            scope.launch {
                noteTexts(WatchState.flow).collect { text ->
                    runCatching { notes.notify(NOTE, note(text)) }.onFailure { Log.w(TAG, "can't show the link's state: ${it.javaClass.simpleName}") }
                }
            }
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
                    retry.wait(LONG_WAIT_MS)
                    continue
                }
                adapter == null || !adapter.isEnabled -> {
                    waiting("Bluetooth is off")
                    retry.wait(null)
                    continue
                }
                // Unpaired, the secure connect fails, or raises a pairing prompt, on every try.
                !paired(adapter, address) -> {
                    waiting(NOT_PAIRED)
                    unpaired = true
                    retry.wait(LONG_WAIT_MS)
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
                retry.wait(LONG_WAIT_MS)
                continue
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Only the service stopping ends the loop; a timeout inside the session is a dropped link.
                currentCoroutineContext().ensureActive()
                Log.i(TAG, "link ended: ${e.javaClass.simpleName}: ${e.message}")
            } catch (e: IOException) {
                Log.i(TAG, "link ended: ${e.javaClass.simpleName}: ${e.message}")
            } catch (e: Exception) {
                // Not the link's own failing: where it came from, for the next one.
                Log.w(TAG, "link ended: ${e.javaClass.simpleName}: ${e.message}", e)
            }
            if (connectedAt > 0) backoff.linkEnded(SystemClock.elapsedRealtime() - connectedAt)
            waiting(null)
            backingOff = true
            retry.wait(backoff.take())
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
            val l = WatchLink(socket.inputStream, socket.outputStream, scope, log = { Log.i(TAG, it) }, answered = answeredKinds)
            val notes = SentNotes(l::delivered)
            try {
                val region = Locale.getDefault().language.take(2).uppercase(Locale.ROOT)
                l.open(key, Commands.companionDevice(Build.VERSION.SDK_INT, Build.MODEL, region))
                link = l
                musicSent = MusicSent()
                onConnected()
                setClock(l)
                findWatch.linked(l::send)
                coroutineScope {
                    // Gadgetbridge counts a Xiaomi watch ready once auth succeeds (XiaomiAuthService sets
                    // INITIALIZED, then onAuthSuccess sets the clock and asks the rest without waiting for
                    // answers), so notifications and the call that waited go now, ahead of the set-up's
                    // requests. The watch's own messages are heard from here too: the events flow keeps
                    // none for later, so those it sent during the set-up were lost. Both subscribe before
                    // anything else runs.
                    val faceNudges = Channel<Unit>(Channel.CONFLATED)
                    val jobs = mutableListOf(
                        launch(start = CoroutineStart.UNDISPATCHED) {
                            l.events.eachKeepingOn({ Log.w(TAG, "event from the watch failed: $it") }) { onEvent(l, it, faceNudges) }
                        },
                        launch(start = CoroutineStart.UNDISPATCHED) { WatchBus.toWatch.collect { forward(l, it, notes) } },
                        launch {
                            keepFacesListed(faceNudges, FACE_RELIST_MS, { facesListedOn === l }, FACE_SETTLE_MS, { Log.i(TAG, "faces: ${it.message}") }) {
                                settingUp.withLock {
                                    listFaces(l)
                                    dropUnfinishedFace(l, settled = true)
                                }
                            }
                        },
                    )
                    setUp(l)
                    retry.settled()
                    WatchState.update { it.copy(status = WatchNow.Status.CONNECTED, problem = null) }
                    logConnected()
                    jobs += launch { pushMusic(l) }
                    val rounds = MutableStateFlow(0)
                    jobs += launch {
                        fetchRounds(syncNow, { roundEveryMs }) {
                            // The battery's own wait stops while the phone sleeps; the round's alarm doesn't.
                            if (!hold.on && SystemClock.elapsedRealtime() - batteryAt > BATTERY_EVERY_MS) battery(l)
                            fetch(l)
                            roundEnded()
                            // With the watch's new minutes in, without waiting for the hub to say so.
                            launch { lookAtSteps(afterRound = true) }
                            getUpWake.trySend(Unit)
                            rounds.value++
                        }
                    }
                    jobs += launch {
                        // The round on connecting has the minutes since the last link.
                        rounds.first { it > 0 }
                        try {
                            followSitting(
                                getUpHands(l, rounds),
                                { sitting.get() },
                                {
                                    if (it.buzzedAt != sitting.get().buzzedAt) WatchPrefs(this@WatchService).getUpBuzzed = it.buzzedAt
                                    sitting.set(it)
                                },
                            )
                        } finally {
                            getUpWait.settled()
                        }
                    }
                    jobs += launch {
                        val sensors = getSystemService(SensorManager::class.java)
                        try {
                            followWalks(
                                moved = {
                                    stepWait.settled()
                                    awaitMotion(sensors) { stepAwake.acquire(StepsSooner.AWAKE_MS) }
                                },
                                pause = { stepWait.wait(it) },
                                rest = {
                                    stepWait.settled()
                                    delay(it)
                                },
                                look = { lookAtSteps() },
                            )
                        } finally {
                            stepWait.settled()
                        }
                    }
                    jobs += launch {
                        while (true) {
                            delay(BATTERY_EVERY_MS)
                            if (!hold.on) battery(l)
                        }
                    }
                    val why = l.closed.await()
                    Log.i(TAG, "link closed: ${why.message}")
                    WatchBus.linkEnded()
                    lostAt = System.currentTimeMillis()
                    showingAtLoss = WatchState.flow.value.faces?.firstOrNull { it.active && it.canDelete }?.id
                    jobs.forEach { it.cancel() }
                }
            } finally {
                WatchBus.linkEnded()
                findWatch.linkEnded()
                settingsJob?.cancel()
                link = null
                l.close()
                // Sent as the link was dying, and never acknowledged: they go with the next.
                notes.undelivered().forEach(WatchBus::putBack)
                disarmHour()
            }
        } finally {
            runCatching { socket.close() }.onFailure { Log.d(TAG, "the socket went already: ${it.javaClass.simpleName}") }
        }
    }

    // ---- what happens on a connection --------------------------------------------------------------

    /** After the clock, which goes first thing ([session]). */
    private suspend fun setUp(l: WatchLink) {
        runCatching { Reports.deviceInfo(l.request(Commands.deviceInfo()).system) }.getOrNull()?.let { (firmware, model) ->
            Log.i(TAG, "watch: $model, firmware $firmware")
            WatchState.update { it.copy(firmware = firmware) }
        }
        battery(l)
        // The first round before the link counts as connected, as ever; its retries after.
        try {
            applySettings(l)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            settingsFailed(e, 1)
            retrySettings(l, from = 2)
        }
    }

    /** Retries of the settings on the link they were for; a new round replaces them. */
    @Volatile private var settingsJob: Job? = null

    /** The settings to the watch from try [from], again while parts of them fail, for as long as [l] lasts ([retrying]). */
    private fun retrySettings(l: WatchLink, from: Int) {
        settingsJob?.cancel()
        settingsJob = scope.launch {
            retrying(SETTINGS_RETRY_MS, { !l.closed.isCompleted }, ::settingsFailed, from) { applySettings(l) }
        }
    }

    /** A settings round that failed, in the Watch page's log: "Alarms · Failed · 1 of 4". */
    private fun settingsFailed(e: Throwable, tried: Int) {
        val tries = SETTINGS_RETRY_MS.size + 1
        Log.i(TAG, "settings, try $tried of $tries: ${e.javaClass.simpleName}: ${e.message}")
        val parts = (e as? SettingsFailed)?.parts ?: listOf("Settings")
        parts.forEach { logSetting(it, "Failed · $tried of $tries") }
    }

    /** The zone offset the watch's clock was last set with. */
    @Volatile private var clockOffset: java.time.ZoneOffset? = null

    private fun setClock(l: WatchLink) {
        val now = ZonedDateTime.now()
        runCatching { l.send(Commands.clock(now, DateFormat.is24HourFormat(this))) }.onSuccess { clockOffset = now.offset }
    }

    /**
     * The owner's profile, the heart-rate interval, advanced sleep monitoring, the heart-rate alerts,
     * SpO2 and stress measuring, and the alarms, as set in xrnfit; the faces for the Watch page. SpO2,
     * stress, the alarms and the faces only when something waits for them ([settingsReads]).
     */
    private suspend fun applySettings(l: WatchLink) = settingUp.withLock {
        val failed = mutableListOf<String>()
        if (!applyProfileAndHeartRate(l)) failed += "Heart rate"
        val prefs = WatchPrefs(this)
        val now = WatchState.flow.value
        val reads = settingsReads(
            pageOpen = WatchBus.pageOpen,
            measuringPending = prefs.measuringPending,
            measuringKnown = now.spo2 != null || now.stressAllDay != null,
            alarmEdits = prefs.alarmEdits != null || prefs.lentAlarms.waits(System.currentTimeMillis(), java.time.ZoneId.systemDefault()),
            alarmsKnown = now.alarms != null,
            unfinishedFace = prefs.unfinishedFace != null,
            menuKnown = now.menu != null,
            menuSilent = menuAsks.silent,
        )
        failed += readWatchSettings(l, reads)
        if (failed.isNotEmpty()) throw SettingsFailed(failed)
    }

    /**
     * SpO2 and stress measuring, the alarms and the faces, as [reads] asks; under [settingUp]. Says
     * which parts failed with a change of the owner's waiting for them; a read that failed with
     * nothing waiting is only logged, since some watches never answer some of these.
     */
    private suspend fun readWatchSettings(l: WatchLink, reads: SettingsReads): List<String> {
        val prefs = WatchPrefs(this)
        val failed = mutableListOf<String>()
        if (reads.measuring) {
            runCatching { applySpo2AndStress(l) }.onFailure { Log.i(TAG, "SpO2 and stress settings: ${it.message}") }
            if (prefs.measuringPending) failed += "SpO₂ and stress"
        }
        if (reads.alarms) {
            val done = runCatching { applyAlarms(l) }.onFailure { Log.i(TAG, "alarms: ${it.message}") }
            if (prefs.alarmEdits != null || done.isFailure && prefs.lentAlarms.times.isNotEmpty()) failed += "Alarms"
        }
        if (reads.faces) {
            val listed = runCatching { listFaces(l) }.onFailure { Log.i(TAG, "faces: ${it.message}") }
            runCatching { dropUnfinishedFace(l, settled = false) }.onFailure { Log.i(TAG, "unfinished face: ${it.message}") }
            if (listed.isFailure && prefs.unfinishedFace != null) failed += "Faces"
        }
        // Nothing waits on the menu: a watch that doesn't list it is only logged.
        if (reads.menu) runCatching { readMenu(l) }.onFailure { Log.i(TAG, "menu: ${it.javaClass.simpleName}: ${it.message}") }
        return failed
    }

    private val menuAsks = MenuAsks()

    /**
     * The watch's own menu (2/29), for the Watch page; under [settingUp]. A watch that doesn't answer
     * is asked once a connection ([MenuAsks]), and the menu stays as it was (null, if never listed).
     */
    private suspend fun readMenu(l: WatchLink): List<MenuItem>? {
        if (!menuAsks.mayAsk(l)) return null
        val items = try {
            Reports.menu(l.request(Commands.menuGet(), MENU_MS).system)?.takeIf { it.isNotEmpty() }
        } catch (e: LinkClosed) {
            // The link itself went: that says nothing of the menu.
            if (l.closed.isCompleted) throw e
            null
        }
        if (items == null) {
            menuAsks.unanswered(l)
            Log.i(TAG, "menu: the watch didn't list it")
            return null
        }
        menuAsks.answered()
        val shown = items.filter { it.shown }
        Log.i(TAG, "menu: ${items.size} entries, ${shown.count { !it.more }} shown, ${shown.count { it.more }} in More, ${items.size - shown.size} hidden")
        WatchState.update { it.copy(menu = items) }
        return items
    }

    /**
     * The watch's own menu as the Watch page arranged it ([ToWatch.Menu]): 2/30 laid out as
     * Gadgetbridge sends it ([menuForWatch]), then the menu read back, so the page shows what the
     * watch took. Only a list of the very entries the watch listed, its Settings shown
     * ([menuRefusal]); any other is let go with a line in the log.
     */
    private suspend fun setMenu(l: WatchLink, wanted: List<MenuItem>) = settingUp.withLock {
        val listed = WatchState.flow.value.menu
        menuRefusal(listed, wanted)?.let { why -> return@withLock Unit.also { Log.i(TAG, "menu: not sent, $why") } }
        val items = menuForWatch(listed!!, wanted)
        if (menuTook(items, listed)) return@withLock Unit.also { Log.i(TAG, "menu: as the watch has it already") }
        l.send(Commands.menuSet(items))
        Log.i(TAG, "menu: sent, ${items.count { it.shown }} of ${items.size} shown")
        // It answered for the list it has: asked again whatever a link before said.
        menuAsks.answered()
        val back = readMenu(l)
        logSetting("Menu", if (back == null) "Sent" else if (menuTook(items, back)) "Set" else "Not taken")
    }

    /**
     * A face whose upload a dropped link cut short: the watch may keep the half it got, which
     * restarts it when picked (Gadgetbridge PR 7456), so it goes before anyone can pick it.
     */
    private suspend fun dropUnfinishedFace(l: WatchLink, settled: Boolean) {
        val prefs = WatchPrefs(this)
        val id = prefs.unfinishedFace ?: return
        val face = WatchState.flow.value.faces?.firstOrNull { it.id == id }
        when (unfinishedFace(face, settled)) {
            Unfinished.DELETE -> {
                l.request(Commands.faceDelete(id))
                logSetting("Face ${face?.name ?: id}", "Deleted")
                listFaces(l)
                prefs.unfinishedFace = null
            }
            Unfinished.FORGET -> prefs.unfinishedFace = null
            Unfinished.KEEP -> Unit
        }
    }

    /** What waits while a face's parts go to the watch ([FaceHold]). */
    private val hold = FaceHold()

    /** A face is on its way: one at a time. */
    private val faceGoing = java.util.concurrent.atomic.AtomicBoolean()

    /** The face the watch had no room for, until the owner picks one to take off ([ToWatch.MakeRoom]). */
    @Volatile private var roomFor: ToWatch.AddFace? = null

    /**
     * Puts the face in [item] on the watch ([putFace]), only one built for it ([FaceFile.problem]),
     * one at a time: another asked for while one goes is let go (the Watch page offers none then).
     * The face shows as waiting at once, while a fetch or a settings round finishes ahead of it.
     */
    private fun startFace(l: WatchLink, item: ToWatch.AddFace) {
        val face = FaceFile.read(item.bytes)?.takeIf { it.problem == null } ?: return
        if (!faceGoing.compareAndSet(false, true)) return Unit.also { Log.i(TAG, "a face is on its way already") }
        val name = face.name.ifEmpty { face.id }
        WatchState.update { it.copy(faceUpload = FaceUpload(name, 0, 0, face.id)) }
        scope.launch {
            var result = FacePutResult(FaceOutcome.DROPPED)
            try {
                result = settingUp.withLock {
                    faceAwake.acquire(FACE_AWAKE_MS)
                    try {
                        putFace(faceWatch(l, name), face, item.bytes, item.ask, WatchState.flow.value.faces.orEmpty())
                    } finally {
                        if (faceAwake.isHeld) faceAwake.release()
                    }
                }
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                Log.i(TAG, "putting a face on: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                faceEnded(item, name, face.id, result)
                faceGoing.set(false)
            }
        }
    }

    /** How the face went, for the Watch page and its log; a face the watch had no room for waits for [ToWatch.MakeRoom]. */
    private fun faceEnded(item: ToWatch.AddFace, name: String, id: String, r: FacePutResult) {
        roomFor = item.takeIf { r.outcome == FaceOutcome.FULL }
        if (r.outcome == FaceOutcome.SHOWN || r.outcome == FaceOutcome.ADDED) {
            WatchState.update { it.copy(faceUpload = null) }
            return
        }
        WatchState.update { now ->
            val was = now.faceUpload?.takeIf { it.id == id }
            now.copy(faceUpload = FaceUpload(name, was?.sent ?: 0, was?.total ?: 0, id, r.outcome, r.code))
        }
        val code = r.code?.let { " · $it" }.orEmpty()
        when (r.outcome) {
            FaceOutcome.FULL -> logSetting("Face $name", "Full$code")
            FaceOutcome.REFUSED -> logSetting("Face $name", "Refused$code")
            FaceOutcome.DROPPED -> logSetting("Face $name", "Failed")
            FaceOutcome.MISSING -> logSetting("Face $name", "Not listed")
            else -> Unit
        }
    }

    /** The watch as [putFace] works it, over [l]. */
    private fun faceWatch(l: WatchLink, name: String) = object : FaceWatch {
        override suspend fun list(): List<WatchFace>? = listFaces(l)

        override suspend fun show(id: String) {
            val shown = faceName(id)
            Log.i(TAG, "face: showing $id")
            val answer = l.request(Commands.faceSet(id))
            Log.i(TAG, "face: show $id answered ${answer.status}")
            logSetting("Face $shown")
        }

        override suspend fun delete(id: String) {
            val gone = faceName(id)
            Log.i(TAG, "face: deleting $id")
            val answer = l.request(Commands.faceDelete(id))
            Log.i(TAG, "face: delete $id answered ${answer.status}")
            logSetting("Face $gone", "Deleted")
        }

        override suspend fun upload(face: FaceFile, bytes: ByteArray) = uploadFace(l, face, bytes, name)

        override suspend fun settle() = delay(FACE_SETTLE_MS)
    }

    private fun faceName(id: String): String = WatchState.flow.value.faces?.firstOrNull { it.id == id }?.name ?: id

    /**
     * The upload itself ([FaceInstall]), with nothing else going to the watch: icon uploads and the
     * file fetch wait on their locks, notifications and medals are held ([FaceHold]) and go after,
     * and the battery and music reads skip a turn. It takes a second or so a part. The face counts as
     * unfinished until its last part is acked ([dropUnfinishedFace]).
     */
    private suspend fun uploadFace(l: WatchLink, face: FaceFile, bytes: ByteArray, name: String) {
        val prefs = WatchPrefs(this)
        uploading.withLock {
            fetching.withLock {
                // Stopped now: nothing can be sent to stop it while the face goes.
                findWatch.set(false, l::send)
                hold.start()
                try {
                    prefs.unfinishedFace = face.id
                    Log.i(TAG, "face: sending ${face.id}, ${bytes.size} bytes")
                    FaceInstall.run(l, face, bytes) { sent, total -> WatchState.update { it.copy(faceUpload = FaceUpload(name, sent, total, face.id)) } }
                    Log.i(TAG, "face: ${face.id} sent whole")
                    prefs.unfinishedFace = null
                    logSetting("Face $name", "Added")
                } catch (e: FaceInstall.Refused) {
                    prefs.unfinishedFace = null
                    throw e
                } finally {
                    hold.end().forEach(WatchBus::post)
                    runCatching { sendMusic(l, asked = false) }.onFailure { Log.i(TAG, "music after a face: ${it.message}") }
                }
            }
        }
    }

    /** The link the faces were last listed over. */
    @Volatile private var facesListedOn: WatchLink? = null

    /** The faces on the watch, for the Watch page; null when the watch's answer held no list. */
    private suspend fun listFaces(l: WatchLink): List<WatchFace>? {
        val faces = WatchFace.list(l.request(Commands.faces()).watchface) ?: return null
        Log.i(TAG, "faces: " + faces.joinToString { it.id + (if (it.active) "*" else "") + (if (it.canDelete) "" else "(built in)") })
        facesListedOn = l
        WatchState.update { it.copy(faces = faces) }
        return faces
    }

    /**
     * A face picked or deleted on the Watch page, then the list again. Only a face the watch listed;
     * a delete only of one that may go ([WatchFace.deletable]), so the face showing and the built-in
     * ones stay whatever the page asked.
     */
    private suspend fun changeFace(l: WatchLink, change: ToWatch.Face) = settingUp.withLock {
        val face = WatchState.flow.value.faces?.firstOrNull { it.id == change.id } ?: return@withLock
        when {
            change.delete && face.deletable -> {
                Log.i(TAG, "face: deleting ${face.id} from the Watch page")
                Log.i(TAG, "face: delete ${face.id} answered ${l.request(Commands.faceDelete(face.id)).status}")
                logSetting("Face ${face.name}", "Deleted")
            }
            !change.delete && !face.active -> {
                putBackAt.remove(face.id)
                Log.i(TAG, "face: showing ${face.id} from the Watch page")
                Log.i(TAG, "face: show ${face.id} answered ${l.request(Commands.faceSet(face.id)).status}")
                logSetting("Face ${face.name}")
            }
            else -> return@withLock
        }
        listFaces(l)
    }

    /** The steps goal last given to the watch on this connection; null before the first. */
    @Volatile private var goalOnWatch: Int? = null

    /** The calorie goal last given to the watch ([Profile.energyGoalNow]); null before the first. */
    @Volatile private var energyOnWatch: Int? = null

    /**
     * The owner's profile with [goal] as its steps goal and [energy] as its calorie goal, or null
     * while the profile lacks a height, birth year or weight.
     */
    private fun userInfo(goal: Int, energy: Int): ByteArray? {
        val profile = Profile(this)
        val kg = ScalePrefs(this).lastKg
        if (profile.heightCm !in 100..250 || profile.birthYear <= 1900 || kg == null) return null
        val today = LocalDate.now()
        val age = ageOf(profile.birthYear, profile.birthDate, today) ?: (today.year - profile.birthYear)
        val birthday = profile.birthDate?.let { it.year * 10_000 + it.monthValue * 100 + it.dayOfMonth } ?: (profile.birthYear * 10_000 + 101)
        return Commands.userInfo(profile.heightCm, kg.toFloat(), birthday, profile.sex == Sex.FEMALE, age, goal, energy)
    }

    /** The goal the watch should count toward with [steps] walked today ([watchGoal]). */
    private fun goalFor(steps: Double?): Int = watchGoal(steps, Profile(this).stepsGoal, WatchPrefs(this).nextColourGoal)

    /**
     * Today's steps changed (or a day began): the watch's goal moves to the next colour's, so its own
     * step ring counts toward it and its goal buzz comes at each colour. Only a goal that changed is
     * sent. The faces' count goes with the weather. Both go by [steps] but never fewer than the
     * watch's own count today ([todaySteps]), whoever sent them.
     */
    private suspend fun applyGoal(l: WatchLink, steps: Double?) = settingUp.withLock {
        val day = LocalDate.now()
        val kept = TodayStore(this).load()
        val today = todaySteps(steps, kept.watch, day)
        // The faces have had the phone's latest count: an older answer of the hub's doesn't take it back.
        runCatching { applyWeather(l, todaySteps(today, kept.local, day)) }.onFailure { Log.i(TAG, "weather: ${it.message}") }
        val goal = goalFor(today)
        val energy = Profile(this).energyGoalNow
        if (goal == goalOnWatch && energy == energyOnWatch) return@withLock
        val info = userInfo(goal, energy) ?: return@withLock
        l.send(info)
        logGoals(goal, energy)
    }

    /** Logs the goals just given to the watch that differ from those before, and keeps them. */
    private fun logGoals(goal: Int, energy: Int) {
        if (goalOnWatch != null && goalOnWatch != goal) logSetting("Goal ${count(goal.toDouble())}")
        if (energyOnWatch != null && energyOnWatch != energy) logSetting("Calories goal ${count(energy.toDouble())} kcal")
        goalOnWatch = goal
        energyOnWatch = energy
    }

    private val weatherSent = WeatherSent()

    /**
     * The weather the hub last gave to the watch, with xrnfit's count for the day for its faces
     * ([WatchWeather], [FaceSteps]); only what is due, or [everything] when the watch asked for it.
     */
    private suspend fun applyWeather(l: WatchLink, steps: Double?, everything: Boolean = false) {
        val at = ZonedDateTime.now()
        val plan = WatchWeather.plan(WeatherStore(this).load(), at, FaceSteps.of(steps))
        val nowMs = SystemClock.elapsedRealtime()
        val due = weatherSent.due(l, plan, nowMs, everything)
        if (!due.any) return
        if (due.celsius) l.send(Commands.weatherCelsius())
        if (due.place) {
            l.send(Commands.weatherPlace(plan.code, plan.name))
            // A watch with room for one place says so (status 1); the place above stands all the same.
            val places = runCatching { l.request(Commands.weatherPlaces(plan.code, plan.name), PLACES_MS).status }.getOrNull()
            if (plan.name != placeLogged) {
                placeLogged = plan.name
                logSetting("Weather ${plan.name}", if (places == 1) "Set · 1" else "Set")
            }
        }
        Log.i(TAG, "weather: sending" + (if (due.place) " place" else "") + (if (due.now) " now" else "") + (if (due.forecast) " forecast" else "") + ", steps ${FaceSteps.of(steps)}")
        if (due.now) l.send(Commands.weatherNow(plan.code, plan.name, at, plan.now))
        if (due.forecast) {
            if (plan.days.isNotEmpty()) l.send(Commands.weatherDays(plan.code, plan.name, at, plan.days))
            if (plan.hours.isNotEmpty()) l.send(Commands.weatherHours(plan.code, plan.name, at, plan.hours))
        }
        weatherSent.sent(l, plan, nowMs, due)
    }

    private var placeLogged: String? = null

    /** False when the watch didn't give its heart-rate setting, so the owner's can't have gone. */
    private suspend fun applyProfileAndHeartRate(l: WatchLink): Boolean {
        val today = TodayStore(this).load().stepsOn(LocalDate.now())
        runCatching { applyWeather(l, today) }.onFailure { Log.i(TAG, "weather: ${it.message}") }
        val goal = goalFor(today)
        val energy = Profile(this).energyGoalNow
        userInfo(goal, energy)?.let {
            l.send(it)
            logGoals(goal, energy)
        }
        val read = runCatching { HeartRateConfig.from(l.request(Commands.heartRateGet()).health) }
            .onFailure { Log.i(TAG, "heart-rate setting: ${it.message}") }
        val current = read.getOrNull()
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
                    logged { WatchLog(this).add(WatchEvent(now, WatchEvent.Kind.SETTING, "Heart rate $every", "Set")) }
                }
                if (wanted.sleepDetection != current.sleepDetection) {
                    logged { WatchLog(this).add(WatchEvent(now, WatchEvent.Kind.SETTING, "Advanced sleep ${if (wanted.sleepDetection) "on" else "off"}", "Set")) }
                }
                if (wanted.alarmHigh != current.alarmHigh) {
                    logged { WatchLog(this).add(WatchEvent(now, WatchEvent.Kind.SETTING, "High alert ${alertText(wanted.alarmHigh)}", "Set")) }
                }
                if (wanted.alarmLow != current.alarmLow) {
                    logged { WatchLog(this).add(WatchEvent(now, WatchEvent.Kind.SETTING, "Low alert ${alertText(wanted.alarmLow)}", "Set")) }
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
        return read.isSuccess
    }

    private fun logSetting(text: String, detail: String = "Set") {
        logged { WatchLog(this).add(WatchEvent(System.currentTimeMillis(), WatchEvent.Kind.SETTING, text, detail)) }
    }

    /** A line for the Watch page's log or battery chart; one that can't be written is told to Logcat and left. */
    private inline fun logged(write: () -> Unit) {
        runCatching(write).onFailure { Log.w(TAG, "can't write the watch's log: ${it.javaClass.simpleName}: ${it.message}") }
    }

    /**
     * SpO2 and stress measuring as picked on the Watch page; each left as the watch has it until
     * picked. Once both were read, the picks up to then count as sent ([WatchPrefs.measuringSent]).
     */
    private suspend fun applySpo2AndStress(l: WatchLink) {
        val prefs = WatchPrefs(this)
        val edit = prefs.measuringEdit
        val spo2Read = runCatching { Spo2Config.from(l.request(Commands.spo2Get()).health) }
        var spo2 = spo2Read.getOrNull()
        if (spo2 != null) {
            val wanted = wantedSpo2(spo2, prefs.spo2Mode)
            if (wanted != spo2) {
                l.send(Commands.spo2Set(wanted))
                logSetting("SpO₂ ${spo2Text(wanted.mode)}")
                spo2 = wanted
            }
        }
        val stressRead = runCatching { StressConfig.from(l.request(Commands.stressGet()).health) }
        var stress = stressRead.getOrNull()
        if (stress != null) {
            val wanted = wantedStress(stress, prefs.stressAllDay)
            if (wanted != stress) {
                l.send(Commands.stressSet(wanted))
                logSetting("Stress all day ${if (wanted.allDay) "on" else "off"}")
                stress = wanted
            }
        }
        WatchState.update { it.copy(spo2 = spo2, stressAllDay = stress?.allDay) }
        if (spo2Read.isSuccess && stressRead.isSuccess) prefs.measuringSent = edit
    }

    /**
     * The alarms changed on the Watch page, sent as edits, deletions and new alarms, then read back
     * so the page shows what the watch holds, ids and all ([alarmRound]). The edits waiting are
     * cleared only when the list read back has them all; otherwise what's left stays for the next
     * round, whose plan leaves out what did reach the watch (a new alarm the watch now has isn't made twice).
     */
    private suspend fun applyAlarms(l: WatchLink) {
        val prefs = WatchPrefs(this)
        val pending = prefs.alarmEdits
        val round = alarmRound(pending, { l.request(it) }, l::send, ::logSetting) ?: return
        if (pending != null) prefs.alarmEditsAfter(pending, round)
        // Then those of the clock app, which the page leaves out: it's the owner's own that are changed there.
        val (lent, alarms) = lentRound(prefs.lend { it.without(pending) }, round.alarms, System.currentTimeMillis(), java.time.ZoneId.systemDefault(), { l.request(it) }, l::send) { now ->
            // The moments may have been asked for anew meanwhile.
            prefs.lend { now.copy(times = it.times) }
        }
        WatchState.update { it.copy(alarms = alarms - lent.ours.toSet(), maxAlarms = round.max?.minus(lent.ours.size)) }
        // Asked for during the round: that's the next one's.
        if (prefs.lentAlarms.times != lent.times) settingsChanged(this)
    }

    private suspend fun battery(l: WatchLink) {
        val (level, charging) = runCatching { Reports.battery(l.request(Commands.battery()).system) }.getOrNull() ?: return
        gotBattery(level, charging)
    }

    /** When the battery was last read, on the clock that counts the phone's sleep. */
    @Volatile private var batteryAt = 0L

    @Synchronized
    private fun gotBattery(level: Int, charging: Boolean) {
        batteryAt = SystemClock.elapsedRealtime()
        WatchState.update { it.copy(battery = level, charging = charging) }
        logged { BatteryLog(this).add(BatteryReading(System.currentTimeMillis(), level, charging)) }
        runCatching { BatteryNotes.look(this) }.onFailure { Log.w(TAG, "battery notices: ${it.javaClass.simpleName}: ${it.message}") }
    }

    /** When a live stats stream nothing here asks for was last stopped ([strayStop]). */
    @Volatile private var strayStoppedAt = 0L

    /**
     * An 8/47 came: the watch's live stats are on, which xrnfit no longer starts (1.16.0 did; they
     * count only from their start, so they never gave the day's steps). Stopped as Gadgetbridge
     * does, at most once in [STRAY_STOP_MS], as more may come before the stop lands.
     */
    private fun strayStop(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now - strayStoppedAt < STRAY_STOP_MS) return false
        strayStoppedAt = now
        return true
    }

    /** The watch's count of a day after the last round ([DaySteps]), to tell a walk from a desk. */
    @Volatile private var dayStepsBefore: Pair<LocalDate, Int>? = null

    /** How long the next round waits ([DaySteps.nextRoundIn]). */
    @Volatile private var roundEveryMs = SYNC_EVERY_MS

    /**
     * After a round: the watch's own count of today from its kept minute files ([DaySteps]), kept
     * with today's figures, and the next round sooner while it climbs.
     */
    private fun countDay(l: WatchLink, nowMs: Long) {
        val today = LocalDate.now()
        val names = DaySteps.recent(archive.all().map { it.name.removeSuffix(".bin") }, nowMs / 1000)
        val files = names.mapNotNull { n -> archive.read(n)?.let { runCatching { ActivityFile.parse(it) }.getOrNull() } }
        val steps = DaySteps.of(files, today)
        roundEveryMs = DaySteps.nextRoundIn(dayStepsBefore, today, steps, SYNC_EVERY_MS)
        dayStepsBefore = today to steps
        Log.i(TAG, "watch steps today: $steps" + if (roundEveryMs < SYNC_EVERY_MS) ", next round in ${roundEveryMs / 60_000} min" else "")
        val summaries = DaySteps.recent(archive.all().map { it.name.removeSuffix(".bin") }, nowMs / 1000, DaySteps.SUMMARIES)
            .mapNotNull { n -> archive.read(n)?.let(ActivityFile::parse) }
        watchSeen = GetUp.seen(files + summaries, WatchState.flow.value.heartRateEvery)?.also { gotUp(it.since) }
        if (steps > 0) scope.launch { gotWatchSteps(l, WatchSteps(today.toEpochDay(), steps, nowMs)) }
    }

    /**
     * A reading of the watch's own count, kept: with today's figures, so a restart of the app has
     * it, and in the watch's state. When it raises today's steps ([todaySteps]) every figure of
     * today follows: the widgets, and the watch's goal and its faces' count with the weather.
     */
    private suspend fun gotWatchSteps(l: WatchLink, reading: WatchSteps) {
        val today = LocalDate.now()
        var was: TodayState? = null
        val now = runCatching { TodayStore(this).update { old -> was = old; old.withWatch(reading) } }
            .onFailure { Log.w(TAG, "can't keep the watch's steps: ${it.javaClass.simpleName}") }
            .getOrNull()
        WatchState.update { it.copy(watchSteps = reading) }
        val before = was ?: return
        if (now == null || !raisesToday(before, now, today)) return
        Log.i(TAG, "watch steps: today is ${count(now.stepsOn(today) ?: 0.0)} now")
        runCatching { StepsWidget.refresh(this) }.onFailure { Log.w(TAG, "widgets: ${it.javaClass.simpleName}") }
        // The hub's figure, and the laptop's bar with it, follows: its count is the phone's until
        // midnight. Spaced, as each send wakes the mobile radio; the uploads send it anyway.
        scope.launch { WatchStepsUp.send(this@WatchService, WatchStepsUp.SPACED_MS) }
        // The reads' loop runs for as long as the link: nothing here may end it.
        try {
            applyGoal(l, now.stepsOn(today))
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Log.i(TAG, "goal: ${e.javaClass.simpleName}: ${e.message}")
        }
    }

    // ---- get up --------------------------------------------------------------------------------------

    /** The phone, the hub and the watch on [l], as [followSitting] works them; [rounds] counts the link's rounds. */
    private fun getUpHands(l: WatchLink, rounds: MutableStateFlow<Int>) = object : GetUpHands {
        override val now get() = System.currentTimeMillis()
        override val zone: ZoneId get() = ZoneId.systemDefault()
        override val afterMin get() = WatchPrefs(this@WatchService).getUp
        override val watch get() = watchSeen
        override val heartEvery get() = WatchState.flow.value.heartRateEvery
        override val notNow: Boolean
            get() = hold.on ||
                getSystemService(NotificationManager::class.java).currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL ||
                getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL

        override suspend fun phoneWalk(): Long {
            getUpAwake.acquire(GET_UP_AWAKE_MS)
            return try {
                GetUp.phoneWalk(HealthData(this@WatchService).stepRows(java.time.Instant.ofEpochMilli(now - PHONE_WALK_MS)))
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                // The watch's minutes decide without them.
                Log.i(TAG, "get up: the phone's steps not read: ${e.javaClass.simpleName}")
                0L
            }
        }

        override suspend fun body(): WatchBody? {
            getUpAwake.acquire(GET_UP_AWAKE_MS)
            return try {
                Reports.deviceState(l.request(Commands.deviceState(), BODY_MS).system)
                    .also { Log.i(TAG, "get up: worn ${it?.worn}, asleep ${it?.asleep}, charging ${it?.charging}") }
            } catch (e: LinkClosed) {
                if (l.closed.isCompleted) throw e
                null
            }
        }

        override val quiet get() = WatchPrefs(this@WatchService).quietDuring

        override suspend fun calendar(): List<Busy>? {
            getUpAwake.acquire(GET_UP_AWAKE_MS)
            return try {
                askCalendar(this@WatchService)?.events
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                Log.i(TAG, "get up: no calendar: ${e.javaClass.simpleName}")
                null
            }
        }

        override suspend fun round() {
            val before = rounds.value
            // One running already is waited for instead.
            if (!fetching.isLocked) syncNow.trySend(Unit)
            withTimeoutOrNull(ROUND_AWAKE_MS) { rounds.first { it > before } }
            // The round let the phone sleep.
            getUpAwake.acquire(GET_UP_AWAKE_MS)
            getUpWake.tryReceive()
        }

        override fun buzz(minutes: Int, at: Long) {
            takeOff(getUpShown.getAndSet(at))
            val text = "$minutes min"
            l.send(Commands.notify(WatchNotification(GetUp.noteId(at), packageName, "xrnfit", "Get up", text, watchTime(at))))
            Log.i(TAG, "to the watch: get up, $text")
            logged { WatchLog(this@WatchService).add(WatchEvent(at, WatchEvent.Kind.NOTIFICATION, "Get up", text)) }
        }

        override suspend fun wait(ms: Long?) = getUpWait.wait(ms)

        override fun log(text: String) {
            Log.i(TAG, text)
        }
    }

    /** A walk that ended at [walkedAt]: a "Get up" from before it goes off the watch. */
    private fun gotUp(walkedAt: Long) {
        val shown = getUpShown.get()
        if (shown > 0 && walkedAt > shown && getUpShown.compareAndSet(shown, 0)) takeOff(shown)
    }

    private fun takeOff(buzz: Long) {
        if (buzz > 0) WatchBus.post(ToWatch.Dismiss(GetUp.noteId(buzz), packageName, null))
    }

    /** One look at the steps at a time: a walk's, a round's and an unlock's may meet. */
    private val looking = Mutex()

    /** When the steps were last looked at, on the clock that counts deep sleep. */
    private var lookedAt = 0L

    /** The phone's count of a day at the first look after the last round ([StepsSooner.roundDue]). */
    private var localAtRound: WatchSteps? = null

    /**
     * Counts today's steps on the phone ([countHere]) and, when that raises today's figure, sends it
     * to the watch's faces and the widgets; a figure that stands sends nothing. The goal stays with
     * the uploads and rounds. True when the count climbed.
     */
    private suspend fun lookAtSteps(afterRound: Boolean = false): Boolean = looking.withLock {
        val clock = SystemClock.elapsedRealtime()
        if (hold.on || (!afterRound && lookedAt > 0 && clock - lookedAt < StepsSooner.LOOK_EVERY_MS - 5_000)) return@withLock false
        lookedAt = clock
        // A round has just let the phone sleep; a walk's look is held already.
        if (afterRound) stepAwake.acquire(StepsSooner.AWAKE_MS)
        try {
            val today = LocalDate.now()
            val zone = ZoneId.systemDefault()
            val midnight = today.atStartOfDay(zone).toInstant()
            val rows = HealthData(this).stepRows(midnight)
            gotUp(GetUp.phoneWalk(rows))
            val steps = countHere(rows, midnight.toEpochMilli(), today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())?.roundToInt() ?: return@withLock false
            val reading = WatchSteps(today.toEpochDay(), steps, System.currentTimeMillis())
            var was = TodayState()
            val now = TodayStore(this).update { old -> was = old; old.copy(local = reading) }
            WatchState.update { it.copy(localSteps = reading) }
            if (raisesToday(was, now, today)) {
                Log.i(TAG, "steps: ${count(now.stepsOn(today) ?: 0.0)} counted here")
                WatchBus.post(ToWatch.Weather)
                runCatching { StepsWidget.refresh(this) }.onFailure { Log.w(TAG, "widgets: ${it.javaClass.simpleName}") }
                // The look keeps the phone awake: long enough for the count to have gone out.
                delay(StepsSooner.SEND_MS)
            }
            val atRound = localAtRound?.takeIf { it.epochDay == reading.epochDay }
            if (afterRound || atRound == null) {
                localAtRound = reading
            } else if (!fetching.isLocked && StepsSooner.roundDue(atRound.steps, steps, clock - roundEndedAt)) {
                localAtRound = reading
                syncNow.trySend(Unit)
            }
            steps > (was.local?.takeIf { it.epochDay == reading.epochDay }?.steps ?: 0)
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            Log.i(TAG, "steps not counted here: ${e.javaClass.simpleName}")
            false
        }
    }

    /** When the link last went, so the next connection can say how long the watch was away. */
    private var lostAt = 0L

    /** The added face showing when the link last went ([FaceRestore]). */
    @Volatile private var showingAtLoss: String? = null

    /** The link whose first round looked for a restart. */
    @Volatile private var restartLookedFor: WatchLink? = null

    /** When each face was last put back after a restart, by id; showing it from the Watch page clears it. */
    private val putBackAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * After a restart the watch shows a built-in face: the one that was showing goes back on, once
     * in [FaceRestore.AGAIN_AFTER_MS] ([FaceRestore]). [files] are the first round's.
     */
    private fun putFaceBack(l: WatchLink, files: List<FileId>) {
        val before = showingAtLoss ?: return
        val restarted = FaceRestore.restarted(files, System.currentTimeMillis())
        if (!restarted) return
        scope.launch {
            runCatching {
                settingUp.withLock {
                    val faces = listFaces(l) ?: return@withLock
                    val now = System.currentTimeMillis()
                    val id = FaceRestore.toPutBack(before, faces, restarted, putBackAt, now)
                    val name = faces.firstOrNull { it.id == before }?.name ?: before
                    if (id == null) {
                        Log.i(TAG, "face: the watch restarted; $before not put back")
                        if (faces.any { it.id == before && !it.active }) logSetting("Face $name", "Not put back")
                        return@withLock
                    }
                    putBackAt[id] = now
                    showingAtLoss = null
                    Log.i(TAG, "face: the watch restarted; putting back $id")
                    Log.i(TAG, "face: show $id answered ${l.request(Commands.faceSet(id)).status}")
                    logSetting("Face $name", "Put back")
                    listFaces(l)
                }
            }.onFailure { Log.i(TAG, "face: putting back: ${it.message}") }
        }
    }

    private fun logConnected() {
        val now = System.currentTimeMillis()
        val away = if (lostAt > 0) now - lostAt else 0
        val log = WatchLog(this)
        logged {
            if (away >= AWAY_WORTH_LOGGING_MS) log.add(WatchEvent(lostAt, WatchEvent.Kind.AWAY, "Out of reach", minutesText(away)))
            else if (lostAt == 0L) log.add(WatchEvent(now, WatchEvent.Kind.CONNECTED, "Connected"))
        }
    }

    private fun minutesText(ms: Long): String = (ms / 60_000).let { if (it < 60) "$it min" else "${it / 60} h ${it % 60} min" }

    private suspend fun onEvent(l: WatchLink, c: Command, faceNudges: SendChannel<Unit>) {
        when {
            // A late answer to 4/0 is the list itself; anything else about the faces may change it.
            c.type == Type.WATCHFACE -> {
                val faces = if (c.subtype == Commands.FACES) WatchFace.list(c.watchface) else null
                if (faces != null) {
                    facesListedOn = l
                    WatchState.update { it.copy(faces = faces) }
                } else {
                    Log.i(TAG, "faces changed on the watch: $c, status ${c.status}")
                    faceNudges.trySend(Unit)
                }
            }
            c.type == Type.SYSTEM && c.subtype == Commands.DEVICE_STATE_EVENT -> if (!hold.on) battery(l)
            c.type == Type.SYSTEM && c.subtype == Commands.BATTERY -> Reports.battery(c.system)?.let { (level, charging) -> gotBattery(level, charging) }
            c.type == Type.SYSTEM && c.subtype == Commands.FIND_PHONE -> when (Reports.findDevice(c.system)) {
                true -> findPhone.start()
                false -> findPhone.stop(byWatch = true)
                null -> Unit
            }
            c.type == Type.SYSTEM && c.subtype == Commands.FIND_WATCH -> if (Reports.findDevice(c.system) == false) findWatch.found()
            c.type == Type.NOTIFICATION && c.subtype == Commands.DISMISS ->
                c.notification?.msg(4)?.msgs(1)?.mapNotNull { it.int(1) }?.filter { it != 0 }?.forEach { WatchNotifications.instance?.dismissedOnWatch(it) }
            c.type == Type.NOTIFICATION && c.subtype == Commands.CALL_REJECT -> calls.reject()
            c.type == Type.NOTIFICATION && c.subtype == Commands.CALL_MUTE -> calls.mute()
            c.type == Type.NOTIFICATION && c.subtype == Commands.OPEN_ON_PHONE ->
                c.notification?.msg(2)?.int(1)?.let { WatchNotifications.instance?.openedOnWatch(it) }
            c.type == Type.MUSIC && c.subtype == Commands.MUSIC_GET -> sendMusic(l, asked = true)
            c.type == Type.WEATHER && c.subtype == Commands.WEATHER_ASKED -> scope.launch {
                settingUp.withLock {
                    runCatching { applyWeather(l, TodayStore(this@WatchService).load().stepsOn(LocalDate.now()), everything = true) }
                        .onFailure { Log.i(TAG, "weather: ${it.message}") }
                }
            }
            c.type == Type.MUSIC && c.subtype == Commands.MUSIC_KEY -> musicKey(l, c)
            // Live stats xrnfit didn't ask for: stopped, as Gadgetbridge does.
            c.type == Type.HEALTH && c.subtype == Commands.LIVE_STATS ->
                if (!hold.on && strayStop()) {
                    Log.i(TAG, "watch steps: live stats nothing asked for, stopped")
                    l.send(Commands.liveStop())
                }
            c.type == Type.NOTIFICATION && c.subtype == Commands.ICON_QUERY -> {
                val query = c.notification?.bytes(16) ?: return
                val asked = c.notification?.msg(16)?.string(1) ?: return
                iconPackage = medalOf(asked)?.let(::medalPackage)
                    ?: WatchNotifications.instance?.packageFor(asked)
                    ?: return Unit.also { Log.i(TAG, "no icon for $asked") }
                if (hold.on) return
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

    private fun forward(l: WatchLink, item: ToWatch, notes: SentNotes) {
        // Nothing beside a face's parts: these go once it's on ([FaceHold]).
        if (hold.hold(item)) return
        when (item) {
            is ToWatch.Notify -> {
                val place = l.send(Commands.notify(item.n))
                // The link ended as it went: the watch may not have it, and the next link sends it.
                if (l.closed.isCompleted) return WatchBus.putBack(item)
                notes.sent(item, place)
                Log.i(TAG, "to the watch: ${if (item.n.isCall) "call" else "notification"} ${item.n.id} from ${item.n.packageName}")
                if (!item.n.isCall) counted(item.n)
            }
            is ToWatch.Dismiss -> {
                notes.dismissed(item.id)
                l.send(Commands.dismiss(item.id, item.packageName, item.key))
            }
            is ToWatch.Find -> if (!hold.on) findWatch.set(item.on, l::send)
            is ToWatch.PhoneFound -> l.send(Commands.phoneFound())
            is ToWatch.Goal -> scope.launch { runCatching { applyGoal(l, item.steps) }.onFailure { Log.i(TAG, "goal: ${it.message}") } }
            is ToWatch.Weather -> scope.launch {
                settingUp.withLock {
                    runCatching { applyWeather(l, TodayStore(this@WatchService).load().stepsOn(LocalDate.now())) }
                        .onFailure { Log.i(TAG, "weather: ${it.message}") }
                }
            }
            is ToWatch.Face -> scope.launch { runCatching { changeFace(l, item) }.onFailure { Log.i(TAG, "face: ${it.message}") } }
            is ToWatch.AddFace -> startFace(l, item)
            is ToWatch.MakeRoom -> {
                val waiting = roomFor
                roomFor = null
                if (waiting != null) {
                    startFace(l, ToWatch.AddFace(waiting.bytes, waiting.ask.copy(remove = item.id)))
                } else {
                    // Nothing waits for room any more (xrnfit started again): the page stops asking.
                    WatchState.update { it.copy(faceUpload = it.faceUpload?.takeIf { u -> u.going }) }
                }
            }
            is ToWatch.Look -> scope.launch {
                // Only reading for the page: what waits to go has its own retries.
                val failed = settingUp.withLock { readWatchSettings(l, SettingsReads.ALL) }
                if (failed.isNotEmpty()) Log.i(TAG, "reading for the Watch page: ${failed.joinToString()} failed")
            }
            is ToWatch.Medal -> {
                val now = System.currentTimeMillis()
                // Its own run of ids, well away from the phone's notifications' ([OnWatch]).
                val id = MEDAL_IDS + ((now / 1000) % 100_000).toInt()
                l.send(Commands.notify(WatchNotification(id, medalPackage(item.tier), "xrnfit", item.title, item.body, watchTime(now))))
                Log.i(TAG, "to the watch: medal ${item.tier.ordinal}")
            }
            is ToWatch.Menu -> scope.launch { runCatching { setMenu(l, item.items) }.onFailure { Log.i(TAG, "menu: ${it.javaClass.simpleName}: ${it.message}") } }
        }
    }

    /** A notification the watch got, for the Watch page's counts and log; counted as it goes, since one may wait first. */
    private fun counted(n: WatchNotification) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                WatchPrefs(this@WatchService).countSent(n.packageName)
                WatchLog(this@WatchService).add(WatchEvent(System.currentTimeMillis(), WatchEvent.Kind.NOTIFICATION, "Notification", n.appName))
            }.onFailure { Log.w(TAG, "can't count a notification: ${it.javaClass.simpleName}") }
        }
    }

    /** The app's icon, drawn at the size the watch asked for, in its pixel format; one upload at a time. */
    private suspend fun uploadIcon(l: WatchLink, pkg: String, format: Int, size: Int) = uploading.withLock {
        val pixels = runCatching {
            val medal = medalOf(pkg)
            // A medal's made-up app is the colour's medal, drawn as on the phone's dark pages; any other its own icon.
            val bitmap = if (medal != null) {
                drawBitmap(size, size, 1f) { medal(paletteOf(dark = true), medal) }
            } else {
                android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888).also {
                    val icon = packageManager.getApplicationIcon(pkg)
                    icon.setBounds(0, 0, size, size)
                    icon.draw(android.graphics.Canvas(it))
                }
            }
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
        // While a face goes up, the music waits; the upload sends what changed once it ends.
        if (hold.on) return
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
        val records = try {
            WatchRecords.of(parsed, sleepMinutesFrom = sleepMinutesFrom, removed = removedSleeps.settled(System.currentTimeMillis()))
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "re-reading the archive: ${e.message}")
            return
        }
        val done = archiveReread({ health.write(records) }, { StressQueue(this).add(Extras.stress(parsed)) }) { Log.w(TAG, "re-reading the archive: $it") }
        if (!done) return
        prefs.archiveRead = ARCHIVE_READ
        Log.i(TAG, "read ${parsed.size} archived files again: ${records.size} records")
    }

    // ---- the hourly round ---------------------------------------------------------------------------

    /** A round ended: the next is an hour away, and the alarm brings it even with the phone asleep. */
    private fun roundEnded() {
        roundEndedAt = SystemClock.elapsedRealtime()
        hourAlarmIn(0, roundEveryMs)?.let(::armHour)
    }

    /** The hourly alarm rang: the round if it's due, else the alarm again for the rest of the hour. */
    private fun hourRang() {
        // Away, the round on connecting sets it again; mid-round, the round does.
        if (link == null || fetching.isLocked) return
        val wait = hourAlarmIn(SystemClock.elapsedRealtime() - roundEndedAt, roundEveryMs)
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

    private fun retryIntent(): PendingIntent =
        PendingIntent.getBroadcast(this, 1, Intent(ACTION_RETRY).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun stepsIntent(): PendingIntent =
        PendingIntent.getBroadcast(this, 2, Intent(ACTION_STEPS).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun getUpIntent(): PendingIntent =
        PendingIntent.getBroadcast(this, 3, Intent(ACTION_GET_UP).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun foundIntent(): PendingIntent =
        PendingIntent.getBroadcast(this, 4, Intent(ACTION_FOUND).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun disarmHour() {
        runCatching { getSystemService(AlarmManager::class.java).cancel(hourIntent()) }
            .onFailure { Log.w(TAG, "can't take back the hourly alarm: ${it.javaClass.simpleName}") }
    }

    /** Fetch, archive, parse, write to Health Connect, upload. */
    private suspend fun fetch(l: WatchLink) = fetching.withLock {
        awake.acquire(ROUND_AWAKE_MS)
        // A daylight-saving change sends neither TIME_CHANGED nor TIMEZONE_CHANGED: the hourly round sets the clock.
        if (clockStale(clockOffset, ZonedDateTime.now())) setClock(l)
        // Before anything is written: after a reinstall the watch may send a removed sleep once more.
        // Not readable now (the app closed, say), the next upload finds and removes it again.
        runCatching { HealthData(this).seedRemoved(removedSleeps) }.onFailure { Log.i(TAG, "removed sleeps not read: ${it.javaClass.simpleName}") }
        readArchiveOnce()
        val prefs = WatchPrefs(this)
        WatchState.update { it.copy(syncing = true) }
        try {
            val round = Fetcher(l, archive, strikes, { Log.i(TAG, it) }).fetchAll()
            val fetched = round.files
            if (restartLookedFor !== l) {
                restartLookedFor = l
                putFaceBack(l, fetched.map { it.first })
            }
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
                logged {
                    WatchLog(this).add(
                        WatchEvent(now, WatchEvent.Kind.SYNCED, if (night) "Synced the night" else "Synced", if (fetched.size == 1) "1 file" else "${fetched.size} files"),
                    )
                }
            }
            countDay(l, now)
            UploadJob.afterRound(this, wrote.records)
        } catch (e: IOException) {
            Log.i(TAG, "fetch stopped: ${e.message}")
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            Log.i(TAG, "fetch timed out")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // The files are archived and listed to write already: the next round tries them again.
            // Ending the link over them only ended the next one the same way.
            Log.w(TAG, "the round's files weren't written", e)
        } finally {
            WatchState.update { it.copy(syncing = false) }
            if (awake.isHeld) awake.release()
        }
    }

    // ---- the service's own notification -----------------------------------------------------------

    /** The channel is made once, before the first note. */
    private val notes: NotificationManagerCompat by lazy {
        NotificationManagerCompat.from(this).also {
            it.createNotificationChannel(NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_MIN).setName("Watch connection").build())
        }
    }

    private fun note(text: String): Notification {
        notes
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openApp(this))
            .build()
    }

    companion object {
        /** The first id of a medal's notification on the watch. */
        private const val MEDAL_IDS = 0x4D_00_00_00
        private const val ACTION_SYNC = "com.xern.xrnfit.watch.SYNC"
        private const val ACTION_SETTINGS = "com.xern.xrnfit.watch.SETTINGS"
        private const val ACTION_STOP = "com.xern.xrnfit.watch.STOP"
        private const val ACTION_HOUR = "com.xern.xrnfit.watch.HOUR"
        private const val ACTION_RETRY = "com.xern.xrnfit.watch.RETRY"
        private const val ACTION_STEPS = "com.xern.xrnfit.watch.STEPS"
        private const val ACTION_GET_UP = "com.xern.xrnfit.watch.GET_UP"
        private const val ACTION_FOUND = "com.xern.xrnfit.watch.FOUND"
        private const val ACTION_NEAR = "com.xern.xrnfit.watch.NEAR"
        private const val LONG_WAIT_MS = 30 * 60_000L

        /** The waits before a settings round is tried again on the same link: four tries in all. */
        private val SETTINGS_RETRY_MS = listOf(30_000L, 2 * 60_000L, 10 * 60_000L)
        private const val SYNC_EVERY_MS = HOUR_MS

        /** The longest a round keeps the phone awake; the watch's files take seconds. */
        private const val ROUND_AWAKE_MS = 5 * 60_000L

        /** Long enough for a face of 2 MB at 1.25 s a 4 KB part. */
        private const val FACE_AWAKE_MS = 15 * 60_000L

        /** The wait before listing the faces after one went on, while the watch checks it. */
        private const val FACE_SETTLE_MS = 3_000L

        /** When a face list read this soon after connecting is read again ([keepFacesListed]). */
        private const val FACE_RELIST_MS = 15_000L
        private const val BATTERY_EVERY_MS = 15 * 60_000L

        /** How often the watch's own count is read while connected, when no round or page asked sooner. */
        private const val STRAY_STOP_MS = 30_000L
        private const val UNLOCK_SYNC_MS = 10 * 60_000L
        private const val AWAY_WORTH_LOGGING_MS = 3 * 60_000L
        /** How long the watch has to list its menu; it may never answer, and the request holds the link's others back. */
        private const val MENU_MS = 5_000L

        /** How long the watch has to say whether it's worn; it may never answer. */
        private const val BODY_MS = 5_000L

        /** How long one of "Get up"'s looks may keep the phone awake: the hub has 30 seconds to answer. */
        private const val GET_UP_AWAKE_MS = 45_000L

        /** How far back the phone's last walk is looked for: past the longest "Get up". */
        private const val PHONE_WALK_MS = 3 * HOUR_MS

        /** How long the watch has to say whether it keeps more than one weather place. */
        private const val PLACES_MS = 5_000L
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

        /** The watch came near (its association, [com.xern.xrnfit.DevicePresence]): start, or try it now. */
        fun near(context: Context) = send(context, ACTION_NEAR)

        /** The profile or the heart-rate interval changed: tell the watch. */
        fun settingsChanged(context: Context) = send(context, ACTION_SETTINGS)

        fun stop(context: Context) {
            // Refused from the background; Forget watch is on screen, and a service left running stops itself without a key.
            runCatching { context.startService(Intent(context, WatchService::class.java).setAction(ACTION_STOP)) }
                .onFailure { Log.w(TAG, "can't stop: ${it.javaClass.simpleName}") }
        }
    }
}

/**
 * A connection's fetch rounds: one now, then one after [every] (as the round just ended set it), or
 * sooner when [nudges] asks (Sync now, an unlock). A nudge from before a round starts is that
 * round's: Sync now or an unlock while the watch was away would otherwise fetch twice the moment it
 * came back.
 */
internal suspend fun fetchRounds(nudges: ReceiveChannel<Unit>, every: () -> Long, round: suspend () -> Unit): Nothing {
    while (true) {
        nudges.tryReceive()
        round()
        withTimeoutOrNull(every()) { nudges.receive() }
    }
}

/**
 * Keeps a link's face list fresh: lists the faces again [settleMs] after each of [nudges] (several in
 * that time make one listing), and once [firstAfterMs] after connecting if they were [listedEarly]
 * by then. A watch that has just restarted lists only its built-in faces for a while: the list read
 * on connecting then lacked faces it held, and stayed so until the next face change, while the
 * Watch page took a file of a missing face for one already there. A listing that fails goes to
 * [failed] and waits for the next nudge.
 */
internal suspend fun keepFacesListed(
    nudges: Channel<Unit>,
    firstAfterMs: Long,
    listedEarly: () -> Boolean,
    settleMs: Long,
    failed: (Exception) -> Unit,
    list: suspend () -> Unit,
): Unit = coroutineScope {
    launch {
        delay(firstAfterMs)
        if (listedEarly()) nudges.trySend(Unit)
    }
    for (nudge in nudges) {
        delay(settleMs)
        nudges.tryReceive()
        try {
            list()
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            failed(e)
        }
    }
}

/** What becomes of a face whose upload a dropped link cut short. */
internal enum class Unfinished { DELETE, FORGET, KEEP }

/**
 * By the list just read: [face] is the unfinished one as the watch listed it (null: not listed), and
 * the list was [settled], read again after connecting ([keepFacesListed]). One that may go is deleted;
 * one showing waits until it isn't. One not listed was forgotten at once, but a link cut short by the
 * watch restarting comes back to a watch that lists only its built-in faces for a while: the half
 * face, which restarts the watch when picked, then stayed on it for good. So only a settled list
 * that lacks it lets it go.
 */
internal fun unfinishedFace(face: WatchFace?, settled: Boolean): Unfinished = when {
    face == null -> if (settled) Unfinished.FORGET else Unfinished.KEEP
    face.deletable -> Unfinished.DELETE
    else -> Unfinished.KEEP
}

/** Parts of the settings ([parts], as the Watch page's log names them) that the watch didn't take. */
internal class SettingsFailed(val parts: List<String>) : Exception(parts.joinToString())

/**
 * Runs [round] from try [from] until one goes through, waiting each of [waits] before the next try
 * while [goOn]; each failure goes to [failed] with its try's number. True once a round went through.
 * A settings change used to go once: a round that failed waited for the next connection, which for a
 * watch that stays connected could be days.
 */
internal suspend fun retrying(
    waits: List<Long>,
    goOn: () -> Boolean,
    failed: (Throwable, Int) -> Unit,
    from: Int = 1,
    round: suspend () -> Unit,
): Boolean {
    for (tried in from..waits.size + 1) {
        if (tried > 1) {
            if (!goOn()) return false
            delay(waits[tried - 2])
            if (!goOn()) return false
        }
        try {
            round()
            return true
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            failed(e, tried)
        }
    }
    return false
}

/**
 * The archive read again: its records into Health Connect ([write]), its stress onto the hub's queue
 * ([queueStress]). True only when both went; otherwise it is tried again at the next round. The
 * stress queue's failure used to be ignored and the re-read marked done all the same, so the stress
 * of the days before the update, which only the archive still has, never reached the hub.
 */
internal suspend fun archiveReread(write: suspend () -> Unit, queueStress: () -> Unit, log: (String) -> Unit): Boolean {
    try {
        write()
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        log("Health Connect refused: ${e.javaClass.simpleName}: ${e.message}")
        return false
    }
    try {
        queueStress()
    } catch (e: Exception) {
        log("the stress queue failed: ${e.javaClass.simpleName}: ${e.message}")
        return false
    }
    return true
}

/** Which of the watch's settings a connection reads: SpO2 and stress measuring, the alarms, the faces, its own menu. */
internal data class SettingsReads(val measuring: Boolean, val alarms: Boolean, val faces: Boolean, val menu: Boolean = false) {
    companion object {
        val ALL = SettingsReads(measuring = true, alarms = true, faces = true, menu = true)
    }
}

/**
 * What a connection reads beyond the profile and heart rate. Each read is a request the set-up waits
 * on, and a connection comes after every drop, so only what something waits for. While the Watch
 * page shows ([pageOpen]), everything it shows. Otherwise SpO2 and stress while a pick waits to go,
 * or while the page has nothing of them to show while the watch is away (it shows the last reading
 * then, and a pick made from it goes at the next connection); the alarms the same, for their edits;
 * and the faces only to delete one whose upload was cut short, since the page shows faces only while
 * connected, and reads them as it opens. A face added checks the watch's list itself. The watch's
 * menu once, while it isn't [menuKnown], unless the watch didn't answer for it before ([menuSilent]):
 * then each connection would wait out the request for nothing, and only the page asks.
 */
internal fun settingsReads(
    pageOpen: Boolean,
    measuringPending: Boolean,
    measuringKnown: Boolean,
    alarmEdits: Boolean,
    alarmsKnown: Boolean,
    unfinishedFace: Boolean,
    menuKnown: Boolean = true,
    menuSilent: Boolean = false,
): SettingsReads =
    if (pageOpen) SettingsReads.ALL
    else SettingsReads(
        measuring = measuringPending || !measuringKnown,
        alarms = alarmEdits || !alarmsKnown,
        faces = unfinishedFace,
        menu = !menuKnown && !menuSilent,
    )

/** The service's own notification: the link's state in a few words. */
internal fun describeWatch(w: WatchNow): String = when (w.status) {
    WatchNow.Status.CONNECTED -> listOfNotNull("Watch connected", w.battery?.let { "$it%" }).joinToString(" · ")
    WatchNow.Status.CONNECTING -> "Connecting to the watch"
    WatchNow.Status.WAITING -> w.problem ?: "Watch out of reach"
    WatchNow.Status.NOT_SET_UP -> "Watch not set up"
}

/**
 * What the notification says as the service starts: the state as it is, since the service starts
 * again while connected (Sync now, a settings change); a process just started doesn't know it yet.
 */
internal fun startNoteText(w: WatchNow, ready: Boolean): String =
    describeWatch(if (ready && w.status == WatchNow.Status.NOT_SET_UP) w.copy(status = WatchNow.Status.CONNECTING) else w)

/**
 * The notification's text as the state changes, only when it reads differently: the state changes
 * with every part of a face's upload, every sync and every setting, and each post wakes the shade.
 */
internal fun noteTexts(states: Flow<WatchNow>): Flow<String> = states.map(::describeWatch).distinctUntilChanged()

/** Whether today's steps ([TodayState.stepsOn]) went from [before]'s to [after]'s figure: the watch counted more than xrnfit knew. */
internal fun raisesToday(before: TodayState, after: TodayState, today: LocalDate): Boolean = after.stepsOn(today) != before.stepsOn(today)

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
