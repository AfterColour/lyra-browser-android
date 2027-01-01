package io.github.aftercolour.lyra

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import org.wpewebkit.wpeview.WPECallback
import org.wpewebkit.wpeview.WPEDownload
import org.wpewebkit.wpeview.WPEJsPromptResult
import org.wpewebkit.wpeview.WPEJsResult
import org.wpewebkit.wpeview.WPENotification
import org.wpewebkit.wpeview.WPEPermissionRequest
import org.wpewebkit.wpeview.WPEPermissionStateQuery
import org.wpewebkit.wpeview.WPEResourceError
import org.wpewebkit.wpeview.WPEResourceRequest
import org.wpewebkit.wpeview.WebChromeClient
import org.wpewebkit.wpeview.WebView
import org.wpewebkit.wpeview.WebViewClient

/** The scripts that Lyra runs in pages: one makes light pages dark, one gives sites the look that the user chose, one keeps filled-in fields readable, one takes the ads out of YouTube. */
internal class PageScripts(private val context: Context, private val settings: Settings) {
    private val youTube by lazy { asset("youtube-ads.js") }
    private val dark by lazy { asset("dark-pages.js") }
    private val look by lazy { asset("site-look.js") }
    private val fields by lazy { asset("filled-fields.js") }

    private fun asset(name: String) = context.assets.open(name).bufferedReader().use { it.readText() }

    fun darkEverywhere(): Boolean {
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return settings.darkPages == DARK_PAGES_ALWAYS ||
            (settings.darkPages == DARK_PAGES_WITH_LYRA && night == Configuration.UI_MODE_NIGHT_YES)
    }

    /** Gives the page that is open now this look, also if it has begun without the script. */
    fun lookNow(look: SiteLook): String {
        val wanted = look.forScript() ?: return "window.__lyraLook && window.__lyraLook(null)"
        return this.look.replace("%RULES%", "{}") + "\nwindow.__lyraLook && window.__lyraLook($wanted)"
    }

    /** The scripts, and whether each is for main frames only. */
    fun sources(isPrivate: Boolean): List<Pair<String, Boolean>> {
        val looks = settings.looks.all(isPrivate).toSortedMap()
        // Colors that the user chose for a site are not darkened on top.
        val sites = (settings.dark.all(isPrivate) + looks.filterValues { it.colors != 0 }.mapValues { false }).toSortedMap()
            .mapValues { if (it.value) 1 else 0 }
        val choices = JSONObject().put("all", darkEverywhere()).put("sites", JSONObject(sites as Map<*, *>))
        // What these do covers the frames.
        val result = mutableListOf(dark.replace("%CONF%", choices.toString()) to true)
        val rules = looks.mapNotNull { (site, look) -> look.forScript()?.let { site to it } }.toMap()
        if (rules.isNotEmpty()) result += look.replace("%RULES%", JSONObject(rules).toString()) to true
        result += fields to false
        if (settings.blockAds) {
            val allowed = settings.ads.all(isPrivate).filterValues { !it }.keys.sorted()
            result += youTube.replace("%ALLOWED%", JSONArray(allowed).toString()) to false
        }
        return result
    }
}

// After so many messages of a page, the user can have the rest of them left out.
private const val MESSAGES = 3

/** What happens as the page of a tab loads. */
internal class PageEvents(private val browser: Browser, private val tab: Tab) : WebViewClient() {
    private val settings = browser.settings
    private var blankIsNext = false
    private var isBlank = false

    /** The page that the view gives the title of: the address changes before the title does. */
    var shown: String? = if (tab.wasOpen) tab.url else null
        private set
    /** Whether this view has had a page yet: a tab from the last session only names one until it loads. */
    private var hasPage = false
    /** How many messages the page has shown, or -1 if the user wants no more of them. */
    var messages = 0

