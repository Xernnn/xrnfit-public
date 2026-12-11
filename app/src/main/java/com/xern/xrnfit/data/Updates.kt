package com.xern.xrnfit.data

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import com.xern.xrnfit.Landing
import com.xern.xrnfit.R
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/*
 * Updates without the cable. The hub keeps xrnfit's releases as it keeps the keyboard's
 * (GET api/xrnfit/update, which scripts/release.py publishes). The hourly upload job and the app's
 * opening look for a newer build; one is downloaded (picking up where a download broke off),
 * checked (its size and SHA-256 as app.json says, then the package, the build, and a signer equal
 * to this app's), and kept until Me → Update is tapped, which hands it to Android's installer. A
 * notification says when one is ready. Nothing installs by itself: a question the phone asks would
 * wait for nobody, and the restart would land mid-use.
 *
 * HyperOS turns Autostart off after every install, which stops the watch's service coming back, so
 * the first opening after an update lands on Devices while Autostart is off (AppModel.takeUpdated).
 */

const val UPDATE_PATH = "api/xrnfit/update"
const val MAX_APK_BYTES = 200L * 1024 * 1024
private val APK_NAME = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,80}\\.apk")
private val SHA256 = Regex("[0-9a-f]{64}")
private val VERSION_NAME = Regex("[0-9]{1,6}(?:\\.[0-9]{1,6}){0,3}")

/** Automatic looks (the hourly job, the app coming to the front) are never closer together than this. */
const val AUTO_GAP_MS = 10 * 60_000L

/** What the hub says of the newest release: app.json as scripts/release.py wrote it. */
@Serializable
data class Release(
    val versionCode: Long = 0,
    val versionName: String = "",
    val apk: String = "",
    val size: Long = 0,
    val sha256: String = "",
)

/** [text] as a release this app would fetch, or null: a plain APK name, a sane size and a SHA-256, as the hub checks too. */
fun parseRelease(text: String): Release? =
    runCatching { docJson.decodeFromString(Release.serializer(), text) }.getOrNull()?.takeIf {
        it.versionCode in 1..Int.MAX_VALUE.toLong() && VERSION_NAME.matches(it.versionName) && APK_NAME.matches(it.apk) &&
            it.size in 1..MAX_APK_BYTES && SHA256.matches(it.sha256)
    }

/** The release to offer: one newer than the build on this phone by versionCode, the only thing Android takes as an update. */
fun newer(release: Release?, installedCode: Long): Release? = release?.takeIf { it.versionCode > installedCode }

/** Whether an automatic look fetches [release]: not a build that failed its checks, until a tap asks again. */
fun worthFetching(release: Release, refusedCode: Long, manual: Boolean): Boolean = manual || release.versionCode != refusedCode

/** Whether an automatic look is due: [gapMs] after the last, or at once when the clock went back. */
fun due(lastLook: Long, now: Long, gapMs: Long = AUTO_GAP_MS): Boolean = now < lastLook || now - lastLook >= gapMs

/** Whether the app was updated since it was last opened: it last opened at an older build. Never the first opening. */
fun updatedSince(lastOpened: Long, installed: Long): Boolean = lastOpened in 1 until installed

