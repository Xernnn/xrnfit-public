package com.xern.xrnfit

import com.xern.xrnfit.sync.NowTurns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Uploads asked for while one runs: queued, never stopping the one that runs. */
class UploadTurnsTest {
    /** JobScheduler as it treats one job id: scheduling it while it runs stops the running one. */
    private class Jobs(val turns: NowTurns) {
        var running = false
        var stopped = 0
        var uploads = 0

        fun now() {
            if (!turns.ask()) return
            if (running) stopped++
            running = true
            turns.began()
        }

        /** The running job's upload finishes; asked for meanwhile, it goes again. */
        fun finish() {
            do {
                uploads++
            } while (turns.next())
            running = false
        }
    }

    // A watch round's upload started while the last one was still sending: JobScheduler stopped the
    // running job, and the new one began the whole upload again.
    @Test fun asking_while_an_upload_runs_doesnt_stop_it() {
        val jobs = Jobs(NowTurns())
        jobs.now()
        jobs.now()
        assertEquals(0, jobs.stopped)
    }

    @Test fun what_was_asked_for_meanwhile_goes_once_more_when_it_ends() {
        val jobs = Jobs(NowTurns())
        jobs.now()
        jobs.now()
        jobs.now()
        jobs.finish()
        assertEquals(2, jobs.uploads)
        assertFalse(jobs.running)
    }

    @Test fun once_it_ended_the_next_ask_schedules_a_job() {
        val turns = NowTurns()
        assertTrue(turns.ask())
        turns.began()
        assertFalse(turns.next())
        assertTrue(turns.ask())
    }

    @Test fun a_job_android_stopped_or_put_off_isnt_running() {
        val turns = NowTurns()
        turns.began()
        assertFalse(turns.ask())
        turns.ended()
        assertTrue(turns.ask())
    }
}
