package com.xern.xrnfit.watch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The faces that come with the app (assets/faces), as the gallery puts them on the watch. */
class BundledFacesTest {
    private val dir = listOf("src/main/assets/faces", "app/src/main/assets/faces").map(::File).first { it.isDirectory }
    private val files = dir.listFiles()!!.filter { it.isFile }.sortedBy { it.name }

    /** The ids tools/watchface writes into the face files, by design name. */
    private fun toolIds(): Map<String, String> {
        val tool = listOf("../tools/watchface/make_faces.py", "tools/watchface/make_faces.py").map(::File).first { it.exists() }.readText()
        val block = Regex("""FACE_IDS = \{([^}]*)\}""").find(tool)!!.groupValues[1]
        return Regex(""""(\w+)": "(\d+)"""").findAll(block).associate { it.groupValues[1] to it.groupValues[2] }
    }

    @Test fun every_bundled_file_is_a_face_for_this_watch_with_its_own_id_and_a_picture() {
        assertTrue(files.isNotEmpty())
        val ids = mutableSetOf<String>()
        for (f in files) {
            val bytes = f.readBytes()
            val face = FaceFile.read(bytes)
            assertNotNull(f.name, face)
            assertNull(f.name, face!!.problem)
            assertTrue("${f.name}: id ${face.id} twice", ids.add(face.id))
            assertTrue(f.name, face.name.startsWith("xrnfit "))
            val picture = FacePreview.read(bytes)
            assertNotNull("${f.name} has no picture", picture)
            assertEquals(f.name, face.previewWidth to face.previewHeight, picture!!.width to picture.height)
            // A picture that decoded to nothing but one colour was read wrong.
            assertTrue(f.name, picture.argb.toSet().size > 8)
        }
    }

    /** The faces the tool makes but the app leaves out: they restarted the watch. */
    private fun heldBack(): Set<String> {
        val tool = listOf("../tools/watchface/make_faces.py", "tools/watchface/make_faces.py").map(::File).first { it.exists() }.readText()
        val block = Regex("""HELD_BACK = \(([^)]*)\)""").find(tool)!!.groupValues[1]
        return Regex(""""(\w+)"""").findAll(block).map { it.groupValues[1] }.toSet()
    }

    @Test fun the_app_brings_every_face_the_tool_makes_but_the_probe_and_those_held_back() {
        val tool = toolIds()
        val held = heldBack()
        assertTrue(held.isNotEmpty() && tool.keys.containsAll(held))
        val bundled = BundledFaces.of(files.associate { it.name to it.readBytes() })
        assertEquals(tool.filterKeys { it != "probe" && it !in held }.values.sorted(), bundled.map { it.id })
        assertFalse(bundled.any { it.id == tool["probe"] })
        bundled.forEach { assertEquals(it.id, tool[it.short.lowercase()]) }
        assertEquals(files.size, bundled.size)
    }

    @Test fun a_file_that_is_no_face_for_this_watch_or_has_an_id_already_taken_is_left_out() {
        val faces = BundledFaces.of(
            mapOf(
                "b.face" to sampleFace(id = "300", name = "xrnfit Two".toByteArray()),
                "a.face" to sampleFace(id = "200", name = "xrnfit One".toByteArray()),
                "c.face" to sampleFace(id = "200", name = "xrnfit Again".toByteArray()),
                "d.face" to sampleFace(id = "400", width = 336, height = 480),
                "notes.txt" to "not a face".toByteArray(),
            ),
        )
        assertEquals(listOf("200" to "One", "300" to "Two"), faces.map { it.id to it.short })
        assertEquals("a.face", faces.first().file)
    }

    @Test fun a_face_without_a_name_goes_by_its_id() {
        val face = BundledFaces.of(mapOf("x.face" to sampleFace(id = "500", name = byteArrayOf(-1, -1, -1, -1)))).single()
        assertEquals("500", face.short)
    }
}
