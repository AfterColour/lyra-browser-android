package io.github.aftercolour.lyra.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.*
import io.github.aftercolour.lyra.R
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Of the bars that do not change with the user's choice, such as the one of the search in the page. */
val BAR_HEIGHT = 52.dp
private val COMPACT_HEIGHT = 30.dp
private val TOOLS_HEIGHT = 48.dp

/** The row with the address. A bar from edge to edge has some space around its field. */
private val BarStyle.rowHeight get() = height.dp + if (floating) 0.dp else 12.dp

/** The space that the bars take at the top, without what the system takes there. */
val BarStyle.topRoom: Dp get() = if (!top) 0.dp else rowHeight + if (floating) 8.dp else 0.dp

/** The same at the bottom. */
fun BarStyle.bottomRoom(compact: Boolean): Dp = when {
    top -> if (tools.isEmpty() || compact) 0.dp else TOOLS_HEIGHT + if (floating) 8.dp else 0.dp
    compact -> COMPACT_HEIGHT + if (floating) 4.dp else 0.dp
    else -> rowHeight + (if (tools.isEmpty()) 0.dp else TOOLS_HEIGHT) + if (floating) 8.dp else 0.dp
}

/** The space that the page leaves free. Only a single capsule may lie over its end, until it is scrolled. */
fun BarStyle.pageBottomRoom(compact: Boolean) =
    bottomRoom(compact || (hides && floating && !top && tools.isEmpty()))

fun iconOf(button: BarButton): ImageVector = when (button) {
    BarButton.BACK -> Icons.back
    BarButton.FORWARD -> Icons.forward
    BarButton.RELOAD -> Icons.reload
    BarButton.HOME -> Icons.home
    BarButton.NEW_TAB -> Icons.plus
    BarButton.TABS -> Icons.tabs
    BarButton.FAVORITE -> Icons.star
    BarButton.SHARE -> Icons.share
    BarButton.READER -> Icons.book
    BarButton.FIND -> Icons.inPage
    BarButton.DARK -> Icons.moon
    BarButton.DESKTOP -> Icons.monitor
    BarButton.HISTORY -> Icons.clock
    BarButton.DOWNLOADS -> Icons.download
    BarButton.SETTINGS -> Icons.sliders
    BarButton.MENU -> Icons.more
}

@Composable
fun TabCount(text: String, isPrivate: Boolean) {
    val palette = LocalPalette.current
    val color = if (isPrivate) palette.accent else palette.text
    Box(Modifier.size(22.dp).border(1.7.dp, color, RoundedCornerShape(6.dp)), Alignment.Center) {
        Label(text, size = 11.sp, weight = FontWeight.Medium, color = color)
    }
}

