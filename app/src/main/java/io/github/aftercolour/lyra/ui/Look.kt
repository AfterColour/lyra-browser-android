package io.github.aftercolour.lyra.ui

import android.content.Context
import android.graphics.Typeface
import android.view.inputmethod.EditorInfo
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.*
import io.github.aftercolour.lyra.R
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Lyra's colors. The usual ones are the same as in Lyra for Windows. */
@Immutable
class Palette(val page: Color, val side: Color, val card: Color, val line: Color, val text: Color, val text2: Color,
              val accent: Color, val field: Color, val dark: Boolean) {
    /** For what deletes something, or is not safe. */
    val danger = if (dark) Color(0xFFFF8A80) else Color(0xFFC5322D)
    /** For what is written on the accent. */
    val onAccent = if (accent.brightness > .6f) Color(0xFF1B1330) else Color.White

    fun with(accent: Color) = Palette(page, side, card, line, text, text2, accent, field, dark)
}

val LightPalette = Palette(Color(0xFFFAFBFC), Color(0xFFE8EBF0), Color(0xFFFFFFFF), Color(0xFFE2E5EA),
    Color(0xFF1B1D21), Color(0xFF59606B), Color(0xFF8A4FBF), Color(0x0D000000), false)
val DarkPalette = Palette(Color(0xFF18191C), Color(0xFF1E2024), Color(0xFF25272C), Color(0xFF34373E),
    Color(0xFFECEDEF), Color(0xFFA6ABB4), Color(0xFFCDA9F0), Color(0x14FFFFFF), true)

val Color.brightness get() = .2126f * red + .7152f * green + .0722f * blue

fun mix(a: Color, b: Color, part: Float) =
    Color(a.red + (b.red - a.red) * part, a.green + (b.green - a.green) * part, a.blue + (b.blue - a.blue) * part)

/** Light accents are hard to read on white, and dark ones on black: such ones are changed, and keep their hue. */
private fun readable(accent: Color, dark: Boolean): Color {
    val light = accent.brightness
    return when {
        !dark && light > .45f -> mix(accent, Color.Black, 1 - .45f / light)
        dark && light < .35f -> mix(accent, Color.White, minOf(.5f, .5f - light))
        else -> accent
    }
}

/** All colors out of the one of the background. */
fun paletteFrom(background: Color, dark: Boolean, accent: Color, text: Color? = null): Palette {
    val ink = text ?: if (dark) mix(Color.White, background, .07f) else Color(0xFF1B1D21)
    val up = if (text != null) ink else Color.White
    return if (dark) Palette(background, mix(background, up, .04f), mix(background, up, .08f), mix(background, up, .16f), ink,
        mix(ink, background, .33f), accent, Color(0x14FFFFFF), true)
    else Palette(background, mix(background, ink, .06f), mix(background, Color.White, .75f), mix(background, ink, .12f), ink,
        mix(ink, background, .33f), accent, Color(0x0D000000), false)
}

/** What the user chose, in the dark or in the light form. */
fun paletteOf(context: Context, looks: Looks, settings: Settings, dark: Boolean): Palette {
    val usual = if (dark) DarkPalette else LightPalette
    val theme = looks.theme(settings.colors)
    val accent = accentOf(context, settings, theme, dark)
    val set = COLOR_SETS.find { it.id == settings.colors }
    return when {
        theme != null -> {
            val background = Color(theme.background)
            val text = Color(theme.text)
            // Windows has text of its own on the pages of a theme. Here it is the same everywhere, and has to be readable.
            val page = Color(theme.page).takeIf { abs(it.brightness - text.brightness) > .45f } ?: background
            paletteFrom(background, dark, accent, text).let {
                Palette(page, it.side, it.card, it.line, it.text, it.text2, it.accent, it.field, dark)
            }
        }
        settings.colors == COLORS_OWN -> paletteFrom(Color(settings.ownBackground), dark, accent)
        set != null -> paletteFrom(Color(if (dark) set.dark else set.light), dark, accent)
        else -> usual.with(accent)
    }
}

fun systemAccent(context: Context, dark: Boolean) =
    Color(context.getColor(if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600))

fun accentOf(context: Context, settings: Settings, theme: AddedTheme?, dark: Boolean): Color = when (settings.accent) {
    ACCENT_SYSTEM -> systemAccent(context, dark)
    ACCENT_OWN -> readable(Color(settings.ownAccent), dark)
    ACCENT_THEME -> theme?.let { readable(Color(it.highlight), dark) }
    else -> ACCENTS.getOrNull(settings.accent)?.let { readable(Color(it.second), dark) }
} ?: (if (dark) DarkPalette else LightPalette).accent

