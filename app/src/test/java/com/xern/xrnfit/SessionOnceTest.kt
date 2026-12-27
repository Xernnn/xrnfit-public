package com.xern.xrnfit

import com.xern.xrnfit.data.OpenedOnce
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The sign-in was decrypted in the keystore on the main thread at start, and again on every upload, Moments run and update look. */
class SessionOnceTest {
    @Test fun it_is_opened_once_and_kept() {
        var opens = 0
        val once = OpenedOnce({ true }) { opens++; "cookie" }
        assertEquals("cookie", once.get())
        assertEquals("cookie", once.get())
        assertEquals(1, opens)
    }

    @Test fun a_failed_open_is_tried_again_and_nothing_stored_is_known_at_once() {
        var opens = 0
        var works = false
        val once = OpenedOnce({ true }) { opens++; if (works) "cookie" else null }
        assertNull(once.get())
        works = true
        assertEquals("cookie", once.get())
        assertEquals(2, opens)

        var asked = 0
        val none = OpenedOnce<String>({ false }) { asked++; null }
        assertNull(none.get())
        assertNull(none.get())
        assertEquals(1, asked)
    }

    @Test fun saving_and_forgetting_need_no_open() {
        var opens = 0
        val once = OpenedOnce({ true }) { opens++; "old" }
        once.set("new")
        assertEquals("new", once.get())
        once.set(null)
        assertNull(once.get())
        assertEquals(0, opens)
    }
}
