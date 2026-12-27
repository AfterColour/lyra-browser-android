package io.github.aftercolour.lyra.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.Form
import io.github.aftercolour.lyra.Notice
import io.github.aftercolour.lyra.PASSWORDS_IN_LYRA
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.Screen
import io.github.aftercolour.lyra.Sheet
import io.github.aftercolour.lyra.Sync
import io.github.aftercolour.lyra.SyncDevice
import io.github.aftercolour.lyra.SyncPhase
import io.github.aftercolour.lyra.SyncPlace
import io.github.aftercolour.lyra.bareAddress
import io.github.aftercolour.lyra.siteOf

@Composable
private fun Note(text: Int) = Label(stringResource(text), Modifier.padding(horizontal = 18.dp, vertical = 12.dp), LocalPalette.current.text2, 13.sp, lines = 12)

/** Takes the code from the screen of the other device. */
private fun scan(browser: Browser) = browser.activity.askCamera { allowed ->
    if (allowed) browser.screen = Screen.SCAN
    else browser.notice = Notice(browser.activity.getString(R.string.sync_no_camera), R.string.settings) { browser.activity.showAppSettings() }
}

/** A server for the synchronization. With [code], which came from another device, or for a new password, only that is asked. */
private fun askServer(browser: Browser, address: String = "", user: String = "", code: String? = null) {
    val activity = browser.activity
    val sync = browser.sync
    val note = activity.getString(R.string.sync_server_form)
    browser.form = if (address.isEmpty()) {
        val (before, name) = sync.typed
        Form(activity.getString(R.string.sync_server), listOf(R.string.address to before.ifEmpty { "https://" }, R.string.user_name to name, R.string.sync_app_password to ""),
            R.string.sync_connect, true, note) { (where, who, password) ->
            (where.substringAfter("://").isNotBlank() && who.isNotBlank() && password.isNotBlank()).also { if (it) sync.useServer(where.trim(), who.trim(), password.trim()) }
        }
    } else Form(address.substringAfter("://").substringBefore('/'), listOf(R.string.sync_app_password to ""), R.string.sync_connect, true,
        activity.getString(R.string.sync_login, user) + "\n" + note) { (password) ->
        password.isNotBlank().also { if (it) sync.useServer(address, user, password.trim(), code) }
    }
}

private fun turnOn(browser: Browser) {
    if (browser.sync.offersGoogle) browser.sheet = Sheet(browser.activity.getString(R.string.sync_where), listOf(R.string.google_drive to { browser.sync.useGoogle() },
        R.string.sync_server to { askServer(browser) }, R.string.cancel to {}))
    else askServer(browser)
}

/** A code that the camera has read. */
fun takeCode(browser: Browser, code: String) {
    val to = browser.sync.scanned(code)
    if (to is Sync.Scanned.Server) askServer(browser, to.address, to.user, code)
}

