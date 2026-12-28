package io.github.aftercolour.lyra.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.*
import io.github.aftercolour.lyra.R
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Of the bars that do not change with the user's choice, such as the one of the search in the page. */
val BAR_HEIGHT = 52.dp
private val COMPACT_HEIGHT = 30.dp
private val TOOLS_HEIGHT = 48.dp

/** The row with the address. A bar from edge to edge has some space around its field. */
private val BarStyle.rowHeight get() = height.dp + if (floating) 0.dp else 12.dp

/** The bar of the window of a site: none, or as high as the strip that tells of another site. */
fun appBar(strip: Boolean) = BarStyle(top = true, floating = false, height = if (strip) 36 else -12, hides = false)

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
    BarButton.TRANSLATE -> Icons.translate
    BarButton.FIND -> Icons.inPage
    BarButton.DARK -> Icons.moon
    BarButton.LOOK -> Icons.drop
    BarButton.DESKTOP -> Icons.monitor
    BarButton.HISTORY -> Icons.clock
    BarButton.DOWNLOADS -> Icons.download
    BarButton.VPN -> Icons.vpn
    BarButton.SETTINGS -> Icons.sliders
    BarButton.MENU -> Icons.more
}

@Composable
fun TabCount(text: String, isPrivate: Boolean) {
    val palette = LocalPalette.current
    val color = if (isPrivate) palette.accent else palette.text
    Box(Modifier.size(22.dp).border(1.7.dp, color, RoundedCornerShape(6.dp)), Alignment.Center) {
        AnimatedContent(text, transitionSpec = {
            (fadeIn() + slideInVertically { it }).togetherWith(fadeOut() + slideOutVertically { -it }) using SizeTransform(clip = false)
        }, contentAlignment = Alignment.Center, label = "count") { Label(it, size = 11.sp, weight = FontWeight.Medium, color = color) }
    }
}

/** A button of a bar that works. In the address row, those that the page has no use for are not shown. */
@Composable
private fun WorkingButton(browser: Browser, button: BarButton, slot: BarSlot) {
    val tab = browser.selected ?: return
    val url = tab.url
    val isOn = when (button) {
        BarButton.READER -> tab.reader != null
        BarButton.TRANSLATE -> tab.isTranslated
        BarButton.FAVORITE -> url != null && browser.store.isFavorite(url)
        BarButton.DARK -> url != null && browser.isDark(tab)
        BarButton.LOOK -> url != null && !browser.lookOf(tab).isPlain
        BarButton.DESKTOP -> url != null && browser.isDesktop(tab)
        BarButton.VPN -> browser.vpn.state != VpnState.OFF
        else -> false
    }
    val works = when (button) {
        BarButton.READER -> tab.readable || isOn
        BarButton.TRANSLATE -> tab.reader == null && (tab.isForeign || isOn)
        BarButton.FORWARD -> tab.canGoForward
        BarButton.BACK, BarButton.RELOAD, BarButton.FAVORITE, BarButton.SHARE, BarButton.FIND, BarButton.HOME -> url != null
        BarButton.DARK, BarButton.LOOK, BarButton.DESKTOP -> url != null && tab.reader == null
        else -> true
    }
    if (slot == BarSlot.INSIDE) return AnimatedVisibility(works, enter = fadeIn() + expandHorizontally() + scaleIn(initialScale = .5f),
        exit = fadeOut() + shrinkHorizontally() + scaleOut(targetScale = .5f)) { ActiveButton(browser, tab, button, slot, true, isOn) }
    ActiveButton(browser, tab, button, slot, works, isOn)
}

