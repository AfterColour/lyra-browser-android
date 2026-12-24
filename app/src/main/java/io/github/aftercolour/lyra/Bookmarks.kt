package io.github.aftercolour.lyra

import android.content.Context
import android.net.Uri
import android.text.Html
import android.util.AtomicFile
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A bookmark, or a folder if it has no [url]. */
data class Bookmark(val id: Long, val folder: Long, val name: String, val url: String?)

/** The two folders that are always there. The favorites are on the start page. */
const val FAVORITES = 1L
const val BOOKMARKS = 2L

/** Used on the main thread. The order in a folder is the order in the list. */
class Bookmarks(context: Context, former: List<Favorite>) {
    private val file = AtomicFile(File(context.filesDir, "bookmarks.json"))
    private val items = mutableStateListOf<Bookmark>()
    private var nextId = BOOKMARKS + 1
    /** Goes up with each change. */
    var version = 0
        private set
    /** There was no file: the user has changed nothing yet, or the file is lost. */
    var wasMissing = false
        private set
    /** These are only the sites that a new Lyra has. */
    val isUntouched: Boolean get() = wasMissing && items.all { it.folder == FAVORITES && Favorite(it.name, it.url.orEmpty()) in FIRST_FAVORITES }
    /** Hears of each change: its name in the API of extensions, the bookmark now and before, and its place. */
    internal var onChange: (String, Bookmark, Bookmark?, Int) -> Unit = { _, _, _, _ -> }

    init {
        val saved = runCatching { JSONArray(String(file.readFully())) }.getOrNull()
        wasMissing = saved == null
        if (saved == null) former.forEach { items += Bookmark(nextId++, FAVORITES, it.name, it.url) }
        else for (i in 0 until saved.length()) saved.getJSONObject(i).let {
            items += Bookmark(it.getLong("id"), it.getLong("folder"), it.getString("name"), if (it.has("url")) it.getString("url") else null)
        }
        nextId = maxOf(nextId, (items.maxOfOrNull { it.id } ?: 0) + 1)
    }

    val all: List<Bookmark> get() = items

    internal fun newId() = nextId++

    /** What the user's devices have made of them together. */
    internal fun replaceAll(new: List<Bookmark>) {
        items.clear()
        items += new
        save()
    }

    /** What is in a folder: other folders first. */
    fun inside(folder: Long): List<Bookmark> = items.filter { it.folder == folder }.sortedBy { it.url != null }

    val favorites: List<Favorite> get() = items.mapNotNull { if (it.folder == FAVORITES && it.url != null) Favorite(it.name, it.url) else null }

    /** All that lead to pages, for the suggestions. */
    val pages: List<Bookmark> get() = items.filter { it.url != null }

    val folders: List<Bookmark> get() = items.filter { it.url == null }

    operator fun get(id: Long) = items.find { it.id == id }

    fun find(url: String, folder: Long? = null) = items.find { it.url == url && (folder == null || it.folder == folder) }

    fun add(folder: Long, name: String, url: String?): Bookmark {
        val item = Bookmark(nextId++, folder, name.ifBlank { url?.let(::siteOf).orEmpty() }, url)
        items += item
        save()
        onChange("onCreated", item, null, inside(folder).indexOf(item))
        return item
    }

    fun change(id: Long, name: String, url: String?) = replace(id) { it.copy(name = name.ifBlank { it.name }, url = if (it.url == null) null else url ?: it.url) }

    /** To the end of another folder. */
    fun move(id: Long, folder: Long) {
        val item = get(id) ?: return
        if (item.url == null && folder in within(id)) return
        items.remove(item)
        val moved = item.copy(folder = folder)
        items += moved
        save()
        onChange("onMoved", moved, item, inside(folder).indexOf(moved))
    }

    /** To the beginning of its folder. */
    fun raise(id: Long) {
        val item = get(id) ?: return
        items.remove(item)
        items.add(0, item)
        save()
    }

