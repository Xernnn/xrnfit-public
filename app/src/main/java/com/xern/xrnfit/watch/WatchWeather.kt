package com.xern.xrnfit.watch

import com.xern.xrnfit.data.HubWeather
import com.xern.xrnfit.watch.proto.Commands
import java.time.Duration
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * xrnfit's step count for the day, as xrnfit's faces show it. A face reads only what the watch
 * holds, and the numbers in it the phone can set are the weather's; so the count goes with the
 * weather, as its air quality's figure (the faces' source 5031), and the faces show that rather than
 * the watch's own pedometer, which counts fewer (xrnfit takes the higher of the watch and the phone
 * for each quarter hour).
 */
object FaceSteps {
    /** Sent again after this long even when the same, so the watch never holds it as old. */
    const val REFRESH_MS = 30 * 60_000L

    /** The count as sent: whole steps, 0 for none (a new day), at most five digits. */
    fun of(steps: Double?): Int = steps?.takeIf { it.isFinite() && it > 0 }?.let { min(it, 99_999.0).roundToInt() } ?: 0
}

/** The weather as the watch takes it, from what the hub gave ([HubWeather]). */
object WatchWeather {
    /** The place the watch's weather is for before one is picked: the step count goes all the same. */
    const val NO_PLACE = "Steps"

    /** How long the hub's "now" stands for the weather now; past it, the hour's forecast does. */
    val NOW_LASTS: Duration = Duration.ofMinutes(90)

    const val HOURS = 23
    const val DAYS = 7

    /**
     * Open-Meteo's WMO code as the watch's own, which go up to 33: Gadgetbridge found a Xiaomi
     * watch crashes on a higher one, so anything else is "cloudy". Drizzle is light rain and hail a
     * thunderstorm, as Gadgetbridge has them.
     */
    fun condition(wmo: Int?): Int = when (wmo) {
        0 -> 0 // clear
        1, 2 -> 1 // cloudy (some cloud)
        3 -> 2 // overcast
        45, 48 -> 18 // mist
        51, 53, 55, 61 -> 7 // light rain
        63 -> 8 // moderate rain
        65, 82 -> 9 // heavy rain
        56, 57, 66, 67 -> 19 // freezing rain
        71, 77 -> 14 // light snow
        73 -> 15 // moderate snow
        75 -> 16 // heavy snow
        80, 81 -> 3 // shower
        85, 86 -> 13 // snow showers
        95, 96, 99 -> 4 // thunderstorm
        else -> 1
    }

    /** km/h on the Beaufort scale, as the watch shows wind. */
    fun beaufort(kmh: Double?): Int? {
        if (kmh == null || !kmh.isFinite() || kmh < 0) return null
        val tops = doubleArrayOf(1.0, 6.0, 12.0, 20.0, 29.0, 39.0, 50.0, 62.0, 75.0, 89.0, 103.0, 118.0)
        return tops.indexOfFirst { kmh < it }.let { if (it < 0) 12 else it }
    }

    /** The watch's key for a place, as Gadgetbridge makes it from the name. */
    fun placeCode(name: String): String = "accu:" + Math.floorMod(name.hashCode(), 1_000_000)