@Composable
private fun ActiveButton(browser: Browser, tab: Tab, button: BarButton, slot: BarSlot, works: Boolean, isOn: Boolean) {
    val palette = LocalPalette.current
    val url = tab.url
    if (!works && slot == BarSlot.LEFT && button == BarButton.BACK) {
        Box(Modifier.size(44.dp), Alignment.Center) { Glyph(Icons.search, tint = palette.text2) }
        return
    }
    if (button == BarButton.TABS) {
        val name = stringResource(R.string.tabs)
        Box(Modifier.size(44.dp).hoverOpens(browser.drags, button) { browser.showOverview() }.tap(hold = { browser.newTab(isPrivate = tab.isPrivate) }) { browser.showOverview() }
            .semantics { contentDescription = name }, Alignment.Center) {
            TabCount(browser.shownTabs.size.let { if (it > 99) "∞" else "$it" }, tab.isPrivate)
        }
        return
    }
    val name = when {
        button == BarButton.READER && isOn -> R.string.close_reader
        button == BarButton.TRANSLATE && isOn -> R.string.show_original
        button == BarButton.FAVORITE && isOn -> R.string.remove_favorite
        else -> button.title
    }
    IconButton(if (button == BarButton.FAVORITE && isOn) Icons.starred else iconOf(button), stringResource(name), enabled = works,
        tint = if (isOn && button == BarButton.VPN) vpnColor(browser.vpn.state) else if (isOn) palette.accent else if (slot == BarSlot.INSIDE) palette.text2 else palette.text) {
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
            BarButton.TRANSLATE -> browser.translator.toggle(tab)
            BarButton.FIND -> browser.startFind()
            BarButton.DARK -> browser.setDark(tab, !isOn)
            BarButton.LOOK -> browser.styling = !browser.styling
            BarButton.DESKTOP -> browser.setDesktop(tab, !isOn)
            BarButton.HISTORY -> browser.screen = Screen.HISTORY
            BarButton.DOWNLOADS -> browser.screen = Screen.DOWNLOADS
            BarButton.VPN -> browser.vpnPanel = 0
            BarButton.SETTINGS -> browser.screen = Screen.SETTINGS
            BarButton.MENU -> browser.menu = !browser.menu
        }
    }
}

/**
 * Shows how much of the page has come: a glowing line with a light that runs along it, or a field that fills up. The line
 * follows the lower edge of the field with its round corners.
 */
@Composable
private fun Loading(progress: Int, neon: Boolean, corner: Int, modifier: Modifier) {
    val accent = LocalPalette.current.accent
    val part = remember { Animatable(0f) }
    val light = remember { Animatable(0f) }
    LaunchedEffect(progress) {
        if (progress !in 1..99) {
            if (light.value == 0f) return@LaunchedEffect
            part.animateTo(1f, tween(150))
            light.animateTo(0f, tween(350))
            return@LaunchedEffect
        }
        if (light.value == 0f || progress / 100f < part.value - .2f) part.snapTo(0f)
        light.snapTo(1f)
        part.animateTo(maxOf(progress / 100f, .08f), tween(300))
    }
    if (light.value == 0f) return
    if (!neon) return Canvas(modifier) {
        drawRect(accent.copy(alpha = .22f * light.value), size = Size(size.width * part.value, size.height))
    }
    val run by rememberInfiniteTransition(label = "light").animateFloat(0f, 1f, infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "light")
    // Half of each line is outside of the field, where it is cut off.
    Canvas(modifier.blur(7.dp, BlurredEdgeTreatment.Unbounded)) {
        val edge = lowerEdge(corner)
        drawPath(edge.piece(0f, edge.length * part.value), accent.copy(alpha = .75f * light.value), style = Stroke(13.dp.toPx()))
    }
    Canvas(modifier) {
        val edge = lowerEdge(corner)
        val length = edge.length * part.value
        drawPath(edge.piece(0f, length), Brush.horizontalGradient(0f to accent.copy(alpha = .5f * light.value), 1f to accent.copy(alpha = light.value),
            endX = size.width * part.value), style = Stroke(4.dp.toPx()))
        val long = minOf(length * .5f, 130.dp.toPx())
        val at = -long + (length + long) * run
        val from = maxOf(at, 0f)
        val to = minOf(at + long, length)
        if (to > from) {
            val x = edge.getPosition(from).x
            // As if it came in from the left, and went on to the right.
            drawPath(edge.piece(from, to), Brush.horizontalGradient(0f to Color.White.copy(alpha = 0f), .5f to Color.White.copy(alpha = .95f * light.value),
                1f to Color.White.copy(alpha = 0f), startX = x - (from - at), endX = edge.getPosition(to).x + (at + long - to)), style = Stroke(5.dp.toPx()))
        }
    }
}

