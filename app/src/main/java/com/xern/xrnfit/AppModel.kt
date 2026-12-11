package com.xern.xrnfit

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.xern.xrnfit.data.AppUpdater
import com.xern.xrnfit.data.Hub
import com.xern.xrnfit.data.HubProblem
import com.xern.xrnfit.data.BatterySaver
import com.xern.xrnfit.data.OemAutostart
import com.xern.xrnfit.data.PageCache
import com.xern.xrnfit.data.Person
import com.xern.xrnfit.data.Profile
import com.xern.xrnfit.data.Sex
import com.xern.xrnfit.data.personOf
import com.xern.xrnfit.data.Session
import com.xern.xrnfit.data.SessionStore
import com.xern.xrnfit.data.SignedOut
import com.xern.xrnfit.data.TooSoon
import com.xern.xrnfit.data.askForSession
import com.xern.xrnfit.data.checkDeviceLogin
import com.xern.xrnfit.data.deviceLoginOf
import com.xern.xrnfit.data.docJson
import com.xern.xrnfit.data.normalAddress
import com.xern.xrnfit.health.HealthData
import com.xern.xrnfit.watch.WatchPrefs
import com.xern.xrnfit.watch.WatchRevive
import com.xern.xrnfit.watch.WatchService
import com.xern.xrnfit.scale.DeleteQueue
import com.xern.xrnfit.scale.Pairing
import com.xern.xrnfit.scale.deletionOf
import com.xern.xrnfit.scale.lastKept
import com.xern.xrnfit.scale.ScaleNow
import com.xern.xrnfit.scale.ScalePrefs
import com.xern.xrnfit.scale.ScaleState
import com.xern.xrnfit.scale.Whose
import com.xern.xrnfit.sync.Outcome
import com.xern.xrnfit.sync.UploadJob
import com.xern.xrnfit.sync.Uploader
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer

/** The sign-in, the last copy of each page, and what Settings shows about uploads and the scale. */
class AppModel(app: Application) : AndroidViewModel(app) {
    private val store = SessionStore(app)
    private val pages = ConcurrentHashMap<String, Any>()
    private val disk = PageCache(java.io.File(app.filesDir, "pages"))
    val health = HealthData(app)
    private val uploader = Uploader(app)

    var session by mutableStateOf(store.load())
        private set
    var granted by mutableStateOf<Set<String>>(emptySet())
        private set
    var uploading by mutableStateOf(false)
        private set
    var uploadNote by mutableStateOf(uploader.lastOutcome)
        private set
    var lastUpload by mutableLongStateOf(uploader.lastDone)
        private set

    /** Goes up after each upload, so pages ask the hub again. */
    var uploads by mutableIntStateOf(0)
        private set
    var scaleAddress by mutableStateOf(ScalePrefs(app).address)
        private set

    private val profile = Profile(app)
    var stepsGoal by mutableIntStateOf(profile.stepsGoal)
        private set
    var sleepGoalMin by mutableIntStateOf(profile.sleepGoalMin)
        private set
    var heightCm by mutableIntStateOf(profile.heightCm)
        private set
    var weightGoalKg by mutableStateOf(profile.weightGoalKg)
        private set

    fun changeWeightGoal(kg: Double?) {
        profile.weightGoalKg = kg
        weightGoalKg = profile.weightGoalKg
    }

    fun changeStepsGoal(value: Int) {
        profile.stepsGoal = value
        stepsGoal = profile.stepsGoal
        WatchService.settingsChanged(getApplication())
    }

    fun changeSleepGoal(minutes: Int) {
        profile.sleepGoalMin = minutes
        sleepGoalMin = profile.sleepGoalMin
    }

    fun changeHeight(cm: Int) {
        profile.heightCm = cm.coerceIn(100, 250)
        heightCm = profile.heightCm
        WatchService.settingsChanged(getApplication())
    }