    private fun time(text: String?): OffsetDateTime? = text?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }

    private fun whole(value: Double?): Int? = value?.takeIf { it.isFinite() }?.roundToInt()

    /** The weather to send at [at], with [steps]: the hub's "now" while recent, else the hour's forecast. */
    fun now(w: HubWeather?, at: ZonedDateTime, steps: Int): Commands.WeatherNow {
        val moment = at.toOffsetDateTime()
        val now = w?.now?.takeIf { n -> time(n.at)?.let { abs(Duration.between(it, moment).toMinutes()) <= NOW_LASTS.toMinutes() } == true }
        if (now != null && (now.temp != null || now.code != null)) {
            return Commands.WeatherNow(
                condition = condition(now.code), degrees = whole(now.temp), humidity = now.humidity?.coerceIn(0, 100),
                wind = beaufort(now.windKmh), windFrom = now.windDir?.let { Math.floorMod(it, 360) } ?: 0,
                uv = whole(now.uv)?.coerceAtLeast(0), pressureHpa = now.pressureHpa?.toFloat()?.takeIf { it.isFinite() && it > 0 }, steps = steps,
            )
        }
        val hour = w?.hours?.firstOrNull { h -> time(h.at)?.let { !moment.isBefore(it) && moment.isBefore(it.plusHours(1)) } == true }
        if (hour != null && (hour.temp != null || hour.code != null)) {
            return Commands.WeatherNow(
                condition = condition(hour.code), degrees = whole(hour.temp), wind = beaufort(hour.windKmh),
                windFrom = hour.windDir?.let { Math.floorMod(it, 360) } ?: 0, steps = steps,
            )
        }
        val today = w?.days?.firstOrNull { it.day == at.toLocalDate().toString() }
        return Commands.WeatherNow(condition = today?.let { condition(it.code) } ?: 0, steps = steps)
    }

    /** Today and the days after it, at most [DAYS]; a day without its high and low is left out. */
    fun days(w: HubWeather?, today: LocalDate): List<Commands.WeatherDay> =
        w?.days.orEmpty().filter { d -> runCatching { !LocalDate.parse(d.day).isBefore(today) }.getOrDefault(false) }
            .mapNotNull { d ->
                val high = whole(d.max) ?: return@mapNotNull null
                val low = whole(d.min) ?: return@mapNotNull null
                Commands.WeatherDay(
                    condition(d.code), high, low,
                    time(d.sunrise)?.let { Commands.published(it.toZonedDateTime()) } ?: "",
                    time(d.sunset)?.let { Commands.published(it.toZonedDateTime()) } ?: "",
                )
            }.take(DAYS)

    /** The hours from this one, at most [HOURS]; an hour already over, or without a temperature, is left out. */
    fun hours(w: HubWeather?, at: ZonedDateTime): List<Commands.WeatherHour> {
        val moment = at.toOffsetDateTime()
        return w?.hours.orEmpty().mapNotNull { h ->
            val start = time(h.at) ?: return@mapNotNull null
            if (!start.plusHours(1).isAfter(moment)) return@mapNotNull null
            val degrees = whole(h.temp) ?: return@mapNotNull null
            Commands.WeatherHour(condition(h.code), degrees, beaufort(h.windKmh) ?: 0, h.windDir?.let { Math.floorMod(it, 360) } ?: 0)
        }.take(HOURS)
    }

    /** What the watch should have at [at]: its place, the weather now with [steps], and the forecast. */
    fun plan(w: HubWeather?, at: ZonedDateTime, steps: Int): Plan {
        val name = w?.place?.name?.takeIf { it.isNotBlank() } ?: NO_PLACE
        val days = days(w?.takeIf { it.place != null }, at.toLocalDate())
        val hours = hours(w?.takeIf { it.place != null }, at)
        return Plan(
            code = placeCode(name), name = name, now = now(w?.takeIf { it.place != null }, at, steps), days = days, hours = hours,
            // The forecast goes again when the hub gave a new one, or the day moved on.
            forecast = if (days.isEmpty() && hours.isEmpty()) null else "${w?.fetched}|$name|${at.toLocalDate()}|${hours.firstOrNull()}",
        )
    }

    data class Plan(
        val code: String,
        val name: String,
        val now: Commands.WeatherNow,
        val days: List<Commands.WeatherDay>,
        val hours: List<Commands.WeatherHour>,
        /** Which forecast this is, so the same one goes only once a link; null when there is none. */
        val forecast: String?,
    )
}

/**
 * What of the weather went to the watch over which link. A new link gets everything: Celsius, the
 * place, now, the forecast. Then the place goes when it changed, now when it changed or has aged
 * ([FaceSteps.REFRESH_MS]), and the forecast when it is another.
 */
class WeatherSent {
    private var link: Any? = null
    private var code: String? = null
    private var now: Commands.WeatherNow? = null
    private var nowAtMs = 0L
    private var forecast: String? = null

    data class Due(val celsius: Boolean, val place: Boolean, val now: Boolean, val forecast: Boolean) {
        val any get() = celsius || place || now || forecast
    }

    fun due(on: Any, plan: WatchWeather.Plan, nowMs: Long, everything: Boolean = false): Due {
        val fresh = on !== link || everything
        return Due(
            celsius = fresh,
            place = fresh || plan.code != code,
            now = fresh || plan.code != code || plan.now != now || nowMs - nowAtMs >= FaceSteps.REFRESH_MS,
            forecast = plan.forecast != null && (fresh || plan.code != code || plan.forecast != forecast),
        )
    }

    fun sent(on: Any, plan: WatchWeather.Plan, nowMs: Long, due: Due) {
        link = on
        code = plan.code
        if (due.now) {
            now = plan.now
            nowAtMs = nowMs
        }
        if (due.forecast) forecast = plan.forecast
    }
}
