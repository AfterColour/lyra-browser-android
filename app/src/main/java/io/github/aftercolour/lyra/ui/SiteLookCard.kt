package io.github.aftercolour.lyra.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.*
import io.github.aftercolour.lyra.R
import kotlin.math.roundToInt

private val COLOR_NAMES = listOf(R.string.as_site, R.string.reader_sepia, R.string.look_gray, R.string.theme_dark, R.string.look_own)
private val FONT_NAMES = listOf(R.string.as_site to FontFamily.Default, R.string.reader_sans to FontFamily.SansSerif,
    R.string.reader_serif to FontFamily.Serif, R.string.look_mono to FontFamily.Monospace)
private val SHADE_NAMES = listOf(R.string.look_background, R.string.look_text, R.string.look_links)

/** The colors, the font and the size of the text of the site. The page above it follows, and can be scrolled meanwhile. */
@Composable
fun SiteLookCard(browser: Browser, shown: Boolean, most: Dp, modifier: Modifier) =
    AnimatedVisibility(shown, modifier, slideInVertically(spring(.86f, 380f)) { it } + fadeIn(tween(160)),
        slideOutVertically(tween(200, easing = LEAVE)) { it } + fadeOut(tween(200))) {
        val tab = browser.selected ?: return@AnimatedVisibility
        val palette = LocalPalette.current
        val look = browser.lookOf(tab)
        val choose = { next: SiteLook -> browser.setLook(tab, next) }
        Column(Modifier.safeDrawingPadding().padding(10.dp).widthIn(max = 460.dp).fillMaxWidth().heightIn(max = most).shadow(12.dp, CARD).clip(CARD)
            .background(palette.card).border(1.dp, palette.line, CARD).clickable(null, null) {}) {
            Row(Modifier.padding(start = 18.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Label(stringResource(R.string.site_look), size = 17.sp, weight = FontWeight.Medium)
                    Label(siteOf(tab.url.orEmpty()), color = palette.text2, size = 13.sp)
                }
                if (!look.isPlain) {
                    IconButton(Icons.undo, stringResource(R.string.look_reset)) { choose(look.copy(colors = 0, font = 0, size = 100)) }
                    HoldToCompare(browser, tab)
                }
                IconButton(Icons.close, stringResource(R.string.done)) { browser.styling = false }
            }
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 10.dp)) {
                Tiles(COLOR_NAMES.size, 68.dp) { width ->
                    COLOR_NAMES.forEachIndexed { i, name ->
                        val colors = look.copy(colors = i).pageColors
                        Choice(stringResource(name), look.colors == i, width, 44.dp, 14.dp, choose = { choose(look.copy(colors = i)) }) {
                            Box(Modifier.matchParentSize().background(colors?.let { Color(it.background) } ?: palette.field))
                            if (colors == null) Glyph(Icons.globe, 20.dp, palette.text2)
                            else Row(verticalAlignment = Alignment.CenterVertically) {
                                Label("Aa", color = Color(colors.text), weight = FontWeight.Medium)
                                Box(Modifier.padding(start = 6.dp).size(9.dp).clip(CircleShape).background(Color(colors.links)))
                            }
                        }
                    }
                }
                AnimatedVisibility(look.colors == LOOK_OWN) {
                    Column {
                        var picked by remember { mutableIntStateOf(0) }
                        Segments(SHADE_NAMES.map { stringResource(it) }, picked, Modifier.padding(horizontal = 16.dp).fillMaxWidth()) { picked = it }
                        key(picked) {
                            ColorPicker(look.own.toList()[picked]) { color ->
                                val now = browser.lookOf(tab)
                                browser.setLook(tab, now.copy(own = when (picked) {
                                    0 -> now.own.copy(background = color)
                                    1 -> now.own.copy(text = color)
                                    else -> now.own.copy(links = color)
                                }))
                            }
                        }
                    }
                }
                Tiles(FONT_NAMES.size, 86.dp) { width ->
                    FONT_NAMES.forEachIndexed { i, (name, font) ->
                        Choice(stringResource(name), look.font == i, width, 44.dp, 14.dp, choose = { choose(look.copy(font = i)) }) {
                            Box(Modifier.matchParentSize().background(palette.field))
                            if (i == 0) Glyph(Icons.globe, 20.dp, palette.text2) else Label("Aa", size = 18.sp, font = font)
                        }
                    }
                }
                SliderRow(R.string.look_size, look.size, LOOK_SIZES, "%") {
                    val size = (it / 5f).roundToInt() * 5
                    val now = browser.lookOf(tab)
                    if (size != now.size) browser.setLook(tab, now.copy(size = size))
                }
            }
        }
    }

/** A row of so many choices, each as wide as it may be at [most], and narrower where the screen is. */
@Composable
private fun Tiles(count: Int, most: Dp, content: @Composable RowScope.(Dp) -> Unit) =
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
        val width = minOf(most, (maxWidth - 6.dp * (count - 1)) / count)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { content(width) }
    }

/** Shows the page as the site made it while a finger is on the button. */
@Composable
private fun HoldToCompare(browser: Browser, tab: Tab) {
    val palette = LocalPalette.current
    val name = stringResource(R.string.look_compare)
    var held by remember { mutableStateOf(false) }
    Box(Modifier.size(44.dp).clip(CircleShape).background(if (held) palette.field else Color.Transparent).semantics { contentDescription = name }
        .pointerInput(tab) {
            awaitEachGesture {
                awaitFirstDown()
                held = true
                browser.holdLook(tab, true)
                try {
                    waitForUpOrCancellation()
                } finally {
                    held = false
                    browser.holdLook(tab, false)
                }
            }
        }, Alignment.Center) { Glyph(Icons.eye, tint = if (held) palette.accent else palette.text) }
}
