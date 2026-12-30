package io.github.aftercolour.lyra.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.aftercolour.lyra.*
import io.github.aftercolour.lyra.R
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** The height of a cell. The space between two widgets is a part of their cells. */
private val ROW = 52.dp
private val GAP = 5.dp
/** The space above and below all widgets. */
val START_MARGIN = 24.dp

fun heightOf(widgets: List<Placed>) = ROW * widgets.rows

/** The widgets in their places. */
@Composable
fun WidgetGrid(widgets: List<Placed>, modifier: Modifier, content: @Composable (Placed) -> Unit) =
    BoxWithConstraints(modifier.widthIn(max = 470.dp).fillMaxWidth().height(ROW * widgets.rows)) {
        val cell = maxWidth / GRID_COLUMNS
        for (item in widgets) key(item.widget) {
            Box(Modifier.offset(cell * item.x, ROW * item.y).size(cell * item.width, ROW * item.height).padding(GAP)) { content(item) }
        }
    }

/** What the user does with the widgets while [Browser.arranging]. */
class Arranger(private val settings: Settings) {
    /** The one whose settings are shown. */
    var chosen by mutableStateOf<Widget?>(null)
    /** The one under the finger, as it was before. */
    var held by mutableStateOf<Placed?>(null)
        private set
    var resizing by mutableStateOf(false)
        private set
    /** How far the finger has taken it, in pixels. */
    var way by mutableStateOf(Offset.Zero)
        private set
    /** Where the finger is in the window, null until it moves. */
    var fingerY: Float? = null
    private var before = emptyList<Placed>()
    private var moved by mutableStateOf<List<Placed>?>(null)
    val widgets get() = moved ?: settings.widgets

    fun take(item: Placed, resize: Boolean) {
        before = settings.widgets
        held = item
        resizing = resize
        way = Offset.Zero
        fingerY = null
    }

    /** True when the widget goes to another cell. */
    fun move(by: Offset, cell: Size): Boolean {
        val item = held ?: return false
        way += by
        val right = (way.x / cell.width).roundToInt()
        val down = (way.y / cell.height).roundToInt()
        // It grows only as far as the grid goes from where it is.
        val next = if (resizing) item.copy(width = (item.width + right).coerceAtMost(GRID_COLUMNS - item.x), height = item.height + down)
            else item.copy(x = item.x + right, y = item.y + down)
        val list = before.with(next)
        if (list == widgets) return false
        moved = list
        return true
    }

    fun drop() {
        moved?.let { settings.widgets = it }
        moved = null
        held = null
    }
}

/** Goes a little beyond its end and comes back to it. */
private fun pop(at: Float): Float = (at.coerceIn(0f, 1f) - 1).let { 1 + 2.7f * it * it * it + 1.7f * it * it }

/** What goes through the grid from a widget that was put down there. */
private class Wave {
    val way = Animatable(1f)
    var from = Offset.Zero

    suspend fun start(at: Offset) {
        from = at
        way.snapTo(0f)
        way.animateTo(1f, tween(620, easing = LinearOutSlowInEasing))
    }

    /** From 0 to 1, how much of it is at [place] now. It goes as far as [reach]. */
    fun at(place: Offset, reach: Float): Float {
        if (way.value >= 1f) return 0f
        val away = abs((place - from).getDistance() - way.value * reach) / (reach * .22f)
        return if (away >= 1) 0f else (1 - away) * (1 - way.value)
    }
}

/** The same widgets with the cells behind them, to drag and to resize. The [panel] covers the end of the page.
 *  [mode] goes from 0, where they look as they always do, to 1. */
