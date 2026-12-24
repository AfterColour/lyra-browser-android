package io.github.aftercolour.lyra.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.GROUP_COLORS
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.Tab
import io.github.aftercolour.lyra.TabGroup

private val ON_DARK = listOf(0xFF8AB4F8, 0xFFF28B82, 0xFFFDD663, 0xFF81C995, 0xFFFF8BCB, 0xFFD7AEFB, 0xFF78D9EC, 0xFFFCAD70, 0xFFDADCE0).map(::Color)
private val ON_LIGHT = listOf(0xFF1A73E8, 0xFFD93025, 0xFFE37400, 0xFF188038, 0xFFD01884, 0xFF9334E6, 0xFF007B83, 0xFFFA7B17, 0xFF5F6368).map(::Color)

fun Palette.group(color: Int) = (if (dark) ON_DARK else ON_LIGHT).let { it[color.coerceIn(it.indices)] }

/** A tab that the finger carries over the others, to put it into a group with one of them. */
class TabDrag(private val browser: Browser) {
    var tab by mutableStateOf<Tab?>(null)
        private set
    private var from = Offset.Zero
    private var at by mutableStateOf(Offset.Zero)
    private var moved by mutableStateOf(false)
    val shift get() = at - from
    /** Where the tabs and the names of the groups are in the window. */
    val places = mutableMapOf<Any, Rect>()
    /** The last tab was let go of over the pages, and its page takes the place of its card. */
    var flew = false
        private set
    /** Where the finger is, or was last. */
    val end get() = at
    /** Where the finger is in the window while it carries the tab. */
    val point: Offset? get() = at.takeIf { tab != null && moved }
    /** Where the two that are shown side by side are in the window. */
    val halves = mutableMapOf<Tab, Rect>()
    /** Where the pages are in the window, if a tab can be put side by side with another one there. */
    var pages by mutableStateOf<Rect?>(null)
    /** The part of them that the left one has. */
    var share by mutableFloatStateOf(.5f)
    /** The side that the tab is over: true for the left one. */
    val side by derivedStateOf {
        val point = point
        pages?.takeIf { point != null && point in it }?.let { point!!.x < it.left + it.width * share }
    }
    /** What the tab is over. */
    val target by derivedStateOf {
        val point = at
        if (tab == null || !moved || side != null) null else places.entries.find { it.key !== tab && point in it.value }?.key
            ?.takeIf { (if (it is Tab) it.group ?: return@takeIf true else it) !== tab?.group }
    }

    fun start(tab: Tab, at: Offset) {
        from = at
        this.at = at
        moved = false
        this.tab = tab
    }

    fun move(to: Offset, slop: Float) {
        at = to
        if (shift.getDistance() > slop) moved = true
    }

    fun drop() {
        val tab = tab ?: return
        val target = target
        val side = side
        val group = tab.group
        this.tab = null
        flew = moved && side != null
        when {
            !moved -> browser.groups.askAbout(tab)
            side != null -> browser.pairs.place(tab, side, at)
            target is TabGroup -> browser.groups.add(tab, target)
            target is Tab -> target.group?.let { browser.groups.add(tab, it) } ?: browser.groups.make(target, tab)
            // Put down beside its group.
            group != null && places.none { (it.key as? Tab)?.group === group && at in it.value } -> browser.groups.leave(tab)
        }
    }

    fun cancel() { tab = null }
}

/** Held, the tab can be carried into a group; let go of where it is, it has a menu. */
internal fun Modifier.carried(browser: Browser, drag: TabDrag, tab: Tab): Modifier = composed {
    val view = LocalView.current
    val name = stringResource(R.string.menu)
    var place by remember { mutableStateOf<LayoutCoordinates?>(null) }
    onGloballyPositioned { place = it }.pointerInput(tab) {
        fun inWindow(at: Offset) = place?.takeIf { it.isAttached }?.localToWindow(at)
        detectDragGesturesAfterLongPress({ at ->
            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            inWindow(at)?.let { drag.start(tab, it) }
        }, drag::drop, drag::cancel) { change, _ ->
            inWindow(change.position)?.let { drag.move(it, 14.dp.toPx()) }
            change.consume()
        }
    }.semantics { onLongClick(name) { browser.groups.askAbout(tab); true } }
}

/** Follows the finger that carries the tab. */
@Composable
internal fun Modifier.follow(drag: TabDrag, tab: Tab): Modifier {
    val carried = drag.tab === tab
    val lift by animateFloatAsState(if (carried) 1f else 0f, spring(.75f, 600f), label = "lift")
    return zIndex(if (carried) 2f else 0f).graphicsLayer {
        if (drag.tab === tab) {
            translationX = drag.shift.x
            translationY = drag.shift.y
        }
        scaleX = 1f - .12f * lift
        scaleY = 1f - .12f * lift
        alpha = 1f - .15f * lift
    }
}

