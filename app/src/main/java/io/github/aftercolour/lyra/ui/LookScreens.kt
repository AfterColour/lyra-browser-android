package io.github.aftercolour.lyra.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.*
import io.github.aftercolour.lyra.R
import java.io.File
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val THEME_SITE = "https://themes.vivaldi.net/"

/** A value that the finger drags along a line. */
@Composable
fun Slider(name: String, value: Int, range: IntRange, modifier: Modifier = Modifier, track: Brush? = null, hold: (Boolean) -> Unit = {},
           change: (Int) -> Unit) {
    val holding by rememberUpdatedState(hold)
    val palette = LocalPalette.current
    val changing by rememberUpdatedState(change)
    val part = (value - range.first).toFloat() / (range.last - range.first)
    BoxWithConstraints(modifier.fillMaxWidth().height(36.dp)
        .semantics {
            contentDescription = name
            progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), range.first.toFloat()..range.last.toFloat())
            setProgress { changing(it.roundToInt().coerceIn(range)); true }
        }
        .pointerInput(range) {
            fun at(x: Float) {
                val knob = 22.dp.toPx()
                val way = ((x - knob / 2) / (size.width - knob)).coerceIn(0f, 1f)
                changing(range.first + (way * (range.last - range.first)).roundToInt())
            }
            awaitEachGesture {
                val down = awaitFirstDown()
                // A finger that goes up or down scrolls the page instead.
                val start = awaitHorizontalTouchSlopOrCancellation(down.id) { move, _ -> move.consume(); at(move.position.x) }
                if (start != null) {
                    holding(true)
                    try {
                        horizontalDrag(start.id) { it.consume(); at(it.position.x) }
                    } finally {
                        holding(false)
                    }
                }
                else if (currentEvent.changes.all { !it.pressed && !it.isConsumed }) at(down.position.x)
            }
        }, Alignment.CenterStart) {
        val line = Modifier.height(if (track != null) 12.dp else 5.dp).clip(CircleShape)
        Box(line.fillMaxWidth().background(track ?: SolidColor(palette.text2.copy(alpha = .3f))))
        if (track == null) Box(line.fillMaxWidth(part.coerceIn(.001f, 1f)).background(palette.accent))
        val knob = Modifier.offset(x = (maxWidth - 22.dp) * part).size(22.dp).clip(CircleShape)
        if (track == null) Box(knob.background(palette.accent))
        else Box(knob.background(Color.White).border(4.dp, mix(palette.text, palette.page, .3f), CircleShape))
    }
}

@Composable
fun SliderRow(name: Int, value: Int, range: IntRange, unit: String = "", modifier: Modifier = Modifier, hold: (Boolean) -> Unit = {},
              change: (Int) -> Unit) {
    val text = stringResource(name)
    Column(modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp)) {
        Row {
            Label(text, Modifier.weight(1f), size = 16.sp)
            Label("$value$unit", color = LocalPalette.current.text2)
        }
        Slider(text, value, range, hold = hold, change = change)
    }
}

/** The slider that covers the settings with the wallpaper while a finger is on it, and where it is in the window. */
class Peek(val at: Rect, val slider: @Composable () -> Unit)

val LocalPeek = compositionLocalOf<MutableState<Peek?>> { mutableStateOf(null) }

@Composable
private fun DimSlider(settings: Settings) {
    val peek = LocalPeek.current
    var at by remember { mutableStateOf(Rect.Zero) }
    val slider: @Composable (Modifier, (Boolean) -> Unit) -> Unit = { modifier, hold ->
        SliderRow(R.string.wallpaper_dim, settings.wallpaperDim, 0..80, "%", modifier, hold) { settings.wallpaperDim = it }
    }
    DisposableEffect(Unit) { onDispose { peek.value = null } }
    slider(Modifier.onGloballyPositioned { at = it.boundsInRoot() }) { held -> peek.value = if (held) Peek(at) { slider(Modifier) {} } else null }
}

