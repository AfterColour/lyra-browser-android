package io.github.aftercolour.lyra

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import org.json.JSONArray
import org.json.JSONObject

/** What was long pressed, or the button of the extension if [isAction]. */
internal class Pressed(val page: String, val link: String = "", val linkText: String = "", val picture: String = "", val isAction: Boolean = false)

/** The buttons of the extensions, and their items in menus. */
internal class ExtensionActions(private val host: ExtensionHost) {
    private val values = mutableStateMapOf<String, Any>()
    private val icons = HashMap<String, ImageBitmap?>()
    // Where the user called the extension, which then may work on the page until that changes.
    private val called = HashSet<Pair<String, Long>>()

    private fun key(extension: Extension, what: String, tab: Long?) = "${extension.id} $what ${tab ?: ""}"

    fun set(extension: Extension, what: String, tab: Long?, value: Any?) {
        val key = key(extension, what, tab)
        if (value == null || value == JSONObject.NULL) values.remove(key) else values[key] = value
    }

    fun get(extension: Extension, what: String, tab: Long?): Any? {
        val action = extension.manifest.action
        return tab?.let { values[key(extension, what, it)] } ?: values[key(extension, what, null)] ?: when (what) {
            "title" -> action?.text("default_title").orEmpty().ifEmpty { extension.name }
            "popup" -> action?.text("default_popup").orEmpty()
            "enabled" -> true
            "badgeText" -> ""
            "badgeColor" -> JSONArray(listOf(0, 0, 0, 0))
            "badgeTextColor" -> JSONArray(listOf(255, 255, 255, 255))
            else -> null
        }
    }

    fun forget(extension: Extension) {
        values.keys.filter { it.startsWith(extension.id + " ") }.forEach(values::remove)
        icons.keys.removeAll { it.startsWith(extension.id + " ") }
        called.removeAll { it.first == extension.id }
    }

    fun leavePage(tab: Tab) {
        closeTab(tab)
        called.removeAll { it.second == tab.id }
    }

    fun closeTab(tab: Tab) { if (values.isNotEmpty()) values.keys.filter { it.endsWith(" ${tab.id}") }.forEach(values::remove) }

    fun isCalled(extension: Extension, tab: Tab) = extension.id to tab.id in called

    private fun call(extension: Extension): Tab? {
        val tab = host.browser.selected?.takeIf { !it.isPrivate } ?: return null
        if ("activeTab" in extension.manifest.permissions) called += extension.id to tab.id
        return tab
    }

    /** The user tapped the button. */
    fun click(extension: Extension) {
        val tab = call(extension)
        if (get(extension, "enabled", tab?.id) != true) return
        val popup = get(extension, "popup", tab?.id) as? String
        if (!popup.isNullOrEmpty()) host.open(extension, popup, true)
        else if (tab != null) host.emit(extension, "action.onClicked", host.tabJson(extension, tab))
    }

    fun openPopup(extension: Extension) {
        val popup = get(extension, "popup", host.browser.selected?.id) as? String
        if (popup.isNullOrEmpty()) throw CallError("The extension has no pop-up on the toolbar.")
        host.open(extension, popup, true)
    }

    /** The icon that the button has now, or the one of the extension itself. Null for one that Android cannot draw. */
    fun icon(extension: Extension, tab: Tab?): ImageBitmap? = picture(extension, get(extension, "icon", tab?.id))
        ?: picture(extension, extension.manifest.action?.opt("default_icon")) ?: own(extension)

    fun own(extension: Extension) = picture(extension, extension.manifest.icons) ?: picture(extension, extension.manifest.action?.opt("default_icon"))

