package io.github.aftercolour.lyra

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset

/** Neither of the two sites gets narrower than this part of the room for both. */
const val LEAST_SHARE = .3f

/** A site that is pushed below this part of the room goes away as the border is let go of. */
const val GONE_SHARE = LEAST_SHARE * .55f

/** Two tabs that a wide screen shows side by side. [share] is the part of the width that the left one has. The one that [arrives] comes to the other with a movement. */
class TabPair(left: Tab, right: Tab, share: Float = .5f, arrives: Tab? = null) {
    var left by mutableStateOf(left)
        private set
    var right by mutableStateOf(right)
        private set
    var share by mutableFloatStateOf(share.coerceIn(LEAST_SHARE, 1 - LEAST_SHARE))

    // Where they are on their way to that.
    /** The part that the left one has right now, from nothing to all. */
    var spread by mutableFloatStateOf(if (arrives == null) this.share else if (arrives === left) 0f else 1f)
    /** 0 while one fills the room as it does alone, 1 when both are cards. */
    var joined by mutableFloatStateOf(if (arrives == null) 1f else 0f)
    var arriving by mutableStateOf(arrives)
    var arrived by mutableFloatStateOf(if (arrives == null) 1f else 0f)
    /** The one that came hides behind its [veil] until its page has drawn something. */
    val veiled = arrives
    var veil by mutableFloatStateOf(1f)
    /** Where in the window the finger let go of the one that arrives. */
    var from: Offset? = null
    /** Goes from 1 to 0 as they change places. */
    var crossing by mutableFloatStateOf(0f)
    /** The finger has the border, which moved with this speed in parts of the room per second as it was let go of. */
    var held by mutableStateOf(false)
    var speed = 0f
    /** The one that goes away. */
    var leaving by mutableStateOf<Tab?>(null)
    internal var closes = false

    /** The one that goes away if the finger lets go of the border now. */
    val doomed: Tab? get() = if (!held) leaving else if (spread < GONE_SHARE) left else if (spread > 1 - GONE_SHARE) right else null

    fun other(tab: Tab) = if (tab === left) right else left
    fun partOf(tab: Tab) = if (tab === left) spread else 1 - spread

    /** How much of a page its icon hides: all of it where the page is too small to be read, or behind the other one. */
    fun cover(tab: Tab): Float {
        val across = (crossing * (1 - crossing) * 8).coerceIn(0f, 1f)
        if (tab === veiled && veil > 0f) return veil
        return maxOf(across, ((1 - partOf(tab) / LEAST_SHARE) / .45f).coerceIn(0f, 1f))
    }

    internal fun turn() {
        left = right.also { right = left }
        share = 1 - share
        spread = 1 - spread
        crossing = 1f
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

    /** The one that [arrives] comes with a movement if the two are on the screen. */
    fun join(left: Tab, right: Tab, share: Float = .5f, arrives: Tab? = null): TabPair {
        part(left)
        part(right)
        // The page that makes room shows its own color where it is not drawn yet.
        if (arrives != null) (if (arrives === left) right else left).let { if (it.shownView != null) it.ground = browser.edge.colorOf(it.shownView) ?: it.ground }
        val pair = TabPair(left, right, share, arrives)
        left.pair = pair
        right.pair = pair
        right.group = left.group
        browser.groups.gather()
        return pair
    }

    /** Both stay as tabs. */
    fun part(tab: Tab) {
        val pair = tab.pair ?: return
        pair.left.pair = null
        pair.right.pair = null
    }

    /** Takes the tab out of its pair: the other one takes all the room, and this one [closes] or stays among the tabs. */
    fun leave(tab: Tab, closes: Boolean = false) {
        val pair = tab.pair ?: return
        if (pair.leaving != null) return
        pair.closes = closes
        pair.leaving = tab
        if (shown !== pair || browser.overview || browser.fullscreen) return finish(pair)
        if (browser.selected === tab) browser.select(pair.other(tab))
    }

    /** The border was pushed over the tab. */
    fun pushOff(tab: Tab) = leave(tab, browser.settings.pushCloses)

    /** The one that leaves is out of sight. */
    fun finish(pair: TabPair) {
        val tab = pair.leaving ?: return
        pair.leaving = null
        if (tab.pair !== pair) return
        val other = pair.other(tab)
        val wasLeft = tab === pair.left
        // Nobody needs an empty tab.
        if (pair.closes || tab.url == null) browser.remove(tab) {
            if (other in browser.tabs && other.pair == null) if (wasLeft) join(tab, other, pair.share) else join(other, tab, pair.share)
        } else part(tab)
    }

    fun turn(pair: TabPair) {
        pair.turn()
        browser.groups.gather()
    }

    /** Puts the tab on one side of the screen, next to what is on the other one. */
    fun place(tab: Tab, atLeft: Boolean, from: Offset? = null) {
        shown?.let(::finish)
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
        val comes = if (tab === here) other else tab
        val made = if (atLeft) join(tab, other, share, comes) else join(other, tab, share, comes)
        if (comes === tab) made.from = from
        if (pair != null) {
            made.joined = 1f
            made.spread = made.share
        }
        if (tab !== here) browser.select(tab)
    }

    /** An empty tab next to the selected one, for the user to choose its site. */
    fun open() {
        val here = browser.selected ?: return
        val tab = browser.newTab(isPrivate = here.isPrivate)
        if (tab !== here) join(here, tab, arrives = tab)
    }

    /** Opens the address next to the selected tab, which stays selected. */
    fun open(url: String) {
        val here = browser.selected ?: return
        val tab = browser.addAfter(here, url)
        join(here, tab, arrives = tab)
    }
}
