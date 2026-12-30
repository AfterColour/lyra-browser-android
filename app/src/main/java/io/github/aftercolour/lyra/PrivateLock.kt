package io.github.aftercolour.lyra

import android.app.KeyguardManager
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** How long the user may choose a file or the like in another app before the private tabs are locked after all. */
private const val ANSWER_TIME = 2 * 60_000L

/** Shows the private tabs only to the owner of the phone once the user has left Lyra. */
class PrivateLock(private val browser: Browser) {
    var isShut by mutableStateOf(false)
        private set
    private var leftAt = 0L
    private var asked = false

    /** Android can tell who it is only on a phone with a lock. */
    var isPossible by mutableStateOf(isPhoneLocked)
        private set
    private val isPhoneLocked get() = browser.activity.getSystemService(KeyguardManager::class.java).isDeviceSecure

    /** The lock is what the user sees instead of the selected tab. */
    val hides: Boolean get() = isShut && browser.selected?.isPrivate == true

    private val isWanted get() = browser.settings.lockPrivate && !isShut && browser.tabs.any { it.isPrivate } && isPhoneLocked

    /** Lyra goes off the screen. If it [waits] for the user to choose something elsewhere, they are soon back. */
    fun left(waits: Boolean) {
        if (!isWanted) return
        if (waits) leftAt = SystemClock.elapsedRealtime() else shut()
    }

    fun came() {
        isPossible = isPhoneLocked
        if (leftAt != 0L && SystemClock.elapsedRealtime() - leftAt > ANSWER_TIME && isWanted) shut()
        leftAt = 0
    }

    fun shut() {
        if (!isWanted) return
        asked = false
        isShut = true
    }

    fun open() = browser.activity.confirmUser(R.string.private_tabs) { isShut = false }

    /** Asks by itself, but not again after the user has sent the question away. */
    fun openOnce() {
        if (asked) return
        asked = true
        open()
    }

    /** There are no private tabs any more. */
    fun forget() { isShut = false }

    fun set(on: Boolean) {
        // Whoever has the phone in their hands must not turn it off for the next time.
        if (on) browser.settings.lockPrivate = true else browser.activity.confirmUser(R.string.lock_private) { browser.settings.lockPrivate = false }
    }
}
