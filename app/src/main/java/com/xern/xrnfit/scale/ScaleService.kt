package com.xern.xrnfit.scale

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothManager
import android.companion.AssociationInfo
import android.companion.CompanionDeviceManager
import android.companion.CompanionDeviceService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.xern.xrnfit.R
import com.xern.xrnfit.data.Profile
import com.xern.xrnfit.data.Sex
import com.xern.xrnfit.data.kg
import com.xern.xrnfit.health.HealthData
import com.xern.xrnfit.sync.UploadJob
import com.xern.xrnfit.sync.openApp
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val TAG = "xrnfit-scale"
private const val CHANNEL = "scale"
private const val WORKING = 10
private const val WEIGHED = 11
private const val ASKING = 12
private const val ASK_CHANNEL = "scale-ask"
private const val ACTION_SAVE = "com.xern.xrnfit.scale.SAVE"
private const val ACTION_NOT_ME = "com.xern.xrnfit.scale.NOT_ME"
private const val EXTRA_ID = "id"
private const val EXTRA_ADDRESS = "address"
private const val EXTRA_WOKEN = "woken"
private const val EXTRA_QUIET = "quiet"
private const val WOKEN_MS = 60_000L // the scale lit up: it's weighing someone now or not at all
private const val ASKED_MS = 120_000L // "Weigh in" pressed: time to walk over and step on
private const val QUIET_AFTER_MS = 120_000L // still lit after a weighing isn't a second one
private const val RETRY_MS = 1_000L

/**
 * Weighs once and stops: connects to the paired scale, follows the weighing, and saves it to Health
 * Connect and the queue for the hub. It's a foreground service because the scale may wake it while
 * the app is closed, and Android only keeps a Bluetooth conversation going for one.
 */
