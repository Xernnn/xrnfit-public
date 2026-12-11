package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.activity.FileId
import com.xern.xrnfit.watch.link.AuthFailed
import com.xern.xrnfit.watch.link.LinkClosed
import com.xern.xrnfit.watch.link.Parsed
import com.xern.xrnfit.watch.link.V1
import com.xern.xrnfit.watch.link.V2
import com.xern.xrnfit.watch.link.WatchCrypto
import com.xern.xrnfit.watch.link.WatchLink
import com.xern.xrnfit.watch.link.toHex
import com.xern.xrnfit.watch.proto.Command
import com.xern.xrnfit.watch.proto.Commands
import com.xern.xrnfit.watch.proto.Pb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.HKDFParameters
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import kotlin.random.Random

/** One direction of a byte stream between two threads. */
private class Pipe {
    private val queue = LinkedBlockingQueue<ByteArray>()
    private var pending = ByteArray(0)
    private var at = 0

    @Volatile var closed = false

    val output = object : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()))
        override fun write(b: ByteArray, off: Int, len: Int) {
            if (closed) throw java.io.IOException("pipe closed")
            queue.put(b.copyOfRange(off, off + len))
        }
        override fun close() {
            closed = true
            queue.put(ByteArray(0))
        }
    }

    val input = object : InputStream() {
        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            while (at >= pending.size) {
                if (closed && queue.isEmpty()) return -1
                pending = queue.take()
                at = 0
                if (pending.isEmpty()) return -1
            }
            val n = minOf(len, pending.size - at)
            pending.copyInto(b, off, at, at + n)
            at += n
            return n
        }
        override fun close() {
            closed = true
            queue.put(ByteArray(0))
        }
    }
}

/**
 * A watch that speaks V2 the way Gadgetbridge's code says the Redmi watches do: answers the version
 * in V1 framing, the session config, the auth handshake (keys from BouncyCastle's HKDF), encrypted
 * commands, and serves activity files in chunks.
 */
private class PretendWatch(val secret: ByteArray, val files: Map<String, ByteArray> = emptyMap()) {
    val toPhone = Pipe()
    val fromPhone = Pipe()
    val received = CopyOnWriteArrayList<Command>()
    val acked = CopyOnWriteArrayList<String>()
    var dropFirstData = false
    var answerSession = true

    /** Files it lists but never sends. */
    var neverSends = emptySet<String>()

    /** The order it sends a file's chunks in, by index from 1, repeats and all; null for 1, 2, 3… */
    var chunkOrder: ((Int) -> List<Int>)? = null
    private val listed = java.util.concurrent.ConcurrentHashMap(files)
    var dataFramesSeen = 0

    /** The sequence number of every DATA frame from the phone, in the order they arrived. */
    val dataSeqs = CopyOnWriteArrayList<Int>()
    private var seq = 0
    private var keys: ByteArray? = null
    private val nonce = Random(21).nextBytes(16)
    private var phoneNonce = ByteArray(0)

    // From the watch's side: it decrypts with the phone's encryption key and encrypts with the phone's decryption key.
    private val phoneToWatch get() = keys!!.copyOfRange(16, 32)
    private val watchToPhone get() = keys!!.copyOfRange(0, 16)

    fun start() = Thread {
        var buf = ByteArray(0)
        var v2 = false
        val chunk = ByteArray(1024)
        try {
            while (true) {
                val n = fromPhone.input.read(chunk)
                if (n < 0) return@Thread
                buf += chunk.copyOf(n)
                while (buf.isNotEmpty()) {
                    val used = if (!v2) {
                        when (val p = V1.parse(buf, buf.size)) {
                            is Parsed.Ok -> {
                                send(byteArrayOf(0xBA.toByte(), 0xDC.toByte(), 0xFE.toByte(), 0x00, 0x80.toByte(), 0x04, 0x00, 0x02, 0x00, 0x00, 0x02, 0xEF.toByte()))
                                v2 = true
                                p.size
                            }
                            is Parsed.Skip -> p.n
                            else -> 0
                        }
                    } else {
                        when (val p = V2.parse(buf, buf.size)) {
                            is Parsed.Ok -> {
                                onPacket(p.value)
                                p.size
                            }
                            is Parsed.Skip -> p.n
                            is Parsed.Bad -> p.size
                            Parsed.NeedMore -> 0
                        }
                    }
                    if (used == 0) break
                    buf = buf.copyOfRange(used, buf.size)
                }
            }
        } catch (e: Exception) {
            // the phone went away
        }
    }.apply { isDaemon = true; start() }