private fun DrawScope.lowerEdge(corner: Int): PathMeasure {
    val round = corner.dp.toPx().coerceIn(0f, size.height / 2)
    val edge = Path().apply {
        moveTo(0f, size.height - round)
        if (round > 0) arcTo(Rect(0f, size.height - 2 * round, 2 * round, size.height), 180f, -90f, false)
        lineTo(size.width - round, size.height)
        if (round > 0) arcTo(Rect(size.width - 2 * round, size.height - 2 * round, size.width, size.height), 90f, -90f, false)
    }
    return PathMeasure().apply { setPath(edge, false) }
}

private fun PathMeasure.piece(from: Float, to: Float) = Path().also { getSegment(maxOf(from, 0f), to, it, true) }

/** The address with the buttons around it, as [style] says: the same for the real bar and for its pictures in the settings. */
@Composable
fun AddressRow(style: BarStyle, address: String?, modifier: Modifier = Modifier, progress: Int = 0, neon: Boolean = false, edit: (() -> Unit)? = null,
               site: (@Composable () -> Unit)? = null, mark: (@Composable () -> Unit)? = null, button: @Composable (BarButton, BarSlot) -> Unit) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(style.corner.dp)
    val seeThrough = LocalBarGlass.current.clear > 0
    @Composable
    fun Address(modifier: Modifier) = Box(if (edit != null) modifier.tap(action = edit) else modifier,
        if (style.centered) Alignment.Center else Alignment.CenterStart) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            mark?.invoke()
            if (address != null) site?.invoke()
            val place = Modifier.weight(1f, false).padding(horizontal = if (style.centered || address != null && site != null) 4.dp else 8.dp)
            if (address != null) SiteLabel(address, place, size = 16.sp) else Label(stringResource(R.string.search_hint), place, palette.text2, 16.sp)
        }
    }
    if (style.floating) Box(modifier.height(style.height.dp).fillMaxWidth()) {
        // With a toolbar below, the row does not have the corners of the capsule.
        Loading(progress, neon, if (style.top || style.tools.isEmpty()) style.corner else 0, Modifier.matchParentSize())
        Row(Modifier.matchParentSize().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            style.left.forEach { button(it, BarSlot.LEFT) }
            Address(Modifier.weight(1f).fillMaxHeight())
            style.inside.forEach { button(it, BarSlot.INSIDE) }
            style.right.forEach { button(it, BarSlot.RIGHT) }
        }
    } else Row(modifier.height(style.rowHeight).fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        style.left.forEach { button(it, BarSlot.LEFT) }
        val plate by animateColorAsState(if (palette.dark) palette.field else palette.card.copy(alpha = if (seeThrough) .6f else 1f), label = "plate")
        Box(Modifier.weight(1f).padding(horizontal = 4.dp).height(style.height.dp).clip(shape).background(plate)) {
            Loading(progress, neon, style.corner, Modifier.matchParentSize())
            Row(Modifier.matchParentSize().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Address(Modifier.weight(1f).fillMaxHeight())
                style.inside.forEach { button(it, BarSlot.INSIDE) }
            }
        }
        style.right.forEach { button(it, BarSlot.RIGHT) }
    }
}