/** A button of a bar that works. In the address row, those that the page has no use for are not shown. */
@Composable
private fun WorkingButton(browser: Browser, button: BarButton, slot: BarSlot) {
    val palette = LocalPalette.current
    val tab = browser.selected ?: return
    val url = tab.url
    val isOn = when (button) {
        BarButton.READER -> tab.reader != null
        BarButton.FAVORITE -> url != null && browser.store.isFavorite(url)
        BarButton.DARK -> url != null && browser.isDark(tab)
        BarButton.DESKTOP -> url != null && browser.isDesktop(tab)
        else -> false
    }
    val works = when (button) {
        BarButton.READER -> tab.readable || isOn
        BarButton.FORWARD -> tab.canGoForward
        BarButton.BACK, BarButton.RELOAD, BarButton.FAVORITE, BarButton.SHARE, BarButton.FIND, BarButton.HOME -> url != null
        BarButton.DARK, BarButton.DESKTOP -> url != null && tab.reader == null
        else -> true
    }
    if (!works && slot == BarSlot.INSIDE) return
    if (!works && slot == BarSlot.LEFT && button == BarButton.BACK) {
        Box(Modifier.size(44.dp), Alignment.Center) { Glyph(Icons.search, tint = palette.text2) }
        return
    }
    if (button == BarButton.TABS) {
        val name = stringResource(R.string.tabs)
        Box(Modifier.size(44.dp).tap(hold = { browser.newTab(isPrivate = tab.isPrivate) }) { browser.showOverview() }
            .semantics { contentDescription = name }, Alignment.Center) {
            TabCount(browser.shownTabs.size.let { if (it > 99) "∞" else "$it" }, tab.isPrivate)
        }
        return
    }
    val name = when {
        button == BarButton.READER && isOn -> R.string.close_reader
        button == BarButton.FAVORITE && isOn -> R.string.remove_favorite
        else -> button.title
    }
    IconButton(if (button == BarButton.FAVORITE && isOn) Icons.starred else iconOf(button), stringResource(name), enabled = works,
        tint = if (isOn) palette.accent else if (slot == BarSlot.INSIDE) palette.text2 else palette.text) {
        if (button != BarButton.MENU) browser.menu = false
        when (button) {
            BarButton.BACK -> browser.back()
            BarButton.FORWARD -> browser.goForward()
            BarButton.RELOAD -> browser.reload()
            BarButton.HOME -> browser.home()
            BarButton.NEW_TAB -> browser.newTab(isPrivate = tab.isPrivate)
            BarButton.TABS -> browser.showOverview()
            BarButton.FAVORITE -> browser.store.toggleFavorite(tab.title, url ?: return@IconButton)
            BarButton.SHARE -> browser.share(tab)
            BarButton.READER -> browser.toggleReader()
            BarButton.FIND -> browser.startFind()
            BarButton.DARK -> browser.setDark(tab, !isOn)
            BarButton.DESKTOP -> browser.setDesktop(tab, !isOn)
            BarButton.HISTORY -> browser.screen = Screen.HISTORY
            BarButton.DOWNLOADS -> browser.screen = Screen.DOWNLOADS
            BarButton.SETTINGS -> browser.screen = Screen.SETTINGS
            BarButton.MENU -> browser.menu = !browser.menu
        }
    }
}

/** The address with the buttons around it, as [style] says: the same for the real bar and for its pictures in the settings. */
@Composable
fun AddressRow(style: BarStyle, address: String?, modifier: Modifier = Modifier, progress: Int = 0, edit: (() -> Unit)? = null,
               button: @Composable (BarButton, BarSlot) -> Unit) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(style.corner.dp)
    @Composable
    fun Address(modifier: Modifier) = Box(if (edit != null) modifier.tap(action = edit) else modifier,
        if (style.centered) Alignment.Center else Alignment.CenterStart) {
        Label(address ?: stringResource(R.string.search_hint), Modifier.padding(horizontal = if (style.centered) 4.dp else 8.dp), size = 16.sp,
            color = if (address == null) palette.text2 else palette.text)
    }
    fun Modifier.loading() = drawBehind {
        if (progress in 1..99) drawRect(palette.accent.copy(alpha = .22f), size = Size(size.width * progress / 100f, size.height))
    }
    if (style.floating) Row(modifier.height(style.height.dp).fillMaxWidth().loading().padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        style.left.forEach { button(it, BarSlot.LEFT) }
        Address(Modifier.weight(1f).fillMaxHeight())
        style.inside.forEach { button(it, BarSlot.INSIDE) }
        style.right.forEach { button(it, BarSlot.RIGHT) }
    } else Row(modifier.height(style.rowHeight).fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        style.left.forEach { button(it, BarSlot.LEFT) }
        Row(Modifier.weight(1f).padding(horizontal = 4.dp).height(style.height.dp).clip(shape)
            .background(if (palette.dark) palette.field else palette.card).loading().padding(start = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Address(Modifier.weight(1f).fillMaxHeight())
            style.inside.forEach { button(it, BarSlot.INSIDE) }
        }
        style.right.forEach { button(it, BarSlot.RIGHT) }
    }
}

@Composable
fun ToolsRow(style: BarStyle, button: @Composable (BarButton, BarSlot) -> Unit) =
    Row(Modifier.height(TOOLS_HEIGHT).fillMaxWidth().padding(horizontal = 4.dp), Arrangement.SpaceAround, Alignment.CenterVertically) {
        style.tools.forEach { button(it, BarSlot.TOOLS) }
    }

