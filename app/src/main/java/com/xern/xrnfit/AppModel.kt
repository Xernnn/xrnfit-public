package com.xern.xrnfit

import com.xern.xrnfit.data.HealthNow
import com.xern.xrnfit.data.weekOf
import com.xern.xrnfit.sync.RemovedSleep
import com.xern.xrnfit.sync.RemovedSleeps
import com.xern.xrnfit.sync.Midnight
import com.xern.xrnfit.sync.Moments
import com.xern.xrnfit.sync.TodayState
import com.xern.xrnfit.sync.TodayStore
import com.xern.xrnfit.watch.ToWatch
import com.xern.xrnfit.watch.WatchAssociation
import com.xern.xrnfit.watch.WatchBus
import com.xern.xrnfit.widget.StepsWidget
import java.time.LocalDate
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
import com.xern.xrnfit.data.normalAddress
import com.xern.xrnfit.data.otherAccount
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
import com.xern.xrnfit.data.HubDocs
import com.xern.xrnfit.sync.Shown
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer

/** The longest a page's stale document waits for the upload opening the app makes, before asking anyway. */
private const val UPLOAD_WAIT_MS = 3_000L

/**
 * Signing in as [next]: when that's another hub or account than the last kept ([otherAccount]), what's
 * kept of the last one goes first. Signed out in the background (a login the hub refused) its
 * documents are still there, past years and all: none may show for the new one, nor the stress it
 * was sent count as sent to the new hub ([forgetSentStress]).
 */
internal suspend fun leaveLastAccount(lastAddress: String?, lastUser: String?, next: Session, docs: HubDocs, forgetSentStress: () -> Unit) {
    if (!otherAccount(lastAddress, lastUser, next.address, next.user)) return
    docs.clear()
    forgetSentStress()
}

/** What the Devices tab warns about: HyperOS's Autostart off, Android saving battery on xrnfit, the watch not a companion device. */
internal data class PhoneChecks(val autostartOff: Boolean, val batteryRestricted: Boolean, val watchUnlinked: Boolean)

/**
 * The checks behind [PhoneChecks], each a call into Android (the package manager, the power manager,
 * the companion device manager), made on [io]: they run on every resume, from the main thread.
 */
internal suspend fun phoneChecks(io: CoroutineDispatcher, autostart: () -> Boolean?, battery: () -> Boolean?, unlinked: () -> Boolean): PhoneChecks =
    withContext(io) { PhoneChecks(autostartOff = autostart() == false, batteryRestricted = battery() == true, watchUnlinked = unlinked()) }

/** The sign-in, the last copy of each page, and what Settings shows about uploads and the scale. */
class AppModel(app: Application) : AndroidViewModel(app) {
    private val store = SessionStore(app)

    /** The hub's documents, shared with Moments and kept fresh by the uploads ([HubDocs]). */
    val docs = HubDocs.of(app)
    val health = HealthData(app)
    private val uploader = Uploader(app)

    /** Whether a sign-in is kept, known without opening it, so the first frame needn't wait for the keystore. */
    var signedIn by mutableStateOf(store.signedIn)
        private set

    /** The sign-in itself, opened off the main thread just after; null until then, and when signed out. */
    var session by mutableStateOf<Session?>(null)
        private set
    var granted by mutableStateOf<Set<String>>(emptySet())
        private set
    var uploading by mutableStateOf(false)
        private set
    var uploadNote by mutableStateOf(uploader.lastOutcome)
        private set
    var lastUpload by mutableLongStateOf(uploader.lastDone)
        private set

    /** Goes up after each upload that sent something. */
    var uploads by mutableIntStateOf(0)
        private set

    /** Set as the app comes to the front, until the upload that opening it makes has begun ([comingBack]). */
    private val uploadDue = MutableStateFlow(false)
    private val uploadRunning = MutableStateFlow(false)
    var scaleAddress by mutableStateOf(ScalePrefs(app).address)
        private set

    private val profile = Profile(app)
    var stepsGoal by mutableIntStateOf(profile.stepsGoal)
        private set
    var sleepGoalMin by mutableIntStateOf(profile.sleepGoalMin)
        private set

    /** The watch's calorie goal now, and whether the owner set it (else it follows the steps goal). */
    var energyGoal by mutableIntStateOf(profile.energyGoalNow)
        private set
    var energyGoalSet by mutableStateOf(profile.energyGoal != null)
        private set
    var heightCm by mutableIntStateOf(profile.heightCm)
        private set
    var weightGoalKg by mutableStateOf(profile.weightGoalKg)
        private set

    fun changeWeightGoal(kg: Double?) {
        profile.weightGoalKg = kg
        weightGoalKg = profile.weightGoalKg
    }

