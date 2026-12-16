package io.github.aftercolour.lyra

import android.content.res.Configuration
import android.net.Uri
import org.json.JSONObject
import org.json.JSONTokener
import org.wpewebkit.wpeview.WPEResourceRequest
import org.wpewebkit.wpeview.WebChromeClient
import org.wpewebkit.wpeview.WebView
import org.wpewebkit.wpeview.WebViewClient
import java.util.UUID
import kotlin.math.roundToInt

/** The reader view: the article of a page, found by Mozilla's Readability, without the rest of the page. */
internal class Reader(private val browser: Browser) {
    private val activity = browser.activity
    private val settings = browser.settings
    private val template by lazy { asset("reader.html") }
    private val readability by lazy { asset("readability.js") }
    /** The part that only tells whether the page looks like an article. */
    private val probe by lazy { readability.substringBefore("/* LYRA-SPLIT */") }

    private fun asset(name: String) = activity.assets.open(name).bufferedReader().use { it.readText() }

    // In a function, so that the page gets no new globals.
    private fun wrap(code: String, tail: String) = "(function () { var module;\n$code\n$tail\n})()"

    private val night: Boolean
        get() = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    /** Finds out whether the page of [tab] is an article. */
    fun check(tab: Tab) {
        val view = tab.view ?: return
        val url = tab.url ?: return
        if (!url.startsWith("http")) return
        view.evaluateJavascript(wrap(probe, "return isProbablyReaderable(document);")) { answer ->
            if (tab.view === view && tab.url == url) tab.readable = answer == "true"
        }
    }

    /** Gives the page that shows the article of [tab] to [onPage], or null if there is no article. */
    fun make(tab: Tab, onPage: (String?) -> Unit) {
        val view = tab.view ?: return
        val url = tab.url
        view.evaluateJavascript(wrap(readability, FIND_ARTICLE)) { answer ->
            if (tab.view !== view || tab.url != url) return@evaluateJavascript
            // The answer is a text in JSON, with JSON in it.
            val article = runCatching { JSONObject(JSONTokener(answer).nextValue().toString()) }.getOrNull()
            onPage(article?.let(::page))
        }
    }

    private fun page(article: JSONObject): String {
        val minutes = (article.optInt("length") / 1100f).roundToInt().coerceAtLeast(1)
        val names = JSONObject().put("minutes", activity.resources.getQuantityString(R.plurals.reader_minutes, minutes, minutes))
        for ((key, name) in listOf("look" to R.string.reader_look, "serif" to R.string.reader_serif, "sans" to R.string.reader_sans,
            "auto" to R.string.reader_auto, "light" to R.string.theme_light, "sepia" to R.string.reader_sepia,
            "dark" to R.string.theme_dark)) names.put(key, activity.getString(name))
        val look = JSONObject().put("size", settings.readerSize).put("font", settings.readerFont)
            .put("theme", settings.readerTheme).put("night", night)
        val data = JSONObject().put("article", article).put("look", look).put("names", names)
        // "<" could end the element that holds the data. What the page wrote goes in last: it may have the marks in it.
        return template.replace("%NONCE%", UUID.randomUUID().toString()).replace("%DATA%", data.toString().replace("<", "\\u003c"))
    }

    fun applyNight(view: WebView) = view.evaluateJavascript("window.__lyraNight && window.__lyraNight($night)", null)

    /** Takes over a choice that the user made in the reader view. */
    private fun choose(uri: Uri) {
        uri.getQueryParameter("size")?.toIntOrNull()?.let { settings.readerSize = it.coerceIn(14, 30) }
        uri.getQueryParameter("font")?.toIntOrNull()?.let { settings.readerFont = it.coerceIn(0, 1) }
        uri.getQueryParameter("theme")?.toIntOrNull()?.let { settings.readerTheme = it.coerceIn(0, 3) }
    }

    private var waiting: Pair<WebView, (WebView) -> Unit>? = null

    /** For a [view] that has just been opened. */
    fun whenReady(view: WebView, action: (WebView) -> Unit) { waiting = view to action }

    /** Links leave the reader view and open in the tab. */
    inner class Events : WebViewClient() {
        private var loaded = false

        override fun shouldOverrideUrlLoading(view: WebView, request: WPEResourceRequest): Boolean {
            if (!loaded) return false
            val uri = Uri.parse(request.url.toString())
            when (uri.scheme?.lowercase()) {
                "lyra" -> if (uri.host == "reader") {
                    val block = uri.getQueryParameter("say")?.toIntOrNull()
                    if (block != null) view.post { browser.speaker.start(view, block) } else choose(uri)
                }
                // Not from here: the view goes away with it.
                "http", "https" -> if (request.hasGesture()) view.post { browser.go(uri.toString()) }
            }
            return true
        }

        override fun onPageFinished(view: WebView, url: String) {
            loaded = true
            if (waiting?.first === view) waiting?.second?.invoke(view)
            waiting = null
        }
        override fun onWebProcessTerminated(view: WebView, reason: Int) { view.post { browser.closeReader(view) } }
    }

    inner class Chrome : WebChromeClient() {
        override fun onEnterFullscreen(view: WebView) { if (view === browser.selected?.reader) browser.fullscreen = true }
        override fun onExitFullscreen(view: WebView) { if (view === browser.selected?.reader) browser.fullscreen = false }
    }
}

private const val FIND_ARTICLE = """
  var d = document.cloneNode(true);
  // Closed sections that the search in the page would open, as on Wikipedia.
  d.querySelectorAll("[hidden=until-found]").forEach(function (e) { e.removeAttribute("hidden"); });
  var a = new Readability(d, { charThreshold: 300 }).parse();
  if (!a || !a.content) return '';
  return JSON.stringify({ title: a.title, byline: a.byline, site: a.siteName, content: a.content, length: a.length,
    lang: a.lang || document.documentElement.lang, dir: a.dir });"""
