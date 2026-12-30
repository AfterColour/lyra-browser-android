package io.github.aftercolour.lyra.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.SIDE_ICONS
import io.github.aftercolour.lyra.SIDE_LEAST
import io.github.aftercolour.lyra.Tab
import io.github.aftercolour.lyra.TabGroup
import io.github.aftercolour.lyra.siteOf
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.launch

@Composable
internal fun nameOf(tab: Tab) = tab.title.ifBlank {
    tab.url?.let(::siteOf) ?: stringResource(if (tab.isPrivate) R.string.new_private_tab else R.string.start_page)
}

/** The tabs in their row, with the name of a group before its first one. Those of a collapsed group are left out. */
private fun rowsOf(tabs: List<Tab>): List<Any> = buildList {
    var group: TabGroup? = null
    for (tab in tabs) {
        val own = tab.group
        if (own !== group && own != null) add(own)
        // The tabs after a group begin a line of their own.
        if (own == null && group != null) add("after ${group.id}")
        group = own
        if (own?.collapsed != true) add(tab)
    }
}

private fun keyOf(row: Any): Any = when (row) {
    is Tab -> row.id
    is TabGroup -> "group ${row.id}"
    else -> row
}

/**
 * All tabs. The picture of the selected one flies between its card and [page], where the page itself is in the window, as
 * the overview comes and goes.
 */
