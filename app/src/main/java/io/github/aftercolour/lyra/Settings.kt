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

const val SIDE_USUAL = 260
const val SIDE_ICONS = 64
const val SIDE_LEAST = 180
const val SIDE_MOST = 440

val VOLUMES = 0..300

/** The user's choices, kept as they change. */
class Settings(private val prefs: SharedPreferences) {
    private val look = mutableListOf<Choice<*>>()

    /** The user has seen the welcome, or had Lyra before there was one. */
    var welcomed by Flag("welcomed", true)
    var restoreTabs by Flag("restoreTabs", true)
    var theme by Number("theme", THEME_SYSTEM)
    var darkPages by Number("darkPages", DARK_PAGES_OFF)
    /** In percent of the size that Android is set to. */
    var textSize by Number("textSize", 100)
    /** Pages draw as often as the screen, not about 60 times a second. */
    var smoothPages by Flag("smoothPages", true)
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
    /** Sites learn less of the phone, and other sites in their pages get no cookies. */
    var hideFromTrackers by Flag("hideFromTrackers", true)
    var warnDangerous by Flag("warnDangerous", true)
    /** Private tabs are locked as the user leaves Lyra. */
    var lockPrivate by Flag("lockPrivate", false)
    /** Whether sites may ask to show notifications. */
    var askNotifications by Flag("askNotifications", true)
    /** Sites that may show notifications may also send them while Lyra is closed, see [Push]. */
    var pushWhenClosed by Flag("pushWhenClosed", true)
    /** In percent of the usual speed of the voice that reads aloud. */
    var speechSpeed by Number("speechSpeed", 100)
    /** Who translates pages: one of the TRANSLATE constants. */
    var translator by Number("translator", TRANSLATE_GOOGLE)
    /** The tag of a [Language], or "" for the one of the interface. */
    var translateTo by Text("translateTo", "", false)
    /** The user knows that the text of the page goes to the service. */
    var translateKnown by Flag("translateKnown", false)
    /** Encrypted, or "" without one. */
    var deepLKey by Text("deepLKey", "", false)
    /** What "yt cats" and the like search. */
    var keywords by Kept("keywords", USUAL_KEYWORDS, ::readKeywords, ::writeKeywords, false)
    /** The video goes on in a small window as the user leaves Lyra. */
    var videoOver by Flag("videoOver", true)
    var recordHistory by Flag("recordHistory", true)
    var autoUpdate by Flag("autoUpdate", true)
    /** The user has the VPN on. It stays so until they turn it off, also as Lyra ends. */
    var vpnOn by Flag("vpnOn", false)
    /** The id of a [VpnServer]. */
    var vpnServer by Text("vpnServer", "", false)
    /** Sites are told the place of the server while the VPN is on. */
    var vpnPlace by Flag("vpnPlace", true)
    /** Sites are told the place below, whatever the VPN is. */
    var otherPlace by Flag("otherPlace", false)
    /** The time zone of a [Place], */
    var placeZone by Text("placeZone", "Europe/Amsterdam", false)
    /** and where in it, or "" for the middle of the city. */
    var placeCoordinates by Text("placeCoordinates", "", false)
    /** Sites get the language of the place, too. */
    var placeLanguage by Flag("placeLanguage", false)
    /** What goes to the other devices of the user while the synchronization is on. */
    var syncBookmarks by Flag("syncBookmarks", true)
    var syncTabs by Flag("syncTabs", true)
    var syncHistory by Flag("syncHistory", false)
    var syncSettings by Flag("syncSettings", false)
    var syncPasswords by Flag("syncPasswords", false)
    /** Who keeps the passwords: one of the PASSWORDS constants. */
    var passwords by Number("passwords", PASSWORDS_IN_LYRA)
    /** Android asks who it is before Lyra fills a password in. */
    var confirmFill by Flag("confirmFill", false)

    // How Lyra looks. [resetLook] puts all of it back.

