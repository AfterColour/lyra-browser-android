package io.github.aftercolour.lyra.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.*
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.Updater
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SOURCE_CODE = "https://github.com/AfterColour/lyra-browser-android"

/** One of Lyra's own pages, over everything else. */
@Composable
fun ScreenFrame(browser: Browser, screen: Screen, settingsScroll: ScrollState) {
    val palette = LocalPalette.current
    val peek = remember { mutableStateOf<Peek?>(null) }
    // Its settings change what is above them. A low window has no room for that.
    val preview: @Composable () -> Unit = {
        if (screen == Screen.START) StartPreview(browser) else if (screen == Screen.BAR) BarPreview(browser.settings)
    }
    val tall = LocalConfiguration.current.screenHeightDp >= 600
    CompositionLocalProvider(LocalPeek provides peek) { Column(Modifier.fillMaxSize().background(palette.page).clickable(null, null) {}.safeDrawingPadding(),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(Icons.back, stringResource(R.string.back)) { browser.screen = screen.parent }
                Label(stringResource(screen.title), Modifier.weight(1f).padding(start = 4.dp), size = 20.sp, weight = FontWeight.Medium)
                if (screen == Screen.HISTORY) HeadAction(R.string.clear) {
                    val now = System.currentTimeMillis()
                    val ranges = listOf(R.string.last_hour to 1L, R.string.last_day to 24L, R.string.last_week to 168L)
                    browser.sheet = Sheet(browser.activity.getString(R.string.clear_history),
                        ranges.map { (name, hours) -> name to { browser.history.clear(now - hours * 3_600_000) } } +
                            (R.string.all_time to { browser.history.clear() }))
                }
                if (screen == Screen.DOWNLOADS && browser.downloads.items.any { it.state != DownloadState.RUNNING })
                    HeadAction(R.string.clear_list) { browser.downloads.forgetAll() }
            }
            if (tall) preview()
            when (screen) {
                Screen.HISTORY -> HistoryList(browser)
                Screen.DOWNLOADS -> DownloadList(browser)
                Screen.SITES -> SiteList(browser)
                Screen.LICENSES -> LicenseList(browser)
                else -> Column(Modifier.fillMaxSize()
                    .verticalScroll(if (screen == Screen.SETTINGS) settingsScroll else rememberScrollState()).padding(horizontal = 12.dp)
                    .padding(bottom = 24.dp)) {
                    if (!tall) preview()
                    when (screen) {
                        Screen.SEARCH -> SearchEngines(browser)
                        Screen.CLEAR -> ClearData(browser)
                        Screen.COLORS -> ColorsScreen(browser)
                        Screen.BAR -> BarScreen(browser)
                        Screen.START -> StartScreen(browser)
                        else -> SettingsList(browser)
                    }
                }
            }
        }
    } }
    var last by remember { mutableStateOf<Peek?>(null) }
    peek.value?.let { SideEffect { last = it } }
    AnimatedVisibility(peek.value != null, enter = fadeIn(tween(120)), exit = fadeOut(tween(200))) {
        val shown = peek.value ?: last ?: return@AnimatedVisibility
        BackdropView(LocalBackdrop.current, Modifier.fillMaxSize())
        val density = LocalDensity.current
        Box(Modifier.offset { IntOffset(shown.at.left.roundToInt(), shown.at.top.roundToInt()) }
            .size(with(density) { shown.at.width.toDp() }, with(density) { shown.at.height.toDp() })
            .background(palette.card.copy(alpha = .9f), RoundedCornerShape(18.dp))) { shown.slider() }
    }
}

@Composable
private fun HeadAction(name: Int, action: () -> Unit) =
    Box(Modifier.height(44.dp).tap(action = action).padding(horizontal = 12.dp), Alignment.Center) {
        Label(stringResource(name), color = LocalPalette.current.accent, weight = FontWeight.Medium)
    }

@Composable
private fun Nothing(text: Int) = Box(Modifier.fillMaxSize().padding(40.dp), Alignment.Center) {
    Label(stringResource(text), color = LocalPalette.current.text2, align = TextAlign.Center, lines = 5)
}