    var birthYear by mutableIntStateOf(profile.birthYear)
        private set
    var birthDate by mutableStateOf(profile.birthDate)
        private set
    var sex by mutableStateOf(profile.sex)
        private set

    /** Height, age and sex together, or null until all three are set. */
    val person: Person? get() = personOf(heightCm, birthYear, sex, java.time.LocalDate.now(), birthDate)

    fun changeBirthDate(date: java.time.LocalDate) {
        profile.birthDate = date
        birthDate = date
        birthYear = profile.birthYear
        WatchService.settingsChanged(getApplication())
    }

    fun changeSex(value: Sex) {
        profile.sex = value
        sex = value
        WatchService.settingsChanged(getApplication())
    }

    val address: String get() = store.lastAddress ?: BuildConfig.DEFAULT_ADDRESS
    val user: String get() = store.lastUser ?: BuildConfig.DEFAULT_USER
    val canReadHealth: Boolean get() = granted.any { it in HealthData.READ }

    private val hub: Hub? get() = session?.let { Hub(it.address, it.cookie, it.token) }

    init {
        if (session != null) UploadJob.start(app)
        renewIfOld()
        // Opening the app brings the watch's link back if Android stopped it, and lets the hourly job try again.
        WatchRevive.reset(app)
        WatchService.start(app)
        // A weighing still waiting for "Save" or "Not me" opens the weigh-in sheet.
        Whose.live(ScalePrefs(app).held, System.currentTimeMillis())?.let { if (ScaleState.flow.value == ScaleNow.Idle) ScaleState.set(ScaleNow.Held(it)) }
    }

    private fun renewIfOld() {
        val held = session ?: return
        if (!held.isOld(System.currentTimeMillis())) return
        viewModelScope.launch {
            runCatching { withContext(Dispatchers.IO) { Hub(held.address, held.cookie).renew() } }
                .onSuccess { keep(held.copy(cookie = it, madeAt = System.currentTimeMillis())) }
        }
    }

    private fun keep(next: Session) {
        store.save(next)
        session = next
    }

    /** Null when signed in, otherwise what to tell the person. A [device] login, when given, is used instead of the password. */
    suspend fun signIn(address: String, user: String, password: String, device: String = ""): String? {
        val where = normalAddress(address, BuildConfig.DEBUG) ?: return "That isn't an https address"
        val name = user.trim()
        val token = if (device.isBlank()) null else deviceLoginOf(device) ?: return "That isn't a device login"
        return try {
            if (token != null) {
                withContext(Dispatchers.IO) { checkDeviceLogin(where, token) }
                keep(Session(where, name, "", System.currentTimeMillis(), token))
            } else {
                val cookie = withContext(Dispatchers.IO) { askForSession(where, name, password) }
                keep(Session(where, name, cookie, System.currentTimeMillis()))
            }
            UploadJob.start(getApplication())
            uploadNow()
            null
        } catch (_: TooSoon) {
            "Too many wrong passwords. Try again in 15 minutes."
        } catch (e: HubProblem) {
            e.message
        }
    }

