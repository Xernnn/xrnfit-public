package com.xern.xrnfit.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URL
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async

/** What can go wrong asking the hub, each with what the page does about it. */
sealed class HubProblem(message: String) : IOException(message)
class SignedOut : HubProblem("Signed out")
class NotOwner : HubProblem("Only the server's owner can see this")
/** A 403 to a device login: it's a right login, made for other services. */
class NotReached : HubProblem("This device login doesn't reach the hub")
class TooSoon : HubProblem("Too many tries")
class WrongLogin(message: String = "Wrong username or password") : HubProblem(message)
class Unreachable(cause: IOException? = null) : HubProblem("Can't reach the server") {
    init {
        if (cause != null) initCause(cause)
    }
}
class Refused(val code: Int) : HubProblem("The server said $code")
class DownloadStalled : HubProblem("Download stalled")
class DownloadBroke : HubProblem("Download broke off")
class NoSpace : HubProblem("No space")

private const val SESSION_COOKIE = "xrn_session"
private const val CLIENT_HEADER = "X-Xrn-Client"
private const val CLIENT = "xrnfit-android"
private const val CONNECT_TIMEOUT = 10_000
private const val READ_TIMEOUT = 20_000

/**
 * How long a batch of records may take to be answered. A full batch (500 records, up to 200 KB) once
 * took a minute through Funnel and the phone's VPN, while the hub itself answered in milliseconds.
 * With 20 s the phone gave up, and the hub's answer had nowhere to go.
 */
private const val POST_READ_TIMEOUT = 90_000

/** Between two reads of a download, not for the whole of it: on mobile data a read stalls for a while. */
const val DOWNLOAD_READ_TIMEOUT = 60_000
private const val DEFAULT_PATH = "/xrnhub"
private val LOOPBACK = setOf("127.0.0.1", "localhost")

/**
 * The hub's address from whatever was pasted: a bare host, a page's URL with a #fragment, or the
 * full thing. Anything that isn't https is refused, since a password and a session go over it. A
 * debug build may also use this device's own loopback, for a test server over adb reverse.
 */
fun normalAddress(text: String, allowLoopback: Boolean = false): String? {
    val raw = text.trim().trimEnd('/')
    if (raw.isEmpty()) return null
    val uri = runCatching { URI(if ("://" in raw) raw else "https://$raw") }.getOrNull() ?: return null
    val host = uri.host ?: return null
    val secure = uri.scheme == "https" || (uri.scheme == "http" && allowLoopback && host in LOOPBACK)
    if (!secure) return null
    val port = if (uri.port > 0) ":${uri.port}" else ""
    val path = uri.path.orEmpty().trimEnd('/').ifEmpty { DEFAULT_PATH }
    return "${uri.scheme}://$host$port$path"
}

private fun open(url: String, method: String): HttpURLConnection {
    val connection = URL(url).openConnection() as HttpURLConnection
    connection.requestMethod = method
    connection.instanceFollowRedirects = false // a session isn't for wherever a redirect points
    connection.useCaches = false
    connection.connectTimeout = CONNECT_TIMEOUT
    connection.readTimeout = READ_TIMEOUT
    connection.setRequestProperty(CLIENT_HEADER, CLIENT)
    return connection
}

private fun HttpURLConnection.send(body: ByteArray) {
    doOutput = true
    setFixedLengthStreamingMode(body.size)
    outputStream.use { it.write(body) }
}

/** Every call waits on the network, so run them off the main thread. */
private fun <T> reaching(call: () -> T): T = try {
    call()
} catch (e: HubProblem) {
    throw e
} catch (e: IOException) {
    throw Unreachable(e)
}

private fun HttpURLConnection.refuseUnlessOk(device: Boolean = false) {
    val code = responseCode
    if (code in 200..299) return
    errorStream?.use { it.readBytes() }
    throw when (code) {
        401 -> SignedOut()
        403 -> if (device) NotReached() else NotOwner()
        429 -> TooSoon()
        else -> Refused(code)
    }
}

private fun HttpURLConnection.answer(device: Boolean = false): String {
    // Reading to the end, and never disconnecting, leaves the connection open for the next poll,
    // which saves a TLS handshake.
    refuseUnlessOk(device)
    return inputStream.bufferedReader().use { it.readText() }
}

private val CONTENT_RANGE = Regex("bytes (\\d+)-\\d+/\\d+")

/** Where a 206's part starts, from "bytes 100-199/200"; -1 when it doesn't say. */
private fun startOf(range: String?): Long = range?.let { CONTENT_RANGE.matchEntire(it.trim()) }?.groupValues?.get(1)?.toLongOrNull() ?: -1L

private val COOKIE_VALUE = Regex("(?:^|[;,\\s])$SESSION_COOKIE=([^;\\s]+)")

private fun HttpURLConnection.sessionCookie(): String =
    headerFields.filterKeys { it.equals("Set-Cookie", ignoreCase = true) }.values.flatten()
        .firstNotNullOfOrNull { COOKIE_VALUE.find(it)?.groupValues?.get(1) }
        ?.takeIf { it.isNotEmpty() } ?: throw Refused(responseCode)

/** Trades a password for a session; only the session is kept. */
fun askForSession(address: String, user: String, password: String): String = reaching {
    val connection = open("$address/api/session", "POST")
    val pair = Base64.getEncoder().encodeToString("$user:$password".toByteArray())
    connection.setRequestProperty("Authorization", "Basic $pair")
    connection.send(ByteArray(0))
    try {
        connection.answer()
    } catch (_: SignedOut) {
        throw WrongLogin()
    }
    connection.sessionCookie()
}

