package io.github.aftercolour.lyra.ui

import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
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
    val minus = icon("M5 12H19")
    val up = icon("M5 14.5L12 7.5L19 14.5")
    val down = icon("M5 9.5L12 16.5L19 9.5")
    val check = icon("M5 12.5L10 17.5L19 7")
    val book = icon("M12 7C10 5.4 7 5 4 5.4V18.2C7 17.8 10 18.2 12 19.8C14 18.2 17 17.8 20 18.2V5.4C17 5 14 5.4 12 7V19.8")
    val more = icon("M6 10.4a1.6 1.6 0 1 0 0 3.2a1.6 1.6 0 1 0 0 -3.2M12 10.4a1.6 1.6 0 1 0 0 3.2a1.6 1.6 0 1 0 0 -3.2" +
        "M18 10.4a1.6 1.6 0 1 0 0 3.2a1.6 1.6 0 1 0 0 -3.2", filled = true)
}

@Composable
fun Glyph(icon: ImageVector, size: Dp = 22.dp, tint: Color = LocalPalette.current.text) =
    Image(rememberVectorPainter(icon), null, Modifier.size(size), colorFilter = ColorFilter.tint(tint))

/** Taps dim what they press; there is no ripple. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.tap(role: Role = Role.Button, hold: (() -> Unit)? = null, action: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    return this.alpha(if (pressed) .55f else 1f)
        .combinedClickable(source, null, role = role, onLongClick = hold, onClick = action)
}

/** A button with a text: the main one of its row is filled. */
@Composable
fun TextButton(text: String, modifier: Modifier = Modifier, main: Boolean = false, action: () -> Unit) {
    val palette = LocalPalette.current
    Box(modifier.clip(RoundedCornerShape(22.dp)).background(if (main) palette.accent else palette.field).tap(action = action)
        .heightIn(min = 44.dp).padding(horizontal = 20.dp, vertical = 10.dp), Alignment.Center) {
        Label(text, color = if (!main) palette.text else if (palette.dark) Color(0xFF1B1330) else Color.White,
            weight = FontWeight.Medium)
    }
}

/** A field for one line of text. Private ones ask the keyboard to learn nothing from it. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TextInput(value: TextFieldValue, hint: String, modifier: Modifier = Modifier, keyboard: KeyboardOptions = KeyboardOptions.Default,
              secret: Boolean = false, isPrivate: Boolean = false, actions: KeyboardActions = KeyboardActions.Default,
              onChange: (TextFieldValue) -> Unit) {
    val palette = LocalPalette.current
    val field = @Composable {
        Box(modifier, Alignment.CenterStart) {
            if (value.text.isEmpty()) Label(hint, color = palette.text2, size = 16.sp)
            BasicTextField(value, onChange, Modifier.fillMaxWidth(), textStyle = TextStyle(color = palette.text, fontSize = 16.sp),
                singleLine = true, cursorBrush = SolidColor(palette.accent), keyboardOptions = keyboard, keyboardActions = actions,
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
               tint: Color = LocalPalette.current.text, action: () -> Unit) =
    Box((if (enabled) modifier.tap(action = action) else modifier.alpha(.35f)).size(44.dp)
            .semantics { contentDescription = name }, Alignment.Center) { Glyph(icon, tint = tint) }
