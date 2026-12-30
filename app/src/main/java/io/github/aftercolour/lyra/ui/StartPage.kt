package io.github.aftercolour.lyra.ui

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import io.github.aftercolour.lyra.*
import io.github.aftercolour.lyra.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay

/** The names of [Settings.clockStyle]. */
val CLOCK_STYLES = listOf(R.string.clock_thin, R.string.clock_bold, R.string.font_serif, R.string.clock_stacked)

/** As large as the place for it allows. */
@Composable
private fun Clock(settings: Settings) = BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val seconds = settings.clockSeconds
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(seconds) {
        val step = if (seconds) 1000L else 60_000L
        while (true) {
            // Waits while Lyra is not on the screen.
            withFrameNanos {}
            now = Date()
            delay(step - now.time % step)
        }
    }
    fun text(wanted: String): String = SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, wanted), locale).format(now)
    val stacked = settings.clockStyle == 3
    val hours = if (android.text.format.DateFormat.is24HourFormat(context)) "HH" else "hh"
    val time = if (stacked) SimpleDateFormat(if (seconds) "$hours\nmm\nss" else "$hours\nmm", locale).format(now)
        else text((if (hours == "HH") "Hm" else "hm") + if (seconds) "s" else "")
    val weight = when (settings.clockStyle) { 0 -> FontWeight.Thin; 1 -> FontWeight.Bold; 2 -> FontWeight.Normal; else -> FontWeight.Light }
    val font = if (settings.clockStyle == 2) FontFamily.Serif else LocalFont.current
    val measurer = rememberTextMeasurer()
    // As if all digits were the widest one, so that the size does not change from minute to minute.
    val widest = time.replace(Regex("\\d"), "0")
    val whole = remember(widest, weight, font, measurer) {
        measurer.measure(widest, TextStyle(fontSize = 100.sp, fontWeight = weight, fontFamily = font, textAlign = TextAlign.Center)).size
    }
    val density = LocalDensity.current
    // The text has empty space above and below the digits.
    val room = with(density) { (maxHeight - if (settings.clockDate) 26.sp.toDp() else 0.dp).toPx() } * 1.12f
    val size = (100 * minOf(constraints.maxWidth / whole.width.toFloat(), room / whole.height)).coerceIn(10f, 260f)
    val place = maxWidth
    val date = text("EEEEdMMMM").replaceFirstChar { it.titlecase(locale) }
    val dateFont = LocalFont.current
    val dateWidth = remember(date, dateFont, measurer) { measurer.measure(date, TextStyle(fontSize = 16.sp, fontFamily = dateFont)).size.width }
    val dateSize = (16 * constraints.maxWidth * .99f / dateWidth).coerceIn(11f, 16f)
    Column(Modifier.wrapContentSize(unbounded = true), horizontalAlignment = Alignment.CenterHorizontally) {
        Label(time, size = size.sp, weight = weight, align = TextAlign.Center, lines = if (stacked) 3 else 1, font = font)
        if (settings.clockDate) Label(date, Modifier.widthIn(max = place), LocalPalette.current.text2,
            dateSize.sp)
    }
}

/** A card that the wallpaper is seen through, as through frosted glass. [page] is where the wallpaper lies. */
@Composable
private fun Glass(settings: Settings, page: () -> LayoutCoordinates?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val palette = LocalPalette.current
    val backdrop = LocalBackdrop.current
    val shape = RoundedCornerShape(settings.glassCorner.dp)
    var at by remember { mutableStateOf(Offset.Zero) }
    var whole by remember { mutableStateOf(Size.Zero) }
    val solid = 1 - settings.glassClear / 100f
    val glass = when {
        backdrop.kind == Wallpaper.PLAIN -> palette.card.copy(alpha = solid.coerceAtLeast(.4f))
        backdrop.dark -> mix(backdrop.base, Color.Black, .2f).copy(alpha = solid)
        else -> Color.White.copy(alpha = (solid * 1.5f).coerceAtMost(1f))
    }
    Column(modifier.onGloballyPositioned {
            val around = page()?.takeIf(LayoutCoordinates::isAttached) ?: return@onGloballyPositioned
            at = around.localPositionOf(it, Offset.Zero)
            whole = around.size.toSize()
        }
        .clip(shape)
        .drawBehind {
            if (settings.glassBlur > 0 && whole != Size.Zero)
                translate(-at.x, -at.y) { paintBackdrop(backdrop, whole, true) }
            drawRect(glass)
        }
        .border(1.dp, palette.line, shape), content = content)
}