@Composable
private fun HistoryList(browser: Browser) {
    val palette = LocalPalette.current
    var text by remember { mutableStateOf(TextFieldValue()) }
    val version = browser.history.version
    val found = remember(text.text, version) { browser.history.newest(text.text) }
    if (found.isEmpty() && text.text.isEmpty()) {
        Nothing(if (browser.settings.recordHistory) R.string.no_history else R.string.history_off)
        return
    }
    // The pages of each day under its name.
    val days = remember(found) {
        val now = System.currentTimeMillis()
        found.groupBy { DateUtils.getRelativeTimeSpanString(it.lastVisit, now, DateUtils.DAY_IN_MILLIS,
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY).toString().replaceFirstChar(Char::titlecase) }
    }
    TextInput(text, stringResource(R.string.search_history), Modifier.padding(horizontal = 12.dp).fillMaxWidth()
        .clip(RoundedCornerShape(22.dp)).background(palette.field).height(44.dp).padding(horizontal = 18.dp),
        KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search)) { text = it }
    if (found.isEmpty()) Nothing(R.string.nothing_found)
    else LazyColumn(Modifier.fillMaxSize()) {
        for ((day, pages) in days) {
            item(day) { GroupName(day) }
            items(pages, key = { it.url }) { page ->
                Row(Modifier.animateItem().fillMaxWidth().tap(hold = { browser.sheet = sheetFor(browser, page) }) { browser.go(page.url) }
                    .padding(start = 18.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    SiteIcon(browser, page.url, siteOf(page.url), 36)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Label(page.title.ifBlank { bareAddress(page.url) })
                        Label(bareAddress(page.url), color = palette.text2, size = 13.sp)
                    }
                    IconButton(Icons.close, stringResource(R.string.delete), tint = palette.text2) { browser.history.remove(page.url) }
                }
            }
        }
    }
}

private fun sheetFor(browser: Browser, page: Visited) = Sheet(page.title.ifBlank { bareAddress(page.url) }, listOf(
    R.string.open_new_tab to { browser.openInBackground(page.url) },
    R.string.copy_link to { browser.activity.copy(page.url) },
    R.string.share_link to { browser.activity.share(page.url) },
    R.string.delete to { browser.history.remove(page.url) }))

@Composable
private fun DownloadList(browser: Browser) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val downloads = browser.downloads
    if (downloads.items.isEmpty()) {
        Nothing(R.string.no_downloads)
        return
    }
    fun size(bytes: Long) = Formatter.formatShortFileSize(context, bytes)
    LazyColumn(Modifier.fillMaxSize()) {
        items(downloads.items, key = { System.identityHashCode(it) }) { item ->
            val actions = {
                val list = mutableListOf<Pair<Int, () -> Unit>>()
                if (item.state == DownloadState.DONE) {
                    list += R.string.open to { downloads.open(item) }
                    list += R.string.delete_file to { downloads.delete(item) }
                } else list += R.string.try_again to { downloads.forget(item); browser.download(item.url) }
                list += R.string.copy_link to { browser.activity.copy(item.url) }
                list += R.string.remove_from_list to { downloads.forget(item) }
                browser.sheet = Sheet(item.name, list)
            }
            val running = item.state == DownloadState.RUNNING
            Row(Modifier.animateItem().fillMaxWidth().tap(hold = { if (!running) actions() }) {
                if (item.state == DownloadState.DONE) downloads.open(item) else if (!running) actions()
            }.padding(start = 18.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Label(item.name, lines = 2)
                    val progress = item.progress
                    if (running) Box(Modifier.padding(vertical = 6.dp).fillMaxWidth().height(4.dp).clip(CircleShape).background(palette.field)) {
                        Box(Modifier.fillMaxWidth(progress ?: 0f).fillMaxHeight().background(palette.accent))
                    }
                    Label(when (item.state) {
                        DownloadState.RUNNING -> size(item.received) + if (item.total > 0) " / " + size(item.total) else ""
                        DownloadState.DONE -> size(item.received) + " · " + siteOf(item.url)
                        DownloadState.FAILED -> stringResource(R.string.failed)
                        DownloadState.CANCELLED -> stringResource(R.string.cancelled)
                    }, color = palette.text2, size = 13.sp)
                }
                if (running) IconButton(Icons.close, stringResource(R.string.cancel), tint = palette.text2) { downloads.cancel(item) }
                else IconButton(Icons.more, stringResource(R.string.menu), tint = palette.text2, action = actions)
            }
        }
    }
}

