package io.github.aftercolour.lyra

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.wpewebkit.wpeview.WPEContentFilter
import org.wpewebkit.wpeview.WPEDownload
import org.wpewebkit.wpeview.WPELoginForm
import org.wpewebkit.wpeview.WPEResourceError
import org.wpewebkit.wpeview.WPEResourceRequest
import org.wpewebkit.wpeview.WPEUserScript
import org.wpewebkit.wpeview.WebContext
import org.wpewebkit.wpeview.WebView
import org.wpewebkit.wpeview.WebsiteDataType

/** A tab. It shows the start page while [url] is null, and has a [view] only while its page is alive. */
class Tab(val id: Long, val isPrivate: Boolean, url: String?, title: String = "") {
    /** Whose window it is in, if that is not one of Lyra itself. */
    var site: SiteApp? = null
    var url by mutableStateOf(url)
    var title by mutableStateOf(title)
    var group by mutableStateOf<TabGroup?>(null)
    /** What it is shown side by side with. */
    var pair by mutableStateOf<TabPair?>(null)
        internal set
    var progress by mutableStateOf(100)
    var canGoBack by mutableStateOf(false)
    var canGoForward by mutableStateOf(false)
    var thumbnail by mutableStateOf<Bitmap?>(null)
    /** The color at the end of what the page last showed. */
    var ground by mutableStateOf<Int?>(null)
    var problem by mutableStateOf<Problem?>(null)
    var view by mutableStateOf<WebView?>(null)
    /** The page looks like an article. */
    var readable by mutableStateOf(false)
    /** The reader view, while it is open. The page stays behind it as it was. */
    var reader by mutableStateOf<WebView?>(null)
    val shownView: WebView? get() = reader ?: view
    /** How much the filters kept from the page. */
    var blocked by mutableIntStateOf(0)
    /** The page is in another language than the one that pages are translated into. */
    var isForeign by mutableStateOf(false)
    /** The translation of the page that is there now. */
    internal var translation by mutableStateOf<Translator.Work?>(null)
    val isTranslated: Boolean get() = translation != null
    /** The pages that follow are translated, too, until the user wants the original. */
    var translates = false

    var opener: Long? = null
    var savedState: ByteArray? = null
    /** Its page was open before, so that loading it again is no new visit. */
    var wasOpen = false
    /** The user wants another page, which WebKit has not begun to load. */
    var isAsking = false
    var lastShown = 0L
    /** The http address that Lyra opens over https, and how often in a row it did. */
    var upgraded: String? = null
    var upgrades = 0
    internal var events: PageEvents? = null
    internal var content = PageContent()
    /** The camera and the microphone that the page has, also while they are paused. */
    var capture by mutableStateOf<Capture?>(null)
    /** The origin and the name that the user signs in with there: the password may be asked on the next page. */
    internal var signInName: Pair<String, String>? = null
    /** The last login form with a password in it that was not submitted. */
    internal var typedForm: WPELoginForm? = null
}

/** Why a page is not shown. [insecure] is the http address to offer when the site has no https, [dangerous] the one of a site that Lyra warns of. It opens by itself if it only [awaitsVpn]. */
class Problem(val title: Int, val text: Int? = null, val insecure: String? = null, val dangerous: String? = null,
    val isCrash: Boolean = false, val awaitsVpn: Boolean = false)

/** The filters and scripts that WebKit has for a page. A window that the page opened shares them. */
internal class PageContent {
    var filters: List<WPEContentFilter>? = null
    var scripts: List<Pair<String, Boolean>>? = null
    /** [Extensions.revision] as it was then. */
    var extensions = 0
}

/**
 * What Lyra asks the user about the page of [tab], shown with it. The [answer] is whether the user agreed, or null if
 * they left the question, and the name and the password if it is to [signIn]. The [other] answer is one for good.
 */
class Question(val tab: Tab, val title: String, val text: String, val yes: Int, val no: Int = R.string.cancel,
               val signIn: Boolean = false, val key: Any? = null, val other: Pair<Int, () -> Unit>? = null,
               val answer: (Boolean?, String, String) -> Unit)

/** Things to do with what the user held the finger on. The names in [more] are no resources, such as those of actions that extensions add. */
class Sheet(val title: String, val actions: List<Pair<Int, () -> Unit>>, var more: List<Pair<String, () -> Unit>> = emptyList()) {
    /** Actions with names that the user gave. */
    constructor(title: String, choices: Map<Long, String>, choose: (Long) -> Unit) : this(title, choices.map { (id, _) -> 0 to { choose(id) } }) {
        names = choices.values.toList()
    }
    var names: List<String>? = null
        private set
}

/** A few lines for the user to fill in, each with its name and what is in it already. [done] gets them, and tells whether they will do. Nothing can take a picture of a [secret] one. */
class Form(val title: String, val fields: List<Pair<Int, String>>, val yes: Int, val secret: Boolean = false, val text: String? = null,
           val done: (List<String>) -> Boolean)

/** A short message over the page, with something to do about it. */
class Notice(val text: String, val action: Int? = null, val long: Boolean = false, val run: () -> Unit = {})

/** What Lyra shows over the page. Back goes to [parent]. */
enum class Screen(val title: Int, val parent: Screen? = null) {
    HISTORY(R.string.history), DOWNLOADS(R.string.downloads), BOOKMARKS(R.string.bookmarks), SETTINGS(R.string.settings),
    SEARCH(R.string.search, SETTINGS), COLORS(R.string.colors, SETTINGS), BAR(R.string.bar_position, SETTINGS),
    START(R.string.start_page, SETTINGS), PAGES(R.string.pages, SETTINGS),
    SYNC(R.string.sync, SETTINGS), SCAN(R.string.sync_scan, SYNC), DEVICES(R.string.sync_devices_tabs),
    PASSWORDS(R.string.passwords, SETTINGS), PRIVACY(R.string.privacy, SETTINGS), SITES(R.string.site_settings, PRIVACY), CLEAR(R.string.clear_data, PRIVACY),
    VPN(R.string.vpn_and_place, SETTINGS), CITY(R.string.city, VPN), WEATHER(R.string.weather_city, START),
    EXTENSIONS(R.string.extensions, SETTINGS), ABOUT(R.string.about, SETTINGS), LICENSES(R.string.licenses, ABOUT);

    val depth: Int get() = if (parent == null) 0 else parent.depth + 1
}

// Each live page has a web process, which takes hundreds of megabytes on heavy sites.
private const val MAX_LIVE_PAGES = 5

private const val THEME_FILES = "https://themes.vivaldi.net/install/"

/** All that a window holds. The one of a [site] on the home screen has its page only, with the windows that the page opens. */
class Browser(internal val activity: MainActivity, val site: SiteApp? = null) {
    internal val app = activity.application as LyraApp
    val store = app.store
    val settings = store.settings
    val history = app.history
    val downloads = app.downloads
    val adBlock = app.adBlock
    val dangerousSites = app.dangerousSites
    val updater = app.updater
    val sync = app.sync
    val looks = app.looks
    val vpn = app.vpn
    val places = app.places
    internal val notifications = app.notifications
    val passwords by lazy { app.passwords.also { it.onFailure = { notice = Notice(activity.getString(R.string.passwords_not_saved)) } } }
    val extensions = app.extensions
    internal val extensionHost = ExtensionHost(this, extensions)
    /** The page of an extension that is open over the tab. */
    internal var extensionPage by mutableStateOf<ExtensionPage?>(null)
    val tabs = mutableStateListOf<Tab>()
    var selected by mutableStateOf<Tab?>(null)
        private set
    var overview by mutableStateOf(false)
    var editing by mutableStateOf(false)
    var menu by mutableStateOf(false)
    var fullscreen by mutableStateOf(false)
        internal set
    var screen by mutableStateOf<Screen?>(null)
    /** The step of the welcome that is on the screen. */
    var welcome by mutableStateOf<Int?>(null)
    var finding by mutableStateOf(false)
        private set
    /** How many matches the search in the page has, or null before the answer. */
    var matches by mutableStateOf<Int?>(null)
        private set
    var sheet by mutableStateOf<Sheet?>(null)
    var form by mutableStateOf<Form?>(null)
    /** The look of the site is being chosen. */
    private var stylingNow by mutableStateOf(false)
    var styling: Boolean
        get() = stylingNow
        set(value) {
            val ends = stylingNow && !value
            stylingNow = value
            // The pages that load from now on begin with the new look.
            if (ends) applyToPages()
        }
    var notice by mutableStateOf<Notice?>(null)
    /** The recovery code is on the screen. */
    var syncCodeShown by mutableStateOf(false)
    /** The one that the bookmarks screen shows. */
    var folder by mutableLongStateOf(BOOKMARKS)
    val speaker = Speaker(this)
    internal val questions = mutableStateListOf<Question>()
    val question: Question? get() = questions.find { it.tab === selected } ?: pairs.beside?.let { tab -> questions.find { it.tab === tab } }
    /** The capsule shrinks to the site's name while the user scrolls down. */
    var compact by mutableStateOf(false)
    /** The user moves the widgets of the start page. */
    var arranging by mutableStateOf(false)
    val edge = PageEdge()
    /** The tab that the finger carries out of the ones beside the page. */
    internal val carry = io.github.aftercolour.lyra.ui.TabDrag(this)
    val drags = Drags(this)