    /** "" for the usual colors, the id of a [ColorSet], "own", or "theme:" and the id of an [AddedTheme]. */
    var colors by Text("look.colors", "")
    var ownBackground by Number("look.ownBackground", 0xFF121626.toInt(), true)
    /** A place in [ACCENTS], or one of the ACCENT constants. */
    var accent by Number("look.accent", ACCENT_LYRA, true)
    var ownAccent by Number("look.ownAccent", 0xFF7B61FF.toInt(), true)
    var font by Number("look.font", 0, true)
    /** Of Lyra's own texts, in percent. */
    var interfaceSize by Number("look.size", 100, true)
    var bar by Kept("look.bar", BarStyle.LYRA.copy(top = prefs.getBoolean("barOnTop", false)), BarStyle::read, BarStyle::write)
    /** How much of the page is seen through the bars, in percent, and how blurred it is, in dp. */
    var barClear by Number("look.barClear", 0, true)
    var barBlur by Number("look.barBlur", 16, true)
    /** Shows that a page loads by a glowing line, rather than by filling the field. */
    var neonLine by Flag("look.neonLine", false, true)
    var sideTabs by Flag("look.sideTabs", true, true)
    /** A site that the border of two is pushed over closes, rather than staying as a tab. */
    var pushCloses by Flag("look.pushCloses", false, true)
    /** In dp, without the edge of the screen: 0 while they are away, [SIDE_ICONS] while only their icons show. */
    var sideWidth by Number("look.sideWidth", SIDE_USUAL, true)
    /** The same while two sites are shown side by side, which need the room. */
    var pairSideWidth by Number("look.pairSideWidth", SIDE_ICONS, true)
    /** The width that a tap on the grip brings back. */
    var sideBack by Number("look.sideBack", SIDE_USUAL, true)

    /** The id of a [Wallpaper], or "theme:" and the id of an [AddedTheme]. */
    var wallpaper by Text("look.wallpaper", Wallpaper.NIGHT.id)
    /** Everything else in percent or in dp. */
    var wallpaperDim by Number("look.dim", 0, true)
    var glassClear by Number("look.glassClear", 58, true)
    var glassBlur by Number("look.glassBlur", 18, true)
    var glassCorner by Number("look.glassCorner", 24, true)
    var widgets by Kept("look.widgets", USUAL_WIDGETS, ::readWidgets, ::writeWidgets)
    var clockStyle by Number("look.clockStyle", 0, true)
    var clockSeconds by Flag("look.clockSeconds", false, true)
    var clockDate by Flag("look.clockDate", true, true)
    var tileSize by Number("look.tileSize", 52, true)
    var tileNames by Flag("look.tileNames", true, true)

    // What the user wrote on the start page.
    var notes by Text("notes", "", false)
    /** A line for each task: "+" or "-" for a done or an open one, and its text. */
    var tasks by Text("tasks", "", false)

    /** See [City]. */
    var weatherCity by Text("weather.city", "", false)
    /** What the weather service said last, and when. */
    var weatherData by Text("weather.data", "", false)
    var weatherAt: Long
        get() = prefs.getLong("weather.at", 0)
        set(at) = prefs.edit().putLong("weather.at", at).apply()

    fun resetLook() = look.forEach { it.reset() }

    val search: SearchEngine get() = SEARCH_ENGINES.getOrElse(searchEngine) { SEARCH_ENGINES[0] }

    // What differs on single sites, by host.
    /** False where ads are not blocked. */
    val ads = YesOrNo("sites.ads")
    val dark = YesOrNo("sites.dark")
    /** True where the user goes on without HTTPS. */
    val http = YesOrNo("sites.http")
    val desktop = YesOrNo("sites.desktop")
    /** False where the site sees the phone as it is. */
    val hiding = YesOrNo("sites.hiding")
    /** By origin. */
    val location = YesOrNo("sites.location")
    val notifications = YesOrNo("sites.notifications")
    val camera: YesOrNo = Capturing("sites.camera")
    val microphone: YesOrNo = Capturing("sites.microphone")
    /** A plain one is kept in a private tab only, where it takes the place of the saved one. */
    val looks = SiteChoices("sites.look", SiteLook::read, SiteLook::write)
    /** How loud the site is, in percent. */
    val volumes = SiteChoices("sites.volume", { (it as? kotlin.Number)?.toInt()?.takeIf(VOLUMES::contains) }, { it })
    val choices = listOf(ads, dark, http, desktop, hiding, location, notifications, camera, microphone, looks, volumes)

