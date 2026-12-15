package io.github.aftercolour.lyra

import android.net.Uri
import java.util.Locale

private val HOST = Regex("""^([\p{L}\p{N}_-]+\.)+\p{L}[\p{L}\p{N}-]+\.?(:\d{1,5})?([/?#].*)?$""")
private val LOCAL = Regex("""^(localhost|\d{1,3}(\.\d{1,3}){3}|\[[0-9a-fA-F:]+])(:\d{1,5})?([/?#].*)?$""")
private val SCHEME = Regex("^(https?|about):.+", RegexOption.IGNORE_CASE)

class SearchEngine(val name: String, val url: String)

/** The first one is the default. */
val SEARCH_ENGINES = listOf(
    SearchEngine("DuckDuckGo", "https://duckduckgo.com/?q="),
    SearchEngine("Google", "https://www.google.com/search?q="),
    SearchEngine("Bing", "https://www.bing.com/search?q="),
    SearchEngine("Brave", "https://search.brave.com/search?q="),
    SearchEngine("Kagi", "https://kagi.com/search?q="),
    SearchEngine("Startpage", "https://www.startpage.com/do/search?q="),
    SearchEngine("Ecosia", "https://www.ecosia.org/search?q="),
    SearchEngine("Qwant", "https://www.qwant.com/?q="),
    SearchEngine("Mojeek", "https://www.mojeek.com/search?q="),
    SearchEngine("Perplexity", "https://www.perplexity.ai/search?q="))

/** "yt cats" searches YouTube: a keyword, a space and the query. */
private fun keyword(key: String): SearchEngine? {
    val language = Locale.getDefault().language
    return when (key.lowercase()) {
        "yt" -> SearchEngine("YouTube", "https://m.youtube.com/results?search_query=")
        "w" -> SearchEngine("Wikipedia", "https://$language.wikipedia.org/w/index.php?search=")
        "gh" -> SearchEngine("GitHub", "https://github.com/search?q=")
        "maps" -> SearchEngine("Google Maps", "https://www.google.com/maps/search/")
        "tr" -> SearchEngine("Google Translate", "https://translate.google.com/?sl=auto&tl=$language&text=")
        "rd" -> SearchEngine("Reddit", "https://www.reddit.com/search/?q=")
        "img" -> SearchEngine("Bing", "https://www.bing.com/images/search?q=")
        else -> null
    }
}

/** What the typed text opens: an address, or a search for [query] with the engine called [engine]. */
class Destination(val url: String, val engine: String? = null, val query: String = "")

fun destinationFor(typed: String, engine: SearchEngine): Destination {
    val text = typed.trim()
    val hasSpace = text.any(Char::isWhitespace)
    if (!hasSpace) when {
        SCHEME.matches(text) -> return Destination(text)
        LOCAL.matches(text) -> return Destination("http://$text")
        HOST.matches(text) -> return Destination("https://$text")
    }
    val query = text.substringAfter(' ', "").trim()
    val site = if (query.isEmpty()) null else keyword(text.substringBefore(' '))
    return if (site != null) Destination(site.url + Uri.encode(query), site.name, query)
    else Destination(engine.url + Uri.encode(text), engine.name, text)
}

/** The site of an address as the capsule shows it. */
fun siteOf(url: String): String =
    Uri.parse(url).host?.lowercase()?.removePrefix("www.")?.takeIf(String::isNotEmpty) ?: url

/** "https://www.example.com/a/" as "example.com/a". */
fun bareAddress(url: String): String = url.substringAfter("://").removePrefix("www.").trimEnd('/')

/** Whether the host is in the user's own network, where sites often have no HTTPS. */
fun isLocalHost(host: String): Boolean =
    '.' !in host || ':' in host || host.matches(Regex("""[\d.]+""")) ||
        listOf(".local", ".lan", ".home", ".internal", ".home.arpa", ".localhost").any(host::endsWith)

private val TRACKING_PREFIXES = listOf("utm_", "pk_", "mtm_")
private val TRACKING = setOf("fbclid", "gclid", "gclsrc", "dclid", "gbraid", "wbraid", "msclkid", "yclid", "ysclid",
    "twclid", "ttclid", "li_fat_id", "igshid", "igsh", "mc_eid", "mc_cid", "_hsenc", "_hsmi", "__hssc", "__hstc",
    "__hsfp", "hsctatracking", "mkt_tok", "oly_anon_id", "oly_enc_id", "vero_id", "vero_conv", "wickedid", "rb_clickid",
    "_openstat", "s_kwcid", "ef_id", "epik", "_gl", "_ga", "srsltid")

/** The address without the parameters that only tell sites where a visitor came from. */
fun withoutTracking(url: String): String {
    val start = url.indexOf('?')
    val end = url.indexOf('#').let { if (it < 0) url.length else it }
    if (start < 0 || start > end || !url.startsWith("http", true)) return url
    val host = siteOf(url)
    fun on(vararg sites: String) = sites.any { host == it || host.endsWith(".$it") }
    val parameters = url.substring(start + 1, end).split('&')
    val kept = parameters.filterNot { parameter ->
        val name = parameter.substringBefore('=').lowercase()
        name in TRACKING || TRACKING_PREFIXES.any(name::startsWith) ||
            (name == "si" && on("youtube.com", "youtu.be", "spotify.com")) || (name == "pp" && on("youtube.com"))
    }
    if (kept.size == parameters.size) return url
    return url.substring(0, start) + (if (kept.isEmpty()) "" else "?" + kept.joinToString("&")) + url.substring(end)
}