    /** The watch's calorie goal; null to follow the steps goal again. */
    fun changeEnergyGoal(value: Int?) {
        profile.energyGoal = value
        energyGoal = profile.energyGoalNow
        energyGoalSet = profile.energyGoal != null
        WatchService.settingsChanged(getApplication())
    }

    fun changeStepsGoal(value: Int) {
        profile.stepsGoal = value
        stepsGoal = profile.stepsGoal
        energyGoal = profile.energyGoalNow
        WatchService.settingsChanged(getApplication())
        StepsWidget.refresh(getApplication())
        // The hub has it for the laptop's bar; sent with the next upload's look at today.
        viewModelScope.launch { Moments.run(getApplication()) }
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

    init {
        // A weighing still waiting for "Save" or "Not me" opens the weigh-in sheet.
        Whose.live(ScalePrefs(app).held, System.currentTimeMillis())?.let { if (ScaleState.flow.value == ScaleNow.Idle) ScaleState.set(ScaleNow.Held(it)) }
        // The keystore and the system services answer off the main thread, after the first frame.
        viewModelScope.launch {
            val held = withContext(Dispatchers.IO) { store.load() }
            // Unless a sign-in on the page beat it here.
            if (session == null) {
                session = held
                if (held == null) signedIn = false
            }
            withContext(Dispatchers.IO) {
                if (held != null) UploadJob.start(app)
                // Opening the app brings the watch's link back if Android stopped it, and lets the hourly job try again.
                WatchRevive.reset(app)
                WatchService.start(app)
                Midnight.arm(app)
            }
            renewIfOld(held)
        }
    }

    private suspend fun renewIfOld(held: Session?) {
        if (held == null || !held.isOld(System.currentTimeMillis())) return
        runCatching { withContext(Dispatchers.IO) { Hub(held.address, held.cookie).renew() } }
            .onSuccess { keep(held.copy(cookie = it, madeAt = System.currentTimeMillis())) }
    }

    private fun keep(next: Session) {
        store.save(next)
        session = next
        signedIn = true
    }

    /** Null when signed in, otherwise what to tell the person. A [device] login, when given, is used instead of the password. */
    suspend fun signIn(address: String, user: String, password: String, device: String = ""): String? {
        val where = normalAddress(address, BuildConfig.DEBUG) ?: return "That isn't an https address"
        val name = user.trim()
        val token = if (device.isBlank()) null else deviceLoginOf(device) ?: return "That isn't a device login"
        return try {
            val next = if (token != null) {
                withContext(Dispatchers.IO) { checkDeviceLogin(where, token) }
                Session(where, name, "", System.currentTimeMillis(), token)
            } else {
                val cookie = withContext(Dispatchers.IO) { askForSession(where, name, password) }
                Session(where, name, cookie, System.currentTimeMillis())
            }
            leaveLastAccount(store.lastAddress, store.lastUser, next, docs, uploader::forgetSentStress)
            keep(next)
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
        signedIn = false
        viewModelScope.launch { docs.clear() }
    }

    /** The last reading of [path] in memory, fresh or not. */
    fun <T : Any> cached(path: String, serializer: KSerializer<T>): T? = docs.cached(path, serializer)

    /** The last answer to [path], in memory or kept on disk from before the app was stopped; null when there's none. */
    suspend fun <T : Any> kept(path: String, serializer: KSerializer<T>): T? = docs.kept(path, serializer)

    /**
     * [path]'s answer: the one kept while it's fresh, else the hub's ([force]: the hub's in any case).
     * With [afterUpload], it first waits a little for the upload that opening the app makes, so a
     * page doesn't ask before it and again after.
     */
    suspend fun <T : Any> fetch(path: String, serializer: KSerializer<T>, force: Boolean = false, afterUpload: Boolean = false): T {
        if (!signedIn) throw SignedOut()
        if (afterUpload && (force || !docs.isFresh(path))) withTimeoutOrNull(UPLOAD_WAIT_MS) { combine(uploadDue, uploadRunning) { a, b -> a || b }.first { !it } }
        try {
            val doc = docs.get(path, serializer, force)
            if (doc is HealthNow) noteToday(doc)
            return doc
        } catch (e: SignedOut) {
            signOut()
            throw e
        }
    }

    /** Today's steps as the app just heard them: the widgets and the watch's goal follow at once, when they changed. */
    private fun noteToday(now: HealthNow) {
        val app = getApplication<Application>()
        val today = runCatching { LocalDate.parse(now.today) }.getOrNull() ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val monday = weekOf(today).first
            val goal = profile.stepsGoal
            val store = TodayStore(app)
            val withToday = { old: TodayState ->
                val week = old.weekOf(monday).toMutableList().also { if (it.size == 7) it[(today.toEpochDay() - monday.toEpochDay()).toInt()] = now.steps }
                old.copy(day = today.toString(), steps = now.steps, monday = monday.toString(), week = week)
            }
            // The same answer again (a page's copy still fresh): nothing to write.
            val next = store.load().let { old -> if (withToday(old) == old) old else store.update(withToday) }
            // Never fewer than the watch's own count today ([com.xern.xrnfit.sync.todaySteps]).
            val shown = next.stepsOn(today)
            if (Shown.widgets.changed(next.day, shown, goal, next.week)) StepsWidget.refresh(app)
            if (Shown.watch.changed(next.day, shown, goal)) WatchBus.post(ToWatch.Goal(shown))
        }
    }

    /** The app came to the front: the pages' stale documents wait for the upload that follows ([fetch]). */
    fun comingBack() {
        if (signedIn) uploadDue.value = true
    }

    /** HyperOS's Autostart is off: the watch's service and the notification listener won't start. */
    var autostartOff by mutableStateOf(false)
        private set

    /** Android saves battery on xrnfit (HyperOS's battery saver isn't on "No restrictions"): the watch's service gets stopped. */
    var batteryRestricted by mutableStateOf(false)
        private set

    /** The watch is set up but not xrnfit's companion device: nothing brings its service back after HyperOS kills it. */
    var watchUnlinked by mutableStateOf(false)
        private set

    /** The watch's association was made, or the watch set up or forgotten: asked of Android off the main thread. */
    fun watchAssociationChanged() {
        val app = getApplication<Application>()
        viewModelScope.launch { watchUnlinked = withContext(Dispatchers.IO) { WatchAssociation.offered(app) } }
    }

    /** New builds from the hub (data/Updates.kt). */
    val updates = AppUpdater.of(app)

    /** Updated since the app was last opened (HyperOS turns Autostart off on every install); asks the package manager off the main thread. */
    private val updated = viewModelScope.async(Dispatchers.IO) { updates.openedNow() }
    private var updatedTaken = false

    /** Whether the app was updated since it was last opened; true once. */
    suspend fun takeUpdated(): Boolean = (updated.await() && !updatedTaken).also { updatedTaken = true }

    /** The app came to the front: a look for a new build, if the last was a while ago. */
    fun lookForUpdate() {
        updates.resumed()
        if (!signedIn) return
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
        val app = getApplication<Application>()
        val checks = phoneChecks(Dispatchers.IO, { OemAutostart.enabled(app) }, { BatterySaver.restricts(app) }, { WatchAssociation.offered(app) })
        autostartOff = checks.autostartOff
        batteryRestricted = checks.batteryRestricted
        watchUnlinked = checks.watchUnlinked
    }

    /**
     * Opening the app is a good time to upload: Health Connect always lets an app on screen read.
     * Only an upload that sent something makes the pages ask again, and only for the days it sent
     * (the uploader tells [HubDocs]); Moments then runs, or when it has something due anyway.
     */
    fun uploadNow() {
        uploadDue.value = false
        if (uploading || !signedIn) return
        uploading = true
        uploadRunning.value = true
        viewModelScope.launch {
            val app = getApplication<Application>()
            val outcome = try {
                withContext(Dispatchers.IO) { Uploader(app).run() }
            } finally {
                uploadRunning.value = false
            }
            uploadNote = Uploader.describe(outcome)
            lastUpload = uploader.lastDone
            uploading = false
            if (outcome is Outcome.Done && outcome.sent.any) uploads += 1
            if (outcome == Outcome.NotSignedIn || outcome == Outcome.LoginRefused) signOut()
            if (outcome is Outcome.Done && (outcome.sent.any || Moments.due(app))) Moments.run(app)
        }
    }

    /** The sleep just removed, while its Undo shows. */
    var undoable by mutableStateOf<RemovedSleep?>(null)
        private set

    /**
     * Removes a sleep the watch made up. It's hidden at once; the hub and Health Connect lose it
     * only when its time for Undo is up, by the upload here or, with the app gone, by the next one.
     */
    fun removeSleep(s: com.xern.xrnfit.data.SleepSession) {
        val app = getApplication<Application>()
        val r = RemovedSleep.of(s, System.currentTimeMillis()) ?: return
        viewModelScope.launch {
            val list = RemovedSleeps(app)
            withContext(Dispatchers.IO) { list.add(r) }
            undoable = r
            delay(RemovedSleep.UNDO_MS + 500)
            if (undoable == r) undoable = null
            if (withContext(Dispatchers.IO) { r in list.all() }) if (uploading) UploadJob.now(app) else uploadNow()
        }
    }

    fun undoRemoval(r: RemovedSleep) {
        undoable = null
        viewModelScope.launch(Dispatchers.IO) { RemovedSleeps(getApplication()).undo(r, System.currentTimeMillis()) }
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
