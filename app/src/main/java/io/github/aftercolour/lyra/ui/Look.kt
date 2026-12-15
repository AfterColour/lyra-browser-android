package io.github.aftercolour.lyra.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Lyra's colors, the same as in Lyra for Windows. */
@Immutable
class Palette(val page: Color, val side: Color, val card: Color, val line: Color, val text: Color, val text2: Color,
              val accent: Color, val field: Color, val dark: Boolean)

val LightPalette = Palette(Color(0xFFFAFBFC), Color(0xFFE8EBF0), Color(0xFFFFFFFF), Color(0xFFE2E5EA),
    Color(0xFF1B1D21), Color(0xFF59606B), Color(0xFF8A4FBF), Color(0x0D000000), false)
val DarkPalette = Palette(Color(0xFF18191C), Color(0xFF1E2024), Color(0xFF25272C), Color(0xFF34373E),
    Color(0xFFECEDEF), Color(0xFFA6ABB4), Color(0xFFCDA9F0), Color(0x14FFFFFF), true)
/** On the night sky of the start page. */
val SkyPalette = Palette(Color(0xFF1C1445), Color(0xFF1C1445), Color(0xF0282054), Color(0x1FFFFFFF),
    Color(0xFFF4F2FF), Color(0xFFB9B2DC), Color(0xFFCDA9F0), Color(0x14FFFFFF), true)

val LocalPalette = staticCompositionLocalOf { LightPalette }

@Composable
fun Label(text: String, modifier: Modifier = Modifier, color: Color = LocalPalette.current.text, size: TextUnit = 15.sp,
          weight: FontWeight = FontWeight.Normal, align: TextAlign = TextAlign.Start, lines: Int = 1) =
    BasicText(text, modifier, TextStyle(color = color, fontSize = size, fontWeight = weight, textAlign = align),
        maxLines = lines, overflow = TextOverflow.Ellipsis)

private fun icon(path: String, filled: Boolean = false): ImageVector =
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f).addPath(
        addPathNodes(path),
        fill = if (filled) SolidColor(Color.Black) else null,
        stroke = if (filled) null else SolidColor(Color.Black),
        strokeLineWidth = 1.7f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round).build()

object Icons {
    val search = icon("M10.5 4a6.5 6.5 0 1 0 0 13a6.5 6.5 0 1 0 0 -13M15.5 15.5L20 20")
    val back = icon("M14.5 5L7.5 12L14.5 19")
    val forward = icon("M9.5 5L16.5 12L9.5 19")
    val plus = icon("M12 5V19M5 12H19")
    val close = icon("M6.5 6.5L17.5 17.5M17.5 6.5L6.5 17.5")
    val reload = icon("M19 12a7 7 0 1 1 -2.05 -4.95L19 9M19 4.5V9H14.5")
    val more = icon("M6 10.4a1.6 1.6 0 1 0 0 3.2a1.6 1.6 0 1 0 0 -3.2M12 10.4a1.6 1.6 0 1 0 0 3.2a1.6 1.6 0 1 0 0 -3.2" +
        "M18 10.4a1.6 1.6 0 1 0 0 3.2a1.6 1.6 0 1 0 0 -3.2", filled = true)
}

@Composable
fun Glyph(icon: ImageVector, size: Dp = 22.dp, tint: Color = LocalPalette.current.text) =
    Image(rememberVectorPainter(icon), null, Modifier.size(size), colorFilter = ColorFilter.tint(tint))

/** Taps dim what they press; there is no ripple. */
@Composable
fun Modifier.tap(role: Role = Role.Button, action: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    return this.alpha(if (pressed) .55f else 1f).clickable(source, null, role = role, onClick = action)
}

@Composable
fun IconButton(icon: ImageVector, name: String, modifier: Modifier = Modifier, enabled: Boolean = true,
               tint: Color = LocalPalette.current.text, action: () -> Unit) =
    Box((if (enabled) modifier.tap(action = action) else modifier.alpha(.35f)).size(44.dp)
            .semantics { contentDescription = name }, Alignment.Center) { Glyph(icon, tint = tint) }
