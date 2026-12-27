/*
 * The commands xrnfit sends the watch and reads back, from Gadgetbridge's Xiaomi services and protos
 * (XiaomiAuthService, XiaomiSystemService, XiaomiHealthService, XiaomiNotificationService,
 * XiaomiMusicService, XiaomiScheduleService, XiaomiWatchfaceService, XiaomiWeatherService; xiaomi.proto
 * and wear_*.proto; AGPL-3.0, https://codeberg.org/Freeyourgadget/Gadgetbridge, commits 3c30da0 and
 * 73640f9). Only what xrnfit uses: auth, clock, battery and device info, the user's profile, the
 * heart-rate, SpO2 and stress settings, activity files, the day's steps live, finding the phone and
 * the watch, notifications and calls, the music screen, alarms, the watch's own menu, the list of
 * watch faces (switching, deleting, and installing one from a file), and the weather: now, by the
 * day and by the hour, with xrnfit's step count for the faces ([weatherNow]).
 *
 * Every command is Command{type = 1, subtype = 2, one body field, status = 100}.
 */
package com.xern.xrnfit.watch.proto

import com.xern.xrnfit.watch.MenuItem
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** A command from the watch. */
class Command(bytes: ByteArray) {
    private val pr = Pr(bytes)
    val type: Int = pr.int(1) ?: throw ProtoError("command without a type")
    val subtype: Int = pr.int(2) ?: 0
    val status: Int? = pr.int(100)
    val auth: Pr? get() = pr.msg(3)
    val watchface: Pr? get() = pr.msg(6)
    val system: Pr? get() = pr.msg(4)
    val notification: Pr? get() = pr.msg(9)
    val health: Pr? get() = pr.msg(10)
    val schedule: Pr? get() = pr.msg(19)
    val music: Pr? get() = pr.msg(20)
    val dataUpload: Pr? get() = pr.msg(24)

    override fun toString() = "$type/$subtype" + (status?.let { " status $it" } ?: "")
}

object Type {
    const val AUTH = 1
    const val SYSTEM = 2
    const val WATCHFACE = 4
    const val NOTIFICATION = 7
    const val HEALTH = 8
    const val SCHEDULE = 17
    const val MUSIC = 18
    const val WEATHER = 10
    const val DATA_UPLOAD = 22
}

private fun command(type: Int, subtype: Int, body: Int = 0, content: Pb? = null): ByteArray =
    Pb().uint(1, type).uint(2, subtype).apply { if (content != null) msg(body, content) }.build()

object Commands {
    // ---- auth (XiaomiAuthService) ---------------------------------------------------------------

    const val AUTH_NONCE = 26
    const val AUTH_CONFIRM = 27

    /** Step 1: the phone's 16-byte nonce, in auth.appVerify. */
    fun nonce(phoneNonce: ByteArray): ByteArray =
        command(Type.AUTH, AUTH_NONCE, 3, Pb().msg(30, Pb().bytes(1, phoneNonce)))

    /** Step 3: auth.appConfirm{encryptedNonces = an HMAC, encryptedDeviceInfo = the phone, AES-CCM}. */
    fun confirm(hmac: ByteArray, encryptedDeviceInfo: ByteArray): ByteArray =
        command(Type.AUTH, AUTH_CONFIRM, 3, Pb().msg(32, Pb().bytes(1, hmac).bytes(2, encryptedDeviceInfo)))

    /** What the phone says it is, encrypted into [confirm]. The unknown fields are what Gadgetbridge sends. */
    fun companionDevice(apiLevel: Int, model: String, region: String): ByteArray =
        Pb().uint(1, 0).float(2, apiLevel.toFloat()).string(3, model).uint(4, 224).string(5, region).build()

    // ---- system (XiaomiSystemService) ------------------------------------------------------------

    const val BATTERY = 1
    const val DEVICE_INFO = 2
    const val CLOCK = 3
    const val DEVICE_STATE_GET = 78
    const val DEVICE_STATE_EVENT = 79

    fun battery(): ByteArray = command(Type.SYSTEM, BATTERY)

    fun deviceInfo(): ByteArray = command(Type.SYSTEM, DEVICE_INFO)

    fun deviceState(): ByteArray = command(Type.SYSTEM, DEVICE_STATE_GET)

    /** The phone's time and zone; offsets are in 15-minute steps, as the watch counts them. */
    fun clock(now: ZonedDateTime, twentyFourHour: Boolean): ByteArray {
        val zone = java.util.TimeZone.getTimeZone(now.zone)
        val instant = now.toInstant().toEpochMilli()
        val dst = if (zone.inDaylightTime(java.util.Date(instant))) zone.dstSavings else 0
        val clock = Pb()
            .msg(1, Pb().uint(1, now.year).uint(2, now.monthValue).uint(3, now.dayOfMonth))
            .msg(2, Pb().uint(1, now.hour).uint(2, now.minute).uint(3, now.second).uint(4, now.nano / 1_000_000))
            .msg(3, Pb().sint(1, zone.rawOffset / 60_000 / 15).sint(2, dst / 60_000 / 15).string(3, now.zone.id))
            .bool(4, !twentyFourHour)
        return command(Type.SYSTEM, CLOCK, 4, Pb().msg(4, clock))
    }

