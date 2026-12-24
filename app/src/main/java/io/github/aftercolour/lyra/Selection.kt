package io.github.aftercolour.lyra

import android.content.ClipboardManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import org.json.JSONTokener
import org.wpewebkit.wpeview.WPEUserScript
import org.wpewebkit.wpeview.WebView

private const val HANDLER = "lyraSelect"
private const val WORLD = "lyraSelect"

/** What is selected on the page, as select.js tells it: all places are parts of the width and the height of the page. */
class Marks(json: JSONObject) {
    /** A field that the user edits, rather than the text of the page. */
    val isField = json.optString("kind") == "field"
    /** The lower ends of the selected text. */
    val start = json.optDouble("ax").toFloat() to json.optDouble("ay").toFloat()
    val end = json.optDouble("bx").toFloat() to json.optDouble("by").toFloat()
    val line = json.optDouble("line", .0).toFloat()
    val top = json.optDouble("top").toFloat()
    val bottom = if (isField) json.optDouble("bottom").toFloat() else end.second
    val middle = if (isField) (json.optDouble("left") + json.optDouble("right")).toFloat() / 2 else (start.first + end.first) / 2
    val hasSome = !isField || json.optBoolean("some")
    val isSecret = json.optBoolean("secret")
    val isFixed = json.optBoolean("fixed")
    val isFramed = json.optBoolean("framed")
    val isFilled = json.optBoolean("filled")
}

/** The text that the user selects on the page. The engine shows only its color: the handles and the menu are Lyra's. */
class Selection(private val browser: Browser) {
    private val activity = browser.activity
    private val clipboard = activity.getSystemService(ClipboardManager::class.java)
    internal val script by lazy {
        WPEUserScript(activity.assets.open("select.js").bufferedReader().use { it.readText() }, true, false, WORLD, emptyList(), emptyList())
    }

    var marks by mutableStateOf<Marks?>(null)
        private set
    /** The page moves below the handles, which come back once it rests. */
    var isMoving by mutableStateOf(false)
        private set
    /** The view with the selection. */
    private var view: WebView? = null

    internal fun attach(tab: Tab, view: WebView) {
        view.page?.setScriptMessageHandler(HANDLER, listOf(WORLD)) { _, message ->
            message.respond(null)
            // A window that a page opened shares its messages with it.
            val shown = browser.selected
            if (shown === tab || shown != null && shown.content === tab.content) runCatching { JSONObject(message.body) }.getOrNull()?.let(::receive)
        }
    }

    private fun receive(json: JSONObject) {
        when (json.optString("kind")) {
            "moving" -> isMoving = true
            "text", "field" -> if (view != null) {
                isMoving = false
                marks = Marks(json)
            }
            else -> forget()
        }
    }

    private fun forget() {
        marks = null
        isMoving = false
    }

    private fun call(code: String, arguments: Map<String, Any> = emptyMap(), then: (String) -> Unit = {}) {
        val view = view ?: return
        view.callAsyncJavascriptFunction("return globalThis.lyraSelect ? $code : null;", arguments, WORLD) { json ->
            if (view === this.view) then(runCatching { JSONTokener(json).nextValue() as? String }.getOrNull().orEmpty())
        }
    }

    /** Selects the word at a part of the width and height of the page. [onText] comes if there is one. */
    fun press(x: Float, y: Float, onText: () -> Unit = {}) {
        clear()
        view = browser.selected?.shownView
        call("lyraSelect.press(X, Y)", mapOf("X" to x.toDouble(), "Y" to y.toDouble())) {
            if (it == "text") onText()
            if (it == "field") if (isTouched) waits = true else enter()
        }
    }

    /** Gives the selected text if that is at the place, and else nothing. */
    internal fun holding(x: Float, y: Float, then: (String) -> Unit) = call("lyraSelect.holds(X, Y)", mapOf("X" to x.toDouble(), "Y" to y.toDouble()), then)

    private var isTouched = false
    private var waits = false

    /** A finger is on the page, or the last one has left it. */
    internal fun touched(isDown: Boolean) {
        isTouched = isDown
        if (waits && !isDown) enter()
        waits = false
    }

    // The engine puts the caret into the field first.
    private fun enter() { view?.postDelayed({ call("lyraSelect.enter()") }, 150) }

    fun grab(atStart: Boolean) = call("lyraSelect.grab(S === 1)", mapOf("S" to if (atStart) 1 else 0))

    private var isBusy = false
    private var next: Pair<Float, Float>? = null

    /** The end that is held goes where the finger is. Only the last place counts if the page is slow. */
    fun drag(x: Float, y: Float) {
        next = x to y
        if (!isBusy) go()
    }

    private fun go() {
        val (x, y) = next ?: return
        val view = view ?: return
        next = null
        isBusy = true
        view.callAsyncJavascriptFunction("lyraSelect.drag(X, Y);", mapOf("X" to x.toDouble(), "Y" to y.toDouble()), WORLD) {
            isBusy = false
            go()
        }
    }

    fun release() {
        next = null
        call("lyraSelect.release()")
    }

    fun clear() {
        if (view != null) call("lyraSelect.clear()")
        leave()
    }

    /** The page is gone, or another one is shown. */
    internal fun leave() {
        view = null
        next = null
        isBusy = false
        forget()
    }

    /** What can be done with it now, by name. */
    fun actions(): List<Pair<Int, () -> Unit>> {
        val now = marks ?: return emptyList()
        val list = mutableListOf<Pair<Int, () -> Unit>>()
        if (now.isField) {
            if (now.hasSome && !now.isSecret) {
                if (!now.isFixed) list += R.string.cut to { withText { activity.copy(it); put("") } }
                list += R.string.copy to { withText { activity.copy(it); clear() } }
            }
            if (!now.isFixed && clipboard.hasPrimaryClip()) list += R.string.paste to ::paste
            if (now.isFilled) {
                if (!now.hasSome && !now.isSecret) list += R.string.select to { call("lyraSelect.word()") }
                list += R.string.select_all to { call("lyraSelect.all()") }
            }
            return list
        }
        list += R.string.copy to { withText { activity.copy(it); clear() } }
        val tab = browser.selected
        val url = tab?.url.orEmpty()
        if (!now.isFramed && tab?.reader == null && (url.startsWith("https://") || url.startsWith("http://")))
            list += R.string.text_link to { call("lyraSelect.link()") { if (it.isNotEmpty()) activity.copy(browser.clean(it)); clear() } }
        list += R.string.find_in_web to { withText { clear(); browser.searchFor(it) } }
        list += R.string.share to { withText { activity.share(it); clear() } }
        list += R.string.select_all to { call("lyraSelect.all()") }
        return list
    }

    private fun withText(then: (String) -> Unit) = call("lyraSelect.text()") { if (it.isNotBlank()) then(it.trim('\n')) }

    private fun put(text: String) = call("lyraSelect.put(T)", mapOf("T" to text))

    // Android tells the user that Lyra has read it.
    private fun paste() {
        val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(activity)?.toString().orEmpty()
        if (text.isNotEmpty()) put(text)
    }
}
