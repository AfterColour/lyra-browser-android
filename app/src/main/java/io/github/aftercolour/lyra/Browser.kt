package io.github.aftercolour.lyra

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.wpewebkit.wpeview.WPEDownload
import org.wpewebkit.wpeview.WPEResourceError
import org.wpewebkit.wpeview.WPEResourceRequest
import org.wpewebkit.wpeview.WebChromeClient
import org.wpewebkit.wpeview.WebContext
import org.wpewebkit.wpeview.WebView
import org.wpewebkit.wpeview.WebViewClient

/** A tab. It shows the start page while [url] is null, and has a [view] only while its page is alive. */
class Tab(val id: Long, val isPrivate: Boolean, url: String?, title: String = "") {
    var url by mutableStateOf(url)
    var title by mutableStateOf(title)
    var progress by mutableStateOf(100)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var thumbnail by mutableStateOf<Bitmap?>(null)
    var problem by mutableStateOf<Int?>(null)
    var view by mutableStateOf<WebView?>(null)

    var opener: Long? = null
    var savedState: ByteArray? = null
    var lastShown = 0L
}

// Each live page has a web process, which takes hundreds of megabytes on heavy sites.
private const val MAX_LIVE_PAGES = 5

class Browser(private val activity: Activity, val store: Store) {
    val tabs = mutableStateListOf<Tab>()
    var selected by mutableStateOf<Tab?>(null)
        private set
    var overview by mutableStateOf(false)
    var editing by mutableStateOf(false)
    var menu by mutableStateOf(false)
    var fullscreen by mutableStateOf(false)
        private set
    /** The capsule shrinks to the site's name while the user scrolls down. */
    var compact by mutableStateOf(false)

    private var nextId = 1L
    private var clock = 0L
    private var privateContext: WebContext? = null

    val shownTabs: List<Tab> get() = tabs.filter { it.isPrivate == (selected?.isPrivate == true) }

    fun start() {
        val (saved, index) = store.loadSession()
        saved.forEach { tabs += Tab(nextId++, false, it.url, it.title) }
        val tab = tabs.getOrNull(index) ?: tabs.lastOrNull()
        if (tab != null) select(tab) else newTab()
    }

    /** What [save] writes, for noticing when it changes: private tabs are never in it. */
    fun session(): Pair<List<SavedTab>, Int> {
        val kept = tabs.filter { !it.isPrivate }
        val last = selected?.takeIf { !it.isPrivate } ?: kept.maxByOrNull { it.lastShown }
        return kept.map { SavedTab(it.url, it.title) } to kept.indexOf(last).coerceAtLeast(0)
    }

    fun save() = session().let { (kept, index) -> store.saveSession(kept, index) }

    fun newTab(url: String? = null, isPrivate: Boolean = false): Tab {
        val tab = Tab(nextId++, isPrivate, url)
        tabs += tab
        select(tab)
        return tab
    }

    fun select(tab: Tab) {
        if (selected !== tab) selected?.let(::updateThumbnail)
        selected = tab
        tab.lastShown = ++clock
        compact = false
        fullscreen = false
        overview = false
        editing = false
        menu = false
        wake(tab)
        freePages()
    }

    /** Moves to the next (+1) or the previous (-1) tab of the same kind; false at the end of the row. */
    fun step(by: Int): Boolean {
        val row = shownTabs
        val next = row.getOrNull(row.indexOf(selected) + by) ?: return false
        select(next)
        return true
    }

    fun close(tab: Tab) {
        val row = tabs.filter { it.isPrivate == tab.isPrivate }
        val at = row.indexOf(tab)
        val wasSelected = selected === tab
        tabs.remove(tab)
        dropView(tab)
        if (tab.isPrivate && tabs.none { it.isPrivate }) {
            // The end of the private session: its cookies and cache go with its context.
            privateContext?.destroy()
            privateContext = null
        }
        if (!wasSelected) return
        val keepOverview = overview
        val next = tabs.find { it.id == tab.opener } ?: row.getOrNull(at + 1) ?: row.getOrNull(at - 1)
            ?: tabs.maxByOrNull { it.lastShown }
        if (next != null) select(next) else newTab()
        overview = keepOverview && next != null
    }

    fun open(typed: String) {
        val tab = selected ?: return
        val url = addressFor(typed)
        editing = false
        overview = false
        compact = false
        tab.url = url
        tab.problem = null
        tab.savedState = null
        val view = tab.view
        if (view != null) view.loadUrl(url) else wake(tab)
    }

    fun reload() {
        val tab = selected ?: return
        tab.problem = null
        if (tab.view != null) tab.view?.reload() else wake(tab)
    }

    /** The system's back gesture; false when there is nothing left to go back to. */
    fun back(): Boolean {
        val tab = selected ?: return false
        when {
            menu -> menu = false
            editing -> editing = false
            overview -> overview = false
            fullscreen -> tab.view?.exitFullscreen()
            tab.url == null -> return false
            tab.canGoBack -> { tab.problem = null; tab.view?.goBack() }
            tabs.any { it.id == tab.opener } -> close(tab)
            else -> goHome(tab)
        }
        return true
    }

    val canGoBack: Boolean get() = selected?.url != null || menu || editing || overview

