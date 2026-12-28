package io.github.aftercolour.lyra.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.*
import io.github.aftercolour.lyra.R
import java.util.Locale
import java.util.TimeZone

/** A VPN whose servers can be had as WireGuard files, on [page]. [way] tells what to do there. */
private class VpnService(val name: String, val note: Int, val page: String, val way: Int)

private val SERVICES = listOf(
    VpnService("Proton VPN", R.string.vpn_free, "https://account.protonvpn.com/downloads", R.string.vpn_proton),
    VpnService("Mullvad", R.string.vpn_no_mail, "https://mullvad.net/account/wireguard-config", R.string.vpn_mullvad),
    VpnService("Windscribe", R.string.vpn_paid_files, "https://windscribe.com/myaccount/config-generator", R.string.vpn_windscribe),
    VpnService("AirVPN", R.string.vpn_paid, "https://airvpn.org/generator/", R.string.vpn_airvpn))

private val VpnState.title get() = when (this) {
    VpnState.OFF -> R.string.vpn_off
    VpnState.CONNECTING -> R.string.vpn_connecting
    VpnState.ON -> R.string.vpn_on
    VpnState.LOST -> R.string.vpn_lost
}

@Composable
fun vpnColor(state: VpnState): Color = when (state) {
    VpnState.ON -> SIGN_GREEN
    VpnState.LOST -> LocalPalette.current.danger
    else -> LocalPalette.current.text2
}

/** Shows by the address that the VPN is on, or that it is not there although it should be. */
@Composable
fun VpnMark(browser: Browser, modifier: Modifier = Modifier) {
    val state = browser.vpn.state
    if (state == VpnState.OFF) return
    val name = stringResource(state.title)
    Box(modifier.size(32.dp, 40.dp).tap { browser.vpnPanel = 0 }.semantics { contentDescription = name }, Alignment.Center) {
        Glyph(Icons.vpn, 19.dp, vpnColor(state))
    }
}

@Composable
fun VpnPanel(browser: Browser) {
    LaunchedEffect(browser.vpnPanel) { if (browser.vpnPanel != 0) browser.vpnTrouble = null }
    BottomCard(browser.vpnPanel, { browser.vpnPanel = null }) { at -> PanelPage(browser, at) }
}

