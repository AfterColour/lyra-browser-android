package io.github.aftercolour.lyra.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.Screen
import io.github.aftercolour.lyra.UpdateState
import io.github.aftercolour.lyra.siteOf
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

val CAPSULE_HEIGHT = 52.dp
val CAPSULE_COMPACT_HEIGHT = 30.dp

/** The floating address bar: a tap edits the address, a swipe aside changes the tab, a swipe up shows all tabs. */
@Composable
fun Capsule(browser: Browser, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    val tab = browser.selected ?: return
    val scope = rememberCoroutineScope()
    val shift = remember { Animatable(0f) }
    val compact = browser.compact && tab.url != null
    val openTabs = stringResource(R.string.tabs)
    val shape = RoundedCornerShape(26.dp)

    Box(modifier
        .offset { IntOffset(shift.value.roundToInt(), 0) }
        .pointerInput(browser) {
            val sideways = 56.dp.toPx()
            val upwards = 40.dp.toPx()
            var x = 0f
            var y = 0f
            detectDragGestures(
                onDragStart = { x = 0f; y = 0f },
                onDragCancel = { scope.launch { shift.animateTo(0f) } },
                onDragEnd = {
                    // Away from the edge of the screen that the capsule is at.
                    val away = if (browser.settings.barOnTop) y else -y
                    val moved = when {
                        away > upwards && away > abs(x) -> { browser.showOverview(); false }
                        abs(x) > sideways -> browser.step(if (x < 0) 1 else -1)
                        else -> false
                    }
                    scope.launch {
                        // The next tab's address comes in from the side it is on.
                        if (moved) shift.snapTo(if (x < 0) size.width * .4f else -size.width * .4f)
                        shift.animateTo(0f, spring(.75f, Spring.StiffnessMediumLow))
                    }
                }) { change, amount ->
                change.consume()
                x += amount.x
                y += amount.y
                if (abs(x) > abs(y)) scope.launch { shift.snapTo(x * .6f) }
            }
        }
        // Outside animateContentSize, which clips what it holds to its bounds.
        .shadow(if (compact) 2.dp else 8.dp, shape)
        .animateContentSize(spring(.8f, Spring.StiffnessMediumLow))
        .clip(shape)
        .background(palette.card)
        .border(1.dp, palette.line, shape)
        .drawBehind {
            if (tab.progress in 1..99 && tab.url != null)
                drawRect(palette.accent.copy(alpha = .22f), size = Size(size.width * tab.progress / 100f, size.height))
        }) {
        if (compact) {
            Box(Modifier.height(CAPSULE_COMPACT_HEIGHT).widthIn(min = 120.dp, max = 260.dp).tap { browser.compact = false }
                .padding(horizontal = 16.dp), Alignment.Center) { Label(siteOf(tab.url.orEmpty()), size = 13.sp) }
        } else Row(Modifier.height(CAPSULE_HEIGHT).widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (tab.url != null) IconButton(Icons.back, stringResource(R.string.back)) { browser.back() }
            else Box(Modifier.size(44.dp), Alignment.Center) { Glyph(Icons.search, tint = palette.text2) }
            Box(Modifier.weight(1f).fillMaxHeight().tap { browser.editing = true }, Alignment.Center) {
                Label(tab.url?.let(::siteOf) ?: stringResource(R.string.search_hint), align = TextAlign.Center, size = 16.sp,
                    color = if (tab.url == null) palette.text2 else palette.text)
            }
            if (tab.readable || tab.reader != null)
                IconButton(Icons.book, stringResource(if (tab.reader != null) R.string.close_reader else R.string.reader),
                    tint = if (tab.reader != null) palette.accent else palette.text2) { browser.toggleReader() }
            val countColor = if (tab.isPrivate) palette.accent else palette.text
            Box(Modifier.size(44.dp).tap { browser.showOverview() }.semantics { contentDescription = openTabs }, Alignment.Center) {
                Box(Modifier.size(22.dp).border(1.7.dp, countColor, RoundedCornerShape(6.dp)), Alignment.Center) {
                    Label(browser.shownTabs.size.let { if (it > 99) "∞" else "$it" }, size = 11.sp, weight = FontWeight.Medium,
                        color = countColor)
                }
            }
            IconButton(Icons.more, stringResource(R.string.menu)) { browser.menu = !browser.menu }
        }
    }
}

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
        MenuItem(browser, R.string.history) { browser.screen = Screen.HISTORY }
        MenuItem(browser, R.string.downloads) { browser.screen = Screen.DOWNLOADS }
        if (browser.updater.state == UpdateState.READY) MenuItem(browser, R.string.update_lyra) { browser.updater.install() }
        MenuItem(browser, R.string.settings) { browser.screen = Screen.SETTINGS }
    }
}
