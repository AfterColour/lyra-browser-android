package io.github.aftercolour.lyra.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.Marks
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.Selection
import kotlin.math.roundToInt

private val DROP = 22.dp
private val REACH = 48.dp

/** The handles at the ends of the selected text and its menu. The page is at [page], and ends for the menu at [end]. */
@Composable
fun SelectionMarks(browser: Browser, page: Rect, end: Float) {
    val selection = browser.selection
    val marks = selection.marks
    var held by remember { mutableStateOf(false) }
    if (marks != null && !marks.isField && (!selection.isMoving || held)) {
        Handle(selection, marks, true, page) { held = it }
        Handle(selection, marks, false, page) { held = it }
    } else if (marks == null) SideEffect { held = false }
    val menu = marks != null && !selection.isMoving && !held
    var last by remember { mutableStateOf<Marks?>(null) }
    if (menu) SideEffect { last = marks }
    AnimatedVisibility(menu, Modifier.fillMaxSize(), fadeIn(tween(120)) + scaleIn(spring(.8f, 500f), .92f), fadeOut(tween(90))) {
        val shown = (if (menu) marks else null) ?: last ?: return@AnimatedVisibility
        val actions = remember(shown) { selection.actions() }
        if (actions.isNotEmpty()) Menu(shown, actions, page, end)
    }
}

@Composable
private fun Menu(marks: Marks, actions: List<Pair<Int, () -> Unit>>, page: Rect, end: Float) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(50)
    val gap = with(LocalDensity.current) { 10.dp.roundToPx() }
    Box(Modifier.layout { measurable, limits ->
        val it = measurable.measure(limits.copy(minWidth = 0, minHeight = 0, maxWidth = (page.width.roundToInt() - 2 * gap).coerceIn(0, limits.maxWidth)))
        val top = page.top + marks.top * page.height
        val bottom = page.top + marks.bottom * page.height
        val below = bottom + gap + if (marks.isField) 0 else DROP.roundToPx()
        val y = when {
            top - gap - it.height >= page.top -> top - gap - it.height
            below + it.height + gap <= end -> below
            // The selection has the whole page.
            else -> (page.top + end - it.height) / 2
        }
        val x = (page.left + marks.middle * page.width - it.width / 2f).coerceIn(page.left + gap, maxOf(page.left + gap, page.right - gap - it.width))
        layout(limits.maxWidth, limits.maxHeight) { it.place(x.roundToInt(), y.coerceIn(page.top + gap, maxOf(page.top + gap, end - gap - it.height)).roundToInt()) }
    }.shadow(10.dp, shape).clip(shape).background(palette.card).border(1.dp, palette.line, shape)) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp)) {
            for ((name, action) in actions) Box(Modifier.height(44.dp).tap(action = action).padding(horizontal = 11.dp), Alignment.Center) {
                Label(stringResource(name), size = 15.sp)
            }
        }
    }
}

/** Dragged, it moves its end of the selection. */
@Composable
private fun Handle(selection: Selection, marks: Marks, atStart: Boolean, page: Rect, onHold: (Boolean) -> Unit) {
    val now by rememberUpdatedState(marks)
    val (x, y) = if (atStart) marks.start else marks.end
    val isSeen = x > -.02f && x < 1.02f && y > 0f && y <= 1.01f
    val name = stringResource(if (atStart) R.string.selection_start else R.string.selection_end)
    val color = LocalPalette.current.accent
    var place by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val area by rememberUpdatedState(page)
    // It stays while it is dragged out of the page, or the touch would end.
    Box(Modifier.offset {
        val room = (REACH - DROP).roundToPx()
        val left = page.left + x * page.width - if (atStart) DROP.toPx() + room / 2 else room / 2f
        IntOffset(left.roundToInt(), (page.top + y * page.height).roundToInt())
    }.size(REACH).onGloballyPositioned { place = it }.pointerInput(atStart) {
        fun inWindow(at: Offset) = place?.takeIf { it.isAttached }?.localToWindow(at)
        var from: Offset? = null
        fun finish() { from = null; onHold(false); selection.release() }
        detectDragGestures({ at ->
            onHold(true)
            selection.grab(atStart)
            // From the middle of the line, wherever the finger is on the handle.
            val (ex, ey) = if (atStart) now.start else now.end
            inWindow(at)?.let { from = Offset(ex * area.width, (ey - now.line / 2) * area.height) - it }
        }, ::finish, ::finish) { change, _ ->
            change.consume()
            val to = (inWindow(change.position) ?: return@detectDragGestures) + (from ?: return@detectDragGestures)
            selection.drag(to.x / area.width, to.y / area.height)
        }
    }.semantics { contentDescription = name }, Alignment.TopCenter) {
        val round = DROP / 2
        if (isSeen) Box(Modifier.size(DROP).clip(if (atStart) RoundedCornerShape(round, 0.dp, round, round) else RoundedCornerShape(0.dp, round, round, round)).background(color))
    }
}
