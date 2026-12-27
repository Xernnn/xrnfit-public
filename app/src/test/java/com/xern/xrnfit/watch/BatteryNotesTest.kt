package com.xern.xrnfit.watch

import com.xern.xrnfit.data.Charge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class BatteryNotesTest {
    private val zone = ZoneId.of("Australia/Sydney")
    private val day = LocalDate.of(2026, 3, 10)
    private val never = 0L

    private fun at(hour: Int, minute: Int = 0) = day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    /** 24 % at 9:00 falling 1 % an hour. */
    private fun falling(until: Int, from: Int = 24) = (9..until).map { Charge(at(it), from - (it - 9), false) }

    @Test fun a_watch_that_runs_out_before_morning_is_told_in_the_evening() {
        // 13 % at 20:00, 1 % an hour: out at 9:00, after the morning; from 20 %, at 5:00.
        assertNull(BatteryNotes.low(falling(20), zone, never))
        val low = BatteryNotes.low(falling(20, from = 20), zone, never)!!
        assertEquals(9, low.level)
        assertEquals(at(20) + 9 * 3_600_000L, low.emptyAt!!, 60_000L)
    }

    private fun assertEquals(want: Long, got: Long, within: Long) = assertTrue("$got", Math.abs(want - got) <= within)

    @Test fun not_before_the_evening_and_once_in_it() {
        assertNull(BatteryNotes.low(falling(19, from = 20), zone, never))
        assertNull(BatteryNotes.low(falling(21, from = 20), zone, day.toEpochDay()))
        // Told the evening before: tonight is another.
        assertEquals(9, BatteryNotes.low(falling(20, from = 20), zone, day.toEpochDay() - 1)!!.level)
    }

    @Test fun not_while_it_charges() {
        assertNull(BatteryNotes.low(falling(20, from = 20) + Charge(at(20, 30), 9, true), zone, never))
    }

    @Test fun without_a_rate_only_a_nearly_empty_one_is_low() {
        assertEquals(BatteryNotes.Low(10, null), BatteryNotes.low(listOf(Charge(at(21), 10, false)), zone, never))
        assertNull(BatteryNotes.low(listOf(Charge(at(21), 11, false)), zone, never))
        assertNull(BatteryNotes.low(emptyList(), zone, never))
    }

    @Test fun full_is_told_on_the_charger_also_when_a_full_watch_says_it_charges_no_more() {
        assertFalse(BatteryNotes.full(listOf(Charge(at(20), 99, true))))
        assertTrue(BatteryNotes.full(listOf(Charge(at(20), 98, true), Charge(at(20, 15), 100, true))))
        assertTrue(BatteryNotes.full(listOf(Charge(at(20), 98, true), Charge(at(20, 15), 100, false))))
        // Read at 100 long after it came off.
        assertFalse(BatteryNotes.full(listOf(Charge(at(18), 98, true), Charge(at(20), 100, false))))
    }

    @Test fun full_is_told_once_a_charge() {
        assertTrue(BatteryNotes.stillTold(told = true, level = 100))
        assertTrue(BatteryNotes.stillTold(told = true, level = 99)) // topped up on the charger
        assertFalse(BatteryNotes.stillTold(told = true, level = 94))
        assertFalse(BatteryNotes.stillTold(told = false, level = 100))
    }
}