    /** A choice that is written down as it changes. */
    private abstract inner class Choice<T>(val key: String, private val initial: T, isLook: Boolean) : ReadWriteProperty<Any?, T> {
        private val state by lazy { mutableStateOf(if (prefs.contains(key)) load() ?: initial else initial) }
        init { if (isLook) look += this }
        abstract fun load(): T?
        abstract fun SharedPreferences.Editor.keep(value: T): SharedPreferences.Editor
        override fun getValue(thisRef: Any?, property: KProperty<*>) = state.value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            state.value = value
            prefs.edit().keep(value).apply()
        }
        fun reset() {
            state.value = initial
            prefs.edit().remove(key).apply()
        }
    }

    private inner class Flag(key: String, initial: Boolean, isLook: Boolean = false) : Choice<Boolean>(key, initial, isLook) {
        override fun load() = prefs.getBoolean(key, false)
        override fun SharedPreferences.Editor.keep(value: Boolean) = putBoolean(key, value)
    }

    private inner class Number(key: String, initial: Int, isLook: Boolean = false) : Choice<Int>(key, initial, isLook) {
        override fun load() = prefs.getInt(key, 0)
        override fun SharedPreferences.Editor.keep(value: Int) = putInt(key, value)
    }

    private inner class Text(key: String, initial: String, isLook: Boolean = true) : Choice<String>(key, initial, isLook) {
        override fun load() = prefs.getString(key, null)
        override fun SharedPreferences.Editor.keep(value: String) = putString(key, value)
    }

    private inner class Kept<T>(key: String, initial: T, val read: (String) -> T?, val write: (T) -> String, isLook: Boolean = true) : Choice<T>(key, initial, isLook) {
        override fun load() = prefs.getString(key, null)?.let { text -> runCatching { read(text) }.getOrNull() }
        override fun SharedPreferences.Editor.keep(value: T) = putString(key, write(value))
    }

    /** Choices for single sites. Those made in private tabs are not written down, and end with them. */
    open inner class SiteChoices<T : Any>(private val key: String, read: (Any) -> T?, private val write: (T) -> Any) {
        private val saved = mutableStateMapOf<String, T>()
        private val secret = mutableStateMapOf<String, T>()

        /** The sites with a choice made in private tabs. */
        protected val own: Set<String> get() = secret.keys

        init {
            runCatching {
                val json = JSONObject(prefs.getString(key, null) ?: return@runCatching)
                for (site in json.keys()) read(json.get(site))?.let { saved[site] = it }
            }
        }

        /** Every site with a choice; private tabs see both kinds. */
        fun all(isPrivate: Boolean): Map<String, T> = if (isPrivate) saved + secret else saved.toMap()

        open operator fun get(site: String, isPrivate: Boolean): T? =
            (if (isPrivate) secret[site] else null) ?: saved[site]

        /** Null goes back to what holds for all sites. */
        operator fun set(site: String, isPrivate: Boolean, choice: T?) {
            val map = if (isPrivate) secret else saved
            if (choice == null) map.remove(site) else map[site] = choice
            if (!isPrivate) prefs.edit().putString(key, JSONObject(saved.mapValues { write(it.value) }).toString()).apply()
        }

        fun forgetPrivate() = secret.clear()
    }

    open inner class YesOrNo(key: String) : SiteChoices<Boolean>(key, { it as? Boolean }, { it })

    /** Private tabs know what the user has blocked, and ask again for what is allowed elsewhere. */
    private inner class Capturing(key: String) : YesOrNo(key) {
        override fun get(site: String, isPrivate: Boolean): Boolean? {
            val choice = super.get(site, isPrivate)
            return if (isPrivate && choice == true && site !in own) null else choice
        }
    }
}
