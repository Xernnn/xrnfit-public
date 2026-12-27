package com.xern.xrnfit

import com.xern.xrnfit.data.Hub
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Stepping through days on the Health tab left each day's requests running: a blocking read inside
 * withContext(IO) can't be cancelled, so a page that had moved on still held a connection, and a
 * place in the hub's queue, for up to its 20 s read timeout.
 */
class HubCutTest {
    private lateinit var server: ServerSocket
    private lateinit var address: String
    private val asked = CountDownLatch(1)
    private val hungUp = CountDownLatch(1)

    @Before fun start() {
        server = ServerSocket(0, 5, InetAddress.getLoopbackAddress())
        address = "http://127.0.0.1:${server.localPort}/xrnhub"
        thread(isDaemon = true) {
            runCatching {
                server.accept().use { socket -> answer(socket) }
            }
        }
    }

    /** A slow hub: answers "{}" at once, except to a request with "slow", which it never answers. */
    private fun answer(socket: Socket) {
        val input = socket.getInputStream().bufferedReader()
        val first = input.readLine().orEmpty()
        while (input.readLine().orEmpty().isNotEmpty()) Unit
        if ("slow" in first) {
            asked.countDown()
            // -1 (or an error) once the phone hangs up.
            runCatching { socket.getInputStream().read() }
            hungUp.countDown()
            return
        }
        socket.getOutputStream().write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\n{}".toByteArray())
        socket.getOutputStream().flush()
    }

    @After fun stop() = server.close()

    @Test fun a_cancelled_fetch_hangs_up_at_once() = runBlocking {
        val call = launch(Dispatchers.Default) { Hub(address, "c").fetch("api/v1/health/heart-rate?slow=1") }
        assertTrue(asked.await(5, TimeUnit.SECONDS))
        delay(50)
        call.cancelAndJoin()
        // Without the cut, the phone would hold on until its 20 s read timeout.
        assertTrue(hungUp.await(3, TimeUnit.SECONDS))
    }

    @Test fun a_fetch_nobody_cancels_gives_the_answer() = runBlocking {
        assertEquals("{}", Hub(address, "c").fetch("api/v1/health"))
    }
}

/** Each day stepped through asked the hub for its five documents at once, though the page had moved on. */
class SettleTest {
    @Test fun a_question_that_moved_on_waits_and_the_first_doesnt() {
        val day = "api/v1/health/heart-rate?from=2026-12-15&to=2026-12-15"
        assertEquals(0L, com.xern.xrnfit.ui.settleMs(day, day))
        assertEquals(com.xern.xrnfit.ui.SETTLE_MS, com.xern.xrnfit.ui.settleMs(day, "api/v1/health/heart-rate?from=2026-12-14&to=2026-12-14"))
    }
}
