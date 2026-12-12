package com.aicodeplace.earthview.core

import org.json.JSONObject
import java.net.URLEncoder
import java.time.LocalDate
import java.time.LocalDateTime

/*
 * Open-Meteo: free weather forecasts (from national weather services' models, which are fed by
 * satellite data) and a free place-name search. No key, for non-commercial use.
 */

data class CurrentWeather(
    val time: LocalDateTime,
    val tempC: Double,
    val feelsC: Double,
    val humidity: Int,
    val precipMm: Double,
    val cloudPct: Int,
    val windKmh: Double,
    val windDir: Int,
    val gustKmh: Double,
    val pressureHpa: Double,
    val code: Int,
    val isDay: Boolean,
)

data class HourWeather(val time: LocalDateTime, val tempC: Double, val precipProb: Int, val code: Int, val cloudPct: Int)

data class DayWeather(
    val date: LocalDate,
    val code: Int,
    val maxC: Double,
    val minC: Double,
    val precipMm: Double,
    val precipProb: Int,
    val windMaxKmh: Double,
    val sunrise: String,
    val sunset: String,
)

data class Forecast(val timezone: String, val current: CurrentWeather, val hours: List<HourWeather>, val days: List<DayWeather>)

data class GeoResult(val name: String, val region: String, val country: String, val lat: Double, val lon: Double) {
    val label: String get() = listOf(name, region, country).filter { it.isNotBlank() }.distinct().joinToString(", ")
}

object OpenMeteo {
    fun forecastUrl(lat: Double, lon: Double): String =
        "https://api.open-meteo.com/v1/forecast?latitude=${num(lat)}&longitude=${num(lon)}" +
            "&current=temperature_2m,apparent_temperature,relative_humidity_2m,precipitation,cloud_cover," +
            "wind_speed_10m,wind_direction_10m,wind_gusts_10m,pressure_msl,weather_code,is_day" +
            "&hourly=temperature_2m,precipitation_probability,weather_code,cloud_cover" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum," +
            "precipitation_probability_max,wind_speed_10m_max,sunrise,sunset" +
            "&timezone=auto&forecast_days=7"

    fun searchUrl(name: String, language: String = "en"): String =
        "https://geocoding-api.open-meteo.com/v1/search?name=${URLEncoder.encode(name, "UTF-8")}" +
            "&count=10&language=$language&format=json"

    fun forecast(lat: Double, lon: Double): Forecast = parseForecast(Http.getText(forecastUrl(lat, lon)))

    fun search(name: String, language: String = "en"): List<GeoResult> = parseSearch(Http.getText(searchUrl(name, language)))

    fun parseForecast(json: String): Forecast {
        val o = JSONObject(json)
        val c = o.getJSONObject("current")
        val current = CurrentWeather(
            time = LocalDateTime.parse(c.getString("time")),
            tempC = c.optDouble("temperature_2m"),
            feelsC = c.optDouble("apparent_temperature"),
            humidity = c.optInt("relative_humidity_2m"),
            precipMm = c.optDouble("precipitation", 0.0),
            cloudPct = c.optInt("cloud_cover"),
            windKmh = c.optDouble("wind_speed_10m"),
            windDir = c.optInt("wind_direction_10m"),
            gustKmh = c.optDouble("wind_gusts_10m"),
            pressureHpa = c.optDouble("pressure_msl"),
            code = c.optInt("weather_code"),
            isDay = c.optInt("is_day", 1) == 1,
        )
        val h = o.getJSONObject("hourly")
        val ht = h.getJSONArray("time")
        val hours = (0 until ht.length()).map { i ->
            HourWeather(
                LocalDateTime.parse(ht.getString(i)),
                h.getJSONArray("temperature_2m").optDouble(i),
                h.getJSONArray("precipitation_probability").optInt(i),
                h.getJSONArray("weather_code").optInt(i),
                h.getJSONArray("cloud_cover").optInt(i),
            )
        }.filter { !it.time.isBefore(current.time.withMinute(0)) }.take(24)
        val d = o.getJSONObject("daily")
        val dt = d.getJSONArray("time")
        val days = (0 until dt.length()).map { i ->
            DayWeather(
                LocalDate.parse(dt.getString(i)),
                d.getJSONArray("weather_code").optInt(i),
                d.getJSONArray("temperature_2m_max").optDouble(i),
                d.getJSONArray("temperature_2m_min").optDouble(i),
                d.getJSONArray("precipitation_sum").optDouble(i, 0.0),
                d.getJSONArray("precipitation_probability_max").optInt(i),
                d.getJSONArray("wind_speed_10m_max").optDouble(i),
                d.getJSONArray("sunrise").optString(i).takeLast(5),
                d.getJSONArray("sunset").optString(i).takeLast(5),
            )
        }
        return Forecast(o.optString("timezone"), current, hours, days)
    }

    fun parseSearch(json: String): List<GeoResult> {
        val a = JSONObject(json).optJSONArray("results") ?: return emptyList()
        return (0 until a.length()).map { i ->
            val r = a.getJSONObject(i)
            GeoResult(r.getString("name"), r.optString("admin1"), r.optString("country"), r.getDouble("latitude"), r.getDouble("longitude"))
        }
    }
}

/** WMO weather codes, as Open-Meteo returns them. */
object WeatherCode {
    fun text(code: Int): String = when (code) {
        0 -> "Clear sky"
        1 -> "Mainly clear"
        2 -> "Partly cloudy"
        3 -> "Overcast"
        45, 48 -> "Fog"
        51, 53, 55 -> "Drizzle"
        56, 57 -> "Freezing drizzle"
        61 -> "Light rain"
        63 -> "Rain"
        65 -> "Heavy rain"
        66, 67 -> "Freezing rain"
        71 -> "Light snow"
        73 -> "Snow"
        75 -> "Heavy snow"
        77 -> "Snow grains"
        80, 81 -> "Rain showers"
        82 -> "Violent rain showers"
        85, 86 -> "Snow showers"
        95 -> "Thunderstorm"
        96, 99 -> "Thunderstorm with hail"
        else -> "Unknown"
    }

    fun emoji(code: Int, day: Boolean = true): String = when (code) {
        0 -> if (day) "☀️" else "🌙"
        1 -> if (day) "🌤️" else "🌙"
        2 -> "⛅"
        3 -> "☁️"
        45, 48 -> "🌫️"
        51, 53, 55, 56, 57 -> "🌦️"
        61, 63, 65, 66, 67, 80, 81, 82 -> "🌧️"
        71, 73, 75, 77, 85, 86 -> "🌨️"
        95, 96, 99 -> "⛈️"
        else -> "🌡️"
    }

    fun compass(deg: Int): String =
        listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")[(((deg % 360) + 360) % 360 + 22) / 45 % 8]
}