@Composable
fun AnimatedVisibilityScope.Overview(browser: Browser, page: Rect, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    var private by remember { mutableStateOf(browser.selected?.isPrivate == true) }
    val open by transition.animateFloat({ tween(if (targetState == EnterExitState.Visible) 420 else 340, easing = ARRIVE) }, "open") {
        if (it == EnterExitState.Visible) 1f else 0f
    }
    val flying = browser.selected?.takeIf { it.url != null && it.shownView != null && it.group?.collapsed != true }?.thumbnail
    var spot by remember { mutableStateOf<Rect?>(null) }
    Column(modifier.graphicsLayer { alpha = (open * 1.4f).coerceAtMost(1f) }.background(palette.page).safeDrawingPadding()) {
        Segments(listOf(stringResource(R.string.tabs), stringResource(R.string.private_tabs)), if (private) 1 else 0,
            Modifier.align(Alignment.CenterHorizontally).padding(12.dp).width(280.dp), 32.dp, 14.sp, palette.card) { private = it == 1 }
        AnimatedContent(private, Modifier.weight(1f), {
            val side = if (targetState) 1 else -1
            (fadeIn(tween(220)) + slideInHorizontally(tween(320, easing = ARRIVE)) { it / 3 * side })
                .togetherWith(fadeOut(tween(120)) + slideOutHorizontally(tween(320, easing = ARRIVE)) { -it / 3 * side })
        }, label = "kind") { kind ->
            val shown = browser.tabs.filter { it.isPrivate == kind }
            if (kind && browser.privateLock.isShut) LockedTabs(browser, Modifier.fillMaxSize(), alone = false)
            else if (shown.isEmpty()) Box(Modifier.fillMaxSize().padding(40.dp), Alignment.Center) {
                Label(stringResource(R.string.private_note), color = palette.text2, align = TextAlign.Center, lines = 6)
            } else {
                val rows = rowsOf(shown)
                val drag = remember { TabDrag(browser) }
                LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.fillMaxSize().padding(horizontal = 12.dp),
                remember { LazyGridState(rows.indexOfFirst { it === browser.selected || it === browser.selected?.group && browser.selected?.group?.collapsed == true }.coerceAtLeast(0)) },
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(rows, key = ::keyOf, span = { GridItemSpan(if (it is Tab) 1 else maxLineSpan) }) { row ->
                    if (row is TabGroup) GroupHeader(browser, row, Modifier.animateItem().landing(drag, row).clip(RoundedCornerShape(12.dp))
                        .background(if (drag.target === row) palette.group(row.color).copy(alpha = .22f) else palette.page.copy(alpha = 0f)))
                    if (row is String) Spacer(Modifier.height(1.dp))
                    val tab = row as? Tab ?: return@items
                    val flies = tab === browser.selected && flying != null
                    TabCard(browser, tab, drag, Modifier.animateItem().landing(drag, tab).follow(drag, tab).graphicsLayer {
                        val scale = if (flies) 1f else .82f + .18f * open
                        scaleX = scale
                        scaleY = scale
                    }.hoverOpens(browser.drags, tab) { browser.select(tab) }.swipeAway { browser.dismiss(tab) }) { if (tab === browser.selected) spot = it }
                }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.SpaceBetween,
            Alignment.CenterVertically) {
            Spacer(Modifier.width(80.dp))
            IconButton(Icons.plus, stringResource(if (private) R.string.new_private_tab else R.string.new_tab)) {
                browser.newTab(isPrivate = private)
            }
            Box(Modifier.width(80.dp).height(44.dp).tap { browser.overview = false }, Alignment.CenterEnd) {
                Label(stringResource(R.string.done), color = palette.accent, weight = FontWeight.Medium)
            }
        }
    }
    val to = spot
    if (flying == null || open == 1f || to == null || page.isEmpty) return
    val picture = remember(flying) { flying.asImageBitmap() }
    Canvas(Modifier.fillMaxSize()) {
        val at = lerp(page, to, open)
        val round = CornerRadius(16.dp.toPx() * open)
        val shape = Path().apply { addRoundRect(RoundRect(at, CornerRadius.Zero, CornerRadius.Zero, round, round)) }
        // As wide as its place, with what does not fit cut off at the end.
        clipPath(shape) {
            drawImage(picture, dstOffset = IntOffset(at.left.roundToInt(), at.top.roundToInt()),
                dstSize = IntSize(at.width.roundToInt(), (at.width * picture.height / picture.width).roundToInt()))
        }
    }
}

/** Follows the finger sideways. Moved far or thrown, it flies off and the [action] runs; else it comes back. */
@Composable
private fun Modifier.swipeAway(action: () -> Unit): Modifier {
    val scope = rememberCoroutineScope()
    val shift = remember { Animatable(0f) }
    val moving by remember { derivedStateOf { shift.value != 0f } }
    var width by remember { mutableIntStateOf(1) }
    val throwSpeed = with(LocalDensity.current) { 700.dp.toPx() }
    return this.onSizeChanged { width = it.width }
        .zIndex(if (moving) 1f else 0f)
        .graphicsLayer {
            translationX = shift.value
            alpha = (1f - abs(shift.value) / width).coerceIn(0f, 1f)
        }
        .draggable(rememberDraggableState { scope.launch { shift.snapTo(shift.value + it) } }, Orientation.Horizontal,
            onDragStopped = { speed ->
                val side = sign(shift.value)
                // Thrown back, it stays however far it was.
                val gone = speed * side > throwSpeed || (abs(shift.value) > width * .4f && speed * side > -throwSpeed)
                if (gone) {
                    shift.animateTo(side * width, tween(160))
                    action()
                } else shift.animateTo(0f, spring(.8f, Spring.StiffnessMediumLow))
            })
}

@Composable
private fun TabCard(browser: Browser, tab: Tab, drag: TabDrag, modifier: Modifier, onPlaced: (Rect) -> Unit) {
    val palette = LocalPalette.current
    val current = tab === browser.selected
    val shape = RoundedCornerShape(16.dp)
    Column(modifier.height(220.dp).clip(shape).background(palette.card)
        .border(if (current || drag.target === tab) 2.dp else 1.dp, if (current || drag.target === tab) palette.accent else tab.group?.let { palette.group(it.color) } ?: palette.line, shape)
        .tap { browser.select(tab) }.carried(browser, drag, tab)) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(nameOf(tab), Modifier.weight(1f), size = 13.sp)
            IconButton(Icons.close, stringResource(R.string.close_tab), tint = palette.text2) { browser.dismiss(tab) }
        }
        val picture = tab.thumbnail
        val url = tab.url
        // [onPlaced] learns where the picture is in the window.
        Box(Modifier.fillMaxSize().onGloballyPositioned { onPlaced(Rect(it.positionInWindow(), it.size.toSize())) }) { when {
            url == null -> BackdropView(LocalBackdrop.current, Modifier.fillMaxSize(), .45f)
            picture != null -> Image(remember(picture) { picture.asImageBitmap() }, null, Modifier.fillMaxSize(),
                Alignment.TopCenter, ContentScale.Crop)
            else -> Box(Modifier.fillMaxSize().background(palette.page), Alignment.Center) {
                SiteIcon(browser, url, nameOf(tab), 48)
            }
        } }
    }
}

