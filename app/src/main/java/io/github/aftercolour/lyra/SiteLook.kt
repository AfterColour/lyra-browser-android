package io.github.aftercolour.lyra

import org.json.JSONArray
import org.json.JSONObject

const val LOOK_OWN = 4

/** In percent. */
val LOOK_SIZES = 80..160

/** The colors of a page: every color of it is moved to where it stands between the background and the text, and keeps its hue. */
data class PageColors(val background: Int, val text: Int, val links: Int) {
    fun toList() = listOf(background, text, links)
}

private fun colors(background: Long, text: Long, links: Long) = PageColors(background.toInt(), text.toInt(), links.toInt())

private val PAGE_COLORS = listOf(
    colors(0xFFF6ECD9, 0xFF4A3A28, 0xFF97501A), // sepia
    colors(0xFF3A3B40, 0xFFDCDCE0, 0xFF9CC2F5), // gray
    colors(0xFF141416, 0xFFD8D8DC, 0xFF8AB4F8)) // dark

private val LOOK_FONTS = listOf("", "Roboto, sans-serif", "\"Noto Serif\", serif", "\"Droid Sans Mono\", monospace")

/** How the user wants a site to look. */
data class SiteLook(
    /** 0 for those of the site, 1 sepia, 2 gray, 3 dark, [LOOK_OWN] for [own]. */
    val colors: Int = 0,
    val own: PageColors = colors(0xFFF2EFE6, 0xFF2B2A27, 0xFFA03A8F),
    /** 0 for that of the site, 1 without serifs, 2 with them, 3 with letters of one width. */
    val font: Int = 0,
    /** Of the text, in percent. */
    val size: Int = 100,
) {
    val isPlain get() = colors == 0 && font == 0 && size == 100
    val pageColors get() = if (colors == LOOK_OWN) own else PAGE_COLORS.getOrNull(colors - 1)

    /** What site-look.js takes, or null if there is nothing for it to do. */
    fun forScript(): JSONObject? {
        if (colors == 0 && font == 0) return null
        val shades = pageColors?.toList()?.map { "rgb(${it shr 16 and 255}, ${it shr 8 and 255}, ${it and 255})" }
        return JSONObject().put("c", shades?.let(::JSONArray) ?: JSONObject.NULL).put("f", LOOK_FONTS[font])
    }

    fun write(): JSONArray = JSONArray(listOf(colors) + own.toList() + listOf(font, size))

    companion object {
        fun read(saved: Any): SiteLook? {
            val list = saved as? JSONArray ?: return null
            return SiteLook(list.getInt(0).coerceIn(0, LOOK_OWN), PageColors(list.getInt(1), list.getInt(2), list.getInt(3)),
                list.getInt(4).coerceIn(LOOK_FONTS.indices), list.getInt(5).coerceIn(LOOK_SIZES))
        }
    }
}