    private val scripts = PageScripts(activity, settings)
    private val reader = Reader(this)
    internal val frames = Frames(this)
    val signIns = SignIns(this)
    val translator = Translator(this)
    val media = Media(this)
    val calls = Calls(this)
    val printing = Printing(this)
    val weather = Weather(settings)
    val groups = Groups(this)
    val pairs = Pairs(this)
    val selection = Selection(this)
    val privateLock = PrivateLock(this)
    internal val apps = AppMaker(this)
    /** What the passwords screen looks for as it opens. */
    var passwordsOf = ""
        private set
    private var ownAgent: String? = null
    private var textSizeSet = false
    private var nextId = 1L
    private var clock = 0L
    private var privateContext: WebContext? = null
    /** The hosts that the user opened in spite of the warning, until Lyra ends. */
    private val trusted = mutableSetOf<String>()

    val shownTabs: List<Tab> get() = tabs.filter { it.isPrivate == (selected?.isPrivate == true) }

    /** Brings the tabs of the last time back. With a [link] on its way, the last page is not loaded just to be covered. */
    fun start(link: Boolean) {
        adBlock.onChange = ::applyToPages
        dangerousSites.onChange = ::checkPages
        dangerousSites.refresh()
        extensions.onChange = {
            for (tab in tabs) if (!tab.isPrivate) tab.view?.let { extensionHost.attach(tab, it) }
            applyToPages()
        }
        store.bookmarks.onChange = extensionHost.api::bookmarkChanged
        startVpn()
        downloads.onEnd = { item ->
            if (item.state == DownloadState.DONE && item.name.endsWith(".conf", true)) lookAt(item)
            if (item.state == DownloadState.DONE) notice = Notice(item.name, R.string.open) { downloads.open(item) }
            else if (item.state == DownloadState.FAILED)
                notice = Notice(activity.getString(R.string.download_failed, item.name), R.string.show) { screen = Screen.DOWNLOADS }
        }
        updater.onNews = {
            notice = if (updater.state == UpdateState.READY)
                Notice(activity.getString(R.string.update_ready, updater.version), R.string.update, long = true) { updater.install() }
            else Notice(activity.getString(R.string.update_available, updater.version), R.string.download, long = true) { updater.download() }
        }
        updater.start()
        sync.window = syncWindow
        val (saved, index) = if (updater.wasReplaced() || settings.restoreTabs) store.loadSession() else emptyList<SavedTab>() to 0
        val were = saved.mapNotNull { it.group }.distinct().associateWith { TabGroup(it.name, it.color, it.collapsed) }
        saved.forEach { tabs += Tab(nextId++, false, it.url, it.title).apply { wasOpen = true; group = it.group?.let(were::get) } }
        saved.forEachIndexed { i, it -> if (it.share != null && i + 1 < saved.size) pairs.join(tabs[i], tabs[i + 1], it.share) }
        if (link) {
            // The address takes an empty tab, if there is one, instead of leaving one more behind each time.
            tabs.lastOrNull { it.url == null && it.group == null }?.let(::select)
            return
        }
        val tab = tabs.getOrNull(index) ?: tabs.lastOrNull()
        if (tab != null) select(tab) else newTab()
        if (!settings.welcomed) welcome = 0
    }

    /** Opens the page of the [site], or the one of its pages that was open. */
    fun startApp(page: String?) {
        val site = site ?: return
        startVpn()
        val tab = Tab(nextId++, false, page?.takeIf(site::has) ?: site.url).apply { this.site = site }
        tabs += tab
        select(tab)
    }

    /** From the window of a site to a new tab of Lyra. */
    fun openInLyra(url: String) {
        activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url), activity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Back from another site to the one of this window. */
    fun returnToSite() {
        val tab = selected ?: return
        val site = site ?: return
        if (tabs.any { it.id == tab.opener }) close(tab) else load(tab, site.url)
    }

    private val syncWindow = object : Sync.Window {
        private var signIn: Tab? = null

        override val openTabs get() = tabs.filter { !it.isPrivate && it !== signIn }.mapNotNull { tab -> tab.url?.let { SyncedTab(tab.title, it) } }

        override fun openSignIn(url: String) {
            closeSignIn()
            signIn = newTab(url)
        }

        override fun closeSignIn() {
            signIn?.let { if (it in tabs) close(it) }
            signIn = null
        }

        override fun showSync() { screen = Screen.SYNC }

        override fun applyChoices() {
            setHidingEverywhere(settings.hideFromTrackers)
            adBlock.refresh()
            dangerousSites.refresh()
        }

        override fun receive(page: SyncSent) {
            val tab = Tab(nextId++, false, clean(page.url), page.title)
            tabs += tab
            extensionHost.tabCreated(tab)
            notice = Notice(activity.getString(R.string.sync_received, page.from, page.title.ifBlank { siteOf(page.url) }), R.string.show, long = true) { select(tab) }
        }

        override fun tell(text: String) { notice = Notice(text) }
    }

    /** Lets the user say which of their devices gets the page. */
    fun sendToDevice(tab: Tab) {
        val url = tab.url ?: return
        val devices = sync.devices
        sheet = Sheet(activity.getString(R.string.sync_send), emptyList(), devices.map { it.name to { sync.send(it, SyncedTab(tab.title, clean(url))) } })
    }

    fun endWelcome() {
        welcome = null
        settings.welcomed = true
    }

    /** What [save] writes, for noticing when it changes: private tabs are never in it. */
    fun session(): Pair<List<SavedTab>, Int> {
        val kept = tabs.filter { !it.isPrivate }
        val last = selected?.takeIf { !it.isPrivate } ?: kept.maxByOrNull { it.lastShown }
        return kept.map { SavedTab(it.url, it.title, it.group?.run { SavedGroup(id, name, color, collapsed) }, it.pair?.run { share.takeIf { _ -> left === it } }) } to kept.indexOf(last).coerceAtLeast(0)
    }

    fun save() {
        if (site == null) session().let { (kept, index) -> store.saveSession(kept, index) }
        history.save()
    }

    fun newTab(url: String? = null, isPrivate: Boolean = false): Tab {
        val here = selected
        if (site != null && here != null) return here.also { url?.let(::openInLyra) }
        val tab = Tab(nextId++, isPrivate, url)
        tabs += tab
        extensionHost.tabCreated(tab)
        select(tab)
        return tab
    }

