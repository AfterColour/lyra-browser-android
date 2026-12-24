package io.github.aftercolour.lyra.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.view.HapticFeedbackConstants
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.Drags
import io.github.aftercolour.lyra.Tab
import kotlin.math.roundToInt

/** Opens when the finger rests here with something that it drags. */
@Composable
internal fun Modifier.hoverOpens(drags: Drags, key: Any, open: () -> Unit): Modifier {
    val now by rememberUpdatedState(open)
    val door = remember(key) { Drags.Door(Rect.Zero) { now() } }
    DisposableEffect(door) {
        drags.doors[key] = door
        // A place that comes for the same tab elsewhere has its own by then.
        onDispose { if (drags.doors[key] === door) drags.doors.remove(key) }
    }
    return onGloballyPositioned { door.place = it.boundsInWindow() }
}

/** Takes what is dragged over the window to the page at the finger, which [find] tells with its place. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Modifier.takesDrops(browser: Browser, find: (Offset) -> Pair<Tab, Rect>?): Modifier {
    val now by rememberUpdatedState(find)
    val drags = browser.drags
    val target = remember(browser) {
        object : DragAndDropTarget {
            private fun at(event: DragAndDropEvent) = event.toAndroidDragEvent().let { Offset(it.x, it.y) }
            override fun onMoved(event: DragAndDropEvent) {
                val at = at(event)
                val found = now(at)
                drags.over(event.toAndroidDragEvent(), at, found?.first, found?.second ?: Rect.Zero)
            }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val at = at(event)
                val found = now(at)
                return drags.drop(event.toAndroidDragEvent(), at, found?.first, found?.second ?: Rect.Zero)
            }
            override fun onExited(event: DragAndDropEvent) = drags.leave()
            override fun onEnded(event: DragAndDropEvent) = drags.ends(event.toAndroidDragEvent())
        }
    }
    return dragAndDropTarget({ drags.begins(it.toAndroidDragEvent()) }, target)
}

/** A frame around the field that takes what is dragged. */
@Composable
internal fun DropField(drags: Drags) {
    val field = drags.field ?: return
    if (field.width <= 0 || field.height <= 0) return
    val density = LocalDensity.current
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(8.dp)
    Box(Modifier.offset { IntOffset(field.left.roundToInt(), field.top.roundToInt()) }.size(with(density) { field.width.toDp() }, with(density) { field.height.toDp() })
        .background(palette.accent.copy(alpha = .14f), shape).border(2.dp, palette.accent, shape))
}

/** The half of the pages where the tab goes that the finger carries. */
@Composable
internal fun DropSide(drag: TabDrag, modifier: Modifier) {
    val side = drag.side
    val view = LocalView.current
    var last by remember { mutableStateOf(true) }
    var tab by remember { mutableStateOf<Tab?>(null) }
    if (side != null) SideEffect { last = side; tab = drag.tab }
    LaunchedEffect(side) { if (side != null) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK) }
    val shown by animateFloatAsState(if (side != null) 1f else 0f, tween(160), label = "shown")
    val isLeft = side ?: last
    val start by animateFloatAsState(if (isLeft) 0f else drag.share, spring(.85f, 500f), label = "start")
    val end by animateFloatAsState(if (isLeft) drag.share else 1f, spring(.85f, 500f), label = "end")
    if (shown == 0f) return
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(16.dp)
    Box(modifier) {
        Box(Modifier.layout { it, limits ->
            val gap = 4.dp.roundToPx()
            val left = (limits.maxWidth * start).roundToInt() + if (start > 0f) gap else 0
            val right = (limits.maxWidth * end).roundToInt() - if (end < 1f) gap else 0
            val box = it.measure(limits.copy(minWidth = (right - left).coerceAtLeast(0), maxWidth = (right - left).coerceAtLeast(0), minHeight = limits.maxHeight))
            layout(limits.maxWidth, limits.maxHeight) { box.place(left, 0) }
        }.graphicsLayer {
            alpha = shown
            scaleX = .96f + .04f * shown
            scaleY = .96f + .04f * shown
        }.clip(shape).background(palette.side.copy(alpha = .72f)).background(palette.accent.copy(alpha = .2f)).border(2.dp, palette.accent, shape), Alignment.Center) {}
    }
}

/** The tab under the finger that carries it: its name, which becomes a small page over the pages. It hangs from the finger and swings a little. */
@Composable
internal fun CarriedTab(browser: Browser) {
    val drag = browser.carry
    val tab = drag.tab.takeIf { drag.point != null }
    var last by remember { mutableStateOf<Tab?>(null) }
    if (tab != null) SideEffect { last = tab }
    val here = remember { Animatable(0f) }
    LaunchedEffect(tab != null) {
        if (tab != null) here.animateTo(1f, spring(.62f, 420f))
        else if (drag.flew) here.snapTo(0f)
        else here.animateTo(0f, tween(170, easing = LEAVE))
    }
    val shown = tab ?: last ?: return
    if (tab == null && (here.value == 0f || drag.flew)) return
    val large by animateFloatAsState(if (drag.side != null) 1f else 0f, spring(.72f, 380f), label = "large")
    val behind by animateFloatAsState(drag.end.x, spring(.6f, 220f), label = "behind")
    val palette = LocalPalette.current
    val density = LocalDensity.current
    val width = 190.dp + (CARRIED_WIDTH - 190.dp) * large
    val height = 48.dp + (CARRIED_HEIGHT - 48.dp) * large
    val shape = RoundedCornerShape(14.dp + 4.dp * large.coerceIn(0f, 1f))
    Box(Modifier.offset {
        // Above the finger, which would hide it.
        IntOffset((drag.end.x - width.toPx() / 2).roundToInt(), (drag.end.y - height.toPx() - 10.dp.toPx()).roundToInt())
    }.graphicsLayer {
        val size = .55f + .45f * here.value
        scaleX = size
        scaleY = size
        alpha = (here.value * 2).coerceIn(0f, 1f)
        rotationZ = ((drag.end.x - behind) / density.density * .07f).coerceIn(-9f, 9f)
        transformOrigin = TransformOrigin(.5f, 1f)
    }.size(width, height).shadow(14.dp, shape).clip(shape).background(palette.card).border(1.dp, palette.line, shape), Alignment.Center) {
        @Composable
        fun Sign(size: Int) = shown.url.let { if (it == null) Glyph(Icons.home, (size * .8f).dp, palette.text2) else SiteIcon(browser, it, nameOf(shown), size) }
        if (large < 1f) Row(Modifier.requiredWidth(190.dp).graphicsLayer { alpha = (1 - large * 2).coerceIn(0f, 1f) }.padding(horizontal = 12.dp), Arrangement.Center, Alignment.CenterVertically) {
            Sign(26)
            Label(nameOf(shown), Modifier.padding(start = 10.dp), size = 14.sp)
        }
        if (large > 0f) Column(Modifier.requiredWidth(CARRIED_WIDTH).graphicsLayer { alpha = (large * 2 - 1).coerceIn(0f, 1f) }.padding(horizontal = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Sign(56)
            Label(nameOf(shown), Modifier.padding(top = 12.dp), size = 13.sp)
        }
    }
}
