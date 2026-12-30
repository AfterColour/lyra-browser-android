package io.github.aftercolour.lyra

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

private const val DAY = 86_400_000.0
private const val CHANNEL = "extensions"

/** Does what the pages of extensions ask of chrome.*: extension-api.js names the calls and what they come with. */
internal class ExtensionCalls(private val host: ExtensionHost) {
    private val browser = host.browser
    private val extensions = host.extensions
    private val manager = browser.activity.getSystemService(NotificationManager::class.java)

    /** [answer] gets the value, with null for none. Throws, or tells [fail] later, what is wrong. */
    fun run(end: End, op: String, m: JSONObject, answer: (Any?) -> Unit, fail: (Throwable) -> Unit) {
        val extension = end.extension
        fun later(then: () -> Unit) = try { then() } catch (error: CallError) { fail(error) } catch (error: org.json.JSONException) { fail(error) }
        when (op.substringBefore('.')) {
            "storage" -> answer(storage(extension, op, m))
            "alarms" -> answer(alarms(extension, op, m))
            "menus" -> answer(menus(extension, op, m))
            "bookmarks" -> answer(bookmarks(extension, op, m))
            "history" -> answer(history(extension, op, m.optJSONObject("details") ?: JSONObject()))
            "dnr" -> answer(rules(extension, op, m))
            "notifications" -> answer(notifications(extension, op, m))
            "tabs" -> if (op == "tabs.sendMessage") {
                val tab = host.tab(m.optLong("tabId"))
                host.deliver(end, host.endsIn(tab, extension, if (m.has("frameId")) m.optInt("frameId") else null).filter { it !== end && "runtime.onMessage" in it.listens }, m.opt("message"), answer)
            } else answer(tabs(extension, op, m))
            "scripting" -> scripting(extension, op, m, answer, fail)
            "webRequest" -> answer(host.requests.run(end, op, m))
            "action" -> {
                val details = m.optJSONObject("details") ?: JSONObject()
                val tab = if (details.has("tabId") && !details.isNull("tabId")) details.optLong("tabId") else null
                when (op) {
                    "action.set" -> host.actions.set(extension, m.text("what"), tab, details.opt("value"))
                    "action.openPopup" -> host.actions.openPopup(extension)
                    "action.get" -> return answer(host.actions.get(extension, m.text("what"), tab)
                        .let { if (m.text("what") == "popup" && it is String && it.isNotEmpty()) extension.resolve(it) else it ?: JSONObject.NULL })
                }
                answer(null)
            }
            else -> when (op) {
                "runtime.sendMessage" -> host.listeners(extension, "runtime.onMessage") { to -> later { host.deliver(end, to.filter { it !== end }, m.opt("message"), answer) } }
                "runtime.openOptionsPage" -> {
                    if (!extension.hasOptions) throw CallError("This extension has no options page.")
                    host.open(extension, extension.manifest.options, false)
                    answer(null)
                }
                "runtime.reload" -> { answer(null); host.restart(extension) }
                "windows.get" -> {
                    val screen = browser.activity.resources.displayMetrics
                    answer(JSONObject().put("id", 1).put("focused", true).put("top", 0).put("left", 0).put("width", host.pixels(screen.widthPixels))
                        .put("height", host.pixels(screen.heightPixels)).put("incognito", false).put("type", "normal").put("state", "maximized").put("alwaysOnTop", false))
                }
                "window.close" -> { answer(null); browser.extensionPage?.takeIf { it.view.page === end.page }?.let(host::close) }
                else -> throw CallError("$op is not supported yet")
            }
        }
    }

    // ---- storage

