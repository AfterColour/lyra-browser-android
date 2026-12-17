package io.github.aftercolour.lyra.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.*
import io.github.aftercolour.lyra.R
import kotlinx.coroutines.delay

/** The name of each step and what it says. */
private val STEPS = listOf(R.string.welcome to R.string.welcome_text, R.string.welcome_search to R.string.welcome_search_text,
    R.string.welcome_move to R.string.welcome_move_text, R.string.welcome_ready to R.string.welcome_ready_text)

/** What a new user may want to set before the first page, on the sky of the start page. [own] has the colors of Lyra's other screens. */
@Composable
fun Welcome(browser: Browser, own: Palette) {
    val palette = LocalPalette.current
    var last by remember { mutableIntStateOf(0) }
    val step = browser.welcome ?: last
    SideEffect { last = step }
    // The filters of the ad blocker have this time to come, so that the first page has them.
    LaunchedEffect(Unit) {
        delay(1000)
        browser.loadFilters()
    }
    Box(Modifier.fillMaxSize().clickable(null, null) {}, Alignment.TopCenter) {
        BackdropView(LocalBackdrop.current, Modifier.fillMaxSize(), moving = true)
        Column(Modifier.safeDrawingPadding().widthIn(max = 560.dp).fillMaxSize()) {
            Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 22.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val place = stringResource(R.string.welcome_step, step + 1, STEPS.size)
                Row(Modifier.weight(1f).clearAndSetSemantics { contentDescription = place }, Arrangement.spacedBy(6.dp)) {
                    repeat(STEPS.size) { i ->
                        val width by animateDpAsState(if (i == step) 24.dp else 8.dp, spring(.75f, 420f), label = "step")
                        val color by animateColorAsState(if (i <= step) palette.accent else palette.text2.copy(alpha = .35f), label = "step")
                        Box(Modifier.size(width, 8.dp).clip(CircleShape).background(color))
                    }
                }
                if (step < STEPS.lastIndex) Box(Modifier.height(44.dp).tap { browser.endWelcome() }.padding(horizontal = 14.dp), Alignment.Center) {
                    Label(stringResource(R.string.skip), color = palette.text2, weight = FontWeight.Medium)
                }
            }
            AnimatedContent(step, Modifier.weight(1f).fillMaxWidth(), {
                val way = if (targetState > initialState) 1 else -1
                (fadeIn(tween(260)) + slideInHorizontally(tween(380, easing = ARRIVE)) { way * it / 4 }) togetherWith
                    (fadeOut(tween(140)) + slideOutHorizontally(tween(240, easing = LEAVE)) { -way * it / 6 })
            }, label = "welcome") { shown ->
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp).padding(bottom = 16.dp)) {
                    val (title, text) = STEPS[shown]
                    Label(stringResource(title), Modifier.arrive(0).padding(start = 10.dp, end = 10.dp, top = 20.dp).semantics { heading() },
                        size = 30.sp, weight = FontWeight.SemiBold, lines = 3)
                    Label(stringResource(text), Modifier.arrive(1).padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 18.dp), palette.text2, 16.sp, lines = 6)
                    // A wallpaper can be dark while Lyra is light.
                    CompositionLocalProvider(LocalPalette provides if (palette.dark == own.dark) palette else own) {
                        Column(Modifier.arrive(2)) {
                            when (shown) {
                                0 -> LookStep(browser)
                                1 -> Card { EngineChoice(browser.settings) }
                                2 -> MoveStep(browser)
                                else -> ReadyStep(browser)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), Arrangement.spacedBy(10.dp)) {
                if (step > 0) TextButton(stringResource(R.string.back), Modifier.weight(1f)) { browser.welcome = step - 1 }
                TextButton(stringResource(if (step < STEPS.lastIndex) R.string.welcome_next else R.string.welcome_start), Modifier.weight(2f), true) {
                    if (step < STEPS.lastIndex) browser.welcome = step + 1 else browser.endWelcome()
                }
            }
        }
    }
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) = Group(LocalPalette.current.card, content)

@Composable
private fun LookStep(browser: Browser) {
    Card {
        if (browser.looks.forcedDark == null) ThemeChoice(browser)
        AccentChoices(browser)
    }
    GroupName(stringResource(R.string.bar_position))
    BarPresets(browser.settings)
}

@Composable
private fun MoveStep(browser: Browser) {
    Card {
        SettingRow(stringResource(R.string.bookmarks), stringResource(R.string.welcome_bookmarks), Modifier.tap { importBookmarks(browser) },
            Sign(Icons.bookmark, SIGN_BLUE)) { Glyph(Icons.plus, 20.dp, LocalPalette.current.accent) }
        if (!browser.passwords.isLocked) SettingRow(stringResource(R.string.passwords), stringResource(R.string.welcome_passwords),
            Modifier.tap { importPasswords(browser) }, Sign(Icons.key, SIGN_GREEN)) { Glyph(Icons.plus, 20.dp, LocalPalette.current.accent) }
    }
    Label(stringResource(R.string.welcome_later), Modifier.padding(horizontal = 10.dp, vertical = 14.dp), LocalPalette.current.text2, 14.sp, lines = 5)
}

@Composable
private fun ReadyStep(browser: Browser) {
    val activity = browser.activity
    Card {
        SettingRow(stringResource(R.string.default_browser), stringResource(if (activity.isDefaultBrowser) R.string.is_default else R.string.make_default),
            if (activity.isDefaultBrowser) Modifier else Modifier.tap { activity.askToBeDefault() }, Sign(Icons.globe, SIGN_BLUE)) {
            Glyph(if (activity.isDefaultBrowser) Icons.check else Icons.forward, 18.dp, LocalPalette.current.accent)
        }
        val ads = browser.adBlock
        if (browser.settings.blockAds) SettingRow(stringResource(R.string.welcome_ads_on),
            stringResource(if (ads.updated != 0L) R.string.welcome_ads else if (ads.updating) R.string.welcome_ads_soon else R.string.lists_none), sign = Sign(Icons.shield, SIGN_GREEN))
        SettingRow(stringResource(R.string.settings), stringResource(R.string.welcome_settings), sign = Sign(Icons.sliders, SIGN_VIOLET))
    }
}