    override fun shouldOverrideUrlLoading(view: WebView, request: WPEResourceRequest): Boolean {
        val uri = Uri.parse(request.url.toString())
        if (request.isForMainFrame && !request.isForNewWindow && !blankIsNext && browser.waitsForVpn(uri.toString())) {
            view.post { await(view, uri.toString()) }
            return true
        }
        when (uri.scheme?.lowercase()) {
            "http", "https" -> {
                // A link in the window of a site that leads to another one opens in Lyra. What the site does by itself
                // stays there, such as signing in with an account of another site.
                val site = browser.site
                val link = uri.toString()
                if (request.isForMainFrame && browser.sync.takes(link)) return true
                if (site != null && request.isForMainFrame && request.isLink && request.hasGesture() && !request.isRedirect && !site.has(link) &&
                    siteOf(link) != siteOf(tab.url.orEmpty())) {
                    browser.openInLyra(browser.clean(link))
                    return true
                }
                return !request.isForNewWindow && request.isForMainFrame && leads(view, link, request)
            }
            "about", "data", "blob" -> return false
            // In a frame only: what the extension shares with web pages.
            EXTENSION_SCHEME -> return request.isForMainFrame || tab.isPrivate
            // Only what the user tapped may leave Lyra, and only for schemes that name no app component.
            "tel", "mailto", "sms", "geo", "market" -> if (request.hasGesture()) {
                try {
                    browser.activity.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
                } catch (_: ActivityNotFoundException) {}
            }
        }
        return true
    }

    /** Whether Lyra takes the page to another address than the one it goes to. */
    private fun leads(view: WebView, url: String, request: WPEResourceRequest): Boolean {
        if (!blankIsNext && browser.isDangerous(url)) {
            view.post { warn(view, url) }
            return true
        }
        val address = browser.secure(tab, browser.clean(url))
        if (address != url && tab.upgrades > 3) {
            // The secure address keeps leading back to http.
            view.post { fail(view, url, Problem(R.string.not_secure, R.string.not_secure_text, tab.upgraded)) }
            return true
        }
        if (address == url) {
            browser.prepare(tab, view, url)
            return false
        }
        // Not from here: WebKit is still deciding about the load that this one replaces.
        view.post {
            if (tab.view !== view) return@post
            browser.prepare(tab, view, address)
            view.loadUrl(address)
        }
        return true
    }

    override fun onPageStarted(view: WebView, url: String) {
        browser.signIns.moved(tab, url)
        tab.blocked = 0
        isBlank = blankIsNext
        if (blankIsNext) blankIsNext = false else tab.problem = null
        // The page that is still shown keeps its address until the next one takes its place, or it could pass for another site.
        tab.isAsking = false
        if (siteOf(url) != siteOf(shown.orEmpty())) messages = 0
        tab.readable = false
        browser.translator.left(tab)
        if (tab === browser.selected) {
            browser.compact = false
            browser.endFind()
        }
        browser.prepare(tab, view, url)
        browser.refresh(tab, view)
        browser.extensionHost.tabChanged(tab, JSONObject().put("status", "loading").put("url", url))
    }

    override fun onContentBlocked(view: WebView) { tab.blocked++ }

    override fun onPageFinished(view: WebView, url: String) {
        tab.progress = 100
        // Nothing took the place of the page after all, as with a download or a load that was stopped.
        if (!tab.isAsking && !isBlank && !blankIsNext) shown?.let { if (it != "about:blank") tab.url = it }
        browser.extensionHost.tabChanged(tab, JSONObject().put("status", "complete"))
        if (!isBlank && tab.upgraded?.let { siteOf(it) } == siteOf(url)) tab.upgrades = 0
        browser.refresh(tab, view)
        if (!isBlank) browser.examine(tab)
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
        browser.signIns.moved(tab, url)
        tab.url = url
        // A long page takes a while to end, and the user reads it by then.
        if (tab.translates) view.postDelayed({ if (tab.view === view && tab.url == url) browser.translator.check(tab) }, 700)
        browser.applyTextSize(view, tab)
        view.setAudioVolume(browser.volumeOf(tab) / 100f)
        browser.refresh(tab, view)
        if (isBlank) return
        hasPage = url != "about:blank"
        // A page that changes its address by itself fills in the article a little later.
        if (shown != url && tab.progress == 100) {
            tab.readable = false
            view.postDelayed({ if (tab.view === view && tab.url == url) browser.examine(tab) }, 1500)
        }
        if (shown != url && !tab.isPrivate && settings.recordHistory && !browser.sync.isSignIn(url)) browser.history.visit(url)
        if (shown != url && tab.progress == 100) browser.extensionHost.tabChanged(tab, JSONObject().put("url", url))
        shown = url
    }

