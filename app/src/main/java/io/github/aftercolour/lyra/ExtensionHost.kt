package io.github.aftercolour.lyra

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import org.wpewebkit.wpeview.WPECallback
import org.wpewebkit.wpeview.WPEDownload
import org.wpewebkit.wpeview.WPEResourceRequest
import org.wpewebkit.wpeview.WPEScriptMessage
import org.wpewebkit.wpeview.WPEUserScript
import org.wpewebkit.wpeview.WebChromeClient
import org.wpewebkit.wpeview.WebPage
import org.wpewebkit.wpeview.WebPageClient
import org.wpewebkit.wpeview.WebView
import org.wpewebkit.wpeview.WebViewClient

private const val TAG = "LyraExtensions"
private const val IDLE = 60_000L
private const val MOST_WAITING = 500
// What scripts in web pages may ask for. All else is for the extension's own pages.
private val FOR_SCRIPTS = setOf("storage.get", "storage.set", "storage.remove", "storage.clear", "runtime.sendMessage")

/** What an extension's script gets as the message of its error. */
internal class CallError(text: String) : Exception(text)

/** One of the places where an extension has its API: a page of its own, or a frame of a web page with its scripts. */
internal class End(val id: String, val extension: Extension, val isScript: Boolean, val tab: Tab?, val page: WebPage?,
                   val isTop: Boolean, val url: String, val frameId: Int, val listens: MutableSet<String>) {
    /** What it asked last, which Lyra answers once there is something to tell. */
    var waiting: WPEScriptMessage? = null
    val queue = ArrayDeque<JSONArray>()
}

/** A page of an extension that Lyra shows over the web page: what its button opens, or its options. */
class ExtensionPage internal constructor(val extension: Extension, val view: WebView, val isPopup: Boolean) {
    /** How high the page is, in its own pixels, once that is known. */
    var height by mutableIntStateOf(0)
        internal set
    var title by mutableStateOf("")
        internal set
}

/**
 * Runs the extensions: keeps their background pages, and carries what their pages and scripts ask and tell.
 *
 * Lyra can run scripts in the main frame of a page only. So each [End] always has a question open, and Lyra calls it by
 * answering that. extension-api.js is the other side.
 */
internal class ExtensionHost(val browser: Browser, val extensions: Extensions) {
    private class Call(val ends: MutableSet<End>, val answer: (Any?) -> Unit)
    private class Port(val opener: End, val others: MutableSet<End>)
    private class Background(val page: WebPage) {
        var ready = false
        var lastUse = now()
        val queue = ArrayDeque<() -> Unit>()
    }

    private val handler = Handler(Looper.getMainLooper())
    private val ends = LinkedHashMap<String, End>()
    private val calls = HashMap<Int, Call>()
    private val runs = HashMap<Int, Pair<End, (JSONObject?) -> Unit>>()
    private val ports = HashMap<Int, Port>()
    private val backgrounds = HashMap<String, Background>()
    private val crashes = HashMap<String, Int>()
    private var nextId = 1
    private var nextFrame = 1
    val api = ExtensionCalls(this)
    val actions = ExtensionActions(this)
    val requests = ExtensionRequests(this)
    // The windows of sites have none.
    private var stopped = browser.site != null

    /** Begins with the window. */
    fun start() {
        extensions.host = this
        extensions.start()
        for (extension in extensions.enabled) {
            start(extension)
            emit(extension, "runtime.onStartup")
        }
        handler.postDelayed(::tidy, IDLE / 2)
    }

    /** Nothing of the extensions runs until [resume]. */
    fun pause() {
        stopped = true
        for (extension in extensions.enabled) stop(extension)
    }

    fun resume() {
        stopped = browser.site != null
        for (extension in extensions.enabled) start(extension)
    }

    fun destroy() {
        stopped = true
        handler.removeCallbacksAndMessages(null)
        browser.extensionPage?.let(::close)
        backgrounds.values.toList().forEach { it.page.destroy() }
        backgrounds.clear()
        extensions.writeAll()
        if (extensions.host === this) extensions.host = null
    }