/** What the bars lie on: a capsule with a shadow, or a strip from edge to edge that goes on under the system's bars. */
@Composable
fun BarSurface(style: BarStyle, insets: WindowInsets, modifier: Modifier = Modifier, compact: Boolean = false, corner: Int = style.corner,
               content: @Composable ColumnScope.() -> Unit) {
    val palette = LocalPalette.current
    if (style.floating) {
        val shape = RoundedCornerShape(corner.dp)
        // The shadow is outside animateContentSize, which clips what it holds to its bounds.
        Column(modifier.windowInsetsPadding(insets).padding(horizontal = 10.dp, vertical = 2.dp).widthIn(max = 560.dp)
            .shadow(if (compact) 2.dp else 8.dp, shape).animateContentSize(spring(.8f, Spring.StiffnessMediumLow))
            .clip(shape).background(palette.card).border(1.dp, palette.line, shape), content = content)
    } else Column(modifier.fillMaxWidth().background(palette.side).clickable(null, null) {}.windowInsetsPadding(insets).clipToBounds(),
        content = content)
}

/** The bar with the address. A tap edits it, a swipe aside changes the tab, a swipe away from the edge shows all tabs. */
@Composable
fun AddressBar(browser: Browser, style: BarStyle, insets: WindowInsets, modifier: Modifier = Modifier) {
    val tab = browser.selected ?: return
    val scope = rememberCoroutineScope()
    val shift = remember { Animatable(0f) }
    val compact = !style.top && browser.compact && tab.url != null
    val drag = Modifier.pointerInput(browser, style.top) {
        val sideways = 56.dp.toPx()
        val upwards = 40.dp.toPx()
        var x = 0f
        var y = 0f
        detectDragGestures(
            onDragStart = { x = 0f; y = 0f },
            onDragCancel = { scope.launch { shift.animateTo(0f) } },
            onDragEnd = {
                val away = if (style.top) y else -y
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
    val moving = Modifier.offset { IntOffset(shift.value.roundToInt(), 0) }
    BarSurface(style, insets, modifier.then(if (style.floating) moving else Modifier).then(drag), compact) {
        val button: @Composable (BarButton, BarSlot) -> Unit = { button, slot -> WorkingButton(browser, button, slot) }
        if (compact) Box(Modifier.height(COMPACT_HEIGHT).then(if (style.floating) Modifier.widthIn(min = 120.dp, max = 260.dp) else Modifier.fillMaxWidth())
            .tap { browser.compact = false }.padding(horizontal = 16.dp), Alignment.Center) { Label(siteOf(tab.url.orEmpty()), size = 13.sp) }
        else {
            AddressRow(style, tab.url?.let(::siteOf), if (style.floating) Modifier else moving, if (tab.url != null) tab.progress else 0,
                { browser.editing = true }, button)
            if (!style.top && style.tools.isNotEmpty()) ToolsRow(style, button)
        }
    }
}

/** The buttons at the bottom while the address is at the top. */
@Composable
fun ToolBar(browser: Browser, style: BarStyle, insets: WindowInsets) = BarSurface(style, insets, corner = minOf(style.corner, 24)) {
    ToolsRow(style) { button, slot -> WorkingButton(browser, button, slot) }
}

/** A small phone with the bars of [style], which do nothing. */
@Composable
fun BarPicture(style: BarStyle, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    val none = WindowInsets(0)
    val button: @Composable (BarButton, BarSlot) -> Unit = { button, slot ->
        Box(Modifier.size(44.dp), Alignment.Center) {
            if (button == BarButton.TABS) TabCount("3", false)
            else Glyph(iconOf(button), tint = if (slot == BarSlot.INSIDE) palette.text2 else palette.text)
        }
    }
    Box(modifier.background(palette.page)) {
        Column(Modifier.align(Alignment.TopCenter).padding(top = style.topRoom)) {
            for (width in listOf(.55f, .9f, .8f, .86f, .4f))
                Box(Modifier.padding(start = 20.dp, top = 18.dp).fillMaxWidth(width).height(12.dp).clip(RoundedCornerShape(6.dp)).background(palette.field))
        }
        BarSurface(style, none, Modifier.align(if (style.top) Alignment.TopCenter else Alignment.BottomCenter)) {
            AddressRow(style, "example.com", button = button)
            if (!style.top && style.tools.isNotEmpty()) ToolsRow(style, button)
        }
        if (style.top && style.tools.isNotEmpty())
            BarSurface(style, none, Modifier.align(Alignment.BottomCenter), corner = minOf(style.corner, 24)) { ToolsRow(style, button) }
    }
}
