package io.github.aftercolour.lyra

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.AtomicFile
import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

data class Favorite(val name: String, val url: String)
internal val FIRST_FAVORITES = listOf(Favorite("YouTube", "https://m.youtube.com/"), Favorite("Wikipedia", "https://www.wikipedia.org/"),
    Favorite("GitHub", "https://github.com/"), Favorite("Reddit", "https://www.reddit.com/"))
data class SavedTab(val url: String?, val title: String, val group: SavedGroup? = null,
                    /** That of a [TabPair], for the left one of two tabs that follow one another. */ val share: Float? = null)
data class SavedGroup(val id: Long, val name: String, val color: Int, val collapsed: Boolean)

/** What Lyra keeps on the device: favorites, settings, site icons and the open tabs. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("lyra", Context.MODE_PRIVATE)
    private val session = AtomicFile(File(context.filesDir, "session.json"))
    private val iconDir = File(context.filesDir, "icons").apply { mkdirs() }
    private val icons = mutableStateMapOf<String, Bitmap?>()

    val settings = Settings(prefs).apply { if (prefs.all.isEmpty() && !session.baseFile.exists()) welcomed = false }
    val bookmarks = Bookmarks(context, formerFavorites())
    val favorites: List<Favorite> get() = bookmarks.favorites

    /** Those of a version that had no bookmarks yet, or a few sites to begin with. */
    private fun formerFavorites(): List<Favorite> {
        val saved = prefs.getString("favorites", null) ?: return FIRST_FAVORITES
        val list = JSONArray(saved)
        return List(list.length()) { i -> list.getJSONObject(i).let { Favorite(it.getString("name"), it.getString("url")) } }
    }

    fun isFavorite(url: String) = bookmarks.find(url, FAVORITES) != null

    fun toggleFavorite(name: String, url: String) {
        val known = bookmarks.find(url, FAVORITES)
        if (known != null) bookmarks.remove(known.id) else bookmarks.add(FAVORITES, name, url)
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

    /** Forgets the icons of sites, which tell where the user has been, but for those of bookmarks. */
    fun clearIcons() {
        val kept = bookmarks.pages.mapNotNull { it.url?.let(::iconKey) }
        icons.clear()
        val files = kept.map(::iconFile).toSet()
        iconDir.listFiles()?.filter { it !in files }?.forEach(File::delete)
    }

    fun saveSession(tabs: List<SavedTab>, selected: Int) {
        val list = JSONArray()
        tabs.forEach { list.put(JSONObject().put("url", it.url ?: JSONObject.NULL).put("title", it.title).apply { if (it.group != null) put("group", it.group.id); if (it.share != null) put("share", it.share.toDouble()) }) }
        val groups = JSONArray()
        tabs.mapNotNull { it.group }.distinct().forEach { groups.put(JSONObject().put("id", it.id).put("name", it.name).put("color", it.color).put("collapsed", it.collapsed)) }
        val bytes = JSONObject().put("tabs", list).put("groups", groups).put("selected", selected).toString().toByteArray()
        val out = session.startWrite()
        try { out.write(bytes); session.finishWrite(out) } catch (e: java.io.IOException) { session.failWrite(out) }
    }

    fun loadSession(): Pair<List<SavedTab>, Int> = runCatching {
        val root = JSONObject(String(session.readFully()))
        val list = root.getJSONArray("tabs")
        val saved = root.optJSONArray("groups") ?: JSONArray()
        val groups = List(saved.length()) { i -> saved.getJSONObject(i).let { SavedGroup(it.getLong("id"), it.getString("name"), it.getInt("color"), it.getBoolean("collapsed")) } }.associateBy { it.id }
        List(list.length()) { i ->
            list.getJSONObject(i).let { SavedTab(if (it.isNull("url")) null else it.getString("url"), it.getString("title"), groups[it.optLong("group")],
                it.optDouble("share").toFloat().takeUnless(Float::isNaN)) }
        } to root.getInt("selected")
    }.getOrDefault(emptyList<SavedTab>() to 0)
}
