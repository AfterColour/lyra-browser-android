package io.github.aftercolour.lyra.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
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
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.GONE_SHARE
import io.github.aftercolour.lyra.LEAST_SHARE
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.Tab
import io.github.aftercolour.lyra.TabPair
import io.github.aftercolour.lyra.siteOf
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

private val GRIP = 16.dp
/** The room below the sites for their addresses. */
private val FOOT = 50.dp
private val CORNER = 16.dp
/** Of the card that a finger carries over the pages. */
internal val CARRIED_WIDTH = 132.dp
internal val CARRIED_HEIGHT = 164.dp

/** Brings the two of the pair to where they belong, whenever nobody holds the border. */
@Composable
private fun Moves(browser: Browser, pair: TabPair, alone: Boolean) {
    LaunchedEffect(pair, pair.share, pair.held, pair.leaving, alone) {
        if (pair.held) return@LaunchedEffect
        val leaving = pair.leaving
        val end = if (leaving == null) pair.share else if (leaving === pair.left) 0f else 1f
        val together = if (leaving == null) 1f else 0f
        if (alone) {
            pair.spread = end
            pair.joined = together
            pair.arrived = 1f
            pair.arriving = null
            pair.veil = 0f
            return@LaunchedEffect browser.pairs.finish(pair)
        }
        val speed = pair.speed
        pair.speed = 0f
        coroutineScope {
            // What goes away does not swing.
            launch { animate(pair.spread, end, speed, if (leaving == null) spring(.8f, 300f, .0005f) else spring(1f, 340f, .001f)) { value, _ -> pair.spread = value } }
            launch { animate(pair.joined, together, 0f, spring(1f, 340f, .002f)) { value, _ -> pair.joined = value } }
            if (pair.veil > 0f && pair.veiled != null) launch {
                val shown = pair.veiled.shownView?.takeIf { pair.veiled.url != null }
                val before = shown?.shownFrameCount
                withTimeoutOrNull(1200) { while (pair.arrived < .75f || shown != null && (shown.shownFrameId == 0L || shown.shownFrameCount == before)) withFrameNanos {} }
                // The window opens for the page a little later than that.
                delay(120)
                animate(pair.veil, 0f, 0f, tween(240)) { value, _ -> pair.veil = value }
            }
            if (pair.arriving != null) launch {
                animate(pair.arrived, 1f, 0f, spring(.8f, 260f, .001f)) { value, _ -> pair.arrived = value }
                pair.arriving = null
            }
        }
        browser.pairs.finish(pair)
    }
    LaunchedEffect(pair, pair.left) {
        if (pair.crossing > 0f) animate(pair.crossing, 0f, 0f, spring(.86f, 240f, .001f)) { value, _ -> pair.crossing = value }
    }
}

/**
 * The pages of a wide screen: two sites side by side, or the selected one if it has no [pair], or is [alone], as with a video in full screen.
 * A page that moved to another view would leave that, and be black for a moment, so it keeps its view here. The [skyPalette] is for a start
 * page, and [onPlace] hears where the page of a tab lies. One that pushes the other away is laid out no wider than [widest].
 */