    private fun storage(extension: Extension, op: String, m: JSONObject): Any? {
        val name = m.text("area").takeIf { it in setOf("local", "sync", "session", "managed") } ?: throw CallError("No such storage.")
        val area = extension.area(name)
        val keys = m.opt("keys")
        val changes = JSONObject()
        if (op != "storage.get" && name == "managed") throw CallError("This is a read-only store.")
        fun remove(key: String) { area.remove(key)?.let { changes.put(key, JSONObject().put("oldValue", it)) } }
        when (op) {
            "storage.get" -> return when (keys) {
                null, JSONObject.NULL -> area
                is JSONArray -> JSONObject().also { for (key in keys.strings()) it.putOpt(key, area.opt(key)) }
                is JSONObject -> JSONObject().also { for (key in keys.keys()) it.put(key, area.opt(key) ?: keys.get(key)) }
                else -> JSONObject().putOpt("$keys", area.opt("$keys"))
            }
            "storage.set" -> m.optJSONObject("items")?.let { items ->
                for (key in items.keys()) {
                    val value = items.get(key)
                    val old = area.opt(key)
                    if (old != null && old.toString() == value.toString() && old::class == value::class) continue
                    area.put(key, value)
                    changes.put(key, JSONObject().put("newValue", value).putOpt("oldValue", old))
                }
            }
            "storage.remove" -> (if (keys is JSONArray) keys.strings() else listOf("$keys")).forEach(::remove)
            "storage.clear" -> area.keys().asSequence().toList().forEach(::remove)
        }
        if (changes.length() > 0) {
            extension.saveArea(name)
            host.emit(extension, "storage.onChanged", changes, name)
            host.emit(extension, "storage.$name.onChanged", changes)
        }
        return null
    }

    // ---- alarms

    private fun alarms(extension: Extension, op: String, m: JSONObject): Any? {
        val alarms = extension.part("alarms")
        val name = m.text("name")
        when (op) {
            "alarms.get" -> return alarms.optJSONObject(name)
            "alarms.getAll" -> return JSONArray(alarms.keys().asSequence().map(alarms::getJSONObject).toList())
            "alarms.create" -> {
                val now = System.currentTimeMillis()
                val period = m.optDouble("periodInMinutes", 0.0).let { if (it > 0) it.coerceAtLeast(0.5) else 0.0 }
                val delay = m.optDouble("delayInMinutes", if (m.has("when")) 0.0 else period)
                val at = if (m.has("when")) m.optDouble("when").toLong() else now + (delay * 60_000).toLong()
                alarms.put(name, JSONObject().put("name", name).put("scheduledTime", at.coerceAtLeast(now)).also { if (period > 0) it.put("periodInMinutes", period) })
            }
            "alarms.clear" -> if (alarms.remove(name) == null) return false
            "alarms.clearAll" -> { if (alarms.length() == 0) return false; extension.state.remove("alarms") }
        }
        extension.save()
        host.scheduleAlarms()
        return true
    }

    // ---- menus

    private fun menus(extension: Extension, op: String, m: JSONObject): Any? {
        val items = extension.list("menus").objects().toMutableList()
        val id = m.text("id")
        val props = m.optJSONObject("props") ?: JSONObject()
        fun known() = items.find { it.text("id") == id } ?: throw CallError("Cannot find menu item with id $id")
        // An id may be a number, and is kept as a text.
        if (props.has("parentId")) props.put("parentId", if (props.isNull("parentId")) "" else props.get("parentId").toString())
        when (op) {
            "menus.create" -> {
                if (props.text("parentId").let { parent -> parent.isNotEmpty() && items.none { it.text("id") == parent } }) throw CallError("Cannot find menu item with id ${props.text("parentId")}")
                val item = props.put("id", id).put("numeric", m.optBoolean("numeric"))
                val at = items.indexOfFirst { it.text("id") == id }
                if (at >= 0) items[at] = item else items += item
            }
            "menus.update" -> known().let { item -> for (key in props.keys()) item.put(key, props.get(key)) }
            "menus.remove" -> {
                known()
                val gone = mutableSetOf(id)
                while (gone.addAll(items.filter { it.text("parentId") in gone }.map { it.text("id") })) Unit
                items.removeAll { it.text("id") in gone }
            }
            "menus.removeAll" -> items.clear()
        }
        extension.state.put("menus", JSONArray(items))
        extension.save()
        return null
    }

    // ---- tabs

    private fun idOf(m: JSONObject) = if (m.has("tabId") && !m.isNull("tabId")) m.optLong("tabId") else null