/** The grip between the tabs and the page: it takes their border along, and a tap puts them away or brings them back. */
@Composable
fun SideGrip(browser: Browser, most: Int, paired: Boolean, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    val settings = browser.settings
    val density = LocalDensity.current
    fun side() = if (paired) settings.pairSideWidth else settings.sideWidth
    fun back() = if (paired) SIDE_ICONS else settings.sideBack.coerceAtMost(most)
    val view = LocalView.current
    var held by remember { mutableStateOf(false) }
    /** What the width is more than where the finger is. */
    var from by remember { mutableStateOf<Float?>(null) }
    var place by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val size by animateFloatAsState(if (held) 1f else 0f, spring(.7f, 500f), label = "grip")
    fun set(width: Int) {
        // It jumps between the sizes that the tabs are of use in.
        if (minOf(width, SIDE_LEAST) != minOf(side(), SIDE_LEAST) && minOf(width, side()) < SIDE_LEAST)
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        if (width == side()) return
        if (paired) settings.pairSideWidth = width else settings.sideWidth = width
    }
    fun keep() { if (!paired && settings.sideWidth != 0) settings.sideBack = settings.sideWidth }
    val name = stringResource(R.string.side_width)
    Box(modifier.size(28.dp, 112.dp).systemGestureExclusion()
        .onGloballyPositioned { place = it }
        .pointerInput(most, paired) {
            // Where the finger is in the window: the grip itself moves under it.
            fun x(change: PointerInputChange) = place?.takeIf { it.isAttached }?.localToWindow(change.position)?.x
            detectHorizontalDragGestures({ from = null; held = true; keep() }, { held = false; keep() }, { held = false; keep() }) { change, _ ->
                change.consume()
                val x = x(change) ?: return@detectHorizontalDragGestures
                val start = from ?: (side() - x / density.density).also { from = it }
                val at = start + x / density.density
                set(when {
                    at < SIDE_ICONS / 2 -> 0
                    at < (SIDE_ICONS + SIDE_LEAST) / 2 -> SIDE_ICONS
                    else -> at.roundToInt().coerceIn(SIDE_LEAST, most)
                })
            }
        }
        .clickable(null, null) { keep(); set(if (side() == 0) back() else 0) }
        .semantics { contentDescription = name }, Alignment.Center) {
        val shape = RoundedCornerShape(50)
        Box(Modifier.size(10.dp + 3.dp * size, 52.dp + 16.dp * size).clip(shape).background(if (held) palette.accent else palette.card)
            .border(1.dp, if (held) palette.accent else palette.line, shape), Alignment.Center) {
            Box(Modifier.size(2.dp, 20.dp).clip(shape).background(if (held) palette.onAccent else palette.text2))
        }
    }
}

