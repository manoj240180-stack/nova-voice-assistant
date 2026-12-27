package com.example.nova

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

// Free weather from Open-Meteo (no API key needed)
object Weather {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    private fun get(url: String): JSONObject {
        val req = Request.Builder().url(url).build()
        client.newCall(req).execute().use { return JSONObject(it.body!!.string()) }
    }

    private fun describe(code: Int): String = when (code) {
        0 -> "clear sky"
        1 -> "mostly clear"
        2 -> "partly cloudy"
        3 -> "overcast"
        45, 48 -> "foggy"
        51, 53, 55 -> "drizzle"
        56, 57 -> "freezing drizzle"
        61 -> "light rain"
        63 -> "rain"
        65 -> "heavy rain"
        66, 67 -> "freezing rain"
        71, 73, 75, 77 -> "snow"
        80, 81 -> "rain showers"
        82 -> "heavy rain showers"
        85, 86 -> "snow showers"
        95 -> "a thunderstorm"
        96, 99 -> "a thunderstorm with hail"
        else -> "mixed weather"
    }

    // Runs on a background thread (called from Brain)
    fun report(city: String, tomorrow: Boolean): String {
        return try {
            val geo = get(
                "https://geocoding-api.open-meteo.com/v1/search?name=" +
                        URLEncoder.encode(city, "UTF-8") + "&count=1&language=en&format=json"
            )
            val place = geo.optJSONArray("results")?.optJSONObject(0)
                ?: return "I couldn't find a place called $city."
            val name = place.optString("name", city)
            val lat = place.getDouble("latitude")
            val lon = place.getDouble("longitude")

            val w = get(
                "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                        "&current=temperature_2m,apparent_temperature,relative_humidity_2m,weather_code,wind_speed_10m" +
                        "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                        "&timezone=auto&forecast_days=2"
            )

            val daily = w.getJSONObject("daily")
            val day = if (tomorrow) 1 else 0
            val hi = daily.getJSONArray("temperature_2m_max").getDouble(day).roundToInt()
            val lo = daily.getJSONArray("temperature_2m_min").getDouble(day).roundToInt()
            val rain = daily.getJSONArray("precipitation_probability_max").optInt(day, 0)
            val dayCode = daily.getJSONArray("weather_code").getInt(day)

            if (tomorrow) {
                "Tomorrow in $name: ${describe(dayCode)}, between $lo and $hi degrees Celsius, " +
                        "with about $rain percent chance of rain."
            } else {
                val cur = w.getJSONObject("current")
                val now = cur.getDouble("temperature_2m").roundToInt()
                val feels = cur.getDouble("apparent_temperature").roundToInt()
                val humidity = cur.getInt("relative_humidity_2m")
                val code = cur.getInt("weather_code")
                "Right now in $name it is $now degrees Celsius with ${describe(code)}, " +
                        "feeling like $feels. Humidity is $humidity percent. " +
                        "Today's high is $hi and the low is $lo, with about $rain percent chance of rain."
            }
        } catch (e: Exception) {
            android.util.Log.e("NovaWeather", "Weather failed", e)
            "I couldn't get the weather right now."
        }
    }
}