/** Tells the [drag] where the tab or the group is. */
@Composable
internal fun Modifier.landing(drag: TabDrag, key: Any): Modifier {
    DisposableEffect(key) { onDispose { drag.places.remove(key) } }
    return onGloballyPositioned { if (drag.tab !== key) drag.places[key] = it.boundsInWindow() }
}

/** The name of a group above its tabs. A tap puts them away or brings them back. */
@Composable
internal fun GroupHeader(browser: Browser, group: TabGroup, modifier: Modifier = Modifier, icons: Boolean = true) {
    val palette = LocalPalette.current
    val tabs = browser.groups.tabsOf(group)
    val turn by animateFloatAsState(if (group.collapsed) -90f else 0f, spring(.8f, 500f), label = "turn")
    Row(modifier.fillMaxWidth().height(44.dp).tap(hold = { browser.groups.open = group }) { group.collapsed = !group.collapsed }.padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(palette.group(group.color)))
        Row(Modifier.weight(1f).padding(horizontal = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(browser.groups.nameOf(group), Modifier.weight(1f, false), weight = FontWeight.Medium, size = 15.sp)
            Label("${tabs.size}", Modifier.padding(start = 8.dp), palette.text2, 14.sp)
        }
        if (icons && group.collapsed) for (tab in tabs.filter { it.url != null }.take(4)) Box(Modifier.padding(end = 6.dp)) { SiteIcon(browser, tab.url.orEmpty(), nameOf(tab), 20) }
        Box(Modifier.graphicsLayer { rotationZ = turn }) { Glyph(Icons.down, 16.dp, palette.text2) }
    }
}

/** A card that comes up from the bottom for [item] over all else, and stays as it was while it leaves. */
@Composable
fun <T : Any> BottomCard(item: T?, close: () -> Unit, content: @Composable ColumnScope.(T) -> Unit) {
    var last by remember { mutableStateOf<T?>(null) }
    if (item != null) SideEffect { last = item }
    AnimatedVisibility(item != null, enter = fadeIn(tween(260)), exit = fadeOut(tween(200))) {
        Box(Modifier.fillMaxSize().background(Color(0x66000000)).clickable(null, null) { close() })
    }
    Box(Modifier.fillMaxSize(), Alignment.BottomCenter) {
        AnimatedVisibility(item != null, enter = slideInVertically(spring(.84f, 380f)) { it }, exit = slideOutVertically(tween(200, easing = LEAVE)) { it }) {
            val shown = item ?: last ?: return@AnimatedVisibility
            val palette = LocalPalette.current
            Column(Modifier.safeDrawingPadding().padding(10.dp).widthIn(max = 460.dp).fillMaxWidth().clip(CARD).background(palette.card)
                .border(1.dp, palette.line, CARD).clickable(null, null) {}.verticalScroll(rememberScrollState()).padding(10.dp)) { content(shown) }
        }
    }
}

/** The name and the color of a group, and what can be done with it. */
@Composable
fun GroupCard(browser: Browser) {
    val palette = LocalPalette.current
    val focus = LocalFocusManager.current
    val close = { focus.clearFocus(); browser.groups.open = null }
    BottomCard(browser.groups.open, close) { shown ->
        key(shown) {
            var text by remember { mutableStateOf(TextFieldValue(shown.name, TextRange(shown.name.length))) }
            val count = browser.groups.tabsOf(shown).size
            Label(pluralStringResource(R.plurals.group_tabs, count, count), Modifier.padding(horizontal = 12.dp, vertical = 8.dp), palette.text2, 14.sp)
            TextInput(text, stringResource(R.string.group_name), Modifier.padding(horizontal = 6.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(palette.field)
                .heightIn(min = 48.dp).padding(horizontal = 14.dp), KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                isPrivate = browser.selected?.isPrivate == true, actions = KeyboardActions(onDone = { close() })) {
                text = it
                shown.name = it.text.trim().take(60)
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.SpaceAround) {
                GROUP_COLORS.forEachIndexed { i, name ->
                    val label = stringResource(name)
                    val color = palette.group(i)
                    Box(Modifier.weight(1f).height(44.dp).tap { shown.color = i }.semantics { contentDescription = label; selected = shown.color == i }, Alignment.Center) {
                        if (shown.color == i) Box(Modifier.size(32.dp).border(2.dp, color, CircleShape))
                        Box(Modifier.size(22.dp).clip(CircleShape).background(color))
                    }
                }
            }
            GroupAction(Icons.plus, R.string.tab_in_group) { close(); browser.groups.newTab(shown) }
            GroupAction(Icons.ungroup, R.string.ungroup) { close(); browser.groups.dissolve(shown) }
            GroupAction(Icons.close, R.string.close_group) { close(); browser.groups.close(shown) }
        }
    }
}

@Composable
private fun GroupAction(icon: ImageVector, name: Int, action: () -> Unit) =
    Row(Modifier.fillMaxWidth().height(48.dp).tap(action = action).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(icon, 20.dp, LocalPalette.current.text2)
        Label(stringResource(name), Modifier.padding(start = 14.dp), size = 16.sp)
    }