    fun select(tab: Tab) {
        val isOther = selected !== tab
        if (isOther) {
            // The page that stays on the screen would show the text as selected on and on.
            if (pairs.beside === tab) selection.clear() else selection.leave()
            inspected = null
        }
        if (isOther) selected?.let { updateThumbnail(it) }
        endFind()
        extensionPage?.let(extensionHost::close)
        selected = tab
        if (isOther) extensionHost.tabSelected(tab)
        arranging = false
        tab.lastShown = ++clock
        tab.group?.collapsed = false
        compact = false
        fullscreen = false
        overview = false
        editing = false
        menu = false
        screen = null
        sheet = null
        form = null
        groups.open = null
        styling = false
        speaker.stop()
        wake(tab)
        freePages()
    }

    /** Moves to the next (+1) or the previous (-1) tab of the same kind; false at the end of the row. */
    fun step(by: Int): Boolean {
        val row = shownTabs.filter { it === selected || it.group?.collapsed != true }
        val next = row.getOrNull(row.indexOf(selected) + by) ?: return false
        select(next)
        return true
    }

    fun close(tab: Tab) {
        val row = tabs.filter { it.isPrivate == tab.isPrivate }
        val at = row.indexOf(tab)
        val wasSelected = selected === tab
        val other = tab.pair?.other(tab)
        pairs.part(tab)
        tabs.remove(tab)
        notifications.close(tab)
        dropView(tab)
        extensionHost.tabClosed(tab)
        if (tab.isPrivate && tabs.none { it.isPrivate }) {
            // The end of the private session: its cookies and cache go with its context.
            privateContext?.let { places.leave(it); it.destroy() }
            privateContext = null
            privateLock.forget()
            settings.choices.forEach { it.forgetPrivate() }
            downloads.forgetPrivate()
        }
        if (!wasSelected) return
        val keepOverview = overview
        val next = other ?: tabs.find { it.id == tab.opener } ?: row.getOrNull(at + 1) ?: row.getOrNull(at - 1)
            ?: tabs.maxByOrNull { it.lastShown }
        if (next == null && site != null) return activity.finishAndRemoveTask()
        if (next != null) select(next) else newTab()
        overview = keepOverview && next != null
    }

    /** Shows the tabs that are not private. */
    fun leavePrivate() {
        val last = tabs.filter { !it.isPrivate }.maxByOrNull { it.lastShown }
        if (last != null) select(last) else newTab()
    }

    fun closePrivate() {
        val open = overview
        if (selected?.isPrivate == true) leavePrivate()
        tabs.filter { it.isPrivate }.forEach(::close)
        overview = open
    }

    /** Closes a tab at the user's wish, with a way back. Nothing is kept of a private one. */
    fun dismiss(tab: Tab) {
        val pair = tab.pair
        // The other one takes its place first.
        if (pair != null && pair === pairs.shown && !overview && pair.leaving == null) pairs.leave(tab, true) else remove(tab)
    }

    /** The user can take it back, and what else [again] does then. */
    internal fun remove(tab: Tab, again: () -> Unit = {}) {
        val at = tabs.indexOf(tab)
        if (at < 0) return
        tab.view?.let { tab.savedState = it.saveState() }
        tab.wasOpen = true
        close(tab)
        if (tab.isPrivate || tab.url == null) return
        notice = Notice(activity.getString(R.string.tab_closed), R.string.undo) {
            if (tab !in tabs) {
                tabs.add(at.coerceAtMost(tabs.size), tab)
                groups.gather()
                again()
                if (!overview) select(tab)
            }
        }
    }

    /** Opens the article of the page without the rest of it, or goes back to the page. */
    fun toggleReader(then: ((WebView) -> Unit)? = null) {
        val tab = selected ?: return
        if (tab.reader != null) return closeReader(tab)
        val page = tab.view ?: return
        reader.make(tab) { html ->
            if (html == null) notice = Notice(activity.getString(R.string.no_article))
            else if (tab.reader == null && tab.view === page) {
                endFind()
                val view = WebView(activity, contextOf(tab))
                applyTextSize(view)
                view.setWebViewClient(reader.Events())
                view.setWebChromeClient(reader.Chrome())
                view.setUserScripts(listOf(selection.script))
                selection.attach(tab, view)
                view.loadHtml(html, tab.url)
                tab.reader = view
                compact = false
                then?.invoke(view)
            }
        }
    }

    private fun closeReader(tab: Tab) {
        val view = tab.reader ?: return
        if (tab === selected) {
            selection.leave()
            speaker.stop()
            endFind()
            fullscreen = false
            compact = false
        }
        tab.reader = null
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        edge.leave(view)
        view.destroy()
    }

    /** Reads the article of the page aloud, in the reader view. */
    fun readAloud() {
        val view = selected?.reader
        if (view != null) speaker.start(view) else toggleReader { reader.whenReady(it) { speaker.start(it) } }
    }

    internal fun closeReader(view: WebView) { tabs.find { it.reader === view }?.let(::closeReader) }

    /** Finds out what Lyra can do with the page that has come. */
    internal fun examine(tab: Tab) {
        reader.check(tab)
        translator.check(tab)
    }

    /** Opens what the user typed: an address, or a search. */
    fun open(typed: String) = go(destinationFor(typed, settings.search, settings.keywords).url)

    /** Opens an address from outside of Lyra. */
    fun openLink(url: String) {
        // It comes again the next time.
        welcome = null
        // An empty tab takes the address; a private one never does.
        if (selected?.let { it.url == null && !it.isPrivate } == true) go(url) else newTab(url)
    }

    /** An empty tab with the keyboard. */
    fun startSearch() {
        welcome = null
        val empty = tabs.lastOrNull { it.url == null && !it.isPrivate && it.group == null && it.pair == null }
        if (empty != null) select(empty) else newTab()
        editing = true
    }

    /** Opens the address in the selected tab. */
    fun go(address: String) {
        val tab = selected ?: return
        editing = false
        overview = false
        compact = false
        arranging = false
        screen = null
        load(tab, clean(address))
    }

    internal fun clean(address: String) = if (settings.stripTracking) withoutTracking(address) else address

    internal fun load(tab: Tab, address: String) {
        val url = secure(tab, address)
        closeReader(tab)
        endFind()
        tab.url = url
        tab.problem = null
        tab.savedState = null
        tab.wasOpen = false
        val view = tab.view
        if (view == null) {
            wake(tab)
            return
        }
        if (waitsForVpn(url)) return tab.events?.await(view, url) ?: Unit
        prepare(tab, view, url)
        tab.isAsking = true
        if (isDangerous(url)) tab.events?.warn(view, url) else view.loadUrl(url)
    }

    internal fun isDangerous(url: String): Boolean {
        if (!settings.warnDangerous) return false
        val host = Uri.parse(url).host?.lowercase() ?: return false
        return host !in trusted && host in dangerousSites
    }

    /** Opens the page of a [Problem] that Lyra warned of. */
    fun openDangerous(address: String) {
        trusted += Uri.parse(address).host?.lowercase() ?: return
        load(selected ?: return, address)
    }

    /** The list came after the pages. */
    private fun checkPages() {
        for (tab in tabs) {
            val view = tab.view ?: continue
            val url = tab.url ?: continue
            if (tab.problem == null && isDangerous(url)) tab.events?.warn(view, url)
        }
    }

    /** Whether the site sees less of the phone than there is. */
    fun hidesFrom(url: String, isPrivate: Boolean) = settings.hideFromTrackers && settings.hiding[siteOf(url), isPrivate] != false

    fun setHiding(tab: Tab, on: Boolean) {
        settings.hiding[siteOf(tab.url ?: return), tab.isPrivate] = if (on) null else false
        // A choice of a private tab hides the one below it.
        if (on && tab.isPrivate && !hidesFrom(tab.url.orEmpty(), true)) settings.hiding[siteOf(tab.url.orEmpty()), true] = true
        reload()
    }

    fun setHidingEverywhere(on: Boolean) {
        settings.hideFromTrackers = on
        app.webContext.isTrackingPreventionEnabled = on
        privateContext?.isTrackingPreventionEnabled = on
        applyToPages()
    }