    fun signOut() {
        UploadJob.stop(getApplication())
        store.forgetCookie()
        session = null
        pages.clear()
        viewModelScope.launch(Dispatchers.IO) { runCatching { disk.clear() } }
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> cached(path: String): T? = pages[path] as T?

    /** The last answer to [path] kept on disk, from before the app was stopped; null when there's none. */
    suspend fun <T : Any> kept(path: String, serializer: KSerializer<T>): T? = withContext(Dispatchers.IO) {
        disk.read(path)?.let { runCatching { docJson.decodeFromString(serializer, it) }.getOrNull() }
    }?.also { pages.putIfAbsent(path, it) }

    suspend fun <T : Any> fetch(path: String, serializer: KSerializer<T>): T {
        val asking = hub ?: throw SignedOut()
        try {
            val doc = withContext(Dispatchers.IO) {
                val answer = asking.get(path)
                docJson.decodeFromString(serializer, answer).also { runCatching { disk.write(path, answer) } }
            }
            pages[path] = doc
            return doc
        } catch (e: SignedOut) {
            signOut()
            throw e
        }
    }

    /** HyperOS's Autostart is off: the watch's service and the notification listener won't start. */
    var autostartOff by mutableStateOf(false)
        private set

    /** Android saves battery on xrnfit (HyperOS's battery saver isn't on "No restrictions"): the watch's service gets stopped. */
    var batteryRestricted by mutableStateOf(false)
        private set

    /** New builds from the hub (data/Updates.kt). */
    val updates = AppUpdater.of(app)

    /** Updated since the app was last opened (HyperOS turns Autostart off on every install), until taken. */
    private var updated = updates.openedNow()

    /** Whether the app was updated since it was last opened; true once. */
    fun takeUpdated(): Boolean = updated.also { updated = false }

    /** The app came to the front: a look for a new build, if the last was a while ago. */
    fun lookForUpdate() {
        updates.resumed()
        if (session == null) return
        viewModelScope.launch { runCatching { updates.checkIfDue() } }
    }

    /** Me → Update: installs a ready build (once Android lets xrnfit install apps), or looks for one. */
    fun tapUpdate() {
        val state = updates.state.value
        if (state is com.xern.xrnfit.data.UpdateState.Checking || state is com.xern.xrnfit.data.UpdateState.Downloading ||
            state == com.xern.xrnfit.data.UpdateState.Installing
        ) return
        viewModelScope.launch {
            when {
                updates.hasReady && !updates.canInstall() -> {
                    updates.askedForPermission()
                    runCatching { getApplication<Application>().startActivity(updates.installPermission()) }
                }
                updates.hasReady -> runCatching { updates.install() }
                else -> runCatching { updates.check() }
            }
        }
    }

    suspend fun refreshPermissions() {
        granted = if (health.available) runCatching { health.granted() }.getOrDefault(emptySet()) else emptySet()
        autostartOff = OemAutostart.enabled(getApplication()) == false
        batteryRestricted = BatterySaver.restricts(getApplication()) == true
    }

    /** Opening the app is a good time to upload: Health Connect always lets an app on screen read. */
    fun uploadNow() {
        if (uploading || session == null) return
        uploading = true
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) { Uploader(getApplication()).run() }
            uploadNote = Uploader.describe(outcome)
            lastUpload = uploader.lastDone
            uploading = false
            uploads += 1
            if (outcome == Outcome.NotSignedIn || outcome == Outcome.LoginRefused) signOut()
        }
    }

    /**
     * Deletes a weighing (a guest's, say): from Health Connect when xrnfit wrote it there, and from
     * the hub through the upload, which keeps trying until the hub has. If it was the last one, the
     * one before becomes the weight the scale's guest check and the watch compare with.
     */
    fun deleteWeighing(w: com.xern.xrnfit.data.Weighing, all: List<com.xern.xrnfit.data.Weighing>) {
        val d = deletionOf(w) ?: return
        val app = getApplication<Application>()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                DeleteQueue(app).add(d)
                if (d.inHealthConnect && health.available) runCatching { health.deleteWeight(d.id) }
                val prefs = ScalePrefs(app)
                if (d.inHealthConnect && d.id == "scale-${prefs.lastWeighedAt}") {
                    val before = lastKept(w, all)
                    prefs.lastKg = before?.kg
                    prefs.lastWeighedAt = before?.at?.let { com.xern.xrnfit.data.epochOf(it) } ?: 0L
                }
            }
            if (uploading) UploadJob.now(app) else uploadNow()
        }
    }

    fun startOver() {
        uploader.startOver()
        uploadNow()
    }

    fun scalePaired(address: String?) {
        scaleAddress = address
    }

    fun forgetScale() {
        Pairing.forget(getApplication())
        scaleAddress = null
    }

    /** Fetch the watch's data now, once it's set up. */
    fun syncWatch() = WatchService.sync(getApplication())
}