/** Hue, saturation and brightness, or the number of the color. */
@Composable
fun ColorPicker(color: Int, change: (Int) -> Unit) {
    val palette = LocalPalette.current
    val hsv = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(color, it) } }
    fun textOf(value: Int) = "%06X".format(value and 0xFFFFFF)
    var text by remember { mutableStateOf(TextFieldValue(textOf(color))) }
    fun set(at: Int, value: Float) {
        hsv[at] = value
        val next = android.graphics.Color.HSVToColor(hsv)
        text = TextFieldValue(textOf(next))
        change(next)
    }
    fun of(h: Float, s: Float, v: Float) = Color(android.graphics.Color.HSVToColor(floatArrayOf(h, s, v)))
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val shape = RoundedCornerShape(12.dp)
            Box(Modifier.size(44.dp).clip(shape).background(Color(color)).border(1.dp, palette.line, shape))
            Label("#", Modifier.padding(start = 16.dp, end = 6.dp), palette.text2, 16.sp)
            TextInput(text, "7B61FF", Modifier.weight(1f).clip(shape).background(palette.field).height(44.dp).padding(horizontal = 12.dp),
                KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done)) {
                text = it
                Looks.colorFrom(it.text)?.let { next ->
                    android.graphics.Color.colorToHSV(next, hsv)
                    change(next)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Slider(stringResource(R.string.hue), hsv[0].roundToInt(), 0..360,
            track = Brush.horizontalGradient(List(7) { of(it * 60f, 1f, 1f) })) { set(0, it.toFloat()) }
        Slider(stringResource(R.string.saturation), (hsv[1] * 100).roundToInt(), 0..100,
            track = Brush.horizontalGradient(listOf(of(hsv[0], 0f, hsv[2]), of(hsv[0], 1f, hsv[2])))) { set(1, it / 100f) }
        Slider(stringResource(R.string.brightness), (hsv[2] * 100).roundToInt(), 0..100,
            track = Brush.horizontalGradient(listOf(Color.Black, of(hsv[0], hsv[1], 1f)))) { set(2, it / 100f) }
    }
}

/** Something to choose by how it looks, with its name below. */
@Composable
fun Choice(name: String, chosen: Boolean, width: Dp, height: Dp, corner: Dp, hold: (() -> Unit)? = null, choose: () -> Unit,
                   content: @Composable BoxScope.() -> Unit) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(corner)
    Column(Modifier.width(width).tap(Role.RadioButton, hold, choose).semantics { selected = chosen },
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.border(2.dp, if (chosen) palette.accent else Color.Transparent, RoundedCornerShape(corner + 4.dp)).padding(4.dp)
            .fillMaxWidth().height(height).clip(shape).border(1.dp, palette.line, shape), Alignment.Center, content = content)
        Label(name, Modifier.padding(top = 4.dp, bottom = 2.dp), if (chosen) palette.text else palette.text2, 12.sp,
            align = TextAlign.Center, lines = 2)
    }
}

@Composable
private fun Choices(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp), Arrangement.spacedBy(6.dp),
        content = content)

@Composable
private fun ColorsChoice(name: String, palette: Palette, chosen: Boolean, choose: () -> Unit) =
    Choice(name, chosen, 84.dp, 56.dp, 14.dp, choose = choose) {
        Box(Modifier.matchParentSize().background(palette.page))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("Aa", color = palette.text, size = 17.sp, weight = FontWeight.Medium)
            Box(Modifier.padding(start = 7.dp).size(12.dp).clip(CircleShape).background(palette.accent))
        }
    }

/** Light, dark or as Android is. */
@Composable
fun ThemeChoice(browser: Browser) =
    ChoiceRow(null, listOf(R.string.theme_system, R.string.theme_light, R.string.theme_dark), browser.settings.theme) {
        browser.settings.theme = it
        browser.activity.setTheme()
    }