@Composable
private fun PanelPage(browser: Browser, at: Int) {
    val vpn = browser.vpn
    when {
        at >= 2 -> ServicePage(browser, SERVICES[at - 2])
        at == 1 -> {
            PanelHead(browser, stringResource(R.string.vpn_services))
            Services(browser)
        }
        else -> {
            val on = vpn.state != VpnState.OFF
            Row(Modifier.fillMaxWidth().then(if (vpn.servers.isEmpty()) Modifier else Modifier.tap(Role.Switch) { browser.turnVpn(!on) }
                .semantics { toggleableState = ToggleableState(on) }).padding(horizontal = 10.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                SignTile(Sign(Icons.vpn, if (on) vpnColor(vpn.state) else SIGN_GRAY))
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Label(stringResource(if (vpn.servers.isEmpty()) R.string.vpn_title else vpn.state.title), size = 18.sp, weight = FontWeight.Medium, lines = 2)
                    if (vpn.servers.isNotEmpty()) Label(when {
                        vpn.state == VpnState.OFF -> stringResource(R.string.vpn_usual)
                        vpn.state == VpnState.LOST -> stringResource(R.string.vpn_stops)
                        vpn.isSlow -> stringResource(R.string.vpn_slow)
                        else -> vpn.chosen?.name.orEmpty()
                    }, color = LocalPalette.current.text2, size = 14.sp, lines = 2)
                }
                if (vpn.servers.isNotEmpty()) Switch(on)
            }
            browser.vpnTrouble?.let { Remark(it, LocalPalette.current.danger) }
            if (vpn.servers.isEmpty()) Remark(R.string.vpn_about)
            if (vpn.isRevoked) TextButton(stringResource(R.string.vpn_again), Modifier.padding(horizontal = 6.dp, vertical = 6.dp).fillMaxWidth(), main = true) { browser.turnVpn(true) }
            // Android tells of it only when asked, so it is asked each time the panel opens.
            else if (remember(vpn.state) { vpn.isOtherOn }) Remark(R.string.vpn_other)
            vpn.found?.let { found ->
                PanelRow(Icons.plus, stringResource(R.string.vpn_found), LocalPalette.current.accent, Modifier.tap {
                    vpn.found = null
                    browser.addServer(found.name, found.text, turnOn = true)
                }, note = found.name)
            }
            for (server in vpn.servers) {
                val chosen = server.id == vpn.chosen?.id
                val place = browser.places.at(server.zone)
                PanelRow(null, server.name, LocalPalette.current.text2, Modifier.tap(hold = { browser.sheet = sheetFor(browser, server) }) { browser.chooseServer(server) }, note = place?.title) {
                    if (chosen) Glyph(Icons.check, 20.dp, LocalPalette.current.accent)
                }
            }
            if (vpn.servers.isEmpty()) {
                Label(stringResource(R.string.vpn_services), Modifier.padding(start = 12.dp, top = 10.dp, bottom = 4.dp), LocalPalette.current.text2, 14.sp, FontWeight.Medium)
                Services(browser)
            }
            PanelRow(Icons.folder, stringResource(R.string.vpn_add_file), LocalPalette.current.text2, Modifier.tap { browser.addServer() })
            if (vpn.servers.isNotEmpty()) {
                PanelRow(Icons.globe, stringResource(R.string.vpn_services), LocalPalette.current.text2, Modifier.tap { browser.vpnPanel = 1 }) { Glyph(Icons.forward, 18.dp, LocalPalette.current.text2) }
                val follows = browser.settings.vpnPlace && !browser.settings.otherPlace
                PanelRow(Icons.place, stringResource(R.string.vpn_follow), LocalPalette.current.text2, Modifier.tap(Role.Switch) { vpn.follow(!follows) }
                    .semantics { toggleableState = ToggleableState(follows) }, note = stringResource(R.string.vpn_follow_text)) { Switch(follows) }
                val place = vpn.chosen?.let { browser.places.at(it.zone) }
                val other = browser.places.shown.takeIf { browser.settings.otherPlace }
                if (follows && place == null) Remark(R.string.vpn_no_country)
                if (on && other != null && place != null && other.country != place.country) Remark(R.string.vpn_differs)
                if (on) Remark(R.string.vpn_no_calls)
            }
            PanelRow(Icons.sliders, stringResource(R.string.vpn_settings), LocalPalette.current.text2, Modifier.tap { browser.vpnPanel = null; browser.menu = false; browser.screen = Screen.VPN }) {
                Glyph(Icons.forward, 18.dp, LocalPalette.current.text2)
            }
        }
    }
}

@Composable
private fun PanelHead(browser: Browser, name: String) = Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
    IconButton(Icons.back, stringResource(R.string.back)) { browser.leaveVpnPage() }
    Label(name, Modifier.weight(1f).padding(horizontal = 6.dp), size = 18.sp, weight = FontWeight.Medium)
}

@Composable
private fun Services(browser: Browser) = SERVICES.forEachIndexed { i, service ->
    PanelRow(null, service.name, LocalPalette.current.text2, Modifier.tap { browser.vpnPanel = i + 2 }, note = stringResource(service.note)) {
        Glyph(Icons.forward, 18.dp, LocalPalette.current.text2)
    }
}

@Composable
private fun ServicePage(browser: Browser, service: VpnService) {
    val palette = LocalPalette.current
    PanelHead(browser, service.name)
    listOf(R.string.vpn_sign_in, service.way, R.string.vpn_offers).forEachIndexed { i, step ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp)) {
            Box(Modifier.size(26.dp).clip(CircleShape).background(palette.field), Alignment.Center) { Label("${i + 1}", color = palette.text2, size = 13.sp, weight = FontWeight.Medium) }
            Label(stringResource(step), Modifier.weight(1f).padding(start = 12.dp, top = 2.dp), lines = 5)
        }
    }
    TextButton(stringResource(R.string.vpn_open_page), Modifier.padding(start = 6.dp, end = 6.dp, top = 10.dp, bottom = 4.dp).fillMaxWidth(), main = true) {
        browser.vpnPanel = null
        browser.menu = false
        browser.newTab(service.page)
    }
}