    override fun onReceivedError(view: WebView, request: WPEResourceRequest, error: WPEResourceError) {
        if (!request.isForMainFrame) return
        val url = request.url.toString()
        if (browser.waitsForVpn(url)) return await(view, url)
        val insecure = tab.upgraded?.takeIf { url.startsWith("https:") && siteOf(it) == siteOf(url) }
        fail(view, url, when {
            error.errorCode == ERROR_HOST_LOOKUP -> Problem(R.string.page_failed, R.string.no_such_site)
            insecure != null -> Problem(R.string.not_secure, R.string.not_secure_text, insecure)
            error.errorCode == ERROR_FAILED_SSL_HANDSHAKE -> Problem(R.string.bad_certificate, R.string.bad_certificate_text)
            error.errorCode == ERROR_TIMEOUT -> Problem(R.string.page_failed, R.string.no_answer)
            else -> Problem(R.string.page_failed)
        })
    }

    /** Shows a warning in place of the page. */
    fun warn(view: WebView, url: String) = fail(view, url, Problem(R.string.dangerous_site, R.string.dangerous_site_text, dangerous = url))

    /** The page waits for the VPN. */
    fun await(view: WebView, url: String) = fail(view, url, Problem(R.string.vpn_wait, awaitsVpn = true))

    private fun fail(view: WebView, url: String, problem: Problem) {
        if (tab.view !== view) return
        tab.url = url
        tab.problem = problem
        tab.progress = 100
        // Lyra draws the problem itself. An empty page takes the place of WebKit's own message about it.
        blankIsNext = true
        view.loadAlternateHtml("", url, null)
    }

    override fun onWebProcessTerminated(view: WebView, reason: Int) {
        browser.extensionHost.leave(tab)
        browser.translator.left(tab)
        browser.media.leave(tab)
        tab.problem = Problem(R.string.page_stopped, R.string.page_stopped_text, isCrash = true)
        tab.progress = 100
    }

    override fun onDownloadStart(view: WebView, download: WPEDownload) {
        // A window that was opened for the download has nothing to show.
        val opener = browser.tabs.find { it.id == tab.opener }?.takeIf { shown == null || shown == "about:blank" }
        val from = opener ?: tab
        // Neither has a tab that a link from another app opened. It must not keep the address, or it would download the
        // file again whenever it wakes up.
        val clear = { if (opener == null && !hasPage) view.post { if (tab.view === view && !hasPage) browser.clear(tab) } }
        if (download.hasGesture() || download.isRequestedByApp) {
            browser.begin(download, from)
            clear()
        } else browser.questions += Question(from, browser.activity.getString(R.string.ask_download, siteOf(from.url.orEmpty())),
            safeName(download.suggestedFileName), R.string.download, key = download) { yes, _, _ ->
            if (yes == true) browser.begin(download, from) else download.cancel()
            clear()
        }
        // A download that waits for an answer ends with the view it came from.
        if (opener != null && download.hasGesture()) view.post { browser.close(tab) }
    }

    override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String) {
        val text = host + if (handler.isRetry) "\n" + browser.activity.getString(R.string.wrong_password) else ""
        browser.questions += Question(tab, browser.activity.getString(R.string.sign_in_title), text, R.string.sign_in,
            signIn = true, key = handler) { yes, name, password ->
            if (yes == true) handler.proceed(name, password) else handler.cancel()
        }
    }

    override fun onHttpAuthRequestCanceled(view: WebView, handler: HttpAuthHandler) {
        browser.questions.removeAll { it.key === handler }
    }
}

