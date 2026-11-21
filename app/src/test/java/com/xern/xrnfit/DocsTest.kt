package com.xern.xrnfit

import com.xern.xrnfit.data.DaysDoc
import com.xern.xrnfit.data.HealthNow
import com.xern.xrnfit.data.HeartDoc
import com.xern.xrnfit.data.WeightDoc
import com.xern.xrnfit.data.docJson
import com.xern.xrnfit.data.epochOf
import com.xern.xrnfit.data.hoursMinutes
import com.xern.xrnfit.data.kg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The hub's answers read as the screens need them. `live-*.json` are real answers from xrnhub's
 * demo server (tests/demo_server.py, made-up data); the others are docs/api.md's examples.
 */
class DocsTest {
    private fun text(name: String) = javaClass.getResource("/$name")!!.readText()

    @Test fun the_days_answer_lists_every_day_with_empty_ones_as_nulls() {
        val doc = docJson.decodeFromString(DaysDoc.serializer(), text("days.json"))
        assertEquals(2, doc.days.size)
        assertEquals(8123.0, doc.days[0].steps)
        assertEquals(80.0, doc.days[0].sleep!!.deep, 0.0)
        assertEquals(56.0, doc.days[0].heartRate!!.resting)
        assertNull(doc.days[1].sleep)
        assertNull(doc.days[1].steps)
    }

    @Test fun todays_answer_has_last_nights_stages_and_the_newest_weighing() {
        val doc = docJson.decodeFromString(HealthNow.serializer(), text("health.json"))
        assertEquals("light", doc.sleep!!.stages.single().stage)
        assertEquals(512.0, doc.weight!!.impedance)
        assertEquals(72.0, doc.heartRate!!.latest!!.bpm, 0.0)
    }

    @Test fun the_demo_hubs_real_answers_read() {
        val now = docJson.decodeFromString(HealthNow.serializer(), text("live-health.json"))
        assertTrue(now.sleep!!.stages.isNotEmpty())
        assertNotNull(epochOf(now.sleep!!.start))
        val days = docJson.decodeFromString(DaysDoc.serializer(), text("live-days.json"))
        assertEquals(30, days.days.size)
        val heart = docJson.decodeFromString(HeartDoc.serializer(), text("live-heart.json"))
        assertTrue(heart.samples.all { epochOf(it.at) != null && it.bpm in 20.0..250.0 })
        val weight = docJson.decodeFromString(WeightDoc.serializer(), text("live-weight.json"))
        assertTrue(weight.weighings.isNotEmpty())
    }

    @Test fun figures_read_as_people_say_them() {
        assertEquals("6 h 52 min", hoursMinutes(412.0))
        assertEquals("45 min", hoursMinutes(45.0))
        assertEquals("78.45 kg", kg(78.45))
        assertEquals(1_794_685_200_000L, epochOf("2026-11-15T06:40:00+11:00"))
    }
}
