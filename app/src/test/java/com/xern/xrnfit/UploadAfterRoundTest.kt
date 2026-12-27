package com.xern.xrnfit

import com.xern.xrnfit.health.Reading
import com.xern.xrnfit.health.ReadingsUp
import com.xern.xrnfit.sync.StressPrints
import com.xern.xrnfit.sync.UploadJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every watch round uploaded, even one that fetched nothing, and every upload then had Moments ask
 * the hub for today, the week and the weather and redraw the widgets: 50 to 80 times a day.
 */
class UploadAfterRoundTest {
    private fun stress(id: String, vararg samples: Long) = ReadingsUp(id, Reading.STRESS, samples.map { 1_794_700_000_000L + it * 60_000 to 30L + it })

    @Test fun a_round_with_nothing_new_uploads_nothing() {
        assertFalse(UploadJob.uploadAfterRound(recordsWritten = 0, stressUnsent = 0))
        assertTrue(UploadJob.uploadAfterRound(recordsWritten = 12, stressUnsent = 0))
        assertTrue(UploadJob.uploadAfterRound(recordsWritten = 0, stressUnsent = 1))
    }

    @Test fun stress_queued_again_as_it_was_sent_isnt_new() {
        val hour = stress("xw-stress-1-500000", 1, 2, 3)
        val sent = StressPrints.add(emptyMap(), listOf(hour))
        // Today's file again, the same hour unchanged: nothing to send.
        assertEquals(emptyList<ReadingsUp>(), StressPrints.unsent(listOf(stress("xw-stress-1-500000", 1, 2, 3)), sent))
        // The hour grew: it goes again.
        val grown = stress("xw-stress-1-500000", 1, 2, 3, 4)
        assertEquals(listOf(grown), StressPrints.unsent(listOf(grown), sent))
        // Kept across restarts, as text.
        assertEquals(sent, StressPrints.parse(StressPrints.format(sent)))
    }

    @Test fun only_the_newest_prints_are_kept() {
        val many = (0 until 10).map { stress("xw-stress-$it", it.toLong()) }
        val kept = StressPrints.add(emptyMap(), many, keep = 4)
        assertEquals((6 until 10).map { "xw-stress-$it" }, kept.keys.toList())
    }
}