    /** The address with https in place of http, where the user wants that and did not let the site off. */
    internal fun secure(tab: Tab, url: String): String {
        if (!settings.httpsOnly || !url.startsWith("http://", true)) return url
        val host = Uri.parse(url).host?.lowercase() ?: return url
        if (isLocalHost(host) || settings.http[host, tab.isPrivate] == true) return url
        tab.upgrades = if (tab.upgraded?.let { Uri.parse(it).host } == host) tab.upgrades + 1 else 1
        tab.upgraded = url
        return "https" + url.substring(4).replaceFirst(Regex("^(://[^/?#]*):80(?=[/?#]|$)"), "$1")
    }

    /** Opens the http address of a [Problem], now and later. */
    fun openInsecure(address: String) {
        val tab = selected ?: return
        settings.http[Uri.parse(address).host?.lowercase() ?: return, tab.isPrivate] = true
        load(tab, address)
    }

    // ---- the VPN

    /** What its panel shows: 0 the servers, 1 the services that have some, and from 2 on one of these. Null while it is closed. */
    var vpnPanel by mutableStateOf<Int?>(null)
    /** What went wrong while it is open, a string of Lyra. */
    var vpnTrouble by mutableStateOf<Int?>(null)
    /** The server whose city is chosen, or null for the city that sites are told. */
    var cityOf by mutableStateOf<VpnServer?>(null)
    private val vpnChanged: () -> Unit = { followVpn() }
    private var hadVpn = false
    private var extensionsWait = false

    /** Before there is a page. */
    private fun startVpn() {
        vpn.onChange += vpnChanged
        app.windows += this
        vpn.start()
        places.apply()
        hadVpn = vpn.state != VpnState.OFF
        if (site != null) return
        if (vpn.holds) extensionsWait = true else extensionHost.start()
        extensionsBegan = !extensionsWait
    }
    private var extensionsBegan = false

    /** Whether the page would go around the VPN now, or never come. */
    internal fun waitsForVpn(url: String) = vpn.holds && (url.startsWith("http:", true) || url.startsWith("https:", true)) &&
        Uri.parse(url).host?.lowercase() !in setOf("localhost", "127.0.0.1")

    private fun followVpn() {
        val hasVpn = vpn.state != VpnState.OFF
        if (hasVpn != hadVpn) {
            hadVpn = hasVpn
            for (tab in tabs) {
                tab.view?.settings?.webRTCEnabled = !hasVpn
                // A call ends, since it would go on to tell the address.
                if (hasVpn && tab.capture != null) { putToSleep(tab); if (tab === selected || tab === pairs.beside) wake(tab) }
            }
        }
        if (vpn.isRevoked) {
            extensionPage?.let(extensionHost::close)
            if (extensionsBegan && !extensionsWait) { extensionHost.pause(); extensionsWait = true }
            for (tab in tabs) if (tab.view != null && waitsForVpn(tab.url.orEmpty())) {
                putToSleep(tab)
                tab.problem = Problem(R.string.vpn_wait, awaitsVpn = true)
            }
        }
        if (!vpn.holds) {
            if (extensionsWait) {
                extensionsWait = false
                if (extensionsBegan) extensionHost.resume() else extensionHost.start()
                extensionsBegan = true
            }
            for (tab in tabs.filter { it.problem?.awaitsVpn == true }) {
                val url = tab.url
                if (tab.view != null && url != null) load(tab, url)
                else {
                    tab.problem = null
                    if (tab === selected || tab === pairs.beside) wake(tab)
                }
            }
        } else for (tab in tabs) {
            // What only just begins to load would never come.
            val url = tab.url ?: continue
            if (tab.problem == null && tab.progress < 100 && tab.events?.shown != url && waitsForVpn(url)) tab.view?.let { tab.events?.await(it, url) }
        }
    }

    /** Has Android ask the user first, if it wants to. */
    fun turnVpn(on: Boolean) {
        if (vpn.chosen == null) { vpnPanel = 0; return }
        val question = if (on) runCatching { vpn.question() }.getOrElse { return tellTrouble(R.string.vpn_not_allowed) } else null
        if (question == null) vpn.turn(on)
        else activity.askVpn(question) { if (it) vpn.turn(true) else tellTrouble(R.string.vpn_not_allowed) }
    }

    // The panel would cover a message.
    private fun tellTrouble(text: Int) {
        if (vpnPanel != null) vpnTrouble = text else notice = Notice(activity.getString(text), long = true)
    }

    fun leaveVpnPage() { vpnPanel = vpnPanel?.let { if (it >= 2 && vpn.servers.isNotEmpty()) 1 else if (it > 0) 0 else null } }

    fun chooseCity(server: VpnServer?) {
        cityOf = server
        vpnPanel = null
        menu = false
        screen = Screen.CITY
    }

    fun chooseServer(server: VpnServer) {
        vpn.choose(server)
        if (vpn.isRevoked) turnVpn(true)
    }

    /** Lets the user name a WireGuard file. */
    fun addServer() = activity.chooseFiles(arrayOf("*/*"), false) { files ->
        val file = java.io.File(files?.firstOrNull() ?: return@chooseFiles)
        val text = if (file.length() < 65536) runCatching { file.readText() }.getOrDefault("") else ""
        // The key is not to lie around.
        file.delete()
        addServer(file.name, text)
    }

    fun addServer(name: String, text: String, turnOn: Boolean = false) {
        vpnTrouble = null
        val problem = vpn.add(name, text, places.all)
        if (problem != null) tellTrouble(problem)
        else if (turnOn && vpn.state == VpnState.OFF) turnVpn(true)
    }

    /** Offers to add the server if the downloaded file is one of WireGuard. */
    private fun lookAt(item: Download) {
        val file = item.file ?: return
        kotlin.concurrent.thread {
            val text = runCatching { activity.contentResolver.openInputStream(file)?.use { String(it.readNBytes(65536)) } }.getOrNull() ?: return@thread
            if (WireGuard.read(text)?.isUsable == true) activity.runOnUiThread {
                if (vpn.servers.any { it.text == text }) return@runOnUiThread
                vpn.found = FoundServer(item.name, text)
                notice = null
                vpnPanel = 0
            }
        }
    }

    fun reload() {
        val tab = selected ?: return
        tab.upgrades = 0
        closeReader(tab)
        // After a problem WebKit shows an empty page in place of the one that did not load.
        if (tab.problem != null || tab.view == null || waitsForVpn(tab.url.orEmpty())) load(tab, tab.url ?: return)
        else {
            prepare(tab, tab.view ?: return, tab.url.orEmpty())
            tab.view?.reload()
        }
    }

    /** The system's back gesture; false when there is nothing left to go back to. */
    fun back(): Boolean {
        val tab = selected ?: return false
        // Nothing of the tab may show, so Lyra goes away.
        if (privateLock.hides) return false
        when {
            form != null -> form = null
            sheet != null -> sheet = null
            groups.open != null -> groups.open = null
            inspected != null -> inspected = null
            vpnPanel != null -> leaveVpnPage()
            welcome != null -> welcome = welcome?.let { if (it > 0) it - 1 else return true.also { endWelcome() } }
            menu -> menu = false
            styling -> styling = false
            editing -> editing = false
            extensionPage != null -> extensionPage?.let { if (!it.isPopup && it.view.canGoBack()) it.view.goBack() else extensionHost.close(it) }
            screen != null -> leaveScreen()
            question != null -> question?.let { answer(it, null) }
            selection.marks != null -> selection.clear()
            finding -> endFind()
            overview -> overview = false
            fullscreen -> tab.shownView?.exitFullscreen()
            arranging -> arranging = false
            tab.reader != null -> closeReader(tab)
            // The other site gets the whole room.
            tab.url == null && pairs.beside != null -> close(tab)
            tab.url == null -> return false
            tab.canGoBack -> { tab.problem = null; tab.view?.goBack() }
            tabs.any { it.id == tab.opener } -> close(tab)
            site != null -> return false
            else -> goHome(tab)
        }
        return true
    }

    val canGoBack: Boolean
        get() = site != null || privateLock.hides || selected?.url != null || pairs.beside != null || form != null || welcome != null || menu || styling || editing || overview || screen != null || sheet != null || groups.open != null || inspected != null || vpnPanel != null || selection.marks != null || arranging || extensionPage != null