    private fun send(bytes: ByteArray) = toPhone.output.write(bytes)

    private fun data(channel: Int, opcode: Int, body: ByteArray) = send(V2.frame(V2.DATA, seq++, V2.data(channel, opcode, body)))

    private fun reply(command: ByteArray, encrypted: Boolean = true) =
        if (encrypted) data(V2.CHANNEL_PROTOBUF, V2.ENCRYPTED, WatchCrypto.ctr(watchToPhone, command)) else data(V2.CHANNEL_PROTOBUF, V2.PLAIN, command)

    private fun onPacket(p: V2.Packet) {
        when (p.type) {
            V2.SESSION -> if (answerSession) send(V2.frame(V2.SESSION, 0, byteArrayOf(2)))
            V2.DATA -> {
                dataFramesSeen++
                dataSeqs += p.seq
                if (dropFirstData && dataFramesSeen == 1) return // lost: no ack, so the phone must resend
                send(V2.ack(p.seq))
                val body = if (p.opcode == V2.ENCRYPTED) WatchCrypto.ctr(phoneToWatch, p.body) else p.body
                onCommand(Command(body), body)
            }
        }
    }

    private fun onCommand(c: Command, raw: ByteArray) {
        received += c
        when {
            c.type == 1 && c.subtype == 26 -> {
                phoneNonce = c.auth!!.msg(30)!!.bytes(1)!!
                val gen = HKDFBytesGenerator(SHA256Digest())
                gen.init(HKDFParameters(secret, phoneNonce + nonce, "miwear-auth".toByteArray()))
                keys = ByteArray(64).also { gen.generateBytes(it, 0, 64) }
                val hmac = WatchCrypto.hmac(watchToPhone, nonce, phoneNonce)
                reply(Pb().uint(1, 1).uint(2, 26).msg(3, Pb().msg(31, Pb().bytes(1, nonce).bytes(2, hmac))).build(), encrypted = false)
            }
            c.type == 1 && c.subtype == 27 -> reply(Pb().uint(1, 1).uint(2, 27).msg(3, Pb().uint(8, 0)).build(), encrypted = false)
            c.type == 2 && c.subtype == 1 ->
                reply(Pb().uint(1, 2).uint(2, 1).msg(4, Pb().msg(2, Pb().msg(1, Pb().uint(1, 70).uint(2, 2)))).build())
            c.type == 8 && c.subtype == 2 -> reply(Pb().uint(1, 8).uint(2, 2).msg(10, Pb().bytes(2, ByteArray(0))).build())
            c.type == 8 && c.subtype == 1 -> {
                val ids = listed.keys.map { it.chunked(2).map { h -> h.toInt(16).toByte() }.toByteArray() }.fold(ByteArray(0)) { a, b -> a + b }
                reply(Pb().uint(1, 8).uint(2, 1).msg(10, Pb().bytes(2, ids)).build())
            }
            c.type == 8 && c.subtype == 3 -> {
                val id = c.health!!.bytes(2)!!.joinToString("") { "%02X".format(it) }
                if (id in neverSends) return
                val file = files.getValue(id)
                val parts = file.toList().chunked(100).map { it.toByteArray() }
                for (n in chunkOrder?.invoke(parts.size) ?: (1..parts.size).toList()) {
                    val head = byteArrayOf((parts.size and 0xFF).toByte(), (parts.size ushr 8).toByte(), (n and 0xFF).toByte(), (n ushr 8).toByte())
                    data(V2.CHANNEL_ACTIVITY, V2.ENCRYPTED, WatchCrypto.ctr(watchToPhone, head + parts[n - 1]))
                }
            }
            c.type == 8 && c.subtype == 5 -> c.health!!.bytes(3)!!.joinToString("") { "%02X".format(it) }.let {
                listed.remove(it)
                acked += it
            }
        }
        check(raw.isNotEmpty())
    }
}

