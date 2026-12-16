package io.github.aftercolour.lyra.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.*
import io.github.aftercolour.lyra.R

/** The name of a folder of bookmarks. */
@Composable
fun folderName(browser: Browser, folder: Long) = when (folder) {
    FAVORITES -> stringResource(R.string.favorites)
    BOOKMARKS -> stringResource(R.string.bookmarks)
    else -> browser.store.bookmarks[folder]?.name.orEmpty()
}

@Composable
fun BookmarkList(browser: Browser) {
    val palette = LocalPalette.current
    val bookmarks = browser.store.bookmarks
    var text by remember { mutableStateOf(TextFieldValue()) }
    TextInput(text, stringResource(R.string.search_bookmarks), Modifier.padding(horizontal = 12.dp).fillMaxWidth()
        .clip(RoundedCornerShape(22.dp)).background(palette.field).height(44.dp).padding(horizontal = 18.dp),
        KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search)) { text = it }
    val typed = text.text.trim()
    if (typed.isNotEmpty()) {
        val found = bookmarks.pages.filter { it.name.contains(typed, true) || it.url?.contains(typed, true) == true }
        if (found.isEmpty()) Nothing(R.string.nothing_found)
        else LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) { items(found, key = { it.id }) { BookmarkRow(browser, it, Modifier.animateItem()) } }
        return
    }
    AnimatedContent(browser.folder, transitionSpec = {
        // Into a folder from the side, and back out of it to that side.
        val deeper = if (targetState == BOOKMARKS || bookmarks[initialState]?.folder == targetState) -1 else 1
        slideInHorizontally(tween(340, easing = ARRIVE)) { it * deeper } togetherWith slideOutHorizontally(tween(340, easing = ARRIVE)) { -it * deeper }
    }, label = "folder") { folder ->
        val inside = bookmarks.inside(folder)
        if (inside.isEmpty() && folder != BOOKMARKS) return@AnimatedContent Nothing(R.string.folder_empty)
        LazyColumn(Modifier.fillMaxSize().padding(top = 8.dp)) {
            if (folder == BOOKMARKS) item(FAVORITES) {
                FolderRow(stringResource(R.string.favorites), bookmarks.inside(FAVORITES).size, true, Modifier.animateItem()) { browser.folder = FAVORITES }
            }
            items(inside, key = { it.id }) { BookmarkRow(browser, it, Modifier.animateItem()) }
            if (inside.isEmpty()) item("none") {
                Label(stringResource(R.string.no_bookmarks), Modifier.padding(horizontal = 18.dp, vertical = 14.dp), palette.text2, lines = 5)
            }
        }
    }
}

@Composable
private fun FolderRow(name: String, count: Int, isFavorites: Boolean, modifier: Modifier, hold: (() -> Unit)? = null, open: () -> Unit) {
    val palette = LocalPalette.current
    Row(modifier.fillMaxWidth().tap(hold = hold, action = open).padding(start = 18.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        SignTile(Sign(if (isFavorites) Icons.starred else Icons.folder, if (isFavorites) SIGN_YELLOW else SIGN_BLUE))
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Label(name)
            Label(pluralStringResource(R.plurals.bookmark_count, count, count), color = palette.text2, size = 13.sp)
        }
        if (hold != null) IconButton(Icons.more, stringResource(R.string.menu), tint = palette.text2, action = hold)
    }
}

@Composable
private fun BookmarkRow(browser: Browser, item: Bookmark, modifier: Modifier) {
    val palette = LocalPalette.current
    val actions = { browser.showActions(item) }
    val url = item.url
        ?: return FolderRow(item.name, browser.store.bookmarks.inside(item.id).size, false, modifier, actions) { browser.folder = item.id }
    Row(modifier.fillMaxWidth().tap(hold = actions) { browser.go(url) }.padding(start = 18.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        SiteIcon(browser, url, siteOf(url), 36)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 8.dp)) {
            Label(item.name)
            Label(bareAddress(url), color = palette.text2, size = 13.sp)
        }
        IconButton(Icons.more, stringResource(R.string.menu), tint = palette.text2, action = actions)
    }
}
