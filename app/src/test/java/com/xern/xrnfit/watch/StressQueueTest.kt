package com.xern.xrnfit.watch

import com.xern.xrnfit.health.Reading
import com.xern.xrnfit.health.ReadingsUp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The watch's stress, waiting in a file for the hub (made-up scores). */
class StressQueueTest {
    private val dir = Files.createTempDirectory("xrnfit-stress").toFile()
    private val queue = StressQueue(File(dir, "stress.json"))

    @After fun clean() {
        dir.deleteRecursively()
    }

    private val hour = 1_795_000_000L / 3600
    private fun hourOf(vararg scores: Long) =
        ReadingsUp("xw-stress-1794960000-$hour", Reading.STRESS, scores.mapIndexed { i, s -> (hour * 3600 + i * 300L) * 1000 to s })

    @Test fun what_was_sent_leaves_the_queue() {
        queue.add(listOf(hourOf(31, 40)))
        val sending = queue.all()
        queue.removeSent(sending)
        assertEquals(emptyList<ReadingsUp>(), queue.all())
    }

    @Test fun an_hour_queued_again_replaces_the_one_waiting() {
        queue.add(listOf(hourOf(31)))
        queue.add(listOf(hourOf(31, 40)))
        assertEquals(listOf(hourOf(31, 40)), queue.all())
    }

    // The watch's round writes today's file again while the hourly upload is sending: the hour it
    // was sending comes back fuller. Taking it off by id dropped the fuller copy unsent, so the hub
    // kept the hour without its last readings.
    @Test fun an_hour_queued_again_while_it_was_on_its_way_stays_for_the_next_upload() {
        queue.add(listOf(hourOf(31, 40)))
        val sending = queue.all()
        queue.add(listOf(hourOf(31, 40, 52)))
        queue.removeSent(sending)
        assertEquals(listOf(hourOf(31, 40, 52)), queue.all())
    }

    @Test fun the_queue_outlives_the_object_that_wrote_it() {
        queue.add(listOf(hourOf(12)))
        assertEquals(listOf(hourOf(12)), StressQueue(File(dir, "stress.json")).all())
    }
}