    /** Starts what runs in the background, after an installation with the [reason] for it. */
    fun start(extension: Extension, reason: String? = null, former: String? = null) {
        if (reason != null) {
            extension.state.remove("wakes")
            extension.save()
        }
        // Loads do not wait for a page to start: it has to be there before them.
        val isEarly = !extension.manifest.isLazy || "webRequest" in extension.manifest.permissions
        if (reason != null || isEarly || !extension.state.has("wakes")) whenReady(extension) {
            if (reason != null) emit(extension, "runtime.onInstalled", JSONObject().put("reason", reason).putOpt("previousVersion", former))
        }
        scheduleAlarms()
    }

    /** Ends all that runs of it. Its scripts in web pages lose their connection. */
    fun stop(extension: Extension) {
        browser.extensionPage?.takeIf { it.extension === extension }?.let(::close)
        stopBackground(extension)
        ends.values.filter { it.extension === extension }.forEach(::drop)
        actions.forget(extension)
        crashes.remove(extension.id)
    }

    // ---- the background page

    private fun whenReady(extension: Extension, then: () -> Unit) {
        val background = backgrounds[extension.id] ?: startBackground(extension) ?: return then()
        background.lastUse = now()
        if (background.ready) then() else background.queue += then
    }

    private fun startBackground(extension: Extension): Background? {
        if (extension.manifest.background == null || !extension.enabled || stopped) return null
        val page = WebPage(extensions.webContext)
        val background = Background(page)
        backgrounds[extension.id] = background
        equip(extension, page)
        page.setClient(object : WebPageClient() {
            override fun shouldOverrideUrlLoading(page: WebPage, request: WPEResourceRequest) = !isOwn(extension, request.url.toString(), request.isForMainFrame)
            override fun onPageFinished(page: WebPage, url: String) {
                // WebKit may still have modules to run, after which the page that Lyra made says so itself.
                if (url.startsWith(extension.base)) handler.postDelayed({ if (backgrounds[extension.id] === background) background.start(extension) }, if (url.endsWith(BACKGROUND_PAGE)) 5000 else 300)
            }
            override fun onWebProcessTerminated(page: WebPage, reason: Int) {
                Log.w(TAG, "${extension.name}: its background page ended ($reason)")
                val count = (crashes[extension.id] ?: 0) + 1
                crashes[extension.id] = count
                handler.post {
                    if (backgrounds[extension.id] !== background) return@post
                    stopBackground(extension)
                    if (!extension.manifest.isLazy && count <= 3) handler.postDelayed({ if (extension in extensions.enabled) whenReady(extension) {} }, 2000L * count)
                }
            }
        })
        val own = extension.manifest.background.text("page")
        page.loadUrl(if (own.isNotEmpty()) extension.resolve(own) else extension.base + BACKGROUND_PAGE)
        return background
    }

    /** It has run its scripts, and hears what waited for that. */
    private fun Background.start(extension: Extension) {
        if (ready) return
        ready = true
        lastUse = now()
        if (extension.manifest.isLazy) keepWakes(extension)
        while (queue.isNotEmpty()) queue.removeFirst()()
    }

    private fun stopBackground(extension: Extension) {
        val background = backgrounds.remove(extension.id) ?: return
        ends.values.filter { it.page === background.page }.forEach(::drop)
        background.page.destroy()
        // What still waits for the page finds nobody there.
        while (background.queue.isNotEmpty()) background.queue.removeFirst()()
    }

    private fun backgroundOf(end: End) = backgrounds[end.extension.id]?.takeIf { it.page === end.page }

    /** Which events start the background page again. Those that it listened to once go on doing so, as it may do it late. */
    private fun keepWakes(extension: Extension) {
        val page = backgrounds[extension.id]?.page
        val before = extension.state.optJSONArray("wakes")?.strings()
        val now = before.orEmpty().toSet() + ends.values.filter { it.page === page }.flatMap { it.listens }
        if (before != null && now.size == before.size) return
        extension.state.put("wakes", JSONArray(now))
        extension.save()
    }

