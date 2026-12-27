package com.xern.xrnfit.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class OwnFacesTest {
    /** The ids make_faces.py writes into the face files, by design name. */
    private fun toolIds(): Map<String, String> {
        val tool = listOf("../tools/watchface/make_faces.py", "tools/watchface/make_faces.py").map(::File).first { it.exists() }.readText()
        val line = Regex("""FACE_IDS = \{([^}]*)\}""").find(tool)!!.groupValues[1]
        return Regex(""""(\w+)": "(\d+)"""").findAll(line).associate { it.groupValues[1] to it.groupValues[2] }
    }

    /** The app draws the first four itself; the tool's later faces show the picture their files carry. */
    @Test fun each_face_the_app_draws_has_the_tools_id_for_it() {
        val ids = toolIds()
        OwnFace.entries.forEach { assertEquals(it.name, ids[it.name.lowercase()], it.id) }
        ids.forEach { (name, id) -> OwnFace.of(id)?.let { assertEquals(name, it.name.lowercase()) } }
    }

    @Test fun a_face_of_the_watchs_own_is_none_of_ours() {
        assertNull(OwnFace.of("167210065"))
    }
}
