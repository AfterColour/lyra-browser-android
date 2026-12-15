package io.github.aftercolour.lyra.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.Notice
import io.github.aftercolour.lyra.Question
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.Sheet
import kotlinx.coroutines.delay

private val CARD = RoundedCornerShape(24.dp)

@Composable
fun QuestionCard(browser: Browser, question: Question) = key(question) {
    val palette = LocalPalette.current
    var name by remember { mutableStateOf(TextFieldValue()) }
    var password by remember { mutableStateOf(TextFieldValue()) }
    val agree = { browser.answer(question, true, name.text, password.text) }
    Column(Modifier.padding(bottom = 8.dp).widthIn(max = 460.dp).fillMaxWidth().shadow(12.dp, CARD).clip(CARD)
        .background(palette.card).border(1.dp, palette.line, CARD).clickable(null, null) {}.padding(18.dp)) {
        Label(question.title, size = 17.sp, weight = FontWeight.Medium, lines = 3)
        Spacer(Modifier.height(4.dp))
        Label(question.text, color = palette.text2, lines = 3)
        if (question.signIn) {
            val field = Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(palette.field)
                .heightIn(min = 46.dp).padding(horizontal = 14.dp)
            TextInput(name, stringResource(R.string.user_name), field, isPrivate = question.tab.isPrivate,
                keyboard = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Next)) { name = it }
            TextInput(password, stringResource(R.string.password), field, secret = true, isPrivate = true,
                keyboard = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                actions = KeyboardActions(onGo = { agree() })) { password = it }
        }
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.spacedBy(10.dp, Alignment.End)) {
            // Asking for the choice itself: leaving the card with Back decides nothing.
            TextButton(stringResource(question.no)) { browser.answer(question, false) }
            TextButton(stringResource(question.yes), main = true, action = agree)
        }
    }
}

@Composable
fun FindBar(browser: Browser) {
    val palette = LocalPalette.current
    val focus = remember { FocusRequester() }
    var text by remember { mutableStateOf(TextFieldValue()) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    // Not for every letter of a word that is being typed.
    LaunchedEffect(text.text) {
        delay(150)
        browser.find(text.text)
    }
    Row(Modifier.widthIn(max = 560.dp).fillMaxWidth().height(CAPSULE_HEIGHT).shadow(8.dp, CARD).clip(CARD)
        .background(palette.card).border(1.dp, palette.line, CARD).padding(start = 18.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        TextInput(text, stringResource(R.string.find), Modifier.weight(1f).focusRequester(focus),
            KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
            isPrivate = browser.selected?.isPrivate == true,
            actions = KeyboardActions(onSearch = { browser.findNext(true) })) { text = it }
        val count = browser.matches
        if (count != null && text.text.isNotEmpty())
            Label(if (count == 0) stringResource(R.string.find_none) else if (count >= 1000) "999+" else "$count",
                Modifier.padding(horizontal = 8.dp), palette.text2, 14.sp)
        val some = (count ?: 0) > 0
        IconButton(Icons.up, stringResource(R.string.previous), enabled = some) { browser.findNext(false) }
        IconButton(Icons.down, stringResource(R.string.next), enabled = some) { browser.findNext(true) }
        IconButton(Icons.close, stringResource(R.string.done)) { browser.endFind() }
    }
}

@Composable
fun NoticePill(browser: Browser, modifier: Modifier = Modifier) {
    val notice = browser.notice
    var last by remember { mutableStateOf<Notice?>(null) }
    LaunchedEffect(notice) {
        if (notice == null) return@LaunchedEffect
        last = notice
        // An update is offered once a day, so there is time to notice it.
        delay(if (notice.long) 12_000 else 5000)
        browser.notice = null
    }
    AnimatedVisibility(notice != null, modifier, fadeIn() + slideInVertically { it / 2 }, fadeOut() + slideOutVertically { it / 2 }) {
        val shown = notice ?: last ?: return@AnimatedVisibility
        val shape = RoundedCornerShape(22.dp)
        // Light on dark pages and dark on light ones, as a system message is.
        val colors = if (LocalPalette.current.dark) LightPalette else DarkPalette
        Row(Modifier.widthIn(max = 460.dp).shadow(8.dp, shape).clip(shape).background(colors.card).tap {
            browser.notice = null
            shown.run()
        }.padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(shown.text, Modifier.weight(1f, false), colors.text, 14.sp, lines = 2)
            if (shown.action != null) Label(stringResource(shown.action), Modifier.padding(start = 16.dp), colors.accent, 14.sp,
                FontWeight.Medium)
        }
    }
}

/** The actions of [Browser.sheet], at the bottom of the screen. A tap beside them closes it. */
@Composable
fun SheetCard(browser: Browser) {
    val sheet = browser.sheet
    var last by remember { mutableStateOf<Sheet?>(null) }
    if (sheet != null) SideEffect { last = sheet }
    AnimatedVisibility(sheet != null, enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.fillMaxSize().background(Color(0x66000000)).clickable(null, null) { browser.sheet = null })
    }
    Box(Modifier.fillMaxSize(), Alignment.BottomCenter) {
        AnimatedVisibility(sheet != null, enter = fadeIn() + slideInVertically { it / 2 }, exit = fadeOut() + slideOutVertically { it / 2 }) {
            val shown = sheet ?: last ?: return@AnimatedVisibility
            val palette = LocalPalette.current
            Column(Modifier.safeDrawingPadding().padding(10.dp).widthIn(max = 460.dp).fillMaxWidth().clip(CARD)
                .background(palette.card).border(1.dp, palette.line, CARD).clickable(null, null) {}
                .verticalScroll(rememberScrollState()).padding(10.dp)) {
                Label(shown.title, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), palette.text2, 14.sp, lines = 2)
                for ((name, action) in shown.actions)
                    Box(Modifier.fillMaxWidth().height(48.dp).tap { browser.sheet = null; action() }.padding(horizontal = 12.dp),
                        Alignment.CenterStart) { Label(stringResource(name), size = 16.sp) }
            }
        }
    }
}