    private fun tabs(extension: Extension, op: String, m: JSONObject): Any? {
        val props = m.optJSONObject("props") ?: JSONObject()
        when (op) {
            "tabs.query" -> {
                val info = m.optJSONObject("info") ?: JSONObject()
                return JSONArray(host.openTabs.filter { matches(extension, it, info) }.map { host.tabJson(extension, it) })
            }
            "tabs.get" -> return host.tabJson(extension, host.tab(m.optLong("tabId")))
            "tabs.create" -> {
                val url = props.text("url")
                val tab = if (url.isEmpty() || url == "about:blank") browser.newTab() else host.openAddress(extension, url, props.optBoolean("active", true))
                return tab?.let { host.tabJson(extension, it) } ?: JSONObject().put("id", -1).put("index", -1).put("windowId", 1).put("active", true).put("url", extension.resolve(url))
            }
            "tabs.update" -> {
                val tab = host.tab(idOf(m))
                val url = props.text("url")
                if (url.isNotEmpty()) {
                    val address = extension.resolve(url)
                    if (address.startsWith(extension.base)) host.open(extension, address, false)
                    else if (!address.startsWith("http://") && !address.startsWith("https://")) throw CallError("Lyra does not open this address: ${url.take(100)}")
                    else browser.load(tab, address)
                }
                if (props.optBoolean("active") || props.optBoolean("highlighted")) browser.select(tab)
                return host.tabJson(extension, tab)
            }
            "tabs.remove" -> m.optJSONArray("tabIds")?.let { ids -> (0 until ids.length()).map { host.tab(ids.optLong(it)) }.forEach(browser::dismiss) }
            "tabs.reload" -> host.tab(idOf(m)).let { tab -> if (tab === browser.selected) browser.reload() else tab.view?.reload() }
            else -> throw CallError("$op is not supported yet")
        }
        return null
    }

    private fun matches(extension: Extension, tab: Tab, info: JSONObject): Boolean {
        val json = host.tabJson(extension, tab)
        for (key in listOf("active", "highlighted", "pinned", "audible", "discarded", "autoDiscardable")) if (info.has(key) && info.optBoolean(key) != json.optBoolean(key)) return false
        if (info.optBoolean("muted")) return false
        if (info.has("status") && info.text("status") != json.text("status")) return false
        if (info.has("index") && info.optInt("index") != json.optInt("index")) return false
        if (info.has("windowId") && info.optInt("windowId") !in setOf(1, -2)) return false
        if (info.has("title") && !glob(info.text("title"), json.text("title"))) return false
        val urls = info.optJSONArray("url")?.strings() ?: listOfNotNull(info.text("url").takeIf { info.has("url") && it.isNotEmpty() })
        return urls.isEmpty() || urls.any { fits(it, json.text("url")) }
    }

    // ---- scripts and styles for open pages, and for those to come

    private fun scripting(extension: Extension, op: String, m: JSONObject, answer: (Any?) -> Unit, fail: (Throwable) -> Unit) {
        when (op) {
            "scripting.executeScript" -> execute(extension, m, answer, fail)
            "scripting.insertCSS" -> {
                val tab = reachable(extension, m)
                val page = tab.view?.page ?: throw CallError("The tab has no page.")
                val css = m.text("css") + m.optJSONArray("files")?.strings().orEmpty().joinToString("\n") { textOf(extension, it) }
                val name = if (m.optBoolean("remove")) "remove" else "add"
                val (main, frames) = targets(extension, tab, m)
                // Such a style wins over all of the page's, and stays until the user leaves it.
                val isOfUser = name == "add" && main && m.text("origin").equals("user", true)
                val isEverywhere = isOfUser && m.optBoolean("allFrames")
                if (isOfUser) page.addUserStyle(css, isEverywhere)
                if (!isEverywhere) frames.forEach { host.send(it, if (name == "add") "addStyle" else "removeStyle", css) }
                if (main && !isOfUser) page.evaluateJavascript("${extensions.apiCall(extension, true)}\n__lyraStyle.$name(${JSONObject.quote(css)})", extension.world, null)
                answer(null)
            }
            "scripting.getRegisteredContentScripts" -> {
                val ids = m.optJSONArray("ids")?.strings()
                answer(JSONArray(extension.registered.filter { ids == null || it.text("id") in ids }))
            }
            else -> {
                register(extension, op, m)
                extension.save()
                extensions.changed()
                answer(null)
            }
        }
    }

