package com.xern.xrnfit

import com.xern.xrnfit.sync.Outcome
import com.xern.xrnfit.sync.Sent
import com.xern.xrnfit.sync.Uploader
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Devices tab shows an upload's note only when something went wrong. */
class UploadNoteTest {
    @Test fun a_good_upload_is_fine_and_not_shown() {
        assertTrue(Uploader.fine(Uploader.describe(Outcome.Done(Sent()))))
        assertTrue(Uploader.fine(Uploader.describe(Outcome.Done(Sent(upserted = 12, deleted = 1)))))
        assertTrue(Uploader.fine(Uploader.describe(Outcome.Done(Sent(upserted = 3, skipped = 1)))))
    }

    @Test fun every_kind_of_trouble_is_shown() {
        listOf(Outcome.NotSignedIn, Outcome.LoginRefused, Outcome.NoHealthConnect, Outcome.NoPermission, Outcome.NeedsOpening, Outcome.Failed("Can't reach the hub"))
            .forEach { assertFalse(it.toString(), Uploader.fine(Uploader.describe(it))) }
    }
}
