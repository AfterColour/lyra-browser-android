package io.github.aftercolour.lyra

import android.net.Uri

private const val SEARCH = "https://duckduckgo.com/?q="
private val HOST = Regex("""^([\p{L}\p{N}_-]+\.)+\p{L}[\p{L}\p{N}-]+\.?(:\d{1,5})?([/?#].*)?$""")
private val LOCAL = Regex("""^(localhost|\d{1,3}(\.\d{1,3}){3}|\[[0-9a-fA-F:]+])(:\d{1,5})?([/?#].*)?$""")

/** What the user typed, as an address to open: itself, with https added, or a search for it. */
fun addressFor(typed: String): String {
    val text = typed.trim()
    val hasSpace = text.any(Char::isWhitespace)
    return when {
        !hasSpace && Regex("^(https?|about):.+", RegexOption.IGNORE_CASE).matches(text) -> text
        !hasSpace && LOCAL.matches(text) -> "http://$text"
        !hasSpace && HOST.matches(text) -> "https://$text"
        else -> SEARCH + Uri.encode(text)
    }
}

/** The site of an address as the capsule shows it. */
fun siteOf(url: String): String =
    Uri.parse(url).host?.removePrefix("www.")?.takeIf(String::isNotEmpty) ?: url
