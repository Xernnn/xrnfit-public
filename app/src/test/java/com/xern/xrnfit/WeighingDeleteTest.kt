package com.xern.xrnfit

import com.xern.xrnfit.data.Unreachable
import com.xern.xrnfit.data.WeightDoc
import com.xern.xrnfit.data.docJson
import com.xern.xrnfit.scale.DeleteQueue
import com.xern.xrnfit.scale.Deletion
import com.xern.xrnfit.scale.deletionOf
import com.xern.xrnfit.scale.lastKept
import com.xern.xrnfit.sync.Sender
import com.xern.xrnfit.sync.Uploader
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** A guest within 3 kg is saved as the owner's; deleting the weighing takes it off the hub and Health Connect. */
class WeighingDeleteTest {
    private val dir = Files.createTempDirectory("xrnfit-deletes").toFile()

    @After fun clean() {
        dir.deleteRecursively()
    }

    // The hub's /api/v1/health/weight, since it names each weighing's record (made-up figures).
    private val doc = docJson.decodeFromString(
        WeightDoc.serializer(),
        """{"from":"2026-11-01","to":"2026-11-26","weighings":[
            {"at":"2026-11-24T07:10:00+11:00","kg":71.3,"source":"xrnfit-scale","id":"scale-1763928600000"},
            {"at":"2026-11-26T07:12:00+11:00","kg":69.1,"source":"xrnfit-scale","id":"scale-1764101520000"},
            {"at":"2019-09-01T08:00:00+10:00","kg":74.0,"source":"import-renpho","id":"renpho-2019-09-01T08:00:00"},
            {"at":"2026-11-20T07:00:00+11:00","kg":71.0,"source":"xrnfit-scale"}]}""",
    )
    private val guest = doc.weighings[1]

    @Test fun a_weighing_the_hub_names_can_be_deleted_there_and_xrnfits_own_in_health_connect_too() {
        assertEquals(Deletion("xrnfit-scale", "scale-1764101520000"), deletionOf(guest))
        assertTrue(deletionOf(guest)!!.inHealthConnect)
        assertFalse(deletionOf(doc.weighings[2])!!.inHealthConnect)
        assertNull("a hub from before ids", deletionOf(doc.weighings[3]))
    }

    @Test fun once_the_last_weighing_is_deleted_the_one_before_is_the_last() {
        assertEquals(71.3, lastKept(guest, doc.weighings.dropLast(1))!!.kg, 0.0)
    }

    @Test fun a_deletion_waits_in_a_file_until_the_hub_has_it() {
        val file = File(dir, "deletes.json")
        DeleteQueue(file).add(deletionOf(guest)!!)
        DeleteQueue(file).add(deletionOf(guest)!!)
        assertEquals(listOf(deletionOf(guest)), DeleteQueue(file).all())
        DeleteQueue(file).remove(listOf(deletionOf(guest)!!))
        assertTrue(DeleteQueue(file).all().isEmpty())
    }

    @Test fun deletions_go_to_the_hub_by_source_and_only_those_it_took_are_done() {
        val bodies = mutableListOf<String>()
        val done = mutableListOf<Deletion>()
        val both = listOf(deletionOf(guest)!!, deletionOf(doc.weighings[2])!!)
        val sent = Uploader.sendDeletions(Sender({ bodies += it }), both) { done += it }
        assertEquals(2, sent.deleted)
        assertEquals(
            listOf("""{"source":"xrnfit-scale","delete":["scale-1764101520000"]}""", """{"source":"import-renpho","delete":["renpho-2019-09-01T08:00:00"]}"""),
            bodies,
        )
        assertEquals(both, done)

        done.clear()
        runCatching { Uploader.sendDeletions(Sender({ throw Unreachable() }), both) { done += it } }
        assertTrue(done.isEmpty())
    }
}