@Composable
private fun Tiles(browser: Browser, sites: List<Favorite>, width: Dp, actions: (Favorite) -> List<Pair<Int, () -> Unit>>) {
    val size = browser.settings.tileSize
    // Closer together where four are just too wide, so that a narrow phone has them in one row too.
    val inRow = maxOf((width / (size + 30).dp).toInt(), minOf((width / (size + 12).dp).toInt(), 4), 1)
    sites.chunked(inRow).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            for (item in row) Column(Modifier.weight(1f).tap(hold = { browser.sheet = Sheet(item.name, actions(item)) }) { browser.go(item.url) },
                horizontalAlignment = Alignment.CenterHorizontally) {
                SiteIcon(browser, item.url, item.name, size)
                if (browser.settings.tileNames) Label(item.name, Modifier.padding(top = 7.dp, start = 2.dp, end = 2.dp), size = 12.sp,
                    align = TextAlign.Center)
            }
            repeat(inRow - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun Notes(settings: Settings) {
    var text by remember { mutableStateOf(TextFieldValue(settings.notes)) }
    TextInput(text, stringResource(R.string.notes_hint), Modifier.fillMaxWidth().heightIn(min = 72.dp), lines = 12) {
        text = it
        settings.notes = it.text
    }
}

@Composable
private fun Tasks(settings: Settings) {
    val palette = LocalPalette.current
    val tasks = settings.tasks.lines().filter { it.length > 1 }
    fun keep(list: List<String>) { settings.tasks = list.joinToString("\n") }
    tasks.forEachIndexed { i, task ->
        val done = task[0] == '+'
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).tap(Role.Checkbox) {
                keep(tasks.toMutableList().also { it[i] = (if (done) "-" else "+") + task.drop(1) })
            }.semantics { toggleableState = ToggleableState(done) }.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(20.dp).clip(CircleShape).background(if (done) palette.accent else Color.Transparent)
                    .border(1.5.dp, if (done) palette.accent else palette.text2, CircleShape), Alignment.Center) {
                    if (done) Glyph(Icons.check, 14.dp, palette.onAccent)
                }
                Label(task.drop(1), Modifier.padding(horizontal = 12.dp), if (done) palette.text2 else palette.text, lines = 4)
            }
            IconButton(Icons.close, stringResource(R.string.delete), tint = palette.text2) { keep(tasks.filterIndexed { at, _ -> at != i }) }
        }
    }
    var text by remember { mutableStateOf(TextFieldValue()) }
    TextInput(text, stringResource(R.string.tasks_hint), Modifier.fillMaxWidth().heightIn(min = 40.dp),
        KeyboardOptions(imeAction = ImeAction.Done), actions = KeyboardActions(onDone = {
            if (text.text.isNotBlank()) keep(tasks + ("-" + text.text.trim().replace('\n', ' ')))
            text = TextFieldValue()
        })) { text = it }
}

/** What a widget shows in the size that it has. */
@Composable
fun WidgetView(browser: Browser, item: Placed, page: () -> LayoutCoordinates?, always: Boolean = false) {
    val settings = browser.settings
    val palette = LocalPalette.current
    if (item.widget == Widget.CLOCK) return Clock(settings)
    if (item.widget == Widget.SEARCH) return Glass(settings, page, Modifier.fillMaxSize().tap { browser.editing = true }) {
        Row(Modifier.fillMaxSize().padding(horizontal = if (item.width > 1) 16.dp else 4.dp), if (item.width > 1) Arrangement.Start else Arrangement.Center,
            Alignment.CenterVertically) {
            Glyph(Icons.search, tint = palette.text2)
            if (item.width > 1) Label(stringResource(R.string.search_hint), Modifier.weight(1f).padding(start = 12.dp), palette.text2, 16.sp)
            if (item.width > 2 && browser.activity.canListen) IconButton(Icons.microphone, stringResource(R.string.speak), tint = palette.text2) { browser.activity.listen() }
        }
    }
    if (item.widget == Widget.WEATHER) return Glass(settings, page, Modifier.fillMaxSize()) { WeatherCard(browser, item) }
    val version = browser.history.version
    val favorites = browser.store.favorites
    val sites = when (item.widget) {
        Widget.FAVORITES -> favorites
        Widget.FREQUENT -> remember(version, favorites.size) {
            val known = favorites.map { siteOf(it.url).removePrefix("m.") }.toSet()
            browser.history.frequent(12, known).map { Favorite(siteOf(it.url), it.url) }
        }
        else -> null
    }
    if (sites?.isEmpty() == true && !always) return
    Glass(settings, page, Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val side = if (item.width > 1) 14.dp else 4.dp
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = side, vertical = if (item.height > 2) 12.dp else 4.dp)) {
                if (item.height > 2 && item.width > 1) {
                    Label(stringResource(item.widget.title), color = palette.text2, size = 14.sp)
                    Spacer(Modifier.height(6.dp))
                }
                when (item.widget) {
                    Widget.NOTES -> Notes(settings)
                    Widget.TASKS -> Tasks(settings)
                    else -> Tiles(browser, sites.orEmpty(), this@BoxWithConstraints.maxWidth - side * 2) { site ->
                        listOf(R.string.open_new_tab to { browser.openInBackground(site.url) }, R.string.copy_link to { browser.activity.copy(site.url) },
                            (if (item.widget == Widget.FAVORITES) R.string.remove_favorite else R.string.add_favorite) to {
                                browser.store.toggleFavorite(site.name, site.url)
                            }) + if (item.widget == Widget.FREQUENT) listOf(R.string.delete to { browser.history.remove(site.url) }) else emptyList()
                    }
                }
            }
        }
    }
}