private val DEVICE_LOGIN = Regex("xrndev_[0-9a-f]{8}_[A-Za-z0-9_-]{43}")

/** A device login as the server's `xrn-device add` prints it (home-server docs/device-tokens.md), or null. */
fun deviceLoginOf(text: String): String? = text.trim().takeIf { DEVICE_LOGIN.matches(it) }

/** Asks the hub whether [token] signs in here; a device login can't make a session, so it's kept as it is. */
fun checkDeviceLogin(address: String, token: String) {
    try {
        Hub(address, cookie = "", token = token).get("api/v1/health")
    } catch (_: SignedOut) {
        throw WrongLogin("Wrong device login")
    }
}

/** Lets another thread end a request: its connection is cut, so a read blocked on it fails at once. */
class Cut {
    private var connection: HttpURLConnection? = null
    private var cut = false

    /** Before it connects: a request already cut never goes. */
    @Synchronized
    internal fun hold(c: HttpURLConnection) {
        if (cut) throw Unreachable()
        connection = c
    }

    @Synchronized
    fun now() {
        cut = true
        connection?.disconnect()
    }
}

/**
 * The hub, signed in with the session cookie a password was traded for, or with a device login
 * ([token]), which goes as `Authorization: Bearer` on every request instead.
 */
class Hub(private val address: String, private val cookie: String, private val token: String? = null) {
    private fun request(path: String, method: String): HttpURLConnection =
        open("$address/$path", method).apply {
            if (token != null) setRequestProperty("Authorization", "Bearer $token") else setRequestProperty("Cookie", "$SESSION_COOKIE=$cookie")
        }

    fun get(path: String, cut: Cut? = null): String = reaching {
        val connection = request(path, "GET")
        cut?.hold(connection)
        connection.answer(device = token != null)
    }

    /**
     * [get] for a coroutine: cancelling the caller cuts the connection, so a request nobody waits
     * for ends at once instead of holding a thread for its 20 s.
     */
    suspend fun fetch(path: String): String {
        val cut = Cut()
        // Not the caller's child: cut off, the read fails, and the caller is to see only its cancellation.
        val call = CoroutineScope(Dispatchers.IO).async { get(path, cut) }
        try {
            return call.await()
        } catch (e: CancellationException) {
            cut.now()
            throw e
        }
    }

    fun post(path: String, body: String): String = reaching {
        val connection = request(path, "POST")
        connection.readTimeout = POST_READ_TIMEOUT
        connection.setRequestProperty("Content-Type", "application/json")
        connection.send(body.toByteArray())
        connection.answer(device = token != null)
    }

    /**
     * [path] into [to], the rest of it when [to] already holds a part and [tag] is the ETag that
     * part came with (Range and If-Range, as the hub's send_file answers them); the whole file again
     * when the server has another one under the name. [onStart] gets the answer's ETag before the
     * body, so a download that breaks off can resume. More than [maxBytes] in all stops it. A failure
     * before the server answers is [Unreachable]; once the body has started, a stall is
     * [DownloadStalled], a cut connection [DownloadBroke], a full disk [NoSpace], and what came stays
     * in [to].
     */
    fun download(
        path: String, to: File, maxBytes: Long, tag: String? = null, readTimeoutMs: Int = DOWNLOAD_READ_TIMEOUT,
        onStart: (String?) -> Unit = {}, onBytes: (Long) -> Unit = {},
    ) {
        val device = token != null
        val have = if (to.isFile) to.length() else 0L
        val connection = request(path, "GET").apply {
            readTimeout = readTimeoutMs
            if (have > 0 && tag != null) {
                setRequestProperty("Range", "bytes=$have-")
                setRequestProperty("If-Range", tag)
            }
        }
        val code = reaching { connection.responseCode }
        val etag = connection.getHeaderField("ETag")
        if (code == 416) { // what's here is already all of it, or of another file: the caller checks
            runCatching { connection.errorStream?.use { it.readBytes() } }
            onStart(etag)
            return
        }
        if (code != 206) reaching { connection.refuseUnlessOk(device) }
        val from = if (code == 206) startOf(connection.getHeaderField("Content-Range")) else 0L
        if (code == 206 && from != have) { // not where this part stops: start again
            connection.disconnect()
            to.delete()
            return download(path, to, maxBytes, null, readTimeoutMs, onStart, onBytes)
        }
        onStart(etag)
        val expected = connection.getHeaderFieldLong("Content-Length", -1L).takeIf { it >= 0 }?.let { from + it }
        var total = from
        try {
            connection.inputStream.use { input ->
                FileOutputStream(to, code == 206).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = try {
                            input.read(buffer)
                        } catch (_: SocketTimeoutException) {
                            throw DownloadStalled()
                        } catch (e: IOException) {
                            throw DownloadBroke().apply { initCause(e) }
                        }
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) throw IOException("bigger than the server said")
                        try {
                            output.write(buffer, 0, n)
                        } catch (e: IOException) {
                            throw if ("ENOSPC" in e.message.orEmpty() || "No space" in e.message.orEmpty()) NoSpace() else e
                        }
                        onBytes(total)
                    }
                }
            }
        } catch (e: IOException) {
            connection.disconnect() // a connection cut mid-body isn't one to ask on again
            throw e
        }
        if (expected != null && total < expected) {
            connection.disconnect()
            throw DownloadBroke()
        }
    }

    /** A new session for a live one, so an app in regular use is never signed out. */
    fun renew(): String = reaching {
        val connection = request("api/session", "POST")
        connection.send(ByteArray(0))
        connection.answer()
        connection.sessionCookie()
    }
}
