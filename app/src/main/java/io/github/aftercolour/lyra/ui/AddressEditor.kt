package io.github.aftercolour.lyra.ui

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.FAVORITES
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.bareAddress
import io.github.aftercolour.lyra.calculate
import io.github.aftercolour.lyra.destinationFor
import io.github.aftercolour.lyra.siteOf

/** [url] is the page whose icon the row has; without one it has a magnifying glass, or the [sign]. */
private class Suggestion(val title: String, val note: String, val url: String? = null, val sign: String? = null,
                         val action: () -> Unit)

private const val MAX_SHOWN = 9

/** What the typed text may mean, the likeliest first. Nothing is asked from the network for it. */
@Composable
private fun suggestions(browser: Browser, typed: String): List<Suggestion> {
    val text = typed.trim()
    val tabsName = stringResource(R.string.tabs)
    val favoritesName = stringResource(R.string.favorites)
    val bookmarksName = stringResource(R.string.bookmarks)
    val copyName = stringResource(R.string.calculated)
    val engine = browser.settings.search
    val destination = if (text.isEmpty()) null else destinationFor(text, engine, browser.settings.keywords)
    val searchNote = stringResource(R.string.search_with, destination?.engine ?: engine.name)
    val version = browser.history.version
    return remember(text, version, browser.tabs.size, browser.store.bookmarks.pages.size) {
        val first = mutableListOf<Suggestion>()
        if (destination != null) {
            if (destination.engine == null) {
                first += Suggestion(bareAddress(destination.url), siteOf(destination.url), destination.url) { browser.open(text) }
                first += Suggestion(text, searchNote) { browser.go(engine.url + Uri.encode(text)) }
            } else first += Suggestion(destination.query, searchNote) { browser.open(text) }
        }
        val result = calculate(text)
        if (result != null) first += Suggestion(result, copyName, sign = "=") {
            browser.editing = false
            browser.activity.copy(result.filterNot(Char::isWhitespace))
        }
        fun fits(title: String, url: String) = title.contains(text, true) || bareAddress(url).contains(text, true)
        val pages = mutableListOf<Suggestion>()
        for (tab in browser.shownTabs) {
            val url = tab.url ?: continue
            val title = tab.title.ifBlank { siteOf(url) }
            if (tab !== browser.selected && fits(title, url))
                pages += Suggestion(title, "$tabsName · ${siteOf(url)}", url) { browser.select(tab) }
        }
        for (item in browser.store.bookmarks.pages.sortedBy { it.folder != FAVORITES }) {
            val url = item.url ?: continue
            // With nothing typed, only the favorites: there can be thousands of others.
            if (if (text.isEmpty()) item.folder == FAVORITES else fits(item.name, url))
                pages += Suggestion(item.name, "${if (item.folder == FAVORITES) favoritesName else bookmarksName} · ${siteOf(url)}", url) { browser.go(url) }
        }
        val visited = if (text.isEmpty()) browser.history.newest().take(MAX_SHOWN) else browser.history.match(text, MAX_SHOWN)
        for (item in visited)
            pages += Suggestion(item.title.ifBlank { bareAddress(item.url) }, bareAddress(item.url), item.url) { browser.go(item.url) }
        val known = destination?.takeIf { it.engine == null }?.let { bareAddress(it.url) }
        first + pages.filter { bareAddress(it.url.orEmpty()) != known }.distinctBy { bareAddress(it.url.orEmpty()) }
            .take(MAX_SHOWN - first.size)
    }
}

/** The address being typed, next to the keyboard, with what it may mean. */
@Composable
fun AddressEditor(browser: Browser, modifier: Modifier = Modifier) {
    val palette = LocalPalette.current
    val focus = remember { FocusRequester() }
    val address = remember { browser.selected?.url.orEmpty() }
    var text by remember { mutableStateOf(TextFieldValue(address, TextRange(0, address.length))) }
    val found = suggestions(browser, if (text.text == address) "" else text.text)
    val list = rememberLazyListState()
    val bar = browser.settings.bar
    val top = bar.top
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(text.text) { list.scrollToItem(0) }

    val field: @Composable () -> Unit = {
        val shape = RoundedCornerShape(bar.corner.dp)
        Row(Modifier.padding(8.dp).fillMaxWidth().height(bar.height.dp).clip(shape).background(palette.card)
            .border(1.dp, palette.accent.copy(alpha = .6f), shape).padding(start = 18.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            TextInput(text, stringResource(R.string.search_hint), Modifier.weight(1f).focusRequester(focus),
                KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                isPrivate = browser.selected?.isPrivate == true,
                actions = KeyboardActions(onGo = { if (text.text.isNotBlank()) browser.open(text.text) })) { text = it }
            if ((text.text.isEmpty() || text.text == address) && browser.activity.canListen)
                IconButton(Icons.microphone, stringResource(R.string.speak), tint = palette.text2) { browser.activity.listen() }
            if (text.text.isNotEmpty())
                IconButton(Icons.close, stringResource(R.string.clear), tint = palette.text2) { text = TextFieldValue() }
        }
    }

    // The empty space around the list closes the editor.
    Column(modifier.background(palette.page).tap { browser.editing = false }.safeDrawingPadding()) {
        if (top) field()
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, reverseLayout = !top) {
            itemsIndexed(found) { i, item ->
                Row(Modifier.arrive(i).fillMaxWidth().tap(action = item.action).padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (item.url != null) SiteIcon(browser, item.url, siteOf(item.url), 36)
                    else Box(Modifier.size(36.dp), Alignment.Center) {
                        if (item.sign != null) Label(item.sign, size = 22.sp, color = palette.accent)
                        else Glyph(Icons.search, tint = palette.accent)
                    }
                    Column(Modifier.padding(start = 14.dp)) {
                        Label(item.title)
                        Label(item.note, color = palette.text2, size = 13.sp)
                    }
                }
            }
        }
        if (!top) field()
    }
}