/** The settings of the synchronization, or the step at which turning it on is. */
@Composable
fun SyncScreen(browser: Browser) {
    val sync = browser.sync
    val palette = LocalPalette.current
    sync.trouble?.let {
        Row(Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(SIGN_ORANGE.copy(alpha = .16f)).padding(16.dp), Arrangement.spacedBy(14.dp),
            Alignment.CenterVertically) {
            Glyph(Icons.warning, 22.dp, SIGN_ORANGE)
            Label(it, Modifier.weight(1f), size = 14.sp, lines = 8)
        }
    }
    if (sync.isBusy && sync.phase != SyncPhase.ON && sync.phase != SyncPhase.NEW_CODE)
        return Group { SettingRow(stringResource(R.string.one_moment)) }
    @Composable
    fun cancel() = TextButton(stringResource(R.string.cancel), Modifier.padding(top = 12.dp).fillMaxWidth()) { sync.cancel() }
    @Composable
    fun row(name: Int, note: Int?, sign: Sign? = null, action: () -> Unit) = SettingRow(stringResource(name), note?.let { stringResource(it) }, Modifier.tap(action = action), sign)
    when (sync.phase) {
        SyncPhase.OFF -> {
            Group {
                row(R.string.sync_scan, R.string.sync_scan_first, Sign(Icons.camera, SIGN_GREEN)) { scan(browser) }
                row(R.string.sync_turn_on, R.string.sync_turn_on_text, Sign(Icons.sync, SIGN_BLUE)) { turnOn(browser) }
            }
            Note(R.string.sync_note)
        }
        SyncPhase.SIGNING_IN -> {
            Group { SettingRow(stringResource(R.string.sync_sign_in_tab), stringResource(R.string.sync_sign_in_text)) }
            cancel()
        }
        SyncPhase.CHOOSE -> {
            GroupName(stringResource(R.string.sync_exists))
            Group {
                row(R.string.sync_scan, R.string.sync_scan_text, Sign(Icons.camera, SIGN_BLUE)) { scan(browser) }
                row(R.string.sync_show_code, R.string.sync_show_code_text, Sign(Icons.phone, SIGN_GREEN)) { sync.connect() }
                row(R.string.sync_code, R.string.sync_code_enter_text, Sign(Icons.key, SIGN_ORANGE)) {
                    browser.form = Form(browser.activity.getString(R.string.sync_code), listOf(R.string.sync_code_letters to ""), R.string.sync_connect, secret = true) { sync.joinBy(it[0]) }
                }
            }
            Spacer(Modifier.height(12.dp))
            Group {
                row(R.string.sync_anew, R.string.sync_anew_text) {
                    browser.form = Form(browser.activity.getString(R.string.sync_anew), emptyList(), R.string.sync_anew, text = browser.activity.getString(R.string.sync_anew_ask)) { sync.startAnew(); true }
                }
            }
            cancel()
        }
        SyncPhase.CONNECTING -> {
            Group { SettingRow(stringResource(R.string.one_moment)) }
            cancel()
        }
        SyncPhase.SHOWING -> {
            Group {
                Column(Modifier.fillMaxWidth().padding(20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                    CodePicture(sync.qr)
                    Label(stringResource(R.string.sync_show_how), color = palette.text2, size = 14.sp, align = TextAlign.Center, lines = 6)
                }
            }
            cancel()
        }
        SyncPhase.CONFIRM, SyncPhase.APPROVE -> {
            val asks = sync.phase == SyncPhase.CONFIRM
            Group {
                Column(Modifier.fillMaxWidth().padding(24.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
                    Label("%02d".format(sync.number), size = 64.sp, weight = FontWeight.SemiBold)
                    Label(stringResource(if (asks) R.string.sync_is_it else R.string.sync_same_there, sync.otherName), size = 16.sp, align = TextAlign.Center, lines = 5)
                }
            }
            if (asks) Row(Modifier.padding(top = 12.dp).fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                TextButton(stringResource(R.string.sync_refuse), Modifier.weight(1f)) { sync.answer(false) }
                TextButton(stringResource(R.string.sync_yes), Modifier.weight(1f), main = true) { withPasswords(browser) { sync.answer(true) } }
            } else cancel()
        }
        SyncPhase.NEW_CODE -> {
            var kept by remember { mutableStateOf(false) }
            GroupName(stringResource(R.string.sync_keep_code))
            Group {
                RecoveryCode(browser)
                SwitchRow(R.string.sync_code_kept, kept) { kept = it }
            }
            Note(R.string.sync_code_note)
            if (kept) TextButton(stringResource(R.string.done), Modifier.fillMaxWidth(), main = true) { sync.codeKept() }
        }
        SyncPhase.ON -> SyncOn(browser)
    }
}

/** With passwords in it, whoever gets the key gets them: a new device and a new code ask for the owner of the phone first. */
private fun withPasswords(browser: Browser, then: () -> Unit) {
    if (browser.sync.sharesPasswords) browser.activity.confirmUser(R.string.confirm_show, then) else then()
}

private fun switchPasswords(browser: Browser, on: Boolean) {
    val settings = browser.settings
    fun set() { settings.syncPasswords = on; browser.sync.switched() }
    if (!on) return set()
    browser.form = Form(browser.activity.getString(R.string.sync_passwords_ask), emptyList(), R.string.welcome_next, text = browser.activity.getString(R.string.sync_passwords_ask_text)) {
        browser.activity.confirmUser(R.string.confirm_show) { if (browser.sync.isOn) set() }
        true
    }
}

@Composable
private fun RecoveryCode(browser: Browser) {
    val activity = browser.activity
    val code = browser.sync.code
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 18.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
        for (line in code.split("-").chunked(4)) Label(line.joinToString("  "), size = 19.sp, weight = FontWeight.SemiBold, font = FontFamily.Monospace)
        Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(10.dp)) {
            TextButton(stringResource(R.string.copy)) { activity.copySecret(code) }
            TextButton(stringResource(R.string.sync_code_save)) {
                activity.createFile(activity.getString(R.string.sync_code_file) + ".txt") { uri ->
                    val saved = runCatching {
                        checkNotNull(activity.contentResolver.openOutputStream(uri, "wt")).use { it.write((activity.getString(R.string.sync_code_title) + ":\n\n" + code + "\n").toByteArray()) }
                    }.isSuccess
                    if (!saved) browser.notice = Notice(activity.getString(R.string.sync_code_not_saved))
                }
            }
        }
    }
}

