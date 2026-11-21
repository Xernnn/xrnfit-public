package com.xern.xrnfit.watch

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

/** The service handles the watch's events one by one; one that fails must not end the rest. */
class WatchEventsTest {
    @Test fun an_event_that_times_out_or_fails_does_not_stop_the_ones_after_it() = runBlocking {
        val handled = ArrayList<Int>()
        val logged = ArrayList<String>()
        flowOf(1, 2, 3, 4).eachKeepingOn({ logged += it }) { n ->
            when (n) {
                // An icon upload the watch never answers: withTimeout throws a CancellationException.
                2 -> withTimeout(10) { delay(1_000) }
                3 -> throw IOException("the watch went quiet")
                else -> handled += n
            }
        }
        assertEquals(listOf(1, 4), handled)
        assertEquals(2, logged.size)
    }
}
