package io.github.aftercolour.lyra.ui

import android.text.format.DateUtils
import androidx.compose.animation.*
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.*
import io.github.aftercolour.lyra.R
import java.io.File

/** What the strip takes from the page above the keyboard. */
val STRIP_ROOM = 56.dp

/** The saved sign-ins for the login form that the user is in. */
@Composable
fun SignInStrip(browser: Browser, logins: List<Login>, modifier: Modifier) {
    val palette = LocalPalette.current
    val origin = browser.signIns.origin
    var last by remember { mutableStateOf(logins to origin) }
    if (logins.isNotEmpty()) SideEffect { last = logins to origin }
    AnimatedVisibility(logins.isNotEmpty(), modifier, fadeIn(tween(160)) + slideInVertically(spring(.8f, 380f)) { it / 2 }, fadeOut(tween(120))) {
        val (shown, site) = if (logins.isNotEmpty()) logins to origin else last
        val shape = RoundedCornerShape(22.dp)
        Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp).widthIn(max = 560.dp).shadow(6.dp, shape).clip(shape).background(palette.card)
            .border(1.dp, palette.line, shape).clickable(null, null) {}, verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f, false).horizontalScroll(rememberScrollState()).padding(4.dp), Arrangement.spacedBy(4.dp)) {
                for (login in shown) {
                    Row(Modifier.clip(RoundedCornerShape(18.dp)).background(palette.field).tap { browser.signIns.fill(login) }.height(36.dp).padding(horizontal = 12.dp),
                        Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                        Glyph(Icons.key, 18.dp, palette.accent)
                        Label(login.name.ifEmpty { stringResource(R.string.password) }, Modifier.widthIn(max = 220.dp), size = 14.sp, weight = FontWeight.Medium)
                        // It is of another address of the site, which the user should see.
                        if (login.origin != site) Label(bareAddress(login.origin), Modifier.widthIn(max = 160.dp), palette.text2, 13.sp)
                    }
                }
            }
            IconButton(Icons.sliders, stringResource(R.string.passwords), tint = palette.text2) { browser.showPasswords() }
        }
    }
}

@Composable
fun PasswordList(browser: Browser) {
    val palette = LocalPalette.current
    val settings = browser.settings
    val passwords = browser.passwords
    var text by remember { mutableStateOf(TextFieldValue(browser.passwordsOf)) }
    if (passwords.isLocked) return Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Label(stringResource(R.string.passwords_locked), color = palette.text2, lines = 8)
        Spacer(Modifier.height(18.dp))
        TextButton(stringResource(R.string.passwords_start_over)) {
            browser.sheet = Sheet(browser.activity.getString(R.string.passwords_start_over_text),
                listOf(R.string.passwords_start_over to { passwords.startOver() }, R.string.cancel to {}))
        }
    }
    val all = passwords.all
    val typed = text.text.trim()
    val found = if (typed.isEmpty()) all else all.filter { it.origin.contains(typed, true) || it.name.contains(typed, true) }
    if (all.isNotEmpty()) TextInput(text, stringResource(R.string.search_passwords), Modifier.padding(horizontal = 12.dp).fillMaxWidth()
        .clip(RoundedCornerShape(22.dp)).background(palette.field).height(44.dp).padding(horizontal = 18.dp),
        KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search), isPrivate = true) { text = it }
    LazyColumn(Modifier.fillMaxSize()) {
        if (typed.isEmpty() || all.isEmpty()) item("keeper") {
            Column(Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp)) {
                Group {
                    ChoiceRow(R.string.passwords_keeper, listOf(R.string.passwords_lyra, R.string.passwords_phone, R.string.passwords_nobody), settings.passwords) {
                        browser.setPasswordKeeper(it)
                    }
                    Label(stringResource(when (settings.passwords) {
                        PASSWORDS_IN_LYRA -> if (isEverywhere(browser)) R.string.passwords_synced_text else R.string.passwords_lyra_text
                        PASSWORDS_IN_PHONE -> R.string.passwords_phone_text
                        else -> R.string.passwords_nobody_text
                    }), Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp), palette.text2, 13.sp, lines = 6)
                    if (settings.passwords == PASSWORDS_IN_LYRA)
                        SwitchRow(R.string.confirm_fill_setting, settings.confirmFill, R.string.confirm_fill_text) { settings.confirmFill = it }
                }
                if (all.isNotEmpty()) GroupName(stringResource(R.string.passwords_saved))
            }
        }
        items(found, key = { it.origin + " " + it.name }) { login ->
            val actions = { browser.sheet = actionsFor(browser, login) }
            Row(Modifier.animateItem().fillMaxWidth().tap(hold = actions, action = actions).padding(start = 18.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                SiteIcon(browser, login.origin, siteOf(login.origin), 36)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 8.dp)) {
                    Label(bareAddress(login.origin))
                    Label(login.name.ifEmpty { stringResource(R.string.no_user_name) }, color = palette.text2, size = 13.sp)
                }
                IconButton(Icons.more, stringResource(R.string.menu), tint = palette.text2, action = actions)
            }
        }
        if (found.isEmpty()) item("none") {
            Label(stringResource(if (all.isEmpty()) R.string.no_passwords else R.string.nothing_found), Modifier.padding(horizontal = 30.dp, vertical = 14.dp), palette.text2, lines = 6)
        }
        if (typed.isEmpty() && passwords.never.isNotEmpty()) {
            item("never") { Column(Modifier.padding(horizontal = 12.dp)) { GroupName(stringResource(R.string.passwords_never)) } }
            items(passwords.never, key = { "never $it" }) { origin ->
                Row(Modifier.animateItem().fillMaxWidth().padding(start = 30.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Label(bareAddress(origin), Modifier.weight(1f))
                    IconButton(Icons.close, stringResource(R.string.delete), tint = palette.text2) { passwords.allow(origin) }
                }
            }
        }
        item("end") { Spacer(Modifier.height(24.dp)) }
    }
}