    // ---- find phone and find watch (XiaomiSystemService; wear_system.proto) ---------------------------------------

    /** From the watch, 2/17: system.findDevice (5), 0 to ring and 1 to stop ([Reports.findDevice]). */
    const val FIND_PHONE = 17

    /** 2/17 back: findDevice = 1, the phone was found, so the watch stops asking; Gadgetbridge's onFindPhone(false). */
    fun phoneFound(): ByteArray = command(Type.SYSTEM, FIND_PHONE, 4, Pb().uint(5, 1))

    /** 2/18: the watch buzzes from findDevice 0 to 1; from the watch, 1 when it was stopped there. */
    const val FIND_WATCH = 18

    fun findWatch(on: Boolean): ByteArray = command(Type.SYSTEM, FIND_WATCH, 4, Pb().uint(5, if (on) 0 else 1))

    // ---- the watch's own menu (XiaomiSystemService; wear_system.proto) ----------------------------

    const val MENU_GET = 29
    const val MENU_SET = 30

    /**
     * 2/29: the watch answers with system.displayItems { displayItem { code, name, disabled,
     * isSettings, unknown5, inMoreSection }… }, its menu in order ([Reports.menu]).
     */
    fun menuGet(): ByteArray = command(Type.SYSTEM, MENU_GET)

    /**
     * 2/30: system.displayItems as Gadgetbridge's setDisplayItems builds it, [items] in order (as
     * [com.xern.xrnfit.watch.menuForWatch] lays them out): a shown entry with unknown5 = 1,
     * inMoreSection only for one in More and isSettings = 1 only on the Settings entry; a hidden one
     * with disabled and unknown5 = 1.
     */
    fun menuSet(items: List<MenuItem>): ByteArray {
        val list = Pb()
        items.forEach { m ->
            val item = Pb().string(1, m.code).string(2, m.name)
            if (!m.shown) item.bool(3, true)
            if (m.shown && m.settings) item.uint(4, 1)
            item.uint(5, 1)
            if (m.shown && m.more) item.bool(6, true)
            list.msg(1, item)
        }
        return command(Type.SYSTEM, MENU_SET, 4, Pb().msg(10, list))
    }

    // ---- health (XiaomiHealthService) -----------------------------------------------------------

    const val USER_INFO = 0
    const val FILES_TODAY = 1
    const val FILES_PAST = 2
    const val FILE_FETCH = 3
    const val FILE_ACK = 5
    const val SPO2_GET = 8
    const val SPO2_SET = 9
    const val HEART_RATE_GET = 10
    const val HEART_RATE_SET = 11
    const val STRESS_GET = 14
    const val STRESS_SET = 15

    /**
     * The owner, for the watch's calories and stride: height cm, weight kg, birthday yyyymmdd, 1 male
     * / 2 female; and its goals: [goalSteps], and [goalCalories] kcal from moving for its calorie ring.
     */
    fun userInfo(heightCm: Int, weightKg: Float, birthday: Int, female: Boolean, age: Int, goalSteps: Int, goalCalories: Int): ByteArray {
        // Gadgetbridge's estimate, used for the watch's heart-rate zones.
        var maxHeartRate = Math.round(if (age <= 40) 220.0 - age else 207 - 0.7 * age).toInt()
        if (maxHeartRate !in 100..220) maxHeartRate = 175
        val info = Pb()
            .uint(1, heightCm)
            .float(2, weightKg)
            .uint(3, birthday)
            .uint(4, if (female) 2 else 1)
            .uint(5, maxHeartRate)
            .uint(6, goalCalories)
            .uint(7, goalSteps)
            .uint(9, 12) // standing goal, hours: Gadgetbridge's default
            .uint(11, 30) // moving goal, minutes: Gadgetbridge's default
        return command(Type.HEALTH, USER_INFO, 10, Pb().msg(1, info))
    }

    /** Lists the activity files the watch holds: "today" first, then "past". The answers carry 7-byte ids. */
    fun filesToday(): ByteArray = command(Type.HEALTH, FILES_TODAY, 10, Pb().msg(5, Pb().uint(1, 0)))

    fun filesPast(): ByteArray = command(Type.HEALTH, FILES_PAST)

    fun fetchFile(id: ByteArray): ByteArray = command(Type.HEALTH, FILE_FETCH, 10, Pb().bytes(2, id))

    /** Tells the watch a file arrived; it deletes it then. */
    fun ackFile(id: ByteArray): ByteArray = command(Type.HEALTH, FILE_ACK, 10, Pb().bytes(3, id))

    fun heartRateGet(): ByteArray = command(Type.HEALTH, HEART_RATE_GET)