@Composable
fun AccentChoices(browser: Browser) {
    val context = LocalContext.current
    val settings = browser.settings
    val dark = LocalPalette.current.dark
    val added = browser.looks.theme(settings.colors)
    Choices {
        @Composable
        fun Accent(name: Int, color: Color, id: Int) = Choice(stringResource(name), settings.accent == id, 76.dp, 44.dp, 22.dp,
            choose = { settings.accent = id }) { Box(Modifier.matchParentSize().background(color)) }
        Accent(R.string.accent_lyra, (if (dark) DarkPalette else LightPalette).accent, ACCENT_LYRA)
        Accent(R.string.accent_system, remember(dark) { systemAccent(context, dark) }, ACCENT_SYSTEM)
        if (added != null) Accent(R.string.accent_theme, Color(added.highlight), ACCENT_THEME)
        ACCENTS.forEachIndexed { i, (name, color) -> Accent(name, Color(color), i) }
        Accent(R.string.own, Color(settings.ownAccent), ACCENT_OWN)
    }
    if (settings.accent == ACCENT_OWN) ColorPicker(settings.ownAccent) { settings.ownAccent = it }
}

@Composable
fun ColorsScreen(browser: Browser) {
    val settings = browser.settings
    val looks = browser.looks
    val palette = LocalPalette.current
    val added = looks.theme(settings.colors)
    val usual = if (palette.dark) DarkPalette else LightPalette
    fun setColors(id: String) {
        settings.colors = id
        // The accent of a theme goes with the theme.
        if (settings.accent == ACCENT_THEME) settings.accent = ACCENT_LYRA
        browser.activity.setTheme()
    }
    GroupName(stringResource(R.string.theme))
    Group {
        if (looks.forcedDark == null) ThemeChoice(browser)
        Choices {
            ColorsChoice(stringResource(R.string.colors_usual), usual.with(palette.accent), settings.colors == "") { setColors("") }
            for (set in COLOR_SETS) ColorsChoice(stringResource(set.title),
                paletteFrom(Color(if (palette.dark) set.dark else set.light), palette.dark, palette.accent),
                settings.colors == set.id) { setColors(set.id) }
            val own = Color(settings.ownBackground)
            ColorsChoice(stringResource(R.string.own), paletteFrom(own, own.brightness < .5f, palette.accent),
                settings.colors == COLORS_OWN) { setColors(COLORS_OWN) }
        }
        if (settings.colors == COLORS_OWN) ColorPicker(settings.ownBackground) {
            settings.ownBackground = it
            browser.activity.setTheme()
        }
    }

    GroupName(stringResource(R.string.accent))
    Group {
        AccentChoices(browser)
    }

    GroupName(stringResource(R.string.added_themes))
    Group {
        if (looks.themes.isNotEmpty()) Choices {
            for (theme in looks.themes) {
                val own = paletteFrom(Color(theme.background), theme.isDark, Color(theme.highlight), Color(theme.text))
                Choice(theme.name, theme === added, 112.dp, 76.dp, 14.dp, hold = {
                    browser.sheet = Sheet(theme.name, listOf(R.string.delete to { looks.remove(theme); browser.activity.setTheme() }))
                }, choose = { looks.use(theme); browser.activity.setTheme() }) {
                    Box(Modifier.matchParentSize().background(own.page))
                    if (theme.picture != null) SmallPicture(theme.picture, Modifier.matchParentSize(), looks.version)
                    Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(own.page).padding(horizontal = 8.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Label("Aa", Modifier.weight(1f), own.text, 13.sp, FontWeight.Medium)
                        Box(Modifier.size(10.dp).clip(CircleShape).background(own.accent))
                    }
                }
            }
        }
        SettingRow(stringResource(R.string.theme_from_file), stringResource(R.string.theme_from_file_text), Modifier.tap {
            browser.activity.chooseFiles(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"), false) { files ->
                files?.firstOrNull()?.let { browser.addTheme(File(it)) }
            }
        })
        SettingRow(stringResource(R.string.get_themes), stringResource(R.string.get_themes_text), Modifier.tap { browser.newTab(THEME_SITE) })
    }

    GroupName(stringResource(R.string.lyra_text))
    Group {
        ChoiceRow(R.string.font, FONTS.map { it.first }, settings.font) { settings.font = it }
        SliderRow(R.string.lyra_size, settings.interfaceSize, 80..140, "%") { settings.interfaceSize = it }
    }
}

