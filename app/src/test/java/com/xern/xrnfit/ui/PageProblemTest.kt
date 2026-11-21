package com.xern.xrnfit.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A detail page whose answer never came must say so; a page still showing an earlier copy needn't. */
class PageProblemTest {
    @Test fun a_page_with_nothing_to_show_names_what_the_hub_said() {
        val fine = Doc("cached")
        val missing = Doc<String>(null).apply { failed = "Can't reach the server" }
        assertEquals("Can't reach the server", problemOf(fine, missing))
    }

    @Test fun a_page_still_showing_an_earlier_copy_or_still_waiting_says_nothing() {
        val stale = Doc("cached").apply { failed = "Can't reach the server" }
        val waiting = Doc<String>(null)
        assertNull(problemOf(stale, waiting))
    }
}
