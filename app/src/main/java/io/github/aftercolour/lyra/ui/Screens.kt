package io.github.aftercolour.lyra.ui

import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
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
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SOURCE_CODE = "https://github.com/AfterColour/lyra-browser-android"

/** One of Lyra's own pages, over everything else. */
@Composable
fun ScreenFrame(browser: Browser, screen: Screen, scroll: ScrollState) {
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
                IconButton(Icons.back, stringResource(R.string.back)) { browser.leaveScreen() }
                Label(if (screen == Screen.BOOKMARKS) folderName(browser, browser.folder) else stringResource(screen.title), Modifier.weight(1f).padding(start = 4.dp), size = 20.sp, weight = FontWeight.Medium)
                if (screen == Screen.HISTORY) HeadAction(R.string.clear) {
                    val now = System.currentTimeMillis()
                    val ranges = listOf(R.string.last_hour to 1L, R.string.last_day to 24L, R.string.last_week to 168L)
                    browser.sheet = Sheet(browser.activity.getString(R.string.clear_history),
                        ranges.map { (name, hours) -> name to { browser.history.clear(now - hours * 3_600_000) } } +
                            (R.string.all_time to { browser.history.clear() }))
                }
                if (screen == Screen.BOOKMARKS) {
                    if (browser.folder != FAVORITES) IconButton(Icons.plus, stringResource(R.string.new_folder)) { browser.newFolder() }
                    IconButton(Icons.more, stringResource(R.string.menu)) { browser.sheet = bookmarkFiles(browser) }
                }
                if (screen == Screen.PASSWORDS && !browser.passwords.isLocked) {
                    IconButton(Icons.plus, stringResource(R.string.new_password)) { newLogin(browser) }
                    IconButton(Icons.more, stringResource(R.string.menu)) { browser.sheet = passwordFiles(browser) }
                }
                if (screen == Screen.EXTENSIONS) IconButton(Icons.plus, stringResource(R.string.add_extension)) { browser.sheet = addExtensions(browser) }
                if (screen == Screen.DOWNLOADS && browser.downloads.items.any { it.state != DownloadState.RUNNING })
                    HeadAction(R.string.clear_list) { browser.downloads.forgetAll() }
            }
            if (tall) preview()
            when (screen) {
                Screen.HISTORY -> HistoryList(browser)
                Screen.DOWNLOADS -> DownloadList(browser)
                Screen.BOOKMARKS -> BookmarkList(browser)
                Screen.PASSWORDS -> PasswordList(browser)
                Screen.SITES -> SiteList(browser)
                Screen.EXTENSIONS -> ExtensionList(browser)
                Screen.LICENSES -> LicenseList(browser)
                Screen.DEVICES -> DeviceTabs(browser)
                Screen.SCAN -> CodeScanner(browser)
                Screen.CITY -> CityList(browser)
                Screen.WEATHER -> WeatherCities(browser)
                else -> Column(Modifier.fillMaxSize()
                    .verticalScroll(scroll).padding(horizontal = 12.dp)
                    .padding(bottom = 24.dp)) {
                    if (!tall) preview()
                    when (screen) {
                        Screen.SEARCH -> SearchEngines(browser)
                        Screen.CLEAR -> ClearData(browser)
                        Screen.COLORS -> ColorsScreen(browser)
                        Screen.BAR -> BarScreen(browser)
                        Screen.START -> StartScreen(browser)
                        Screen.PAGES -> PageSettings(browser)
                        Screen.PRIVACY -> PrivacySettings(browser)
                        Screen.ABOUT -> AboutLyra(browser)
                        Screen.SYNC -> SyncScreen(browser)
                        Screen.VPN -> VpnScreen(browser)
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
fun Nothing(text: Int) = Box(Modifier.fillMaxSize().padding(40.dp), Alignment.Center) {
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

internal fun importBookmarks(browser: Browser) {
    val activity = browser.activity
    activity.chooseFiles(arrayOf("text/html"), false) { files ->
        val path = files?.firstOrNull() ?: return@chooseFiles
        val count = runCatching { browser.store.bookmarks.import(File(path).readText(), activity.getString(R.string.imported)) }.getOrNull()
        browser.notice = Notice(if (count == null) activity.getString(R.string.import_failed)
            else activity.resources.getQuantityString(R.plurals.bookmarks_added, count, count))
    }
}

/** To take bookmarks to other browsers, and from them. */
private fun bookmarkFiles(browser: Browser): Sheet {
    val activity = browser.activity
    val bookmarks = browser.store.bookmarks
    return Sheet(activity.getString(R.string.bookmarks), listOf(
        R.string.import_file to { importBookmarks(browser) },
        R.string.export_file to { activity.createFile("bookmarks.html") { uri ->
            val text = bookmarks.export(activity.getString(R.string.favorites))
            val done = runCatching { checkNotNull(activity.contentResolver.openOutputStream(uri, "wt")).use { it.write(text.toByteArray()) } }.isSuccess
            browser.notice = Notice(activity.getString(if (done) R.string.exported else R.string.export_failed))
        } }))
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
fun Group(color: Color = LocalPalette.current.let { if (it.dark) it.card else it.side }, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(color)
        .padding(vertical = 4.dp), content = content)
}

@Composable
fun Switch(on: Boolean) {
    val palette = LocalPalette.current
    val at by animateFloatAsState(if (on) 1f else 0f, spring(.7f, 500f), label = "switch")
    Box(Modifier.size(44.dp, 26.dp).clip(CircleShape)
        .background(lerp(palette.text2.copy(alpha = .35f), palette.accent, at.coerceIn(0f, 1f)))) {
        Box(Modifier.offset(x = 3.dp + 18.dp * at, y = 3.dp).size(20.dp).clip(CircleShape)
            .background(lerp(Color.White, palette.onAccent, at.coerceIn(0f, 1f))))
    }
}

/** The icon of a setting, in a color of its own, by which it is found again. */
class Sign(val icon: ImageVector, val color: Color)

val SIGN_BLUE = Color(0xFF3F83F2)
val SIGN_GREEN = Color(0xFF2FA866)
val SIGN_YELLOW = Color(0xFFE0A11B)
val SIGN_ORANGE = Color(0xFFEA7A32)
val SIGN_RED = Color(0xFFE05563)
val SIGN_VIOLET = Color(0xFF8B62E8)
val SIGN_TEAL = Color(0xFF1FA3A8)
val SIGN_GRAY = Color(0xFF7C8594)

@Composable
fun SignTile(sign: Sign) {
    val dark = LocalPalette.current.dark
    Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(sign.color.copy(alpha = if (dark) .24f else .15f)), Alignment.Center) {
        Glyph(sign.icon, 20.dp, mix(sign.color, if (dark) Color.White else Color.Black, if (dark) .35f else .12f))
    }
}

@Composable
fun SettingRow(name: String, note: String? = null, modifier: Modifier = Modifier, sign: Sign? = null, end: @Composable () -> Unit = {}) =
    Row(modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (sign != null) SignTile(sign)
        Column(Modifier.weight(1f).padding(start = if (sign != null) 14.dp else 0.dp, end = 12.dp)) {
            Label(name, size = 16.sp, lines = 2)
            if (note != null) Label(note, color = LocalPalette.current.text2, size = 13.sp, lines = 3)
        }
        end()
    }

@Composable
fun SwitchRow(name: Int, on: Boolean, note: Int? = null, sign: Sign? = null, change: (Boolean) -> Unit) =
    SettingRow(stringResource(name), note?.let { stringResource(it) }, Modifier.tap(Role.Switch) { change(!on) }
        .semantics { toggleableState = ToggleableState(on) }, sign) { Switch(on) }

@Composable
fun ChoiceRow(name: Int?, choices: List<Int>, chosen: Int, choose: (Int) -> Unit) {
    val palette = LocalPalette.current
    Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
        if (name != null) Label(stringResource(name), size = 16.sp)
        Segments(choices.map { stringResource(it) }, chosen, Modifier.padding(top = if (name != null) 8.dp else 0.dp).fillMaxWidth(), choose = choose)
    }
}

@Composable
private fun SettingsList(browser: Browser) {
    val settings = browser.settings
    val activity = browser.activity
    val palette = LocalPalette.current
    @Composable
    fun Page(page: Screen, note: String, sign: Sign, order: Int) =
        SettingRow(stringResource(page.title), note, Modifier.arrive(order).tap { if (page == Screen.PASSWORDS) browser.showPasswords() else browser.screen = page }, sign) { Glyph(Icons.forward, 18.dp, palette.text2) }
    Spacer(Modifier.height(8.dp))
    Group {
        SettingRow(stringResource(R.string.default_browser),
            stringResource(if (activity.isDefaultBrowser) R.string.is_default else R.string.make_default),
            Modifier.arrive(0).then(if (activity.isDefaultBrowser) Modifier else Modifier.tap { activity.askToBeDefault() }), Sign(Icons.globe, SIGN_BLUE)) {
            if (activity.isDefaultBrowser) Glyph(Icons.check, tint = palette.accent)
        }
        Page(Screen.SEARCH, settings.search.name, Sign(Icons.search, SIGN_ORANGE), 1)
        Box(Modifier.arrive(2)) { SwitchRow(R.string.restore_tabs, settings.restoreTabs, sign = Sign(Icons.tabs, SIGN_TEAL)) { settings.restoreTabs = it } }
    }
    GroupName(stringResource(R.string.look))
    Group {
        Page(Screen.COLORS, stringResource(R.string.colors_text), Sign(Icons.drop, SIGN_VIOLET), 3)
        Page(Screen.BAR, stringResource(R.string.bar_text), Sign(Icons.bar, SIGN_BLUE), 4)
        Page(Screen.START, stringResource(R.string.start_text), Sign(Icons.picture, SIGN_GREEN), 5)
        SettingRow(stringResource(R.string.reset_look), modifier = Modifier.arrive(6).tap {
            browser.sheet = Sheet(activity.getString(R.string.reset_look_text), listOf(
                R.string.reset to { settings.resetLook(); activity.setTheme() }, R.string.cancel to {}))
        }, sign = Sign(Icons.undo, SIGN_GRAY))
    }
    Spacer(Modifier.height(16.dp))
    Group {
        Page(Screen.PAGES, stringResource(R.string.pages_text), Sign(Icons.letters, SIGN_YELLOW), 7)
        Page(Screen.EXTENSIONS, stringResource(R.string.extensions_text), Sign(Icons.puzzle, SIGN_VIOLET), 8)
        Page(Screen.PASSWORDS, stringResource(R.string.passwords_text), Sign(Icons.key, SIGN_ORANGE), 9)
        val sync = browser.sync
        Page(Screen.SYNC, when {
            !sync.isOn -> stringResource(R.string.sync_text)
            sync.needsSignIn -> stringResource(R.string.sync_paused)
            else -> stringResource(R.string.sync_with, sync.devices.joinToString { it.name }.ifEmpty { sync.account })
        }, Sign(Icons.sync, SIGN_BLUE), 10)
        Page(Screen.PRIVACY, stringResource(R.string.privacy_text), Sign(Icons.shield, SIGN_GREEN), 10)
        Page(Screen.VPN, stringResource(when (browser.vpn.state) {
            VpnState.OFF -> R.string.vpn_off
            VpnState.CONNECTING -> R.string.vpn_connecting
            VpnState.ON -> R.string.vpn_on
            VpnState.LOST -> R.string.vpn_lost
        }), Sign(Icons.vpn, SIGN_TEAL), 11)
        val updater = browser.updater
        Page(Screen.ABOUT, when (updater.state) {
            UpdateState.AVAILABLE -> stringResource(R.string.update_available, updater.version)
            UpdateState.READY -> stringResource(R.string.update_ready, updater.version)
            else -> stringResource(R.string.version, versionOf(browser))
        }, Sign(Icons.info, SIGN_GRAY), 11)
    }
}

@Composable
private fun versionOf(browser: Browser) =
    remember { browser.activity.run { packageManager.getPackageInfo(packageName, 0).versionName.orEmpty() } }

@Composable
private fun PageSettings(browser: Browser) {
    val settings = browser.settings
    Spacer(Modifier.height(8.dp))
    Group {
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
    }
    Spacer(Modifier.height(12.dp))
    Group {
        if (browser.frames.areUseful) SwitchRow(R.string.smooth_pages, settings.smoothPages, R.string.smooth_pages_text) {
            settings.smoothPages = it
            browser.frames.apply()
        }
        SwitchRow(R.string.video_goes_on, settings.videoOver, R.string.video_goes_on_text) { settings.videoOver = it }
    }
    GroupName(stringResource(R.string.translation))
    Group {
        ChoiceRow(R.string.translate_with, listOf(R.string.google, R.string.deepl), settings.translator) {
            // The user has not been told about the other one.
            if (it != settings.translator) settings.translateKnown = false
            settings.translator = it
        }
        AnimatedVisibility(settings.translator == TRANSLATE_DEEPL) {
            SettingRow(stringResource(R.string.deepl_key), stringResource(if (browser.translator.hasKey) R.string.deepl_key_kept else R.string.deepl_key_text),
                Modifier.tap { browser.translator.askKey() }) { Glyph(Icons.forward, 18.dp, LocalPalette.current.text2) }
        }
        SettingRow(stringResource(R.string.translate_to), modifier = Modifier.tap { browser.translator.chooseLanguage() }) {
            Label(browser.translator.language.name, color = LocalPalette.current.text2)
        }
        Label(stringResource(R.string.translate_note), Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 12.dp), LocalPalette.current.text2, 13.sp, lines = 5)
    }
}

@Composable
private fun PrivacySettings(browser: Browser) {
    val settings = browser.settings
    val palette = LocalPalette.current
    val ads = browser.adBlock
    Spacer(Modifier.height(8.dp))
    Group {
        SwitchRow(R.string.block_ads_all, settings.blockAds, sign = Sign(Icons.shield, SIGN_GREEN)) {
            settings.blockAds = it
            browser.applyToPages()
            ads.refresh()
        }
        AnimatedVisibility(settings.blockAds) {
            val status = when {
                ads.updating -> stringResource(R.string.lists_updating)
                ads.updated == 0L -> stringResource(R.string.lists_none)
                else -> stringResource(R.string.lists_updated, DateUtils.getRelativeTimeSpanString(ads.updated,
                    System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString().replaceFirstChar(Char::lowercase))
            }
            Label(status, Modifier.tap { ads.refresh(true) }.fillMaxWidth().padding(start = 66.dp, end = 72.dp, bottom = 12.dp),
                palette.text2, 13.sp, lines = 3)
        }
        SwitchRow(R.string.hide_from_trackers, settings.hideFromTrackers, R.string.hide_from_trackers_text, Sign(Icons.fingerprint, SIGN_ORANGE)) { browser.setHidingEverywhere(it) }
        SwitchRow(R.string.warn_dangerous, settings.warnDangerous, if (settings.warnDangerous && !browser.dangerousSites.isReady) R.string.warn_dangerous_none else R.string.warn_dangerous_text,
            Sign(Icons.warning, SIGN_RED)) {
            settings.warnDangerous = it
            browser.dangerousSites.refresh()
        }
        SwitchRow(R.string.strip_tracking, settings.stripTracking, sign = Sign(Icons.share, SIGN_TEAL)) { settings.stripTracking = it }
        SwitchRow(R.string.https_only, settings.httpsOnly, R.string.https_only_text, Sign(Icons.globe, SIGN_BLUE)) { settings.httpsOnly = it }
        if (settings.lockPrivate || browser.privateLock.isPossible)
            SwitchRow(R.string.lock_private, settings.lockPrivate, R.string.lock_private_text, Sign(Icons.incognito, SIGN_VIOLET)) { browser.privateLock.set(it) }
        SwitchRow(R.string.record_history, settings.recordHistory, sign = Sign(Icons.clock, SIGN_VIOLET)) { settings.recordHistory = it }
    }
    Spacer(Modifier.height(16.dp))
    Group {
        SwitchRow(R.string.site_notifications, settings.askNotifications, R.string.site_notifications_text, Sign(Icons.bell, SIGN_VIOLET)) { settings.askNotifications = it }
        if (browser.app.push.isPossible) SwitchRow(R.string.push_closed, settings.pushWhenClosed, R.string.push_closed_text, Sign(Icons.bell, SIGN_BLUE)) {
            settings.pushWhenClosed = it
            if (!it) browser.app.push.forget { true }
        }
        SettingRow(stringResource(R.string.site_settings), modifier = Modifier.tap { browser.screen = Screen.SITES }, sign = Sign(Icons.sliders, SIGN_ORANGE)) {
            Glyph(Icons.forward, 18.dp, palette.text2)
        }
        SettingRow(stringResource(R.string.clear_data), modifier = Modifier.tap { browser.screen = Screen.CLEAR }, sign = Sign(Icons.trash, SIGN_RED)) {
            Glyph(Icons.forward, 18.dp, palette.text2)
        }
    }
}

@Composable
private fun AboutLyra(browser: Browser) {
    val settings = browser.settings
    Spacer(Modifier.height(8.dp))
    Group {
        SettingRow("Lyra", stringResource(R.string.version, versionOf(browser)), sign = Sign(Icons.info, SIGN_VIOLET))
        UpdateRow(browser.updater)
        SwitchRow(R.string.auto_update, settings.autoUpdate, R.string.auto_update_text, Sign(Icons.clock, SIGN_TEAL)) { settings.autoUpdate = it }
    }
    Spacer(Modifier.height(16.dp))
    Group {
        SettingRow(stringResource(R.string.welcome_again), modifier = Modifier.tap { browser.welcome = 0 }, sign = Sign(Icons.star, SIGN_YELLOW))
        SettingRow(stringResource(R.string.source_code), bareAddress(SOURCE_CODE), Modifier.tap { browser.newTab(SOURCE_CODE) }, Sign(Icons.code, SIGN_BLUE))
        SettingRow(stringResource(R.string.report_problem), modifier = Modifier.tap { browser.newTab("$SOURCE_CODE/issues") }, sign = Sign(Icons.bug, SIGN_RED))
        SettingRow(stringResource(R.string.licenses), modifier = Modifier.tap { browser.screen = Screen.LICENSES }, sign = Sign(Icons.book, SIGN_GRAY))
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
    SettingRow(stringResource(R.string.updates), status, if (action == null) Modifier else Modifier.tap(action = action), Sign(Icons.reload, SIGN_GREEN))
}

@Composable
fun EngineChoice(settings: Settings) = SEARCH_ENGINES.forEachIndexed { i, engine ->
    SettingRow(engine.name, modifier = Modifier.tap(Role.RadioButton) { settings.searchEngine = i }.semantics { selected = engine === settings.search }) {
        if (engine === settings.search) Glyph(Icons.check, tint = LocalPalette.current.accent)
    }
}

@Composable
private fun SearchEngines(browser: Browser) {
    val settings = browser.settings
    val palette = LocalPalette.current
    GroupName(stringResource(R.string.search_engine))
    Group {
        EngineChoice(settings)
    }
    if (remember { SearchWidget.canPin(browser.activity) }) {
        Spacer(Modifier.height(16.dp))
        Group {
            SettingRow(stringResource(R.string.search_widget_add), stringResource(R.string.search_widget_text), Modifier.tap { SearchWidget.pin(browser.activity) }) {
                Glyph(Icons.plus, 20.dp, palette.accent)
            }
        }
    }
    GroupName(stringResource(R.string.keywords))
    Group {
        Label(stringResource(R.string.keywords_text), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), palette.text2, 13.sp, lines = 5)
        fun edit(old: Keyword?) {
            browser.form = Form(browser.activity.getString(if (old == null) R.string.keyword_new else R.string.keyword), listOf(
                R.string.keyword to old?.key.orEmpty(), R.string.name to old?.name.orEmpty(), R.string.keyword_address to old?.url.orEmpty()), R.string.save) { (key, name, url) ->
                val new = keywordFrom(key, name, url)
                // Each keyword has one meaning.
                if (new == null || settings.keywords.any { it !== old && it.key == new.key }) false
                else true.also { settings.keywords = if (old == null) settings.keywords + new else settings.keywords.map { if (it === old) new else it } }
            }
        }
        for (keyword in settings.keywords) SettingRow(keyword.name, siteOf(keyword.url), Modifier.tap {
            browser.sheet = Sheet(keyword.name, listOf(R.string.change to { edit(keyword) }, R.string.delete to { settings.keywords -= keyword }))
        }) {
            Box(Modifier.clip(RoundedCornerShape(10.dp)).background(palette.accent.copy(alpha = .18f)).padding(horizontal = 12.dp, vertical = 5.dp)) {
                Label(keyword.key, weight = FontWeight.Medium, size = 14.sp)
            }
        }
        SettingRow(stringResource(R.string.keyword_new), modifier = Modifier.tap { edit(null) }) { Glyph(Icons.plus, 20.dp, palette.accent) }
        if (settings.keywords != USUAL_KEYWORDS)
            SettingRow(stringResource(R.string.keywords_usual), modifier = Modifier.tap { settings.keywords = USUAL_KEYWORDS }) { Glyph(Icons.undo, 20.dp, palette.text2) }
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
        browser.leaveScreen()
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
        settings.hiding to (R.string.fingerprint_protection to R.string.fingerprint_protection_off),
        settings.http to (R.string.http_allowed to R.string.http_allowed),
        settings.location to (R.string.location_allowed to R.string.location_blocked),
        settings.notifications to (R.string.notifications_allowed to R.string.notifications_blocked),
        settings.camera to (R.string.camera_allowed to R.string.camera_blocked),
        settings.microphone to (R.string.microphone_allowed to R.string.microphone_blocked))
    val rows = names.flatMap { (choices, name) ->
        choices.all(isPrivate).map { (site, on) -> Triple(site, if (on) name.first else name.second, choices) }
    }.plus(settings.looks.all(isPrivate).filterValues { !it.isPlain }.map { (site, _) -> Triple(site, R.string.site_look, settings.looks) }).plus(settings.volumes.all(isPrivate).filterValues { it != 100 }.map { (site, _) -> Triple(site, R.string.site_volume, settings.volumes) }).sortedBy { siteOf(it.first) }
    if (rows.isEmpty()) Nothing(R.string.no_sites)
    else LazyColumn(Modifier.fillMaxSize()) {
        items(rows, key = { it.first + it.second }) { (site, name, choices) ->
            Row(Modifier.animateItem().fillMaxWidth().padding(start = 18.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Label(siteOf(site))
                    Label(stringResource(name), color = palette.text2, size = 13.sp)
                }
                IconButton(Icons.close, stringResource(R.string.delete), tint = palette.text2) { browser.forget(site, choices) }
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
