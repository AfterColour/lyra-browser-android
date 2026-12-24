package io.github.aftercolour.lyra.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.LEAST_SHARE
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.Tab
import io.github.aftercolour.lyra.TabPair
import io.github.aftercolour.lyra.siteOf
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

private val GRIP = 16.dp
/** The room below the sites for their addresses. */
private val FOOT = 50.dp
private val CORNER = 16.dp

/** Two sites side by side, or the selected one [alone], as with a video in full screen: a page that moved to another view would leave that. The [skyPalette] is for a start page, and [onPlace] hears where the page of a tab lies. */
@Composable
fun PairView(browser: Browser, pair: TabPair, bars: Boolean, alone: Boolean, skyPalette: Palette, modifier: Modifier, onPlace: (Tab, LayoutCoordinates) -> Unit) {
    val beside = browser.pairs.beside
    LaunchedEffect(beside) { browser.wakeBeside() }
    var open by remember(pair) { mutableStateOf(false) }
    BoxWithConstraints(modifier) {
        val room = maxWidth - GRIP
        Row(Modifier.fillMaxSize()) {
            // They keep their views as they change places.
            for (tab in listOf(pair.left, pair.right)) {
                if (alone && tab !== browser.selected) continue
                if (!alone && tab === pair.right) PairGrip(pair, room.value, open) { open = it }
                key(tab) {
                    Column((if (tab === pair.left && !alone) Modifier.layout { it, limits ->
                        // Read here, so that a moving border only lays out anew.
                        val width = ((limits.maxWidth - GRIP.roundToPx()) * pair.share).roundToInt().coerceAtLeast(0)
                        val half = it.measure(limits.copy(minWidth = width, maxWidth = width))
                        layout(half.width, half.height) { half.place(0, 0) }
                    } else Modifier.weight(1f)).fillMaxHeight()) {
                        Half(browser, tab, !alone, skyPalette, Modifier.weight(1f).fillMaxWidth()) { onPlace(tab, it) }
                        if (bars && !alone) Foot(browser, tab)
                    }
                }
            }
        }
        if (alone) return@BoxWithConstraints
        val isLeft = browser.selected === pair.left
        if (browser.menu) Box(Modifier.fillMaxSize().clickable(null, null) { browser.menu = false })
        val button = TransformOrigin(.9f, 1f)
        // It may be wider than its site.
        AnimatedVisibility(browser.menu, Modifier.align(if (isLeft) Alignment.BottomStart else Alignment.BottomEnd).padding(bottom = if (bars) FOOT else 0.dp),
            fadeIn(tween(120)) + scaleIn(spring(.72f, 420f), .35f, button), fadeOut(tween(150)) + scaleOut(tween(190, easing = LEAVE), .5f, button)) {
            MenuCard(browser, Modifier.padding(8.dp))
        }
        if (open) Box(Modifier.fillMaxSize().clickable(null, null) { open = false })
        AnimatedVisibility(open, Modifier.align(Alignment.CenterStart).offset { IntOffset((room * pair.share + GRIP / 2 - 27.dp).roundToPx(), 0) },
            fadeIn(tween(120)) + scaleIn(spring(.72f, 420f), .5f), fadeOut(tween(140)) + scaleOut(tween(160, easing = LEAVE), .6f)) {
            val palette = LocalPalette.current
            val shape = RoundedCornerShape(22.dp)
            Column(Modifier.padding(4.dp).shadow(8.dp, shape).clip(shape).background(palette.card).border(1.dp, palette.line, shape).padding(vertical = 4.dp)) {
                IconButton(Icons.swap, stringResource(R.string.swap_places)) { open = false; browser.pairs.turn(pair) }
                IconButton(Icons.halves, stringResource(R.string.equal_halves)) { open = false; pair.share = .5f }
                IconButton(Icons.separate, stringResource(R.string.separate)) { open = false; browser.pairs.part(pair.left) }
            }
        }
    }
}