@Composable
private fun Remark(text: Int, color: Color = LocalPalette.current.text2) = Label(stringResource(text), Modifier.padding(horizontal = 12.dp, vertical = 5.dp), color, 13.sp, lines = 6)

private fun sheetFor(browser: Browser, server: VpnServer) = Sheet(server.name, listOf(
    R.string.city to { browser.chooseCity(server) },
    R.string.delete to { browser.sheet = Sheet(browser.activity.getString(R.string.vpn_delete, server.name), listOf(R.string.delete to { browser.vpn.remove(server) }, R.string.cancel to {})) }))

/** All about the VPN and the place that sites are told. */
@Composable
internal fun VpnScreen(browser: Browser) {
    val palette = LocalPalette.current
    val settings = browser.settings
    val vpn = browser.vpn
    val places = browser.places
    Spacer(Modifier.height(8.dp))
    Group {
        val on = vpn.state != VpnState.OFF
        SettingRow(stringResource(R.string.vpn_title), stringResource(R.string.vpn_about), Modifier.tap(Role.Switch) { browser.turnVpn(!on) }
            .semantics { toggleableState = ToggleableState(on) }, Sign(Icons.vpn, if (vpn.state == VpnState.LOST) SIGN_RED else SIGN_GREEN)) { Switch(on) }
        if (on) Label(stringResource(vpn.state.title), Modifier.padding(start = 66.dp, end = 16.dp, bottom = 10.dp), vpnColor(vpn.state), 13.sp)
        SwitchRow(R.string.vpn_follow, settings.vpnPlace && !settings.otherPlace, R.string.vpn_follow_text, Sign(Icons.place, SIGN_BLUE)) { vpn.follow(it) }
    }
    GroupName(stringResource(R.string.vpn_servers))
    Group {
        Label(stringResource(R.string.vpn_servers_text), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), palette.text2, 13.sp, lines = 5)
        for (server in vpn.servers) SettingRow(server.name, places.at(server.zone)?.title ?: stringResource(R.string.city_unknown),
            Modifier.tap(hold = { browser.sheet = sheetFor(browser, server) }) { browser.chooseServer(server) }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (server.id == vpn.chosen?.id) Glyph(Icons.check, 20.dp, palette.accent)
                IconButton(Icons.more, stringResource(R.string.menu), tint = palette.text2) { browser.sheet = sheetFor(browser, server) }
            }
        }
        vpn.chosen?.let { server ->
            SettingRow(stringResource(R.string.vpn_city), stringResource(R.string.vpn_city_text), Modifier.tap { browser.chooseCity(server) }) { Glyph(Icons.forward, 18.dp, palette.text2) }
        }
        SettingRow(stringResource(R.string.vpn_add_file), modifier = Modifier.tap { browser.addServer() }) { Glyph(Icons.plus, 20.dp, palette.accent) }
        SettingRow(stringResource(R.string.vpn_services), modifier = Modifier.tap { browser.vpnPanel = 1 }) { Glyph(Icons.forward, 18.dp, palette.text2) }
    }
    GroupName(stringResource(R.string.place))
    Group {
        SwitchRow(R.string.place_other, settings.otherPlace, R.string.place_other_text) { settings.otherPlace = it; places.apply() }
        if (settings.otherPlace) {
            SettingRow(stringResource(R.string.city), places.at(settings.placeZone)?.title, Modifier.tap { browser.chooseCity(null) }) { Glyph(Icons.forward, 18.dp, palette.text2) }
            SettingRow(stringResource(R.string.coordinates), settings.placeCoordinates.ifEmpty {
                places.at(settings.placeZone)?.let { String.format(Locale.ROOT, "%.4f, %.4f", it.latitude, it.longitude) }
            }, Modifier.tap {
                browser.form = Form(browser.activity.getString(R.string.coordinates), listOf(R.string.coordinates to settings.placeCoordinates), R.string.save,
                    text = browser.activity.getString(R.string.coordinates_text)) { (text) ->
                    val at = coordinatesIn(text)
                    if (at == null && text.isNotBlank()) false
                    else true.also { settings.placeCoordinates = at?.let { (a, b) -> "$a, $b" }.orEmpty(); places.apply() }
                }
            }) { Glyph(Icons.forward, 18.dp, palette.text2) }
        }
        places.shown?.let { place ->
            SettingRow(stringResource(R.string.time_zone), TimeZone.getTimeZone(place.zone).let { zone ->
                val name = zone.getDisplayName(zone.inDaylightTime(java.util.Date()), TimeZone.LONG)
                "$name\n${place.zone}"
            })
        }
        SwitchRow(R.string.place_language, settings.placeLanguage, R.string.place_language_text) { settings.placeLanguage = it; places.apply() }
        Label(stringResource(R.string.place_note), Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 12.dp), palette.text2, 13.sp, lines = 5)
    }
}

