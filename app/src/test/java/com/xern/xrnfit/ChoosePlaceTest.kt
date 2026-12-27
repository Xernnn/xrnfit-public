package com.xern.xrnfit

import com.xern.xrnfit.data.HubWeather
import com.xern.xrnfit.data.WeatherDayDoc
import com.xern.xrnfit.data.WeatherNowDoc
import com.xern.xrnfit.data.WeatherPlace
import com.xern.xrnfit.data.choosePlace
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Picking the weather's place: what the phone keeps, and when, for the Watch page and the watch. */
class ChoosePlaceTest {
    private val oldTown = WeatherPlace("Oldtown", -34.0, 150.0, "New South Wales", "Australia")
    private val testville = WeatherPlace("Testville", -33.0, 151.0, "New South Wales", "Australia")
    private val oldWeather = HubWeather(oldTown, "2026-03-09T08:00", WeatherNowDoc(temp = 21.0, code = 1))
    private val newWeather = HubWeather(testville, "2026-03-09T09:00", WeatherNowDoc(temp = 17.0, code = 3))

    /** The phone's copy, as [com.xern.xrnfit.data.WeatherStore] keeps it, with every save in order. */
    private class Kept(var weather: HubWeather?) {
        val saves = mutableListOf<HubWeather>()
        fun save(w: HubWeather) {
            weather = w
            saves += w
        }
    }

    @Test fun the_place_is_kept_before_its_weather_comes_without_the_last_places_weather() = runBlocking {
        val kept = Kept(oldWeather)
        var keptWhenFetched: HubWeather? = null
        val ok = choosePlace(testville, keep = { it }, fetch = { keptWhenFetched = kept.weather; newWeather }, load = { kept.weather }, save = kept::save)
        assertTrue(ok)
        assertEquals(HubWeather(place = testville), keptWhenFetched)
        assertEquals(listOf(HubWeather(place = testville), newWeather), kept.saves)
    }

    @Test fun a_hub_that_cant_be_reached_keeps_nothing() = runBlocking {
        val kept = Kept(oldWeather)
        var fetched = false
        val ok = choosePlace(testville, keep = { throw IOException("no route") }, fetch = { fetched = true; newWeather }, load = { kept.weather }, save = kept::save)
        assertFalse(ok)
        assertFalse(fetched)
        assertEquals(oldWeather, kept.weather)
        assertTrue(kept.saves.isEmpty())
    }

    @Test fun a_place_the_hub_turns_down_keeps_nothing() = runBlocking {
        val kept = Kept(oldWeather)
        val ok = choosePlace(testville, keep = { null }, fetch = { newWeather }, load = { kept.weather }, save = kept::save)
        assertFalse(ok)
        assertEquals(oldWeather, kept.weather)
    }

    @Test fun weather_that_doesnt_come_leaves_the_place_kept() = runBlocking {
        val kept = Kept(oldWeather)
        val ok = choosePlace(testville, keep = { it }, fetch = { throw IOException("timed out") }, load = { kept.weather }, save = kept::save)
        assertTrue(ok)
        assertEquals(HubWeather(place = testville), kept.weather)
    }

    @Test fun off_keeps_no_place_and_no_weather() = runBlocking {
        val kept = Kept(oldWeather)
        val ok = choosePlace(null, keep = { it }, fetch = { HubWeather() }, load = { kept.weather }, save = kept::save)
        assertTrue(ok)
        assertNull(kept.weather?.place)
        assertNull(kept.weather?.now)
    }

    @Test fun the_same_place_again_keeps_its_weather_while_the_next_comes() = runBlocking {
        val kept = Kept(oldWeather)
        val ok = choosePlace(oldTown, keep = { it }, fetch = { throw IOException("timed out") }, load = { kept.weather }, save = kept::save)
        assertTrue(ok)
        assertEquals(oldWeather, kept.weather)
    }

    @Test fun the_place_is_kept_as_the_hub_names_it() = runBlocking {
        val kept = Kept(null)
        val named = testville.copy(name = "Testville Centre")
        choosePlace(testville, keep = { named }, fetch = { throw IOException("timed out") }, load = { kept.weather }, save = kept::save)
        assertEquals(named, kept.weather?.place)
    }

    @Test fun an_empty_answer_for_the_new_place_doesnt_wipe_what_was_kept_for_it() = runBlocking {
        val kept = Kept(newWeather.copy(days = listOf(WeatherDayDoc(day = "2026-03-09", max = 24.0, min = 12.0))))
        val before = kept.weather
        choosePlace(testville, keep = { it }, fetch = { HubWeather(place = testville) }, load = { kept.weather }, save = kept::save)
        assertEquals(before, kept.weather)
    }
}
