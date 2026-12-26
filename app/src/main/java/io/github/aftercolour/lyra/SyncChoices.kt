package io.github.aftercolour.lyra

// The settings that are the same on all devices, as the text that travels: "search", the address of the search engine;
// "ads", "strip", "https", "trackers", "dangerous": "1" or "0"; "translate", the language to translate into, or "" for
// Lyra's own; "ads:<site>": "0" where nothing is blocked; "word:<keyword>": the name and the address with %s, a line each.
// Lyra for Windows has the same in src/sync/SyncChoices.cpp.

private fun yes(on: Boolean) = if (on) "1" else "0"
private fun isWeb(url: String) = url.startsWith("https://") || url.startsWith("http://")

private fun words(list: List<Keyword>) = list.associate { "word:" + it.key to it.name + "\n" + if ("%s" in it.url) it.url else it.url + "%s" }

fun syncChoicesNow(settings: Settings): Map<String, String> = mapOf("search" to settings.search.url, "ads" to yes(settings.blockAds), "strip" to yes(settings.stripTracking),
    "https" to yes(settings.httpsOnly), "trackers" to yes(settings.hideFromTrackers), "dangerous" to yes(settings.warnDangerous), "translate" to settings.translateTo) +
    settings.ads.all(false).filterValues { !it }.keys.associate { "ads:$it" to "0" } + words(settings.keywords)

val SYNC_USUAL_CHOICES: Map<String, String> by lazy {
    mapOf("search" to SEARCH_ENGINES[0].url, "ads" to "1", "strip" to "1", "https" to "1", "trackers" to "1", "dangerous" to "1", "translate" to "") + words(USUAL_KEYWORDS)
}

/** What makes no sense here is left out: a search engine that is not in the list, for one. */
fun syncChoicesApply(settings: Settings, set: Map<String, String>, window: Sync.Window?) {
    var pages = false
    for ((key, value) in set) {
        val on = value == "1"
        val isSwitch = on || value == "0"
        when {
            key == "search" -> SEARCH_ENGINES.indexOfFirst { it.url == value }.let { if (it >= 0) settings.searchEngine = it }
            key == "translate" -> if (value.isEmpty() || LANGUAGES.any { it.tag == value }) settings.translateTo = value
            key == "ads" && isSwitch -> { settings.blockAds = on; pages = true }
            key == "strip" && isSwitch -> settings.stripTracking = on
            key == "https" && isSwitch -> settings.httpsOnly = on
            key == "trackers" && isSwitch -> { settings.hideFromTrackers = on; pages = true }
            key == "dangerous" && isSwitch -> { settings.warnDangerous = on; pages = true }
            key.startsWith("ads:") -> {
                val site = key.substring(4)
                if (site.isEmpty() || site.any { it.isWhitespace() || it in "/\\\"'" }) continue
                settings.ads[site, false] = if (value == "0") false else null
                pages = true
            }
            key.startsWith("word:") -> {
                val word = key.substring(5)
                val url = value.substringAfter('\n', "")
                if (value.isEmpty()) settings.keywords = settings.keywords.filter { it.key != word }
                else if (isWeb(url)) {
                    val new = Keyword(word, value.substringBefore('\n'), url)
                    settings.keywords = if (settings.keywords.any { it.key == word }) settings.keywords.map { if (it.key == word) new else it } else settings.keywords + new
                }
            }
        }
    }
    if (pages) window?.applyChoices()
}
