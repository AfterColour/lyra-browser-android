package io.github.aftercolour.lyra

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.wpewebkit.wpeview.WPELoginForm
import org.wpewebkit.wpeview.WebSettings
import org.wpewebkit.wpeview.WebView

/** Offers the saved passwords to the login forms of pages, and to save what the user signs in with. A page gets nothing before the user picks it. */
class SignIns(private val browser: Browser) {
    private val settings = browser.settings
    private val passwords get() = browser.passwords

    /** The login form of the page of [tab] that the user is in. */
    private class Place(val tab: Tab, val view: WebView, val form: WPELoginForm)
    private var place by mutableStateOf<Place?>(null)

    /** What to fill in once the form has the focus again, which it loses while Android asks for the finger. */
    private class Waiting(val login: Login, val origin: String, val until: Long)
    private var waiting: Waiting? = null

    /** The saved sign-ins for the field that the user is in, until one of them is filled in or the user types another. */
    val offered: List<Login> get() {
        val here = place?.takeIf { it.tab === browser.selected && it.tab.reader == null } ?: return emptyList()
        val field = here.form.focusedField ?: return emptyList()
        val found = passwords.forOrigin(here.form.origin)
        if (found.any { isIn(it, here.form) }) return emptyList()
        val name = here.form.fields.find { it.role == WPELoginForm.ROLE_USERNAME }?.value ?: here.tab.signInName?.takeIf { it.first == here.form.origin }?.second
        return when (field.role) {
            WPELoginForm.ROLE_USERNAME -> found.filter { it.name.startsWith(field.value, true) }
            WPELoginForm.ROLE_PASSWORD -> if (field.value.isEmpty()) found.sortedByDescending { it.name == name } else emptyList()
            else -> emptyList()
        }
    }

    /** The site that the form is of. */
    val origin: String? get() = place?.form?.origin

    private fun isIn(login: Login, form: WPELoginForm) =
        form.fields.all { it.value == when (it.role) {
            WPELoginForm.ROLE_USERNAME -> login.name
            WPELoginForm.ROLE_PASSWORD -> login.password
            else -> it.value
        } }

    fun fill(login: Login) {
        val origin = place?.form?.origin ?: return
        if (!settings.confirmFill) return put(login)
        browser.activity.confirmUser(R.string.confirm_fill) {
            waiting = Waiting(login, origin, SystemClock.uptimeMillis() + 3000)
            if (place?.form?.origin == origin) put(login)
        }
    }

    private fun put(login: Login) {
        val here = place ?: return
        waiting = null
        val values = here.form.fields.mapNotNull { field ->
            when (field.role) {
                WPELoginForm.ROLE_USERNAME -> if (login.name.isEmpty()) null else field to login.name
                WPELoginForm.ROLE_PASSWORD -> field to login.password
                else -> null
            }
        }
        here.view.fillLoginForm(here.form, values.toMap())
        if (login.name.isNotEmpty()) here.tab.signInName = here.form.origin to login.name
        if (!here.tab.isPrivate) passwords.touch(login)
    }

    /** Says who hears of the sign-ins of a page: Lyra, Android, or nobody. */
    fun apply(tab: Tab, view: WebView) {
        val own = settings.passwords == PASSWORDS_IN_LYRA
        view.settings.autofillMode = when {
            settings.passwords != PASSWORDS_IN_PHONE -> WebSettings.AUTOFILL_OFF
            tab.isPrivate -> WebSettings.AUTOFILL_FILL_ONLY
            else -> WebSettings.AUTOFILL_FILL_AND_SAVE
        }
        view.setLoginFormListener(if (own) Listener(tab) else null)
        if (!own) leave(tab)
    }

    /** The page of the tab is gone. */
    fun leave(tab: Tab) { if (place?.tab === tab) place = null }

    private inner class Listener(private val tab: Tab) : WPELoginForm.Listener {
        override fun onLoginFormFocused(view: WebView, form: WPELoginForm?) {
            if (form == null) return leave(tab)
            if (tab.view !== view || originOf(form.origin) == null) return
            place = Place(tab, view, form)
            if (form.fields.any { it.role != WPELoginForm.ROLE_USERNAME && it.value.isNotEmpty() }) tab.typedForm = form
            form.fields.find { it.role == WPELoginForm.ROLE_USERNAME && it.value.isNotEmpty() }?.let { tab.signInName = form.origin to it.value }
            waiting?.let { if (it.until < SystemClock.uptimeMillis()) waiting = null else if (it.origin == form.origin) put(it.login) }
        }

        override fun onLoginFormSubmitted(view: WebView, form: WPELoginForm) {
            if (tab.view !== view) return
            tab.typedForm = null
            offerToSave(tab, form)
        }
    }

    /** The page gets another address. Some sites sign in with a script, which submits nothing: a new address is all there is to see. */
    fun moved(tab: Tab, url: String) {
        val form = tab.typedForm ?: return
        if (url == tab.url) return
        tab.typedForm = null
        // Not if the user went elsewhere instead, or if the form is of another site in a frame.
        if (originOf(url) == form.origin && originOf(tab.url.orEmpty()) == form.origin) offerToSave(tab, form)
    }

    private fun offerToSave(tab: Tab, form: WPELoginForm) {
        val origin = form.origin
        if (tab.isPrivate || originOf(origin) == null || passwords.isLocked) return
        fun value(role: Int) = form.fields.lastOrNull { it.role == role }?.value.orEmpty()
        val password = value(WPELoginForm.ROLE_NEW_PASSWORD).ifEmpty { value(WPELoginForm.ROLE_PASSWORD) }
        // Many sites ask for the name on a page of its own, and some for the new password without any name.
        val name = value(WPELoginForm.ROLE_USERNAME).ifEmpty { tab.signInName?.takeIf { it.first == origin }?.second }
            ?: passwords.forOrigin(origin).filter { it.origin == origin }.singleOrNull()?.name.orEmpty()
        if (password.isEmpty() || passwords.isRefused(origin)) return
        val key = "password $origin"
        browser.questions.removeAll { it.tab === tab && it.key == key }
        passwords.forOrigin(origin).find { it.password == password && (it.name == name || name.isEmpty()) }?.let { return passwords.touch(it) }
        val known = passwords.find(origin, name)
        val text = bareAddress(origin) + if (name.isEmpty()) "" else "\n$name"
        val activity = browser.activity
        browser.questions += if (known == null)
            Question(tab, activity.getString(R.string.ask_save_password), text, R.string.save, R.string.not_now, key = key,
                other = R.string.never_here to { passwords.refuse(origin) }) { yes, _, _ -> if (yes == true) passwords.save(origin, name, password) }
        else Question(tab, activity.getString(R.string.ask_update_password), text, R.string.update, R.string.not_now, key = key) { yes, _, _ ->
            if (yes == true) passwords.save(origin, name, password)
        }
    }
}