@Composable
fun ToolsRow(style: BarStyle, button: @Composable (BarButton, BarSlot) -> Unit) =
    Row(Modifier.height(TOOLS_HEIGHT).fillMaxWidth().padding(horizontal = 4.dp), Arrangement.SpaceAround, Alignment.CenterVertically) {
        style.tools.forEach { button(it, BarSlot.TOOLS) }
    }

/**
 * What is seen through the bars: [clear] and [blur] are as in the settings. For a blurred bar, [behind] draws it in the
 * coordinates of [page], since a bar cannot blur what is below it by itself. The bars at the upper and at the lower edge
 * have colors of their own, if what is behind them needs it.
 */
class BarGlass(val clear: Int = 0, val blur: Int = 0, val upper: Palette? = null, val lower: Palette? = null, val page: () -> LayoutCoordinates? = { null }, val behind: DrawScope.() -> Unit = {})

val LocalBarGlass = compositionLocalOf { BarGlass() }

@Composable
private fun BoxScope.BarBack(color: Color) {
    val glass = LocalBarGlass.current
    if (glass.clear == 0) return Box(Modifier.matchParentSize().background(color))
    if (glass.blur > 0) {
        var at by remember { mutableStateOf(Offset.Zero) }
        Box(Modifier.matchParentSize().onGloballyPositioned { here ->
            glass.page()?.takeIf(LayoutCoordinates::isAttached)?.let { at = it.localPositionOf(here, Offset.Zero) }
        }.blur(glass.blur.dp).drawBehind { translate(-at.x, -at.y) { glass.behind(this) } })
    }
    Box(Modifier.matchParentSize().background(color.copy(alpha = 1 - glass.clear / 100f)))
}

/** What the bars lie on: a capsule with a shadow, or a strip from edge to edge that goes on under the system's bars. */
@Composable
fun BarSurface(style: BarStyle, insets: WindowInsets, modifier: Modifier = Modifier, compact: Boolean = false, corner: Int = style.corner,
               upper: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val glass = LocalBarGlass.current
    val palette = ((if (upper) glass.upper else glass.lower) ?: LocalPalette.current).eased()
    CompositionLocalProvider(LocalPalette provides palette) {
        if (style.floating) {
            val shape = RoundedCornerShape(corner.dp)
            // The shadow would be seen through the bar. It is outside animateContentSize, which clips what it holds to its bounds.
            val height = if (glass.clear > 0) 0.dp else if (compact) 2.dp else 8.dp
            Box(modifier.windowInsetsPadding(insets).padding(horizontal = 10.dp, vertical = 2.dp).widthIn(max = 560.dp)
                .shadow(height, shape).animateContentSize(spring(.8f, Spring.StiffnessMediumLow))
                .clip(shape).border(1.dp, palette.line, shape)) {
                BarBack(palette.card)
                Column(content = content)
            }
        } else Box(modifier.fillMaxWidth().clickable(null, null) {}) {
            BarBack(palette.side)
            Column(Modifier.windowInsetsPadding(insets).clipToBounds(), content = content)
        }
    }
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
    val opens = if (compact) Modifier.hoverOpens(browser.drags, "bar") { browser.compact = false } else Modifier
    BarSurface(style, insets, modifier.then(if (style.floating) moving else Modifier).then(drag).then(opens), compact, upper = style.top) {
        val button: @Composable (BarButton, BarSlot) -> Unit = { button, slot -> WorkingButton(browser, button, slot) }
        // The bar itself changes its size.
        AnimatedContent(compact, transitionSpec = { fadeIn(tween(200, 70)) togetherWith fadeOut(tween(90)) using null },
            contentAlignment = Alignment.Center, label = "compact") { small ->
            if (small) Box(Modifier.height(COMPACT_HEIGHT).then(if (style.floating) Modifier.widthIn(min = 120.dp, max = 260.dp) else Modifier.fillMaxWidth())
                .tap { browser.compact = false }.padding(horizontal = 16.dp), Alignment.Center) { SiteLabel(siteOf(tab.url.orEmpty()), size = 13.sp) }
            else Column {
                AddressRow(style, tab.url?.let(::siteOf), if (style.floating) Modifier else moving, if (tab.url != null) tab.progress else 0, browser.settings.neonLine,
                    { browser.editing = true }, { SiteButton(browser, tab) },
                    // Its button shows the same.
                    { if (BarSlot.entries.none { BarButton.VPN in style[it] }) VpnMark(browser) }, button)
                if (!style.top && style.tools.isNotEmpty()) ToolsRow(style, button)
            }
        }
    }
}

