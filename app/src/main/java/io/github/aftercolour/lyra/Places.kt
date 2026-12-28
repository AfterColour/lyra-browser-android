package io.github.aftercolour.lyra

import android.content.Context
import android.location.Location
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import org.wpewebkit.wpe.PreferredLanguages
import org.wpewebkit.wpeview.WPELocationSource
import org.wpewebkit.wpeview.WebContext
import java.text.Collator
import java.util.Locale

/** A city that sites can be told in place of the one where the user is. [english] is the name of its country, for the names of VPN servers. */
class Place(val zone: String, val country: String, val language: String, val title: String, val english: String, val latitude: Double, val longitude: Double)

/** The latitude and the longitude in the text, or null. */
fun coordinatesIn(text: String): Pair<Double, Double>? {
    val numbers = text.trim().split(Regex("\\s*[,;]\\s*|\\s+"))
    val latitude = numbers[0].toDoubleOrNull()?.takeIf { it in -90.0..90.0 } ?: return null
    val longitude = numbers.getOrNull(1)?.toDoubleOrNull()?.takeIf { it in -180.0..180.0 } ?: return null
    return if (numbers.size == 2) latitude to longitude else null
}

/** What sites are told of where the user is: the coordinates, the time zone and, if the user wants that, the language. */
class Places(private val context: Context, private val settings: Settings, private val vpn: () -> Vpn) {
    private var madeFor = ""
    private var list = emptyList<Place>()

    /** All of them by their names in the language of Lyra. */
    val all: List<Place> get() {
        val own = Locale.getDefault()
        if (madeFor == own.language) return list
        val json = JSONObject(context.assets.open("places.json").bufferedReader().use { it.readText() })
        val languages = json.getJSONArray("languages")
        val at = (0 until languages.length()).find { languages.getString(it) == own.language } ?: 0
        val countries = json.getJSONObject("countries")
        val places = json.getJSONArray("places")
        list = List(places.length()) { i ->
            val it = places.getJSONObject(i)
            val city = it.getJSONArray("n").getString(at)
            val names = countries.getJSONArray(it.getString("c"))
            val land = names.getString(at)
            Place(it.getString("z"), it.getString("c"), it.getString("l"), if (city == land) city else "$city, $land", names.getString(0), it.getDouble("a"), it.getDouble("o"))
        }.sortedWith(compareBy(Collator.getInstance(own)) { it.title })
        madeFor = own.language
        return list
    }

    fun at(zone: String): Place? = if (zone.isEmpty()) null else all.find { it.zone == zone }

    /** The one that sites are told, or null while they are told the real one. */
    var shown by mutableStateOf<Place?>(null)
        private set
    private val contexts = mutableListOf<WebContext>()
    private var language: String? = null

    /** Tells the pages of the context the place, now and as it changes. */
    fun equip(web: WebContext) {
        contexts += web
        tell(web)
    }

    fun leave(web: WebContext) { contexts -= web }

    /** The settings or the VPN changed. */
    fun apply() {
        shown = if (settings.otherPlace) at(settings.placeZone) else vpn().chosen?.takeIf { settings.vpnPlace && vpn().state != VpnState.OFF }?.let { at(it.zone) }
        contexts.forEach(::tell)
        val wanted = shown?.language?.takeIf { settings.placeLanguage }
        if (wanted == language) return
        language = wanted
        PreferredLanguages.set(context, wanted?.let { arrayOf(it) })
    }

    private fun tell(web: WebContext) {
        val place = shown
        web.setTimeZone(place?.zone)
        web.setLocationSource(place?.let {
            val (latitude, longitude) = coordinatesIn(settings.placeCoordinates).takeIf { settings.otherPlace } ?: (it.latitude to it.longitude)
            Fixed(latitude, longitude)
        })
    }

    private class Fixed(val latitude: Double, val longitude: Double) : WPELocationSource {
        override fun start(highAccuracy: Boolean, listener: WPELocationSource.Listener) = listener.onLocationChanged(Location("lyra").also {
            it.latitude = latitude
            it.longitude = longitude
            // In meters, as phones know it in a city.
            it.accuracy = 40f
            it.time = System.currentTimeMillis()
            it.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        })

        override fun stop() {}
    }
}