    /** The heart-rate setting with only the interval changed: everything else as the watch reported it. */
    fun heartRateSet(current: HeartRateConfig, intervalMin: Int?): ByteArray = heartRateSet(current.copy(intervalMin = intervalMin))

    /** The whole heart-rate setting as [c] has it, the fields the watch didn't report left out as it sent them. */
    fun heartRateSet(c: HeartRateConfig): ByteArray {
        val intervalMin = c.intervalMin
        val hr = Pb()
            .bool(1, intervalMin == null)
            .uint(2, intervalMin ?: 0)
            .bool(3, c.alarmHigh > 0)
            .uint(4, c.alarmHigh)
            .msg(5, Pb().bool(1, c.sleepDetection))
            .uint(7, 1)
            .msg(8, Pb().bool(1, c.alarmLow > 0).uint(2, c.alarmLow))
            .uint(9, c.breathingScore.takeIf { it != 0 } ?: 2)
        if (c.irregularRhythm != 0) hr.uint(10, c.irregularRhythm)
        if (c.sleepRespiratoryRate != 0) hr.uint(11, c.sleepRespiratoryRate)
        return command(Type.HEALTH, HEART_RATE_SET, 10, Pb().msg(8, hr))
    }

    fun spo2Get(): ByteArray = command(Type.HEALTH, SPO2_GET)

    /**
     * The SpO2 setting as [c] has it: Gadgetbridge's setSpo2Config, which starts from what the watch
     * reported and changes the mode. The low alert goes back as the watch reported it, or switched
     * off when it reported none, as Gadgetbridge sends it.
     */
    fun spo2Set(c: Spo2Config): ByteArray {
        val spo2 = Pb()
        if (c.allDayCapable != null) spo2.uint(1, c.allDayCapable)
        spo2.uint(2, c.mode)
        if (c.interval != null) spo2.uint(3, c.interval)
        spo2.msg(4, Pb().bool(1, c.alarmLowEnabled ?: false).apply { if (c.alarmLowThreshold != null) uint(2, c.alarmLowThreshold) })
        return command(Type.HEALTH, SPO2_SET, 10, Pb().msg(7, spo2))
    }

    /**
     * 8/45 starts the watch's live stats, 8/46 stops them; while on, the watch sends 8/47 now and
     * then. xrnfit doesn't start them: their steps count from the start, not the day's (18 Dec).
     */
    const val LIVE_STOP = 46
    const val LIVE_STATS = 47

    /** 8/46, no body: Gadgetbridge's sendRealtimeStats(false). */
    fun liveStop(): ByteArray = command(Type.HEALTH, LIVE_STOP)

    fun stressGet(): ByteArray = command(Type.HEALTH, STRESS_GET)

    /** The stress setting as [c] has it: all-day tracking and the relax reminder, Gadgetbridge's setStressConfig. */
    fun stressSet(c: StressConfig): ByteArray {
        val stress = Pb().bool(1, c.allDay).msg(2, Pb().bool(1, c.relaxReminder).uint(2, c.relaxUnknown2))
        return command(Type.HEALTH, STRESS_SET, 10, Pb().msg(10, stress))
    }

    // ---- alarms (XiaomiScheduleService; wear_clock.proto) ----------------------------------------

    const val ALARMS_GET = 0
    const val ALARM_CREATE = 1
    const val ALARM_EDIT = 2
    const val ALARM_DELETE = 4

    /** 17/0: the watch answers with schedule.alarms { alarm { id, details }…, maxAlarms }. */
    fun alarmsGet(): ByteArray = command(Type.SCHEDULE, ALARMS_GET)

    /** 17/1: schedule.createAlarm. The watch answers 17/1 with the new alarm's id in ackId. */
    fun alarmCreate(a: WatchAlarm): ByteArray = command(Type.SCHEDULE, ALARM_CREATE, 19, Pb().msg(2, alarmDetails(a)))

    /** 17/2: schedule.editAlarm { id, details }, the alarm the watch knows as [WatchAlarm.id]. */
    fun alarmEdit(a: WatchAlarm): ByteArray {
        val id = requireNotNull(a.id) { "an alarm the watch doesn't have yet is created, not edited" }
        return command(Type.SCHEDULE, ALARM_EDIT, 19, Pb().msg(3, Pb().uint(1, id).msg(2, alarmDetails(a))))
    }

    /** 17/4: schedule.deleteAlarm { id… }, a repeated field, one entry an id. */
    fun alarmDelete(ids: List<Int>): ByteArray =
        command(Type.SCHEDULE, ALARM_DELETE, 19, Pb().msg(5, Pb().apply { ids.forEach { uint(1, it) } }))