    /** The start page, in a tab that has it already or in a new one: no page is lost. */
    fun home() {
        val isPrivate = selected?.isPrivate == true
        val empty = tabs.lastOrNull { it.url == null && it.isPrivate == isPrivate }
        if (empty != null) select(empty) else newTab(isPrivate = isPrivate)
    }

    /** Back to the widgets, if the screen was opened from there. */
    fun leaveScreen() {
        val parent = store.bookmarks[folder]?.folder
        if (screen == Screen.BOOKMARKS && folder != BOOKMARKS) folder = parent?.takeIf { it != FAVORITES } ?: BOOKMARKS
        else screen = if (arranging || screen == Screen.WEATHER && !fromSettings) null else screen?.parent
    }

    private var fromSettings = false

    fun chooseWeatherCity() {
        fromSettings = screen == Screen.START
        screen = Screen.WEATHER
    }

    fun showPasswords(of: String = "") {
        passwordsOf = of
        screen = Screen.PASSWORDS
    }

    fun setPasswordKeeper(choice: Int) {
        settings.passwords = choice
        sync.switched()
        for (tab in tabs) tab.view?.let { signIns.apply(tab, it) }
    }

    fun showBookmarks(at: Long = BOOKMARKS) {
        folder = at
        screen = Screen.BOOKMARKS
    }

    fun isBookmarked(url: String) = store.bookmarks.pages.any { it.url == url && it.folder != FAVORITES }

    /** Keeps the page, or opens what can be done with the bookmark that it has. */
    fun bookmark(tab: Tab) {
        val url = tab.url ?: return
        val known = store.bookmarks.pages.find { it.url == url && it.folder != FAVORITES }
        if (known != null) return showActions(known)
        val added = store.bookmarks.add(BOOKMARKS, tab.title, url)
        notice = Notice(activity.getString(R.string.bookmark_added), R.string.change) { showActions(added) }
    }

    fun showActions(item: Bookmark) {
        val bookmarks = store.bookmarks
        val url = item.url
        val actions = mutableListOf<Pair<Int, () -> Unit>>()
        if (url != null) {
            if (screen == Screen.BOOKMARKS) actions += R.string.open_new_tab to { openInBackground(url) }
            actions += R.string.copy_link to { activity.copy(url) }
            actions += R.string.share_link to { activity.share(url) }
        }
        actions += R.string.change to {
            form = Form(activity.getString(if (url == null) R.string.folder else R.string.bookmark),
                listOfNotNull(R.string.name to item.name, url?.let { R.string.address to it }), R.string.save) { values ->
                val address = values.getOrNull(1)?.let { destinationFor(it, settings.search, emptyList()) }
                if (values[0].isBlank() || address?.engine != null) false
                else true.also { bookmarks.change(item.id, values[0].trim(), address?.url) }
            }
        }
        actions += R.string.move to { chooseFolder(item) }
        actions += R.string.to_top to { bookmarks.raise(item.id) }
        actions += R.string.delete to {
            val undo = bookmarks.remove(item.id)
            notice = Notice(activity.getString(if (url == null) R.string.folder_removed else R.string.bookmark_removed), R.string.undo, run = undo)
        }
        sheet = Sheet(item.name, actions)
    }

    private fun chooseFolder(item: Bookmark) {
        val bookmarks = store.bookmarks
        fun isWithin(folder: Long): Boolean = folder == item.id || bookmarks[folder]?.let { isWithin(it.folder) } == true
        val places = mutableListOf(FAVORITES to activity.getString(R.string.favorites), BOOKMARKS to activity.getString(R.string.bookmarks))
        // Favorites are the tiles of the start page, where a folder has no place.
        if (item.url == null) places.removeAt(0)
        bookmarks.folders.filter { !isWithin(it.id) }.mapTo(places) { it.id to it.name }
        sheet = Sheet(activity.getString(R.string.move), places.toMap() - item.folder) { bookmarks.move(item.id, it) }
    }

    fun newFolder() {
        val at = folder
        form = Form(activity.getString(R.string.new_folder), listOf(R.string.name to ""), R.string.add_widget) { (name) ->
            if (name.isBlank()) false else true.also { store.bookmarks.add(at, name.trim(), null) }
        }
    }

    fun arrange() {
        val tab = selected
        if (tab == null || tab.url != null || tab.isPrivate) newTab()
        screen = null
        arranging = true
    }

    fun share(tab: Tab) { activity.share(clean(tab.url ?: return)) }

    fun showOverview() {
        menu = false
        editing = false
        val tab = selected
        val view = tab?.shownView
        if (tab == null || view == null || tab.url == null) {
            overview = true
            return
        }
        // The page flies to its card, so its picture has to be there. It does not wait long for it.
        var shown = false
        val show = { if (!shown && tab === selected) { shown = true; overview = true } }
        updateThumbnail(tab, show)
        view.postDelayed(show, 150)
    }

    fun destroy() {
        vpn.onChange -= vpnChanged
        app.windows -= this
        frames.destroy()
        extensionHost.destroy()
        if (site == null) extensions.onChange = {}
        if (sync.window === syncWindow) sync.window = null
        speaker.destroy()
        translator.destroy()
        media.destroy()
        calls.destroy()
        tabs.forEach(::dropView)
        if (site == null) notifications.leaveAll()
        privateContext?.let { places.leave(it); it.destroy() }
        privateContext = null
    }

    /** Makes a tab that has nothing to show an empty one. The window of a site has no such tabs. */
    internal fun clear(tab: Tab) { if (site == null) goHome(tab) }

    private fun goHome(tab: Tab) {
        endFind()
        dropView(tab)
        tab.savedState = null
        tab.url = null
        tab.title = ""
        tab.problem = null
        tab.thumbnail = null
        compact = false
    }

    internal fun updateThumbnail(tab: Tab, onDone: () -> Unit = {}) {
        val view = tab.shownView ?: return
        if (tab.url == null || view.width == 0) return
        view.captureSnapshot(WebView.SNAPSHOT_REGION_VISIBLE, 540, 0) {
            if (it != null) {
                tab.thumbnail = it
                // One that the graphics chip has cannot be read as it is.
                if (it.width > 8 && it.height > 8) tab.ground = runCatching {
                    val readable = if (it.config == Bitmap.Config.HARDWARE) checkNotNull(it.copy(Bitmap.Config.ARGB_8888, false)) else it
                    readable.getPixel(it.width - 4, it.height - 4) or (0xFF shl 24)
                }.getOrNull()
            }
            onDone()
        }
    }

    /** Gets the ad blocker ready before there is a page. */
    fun loadFilters() {
        // It loads WebKit.
        app.webContext
        adBlock.start()
    }

    private fun wake(tab: Tab) {
        if (tab.view != null) return
        val url = secure(tab, tab.url ?: return)
        tab.url = url
        if (waitsForVpn(url)) {
            tab.problem = Problem(R.string.vpn_wait, awaitsVpn = true)
            return
        }
        if (tab.problem?.awaitsVpn == true) tab.problem = null
        adBlock.start()
        val view = WebView(activity, contextOf(tab))
        attach(tab, view)
        val state = tab.savedState
        tab.savedState = null
        adBlock.whenReady {
            if (tab.view !== view) return@whenReady
            prepare(tab, view, url)
            if (isDangerous(url)) tab.events?.warn(view, url)
            else if (state == null || !view.restoreState(state)) view.loadUrl(url)
        }
    }

    /** Has the tab next to the selected one ready to be shown. */
    fun wakeBeside() {
        val tab = pairs.beside ?: return
        tab.lastShown = ++clock
        wake(tab)
        freePages()
    }

    private fun contextOf(tab: Tab): WebContext =
        if (tab.isPrivate) privateContext ?: WebContext(activity, false, true).also {
            it.isTrackingPreventionEnabled = settings.hideFromTrackers
            places.equip(it)
            privateContext = it
        } else app.webContext

