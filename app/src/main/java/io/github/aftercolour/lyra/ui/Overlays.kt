package io.github.aftercolour.lyra.ui

import android.view.WindowManager
import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.Form
import io.github.aftercolour.lyra.Notice
import io.github.aftercolour.lyra.Question
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.Sheet
import kotlinx.coroutines.delay

private val CARD = RoundedCornerShape(24.dp)

/** The questions of the page, each as the one before it is answered. */
@Composable
fun Questions(browser: Browser, question: Question?) {
    var last by remember { mutableStateOf<Question?>(null) }
    if (question != null) SideEffect { last = question }
    AnimatedVisibility(question != null, enter = fadeIn(tween(160)) + slideInVertically(spring(.8f, 380f)) { it / 2 } + scaleIn(spring(.8f, 380f), .9f),
        exit = fadeOut(tween(140)) + scaleOut(tween(160), .92f)) {
        // The room is for the shadow, which a half-transparent layer cuts off.
        Box(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) { QuestionCard(browser, question ?: last ?: return@Box) }
    }
}

@Composable
private fun QuestionCard(browser: Browser, question: Question) = key(question) {
    val palette = LocalPalette.current
    var name by remember { mutableStateOf(TextFieldValue()) }
    var password by remember { mutableStateOf(TextFieldValue()) }
    val agree = { browser.answer(question, true, name.text, password.text) }
    Column(Modifier.widthIn(max = 460.dp).fillMaxWidth().shadow(12.dp, CARD).clip(CARD)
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
        val other = question.other
        if (other != null) Box(Modifier.padding(top = 4.dp).height(40.dp).tap { other.second(); browser.answer(question, false) }, Alignment.CenterStart) {
            Label(stringResource(other.first), color = palette.accent, weight = FontWeight.Medium)
        }
        Row(Modifier.fillMaxWidth().padding(top = if (other != null) 6.dp else 16.dp), Arrangement.spacedBy(10.dp, Alignment.End)) {
            // Asking for the choice itself: leaving the card with Back decides nothing.
            TextButton(stringResource(question.no)) { browser.answer(question, false) }
            TextButton(stringResource(question.yes), main = true, action = agree)
        }
    }
}

/** What moves the reading aloud. */
@Composable
fun SpeakerBar(browser: Browser) {
    val palette = LocalPalette.current
    val speaker = browser.speaker
    AnimatedVisibility(speaker.isOpen, enter = fadeIn(tween(160)) + slideInVertically(spring(.8f, 380f)) { it / 2 } + scaleIn(spring(.8f, 380f), .9f),
        exit = fadeOut(tween(140)) + scaleOut(tween(160), .92f)) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 8.dp).shadow(8.dp, CARD).clip(CARD).background(palette.card).border(1.dp, palette.line, CARD)
            .clickable(null, null) {}.padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            val speed = browser.settings.speechSpeed
            val speedName = stringResource(R.string.speed)
            Box(Modifier.width(54.dp).height(44.dp).tap { speaker.nextSpeed() }.semantics { contentDescription = speedName }, Alignment.Center) {
                Label((if (speed % 100 == 0) "${speed / 100}" else "${speed / 100f}") + "×", color = palette.text2, size = 14.sp, weight = FontWeight.Medium)
            }
            IconButton(Icons.up, stringResource(R.string.previous)) { speaker.skip(-1) }
            val name = stringResource(if (speaker.isPlaying) R.string.pause else R.string.play)
            Box(Modifier.size(44.dp).tap { speaker.toggle() }.semantics { contentDescription = name }, Alignment.Center) {
                AnimatedContent(speaker.isPlaying, transitionSpec = { (fadeIn(tween(160)) + scaleIn(tween(200), .5f)) togetherWith (fadeOut(tween(120)) + scaleOut(tween(160), .5f)) },
                    label = "play") { Glyph(if (it) Icons.pause else Icons.play, 24.dp, palette.accent) }
            }
            IconButton(Icons.down, stringResource(R.string.next)) { speaker.skip(1) }
            IconButton(Icons.close, stringResource(R.string.done), tint = palette.text2) { speaker.stop() }
        }
    }
}