@Composable
fun ArrangedWidgets(browser: Browser, arranger: Arranger, scroll: ScrollState, panel: Dp, mode: () -> Float, page: () -> LayoutCoordinates?) {
    val palette = LocalPalette.current
    val density = LocalDensity.current
    val view = LocalView.current
    val window = view.rootView.height
    val widgets = arranger.widgets
    val insets = WindowInsets.safeDrawing
    val wave = remember { Wave() }
    val scope = rememberCoroutineScope()
    // Those that are added later come in one by one, the others are here already.
    val begun = remember { booleanArrayOf(false) }
    LaunchedEffect(Unit) { begun[0] = true }
    LaunchedEffect(arranger.chosen, panel) {
        // Its settings must not cover the widget that they change.
        val item = widgets.find { it.widget == arranger.chosen } ?: return@LaunchedEffect
        val end = with(density) { insets.getTop(this) + (START_MARGIN + ROW * item.bottom + panel).roundToPx() + insets.getBottom(this) }
        if (end - scroll.viewportSize > scroll.value) scroll.animateScrollTo(end - scroll.viewportSize)
    }
    val rows by animateFloatAsState(widgets.rows.toFloat(), label = "rows")
    BoxWithConstraints(Modifier.widthIn(max = 470.dp).fillMaxWidth().layout { measurable, limits ->
        // The free rows at the end come and go with the cells.
        val height = (ROW.toPx() * (rows + 4 * mode())).roundToInt()
        val placeable = measurable.measure(limits.copy(minHeight = height, maxHeight = height))
        layout(placeable.width, height) { placeable.place(0, 0) }
    }.drawBehind {
        val cell = Size(size.width / GRID_COLUMNS, ROW.toPx())
        val gap = GAP.toPx()
        val shown = mode()
        for (y in 0 until ceil(size.height / cell.height).toInt()) for (x in 0 until GRID_COLUMNS) {
            // The cells grow out of their middles, from the top of the page to its end.
            val grown = (shown * 1.8f - y * .05f).coerceIn(0f, 1f)
            val middle = Offset((x + .5f) * cell.width, (y + .5f) * cell.height)
            val lit = wave.at(middle, size.width)
            val whole = Size(cell.width - 2 * gap, cell.height - 2 * gap) * (.5f + .5f * grown)
            drawRoundRect((if (lit > 0) lerp(palette.text, palette.accent, lit.coerceAtMost(1f)) else palette.text).copy(alpha = (.07f + .5f * lit) * grown),
                middle - Offset(whole.width / 2, whole.height / 2), whole, CornerRadius(10.dp.toPx()))
        }
    }) {
        val cell = maxWidth / GRID_COLUMNS
        val cellSize by rememberUpdatedState(with(density) { Size(cell.toPx(), ROW.toPx()) })
        LaunchedEffect(arranger.held != null) {
            // At the ends of the screen, the page goes on under the finger.
            val step = with(density) { 7.dp.toPx() }
            while (arranger.held != null) {
                withFrameNanos {}
                val at = arranger.fingerY ?: continue
                val by = if (at < window * .12f) -step else if (at > window * .82f) step else continue
                val done = scroll.scrollBy(by)
                if (done != 0f) arranger.move(Offset(0f, done), cellSize)
            }
        }
        // Always in the same order: one that changes its place among them loses the finger that holds it.
        for (item in widgets.sortedBy { it.widget }) key(item.widget) {
            val start = arranger.held?.takeIf { it.widget == item.widget }
            val now by rememberUpdatedState(item)
            // Makes room for the others with a little swing.
            val glide = spring<Dp>(.68f, 380f)
            val x by animateDpAsState(cell * item.x, glide, label = "x")
            val y by animateDpAsState(ROW * item.y, glide, label = "y")
            val width by animateDpAsState(cell * item.width, glide, label = "width")
            val height by animateDpAsState(ROW * item.height, glide, label = "height")
            val moving = start?.takeIf { !arranger.resizing }
            val sizing = start?.takeIf { arranger.resizing }
            // What is left of the way from the finger to its cells once it is let go.
            val rest = remember { Animatable(DpOffset.Zero, DpOffset.VectorConverter) }
            val restSize = remember { Animatable(DpOffset.Zero, DpOffset.VectorConverter) }
            val wayX = with(density) { arranger.way.x.toDp() }
            val wayY = with(density) { arranger.way.y.toDp() }
            val left = if (moving != null) cell * moving.x + wayX else x + rest.value.x
            val top = if (moving != null) ROW * moving.y + wayY else y + rest.value.y
            val wide = (if (sizing != null) cell * sizing.width + wayX else width + restSize.value.x).coerceAtLeast(cell)
            val high = (if (sizing != null) ROW * sizing.height + wayY else height + restSize.value.y).coerceAtLeast(ROW)
            val lift by animateFloatAsState(if (moving != null) 1f else 0f, spring(if (moving != null) .5f else .38f, 520f), label = "lift")
            val grip by animateFloatAsState(if (start != null) 1f else 0f, label = "grip")
            // It leans to where it is taken, as far as it is behind the finger.
            val behind by animateFloatAsState(if (moving != null) arranger.way.x else 0f, spring(1f, 260f), label = "behind")
            val here = remember { Animatable(if (begun[0]) 0f else 1f) }
            LaunchedEffect(Unit) { here.animateTo(1f, spring(.6f, 420f)) }
            val chosen = arranger.chosen == item.widget
            val mark by animateFloatAsState(if (chosen || start != null) 1f else 0f, label = "mark")
            val name = stringResource(item.widget.title)
            // The widget and its handle.
            val places = remember { arrayOfNulls<LayoutCoordinates>(2) }

            val letGo by rememberUpdatedState {
                val offset = DpOffset(left - x, top - y)
                val size = DpOffset(wide - width, high - height)
                val middle = with(density) { Offset((cell * now.x + cell * now.width / 2).toPx(), (ROW * now.y + ROW * now.height / 2).toPx()) }
                if (arranger.held != null) {
                    // Before the next frame, so that it starts from under the finger.
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { rest.snapTo(offset); rest.animateTo(DpOffset.Zero, spring(.62f, 420f)) }
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { restSize.snapTo(size); restSize.animateTo(DpOffset.Zero, spring(.62f, 420f)) }
                    scope.launch { wave.start(middle) }
                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                }
                arranger.drop()
            }

            fun Modifier.drag(resize: Boolean): Modifier {
                val index = if (resize) 1 else 0
                return onGloballyPositioned { places[index] = it }.pointerInput(arranger, resize) {
                    detectDragGestures(onDragStart = {
                        view.performHapticFeedback(HapticFeedbackConstants.GESTURE_START)
                        arranger.take(now, resize)
                    }, onDragEnd = { letGo() }, onDragCancel = { letGo() }) { change, amount ->
                        change.consume()
                        places[index]?.takeIf { it.isAttached }?.let { arranger.fingerY = it.localToRoot(change.position).y }
                        if (arranger.move(amount, cellSize)) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                }
            }

            // Where it will lie. It is always there: the widget after it would be made anew when it comes, and lose the finger.
            Box(Modifier.offset(x, y).size(width, height).padding(GAP).graphicsLayer { alpha = grip }
                .background(palette.accent.copy(alpha = .2f), RoundedCornerShape(browser.settings.glassCorner.dp))
                .border(1.5.dp, palette.accent.copy(alpha = .7f), RoundedCornerShape(browser.settings.glassCorner.dp)))
            Box(Modifier.zIndex(if (grip > 0) 1f else 0f).offset(left, top).size(wide, high).graphicsLayer {
                // The wave pushes the others away for a moment.
                val middle = Offset(left.toPx() + size.width / 2, top.toPx() + size.height / 2)
                val push = if (start != null) 0f else wave.at(middle, maxWidth.toPx())
                val from = middle - wave.from
                val far = from.getDistance()
                if (push > 0 && far > 1) {
                    translationX = from.x / far * push * 9.dp.toPx()
                    translationY = from.y / far * push * 9.dp.toPx()
                }
                val scale = (1 - .03f * mode() + .06f * lift) * (.6f + .4f * here.value)
                scaleX = scale
                scaleY = scale
                rotationZ = if (moving != null) ((arranger.way.x - behind) / cellSize.width * 5).coerceIn(-5f, 5f) else 0f
                alpha = here.value.coerceIn(0f, 1f)
            }) {
                Box(Modifier.matchParentSize().padding(GAP)) { WidgetView(browser, item, page, always = true) }
                // It takes all touches, so the widget itself does nothing now.
                Box(Modifier.matchParentSize().padding(2.dp).graphicsLayer { alpha = mode() }
                    .border((1 + mark).dp, lerp(palette.text2, palette.accent, mark), RoundedCornerShape(browser.settings.glassCorner.dp))
                    .drag(false).clickable(null, null) {
                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        arranger.chosen = if (chosen) null else item.widget
                    }
                    .clearAndSetSemantics { contentDescription = name })
                // One after the other, from the top of the page.
                val popped = Modifier.graphicsLayer {
                    val scale = pop(mode() * 1.9f - minOf(item.y, 12) * .07f)
                    scaleX = scale
                    scaleY = scale
                }
                Handle(Icons.close, stringResource(R.string.widget_remove), Modifier.align(Alignment.TopEnd).then(popped).clickable(null, null) {
                    if (here.targetValue == 0f) return@clickable
                    view.performHapticFeedback(HapticFeedbackConstants.GESTURE_END)
                    if (chosen) arranger.chosen = null
                    scope.launch {
                        try { here.animateTo(0f, tween(180, easing = LEAVE)) }
                        finally { browser.settings.widgets = browser.settings.widgets.without(item.widget) }
                    }
                }, false)
                // At the edge of the screen, the system would take the drag for its way back.
                Handle(Icons.resize, stringResource(R.string.widget_resize), Modifier.align(Alignment.BottomEnd).then(popped).systemGestureExclusion().drag(true), true)
            }
        }
    }
}

@Composable
private fun Handle(icon: ImageVector, name: String, modifier: Modifier, main: Boolean) {
    val palette = LocalPalette.current
    Box(modifier.size(36.dp).semantics { contentDescription = name }, Alignment.Center) {
        Box(Modifier.size(22.dp).shadow(3.dp, CircleShape).background(if (main) palette.accent else palette.card, CircleShape), Alignment.Center) {
            Glyph(icon, 14.dp, if (main) palette.onAccent else palette.text)
        }
    }
}

/** In place of the bar while the widgets are arranged: adds one, or sets up the chosen one. */
@Composable
fun ArrangePanel(browser: Browser, arranger: Arranger, modifier: Modifier, done: () -> Unit) {
    val palette = LocalPalette.current
    val settings = browser.settings
    val shape = RoundedCornerShape(26.dp)
    Column(modifier.padding(10.dp).widthIn(max = 560.dp).fillMaxWidth().shadow(10.dp, shape).clip(shape).background(palette.card)
        .border(1.dp, palette.line, shape).clickable(null, null) {}.padding(6.dp)) {
        AnimatedContent(arranger.chosen, transitionSpec = { fadeIn(tween(220, 60)) togetherWith fadeOut(tween(90)) using SizeTransform { _, _ -> spring(.85f, 420f) } },
            label = "chosen") { chosen -> Column { if (chosen != null) {
            Label(stringResource(chosen.title), Modifier.padding(start = 16.dp, top = 10.dp, bottom = 2.dp), weight = FontWeight.Medium, size = 16.sp)
            Column(Modifier.heightIn(max = 250.dp).verticalScroll(rememberScrollState())) {
                if (chosen == Widget.CLOCK) ClockSettings(settings)
                else {
                    if (chosen == Widget.WEATHER) SettingRow(stringResource(R.string.city), browser.weather.city?.name, Modifier.tap { browser.chooseWeatherCity() }) { Glyph(Icons.forward, 18.dp, palette.text2) }
                    if (chosen == Widget.FAVORITES || chosen == Widget.FREQUENT) TileSettings(settings)
                    CardSettings(settings)
                }
            }
        } else Label(stringResource(R.string.arrange_hint), Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), palette.text2, 13.sp,
            align = TextAlign.Center, lines = 4) } }
        Row(Modifier.fillMaxWidth().padding(6.dp), Arrangement.spacedBy(8.dp)) {
            val free = Widget.entries.filter { widget -> settings.widgets.none { it.widget == widget } }
            if (free.isNotEmpty()) TextButton(stringResource(R.string.add_widget), Modifier.weight(1f)) {
                browser.sheet = Sheet(browser.activity.getString(R.string.widgets), free.map { widget ->
                    widget.title to {
                        settings.widgets = settings.widgets.with(widget)
                        arranger.chosen = widget
                    }
                })
            }
            TextButton(stringResource(R.string.wallpaper), Modifier.weight(1.3f)) { browser.screen = Screen.START }
            TextButton(stringResource(R.string.done), Modifier.weight(1f), main = true, action = done)
        }
    }
}