    /**
     * AlarmDetails { time { hour, minute }, repeatMode, repeatFlags, enabled, smart }, as Gadgetbridge's
     * onSetAlarms fills it: once (0), daily (1), or weekly (5) with the days, which only weekly carries.
     */
    private fun alarmDetails(a: WatchAlarm): Pb {
        val d = Pb().msg(2, Pb().uint(1, a.hour).uint(2, a.minute))
        when (a.days and WatchAlarm.EVERY_DAY) {
            0 -> d.uint(3, WatchAlarm.ONCE)
            WatchAlarm.EVERY_DAY -> d.uint(3, WatchAlarm.DAILY)
            else -> d.uint(3, WatchAlarm.WEEKLY).uint(4, a.days and WatchAlarm.EVERY_DAY)
        }
        return d.bool(5, a.on).uint(7, a.smart)
    }

    // ---- watch faces (XiaomiWatchfaceService; wear_watch_face.proto) ---------------------------

    const val FACES = 0
    const val FACE_SET = 1
    const val FACE_DELETE = 2
    const val FACE_INSTALL = 4

    /** 4/0: the watch answers with watchface.watchfaceList { watchface { id, name, active, canDelete }… }. */
    fun faces(): ByteArray = command(Type.WATCHFACE, FACES)

    /** 4/1: watchface.watchfaceId, the face to show. The watch answers 4/1 with watchface.ack. */
    fun faceSet(id: String): ByteArray = command(Type.WATCHFACE, FACE_SET, 6, Pb().string(2, id))

    /** 4/2: watchface.watchfaceId, the face to delete; never the one shown, nor one built in ([WatchFace.deletable]). */
    fun faceDelete(id: String): ByteArray = command(Type.WATCHFACE, FACE_DELETE, 6, Pb().string(2, id))

    /**
     * 4/4: watchface.watchfaceInstallStart { id, size }, before a face's upload. The watch answers 4/4
     * with watchface.installStatus: 0 to go ahead ([Reports.faceInstallStatus]).
     */
    fun faceInstall(id: String, size: Int): ByteArray =
        command(Type.WATCHFACE, FACE_INSTALL, 6, Pb().msg(6, Pb().string(1, id).uint(2, size)))

    // ---- weather (XiaomiWeatherService; wear_weather.proto) --------------------------------------

    const val WEATHER_NOW = 0
    const val WEATHER_DAYS = 1
    const val WEATHER_HOURS = 2
    /** From the watch: it wants the weather again (its Weather screen opened). */
    const val WEATHER_ASKED = 3
    const val WEATHER_PLACES = 6
    const val WEATHER_PLACE = 7
    const val WEATHER_PREFS = 10

    private val PUBLISHED = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")

    /** An ISO time as the watch takes it, to the second with the offset's colon. */
    fun published(at: ZonedDateTime): String = at.truncatedTo(ChronoUnit.SECONDS).format(PUBLISHED)

    /** The weather now as the watch shows it; a null figure is left out. */
    data class WeatherNow(
        /** The watch's own condition code, 0..33 ([com.xern.xrnfit.watch.WatchWeather.condition]). */
        val condition: Int,
        val degrees: Int? = null,
        val humidity: Int? = null,
        /** Wind on the Beaufort scale, with the degrees it comes from. */
        val wind: Int? = null,
        val windFrom: Int = 0,
        val uv: Int? = null,
        val pressureHpa: Float? = null,
        /** xrnfit's step count for the day, where the faces read it: the air quality's figure. */
        val steps: Int = 0,
    )

    /** A day's forecast: its condition, high and low, and sunrise and sunset ([published], or empty). */
    data class WeatherDay(val condition: Int, val high: Int, val low: Int, val sunrise: String = "", val sunset: String = "")

    /** An hour's forecast. */
    data class WeatherHour(val condition: Int, val degrees: Int, val wind: Int, val windFrom: Int)

    /** The unit the step count goes with, where the watch would name the air's quality. */
    const val STEPS_UNIT = "Steps"

    private fun unitValue(unit: String, value: Int) = Pb().string(1, unit).sint(2, value)

    private fun range(from: Int, to: Int) = Pb().sint(1, from).sint(2, to)

    private fun place(code: String, name: String) = Pb().string(1, code).string(2, name)

    /** weather.metadata { published [at], city "", place [name], its [code], the current place }. */
    private fun weatherMeta(code: String, name: String, at: ZonedDateTime) =
        Pb().string(1, published(at)).string(2, "").string(3, name).string(4, code).bool(5, true)

    /** 10/7: weather.location { code, name }, the place the watch keeps weather for. */
    fun weatherPlace(code: String, name: String): ByteArray = command(Type.WEATHER, WEATHER_PLACE, 12, Pb().msg(5, place(code, name)))

    /**
     * 10/6: weather.locations { location { code, name } }, the watch's list of places as this one
     * alone. A watch with room for only one answers status 1.
     */
    fun weatherPlaces(code: String, name: String): ByteArray =
        command(Type.WEATHER, WEATHER_PLACES, 12, Pb().msg(4, Pb().msg(1, place(code, name))))