/** The page of a tab on a card. The one that is not selected gets selected with the first touch, which the page gets as well. */
@Composable
private fun Half(browser: Browser, tab: Tab, framed: Boolean, skyPalette: Palette, modifier: Modifier, onPlace: (LayoutCoordinates) -> Unit) {
    val palette = LocalPalette.current
    val isActive = tab === browser.selected
    // What WebKit shows before the page has anything.
    val blank = if (palette.dark) Color(0xFF1E1E1E) else Color.White
    DisposableEffect(tab) { onDispose { browser.carry.halves.remove(tab) } }
    Box(modifier.onGloballyPositioned { browser.carry.halves[tab] = it.boundsInWindow() }) {
        if (tab.url == null) CompositionLocalProvider(LocalPalette provides skyPalette) {
            StartPage(browser, tab.isPrivate, PaddingValues(), Modifier.fillMaxSize())
        } else {
            Box(Modifier.fillMaxSize().background(blank))
            AndroidView({ PageHost(it, browser, tab) }, Modifier.fillMaxSize().onGloballyPositioned(onPlace)) { it.show(tab.shownView) }
        }
        tab.problem?.let { ProblemCard(browser, it, siteOf(tab.url.orEmpty()), Modifier.fillMaxSize()) }
        // These know only the selected tab.
        if (!isActive && (tab.url == null || tab.problem != null)) Box(Modifier.fillMaxSize().clickable(null, null) { browser.select(tab) })
        // The page is no part of what Compose draws and cannot be clipped by it, so its corners are covered.
        if (framed) Spacer(Modifier.fillMaxSize().drawBehind {
            val corner = CornerRadius(CORNER.toPx())
            val corners = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(androidx.compose.ui.geometry.Rect(Offset.Zero, size))
                addRoundRect(RoundRect(0f, 0f, size.width, size.height, corner))
            }
            // The page has whole CSS pixels, so it can end a little before its view does.
            val right = ceil(size.width % density)
            val end = ceil(size.height % density)
            if (tab.url != null) {
                drawRect(palette.side, Offset(size.width - right, 0f), Size(right, size.height))
                drawRect(palette.side, Offset(0f, size.height - end), Size(size.width, end))
            }
            drawPath(corners, palette.side)
            val line = (if (isActive) 2.dp else 1.dp).toPx()
            drawRoundRect(if (isActive) palette.accent else palette.line, Offset(line / 2, line / 2), Size(size.width - line, size.height - line),
                CornerRadius(corner.x - line / 2), Stroke(line))
        })
    }
}

/** The address of the site below it: with its buttons for the selected one, and only the name for the other. */
@Composable
private fun Foot(browser: Browser, tab: Tab) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(22.dp)
    val site = tab.url?.let(::siteOf)
    val name = site ?: stringResource(R.string.search_hint)
    Box(Modifier.fillMaxWidth().height(FOOT).padding(top = 6.dp), Alignment.Center) {
        if (tab !== browser.selected) Box(Modifier.height(30.dp).clip(shape).background(palette.card).tap { browser.select(tab) }
            .padding(horizontal = 14.dp), Alignment.Center) { Label(site ?: stringResource(R.string.start_page), color = palette.text2, size = 13.sp) }
        else Row(Modifier.widthIn(max = 480.dp).fillMaxWidth().height(44.dp).clip(shape).background(palette.card).border(1.dp, palette.line, shape),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(Icons.back, stringResource(R.string.back), enabled = tab.url != null) { browser.back() }
            SiteButton(browser, tab)
            Box(Modifier.weight(1f).fillMaxHeight().tap { browser.editing = true }, Alignment.Center) {
                Label(name, color = if (site == null) palette.text2 else palette.text, align = TextAlign.Center)
            }
            IconButton(Icons.more, stringResource(R.string.menu)) { browser.menu = !browser.menu }
        }
    }
}

/** The border of two sites. It can be moved, and a tap shows what else can be done with them. */
@Composable
private fun PairGrip(pair: TabPair, room: Float, open: Boolean, onOpen: (Boolean) -> Unit) {
    val palette = LocalPalette.current
    val view = LocalView.current
    val density = LocalDensity.current
    var held by remember { mutableStateOf(false) }
    var place by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val size by animateFloatAsState(if (held) 1f else 0f, spring(.7f, 500f), label = "border")
    val name = stringResource(R.string.pair_border)
    val opens by rememberUpdatedState(open)
    val widest by rememberUpdatedState(room)
    Box(Modifier.width(GRIP).fillMaxHeight().onGloballyPositioned { place = it }.pointerInput(pair) {
        // Where the finger is in the window: the grip itself moves under it.
        fun x(change: PointerInputChange) = place?.takeIf { it.isAttached }?.localToWindow(change.position)?.x
        var from: Float? = null
        detectHorizontalDragGestures({ held = true; from = null; onOpen(false) }, { held = false }, { held = false }) { change, _ ->
            change.consume()
            val x = (x(change) ?: return@detectHorizontalDragGestures) / density.density
            val start = from ?: (pair.share * widest - x).also { from = it }
            val wanted = ((start + x) / widest).coerceIn(LEAST_SHARE, 1 - LEAST_SHARE)
            // It stays in the middle for a moment.
            val share = if (abs(wanted - .5f) < .02f) .5f else wanted
            if (share == .5f && pair.share != .5f) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            pair.share = share
        }
    }.clickable(null, null) { onOpen(!opens) }.semantics { contentDescription = name }, Alignment.Center) {
        Box(Modifier.requiredSize(5.dp + 3.dp * size, 48.dp + 16.dp * size).clip(RoundedCornerShape(50)).background(if (held || open) palette.accent else palette.text2))
    }
}