// What the settings are made of.

@Composable
fun GroupName(name: String) = Label(name, Modifier.padding(start = 18.dp, end = 18.dp, top = 20.dp, bottom = 8.dp),
    LocalPalette.current.text2, 14.sp, FontWeight.Medium)

@Composable
fun Group(content: @Composable ColumnScope.() -> Unit) {
    val palette = LocalPalette.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(if (palette.dark) palette.card else palette.side)
        .padding(vertical = 4.dp), content = content)
}

@Composable
fun Switch(on: Boolean) {
    val palette = LocalPalette.current
    val at by animateFloatAsState(if (on) 1f else 0f, label = "switch")
    Box(Modifier.size(44.dp, 26.dp).clip(CircleShape).background(if (on) palette.accent else palette.text2.copy(alpha = .35f))) {
        Box(Modifier.offset(x = 3.dp + 18.dp * at, y = 3.dp).size(20.dp).clip(CircleShape)
            .background(if (on) palette.onAccent else Color.White))
    }
}

@Composable
fun SettingRow(name: String, note: String? = null, modifier: Modifier = Modifier, end: @Composable () -> Unit = {}) =
    Row(modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Label(name, size = 16.sp, lines = 2)
            if (note != null) Label(note, color = LocalPalette.current.text2, size = 13.sp, lines = 3)
        }
        end()
    }

@Composable
fun SwitchRow(name: Int, on: Boolean, note: Int? = null, change: (Boolean) -> Unit) =
    SettingRow(stringResource(name), note?.let { stringResource(it) }, Modifier.tap(Role.Switch) { change(!on) }
        .semantics { toggleableState = ToggleableState(on) }) { Switch(on) }

@Composable
fun ChoiceRow(name: Int?, choices: List<Int>, chosen: Int, choose: (Int) -> Unit) {
    val palette = LocalPalette.current
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        if (name != null) Label(stringResource(name), size = 16.sp)
        Row(Modifier.padding(top = if (name != null) 8.dp else 0.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(palette.field).padding(3.dp)) {
            choices.forEachIndexed { i, text ->
                Box(Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(15.dp))
                    .background(if (i == chosen) palette.accent.copy(alpha = .25f) else Color.Transparent)
                    .tap(Role.RadioButton) { choose(i) }.padding(horizontal = 4.dp), Alignment.Center) {
                    Label(stringResource(text), size = 13.sp, color = if (i == chosen) palette.text else palette.text2)
                }
            }
        }
    }
}

