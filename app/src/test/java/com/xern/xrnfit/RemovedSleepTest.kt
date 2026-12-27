package com.xern.xrnfit

import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import com.xern.xrnfit.data.Refused
import com.xern.xrnfit.data.SleepSession
import com.xern.xrnfit.data.Unreachable
import com.xern.xrnfit.health.SleepUp
import com.xern.xrnfit.health.StepsUp
import com.xern.xrnfit.health.WATCH_SOURCE
import com.xern.xrnfit.sync.RemovedSleep
import com.xern.xrnfit.sync.RemovedSleeps
import com.xern.xrnfit.sync.Sender
import com.xern.xrnfit.sync.Uploader
import com.xern.xrnfit.sync.hides
import com.xern.xrnfit.sync.withoutRemoved
import com.xern.xrnfit.watch.WatchRecords
import com.xern.xrnfit.watch.WrittenRecords
import com.xern.xrnfit.watch.activity.FileId
import com.xern.xrnfit.watch.activity.Night
import com.xern.xrnfit.watch.activity.Parsed
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.OffsetDateTime

/** A sleep the watch made up, removed for good, without a real one going with it. */
class RemovedSleepTest {
    private val dir = Files.createTempDirectory("xrnfit-removed").toFile()
    private val file = File(dir, "removed-sleeps.json")
    private val list = RemovedSleeps(file)

    @After fun clean() {
        dir.deleteRecursively()
    }

    private fun ms(iso: String) = OffsetDateTime.parse(iso).toInstant().toEpochMilli()

    private fun session(from: String, to: String, source: String = WATCH_SOURCE) = SleepSession("2026-03-15", from, to, 20.0, source)

    private val wrong = session("2026-03-14T22:50:00+11:00", "2026-03-14T23:10:00+11:00")
    private val now = ms("2026-03-14T23:30:00+11:00")
    private val removed = RemovedSleep.of(wrong, now)!!
    private val later = now + RemovedSleep.UNDO_MS

    private fun file(from: String, to: String): Parsed.Sleep {
        val bed = ms(from) / 1000
        val wake = ms(to) / 1000
        return Parsed.Sleep(FileId(wake, 44, 2, 0, 8, 0), Night(bed, wake, emptyList(), listOf(bed + 60 to 55), false))
    }

    private val again = file(wrong.start, wrong.end)
    private val wholeNight = file(wrong.start, "2026-03-15T06:40:00+11:00")
    private val nextNap = file("2026-03-14T23:14:00+11:00", "2026-03-14T23:29:00+11:00")

    @Test fun the_watchs_file_read_again_brings_only_its_heart_rate_back() {
        val records = WatchRecords.of(listOf(again), version = 1, removed = listOf(removed))
        assertTrue(records.single() is HeartRateRecord)
        // The rounds write what WrittenRecords gives.
        list.add(removed)
        val written = WrittenRecords { list.settled(later) }
        assertTrue(written.fresh(listOf(again), version = 1).none { it.first is SleepSessionRecord })
    }

    @Test fun a_night_that_only_began_like_it_stays_and_so_does_the_next_nap() {
        val kept = WatchRecords.of(listOf(again, wholeNight, nextNap), version = 1, removed = listOf(removed)).filterIsInstance<SleepSessionRecord>()
        assertEquals(listOf(wholeNight.night.wakeTime, nextNap.night.wakeTime), kept.map { it.endTime.epochSecond })
    }

    @Test fun the_night_grown_from_the_same_start_is_told_apart_to_be_sent_again() {
        val end = ms("2026-03-15T06:40:00+11:00")
        assertTrue(removed.outgrown(WATCH_SOURCE, removed.start, end))
        assertFalse(removed.outgrown("phone", removed.start, end))
        assertFalse(removed.outgrown(WATCH_SOURCE, removed.start, removed.end))
        assertFalse(removed.outgrown(WATCH_SOURCE, nextNap.night.bedTime * 1000, end))
    }