fun sha256Of(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Whether [file] is the release's APK byte for byte: its size and SHA-256. */
fun wholeApk(file: File, release: Release): Boolean = file.isFile && file.length() == release.size && sha256Of(file) == release.sha256

/**
 * Why a downloaded APK mustn't go over this app, as a short label, or null when it may: another
 * package, another build than app.json named, or another signer. Android refuses another signer
 * anyway, but only after the tap, and then says little.
 */
fun refusal(packageName: String?, versionCode: Long?, signers: Set<String>, ours: String, ourSigners: Set<String>, release: Release): String? = when {
    packageName == null || versionCode == null -> "Not an app"
    packageName != ours -> "Another app"
    versionCode != release.versionCode -> "Wrong build"
    signers.isEmpty() || signers != ourSigners -> "Wrong signer"
    else -> null
}

/** A download that came whole but not as app.json says, twice. */
class Damaged : IOException("Damaged")

/** What went wrong, as the Update row says it. */
fun failureLabel(e: Exception): String = when (e) {
    is SignedOut -> "Sign in again"
    is NotReached, is NotOwner -> "No access"
    is TooSoon -> "Too many tries"
    is NoSpace -> "No space"
    is DownloadStalled, is DownloadBroke -> "Download failed"
    is Unreachable -> "No answer"
    is Refused -> "Server ${e.code}"
    is Damaged -> "Damaged"
    else -> "Failed"
}

/** Waits between tries of a download that broke off: on mobile data it often comes back in a minute. */
val DOWNLOAD_WAITS_MS = listOf(2_000L, 5_000L, 15_000L, 30_000L, 60_000L)
private const val SPARE_BYTES = 8L * 1024 * 1024 // room left beside the APK, and for copying it to the installer

/** A failure worth another try: the network, or the server for a moment (a restart behind Funnel). */
private fun passing(e: HubProblem): Boolean =
    e is DownloadStalled || e is DownloadBroke || e is Unreachable || (e is Refused && e.code in 500..599)

/**
 * The release's APK in [dir], from what's already there when it's whole, as the hub app fetches the
 * keyboard's. A download that breaks off keeps its part and resumes from it after each of [waits],
 * and a part that comes out damaged is fetched again once from the start. [room] is the free space
 * where it's written.
 */
suspend fun fetchRelease(
    hub: Hub, dir: File, release: Release, waits: List<Long> = DOWNLOAD_WAITS_MS,
    readTimeoutMs: Int? = null, room: () -> Long = { dir.usableSpace }, progress: (Long) -> Unit = {},
): File {
    dir.mkdirs()
    val file = File(dir, release.apk)
    if (wholeApk(file, release)) return file
    val part = File(dir, "${release.apk}.part")
    val tagFile = File(dir, "${release.apk}.etag")
    // One release is enough to keep, with the part of this one that broke off.
    dir.listFiles()?.filter { it != part && it != tagFile }?.forEach { it.delete() }
    if (part.length() > release.size) part.delete()
    var tries = 0
    var fresh = false
    while (true) {
        if (room() < release.size - part.length() + SPARE_BYTES) throw NoSpace()
        val tag = tagFile.takeIf { it.isFile && part.isFile }?.readText()?.trim()?.takeIf { it.isNotEmpty() }
        try {
            hub.download(
                "$UPDATE_PATH/${release.apk}", part, release.size, tag, readTimeoutMs ?: DOWNLOAD_READ_TIMEOUT,
                onStart = { etag -> if (etag != null) tagFile.writeText(etag) else tagFile.delete() },
                onBytes = progress,
            )
        } catch (e: HubProblem) {
            if (!passing(e) || tries >= waits.size) throw e
            delay(waits[tries++])
            continue
        }
        if (wholeApk(part, release)) break
        part.delete()
        tagFile.delete()
        if (fresh) throw Damaged()
        fresh = true // once more, from nothing
    }
    tagFile.delete()
    if (!part.renameTo(file)) throw IOException("couldn't keep it")
    return file
}

/** What Me → Update says: short labels only. */
sealed class UpdateState {
    data object Unknown : UpdateState()
    data object Checking : UpdateState()
    data class Downloading(val percent: Int) : UpdateState()
    data object UpToDate : UpdateState()
    data class Ready(val versionName: String) : UpdateState()
    data object Installing : UpdateState()
    /** "No answer", "Damaged", "Wrong signer", "Allow installs", "Not confirmed"… */
    data class Failed(val label: String) : UpdateState()
}

const val ALLOW_INSTALLS = "Allow installs"

/** The one updater of this process: the upload job, the pages and the installer's answer share it. */
class AppUpdater private constructor(context: Context) {
    private val context = context.applicationContext
    private val prefs = this.context.getSharedPreferences("update", Context.MODE_PRIVATE)
    private val dir = File(this.context.cacheDir, "update")
    private val mutex = Mutex()

    /** The checked build waiting for a tap, kept across restarts; its file is checked again before it goes. */
    @Volatile private var ready: Release? = prefs.getString(READY, null)?.let(::parseRelease)?.takeIf(::stillReady)
    private val _state = MutableStateFlow<UpdateState>(ready?.let { UpdateState.Ready(it.versionName) } ?: UpdateState.Unknown)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    /** Whether a tap installs (a build is ready), rather than looks. */
    val hasReady: Boolean get() = ready?.let(::stillReady) == true

    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Android's page where the owner lets xrnfit install apps; the next tap goes through. */
    fun installPermission(): Intent =
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun askedForPermission() {
        _state.value = UpdateState.Failed(ALLOW_INSTALLS)
    }

    /** Back in front: the permission may have been given on Android's page meanwhile. */
    fun resumed() {
        val kept = ready
        if (_state.value == UpdateState.Failed(ALLOW_INSTALLS) && kept != null && canInstall()) _state.value = UpdateState.Ready(kept.versionName)
    }

    /**
     * Whether the app was updated since it was last opened, through here or by a cable; it opens at
     * this build from now on. HyperOS turns Autostart off on every install.
     */
    fun openedNow(): Boolean {
        val installed = installedCode()
        val last = prefs.getLong(OPENED, 0)
        if (last != installed) prefs.edit().putLong(OPENED, installed).apply()
        return updatedSince(last, installed)
    }

    /** The hourly job and the app's opening: looks if the last look was long enough ago, and tells once a build is ready. */
    suspend fun checkIfDue(): Unit = withContext(Dispatchers.IO) {
        if (_state.value == UpdateState.Installing || !due(prefs.getLong(LOOKED, 0), System.currentTimeMillis())) return@withContext
        if (!mutex.tryLock()) return@withContext // already looking
        try {
            look(manual = false)?.let(::tell)
        } finally {
            mutex.unlock()
        }
    }

    /** A tap on the row: looks now. */
    suspend fun check(): Unit = withContext(Dispatchers.IO) {
        mutex.withLock { look(manual = true) }
    }

    private suspend fun look(manual: Boolean): Release? {
        prefs.edit().putLong(LOOKED, System.currentTimeMillis()).apply()
        val session = SessionStore(context).load() ?: return fail("Sign in again", manual)
        val hub = Hub(session.address, session.cookie, session.token)
        if (manual || _state.value !is UpdateState.Ready) _state.value = UpdateState.Checking
        val release = try {
            parseRelease(hub.get(UPDATE_PATH)) ?: return fail("Bad release", manual)
        } catch (e: Refused) {
            if (e.code != 404) return fail(failureLabel(e), manual)
            null // nothing published yet
        } catch (e: HubProblem) {
            return fail(failureLabel(e), manual)
        }
        val offered = newer(release, installedCode()) ?: run {
            drop()
            _state.value = UpdateState.UpToDate
            return null
        }
        if (!worthFetching(offered, prefs.getLong(REFUSED, 0), manual)) {
            return fail(prefs.getString(REFUSED_LABEL, null) ?: "Damaged", manual)
        }
        var shown = -1
        val file = try {
            fetchRelease(hub, dir, offered) { got ->
                val percent = (got * 100 / offered.size.coerceAtLeast(1)).toInt().coerceIn(0, 100)
                if (percent != shown && (manual || _state.value !is UpdateState.Ready)) {
                    shown = percent
                    _state.value = UpdateState.Downloading(percent)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return fail(failureLabel(e), manual)
        }
        problemWith(file, offered)?.let { label ->
            file.delete()
            ready = null
            prefs.edit().putLong(REFUSED, offered.versionCode).putString(REFUSED_LABEL, label).remove(READY).apply()
            _state.value = UpdateState.Failed(label)
            return null
        }
        ready = offered
        prefs.edit().putString(READY, docJson.encodeToString(Release.serializer(), offered)).apply()
        _state.value = UpdateState.Ready(offered.versionName)
        return offered
    }

    /** A failed look: an automatic one leaves a build that's still ready as it was. */
    private fun fail(label: String, manual: Boolean): Release? {
        val kept = ready?.takeIf { !manual && stillReady(it) }
        _state.value = kept?.let { UpdateState.Ready(it.versionName) } ?: UpdateState.Failed(label)
        return null
    }

    private fun stillReady(release: Release): Boolean =
        release.versionCode > installedCode() && File(dir, release.apk).length() == release.size

    private fun drop() {
        ready = null
        prefs.edit().remove(READY).apply()
        dir.deleteRecursively()
        NotificationManagerCompat.from(context).cancel(NOTE_TAG, 1)
    }

    /** Hands the ready build to Android's installer, from a tap (Android may ask, and that needs the app in front). */
    suspend fun install(): Unit = withContext(Dispatchers.IO) {
        mutex.withLock {
            var release = ready?.takeIf(::stillReady)
            if (release == null || !wholeApk(File(dir, release.apk), release)) release = look(manual = true) ?: return@withLock
            val file = File(dir, release.apk)
            problemWith(file, release)?.let {
                _state.value = UpdateState.Failed(it)
                return@withLock
            }
            if (!canInstall()) {
                _state.value = UpdateState.Failed(ALLOW_INSTALLS)
                return@withLock
            }
            commit(file, release)
        }
    }

    private fun commit(file: File, release: Release) {
        val installer = context.packageManager.packageInstaller
        // An older try may still be waiting for an answer; only the newest may ask.
        installer.mySessions.forEach { old -> runCatching { installer.abandonSession(old.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
        }
        var id = -1
        try {
            id = installer.createSession(params)
            installer.openSession(id).use { session ->
                session.openWrite("xrnfit.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                _state.value = UpdateState.Installing
                session.commit(UpdateResultReceiver.sender(context, id))
            }
            Log.i(TAG, "${release.versionName} handed to the installer")
        } catch (e: Exception) {
            Log.w(TAG, "install not started: ${e.javaClass.simpleName}")
            if (id != -1) runCatching { installer.abandonSession(id) }
            _state.value = UpdateState.Failed("Not installed")
        }
    }

    /** From [UpdateResultReceiver]. */
    fun answered(status: Int, confirm: Intent?) {
        when (status) {
            // A tap started this, so the app is in front and may show Android's question.
            PackageInstaller.STATUS_PENDING_USER_ACTION -> confirm?.let { runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            PackageInstaller.STATUS_SUCCESS -> Unit // Android replaces this process with the new build
            PackageInstaller.STATUS_FAILURE_ABORTED -> _state.value = UpdateState.Failed("Not confirmed")
            else -> _state.value = UpdateState.Failed("Not installed")
        }
    }

    /** Why [file] mustn't go over this app, or null. */
    private fun problemWith(file: File, release: Release): String? {
        val pm = context.packageManager
        val archive = pm.getPackageArchiveInfo(file.path, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
        val mine = pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()))
        return refusal(
            archive?.packageName, archive?.let(PackageInfoCompat::getLongVersionCode), archive?.let(::signers).orEmpty(),
            context.packageName, signers(mine), release,
        )
    }

    /**
     * A ready build is said once, in a quiet notification that opens Me. It counts as said only once
     * the notification could go out: while notifications are off it isn't, so the build is still
     * announced on the next check after they're allowed.
     */
    private fun tell(release: Release) {
        if (prefs.getLong(TOLD, 0) == release.versionCode) return
        // Android drops a note without POST_NOTIFICATIONS; checked here so lint sees the check.
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val notes = NotificationManagerCompat.from(context)
        if (!notes.areNotificationsEnabled()) return
        prefs.edit().putLong(TOLD, release.versionCode).apply()
        notes.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW).setName("Updates").build(),
        )
        val note = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notify)
            .setContentTitle("Update ready")
            .setContentText(release.versionName)
            .setContentIntent(Landing.intent(context, Landing.ME))
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .build()
        runCatching { notes.notify(NOTE_TAG, 1, note) }
    }

    private fun installedCode(): Long =
        runCatching { PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0)) }.getOrDefault(Long.MAX_VALUE)

    companion object {
        private const val TAG = "xrnfit-update"
        private const val READY = "ready"
        private const val LOOKED = "looked"
        private const val REFUSED = "refused"
        private const val REFUSED_LABEL = "refusedLabel"
        private const val TOLD = "told"
        private const val OPENED = "opened"
        private const val CHANNEL = "updates"
        private const val NOTE_TAG = "update"

        @Volatile private var one: AppUpdater? = null

        fun of(context: Context): AppUpdater = one ?: synchronized(this) { one ?: AppUpdater(context).also { one = it } }

        private fun signers(info: PackageInfo): Set<String> =
            info.signingInfo?.apkContentsSigners.orEmpty().map(Signature::toCharsString).toSet()
    }
}

/**
 * Where Android's installer says how it went: a question it wants answered, or the outcome. Not
 * exported: only the installer, through the PendingIntent [sender] makes, reaches it.
 */
class UpdateResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        AppUpdater.of(context).answered(status, IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java))
    }

    companion object {
        fun sender(context: Context, session: Int): IntentSender = PendingIntent.getBroadcast(
            context, session, Intent(context, UpdateResultReceiver::class.java).setPackage(context.packageName),
            // Mutable: the installer writes the result into it.
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ).intentSender
    }
}
