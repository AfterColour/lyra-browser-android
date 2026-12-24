package io.github.aftercolour.lyra

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Neither of the two sites gets narrower than this part of the room for both. */
const val LEAST_SHARE = .3f

/** Two tabs that a wide screen shows side by side. [share] is the part of the width that the left one has. */
class TabPair(left: Tab, right: Tab, share: Float = .5f) {
    var left by mutableStateOf(left)
        private set
    var right by mutableStateOf(right)
        private set
    var share by mutableFloatStateOf(share.coerceIn(LEAST_SHARE, 1 - LEAST_SHARE))

    fun other(tab: Tab) = if (tab === left) right else left

    internal fun turn() {
        left = right.also { right = left }
        share = 1 - share
    }
}

/** The tabs that are shown two at a time. The selected one is what the address, the menu and all else is about. */
class Pairs(private val browser: Browser) {
    /** The screen has room for two, as that of an unfolded phone. On a small one, the other tab waits among the rest. */
    var isWide by mutableStateOf(false)

    val shown: TabPair? get() = browser.selected?.pair?.takeIf { isWide }
    /** The tab that is on the screen next to the selected one. */
    val beside: Tab? get() = browser.selected?.let { shown?.other(it) }

    fun canJoin(tab: Tab, other: Tab) = isWide && browser.site == null && tab !== other && tab.isPrivate == other.isPrivate &&
        (tab.pair == null || tab.pair !== other.pair)

    fun join(left: Tab, right: Tab, share: Float = .5f) {
        part(left)
        part(right)
        val pair = TabPair(left, right, share)
        left.pair = pair
        right.pair = pair
        right.group = left.group
        browser.groups.gather()
    }

    /** Both stay as tabs. */
    fun part(tab: Tab) {
        val pair = tab.pair ?: return
        pair.left.pair = null
        pair.right.pair = null
    }

    fun turn(pair: TabPair) {
        pair.turn()
        browser.groups.gather()
    }

    /** Puts the tab on one side of the screen, next to what is on the other one. */
    fun place(tab: Tab, atLeft: Boolean) {
        val here = browser.selected ?: return
        val pair = shown
        if (pair != null && tab.pair === pair) {
            if ((tab === pair.left) != atLeft) turn(pair)
            return browser.select(tab)
        }
        val share = pair?.share ?: .5f
        // The selected tab has nothing beside it yet, so the user chooses that.
        val other = if (pair != null) (if (atLeft) pair.right else pair.left) else if (tab === here) browser.newTab(isPrivate = tab.isPrivate) else here
        if (other === tab || other.isPrivate != tab.isPrivate) return
        part(tab)
        part(other)
        tab.group = other.group
        browser.tabs.remove(tab)
        browser.tabs.add(browser.tabs.indexOf(other) + if (atLeft) 0 else 1, tab)
        if (atLeft) join(tab, other, share) else join(other, tab, share)
        if (tab !== here) browser.select(tab)
    }

    /** An empty tab next to the selected one, for the user to choose its site. */
    fun open() {
        val here = browser.selected ?: return
        val tab = browser.newTab(isPrivate = here.isPrivate)
        if (tab !== here) join(here, tab)
    }

    /** Opens the address next to the selected tab, which stays selected. */
    fun open(url: String) {
        val here = browser.selected ?: return
        join(here, browser.addAfter(here, url))
    }
}
