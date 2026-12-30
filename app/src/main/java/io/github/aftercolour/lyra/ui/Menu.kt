package io.github.aftercolour.lyra.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import io.github.aftercolour.lyra.BarButton
import io.github.aftercolour.lyra.BarSlot
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.PASSWORDS_IN_LYRA
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.Screen
import io.github.aftercolour.lyra.Tab
import io.github.aftercolour.lyra.UpdateState
import io.github.aftercolour.lyra.originOf
import io.github.aftercolour.lyra.siteOf

/** Gives the rows of the menu their turns as they come in. */
private class Turns { var next = 0 }

private val LocalTurns = compositionLocalOf { Turns() }

@Composable
private fun Modifier.inTurn(): Modifier {
    val turns = LocalTurns.current
    return arrive(remember { turns.next++ }, 10.dp)
}

@Composable
private fun MenuItem(browser: Browser, icon: ImageVector, text: Int, tint: Color = LocalPalette.current.text2, action: () -> Unit) =
    Row(Modifier.inTurn().fillMaxWidth().height(44.dp).tap { browser.menu = false; action() }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Glyph(icon, 20.dp, tint)
        Label(stringResource(text), Modifier.padding(start = 14.dp))
    }

@Composable
private fun MenuSwitch(browser: Browser, icon: ImageVector, text: Int, on: Boolean, change: (Boolean) -> Unit) =
    Row(Modifier.inTurn().fillMaxWidth().height(44.dp).tap(Role.Switch) { browser.menu = false; change(!on) }
        .semantics { toggleableState = ToggleableState(on) }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Glyph(icon, 20.dp, if (on) LocalPalette.current.accent else LocalPalette.current.text2)
        Label(stringResource(text), Modifier.weight(1f).padding(horizontal = 14.dp))
        Switch(on)
    }

@Composable
private fun PairItem(browser: Browser, tab: Tab) {
    if (!browser.pairs.isWide) return
    if (tab.pair == null) MenuItem(browser, Icons.halves, R.string.side_by_side) { browser.pairs.open() }
    else MenuItem(browser, Icons.separate, R.string.separate) { browser.pairs.beside?.let { browser.pairs.leave(it) } }
}

@Composable
private fun MenuLine() = Box(Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().height(1.dp)
    .background(LocalPalette.current.line))