/** A whole session over [WatchLink] against [PretendWatch]: no phone, no Bluetooth. */
class WatchLinkTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val secret = Random(1).nextBytes(16)

    @After fun stop() = scope.cancel()

    private fun link(watch: PretendWatch, resendMs: Long = 10_000) =
        WatchLink(watch.toPhone.input, watch.fromPhone.output, scope, resendMs = resendMs)

    @Test fun it_authenticates_then_talks_encrypted() = runBlocking {
        val watch = PretendWatch(secret).apply { start() }
        val link = link(watch)
        withTimeout(10_000) { link.open(secret, Commands.companionDevice(35, "Phone", "EN")) }
        assertEquals(2, link.protocolVersion)
        val battery = withTimeout(5_000) { link.request(Commands.battery()) }
        assertEquals(70, battery.system!!.msg(2)!!.msg(1)!!.int(1))
        // The watch read the battery request only after decrypting it: the keys agree both ways.
        assertTrue(watch.received.any { it.type == 2 && it.subtype == 1 })
        link.close()
    }

    @Test fun a_wrong_auth_key_fails_the_handshake() = runBlocking {
        val watch = PretendWatch(Random(99).nextBytes(16)).apply { start() }
        val link = link(watch)
        try {
            withTimeout(10_000) { link.open(secret, ByteArray(4)) }
            fail("the handshake must fail")
        } catch (e: AuthFailed) {
            // expected
        }
        link.close()
    }

    @Test fun a_frame_the_watch_never_got_is_sent_again() = runBlocking {
        val watch = PretendWatch(secret).apply {
            dropFirstData = true
            start()
        }
        val link = link(watch, resendMs = 200)
        withTimeout(10_000) { link.open(secret, ByteArray(4)) }
        assertTrue(watch.dataFramesSeen >= 3) // nonce twice (lost, then resent), then the confirmation
        link.close()
    }

    @Test fun activity_files_arrive_in_chunks_on_their_own_channel() = runBlocking {
        val file = Random(8).nextBytes(250)
        val watch = PretendWatch(secret, mapOf("C51B6F6A2C0300" to file)).apply { start() }
        val link = link(watch)
        withTimeout(10_000) { link.open(secret, ByteArray(4)) }
        val list = withTimeout(5_000) { link.request(Commands.filesToday()) }
        assertEquals(7, list.health!!.bytes(2)!!.size)
        link.send(Commands.fetchFile(list.health!!.bytes(2)!!))
        var got = ByteArray(0)
        withTimeout(5_000) {
            while (true) {
                val chunk = link.activity.receive()
                got += chunk.copyOfRange(4, chunk.size)
                if (chunk[0] == chunk[2]) break
            }
        }
        assertArrayEquals(file, got)
        link.close()
    }

    // A timeout must reach the service as a dropped link: a CancellationException ended its reconnect loop for good.
    @Test fun a_watch_that_never_answers_the_session_start_fails_like_a_dropped_link() = runBlocking {
        val watch = PretendWatch(secret).apply {
            answerSession = false
            start()
        }
        val link = link(watch)
        val e = runCatching { withTimeout(10_000) { link.open(secret, ByteArray(4)) } }.exceptionOrNull()
        assertTrue("$e", e is LinkClosed)
        link.close()
    }

    @Test fun a_request_the_watch_never_answers_fails_like_a_dropped_link() = runBlocking {
        val watch = PretendWatch(secret).apply { start() }
        val link = link(watch)
        withTimeout(10_000) { link.open(secret, ByteArray(4)) }
        // The pretend watch has no answer to the heart-rate settings request.
        val e = runCatching { withTimeout(5_000) { link.request(Commands.heartRateGet(), timeoutMs = 300) } }.exceptionOrNull()
        assertTrue("$e", e is LinkClosed)
        link.close()
    }

    private class MemoryStore : FileStore {
        val good = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
        val bad = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
        override fun save(id: FileId, file: ByteArray) {
            good[id.name] = file
        }
        override fun saveBad(id: FileId, raw: ByteArray) {
            bad[id.name] = raw
        }
    }

    private fun FileId.hex() = bytes().toHex()

    private fun withCrc(body: ByteArray): ByteArray {
        val crc = java.util.zip.CRC32().apply { update(body) }.value
        return body + java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(crc.toInt()).array()
    }

    private suspend fun until(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!check()) {
            if (System.currentTimeMillis() > end) fail(what)
            kotlinx.coroutines.delay(20)
        }
    }

    // One file the watch can't send whole held back every file after it, for good.
    @Test fun a_file_with_a_bad_crc_is_kept_apart_and_acked_after_three_rounds_and_the_newer_ones_come() = runBlocking {
        val old = FileId(1_794_000_000, 28, 3, 0, 0, 0)
        val newer = FileId(1_794_003_600, 28, 3, 0, 0, 0)
        val broken = Random(4).nextBytes(150).also { assertTrue(!com.xern.xrnfit.watch.activity.ActivityFile.crcOk(it)) }
        val good = withCrc(Random(3).nextBytes(150))
        val watch = PretendWatch(secret, mapOf(old.hex() to broken, newer.hex() to good)).apply { start() }
        val link = link(watch)
        withTimeout(10_000) { link.open(secret, ByteArray(4)) }
        val store = MemoryStore()
        val strikes = HashMap<String, Int>()
        repeat(Fetcher.GIVE_UP_AFTER - 1) {
            val round = withTimeout(10_000) { Fetcher(link, store, strikes, {}).fetchAll() }
            assertTrue(round.cutShort)
            assertTrue(round.files.isEmpty())
        }
        assertTrue(watch.acked.isEmpty())
        val last = withTimeout(10_000) { Fetcher(link, store, strikes, {}).fetchAll() }
        assertTrue(!last.cutShort)
        assertEquals(listOf(old), last.skipped)
        assertEquals(listOf(newer), last.files.map { it.first })
        assertArrayEquals(broken, store.bad[old.name])
        assertArrayEquals(good, store.good[newer.name])
        until("both acked") { watch.acked.toSet() == setOf(old.hex(), newer.hex()) }
        link.close()
    }

    // A chunk sent again, or late, was added where it arrived: the file failed its CRC and was dropped after three rounds.
    @Test fun a_chunk_sent_again_or_late_goes_in_its_place() = runBlocking {
        val first = FileId(1_794_000_000, 28, 3, 0, 0, 0)
        val second = FileId(1_794_003_600, 28, 3, 0, 0, 0)
        val files = mapOf(first.hex() to withCrc(Random(5).nextBytes(296)), second.hex() to withCrc(Random(6).nextBytes(396)))
        val watch = PretendWatch(secret, files).apply {
            // 3 chunks: the second twice; 4 chunks: the last before the third.
            chunkOrder = { n -> if (n == 3) listOf(1, 2, 2, 3) else listOf(1, 2, 4, 3) }
            start()
        }
        val link = link(watch)
        withTimeout(10_000) { link.open(secret, ByteArray(4)) }
        val store = MemoryStore()
        val round = withTimeout(10_000) { Fetcher(link, store, HashMap(), {}).fetchAll() }
        assertTrue(!round.cutShort)
        assertEquals(listOf(first, second), round.files.map { it.first })
        assertArrayEquals(files[first.hex()], store.good[first.name])
        assertArrayEquals(files[second.hex()], store.good[second.name])
        link.close()
    }

    @Test fun a_file_that_never_arrives_is_given_up_on_after_three_rounds() = runBlocking {
        val missing = FileId(1_794_000_000, 28, 3, 0, 0, 0)
        val watch = PretendWatch(secret, mapOf(missing.hex() to withCrc(ByteArray(40)))).apply {
            neverSends = setOf(missing.hex())
            start()
        }
        val link = link(watch)
        withTimeout(10_000) { link.open(secret, ByteArray(4)) }
        val store = MemoryStore()
        val strikes = HashMap<String, Int>()
        val rounds = (1..Fetcher.GIVE_UP_AFTER).map { withTimeout(10_000) { Fetcher(link, store, strikes, {}, fileMs = 200).fetchAll() } }
        assertEquals(listOf(true, true, false), rounds.map { it.cutShort })
        assertEquals(listOf(missing), rounds.last().skipped)
        assertArrayEquals(ByteArray(0), store.bad[missing.name])
        until("acked") { watch.acked.contains(missing.hex()) }
        link.close()
    }

    // The fetcher, the event handler, notifications and music pushes send from different threads. A frame
    // took its sequence number under the window's lock but was written after it, so two senders could
    // put 6 on the wire before 5.
    @Test fun frames_from_several_senders_leave_in_sequence_order() = runBlocking {
        val watch = PretendWatch(secret).apply { start() }
        val link = link(watch)
        withTimeout(10_000) { link.open(secret, ByteArray(4)) }
        val before = watch.dataSeqs.size
        val senders = (1..4).map { Thread { repeat(250) { i -> link.send(Commands.nothingPlaying(i % 101)) } } }
        senders.forEach(Thread::start)
        senders.forEach(Thread::join)
        until("every frame arrived") { watch.dataSeqs.size >= before + 1000 }
        val outOfOrder = watch.dataSeqs.zipWithNext().count { (a, b) -> b != (a + 1) and 0xFF }
        assertEquals(0, outOfOrder)
        link.close()
    }

    @Test fun music_pushed_during_a_fetch_leaves_the_files_alone() = runBlocking {
        val first = FileId(1_794_000_000, 28, 3, 0, 0, 0)
        val second = FileId(1_794_003_600, 28, 3, 0, 0, 0)
        val files = mapOf(first.hex() to withCrc(Random(9).nextBytes(900)), second.hex() to withCrc(Random(10).nextBytes(700)))
        val watch = PretendWatch(secret, files).apply { start() }
        val link = link(watch)
        withTimeout(10_000) { link.open(secret, ByteArray(4)) }
        val pushing = Thread {
            var volume = 0
            while (!Thread.currentThread().isInterrupted) {
                link.send(Commands.nothingPlaying(volume++ % 101))
                try { Thread.sleep(2) } catch (e: InterruptedException) { break }
            }
        }.apply { start() }
        val store = MemoryStore()
        val round = withTimeout(10_000) { Fetcher(link, store, HashMap(), {}).fetchAll() }
        pushing.interrupt()
        pushing.join()
        assertTrue(!round.cutShort)
        assertEquals(listOf(first, second), round.files.map { it.first })
        assertArrayEquals(files[first.hex()], store.good[first.name])
        until("both acked") { watch.acked.toSet() == setOf(first.hex(), second.hex()) }
        assertTrue(watch.received.count { it.type == 18 } > 0)
        link.close()
    }

    @Test fun a_link_whose_other_end_goes_away_closes() = runBlocking {
        val watch = PretendWatch(secret).apply { start() }
        val link = link(watch)
        withTimeout(10_000) { link.open(secret, ByteArray(4)) }
        watch.toPhone.output.close()
        val why = withTimeout(5_000) { link.closed.await() }
        assertTrue(why is LinkClosed)
    }
}