    private fun register(extension: Extension, op: String, m: JSONObject) {
        val scripts = extension.registered.toMutableList()
        when (op) {
            "scripting.registerContentScripts" -> for (script in m.optJSONArray("scripts")?.objects().orEmpty()) {
                val id = script.text("id")
                if (id.isEmpty() || id.startsWith("_")) throw CallError("Invalid script ID '$id'")
                if (scripts.any { it.text("id") == id }) throw CallError("Duplicate script ID '$id'")
                scripts += checked(script)
            }
            "scripting.updateContentScripts" -> for (script in m.optJSONArray("scripts")?.objects().orEmpty()) {
                val at = scripts.indexOfFirst { it.text("id") == script.text("id") }
                if (at < 0) throw CallError("Script with ID '${script.text("id")}' does not exist or is not fully registered")
                val merged = JSONObject(scripts[at].toString())
                for (key in script.keys()) merged.put(key, script.get(key))
                scripts[at] = checked(merged)
            }
            "scripting.unregisterContentScripts" -> {
                val ids = m.optJSONArray("ids")?.strings()
                ids?.find { id -> scripts.none { it.text("id") == id } }?.let { throw CallError("Nonexistent script ID '$it'") }
                scripts.removeAll { ids == null || it.text("id") in ids }
            }
            else -> throw CallError("$op is not supported yet")
        }
        extension.state.put("registered", JSONArray(scripts))
    }

    private fun checked(script: JSONObject) = script.also {
        if (!ContentScript.from(it).isUseful) throw CallError("Script with ID '${it.text("id")}' must specify both matches and at least one js or css file.")
    }

    private fun textOf(extension: Extension, file: String) =
        if (extension.file(file) == null) throw CallError("Could not load file: '$file'.") else extensions.textOf(extension, file)

    private fun reachable(extension: Extension, m: JSONObject): Tab {
        val tab = host.tab(idOf(m))
        if (!host.mayTouch(extension, tab)) throw CallError("Cannot access contents of the page. Extension manifest must request permission to access the respective host.")
        return tab
    }

    /** Whether the main frame is meant, and the other frames that are and have the extension's scripts. */
    private fun targets(extension: Extension, tab: Tab, m: JSONObject): Pair<Boolean, List<End>> {
        val ids = m.optJSONArray("frameIds")?.let { list -> (0 until list.length()).map(list::optInt) }
        return (ids == null || 0 in ids) to host.endsIn(tab, extension, null).filter { it.isScript && !it.isTop && (ids?.contains(it.frameId) ?: m.optBoolean("allFrames")) }
    }

    private fun execute(extension: Extension, m: JSONObject, answer: (Any?) -> Unit, fail: (Throwable) -> Unit) {
        val tab = reachable(extension, m)
        val page = tab.view?.page ?: throw CallError("The tab has no page.")
        val inPage = m.text("world") == "MAIN"
        val function = m.text("func")
        val code = function.ifEmpty { m.text("code") + m.optJSONArray("files")?.strings().orEmpty().joinToString("\n;\n") { textOf(extension, it) + "\n//# sourceURL=${extension.base}${it.trimStart('/')}" } }
        val (main, all) = targets(extension, tab, m)
        val frames = if (inPage) emptyList() else all
        val results = JSONArray()
        var left = frames.size + if (main) 1 else 0
        if (left == 0) return answer(results)
        fun done(frame: Int, value: Any?) {
            val result = JSONObject().put("frameId", frame).put("documentId", "$frame").put("result", value ?: JSONObject.NULL)
            if (frame == 0 && results.length() > 0) JSONArray(listOf(result) + results.objects()).let { for (i in 0 until it.length()) results.put(i, it.get(i)) } else results.put(result)
            if (--left == 0) answer(results)
        }
        frames.forEach { end -> host.run(end, code) { done(end.frameId, it?.opt("value")) } }
        if (!main) return
        val api = if (inPage) "" else extensions.apiCall(extension, true) + "\n"
        val plain = { json: String -> done(0, runCatching { JSONTokener(json).nextValue() }.getOrNull()) }
        val judged = { json: String ->
            val result = runCatching { JSONTokener(json).nextValue() as? JSONObject }.getOrNull()
            if (result?.has("error") == true) fail(CallError(result.text("error"))) else done(0, result?.opt("value"))
        }
        if (function.isEmpty()) { if (inPage) page.evaluateJavascript(code, plain) else page.evaluateJavascript(api + code, extension.world, plain) }
        else if (inPage) page.evaluateJavascript("(() => { try { return { value: $function }; } catch (e) { return { error: String(e) }; } })()", judged)
        else page.callAsyncJavascriptFunction("${api}try { return { value: await ($function) }; } catch (e) { return { error: String(e) }; }", extension.world, judged)
    }

    // ---- declarativeNetRequest

    private fun JSONArray.longs() = (0 until length()).map(::optLong)

