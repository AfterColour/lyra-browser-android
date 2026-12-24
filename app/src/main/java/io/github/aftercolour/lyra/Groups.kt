package io.github.aftercolour.lyra

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Tabs that belong together, with a name and a color. They are next to each other in the row of tabs. */
class TabGroup(name: String, color: Int, collapsed: Boolean = false) {
    val id = ++last
    var name by mutableStateOf(name)
    /** One of [GROUP_COLORS]. */
    var color by mutableStateOf(color)
    /** Only its name is shown among the tabs. */
    var collapsed by mutableStateOf(collapsed)

    companion object { private var last = 0L }
}

/** The names of the colors, whose shades are up to the look of Lyra. */
val GROUP_COLORS = listOf(R.string.blue, R.string.red, R.string.yellow, R.string.green, R.string.pink, R.string.purple, R.string.cyan, R.string.orange, R.string.grey)

/** Puts tabs into groups and takes them out. A group is there as long as it has tabs. */
class Groups(private val browser: Browser) {
    private val tabs get() = browser.tabs

    /** The one whose name and color the user changes now. */
    var open by mutableStateOf<TabGroup?>(null)

    fun of(isPrivate: Boolean): List<TabGroup> = tabs.filter { it.isPrivate == isPrivate }.mapNotNull { it.group }.distinct()

    fun tabsOf(group: TabGroup): List<Tab> = tabs.filter { it.group === group }

    fun nameOf(group: TabGroup): String = group.name.ifBlank { browser.activity.getString(R.string.unnamed_group) }

    /** Two tabs side by side are in the same group. */
    private fun withPair(tab: Tab): List<Tab> = tab.pair?.run { listOf(left, right) } ?: listOf(tab)

    /** Makes a group of the tabs, where the first of them is. */
    fun make(vararg chosen: Tab) {
        val used = tabs.mapNotNull { it.group?.color }.toSet()
        val group = TabGroup("", GROUP_COLORS.indices.firstOrNull { it !in used } ?: (used.size % GROUP_COLORS.size))
        for (tab in chosen) for (it in withPair(tab)) it.group = group
        gather()
        open = group
    }

    fun add(tab: Tab, group: TabGroup) {
        if (tab.group === group) return
        // It comes last, wherever it was.
        for (it in withPair(tab)) {
            tabs.remove(it)
            tabs.add(tabs.indexOfLast { it.group === group } + 1, it)
            it.group = group
        }
    }

    /** Takes the tab out of its group, to right after it. */
    fun leave(tab: Tab) {
        val group = tab.group ?: return
        for (it in withPair(tab).reversed()) {
            tabs.add(tabs.indexOfLast { it.group === group }, it.also(tabs::remove))
            it.group = null
        }
    }

    fun dissolve(group: TabGroup) {
        for (tab in tabsOf(group)) tab.group = null
        if (open === group) open = null
    }

    fun newTab(group: TabGroup) {
        val isPrivate = tabsOf(group).firstOrNull()?.isPrivate ?: return
        add(browser.newTab(isPrivate = isPrivate), group)
        group.collapsed = false
    }

    /** Closes all tabs of the group, with a way back unless they are private. */
    fun close(group: TabGroup) {
        val closed = tabsOf(group)
        val first = closed.firstOrNull() ?: return
        val at = tabs.indexOf(first)
        val overview = browser.overview
        open = null
        for (tab in closed) {
            tab.view?.let { tab.savedState = it.saveState() }
            tab.wasOpen = true
        }
        if (browser.selected in closed) {
            val others = tabs.filter { it !in closed }
            val next = others.filter { it.isPrivate == first.isPrivate }.maxByOrNull { it.lastShown } ?: others.maxByOrNull { it.lastShown }
            if (next != null) browser.select(next) else browser.newTab()
            browser.overview = overview && next != null
        }
        closed.forEach(browser::close)
        if (first.isPrivate) return
        browser.notice = Notice(browser.activity.getString(R.string.group_closed), R.string.undo) {
            tabs.addAll(at.coerceAtMost(tabs.size), closed.filter { it !in tabs })
            gather()
        }
    }

    /** Brings the tabs of each pair and of each group together after something came between them. */
    internal fun gather() {
        for (pair in tabs.mapNotNull { it.pair }.distinct()) {
            if (tabs.indexOf(pair.right) == tabs.indexOf(pair.left) + 1) continue
            tabs.remove(pair.right)
            tabs.add(tabs.indexOf(pair.left) + 1, pair.right)
        }
        for (group in tabs.mapNotNull { it.group }.distinct()) {
            val members = tabsOf(group)
            val at = tabs.indexOf(members.first())
            if (tabs.indexOf(members.last()) == at + members.size - 1) continue
            tabs.removeAll(members)
            tabs.addAll(at, members)
        }
    }

    /** What the user can do with the tab they hold the finger on. */
    fun askAbout(tab: Tab) {
        val group = tab.group
        val actions = mutableListOf<Pair<String, () -> Unit>>(browser.activity.getString(R.string.new_group) to { make(tab) })
        for (other in of(tab.isPrivate)) if (other !== group) actions += browser.activity.getString(R.string.add_to_group, nameOf(other)) to { add(tab, other) }
        if (group != null) actions += browser.activity.getString(R.string.leave_group) to { leave(tab) }
        val here = browser.selected
        if (tab.pair != null) actions += browser.activity.getString(R.string.separate) to { browser.pairs.leave(tab) }
        if (here != null && browser.pairs.canJoin(here, tab)) actions += browser.activity.getString(R.string.show_beside) to { browser.pairs.join(here, tab, arrives = tab) }
        actions += browser.activity.getString(R.string.close_tab) to { browser.dismiss(tab) }
        browser.sheet = Sheet(tab.title.ifBlank { tab.url?.let(::siteOf) ?: browser.activity.getString(R.string.start_page) }, emptyList(), more = actions)
    }
}
