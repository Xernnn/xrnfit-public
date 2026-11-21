package com.xern.xrnfit

import com.xern.xrnfit.data.Band
import com.xern.xrnfit.data.Person
import com.xern.xrnfit.data.Sex
import com.xern.xrnfit.data.Weighing
import com.xern.xrnfit.data.bodyOf
import com.xern.xrnfit.data.composition
import com.xern.xrnfit.data.compositionFromApp
import com.xern.xrnfit.data.docJson
import com.xern.xrnfit.data.fatBand
import com.xern.xrnfit.data.fatOf
import com.xern.xrnfit.data.scaleFat
import com.xern.xrnfit.data.visceralBand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BodyTest {
    /**
     * The made-up weighing (src/test/resources/sample/qn-weighing.jsonl) carries 00 d0 (20.8%) at
     * bytes 11-12 of its final frame, for openScale's profile (a man of 33 at 172 cm) and 78.45 kg
     * at 512 ohms, as tools/make_samples.py worked it out with this formula. Against a figure a real
     * scale sent, the private repo checks it in real.RealScaleTest.
     */
    @Test fun body_fat_from_the_impedance_is_what_the_sample_frame_carries() {
        assertEquals(20.8, scaleFat(78.45, 512.0, Person(172, 33, Sex.MALE))!!, 1e-9)
    }

    /** renpho-escs20m's goldens: what live Renpho scales broadcast, algorithm 0x04, not athletes. */
    @Test fun body_fat_matches_renpho_scales_for_men_and_women() {
        assertEquals(21.0, scaleFat(74.95, 505.0, Person(170, 43, Sex.MALE))!!, 1e-9)
        assertEquals(23.1, scaleFat(78.95, 501.0, Person(170, 43, Sex.MALE))!!, 1e-9)
        assertEquals(38.4, scaleFat(75.25, 500.0, Person(155, 38, Sex.FEMALE))!!, 1e-9)
        assertEquals(25.9, scaleFat(81.65, 503.0, Person(185, 28, Sex.FEMALE))!!, 1e-9)
    }

    @Test fun no_body_fat_without_an_impedance_or_a_plausible_profile() {
        assertNull(scaleFat(78.2, 0.0, Person(181, 34, Sex.MALE)))
        assertNull(scaleFat(78.2, 511.0, Person(0, 34, Sex.MALE)))
        assertNull(scaleFat(78.2, 511.0, Person(181, 0, Sex.MALE)))
    }

    /** renpho-escs20m's golden M43-1: 76.30 kg and 21.7% from the scale, as the Renpho app shows the rest. */
    @Test fun the_rest_follows_from_body_fat_as_the_scales_app_shows_it() {
        val c = composition(76.30, 21.7, Person(170, 43, Sex.MALE))!!
        assertEquals(26.4, c.bmi, 0.05)
        assertEquals(59.74, c.leanKg, 0.005)
        assertEquals(56.5, c.waterPercent, 1e-9)
        assertEquals(50.5, c.skeletalPercent, 1e-9)
        assertEquals(2.97, c.boneKg, 1e-9)
        assertEquals(56.77, c.muscleKg, 0.005)
        assertEquals(17.9, c.proteinPercent, 1e-9)
        assertEquals(1652.0, c.bmr, 1e-9)
        assertTrue(c.metabolicAge.isNaN()) // that one needs the impedance
        assertTrue(composition(76.30, 21.7, Person(170, 43, Sex.MALE), 496.0)!!.metabolicAge.isFinite())
    }

    @Test fun the_scales_own_body_fat_is_kept_as_it_sent_it() {
        val w = Weighing("2026-03-14T07:12:00+11:00", 78.45, impedance = 512.0, source = "xrnfit-scale", body = mapOf("fat" to 17.5))
        val p = Person(181, 34, Sex.MALE)
        assertEquals(17.5, fatOf(w, p)!!, 0.0)
        val (c, oldApp) = bodyOf(w, p)!!
        assertEquals(17.5, c.fatPercent, 0.0)
        assertEquals(false, oldApp)
        // Without the profile it still reads; the rest needs height, age and sex.
        assertEquals(17.5, bodyOf(w, null)!!.first.fatPercent, 0.0)
    }

    /** Every weighing kept before 0.7.0 has the impedance alone: its body fat is worked out as the scale would. */
    @Test fun a_weighing_from_before_still_reads_from_its_impedance() {
        val w = docJson.decodeFromString(Weighing.serializer(), """{"at": "2026-03-10T18:01:30+11:00", "kg": 78.65, "impedance": 509, "source": "xrnfit-scale"}""")
        val p = Person(181, 34, Sex.MALE)
        assertEquals(scaleFat(78.65, 509.0, p), fatOf(w, p))
        assertEquals(scaleFat(78.65, 509.0, p)!!, bodyOf(w, p)!!.first.fatPercent, 0.0)
        assertNull(bodyOf(w, null))
        assertNull(bodyOf(w.copy(impedance = null), p))
    }

    @Test fun an_imported_weighing_shows_the_old_apps_own_figures_with_blanks_for_what_it_lacked() {
        val c = compositionFromApp(78.65, mapOf("fat" to 18.2, "bmr" to 1702.0, "fatFreeKg" to 64.3))!!
        assertEquals(18.2, c.fatPercent, 0.0)
        assertEquals(1702.0, c.bmr, 0.0)
        assertEquals(64.3, c.leanKg, 0.0)
        assertEquals(78.65 * 0.182, c.fatKg, 1e-9)
        assertTrue(c.visceral.isNaN())
        assertNull(compositionFromApp(78.65, mapOf("bmi" to 24.0))) // weight only: nothing to show
        val imported = Weighing("2025-03-01T08:00:00+11:00", 78.65, source = "import-renpho", body = mapOf("fat" to 18.2, "bmr" to 1702.0))
        assertEquals(true, bodyOf(imported, Person(181, 34, Sex.MALE))!!.second)
    }

    @Test fun bands_read_as_the_scale_apps_label_them() {
        assertEquals(Band.STANDARD, fatBand(14.5, Sex.MALE))
        assertEquals(Band.HIGH, fatBand(24.0, Sex.MALE))
        assertEquals(Band.LOW, fatBand(18.0, Sex.FEMALE))
        assertEquals(Band.STANDARD, visceralBand(5.0))
        assertEquals(Band.VERY_HIGH, visceralBand(15.4))
    }
}