/** The cities, for the server of [Browser.cityOf] or for the place that the user sets by hand. */
@Composable
internal fun CityList(browser: Browser) {
    val palette = LocalPalette.current
    val server = browser.cityOf
    val zone = if (server == null) browser.settings.placeZone else browser.vpn.servers.find { it.id == server.id }?.zone.orEmpty()
    var text by remember { mutableStateOf(TextFieldValue()) }
    val found = remember(text.text) { browser.places.all.filter { text.text.trim() in it || it.zone.contains(text.text.trim().replace(' ', '_'), true) } }
    fun take(zone: String) {
        if (server != null) browser.vpn.setZone(server, zone)
        else {
            browser.settings.placeZone = zone
            browser.settings.placeCoordinates = ""
            browser.places.apply()
        }
        browser.leaveScreen()
    }
    @Composable
    fun City(name: String, chosen: Boolean, take: () -> Unit) = Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).tap(action = take).padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
        Label(name, Modifier.weight(1f), size = 16.sp)
        if (chosen) Glyph(Icons.check, 20.dp, palette.accent)
    }
    if (server != null) Label(server.name, Modifier.padding(start = 18.dp, end = 18.dp, bottom = 8.dp), palette.text2, 14.sp)
    TextInput(text, stringResource(R.string.search), Modifier.padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(palette.field)
        .height(44.dp).padding(horizontal = 18.dp), KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search)) { text = it }
    if (found.isEmpty()) return Nothing(R.string.nothing_found)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
        if (server != null && text.text.isBlank()) item("") { City(stringResource(R.string.city_unknown), zone.isEmpty()) { take("") } }
        items(found, key = { it.zone }) { City(it.title, it.zone == zone) { take(it.zone) } }
    }
}

private operator fun Place.contains(text: String) = title.contains(text, true)

/** In place of a page that would go around the VPN. */
@Composable
internal fun VpnProblem(browser: Browser, site: String, modifier: Modifier) {
    val palette = LocalPalette.current
    val vpn = browser.vpn
    val lost = vpn.state == VpnState.LOST
    Column(modifier.background(palette.page).padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Glyph(Icons.vpn, 40.dp, vpnColor(vpn.state))
        Label(stringResource(if (lost) R.string.vpn_stopped else R.string.vpn_wait), Modifier.padding(top = 14.dp, bottom = 6.dp), size = 20.sp, weight = FontWeight.Medium, align = TextAlign.Center, lines = 3)
        Label(site, color = palette.text2)
        Label(stringResource(if (lost) R.string.vpn_stopped_text else R.string.vpn_wait_text), Modifier.padding(top = 14.dp).widthIn(max = 420.dp), palette.text2, align = TextAlign.Center, lines = 8)
        if (!vpn.isRevoked) Label(stringResource(R.string.vpn_tries), Modifier.padding(top = 8.dp).widthIn(max = 420.dp), palette.text2, align = TextAlign.Center, lines = 8)
        TextButton(stringResource(R.string.vpn_again), Modifier.padding(top = 20.dp), main = true) { browser.turnVpn(true) }
        TextButton(stringResource(R.string.vpn_without), Modifier.padding(top = 10.dp)) { browser.turnVpn(false) }
    }
}

@Composable
private fun PanelRow(icon: ImageVector?, text: String, tint: Color, modifier: Modifier = Modifier, note: String? = null, end: @Composable () -> Unit = {}) =
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Glyph(icon, 20.dp, tint)
        Column(Modifier.weight(1f).padding(start = if (icon != null) 14.dp else 0.dp, end = 12.dp)) {
            Label(text, size = 16.sp, lines = 2)
            if (note != null) Label(note, color = LocalPalette.current.text2, size = 13.sp, lines = 2)
        }
        end()
    }
