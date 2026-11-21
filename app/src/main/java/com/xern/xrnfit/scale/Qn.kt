/*
 * The QN / Yolanda scale protocol, as Renpho's "QN-Scale" speaks it.
 *
 * Ported from openScale's QNHandler.kt (https://github.com/oliexdev/openScale), copyright olie.xdev,
 * GPL-3.0-or-later, which is why xrnfit is GPL-3.0 too. Only the parts a classic QN scale and the
 * ES-30M-style frames use are here, checked against a weighing captured from the owner's scale.
 */
package com.xern.xrnfit.scale

import java.util.UUID

/** Where a write goes. A "type 2" scale (FFF0) takes both on FFF2; a "type 1" (FFE0) splits them. */
enum class Target { CONFIG, TIME }

/**
 * A finished weighing. [impedance] is the scale's first resistance reading, in ohms; [fat] is the
 * scale's own body fat in percent, worked out for the [ScaleProfile] it was sent (null without one).
 */
data class Reading(val kg: Double, val impedance: Int?, val impedance2: Int?, val fat: Double? = null)

/** Who is weighing: the scale works its body fat out from these and the impedance it measures. */
data class ScaleProfile(val female: Boolean, val age: Int, val heightCm: Int)

sealed interface QnEvent {
    class Write(val target: Target, val bytes: ByteArray) : QnEvent
    /** The number on the scale's display as it settles. */
    data class Live(val kg: Double) : QnEvent
    /** The weighing is done; disconnect once the writes before it are out. */
    data class Done(val reading: Reading) : QnEvent
}

fun uuid16(short: Int): UUID = UUID.fromString(String.format("0000%04x-0000-1000-8000-00805f9b34fb", short))

object QnUuids {
    val T1_SERVICE: UUID = uuid16(0xFFE0)
    val T1_NOTIFY: UUID = uuid16(0xFFE1)
    val T1_INDICATE: UUID = uuid16(0xFFE2)
    val T1_CONFIG: UUID = uuid16(0xFFE3)
    val T1_TIME: UUID = uuid16(0xFFE4)
    val T2_SERVICE: UUID = uuid16(0xFFF0)
    val T2_NOTIFY: UUID = uuid16(0xFFF1)
    val T2_SHARED: UUID = uuid16(0xFFF2)
    val CCCD: UUID = uuid16(0x2902)
    val NOTIFY = listOf(T1_NOTIFY, T1_INDICATE, T2_NOTIFY)
}

/** openScale's SCALE_UNIX_TIMESTAMP_OFFSET: the scale counts seconds from here. */
private const val SCALE_EPOCH_OFFSET_S = 946_702_800L
private const val TOO_LIGHT_KG = 5.0
private const val TOO_HEAVY_KG = 250.0

/**
 * One connection's conversation. Feed it every notification; do what it says, in order. With a
 * [profile], the scale is told who's weighing and its body fat is kept; without one it's told the
 * profile openScale captured (a man of 33 and 172 cm), since it won't weigh unanswered, and its
 * body fat, being that man's, is dropped.
 */
