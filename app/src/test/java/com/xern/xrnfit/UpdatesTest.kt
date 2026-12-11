package com.xern.xrnfit

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import com.xern.xrnfit.data.Damaged
import com.xern.xrnfit.data.DownloadBroke
import com.xern.xrnfit.data.DownloadStalled
import com.xern.xrnfit.data.Hub
import com.xern.xrnfit.data.NoSpace
import com.xern.xrnfit.data.NotReached
import com.xern.xrnfit.data.Refused
import com.xern.xrnfit.data.Release
import com.xern.xrnfit.data.SignedOut
import com.xern.xrnfit.data.TooSoon
import com.xern.xrnfit.data.Unreachable
import com.xern.xrnfit.data.UpdateState
import com.xern.xrnfit.data.due
import com.xern.xrnfit.data.failureLabel
import com.xern.xrnfit.data.fetchRelease
import com.xern.xrnfit.data.newer
import com.xern.xrnfit.data.parseRelease
import com.xern.xrnfit.data.refusal
import com.xern.xrnfit.data.updatedSince
import com.xern.xrnfit.data.wholeApk
import com.xern.xrnfit.data.worthFetching
import com.xern.xrnfit.ui.updateRow
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.Executors
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Updates without the cable: every release was a USB cable and an adb install. Now the app reads
 * the hub's api/xrnfit/update, downloads the APK it names (resuming one that broke off), checks it,
 * and Me → Update hands it to Android's installer. The download runs against a stand-in that answers
 * as the hub's send_file does (Range, If-Range, 206, 416, ETag), and can cut the connection or stall.
 * Made-up bytes only.
 */
class UpdatesTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var server: HttpServer
    private lateinit var hub: Hub
    private val apk = Random(7).nextBytes(300 * 1024)
    private var etag = "\"build-1\""
    private val asked = Collections.synchronizedList(mutableListOf<Pair<String, String?>>())
    private val logins = Collections.synchronizedList(mutableListOf<String?>())

    /** What the next answers do: cut after so many bytes, or stop for a while, once each. */
    private val cuts = Collections.synchronizedList(mutableListOf<Int>())
    private val stalls = Collections.synchronizedList(mutableListOf<Int>())
    private var refuse: Int? = null

    @Before fun start() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        server.createContext("/") { answer(it) }
        server.start()
        hub = Hub("http://127.0.0.1:${server.address.port}/xrnhub", cookie = "", token = "xrndev_0123abcd_" + "a".repeat(43))
    }

    @After fun stop() = server.stop(0)

    private fun answer(x: HttpExchange) {
        val range = x.requestHeaders.getFirst("Range")
        asked += x.requestURI.path to range
        logins += x.requestHeaders.getFirst("Authorization")
        refuse?.let {
            x.sendResponseHeaders(it, -1)
            x.close()
            return
        }
        x.responseHeaders.add("ETag", etag)
        x.responseHeaders.add("Accept-Ranges", "bytes")
        val ifRange = x.requestHeaders.getFirst("If-Range")
        var first = 0
        val ask = range?.removePrefix("bytes=")?.removeSuffix("-")?.toIntOrNull()
        if (ask != null && (ifRange == null || ifRange == etag)) {
            if (ask >= apk.size) {
                x.responseHeaders.add("Content-Range", "bytes */${apk.size}")
                x.sendResponseHeaders(416, -1)
                x.close()
                return
            }
            first = ask
            x.responseHeaders.add("Content-Range", "bytes $first-${apk.size - 1}/${apk.size}")
        }
        x.sendResponseHeaders(if (first > 0) 206 else 200, (apk.size - first).toLong())
        val out = x.responseBody
        val cut = synchronized(cuts) { cuts.removeFirstOrNull() }
        val stall = synchronized(stalls) { stalls.removeFirstOrNull() }
        try {
            if (cut != null) {
                out.write(apk, first, cut)
                out.flush()
                throw Cut() // the server drops the connection with the body unfinished
            }
            if (stall != null) {
                out.write(apk, first, stall)
                out.flush()
                Thread.sleep(1_500) // longer than the phone waits between two reads
                first += stall
            }
            out.write(apk, first, apk.size - first)
            out.close()
        } catch (e: Cut) {
            throw e
        } catch (_: Exception) {
            // The phone hung up.
        }
    }

    private class Cut : RuntimeException("cut")

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private val release get() = Release(27, "1.3.0", "xrnfit-27.apk", apk.size.toLong(), sha(apk))

    private fun fetch(dir: File = tmp.root, waits: List<Long> = listOf(0, 0, 0), room: () -> Long = { Long.MAX_VALUE }) =
        runBlocking { fetchRelease(hub, dir, release, waits, readTimeoutMs = 400, room = room) }

    private fun json(code: Long = 27, apk: String = "xrnfit-27.apk", size: Long = 1234, sha: String = "ab".repeat(32), name: String = "1.3.0") =
        """{"versionCode": $code, "versionName": "$name", "apk": "$apk", "size": $size, "sha256": "$sha", "built": "made up"}"""

    // ---- what the hub says ---------------------------------------------------------------------

    @Test fun a_release_must_name_a_plain_apk_of_a_sane_size() {
        assertEquals(Release(27, "1.3.0", "xrnfit-27.apk", 1234, "ab".repeat(32)), parseRelease(json()))
        assertNull(parseRelease(json(apk = "../xrnfit-27.apk")))
        assertNull(parseRelease(json(apk = "xrnfit-27.zip")))
        assertNull(parseRelease(json(size = 0)))
        assertNull(parseRelease(json(size = 300L * 1024 * 1024)))
        assertNull(parseRelease(json(sha = "nothex")))
        assertNull(parseRelease(json(code = 0)))
        assertNull(parseRelease(json(name = "1.3.0; rm")))
        assertNull(parseRelease("""{"versionCode": 27}"""))
        assertNull(parseRelease("not json"))
    }

    @Test fun only_a_build_newer_than_this_one_is_offered() {
        val r = parseRelease(json())
        assertEquals(r, newer(r, 26))
        assertNull(newer(r, 27))
        assertNull(newer(r, 28))
        assertNull(newer(null, 26))
    }

    @Test fun only_this_app_and_build_signed_by_the_same_key_goes_to_the_installer() {
        val r = release
        val ours = setOf("key")
        assertNull(refusal("com.xern.xrnfit", 27, ours, "com.xern.xrnfit", ours, r))
        assertEquals("Wrong signer", refusal("com.xern.xrnfit", 27, setOf("other"), "com.xern.xrnfit", ours, r))
        assertEquals("Wrong signer", refusal("com.xern.xrnfit", 27, emptySet(), "com.xern.xrnfit", ours, r))
        assertEquals("Wrong signer", refusal("com.xern.xrnfit", 27, ours + "other", "com.xern.xrnfit", ours, r))
        assertEquals("Wrong build", refusal("com.xern.xrnfit", 26, ours, "com.xern.xrnfit", ours, r))
        assertEquals("Another app", refusal("com.xern.xrnkey", 27, ours, "com.xern.xrnfit", ours, r))
        assertEquals("Not an app", refusal(null, null, emptySet(), "com.xern.xrnfit", ours, r))
    }

    @Test fun what_went_wrong_reads_as_a_short_label() {
        assertEquals("Sign in again", failureLabel(SignedOut()))
        assertEquals("No access", failureLabel(NotReached()))
        assertEquals("Too many tries", failureLabel(TooSoon()))
        assertEquals("No space", failureLabel(NoSpace()))
        assertEquals("Download failed", failureLabel(DownloadStalled()))
        assertEquals("Download failed", failureLabel(DownloadBroke()))
        assertEquals("No answer", failureLabel(Unreachable()))
        assertEquals("Server 502", failureLabel(Refused(502)))
        assertEquals("Damaged", failureLabel(Damaged()))
        assertEquals("Failed", failureLabel(IOException("anything else")))
    }

    @Test fun the_row_says_what_a_tap_does_in_a_word_or_two() {
        assertEquals("Install 1.3.0" to false, updateRow(UpdateState.Ready("1.3.0")))
        assertEquals("Check" to false, updateRow(UpdateState.Unknown))
        assertEquals("Up to date" to true, updateRow(UpdateState.UpToDate))
        assertEquals("42%" to true, updateRow(UpdateState.Downloading(42)))
        assertEquals("Wrong signer" to false, updateRow(UpdateState.Failed("Wrong signer")))
        assertEquals("Installing" to true, updateRow(UpdateState.Installing))
    }

    @Test fun the_first_opening_after_an_update_is_told_apart_and_never_the_very_first() {
        assertTrue(updatedSince(lastOpened = 26, installed = 27))
        assertFalse(updatedSince(lastOpened = 27, installed = 27))
        assertFalse(updatedSince(lastOpened = 0, installed = 27)) // first opening with this code
        assertFalse(updatedSince(lastOpened = 28, installed = 27)) // put back by hand: not this
    }

    @Test fun automatic_looks_keep_their_distance_and_skip_a_refused_build() {
        val now = 1_800_000_000_000L
        assertTrue(due(0, now))
        assertFalse(due(now - 60_000, now))
        assertTrue(due(now - 10 * 60_000, now))
        assertTrue(due(now + 3_600_000, now)) // the clock went back
        assertFalse(worthFetching(release, refusedCode = 27, manual = false))
        assertTrue(worthFetching(release, refusedCode = 27, manual = true))
        assertTrue(worthFetching(release, refusedCode = 26, manual = false))
    }

    // ---- the download --------------------------------------------------------------------------

    @Test fun a_whole_download_comes_from_xrnfits_route_with_the_device_login_and_is_kept() {
        val file = fetch()
        assertArrayEquals(apk, file.readBytes())
        assertEquals(listOf("/xrnhub/api/xrnfit/update/xrnfit-27.apk" to null), asked.toList())
        assertEquals("Bearer xrndev_0123abcd_" + "a".repeat(43), logins.single())
        assertTrue(wholeApk(file, release))
        assertEquals(file, fetch()) // already here: nothing asked
        assertEquals(1, asked.size)
    }

    @Test fun a_cut_download_resumes_where_it_stopped_instead_of_from_zero() {
        cuts += 100 * 1024
        val file = fetch()
        assertArrayEquals(apk, file.readBytes())
        assertEquals("bytes=${100 * 1024}-", asked[1].second)
    }

    @Test fun a_stall_longer_than_the_phone_waits_is_resumed_too() {
        stalls += 50 * 1024
        val file = fetch()
        assertArrayEquals(apk, file.readBytes())
        assertTrue(asked[1].second!!.startsWith("bytes="))
        assertFalse(asked[1].second == "bytes=0-")
    }

    @Test fun out_of_tries_it_says_so_and_keeps_the_part_for_the_next_look() {
        repeat(3) { stalls += 10 * 1024 }
        assertEquals("Download failed", failureLabel(assertThrows(DownloadStalled::class.java) { fetch(waits = listOf(0, 0)) }))
        assertTrue(File(tmp.root, "xrnfit-27.apk.part").length() >= 10 * 1024)
        val file = fetch()
        assertArrayEquals(apk, file.readBytes())
    }

    @Test fun a_part_of_another_build_under_the_same_name_starts_again() {
        cuts += 100 * 1024
        assertThrows(DownloadBroke::class.java) { fetch(waits = emptyList()) }
        etag = "\"build-2\"" // the release script swapped the file in meanwhile; If-Range no longer matches
        val file = fetch()
        assertArrayEquals(apk, file.readBytes())
        assertEquals("bytes=${100 * 1024}-", asked.last().second) // asked to resume, given it whole (200)
    }

    @Test fun a_damaged_part_is_fetched_once_more_from_the_start_and_then_given_up() {
        File(tmp.root, "xrnfit-27.apk.part").writeBytes(ByteArray(apk.size)) // whole length, wrong bytes
        File(tmp.root, "xrnfit-27.apk.etag").writeText(etag)
        assertArrayEquals(apk, fetch().readBytes())
        assertEquals(listOf("bytes=${apk.size}-", null), asked.map { it.second })
        // A server whose bytes never match app.json: twice, then "Damaged", and nothing kept.
        val wrong = Release(28, "1.3.1", "xrnfit-28.apk", apk.size.toLong(), "0".repeat(64))
        val e = assertThrows(Damaged::class.java) { runBlocking { fetchRelease(hub, tmp.root, wrong, listOf(0), 400) } }
        assertEquals("Damaged", failureLabel(e))
        assertFalse(File(tmp.root, "xrnfit-28.apk").exists())
    }

    @Test fun refusals_and_a_full_disk_say_so_without_trying_again() {
        refuse = 401
        assertEquals("Sign in again", failureLabel(assertThrows(SignedOut::class.java) { fetch() }))
        refuse = 403
        assertEquals("No access", failureLabel(assertThrows(NotReached::class.java) { fetch() }))
        refuse = 404
        assertEquals("Server 404", failureLabel(assertThrows(Refused::class.java) { fetch() }))
        assertEquals(3, asked.size) // one ask each
        refuse = null
        assertEquals("No space", failureLabel(assertThrows(NoSpace::class.java) { fetch(room = { 1024 }) }))
        assertEquals(3, asked.size)
    }

    @Test fun a_server_that_is_off_is_no_answer_not_a_broken_download() {
        val port = ServerSocket(0).use { it.localPort }
        val off = Hub("http://127.0.0.1:$port/xrnhub", "cookie")
        val e = assertThrows(Unreachable::class.java) { runBlocking { fetchRelease(off, tmp.root, release, waits = emptyList()) } }
        assertEquals("No answer", failureLabel(e))
    }
}
