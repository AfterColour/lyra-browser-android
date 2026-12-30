package io.github.aftercolour.lyra

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.wpewebkit.wpeview.WebPage
import org.wpewebkit.wpeview.WebView
import java.util.concurrent.Executors

/** How long a load waits for an extension that does not answer. */
private const val PATIENCE = 2000L
/** What only informs goes out in lots, so that the extension has time for the loads that wait. */
private const val LOT = 15L
private const val MOST_LOADS = 4000
/** How many calls may wait for a page of an extension that does not take them before loads go on without it. */
private const val BUSY = 200

private const val BEFORE_REQUEST = 1
private const val BEFORE_HEADERS = 2
private const val SEND_HEADERS = 3
private const val HEADERS_RECEIVED = 4
private const val RESPONSE_STARTED = 5
private const val BEFORE_REDIRECT = 6
private const val ENDED = 7

private typealias Headers = List<Pair<String, String>>

/**
 * chrome.webRequest: tells the extensions of the loads of the tabs, and lets them block, redirect and change these.
 *
 * WebKit asks about every load of a tab while some extension listens. Each goes through the stages above, and waits at
 * those where a listener may decide.
 */
internal class ExtensionRequests(private val host: ExtensionHost) {
    private class Listener(val id: Int, val end: End, val event: String, val urls: List<String>, val types: Set<String>, val tab: Long?,
                           val decides: Boolean, val wantsHeaders: Boolean)

    /** A load of a page, until it ends. */
    private class Load(val tab: Tab, val id: String, var url: String, val method: String, val type: String, val initiator: String, val frame: Int, val parent: Int,
                       val document: String, val headers: Headers) { var status = 0 }

    /** One question of WebKit about a load. */
    private inner class Question(val id: Int, val load: Load, val page: WebPage, val decision: Long, val event: String, val headers: Headers) {
        var stage = 0
        var pending = 0
        var isBlocked = false
        var redirect = ""
        var changed: Headers? = null
        var newUrl = ""
        val late = Runnable { pending = 0; run(this) }
    }

    private class Frame(val number: Int) { var url = "" }

    private val handler = Handler(Looper.getMainLooper())
    private val listeners = mutableListOf<Listener>()
    private val loads = LinkedHashMap<Pair<WebPage, Long>, Load>()
    private val questions = HashMap<Int, Question>()
    private val frames = HashMap<Tab, HashMap<Long, Frame>>()
    private val news = LinkedHashMap<End, JSONArray>()
    private var isTold = false
    private var lastQuestion = 0
    private val readers = Executors.newSingleThreadExecutor()
    private var isOn = false

    /** Whether something in the page listens, which then has to stay. */
    fun keeps(page: WebPage) = listeners.any { it.end.page === page }

    fun run(end: End, op: String, m: JSONObject): Any? {
        val permissions = end.extension.manifest.permissions
        when (op) {
            "webRequest.listen" -> {
                if ("webRequest" !in permissions) throw CallError("This extension has no \"webRequest\" permission.")
                val filter = m.optJSONObject("filter") ?: JSONObject()
                listeners += Listener(m.optInt("id"), end, m.text("event"), filter.optJSONArray("urls")?.strings().orEmpty(), filter.optJSONArray("types")?.strings().orEmpty().toSet(),
                    filter.optLong("tabId", -1).takeIf { it >= 0 }, m.optBoolean("blocking") && "webRequestBlocking" in permissions, m.optBoolean("headers"))
                update()
            }
            "webRequest.unlisten" -> { listeners.removeAll { it.end === end && it.id == m.optInt("id") }; update() }
            "webRequest.reply" -> {
                val question = questions[m.optInt("callId")]
                if (question != null && question.stage == m.optInt("stage") && question.pending > 0) {
                    m.optJSONObject("response")?.let { question.take(it) }
                    if (--question.pending == 0) run(question)
                }
            }
            else -> throw CallError("$op is not supported yet")
        }
        return null
    }

