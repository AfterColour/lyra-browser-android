package io.github.aftercolour.lyra.ui

import android.widget.FrameLayout
import androidx.compose.animation.*
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.aftercolour.lyra.*
import io.github.aftercolour.lyra.R
import java.io.File
import org.json.JSONArray

private const val CHROME_STORE = "https://chromewebstore.google.com/category/extensions"
private const val FIREFOX_STORE = "https://addons.mozilla.org/firefox/extensions/"

/** The ways to get an extension. */
internal fun addExtensions(browser: Browser) = Sheet(browser.activity.getString(R.string.add_extension), listOf(
    R.string.chrome_store to { browser.newTab(CHROME_STORE); Unit },
    R.string.firefox_store to { browser.newTab(FIREFOX_STORE); Unit },
    R.string.from_file to { browser.activity.chooseFiles(arrayOf("*/*"), false) { files -> files?.firstOrNull()?.let { browser.addExtension(File(it)) } } }))

@Composable
private fun ExtensionIcon(icon: ImageBitmap?, size: Dp) =
    if (icon != null) Image(icon, null, Modifier.size(size)) else Glyph(Icons.puzzle, size, LocalPalette.current.text2)

@Composable
internal fun ExtensionList(browser: Browser) {
    val palette = LocalPalette.current
    val extensions = browser.extensions
    if (extensions.items.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(40.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Label(stringResource(R.string.no_extensions), color = palette.text2, align = TextAlign.Center, lines = 5)
            Spacer(Modifier.height(20.dp))
            TextButton(stringResource(R.string.chrome_store), main = true) { browser.newTab(CHROME_STORE) }
            Spacer(Modifier.height(10.dp))
            TextButton(stringResource(R.string.firefox_store)) { browser.newTab(FIREFOX_STORE) }
            Spacer(Modifier.height(10.dp))
            TextButton(stringResource(R.string.from_file)) { addExtensions(browser).actions.last().second() }
        }
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(extensions.items, key = { it.id }) { extension ->
            Row(Modifier.animateItem().fillMaxWidth().tap { browser.sheet = sheetFor(browser, extension) }.padding(start = 18.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.alpha(if (extension.enabled) 1f else .45f)) { ExtensionIcon(browser.extensionHost.actions.own(extension), 32.dp) }
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Label(extension.name, size = 16.sp, lines = 2)
                    Label(extension.version, color = palette.text2, size = 13.sp)
                }
                Box(Modifier.size(60.dp, 48.dp).tap(Role.Switch) { extensions.enable(extension, !extension.enabled) }
                    .semantics { toggleableState = ToggleableState(extension.enabled) }, Alignment.Center) { Switch(extension.enabled) }
            }
        }
    }
}

private fun sheetFor(browser: Browser, extension: Extension): Sheet {
    val host = browser.extensionHost
    val actions = mutableListOf<Pair<Int, () -> Unit>>()
    if (extension.enabled && extension.hasAction) actions += R.string.open to { browser.screen = null; host.actions.click(extension) }
    if (extension.enabled && extension.hasOptions) actions += R.string.extension_options to { host.open(extension, extension.manifest.options, false); Unit }
    browser.extensions.sourceOf(extension)?.let { actions += R.string.update to { browser.addExtension(it) } }
    actions += R.string.remove_button to {
        browser.sheet = Sheet(browser.activity.getString(R.string.remove_extension, extension.name), listOf(
            R.string.remove_button to { browser.extensions.remove(extension) }, R.string.cancel to {}))
    }
    return Sheet(extension.name, actions).apply { if (extension.enabled) more = host.actions.menu(Pressed(browser.selected?.url.orEmpty(), isAction = true), extension) }
}

