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
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.state.ToggleableState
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private const val THEME_SITE = "https://themes.vivaldi.net/"

/** A value that the finger drags along a line. */
@Composable
fun Slider(name: String, value: Int, range: IntRange, modifier: Modifier = Modifier, track: Brush? = null, change: (Int) -> Unit) {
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
                if (start != null) horizontalDrag(start.id) { it.consume(); at(it.position.x) }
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
private fun SliderRow(name: Int, value: Int, range: IntRange, unit: String = "", change: (Int) -> Unit) {
    val text = stringResource(name)
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 4.dp)) {
        Row {
            Label(text, Modifier.weight(1f), size = 16.sp)
            Label("$value$unit", color = LocalPalette.current.text2)
        }
        Slider(text, value, range, change = change)
    }
}

/** Hue, saturation and brightness, or the number of the color. */
@Composable
private fun ColorPicker(color: Int, change: (Int) -> Unit) {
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
private fun Choice(name: String, chosen: Boolean, width: Dp, height: Dp, corner: Dp, hold: (() -> Unit)? = null, choose: () -> Unit,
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

@Composable
fun ColorsScreen(browser: Browser) {
    val context = LocalContext.current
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
        if (looks.forcedDark == null)
            ChoiceRow(null, listOf(R.string.theme_system, R.string.theme_light, R.string.theme_dark), settings.theme) {
                settings.theme = it
                browser.activity.setTheme()
            }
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
        Choices {
            @Composable
            fun Accent(name: Int, color: Color, id: Int) = Choice(stringResource(name), settings.accent == id, 76.dp, 44.dp, 22.dp,
                choose = { settings.accent = id }) { Box(Modifier.matchParentSize().background(color)) }
            Accent(R.string.accent_lyra, usual.accent, ACCENT_LYRA)
            Accent(R.string.accent_system, remember(palette.dark) { systemAccent(context, palette.dark) }, ACCENT_SYSTEM)
            if (added != null) Accent(R.string.accent_theme, Color(added.highlight), ACCENT_THEME)
            ACCENTS.forEachIndexed { i, (name, color) -> Accent(name, Color(color), i) }
            Accent(R.string.own, Color(settings.ownAccent), ACCENT_OWN)
        }
        if (settings.accent == ACCENT_OWN) ColorPicker(settings.ownAccent) { settings.ownAccent = it }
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

@Composable
fun BarScreen(browser: Browser) {
    val palette = LocalPalette.current
    val settings = browser.settings
    val style = settings.bar

    GroupName(stringResource(R.string.bar_ready))
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
        for ((name, preset) in BarStyle.PRESETS) Choice(stringResource(name), style == preset, 140.dp, 232.dp, 18.dp,
            choose = { settings.bar = preset }) { SmallBar(preset, 132.dp, 232.dp, .37f) }
    }

    GroupName(stringResource(R.string.bar_form))
    val frame = RoundedCornerShape(20.dp)
    Box(Modifier.fillMaxWidth().height(210.dp).clip(frame).border(1.dp, palette.line, frame)) { BarPicture(style, Modifier.matchParentSize()) }
    Spacer(Modifier.height(12.dp))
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
        // The address at the top stays where it is, so there has to be something else to hide.
        if (!style.top || style.tools.isNotEmpty())
            SwitchRow(R.string.bar_hides, style.hides, if (style.top) R.string.bar_hides_tools else null) { settings.bar = style.copy(hides = it) }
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
        if (settings.wallpaper != Wallpaper.PLAIN.id)
            SliderRow(R.string.wallpaper_dim, settings.wallpaperDim, 0..80, "%") { settings.wallpaperDim = it }
    }

    GroupName(stringResource(R.string.widgets))
    Group {
        val on = settings.widgets
        for (widget in on + (Widget.entries - on.toSet())) {
            val i = on.indexOf(widget)
            val name = stringResource(widget.title)
            fun move(by: Int) { settings.widgets = on.toMutableList().also { it[i] = on[i + by]; it[i + by] = widget } }
            Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Label(name, Modifier.weight(1f), size = 16.sp)
                if (i > 0) IconButton(Icons.up, stringResource(R.string.move_up), tint = palette.text2) { move(-1) }
                if (i >= 0 && i < on.lastIndex) IconButton(Icons.down, stringResource(R.string.move_down), tint = palette.text2) { move(1) }
                Box(Modifier.padding(start = 8.dp).tap(Role.Switch) { settings.widgets = if (i >= 0) on - widget else on + widget }
                    .semantics { contentDescription = name; toggleableState = ToggleableState(i >= 0) }) { Switch(i >= 0) }
            }
        }
    }

    if (Widget.CLOCK in settings.widgets) {
        GroupName(stringResource(R.string.widget_clock))
        Group {
            ChoiceRow(null, CLOCK_STYLES, settings.clockStyle) { settings.clockStyle = it }
            SliderRow(R.string.size, settings.clockSize, 40..130) { settings.clockSize = it }
            SwitchRow(R.string.clock_seconds, settings.clockSeconds) { settings.clockSeconds = it }
            SwitchRow(R.string.clock_date, settings.clockDate) { settings.clockDate = it }
        }
    }

    GroupName(stringResource(R.string.cards))
    Group {
        SliderRow(R.string.glass_clear, settings.glassClear, 0..100, "%") { settings.glassClear = it }
        SliderRow(R.string.glass_blur, settings.glassBlur, 0..40) { settings.glassBlur = it }
        SliderRow(R.string.glass_corner, settings.glassCorner, 0..40) { settings.glassCorner = it }
        SliderRow(R.string.tile_size, settings.tileSize, 36..72) { settings.tileSize = it }
        SwitchRow(R.string.tile_names, settings.tileNames) { settings.tileNames = it }
    }
    Label(stringResource(R.string.start_note), Modifier.padding(horizontal = 18.dp, vertical = 10.dp), palette.text2, 13.sp, lines = 3)
}