@Composable
fun PairView(browser: Browser, pair: TabPair?, bars: Boolean, alone: Boolean, widest: Dp, skyPalette: Palette, modifier: Modifier, onPlace: (Tab, LayoutCoordinates) -> Unit) {
    val beside = browser.pairs.beside
    LaunchedEffect(beside) { browser.wakeBeside() }
    var open by remember(pair) { mutableStateOf(false) }
    val view = LocalView.current
    if (pair != null) {
        Moves(browser, pair, alone)
        DisposableEffect(pair) { onDispose { view.post { browser.pairs.finish(pair) } } }
    }
    val solo = pair == null || alone
    val tabs = if (pair == null || alone) listOfNotNull(browser.selected) else listOf(pair.left, pair.right)
    var origin by remember { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(modifier.onGloballyPositioned { origin = it.boundsInWindow().topLeft }) {
        val room = maxWidth - GRIP
        Layout({
            // They keep their views as they change places.
            for (tab in tabs) key(tab) {
                Column {
                    Half(browser, pair, tab, !solo, widest, skyPalette, Modifier.weight(1f).fillMaxWidth()) { onPlace(tab, it) }
                    if (bars && pair != null && !alone) Foot(browser, tab, pair)
                }
            }
            if (pair != null && !alone) PairGrip(browser, pair, room.value, open) { open = it }
        }, Modifier.fillMaxSize()) { parts, limits ->
            // All that moves is read here, so that nothing is composed anew for it.
            val width = limits.maxWidth
            val height = limits.maxHeight
            if (pair == null || alone) {
                val page = parts.first().measure(Constraints.fixed(width, height))
                return@Layout layout(width, height) { page.placeWithLayer(0, 0) }
            }
            val gap = (GRIP.toPx() * pair.joined.coerceIn(0f, 1f)).roundToInt()
            val free = width - gap
            val left = (free * pair.spread).roundToInt().coerceIn(0, free)
            val rest = width - GRIP.roundToPx()
            fun card(tab: Tab, own: Int): Pair<Int, Placeable> {
                // One that comes has its size from the start. One that is pushed away gets smaller as a whole, and its page is not laid out for that.
                val laid = if (tab === pair.arriving) (rest * if (tab === pair.left) pair.share else 1 - pair.share).roundToInt() else maxOf(own, (rest * LEAST_SHARE).roundToInt())
                return own to parts[if (tab === pair.left) 0 else 1].measure(Constraints.fixed(laid.coerceAtLeast(1), height))
            }
            val first = card(pair.left, left)
            val second = card(pair.right, free - left)
            val grip = parts[2].measure(Constraints.fixed(GRIP.roundToPx(), height))
            layout(width, height) {
                fun put(tab: Tab, card: Pair<Int, Placeable>, x: Float) {
                    val (own, page) = card
                    var scale = if (page.width > own) own.toFloat() / page.width else 1f
                    var middle = Offset(x + own / 2f, height / 2f)
                    if (tab === pair.arriving) {
                        val way = pair.arrived
                        val from = pair.from?.let { it - origin - Offset(0f, (CARRIED_HEIGHT / 2 + 10.dp).toPx()) }
                        val end = Offset(if (tab === pair.left) page.width / 2f else width - page.width / 2f, height / 2f)
                        val small = if (from == null) .7f else CARRIED_WIDTH.toPx() / page.width
                        middle = lerp(from ?: Offset(if (tab === pair.left) -page.width * .4f else width + page.width * .4f, height / 2f), end, way)
                        scale = small + (1 - small) * way
                    }
                    page.placeWithLayer((middle.x - page.width / 2f).roundToInt(), (middle.y - height / 2f).roundToInt(), if (tab === browser.selected || tab === pair.arriving) 1f else 0f) {
                        scaleX = scale
                        scaleY = scale
                    }
                }
                val turn = pair.crossing
                put(pair.left, first, (second.first + gap) * turn)
                put(pair.right, second, (left + gap) * (1 - turn))
                grip.placeWithLayer(left + (gap - grip.width) / 2, 0, 2f) { alpha = (pair.joined * (1 - turn)).coerceIn(0f, 1f) }
            }
        }
        if (pair == null || alone) return@BoxWithConstraints
        val isLeft = browser.selected === pair.left
        if (browser.menu) Box(Modifier.fillMaxSize().clickable(null, null) { browser.menu = false })
        val button = TransformOrigin(.9f, 1f)
        // It may be wider than its site.
        AnimatedVisibility(browser.menu, Modifier.align(if (isLeft) Alignment.BottomStart else Alignment.BottomEnd).padding(bottom = if (bars) FOOT else 0.dp),
            fadeIn(tween(120)) + scaleIn(spring(.72f, 420f), .35f, button), fadeOut(tween(150)) + scaleOut(tween(190, easing = LEAVE), .5f, button)) {
            MenuCard(browser, Modifier.padding(8.dp))
        }
        if (open) Box(Modifier.fillMaxSize().clickable(null, null) { open = false })
        AnimatedVisibility(open, Modifier.align(Alignment.CenterStart).offset { IntOffset((room * pair.spread + GRIP / 2 - 27.dp).roundToPx(), 0) },
            fadeIn(tween(120)) + scaleIn(spring(.72f, 420f), .5f), fadeOut(tween(140)) + scaleOut(tween(160, easing = LEAVE), .6f)) {
            val palette = LocalPalette.current
            val shape = RoundedCornerShape(22.dp)
            Column(Modifier.padding(4.dp).shadow(8.dp, shape).clip(shape).background(palette.card).border(1.dp, palette.line, shape).padding(vertical = 4.dp)) {
                IconButton(Icons.swap, stringResource(R.string.swap_places)) { open = false; browser.pairs.turn(pair) }
                IconButton(Icons.halves, stringResource(R.string.equal_halves)) { open = false; pair.share = .5f }
                IconButton(Icons.separate, stringResource(R.string.separate)) { open = false; browser.pairs.beside?.let { browser.pairs.leave(it) } }
            }
        }
    }
}

/** The page of a tab on a card. The one that is not selected gets selected with the first touch, which the page gets as well. */
@Composable
private fun Half(browser: Browser, pair: TabPair?, tab: Tab, framed: Boolean, widest: Dp, skyPalette: Palette, modifier: Modifier, onPlace: (LayoutCoordinates) -> Unit) {
    val palette = LocalPalette.current
    val isActive = tab === browser.selected
    // What WebKit shows before the page has anything.
    val usual = if (palette.dark) Color(0xFF1E1E1E) else Color.White
    // A page that gets larger fills its room a little later, and has its own color there until then.
    val blank = tab.ground?.let(::Color) ?: usual
    DisposableEffect(tab) { onDispose { browser.carry.halves.remove(tab) } }
    Box(modifier.onGloballyPositioned { browser.carry.halves[tab] = it.boundsInWindow() }) {
        if (tab.url == null) CompositionLocalProvider(LocalPalette provides skyPalette) {
            StartPage(browser, tab.isPrivate, PaddingValues(), Modifier.fillMaxSize())
        } else {
            Box(Modifier.fillMaxSize().background(blank))
            // A page next to one that is pushed away has more room for a moment than it will have alone, and a slow one would still show itself
            // that wide later. It fills the largest half in any case.
            AndroidView({ PageHost(it, browser, tab) }, Modifier.fillMaxSize().layout { it, limits ->
                val share = if (pair == null) 1f else if (tab === pair.left) pair.spread else 1 - pair.spread
                val most = maxOf(widest.toPx(), limits.maxWidth * minOf(1f, (1 - LEAST_SHARE) / share.coerceAtLeast(LEAST_SHARE)))
                val width = if (framed) minOf(limits.maxWidth, most.roundToInt()) else limits.maxWidth
                val page = it.measure(Constraints.fixed(width, limits.maxHeight))
                layout(limits.maxWidth, limits.maxHeight) { page.place(0, 0) }
            }.onGloballyPositioned(onPlace)) {
                it.show(tab.shownView)
                tab.shownView?.setPendingAreaColor(tab.ground)
            }
        }
        tab.problem?.let { ProblemCard(browser, it, siteOf(tab.url.orEmpty()), Modifier.fillMaxSize()) }
        // These know only the selected tab.
        if (!isActive && (tab.url == null || tab.problem != null)) Box(Modifier.fillMaxSize().clickable(null, null) { browser.select(tab) })
        if (framed && pair != null) Cover(browser, pair, tab)
        // The page is no part of what Compose draws and cannot be clipped by it, so its corners are covered.
        if (framed && pair != null) Spacer(Modifier.fillMaxSize().drawBehind {
            val together = pair.joined.coerceIn(0f, 1f)
            val corner = CornerRadius(CORNER.toPx() * together)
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
            if (together > 0f) drawRoundRect((if (isActive) palette.accent else palette.line).run { copy(alpha = alpha * together) }, Offset(line / 2, line / 2), Size(size.width - line, size.height - line),
                CornerRadius((corner.x - line / 2).coerceAtLeast(0f)), Stroke(line))
        })
    }
}

/** The icon of the site on its card, in place of a page that has no room. It tells when the site is about to go. */
@Composable
private fun Cover(browser: Browser, pair: TabPair, tab: Tab) {
    val seen by remember(pair, tab) { derivedStateOf { pair.cover(tab) > 0f } }
    if (!seen) return
    val palette = LocalPalette.current
    val goes by remember(pair, tab) { derivedStateOf { pair.doomed === tab } }
    val going by animateFloatAsState(if (goes) 1f else 0f, spring(.55f, 420f), label = "going")
    val picture = tab.thumbnail?.takeIf { tab === pair.veiled && pair.veil > 0f }?.let { remember(it) { it.asImageBitmap() } }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = pair.cover(tab) }.background(palette.card), Alignment.Center) {
        Box(Modifier.graphicsLayer {
            // The card gets small, and its icon should not.
            val size = if (tab === pair.arriving) 1f else (pair.partOf(tab) / LEAST_SHARE).coerceIn(.2f, 1f)
            val scale = (1f + .25f * going) / size.coerceAtLeast(.45f)
            scaleX = scale
            scaleY = scale
        }, Alignment.Center) {
            val url = tab.url
            Box(Modifier.graphicsLayer { alpha = (1 - going).coerceIn(0f, 1f) }) { if (url == null) Glyph(Icons.home, 48.dp, palette.text2) else SiteIcon(browser, url, nameOf(tab), 56) }
            Box(Modifier.graphicsLayer { alpha = going.coerceIn(0f, 1f) }.size(56.dp).clip(RoundedCornerShape(50)).background(palette.accent), Alignment.Center) {
                Glyph(if (browser.settings.pushCloses || url == null || pair.leaving === tab && pair.closes) Icons.close else Icons.separate, 26.dp, palette.card)
            }
        }
        // The page as it was last seen, which the page itself takes the place of.
        if (picture != null) Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = (pair.arrived * 3 - .5f).coerceIn(0f, 1f) }) {
            tab.ground?.let { drawRect(Color(it)) }
            clipRect {
                val scale = size.width / picture.width
                drawImage(picture, dstSize = IntSize(size.width.roundToInt(), (picture.height * scale).roundToInt()), filterQuality = FilterQuality.Medium)
            }
        }
    }
}