    /** 10/10: weather.prefs { temperatureScale = 1 }, degrees Celsius, so the watch shows the number as sent. */
    fun weatherCelsius(): ByteArray = command(Type.WEATHER, WEATHER_PREFS, 12, Pb().msg(6, Pb().uint(1, 1)))

    /**
     * 10/0: weather.current { metadata, condition, temperature, humidity, wind, uv, aqi, warning,
     * pressure }, as Gadgetbridge fills it but for the air quality's figure, which carries [WeatherNow.steps].
     */
    fun weatherNow(code: String, name: String, at: ZonedDateTime, now: WeatherNow): ByteArray {
        val current = Pb().msg(1, weatherMeta(code, name, at)).uint(2, now.condition)
        now.degrees?.let { current.msg(3, unitValue("℃", it)) }
        now.humidity?.let { current.msg(4, unitValue("%", it)) }
        now.wind?.let { current.msg(5, unitValue(now.windFrom.toString(), it)) }
        now.uv?.let { current.msg(6, unitValue("", it)) }
        current.msg(7, unitValue(STEPS_UNIT, now.steps))
        current.msg(8, Pb())
        now.pressureHpa?.let { current.float(9, it * 100f) }
        return command(Type.WEATHER, WEATHER_NOW, 12, Pb().msg(1, current))
    }

    /** 10/1: weather.forecast { metadata, entries }, a day each, today first. */
    fun weatherDays(code: String, name: String, at: ZonedDateTime, days: List<WeatherDay>): ByteArray {
        val entries = Pb()
        days.forEach { d ->
            entries.msg(
                1,
                Pb().msg(1, unitValue("Unknown", 0)).msg(2, range(d.condition, d.condition)).msg(3, range(d.high, d.low))
                    .string(4, "℃").msg(5, Pb().string(1, d.sunrise).string(2, d.sunset)),
            )
        }
        return command(Type.WEATHER, WEATHER_DAYS, 12, Pb().msg(2, Pb().msg(1, weatherMeta(code, name, at)).msg(2, entries)))
    }

    /** 10/2: weather.forecast { metadata, entries }, an hour each from this one. */
    fun weatherHours(code: String, name: String, at: ZonedDateTime, hours: List<WeatherHour>): ByteArray {
        val entries = Pb()
        hours.forEach { h ->
            entries.msg(
                1,
                Pb().msg(1, unitValue("Unknown", 0)).msg(2, range(0, h.condition)).msg(3, range(0, h.degrees))
                    .string(4, "℃").msg(6, unitValue(h.windFrom.toString(), h.wind)),
            )
        }
        return command(Type.WEATHER, WEATHER_HOURS, 12, Pb().msg(2, Pb().msg(1, weatherMeta(code, name, at)).msg(2, entries)))
    }

    // ---- notifications (XiaomiNotificationService) ----------------------------------------------

    const val NOTIFY = 0
    const val DISMISS = 1
    const val CALL_REJECT = 2
    const val CALL_MUTE = 5
    const val OPEN_ON_PHONE = 8
    const val ICON = 15
    const val ICON_QUERY = 16

    /** 7/15 back to the watch's 7/16 "which icon?": its own question (notificationIconReply), meaning "this one". */
    fun iconReply(query: ByteArray): ByteArray = command(Type.NOTIFICATION, ICON, 9, Pb().bytes(14, query))

    /** 22/0: "here comes [size] bytes of [type]", with their MD5. The watch answers with where to resume and how big a part may be. */
    fun uploadRequest(type: Int, md5: ByteArray, size: Int): ByteArray =
        command(Type.DATA_UPLOAD, 0, 24, Pb().msg(1, Pb().uint(1, type).bytes(2, md5).uint(3, size)))

    /**
     * A notification. The watch shows nothing without a body or an app name, so both are always
     * sent. [key] (the Android notification's key) lets the watch offer "Open on phone".
     */
    fun notify(n: WatchNotification): ByteArray {
        val three = Pb()
            .string(1, n.packageName)
            .string(2, n.appName.ifEmpty { "UNKNOWN" })
            .string(3, n.title)
            .string(4, "")
            .string(5, n.body)
            .string(6, n.timestamp)
            .uint(7, n.id)
        if (n.isCall) three.bool(8, true)
        if (n.isCall) three.bool(11, false) // replies by SMS: not offered
        if (n.key != null) three.string(12, n.key).bool(13, true)
        return command(Type.NOTIFICATION, NOTIFY, 9, Pb().msg(3, Pb().msg(1, three)))
    }

    // ---- music (XiaomiMusicService; wear_media.proto) -------------------------------------------

    /** 18/0 from the watch: "what's playing?". While its music screen is open it asks every second until it gets an answer. */
    const val MUSIC_GET = 0

    /** 18/1 to the watch: what's playing, in answer to 18/0 or when it changes. */
    const val MUSIC_STATE = 1

    /** 18/2 from the watch: one of its music buttons, [MediaKey]. */
    const val MUSIC_KEY = 2