class ScaleService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var running = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(WORKING, working("Step on the scale"), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: RuntimeException) {
            // Android 14 refuses a connected-device service without the Nearby devices permission.
            Log.w(TAG, "can't run in the foreground: ${e.javaClass.simpleName}")
            ScaleState.set(ScaleNow.Failed("Allow xrnfit to use nearby devices, in Settings"))
            stopSelf()
            return START_NOT_STICKY
        }
        val prefs = ScalePrefs(this)
        val address = intent?.getStringExtra(EXTRA_ADDRESS) ?: prefs.address
        val woken = intent?.getBooleanExtra(EXTRA_WOKEN, false) ?: false
        val justWeighed = System.currentTimeMillis() - maxOf(prefs.lastWeighedAt, prefs.lastReadAt) < QUIET_AFTER_MS
        if (running) return START_NOT_STICKY
        if (address == null || (woken && justWeighed)) {
            finish()
            return START_NOT_STICKY
        }
        running = true
        scope.launch {
            try {
                weigh(address, if (woken) WOKEN_MS else ASKED_MS, woken)
            } catch (e: CancellationException) {
                throw e // stopped from the weigh-in sheet
            } catch (e: Exception) {
                Log.w(TAG, "weighing stopped: ${e.javaClass.simpleName}")
                ScaleState.set(ScaleNow.Failed("Something went wrong talking to the scale"))
            } finally {
                running = false
                finish()
            }
        }
        return START_NOT_STICKY
    }

    private fun finish() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun weigh(address: String, budgetMs: Long, woken: Boolean) {
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            ScaleState.set(ScaleNow.Failed("Allow xrnfit to use nearby devices, in Settings"))
            return
        }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) {
            ScaleState.set(ScaleNow.Failed("Bluetooth is off"))
            return
        }
        // The scan that paired it saw the real address type; Android keeps that scan with the pairing.
        val seen = runCatching {
            getSystemService(CompanionDeviceManager::class.java).myAssociations
                .firstOrNull { it.deviceMacAddress?.toString().equals(address, ignoreCase = true) }
                ?.associatedDevice?.bleDevice?.device
        }.getOrNull()
        val device = seen ?: adapter.getRemoteLeDevice(address, connectAddressType(null))
        Log.i(TAG, "connecting as ${if (seen != null) "seen at pairing" else "public"}")
        ScaleState.set(ScaleNow.Waiting)
        // Who's weighing, so the scale's own body fat is the owner's.
        val profile = Profile(this).person()?.let { ScaleProfile(it.sex == Sex.FEMALE, it.age, it.heightCm) }
        val deadline = System.currentTimeMillis() + budgetMs
        var reading: Reading? = null
        while (reading == null && System.currentTimeMillis() < deadline) {
            reading = ScaleLink(this, device, profile) { kg ->
                ScaleState.set(ScaleNow.Measuring(kg))
                runCatching { notes(this).notify(WORKING, working(kg(kg))) }
            }.weigh(deadline - System.currentTimeMillis())
            if (reading == null) delay(RETRY_MS)
        }
        if (reading == null) {
            ScaleState.set(if (woken) ScaleNow.Idle else ScaleNow.Failed("The scale didn't answer. Step on it to wake it."))
            return
        }
        save(reading)
    }

    private suspend fun save(r: Reading) {
        val at = System.currentTimeMillis()
        val weighed = Weighed("scale-$at", at, r.kg, r.impedance, r.impedance2, r.fat)
        val prefs = ScalePrefs(this)
        prefs.lastReadAt = at
        val watched = ScaleState.watched
        val verdict = synchronized(heldLock) { Whose.weighed(weighed, prefs.lastKg, prefs.held, at, asked = watched).also { prefs.held = it.held } }
        if (verdict.save == null) {
            ScaleState.set(ScaleNow.Held(weighed))
            // On the sheet, the sheet asks; the notification only if it's gone by then.
            if (!watched || !ScaleState.watched) ScaleAnswer.ask(this, weighed)
            return
        }
        keep(this, weighed)
        ScaleState.set(ScaleNow.Saved(weighed))
    }

    private fun working(text: String): Notification {
        notes(this)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("Weighing")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openApp(this))
            .build()
    }

    companion object {
        /** Stops a weighing nobody has stepped on yet: the sheet was closed while it waited. */
        fun stop(context: Context) {
            context.stopService(Intent(context, ScaleService::class.java))
            ScaleState.set(ScaleNow.Idle)
        }

        fun start(context: Context, address: String?, woken: Boolean) {
            if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                ScaleState.set(ScaleNow.Failed("Allow xrnfit to use nearby devices, in Settings"))
                return
            }
            val intent = Intent(context, ScaleService::class.java)
                .putExtra(EXTRA_ADDRESS, address)
                .putExtra(EXTRA_WOKEN, woken)
            context.startForegroundService(intent)
        }
    }
}

// The service and ScaleAnswer both change the held weighing; they run in the same process.
private val heldLock = Any()

/**
 * Saves a weighing as the owner's: to the hub's queue, Health Connect, and the weight the watch is
 * sent. [quiet] when the weigh-in sheet said Save and shows it was saved itself.
 */
private suspend fun keep(context: Context, w: Weighed, quiet: Boolean = false) {
    ScaleQueue(context).add(w)
    ScalePrefs(context).apply {
        // A held weighing saved after a newer one doesn't become the last.
        if (w.at >= lastWeighedAt) {
            lastWeighedAt = w.at
            lastKg = w.kg
        }
    }
    // Without the write permission it still reaches the hub; Health Connect just won't have it.
    runCatching { HealthData(context).takeIf { it.available }?.saveWeight(w.at, w.kg, w.id) }
        .onFailure { Log.i(TAG, "not in Health Connect: ${it.javaClass.simpleName}") }
    if (!quiet && !ScaleState.watched) runCatching { notes(context).notify(WEIGHED, weighedNote(context, w.kg)) }
    UploadJob.now(context)
}

private fun notes(context: Context): NotificationManagerCompat = NotificationManagerCompat.from(context).also {
    it.createNotificationChannel(
        NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW).setName("Weighing").build(),
    )
    it.createNotificationChannel(
        NotificationChannelCompat.Builder(ASK_CHANNEL, NotificationManagerCompat.IMPORTANCE_DEFAULT).setName("Confirm weighing").build(),
    )
}