@Composable
private fun SmallPicture(file: File, modifier: Modifier, version: Int) {
    val picture by produceState<ImageBitmap?>(null, file, version) {
        value = withContext(Dispatchers.IO) { runCatching { Looks.decode(file, 320, 320).asImageBitmap() }.getOrNull() }
    }
    picture?.let { Image(it, null, modifier, contentScale = ContentScale.Crop) }
}

/** The same bars as on the screen, with everything in them made smaller. */
@Composable
private fun SmallBar(style: BarStyle, width: Dp, height: Dp, part: Float) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density * part, 1f)) {
        BarPicture(style, Modifier.size(width / part, height / part))
    }
}

/** The bar as it is now, above its settings. It starts with a page that loads, to show how that looks. */
@Composable
fun BarPreview(settings: Settings) {
    val frame = RoundedCornerShape(20.dp)
    var progress by remember { mutableIntStateOf(0) }
    LaunchedEffect(settings.neonLine) {
        for (part in listOf(12, 30, 46, 63, 78, 92, 100)) {
            progress = part
            delay(450)
        }
    }
    Box(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp).fillMaxWidth().height(200.dp).clip(frame).border(1.dp, LocalPalette.current.line, frame)) {
        BarPicture(settings.bar, Modifier.matchParentSize(), settings.barClear, settings.barBlur, progress, settings.neonLine)
    }
}

/** The start page as it is now, above its settings. A tap goes there to move the widgets. */
@Composable
fun StartPreview(browser: Browser) {
    val context = LocalContext.current
    val settings = browser.settings
    val density = LocalDensity.current
    val backdrop = LocalBackdrop.current
    val palette = LocalPalette.current
    val sky = remember(backdrop, palette) { paletteOn(backdrop, palette, accentOf(context, settings, browser.looks.theme(settings.colors), backdrop.dark)) }
    // All widgets are in it, if they do not become too small.
    val part = (250 / (heightOf(settings.widgets) + START_MARGIN * 2).value).coerceIn(.36f, .6f)
    val frame = RoundedCornerShape(20.dp)
    val screen = LocalConfiguration.current
    val width = minOf(screen.screenWidthDp, 440).dp
    val name = stringResource(R.string.arrange)
    Box(Modifier.fillMaxWidth().padding(bottom = 10.dp), Alignment.Center) {
        Box(Modifier.size(width * part, 250.dp).clip(frame).border(1.dp, palette.line, frame)) {
            CompositionLocalProvider(LocalDensity provides Density(density.density * part, density.fontScale), LocalPalette provides sky) {
                var page by remember { mutableStateOf<LayoutCoordinates?>(null) }
                Box(Modifier.wrapContentSize(Alignment.TopCenter, unbounded = true).size(width, maxOf(screen.screenHeightDp.dp, 250.dp / part)).onGloballyPositioned { page = it }) {
                    BackdropView(backdrop, Modifier.matchParentSize())
                    WidgetGrid(settings.widgets, Modifier.align(Alignment.TopCenter).padding(horizontal = 11.dp, vertical = START_MARGIN)) { item ->
                        WidgetView(browser, item, { page }, always = true)
                    }
                }
            }
            Box(Modifier.matchParentSize().clearAndSetSemantics { contentDescription = name }.tap { browser.arrange() })
        }
    }
}

@Composable
fun BarPresets(settings: Settings) {
    val style = settings.bar
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
        for ((name, preset) in BarStyle.PRESETS) Choice(stringResource(name), style == preset, 140.dp, 232.dp, 18.dp,
            choose = { settings.bar = preset }) { SmallBar(preset, 132.dp, 232.dp, .37f) }
    }
}