/** What the page of a tab tells and asks besides its loading. */
internal class PageChrome(private val browser: Browser, private val tab: Tab, private val events: PageEvents) : WebChromeClient() {
    private val settings = browser.settings

    override fun onProgressChanged(view: WebView, newProgress: Int) { tab.progress = newProgress }

    override fun onReceivedTitle(view: WebView, title: String) {
        tab.title = title
        browser.extensionHost.tabChanged(tab, JSONObject().put("title", title))
        val url = events.shown
        // The next page has its address for a title at first, while the last one is still shown.
        if (url != null && bareAddress(title) != bareAddress(view.url.orEmpty()) && !tab.isPrivate && settings.recordHistory)
            browser.history.setTitle(url, title)
    }

    override fun onFaviconChanged(view: WebView) {
        val url = tab.url
        if (!tab.isPrivate && url != null) view.getFavicon(96)?.let { browser.store.saveIcon(url, it) }
    }

    override fun onCaptureStateChanged(view: WebView) = browser.calls.changed(tab, view)

    override fun onPlayingAudioChanged(view: WebView, isPlayingAudio: Boolean) { if (isPlayingAudio) browser.media.heard(tab, view) }

    override fun onPrintRequested(view: WebView) = browser.printing.asked(tab)

    override fun onEnterFullscreen(view: WebView) {
        if (tab !== browser.selected) return
        browser.fullscreen = true
        // It could draw the bar of Lyra with the address of another site.
        browser.notice = Notice(browser.activity.getString(R.string.in_fullscreen, siteOf(tab.url.orEmpty())))
    }
    override fun onExitFullscreen(view: WebView) { if (tab === browser.selected) browser.fullscreen = false }

    override fun onJsAlert(view: WebView, url: String?, message: String?, result: WPEJsResult) = isTooMuch(result)
    override fun onJsConfirm(view: WebView, url: String?, message: String?, result: WPEJsResult) = isTooMuch(result)
    override fun onJsPrompt(view: WebView, url: String?, message: String?, defaultValue: String, result: WPEJsPromptResult) = isTooMuch(result)

    /** Takes the message of a page that shows one after another, which would keep the user from leaving it. */
    private fun isTooMuch(result: WPEJsResult): Boolean {
        if (events.messages < 0) return true.also { result.cancel() }
        if (++events.messages <= MESSAGES) return false
        browser.questions += Question(tab, browser.activity.getString(R.string.ask_messages), siteOf(tab.url.orEmpty()), R.string.block, R.string.allow, key = result) { yes, _, _ ->
            events.messages = if (yes == false) 0 else -1
            result.cancel()
        }
        return true
    }

    // The engine only asks for a window that a click may open, and for some seconds after the click: a page that first
    // asks its server has no gesture left here. One click opens one window.
    override fun onCreateWindow(view: WebView, isUserGesture: Boolean): WebView? = browser.openWindow(tab, view)

    override fun onCloseWindow(window: WebView) { browser.tabs.find { it.view === window }?.let(browser::close) }

    override fun onShowFileChooser(webView: WebView, fileChooserParams: FileChooserParams,
                                   filePathCallback: WPECallback<Array<String>>): Boolean {
        browser.activity.chooseFiles(fileChooserParams.acceptTypes,
            fileChooserParams.mode == FileChooserParams.MODE_OPEN_MULTIPLE) { filePathCallback.onResult(it) }
        return true
    }