    /** Whether the background page has to load before it hears of the event. */
    private fun isAsleep(extension: Extension, event: String): Boolean {
        val background = backgrounds[extension.id]
        if (background != null) return !background.ready
        return extension.enabled && extension.manifest.background != null &&
            extension.state.optJSONArray("wakes")?.strings()?.contains(event) != false
    }

    private fun tidy() {
        for (extension in extensions.enabled) {
            val background = backgrounds[extension.id] ?: continue
            if (!extension.manifest.isLazy || !background.ready || now() - background.lastUse < IDLE || requests.keeps(background.page)) continue
            fun isOfIt(end: End) = end.page === background.page
            if (calls.values.none { it.ends.any(::isOfIt) } && ports.values.none { isOfIt(it.opener) || it.others.any(::isOfIt) }) stopBackground(extension)
        }
        handler.postDelayed(::tidy, IDLE / 2)
    }

    // ---- pages of extensions

    /** Lets the page of the extension be one: with the API, and past the limits that other sites set. */
    private fun equip(extension: Extension, page: WebPage, more: List<WPEUserScript> = emptyList()) {
        if (!extension.manifest.isForFirefox) page.settings.userAgentString = AGENT
        page.setUserScripts(listOf(extensions.apiScript(extension)) + more)
        page.setScriptMessageHandler(MESSAGE_HANDLER, listOf(null)) { _, message -> receive(null, page, message) }
        page.setCorsAllowlist(extension.manifest.hosts.flatMap(::patterns))
    }

    private fun isOwn(extension: Extension, url: String, isMain: Boolean) =
        url.startsWith(extension.base) || url == "about:blank" || (!isMain && Regex("(https?|data|blob|about):.*", RegexOption.DOT_MATCHES_ALL).matches(url))