/** [Browser.form], in the middle of what the keyboard leaves. A tap beside it closes it. */
@Composable
fun FormCard(browser: Browser) {
    val form = browser.form
    var last by remember { mutableStateOf<Form?>(null) }
    if (form != null) SideEffect { last = form }
    AnimatedVisibility(form != null, enter = fadeIn(tween(220)), exit = fadeOut(tween(160))) {
        Box(Modifier.fillMaxSize().background(Color(0x66000000)).clickable(null, null) { browser.form = null })
    }
    Box(Modifier.fillMaxSize().safeDrawingPadding(), Alignment.Center) {
        AnimatedVisibility(form != null, enter = fadeIn(tween(160)) + scaleIn(spring(.8f, 420f), .88f), exit = fadeOut(tween(130)) + scaleOut(tween(160), .94f)) {
            val shown = form ?: last ?: return@AnimatedVisibility
            key(shown) {
                val palette = LocalPalette.current
                if (shown.secret) DisposableEffect(Unit) {
                    browser.activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    onDispose { browser.activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
                }
                val texts = remember { shown.fields.map { mutableStateOf(TextFieldValue(it.second, TextRange(it.second.length))) } }
                var wrong by remember { mutableStateOf(false) }
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { if (shown.fields.isNotEmpty()) focus.requestFocus() }
                val finish = { if (shown.done(texts.map { it.value.text })) browser.form = null else wrong = true }
                Column(Modifier.padding(16.dp).widthIn(max = 420.dp).fillMaxWidth().shadow(12.dp, CARD).clip(CARD).background(palette.card)
                    .border(1.dp, palette.line, CARD).clickable(null, null) {}.verticalScroll(rememberScrollState()).padding(18.dp)) {
                    Label(shown.title, size = 17.sp, weight = FontWeight.Medium, lines = 2)
                    if (shown.text != null) Label(shown.text, Modifier.padding(top = 8.dp), palette.text2, 14.sp, lines = 60)
                    shown.fields.forEachIndexed { i, (name, _) ->
                        Label(stringResource(name), Modifier.padding(start = 2.dp, top = 12.dp, bottom = 4.dp), palette.text2, 13.sp)
                        val end = i == texts.lastIndex
                        TextInput(texts[i].value, "", (if (i == 0) Modifier.focusRequester(focus) else Modifier).fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(palette.field).heightIn(min = 46.dp).padding(horizontal = 14.dp),
                            KeyboardOptions(autoCorrectEnabled = false, imeAction = if (end) ImeAction.Done else ImeAction.Next,
                                keyboardType = if (name == R.string.password) KeyboardType.Password else KeyboardType.Unspecified),
                            isPrivate = shown.secret || browser.selected?.isPrivate == true, actions = KeyboardActions(onDone = { finish() })) {
                            texts[i].value = it
                            wrong = false
                        }
                    }
                    if (wrong) Label(stringResource(R.string.form_wrong), Modifier.padding(top = 10.dp), Color(0xFFE0564F), 13.sp, lines = 2)
                    Row(Modifier.fillMaxWidth().padding(top = 16.dp), Arrangement.spacedBy(10.dp, Alignment.End)) {
                        TextButton(stringResource(R.string.cancel)) { browser.form = null }
                        TextButton(stringResource(shown.yes), main = true, action = finish)
                    }
                }
            }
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
    Row(Modifier.arrive(from = 40.dp).widthIn(max = 560.dp).fillMaxWidth().height(BAR_HEIGHT).shadow(8.dp, CARD).clip(CARD)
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
    AnimatedVisibility(notice != null, modifier, fadeIn(tween(160)) + slideInVertically(spring(.7f, 380f)) { it } + scaleIn(spring(.7f, 380f), .85f),
        fadeOut(tween(160)) + slideOutVertically(tween(200, easing = LEAVE)) { it / 2 } + scaleOut(tween(200), .92f)) {
        val shown = notice ?: last ?: return@AnimatedVisibility
        val shape = RoundedCornerShape(22.dp)
        // Light on dark pages and dark on light ones, as a system message is.
        val colors = if (LocalPalette.current.dark) LightPalette else DarkPalette
        Row(Modifier.widthIn(max = 460.dp).shadow(8.dp, shape).clip(shape).background(colors.card).tap {
            browser.notice = null
            shown.run()
        }.padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Label(shown.text, Modifier.weight(1f, false), colors.text, 14.sp, lines = if (shown.long) 5 else 2)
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
    AnimatedVisibility(sheet != null, enter = fadeIn(tween(260)), exit = fadeOut(tween(200))) {
        Box(Modifier.fillMaxSize().background(Color(0x66000000)).clickable(null, null) { browser.sheet = null })
    }
    Box(Modifier.fillMaxSize(), Alignment.BottomCenter) {
        AnimatedVisibility(sheet != null, enter = slideInVertically(spring(.84f, 380f)) { it }, exit = slideOutVertically(tween(200, easing = LEAVE)) { it }) {
            val shown = sheet ?: last ?: return@AnimatedVisibility
            val palette = LocalPalette.current
            Column(Modifier.safeDrawingPadding().padding(10.dp).widthIn(max = 460.dp).fillMaxWidth().clip(CARD)
                .background(palette.card).border(1.dp, palette.line, CARD).clickable(null, null) {}
                .verticalScroll(rememberScrollState()).padding(10.dp)) {
                Label(shown.title, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), palette.text2, 14.sp, lines = 2)
                shown.actions.forEachIndexed { i, (name, action) ->
                    Box(Modifier.arrive(i + 1).fillMaxWidth().height(48.dp).tap { browser.sheet = null; action() }.padding(horizontal = 12.dp),
                        Alignment.CenterStart) { Label(shown.names?.get(i) ?: stringResource(name), size = 16.sp) }
                }
                if (shown.more.isNotEmpty()) {
                    if (shown.actions.isNotEmpty()) Box(Modifier.padding(horizontal = 12.dp, vertical = 4.dp).fillMaxWidth().height(1.dp).background(palette.line))
                    shown.more.forEachIndexed { i, (name, action) ->
                        Box(Modifier.arrive(shown.actions.size + i + 1).fillMaxWidth().height(48.dp).tap { browser.sheet = null; action() }.padding(horizontal = 12.dp),
                            Alignment.CenterStart) { Label(name, size = 16.sp) }
                    }
                }
            }
        }
    }
}