    /**
     * 18/1: music (20) { musicInfo (1) { state 1, volume 2, track 4, artist 5, position 6, duration 7 } },
     * as Gadgetbridge's sendMusicStateToDevice builds it: with nothing playing only the state and
     * the volume, otherwise every field, even an empty title. Seconds for position and duration.
     */
    fun music(m: WatchMusic): ByteArray {
        val info = Pb().uint(1, m.state.code).uint(2, m.volume.coerceIn(0, 100))
        if (m.state != WatchMusic.State.NOTHING) {
            info.string(4, m.track).string(5, m.artist).uint(6, m.positionS.coerceAtLeast(0)).uint(7, m.durationS.coerceAtLeast(0))
        }
        return command(Type.MUSIC, MUSIC_STATE, 20, Pb().msg(1, info))
    }

    /** "Nothing is playing", with the phone's media volume. */
    fun nothingPlaying(volumePercent: Int): ByteArray = music(WatchMusic(WatchMusic.State.NOTHING, volumePercent))

    fun dismiss(id: Int, packageName: String, key: String?): ByteArray {
        val nid = Pb().uint(1, id).string(2, packageName).apply { if (key != null) string(4, key) }
        return command(Type.NOTIFICATION, DISMISS, 9, Pb().msg(4, Pb().msg(1, nid)))
    }
}

/** The watch's heart-rate setting, as 8/10 reports it. */
data class HeartRateConfig(
    /** Null when measuring is off; 0 = "smart". */
    val intervalMin: Int?,
    /**
     * Advanced sleep monitoring (Gadgetbridge's advancedMonitoring, field 5): the watch uses heart rate
     * to tell the stages apart. Off, as Mi Fitness left the owner's watch, its sleep files held only
     * awake, light and deep: no REM in 56 of them (2026-11-16 to 12-01).
     */
    val sleepDetection: Boolean = true,
    val breathingScore: Int = 0,
    /** The high heart-rate alert: the watch buzzes above this many beats a minute; 0 = off. */
    val alarmHigh: Int = 0,
    /** The low heart-rate alert: the watch buzzes below this many beats a minute; 0 = off. */
    val alarmLow: Int = 0,
    val irregularRhythm: Int = 0,
    val sleepRespiratoryRate: Int = 0,
) {
    companion object {
        fun from(health: Pr?): HeartRateConfig? {
            val hr = health?.msg(8) ?: return null
            val off = hr.bool(1) == true
            return HeartRateConfig(
                intervalMin = if (off) null else hr.int(2) ?: 0,
                sleepDetection = hr.msg(5)?.bool(1) ?: true,
                breathingScore = hr.int(9) ?: 0,
                alarmHigh = if (hr.bool(3) == true) hr.int(4) ?: 0 else 0,
                alarmLow = hr.msg(8)?.let { if (it.bool(1) == true) it.int(2) ?: 0 else 0 } ?: 0,
                irregularRhythm = hr.int(10) ?: 0,
                sleepRespiratoryRate = hr.int(11) ?: 0,
            )
        }
    }
}

/**
 * The watch's SpO2 setting, as 8/8 reports it (Gadgetbridge's SpO2 message). Fields the watch left
 * out stay null and are left out when it's sent back.
 */
data class Spo2Config(
    /** 1 when the watch offers all-day measuring. */
    val allDayCapable: Int? = null,
    /** [OFF], [SLEEP] or [ALL_DAY]. */
    val mode: Int = OFF,
    /** Minutes between all-day readings, 10 or 30; 0 on a watch whose screen has a plain all-day switch. */
    val interval: Int? = null,
    val alarmLowEnabled: Boolean? = null,
    val alarmLowThreshold: Int? = null,
) {
    /** The watch offers all-day measuring. */
    val offersAllDay: Boolean get() = (allDayCapable ?: 0) != 0

    /**
     * The watch has a choice of off, sleep only and all day. One that reports no interval has a plain
     * all-day switch instead, and Gadgetbridge sends it only off or all day.
     */
    val modeChoice: Boolean get() = (interval ?: 0) != 0

    companion object {
        const val OFF = 0
        const val SLEEP = 1
        const val ALL_DAY = 2

        fun from(health: Pr?): Spo2Config? {
            val spo2 = health?.msg(7) ?: return null
            val low = spo2.msg(4)
            return Spo2Config(
                allDayCapable = spo2.int(1),
                mode = spo2.int(2) ?: OFF,
                interval = spo2.int(3),
                alarmLowEnabled = low?.bool(1),
                alarmLowThreshold = low?.int(2),
            )
        }
    }
}

