package com.xern.xrnfit.data

import android.content.Context
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A place to show the weather at, as the hub's place search gives it ([HubWeather.place]). */
@Serializable
data class WeatherPlace(val name: String, val lat: Double, val lon: Double, val area: String? = null, val country: String? = null)

/** The weather now; a figure Open-Meteo left out is null. [code] is the WMO code. */
@Serializable
data class WeatherNowDoc(
    val at: String? = null,
    val temp: Double? = null,
    val feels: Double? = null,
    val code: Int? = null,
    val day: Boolean? = null,
    val humidity: Int? = null,
    val windKmh: Double? = null,
    val windDir: Int? = null,
    val uv: Double? = null,
    val pressureHpa: Double? = null,
)

@Serializable
data class WeatherHourDoc(val at: String, val temp: Double? = null, val code: Int? = null, val rain: Int? = null, val windKmh: Double? = null, val windDir: Int? = null)

@Serializable
data class WeatherDayDoc(
    val day: String,
    val max: Double? = null,
    val min: Double? = null,
    val code: Int? = null,
    val rain: Int? = null,
    val uv: Double? = null,
    val sunrise: String? = null,
    val sunset: String? = null,
)

/** The hub's `/api/v1/weather`: the place picked (null before one is), now, 24 hours and 7 days. */
@Serializable
data class HubWeather(
    val place: WeatherPlace? = null,
    val fetched: String? = null,
    val now: WeatherNowDoc? = null,
    val hours: List<WeatherHourDoc> = emptyList(),
    val days: List<WeatherDayDoc> = emptyList(),
)

@Serializable
data class PlacesFound(val places: List<WeatherPlace>? = null)

@Serializable
private data class PlaceKept(val place: WeatherPlace? = null)

/** The hub this phone is signed in to; null when it isn't. */
fun hubOf(context: Context): Hub? = SessionStore(context).load()?.let { Hub(it.address, it.cookie, it.token) }

/** The weather at the place picked, from the hub. */
fun weatherFrom(hub: Hub): HubWeather = docJson.decodeFromString(HubWeather.serializer(), hub.get("api/v1/weather"))

/**
 * Places named like [words]; null when the hub can't reach its source. Cancelling the caller hangs
 * up at once ([Hub.fetch]), so a search for words since typed over doesn't hold a connection.
 */
suspend fun placesFrom(hub: Hub, words: String): List<WeatherPlace>? =
    docJson.decodeFromString(PlacesFound.serializer(), hub.fetch("api/v1/weather/places?q=" + URLEncoder.encode(words.trim(), "UTF-8"))).places

/** Keeps [place] as the weather's (null: none); gives the place the hub now keeps. */
fun pickPlace(hub: Hub, place: WeatherPlace?): WeatherPlace? {
    val body = buildJsonObject {
        if (place == null) {
            put("name", null as String?)
        } else {
            put("name", place.name)
            put("lat", place.lat)
            put("lon", place.lon)
        }
    }
    return docJson.decodeFromString(PlaceKept.serializer(), hub.post("api/weather/place", body.toString())).place
}

/**
 * The weather to keep the moment the hub keeps [place]: what was [held] while it is for that same
 * place, else the place alone, so the last place's weather never shows under the new one's name.
 */
fun weatherAt(held: HubWeather?, place: WeatherPlace?): HubWeather =
    if (held != null && held.place == place) held else HubWeather(place = place)

/**
 * Makes [place] (null: none) the weather's. [keep] asks the hub to keep it and gives the place the
 * hub now keeps; [save] then gets that at once ([weatherAt]), so the Watch page and the watch have
 * it without waiting for a forecast, and once more with the weather there when [fetch] brings it
 * ([keepWeather]). False, with nothing saved, when the hub didn't keep it; the weather not coming
 * leaves the place saved all the same, for the next hourly refresh to fill in.
 */
suspend fun choosePlace(
    place: WeatherPlace?,
    keep: suspend (WeatherPlace?) -> WeatherPlace?,
    fetch: suspend () -> HubWeather,
    load: () -> HubWeather?,
    save: (HubWeather) -> Unit,
): Boolean {
    val kept = try {
        keep(place)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return false
    }
    // A place asked for and none kept: the hub turned it down.
    if (place != null && kept == null) return false
    save(weatherAt(load(), kept))
    val fresh = try {
        fetch()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }
    if (fresh != null) save(keepWeather(load(), fresh))
    return true
}

/**
 * What to keep after the hub answered [fresh]: that, unless it is the same place with nothing in it
 * (the hub couldn't reach its source), when what was kept still serves.
 */
fun keepWeather(kept: HubWeather?, fresh: HubWeather): HubWeather {
    val empty = fresh.place != null && fresh.now == null && fresh.hours.isEmpty() && fresh.days.isEmpty()
    return if (empty && kept != null && kept.place == fresh.place) kept else fresh
}

/** The weather the hub last gave, kept for the watch, which sends it on whenever it connects. */
class WeatherStore(context: Context) {
    private val prefs = context.getSharedPreferences("weather", Context.MODE_PRIVATE)

    fun load(): HubWeather? = prefs.getString(KEY, null)?.let { runCatching { docJson.decodeFromString(HubWeather.serializer(), it) }.getOrNull() }

    fun save(weather: HubWeather) {
        prefs.edit().putString(KEY, docJson.encodeToString(HubWeather.serializer(), weather)).apply()
    }

    private companion object {
        const val KEY = "hub"
    }
}