    private fun rules(extension: Extension, op: String, m: JSONObject): Any? {
        val off = extension.part("rulesOff")
        val isSession = m.optBoolean("session")
        val known = extension.manifest.ruleSets.map { it.text("id") }
        when (op) {
            "dnr.isRegexSupported" -> return if (ExtensionRules.isSupported(m.text("regex"))) JSONObject().put("isSupported", true)
                else JSONObject().put("isSupported", false).put("reason", "syntaxError")
            "dnr.getEnabledRulesets" -> return JSONArray(extensions.ruleSets(extension))
            "dnr.getDisabledRuleIds" -> return off.optJSONArray(m.text("rulesetId")) ?: JSONArray()
            "dnr.getRules" -> {
                val ids = m.optJSONArray("ids")?.longs()
                return JSONArray((if (isSession) extension.sessionRules else extension.list("rules")).objects().filter { ids == null || it.optLong("id") in ids })
            }
            "dnr.updateEnabledRulesets" -> {
                val on = m.optJSONArray("enable")?.strings().orEmpty()
                val disable = m.optJSONArray("disable")?.strings().orEmpty()
                (on + disable).find { it !in known }?.let { throw CallError("Invalid ruleset id: $it.") }
                val before = extensions.ruleSets(extension)
                val after = (before - disable.toSet() + on).distinct()
                if (after.toSet() == before.toSet()) return null
                extension.state.put("ruleSets", JSONArray(after))
            }
            "dnr.updateStaticRules" -> {
                val id = m.text("rulesetId").takeIf { it in known } ?: throw CallError("Invalid ruleset id: ${m.text("rulesetId")}.")
                val ids = off.optJSONArray(id)?.longs().orEmpty().toSet() + m.optJSONArray("disable")?.longs().orEmpty() - m.optJSONArray("enable")?.longs().orEmpty().toSet()
                off.put(id, JSONArray(ids))
            }
            "dnr.updateRules" -> {
                val remove = m.optJSONArray("remove")?.longs().orEmpty().toSet()
                val rules = (if (isSession) extension.sessionRules else extension.list("rules")).objects().filter { it.optLong("id") !in remove }.toMutableList()
                val ids = rules.mapTo(HashSet()) { it.optLong("id") }
                for (rule in m.optJSONArray("add")?.objects().orEmpty()) {
                    val id = rule.optLong("id")
                    if (id < 1) throw CallError("Rules must have a positive integer id.")
                    if (!ids.add(id)) throw CallError("Rule with id $id does not have a unique ID.")
                    if (rule.optJSONObject("action")?.text("type").isNullOrEmpty()) throw CallError("Rule with id $id does not specify the action type.")
                    val regex = rule.optJSONObject("condition")?.text("regexFilter").orEmpty()
                    if (regex.isNotEmpty() && !ExtensionRules.isSupported(regex)) throw CallError("Rule with id $id specified a non-supported regexFilter.")
                    rules += rule
                }
                if (isSession) extension.sessionRules = JSONArray(rules) else extension.state.put("rules", JSONArray(rules))
            }
            else -> throw CallError("$op is not supported yet")
        }
        extension.save()
        extensions.applyRules(extension)
        return null
    }

    // ---- bookmarks: Chrome's two folders are the favorites and the bookmarks

