package io.github.aftercolour.lyra

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

const val THEME_SYSTEM = 0
const val THEME_LIGHT = 1
const val THEME_DARK = 2

const val DARK_PAGES_OFF = 0
const val DARK_PAGES_WITH_LYRA = 1
const val DARK_PAGES_ALWAYS = 2

/** The user's choices, kept as they change. */
class Settings(private val prefs: SharedPreferences) {
    var barOnTop by Flag("barOnTop", false)
    var restoreTabs by Flag("restoreTabs", true)
    var theme by Number("theme", THEME_SYSTEM)
    var darkPages by Number("darkPages", DARK_PAGES_OFF)
    /** In percent of the size that Android is set to. */
    var textSize by Number("textSize", 100)
    /** In CSS pixels. */
    var readerSize by Number("readerSize", 19)
    /** 1 has serifs. */
    var readerFont by Number("readerFont", 1)
    /** 0 follows Android, 1 is light, 2 sepia, 3 dark. */
    var readerTheme by Number("readerTheme", 0)
    var searchEngine by Number("searchEngine", 0)
    var blockAds by Flag("blockAds", true)
    var stripTracking by Flag("stripTracking", true)
    var httpsOnly by Flag("httpsOnly", true)
    var recordHistory by Flag("recordHistory", true)
    var autoUpdate by Flag("autoUpdate", true)

    val search: SearchEngine get() = SEARCH_ENGINES.getOrElse(searchEngine) { SEARCH_ENGINES[0] }

    // What differs on single sites, by host.
    /** False where ads are not blocked. */
    val ads = SiteChoices("sites.ads")
    val dark = SiteChoices("sites.dark")
    /** True where the user goes on without HTTPS. */
    val http = SiteChoices("sites.http")
    val desktop = SiteChoices("sites.desktop")
    /** By origin. */
    val location = SiteChoices("sites.location")
    val choices = listOf(ads, dark, http, desktop, location)

    private inner class Flag(val key: String, initial: Boolean) : ReadWriteProperty<Any?, Boolean> {
        private var value by mutableStateOf(prefs.getBoolean(key, initial))
        override fun getValue(thisRef: Any?, property: KProperty<*>) = value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) {
            this.value = value
            prefs.edit().putBoolean(key, value).apply()
        }
    }

    private inner class Number(val key: String, initial: Int) : ReadWriteProperty<Any?, Int> {
        private var value by mutableStateOf(prefs.getInt(key, initial))
        override fun getValue(thisRef: Any?, property: KProperty<*>) = value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Int) {
            this.value = value
            prefs.edit().putInt(key, value).apply()
        }
    }

    /** Choices for single sites. Those made in private tabs are not written down, and end with them. */
    inner class SiteChoices(private val key: String) {
        private val saved = mutableStateMapOf<String, Boolean>()
        private val secret = mutableStateMapOf<String, Boolean>()

        init {
            runCatching {
                val json = JSONObject(prefs.getString(key, null) ?: return@runCatching)
                for (site in json.keys()) saved[site] = json.getBoolean(site)
            }
        }

        /** Every site with a choice; private tabs see both kinds. */
        fun all(isPrivate: Boolean): Map<String, Boolean> = if (isPrivate) saved + secret else saved.toMap()

        operator fun get(site: String, isPrivate: Boolean): Boolean? =
            (if (isPrivate) secret[site] else null) ?: saved[site]

        /** Null goes back to what holds for all sites. */
        operator fun set(site: String, isPrivate: Boolean, choice: Boolean?) {
            val map = if (isPrivate) secret else saved
            if (choice == null) map.remove(site) else map[site] = choice
            if (!isPrivate) prefs.edit().putString(key, JSONObject(saved.toMap()).toString()).apply()
        }

        fun forgetPrivate() = secret.clear()
    }
}
