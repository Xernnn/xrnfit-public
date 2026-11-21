/*
 * How bytes travel over the watch's serial (SPP) link, from Gadgetbridge's XiaomiSppPacketV1 and
 * XiaomiSppPacketV2 (AGPL-3.0, https://codeberg.org/Freeyourgadget/Gadgetbridge, commit 3c30da0).
 *
 * The phone first asks for the protocol version in the old V1 framing; a watch that answers 2 or
 * more then speaks V2:
 *   A5 A5 | type (low nibble) | seq | u16 LE length | u16 LE CRC-16/ARC of the payload | payload
 * DATA payloads start with a channel and an opcode (1 plain, 2 encrypted).
 */
package com.xern.xrnfit.watch.link

object V1 {
    /** "What protocol do you speak?": channel 0, flags C0, length 3, opcode READ, serial 0, plain, no payload. */
    val VERSION_REQUEST = byteArrayOf(0xBA.toByte(), 0xDC.toByte(), 0xFE.toByte(), 0x00, 0xC0.toByte(), 0x03, 0x00, 0x00, 0x00, 0x00, 0xEF.toByte())

    data class Frame(val channel: Int, val opcode: Int, val payload: ByteArray)

    /** The first V1 frame in [buf], or what to do instead. */
    fun parse(buf: ByteArray, len: Int): Parsed<Frame> {
        if (len < 11) return Parsed.NeedMore
        if (buf[0] != 0xBA.toByte() || buf[1] != 0xDC.toByte() || buf[2] != 0xFE.toByte()) return Parsed.Skip(skipTo(buf, len, 0xBA.toByte()))
        val size = u16(buf, 5) + 8
        // Shorter than the header itself: not a frame.
        if (size < 11) return Parsed.Skip(skipTo(buf, len, 0xBA.toByte()))
        if (len < size) return Parsed.NeedMore
        if (buf[size - 1] != 0xEF.toByte()) return Parsed.Skip(skipTo(buf, len, 0xBA.toByte()))
        return Parsed.Ok(Frame(buf[3].toInt() and 0x0F, buf[7].toInt() and 0xFF, buf.copyOfRange(10, size - 1)), size)
    }
}

object V2 {
    const val NACK = 0
    const val ACK = 1
    const val SESSION = 2
    const val DATA = 3

    const val CHANNEL_PROTOBUF = 1
    const val CHANNEL_DATA = 2
    const val CHANNEL_ACTIVITY = 5

    const val PLAIN = 1
    const val ENCRYPTED = 2

    const val SESSION_START = 1

    /** What the phone asks for: version 1.0.0, frames up to 64,512 bytes, 32 in flight, a 10 s send timeout. */
    const val MAX_PACKET = 0xFC00
    const val WINDOW = 32
    const val SEND_TIMEOUT_MS = 10_000

    data class Packet(val type: Int, val seq: Int, val payload: ByteArray) {
        val channel: Int get() = payload[0].toInt() and 0x0F
        val opcode: Int get() = payload[1].toInt() and 0xFF
        val body: ByteArray get() = payload.copyOfRange(2, payload.size)
    }

    /** CRC-16/ARC: reflected polynomial 0xA001, starting at 0. */
    fun crc16(b: ByteArray, from: Int = 0, to: Int = b.size): Int {
        var crc = 0
        for (i in from until to) {
            crc = crc xor (b[i].toInt() and 0xFF)
            repeat(8) { crc = if (crc and 1 != 0) (crc ushr 1) xor 0xA001 else crc ushr 1 }
        }
        return crc
    }

    fun frame(type: Int, seq: Int, payload: ByteArray): ByteArray {
        val out = ByteArray(8 + payload.size)
        out[0] = 0xA5.toByte()
        out[1] = 0xA5.toByte()
        out[2] = (type and 0x0F).toByte()
        out[3] = (seq and 0xFF).toByte()
        putU16(out, 4, payload.size)
        putU16(out, 6, crc16(payload))
        payload.copyInto(out, 8)
        return out
    }

    fun ack(seq: Int): ByteArray = frame(ACK, seq, ByteArray(0))

    /** The DATA payload: channel, opcode, body. Its frame gets a sequence number when it's sent. */
    fun data(channel: Int, opcode: Int, body: ByteArray): ByteArray =
        byteArrayOf(channel.toByte(), opcode.toByte()) + body

    /** The phone's "start the session", sent once with sequence number 0, outside the send window. */
    fun sessionStart(): ByteArray {
        fun tlv(key: Int, value: ByteArray) = byteArrayOf(key.toByte(), (value.size and 0xFF).toByte(), (value.size ushr 8).toByte()) + value
        fun u16(v: Int) = byteArrayOf((v and 0xFF).toByte(), (v ushr 8).toByte())
        val payload = byteArrayOf(SESSION_START.toByte()) +
            tlv(1, byteArrayOf(1, 0, 0)) + tlv(2, u16(MAX_PACKET)) + tlv(3, u16(WINDOW)) + tlv(4, u16(SEND_TIMEOUT_MS))
        return frame(SESSION, 0, payload)
    }

    /**
     * The first V2 packet in [buf]. A frame with a bad CRC, or of an unknown type, is skipped whole
     * ([Parsed.Bad]): the watch sends it again when it isn't acked.
     */
    fun parse(buf: ByteArray, len: Int): Parsed<Packet> {
        if (len < 8) return Parsed.NeedMore
        if (buf[0] != 0xA5.toByte() || buf[1] != 0xA5.toByte()) return Parsed.Skip(skipTo(buf, len, 0xA5.toByte()))
        val size = 8 + u16(buf, 4)
        if (len < size) return Parsed.NeedMore
        val type = buf[2].toInt() and 0x0F
        if (crc16(buf, 8, size) != u16(buf, 6) || type > DATA || (type == DATA && size < 10)) return Parsed.Bad(size)
        return Parsed.Ok(Packet(type, buf[3].toInt() and 0xFF, buf.copyOfRange(8, size)), size)
    }
}

sealed interface Parsed<out T> {
    data object NeedMore : Parsed<Nothing>
    /** Not a frame here: drop [n] bytes and look again. */
    data class Skip(val n: Int) : Parsed<Nothing>
    data class Bad(val size: Int) : Parsed<Nothing>
    data class Ok<T>(val value: T, val size: Int) : Parsed<T>
}

/** Where the next possible frame starts: the next [marker] after position 0, or everything if none. */
private fun skipTo(buf: ByteArray, len: Int, marker: Byte): Int {
    for (i in 1 until len) if (buf[i] == marker) return i
    return len
}

internal fun u16(b: ByteArray, at: Int): Int = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

internal fun putU16(b: ByteArray, at: Int, v: Int) {
    b[at] = (v and 0xFF).toByte()
    b[at + 1] = ((v ushr 8) and 0xFF).toByte()
}