    private fun attach(tab: Tab, view: WebView) {
        if (tab.isPrivate) view.settings.personalizedLearningEnabled = false
        // Calls would tell the address that the VPN hides.
        view.settings.webRTCEnabled = vpn.state == VpnState.OFF
        frames.apply(view)
        applyTextSize(view, tab)
        val events = PageEvents(this, tab)
        tab.events = events
        view.setWebViewClient(events)
        view.setWebChromeClient(PageChrome(this, tab, events))
        tab.view = view
        if (!tab.isPrivate) app.hasPages = true
        signIns.apply(tab, view)
        media.attach(tab, view)
        selection.attach(tab, view)
        if (hasExtensions(tab)) extensionHost.attach(tab, view)
    }

    /** Makes the tab of a window that the page of [from] opens, and gives its view. */
    internal fun openWindow(from: Tab, view: WebView): WebView {
        val child = Tab(nextId++, from.isPrivate, "about:blank").apply { opener = from.id; group = from.group; site = from.site }
        val window = WebView(activity, view)
        attach(child, window)
        child.content = from.content
        tabs.add(tabs.indexOf(from) + 1, child)
        groups.gather()
        extensionHost.tabCreated(child)
        select(child)
        return window
    }

    /** What extensions run in is one window of Lyra. */
    private fun hasExtensions(tab: Tab) = !tab.isPrivate && site == null

    /** Gives the page the filters, the scripts and the kind of site that its address calls for. */
    internal fun prepare(tab: Tab, view: WebView, url: String) {
        val content = tab.content
        val filters = (if (adBlock.isOn(url, tab.isPrivate)) adBlock.filters else emptyList()) + if (tab.isPrivate) emptyList() else extensions.filters
        if (content.filters != filters) {
            view.setContentFilters(filters)
            content.filters = filters
        }
        val wanted = scripts.sources(tab.isPrivate)
        val revision = if (hasExtensions(tab)) extensions.revision else 0
        if (content.scripts != wanted || content.extensions != revision) {
            view.setUserScripts(wanted.map { (source, mainOnly) -> WPEUserScript(source, mainOnly) } + media.script + selection.script + if (hasExtensions(tab)) extensions.pageScripts() else emptyList())
            content.scripts = wanted
            content.extensions = revision
        }
        val mobile = ownAgent ?: view.settings.userAgentString.also { ownAgent = it }
        val hides = hidesFrom(url, tab.isPrivate)
        if (view.settings.fingerprintingProtectionEnabled != hides) view.settings.fingerprintingProtectionEnabled = hides
        val agent = when {
            settings.desktop[siteOf(url), tab.isPrivate] == true -> desktopAgent(mobile)
            hides -> plainAgent(mobile)
            else -> mobile
        }
        if (view.settings.userAgentString != agent) view.settings.userAgentString = agent
    }

    private fun desktopAgent(mobile: String) =
        mobile.replaceFirst(Regex("\\([^)]*\\)"), "(X11; Linux x86_64)").replace(Regex(" Mobile(/\\S+)?"), "")

    fun lookOf(tab: Tab): SiteLook = settings.looks[siteOf(tab.url.orEmpty()), tab.isPrivate] ?: SiteLook()

    /** Open pages of the site follow at once. Their scripts do with [applyToPages]. */
    fun setLook(tab: Tab, look: SiteLook) {
        val site = siteOf(tab.url ?: return)
        val before = lookOf(tab)
        settings.looks[site, tab.isPrivate] = if (look.isPlain && !tab.isPrivate) null else look
        for (other in tabs) if (other.isPrivate == tab.isPrivate && siteOf(other.url.orEmpty()) == site) other.view?.let { showLook(it, look, other) }
        if ((before.colors == 0) != (look.colors == 0)) applyToPages()
    }

    fun volumeOf(tab: Tab): Int = settings.volumes[siteOf(tab.url.orEmpty()), tab.isPrivate] ?: 100

    fun setVolume(tab: Tab, volume: Int) {
        val site = siteOf(tab.url ?: return)
        settings.volumes[site, tab.isPrivate] = volume.takeIf { it != 100 || tab.isPrivate && settings.volumes[site, false] != null }
        applyVolume(site)
    }

    private fun applyVolume(site: String) {
        for (tab in tabs) if (siteOf(tab.url.orEmpty()) == site) tab.view?.setAudioVolume(volumeOf(tab) / 100f)
    }

    /** Shows the page as the site made it for as long as the user wants to compare. */
    fun holdLook(tab: Tab, original: Boolean) {
        val view = tab.view ?: return
        view.evaluateJavascript("window.__lyraLook && window.__lyraLook(null, $original)", null)
        applyTextSize(view, tab.takeIf { !original })
    }

    private fun showLook(view: WebView, look: SiteLook, tab: Tab) {
        view.evaluateJavascript(scripts.lookNow(look), null)
        applyTextSize(view, tab)
    }

    fun isDark(tab: Tab): Boolean = lookOf(tab).colors == 0 &&
        settings.dark[siteOf(tab.url.orEmpty()), tab.isPrivate] ?: scripts.darkEverywhere()

    fun setDark(tab: Tab, on: Boolean) {
        // It takes the place of the colors that the site was given.
        if (on) lookOf(tab).let { if (it.colors != 0) setLook(tab, it.copy(colors = 0)) }
        settings.dark[siteOf(tab.url ?: return), tab.isPrivate] = if (on == scripts.darkEverywhere()) null else on
        applyToPages()
        tab.view?.evaluateJavascript("window.__lyraDark ? window.__lyraDark($on) : ''") { state ->
            if (on && "native" in state) notice = Notice(activity.getString(R.string.dark_already))
        }
    }

    fun setAdBlock(tab: Tab, on: Boolean) {
        adBlock.set(tab.url ?: return, tab.isPrivate, on)
        reload()
    }

    fun isDesktop(tab: Tab) = settings.desktop[siteOf(tab.url.orEmpty()), tab.isPrivate] == true

    fun setDesktop(tab: Tab, on: Boolean) {
        settings.desktop[siteOf(tab.url ?: return), tab.isPrivate] = if (on) true else null
        reload()
    }

    /** [tab] is the one whose page the view shows, if the site may have a size of its own. */
    internal fun applyTextSize(view: WebView, tab: Tab? = null) {
        val own = tab?.let(::lookOf)?.size ?: 100
        // Until it is changed here, it follows the one of Android by itself.
        if (settings.textSize != 100 || own != 100) textSizeSet = true
        if (!textSizeSet) return
        val size = Math.round(activity.resources.configuration.fontScale * settings.textSize * own / 100)
        if (view.settings.textZoom != size) view.settings.textZoom = size
    }

    /** Takes the settings to the pages that are open. What is blocked changes as they load something. */
    fun applyToPages() {
        for (tab in tabs) {
            tab.reader?.let {
                applyTextSize(it)
                reader.applyNight(it)
            }
            val view = tab.view ?: continue
            applyTextSize(view, tab)
            prepare(tab, view, tab.url.orEmpty())
            view.evaluateJavascript("window.__lyraDark && window.__lyraDark(${isDark(tab)})", null)
        }
    }

    /** Has the site as everywhere again. */
    fun forget(site: String, choices: Settings.SiteChoices<*>) {
        choices[site, false] = null
        choices[site, true] = null
        if (choices === settings.notifications) notifications.choose(site, null)
        if (choices === settings.camera || choices === settings.microphone)
            for (tab in tabs) if (tab.capture != null && originOf(tab.url.orEmpty()) == site) tab.view?.page?.stopCapture()
        if (choices === settings.volumes) applyVolume(site)
        if (choices === settings.looks) for (tab in tabs) if (siteOf(tab.url.orEmpty()) == site) tab.view?.let { showLook(it, SiteLook(), tab) }
        applyToPages()
    }