/** The tabs beside the page on a wide screen, such as that of an unfolded phone. */
@Composable
fun SideTabs(browser: Browser, icons: Boolean, modifier: Modifier = Modifier, menu: @Composable () -> Unit) {
    val palette = LocalPalette.current
    val selected = browser.selected ?: return
    Column(modifier.background(palette.side).safeDrawingPadding().padding(8.dp)) {
        val bar = RoundedCornerShape(22.dp)
        if (icons) IconButton(Icons.search, stringResource(R.string.search_hint), Modifier.align(Alignment.CenterHorizontally)) { browser.editing = true }
        else Box(Modifier.fillMaxWidth().height(44.dp).clip(bar).background(palette.card).border(1.dp, palette.line, bar)
            .tap { browser.editing = true }, Alignment.Center) {
            Label(selected.url?.let(::siteOf) ?: stringResource(R.string.search_hint), Modifier.padding(horizontal = 40.dp),
                color = if (selected.url == null) palette.text2 else palette.text)
            SiteButton(browser, selected, Modifier.align(Alignment.CenterStart).padding(start = 4.dp))
            VpnMark(browser, Modifier.align(Alignment.CenterEnd).padding(end = 4.dp))
        }
        if (icons) VpnMark(browser, Modifier.align(Alignment.CenterHorizontally))
        if (icons) IconButton(Icons.plus, stringResource(if (selected.isPrivate) R.string.new_private_tab else R.string.new_tab),
            Modifier.align(Alignment.CenterHorizontally).padding(vertical = 4.dp), tint = palette.text2) { browser.newTab(isPrivate = selected.isPrivate) }
        else Row(Modifier.padding(top = 8.dp).fillMaxWidth().height(44.dp).tap { browser.newTab(isPrivate = selected.isPrivate) }
            .padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph(Icons.plus, 18.dp, palette.text2)
            Label(stringResource(if (selected.isPrivate) R.string.new_private_tab else R.string.new_tab),
                Modifier.padding(start = 8.dp), palette.text2, 14.sp)
        }
        val rows = rowsOf(browser.shownTabs)
        val drag = browser.carry
        val at = rows.indexOfFirst { it === selected || it === selected.group && selected.group?.collapsed == true }.coerceAtLeast(0)
        val list = rememberLazyListState(at)
        LaunchedEffect(selected, selected.pair) {
            // Wholly visible tabs stay where they are.
            val seen = list.layoutInfo
            fun fits(index: Int) = seen.visibleItemsInfo.any { it.index == index && it.offset >= 0 && it.offset + it.size <= seen.viewportEndOffset }
            val both = selected.pair?.run { listOf(rows.indexOf(left), rows.indexOf(right)) }?.takeIf { -1 !in it } ?: listOf(at)
            if (!both.all(::fits)) list.animateScrollToItem(both.first())
        }
        LazyColumn(Modifier.weight(1f), list) {
            items(rows, key = ::keyOf) { row ->
                if (row is TabGroup) {
                    if (icons) Box(Modifier.animateItem().fillMaxWidth().height(36.dp).tap(hold = { browser.groups.open = row }) { row.collapsed = !row.collapsed }
                        .semantics { contentDescription = browser.groups.nameOf(row) }, Alignment.Center) {
                        Box(Modifier.size(if (row.collapsed) 18.dp else 12.dp).clip(RoundedCornerShape(50)).background(palette.group(row.color)))
                    } else GroupHeader(browser, row, Modifier.animateItem().landing(drag, row).clip(RoundedCornerShape(12.dp))
                        .background(if (drag.target === row) palette.group(row.color).copy(alpha = .22f) else palette.side), icons = false)
                }
                if (row is String) Spacer(Modifier.height(4.dp))
                val tab = row as? Tab ?: return@items
                val line = tab.group?.let { palette.group(it.color) }
                val name = nameOf(tab)
                val pair = tab.pair
                val frame = if (tab === selected || pair != null && pair === selected.pair) palette.accent else palette.line
                Row(Modifier.animateItem().landing(drag, tab).hoverOpens(browser.drags, tab) { browser.select(tab) }.graphicsLayer { alpha = if (drag.tab === tab) .45f else 1f }
                    // One frame around the two that are shown side by side, half of it by each.
                    .drawBehind {
                        if (pair == null) return@drawBehind
                        val thick = 1.5.dp.toPx()
                        clipRect { drawRoundRect(frame, Offset(thick / 2, if (tab === pair.left) thick / 2 else thick / 2 - size.height),
                            Size(size.width - thick, size.height * 2 - thick), CornerRadius(12.dp.toPx()), Stroke(thick)) }
                    }
                    .swipeAway { browser.dismiss(tab) }.fillMaxWidth().height(44.dp).then(if (pair != null) Modifier.padding(3.dp) else Modifier)
                    // The color of the group runs along its tabs.
                    .drawBehind { if (line != null) drawRect(line, Offset(if (icons) 0f else 5.dp.toPx(), 0f), Size(2.dp.toPx(), size.height)) }
                    .padding(start = if (line == null) 0.dp else if (icons) 5.dp else 13.dp).clip(RoundedCornerShape(12.dp))
                    .background(if (tab === selected) palette.card else palette.side).then(if (drag.target === tab) Modifier.border(2.dp, palette.accent, RoundedCornerShape(12.dp)) else Modifier)
                    .tap { browser.select(tab) }.carried(browser, drag, tab)
                    .then(if (icons) Modifier.semantics { contentDescription = name } else Modifier.padding(start = 12.dp)),
                    if (icons) Arrangement.Center else Arrangement.Start, Alignment.CenterVertically) {
                    val url = tab.url
                    if (icons) {
                        if (url == null) Glyph(Icons.home, 20.dp, palette.text2) else SiteIcon(browser, url, name, 24)
                        return@Row
                    }
                    Label(name, Modifier.weight(1f), size = 14.sp)
                    IconButton(Icons.close, stringResource(R.string.close_tab), tint = palette.text2) { browser.dismiss(tab) }
                }
            }
        }
        menu()
        if (icons) IconButton(Icons.more, stringResource(R.string.menu), Modifier.align(Alignment.CenterHorizontally)) { browser.menu = !browser.menu }
        else Row(Modifier.fillMaxWidth(), Arrangement.SpaceAround) {
            IconButton(Icons.back, stringResource(R.string.back), enabled = selected.url != null) { browser.back() }
            IconButton(Icons.forward, stringResource(R.string.forward), enabled = selected.canGoForward) {
                browser.goForward()
            }
            IconButton(Icons.reload, stringResource(R.string.reload), enabled = selected.url != null) { browser.reload() }
            IconButton(Icons.more, stringResource(R.string.menu)) { browser.menu = !browser.menu }
        }
    }
}