@Composable
fun StartPage(browser: Browser, isPrivate: Boolean, room: PaddingValues, modifier: Modifier = Modifier) {
    val settings = browser.settings
    var page by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val focus = LocalFocusManager.current
    val density = LocalDensity.current
    val feedback = LocalView.current
    val typing = WindowInsets.ime.getBottom(density) > 0
    LaunchedEffect(typing) { if (!typing) focus.clearFocus() }
    val arranging = browser.arranging
    val arranger = remember { Arranger(settings) }
    var panel by remember { mutableStateOf(0.dp) }
    // From the page as it always is to the one whose widgets are moved, and back. The same widgets are shown on the way.
    val mode = animateFloatAsState(if (arranging) 1f else 0f, tween(if (arranging) 420 else 300, easing = if (arranging) ARRIVE else FastOutSlowInEasing), label = "arrange")
    val between by remember { derivedStateOf { mode.value > 0f } }
    val open = arranging || between
    if (!open) SideEffect { arranger.chosen = null; arranger.drop() }
    // Takes the focus that a window gives to something when it opens: the notes would show the keyboard.
    Box(modifier.focusable().onGloballyPositioned { page = it }
        // Held where there is nothing, it lets the widgets move.
        .pointerInput(browser, isPrivate, open) {
            detectTapGestures(onTap = { arranger.chosen = null }, onLongPress = {
                if (open) return@detectTapGestures
                feedback.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                if (isPrivate) browser.screen = Screen.START else browser.arranging = true
            })
        }) {
        BackdropView(LocalBackdrop.current, Modifier.matchParentSize(), moving = browser.screen == null && !browser.overview)
        // A capsule or a clear bar lies over the page, and other bars from edge to edge are a border of it.
        val state = rememberScrollState()
        val scroll = Modifier.verticalScroll(state)
        val around = remember(room, panel) {
            object : PaddingValues by room {
                override fun calculateTopPadding() = lerp(room.calculateTopPadding(), 0.dp, mode.value)
                override fun calculateBottomPadding() = lerp(room.calculateBottomPadding(), panel, mode.value)
            }
        }
        val inner = Modifier.safeDrawingPadding().padding(around)
        Column(Modifier.fillMaxSize().then(if (settings.bar.floating || settings.barClear > 0 || open) scroll.then(inner) else inner.then(scroll))
            .padding(horizontal = 11.dp, vertical = START_MARGIN), horizontalAlignment = Alignment.CenterHorizontally) {
            val shown = if (isPrivate) settings.widgets.filter { it.widget == Widget.CLOCK || it.widget == Widget.SEARCH } else settings.widgets
            if (open && !isPrivate) ArrangedWidgets(browser, arranger, state, panel, { mode.value }) { page }
            else WidgetGrid(shown, Modifier) { item -> WidgetView(browser, item, { page }) }
            if (isPrivate) {
                Spacer(Modifier.height(if (shown.isEmpty()) 0.dp else 40.dp))
                Glass(settings, { page }, Modifier.widthIn(max = 460.dp).fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Label(stringResource(R.string.private_tabs), weight = FontWeight.Medium)
                        Spacer(Modifier.height(6.dp))
                        Label(stringResource(R.string.private_note), color = LocalPalette.current.text2, lines = 6)
                    }
                    if (browser.privateLock.isPossible) SwitchRow(R.string.lock_private, settings.lockPrivate, R.string.lock_private_text) { browser.privateLock.set(it) }
                }
            }
            if (settings.wallpaper == Wallpaper.DAILY.id && browser.looks.dailyCredit.isNotEmpty() && !open)
                Label(browser.looks.dailyCredit, Modifier.padding(top = 24.dp), LocalPalette.current.text2, 11.sp, align = TextAlign.Center, lines = 3)
        }
        AnimatedVisibility(arranging, Modifier.align(Alignment.BottomCenter), slideInVertically(spring(.78f, 340f)) { it } + fadeIn(tween(160)),
            slideOutVertically(tween(260, easing = LEAVE)) { it } + fadeOut(tween(240))) {
            ArrangePanel(browser, arranger, Modifier.safeDrawingPadding().onSizeChanged { panel = with(density) { it.height.toDp() } }) {
                feedback.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                browser.arranging = false
            }
        }
    }
}

/** A site's own icon once it has been visited, its first letter before that. */
@Composable
fun SiteIcon(browser: Browser, url: String, name: String, size: Int) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape((size * .27f).dp)
    Box(Modifier.size(size.dp).clip(shape).background(palette.field).border(1.dp, palette.line, shape), Alignment.Center) {
        val icon = browser.store.iconFor(url)
        if (icon != null) Image(remember(icon) { icon.asImageBitmap() }, null, Modifier.size((size * .54f).dp))
        else Label(name.take(1).uppercase(Locale.getDefault()), size = (size * .42f).sp, weight = FontWeight.Medium)
    }
}
