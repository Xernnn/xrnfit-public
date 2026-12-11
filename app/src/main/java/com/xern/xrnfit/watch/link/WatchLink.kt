/*
 * One session with the watch over its serial link, after Gadgetbridge's XiaomiSppSupport and
 * XiaomiSppProtocolV2 (AGPL-3.0, commit 3c30da0). It works on plain streams, so the tests can run a
 * whole session against a pretend watch; the service hands it a Bluetooth socket's.
 *
 * Opening: ask the version in V1 framing (5 s), start a V2 session, then the auth handshake.
 * After that, protobuf commands go encrypted on channel 1, and activity files come in chunks on
 * channel 5. Every DATA frame from the watch is acked at once; frames to it go through the
 * [SendWindow], resent after 10 s, and the link closes after three resends without an answer.
 */
package com.xern.xrnfit.watch.link

import com.xern.xrnfit.watch.proto.Command
import com.xern.xrnfit.watch.proto.ProtoError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class LinkClosed(message: String) : IOException(message)

class WatchLink(
    private val input: InputStream,
    private val output: OutputStream,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = {},
    private val resendMs: Long = V2.SEND_TIMEOUT_MS.toLong(),
) {
    private val lock = Any()

    /**
     * Held from taking frames off the [window] until they're written. Frames get their sequence
     * numbers as they leave the window, and the fetcher, the event handler, notifications and music
     * all send from their own threads: without it, one could write 6 before another wrote 5.
     */
    private val writing = Any()
    private val window = SendWindow()
    private var resend: Job? = null
    private var reader: Job? = null

    @Volatile private var v2 = false
    @Volatile private var keys: SessionKeys? = null

    private val version = CompletableDeferred<ByteArray>()
    private val sessionAnswer = CompletableDeferred<Unit>()
    private val waiting = HashMap<Pair<Int, Int>, CompletableDeferred<Command>>()
    private val requests = Mutex()

    /** Ends when the link does, with the reason. */
    val closed = CompletableDeferred<Throwable>()

    private val _events = MutableSharedFlow<Command>(extraBufferCapacity = 64)

    /** Commands the watch sends on its own: notification dismissals, call buttons, state changes. */
    val events: SharedFlow<Command> = _events

    /** Activity-file chunks (channel 5), already decrypted. */
    val activity = Channel<ByteArray>(Channel.UNLIMITED)

    /** The watch's protocol version, once [open] has it. */
    var protocolVersion: Int = 0
        private set

    /**
     * Version, session, auth. Throws [AuthFailed] for a wrong key, [LinkClosed] otherwise, also when
     * the watch doesn't answer in time: a timeout is a dropped link, never a cancellation, so it can't
     * end the caller's reconnect loop.
     */
    suspend fun open(secret: ByteArray, deviceInfo: ByteArray) {
        reader = scope.launch(Dispatchers.IO) { readLoop() }
        write(V1.VERSION_REQUEST)
        val v = withTimeoutOrNull(VERSION_MS) { version.await() }
        protocolVersion = v?.firstOrNull()?.toInt()?.and(0xFF) ?: 1
        log("protocol version $protocolVersion (${v?.toHex() ?: "no answer"})")
        if (protocolVersion < 2) throw LinkClosed("the watch speaks protocol $protocolVersion; only 2 and later are supported")
        v2 = true
        write(V2.sessionStart())
        withTimeoutOrNull(VERSION_MS) { sessionAnswer.await() } ?: throw LinkClosed("no answer to the session start")
        val handshake = Handshake(secret)
        val nonceReply = request(handshake.start())
        val (confirm, sessionKeys) = handshake.answer(nonceReply, deviceInfo)
        // In place before the confirmation goes, so nothing encrypted after it is missed (auth itself is plain).
        keys = sessionKeys
        val confirmed = request(confirm)
        log("authenticated (${confirmed.status ?: "no status"})")
    }

    /** Sends [command] and waits for the watch's answer of the same type and subtype; [LinkClosed] if none comes. */
    suspend fun request(command: ByteArray, timeoutMs: Long = REQUEST_MS): Command = requests.withLock {
        val c = Command(command)
        val answer = CompletableDeferred<Command>()
        synchronized(lock) { waiting[c.type to c.subtype] = answer }
        try {
            send(command)
            withTimeoutOrNull(timeoutMs) { answer.await() } ?: throw LinkClosed("no answer to ${c.type}/${c.subtype}")
        } finally {
            synchronized(lock) { waiting.remove(c.type to c.subtype) }
        }
    }

    /** Sends [command] without waiting for an answer. Auth goes in the clear; the rest encrypted. */
    fun send(command: ByteArray) {
        val type = Command(command).type
        val k = keys
        val payload = if (type == 1 || k == null) {
            V2.data(V2.CHANNEL_PROTOBUF, V2.PLAIN, command)
        } else {
            V2.data(V2.CHANNEL_PROTOBUF, V2.ENCRYPTED, WatchCrypto.ctr(k.encrypt, command))
        }
        writeInOrder { window.send(payload) }
        armResend(restart = false)
    }

    /** A part of an upload (an icon), on the data channel, in the clear as the watch takes it. */
    fun sendData(part: ByteArray) {
        writeInOrder { window.send(V2.data(V2.CHANNEL_DATA, V2.PLAIN, part)) }
        armResend(restart = false)
    }

    fun close(reason: Throwable = LinkClosed("closed")) {
        if (!closed.complete(reason)) return
        runCatching { input.close() }
        runCatching { output.close() }
        resend?.cancel()
        reader?.cancel()
        activity.close()
        synchronized(lock) {
            waiting.values.forEach { it.completeExceptionally(reason) }
            waiting.clear()
        }
        version.completeExceptionally(reason)
        sessionAnswer.completeExceptionally(reason)
    }

    // ---- writing ----------------------------------------------------------------------------------

    private fun write(frame: ByteArray) {
        try {
            synchronized(output) {
                output.write(frame)
                output.flush()
            }
        } catch (e: IOException) {
            close(e)
        }
    }

    private fun writeAll(frames: List<ByteArray>) = frames.forEach(::write)

    /** Takes frames from the window and writes them before anyone else can take any. */
    private fun writeInOrder(take: () -> List<ByteArray>) = synchronized(writing) {
        writeAll(synchronized(lock) { take() })
    }

    /** Starts the resend timer, or restarts it after an ack moved the window. */
    private fun armResend(restart: Boolean) {
        synchronized(lock) {
            if (!window.hasInFlight) {
                resend?.cancel()
                resend = null
                return
            }
            if (!restart && resend?.isActive == true) return
            resend?.cancel()
            resend = scope.launch {
                delay(resendMs)
                var gaveUp = false
                synchronized(writing) {
                    val again = synchronized(lock) { window.timedOut() }
                    if (again == null) {
                        gaveUp = true
                    } else {
                        log("resending ${again.size} frames")
                        writeAll(again)
                    }
                }
                if (gaveUp) {
                    close(LinkClosed("the watch stopped acknowledging"))
                } else {
                    synchronized(lock) { resend = null }
                    armResend(restart = false)
                }
            }
        }
    }

    // ---- reading ----------------------------------------------------------------------------------

    private suspend fun readLoop() {
        val chunk = ByteArray(1024)
        var buf = ByteArray(4096)
        var len = 0
        try {
            while (true) {
                val n = input.read(chunk)
                if (n < 0) throw LinkClosed("the watch closed the link")
                if (len + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, len + n))
                chunk.copyInto(buf, len, 0, n)
                len += n
                while (len > 0) {
                    val used = if (v2) onV2(buf, len) else onV1(buf, len)
                    if (used == 0) break
                    buf.copyInto(buf, 0, used, len)
                    len -= used
                }
            }
        } catch (e: IOException) {
            close(e)
        } catch (e: RuntimeException) {
            close(LinkClosed("reading failed: ${e.javaClass.simpleName}: ${e.message}"))
        }
    }

    private fun onV1(buf: ByteArray, len: Int): Int = when (val p = V1.parse(buf, len)) {
        is Parsed.NeedMore -> 0
        is Parsed.Skip -> p.n
        is Parsed.Bad -> p.size
        is Parsed.Ok -> {
            if (p.value.channel == 0) version.complete(p.value.payload)
            p.size
        }
    }

    private fun onV2(buf: ByteArray, len: Int): Int = when (val p = V2.parse(buf, len)) {
        is Parsed.NeedMore -> 0
        is Parsed.Skip -> p.n
        is Parsed.Bad -> p.size.also { log("dropped a frame with a bad checksum") }
        is Parsed.Ok -> {
            onPacket(p.value)
            p.size
        }
    }

    private fun onPacket(p: V2.Packet) {
        when (p.type) {
            V2.ACK -> {
                writeInOrder { window.acked(p.seq) }
                armResend(restart = true)
            }
            V2.NACK -> {
                writeInOrder { window.nacked(p.seq) }
                armResend(restart = true)
            }
            V2.SESSION -> sessionAnswer.complete(Unit)
            V2.DATA -> {
                write(V2.ack(p.seq))
                val body = if (p.opcode == V2.ENCRYPTED) {
                    keys?.let { WatchCrypto.ctr(it.decrypt, p.body) } ?: return log("encrypted frame before auth")
                } else {
                    p.body
                }
                when (p.channel) {
                    V2.CHANNEL_PROTOBUF -> onCommand(body)
                    V2.CHANNEL_ACTIVITY -> activity.trySend(body)
                    else -> log("frame on channel ${p.channel} ignored")
                }
            }
        }
    }

    private fun onCommand(bytes: ByteArray) {
        val c = try {
            Command(bytes)
        } catch (e: ProtoError) {
            return log("unreadable command: ${e.message}")
        }
        val waiter = synchronized(lock) { waiting.remove(c.type to c.subtype) }
        if (waiter != null) waiter.complete(c) else _events.tryEmit(c)
    }

    private companion object {
        const val VERSION_MS = 5_000L
        const val REQUEST_MS = 10_000L
    }
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02X".format(it) }
