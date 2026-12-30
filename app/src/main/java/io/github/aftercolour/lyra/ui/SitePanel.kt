package io.github.aftercolour.lyra.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.Tab
import io.github.aftercolour.lyra.VOLUMES
import io.github.aftercolour.lyra.originOf
import io.github.aftercolour.lyra.siteOf

/** The icon of the site before its address, which opens the panel. An open lock takes its place where anyone on the way can read along. */
@Composable
fun SiteButton(browser: Browser, tab: Tab, modifier: Modifier = Modifier) {
    val url = tab.url ?: return
    val name = stringResource(R.string.about_site)
    Box(modifier.size(34.dp, 40.dp).tap { browser.showSite() }.semantics { contentDescription = name }, Alignment.Center) {
        // Whoever sees or hears the user comes first.
        val capture = tab.capture
        if (capture != null) Glyph(if (capture.camera || !capture.microphone) Icons.camera else Icons.microphone, 20.dp,
            if (capture.camera || capture.microphone) LocalPalette.current.danger else LocalPalette.current.text2)
        else if (url.startsWith("http:")) Glyph(Icons.unlocked, 18.dp, LocalPalette.current.text2) else SiteIcon(browser, url, siteOf(url), 22)
    }
}

/** What Lyra knows of the site of the page, and what the site may do. */
@Composable
fun SitePanel(browser: Browser) = BottomCard(browser.inspected, { browser.inspected = null }) { tab ->
    val palette = LocalPalette.current
    val settings = browser.settings
    // The page may go on to another site below the panel, which then tells of that one.
    val url = tab.url ?: return@BottomCard
    val origin = originOf(url) ?: return@BottomCard
    val close = { browser.inspected = null }
    key(origin) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            SiteIcon(browser, url, siteOf(url), 40)
            SiteLabel(siteOf(url), Modifier.padding(start = 12.dp), size = 18.sp, weight = FontWeight.Medium)
        }
        val isSecure = url.startsWith("https:")
        if (tab.problem == null) PanelRow(if (isSecure) Icons.lock else Icons.unlocked,
            stringResource(if (isSecure) R.string.connection_secure else R.string.connection_open), if (isSecure) SIGN_GREEN else palette.danger)
        if (settings.blockAds) {
            // What is chosen is read here, so that the switch follows it.
            val on = browser.adBlock.isOn(url, tab.isPrivate)
            PanelRow(Icons.shield, if (on) stringResource(R.string.blocked_count, tab.blocked) else stringResource(R.string.ads_allowed), palette.text2,
                Modifier.tap(Role.Switch) { browser.setAdBlock(tab, !on) }.semantics { toggleableState = ToggleableState(on) }) { Switch(on) }
        }
        if (settings.hideFromTrackers) {
            val on = browser.hidesFrom(url, tab.isPrivate)
            PanelRow(Icons.fingerprint, stringResource(R.string.fingerprint_protection), palette.text2,
                Modifier.tap(Role.Switch) { browser.setHiding(tab, !on) }.semantics { toggleableState = ToggleableState(on) }) { Switch(on) }
        }
        if (!tab.isPrivate) Permission(Icons.bell, R.string.notifications, R.string.permission_on to R.string.permission_off, settings.notifications[origin, false]) { browser.notifications.choose(origin, it) }
        if (isSecure) Permission(Icons.place, R.string.location, R.string.location_on to R.string.location_off, settings.location[origin, tab.isPrivate]) {
            // A choice of a private tab hides the one below it.
            if (it == null && tab.isPrivate) settings.location[origin, false] = null
            settings.location[origin, tab.isPrivate] = it
        }
        // Only for the sites that have asked: few make calls.
        for ((icon, name, choices) in listOf(Triple(Icons.camera, R.string.camera, settings.camera), Triple(Icons.microphone, R.string.microphone, settings.microphone)))
            choices[origin, tab.isPrivate]?.let { choice -> Permission(icon, name, R.string.capture_on to R.string.capture_blocked, choice) { browser.calls.choose(tab, choices, origin, it) } }
        val volume = browser.volumeOf(tab)
        if (volume != 100 || browser.media.of(tab)?.hasSound == true || tab.view?.isPlayingAudio == true) VolumeRow(volume) { browser.setVolume(tab, it) }
        if (tab.reader == null) PanelRow(Icons.drop, stringResource(R.string.site_look), palette.text2, Modifier.tap { close(); browser.styling = true }) {
            Glyph(Icons.forward, 18.dp, palette.text2)
        }
        if (!tab.isPrivate && tab.problem == null && browser.apps.isPossible)
            PanelRow(Icons.phone, stringResource(R.string.to_home_screen), palette.text2, Modifier.tap { close(); browser.apps.start(tab) })
        if (browser.canClear(tab)) {
            var asks by remember { mutableStateOf(false) }
            PanelRow(Icons.trash, stringResource(if (asks) R.string.delete_site_data_sure else R.string.delete_site_data), palette.danger,
                Modifier.tap { if (asks) { close(); browser.clearSite(tab) } else asks = true }, palette.danger)
        }
    }
}

