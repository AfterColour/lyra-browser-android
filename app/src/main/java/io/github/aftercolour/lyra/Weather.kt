package io.github.aftercolour.lyra

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.text.util.LocalePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToInt

private const val FRESH = 30 * 60_000L

/** A place that the weather can be shown for. [area] is where it lies. */
data class City(val name: String, val area: String, val latitude: Double, val longitude: Double) {
    fun write(): String = listOf(name, area, latitude, longitude).joinToString("\n")

    companion object {
        fun read(text: String): City? {
            val (name, area, latitude, longitude) = text.split("\n").takeIf { it.size == 4 } ?: return null
            return City(name, area, latitude.toDoubleOrNull() ?: return null, longitude.toDoubleOrNull() ?: return null)
        }
    }
}

/** The weather of a day, or of now. The temperatures are in degrees Celsius, the date as "2026-12-30". */
class Sky(val code: Int, val high: Double, val low: Double, val date: String = "", val isNight: Boolean = false)

class Forecast(val now: Sky, val days: List<Sky>)

/** The weather on the start page, from Open-Meteo.com, which gets the coordinates of the city and nothing of the user. */
class Weather(private val settings: Settings) {
    var forecast by mutableStateOf(read(settings.weatherData))
        private set
    /** The last try has brought nothing, and there is nothing older either. */
    var failed by mutableStateOf(false)
        private set
    private var isLoading = false

    var city: City?
        get() = City.read(settings.weatherCity)
        set(city) {
            settings.weatherCity = city?.write().orEmpty()
            settings.weatherData = ""
            settings.weatherAt = 0
            forecast = null
            failed = false
        }

    /** Loads the weather if what there is has become old. */
    suspend fun refresh() {
        val city = city ?: return
        // The clock can have been set back.
        val age = System.currentTimeMillis() - settings.weatherAt
        if (isLoading || forecast != null && age in 0..FRESH) return
        isLoading = true
        try {
            val text = load("https://api.open-meteo.com/v1/forecast?latitude=${city.latitude}&longitude=${city.longitude}" +
                "&current=temperature_2m,weather_code,is_day&daily=weather_code,temperature_2m_max,temperature_2m_min&timezone=auto&forecast_days=6")
            val new = text?.let(::read)
            if (city != this.city) return
            failed = new == null && forecast == null
            if (new == null) return
            forecast = new
            settings.weatherData = text
            settings.weatherAt = System.currentTimeMillis()
        } finally { isLoading = false }
    }

    /** The cities with this name, or null if there is no answer. */
    suspend fun find(name: String): List<City>? {
        val text = load("https://geocoding-api.open-meteo.com/v1/search?count=8&language=${Locale.getDefault().language}&name=${URLEncoder.encode(name, "UTF-8")}") ?: return null
        return runCatching {
            val found = JSONObject(text).optJSONArray("results")
            List(found?.length() ?: 0) { found!!.getJSONObject(it) }.map {
                City(it.getString("name"), listOf(it.optString("admin1"), it.optString("country")).filter(String::isNotEmpty).joinToString(),
                    it.getDouble("latitude"), it.getDouble("longitude"))
            }
        }.getOrNull()
    }

    private suspend fun load(address: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val connection = connect(URL(address))
            connection.connectTimeout = 15000
            connection.readTimeout = 15000
            try { connection.inputStream.bufferedReader().use { it.readText() } } finally { connection.disconnect() }
        }.getOrNull()
    }

    private fun read(text: String): Forecast? = runCatching {
        val json = JSONObject(text)
        val daily = json.getJSONObject("daily")
        val days = List(daily.getJSONArray("time").length()) {
            Sky(daily.getJSONArray("weather_code").getInt(it), daily.getJSONArray("temperature_2m_max").getDouble(it),
                daily.getJSONArray("temperature_2m_min").getDouble(it), daily.getJSONArray("time").getString(it))
        }
        val now = json.getJSONObject("current")
        Forecast(Sky(now.getInt("weather_code"), now.getDouble("temperature_2m"), now.getDouble("temperature_2m"), isNight = now.optInt("is_day", 1) == 0), days)
    }.getOrNull()
}

/** In the unit that the user's region has, or that they have chosen in Android. */
fun degrees(celsius: Double): String {
    val inFahrenheit = LocalePreferences.getTemperatureUnit() == LocalePreferences.TemperatureUnit.FAHRENHEIT
    return "${(if (inFahrenheit) celsius * 1.8 + 32 else celsius).roundToInt()}°"
}

/** What a code of the World Meteorological Organization means. */
fun weatherName(code: Int): Int = when (code) {
    0 -> R.string.weather_clear
    1 -> R.string.weather_mostly_clear
    2 -> R.string.weather_partly_cloudy
    45, 48 -> R.string.weather_fog
    51, 53, 55 -> R.string.weather_drizzle
    61, 63 -> R.string.weather_rain
    65 -> R.string.weather_heavy_rain
    56, 57, 66, 67 -> R.string.weather_freezing_rain
    71, 73 -> R.string.weather_snow
    75 -> R.string.weather_heavy_snow
    77 -> R.string.weather_snow_grains
    80, 81 -> R.string.weather_showers
    82 -> R.string.weather_heavy_showers
    85, 86 -> R.string.weather_snow_showers
    95, 96, 99 -> R.string.weather_thunderstorm
    else -> R.string.weather_overcast
}