/** The address of the site below it: with its buttons for the selected one, and only the name for the other. */
@Composable
private fun Foot(browser: Browser, tab: Tab, pair: TabPair) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(22.dp)
    val site = tab.url?.let(::siteOf)
    val name = site ?: stringResource(R.string.search_hint)
    Box(Modifier.fillMaxWidth().layout { it, limits ->
        val foot = it.measure(limits)
        // Its room comes and goes with it.
        layout(foot.width, (foot.height * pair.joined.coerceIn(0f, 1f)).roundToInt()) { foot.placeWithLayer(0, 0) { alpha = pair.joined.coerceIn(0f, 1f) } }
    }.height(FOOT).padding(top = 6.dp), Alignment.Center) {
        if (tab !== browser.selected) Box(Modifier.height(30.dp).clip(shape).background(palette.card).tap { browser.select(tab) }
            .padding(horizontal = 14.dp), Alignment.Center) { Label(site ?: stringResource(R.string.start_page), color = palette.text2, size = 13.sp) }
        else Row(Modifier.widthIn(max = 480.dp).fillMaxWidth().height(44.dp).clip(shape).background(palette.card).border(1.dp, palette.line, shape),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(Icons.back, stringResource(R.string.back), enabled = tab.url != null) { browser.back() }
            VpnMark(browser)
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
private fun PairGrip(browser: Browser, pair: TabPair, room: Float, open: Boolean, onOpen: (Boolean) -> Unit) {
    val palette = LocalPalette.current
    val view = LocalView.current
    val density = LocalDensity.current
    val held = pair.held
    var place by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val size by animateFloatAsState(if (held) 1f else 0f, spring(.7f, 500f), label = "border")
    val name = stringResource(R.string.pair_border)
    val opens by rememberUpdatedState(open)
    val widest by rememberUpdatedState(room)
    Box(Modifier.width(GRIP).fillMaxHeight().onGloballyPositioned { place = it }.pointerInput(pair) {
        // Where the finger is in the window: the grip itself moves under it.
        fun x(change: PointerInputChange) = place?.takeIf { it.isAttached }?.localToWindow(change.position)?.x
        var from: Float? = null
        val speed = VelocityTracker()
        var doomed: Tab? = null
        fun release() {
            if (!pair.held) return
            pair.speed = speed.calculateVelocity().x / density.density / widest
            // Thrown, it goes on for a while.
            val to = pair.spread + pair.speed * .1f
            val gone = if (to < GONE_SHARE) pair.left else if (to > 1 - GONE_SHARE) pair.right else null
            // One that comes back gets the room that it had.
            if (gone == null) pair.share = pair.spread.coerceIn(LEAST_SHARE, 1 - LEAST_SHARE)
            pair.held = false
            gone?.let(browser.pairs::pushOff)
        }
        detectHorizontalDragGestures({
            pair.held = pair.leaving == null
            from = null
            doomed = null
            speed.resetTracking()
            for (tab in listOf(pair.left, pair.right)) if (tab.ground == null) browser.updateThumbnail(tab)
            onOpen(false)
        }, ::release, { pair.share = pair.spread.coerceIn(LEAST_SHARE, 1 - LEAST_SHARE); pair.held = false }) { change, _ ->
            change.consume()
            if (!pair.held) return@detectHorizontalDragGestures
            val x = (x(change) ?: return@detectHorizontalDragGestures) / density.density
            speed.addPosition(change.uptimeMillis, Offset(x * density.density, 0f))
            val start = from ?: (pair.spread * widest - x).also { from = it }
            val wanted = ((start + x) / widest).coerceIn(.02f, .98f)
            // It stays in the middle for a moment.
            val share = if (abs(wanted - .5f) < .02f) .5f else wanted
            if (share == .5f && pair.spread != .5f) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            pair.spread = share
            if (pair.doomed !== doomed) {
                doomed = pair.doomed
                view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            }
        }
    }.clickable(null, null) { onOpen(!opens) }.semantics { contentDescription = name }, Alignment.Center) {
        Box(Modifier.requiredSize(5.dp + 3.dp * size, 48.dp + 16.dp * size).clip(RoundedCornerShape(50)).background(if (held || open) palette.accent else palette.text2))
    }
}
