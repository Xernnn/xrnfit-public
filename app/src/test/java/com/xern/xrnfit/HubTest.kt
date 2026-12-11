package com.xern.xrnfit

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.xern.xrnfit.data.Hub
import com.xern.xrnfit.data.NotOwner
import com.xern.xrnfit.data.NotReached
import com.xern.xrnfit.data.checkDeviceLogin
import com.xern.xrnfit.data.deviceLoginOf
import com.xern.xrnfit.data.Refused
import com.xern.xrnfit.data.SignedOut
import com.xern.xrnfit.data.TooSoon
import com.xern.xrnfit.data.Unreachable
import com.xern.xrnfit.data.WrongLogin
import com.xern.xrnfit.data.askForSession
import com.xern.xrnfit.data.normalAddress
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HubTest {
    private lateinit var server: HttpServer
    private lateinit var address: String
    private val seen = AtomicReference<HttpExchange?>()
    private val bodies = AtomicReference("")
    private var reply: (HttpExchange) -> Unit = { it.answer(200, "{}") }

    private fun HttpExchange.answer(code: Int, body: String, vararg headers: Pair<String, String>) {
        headers.forEach { (k, v) -> responseHeaders.add(k, v) }
        val bytes = body.toByteArray()
        sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) responseBody.use { it.write(bytes) } else close()
    }

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") {
            seen.set(it)
            bodies.set(it.requestBody.readBytes().decodeToString())
            reply(it)
        }
        server.start()
        address = "http://127.0.0.1:${server.address.port}/xrnhub"
    }

    @After fun stop() = server.stop(0)

    private fun header(name: String): String? = seen.get()?.requestHeaders?.getFirst(name)

    @Test fun signing_in_sends_the_password_once_and_keeps_only_the_session() {
        reply = { it.answer(200, """{"ok":true}""", "Set-Cookie" to "xrn_session=abc.def; Path=/; Max-Age=2592000; HttpOnly; Secure") }
        assertEquals("abc.def", askForSession(address, "alex", "open sesame"))
        assertEquals("POST", seen.get()?.requestMethod)
        assertEquals("/xrnhub/api/session", seen.get()?.requestURI?.path)
        val pair = String(Base64.getDecoder().decode(header("Authorization")!!.removePrefix("Basic ")))
        assertEquals("alex:open sesame", pair)
        assertTrue(header("X-Xrn-Client")!!.isNotEmpty())
    }

    @Test fun a_wrong_password_says_so() {
        reply = { it.answer(401, "login required") }
        assertThrows(WrongLogin::class.java) { askForSession(address, "alex", "nope") }
    }

    @Test fun a_lockout_says_so() {
        reply = { it.answer(429, "too many") }
        assertThrows(TooSoon::class.java) { askForSession(address, "alex", "nope") }
    }

    @Test fun an_answer_with_no_session_is_not_a_sign_in() {
        reply = { it.answer(200, """{"ok":true}""") }
        assertThrows(Refused::class.java) { askForSession(address, "alex", "x") }
    }

    @Test fun a_session_goes_with_the_header_the_hub_wants() {
        reply = { it.answer(200, "hello") }
        assertEquals("hello", Hub(address, "tok").get("api/v1/health/days?from=2026-11-01"))
        assertEquals("xrn_session=tok", header("Cookie"))
        assertTrue(header("X-Xrn-Client")!!.isNotEmpty())
        assertNull(header("Authorization"))
        assertEquals("/xrnhub/api/v1/health/days", seen.get()?.requestURI?.path)
        assertEquals("from=2026-11-01", seen.get()?.requestURI?.query)
    }

    @Test fun an_upload_posts_its_json() {
        reply = { it.answer(200, """{"upserted":1,"deleted":0}""") }
        Hub(address, "tok").post("api/health", """{"source":"gadgetbridge"}""")
        assertEquals("POST", seen.get()?.requestMethod)
        assertEquals("""{"source":"gadgetbridge"}""", bodies.get())
        assertEquals("/xrnhub/api/health", seen.get()?.requestURI?.path)
        assertEquals("application/json", header("Content-Type"))
    }

    @Test fun refusals_become_what_the_page_needs_to_know() {
        reply = { it.answer(401, "") }
        assertThrows(SignedOut::class.java) { Hub(address, "tok").get("api/v1/health") }
        reply = { it.answer(403, "owner only") }
        assertThrows(NotOwner::class.java) { Hub(address, "tok").get("api/v1/health") }
        reply = { it.answer(429, "") }
        assertThrows(TooSoon::class.java) { Hub(address, "tok").post("api/health", "{}") }
        reply = { it.answer(500, "oops") }
        assertThrows(Refused::class.java) { Hub(address, "tok").get("api/v1/health") }
    }

    private val token = "xrndev_1a2b3c4d_" + "A".repeat(43)

    @Test fun a_device_login_goes_as_a_bearer_token_instead_of_the_cookie() {
        reply = { it.answer(200, "{}") }
        Hub(address, cookie = "", token = token).post("api/health", "{}")
        assertEquals("Bearer $token", header("Authorization"))
        assertNull(header("Cookie"))
        assertTrue(header("X-Xrn-Client")!!.isNotEmpty())
    }

    // A 403 to a device login means it was made for other services: not a wrong login, and not "owner only".
    @Test fun a_device_login_that_doesnt_reach_the_hub_says_so() {
        reply = { it.answer(403, "this device's login doesn't reach xrnhub") }
        assertThrows(NotReached::class.java) { Hub(address, cookie = "", token = token).get("api/v1/health") }
        assertThrows(NotReached::class.java) { checkDeviceLogin(address, token) }
        reply = { it.answer(401, "") }
        assertThrows(SignedOut::class.java) { Hub(address, cookie = "", token = token).post("api/health", "{}") }
    }

    @Test fun signing_in_with_a_device_login_asks_the_hub_with_it_and_makes_no_session() {
        reply = { it.answer(200, "{}") }
        checkDeviceLogin(address, token)
        assertEquals("GET", seen.get()?.requestMethod)
        assertEquals("/xrnhub/api/v1/health", seen.get()?.requestURI?.path)
        assertEquals("Bearer $token", header("Authorization"))
        reply = { it.answer(401, "") }
        val wrong = assertThrows(WrongLogin::class.java) { checkDeviceLogin(address, token) }
        assertEquals("Wrong device login", wrong.message)
    }

    @Test fun a_device_login_is_taken_only_in_its_own_shape() {
        assertEquals(token, deviceLoginOf("  $token\n"))
        assertNull(deviceLoginOf("open sesame"))
        assertNull(deviceLoginOf("xrnhub_1a2b3c4d_" + "A".repeat(43))) // the hub's read-only API token
        assertNull(deviceLoginOf("xrndev_1a2b3c4d_short"))
        assertNull(deviceLoginOf(""))
    }

    @Test fun a_redirect_is_not_followed_with_the_session() {
        var hits = 0
        reply = {
            hits += 1
            it.answer(302, "", "Location" to "$address/elsewhere")
        }
        assertThrows(Refused::class.java) { Hub(address, "tok").get("api/v1/health") }
        assertEquals(1, hits)
    }

    @Test fun renewing_trades_the_session_for_a_new_one() {
        reply = { it.answer(200, "{}", "Set-Cookie" to "xrn_session=newer; Path=/") }
        assertEquals("newer", Hub(address, "old").renew())
        assertEquals("xrn_session=old", header("Cookie"))
        assertNull(header("Authorization"))
    }

    @Test fun a_server_that_is_off_is_unreachable() {
        val port = server.address.port
        server.stop(0)
        assertThrows(Unreachable::class.java) { Hub("http://127.0.0.1:$port/xrnhub", "tok").get("api/v1/health") }
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    }

    @Test fun an_address_can_be_pasted_in_any_shape() {
        assertEquals("https://home.example/xrnhub", normalAddress("home.example"))
        assertEquals("https://home.example/xrnhub", normalAddress(" https://home.example/ "))
        assertEquals("https://home.example/xrnhub", normalAddress("https://home.example/xrnhub/"))
        assertEquals("https://home.example/xrnhub", normalAddress("https://home.example/xrnhub/#today"))
        assertEquals("https://home.example/xrnhub", normalAddress("https://home.example/xrnhub?a=1"))
        assertEquals("https://home.example:8443/hub", normalAddress("https://home.example:8443/hub"))
    }

    @Test fun a_password_is_never_sent_in_the_clear() {
        assertNull(normalAddress("http://home.example/xrnhub"))
        assertNull(normalAddress("http://home.example/xrnhub", allowLoopback = true))
        assertNull(normalAddress("http://127.0.0.1:15238/xrnhub"))
        assertNull(normalAddress("ftp://home.example"))
        assertNull(normalAddress(""))
        assertNull(normalAddress("   "))
    }

    @Test fun only_a_debug_build_may_use_its_own_loopback() {
        assertEquals("http://127.0.0.1:15238/xrnhub", normalAddress("http://127.0.0.1:15238/xrnhub", allowLoopback = true))
        assertFalse(normalAddress("https://127.0.0.1/xrnhub").isNullOrEmpty())
    }
}