val FONTS = listOf(R.string.font_system to FontFamily.Default,
    R.string.font_narrow to FontFamily(Typeface.create("sans-serif-condensed", Typeface.NORMAL)),
    R.string.font_serif to FontFamily.Serif, R.string.font_mono to FontFamily.Monospace)

val LocalFont = staticCompositionLocalOf<FontFamily> { FontFamily.Default }
val LocalPalette = staticCompositionLocalOf { LightPalette }

@Composable
fun Label(text: String, modifier: Modifier = Modifier, color: Color = LocalPalette.current.text, size: TextUnit = 15.sp,
          weight: FontWeight = FontWeight.Normal, align: TextAlign = TextAlign.Start, lines: Int = 1,
          font: FontFamily = LocalFont.current) =
    BasicText(text, modifier, TextStyle(color = color, fontSize = size, fontWeight = weight, textAlign = align, fontFamily = font),
        maxLines = lines, overflow = TextOverflow.Ellipsis)

/**
 * The name of a site. One that is too long loses its beginning, not its end, which says whose site it is
 * ("accounts.google.com.<long>.evil.example").
 */
@Composable
fun SiteLabel(name: String, modifier: Modifier = Modifier, color: Color = LocalPalette.current.text, size: TextUnit = 15.sp, weight: FontWeight = FontWeight.Normal) {
    val cut = remember { mutableStateOf(false) }
    val fade = if (!cut.value) Modifier else Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        drawRect(Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black, endX = 24.dp.toPx()), blendMode = BlendMode.DstIn)
    }
    BasicText(name, modifier.then(fade).clipToBounds().layout { measurable, limits ->
        val whole = measurable.measure(limits.copy(minWidth = 0, maxWidth = Constraints.Infinity))
        val width = limits.constrainWidth(whole.width)
        cut.value = whole.width > width
        layout(width, whole.height) { whole.place(minOf(0, width - whole.width), 0) }
    }, TextStyle(color = color, fontSize = size, fontWeight = weight, fontFamily = LocalFont.current), maxLines = 1, softWrap = false)
}

