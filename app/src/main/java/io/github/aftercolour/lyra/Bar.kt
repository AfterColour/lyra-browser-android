package io.github.aftercolour.lyra

import org.json.JSONArray
import org.json.JSONObject

/** What a button of the address bar or of the toolbar does. */
enum class BarButton(val title: Int) {
    BACK(R.string.back), FORWARD(R.string.forward), RELOAD(R.string.reload), HOME(R.string.start_page),
    NEW_TAB(R.string.new_tab), TABS(R.string.tabs), FAVORITE(R.string.add_favorite), SHARE(R.string.share),
    READER(R.string.reader), TRANSLATE(R.string.translate_page), FIND(R.string.find), DARK(R.string.dark_page), LOOK(R.string.site_look),
    DESKTOP(R.string.desktop_site),
    HISTORY(R.string.history), DOWNLOADS(R.string.downloads), VPN(R.string.vpn), SETTINGS(R.string.settings), MENU(R.string.menu)
}

/** A place for buttons. */
enum class BarSlot(val title: Int) {
    LEFT(R.string.slot_left), INSIDE(R.string.slot_inside), RIGHT(R.string.slot_right), TOOLS(R.string.slot_tools)
}

/** How the address bar looks and what is on it. The toolbar is always at the bottom, and is not there without buttons. */
data class BarStyle(
    val top: Boolean = false,
    /** A capsule above the page, rather than a bar from edge to edge. */
    val floating: Boolean = true,
    val left: List<BarButton> = emptyList(),
    /** At the end of the address field. */
    val inside: List<BarButton> = emptyList(),
    val right: List<BarButton> = emptyList(),
    val tools: List<BarButton> = emptyList(),
    /** In dp, as [corner]. */
    val height: Int = 52,
    val corner: Int = 26,
    val centered: Boolean = true,
    /** Makes room for the page while it is scrolled down. */
    val hides: Boolean = true,
) {
    operator fun get(slot: BarSlot) = when (slot) {
        BarSlot.LEFT -> left
        BarSlot.INSIDE -> inside
        BarSlot.RIGHT -> right
        BarSlot.TOOLS -> tools
    }

    fun with(slot: BarSlot, buttons: List<BarButton>) = when (slot) {
        BarSlot.LEFT -> copy(left = buttons)
        BarSlot.INSIDE -> copy(inside = buttons)
        BarSlot.RIGHT -> copy(right = buttons)
        BarSlot.TOOLS -> copy(tools = buttons)
    }

    /** The menu is the way to the settings, so one button for it always stays. */
    fun canRemove(button: BarButton) = button != BarButton.MENU || BarSlot.entries.sumOf { slot -> get(slot).count { it == button } } > 1

    fun hasRoom(slot: BarSlot) = if (slot == BarSlot.TOOLS) tools.size < 7 else left.size + inside.size + right.size < 6

    fun write(): String = JSONObject().put("top", top).put("floating", floating).put("height", height).put("corner", corner)
        .put("centered", centered).put("hides", hides).put("knowsTranslate", true)
        .apply { for (slot in BarSlot.entries) put(slot.name, JSONArray(get(slot).map { it.name })) }.toString()

    companion object {
        fun read(text: String): BarStyle {
            val json = JSONObject(text)
            fun buttons(slot: BarSlot) = json.getJSONArray(slot.name).let { list ->
                List(list.length()) { i -> BarButton.entries.find { it.name == list.getString(i) } }.filterNotNull()
            }
            val style = BarStyle(json.getBoolean("top"), json.getBoolean("floating"), buttons(BarSlot.LEFT), buttons(BarSlot.INSIDE),
                buttons(BarSlot.RIGHT), buttons(BarSlot.TOOLS), json.getInt("height").coerceIn(HEIGHTS), json.getInt("corner").coerceIn(CORNERS),
                json.getBoolean("centered"), json.getBoolean("hides"))
            val whole = if (BarSlot.entries.any { BarButton.MENU in style[it] }) style else style.copy(right = style.right + BarButton.MENU)
            // Saved by a Lyra that did not translate yet: the button goes where it is in the ready-made ones.
            if (json.has("knowsTranslate") || BarSlot.entries.any { BarButton.TRANSLATE in whole[it] }) return whole
            val slot = BarSlot.entries.find { BarButton.READER in whole[it] } ?: return whole
            return whole.with(slot, whole[slot].flatMap { if (it == BarButton.READER) listOf(BarButton.TRANSLATE, it) else listOf(it) })
        }

        val HEIGHTS = 40..64
        val CORNERS = 0..32

        val LYRA = BarStyle(left = listOf(BarButton.BACK), inside = listOf(BarButton.TRANSLATE, BarButton.READER), right = listOf(BarButton.TABS, BarButton.MENU))

        /** Ready-made ones, after browsers that people are used to. */
        val PRESETS = listOf(
            R.string.bar_lyra to LYRA,
            R.string.bar_safari to BarStyle(floating = false, inside = listOf(BarButton.TRANSLATE, BarButton.READER, BarButton.RELOAD),
                tools = listOf(BarButton.BACK, BarButton.FORWARD, BarButton.SHARE, BarButton.FAVORITE, BarButton.TABS, BarButton.MENU),
                height = 46, corner = 14),
            R.string.bar_samsung to BarStyle(top = true, floating = false,
                inside = listOf(BarButton.TRANSLATE, BarButton.READER, BarButton.FAVORITE, BarButton.RELOAD),
                tools = listOf(BarButton.BACK, BarButton.FORWARD, BarButton.HOME, BarButton.TABS, BarButton.MENU), height = 46, corner = 23),
            R.string.bar_chrome to BarStyle(top = true, floating = false, left = listOf(BarButton.HOME), inside = listOf(BarButton.TRANSLATE, BarButton.READER),
                right = listOf(BarButton.NEW_TAB, BarButton.TABS, BarButton.MENU), height = 44, corner = 22, centered = false),
            R.string.bar_firefox to BarStyle(floating = false, inside = listOf(BarButton.TRANSLATE, BarButton.READER, BarButton.SHARE),
                right = listOf(BarButton.NEW_TAB, BarButton.TABS, BarButton.MENU), height = 44, corner = 8, centered = false),
            R.string.bar_two_rows to BarStyle(inside = listOf(BarButton.TRANSLATE, BarButton.READER, BarButton.RELOAD),
                tools = listOf(BarButton.BACK, BarButton.FORWARD, BarButton.NEW_TAB, BarButton.TABS, BarButton.MENU), height = 48, corner = 24),
            R.string.bar_minimal to BarStyle(right = listOf(BarButton.MENU), height = 42, corner = 21),
        )
    }
}
