package com.xern.xrnfit

import com.xern.xrnfit.data.DaysDoc
import com.xern.xrnfit.data.HubDocs
import com.xern.xrnfit.data.PageCache
import com.xern.xrnfit.data.Session
import com.xern.xrnfit.data.otherAccount
import com.xern.xrnfit.sync.Outcome
import com.xern.xrnfit.sync.UploadJob
import com.xern.xrnfit.sync.UploadJob.After
import com.xern.xrnfit.sync.Uploader
import com.xern.xrnfit.ui.signInReady
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking

/** Signing in with a password or a device login, and what an upload does once the hub stops taking it. */
class SignInTest {
    @Test fun a_device_login_signs_in_without_a_name_or_password() {
        assertTrue(signInReady("home.example", "", "", "xrndev_1a2b3c4d_secret"))
        assertTrue(signInReady("home.example", "alex", "open sesame", ""))
        assertFalse(signInReady("home.example", "", "open sesame", ""))
        assertFalse(signInReady("", "alex", "open sesame", "xrndev_1a2b3c4d_secret"))
    }

    // Signed out, every watch round asked for an upload, and each one posted "Sign in again" anew, with sound.
    @Test fun only_the_upload_the_hub_refused_tells_and_later_ones_only_stop() {
        assertEquals(After.STOP_AND_TELL, UploadJob.afterUpload(Outcome.LoginRefused))
        assertEquals(After.STOP, UploadJob.afterUpload(Outcome.NotSignedIn))
        assertEquals("Sign in again", Uploader.describe(Outcome.LoginRefused))
    }

    // A login refused in the background forgot the cookie but kept the documents, past years and
    // all: signing in to another hub or as someone else showed the last account's figures from disk,
    // and the stress already sent to the last hub never went to the new one.
    @Test fun signing_in_to_another_hub_or_as_someone_else_is_another_account() {
        val hub = "https://home.example/xrnhub"
        assertFalse(otherAccount(hub, "alex", hub, "alex"))
        assertTrue(otherAccount(hub, "alex", "https://other.example/xrnhub", "alex"))
        assertTrue(otherAccount(hub, "alex", hub, "sam"))
        assertTrue(otherAccount(null, null, hub, "alex"))
    }

    @Test fun signing_in_as_another_account_drops_what_was_kept_of_the_last() = runBlocking {
        val dir = Files.createTempDirectory("xrnfit-account").toFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val path = "api/v1/health/days?from=2024-01-01&to=2024-12-31"
            val docs = HubDocs({ """{"from":"2024-01-01","to":"2024-12-31","days":[{"date":"2024-06-01","steps":8100}]}""" }, PageCache(File(dir, "pages")), scope)
            docs.get(path, DaysDoc.serializer())
            var forgot = 0
            val hub = "https://home.example/xrnhub"
            leaveLastAccount(hub, "alex", Session(hub, "alex", "c", 0L), docs) { forgot++ }
            assertTrue(docs.isFresh(path))
            assertEquals(0, forgot)
            leaveLastAccount(hub, "alex", Session("https://other.example/xrnhub", "alex", "c", 0L), docs) { forgot++ }
            assertNull(docs.kept(path, DaysDoc.serializer()))
            assertNull(PageCache(File(dir, "pages")).read(path))
            assertEquals(1, forgot)
        } finally {
            scope.cancel()
            dir.deleteRecursively()
        }
    }

    @Test fun a_device_login_that_doesnt_reach_the_hub_isnt_tried_again_and_again() {
        assertEquals(After.DONE, UploadJob.afterUpload(Outcome.Failed("This device login doesn't reach the hub", retry = false)))
        assertEquals(After.RETRY, UploadJob.afterUpload(Outcome.Failed("Can't reach the server")))
    }
}