/** The watch's stress setting, as 8/14 reports it: all-day tracking, and the relax reminder kept as it is. */
data class StressConfig(
    val allDay: Boolean,
    val relaxReminder: Boolean = false,
    /** RelaxReminder's unknown2, 0 on every watch Gadgetbridge has seen; sent back as reported. */
    val relaxUnknown2: Int = 0,
) {
    companion object {
        fun from(health: Pr?): StressConfig? {
            val stress = health?.msg(10) ?: return null
            val relax = stress.msg(2)
            return StressConfig(stress.bool(1) ?: false, relax?.bool(1) ?: false, relax?.int(2) ?: 0)
        }
    }
}

/**
 * The SpO2 setting xrnfit wants: [mode] null leaves it as the watch has it. A mode the watch doesn't
 * offer (all day on one without it, sleep only on one with the plain switch) leaves it too.
 */
fun wantedSpo2(current: Spo2Config, mode: Int?): Spo2Config {
    if (mode == null || mode == current.mode) return current
    val offered = when (mode) {
        Spo2Config.OFF -> true
        Spo2Config.SLEEP -> current.modeChoice
        Spo2Config.ALL_DAY -> current.offersAllDay
        else -> false
    }
    return if (offered) current.copy(mode = mode) else current
}

/** The stress setting xrnfit wants: [allDay] null leaves it as the watch has it. */
fun wantedStress(current: StressConfig, allDay: Boolean?): StressConfig = current.copy(allDay = allDay ?: current.allDay)

/**
 * One of the watch's alarms (AlarmInfo). [id] is the watch's own, from 1; null for one made on the
 * phone that the watch hasn't been sent yet. [days] is Gadgetbridge's Alarm.repetition: Monday 1,
 * Tuesday 2, … Sunday 64, 0 for once and 127 for every day. [smart] is the watch's 1 smart, 2 normal,
 * kept as the watch has it.
 */
@kotlinx.serialization.Serializable
data class WatchAlarm(
    val id: Int? = null,
    val hour: Int,
    val minute: Int,
    val days: Int = 0,
    val on: Boolean = true,
    val smart: Int = NORMAL,
) {
    /** The same alarm as far as the owner can tell: the time, the days and the switch. */
    fun sameAs(o: WatchAlarm): Boolean = hour == o.hour && minute == o.minute && days == o.days && on == o.on

    companion object {
        const val ONCE = 0
        const val DAILY = 1
        const val WEEKLY = 5
        const val SMART = 1
        const val NORMAL = 2
        const val EVERY_DAY = 127

        /** schedule.alarms from 17/0: the alarms in the watch's order, and how many it holds (10 on the Redmi Watch 5 Active's kin). */
        fun list(schedule: Pr?): Pair<List<WatchAlarm>, Int?>? {
            val alarms = schedule?.msg(1) ?: return null
            val list = alarms.msgs(1).mapNotNull { info ->
                val id = info.int(1) ?: return@mapNotNull null
                val d = info.msg(2) ?: return@mapNotNull null
                val time = d.msg(2)
                val days = when (d.int(3) ?: ONCE) {
                    DAILY -> EVERY_DAY
                    WEEKLY -> (d.int(4) ?: 0) and EVERY_DAY
                    else -> 0
                }
                WatchAlarm(id, (time?.int(1) ?: 0).coerceIn(0, 23), (time?.int(2) ?: 0).coerceIn(0, 59), days, d.bool(5) ?: false, d.int(7) ?: NORMAL)
            }
            return list to alarms.int(2)
        }
    }
}

/** What the watch's music screen shows (MusicInfo). [volume] is the phone's media volume, 0-100. */
data class WatchMusic(
    val state: State,
    val volume: Int,
    val track: String = "",
    val artist: String = "",
    val positionS: Int = 0,
    /** 0 when the player doesn't say (a live stream). */
    val durationS: Int = 0,
) {
    enum class State(val code: Int) { NOTHING(0), PLAYING(1), PAUSED(2) }
}

/** The watch's music buttons (MediaKey.key), Gadgetbridge's BUTTON_*. There's no 2 and no play/pause toggle. */
enum class MediaKey(val code: Int) {
    PLAY(0),
    PAUSE(1),
    PREVIOUS(3),
    NEXT(4),

    /** Volume up or down: the watch sends the volume it wants, and the phone steps towards it. */
    VOLUME(5),
    ;

    companion object {
        fun of(code: Int): MediaKey? = entries.firstOrNull { it.code == code }
    }
}

/** One notification as the watch takes it. [timestamp] is local time, `yyyyMMdd'T'HHmmss`. */
data class WatchNotification(
    val id: Int,
    val packageName: String,
    val appName: String,
    val title: String,
    val body: String,
    val timestamp: String,
    val key: String? = null,
    val isCall: Boolean = false,
)

/** Whether the watch charges, is worn and thinks its wearer asleep; null for what it left out. */
data class WatchBody(val charging: Boolean, val worn: Boolean?, val asleep: Boolean?)

/** What the watch says about itself. */
object Reports {
    /** 2/1: battery.level (0-100) and whether it charges. */
    fun battery(system: Pr?): Pair<Int, Boolean>? {
        val battery = system?.msg(2)?.msg(1) ?: return null
        val level = battery.int(1) ?: return null
        return level to (battery.int(2) == 1)
    }

