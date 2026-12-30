package io.github.aftercolour.lyra.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.withResumed
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.R

/** What the window shows instead of a private tab while these are locked. */
@Composable
internal fun PrivateLockScreen(browser: Browser, skyPalette: Palette) = CompositionLocalProvider(LocalPalette provides skyPalette) {
    val activity = browser.activity
    SideEffect {
        val bars = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
        bars.isAppearanceLightStatusBars = !skyPalette.dark
        bars.isAppearanceLightNavigationBars = !skyPalette.dark
        bars.show(WindowInsetsCompat.Type.systemBars())
    }
    // The question comes only once Lyra is in front.
    LaunchedEffect(Unit) { activity.lifecycle.withResumed { browser.privateLock.openOnce() } }
    Box(Modifier.fillMaxSize().clickable(null, null) {}) {
        BackdropView(LocalBackdrop.current, Modifier.matchParentSize())
        LockedTabs(browser, Modifier.fillMaxSize().safeDrawingPadding(), alone = true)
    }
}

/** Says that the private tabs are locked. If it is [alone], the way to the other tabs is here too. */
@Composable
internal fun LockedTabs(browser: Browser, modifier: Modifier, alone: Boolean) {
    val palette = LocalPalette.current
    Column(modifier.verticalScroll(rememberScrollState()).padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Box(Modifier.size(84.dp).clip(CircleShape).background(palette.field), Alignment.Center) { Glyph(Icons.incognito, 40.dp) }
        Label(stringResource(R.string.private_locked), Modifier.padding(top = 22.dp), size = 20.sp, weight = FontWeight.Medium, align = TextAlign.Center, lines = 3)
        Label(stringResource(R.string.private_locked_text), Modifier.padding(top = 8.dp, bottom = 26.dp).widthIn(max = 360.dp), palette.text2, align = TextAlign.Center, lines = 5)
        TextButton(stringResource(R.string.unlock), Modifier.widthIn(min = 220.dp), main = true) { browser.privateLock.open() }
        if (alone) TextButton(stringResource(R.string.other_tabs), Modifier.padding(top = 10.dp).widthIn(min = 220.dp)) { browser.leavePrivate() }
        TextButton(stringResource(R.string.close_private), Modifier.padding(top = 10.dp).widthIn(min = 220.dp)) { browser.closePrivate() }
    }
}
