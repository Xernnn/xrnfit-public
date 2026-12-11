package com.xern.xrnfit.watch

import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import com.xern.xrnfit.health.ReadingsUp
import com.xern.xrnfit.watch.activity.ActivityFile
import com.xern.xrnfit.watch.activity.FileId
import com.xern.xrnfit.watch.activity.Fixtures
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The watch deletes a file once it's acked, so what Health Connect didn't take must be tried again. */
class WatchWriterTest {
    private val dir = Files.createTempDirectory("xrnfit-archive").toFile()

    @After fun clean() {
        dir.deleteRecursively()
    }

    private fun archive() = Archive(File(dir, "watch-raw"), File(dir, "watch-unwritten.txt"))

    private val evening = Fixtures.load(Fixtures.EVENING_DETAILS)
    private val eveningId = FileId.parse(evening)
    private val night = Fixtures.load(Fixtures.NIGHT)
    private val nightId = FileId.parse(night)
    private val nightLater = Fixtures.load(Fixtures.NIGHT_LATER)
    private val nightLaterId = FileId.parse(nightLater)
    private val eveningRecords = WatchRecords.of(listOf(ActivityFile.parse(evening))).size

    /** Health Connect as the writer sees it: refusing everything, or taking what [allowed] lets in. */
    private class Health {
        var refuse = false
        var allowed: (Record) -> Boolean = { true }
        val stored = LinkedHashMap<String, Record>()

        suspend fun write(records: List<Record>): List<Record> {
            if (refuse) throw IllegalStateException("Health Connect refused")
            return records.filter(allowed).onEach { stored[it.metadata.clientRecordId!!] = it }
        }
    }

    private fun writer(archive: Archive, health: Health, stress: MutableList<ReadingsUp> = mutableListOf()) =
        WatchWriter(archive, WrittenRecords(), health::write, { stress += it })

    @Test fun a_file_health_connect_refused_is_written_on_a_later_round_though_the_watch_deleted_it() = runBlocking {
        val archive = archive()
        val health = Health().apply { refuse = true }
        val writer = writer(archive, health)
        archive.save(eveningId, evening) // as the fetcher keeps it, before the ack
        writer.round(listOf(eveningId to evening), retry = true, now = 1)
        assertTrue(health.stored.isEmpty())
        assertEquals(listOf(eveningId.name), archive.unwritten())

        health.refuse = false
        // Acked, so the watch has nothing more to send.
        writer.round(emptyList(), retry = true, now = 2)
        assertEquals(eveningRecords, health.stored.size)
        assertTrue(archive.unwritten().isEmpty())
    }

    @Test fun a_file_kept_before_the_app_was_stopped_is_written_once_it_runs_again() = runBlocking {
        archive().save(eveningId, evening) // then HyperOS stops the app, after the ack and before the write
        val health = Health()
        val stress = mutableListOf<ReadingsUp>()
        val afterRestart = archive()
        writer(afterRestart, health, stress).round(emptyList(), retry = true, now = 1)
        assertEquals(eveningRecords, health.stored.size)
        assertEquals(listOf(42L, 18L), stress.flatMap { s -> s.samples.map { it.second } })
        assertTrue(afterRestart.unwritten().isEmpty())
    }

    @Test fun a_kind_health_connect_wont_take_keeps_the_file_on_the_list_until_it_does() = runBlocking {
        val archive = archive()
        val health = Health().apply { allowed = { it is StepsRecord } }
        val writer = writer(archive, health)
        archive.save(eveningId, evening)
        writer.round(listOf(eveningId to evening), retry = true, now = 1)
        assertEquals(6, health.stored.size)
        assertEquals(listOf(eveningId.name), archive.unwritten())

        health.allowed = { true }
        writer.round(emptyList(), retry = true, now = 2)
        assertEquals(eveningRecords, health.stored.size)
        assertTrue(archive.unwritten().isEmpty())
    }

    @Test fun without_retry_a_round_writes_only_its_own_files_and_keeps_the_rest_listed() = runBlocking {
        val archive = archive()
        val health = Health()
        archive.save(nightId, night) // left from a round Health Connect refused
        archive.save(eveningId, evening)
        writer(archive, health).round(listOf(eveningId to evening), retry = false, now = 1)
        assertEquals(eveningRecords, health.stored.size)
        assertEquals(listOf(nightId.name), archive.unwritten())
    }

    // The watch sends a night again once it has gone on, longer, and both copies give one session
    // record. A retry round wrote its own files first and the ones left from before after them, so
    // an older copy still on the list overwrote the newer night: up at 06:47 instead of 07:31.
    @Test fun a_copy_of_a_night_left_from_before_doesnt_overwrite_the_newer_one() = runBlocking {
        val archive = archive()
        val health = Health().apply { refuse = true }
        val writer = writer(archive, health)
        archive.save(nightId, night)
        writer.round(listOf(nightId to night), retry = true, now = 1)
        assertEquals(listOf(nightId.name), archive.unwritten())

        health.refuse = false
        archive.save(nightLaterId, nightLater)
        writer.round(listOf(nightLaterId to nightLater), retry = true, now = 2)
        val session = health.stored.values.filterIsInstance<SleepSessionRecord>().single()
        assertEquals(Fixtures.sydney("2026-03-15T07:31:20"), session.endTime.epochSecond)
        assertTrue(archive.unwritten().isEmpty())
    }

    @Test fun a_file_pruned_from_the_archive_before_it_was_written_leaves_the_list() {
        val archive = archive()
        archive.save(eveningId, evening)
        File(dir, "watch-raw/${eveningId.name}.bin").setLastModified(1_000)
        archive.prune(nowMs = 1_000 + 61L * 86_400_000L)
        assertTrue(archive.unwritten().isEmpty())
    }
}