    override fun onPermissionRequest(view: WebView, request: WPEPermissionRequest) {
        val origin = request.origin.toString()
        val answer = { granted: Boolean -> if (granted) request.grant() else request.deny() }
        when (request.resources.singleOrNull()) {
            WPEPermissionRequest.RESOURCE_LOCATION -> ask(request, R.string.ask_location, settings.location[origin, tab.isPrivate],
                { settings.location[origin, tab.isPrivate] = it }) { if (browser.places.shown != null) answer(true) else browser.activity.askLocation(answer) }
            WPEPermissionRequest.RESOURCE_NOTIFICATIONS -> {
                val choice = settings.notifications[origin, tab.isPrivate]
                if (tab.isPrivate || (choice == null && !settings.askNotifications)) request.deny()
                else ask(request, R.string.ask_notifications, choice, { browser.notifications.choose(origin, it) }) {
                    browser.activity.askNotifications { granted ->
                        answer(granted)
                        if (!granted) browser.notice = Notice(browser.activity.getString(R.string.notifications_off), R.string.settings, long = true) {
                            browser.activity.showNotificationSettings()
                        }
                    }
                }
            }
            // WebKit remembers what the user allows.
            WPEPermissionRequest.RESOURCE_WEBSITE_DATA -> browser.questions += Question(tab, browser.activity.getString(R.string.ask_site_data, request.requestingSite),
                browser.activity.getString(R.string.ask_site_data_text, siteOf(origin)), R.string.allow, R.string.block, key = request) { yes, _, _ -> answer(yes == true) }
            else -> {
                val wanted = request.resources
                val calls = browser.calls
                if (!calls.isFor(wanted)) return request.deny()
                ask(request, calls.titleFor(wanted), calls.choice(wanted, origin, tab.isPrivate), { calls.keep(wanted, origin, tab.isPrivate, it) }) {
                    browser.activity.askAll(calls.permissions(wanted)) { granted ->
                        answer(granted)
                        if (!granted) browser.notice = Notice(browser.activity.getString(R.string.capture_off), R.string.settings, long = true) {
                            browser.activity.showAppSettings()
                        }
                    }
                }
            }
        }
    }

    /** Answers with the [choice] that the user made for the site before, or asks them to make one. */
    private fun ask(request: WPEPermissionRequest, title: Int, choice: Boolean?, keep: (Boolean) -> Unit, allow: () -> Unit) {
        when (choice) {
            true -> allow()
            false -> request.deny()
            null -> browser.questions += Question(tab, browser.activity.getString(title), siteOf(request.origin.toString()),
                R.string.allow, R.string.block, key = request) { yes, _, _ ->
                if (yes != null) keep(yes)
                if (yes == true) allow() else request.deny()
            }
        }
    }

    override fun onQueryPermissionState(view: WebView, query: WPEPermissionStateQuery): Boolean {
        val capture = arrayOf(query.resource)
        if (browser.calls.isFor(capture)) {
            query.answer(when (browser.calls.choice(capture, query.origin.toString(), tab.isPrivate)) {
                true -> if (browser.activity.hasAll(browser.calls.permissions(capture))) WPEPermissionStateQuery.STATE_GRANTED else WPEPermissionStateQuery.STATE_PROMPT
                false -> WPEPermissionStateQuery.STATE_DENIED
                null -> WPEPermissionStateQuery.STATE_PROMPT
            })
            return true
        }
        if (query.resource != WPEPermissionRequest.RESOURCE_NOTIFICATIONS) return false
        query.answer(when (settings.notifications[query.origin.toString(), tab.isPrivate]) {
            true -> if (browser.notifications.areOn) WPEPermissionStateQuery.STATE_GRANTED else WPEPermissionStateQuery.STATE_PROMPT
            false -> WPEPermissionStateQuery.STATE_DENIED
            null -> if (settings.askNotifications && !tab.isPrivate) WPEPermissionStateQuery.STATE_PROMPT else WPEPermissionStateQuery.STATE_DENIED
        })
        return true
    }

    override fun onShowNotification(view: WebView, notification: WPENotification) = browser.notifications.show(tab, notification)

    override fun onCloseNotification(view: WebView, notification: WPENotification) = browser.notifications.closed(notification)

    override fun onPermissionRequestCanceled(view: WebView, request: WPEPermissionRequest) {
        browser.questions.removeAll { it.key === request }
    }
}