    /** Shows a page of the extension over the web page. */
    fun open(extension: Extension, url: String, isPopup: Boolean) {
        browser.extensionPage?.let(::close)
        browser.menu = false
        val view = WebView(browser.activity, extensions.webContext)
        val shown = ExtensionPage(extension, view, isPopup)
        val page = view.page ?: return view.destroy()
        browser.frames.apply(view)
        equip(extension, page, if (isPopup) listOf(WPEUserScript(MEASURE.replace("%TOKEN%", extension.pageToken), true, true, null, listOf(extension.base + "*"), emptyList())) else emptyList())
        view.setWebViewClient(object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WPEResourceRequest): Boolean {
                val address = request.url.toString()
                if (!request.isForNewWindow && isOwn(extension, address, request.isForMainFrame)) return false
                // A link out of the extension is for a tab.
                view.post { openAddress(extension, address, true) }
                return true
            }
            override fun onDownloadStart(view: WebView, download: WPEDownload) {
                browser.selected?.let { browser.begin(download, it) } ?: download.cancel()
            }
            override fun onWebProcessTerminated(view: WebView, reason: Int) { view.post { close(shown) } }
        })
        view.setWebChromeClient(object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView, title: String) { shown.title = title }
            override fun onCloseWindow(window: WebView) { window.post { close(shown) } }
            override fun onShowFileChooser(webView: WebView, fileChooserParams: FileChooserParams, filePathCallback: WPECallback<Array<String>>): Boolean {
                browser.activity.chooseFiles(fileChooserParams.acceptTypes, fileChooserParams.mode == FileChooserParams.MODE_OPEN_MULTIPLE) { filePathCallback.onResult(it) }
                return true
            }
        })
        view.loadUrl(extension.resolve(url))
        browser.extensionPage = shown
    }

    fun close(shown: ExtensionPage) {
        if (browser.extensionPage !== shown) return
        browser.extensionPage = null
        val page = shown.view.page
        ends.values.filter { it.page === page }.forEach(::drop)
        (shown.view.parent as? android.view.ViewGroup)?.removeView(shown.view)
        // It may be one of its messages that has it closed.
        handler.post { shown.view.destroy() }
    }

    /** Opens an address that the extension names. Gives the tab, or null for a page of its own. */
    fun openAddress(extension: Extension, address: String, active: Boolean): Tab? {
        val url = extension.resolve(address)
        if (url.startsWith(extension.base)) {
            open(extension, url, false)
            return null
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) throw CallError("Lyra does not open this address: ${url.take(100)}")
        browser.extensionPage?.takeIf { active }?.let(::close)
        return browser.openFromExtension(url, active)
    }

    // ---- what tabs tell

    /** Connects the page of an ordinary tab with the extensions, again after they change. */
    fun attach(tab: Tab, view: WebView) {
        val page = view.page ?: return
        page.setScriptMessageHandler(MESSAGE_HANDLER, extensions.worlds()) { _, message -> receive(tab, null, message) }
        extensions.listenToStores(page) { browser.addExtension(it) }
        requests.attach(tab, view)
    }

    /** The page of the tab is gone. */
    fun leave(tab: Tab) {
        ends.values.filter { it.tab === tab }.forEach(::drop)
        requests.leave(tab)
    }

    /** A number for a frame other than the main one of its page. */
    fun newFrame() = nextFrame++

    fun tabChanged(tab: Tab, change: JSONObject) {
        if (tab.isPrivate) return
        if (change.text("status") == "loading") {
            actions.leavePage(tab)
            // The styles that extensions gave the former page.
            tab.view?.page?.removeAddedUserStyles()
        }
        everyone("tabs.onUpdated") { arrayOf(tab.id, JSONObject().also { own ->
            for (key in change.keys()) if (key == "status" || maySee(it, tab)) own.put(key, change.get(key))
        }, tabJson(it, tab)) }
    }
    fun tabCreated(tab: Tab) { if (!tab.isPrivate) everyone("tabs.onCreated") { arrayOf(tabJson(it, tab)) } }
    fun tabSelected(tab: Tab) {
        if (tab.isPrivate) return
        everyone("tabs.onActivated") { arrayOf(JSONObject().put("tabId", tab.id).put("windowId", 1)) }
    }
    fun tabClosed(tab: Tab) {
        if (tab.isPrivate) return
        actions.closeTab(tab)
        everyone("tabs.onRemoved") { arrayOf(tab.id, JSONObject().put("windowId", 1).put("isWindowClosing", false)) }
    }

    /** Whether the extension may know what the tab shows. */
    fun maySee(extension: Extension, tab: Tab) = "tabs" in extension.manifest.permissions || mayTouch(extension, tab)

    /** Whether it may run scripts there: on sites that it asked for, and where the user called it. */
    fun mayTouch(extension: Extension, tab: Tab) = extension.mayTouch(tab.url.orEmpty()) || actions.isCalled(extension, tab)

    val openTabs get() = browser.tabs.filter { !it.isPrivate }

    fun tabJson(extension: Extension, tab: Tab): JSONObject {
        val isActive = tab === browser.selected
        val json = JSONObject().put("id", tab.id).put("index", openTabs.indexOf(tab)).put("windowId", 1).put("active", isActive).put("highlighted", isActive)
            .put("selected", isActive).put("pinned", false).put("incognito", false).put("status", if (tab.progress < 100) "loading" else "complete")
            .put("audible", tab.view?.isPlayingAudio == true).put("mutedInfo", JSONObject().put("muted", false)).put("discarded", tab.view == null)
            .put("autoDiscardable", true).put("groupId", -1).put("lastAccessed", System.currentTimeMillis())
        tab.view?.let { json.put("width", pixels(it.width)).put("height", pixels(it.height)) }
        tab.opener?.let { json.put("openerTabId", it) }
        if (maySee(extension, tab)) json.put("url", tab.url ?: "about:blank").put("title", tab.title)
        return json
    }

    fun pixels(size: Int) = (size / browser.activity.resources.displayMetrics.density).toInt()

    // ---- events

    private fun everyone(event: String, args: (Extension) -> Array<Any?>) {
        for (extension in extensions.enabled) if (isAsleep(extension, event) || ends.values.any { it.extension === extension && event in it.listens })
            emit(extension, event, *args(extension))
    }

    /** Tells the pages and the scripts of the extension that listen. Its background page starts for it if it has to. */
    fun emit(extension: Extension, event: String, vararg args: Any?) {
        val list = JSONArray(args.map { it ?: JSONObject.NULL })
        val page = if (isAsleep(extension, event)) {
            whenReady(extension) { val own = backgrounds[extension.id]?.page; ends.values.filter { own != null && it.page === own && event in it.listens }.forEach { send(it, "event", event, list) } }
            backgrounds[extension.id]?.page
        } else null
        ends.values.filter { it.extension === extension && event in it.listens && (page == null || it.page !== page) }.forEach { send(it, "event", event, list) }
    }

    fun send(end: End, vararg call: Any?) {
        if (ends[end.id] !== end) return
        if (end.queue.size >= MOST_WAITING) return drop(end)
        backgroundOf(end)?.lastUse = now()
        end.queue += JSONArray(call.map { it ?: JSONObject.NULL })
        flush(end)
    }

    private fun flush(end: End) {
        val waiting = end.waiting ?: return
        if (end.queue.isEmpty()) return
        end.waiting = null
        waiting.respond(JSONObject().put("value", JSONArray(end.queue)).toString())
        end.queue.clear()
    }

    private fun drop(end: End) {
        if (ends.remove(end.id, end).not()) return
        end.waiting?.respond(null)
        end.waiting = null
        requests.forget(end)
        for ((id, call) in calls.toList()) if (call.ends.remove(end) && call.ends.isEmpty()) { calls.remove(id); call.answer(JSONObject.NULL) }
        for ((id, run) in runs.toList()) if (run.first === end) { runs.remove(id); run.second(null) }
        for ((id, port) in ports.toList()) closePort(id, port, end)
    }

    // ---- messages

    /** The extension's ends that listen, once its background page is there if that is one of them. */
    fun listeners(extension: Extension, event: String, then: (List<End>) -> Unit) {
        val find = { then(ends.values.filter { it.extension === extension && it.tab == null && event in it.listens }) }
        if (isAsleep(extension, event)) whenReady(extension, find) else find()
    }

    fun endsIn(tab: Tab, extension: Extension, frameId: Int?) =
        ends.values.filter { it.tab === tab && it.extension === extension && (frameId == null || it.frameId == frameId) }

    /** Brings a message to the ends and their answer back: the first one counts. */
    fun deliver(from: End, to: List<End>, message: Any?, answer: (Any?) -> Unit) {
        if (to.isEmpty()) throw CallError("Could not establish connection. Receiving end does not exist.")
        val id = nextId++
        calls[id] = Call(to.toMutableSet(), answer)
        val sender = senderJson(from)
        to.forEach { send(it, "message", id, message, sender) }
    }

    private fun senderJson(end: End): JSONObject {
        val json = JSONObject().put("id", end.extension.id).put("url", end.url).put("origin", Uri.parse(end.url).let { "${it.scheme}://${it.encodedAuthority}" })
        if (end.tab != null) json.put("tab", tabJson(end.extension, end.tab).put("url", end.tab.url.orEmpty())).put("frameId", end.frameId)
        return json
    }

    /** Runs a script in a frame that has the extension's scripts. */
    fun run(end: End, code: String, done: (JSONObject?) -> Unit) {
        val id = nextId++
        runs[id] = end to done
        send(end, "run", id, code)
    }

    fun connect(from: End, to: List<End>, name: String, answer: (Any?) -> Unit) {
        val id = nextId++
        answer(JSONObject().put("id", id).put("alone", to.isEmpty()))
        if (to.isEmpty()) return
        ports[id] = Port(from, to.toMutableSet())
        val sender = senderJson(from)
        to.forEach { send(it, "portConnect", id, name, sender) }
    }

    private fun closePort(id: Int, port: Port, by: End) {
        if (by === port.opener) {
            ports.remove(id)
            port.others.forEach { send(it, "portDisconnect", id) }
        } else if (port.others.remove(by) && port.others.isEmpty()) {
            ports.remove(id)
            send(port.opener, "portDisconnect", id)
        }
    }

    /** A script of an extension asks for something, in the page of the tab or in a page of the extension. */
    private fun receive(from: Tab?, page: WebPage?, message: WPEScriptMessage) {
        val m = runCatching { JSONObject(message.body) }.getOrNull() ?: return message.respond(null)
        val op = m.text("op")
        val token = m.text("token")
        val extension = extensions.enabled.find { it.scriptToken == token || it.pageToken == token } ?: return message.respond("""{"error":"the extension is off"}""")
        val isScript = token == extension.scriptToken
        val id = m.text("me")
        if (op == "hello") {
            hello(id, extension, isScript, from, page, m)
            return message.respond("{}")
        }
        if (op == "popup.size") {
            browser.extensionPage?.takeIf { it.view.page === page }?.height = m.optInt("h")
            return message.respond("{}")
        }
        val end = ends[id]?.takeIf { it.extension === extension && it.isScript == isScript } ?: return message.respond(if (op == "wait" || op == "bye" || op == "listen") null else """{"error":"the page is gone"}""")
        if (op != "wait" && op != "debug.log") backgroundOf(end)?.lastUse = now()
        when (op) {
            "wait" -> {
                end.waiting?.respond(null)
                end.waiting = message
                return flush(end)
            }
            "bye" -> drop(end)
            "loaded" -> backgroundOf(end)?.start(extension)
            "listen" -> {
                if (m.optBoolean("on")) end.listens += m.text("name") else end.listens -= m.text("name")
                if (backgroundOf(end)?.ready == true && extension.manifest.isLazy) keepWakes(extension)
            }
            "message.reply" -> {
                val call = calls[m.optInt("callId")]
                if (call != null && call.ends.remove(end)) {
                    if (m.optBoolean("answered")) { calls.remove(m.optInt("callId")); call.answer(m.opt("value")) }
                    else if (call.ends.isEmpty()) { calls.remove(m.optInt("callId")); call.answer(JSONObject.NULL) }
                }
            }
            "script.done" -> runs.remove(m.optInt("id"))?.second?.invoke(m)
            "port.post" -> ports[m.optInt("id")]?.let { port ->
                if (end === port.opener) port.others.forEach { send(it, "portMessage", m.optInt("id"), m.opt("message")) }
                else if (end in port.others) send(port.opener, "portMessage", m.optInt("id"), m.opt("message"))
            }
            "port.close" -> ports[m.optInt("id")]?.let { closePort(m.optInt("id"), it, end) }
            "debug.log" -> Log.i(TAG, "${extension.name} ${m.text("url")} ${m.text("level")}: ${m.text("text")}")
            else -> {
                var isOpen = true
                // Undefined is no value at all.
                val answer = { value: Any? -> if (isOpen) { isOpen = false; message.respond(if (value == null) "{}" else JSONObject().put("value", value).toString()) } }
                val fail = { error: Throwable -> if (isOpen) { isOpen = false; message.respond(JSONObject().put("error", error.message ?: "$error").toString()) } }
                try {
                    if (op == "port.connect") connectFrom(end, m, answer, fail)
                    else if (isScript && op !in FOR_SCRIPTS) throw CallError("$op is not available to content scripts")
                    else api.run(end, op, m, answer, fail)
                } catch (error: CallError) { fail(error) } catch (error: org.json.JSONException) { fail(error) }
                return
            }
        }
        message.respond("{}")
    }

    private fun connectFrom(end: End, m: JSONObject, answer: (Any?) -> Unit, fail: (Throwable) -> Unit) {
        if (m.has("tabId") && !end.isScript) {
            val tab = tab(m.optLong("tabId"))
            return connect(end, endsIn(tab, end.extension, if (m.has("frameId")) m.optInt("frameId") else null).filter { it !== end && "runtime.onConnect" in it.listens }, m.text("name"), answer)
        }
        listeners(end.extension, "runtime.onConnect") { to ->
            if (ends[end.id] !== end) fail(CallError("the page is gone")) else connect(end, to.filter { it !== end }, m.text("name"), answer)
        }
    }

    private fun hello(id: String, extension: Extension, isScript: Boolean, from: Tab?, page: WebPage?, m: JSONObject) {
        val isTop = m.optBoolean("top")
        val url = m.text("url")
        // A window that a page opened shares its messages with it.
        val tab = from?.let { tab -> browser.tabs.filter { it.content === tab.content }.let { same -> if (same.size > 1 && isTop) same.find { it.view?.url == url } else null } ?: tab }
        if (isTop && !m.optBoolean("again")) ends.values.filter { it.extension === extension && it.tab === tab && it.page === page && it.isScript == isScript }.forEach(::drop)
        ends[id]?.let(::drop)
        ends[id] = End(id, extension, isScript, tab, page, isTop, url, if (isTop) 0 else requests.frameOf(tab, url) ?: newFrame(), m.optJSONArray("listens")?.strings().orEmpty().toMutableSet())
    }

    /** The tab that an extension means, or the one that the user sees. */
    fun tab(id: Long?): Tab =
        (if (id == null) browser.selected?.takeIf { !it.isPrivate } else openTabs.find { it.id == id }) ?: throw CallError(if (id == null) "No current tab." else "No tab with id: $id.")

    // ---- alarms

    private val ring = Runnable {
        val time = System.currentTimeMillis()
        for (extension in extensions.enabled) {
            val alarms = extension.state.optJSONObject("alarms") ?: continue
            for (name in alarms.keys().asSequence().toList()) {
                val alarm = alarms.getJSONObject(name)
                val at = alarm.optLong("scheduledTime")
                if (at > time) continue
                val told = JSONObject(alarm.toString())
                val period = (alarm.optDouble("periodInMinutes", 0.0) * 60_000).toLong()
                // One that was missed several times rings once.
                if (period > 0) alarm.put("scheduledTime", at + period * ((time - at) / period + 1)) else alarms.remove(name)
                extension.save()
                emit(extension, "alarms.onAlarm", told)
            }
        }
        scheduleAlarms()
    }

    fun scheduleAlarms() {
        handler.removeCallbacks(ring)
        val next = extensions.enabled.mapNotNull { it.state.optJSONObject("alarms") }
            .flatMap { alarms -> alarms.keys().asSequence().map { alarms.getJSONObject(it).optLong("scheduledTime") } }.minOrNull() ?: return
        handler.postDelayed(ring, (next - System.currentTimeMillis()).coerceIn(50, 3_600_000))
    }

    /** Starts the extension again, as it asks for that itself. */
    fun restart(extension: Extension) {
        handler.post {
            stopBackground(extension)
            extension.state.remove("wakes")
            if (extension.enabled) start(extension)
        }
    }

    private companion object { fun now() = android.os.SystemClock.elapsedRealtime() }
}

// Tells how high the page is, as it changes.
private const val MEASURE = """(() => {
  const bridge = window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.lyraExt;
  if (!bridge || window.top !== window) return;
  let last = 0;
  const measure = () => {
    const body = document.body;
    if (!body) return;
    let h = document.compatMode === "BackCompat" ? 0 : document.documentElement.getBoundingClientRect().height;
    for (const child of body.children) h = Math.max(h, child.getBoundingClientRect().bottom + scrollY);
    h = Math.ceil(h + (parseFloat(getComputedStyle(body).marginBottom) || 0) + (parseFloat(getComputedStyle(body).paddingBottom) || 0));
    if (h === last) return;
    last = h;
    bridge.postMessage(JSON.stringify({ op: "popup.size", token: "%TOKEN%", me: "", h }));
  };
  measure();
  const sizes = new ResizeObserver(measure);
  sizes.observe(document.documentElement);
  sizes.observe(document.body);
  new MutationObserver(measure).observe(document.documentElement, { childList: true, subtree: true, attributes: true, characterData: true });
  for (const t of [50, 200, 600, 1500]) setTimeout(measure, t);
})()"""