    private fun bookmarks(extension: Extension, op: String, m: JSONObject): Any? {
        if ("bookmarks" !in extension.manifest.permissions) throw CallError("This extension has no \"bookmarks\" permission.")
        val bookmarks = browser.store.bookmarks
        val roots = mapOf(FAVORITES to R.string.favorites, BOOKMARKS to R.string.bookmarks)
        fun node(item: Bookmark) = JSONObject().put("id", "${item.id}").put("parentId", "${item.folder}").put("index", bookmarks.inside(item.folder).indexOf(item))
            .put("title", item.name).put("syncing", false).putOpt("url", item.url)
        fun children(folder: Long, deep: Boolean): JSONArray = JSONArray(bookmarks.inside(folder).map { item ->
            node(item).also { if (item.url == null && deep) it.put("children", children(item.id, true)) }
        })
        fun root(id: Long, deep: Boolean): JSONObject = if (id == 0L) JSONObject().put("id", "0").put("title", "").put("syncing", false)
            .also { if (deep) it.put("children", JSONArray(roots.keys.map { id -> root(id, true) })) }
        else JSONObject().put("id", "$id").put("parentId", "0").put("index", id - 1).put("title", browser.activity.getString(roots.getValue(id))).put("syncing", false)
            .put("folderType", if (id == FAVORITES) "bookmarks-bar" else "other").also { if (deep) it.put("children", children(id, true)) }
        fun find(id: String, deep: Boolean): JSONObject {
            val number = id.toLongOrNull() ?: -1
            if (number in 0..BOOKMARKS) return root(number, deep)
            val item = bookmarks[number] ?: throw CallError("Can't find bookmark for id.")
            return node(item).also { if (deep && item.url == null) it.put("children", children(item.id, true)) }
        }
        fun item(id: String): Bookmark {
            if ((id.toLongOrNull() ?: -1) in 0..BOOKMARKS) throw CallError("Can't modify the root bookmark folders.")
            return id.toLongOrNull()?.let(bookmarks::get) ?: throw CallError("Can't find bookmark for id.")
        }
        fun folder(id: String) = (id.toLongOrNull() ?: -1).takeIf { it in roots || bookmarks[it]?.url == null && bookmarks[it] != null } ?: throw CallError("Can't find parent bookmark for id.")
        val id = m.text("id")
        return when (op) {
            "bookmarks.getTree" -> JSONArray(listOf(root(0, true)))
            "bookmarks.getSubTree" -> JSONArray(listOf(find(id, true)))
            "bookmarks.get" -> JSONArray(m.getJSONArray("ids").strings().map { find(it, false) })
            "bookmarks.getChildren" -> if (id == "0") JSONArray(roots.keys.map { root(it, false) }) else children(folder(id), false)
            "bookmarks.getRecent" -> JSONArray(bookmarks.pages.sortedByDescending { it.id }.take(m.optInt("n", 10)).map(::node))
            "bookmarks.search" -> {
                val query = m.getJSONObject("query")
                val words = query.text("query").lowercase().split(' ').filter(String::isNotEmpty)
                JSONArray((bookmarks.folders + bookmarks.pages).filter { item ->
                    words.all { it in item.name.lowercase() || it in item.url.orEmpty().lowercase() } &&
                        (!query.has("url") || item.url == query.text("url")) && (!query.has("title") || item.name == query.text("title"))
                }.map(::node))
            }
            "bookmarks.create" -> {
                val asked = m.getJSONObject("bookmark")
                val parent = folder(if (asked.has("parentId") && !asked.isNull("parentId")) asked.get("parentId").toString() else "$BOOKMARKS")
                node(bookmarks.add(parent, asked.text("title"), asked.text("url").ifEmpty { null }))
            }
            "bookmarks.update" -> {
                val item = item(id)
                val changes = m.getJSONObject("changes")
                bookmarks.change(item.id, if (changes.has("title")) changes.text("title") else item.name, if (changes.has("url")) changes.text("url") else item.url)
                find(id, false)
            }
            "bookmarks.move" -> {
                val item = item(id)
                val destination = m.getJSONObject("destination")
                if (destination.has("parentId")) bookmarks.move(item.id, folder(destination.get("parentId").toString()))
                find(id, false)
            }
            "bookmarks.remove", "bookmarks.removeTree" -> {
                val item = item(id)
                if (op == "bookmarks.remove" && bookmarks.inside(item.id).isNotEmpty()) throw CallError("Can't remove non-empty folder (use recursive to remove a folder and its contents).")
                bookmarks.remove(item.id)
                null
            }
            else -> throw CallError("$op is not supported yet")
        }
    }

    /** The bookmarks changed, whoever did it. */
    fun bookmarkChanged(kind: String, item: Bookmark, before: Bookmark?, at: Int) {
        val node = JSONObject().put("id", "${item.id}").put("parentId", "${item.folder}").put("index", at).put("title", item.name).putOpt("url", item.url)
        val id = "${item.id}"
        for (extension in extensions.enabled) if ("bookmarks" in extension.manifest.permissions) when (kind) {
            "onCreated" -> host.emit(extension, "bookmarks.onCreated", id, node)
            "onRemoved" -> host.emit(extension, "bookmarks.onRemoved", id, JSONObject().put("parentId", "${item.folder}").put("index", at).put("node", node))
            "onChanged" -> host.emit(extension, "bookmarks.onChanged", id, JSONObject().put("title", item.name).putOpt("url", item.url))
            "onMoved" -> host.emit(extension, "bookmarks.onMoved", id, JSONObject().put("parentId", "${item.folder}").put("index", at).put("oldParentId", "${before?.folder}").put("oldIndex", 0))
        }
    }

    // ---- history

