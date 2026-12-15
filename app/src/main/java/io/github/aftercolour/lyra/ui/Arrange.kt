package io.github.aftercolour.lyra.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.aftercolour.lyra.*
import io.github.aftercolour.lyra.R
import kotlin.math.roundToInt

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

/** The same widgets with the cells behind them, to drag and to resize. The [panel] covers the end of the page. */
@Composable
fun ArrangedWidgets(browser: Browser, arranger: Arranger, scroll: ScrollState, panel: Dp, page: () -> LayoutCoordinates?) {
    val palette = LocalPalette.current
    val density = LocalDensity.current
    val feedback = LocalHapticFeedback.current
    val window = LocalView.current.rootView.height
    val widgets = arranger.widgets
    val insets = WindowInsets.safeDrawing
    LaunchedEffect(arranger.chosen, panel) {
        // Its settings must not cover the widget that they change.
        val item = widgets.find { it.widget == arranger.chosen } ?: return@LaunchedEffect
        val end = with(density) { insets.getTop(this) + (START_MARGIN + ROW * item.bottom + panel).roundToPx() + insets.getBottom(this) }
        if (end - scroll.viewportSize > scroll.value) scroll.animateScrollTo(end - scroll.viewportSize)
    }
    BoxWithConstraints(Modifier.widthIn(max = 470.dp).fillMaxWidth().height(ROW * (widgets.rows + 4)).drawBehind {
        val cell = Size(size.width / GRID_COLUMNS, ROW.toPx())
        val gap = GAP.toPx()
        for (y in 0 until (size.height / cell.height).roundToInt()) for (x in 0 until GRID_COLUMNS)
            drawRoundRect(palette.text.copy(alpha = .07f), Offset(x * cell.width + gap, y * cell.height + gap),
                Size(cell.width - 2 * gap, cell.height - 2 * gap), CornerRadius(10.dp.toPx()))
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
        for (item in widgets) key(item.widget) {
            val start = arranger.held?.takeIf { it.widget == item.widget }
            val now by rememberUpdatedState(item)
            val x by animateDpAsState(cell * item.x, label = "x")
            val y by animateDpAsState(ROW * item.y, label = "y")
            val width by animateDpAsState(cell * item.width, label = "width")
            val height by animateDpAsState(ROW * item.height, label = "height")
            val wayX = with(density) { arranger.way.x.toDp() }
            val wayY = with(density) { arranger.way.y.toDp() }
            val moving = start?.takeIf { !arranger.resizing }
            val sizing = start?.takeIf { arranger.resizing }
            val chosen = arranger.chosen == item.widget
            val name = stringResource(item.widget.title)
            // The widget and its handle.
            val places = remember { arrayOfNulls<LayoutCoordinates>(2) }

            fun Modifier.drag(resize: Boolean): Modifier {
                val index = if (resize) 1 else 0
                return onGloballyPositioned { places[index] = it }.pointerInput(arranger, resize) {
                    detectDragGestures(onDragStart = {
                        feedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        arranger.take(now, resize)
                    }, onDragEnd = arranger::drop, onDragCancel = arranger::drop) { change, amount ->
                        change.consume()
                        places[index]?.takeIf { it.isAttached }?.let { arranger.fingerY = it.localToRoot(change.position).y }
                        if (arranger.move(amount, cellSize)) feedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                }
            }

            Box(Modifier.zIndex(if (start != null) 1f else 0f)
                .offset(if (moving != null) cell * moving.x + wayX else x, if (moving != null) ROW * moving.y + wayY else y)
                .size(if (sizing != null) (cell * sizing.width + wayX).coerceAtLeast(cell) else width,
                    if (sizing != null) (ROW * sizing.height + wayY).coerceAtLeast(ROW) else height)) {
                Box(Modifier.matchParentSize().padding(GAP)) { WidgetView(browser, item, page, always = true) }
                // It takes all touches, so the widget itself does nothing now.
                Box(Modifier.matchParentSize().padding(2.dp)
                    .border(if (chosen) 2.dp else 1.dp, if (chosen) palette.accent else palette.text2, RoundedCornerShape(browser.settings.glassCorner.dp))
                    .drag(false).clickable(null, null) { arranger.chosen = if (chosen) null else item.widget }
                    .clearAndSetSemantics { contentDescription = name })
                Handle(Icons.close, stringResource(R.string.widget_remove), Modifier.align(Alignment.TopEnd).clickable(null, null) {
                    browser.settings.widgets = browser.settings.widgets.without(item.widget)
                    if (chosen) arranger.chosen = null
                }, false)
                // At the edge of the screen, the system would take the drag for its way back.
                Handle(Icons.resize, stringResource(R.string.widget_resize), Modifier.align(Alignment.BottomEnd).systemGestureExclusion().drag(true), true)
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
fun ArrangePanel(browser: Browser, arranger: Arranger, modifier: Modifier) {
    val palette = LocalPalette.current
    val settings = browser.settings
    val shape = RoundedCornerShape(26.dp)
    val chosen = arranger.chosen
    Column(modifier.padding(10.dp).widthIn(max = 560.dp).fillMaxWidth().shadow(10.dp, shape).clip(shape).background(palette.card)
        .border(1.dp, palette.line, shape).clickable(null, null) {}.animateContentSize().padding(6.dp)) {
        if (chosen != null) {
            Label(stringResource(chosen.title), Modifier.padding(start = 16.dp, top = 10.dp, bottom = 2.dp), weight = FontWeight.Medium, size = 16.sp)
            Column(Modifier.heightIn(max = 250.dp).verticalScroll(rememberScrollState())) {
                if (chosen == Widget.CLOCK) ClockSettings(settings)
                else {
                    if (chosen == Widget.FAVORITES || chosen == Widget.FREQUENT) TileSettings(settings)
                    CardSettings(settings)
                }
            }
        } else Label(stringResource(R.string.arrange_hint), Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), palette.text2, 13.sp,
            align = TextAlign.Center, lines = 4)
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
            TextButton(stringResource(R.string.done), Modifier.weight(1f), main = true) { browser.arranging = false }
        }
    }
}
