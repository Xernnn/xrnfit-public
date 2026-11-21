package com.xern.xrnfit

import com.xern.xrnfit.data.Person
import com.xern.xrnfit.data.Sex
import com.xern.xrnfit.data.ageOf
import com.xern.xrnfit.data.docJson
import com.xern.xrnfit.data.personOf
import com.xern.xrnfit.data.scaleFat
import com.xern.xrnfit.scale.Weighed
import com.xern.xrnfit.ui.resultOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** What the weigh-in sheet shows for a weighing, and the profile the scale is sent. */
class WeighInTest {
    private val me = Person(181, 34, Sex.MALE)

    @Test fun the_result_shows_the_scales_own_body_fat_bmi_and_the_change_since_the_last() {
        val r = resultOf(Weighed("scale-1", 1_000L, 78.45, 512, 510, fat = 17.5), me, lastKg = 78.65)
        assertEquals(17.5, r.fat!!, 0.0)
        assertEquals(78.45 / (1.81 * 1.81), r.bmi!!, 1e-9)
        assertEquals(-0.20, r.change!!, 1e-9)
    }

    @Test fun without_the_scales_figure_the_result_works_it_out_from_the_impedance() {
        val r = resultOf(Weighed("scale-1", 1_000L, 78.45, 512, 510), me, lastKg = null)
        assertEquals(scaleFat(78.45, 512.0, me), r.fat)
        assertNull(r.change)
        val bare = resultOf(Weighed("scale-1", 1_000L, 78.45), null, lastKg = 78.0)
        assertNull(bare.fat)
        assertNull(bare.bmi)
    }

    @Test fun a_weighing_queued_before_0_7_0_still_reads_without_a_body_fat() {
        val w = docJson.decodeFromString(Weighed.serializer(), """{"id": "scale-9", "at": 9, "kg": 78.2, "impedance": 511}""")
        assertEquals(Weighed("scale-9", 9, 78.2, 511), w)
        assertNull(w.fat)
    }

    // The scale's app counts age from the birthday, so the scale's body fat uses that age.
    @Test fun age_counts_from_the_birthday_once_it_is_known() {
        val today = LocalDate.of(2026, 11, 19)
        assertEquals(34, ageOf(1992, LocalDate.of(1992, 8, 21), today))
        assertEquals(33, ageOf(1992, LocalDate.of(1992, 12, 1), today))
        assertEquals(34, ageOf(1992, null, today)) // the year alone, as before
        assertNull(ageOf(0, null, today))
        assertEquals(Person(181, 33, Sex.MALE), personOf(181, 1992, Sex.MALE, today, LocalDate.of(1992, 12, 1)))
        assertNull(personOf(181, 2024, Sex.MALE, today)) // under 5
        assertNull(personOf(181, 1992, null, today))
    }
}
