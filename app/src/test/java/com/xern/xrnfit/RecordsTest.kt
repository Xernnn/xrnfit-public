package com.xern.xrnfit

import com.xern.xrnfit.data.Refused
import com.xern.xrnfit.health.Amount
import com.xern.xrnfit.health.AmountUp
import com.xern.xrnfit.health.HeartUp
import com.xern.xrnfit.health.Reading
import com.xern.xrnfit.health.ReadingsUp
import com.xern.xrnfit.health.RestingUp
import com.xern.xrnfit.health.SleepUp
import com.xern.xrnfit.health.Stage
import com.xern.xrnfit.health.StepsUp
import com.xern.xrnfit.health.WeightUp
import com.xern.xrnfit.health.batches
import com.xern.xrnfit.health.clean
import com.xern.xrnfit.health.idsOf
import com.xern.xrnfit.health.payload
import com.xern.xrnfit.health.sourceOf
import com.xern.xrnfit.health.stageName
import com.xern.xrnfit.sync.Sender
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordsTest {
    private val now = 1_794_700_000_000L
    private val hour = 3_600_000L

    @Test fun the_watch_is_gadgetbridge_whichever_build_and_xrnfit_itself_is_skipped() {
        assertEquals("gadgetbridge", sourceOf("nodomain.freeyourgadget.gadgetbridge", "com.xern.xrnfit"))
        assertEquals("gadgetbridge", sourceOf("nodomain.freeyourgadget.gadgetbridge.nightly", "com.xern.xrnfit"))
        // xrnfit's own weighings went to the hub directly; its own watch records go as the watch's.
        assertNull(sourceOf("com.xern.xrnfit", "com.xern.xrnfit", weight = true))
        assertEquals("xrnfit-watch", sourceOf("com.xern.xrnfit", "com.xern.xrnfit"))
        assertEquals("com.example.fit_app".replace('_', '-'), sourceOf("com.Example.fit_app", "com.xern.xrnfit"))
        assertTrue(Regex("[a-z][a-z0-9.-]{0,59}").matches(sourceOf("9lives.app", "x")!!))
    }

    // Each Health Connect update named the phone's step counter anew, and the hub kept each name cut to 60 characters.
    @Test fun the_phones_own_step_counter_is_one_source_whatever_health_connect_calls_it() {
        val names = listOf(
            "com.android.healthconnect.phone",
            "com.android.healthconnect.phone.stepcounter.v1.example.long.name.past.sixty.characters",
            "com.android.healthconnect.phone.stepcounter.v2.example.long.name.past.sixty.characters",
        )
        assertEquals(listOf("phone", "phone", "phone"), names.map { sourceOf(it, "com.xern.xrnfit") })
        assertEquals("com.android.healthconnect.controller", sourceOf("com.android.healthconnect.controller", "com.xern.xrnfit"))
    }

    @Test fun health_connect_stages_read_as_the_hub_names_them() {
        assertEquals(listOf("asleep", "awake", "asleep", "awake", "light", "deep", "rem", "awake"), (0..7).map(::stageName))
    }

    @Test fun records_go_as_the_hub_reads_them_with_whole_millisecond_times() {
        val body = Json.parseToJsonElement(
            payload(
                "gadgetbridge",
                listOf(
                    StepsUp("s", now, now + 60_000, 42),
                    HeartUp("h", listOf(now to 71L)),
                    RestingUp("r", now, 56),
                    SleepUp("z", now - 8 * hour, now, listOf(Stage(now - 8 * hour, now - 7 * hour, "light"))),
                    WeightUp("w", now, 78.45, 512),
                ),
                listOf("gone"),
            ),
        ).jsonObject
        assertEquals("gadgetbridge", body["source"]!!.jsonPrimitive.content)
        val up = body["upsert"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("steps", "heart_rate", "resting_heart_rate", "sleep", "weight"), up.map { it["kind"]!!.jsonPrimitive.content })
        assertEquals("1794700000000", up[0]["start"]!!.jsonPrimitive.content) // not 1.7947E12
        assertEquals("[[1794700000000,71]]", up[1]["samples"].toString())
        assertEquals("[[1794671200000,1794674800000,\"light\"]]", up[3]["stages"].toString())
        assertEquals("78.45", up[4]["value"]!!.jsonPrimitive.content)
        assertEquals("512", up[4]["impedance"]!!.jsonPrimitive.content)
        assertEquals("[\"gone\"]", body["delete"].toString())
    }

    @Test fun records_the_hub_would_refuse_are_left_out_or_mended() {
        val kept = clean(
            listOf(
                StepsUp("ok", now, now + 60_000, 10),
                StepsUp("backwards", now, now - 1, 10),
                StepsUp("two-days", now, now + 48 * hour, 10),
                StepsUp("bad id!", now, now + 60_000, 10),
                RestingUp("rest", now, 300),
                HeartUp("mixed", listOf(now to 70L, now + 1 to 400L, 5L to 70L)),
                HeartUp("none-left", listOf(now to 5L)),
                WeightUp("odd-impedance", now, 78.0, 99_999),
                WeightUp("child", now, 1.0),
                SleepUp("stages-outside", now - 8 * hour, now, listOf(Stage(now - 9 * hour, now, "deep"), Stage(now - hour, now, "rem"))),
            ),
            now,
        )
        assertEquals(listOf("ok", "mixed", "odd-impedance", "stages-outside"), kept.map { it.id })
        assertEquals(listOf(now to 70L), (kept[1] as HeartUp).samples)
        assertNull((kept[2] as WeightUp).impedance)
        assertEquals(listOf(Stage(now - hour, now, "rem")), (kept[3] as SleepUp).stages)
    }

    @Test fun the_scales_body_fat_goes_as_the_hubs_body_fat() {
        val up = Json.parseToJsonElement(payload("xrnfit-scale", listOf(WeightUp("w", now, 78.45, 512, 17.5), WeightUp("v", now, 78.4, 512)), emptyList()))
            .jsonObject["upsert"]!!.jsonArray.map { it.jsonObject }
        assertEquals("{\"fat\":17.5}", up[0]["body"].toString())
        assertNull(up[1]["body"]) // weighings from before have no body fat to send
    }

    @Test fun a_body_fat_the_hub_would_refuse_is_left_off_the_weighing() {
        val kept = clean(listOf(WeightUp("low", now, 78.0, 512, 0.4), WeightUp("high", now, 78.0, 512, 80.0), WeightUp("ok", now, 78.0, 512, 17.5)), now)
        assertEquals(listOf(null, null, 17.5), kept.map { (it as WeightUp).fat })
        assertEquals(listOf(512, 512, 512), kept.map { (it as WeightUp).impedance })
    }

    @Test fun a_long_heart_series_is_cut_into_pieces_a_delete_can_still_find() {
        val samples = (0 until 4500).map { now - it * 1000L to 70L }
        val pieces = clean(listOf(HeartUp("day", samples)), now)
        assertEquals(listOf("day", "day:1", "day:2"), pieces.map { it.id })
        assertEquals(4500, pieces.sumOf { (it as HeartUp).samples.size })
        assertTrue(idsOf("day").containsAll(pieces.map { it.id }))
    }

    @Test fun batches_stay_under_the_hubs_limits() {
        val many = (0 until 1234).map { StepsUp("s$it", now, now + 60_000, 1) }
        val split = batches(many)
        assertEquals(1234, split.sumOf { it.size })
        assertTrue(split.all { it.size <= 500 })
        val heavy = (0 until 30).map { i -> HeartUp("h$i", (0 until 2000).map { now - it * 1000L to 70L }) }
        assertTrue(batches(heavy).all { b -> payload("gadgetbridge", b).length < 256 * 1024 })
    }

    @Test fun one_record_the_hub_refuses_is_skipped_and_the_rest_go_in() {
        val stored = mutableListOf<String>()
        val sender = Sender({ body ->
            val ids = (Json.parseToJsonElement(body) as JsonObject)["upsert"]?.jsonArray?.map { it.jsonObject["id"]!!.jsonPrimitive.content }.orEmpty()
            if ("poison" in ids) throw Refused(400)
            stored += ids
        }, { now })
        val records = (0 until 9).map { StepsUp("s$it", now, now + 60_000, 1) } + StepsUp("poison", now, now + 60_000, 1)
        val sent = sender.send("gadgetbridge", records)
        assertEquals(9, sent.upserted)
        assertEquals(1, sent.skipped)
        assertEquals((0 until 9).map { "s$it" }.toSet(), stored.toSet())
    }

    @Test fun anything_but_a_refusal_stops_the_send_so_the_place_is_kept() {
        val sender = Sender({ throw Refused(502) }, { now })
        assertThrows(Refused::class.java) { sender.send("gadgetbridge", listOf(StepsUp("s", now, now + 60_000, 1))) }
    }

    @Test fun deletes_go_in_their_own_request() {
        val bodies = mutableListOf<String>()
        Sender({ bodies += it }, { now }).send("gadgetbridge", emptyList(), listOf("a", "a", "b"))
        assertEquals(listOf("""{"source":"gadgetbridge","delete":["a","b"]}"""), bodies)
        assertFalse(bodies.single().contains("upsert"))
    }

    @Test fun distance_and_active_energy_go_in_steps_shape_and_impossible_ones_stay_home() {
        val ok = AmountUp("xw-dist-1", Amount.DISTANCE, now - 60_000, now, 72.0)
        val kcal = AmountUp("xw-kcal-1", Amount.ACTIVE_ENERGY, now - 60_000, now, 4.0)
        val tooFar = AmountUp("xw-dist-2", Amount.DISTANCE, now - 60_000, now, 250_000.0)
        val tooLong = AmountUp("xw-kcal-2", Amount.ACTIVE_ENERGY, now - 2 * 86_400_000, now, 10.0)
        val backwards = AmountUp("xw-kcal-3", Amount.ACTIVE_ENERGY, now, now - 60_000, 10.0)
        assertEquals(listOf(ok, kcal), clean(listOf(ok, kcal, tooFar, tooLong, backwards), now))
        val json = Json.parseToJsonElement(payload("xrnfit-watch", listOf(ok, kcal))).jsonObject["upsert"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("distance", "active_energy"), json.map { it["kind"]!!.jsonPrimitive.content })
        assertEquals("72.0", json[0]["value"]!!.jsonPrimitive.content)
        assertEquals((now - 60_000).toString(), json[0]["start"]!!.jsonPrimitive.content)
    }

    @Test fun spo2_and_stress_go_as_samples_within_the_hubs_ranges() {
        val spo2 = ReadingsUp("o1", Reading.SPO2, listOf(now to 96L, now + 1 to 40L, now + 2 to 101L))
        val stress = ReadingsUp("s1", Reading.STRESS, listOf(now to 0L, now + 1 to 31L))
        val kept = clean(listOf(spo2, stress), now)
        assertEquals(listOf(listOf(now to 96L), listOf(now + 1 to 31L)), kept.map { (it as ReadingsUp).samples })
        val json = Json.parseToJsonElement(payload("xrnfit-watch", kept)).jsonObject["upsert"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("spo2", "stress"), json.map { it["kind"]!!.jsonPrimitive.content })
        assertEquals("[[$now,96]]", json[0]["samples"].toString())
    }

    @Test fun a_long_run_of_readings_is_cut_into_the_hubs_2000() {
        val many = ReadingsUp("s2", Reading.STRESS, (0 until 2500).map { now + it to 30L })
        assertEquals(listOf("s2", "s2:1"), clean(listOf(many), now + 3000).map { it.id })
    }
}