/** The button of an extension, as a row of the menu. Holding the finger on it shows what else there is. */
@Composable
internal fun ExtensionItem(browser: Browser, extension: Extension, modifier: Modifier) {
    val actions = browser.extensionHost.actions
    val tab = browser.selected
    val on = actions.get(extension, "enabled", tab?.id) == true
    Row(modifier.fillMaxWidth().height(44.dp).tap(hold = { browser.menu = false; browser.sheet = sheetFor(browser, extension) }) { browser.menu = false; actions.click(extension) }
        .alpha(if (on) 1f else .45f).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        ExtensionIcon(actions.icon(extension, tab), 20.dp)
        Label(extension.name, Modifier.weight(1f).padding(start = 14.dp, end = 8.dp))
        val badge = actions.get(extension, "badgeText", tab?.id) as? String
        if (!badge.isNullOrBlank()) {
            val back = colorOf(actions.get(extension, "badgeColor", tab?.id))?.takeIf { it.alpha > 0 } ?: LocalPalette.current.accent
            Box(Modifier.clip(RoundedCornerShape(9.dp)).background(back).padding(horizontal = 7.dp, vertical = 2.dp)) {
                Label(badge.take(6), color = if (back.brightness > .6f) Color.Black else Color.White, size = 12.sp, weight = FontWeight.Medium)
            }
        }
    }
}

/** A color as extensions give it: four numbers, or a text for CSS. */
private fun colorOf(value: Any?): Color? = when (value) {
    is JSONArray -> Color(value.optInt(0), value.optInt(1), value.optInt(2), value.optInt(3, 255))
    is String -> runCatching {
        val hex = value.removePrefix("#").let { if (it.length in 3..4) it.map { c -> "$c$c" }.joinToString("") else it }
        Color(android.graphics.Color.parseColor(if (value.startsWith("#")) "#" + hex.drop(6) + hex.take(6) else value))
    }.getOrNull()
    else -> null
}

/** [Browser.extensionPage], from the bottom of the screen: as high as a pop-up is, or with room for the options. */
@Composable
internal fun ExtensionCard(browser: Browser) {
    val page = browser.extensionPage
    var last by remember { mutableStateOf<ExtensionPage?>(null) }
    if (page != null) SideEffect { last = page }
    val palette = LocalPalette.current
    val shape = RoundedCornerShape(24.dp)
    AnimatedVisibility(page != null, enter = fadeIn(tween(260)), exit = fadeOut(tween(200))) {
        Box(Modifier.fillMaxSize().background(Color(0x66000000)).clickable(null, null) { browser.extensionPage?.let(browser.extensionHost::close) })
    }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding(), Alignment.BottomCenter) {
        val most = maxOf(maxHeight - 76.dp, 80.dp)
        AnimatedVisibility(page != null, enter = slideInVertically(spring(.84f, 380f)) { it }, exit = slideOutVertically(tween(200, easing = LEAVE)) { it }) {
            val shown = page ?: last ?: return@AnimatedVisibility
            val high by animateDpAsState(if (!shown.isPopup) most else (if (shown.height > 0) shown.height else 240).dp.coerceIn(80.dp, most), spring(1f, 500f), label = "page")
            Column(Modifier.padding(10.dp).widthIn(max = if (shown.isPopup) 460.dp else 720.dp).fillMaxWidth().clip(shape).background(palette.card).border(1.dp, palette.line, shape)
                .clickable(null, null) {}) {
                Row(Modifier.fillMaxWidth().height(48.dp).padding(start = 16.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    ExtensionIcon(browser.extensionHost.actions.own(shown.extension), 20.dp)
                    Label(shown.extension.name, Modifier.weight(1f).padding(horizontal = 12.dp), weight = FontWeight.Medium)
                    if (shown.isPopup && shown.extension.hasOptions) IconButton(Icons.sliders, stringResource(R.string.extension_options), tint = palette.text2) {
                        browser.extensionHost.open(shown.extension, shown.extension.manifest.options, false)
                    }
                    IconButton(Icons.close, stringResource(R.string.done), tint = palette.text2) { browser.extensionHost.close(shown) }
                }
                AndroidView({ FrameLayout(it) }, Modifier.fillMaxWidth().height(high).background(Color.White)) { frame ->
                    if (shown === browser.extensionPage && shown.view.parent !== frame) {
                        (shown.view.parent as? FrameLayout)?.removeView(shown.view)
                        frame.removeAllViews()
                        frame.addView(shown.view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                        frame.post { shown.view.requestLayout(); frame.rootView.invalidate() }
                    }
                }
            }
        }
    }
}