    private fun Question.take(answer: JSONObject) {
        if (answer.optBoolean("cancel")) isBlocked = true
        if (redirect.isEmpty()) redirect = answer.text("redirectUrl")
        val isResponse = event == "response"
        answer.optJSONArray(if (isResponse) "responseHeaders" else "requestHeaders")?.objects()?.let { list ->
            changed = list.filter { it.text("name").isNotEmpty() }.map { it.text("name") to it.text("value") }
        }
    }

    /** The end is gone, and what waited for it goes on without. */
    fun forget(end: End) {
        news.remove(end)
        if (listeners.removeAll { it.end === end }) update()
    }

    fun leave(tab: Tab) {
        frames.remove(tab)
        loads.values.removeAll { it.tab === tab }
        for ((id, question) in questions.toList()) if (question.load.tab === tab) { questions.remove(id); handler.removeCallbacks(question.late) }
    }

    /** WebKit is asked to ask only while some listener could take a load. */
    private fun update() {
        val on = listeners.any { it.event == "onBeforeRequest" || it.event == "onBeforeSendHeaders" || it.event == "onSendHeaders" }
        if (on == isOn) return
        isOn = on
        for (tab in host.openTabs) tab.view?.let { attach(tab, it) }
        if (on) return
        questions.values.forEach { handler.removeCallbacks(it.late) }
        questions.clear()
        loads.clear()
    }

    fun attach(tab: Tab, view: WebView) {
        val page = view.page ?: return
        page.setResourceLoadHandler(if (isOn && !tab.isPrivate) WebPage.ResourceLoadHandler { load, decision -> hear(tab, page, JSONObject(load), decision) } else null)
    }

    private fun hear(tab: Tab, page: WebPage, m: JSONObject, decision: Long) {
        val event = m.text("event")
        val key = page to m.optLong("id")
        val headers = m.optJSONArray("headers")?.let { list -> List(list.length()) { list.getJSONArray(it) }.map { it.optString(0) to it.optString(1) } }.orEmpty()
        if (event == "request") {
            val load = begin(tab, m, headers)
            loads[key] = load
            if (loads.size > MOST_LOADS) loads.remove(loads.keys.first())
            return ask(Question(++lastQuestion, load, page, decision, event, headers))
        }
        val load = loads[key] ?: return page.decideResourceLoad(decision, null)
        when (event) {
            "redirect" -> {
                load.status = m.optInt("status")
                if (load.type == "sub_frame") frames[load.tab]?.values?.find { it.number == load.frame }?.url = m.text("url")
                ask(Question(++lastQuestion, load, page, decision, event, headers).also { it.newUrl = m.text("url") })
            }
            "response" -> {
                load.status = m.optInt("status")
                ask(Question(++lastQuestion, load, page, decision, event, headers))
            }
            else -> {
                loads.remove(key)
                page.decideResourceLoad(decision, null)
                tell(null, load, ENDED, if (event == "failed") "onErrorOccurred" else "onCompleted") { if (event == "failed") put("error", m.text("error").ifEmpty { "net::ERR_FAILED" }) }
            }
        }
    }

    private fun begin(tab: Tab, m: JSONObject, headers: Headers): Load {
        val type = m.text("type")
        val own = frames.getOrPut(tab) { HashMap() }
        val frame = m.optLong("frame")
        if (type == "main_frame") { own.clear(); own[frame] = Frame(0) }
        // The page was there before anything listened.
        if (own.isEmpty() && type != "sub_frame") own[frame] = Frame(0)
        val known = own.getOrPut(frame) { Frame(host.newFrame()) }
        if (type == "sub_frame") known.url = m.text("url")
        val number = known.number
        return Load(tab, "${m.optLong("id")}", m.text("url"), m.text("method"), type, m.text("initiator").takeIf { it != "null" }.orEmpty(), number,
            if (number == 0) -1 else 0, if (type == "main_frame") "" else tab.url.orEmpty(), headers)
    }