    private fun visitedJson(it: Visited) = JSONObject().put("id", it.url.hashCode().toString()).put("url", it.url).put("title", it.title)
        .put("lastVisitTime", it.lastVisit).put("visitCount", it.visits).put("typedCount", 0)

    private fun history(extension: Extension, op: String, details: JSONObject): Any? {
        if ("history" !in extension.manifest.permissions) throw CallError("This extension has no \"history\" permission.")
        val history = browser.history
        val now = System.currentTimeMillis().toDouble()
        val url = details.text("url")
        fun removed(all: Boolean, urls: List<String>) {
            for (it in extensions.enabled) if ("history" in it.manifest.permissions) host.emit(it, "history.onVisitRemoved", JSONObject().put("allHistory", all).put("urls", JSONArray(urls)))
        }
        when (op) {
            "history.search" -> {
                val from = details.optDouble("startTime", now - DAY)
                val to = details.optDouble("endTime", now)
                return JSONArray(history.newest(details.text("text")).filter { it.lastVisit >= from && it.lastVisit <= to }.take(details.optInt("maxResults", 100).let { if (it == 0) Int.MAX_VALUE else it }).map(::visitedJson))
            }
            "history.getVisits" -> return JSONArray(history.newest().filter { it.url == url }.map {
                JSONObject().put("id", it.url.hashCode().toString()).put("visitId", "1").put("visitTime", it.lastVisit).put("referringVisitId", "0").put("transition", "link").put("isLocal", true)
            })
            "history.addUrl" -> history.visit(url)
            "history.deleteUrl" -> { history.remove(url); removed(false, listOf(url)) }
            "history.deleteRange" -> {
                val from = details.optDouble("startTime", 0.0)
                val to = details.optDouble("endTime", now)
                val gone = history.newest().filter { it.lastVisit >= from && it.lastVisit <= to }.map { it.url }
                gone.forEach(history::remove)
                removed(false, gone)
            }
            "history.deleteAll" -> { history.clear(); removed(true, emptyList()) }
            else -> throw CallError("$op is not supported yet")
        }
        return null
    }

    // ---- notifications

    private fun tagOf(extension: Extension, id: String) = "${extension.id}/$id"

    private fun shown(extension: Extension) = manager.activeNotifications.filter { it.notification.channelId == CHANNEL && it.tag?.startsWith(extension.id + "/") == true }

    private fun notifications(extension: Extension, op: String, m: JSONObject): Any? {
        val id = m.text("id").ifEmpty { if (op == "notifications.create") java.util.UUID.randomUUID().toString() else "" }
        val tag = tagOf(extension, id)
        when (op) {
            "notifications.getAll" -> return JSONObject().also { all -> shown(extension).forEach { all.put(it.tag.substringAfter('/'), true) } }
            "notifications.clear" -> {
                if (shown(extension).none { it.tag == tag }) return false
                manager.cancel(tag, 0)
                host.emit(extension, "notifications.onClosed", id, false)
                return true
            }
        }
        if ("notifications" !in extension.manifest.permissions) throw CallError("This extension has no \"notifications\" permission.")
        if (op == "notifications.update" && shown(extension).none { it.tag == tag }) return false
        val options = m.optJSONObject("options") ?: JSONObject()
        browser.activity.askOnce(Manifest.permission.POST_NOTIFICATIONS)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, browser.activity.getString(R.string.extensions), NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(browser.activity, MainActivity::class.java).setAction(ACTION_OPEN).setData(Uri.fromParts(EXTENSION_SCHEME, extension.id, null)).setIdentifier(id)
        val text = options.text("message")
        manager.notify(tag, 0, Notification.Builder(browser.activity, CHANNEL).setSmallIcon(R.drawable.notification).setSubText(extension.name)
            .setContentTitle(options.text("title")).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setLargeIcon(extension.file(options.text("iconUrl").removePrefix(extension.base))?.let { runCatching { BitmapFactory.decodeFile(it.path) }.getOrNull() })
            .setContentIntent(PendingIntent.getActivity(browser.activity, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).setAutoCancel(true).build())
        return if (op == "notifications.create") id else true
    }

    /** The user tapped a notification. */
    fun notificationTapped(extension: Extension, id: String) {
        host.emit(extension, "notifications.onClicked", id)
        host.emit(extension, "notifications.onClosed", id, true)
    }

    companion object { const val ACTION_OPEN = "io.github.aftercolour.lyra.EXTENSION_NOTIFICATION" }
}