    @Test fun health_connect_read_from_the_start_doesnt_send_it_again() {
        val it = SleepUp("a", removed.start, removed.end, emptyList())
        val real = SleepUp("b", removed.start, ms("2026-03-15T06:40:00+11:00"), emptyList())
        val steps = StepsUp("c", removed.start, removed.end, 30)
        assertEquals(listOf(real, steps), withoutRemoved(WATCH_SOURCE, listOf(it, real, steps), listOf(removed)))
        assertEquals("another's", listOf(it), withoutRemoved("phone", listOf(it), listOf(removed)))
    }

    @Test fun the_pages_hide_the_hubs_copy_at_once() {
        list.add(removed)
        assertTrue(list.all().hides(wrong))
        assertFalse(list.all().hides(session(wrong.start, "2026-03-15T06:40:00+11:00")))
        assertFalse(list.all().hides(session(wrong.start, wrong.end, source = "phone")))
        assertNull("nothing to know it by", RemovedSleep.of(wrong.copy(source = ""), now))
    }

    @Test fun until_its_time_is_up_undo_takes_it_back_and_nothing_was_sent() {
        list.add(removed)
        val posts = mutableListOf<String>()
        val sender = Sender({})
        Uploader.sendRemovals(sender, list, later - 1) { posts += it }
        assertTrue(posts.isEmpty())
        assertTrue(list.undo(removed, later - 1))
        assertTrue(RemovedSleeps(file).all().isEmpty())

        list.add(removed)
        assertFalse(list.undo(removed, later))
        assertEquals(listOf(removed), RemovedSleeps(file).all())
    }

    @Test fun it_goes_from_the_hub_once_also_when_removed_offline() {
        list.add(removed)
        val posts = mutableListOf<String>()
        val sender = Sender({})
        runCatching { Uploader.sendRemovals(sender, list, later) { throw Unreachable() } }
        assertFalse(list.all().single().hub)
        // The hub down behind its proxy: asked again too.
        assertTrue(runCatching { Uploader.sendRemovals(sender, list, later) { throw Refused(502) } }.isFailure)
        assertFalse(list.all().single().hub)

        Uploader.sendRemovals(sender, list, later) { posts += it }
        Uploader.sendRemovals(sender, list, later) { posts += it }
        assertEquals(listOf("""{"source":"xrnfit-watch","kind":"sleep","at":${ms(wrong.start)}}"""), posts)
        // The pages' documents are asked for again.
        assertTrue(sender.total.anyDay && sender.total.any)
    }

    @Test fun one_the_hub_refuses_holds_nothing_up_and_stays_hidden() {
        list.add(removed)
        assertEquals(0, Uploader.sendRemovals(Sender({}), list, later) { throw Refused(404) }.deleted)
        assertTrue(list.all().single().hub)
        assertTrue(list.all().hides(wrong))
    }

    @Test fun after_a_reinstall_health_connects_markers_bring_the_list_back() {
        assertFalse(list.seeded)
        val back = RemovedSleep.ofNote(removed.note)!!
        list.seed(listOf(back))
        list.goneFromHealth(back)
        assertTrue(list.seeded)
        list.seed(listOf(back)) // read twice, it stays as it was
        // The night that grew from the same start is on the hub by now: a deletion there would take it.
        val posts = mutableListOf<String>()
        Uploader.sendRemovals(Sender({}), list, later) { posts += it }
        assertTrue(posts.isEmpty())
        val kept = RemovedSleeps(file).settled(0).single()
        assertTrue(kept.health)
        assertTrue(WatchRecords.of(listOf(again), version = 1, removed = listOf(kept)).none { it is SleepSessionRecord })
        assertEquals(1, WatchRecords.of(listOf(wholeNight), version = 1, removed = listOf(kept)).count { it is SleepSessionRecord })
    }

    @Test fun only_a_markers_note_is_one() {
        assertNull(RemovedSleep.ofNote(null))
        assertNull(RemovedSleep.ofNote("slept badly"))
        assertNull(RemovedSleep.ofNote("xrnfit-removed:1:x:phone"))
        assertFalse(RemovedSleep.isNote("slept badly"))
    }
}