    /** Removes a bookmark, or a folder with all that is in it, and tells how to bring it back. */
    fun remove(id: Long): () -> Unit {
        val gone = within(id)
        val before = items.toList()
        val removed = before.filter { it.id in gone }
        val at = get(id)?.let { inside(it.folder).indexOf(it) } ?: 0
        items.removeAll(removed)
        save()
        removed.find { it.id == id }?.let { onChange("onRemoved", it, null, at) }
        return {
            // In their old places, as far as these are still there.
            for (item in removed) if (get(item.id) == null) {
                val next = before.drop(before.indexOf(item) + 1).firstNotNullOfOrNull { later -> items.indexOfFirst { it.id == later.id }.takeIf { it >= 0 } }
                items.add(next ?: items.size, if (item.folder > BOOKMARKS && get(item.folder) == null && item.folder !in gone) item.copy(folder = BOOKMARKS) else item)
            }
            save()
        }
    }

    private fun within(id: Long): Set<Long> {
        val all = mutableSetOf(id)
        while (true) if (!all.addAll(items.filter { it.folder in all }.map { it.id })) return all
    }

    private fun replace(id: Long, by: (Bookmark) -> Bookmark) {
        val at = items.indexOfFirst { it.id == id }
        if (at < 0) return
        val before = items[at]
        items[at] = by(before)
        save()
        onChange("onChanged", items[at], before, inside(before.folder).indexOf(items[at]))
    }

    private fun save() {
        version++
        wasMissing = false
        val list = JSONArray()
        for (it in items) list.put(JSONObject().put("id", it.id).put("folder", it.folder).put("name", it.name).putOpt("url", it.url))
        val out = file.startWrite()
        try { out.write(list.toString().toByteArray()); file.finishWrite(out) } catch (e: java.io.IOException) { file.failWrite(out) }
    }

    /** The usual file for bookmarks, which every browser reads. */
    fun export(favoritesName: String): String {
        val text = StringBuilder("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n" +
            "<TITLE>Bookmarks</TITLE>\n<H1>Bookmarks</H1>\n<DL><p>\n")
        fun write(folder: Long, depth: Int) {
            val room = "    ".repeat(depth)
            for (item in inside(folder)) if (item.url != null) text.append("$room<DT><A HREF=\"${Html.escapeHtml(item.url)}\">${Html.escapeHtml(item.name)}</A>\n")
            else {
                text.append("$room<DT><H3>${Html.escapeHtml(item.name)}</H3>\n$room<DL><p>\n")
                write(item.id, depth + 1)
                text.append("$room</DL><p>\n")
            }
        }
        if (inside(FAVORITES).isNotEmpty()) {
            text.append("    <DT><H3>${Html.escapeHtml(favoritesName)}</H3>\n    <DL><p>\n")
            write(FAVORITES, 2)
            text.append("    </DL><p>\n")
        }
        write(BOOKMARKS, 1)
        return text.append("</DL><p>\n").toString()
    }

    /** Puts the bookmarks of such a file into a new folder, without those that are here already. Null if it has none in it. */
    fun import(text: String, name: String): Int? {
        fun plain(html: String) = (if ('&' in html) Html.fromHtml(html, Html.FROM_HTML_MODE_LEGACY).toString() else html).trim()
        val known = pages.mapTo(mutableSetOf()) { it.url }
        val top = nextId++
        val found = mutableListOf(Bookmark(top, BOOKMARKS, name, null))
        val path = ArrayDeque(listOf(top))
        // A list of bookmarks follows the name of its folder; the first one has no name.
        var named: Long? = null
        var any = false
        for (match in PIECES.findAll(text)) {
            val (folder, address, title) = match.destructured
            when {
                match.value.startsWith("<dl", true) -> path += named ?: path.last()
                match.value.startsWith("</dl", true) -> if (path.size > 1) path.removeLast()
                match.value.startsWith("<h3", true) -> {
                    val item = Bookmark(nextId++, path.last(), plain(folder), null)
                    found += item
                    named = item.id
                    continue
                }
                else -> {
                    val url = plain(address)
                    any = true
                    if (Uri.parse(url).scheme?.lowercase() in setOf("http", "https") && known.add(url))
                        found += Bookmark(nextId++, path.last(), plain(title).ifBlank { siteOf(url) }, url)
                }
            }
            named = null
        }
        if (!any) return null
        // Not the folders that are left with nothing.
        while (found.removeAll { folder -> folder.url == null && found.none { it.folder == folder.id } }) Unit
        items += found
        save()
        return found.count { it.url != null }
    }
}

private val PIECES = Regex("""<dl\b[^>]*>|</dl>|<h3\b[^>]*>(.*?)</h3>|<a\b[^>]*?\bhref="([^"]*)"[^>]*>(.*?)</a>""",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
