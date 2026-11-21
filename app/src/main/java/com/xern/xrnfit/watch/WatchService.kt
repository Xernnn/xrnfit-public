package com.xern.xrnfit.watch

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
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
import com.xern.xrnfit.watch.proto.Reports
import com.xern.xrnfit.watch.proto.Type
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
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
 * connect, hourly, on unlock and on request, and carries notifications and calls both ways.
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

    /** Rounds in a row each watch file has failed to come; see [Fetcher]. */
    private val strikes = HashMap<String, Int>()

    /** What the last rounds wrote to Health Connect, so an unchanged minute isn't written and sent again. */
    private val written = WrittenRecords()

    @Volatile private var link: WatchLink? = null
    private var heartRate: HeartRateConfig? = null
    @Volatile private var iconPackage: String? = null
    private val uploading = Mutex()
    private val calls by lazy { CallWatcher(this) }
    private val archive by lazy { Archive(File(getExternalFilesDir(null) ?: filesDir, "watch-raw")) }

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
                BluetoothDevice.ACTION_ACL_CONNECTED ->
                    if (intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)?.address == WatchPrefs(c).address) mayBeNear()
                // A Bluetooth write can block; not on the main thread.
                Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED -> link?.let { l -> scope.launch(Dispatchers.IO) { setClock(l) } }
            }
        }
    }

    /** The phone is in use, or the watch's Bluetooth just showed up: try now, and from 2 s again. */
    private fun mayBeNear() {
        backoff.reset()
        if (backingOff) wake.trySend(Unit)
    }

    override fun onBind(intent: Intent?): IBinder? = null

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
            ACTION_SYNC -> syncNow.trySend(Unit)
            ACTION_SETTINGS -> link?.let { l -> scope.launch { runCatching { applySettings(l) } } } ?: wake.trySend(Unit)
        }
        if (loop?.isActive != true) loop = scope.launch { run() }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(receiver) }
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
            }
            ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) calls.start()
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
            }
            WatchState.update { it.copy(status = WatchNow.Status.CONNECTING, problem = null) }
            var connected = false
            try {
                session(adapter!!.getRemoteDevice(address), key) { connected = true }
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
            if (connected) backoff.reset()
            waiting(null)
            backingOff = true
            withTimeoutOrNull(backoff.take()) { wake.receive() }
            backingOff = false
        }
    }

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
                onConnected()
                setUp(l)
                WatchState.update { it.copy(status = WatchNow.Status.CONNECTED, problem = null) }
                logConnected()
                coroutineScope {
                    val jobs = listOf(
                        launch { l.events.eachKeepingOn({ Log.w(TAG, "event from the watch failed: $it") }) { onEvent(l, it) } },
                        launch { WatchBus.toWatch.collect { forward(l, it) } },
                        launch {
                            while (true) {
                                fetch(l)
                                withTimeoutOrNull(SYNC_EVERY_MS) { syncNow.receive() }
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

    private fun setClock(l: WatchLink) {
        runCatching { l.send(Commands.clock(ZonedDateTime.now(), DateFormat.is24HourFormat(this))) }
    }

    /** The owner's profile and the heart-rate interval, as set in xrnfit. */
    private suspend fun applySettings(l: WatchLink) {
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
        val wanted = WatchPrefs(this).heartRateEvery
        if (current != null && wanted != null) {
            val interval = if (wanted < 0) null else wanted
            if (interval != current.intervalMin) {
                l.send(Commands.heartRateSet(current, interval))
                heartRate = current.copy(intervalMin = interval)
                val every = when (interval) { null -> "off"; 0 -> "smart"; else -> "$interval min" }
                runCatching { WatchLog(this).add(WatchEvent(System.currentTimeMillis(), WatchEvent.Kind.SETTING, "Heart rate $every", "Set")) }
            }
        }
        WatchState.update { it.copy(heartRateEvery = heartRate?.let { hr -> hr.intervalMin ?: -1 }) }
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
            c.type == Type.MUSIC && c.subtype == Commands.MUSIC_GET -> l.send(Commands.nothingPlaying(mediaVolume()))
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

    private fun mediaVolume(): Int {
        val audio = getSystemService(android.media.AudioManager::class.java) ?: return 0
        val max = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).takeIf { it > 0 } ?: return 0
        return audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) * 100 / max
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
        val records = WatchRecords.of(parsed)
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

    /** Fetch, archive, parse, write to Health Connect, upload. */
    private suspend fun fetch(l: WatchLink) = fetching.withLock {
        readArchiveOnce()
        val prefs = WatchPrefs(this)
        WatchState.update { it.copy(syncing = true) }
        try {
            val round = Fetcher(l, archive, strikes, { Log.i(TAG, it) }).fetchAll()
            val fetched = round.files
            val parsed = fetched.map { (_, file) -> ActivityFile.parse(file) }
            parsed.filterIsInstance<Parsed.Unsupported>().forEach { Log.w(TAG, "kept but not read: ${it.id?.name}: ${it.why}") }
            val records = written.fresh(parsed, System.currentTimeMillis())
            if (records.isNotEmpty()) {
                runCatching { HealthData(this).write(records.map { it.first }) }
                    .onSuccess { done ->
                        val taken = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Any, Boolean>()).apply { addAll(done) }
                        written.wrote(records.filter { it.first in taken })
                    }
                    .onFailure { Log.w(TAG, "Health Connect refused: ${it.javaClass.simpleName}: ${it.message}") }
            }
            runCatching { StressQueue(this).add(Extras.stress(parsed)) }
            val now = System.currentTimeMillis()
            // A round that stopped at a file isn't a sync: "Synced" stays at the last whole one, and unlocking tries again.
            if (!round.cutShort) prefs.lastSync = now
            if (round.skipped.isNotEmpty()) WatchState.update { it.copy(problem = "Bad watch file skipped") }
            archive.prune(now)
            Log.i(TAG, "fetched ${fetched.size} files, ${records.size} records" + if (round.cutShort) ", stopped early" else "")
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
        private const val LONG_WAIT_MS = 30 * 60_000L
        private const val SYNC_EVERY_MS = 60 * 60_000L
        private const val BATTERY_EVERY_MS = 15 * 60_000L
        private const val UNLOCK_SYNC_MS = 10 * 60_000L
        private const val AWAY_WORTH_LOGGING_MS = 3 * 60_000L

        /** Raised when a version keeps more from the watch's files than the one before it. */
        private const val ARCHIVE_READ = 1

        private fun send(context: Context, action: String?) {
            if (!WatchPrefs(context).ready) return
            if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return
            runCatching { context.startForegroundService(Intent(context, WatchService::class.java).setAction(action)) }
                .onFailure { Log.w(TAG, "can't start: ${it.javaClass.simpleName}") }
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

/** How long to wait before trying the watch again: doubling from [first] up to [last], and back to [first] when it may be near. */
internal class Backoff(private val first: Long = 2_000L, private val last: Long = 15 * 60_000L) {
    private var next = first

    @Synchronized
    fun take(): Long = next.also { next = minOf(it * 2, last) }

    @Synchronized
    fun reset() {
        next = first
    }
}