    private fun picture(extension: Extension, value: Any?): ImageBitmap? {
        if (value == null) return null
        if (value is JSONObject && value.has("rgba")) return icons.getOrPut("${extension.id} ${System.identityHashCode(value)}") { pixels(value) }
        // Of several sizes, the smallest that is enough.
        val path = if (value is JSONObject) value.keys().asSequence().toList().sortedBy { it.toIntOrNull() ?: 0 }.let { sizes ->
            sizes.find { (it.toIntOrNull() ?: 0) >= 64 } ?: sizes.lastOrNull()
        }?.let(value::text) else value as? String
        if (path.isNullOrEmpty()) return null
        return icons.getOrPut("${extension.id} $path") { extension.file(path)?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() }?.asImageBitmap() }
    }

    private fun pixels(json: JSONObject): ImageBitmap? = runCatching {
        val width = json.getInt("width")
        val height = json.getInt("height")
        val bytes = Base64.decode(json.getString("rgba"), Base64.DEFAULT)
        if (width !in 1..512 || height !in 1..512 || bytes.size < width * height * 4) return null
        fun at(i: Int) = bytes[i].toInt() and 255
        val colors = IntArray(width * height) { i -> (at(i * 4 + 3) shl 24) or (at(i * 4) shl 16) or (at(i * 4 + 1) shl 8) or at(i * 4 + 2) }
        Bitmap.createBitmap(colors, width, height, Bitmap.Config.ARGB_8888).asImageBitmap()
    }.getOrNull()

    // ---- menus

    /** What the extensions add to the menu for what the user holds the finger on: names, and what they do. */
    fun menu(pressed: Pressed, only: Extension? = null): List<Pair<String, () -> Unit>> = host.extensions.enabled.filter { only == null || it === only }.flatMap { extension ->
        val items = extension.list("menus").objects()
        val shown = items.filter { item ->
            shows(item, pressed) && item.text("type") != "separator" && item.optBoolean("enabled", true) && items.none { it.text("parentId") == item.text("id") } &&
                generateSequence(item.text("parentId")) { id -> items.find { it.text("id") == id }?.text("parentId") }.takeWhile(String::isNotEmpty).take(5)
                    .all { id -> items.find { it.text("id") == id }?.let { shows(it, pressed) } == true }
        }
        shown.map { item ->
            val parent = items.find { it.text("id") == item.text("parentId") }?.text("title")
            val mark = if (item.optBoolean("checked") && item.text("type") != "normal") "✓ " else ""
            mark + listOfNotNull(parent, item.text("title")).joinToString(" · ").replace("%s", pressed.linkText.take(32)) to { choose(extension, item.text("id"), pressed) }
        }
    }

    private fun shows(item: JSONObject, pressed: Pressed): Boolean {
        if (!item.optBoolean("visible", true)) return false
        val contexts = item.optJSONArray("contexts")?.strings().orEmpty().ifEmpty { listOf("page") }
        val special = pressed.link.isNotEmpty() || pressed.picture.isNotEmpty()
        if (contexts.none {
                when (it) {
                    "all" -> true
                    "action", "browser_action", "page_action" -> pressed.isAction
                    // A phone has no menu for the page itself, so that these are with the button.
                    "page" -> !special
                    "link" -> pressed.link.isNotEmpty()
                    "image" -> pressed.picture.isNotEmpty()
                    else -> false
                }
            }) return false
        fun allows(name: String, url: String) = item.optJSONArray(name)?.strings().orEmpty().let { list -> list.isEmpty() || list.any { fits(it, url) } }
        return allows("documentUrlPatterns", pressed.page) && (!special || allows("targetUrlPatterns", pressed.link.ifEmpty { pressed.picture }))
    }

    private fun choose(extension: Extension, id: String, pressed: Pressed) {
        val tab = call(extension) ?: return
        val item = extension.list("menus").objects().find { it.text("id") == id } ?: return
        fun named(id: String): Any = if (extension.list("menus").objects().find { it.text("id") == id }?.optBoolean("numeric") == true) id.toLongOrNull() ?: id else id
        val info = JSONObject().put("menuItemId", named(id)).put("editable", false).put("frameId", 0).put("pageUrl", pressed.page)
        if (item.text("parentId").isNotEmpty()) info.put("parentMenuItemId", named(item.text("parentId")))
        if (pressed.link.isNotEmpty()) info.put("linkUrl", pressed.link).put("linkText", pressed.linkText)
        if (pressed.picture.isNotEmpty()) info.put("srcUrl", pressed.picture).put("mediaType", "image")
        val type = item.text("type")
        if (type == "checkbox" || type == "radio") {
            val before = item.optBoolean("checked")
            if (type == "radio") extension.list("menus").objects().filter { it.text("type") == "radio" && it.text("parentId") == item.text("parentId") }.forEach { it.put("checked", false) }
            item.put("checked", type == "radio" || !before)
            info.put("wasChecked", before).put("checked", item.optBoolean("checked"))
            extension.save()
        }
        host.emit(extension, "contextMenus.onClicked", info, host.tabJson(extension, tab))
    }
}