@Composable
fun BarScreen(browser: Browser) {
    val palette = LocalPalette.current
    val settings = browser.settings
    val style = settings.bar

    GroupName(stringResource(R.string.bar_ready))
    BarPresets(settings)

    GroupName(stringResource(R.string.bar_form))
    Group {
        ChoiceRow(R.string.bar_place, listOf(R.string.at_bottom, R.string.at_top), if (style.top) 1 else 0) {
            settings.bar = style.copy(top = it == 1)
        }
        ChoiceRow(R.string.bar_kind, listOf(R.string.bar_floating, R.string.bar_docked), if (style.floating) 0 else 1) {
            settings.bar = style.copy(floating = it == 0)
        }
        ChoiceRow(R.string.bar_address, listOf(R.string.bar_centered, R.string.bar_at_start), if (style.centered) 0 else 1) {
            settings.bar = style.copy(centered = it == 0)
        }
        SliderRow(R.string.bar_height, style.height, BarStyle.HEIGHTS) { settings.bar = settings.bar.copy(height = it) }
        SliderRow(R.string.bar_corner, style.corner, BarStyle.CORNERS) { settings.bar = settings.bar.copy(corner = it) }
        SliderRow(R.string.glass_clear, settings.barClear, 0..90, "%") { settings.barClear = it }
        if (settings.barClear > 0) SliderRow(R.string.glass_blur, settings.barBlur, 0..40) { settings.barBlur = it }
        ChoiceRow(R.string.loading, listOf(R.string.loading_fill, R.string.loading_neon), if (settings.neonLine) 1 else 0) {
            settings.neonLine = it == 1
        }
        // The address at the top stays where it is, so there has to be something else to hide.
        if (!style.top || style.tools.isNotEmpty())
            SwitchRow(R.string.bar_hides, style.hides, if (style.top) R.string.bar_hides_tools else null) { settings.bar = style.copy(hides = it) }
        SwitchRow(R.string.side_tabs, settings.sideTabs, R.string.side_tabs_text) { settings.sideTabs = it }
        if (settings.sideTabs) ChoiceRow(R.string.pushed_off, listOf(R.string.pushed_stays, R.string.pushed_closes), if (settings.pushCloses) 1 else 0) {
            settings.pushCloses = it == 1
        }
    }

    GroupName(stringResource(R.string.bar_buttons))
    Group {
        for (slot in BarSlot.entries) {
            val buttons = style[slot]
            Label(stringResource(slot.title), Modifier.padding(start = 16.dp, top = 10.dp), palette.text2, 13.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(6.dp)) {
                val cell = Modifier.clip(RoundedCornerShape(12.dp)).background(palette.field)
                buttons.forEachIndexed { i, button ->
                    val name = stringResource(button.title)
                    IconButton(iconOf(button), name, cell) {
                        fun swap(with: Int) {
                            settings.bar = style.with(slot, buttons.toMutableList().also { it[i] = buttons[with]; it[with] = button })
                        }
                        val actions = mutableListOf<Pair<Int, () -> Unit>>()
                        if (i > 0) actions += R.string.move_left to { swap(i - 1) }
                        if (i < buttons.lastIndex) actions += R.string.move_right to { swap(i + 1) }
                        actions += if (style.canRemove(button)) R.string.remove_button to { settings.bar = style.with(slot, buttons - button) }
                            else R.string.menu_stays to {}
                        browser.sheet = Sheet(name, actions)
                    }
                }
                val free = BarButton.entries - buttons.toSet()
                if (style.hasRoom(slot) && free.isNotEmpty())
                    IconButton(Icons.plus, stringResource(R.string.add_button), cell, tint = palette.accent) {
                        browser.sheet = Sheet(browser.activity.getString(R.string.add_button),
                            free.map { it.title to { settings.bar = style.with(slot, buttons + it) } })
                    }
            }
        }
        Spacer(Modifier.height(6.dp))
    }
    Label(stringResource(R.string.bar_note), Modifier.padding(horizontal = 18.dp, vertical = 10.dp), palette.text2, 13.sp, lines = 4)
}