@Composable
fun MenuCard(browser: Browser, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    val tab = browser.selected ?: return
    val url = tab.url
    val shape = RoundedCornerShape(22.dp)
    CompositionLocalProvider(LocalTurns provides remember { Turns() }) { Column(modifier.width(306.dp).shadow(12.dp, shape).clip(shape).background(palette.card).border(1.dp, palette.line, shape)
        .verticalScroll(rememberScrollState()).padding(8.dp)) {
        if (url != null) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceAround) {
                IconButton(Icons.back, stringResource(R.string.back)) { browser.menu = false; browser.back() }
                IconButton(Icons.forward, stringResource(R.string.forward), enabled = tab.canGoForward) {
                    browser.menu = false
                    browser.goForward()
                }
                IconButton(Icons.reload, stringResource(R.string.reload)) { browser.menu = false; browser.reload() }
            }
            PairItem(browser, tab)
            MenuItem(browser, Icons.share, R.string.share) { browser.activity.share(browser.clean(url)) }
            if (browser.sync.isOn && browser.sync.devices.isNotEmpty() && !tab.isPrivate) MenuItem(browser, Icons.send, R.string.sync_send) { browser.sendToDevice(tab) }
            val isFavorite = browser.store.isFavorite(url)
            MenuItem(browser, if (isFavorite) Icons.starred else Icons.star, if (isFavorite) R.string.remove_favorite else R.string.add_favorite,
                if (isFavorite) palette.accent else palette.text2) { browser.store.toggleFavorite(tab.title, url) }
            MenuItem(browser, Icons.bookmark, if (browser.isBookmarked(url)) R.string.change_bookmark else R.string.add_bookmark) { browser.bookmark(tab) }
            MenuItem(browser, Icons.inPage, R.string.find) { browser.startFind() }
            if (tab.reader == null && tab.problem == null && browser.printing.isPossible) MenuItem(browser, Icons.printer, R.string.print) { browser.printing.print(tab) }
            val origin = originOf(url)
            if (origin != null && browser.settings.passwords == PASSWORDS_IN_LYRA && browser.passwords.forOrigin(origin).isNotEmpty())
                MenuItem(browser, Icons.key, R.string.passwords) { browser.showPasswords(siteOf(origin)) }
            if (tab.readable || tab.reader != null) {
                MenuItem(browser, Icons.book, if (tab.reader != null) R.string.close_reader else R.string.reader) { browser.toggleReader() }
                if (!browser.speaker.isOpen) MenuItem(browser, Icons.voice, R.string.read_aloud) { browser.readAloud() }
            }
            if (tab.reader == null && (tab.isForeign || tab.isTranslated))
                MenuItem(browser, Icons.translate, if (tab.isTranslated) R.string.show_original else R.string.translate_page,
                    if (tab.isTranslated) palette.accent else palette.text2) { browser.translator.toggle(tab) }
            val playing = browser.media.of(tab).takeIf { tab.reader == null }
            if (browser.media.canFloat(tab)) MenuItem(browser, Icons.floating, R.string.video_over) { browser.media.float() }
            if (playing?.isLong == true) MenuItem(browser, Icons.speed, R.string.video_speed, if (playing.speed == 1f) palette.text2 else palette.accent) { browser.media.chooseSpeed(tab) }
            if (playing?.hasSound == true) browser.volumeOf(tab).let { volume ->
                MenuItem(browser, Icons.voice, R.string.site_volume, if (volume == 100) palette.text2 else palette.accent) { browser.showSite() }
            }
            MenuLine()
            // These are about the page, which the reader view covers.
            if (tab.reader == null) {
                if (browser.settings.blockAds)
                    MenuSwitch(browser, Icons.shield, R.string.block_ads, browser.adBlock.isOn(url, tab.isPrivate)) { browser.setAdBlock(tab, it) }
                MenuSwitch(browser, Icons.moon, R.string.dark_page, browser.isDark(tab)) { browser.setDark(tab, it) }
                MenuItem(browser, Icons.drop, R.string.site_look, if (browser.lookOf(tab).isPlain) palette.text2 else palette.accent) { browser.styling = true }
                MenuSwitch(browser, Icons.monitor, R.string.desktop_site, browser.isDesktop(tab)) { browser.setDesktop(tab, it) }
                MenuLine()
            }
        }
        val extensions = browser.extensions.items.filter { it.enabled && it.hasAction }
        if (extensions.isNotEmpty() && !tab.isPrivate) {
            for (it in extensions) ExtensionItem(browser, it, Modifier.inTurn())
            MenuLine()
        }
        if (url == null) PairItem(browser, tab)
        MenuItem(browser, Icons.plus, R.string.new_tab) { browser.newTab() }
        MenuItem(browser, Icons.incognito, R.string.new_private_tab) { browser.newTab(isPrivate = true) }
        if (browser.vpn.isPossible) MenuItem(browser, Icons.vpn, R.string.vpn, vpnColor(browser.vpn.state)) { browser.vpnPanel = 0 }
        MenuLine()
        if (!browser.settings.bar.let { bar -> BarSlot.entries.any { BarButton.TABS in bar[it] } })
            MenuItem(browser, Icons.tabs, R.string.tabs) { browser.showOverview() }
        MenuItem(browser, Icons.bookmark, R.string.bookmarks) { browser.showBookmarks() }
        if (browser.sync.isOn) MenuItem(browser, Icons.devices, R.string.sync_devices_tabs) { browser.screen = Screen.DEVICES }
        MenuItem(browser, Icons.clock, R.string.history) { browser.screen = Screen.HISTORY }
        MenuItem(browser, Icons.download, R.string.downloads) { browser.screen = Screen.DOWNLOADS }
        if (browser.updater.state == UpdateState.READY) MenuItem(browser, Icons.reload, R.string.update_lyra, palette.accent) { browser.updater.install() }
        MenuItem(browser, Icons.sliders, R.string.settings) { browser.screen = Screen.SETTINGS }
    } }
}
