package com.naufal.hawaweather

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class Current(val temp: Double, val code: Int, val feels: Double)

data class ForecastSummary(
    val current: Current,
    val maxRainProbNext3h: Int,
    val hasRainCodeNext3h: Boolean,
)

object Weather {
    fun isRainCode(code: Int): Boolean = code in 51..67 || code in 80..82 || code in 95..99
    /** WMO weather code -> emoji. */
    fun icon(code: Int): String = when (code) {
        0 -> "☀️"
        1 -> "🌤️"
        2, 3 -> "☁️"
        45, 48 -> "🌫️"
        51, 53, 55, 56, 57 -> "🌦️"
        61, 63, 65, 66, 67 -> "🌧️"
        71, 73, 75, 77 -> "❄️"
        80, 81, 82 -> "🌦️"
        85, 86 -> "🌨️"
        95, 96, 99 -> "⛈️"
        else -> "🌡️"
    }

    /** WMO weather code -> Indonesian condition name. */
    fun conditionName(code: Int): String = when (code) {
        0 -> "Cerah"
        1 -> "Cerah Berawan"
        2 -> "Umumnya berawan"
        3 -> "Mendung"
        45, 48 -> "Berkabut"
        51, 53, 55, 56, 57 -> "Gerimis"
        61, 63, 65 -> "Hujan"
        66, 67 -> "Hujan Dingin"
        71, 73, 75, 77 -> "Salju"
        80, 81, 82 -> "Hujan Ringan"
        85, 86 -> "Hujan Salju"
        95, 96, 99 -> "Badai Petir"
        else -> "Berawan"
    }

    /** Blocking fetch; call off the main thread. Returns null on any failure. */
    fun fetch(lat: Double, lon: Double): Current? = try {
        val url = URL(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,apparent_temperature,weather_code&timezone=auto"
        )
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 10000
            setRequestProperty("User-Agent", "HawaWeatherWidget/1.0 (Android; id.my.naufalputra.hawa)")
            setRequestProperty("Accept", "application/json")
        }
        if (conn.responseCode in 200..299) {
            conn.inputStream.bufferedReader().use { r ->
                val cur = JSONObject(r.readText()).getJSONObject("current")
                Current(
                    temp = cur.getDouble("temperature_2m"),
                    code = cur.getInt("weather_code"),
                    feels = cur.getDouble("apparent_temperature"),
                )
            }.also { conn.disconnect() }
        } else {
            conn.disconnect()
            null
        }
    } catch (e: Exception) {
        android.util.Log.e("HawaWeather", "fetch failed for lat=$lat, lon=$lon", e)
        null
    }

    /** Blocking fetch for current + next 3h rain probability; call off the main thread. */
    fun fetchForecast(lat: Double, lon: Double): ForecastSummary? = try {
        val url = URL(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,apparent_temperature,weather_code" +
                "&hourly=precipitation_probability,weather_code" +
                "&forecast_hours=4&timezone=auto"
        )
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 10000
            readTimeout = 10000
            setRequestProperty("User-Agent", "HawaWeatherWidget/1.0 (Android; id.my.naufalputra.hawa)")
            setRequestProperty("Accept", "application/json")
        }
        if (conn.responseCode in 200..299) {
            conn.inputStream.bufferedReader().use { r ->
                val root = JSONObject(r.readText())
                val cur = root.getJSONObject("current")
                val hourly = root.optJSONObject("hourly")
                val probs = hourly?.optJSONArray("precipitation_probability")
                val codes = hourly?.optJSONArray("weather_code")
                var maxProb = 0
                var rainCode = false
                if (probs != null) {
                    val count = minOf(probs.length(), 4)
                    for (i in 0 until count) {
                        val p = probs.optInt(i, 0)
                        if (p > maxProb) maxProb = p
                    }
                }
                if (codes != null) {
                    val count = minOf(codes.length(), 4)
                    for (i in 0 until count) {
                        if (isRainCode(codes.optInt(i, 0))) {
                            rainCode = true
                            break
                        }
                    }
                }
                ForecastSummary(
                    current = Current(
                        temp = cur.getDouble("temperature_2m"),
                        code = cur.getInt("weather_code"),
                        feels = cur.getDouble("apparent_temperature"),
                    ),
                    maxRainProbNext3h = maxProb,
                    hasRainCodeNext3h = rainCode,
                )
            }.also { conn.disconnect() }
        } else {
            conn.disconnect()
            null
        }
    } catch (e: Exception) {
        android.util.Log.e("HawaWeather", "fetchForecast failed for lat=$lat, lon=$lon", e)
        null
    }
}