/** Tells whose page is in the window of a site when it is not one of its own, with a way back. */
@Composable
fun SiteStrip(browser: Browser, tab: Tab, modifier: Modifier) {
    val palette = LocalPalette.current
    val url = tab.url ?: return
    Row(modifier.fillMaxWidth().background(palette.side).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
        .height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        if (browser.site?.has(url) == true && tab.opener == null) Spacer(Modifier.width(16.dp))
        else IconButton(Icons.close, stringResource(R.string.back)) { browser.returnToSite() }
        val isSecure = url.startsWith("https:")
        Glyph(if (isSecure) Icons.lock else Icons.unlocked, 16.dp, if (isSecure) SIGN_GREEN else palette.danger)
        SiteLabel(siteOf(url), Modifier.weight(1f).padding(horizontal = 8.dp))
        TextButton(stringResource(R.string.open_in_lyra), Modifier.padding(end = 6.dp)) { browser.openInLyra(url) }
    }
}

/** The slider has a place to rest at the usual volume. */
@Composable
private fun VolumeRow(volume: Int, change: (Int) -> Unit) {
    val palette = LocalPalette.current
    val name = stringResource(R.string.site_volume)
    Column {
        PanelRow(Icons.voice, name, palette.text2, if (volume == 100) Modifier else Modifier.tap { change(100) }) {
            Label("$volume %", color = if (volume == 100) palette.text2 else palette.accent, size = 15.sp)
        }
        Slider(name, volume, VOLUMES, Modifier.padding(start = 46.dp, end = 16.dp, bottom = 6.dp)) { change(if (it in 91..109) 100 else (it + 2) / 5 * 5) }
    }
}

/** Null has the site ask. Each tap goes on to the next choice. */
@Composable
private fun Permission(icon: ImageVector, name: Int, answers: Pair<Int, Int>, choice: Boolean?, choose: (Boolean?) -> Unit) {
    val palette = LocalPalette.current
    PanelRow(icon, stringResource(name), palette.text2, Modifier.tap { choose(when (choice) { null -> true; true -> false; else -> null }) }) {
        Label(stringResource(when (choice) { null -> R.string.permission_ask; true -> answers.first; else -> answers.second }),
            color = if (choice == true) palette.accent else palette.text2, size = 15.sp)
    }
}

@Composable
private fun PanelRow(icon: ImageVector, text: String, tint: Color, modifier: Modifier = Modifier, color: Color = LocalPalette.current.text, end: @Composable () -> Unit = {}) =
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).then(modifier).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph(icon, 20.dp, tint)
        Label(text, Modifier.weight(1f).padding(horizontal = 14.dp), color, 16.sp, lines = 2)
        end()
    }