    fun showOverview() {
        selected?.let(::updateThumbnail)
        menu = false
        editing = false
        overview = true
    }

    fun destroy() {
        tabs.forEach(::dropView)
        privateContext?.destroy()
        privateContext = null
    }

    private fun goHome(tab: Tab) {
        dropView(tab)
        tab.savedState = null
        tab.url = null
        tab.title = ""
        tab.problem = null
        tab.thumbnail = null
        compact = false
    }

    private fun updateThumbnail(tab: Tab) {
        val view = tab.view ?: return
        if (tab.url == null || view.width == 0) return
        view.captureSnapshot(WebView.SNAPSHOT_REGION_VISIBLE, 540, 0) { if (it != null) tab.thumbnail = it }
    }

    private fun wake(tab: Tab) {
        val url = tab.url ?: return
        if (tab.view != null) return
        val context = if (tab.isPrivate)
            privateContext ?: WebContext(activity, false, true).also { privateContext = it }
        else (activity.application as LyraApp).webContext
        val view = WebView(activity, context)
        attach(tab, view)
        val state = tab.savedState
        tab.savedState = null
        if (state == null || !view.restoreState(state)) view.loadUrl(url)
    }

    private fun attach(tab: Tab, view: WebView) {
        if (tab.isPrivate) view.settings.personalizedLearningEnabled = false
        view.setWebViewClient(PageEvents(tab))
        view.setWebChromeClient(PageChrome(tab))
        tab.view = view
    }

    private fun dropView(tab: Tab) {
        val view = tab.view ?: return
        tab.view = null
        tab.canGoBack = false
        tab.canGoForward = false
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        view.destroy()
    }

    // The pages shown longest ago give their memory back; they keep their history and load again when shown.
    private fun freePages() {
        val live = tabs.filter { it.view != null && it !== selected && it.view?.isPlayingAudio == false }
        val extra = tabs.count { it.view != null } - MAX_LIVE_PAGES
        if (extra > 0) live.sortedBy { it.lastShown }.take(extra).forEach(::putToSleep)
    }

    fun freeAllHiddenPages() =
        tabs.filter { it.view != null && it !== selected && it.view?.isPlayingAudio == false }.forEach(::putToSleep)

    private fun putToSleep(tab: Tab) {
        tab.savedState = tab.view?.saveState()
        dropView(tab)
    }

    private fun refresh(tab: Tab, view: WebView) {
        tab.canGoBack = view.canGoBack()
        tab.canGoForward = view.canGoForward()
    }

    private inner class PageEvents(private val tab: Tab) : WebViewClient() {
        private var blankIsNext = false

        override fun shouldOverrideUrlLoading(view: WebView, request: WPEResourceRequest): Boolean {
            val uri = Uri.parse(request.url.toString())
            when (uri.scheme?.lowercase()) {
                "http", "https", "about", "data", "blob" -> return false
                // Only what the user tapped may leave Lyra, and only for schemes that name no app component.
                "tel", "mailto", "sms", "geo", "market" -> if (request.hasGesture()) {
                    try {
                        activity.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
                    } catch (_: ActivityNotFoundException) {}
                }
            }
            return true
        }

        override fun onPageStarted(view: WebView, url: String) {
            if (blankIsNext) blankIsNext = false else tab.problem = null
            tab.url = url
            if (tab === selected) compact = false
            refresh(tab, view)
        }

        override fun onPageFinished(view: WebView, url: String) {
            tab.progress = 100
            refresh(tab, view)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            tab.url = url
            refresh(tab, view)
        }

        override fun onReceivedError(view: WebView, request: WPEResourceRequest, error: WPEResourceError) {
            if (!request.isForMainFrame) return
            tab.problem = R.string.page_failed
            // Lyra draws the problem itself. An empty page takes the place of WebKit's own message about it.
            blankIsNext = true
            view.loadAlternateHtml("", request.url.toString(), null)
        }

        override fun onWebProcessTerminated(view: WebView, reason: Int) {
            tab.problem = R.string.page_stopped
            tab.progress = 100
        }

        override fun onDownloadStart(view: WebView, download: WPEDownload) {
            download.cancel()
            Toast.makeText(activity, R.string.downloads_later, Toast.LENGTH_SHORT).show()
        }
    }

    private inner class PageChrome(private val tab: Tab) : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) { tab.progress = newProgress }
        override fun onReceivedTitle(view: WebView, title: String) { tab.title = title }

        override fun onFaviconChanged(view: WebView) {
            val url = tab.url
            if (!tab.isPrivate && url != null) view.getFavicon(96)?.let { store.saveIcon(url, it) }
        }

        override fun onEnterFullscreen(view: WebView) { if (tab === selected) fullscreen = true }
        override fun onExitFullscreen(view: WebView) { if (tab === selected) fullscreen = false }

        override fun onCreateWindow(view: WebView, isUserGesture: Boolean): WebView? {
            if (!isUserGesture) return null
            val child = Tab(nextId++, tab.isPrivate, "about:blank").apply { opener = tab.id }
            val window = WebView(activity, view)
            attach(child, window)
            tabs.add(tabs.indexOf(tab) + 1, child)
            select(child)
            return window
        }

        override fun onCloseWindow(window: WebView) { tabs.find { it.view === window }?.let(::close) }
    }
}