@Composable
private fun SettingsList(browser: Browser) {
    val settings = browser.settings
    val activity = browser.activity
    val palette = LocalPalette.current
    GroupName(stringResource(R.string.general))
    Group {
        SettingRow(stringResource(R.string.search_engine), modifier = Modifier.tap { browser.screen = Screen.SEARCH }) {
            Label(settings.search.name, color = palette.text2)
        }
        SwitchRow(R.string.restore_tabs, settings.restoreTabs) { settings.restoreTabs = it }
        SettingRow(stringResource(R.string.default_browser),
            stringResource(if (activity.isDefaultBrowser) R.string.is_default else R.string.make_default),
            if (activity.isDefaultBrowser) Modifier else Modifier.tap { activity.askToBeDefault() }) {
            if (activity.isDefaultBrowser) Glyph(Icons.check, tint = palette.accent)
        }
    }
    GroupName(stringResource(R.string.look))
    Group {
        @Composable
        fun Page(page: Screen, note: Int) = SettingRow(stringResource(page.title), stringResource(note), Modifier.tap { browser.screen = page }) {
            Glyph(Icons.forward, 18.dp, palette.text2)
        }
        Page(Screen.COLORS, R.string.colors_text)
        Page(Screen.BAR, R.string.bar_text)
        Page(Screen.START, R.string.start_text)
        ChoiceRow(R.string.dark_pages, listOf(R.string.dark_off, R.string.dark_with_lyra, R.string.dark_always), settings.darkPages) {
            settings.darkPages = it
            browser.applyToPages()
        }
        SettingRow(stringResource(R.string.text_size), "${settings.textSize}%") {
            fun resize(by: Int) {
                settings.textSize = (settings.textSize + by).coerceIn(50, 200)
                browser.applyToPages()
            }
            Row {
                IconButton(Icons.minus, stringResource(R.string.smaller), enabled = settings.textSize > 50) { resize(-10) }
                IconButton(Icons.plus, stringResource(R.string.larger), enabled = settings.textSize < 200) { resize(10) }
            }
        }
        SwitchRow(R.string.side_tabs, settings.sideTabs, R.string.side_tabs_text) { settings.sideTabs = it }
        SettingRow(stringResource(R.string.reset_look), modifier = Modifier.tap {
            browser.sheet = Sheet(activity.getString(R.string.reset_look_text), listOf(
                R.string.reset to { settings.resetLook(); activity.setTheme() }, R.string.cancel to {}))
        })
    }
    GroupName(stringResource(R.string.privacy))
    Group {
        val ads = browser.adBlock
        SwitchRow(R.string.block_ads_all, settings.blockAds) {
            settings.blockAds = it
            browser.applyToPages()
            ads.refresh()
        }
        if (settings.blockAds) {
            val status = when {
                ads.updating -> stringResource(R.string.lists_updating)
                ads.updated == 0L -> stringResource(R.string.lists_none)
                else -> stringResource(R.string.lists_updated, DateUtils.getRelativeTimeSpanString(ads.updated,
                    System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString().replaceFirstChar(Char::lowercase))
            }
            Label(status, Modifier.tap { ads.refresh(true) }.fillMaxWidth().padding(start = 16.dp, end = 72.dp, bottom = 12.dp),
                palette.text2, 13.sp, lines = 3)
        }
        SwitchRow(R.string.strip_tracking, settings.stripTracking) { settings.stripTracking = it }
        SwitchRow(R.string.https_only, settings.httpsOnly, R.string.https_only_text) { settings.httpsOnly = it }
        SwitchRow(R.string.record_history, settings.recordHistory) { settings.recordHistory = it }
        SettingRow(stringResource(R.string.site_settings), modifier = Modifier.tap { browser.screen = Screen.SITES })
        SettingRow(stringResource(R.string.clear_data), modifier = Modifier.tap { browser.screen = Screen.CLEAR })
    }
    val version = remember { activity.packageManager.getPackageInfo(activity.packageName, 0).versionName.orEmpty() }
    GroupName(stringResource(R.string.about))
    Group {
        SettingRow("Lyra", stringResource(R.string.version, version))
        UpdateRow(browser.updater)
        SwitchRow(R.string.auto_update, settings.autoUpdate, R.string.auto_update_text) { settings.autoUpdate = it }
        SettingRow(stringResource(R.string.source_code), bareAddress(SOURCE_CODE), Modifier.tap { browser.newTab(SOURCE_CODE) })
        SettingRow(stringResource(R.string.report_problem), modifier = Modifier.tap { browser.newTab("$SOURCE_CODE/issues") })
        SettingRow(stringResource(R.string.licenses), modifier = Modifier.tap { browser.screen = Screen.LICENSES })
    }
}

@Composable
private fun UpdateRow(updater: Updater) {
    val new = updater.version
    val (status, action) = when (updater.state) {
        UpdateState.IDLE -> stringResource(R.string.update_check) to { updater.check() }
        UpdateState.CHECKING -> stringResource(R.string.update_checking) to null
        UpdateState.CURRENT -> stringResource(R.string.update_none) to { updater.check() }
        UpdateState.AVAILABLE -> stringResource(R.string.update_download, new) to { updater.download() }
        UpdateState.DOWNLOADING -> stringResource(R.string.update_downloading, new, updater.percent) to null
        UpdateState.READY -> stringResource(R.string.update_install, new) to { updater.install() }
        UpdateState.INSTALLING -> stringResource(R.string.update_installing) to null
        UpdateState.FAILED -> stringResource(R.string.update_failed) to { updater.check() }
    }
    SettingRow(stringResource(R.string.updates), status, if (action == null) Modifier else Modifier.tap(action = action))
}

@Composable
private fun SearchEngines(browser: Browser) {
    val settings = browser.settings
    Spacer(Modifier.height(8.dp))
    Group {
        SEARCH_ENGINES.forEachIndexed { i, engine ->
            SettingRow(engine.name, modifier = Modifier.tap(Role.RadioButton) { settings.searchEngine = i }) {
                if (engine === settings.search) Glyph(Icons.check, tint = LocalPalette.current.accent)
            }
        }
    }
}

@Composable
private fun ClearData(browser: Browser) {
    var history by remember { mutableStateOf(true) }
    var sites by remember { mutableStateOf(false) }
    var cache by remember { mutableStateOf(true) }
    Spacer(Modifier.height(8.dp))
    Group {
        SwitchRow(R.string.history, history) { history = it }
        SwitchRow(R.string.site_data, sites, R.string.site_data_text) { sites = it }
        SwitchRow(R.string.cache, cache) { cache = it }
    }
    Spacer(Modifier.height(18.dp))
    if (history || sites || cache) TextButton(stringResource(R.string.clear), Modifier.fillMaxWidth(), main = true) {
        browser.clearData(history, sites, cache)
        browser.screen = Screen.SETTINGS
    }
}

/** Every site whose settings differ, and a way to have them as everywhere again. */
@Composable
private fun SiteList(browser: Browser) {
    val palette = LocalPalette.current
    val settings = browser.settings
    val isPrivate = browser.selected?.isPrivate == true
    val names = listOf(settings.ads to (R.string.ads_blocked to R.string.ads_allowed),
        settings.dark to (R.string.dark_on_site to R.string.dark_not_on_site),
        settings.desktop to (R.string.desktop_site to R.string.desktop_site),
        settings.http to (R.string.http_allowed to R.string.http_allowed),
        settings.location to (R.string.location_allowed to R.string.location_blocked))
    val rows = names.flatMap { (choices, name) ->
        choices.all(isPrivate).map { (site, on) -> Triple(site, if (on) name.first else name.second, choices) }
    }.sortedBy { siteOf(it.first) }
    if (rows.isEmpty()) Nothing(R.string.no_sites)
    else LazyColumn(Modifier.fillMaxSize()) {
        items(rows, key = { it.first + it.second }) { (site, name, choices) ->
            Row(Modifier.animateItem().fillMaxWidth().padding(start = 18.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Label(siteOf(site))
                    Label(stringResource(name), color = palette.text2, size = 13.sp)
                }
                IconButton(Icons.close, stringResource(R.string.delete), tint = palette.text2) {
                    choices[site, false] = null
                    choices[site, true] = null
                    browser.applyToPages()
                }
            }
        }
    }
}

/** The open-source software in Lyra. A tap on a name opens its license below it. */
@Composable
private fun LicenseList(browser: Browser) {
    val palette = LocalPalette.current
    val licenses by produceState(emptyList<Pair<String, List<String>>>()) {
        value = withContext(Dispatchers.IO) {
            browser.activity.assets.open("licenses.txt").bufferedReader().use { it.readText() }
                .split(Regex("^==== ", RegexOption.MULTILINE)).drop(1).map {
                    // In paragraphs, because a text of hundreds of lines is slow to lay out at once.
                    it.substringBefore('\n') to it.substringAfter('\n').trim('\n').split(Regex("\n\\s*\n"))
                }
        }
    }
    var open by remember { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize()) {
        item { Label(stringResource(R.string.licenses_text), Modifier.padding(horizontal = 18.dp, vertical = 8.dp), palette.text2, 13.sp, lines = 5) }
        for ((name, text) in licenses) {
            item(name) {
                Row(Modifier.fillMaxWidth().tap { open = if (open == name) null else name }.padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Label(name, Modifier.weight(1f))
                    Glyph(if (open == name) Icons.up else Icons.down, tint = palette.text2)
                }
            }
            if (open == name) items(text) {
                Label(it, Modifier.padding(start = 18.dp, end = 18.dp, bottom = 10.dp), palette.text2, 12.sp, lines = Int.MAX_VALUE)
            }
        }
    }
}