@Composable
private fun SyncOn(browser: Browser) {
    val sync = browser.sync
    val activity = browser.activity
    val settings = browser.settings
    val drive = if (sync.place == SyncPlace.SERVER) sync.account else stringResource(R.string.google_drive) + if (sync.account.isEmpty()) "" else ": " + sync.account
    Group {
        SettingRow(drive, when {
            sync.needsSignIn -> stringResource(R.string.sync_paused)
            sync.isBusy || sync.updated == 0L -> stringResource(R.string.one_moment)
            else -> stringResource(R.string.sync_updated, sync.ago(sync.updated))
        }, sign = Sign(Icons.sync, if (sync.needsSignIn) SIGN_ORANGE else SIGN_BLUE)) {
            if (sync.needsSignIn) TextButton(stringResource(R.string.sync_sign_in), main = true) {
                if (sync.place == SyncPlace.SERVER) sync.serverNow?.let { (address, user) -> askServer(browser, address, user) } else sync.signInAgain()
            }
            else IconButton(Icons.reload, stringResource(R.string.reload)) { sync.refresh() }
        }
    }
    GroupName(stringResource(R.string.sync_what))
    Group {
        SwitchRow(R.string.bookmarks, settings.syncBookmarks) { settings.syncBookmarks = it; sync.switched() }
        SwitchRow(R.string.sync_open_tabs, settings.syncTabs, R.string.sync_open_tabs_text) { settings.syncTabs = it; sync.switched() }
        if (settings.recordHistory) SwitchRow(R.string.history, settings.syncHistory, R.string.sync_history_text) { settings.syncHistory = it; sync.switched() }
        else SettingRow(stringResource(R.string.history), stringResource(R.string.sync_history_off))
        SwitchRow(R.string.settings, settings.syncSettings, R.string.sync_settings_text) { settings.syncSettings = it; sync.switched() }
        if (settings.passwords == PASSWORDS_IN_LYRA) SwitchRow(R.string.passwords, settings.syncPasswords, R.string.sync_passwords_text) { switchPasswords(browser, it) }
        else SettingRow(stringResource(R.string.passwords), stringResource(R.string.sync_passwords_off))
    }
    GroupName(stringResource(R.string.sync_devices))
    Group {
        SettingRow(sync.deviceName, stringResource(R.string.sync_this_phone), Modifier.tap {
            browser.form = Form(activity.getString(R.string.sync_this_phone), listOf(R.string.name to sync.deviceName), R.string.save) { values ->
                values[0].isNotBlank().also { if (it) sync.rename(values[0]) }
            }
        }, Sign(Icons.phone, SIGN_GRAY))
        for (device in sync.devices) SettingRow(device.name, seen(browser, device), Modifier.tap {
            browser.sheet = Sheet(device.name, listOf(R.string.sync_disconnect to {
                browser.form = Form(activity.getString(R.string.sync_disconnect_ask, device.name), emptyList(), R.string.sync_disconnect,
                    text = activity.getString(R.string.sync_disconnect_text) + if (sync.sharesPasswords) "\n\n" + activity.getString(R.string.sync_disconnect_passwords) else "") {
                    withPasswords(browser) { sync.remove(device) }
                    true
                }
            }, R.string.cancel to {}))
        }, Sign(if (device.isPhone) Icons.phone else Icons.monitor, SIGN_TEAL))
        SettingRow(stringResource(R.string.sync_add), stringResource(R.string.sync_add_text), Modifier.tap {
            browser.sheet = Sheet(activity.getString(R.string.sync_add), listOf(R.string.sync_scan to { scan(browser) }, R.string.sync_show_code to { sync.connect() }))
        }, Sign(Icons.plus, SIGN_BLUE))
    }
    GroupName(stringResource(R.string.sync_recovery))
    // Not left open behind other screens.
    DisposableEffect(Unit) { onDispose { browser.syncCodeShown = false } }
    Group {
        SettingRow(stringResource(R.string.sync_code), stringResource(if (sync.sharesPasswords) R.string.sync_code_passwords else R.string.sync_code_text), Modifier.tap {
            if (browser.syncCodeShown) browser.syncCodeShown = false
            else activity.confirmUser(R.string.sync_code) { browser.syncCodeShown = true }
        }, Sign(Icons.key, SIGN_ORANGE))
        if (browser.syncCodeShown) RecoveryCode(browser)
    }
    Spacer(Modifier.height(12.dp))
    Group {
        SettingRow(stringResource(R.string.sync_turn_off), stringResource(R.string.sync_turn_off_text), Modifier.tap {
            browser.form = Form(activity.getString(R.string.sync_turn_off_ask), emptyList(), R.string.turn_off,
                text = activity.getString(if (sync.devices.isEmpty()) R.string.sync_turn_off_alone else R.string.sync_turn_off_others)) {
                browser.sheet = Sheet(activity.getString(R.string.sync_delete_ask), listOf(R.string.sync_delete_no to { sync.turnOff(false) },
                    R.string.sync_delete_yes to { sync.turnOff(true) }, R.string.cancel to {}))
                true
            }
        })
    }
}