/** The buttons at the bottom while the address is at the top. */
@Composable
fun ToolBar(browser: Browser, style: BarStyle, insets: WindowInsets) = BarSurface(style, insets, corner = minOf(style.corner, 24)) {
    ToolsRow(style) { button, slot -> WorkingButton(browser, button, slot) }
}

/** A page for the pictures of the bars. */
private fun DrawScope.paintPage(palette: Palette, top: Float, size: Size = this.size) {
    drawRect(palette.page, size = size)
    var y = top + 18.dp.toPx()
    val left = 20.dp.toPx()
    val round = CornerRadius(6.dp.toPx())
    for (width in listOf(.55f, .9f, .8f, .86f, .4f)) {
        drawRoundRect(palette.field, Offset(left, y), Size(size.width * width - left, 12.dp.toPx()), round)
        y += 30.dp.toPx()
    }
    // Something with colors below, for what is seen through the bar.
    val height = 130.dp.toPx()
    val at = Offset(left, size.height - height)
    val area = Size(size.width - 2 * left, height + 20.dp.toPx())
    drawRoundRect(Brush.linearGradient(listOf(Color(0xFF3CDCA0), Color(0xFF785AFF), Color(0xFFF0A874)), at, Offset(at.x + area.width, at.y + area.height)),
        at, area, CornerRadius(18.dp.toPx()), alpha = .75f)
    for (i in 0..3) drawCircle(Color.White.copy(alpha = .5f), 15.dp.toPx(), Offset(at.x + area.width * (.14f + .24f * i), size.height - (if (i % 2 == 0) 34 else 70).dp.toPx()))
}

/** A small phone with the bars of [style], which do nothing. */
@Composable
fun BarPicture(style: BarStyle, modifier: Modifier = Modifier, clear: Int = 0, blur: Int = 0, progress: Int = 0, neon: Boolean = false) {
    val palette = LocalPalette.current
    val none = WindowInsets(0)
    val button: @Composable (BarButton, BarSlot) -> Unit = { button, slot ->
        Box(Modifier.size(44.dp), Alignment.Center) {
            if (button == BarButton.TABS) TabCount("3", false)
            else Glyph(iconOf(button), tint = if (slot == BarSlot.INSIDE) palette.text2 else palette.text)
        }
    }
    var page by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val paint: DrawScope.() -> Unit = { paintPage(palette, style.topRoom.toPx()) }
    val glass = BarGlass(clear, blur, page = { page }) {
        val whole = page?.size ?: return@BarGlass
        paintPage(palette, style.topRoom.toPx(), Size(whole.width.toFloat(), whole.height.toFloat()))
    }
    Box(modifier.clipToBounds().onGloballyPositioned { page = it }.drawBehind(paint)) {
        CompositionLocalProvider(LocalBarGlass provides glass) {
            BarSurface(style, none, Modifier.align(if (style.top) Alignment.TopCenter else Alignment.BottomCenter)) {
                AddressRow(style, "example.com", progress = progress, neon = neon, button = button)
                if (!style.top && style.tools.isNotEmpty()) ToolsRow(style, button)
            }
            if (style.top && style.tools.isNotEmpty())
                BarSurface(style, none, Modifier.align(Alignment.BottomCenter), corner = minOf(style.corner, 24)) { ToolsRow(style, button) }
        }
    }
}
