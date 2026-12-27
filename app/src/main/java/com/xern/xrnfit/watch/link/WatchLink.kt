/*
 * One session with the watch over its serial link, after Gadgetbridge's XiaomiSppSupport and
 * XiaomiSppProtocolV2 (AGPL-3.0, commit 3c30da0). It works on plain streams, so the tests can run a
 * whole session against a pretend watch; the service hands it a Bluetooth socket's.
 *
 * Opening: ask the version in V1 framing (5 s), start a V2 session, then the auth handshake.
 * After that, protobuf commands go encrypted on channel 1, and activity files come in chunks on
 * channel 5. Every DATA frame from the watch is acked at once; frames to it go through the
 * [SendWindow], resent after 10 s, and the link closes after three resends without an answer, or
 * after two requests in a row the watch didn't answer though it answers them ([request]).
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class LinkClosed(message: String) : IOException(message)

class WatchLink(
    private val input: InputStream,
    private val output: OutputStream,
    private val scope: CoroutineScope,
    private val log: (String) -> Unit = {},
    private val resendMs: Long = V2.SEND_TIMEOUT_MS.toLong(),
    /**
     * The requests (type and subtype) the watch has answered, kept by the caller from one link to
     * the next: only these count toward closing a link that stopped answering.
     */
    private val answered: MutableSet<Int> = ConcurrentHashMap.newKeySet(),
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

    /** Requests in a row that went unanswered, of kinds the watch has answered before. */
    private val unanswered = AtomicInteger()

    /** The kinds of requests given up on: an answer to one that still comes shows the watch listens. */
    private val givenUp: MutableSet<Int> = ConcurrentHashMap.newKeySet()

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

    /**
     * Sends [command] and waits for the watch's answer of the same type and subtype; [LinkClosed] if
     * none comes. A watch can go on acknowledging frames while it answers nothing, and the resends
     * never notice: so two requests in a row it doesn't answer close the link, and the service
     * connects again. Only kinds it has answered before count, since some it never answers at all
     * (the weather's places, maybe the SpO2 setting) and a request for one of those says nothing.
     * An answer that comes after its request was given up on breaks the row as any answer does.
     */
    suspend fun request(command: ByteArray, timeoutMs: Long = REQUEST_MS): Command = requests.withLock {
        val c = Command(command)
        val kind = c.type shl 16 or c.subtype
        val answer = CompletableDeferred<Command>()
        synchronized(lock) { waiting[c.type to c.subtype] = answer }
        val got = try {
            send(command)
            withTimeoutOrNull(timeoutMs) { answer.await() }
        } finally {
            synchronized(lock) { waiting.remove(c.type to c.subtype) }
        }
        if (got != null) {
            answered += kind
            unanswered.set(0)
            return@withLock got
        }
        givenUp += kind
        if (kind in answered && unanswered.incrementAndGet() >= UNANSWERED_IN_A_ROW) close(LinkClosed("the watch stopped answering"))
        throw LinkClosed("no answer to ${c.type}/${c.subtype}")
    }

    /**
     * Sends [command] without waiting for an answer. Auth goes in the clear; the rest encrypted.
     * Returns the frame's place, for [delivered].
     */
    fun send(command: ByteArray): Long {
        val type = Command(command).type
        val k = keys
        val payload = if (type == 1 || k == null) {
            V2.data(V2.CHANNEL_PROTOBUF, V2.PLAIN, command)
        } else {
            V2.data(V2.CHANNEL_PROTOBUF, V2.ENCRYPTED, WatchCrypto.ctr(k.encrypt, command))
        }
        var place = 0L
        writeInOrder { window.send(payload).also { place = window.queued } }
        armResend(restart = false)
        return place
    }

    /**
     * Whether the watch acknowledged the frame [send] gave [place] for. A frame unacknowledged when
     * the link closed may never have reached the watch: a dead link takes frames for about 30 s of
     * resends before it's given up on.
     */
    fun delivered(place: Long): Boolean = synchronized(lock) { window.delivered >= place }

    /** A part of an upload (an icon), on the data channel, in the clear as the watch takes it. */
    fun sendData(part: ByteArray) {
        writeInOrder { window.send(V2.data(V2.CHANNEL_DATA, V2.PLAIN, part)) }
        armResend(restart = false)
    }

    /**
     * A part of a face's upload, sent only once nothing else is in flight, and returning only once
     * the watch has acked it. The watch writes each part to its storage before acking, about a
     * second a part; with several in flight it closes the link and keeps half a face, which
     * restarts it when picked (Gadgetbridge PR 7456), so a face goes one part at a time. A link that
     * closes ends it at once: what was in flight then is never acked.
     */
    suspend fun sendDataPaced(part: ByteArray, timeoutMs: Long = PART_MS) {
        suspend fun settled() = withTimeoutOrNull(timeoutMs) {
            while (synchronized(lock) { window.hasInFlight } && !closed.isCompleted) delay(PACE_POLL_MS)
        } != null
        if (!settled()) throw LinkClosed("the watch is still busy")
        if (closed.isCompleted) throw LinkClosed("closed during the upload")
        sendData(part)
        if (!settled()) throw LinkClosed("no ack for a face part")
        if (closed.isCompleted) throw LinkClosed("closed during the upload")
    }

    fun close(reason: Throwable = LinkClosed("closed")) {
        if (!closed.complete(reason)) return
        // Closing is all that's left to do with them; a stream that fails to close is gone already.
        runCatching { input.close() }.onFailure { log("closing the input: ${it.javaClass.simpleName}") }
        runCatching { output.close() }.onFailure { log("closing the output: ${it.javaClass.simpleName}") }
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
        if (waiter != null) {
            waiter.complete(c)
            return
        }
        // The answer to a request given up on: late, but the watch is listening.
        if (givenUp.remove(c.type shl 16 or c.subtype)) unanswered.set(0)
        _events.tryEmit(c)
    }

    private companion object {
        const val VERSION_MS = 5_000L
        const val REQUEST_MS = 10_000L

        /** Unanswered requests in a row that close the link ([request]). */
        const val UNANSWERED_IN_A_ROW = 2

        /** How long a face part may take to be acked; the watch takes about a second for one. */
        const val PART_MS = 15_000L
        const val PACE_POLL_MS = 20L
    }
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02X".format(it) }
