package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.proto.Command
import com.xern.xrnfit.watch.proto.Commands
import com.xern.xrnfit.watch.proto.Reports
import org.junit.Assert.assertEquals
import org.junit.Test

/** The Watch page's Find watch: type 2, subtype 18 and system (4) { findDevice (5) }, 0 to buzz and 1 to stop. */
class FindWatchTest {
    private val sent = mutableListOf<String>()
    private val shown = mutableListOf<Boolean>()
    private val find = FindWatch { shown += it }

    private fun send(command: ByteArray) {
        sent += command.joinToString("") { "%02X".format(it) }
    }

    private val buzz = "0802101222022800"
    private val quiet = "0802101222022801"

    @Test fun it_buzzes_until_stopped_on_the_phone() {
        find.set(true, ::send)
        find.set(true, ::send)
        find.set(false, ::send)
        find.set(false, ::send)
        assertEquals(listOf(buzz, quiet), sent)
        assertEquals(listOf(true, false), shown)
    }

    @Test fun stopped_on_the_watch_the_page_says_so_and_nothing_is_sent_back() {
        val found = Command(quiet.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        assertEquals(2 to Commands.FIND_WATCH, found.type to found.subtype)
        assertEquals(false, Reports.findDevice(found.system))
        find.set(true, ::send)
        find.found()
        assertEquals(listOf(buzz), sent)
        assertEquals(listOf(true, false), shown)
        find.set(true, ::send) // and it can buzz again
        assertEquals(listOf(buzz, buzz), sent)
    }

    @Test fun a_link_lost_while_it_buzzes_ends_it_with_the_next_one() {
        find.set(true, ::send)
        find.linkEnded()
        assertEquals(listOf(true, false), shown)
        find.linked(::send)
        find.linked(::send)
        assertEquals(listOf(buzz, quiet), sent)
    }

    @Test fun a_link_lost_otherwise_owes_nothing() {
        find.linkEnded()
        find.linked(::send)
        assertEquals(emptyList<String>(), sent)
    }
}
