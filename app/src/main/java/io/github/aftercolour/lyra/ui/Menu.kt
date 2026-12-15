package io.github.aftercolour.lyra.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import io.github.aftercolour.lyra.BarButton
import io.github.aftercolour.lyra.BarSlot
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.Screen
import io.github.aftercolour.lyra.UpdateState

@Composable
private fun MenuItem(browser: Browser, text: Int, action: () -> Unit) =
    Box(Modifier.fillMaxWidth().height(44.dp).tap { browser.menu = false; action() }.padding(horizontal = 12.dp),
        Alignment.CenterStart) { Label(stringResource(text)) }

@Composable
private fun MenuSwitch(browser: Browser, text: Int, on: Boolean, change: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().height(44.dp).tap(Role.Switch) { browser.menu = false; change(!on) }
        .semantics { toggleableState = ToggleableState(on) }.padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Label(stringResource(text), Modifier.weight(1f))
        Switch(on)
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
    Column(modifier.width(280.dp).shadow(12.dp, shape).clip(shape).background(palette.card).border(1.dp, palette.line, shape)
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
            MenuItem(browser, R.string.share) { browser.activity.share(browser.clean(url)) }
            MenuItem(browser, if (browser.store.isFavorite(url)) R.string.remove_favorite else R.string.add_favorite) {
                browser.store.toggleFavorite(tab.title, url)
            }
            MenuItem(browser, R.string.find) { browser.startFind() }
            if (tab.readable || tab.reader != null)
                MenuItem(browser, if (tab.reader != null) R.string.close_reader else R.string.reader) { browser.toggleReader() }
            MenuLine()
            // These are about the page, which the reader view covers.
            if (tab.reader == null) {
                if (browser.settings.blockAds)
                    MenuSwitch(browser, R.string.block_ads, browser.adBlock.isOn(url, tab.isPrivate)) { browser.setAdBlock(tab, it) }
                MenuSwitch(browser, R.string.dark_page, browser.isDark(tab)) { browser.setDark(tab, it) }
                MenuSwitch(browser, R.string.desktop_site, browser.isDesktop(tab)) { browser.setDesktop(tab, it) }
                MenuLine()
            }
        }
        MenuItem(browser, R.string.new_tab) { browser.newTab() }
        MenuItem(browser, R.string.new_private_tab) { browser.newTab(isPrivate = true) }
        MenuLine()
        if (!browser.settings.bar.let { bar -> BarSlot.entries.any { BarButton.TABS in bar[it] } })
            MenuItem(browser, R.string.tabs) { browser.showOverview() }
        MenuItem(browser, R.string.history) { browser.screen = Screen.HISTORY }
        MenuItem(browser, R.string.downloads) { browser.screen = Screen.DOWNLOADS }
        if (browser.updater.state == UpdateState.READY) MenuItem(browser, R.string.update_lyra) { browser.updater.install() }
        MenuItem(browser, R.string.settings) { browser.screen = Screen.SETTINGS }
    }
}