    internal fun isInSight(url: String) = activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) && listOfNotNull(selected, pairs.beside).any { !it.isPrivate && it.url != null && originOf(it.url.orEmpty()) == originOf(url) }

    /**
     * The user tapped a notification that a service worker showed. It says itself what opens, which is a window or nothing.
     * With nothing after a moment the site opens, unless it has a tab already.
     */
    internal fun openNotification(notification: JSONObject) {
        val scope = notification.text("scope")
        val origin = originOf(scope) ?: return
        var isDone = false
        val open = { url: String? ->
            if (!isDone) {
                isDone = true
                val tab = tabs.find { !it.isPrivate && originOf(it.url.orEmpty()) == origin }
                if (url == null && tab != null) select(tab) else if (site != null) selected?.let { go(url ?: scope) } else openLink(url ?: scope)
            }
        }
        notifications.clicked(notification, open)
    }

    /** The user tapped the notification of a site, whose page was at [url]. */
    internal fun openNotification(key: String, url: String?) {
        val (tab, tell) = notifications.opened(key) ?: (null to null)
        val origin = url?.let(::originOf)
        val shown = tab?.takeIf { it in tabs } ?: tabs.find { !it.isPrivate && origin != null && originOf(it.url.orEmpty()) == origin }
        if (shown != null) select(shown) else if (origin != null && site == null) openLink(url)
        tell?.invoke()
    }

    fun clearData(historyToo: Boolean, siteData: Boolean, cache: Boolean) {
        if (historyToo) {
            history.clear()
            store.clearIcons()
            app.webContext.clearFavicons()
        }
        val types = mutableSetOf<WebsiteDataType>()
        if (siteData) types += WebsiteDataType.entries - WebsiteDataType.Cache
        if (cache) types += WebsiteDataType.Cache
        if (types.isNotEmpty()) app.webContext.clearWebsiteData(types, null)
        // Their service workers go too.
        if (siteData) app.push.forget { true }
        // What WebKit notes of the sites that load from others tells where the user was.
        if (historyToo || siteData) app.webContext.clearTrackingPreventionData(null)
        notice = Notice(activity.getString(R.string.cleared))
    }

    /** The tab whose site the panel tells of. */
    var inspected by mutableStateOf<Tab?>(null)

    fun showSite() {
        selection.clear()
        styling = false
        menu = false
        inspected = selected?.takeIf { originOf(it.url.orEmpty()) != null }
    }

    /** WebKit does not keep the data of some hosts by site, such as those without a dot. */
    fun canClear(tab: Tab) = tab.view != null && WebContext.getWebsiteDataSite(tab.url.orEmpty()).isNotEmpty()

    /** Deletes what the site of the page keeps, with all of its subdomains, and loads its pages again without it. */
    fun clearSite(tab: Tab) {
        val url = tab.url ?: return
        val site = WebContext.getWebsiteDataSite(url)
        contextOf(tab).clearWebsiteDataForSite(url, WebsiteDataType.entries.toSet()) { done ->
            if (!done) return@clearWebsiteDataForSite
            if (!tab.isPrivate) app.push.forget { WebContext.getWebsiteDataSite(it) == site }
            for (other in tabs) if (other.isPrivate == tab.isPrivate && WebContext.getWebsiteDataSite(other.url.orEmpty()) == site) other.view?.reload()
            notice = Notice(activity.getString(R.string.site_data_deleted))
        }
    }

    fun startFind() {
        matches = null
        compact = false
        finding = true
    }

    fun find(text: String) {
        matches = null
        val view = selected?.shownView ?: return
        if (text.isEmpty()) view.clearMatches() else view.findAllAsync(text, 0) { _, count, _ -> if (finding) matches = count }
    }

    fun findNext(forward: Boolean) { selected?.shownView?.findNext(forward) }

    fun endFind() {
        if (!finding) return
        finding = false
        selected?.shownView?.clearMatches()
    }

    fun answer(question: Question, yes: Boolean?, name: String = "", password: String = "") {
        if (questions.remove(question)) question.answer(yes, name, password)
    }

    internal fun begin(download: WPEDownload, tab: Tab) {
        if (drags.takes(download)) return
        if (download.url.toString().startsWith(THEME_FILES)) return addTheme(download)
        if (!tab.isPrivate && Regex(".*\\.(crx|xpi)", RegexOption.IGNORE_CASE).matches(download.suggestedFileName)) return addExtension(download)
        activity.askOnce(Manifest.permission.POST_NOTIFICATIONS)
        val item = downloads.start(download, tab.isPrivate)
        notice = Notice(activity.getString(R.string.downloading, item.name), R.string.show) { screen = Screen.DOWNLOADS }
    }

    /** "Download theme" on themes.vivaldi.net adds the theme to Lyra instead of saving a file. */
    private fun addTheme(download: WPEDownload) {
        val file = java.io.File(java.io.File(activity.cacheDir, "themes").apply { mkdirs() }, "${System.currentTimeMillis()}.zip")
        val failed = { notice = Notice(activity.getString(R.string.theme_failed)) }
        download.start(file, object : WPEDownload.Listener {
            override fun onProgress(download: WPEDownload, received: Long, total: Long) {}
            override fun onFinished(download: WPEDownload) = addTheme(file)
            override fun onFailed(download: WPEDownload, errorCode: Int, description: String) { failed() }
        })
    }

    /** Adds the theme in a .zip file and puts it on. */
    fun addTheme(file: java.io.File) = looks.install(file) { theme ->
        if (theme == null) notice = Notice(activity.getString(R.string.theme_failed))
        else {
            looks.use(theme)
            activity.setTheme()
            notice = Notice(activity.getString(R.string.theme_added, theme.name))
        }
    }

    private fun addExtension(download: WPEDownload) {
        val file = java.io.File(java.io.File(activity.cacheDir, "packages").apply { mkdirs() }, "${System.currentTimeMillis()}.zip")
        notice = Notice(activity.getString(R.string.adding))
        download.start(file, object : WPEDownload.Listener {
            override fun onProgress(download: WPEDownload, received: Long, total: Long) {}
            override fun onFinished(download: WPEDownload) = addExtension(file)
            override fun onFailed(download: WPEDownload, errorCode: Int, description: String) { notice = Notice(activity.getString(R.string.extension_failed)) }
        })
    }

    /** Adds the extension in a .crx, .xpi or .zip file, if the user agrees. The file goes. */
    fun addExtension(file: java.io.File) = extensions.open(file, ::confirmExtension)

    /** Adds the extension from its store, or the version that is there now. */
    internal fun addExtension(source: ExtensionSource) {
        notice = Notice(activity.getString(R.string.adding))
        extensions.fetch(source, ::confirmExtension)
    }

    private fun confirmExtension(new: NewExtension?, problem: Int) {
        notice = null
        if (new == null) {
            notice = Notice(activity.getString(problem), long = true)
            return
        }
        val old = new.replaces
        if (old != null && old.version == new.version && old.sourceIs(new.source)) {
            notice = Notice(activity.getString(R.string.extension_newest, old.name))
            return
        }
        form = Form(activity.getString(if (old == null) R.string.ask_extension else R.string.ask_extension_update, new.name), emptyList(), if (old == null) R.string.add_widget else R.string.update,
            text = describeExtension(activity, new)) {
            val added = extensions.install(new)
            notice = if (added == null) Notice(activity.getString(R.string.extension_broken))
            else Notice(activity.getString(if (old == null) R.string.extension_added else R.string.extension_updated, added.name), R.string.show) { screen = Screen.EXTENSIONS }
            true
        }
    }

    /** Opens what the user tapped in a notification of an extension. */
    internal fun openExtensionNotification(id: String, notification: String) {
        extensions.enabled.find { it.id == id }?.let { extensionHost.api.notificationTapped(it, notification) }
    }

    /** Opens an address for an extension, in a tab of its own. */
    internal fun openFromExtension(url: String, active: Boolean): Tab {
        if (active) return newTab(url)
        val tab = Tab(nextId++, false, url)
        tabs += tab
        extensionHost.tabCreated(tab)
        return tab
    }

    fun download(url: String) {
        val tab = selected ?: return
        val goesAround = vpn.isRevoked && waitsForVpn(url)
        if (tab.view != null && !goesAround) tab.view?.downloadUrl(url)
        else go(url) // From the start page, the address opens and the server's answer starts the download. It can wait for the VPN, too.
    }

    fun openInBackground(url: String) {
        val from = selected ?: return
        if (site != null) return openInLyra(clean(url))
        val tab = addAfter(from, url)
        notice = Notice(activity.getString(R.string.opened_in_background), R.string.show) { select(tab) }
    }

    /** Makes a tab for the address right after the one it is opened from. */
    internal fun addAfter(from: Tab, url: String): Tab {
        val tab = Tab(nextId++, from.isPrivate, clean(url)).apply { opener = from.id; group = from.group }
        tabs.add(tabs.indexOf(from) + 1, tab)
        groups.gather()
        extensionHost.tabCreated(tab)
        return tab
    }

    /** Looks for the text that the user selected, in a tab beside this one. */
    fun searchFor(text: String) {
        val from = selected ?: return
        val url = settings.search.url + Uri.encode(text.replace(Regex("\\s+"), " ").take(400))
        if (site != null) return openInLyra(url)
        val tab = Tab(nextId++, from.isPrivate, url).apply { opener = from.id; group = from.group }
        tabs.add(tabs.indexOf(from) + 1, tab)
        groups.gather()
        extensionHost.tabCreated(tab)
        select(tab)
    }

    /** The user held the finger on the page, at a part of its width and height. */
    fun pressed(x: Float, y: Float, onSheet: () -> Unit) {
        val tab = selected ?: return
        drags.lift = null
        // What is selected already can be taken along.
        if (selection.marks?.isField == false) return selection.holding(x, y) { text ->
            if (text.isEmpty()) return@holding pressedNew(tab, x, y, onSheet)
            drags.lift = Lift(tab, text)
            onSheet()
        }
        pressedNew(tab, x, y, onSheet)
    }

    private fun pressedNew(tab: Tab, x: Float, y: Float, onSheet: () -> Unit) {
        tab.shownView?.evaluateJavascript(FIND_PRESSED.replace("%X%", "$x").replace("%Y%", "$y")) { json ->
            val (link, picture, text, video) = runCatching {
                // The answer is a text in JSON, with JSON in it.
                val list = JSONArray(JSONTokener(json).nextValue().toString())
                List(4) { list.getString(it) }
            }.getOrNull() ?: return@evaluateJavascript
            fun isWeb(url: String) = url.startsWith("http://") || url.startsWith("https://")
            if (tab !== selected) return@evaluateJavascript
            val drawn = picture.takeIf { isWeb(it) || it.startsWith("data:image/") || it.startsWith("blob:") }.orEmpty()
            if (isWeb(link) || drawn.isNotEmpty()) drags.lift = Lift(tab, text, link.takeIf(::isWeb)?.let(::clean).orEmpty(), drawn)
            if (!isWeb(link) && !isWeb(picture) && drawn.isNotEmpty()) return@evaluateJavascript onSheet()
            if (!isWeb(link) && !isWeb(picture) && video.isEmpty()) return@evaluateJavascript selection.press(x, y, onSheet)
            onSheet()
            val actions = mutableListOf<Pair<Int, () -> Unit>>()
            if (isWeb(link)) {
                actions += (if (site == null) R.string.open_new_tab else R.string.open_in_lyra) to { openInBackground(link) }
                if (pairs.isWide && site == null) actions += R.string.open_beside to { pairs.open(link) }
                if (!tab.isPrivate && site == null) actions += R.string.open_private_tab to { newTab(clean(link), true); Unit }
                actions += R.string.copy_link to { activity.copy(clean(link)) }
                actions += R.string.share_link to { activity.share(clean(link)) }
                actions += R.string.download_link to { download(link) }
                if (text.isNotEmpty()) actions += R.string.select_text to { selection.press(x, y) }
            }
            if (isWeb(picture)) {
                actions += R.string.open_picture to { openInBackground(picture) }
                actions += R.string.save_picture to { download(picture) }
            }
            if (video.isNotEmpty()) {
                if (media.canFloat(tab)) actions += R.string.video_over to media::float
                if (media.of(tab) != null) actions += R.string.video_speed to { media.chooseSpeed(tab) }
                if (isWeb(video)) actions += R.string.save_video to { download(video) }
                if (actions.isEmpty()) return@evaluateJavascript
            }
            sheet = Sheet(if (isWeb(link)) text.ifBlank { bareAddress(link) } else if (isWeb(picture)) bareAddress(picture) else tab.title, actions).apply {
                if (hasExtensions(tab)) more = extensionHost.actions.menu(Pressed(tab.url.orEmpty(), link.takeIf(::isWeb).orEmpty(), text, picture.takeIf(::isWeb).orEmpty()))
            }
        }
    }

    private fun dropView(tab: Tab) {
        val view = tab.view ?: return
        if (tab === selected) selection.leave()
        closeReader(tab)
        tab.view = null
        tab.readable = false
        translator.left(tab)
        media.leave(tab)
        calls.leave(tab)
        signIns.leave(tab)
        notifications.leave(tab)
        extensionHost.leave(tab)
        val shared = tabs.filter { it !== tab && it.content === tab.content }
        tab.content = PageContent()
        // The messages of the pages that share theirs with this one reach the tab that asked for them last.
        if (hasExtensions(tab)) for (it in shared) it.view?.let { view -> extensionHost.attach(it, view) }
        for (it in shared) it.view?.let { view -> media.attach(it, view) }
        questions.filter { it.tab === tab }.forEach { answer(it, null) }
        tab.canGoBack = false
        tab.canGoForward = false
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        edge.leave(view)
        view.destroy()
    }

    // The pages shown longest ago give their memory back; they keep their history and load again when shown.
    private fun freePages() {
        val live = tabs.filter { it.view != null && it !== selected && it !== pairs.beside && it.capture == null && it.view?.isPlayingAudio == false }
        val extra = tabs.count { it.view != null } - MAX_LIVE_PAGES
        // Those that may show notifications do it only while they live.
        val order = compareBy<Tab>({ settings.notifications[originOf(it.url.orEmpty()).orEmpty(), it.isPrivate] == true }, { it.lastShown })
        if (extra > 0) live.sortedWith(order).take(extra).forEach(::putToSleep)
    }

    fun freeAllHiddenPages() =
        tabs.filter { it.view != null && it !== selected && it !== pairs.beside && it.capture == null && it.view?.isPlayingAudio == false }.forEach(::putToSleep)

    private fun putToSleep(tab: Tab) {
        tab.savedState = tab.view?.saveState()
        tab.wasOpen = true
        dropView(tab)
    }

    fun goForward() {
        val tab = selected ?: return
        closeReader(tab)
        tab.view?.goForward()
    }

    internal fun refresh(tab: Tab, view: WebView) {
        tab.canGoBack = view.canGoBack()
        tab.canGoForward = view.canGoForward()
    }
}

// Finds the link and the picture under a point of the page, also in shadow trees.
private const val FIND_PRESSED = """(function (x, y) {
  var v = window.visualViewport, root = document, e = null;
  x = v.offsetLeft + x * v.width; y = v.offsetTop + y * v.height;
  for (var i = 0; i < 20 && root; i++) {
    var f = root.elementFromPoint(x, y);
    if (!f || f === e) break;
    e = f; root = e.shadowRoot;
  }
  if (!e) return '["","","",""]';
  var a = null;
  for (var n = e; n && !a; n = n.parentNode || n.host) if (n.nodeType === 1 && n.matches('a[href]')) a = n;
  return JSON.stringify([a ? String(a.href) : '', e.tagName === 'IMG' ? e.currentSrc || e.src : '',
    a ? (a.innerText || '').trim().replace(/\s+/g, ' ').slice(0, 200) : '', e.tagName === 'VIDEO' ? e.currentSrc || 'none' : '']);
})(%X%, %Y%)"""

/** Without the version of Android and the model of the phone, in the words that Chrome has for every phone. */
internal fun plainAgent(mobile: String) = mobile.replaceFirst(Regex("\\([^)]*\\)"), "(Linux; Android 10; K)")
