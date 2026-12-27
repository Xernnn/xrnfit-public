package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.proto.Command
import com.xern.xrnfit.watch.proto.Commands
import com.xern.xrnfit.watch.proto.Reports
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun hex(s: String): ByteArray = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

private fun ByteArray.hex(): String = joinToString("") { "%02X".format(it) }

/**
 * "Find phone" on the watch. The byte strings are type 2, subtype 17 and system (4) { findDevice (5) },
 * the fields of Gadgetbridge's xiaomi.proto and wear_system.proto its XiaomiSystemService uses.
 */
class FindPhoneTest {
    private class Ringer : FindPhone.Ringer {
        val calls = mutableListOf<String>()
        override fun start() {
            calls += "start"
        }
        override fun stop() {
            calls += "stop"
        }
    }

    @Test fun the_watch_asks_with_0_and_stops_with_1() {
        val ask = Command(hex("0802101122022800"))
        assertEquals(2 to Commands.FIND_PHONE, ask.type to ask.subtype)
        assertEquals(true, Reports.findDevice(ask.system))
        assertEquals(false, Reports.findDevice(Command(hex("0802101122022801")).system))
        // Left out it is 0, as Gadgetbridge reads it; a bare acknowledgement asks nothing.
        assertEquals(true, Reports.findDevice(Command(hex("080210112200")).system))
        assertNull(Reports.findDevice(Command(hex("08021011")).system))
    }

    @Test fun found_goes_back_as_gadgetbridge_sends_it() {
        assertEquals("0802101122022801", Commands.phoneFound().hex())
    }

    @Test fun it_ends_by_itself_and_tells_the_watch() = runBlocking {
        val ringer = Ringer()
        var told = 0
        val find = FindPhone(this, ringer, forMs = 60) { told++ }
        find.start()
        // Asked again while it rings: neither a second sound nor a longer ring.
        delay(30)
        find.start()
        delay(60)
        assertEquals(listOf("start", "stop"), ringer.calls)
        assertEquals(1, told)
    }

    @Test fun a_tap_stops_it_and_tells_the_watch_once() = runBlocking {
        val ringer = Ringer()
        var told = 0
        val find = FindPhone(this, ringer, forMs = 60) { told++ }
        find.start()
        find.stop(byWatch = false)
        find.stop(byWatch = false) // the notification going as well
        delay(120)
        assertEquals(listOf("start", "stop"), ringer.calls)
        assertEquals(1, told)
    }

    @Test fun the_watch_stopping_it_isnt_told_and_it_can_ring_again() = runBlocking {
        val ringer = Ringer()
        var told = 0
        val find = FindPhone(this, ringer, forMs = 5_000) { told++ }
        find.start()
        find.stop(byWatch = true)
        assertEquals(0, told)
        find.start()
        find.stop(byWatch = true)
        assertEquals(listOf("start", "stop", "start", "stop"), ringer.calls)
    }

    @Test fun found_while_a_face_goes_on_the_watch_waits_for_its_end() {
        val hold = FaceHold()
        hold.start()
        assertTrue(hold.hold(ToWatch.PhoneFound))
        assertEquals(listOf<ToWatch>(ToWatch.PhoneFound), hold.end())
    }
}