/** Whether what is deleted here goes on the other devices too. */
private fun isEverywhere(browser: Browser) = browser.sync.isOn && browser.sync.sharesPasswords

private fun actionsFor(browser: Browser, login: Login): Sheet {
    val activity = browser.activity
    val passwords = browser.passwords
    val actions = mutableListOf<Pair<Int, () -> Unit>>()
    if (login.name.isNotEmpty()) actions += R.string.copy_user_name to { activity.copy(login.name) }
    actions += R.string.copy_password to { activity.confirmUser(R.string.confirm_show) { activity.copySecret(login.password) } }
    actions += R.string.show_password to {
        activity.confirmUser(R.string.confirm_show) {
            browser.form = Form(bareAddress(login.origin), listOf(R.string.user_name to login.name, R.string.password to login.password),
                R.string.save, true) { (name, password) -> password.isNotEmpty() && passwords.change(login, name.trim(), password) }
        }
    }
    if (login.old.isNotEmpty()) actions += R.string.copy_old_password to { activity.confirmUser(R.string.confirm_show) { activity.copySecret(login.old) } }
    actions += R.string.open_site to { browser.go(login.origin) }
    actions += (if (isEverywhere(browser)) R.string.delete_everywhere else R.string.delete) to {
        val undo = passwords.remove(login)
        browser.notice = Notice(activity.getString(R.string.password_removed), R.string.undo, run = undo)
    }
    return Sheet(bareAddress(login.origin) + if (login.old.isEmpty()) "" else "\n" + run {
        val date = DateUtils.formatDateTime(activity, login.since, DateUtils.FORMAT_SHOW_DATE)
        val device = browser.sync.devices.find { login.by.length == 8 && it.id.startsWith(login.by) }
        if (device == null) activity.getString(R.string.password_replaced, date) else activity.getString(R.string.password_replaced_by, date, device.name)
    }, actions)
}

internal fun newLogin(browser: Browser) {
    browser.form = Form(browser.activity.getString(R.string.new_password),
        listOf(R.string.address to "", R.string.user_name to "", R.string.password to ""), R.string.save, true) { (site, name, password) ->
        val address = site.trim()
        val origin = originOf(if ("://" in address) address else "https://$address")
        if (origin == null || ' ' in origin || password.isEmpty() || browser.passwords.find(origin, name.trim()) != null) false
        else true.also { browser.passwords.save(origin, name.trim(), password) }
    }
}

internal fun importPasswords(browser: Browser) = browser.activity.chooseFiles(arrayOf("*/*"), false) { files ->
    val file = File(files?.firstOrNull() ?: return@chooseFiles)
    val result = runCatching { if (file.length() > 20_000_000) null else browser.passwords.import(file.readText()) }.getOrNull()
    // It is a copy of the chosen one, with every password in it.
    file.delete()
    val texts = browser.activity.resources
    browser.notice = Notice(if (result == null) texts.getString(R.string.passwords_import_failed) else listOfNotNull(
        texts.getQuantityString(R.plurals.passwords_added, result.added, result.added),
        if (result.kept > 0) texts.getQuantityString(R.plurals.passwords_kept, result.kept, result.kept) else null,
        texts.getString(R.string.passwords_delete_file)).joinToString(" "), long = true)
}

/** To take passwords to other browsers, and from them. */
internal fun passwordFiles(browser: Browser): Sheet {
    val activity = browser.activity
    val passwords = browser.passwords
    fun export() = activity.confirmUser(R.string.confirm_show) { activity.createFile("passwords.csv") { uri ->
        val done = runCatching { checkNotNull(activity.contentResolver.openOutputStream(uri, "wt")).use { it.write(passwords.export().toByteArray()) } }.isSuccess
        browser.notice = Notice(activity.getString(if (done) R.string.passwords_exported else R.string.export_failed), long = true)
    } }
    fun ask(text: Int, action: Int, run: () -> Unit) { browser.sheet = Sheet(activity.getString(text), listOf(action to run, R.string.cancel to {})) }
    return Sheet(activity.getString(R.string.passwords), listOf<Pair<Int, () -> Unit>>(R.string.import_file to { importPasswords(browser) }) +
        if (passwords.all.isEmpty()) emptyList() else listOf(
            R.string.export_file to { ask(R.string.passwords_export_text, R.string.export_file) { export() } },
            R.string.delete_all to { ask(if (isEverywhere(browser)) R.string.passwords_delete_everywhere else R.string.passwords_delete_all, R.string.delete_all) { passwords.removeAll() } }))
}
