package com.xern.xrnfit.watch

import com.xern.xrnfit.data.HubWeather
import com.xern.xrnfit.data.WeatherDayDoc
import com.xern.xrnfit.data.WeatherHourDoc
import com.xern.xrnfit.data.WeatherNowDoc
import com.xern.xrnfit.data.WeatherPlace
import com.xern.xrnfit.data.docJson
import com.xern.xrnfit.data.keepWeather
import com.xern.xrnfit.watch.proto.Commands
import com.xern.xrnfit.watch.proto.Pr
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime

private fun ByteArray.hex(): String = joinToString("") { "%02X".format(it) }

private val AT = ZonedDateTime.of(2026, 12, 16, 9, 41, 0, 0, ZoneOffset.ofHours(11))
private val PLACE = WeatherPlace("Testville", 10.12, 20.46)

/** A made-up answer from the hub, for 16 December at +11:00. */
private fun hubWeather(nowAt: String = "2026-12-16T09:30:00+11:00", fetched: String = "2026-12-16T09:35:00+11:00") = HubWeather(
    place = PLACE,
    fetched = fetched,
    now = WeatherNowDoc(nowAt, temp = 23.6, feels = 25.0, code = 2, day = true, humidity = 61, windKmh = 14.4, windDir = 135, uv = 7.85, pressureHpa = 1012.3),
    hours = (0 until 30).map { i ->
        WeatherHourDoc("2026-12-${16 + (8 + i) / 24}T%02d:00:00+11:00".format((8 + i) % 24), temp = 20.0 + i % 5, code = if (i % 2 == 0) 61 else 3, windKmh = 9.5, windDir = 200)
    },
    days = listOf(
        WeatherDayDoc("2026-12-15", 30.0, 18.0, 0),
        WeatherDayDoc("2026-12-16", 28.6, 17.2, 80, sunrise = "2026-12-16T05:41:00+11:00", sunset = "2026-12-16T20:03:00+11:00"),
        WeatherDayDoc("2026-12-17", null, 15.0, 3),
    ) + (18..25).map { WeatherDayDoc("2026-12-$it", 25.0, 15.0, 61) },
)

/**
 * The weather to the watch, with xrnfit's step count for its faces. Every byte string was made by
 * protoc from Gadgetbridge's wear_weather.proto (`protoc --encode=xiaomi.Command`), for the messages
 * its XiaomiWeatherService sends, with made-up places and figures.
 */
class WatchWeatherTest {
    @Test fun now_goes_out_as_gadgetbridge_sends_it_with_the_steps_as_the_air_quality() {
        val now = Commands.WeatherNow(condition = 1, degrees = 24, humidity = 61, wind = 3, windFrom = 135, uv = 8, pressureHpa = 1012.3f, steps = 16400)
        assertEquals(
            "080A1000626D0A6B0A340A19323032362D31322D31365430393A34313A30302B31313A303012001A095465737476696C6C652208616363753A313233280110011A070A03E28483103022050A0125107A2A070A03313335100632040A0010103A0B0A05537465707310A0800242004D00B7C547",
            Commands.weatherNow("accu:123", "Testville", AT, now).hex(),
        )
        // No place yet: the steps alone, published in UTC with its "Z".
        assertEquals(
            "080A100062410A3F0A2E0A14323032362D31322D31375430303A30303A30305A12001A055374657073220B616363753A323038363437280110003A090A05537465707310004200",
            Commands.weatherNow(WatchWeather.placeCode("Steps"), "Steps", ZonedDateTime.of(2026, 12, 17, 0, 0, 0, 500, ZoneOffset.UTC), Commands.WeatherNow(0)).hex(),
        )
    }

    @Test fun the_days_hours_and_places_go_out_as_gadgetbridge_sends_them() {
        val days = listOf(
            Commands.WeatherDay(3, 29, 17, "2026-12-16T05:41:00+11:00", "2026-12-16T20:03:00+11:00"),
            Commands.WeatherDay(7, 22, -2),
        )
        assertEquals(
            "080A100162B90112B6010A340A19323032362D31322D31365430393A34313A30302B31313A303012001A095465737476696C6C652208616363753A3132332801127E0A560A0B0A07556E6B6E6F776E10001204080610061A04083A10222203E284832A360A19323032362D31322D31365430353A34313A30302B31313A30301219323032362D31322D31365432303A30333A30302B31313A30300A240A0B0A07556E6B6E6F776E10001204080E100E1A04082C10032203E284832A040A001200",
            Commands.weatherDays("accu:123", "Testville", AT, days).hex(),
        )
        assertEquals(
            "080A1002628B011288010A340A19323032362D31322D31365430393A34313A30302B31313A303012001A095465737476696C6C652208616363753A313233280112500A270A0B0A07556E6B6E6F776E10001204080010021A04080010302203E2848332070A0332303010040A250A0B0A07556E6B6E6F776E10001204080010121A04080010052203E2848332050A01301000",
            Commands.weatherHours("accu:123", "Testville", AT, listOf(Commands.WeatherHour(1, 24, 2, 200), Commands.WeatherHour(9, -3, 0, 0))).hex(),
        )
        assertEquals("080A1006621922170A150A08616363753A31323312095465737476696C6C65", Commands.weatherPlaces("accu:123", "Testville").hex())
        assertEquals("080A100762172A150A08616363753A31323312095465737476696C6C65", Commands.weatherPlace("accu:123", "Testville").hex())
        assertEquals("080A100A620432020801", Commands.weatherCelsius().hex())
    }

