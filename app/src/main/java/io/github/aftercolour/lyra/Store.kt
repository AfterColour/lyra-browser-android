package io.github.aftercolour.lyra

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

data class Favorite(val name: String, val url: String)
data class SavedTab(val url: String?, val title: String)

/** What Lyra keeps on the device: favorites, settings, site icons and the open tabs. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("lyra", Context.MODE_PRIVATE)
    private val session = AtomicFile(File(context.filesDir, "session.json"))
    private val iconDir = File(context.filesDir, "icons").apply { mkdirs() }
    private val icons = mutableStateMapOf<String, Bitmap?>()

    val settings = Settings(prefs)
    val favorites = mutableStateListOf<Favorite>()

    init {
        val saved = prefs.getString("favorites", null)
        if (saved != null) {
            val list = JSONArray(saved)
            for (i in 0 until list.length())
                list.getJSONObject(i).let { favorites += Favorite(it.getString("name"), it.getString("url")) }
        } else {
            favorites += Favorite("YouTube", "https://m.youtube.com/")
            favorites += Favorite("Wikipedia", "https://www.wikipedia.org/")
            favorites += Favorite("GitHub", "https://github.com/")
            favorites += Favorite("Reddit", "https://www.reddit.com/")
        }
    }

    fun isFavorite(url: String) = favorites.any { it.url == url }

    fun toggleFavorite(name: String, url: String) {
        if (!favorites.removeAll { it.url == url }) favorites += Favorite(name.ifBlank { siteOf(url) }, url)
        val list = JSONArray()
        favorites.forEach { list.put(JSONObject().put("name", it.name).put("url", it.url)) }
        prefs.edit().putString("favorites", list.toString()).apply()
    }

    // The name of a file comes from a page's address, so it is a digest rather than the address itself.
    private fun iconFile(site: String) = File(iconDir,
        MessageDigest.getInstance("SHA-256").digest(site.toByteArray()).joinToString("") { "%02x".format(it) } + ".png")

    private fun iconKey(url: String) = siteOf(url).removePrefix("m.")

    fun iconFor(url: String): Bitmap? {
        val key = iconKey(url)
        if (key !in icons) return BitmapFactory.decodeFile(iconFile(key).path)
        return icons[key]
    }

    fun saveIcon(url: String, icon: Bitmap) {
        val key = iconKey(url)
        icons[key] = icon
        val png = ByteArrayOutputStream().also { icon.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        Thread { runCatching { iconFile(key).writeBytes(png) } }.start()
    }

    /** Forgets the icons of sites, which tell where the user has been, but for those of favorites. */
    fun clearIcons() {
        val kept = favorites.map { iconKey(it.url) }
        icons.clear()
        val files = kept.map(::iconFile).toSet()
        iconDir.listFiles()?.filter { it !in files }?.forEach(File::delete)
    }

    fun saveSession(tabs: List<SavedTab>, selected: Int) {
        val list = JSONArray()
        tabs.forEach { list.put(JSONObject().put("url", it.url ?: JSONObject.NULL).put("title", it.title)) }
        val bytes = JSONObject().put("tabs", list).put("selected", selected).toString().toByteArray()
        val out = session.startWrite()
        try { out.write(bytes); session.finishWrite(out) } catch (e: java.io.IOException) { session.failWrite(out) }
    }

    fun loadSession(): Pair<List<SavedTab>, Int> = runCatching {
        val root = JSONObject(String(session.readFully()))
        val list = root.getJSONArray("tabs")
        List(list.length()) { i ->
            list.getJSONObject(i).let { SavedTab(if (it.isNull("url")) null else it.getString("url"), it.getString("title")) }
        } to root.getInt("selected")
    }.getOrDefault(emptyList<SavedTab>() to 0)
}