private fun icon(path: String, filled: Boolean = false): ImageVector =
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).addPath(
        addPathNodes(path),
        fill = if (filled) SolidColor(Color.Black) else null,
        stroke = if (filled) null else SolidColor(Color.Black),
        strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()

object Icons {
    val bell = icon("M6 10a6 6 0 0 1 12 0c0 5 2 6 2 7H4c0-1 2-2 2-7M10 20a2 2 0 0 0 4 0")
    val search = icon("M10.5 4a6.5 6.5 0 1 0 0 13a6.5 6.5 0 1 0 0 -13M15.5 15.5L20 20")
    val back = icon("M14.5 5L7.5 12L14.5 19")
    val forward = icon("M9.5 5L16.5 12L9.5 19")
    val plus = icon("M12 5V19M5 12H19")
    val close = icon("M6.5 6.5L17.5 17.5M17.5 6.5L6.5 17.5")
    val reload = icon("M19 12a7 7 0 1 1 -2.05 -4.95L19 9M19 4.5V9H14.5")
    val minus = icon("M5 12H19")
    val up = icon("M5 14.5L12 7.5L19 14.5")
    val down = icon("M5 9.5L12 16.5L19 9.5")
    val check = icon("M5 12.5L10 17.5L19 7")
    val book = icon("M12 7C10 5.4 7 5 4 5.4V18.2C7 17.8 10 18.2 12 19.8C14 18.2 17 17.8 20 18.2V5.4C17 5 14 5.4 12 7V19.8")
    val home = icon("M4 11.2L12 4.5L20 11.2M6.2 9.6V19.2H17.8V9.6M10 19V14H14V19")
    val share = icon("M12 14.5V3.8M8 7.6L12 3.8L16 7.6M7 10.8H5.5V20.2H18.5V10.8H17")
    private const val STAR = "M12 3.9L14.5 9.1L20.2 9.9L16.1 13.9L17.1 19.6L12 16.9L6.9 19.6L7.9 13.9L3.8 9.9L9.5 9.1Z"
    val star = icon(STAR)
    val starred = icon(STAR, filled = true)
    val moon = icon("M19.5 14.2A8 8 0 1 1 9.8 4.5A6.4 6.4 0 0 0 19.5 14.2Z")
    val monitor = icon("M3.8 5H20.2V16H3.8ZM9 19.5H15M12 16V19.5")
    val translate = icon("M3.6 6.4H12.8M8.2 4.2V6.4M10.9 6.4C10.2 10 7.6 13 4 14.6M5.7 9.2C6.6 11.4 8.4 13.2 10.8 14.2M11.6 20L15.9 9.8L20.2 20M13 16.8H18.8")
    val ungroup = icon("M4 4H10.5V10.500H4ZM13.500 13.500H20V20H13.500ZM14.500 5.500L18.500 9.500M18.500 5.500L14.500 9.500")
    val floating = icon("M10.5 18.5H5.4A1.6 1.6 0 0 1 3.8 16.9V7.1A1.6 1.6 0 0 1 5.4 5.5H18.6A1.6 1.6 0 0 1 20.2 7.1V10M13.8 13.2H20.2V18.5H13.8Z")
    val speed = icon("M5.6 18.2A8.4 8.4 0 1 1 18.4 18.2M12 13.2L15.8 9M12 12a1.2 1.2 0 1 0 0 2.4a1.2 1.2 0 1 0 0 -2.4")
    val puzzle = icon("M10 6.5V6a2 2 0 1 1 4 0v.5h3.5a1 1 0 0 1 1 1V11H18a2 2 0 1 0 0 4h.5v3.5a1 1 0 0 1 -1 1H14V19a2 2 0 1 0 -4 0v.5H6.5a1 1 0 0 1 -1 -1V15H6a2 2 0 1 0 0 -4h-.5V7.5a1 1 0 0 1 1 -1Z")
    val clock = icon("M12 4a8 8 0 1 0 0 16a8 8 0 1 0 0 -16M12 7.8V12L14.8 13.8")
    val download = icon("M12 4V14.8M7.6 10.6L12 14.9L16.4 10.6M5 19.5H19")
    val sliders = icon("M4 8H11M17 8H20M4 16H7M13 16H20M14 5.4a2.6 2.6 0 1 0 0 5.2a2.6 2.6 0 1 0 0 -5.2M10 13.4a2.6 2.6 0 1 0 0 5.2a2.6 2.6 0 1 0 0 -5.2")
    val inPage = icon("M18.5 9V4H5.5V20H10.5M8.8 8H15M8.8 12H11M15.2 11.6a3.6 3.6 0 1 0 0 7.2a3.6 3.6 0 1 0 0 -7.2M17.9 17.9L20.5 20.5")
    val tabs = icon("M7.5 4.5H16.5A3 3 0 0 1 19.5 7.5V16.5A3 3 0 0 1 16.5 19.5H7.5A3 3 0 0 1 4.5 16.5V7.5A3 3 0 0 1 7.5 4.5Z")
    val bookmark = icon("M7 4H17A1.2 1.2 0 0 1 18.2 5.2V20L12 15.6L5.8 20V5.2A1.2 1.2 0 0 1 7 4Z")
    val folder = icon("M3.8 7A1.6 1.6 0 0 1 5.4 5.4H9.4L11.6 7.8H18.6A1.6 1.6 0 0 1 20.2 9.4V17A1.6 1.6 0 0 1 18.6 18.6H5.4A1.6 1.6 0 0 1 3.8 17Z")
    val shield = icon("M12 3.6L19 6.2V11.6C19 15.8 16.2 18.8 12 20.6C7.8 18.8 5 15.8 5 11.6V6.2ZM8.8 11.8L11.2 14.2L15.4 9.8")
    val vpn = icon("M12 3.6L19 6.2V11.6C19 15.8 16.2 18.8 12 20.6C7.8 18.8 5 15.8 5 11.6V6.2ZM12 8.8a1.7 1.7 0 1 0 0 3.4a1.7 1.7 0 1 0 0 -3.4M12 12.2V15.4")
    val fingerprint = icon("M5.6 9.2A7.2 7.2 0 0 1 19.2 11.4C19.2 13.6 19 15.4 18.6 17M4.8 14.8C5 13.8 4.900 12.6 4.900 11.4M8 18.600C8.600 16.600 8.500 14 8.500 11.400A3.600 3.600 0 0 1 15.700 11.400C15.700 14.600 15.400 17.200 14.600 19.800M12.100 11.400C12.100 14.800 12 17.600 11 20.400")
    val warning = icon("M12 4.4L20.4 19H3.6ZM12 10V14M12 16.4V16.5")
    val lock = icon("M7 10.6H17A1.4 1.4 0 0 1 18.4 12V18.4A1.4 1.4 0 0 1 17 19.8H7A1.4 1.4 0 0 1 5.6 18.4V12A1.4 1.4 0 0 1 7 10.6ZM8.4 10.6V7.8A3.6 3.6 0 0 1 15.600 7.8V10.6")
    val unlocked = icon("M7 10.6H17A1.4 1.4 0 0 1 18.4 12V18.4A1.4 1.4 0 0 1 17 19.8H7A1.4 1.4 0 0 1 5.6 18.4V12A1.4 1.4 0 0 1 7 10.6ZM8.4 10.6V7.4A3.6 3.6 0 0 1 15.200 6")
    val place = icon("M12 3.8A6.2 6.2 0 0 1 18.2 10C18.2 14 14.6 17.6 12 20.2C9.4 17.6 5.8 14 5.8 10A6.2 6.2 0 0 1 12 3.8ZM12 7.8a2.2 2.2 0 1 0 0 4.4a2.2 2.2 0 1 0 0 -4.4")
    val camera = icon("M5.4 6.8H13.6A1.8 1.8 0 0 1 15.4 8.6V15.4A1.8 1.8 0 0 1 13.6 17.2H5.4A1.8 1.8 0 0 1 3.6 15.4V8.6A1.8 1.8 0 0 1 5.4 6.8ZM15.4 10.8L20.4 7.8V16.2L15.4 13.2")
    val microphone = icon("M12 3.8A2.8 2.8 0 0 1 14.8 6.6V11.4A2.8 2.8 0 0 1 9.2 11.4V6.6A2.8 2.8 0 0 1 12 3.8ZM5.8 11.2A6.2 6.2 0 0 0 18.2 11.2M12 17.4V20.4M9 20.4H15")
    val drop = icon("M12 3.8C14.8 7.2 18 10.4 18 14.2A6 6 0 0 1 6 14.2C6 10.4 9.2 7.2 12 3.8ZM9.2 14.4A2.9 2.9 0 0 0 12 17.2")
    val bar = icon("M7.6 3.8H16.4A2 2 0 0 1 18.4 5.8V18.2A2 2 0 0 1 16.4 20.2H7.6A2 2 0 0 1 5.6 18.2V5.8A2 2 0 0 1 7.6 3.8ZM8.8 16.6H15.2")
    val picture = icon("M5.6 4.8H18.4A1.8 1.8 0 0 1 20.2 6.6V17.4A1.8 1.8 0 0 1 18.4 19.2H5.6A1.8 1.8 0 0 1 3.8 17.4V6.6A1.8 1.8 0 0 1 5.6 4.8ZM4.2 16.4L9 11.6L16.4 19M13.4 16L16 13.4L19.8 17.2M15.6 7.8a1.1 1.1 0 1 0 0 2.2a1.1 1.1 0 1 0 0 -2.2")
    val letters = icon("M3.6 18L8.4 6L13.2 18M5.2 14H11.6M20 11.6V18M20 14.8a2.9 2.9 0 1 1 -5.8 0a2.9 2.9 0 1 1 5.8 0")
    val eye = icon("M2.8 12C5 7.8 8.4 5.8 12 5.8S19 7.8 21.2 12C19 16.2 15.6 18.2 12 18.2S5 16.2 2.8 12ZM12 9.2a2.8 2.8 0 1 0 0 5.6a2.8 2.8 0 1 0 0 -5.6")
    val info = icon("M12 4a8 8 0 1 0 0 16a8 8 0 1 0 0 -16M12 11.2V16M12 8.1V8.2")
    val phone = icon("M7 3.5H17V20.5H7ZM12 8.8V15.2M8.8 12H15.2")
    val devices = icon("M9 17.6H3.6V6H18.400V8.600M12.600 11H20.400V20H12.600ZM16 17.400H17")
    val send = icon("M4 12L20 4.600L15.400 19.600L11.600 13.200ZM11.600 13.200L20 4.600")
    val sync = icon("M4.600 10.800A7.600 7.600 0 0 1 18.600 8.400M19 4.400V8.800H14.600M19.400 13.200A7.600 7.600 0 0 1 5.400 15.600M5 19.600V15.200H9.400")
    val globe = icon("M12 4a8 8 0 1 0 0 16a8 8 0 1 0 0 -16M4 12H20M12 4C9.2 6.4 8.4 9 8.4 12S9.2 17.6 12 20C14.8 17.6 15.6 15 15.6 12S14.8 6.4 12 4")
    val undo = icon("M8.4 5.2L4.6 9L8.4 12.8M4.6 9H14.4A5 5 0 0 1 14.4 19H9")
    val trash = icon("M4.8 7H19.2M9.4 7V4.4H14.6V7M6.6 7L7.6 19.6H16.4L17.4 7M10.2 10.6V16M13.8 10.6V16")
    val voice = icon("M4.4 9.6V14.4H7.6L12 18.4V5.6L7.6 9.6ZM15.2 9.2A4 4 0 0 1 15.2 14.8M17.6 6.6A7.6 7.6 0 0 1 17.6 17.4")
    val printer = icon("M7 8.6V4H17V8.6M7 16.4H5.2A1.6 1.6 0 0 1 3.6 14.8V10.2A1.6 1.6 0 0 1 5.2 8.6H18.8A1.6 1.6 0 0 1 20.4 10.2V14.8A1.6 1.6 0 0 1 18.8 16.4H17M7 13.6H17V20H7Z")
    val sun = icon("M12 7.8a4.2 4.2 0 1 0 0 8.4a4.2 4.2 0 1 0 0 -8.4M12 2.8v2M12 19.2v2M2.8 12h2M19.2 12h2M5.5 5.5l1.4 1.4M17.1 17.1l1.4 1.4M5.5 18.5l1.4 -1.4M17.1 6.9l1.4 -1.4")
    val sunCloud = icon("M9 5.6a3.4 3.4 0 1 0 0 6.8a3.4 3.4 0 1 0 0 -6.8M9 3v1.2M3 9h1.2M4.8 4.8l.9 .9M13.2 4.8l-.9 .9M10 19.5h7.5a3.3 3.3 0 0 0 0 -6.6h-.4A4.3 4.3 0 0 0 9 14.2a2.7 2.7 0 0 0 1 5.3Z")
    val cloud = icon("M7 18.5h10.5a4 4 0 0 0 .4 -8a5.6 5.6 0 0 0 -10.8 1.4A3.3 3.3 0 0 0 7 18.5Z")
    val fog = icon("M7 13.5h10.5a4 4 0 0 0 .4 -8a5.6 5.6 0 0 0 -10.8 1.4A3.3 3.3 0 0 0 7 13.5ZM4 17h16M6 20.5h12")
    val rain = icon("M7 15h10.5a4 4 0 0 0 .4 -8a5.6 5.6 0 0 0 -10.8 1.4A3.3 3.3 0 0 0 7 15ZM8.5 18l-1 2.5M12.500 18l-1 2.5M16.500 18l-1 2.5")
    val snow = icon("M7 15h10.5a4 4 0 0 0 .4 -8a5.6 5.6 0 0 0 -10.8 1.4A3.3 3.3 0 0 0 7 15ZM8.5 18.5h.01M12 20h.01M15.500 18.5h.01")
    val storm = icon("M7 14h10.5a4 4 0 0 0 .4 -8a5.6 5.6 0 0 0 -10.8 1.4A3.3 3.3 0 0 0 7 14ZM12.500 15l-2 3.5h3l-2 3.5")
    val play = icon("M8 5.2L18.4 12L8 18.8Z", filled = true)
    val pause = icon("M7.4 5.4H10.4V18.6H7.4ZM13.6 5.4H16.6V18.6H13.6Z", filled = true)
    val incognito = icon("M4 11.4H20M7 11.4L8.4 5.2L12 6.4L15.6 5.2L17 11.4M7.8 14a2.5 2.5 0 1 0 0 5a2.5 2.5 0 1 0 0 -5M16.2 14a2.5 2.5 0 1 0 0 5a2.5 2.5 0 1 0 0 -5M10.3 16.2C11.4 15.6 12.6 15.6 13.7 16.2")
    val bug = icon("M12 8a4 4 0 0 1 4 4V14.6a4 4 0 0 1 -8 0V12a4 4 0 0 1 4 -4M9.4 8.6L7.6 5.4M14.6 8.6L16.4 5.4M8 12H4.4M19.6 12H16M8.4 16.6L5.4 19M15.6 16.6L18.6 19M12 12V18")
    val code = icon("M8.4 7.4L3.8 12L8.4 16.6M15.6 7.4L20.2 12L15.6 16.6M13.4 5.6L10.6 18.4")
    val resize = icon("M9 5H5V9M5 5L19 19M15 19H19V15")
    val halves = icon("M4.4 5.4H19.6V18.6H4.4ZM12 5.4V18.6")
    val swap = icon("M5 8.6H18.6M15.2 5.2L18.6 8.6L15.2 12M19 15.4H5.4M8.8 12L5.4 15.4L8.8 18.8")
    val separate = icon("M9 12H3.6M6.4 9.2L3.6 12L6.4 14.8M15 12H20.4M17.6 9.2L20.4 12L17.6 14.8M12 5V19")
    val key = icon("M15.4 4a4.6 4.6 0 1 0 0 9.2a4.6 4.6 0 1 0 0 -9.2M12.1 11.9L4.4 19.6M7 17L9.4 19.4M16.5 7.4V7.5")
    val more = icon("M6 10.4a1.6 1.6 0 1 0 0 3.2a1.6 1.6 0 1 0 0 -3.2M12 10.4a1.6 1.6 0 1 0 0 3.2a1.6 1.6 0 1 0 0 -3.2" +
        "M18 10.4a1.6 1.6 0 1 0 0 3.2a1.6 1.6 0 1 0 0 -3.2", filled = true)
}

@Composable
fun Glyph(icon: ImageVector, size: Dp = 22.dp, tint: Color = LocalPalette.current.text) =
    Image(rememberVectorPainter(icon), null, Modifier.size(size), colorFilter = ColorFilter.tint(tint))

/** Taps dim what they press and push it in a little; there is no ripple. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.tap(role: Role = Role.Button, hold: (() -> Unit)? = null, action: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val press = remember { Animatable(0f) }
    LaunchedEffect(source) {
        var down: Job? = null
        source.interactions.collect {
            when (it) {
                is PressInteraction.Press -> down = launch { press.animateTo(1f, tween(70)) }
                // A quick tap is seen too.
                is PressInteraction.Release, is PressInteraction.Cancel -> launch {
                    down?.join()
                    press.animateTo(0f, tween(260))
                }
            }
        }
    }
    return this.graphicsLayer {
        alpha = 1 - .45f * press.value
        // About as far for a wide row as for a small button.
        val scale = 1 - press.value * minOf(.12f, 5.dp.toPx() / size.maxDimension)
        scaleX = scale
        scaleY = scale
    }.combinedClickable(source, null, role = role, onLongClick = hold, onClick = action)
}

/** A button with a text: the main one of its row is filled. */
@Composable
fun TextButton(text: String, modifier: Modifier = Modifier, main: Boolean = false, action: () -> Unit) {
    val palette = LocalPalette.current
    Box(modifier.clip(RoundedCornerShape(22.dp)).background(if (main) palette.accent else palette.field).tap(action = action)
        .heightIn(min = 44.dp).padding(horizontal = 14.dp, vertical = 10.dp), Alignment.Center) {
        Label(text, color = if (main) palette.onAccent else palette.text,
            weight = FontWeight.Medium)
    }
}

/** A field for a text. Private ones ask the keyboard to learn nothing from it. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TextInput(value: TextFieldValue, hint: String, modifier: Modifier = Modifier, keyboard: KeyboardOptions = KeyboardOptions.Default,
              secret: Boolean = false, isPrivate: Boolean = false, lines: Int = 1, actions: KeyboardActions = KeyboardActions.Default,
              onChange: (TextFieldValue) -> Unit) {
    val palette = LocalPalette.current
    val field = @Composable {
        Box(modifier, if (lines == 1) Alignment.CenterStart else Alignment.TopStart) {
            if (value.text.isEmpty()) Label(hint, color = palette.text2, size = 16.sp)
            BasicTextField(value, onChange, Modifier.fillMaxWidth(), textStyle = TextStyle(color = palette.text, fontSize = 16.sp, fontFamily = LocalFont.current),
                singleLine = lines == 1, maxLines = lines, cursorBrush = SolidColor(palette.accent), keyboardOptions = keyboard, keyboardActions = actions,
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None)
        }
    }
    if (!isPrivate) field()
    else InterceptPlatformTextInput({ request, next ->
        next.startInputMethod { info ->
            request.createInputConnection(info).also { info.imeOptions = info.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }
        }
    }, field)
}

@Composable
fun IconButton(icon: ImageVector, name: String, modifier: Modifier = Modifier, enabled: Boolean = true,
               tint: Color = LocalPalette.current.text, hold: (() -> Unit)? = null, action: () -> Unit) =
    Box((if (enabled) modifier.tap(hold = hold, action = action) else modifier.alpha(.35f)).size(44.dp)
            .semantics { contentDescription = name }, Alignment.Center) { Glyph(icon, tint = tint) }