    @Test fun the_count_reads_back_whole_from_the_air_quality() {
        val c = Pr(Commands.weatherNow("accu:1", "Steps", AT, Commands.WeatherNow(0, degrees = 21, steps = 30600)))
        val current = c.msg(12)!!.msg(1)!!
        assertEquals(30600, current.msg(7)!!.sint(2))
        assertEquals(21, current.msg(3)!!.sint(2))
    }

    @Test fun the_count_is_whole_steps_and_none_is_zero() {
        assertEquals(0, FaceSteps.of(null))
        assertEquals(0, FaceSteps.of(-3.0))
        assertEquals(0, FaceSteps.of(Double.NaN))
        assertEquals(16400, FaceSteps.of(16399.6))
        assertEquals(99_999, FaceSteps.of(250_000.0))
    }

    @Test fun every_wmo_code_becomes_one_the_watch_has() {
        // Gadgetbridge: a Xiaomi watch crashes showing a condition above 33.
        (-1..200).forEach { assertTrue("$it", WatchWeather.condition(it) in 0..33) }
        assertEquals(1, WatchWeather.condition(null))
        val cases = mapOf(0 to 0, 1 to 1, 2 to 1, 3 to 2, 45 to 18, 51 to 7, 57 to 19, 61 to 7, 63 to 8, 65 to 9, 67 to 19,
            71 to 14, 73 to 15, 75 to 16, 77 to 14, 80 to 3, 81 to 3, 82 to 9, 85 to 13, 95 to 4, 99 to 4)
        cases.forEach { (wmo, watch) -> assertEquals("$wmo", watch, WatchWeather.condition(wmo)) }
    }

