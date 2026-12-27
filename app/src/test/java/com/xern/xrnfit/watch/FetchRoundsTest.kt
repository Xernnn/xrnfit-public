package com.xern.xrnfit.watch

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** When a connection fetches the watch's files: on connecting, hourly, and when nudged. */
class FetchRoundsTest {
    private val hour = 60 * 60_000L

    /** Runs [fetchRounds] for [forMs] and says how many rounds it made. */
    private fun rounds(nudges: Channel<Unit>, forMs: Long = 300, during: (Int) -> Unit = {}): Int = runBlocking {
        var n = 0
        val job = launch {
            fetchRounds(nudges, { hour }) {
                n++
                during(n)
            }
        }
        delay(forMs)
        job.cancel()
        n
    }

    // Sync now pressed (or the phone unlocked) while the watch was away waited in the channel; the
    // round on connecting fetched, and then the waiting nudge made a second round at once.
    @Test fun a_sync_now_from_while_the_watch_was_away_fetches_once_when_it_comes_back() {
        val nudges = Channel<Unit>(Channel.CONFLATED)
        nudges.trySend(Unit)
        assertEquals(1, rounds(nudges))
    }

    @Test fun sync_now_during_a_round_fetches_again_after_it() {
        val nudges = Channel<Unit>(Channel.CONFLATED)
        assertEquals(2, rounds(nudges) { if (it == 1) nudges.trySend(Unit) })
    }

    @Test fun without_a_nudge_the_next_round_waits_for_the_hour() {
        assertEquals(1, rounds(Channel(Channel.CONFLATED)))
    }
}
