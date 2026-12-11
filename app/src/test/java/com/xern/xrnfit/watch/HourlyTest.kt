package com.xern.xrnfit.watch

import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The hourly round's alarm, which counts the phone's deep sleep as a coroutine's delay doesn't. */
class HourlyTest {
    private val minute = 60_000L
    private val hour = 60 * minute

    /** The latest Android delivers an inexact alarm set [lead] ahead: 75% of the lead after it. */
    private fun latest(lead: Long) = lead + lead * 3 / 4

    // Asleep, Android wakes the phone for an inexact alarm only at the end of its window. An alarm
    // set a plain hour ahead then rings at 1 h 45 min, and the Health tab's dot is amber from 1 h 30.
    @Test fun asleep_the_alarm_rings_by_the_hour_even_at_the_end_of_its_window() {
        val lead = hourAlarmIn(0)!!
        assertTrue(latest(lead) <= hour)
        assertNull(hourAlarmIn(latest(lead)))
    }

    @Test fun awake_an_alarm_that_rings_early_is_set_again_for_the_rest_of_the_hour() {
        var at = 0L
        var alarms = 0
        while (true) {
            val lead = hourAlarmIn(at) ?: break
            assertTrue(at + latest(lead) <= hour)
            at += lead
            alarms++
        }
        assertTrue("round at ${at / minute} min", at in hour - HOUR_SLACK_MS..hour)
        assertTrue("$alarms alarms", alarms <= 4)
    }

    @Test fun a_round_that_is_late_already_is_due() {
        assertNull(hourAlarmIn(hour))
        assertNull(hourAlarmIn(2 * hour))
        assertNull(hourAlarmIn(hour - HOUR_SLACK_MS))
    }
}