    /** The number that a frame of the tab with this address has here already, once for each. */
    fun frameOf(tab: Tab?, url: String): Int? {
        val frame = frames[tab]?.values?.find { it.number != 0 && it.url.substringBefore('#') == url.substringBefore('#') } ?: return null
        frame.url = ""
        return frame.number
    }

    private fun ask(question: Question) {
        questions[question.id] = question
        run(question)
    }

    /** Takes the load through its stages, until it waits or is decided. */
    private fun run(question: Question) {
        val id = question.id
        if (questions[id] !== question) return
        handler.removeCallbacks(question.late)
        val load = question.load
        while (question.pending == 0) {
            if (question.isBlocked || question.redirect.isNotEmpty()) break
            question.stage = when (question.event) {
                "request" -> when (question.stage) { 0 -> BEFORE_REQUEST; BEFORE_REQUEST -> BEFORE_HEADERS; BEFORE_HEADERS -> SEND_HEADERS; else -> break }
                "redirect" -> when (question.stage) { 0 -> BEFORE_REDIRECT; BEFORE_REDIRECT -> BEFORE_REQUEST; else -> break }
                else -> when (question.stage) { 0 -> HEADERS_RECEIVED; HEADERS_RECEIVED -> RESPONSE_STARTED; else -> break }
            }
            when (question.stage) {
                BEFORE_REQUEST -> tell(id, load, BEFORE_REQUEST, "onBeforeRequest")
                BEFORE_HEADERS -> tell(id, load, BEFORE_HEADERS, "onBeforeSendHeaders", "requestHeaders" to load.headers)
                SEND_HEADERS -> tell(id, load, SEND_HEADERS, "onSendHeaders", "requestHeaders" to (question.changed ?: load.headers))
                HEADERS_RECEIVED -> tell(id, load, HEADERS_RECEIVED, "onHeadersReceived", "responseHeaders" to question.headers)
                RESPONSE_STARTED -> tell(id, load, RESPONSE_STARTED, "onResponseStarted", "responseHeaders" to (question.changed ?: question.headers))
                BEFORE_REDIRECT -> {
                    tell(id, load, BEFORE_REDIRECT, "onBeforeRedirect", "responseHeaders" to question.headers) { put("redirectUrl", question.newUrl) }
                    load.url = question.newUrl
                    load.status = 0
                }
            }
        }
        if (question.pending > 0) handler.postDelayed(question.late, PATIENCE)
        else { questions.remove(id); question.decide() }
    }

    /** Tells the listeners of the stage, page by page. The load of the question waits for those that decide. */
    private fun tell(id: Int?, load: Load, stage: Int, event: String, headers: Pair<String, Headers>? = null, more: JSONObject.() -> Unit = {}) {
        val interested = listeners.filter { it.event == event && takes(it, load) }
        if (interested.isEmpty()) return
        val details = JSONObject().put("requestId", load.id).put("url", load.url).put("method", load.method).put("type", load.type).put("frameId", load.frame)
            .put("parentFrameId", load.parent).put("tabId", load.tab.id).put("timeStamp", System.currentTimeMillis())
        if (load.initiator.isNotEmpty()) details.put("initiator", load.initiator).put("originUrl", load.initiator + "/")
        if (load.document.isNotEmpty()) details.put("documentUrl", load.document)
        if (load.status != 0) details.put("statusCode", load.status).put("statusLine", "HTTP/1.1 ${load.status}").put("fromCache", false)
        details.more()
        for ((end, group) in interested.groupBy { it.end }) {
            val waits = id != null && stage in setOf(BEFORE_REQUEST, BEFORE_HEADERS, HEADERS_RECEIVED) && group.any { it.decides }
            if (end.queue.size > BUSY) continue
            val own = if (headers == null || group.none { it.wantsHeaders }) details
                else JSONObject(details.toString()).put(headers.first, JSONArray(headers.second.map { JSONObject().put("name", it.first).put("value", it.second) }))
            val call = JSONArray(listOf(if (waits) id else 0, stage, JSONArray(group.map { it.id }), own))
            if (waits) {
                questions[id]?.let { it.pending++ }
                // What it has not heard yet goes first.
                host.send(end, "webRequests", (news.remove(end) ?: JSONArray()).put(call))
            } else {
                if (!isTold) handler.postDelayed(::tellNews, LOT)
                isTold = true
                news.getOrPut(end) { JSONArray() }.put(call)
            }
        }
    }