    @Test fun wind_is_on_the_beaufort_scale() {
        assertNull(WatchWeather.beaufort(null))
        assertNull(WatchWeather.beaufort(Double.NaN))
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 12),
            listOf(0.5, 1.0, 11.9, 12.0, 28.9, 38.0, 49.0, 61.0, 74.0, 88.0, 102.0, 117.0, 118.0, 300.0).map { WatchWeather.beaufort(it) })
    }

    @Test fun now_is_the_hubs_while_recent_then_the_hours_then_the_days_condition() {
        val recent = WatchWeather.now(hubWeather(), AT, 5000)
        assertEquals(Commands.WeatherNow(1, 24, 61, 3, 135, 8, 1012.3f, 5000), recent)
        // Two hours on, the hub's "now" is old: the 11:00 hour's forecast stands for it.
        val later = WatchWeather.now(hubWeather(), AT.plusHours(2), 6000)
        assertEquals(Commands.WeatherNow(condition = 2, degrees = 23, wind = 2, windFrom = 200, steps = 6000), later)
        // Past the last hour, the day's condition alone.
        val days = WatchWeather.now(hubWeather().copy(now = null, hours = emptyList()), AT, 7000)
        assertEquals(Commands.WeatherNow(condition = 3, steps = 7000), days)
        assertEquals(Commands.WeatherNow(condition = 0, steps = 8000), WatchWeather.now(null, AT, 8000))
    }

    @Test fun the_forecast_is_from_today_and_this_hour_and_skips_what_it_cant_show() {
        val days = WatchWeather.days(hubWeather(), LocalDate.of(2026, 12, 16))
        assertEquals(WatchWeather.DAYS, days.size)
        assertEquals(Commands.WeatherDay(3, 29, 17, "2026-12-16T05:41:00+11:00", "2026-12-16T20:03:00+11:00"), days[0])
        assertEquals(Commands.WeatherDay(7, 25, 15), days[1]) // the 17th, without its high, is left out
        val hours = WatchWeather.hours(hubWeather(), AT)
        assertEquals(WatchWeather.HOURS, hours.size)
        assertEquals(Commands.WeatherHour(2, 21, 2, 200), hours[0]) // 09:00, the hour now
        assertEquals(Commands.WeatherHour(7, 22, 2, 200), hours[1])
        assertTrue(WatchWeather.hours(hubWeather(), AT.plusDays(3)).isEmpty())
    }

    @Test fun no_place_is_the_steps_alone_and_a_place_keeps_its_own_key() {
        val bare = WatchWeather.plan(null, AT, 100)
        assertEquals("Steps", bare.name)
        assertEquals("accu:208647", bare.code)
        assertNull(bare.forecast)
        val placeless = WatchWeather.plan(HubWeather(place = null), AT, 100)
        assertEquals(bare, placeless)
        val plan = WatchWeather.plan(hubWeather(), AT, 100)
        assertEquals("Testville", plan.name)
        assertEquals("accu:765664", plan.code)
        assertEquals(7, plan.days.size)
    }

    @Test fun a_new_link_gets_everything_then_only_what_changed() {
        val sent = WeatherSent()
        val a = Any()
        val plan = WatchWeather.plan(hubWeather(), AT, 100)
        val first = sent.due(a, plan, 0)
        assertEquals(WeatherSent.Due(celsius = true, place = true, now = true, forecast = true), first)
        sent.sent(a, plan, 0, first)
        assertFalse(sent.due(a, plan, FaceSteps.REFRESH_MS - 1).any)
        // The count moved: now alone.
        assertEquals(WeatherSent.Due(false, false, true, false), sent.due(a, plan.copy(now = plan.now.copy(steps = 101)), 1))
        // Aged: now again, the same.
        assertEquals(WeatherSent.Due(false, false, true, false), sent.due(a, plan, FaceSteps.REFRESH_MS))
        // The hub gave a new forecast: the forecast alone.
        val newer = WatchWeather.plan(hubWeather(fetched = "2026-12-16T10:35:00+11:00"), AT, 100)
        assertEquals(WeatherSent.Due(false, false, false, true), sent.due(a, newer, 1))
        // Another place: all of it but Celsius.
        val moved = WatchWeather.plan(hubWeather().copy(place = WeatherPlace("Elsewhere", 1.0, 2.0)), AT, 100)
        assertEquals(WeatherSent.Due(false, true, true, true), sent.due(a, moved, 1))
        // The watch asked, or a new link: everything.
        assertEquals(first, sent.due(a, plan, 1, everything = true))
        assertEquals(first, sent.due(Any(), plan, 1))
    }

    @Test fun an_empty_answer_doesnt_replace_a_forecast_for_the_same_place() {
        val kept = hubWeather()
        val empty = HubWeather(place = PLACE)
        assertSame(kept, keepWeather(kept, empty))
        val elsewhere = HubWeather(place = WeatherPlace("Elsewhere", 1.0, 2.0))
        assertSame(elsewhere, keepWeather(kept, elsewhere))
        val none = HubWeather(place = null)
        assertSame(none, keepWeather(kept, none))
        assertSame(empty, keepWeather(null, empty))
    }

    @Test fun the_hubs_answer_reads_as_it_writes_it() {
        // As tests/test_weather.py in xrnhub has the hub answer, trimmed.
        val text = """{"place": {"name": "Testville", "lat": 10.12, "lon": 20.46}, "fetched": "2027-01-15T19:00:00+11:00",
            "timezone": "Etc/GMT-11", "source": "Open-Meteo",
            "now": {"at": "2027-01-15T19:00:00+11:00", "temp": 24.6, "feels": 26.1, "code": 2, "day": true, "humidity": 61,
                    "windKmh": 14.4, "windDir": 135, "uv": 7.85, "pressureHpa": 1012.3},
            "hours": [{"at": "2027-01-15T18:30:00+11:00", "temp": 20.0, "code": 61, "rain": 0, "windKmh": 9.5, "windDir": 200}],
            "days": [{"day": "2027-01-15", "max": 28.5, "min": 17.25, "code": 80, "rain": 55, "uv": 9.1,
                      "sunrise": "2027-01-15T05:01:00+11:00", "sunset": "2027-01-15T20:00:00+11:00"}]}"""
        val w = docJson.decodeFromString(HubWeather.serializer(), text)
        assertEquals(PLACE, w.place)
        assertEquals(WeatherNowDoc("2027-01-15T19:00:00+11:00", 24.6, 26.1, 2, true, 61, 14.4, 135, 7.85, 1012.3), w.now)
        assertEquals(WeatherHourDoc("2027-01-15T18:30:00+11:00", 20.0, 61, 0, 9.5, 200), w.hours.single())
        assertEquals(WeatherDayDoc("2027-01-15", 28.5, 17.25, 80, 55, 9.1, "2027-01-15T05:01:00+11:00", "2027-01-15T20:00:00+11:00"), w.days.single())
        assertEquals(HubWeather(), docJson.decodeFromString(HubWeather.serializer(), """{"place": null}"""))
    }
}