    /**
     * 2/17 and 2/18: whether it says start (findDevice 0, or left out, as Gadgetbridge reads it)
     * rather than stop; null when the command has no system part.
     */
    fun findDevice(system: Pr?): Boolean? = system?.let { (it.int(5) ?: 0) == 0 }

    /** 2/78: basicDeviceState: charging (1), battery level (2), worn (3), asleep (4). */
    fun deviceState(system: Pr?): WatchBody? {
        val s = system?.msg(48) ?: return null
        return WatchBody(charging = s.bool(1) == true, worn = s.bool(3), asleep = s.bool(4))
    }

    /**
     * 2/29: the watch's menu, system.displayItems (10), in its order; null when the answer holds
     * none. An entry without a code is left out; one without a name is named by its code.
     */
    fun menu(system: Pr?): List<MenuItem>? {
        val items = system?.msg(10) ?: return null
        return items.msgs(1).mapNotNull { d ->
            val code = d.string(1)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            MenuItem(
                code = code,
                name = d.string(2)?.takeIf { it.isNotBlank() } ?: code,
                shown = d.bool(3) != true,
                more = d.bool(6) == true,
                settings = d.int(4) == 1,
            )
        }
    }

    /** 2/2: firmware and model. */
    fun deviceInfo(system: Pr?): Pair<String, String>? {
        val info = system?.msg(3) ?: return null
        return (info.string(2) ?: "") to (info.string(4) ?: "")
    }

    /** 7/15 from the watch: status (0 = go ahead), pixel format, size. */
    fun iconRequest(notification: Pr?): Triple<Int, Int, Int>? {
        val r = notification?.msg(15) ?: return null
        return Triple(r.int(1) ?: 0, r.int(2) ?: 0, r.int(3) ?: 0)
    }

    /** 22/0 from the watch: error (0 = fine), where to resume, the part size. */
    /**
     * 4/4's answer: 0 to go ahead (also when the status is left out, as Gadgetbridge reads it),
     * anything else no (2: the face is there already); null when the reply has no watchface part.
     */
    fun faceInstallStatus(command: Command): Int? = command.watchface?.let { it.int(5) ?: 0 }

    fun uploadAck(command: Command): Triple<Int, Int, Int?> {
        val ack = command.dataUpload?.msg(2)
        return Triple(ack?.int(2) ?: -1, ack?.int(4) ?: 0, ack?.int(5))
    }

    /** 18/2: the button's code, and the volume the watch asks for (MediaKey.volume; for the volume buttons). */
    fun mediaKey(command: Command): Pair<Int, Int?>? {
        val key = command.music?.msg(2) ?: return null
        return (key.int(1) ?: return null) to key.int(2)
    }

    /** 8/1 and 8/2: the activity files the watch holds, as 7-byte ids back to back. */
    fun fileIds(health: Pr?): ByteArray = health?.bytes(2) ?: ByteArray(0)
}

/**
 * The heart-rate setting xrnfit wants, from what the watch reported and the owner's choices on the
 * Watch page: [every] null leaves the interval as it is (-1 off, 0 smart, else minutes),
 * [advancedSleep] null leaves advanced sleep monitoring as it is, and [alertHigh] and [alertLow]
 * null leave the heart-rate alerts as they are (0 off, else the beats a minute that make the watch
 * buzz). Equal to [current] when there's nothing to send.
 */
fun wantedHeartRate(
    current: HeartRateConfig,
    every: Int?,
    advancedSleep: Boolean?,
    alertHigh: Int? = null,
    alertLow: Int? = null,
): HeartRateConfig = current.copy(
    intervalMin = if (every == null) current.intervalMin else every.takeIf { it >= 0 },
    sleepDetection = advancedSleep ?: current.sleepDetection,
    alarmHigh = alertHigh?.coerceAtLeast(0) ?: current.alarmHigh,
    alarmLow = alertLow?.coerceAtLeast(0) ?: current.alarmLow,
)

/** A face on the watch, as its list names it ([Commands.faces]). */
data class WatchFace(val id: String, val name: String, val active: Boolean, val canDelete: Boolean) {
    /** Only a face that isn't built in and isn't the one showing can go, as Gadgetbridge allows. */
    val deletable: Boolean get() = canDelete && !active

    companion object {
        /** WatchfaceList { WatchfaceInfo { id = 1, name = 2, active = 3, canDelete = 4 }… } in [watchface], or null without one. */
        fun list(watchface: Pr?): List<WatchFace>? {
            val list = watchface?.msg(1) ?: return null
            return list.msgs(1).mapNotNull { f ->
                val id = f.string(1)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                WatchFace(id, f.string(2)?.takeIf { it.isNotBlank() } ?: id, f.bool(3) ?: false, f.bool(4) ?: false)
            }
        }
    }
}
