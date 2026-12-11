package com.xern.xrnfit

import com.xern.xrnfit.sync.Outcome
import com.xern.xrnfit.sync.UploadJob
import com.xern.xrnfit.sync.UploadJob.After
import com.xern.xrnfit.sync.Uploader
import com.xern.xrnfit.ui.signInReady
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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

    @Test fun a_device_login_that_doesnt_reach_the_hub_isnt_tried_again_and_again() {
        assertEquals(After.DONE, UploadJob.afterUpload(Outcome.Failed("This device login doesn't reach the hub", retry = false)))
        assertEquals(After.RETRY, UploadJob.afterUpload(Outcome.Failed("Can't reach the server")))
    }
}