@Composable
private fun seen(browser: Browser, device: SyncDevice) =
    if (device.seen == 0L) null else stringResource(R.string.sync_seen, browser.sync.ago(device.seen))

/** The code for the camera of the other device: dark on white, whatever the colors of Lyra. */
@Composable
private fun CodePicture(text: String) {
    val rows = remember(text) { drawCode(text) }
    val name = stringResource(R.string.sync_show_code)
    Canvas(Modifier.size(260.dp).clip(RoundedCornerShape(16.dp)).background(Color.White).semantics { contentDescription = name }) {
        if (rows.isEmpty()) return@Canvas
        // Whole pixels, or there would be seams between the squares; four squares around it stay free.
        val step = (size.width / (rows.size + 8)).toInt().toFloat()
        val from = (size.width - step * rows.size) / 2
        for ((y, row) in rows.withIndex()) for ((x, dark) in row.withIndex())
            if (dark) drawRect(Color.Black, Offset(from + x * step, from + y * step), Size(step, step))
    }
}

/** The open tabs of the other devices. */
@Composable
fun DeviceTabs(browser: Browser) {
    val palette = LocalPalette.current
    val sync = browser.sync
    LaunchedEffect(Unit) { if (!sync.needsSignIn && sync.trouble == null) sync.look() }
    if (sync.devices.isEmpty()) return Nothing(R.string.sync_no_devices)
    LazyColumn(Modifier.fillMaxSize()) {
        for (device in sync.devices) {
            item(device.id) {
                Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                    SignTile(Sign(if (device.isPhone) Icons.phone else Icons.monitor, SIGN_TEAL))
                    Column {
                        Label(device.name, weight = FontWeight.Medium)
                        seen(browser, device)?.let { Label(it, color = palette.text2, size = 13.sp) }
                    }
                }
            }
            if (device.tabs.isEmpty()) item(device.id + " none") {
                Label(stringResource(R.string.sync_no_tabs), Modifier.padding(horizontal = 18.dp, vertical = 8.dp), palette.text2, 14.sp)
            }
            items(device.tabs.size, key = { device.id + " " + it }) { i ->
                val tab = device.tabs[i]
                Row(Modifier.fillMaxWidth().tap(hold = {
                    browser.sheet = Sheet(tab.title.ifBlank { bareAddress(tab.url) }, listOf(R.string.open_new_tab to { browser.openInBackground(tab.url) },
                        R.string.copy_link to { browser.activity.copy(tab.url) }, R.string.share_link to { browser.activity.share(tab.url) }))
                }) {
                    browser.newTab(tab.url)
                    browser.screen = null
                }.padding(start = 18.dp, end = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                    SiteIcon(browser, tab.url, siteOf(tab.url), 36)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Label(tab.title.ifBlank { bareAddress(tab.url) })
                        Label(bareAddress(tab.url), color = palette.text2, size = 13.sp)
                    }
                }
            }
        }
        item("end") { Box(Modifier.height(24.dp)) }
    }
}
