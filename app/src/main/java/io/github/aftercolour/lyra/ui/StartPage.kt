package io.github.aftercolour.lyra.ui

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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import io.github.aftercolour.lyra.*
import io.github.aftercolour.lyra.R
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The names of [Settings.clockStyle]. */
val CLOCK_STYLES = listOf(R.string.clock_thin, R.string.clock_bold, R.string.font_serif, R.string.clock_stacked)

@Composable
private fun Clock(settings: Settings) {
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
    Label(time, size = settings.clockSize.sp, weight = weight, align = TextAlign.Center, lines = if (stacked) 3 else 1,
        font = if (settings.clockStyle == 2) FontFamily.Serif else LocalFont.current)
    if (settings.clockDate)
        Label(text("EEEEdMMMM").replaceFirstChar { it.titlecase(locale) }, color = LocalPalette.current.text2, size = 16.sp)
}

/** A card that the wallpaper is seen through, as through frosted glass. [page] is where the wallpaper lies. */
@Composable
private fun Glass(settings: Settings, page: () -> LayoutCoordinates?, content: @Composable ColumnScope.() -> Unit) {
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
    Column(Modifier.widthIn(max = 460.dp).fillMaxWidth()
        .onGloballyPositioned {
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
        .border(1.dp, palette.line, shape).padding(16.dp), content = content)
}

@Composable
private fun Title(text: Int) {
    Label(stringResource(text), color = LocalPalette.current.text2, size = 14.sp)
    Spacer(Modifier.height(10.dp))
}

@Composable
private fun Tiles(browser: Browser, sites: List<Favorite>, actions: (Favorite) -> List<Pair<Int, () -> Unit>>) {
    val size = browser.settings.tileSize
    val inRow = if (size <= 44) 5 else if (size <= 56) 4 else 3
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

@Composable
fun StartPage(browser: Browser, isPrivate: Boolean, room: PaddingValues, modifier: Modifier = Modifier) {
    val settings = browser.settings
    var page by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val focus = LocalFocusManager.current
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(typing) { if (!typing) focus.clearFocus() }
    // Takes the focus that a window gives to something when it opens: the notes would show the keyboard.
    Box(modifier.focusable().onGloballyPositioned { page = it }
        // Held where there is nothing, it opens its own settings.
        .pointerInput(browser) { detectTapGestures(onLongPress = { browser.screen = Screen.START }) }) {
        BackdropView(LocalBackdrop.current, Modifier.matchParentSize(), moving = browser.screen == null && !browser.overview)
        // A capsule lies over the page, and a bar from edge to edge is a border of it.
        val scroll = Modifier.verticalScroll(rememberScrollState())
        val inner = Modifier.safeDrawingPadding().padding(room)
        Column(Modifier.fillMaxSize().then(if (settings.bar.floating) scroll.then(inner) else inner.then(scroll))
            .padding(horizontal = 16.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            val shown = if (isPrivate) settings.widgets.filter { it == Widget.CLOCK || it == Widget.SEARCH } else settings.widgets
            shown.forEachIndexed { i, widget ->
                if (i > 0) Spacer(Modifier.height(if (shown[i - 1] == Widget.CLOCK) 48.dp else 14.dp))
                when (widget) {
                    Widget.CLOCK -> {
                        if (i == 0) Spacer(Modifier.height(36.dp))
                        Clock(settings)
                    }
                    Widget.SEARCH -> Glass(settings, { page }) {
                        Row(Modifier.fillMaxWidth().tap { browser.editing = true }, verticalAlignment = Alignment.CenterVertically) {
                            Glyph(Icons.search, tint = LocalPalette.current.text2)
                            Label(stringResource(R.string.search_hint), Modifier.padding(start = 12.dp), LocalPalette.current.text2, 16.sp)
                        }
                    }
                    Widget.FAVORITES -> if (browser.store.favorites.isNotEmpty()) Glass(settings, { page }) {
                        Title(R.string.favorites)
                        Tiles(browser, browser.store.favorites) { item ->
                            listOf(R.string.open_new_tab to { browser.openInBackground(item.url) },
                                R.string.copy_link to { browser.activity.copy(item.url) },
                                R.string.remove_favorite to { browser.store.toggleFavorite(item.name, item.url) })
                        }
                    }
                    Widget.FREQUENT -> {
                        val version = browser.history.version
                        val sites = remember(version, browser.store.favorites.size, settings.tileSize) {
                            val known = browser.store.favorites.map { siteOf(it.url).removePrefix("m.") }.toSet()
                            browser.history.frequent(8, known).map { Favorite(siteOf(it.url), it.url) }
                        }
                        if (sites.isNotEmpty()) Glass(settings, { page }) {
                            Title(R.string.widget_frequent)
                            Tiles(browser, sites) { item ->
                                listOf(R.string.open_new_tab to { browser.openInBackground(item.url) },
                                    R.string.add_favorite to { browser.store.toggleFavorite(item.name, item.url) },
                                    R.string.copy_link to { browser.activity.copy(item.url) },
                                    R.string.delete to { browser.history.remove(item.url) })
                            }
                        }
                    }
                    Widget.NOTES -> Glass(settings, { page }) { Title(R.string.widget_notes); Notes(settings) }
                    Widget.TASKS -> Glass(settings, { page }) { Title(R.string.widget_tasks); Tasks(settings) }
                }
            }
            if (isPrivate) {
                Spacer(Modifier.height(if (shown.isEmpty()) 0.dp else 48.dp))
                Glass(settings, { page }) {
                    Label(stringResource(R.string.private_tabs), weight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                    Label(stringResource(R.string.private_note), color = LocalPalette.current.text2, lines = 6)
                }
            }
            if (settings.wallpaper == Wallpaper.DAILY.id && browser.looks.dailyCredit.isNotEmpty())
                Label(browser.looks.dailyCredit, Modifier.padding(top = 24.dp), LocalPalette.current.text2, 11.sp, align = TextAlign.Center, lines = 3)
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
