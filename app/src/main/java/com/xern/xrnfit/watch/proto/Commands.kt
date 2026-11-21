/*
 * The commands xrnfit sends the watch and reads back, from Gadgetbridge's Xiaomi services and protos
 * (XiaomiAuthService, XiaomiSystemService, XiaomiHealthService, XiaomiNotificationService;
 * xiaomi.proto and wear_*.proto; AGPL-3.0, https://codeberg.org/Freeyourgadget/Gadgetbridge,
 * commit 3c30da0). Only what xrnfit uses: auth, clock, battery and device info, the user's profile,
 * the heart-rate setting, activity files, notifications and calls.
 *
 * Every command is Command{type = 1, subtype = 2, one body field, status = 100}.
 */
package com.xern.xrnfit.watch.proto

import java.time.ZonedDateTime

/** A command from the watch. */
class Command(bytes: ByteArray) {
    private val pr = Pr(bytes)
    val type: Int = pr.int(1) ?: throw ProtoError("command without a type")
    val subtype: Int = pr.int(2) ?: 0
    val status: Int? = pr.int(100)
    val auth: Pr? get() = pr.msg(3)
    val system: Pr? get() = pr.msg(4)
    val notification: Pr? get() = pr.msg(9)
    val health: Pr? get() = pr.msg(10)
    val dataUpload: Pr? get() = pr.msg(24)

    override fun toString() = "$type/$subtype" + (status?.let { " status $it" } ?: "")
}

object Type {
    const val AUTH = 1
    const val SYSTEM = 2
    const val NOTIFICATION = 7
    const val HEALTH = 8
    const val MUSIC = 18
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

    // ---- health (XiaomiHealthService) -----------------------------------------------------------

    const val USER_INFO = 0
    const val FILES_TODAY = 1
    const val FILES_PAST = 2
    const val FILE_FETCH = 3
    const val FILE_ACK = 5
    const val HEART_RATE_GET = 10
    const val HEART_RATE_SET = 11

    /** The owner, for the watch's calories and stride: height cm, weight kg, birthday yyyymmdd, 1 male / 2 female. */
    fun userInfo(heightCm: Int, weightKg: Float, birthday: Int, female: Boolean, age: Int, goalSteps: Int): ByteArray {
        // Gadgetbridge's estimate, used for the watch's heart-rate zones.
        var maxHeartRate = Math.round(if (age <= 40) 220.0 - age else 207 - 0.7 * age).toInt()
        if (maxHeartRate !in 100..220) maxHeartRate = 175
        val info = Pb()
            .uint(1, heightCm)
            .float(2, weightKg)
            .uint(3, birthday)
            .uint(4, if (female) 2 else 1)
            .uint(5, maxHeartRate)
            .uint(6, 350) // calories goal: Gadgetbridge's default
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
    fun heartRateSet(current: HeartRateConfig, intervalMin: Int?): ByteArray {
        val c = current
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

    // ---- music (XiaomiMusicService): only enough to answer the watch's question ----------------

    const val MUSIC_GET = 0
    const val MUSIC_STATE = 1

    /**
     * "Nothing is playing", in answer to 18/0. While its music screen is open the watch asks every
     * second until it gets an answer; xrnfit doesn't control music, so this is all it says.
     */
    fun nothingPlaying(volumePercent: Int): ByteArray =
        command(Type.MUSIC, MUSIC_STATE, 20, Pb().msg(1, Pb().uint(1, 0).uint(2, volumePercent.coerceIn(0, 100))))

    fun dismiss(id: Int, packageName: String, key: String?): ByteArray {
        val nid = Pb().uint(1, id).string(2, packageName).apply { if (key != null) string(4, key) }
        return command(Type.NOTIFICATION, DISMISS, 9, Pb().msg(4, Pb().msg(1, nid)))
    }
}

/** The watch's heart-rate setting, as 8/10 reports it. */
data class HeartRateConfig(
    /** Null when measuring is off; 0 = "smart". */
    val intervalMin: Int?,
    val sleepDetection: Boolean = true,
    val breathingScore: Int = 0,
    val alarmHigh: Int = 0,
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

/** What the watch says about itself. */
object Reports {
    /** 2/1: battery.level (0-100) and whether it charges. */
    fun battery(system: Pr?): Pair<Int, Boolean>? {
        val battery = system?.msg(2)?.msg(1) ?: return null
        val level = battery.int(1) ?: return null
        return level to (battery.int(2) == 1)
    }

    /** 2/78: basicDeviceState: charging, battery level, worn. */
    fun deviceState(system: Pr?): Triple<Boolean, Int?, Boolean>? {
        val s = system?.msg(48) ?: return null
        return Triple(s.bool(1) == true, s.int(2), s.bool(3) == true)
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
    fun uploadAck(command: Command): Triple<Int, Int, Int?> {
        val ack = command.dataUpload?.msg(2)
        return Triple(ack?.int(2) ?: -1, ack?.int(4) ?: 0, ack?.int(5))
    }

    /** 8/1 and 8/2: the activity files the watch holds, as 7-byte ids back to back. */
    fun fileIds(health: Pr?): ByteArray = health?.bytes(2) ?: ByteArray(0)
}