    private fun tellNews() {
        isTold = false
        val all = news.toList()
        news.clear()
        for ((end, list) in all) host.send(end, "webRequests", list)
    }

    private fun takes(listener: Listener, load: Load): Boolean {
        if (listener.tab != null && listener.tab != load.tab.id) return false
        if (listener.types.isNotEmpty() && load.type !in listener.types) return false
        val address = when { load.url.startsWith("wss:") -> "https" + load.url.drop(3); load.url.startsWith("ws:") -> "http" + load.url.drop(2); else -> load.url }
        if (listener.urls.isNotEmpty() && listener.urls.none { fits(it, load.url) || address !== load.url && fits(it, address) }) return false
        // It hears only of the sites that it may touch.
        return listener.end.extension.mayTouch(address) || host.actions.isCalled(listener.end.extension, load.tab)
    }

    private fun Question.decide() {
        fun answer(action: Int, more: JSONObject.() -> Unit = {}) = page.decideResourceLoad(decision, JSONObject().put("action", action).apply(more).toString())
        if (isBlocked) {
            // WebKit has nothing more to say of it.
            loads.values.remove(load)
            tell(null, load, ENDED, "onErrorOccurred") { put("error", "net::ERR_BLOCKED_BY_CLIENT") }
            return answer(1)
        }
        // The headers of a response are all that can be changed by then.
        if (redirect.isNotEmpty() && event != "response") {
            if (redirect.startsWith("http://") || redirect.startsWith("https://")) {
                load.url = redirect
                return answer(2) { put("url", redirect) }
            }
            // WebKit takes no content in place of a redirect.
            if (event == "redirect") return answer(1)
            loads.values.remove(load)
            val (type, read) = contentOf(redirect) ?: return answer(1)
            readers.execute {
                val body = runCatching { read()?.let { Base64.encodeToString(it, Base64.NO_WRAP) } }.getOrNull()
                handler.post { if (body == null) answer(1) else answer(3) { put("type", type).put("body", body) } }
            }
            return
        }
        val before = if (event == "response") headers else load.headers
        val now = changed ?: return page.decideResourceLoad(decision, null)
        val old = before.associate { it.first.lowercase() to it.second }
        val names = now.map { it.first.lowercase() }.toSet()
        val difference = now.filter { old[it.first.lowercase()] != it.second }.map { JSONArray(listOf(it.first, it.second)) } +
            before.filter { it.first.lowercase() !in names }.map { JSONArray(listOf(it.first, JSONObject.NULL)) }
        answer(0) { put("headers", JSONArray(difference)) }
    }

    /** What an extension has a load answered with: a file of its own that web pages may load, or a "data:" address. */
    private fun contentOf(address: String): Pair<String, () -> ByteArray?>? {
        if (address.startsWith("data:")) {
            val about = address.substring(5).substringBefore(',')
            val data = address.substringAfter(',', "")
            val type = about.substringBefore(';').ifEmpty { "text/plain" }
            return type to { if (about.endsWith(";base64")) Base64.decode(Uri.decode(data), Base64.DEFAULT) else Uri.decode(data).toByteArray() }
        }
        val url = Uri.parse(address)
        if (url.scheme != EXTENSION_SCHEME) return null
        val extension = host.extensions.enabled.find { it.host == url.host } ?: return null
        val path = url.path.orEmpty().trimStart('/')
        if (!extension.manifest.isShared(path)) return null
        return typeOf(path) to { extension.file(path)?.readBytes() }
    }
}
