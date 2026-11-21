package com.xern.xrnfit

import android.app.Application
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.xern.xrnfit.data.Hub
import com.xern.xrnfit.data.HubProblem
import com.xern.xrnfit.data.Person
import com.xern.xrnfit.data.Profile
import com.xern.xrnfit.data.Sex
import com.xern.xrnfit.data.personOf
import com.xern.xrnfit.data.Session
import com.xern.xrnfit.data.SessionStore
import com.xern.xrnfit.data.SignedOut
import com.xern.xrnfit.data.TooSoon
import com.xern.xrnfit.data.askForSession
import com.xern.xrnfit.data.docJson
import com.xern.xrnfit.data.normalAddress
import com.xern.xrnfit.health.GADGETBRIDGE
import com.xern.xrnfit.health.HealthData
import com.xern.xrnfit.watch.WatchPrefs
import com.xern.xrnfit.watch.WatchService
import com.xern.xrnfit.scale.Pairing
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
    var lastUpload by mutableStateOf(uploader.lastDone)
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

    private val hub: Hub? get() = session?.let { Hub(it.address, it.cookie) }

    init {
        if (session != null) UploadJob.start(app)
        renewIfOld()
        // Opening the app brings the watch's link back if Android stopped it.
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

    /** Null when signed in, otherwise what to tell the person. */
    suspend fun signIn(address: String, user: String, password: String): String? {
        val where = normalAddress(address, BuildConfig.DEBUG) ?: return "That isn't an https address"
        val name = user.trim()
        return try {
            val cookie = withContext(Dispatchers.IO) { askForSession(where, name, password) }
            keep(Session(where, name, cookie, System.currentTimeMillis()))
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
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> cached(path: String): T? = pages[path] as T?

    suspend fun <T : Any> fetch(path: String, serializer: KSerializer<T>): T {
        val asking = hub ?: throw SignedOut()
        try {
            val doc = withContext(Dispatchers.IO) { docJson.decodeFromString(serializer, asking.get(path)) }
            pages[path] = doc
            return doc
        } catch (e: SignedOut) {
            signOut()
            throw e
        }
    }

    suspend fun refreshPermissions() {
        granted = if (health.available) runCatching { health.granted() }.getOrDefault(emptySet()) else emptySet()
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
            if (outcome == Outcome.NotSignedIn) signOut()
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

    val gadgetbridgeInstalled: Boolean
        get() = runCatching { getApplication<Application>().packageManager.getPackageInfo(GADGETBRIDGE, 0) }.isSuccess

    /** Fetch the watch's data now: xrnfit's own link once it's set up, else Gadgetbridge's Intent API. */
    fun syncWatch() {
        val app = getApplication<Application>()
        if (WatchPrefs(app).ready) {
            WatchService.sync(app)
            return
        }
        val ask = Intent("nodomain.freeyourgadget.gadgetbridge.command.ACTIVITY_SYNC").setPackage(GADGETBRIDGE)
        app.sendBroadcast(ask)
    }
}