private fun weighedNote(context: Context, value: Double): Notification = NotificationCompat.Builder(context, CHANNEL)
    .setSmallIcon(R.drawable.ic_notify)
    .setContentTitle(kg(value))
    .setContentText("Saved")
    .setAutoCancel(true)
    .setTimeoutAfter(15 * 60_000L)
    .setContentIntent(openApp(context))
    .build()

/** A held weighing's question: the figure, "Save" and "Not me". Dismissing it is "Not me". */
private fun askNote(context: Context, w: Weighed): Notification {
    fun answer(save: Boolean) = PendingIntent.getBroadcast(
        context, 0, ScaleAnswer.intent(context, w.id, save), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    return NotificationCompat.Builder(context, ASK_CHANNEL)
        .setSmallIcon(R.drawable.ic_notify)
        .setContentTitle(kg(w.kg))
        .setWhen(w.at)
        .setShowWhen(true)
        .setContentIntent(openApp(context))
        .addAction(0, "Save", answer(save = true))
        .addAction(0, "Not me", answer(save = false))
        .setDeleteIntent(answer(save = false))
        .setTimeoutAfter(Whose.HELD_MS)
        .build()
}

/** "Save" or "Not me" on a held weighing, from its notification or the Health tab. */
class ScaleAnswer : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(EXTRA_ID) ?: return
        val save = when (intent.action) {
            ACTION_SAVE -> true
            ACTION_NOT_ME -> false
            else -> return
        }
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                answer(app, id, save, intent.getBooleanExtra(EXTRA_QUIET, false))
            } catch (e: Exception) {
                Log.w(TAG, "answer failed: ${e.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun answer(context: Context, id: String, save: Boolean, quiet: Boolean) {
        val prefs = ScalePrefs(context)
        val verdict = synchronized(heldLock) {
            Whose.answered(id, save, prefs.held, System.currentTimeMillis()).also { prefs.held = it.held }
        }
        // Left alone when a newer weighing has taken its place: the notification asks about that one.
        if (verdict.held == null) NotificationManagerCompat.from(context).cancel(ASKING)
        val shown = ScaleState.flow.value
        val showing = shown is ScaleNow.Held && shown.weighed.id == id
        val saved = verdict.save
        if (saved != null) {
            keep(context, saved, quiet)
            if (showing || shown == ScaleNow.Idle) ScaleState.set(ScaleNow.Saved(saved))
        } else if (showing) {
            ScaleState.set(ScaleNow.Idle)
        }
    }

    companion object {
        /** Asks about a held weighing in a notification: Save, or Not me. */
        fun ask(context: Context, w: Weighed) {
            // Android drops a note without POST_NOTIFICATIONS; checked here so lint sees the check.
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            runCatching { notes(context).notify(ASKING, askNote(context, w)) }
        }

        /** [quiet]: answered on the weigh-in sheet, which shows the outcome itself. */
        fun intent(context: Context, id: String, save: Boolean, quiet: Boolean = false): Intent =
            Intent(context, ScaleAnswer::class.java).setAction(if (save) ACTION_SAVE else ACTION_NOT_ME).putExtra(EXTRA_ID, id).putExtra(EXTRA_QUIET, quiet)
    }
}

/**
 * Android calls this when the paired scale lights up, even with xrnfit closed. Android 16 added
 * onDevicePresenceEvent, but 16 and 17 still send this one beside it whatever the app targets
 * (CDM's DevicePresenceProcessor sends both), and 14 and 15 send only this, so overriding just this
 * one starts one weighing a wake on every version.
 */
class ScalePresence : CompanionDeviceService() {
    @Deprecated("Android 16's onDevicePresenceEvent comes as well; this one alone reaches 14 and 15")
    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        val address = associationInfo.deviceMacAddress?.toString()?.uppercase(Locale.ROOT) ?: return
        Log.i(TAG, "scale appeared")
        ScaleService.start(this, address, woken = true)
    }
}