class QnSession(
    private val profile: ScaleProfile? = null,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private var protocol: Byte? = null
    private var factor = 100.0
    private var configured = false
    private var settled: Double? = null
    private var done = false

    /** The weight it last showed as settled, for when the scale goes quiet before measuring impedance. */
    fun fallback(): Reading? = if (done) null else settled?.let { Reading(it, null, null) }

    fun onFrame(frame: ByteArray): List<QnEvent> {
        if (frame.size < 3 || done) return emptyList()
        if (protocol == null) protocol = frame[2]
        return when (frame[0].toInt() and 0xFF) {
            0x12 -> scaleInfo(frame)
            0x14 -> listOf(QnEvent.Write(Target.CONFIG, timeSync()))
            0x21 -> handshake()
            0x10 -> weight(frame)
            else -> emptyList() // 0x23 stored records, 0xA1 acks: not needed for a live weighing
        }
    }

    private fun pt(): Byte = protocol ?: 0

    private fun scaleSeconds(): Long = nowSeconds() - SCALE_EPOCH_OFFSET_S

    private fun le32(t: Long): ByteArray = byteArrayOf(t.toByte(), (t shr 8).toByte(), (t shr 16).toByte(), (t shr 24).toByte())

    /** 0x12 says how weights are scaled; only then may the unit and the time be sent. */
    private fun scaleInfo(frame: ByteArray): List<QnEvent> {
        if (frame.size <= 10) return emptyList()
        factor = if (frame[10].toInt() == 1) 100.0 else 10.0
        if (configured) return emptyList()
        configured = true
        // Kilograms; the other fields stay zero, since an odd value here can switch off impedance.
        val config = withSum(byteArrayOf(0x13, 0x09, pt(), 0x01, 0x10, 0, 0, 0, 0))
        val time = byteArrayOf(0x02) + le32(scaleSeconds())
        return listOf(QnEvent.Write(Target.CONFIG, config), QnEvent.Write(Target.TIME, time))
    }

    private fun timeSync(): ByteArray = withSum(byteArrayOf(0x20, 0x08, pt()) + le32(scaleSeconds()) + byteArrayOf(0))

    /** 0x21: the replies a QN scale waits for before it measures, then the stored-record query. */
    private fun handshake(): List<QnEvent> = listOf(
        QnEvent.Write(Target.CONFIG, withSum(bytes(0xA0, 0x0D, 0x04, 0xFE, 0, 0, 0, 0, 0, 0, 0, 0, 0))),
        QnEvent.Write(Target.CONFIG, profileFrame()),
        QnEvent.Write(Target.CONFIG, withSum(bytes(0x22, 0x06, pt().toInt(), 0x00, 0x03, 0))),
    )

    /**
     * 0xA0 02, the profile the scale works body fat out for: sex (0 man, 1 woman), age, height in
     * millimetres (whole centimetres, as the scale's app sends it), and 0x04 for its usual
     * algorithm (renpho-escs20m's build_user_profile_command). Bytes 3-5 stay as captured.
     */
    private fun profileFrame(): ByteArray {
        val p = profile ?: return withSum(bytes(0xA0, 0x0D, 0x02, 0x01, 0x00, 0x08, 0x00, 0x21, 0x06, 0xB8, 0x04, 0x02, 0))
        val mm = p.heightCm.coerceIn(40, 240) * 10
        return withSum(bytes(0xA0, 0x0D, 0x02, 0x01, 0x00, 0x08, if (p.female) 1 else 0, p.age.coerceIn(0, 255), mm shr 8, mm and 0xFF, 0x04, 0x02, 0))
    }

    private fun weight(frame: ByteArray): List<QnEvent> {
        // Too short for either layout's state byte: a frame cut short, not a reason to give up.
        if (frame.size < 5) return emptyList()
        val state = frame.u8(4)
        // Two layouts: the ES-30M's (state at 4, weight at 5-6) on a scale that scales by 10, and the
        // original (weight at 3-4, stable flag at 5).
        val es30m = state <= 2 && factor == 10.0
        val kg: Double
        val stable: Boolean
        val r1: Int
        val r2: Int
        var fat: Double? = null
        if (es30m) {
            if (frame.size < 11) return emptyList()
            // These count in hundredths whatever 0x12 says. openScale divides by 10 and then by 10
            // again above 250 kg, which is the same for any adult but shows a 20 kg child as 200.
            kg = frame.be16(5) / 100.0
            // On the 0xFF family only state 2 carries the impedance; state 1 reads R1 = R2 = 0.
            stable = if (pt() == 0xFF.toByte()) state == 2 else state >= 1
            if (state >= 1 && kg > 0) settled = kg
            r1 = frame.be16(7)
            r2 = frame.be16(9)
            // The 14-byte frame ends with the scale's own body fat, in tenths of a percent, before the sum.
            if (profile != null && frame.size >= 14 && frame.u8(1) >= 0x0E) fat = (frame.be16(11) / 10.0).takeIf { it > 0 && it < 100 }
        } else {
            if (frame.size < 10) return emptyList()
            kg = plausible(frame.be16(3) / factor)
            stable = frame.u8(5) == 1
            if (stable && kg > 0) settled = kg
            r1 = frame.be16(6)
            r2 = frame.be16(8)
        }
        if (kg <= 0) return emptyList()
        if (!stable) return listOf(QnEvent.Live(kg))
        done = true
        val events = mutableListOf<QnEvent>(QnEvent.Live(kg))
        // The 0xFF family keeps sending the final frame until it's acknowledged.
        if (pt() == 0xFF.toByte()) events += QnEvent.Write(Target.CONFIG, withSum(byteArrayOf(0x1F, 0x05, pt(), 0x10, 0)))
        events += QnEvent.Done(Reading(kg, r1.takeIf { it > 0 }, r2.takeIf { it > 0 }, fat.takeIf { r1 > 0 }))
        return events
    }

    /** Some scales report in tenths before 0x12 says so: a weight off by ten is read again. */
    private fun plausible(kg: Double): Double = when {
        kg <= 0 -> 0.0
        kg <= TOO_LIGHT_KG || kg >= TOO_HEAVY_KG -> kg / 10
        else -> kg
    }
}

private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

/** The last byte becomes the sum of the others, modulo 256. */
internal fun withSum(frame: ByteArray): ByteArray {
    var sum = 0
    for (i in 0 until frame.lastIndex) sum += frame[i].toInt() and 0xFF
    frame[frame.lastIndex] = sum.toByte()
    return frame
}

private fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF

private fun ByteArray.be16(i: Int) = (u8(i) shl 8) or u8(i + 1)

/**
 * The address type to connect with: whatever the pairing scan saw, else public. Don't guess from the
 * address: the owner's scale has an address whose top two bits say "random static", yet it
 * advertises a public address, and connecting as random waits for a device that never answers.
 */
fun connectAddressType(seenInScan: Int?): Int = seenInScan ?: ADDRESS_TYPE_PUBLIC

/** BluetoothDevice.ADDRESS_TYPE_PUBLIC, kept here so the rule above is testable off Android. */
const val ADDRESS_TYPE_PUBLIC = 0
