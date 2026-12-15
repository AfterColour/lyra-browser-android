package io.github.aftercolour.lyra.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.Tab
import io.github.aftercolour.lyra.siteOf

private class Suggestion(val title: String, val url: String, val tab: Tab?)

private fun suggestions(browser: Browser, typed: String): List<Suggestion> {
    val text = typed.trim()
    fun fits(title: String, url: String) = title.contains(text, true) || siteOf(url).contains(text, true)
    val tabs = browser.shownTabs.filter { it !== browser.selected }
        .mapNotNull { tab -> tab.url?.let { Suggestion(tab.title.ifBlank { siteOf(it) }, it, tab) } }
    val favorites = browser.store.favorites.map { Suggestion(it.name, it.url, null) }
    return (tabs + favorites).filter { fits(it.title, it.url) }.take(8)
}

/** The address being typed, next to the keyboard, with the open tabs and favorites that match it. */
@Composable
fun AddressEditor(browser: Browser, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    val focus = remember { FocusRequester() }
    val address = remember { browser.selected?.url.orEmpty() }
    var text by remember { mutableStateOf(TextFieldValue(address, TextRange(0, address.length))) }
    val found = suggestions(browser, if (text.text == address) "" else text.text)
    val top = browser.store.barOnTop
    LaunchedEffect(Unit) { focus.requestFocus() }

    val field: @Composable () -> Unit = {
        val shape = RoundedCornerShape(26.dp)
        Row(Modifier.padding(8.dp).fillMaxWidth().height(CAPSULE_HEIGHT).clip(shape).background(palette.card)
            .border(1.dp, palette.accent.copy(alpha = .6f), shape).padding(start = 18.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                if (text.text.isEmpty()) Label(stringResource(R.string.search_hint), color = palette.text2, size = 16.sp)
                BasicTextField(text, { text = it }, Modifier.fillMaxWidth().focusRequester(focus),
                    textStyle = TextStyle(color = palette.text, fontSize = 16.sp), singleLine = true,
                    cursorBrush = SolidColor(palette.accent),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { if (text.text.isNotBlank()) browser.open(text.text) }))
            }
            if (text.text.isNotEmpty())
                IconButton(Icons.close, stringResource(R.string.clear), tint = palette.text2) { text = TextFieldValue() }
        }
    }

    // The empty space around the list closes the editor.
    Column(modifier.background(palette.page).tap { browser.editing = false }.safeDrawingPadding()) {
        if (top) field()
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), reverseLayout = !top) {
            items(found) { item ->
                Row(Modifier.fillMaxWidth().tap { if (item.tab != null) browser.select(item.tab) else browser.open(item.url) }
                    .padding(horizontal = 18.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                    SiteIcon(browser, item.url, item.title, 36)
                    Column(Modifier.padding(start = 14.dp)) {
                        Label(item.title)
                        Label((if (item.tab != null) stringResource(R.string.tabs) + " · " else "") + siteOf(item.url),
                            color = palette.text2, size = 13.sp)
                    }
                }
            }
        }
        if (!top) field()
    }
}
