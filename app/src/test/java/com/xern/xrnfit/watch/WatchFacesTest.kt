package com.xern.xrnfit.watch

import com.xern.xrnfit.watch.proto.Command
import com.xern.xrnfit.watch.proto.Commands
import com.xern.xrnfit.watch.proto.WatchFace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun hex(s: String): ByteArray = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

private fun ByteArray.hex(): String = joinToString("") { "%02X".format(it) }

/**
 * The list of faces, switching and deleting. Every byte string was made by protoc from
 * Gadgetbridge's wear_watch_face.proto with `protoc --encode=xiaomi.Command`, for the messages its
 * XiaomiWatchfaceService sends and reads, with made-up face ids and names.
 */
class WatchFacesTest {
    @Test fun the_list_switch_and_delete_go_out_as_the_watch_takes_them() {
        assertEquals("08041000", Commands.faces().hex())
        assertEquals("080410013209120732303030303432", Commands.faceSet("2000042").hex())
        assertEquals("080410023209120732303030303432", Commands.faceDelete("2000042").hex())
    }

    @Test fun the_watch_list_reads_back_with_what_may_be_deleted() {
        // A built-in face showing, a downloaded one, and a built-in one without a name.
        val reply = Command(hex("0804100032470A450A160A0731303030303031120550756C73651801200028000A1A0A07323030303034321207536B796C696E6518002001300058000A0F0A0731303030303032120018002000"))
        val faces = WatchFace.list(reply.watchface)!!
        assertEquals(
            listOf(
                WatchFace("1000001", "Pulse", active = true, canDelete = false),
                WatchFace("2000042", "Skyline", active = false, canDelete = true),
                WatchFace("1000002", "1000002", active = false, canDelete = false),
            ),
            faces,
        )
        assertEquals(listOf(false, true, false), faces.map { it.deletable })
    }

    @Test fun the_face_showing_is_never_deletable_even_when_the_watch_says_it_can_go() {
        assertFalse(WatchFace("2000042", "Skyline", active = true, canDelete = true).deletable)
        assertTrue(WatchFace("2000042", "Skyline", active = false, canDelete = true).deletable)
    }

    @Test fun a_face_without_an_id_is_left_out_and_no_list_is_no_answer() {
        assertEquals(emptyList<WatchFace>(), WatchFace.list(Command(hex("08041000320A0A080A0612044C6F7374")).watchface))
        assertNull(WatchFace.list(Command(hex("08041000")).watchface))
    }
}