@Composable
fun StartScreen(browser: Browser) {
    val palette = LocalPalette.current
    val settings = browser.settings
    val looks = browser.looks
    val choosePhoto = {
        browser.activity.chooseFiles(arrayOf("image/*"), false) { files ->
            files?.firstOrNull()?.let { path ->
                looks.setPhoto(File(path)) { if (!it) browser.notice = Notice(browser.activity.getString(R.string.picture_failed)) }
            }
        }
    }

    GroupName(stringResource(R.string.wallpaper))
    Group {
        Choices {
            for (kind in Wallpaper.entries) Choice(stringResource(kind.title), settings.wallpaper == kind.id, 96.dp, 150.dp, 14.dp, choose = {
                if (kind == Wallpaper.PHOTO && looks.picture(kind.id) == null) choosePhoto() else settings.wallpaper = kind.id
            }) {
                val file = remember(looks.version) { looks.picture(kind.id) }
                when {
                    file != null -> SmallPicture(file, Modifier.matchParentSize(), looks.version)
                    kind == Wallpaper.PHOTO -> Glyph(Icons.plus, tint = palette.accent)
                    kind == Wallpaper.DAILY -> Glyph(Icons.download, tint = palette.accent)
                    else -> BackdropView(remember(palette) { drawnBackdrop(kind.id, palette) }, Modifier.matchParentSize(), .4f)
                }
            }
            for (theme in looks.themes) if (theme.picture != null)
                Choice(theme.name, settings.wallpaper == THEME_PREFIX + theme.id, 96.dp, 150.dp, 14.dp,
                    choose = { settings.wallpaper = THEME_PREFIX + theme.id }) { SmallPicture(theme.picture, Modifier.matchParentSize(), looks.version) }
        }
        if (settings.wallpaper == Wallpaper.DAILY.id)
            Label(stringResource(R.string.daily_note), Modifier.padding(horizontal = 16.dp, vertical = 4.dp), palette.text2, 13.sp, lines = 4)
        if (settings.wallpaper == Wallpaper.PHOTO.id)
            SettingRow(stringResource(R.string.other_picture), modifier = Modifier.tap { choosePhoto() })
        if (settings.wallpaper != Wallpaper.PLAIN.id) DimSlider(settings)
    }

    GroupName(stringResource(R.string.widgets))
    Group {
        val on = settings.widgets
        for (widget in Widget.entries) SwitchRow(widget.title, on.any { it.widget == widget }) {
            settings.widgets = if (it) on.with(widget) else on.without(widget)
        }
        SettingRow(stringResource(R.string.arrange), stringResource(R.string.arrange_text), Modifier.tap { browser.arrange() }) {
            Glyph(Icons.forward, 18.dp, palette.text2)
        }
    }

    if (settings.widgets.any { it.widget == Widget.CLOCK }) {
        GroupName(stringResource(R.string.widget_clock))
        Group { ClockSettings(settings) }
    }

    if (settings.widgets.any { it.widget == Widget.WEATHER }) {
        GroupName(stringResource(R.string.widget_weather))
        Group { SettingRow(stringResource(R.string.city), browser.weather.city?.name, Modifier.tap { browser.chooseWeatherCity() }) { Glyph(Icons.forward, 18.dp, palette.text2) } }
    }

    GroupName(stringResource(R.string.cards))
    Group {
        CardSettings(settings)
        TileSettings(settings)
    }
    Label(stringResource(R.string.start_note), Modifier.padding(horizontal = 18.dp, vertical = 10.dp), palette.text2, 13.sp, lines = 3)
}

@Composable
fun ClockSettings(settings: Settings) {
    ChoiceRow(null, CLOCK_STYLES, settings.clockStyle) { settings.clockStyle = it }
    SwitchRow(R.string.clock_seconds, settings.clockSeconds) { settings.clockSeconds = it }
    SwitchRow(R.string.clock_date, settings.clockDate) { settings.clockDate = it }
}

@Composable
fun CardSettings(settings: Settings) {
    SliderRow(R.string.glass_clear, settings.glassClear, 0..100, "%") { settings.glassClear = it }
    SliderRow(R.string.glass_blur, settings.glassBlur, 0..40) { settings.glassBlur = it }
    SliderRow(R.string.glass_corner, settings.glassCorner, 0..40) { settings.glassCorner = it }
}

@Composable
fun TileSettings(settings: Settings) {
    SliderRow(R.string.tile_size, settings.tileSize, 36..72) { settings.tileSize = it }
    SwitchRow(R.string.tile_names, settings.tileNames) { settings.tileNames = it }
}
