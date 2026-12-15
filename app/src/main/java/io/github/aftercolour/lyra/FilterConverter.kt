package io.github.aftercolour.lyra

import java.io.Writer
import java.util.TreeSet

private const val MAX_RULES = 149_000
private val PROCEDURAL = listOf(":-abp-", ":has-text(", ":contains(", ":xpath(", ":matches-css", ":upward(", ":remove(",
    ":style(", ":min-text-length(", ":watch-attr(", ":nth-ancestor(", ":others(", ":if(", ":if-not(", ":matches-path(",
    ":matches-attr(", ":matches-prop(", ":remove-attr(", ":remove-class(", ":matches-media(", "{", "}")
// The first that fits at the first place where any does.
private val MARKERS = listOf("#@?#", "#@$#", "#@%#", "#?#", "#$#", "#%#", "#@#", "##")
private val ALL_TYPES = listOf("document", "image", "style-sheet", "script", "font", "fetch", "websocket", "other", "media",
    "popup", "ping", "svg-document")

/**
 * Turns a filter list in the Adblock Plus syntax into WebKit's content blocker rules, as Lyra for Windows does.
 *
 * Network rules (||domain^, |anchors|, *, ^ and the options third-party, domain=, resource types and match-case), their
 * exceptions and element hiding carry over. Scriptlets, procedural selectors, regular expressions and redirects have no
 * counterpart in WebKit and are left out.
 */
class FilterConverter {
    private val blocks = ArrayList<String>()
    private val popupBlocks = ArrayList<String>()
    private val exceptions = ArrayList<String>()
    private val genericHide = TreeSet<String>()
    private val genericHideExceptions = HashSet<String>()
    private val genericHideSites = TreeSet<String>()
    private val specificHide = LinkedHashMap<String, ArrayList<String>>() // by the domain condition

    fun add(text: String) {
        val line = text.trim()
        if (line.isEmpty() || line[0] == '!' || line[0] == '[') return
        if (!hiding(line)) network(line)
    }

    /** Writes the rules as JSON, and returns how many there are. */
    fun write(out: Writer): Int {
        var count = 0
        fun rule(json: String) {
            if (count >= MAX_RULES) return
            out.write(if (count == 0) "[" else ",\n")
            out.write(json)
            count++
        }
        // What hides elements on every site comes first: WebKit makes one style sheet of those before the first
        // exception, and checks the others for every load.
        for (selector in genericHide) if (selector !in genericHideExceptions)
            rule("""{"trigger":{"url-filter":".*"},"action":{"type":"css-display-none","selector":${quoted(selector)}}}""")
        // @@||site^ with generichide keeps that style sheet away from the site.
        if (genericHideSites.isNotEmpty() && count > 0)
            rule("""{"trigger":{"url-filter":".*"${list("if-domain", genericHideSites)}},"action":{"type":"ignore-previous-rules"}}""")
        blocks.forEach(::rule)
        // Filters without a type are for what pages load, not for the page that the user opens or a window of a page.
        if (count > 0)
            rule("""{"trigger":{"url-filter":".*","resource-type":["top-document","popup"]},"action":{"type":"ignore-previous-rules"}}""")
        popupBlocks.forEach(::rule)
        // A few selectors for each rule: one that WebKit cannot read drops only its own rule. They apply to the load of
        // the document alone, so that WebKit does not go through them for every image.
        for ((domains, selectors) in specificHide) for (some in selectors.chunked(20))
            rule("""{"trigger":{"url-filter":".*","resource-type":["document"]$domains},"action":{"type":"css-display-none","selector":${quoted(some.joinToString(", "))}}}""")
        // An exception undoes the rules before it.
        exceptions.forEach(::rule)
        if (count == 0) out.write("[")
        out.write("]")
        return count
    }

    private fun hiding(line: String): Boolean {
        var at = line.indexOf('#')
        var marker: String? = null
        while (at >= 0) {
            marker = MARKERS.find { line.startsWith(it, at) }
            if (marker != null) break
            at = line.indexOf('#', at + 1)
        }
        if (marker == null) return false
        if (marker != "##" && marker != "#@#") return true
        val selector = line.substring(at + marker.length)
        if (selector.isEmpty() || selector[0] == '+' || selector[0] == '^' || PROCEDURAL.any(selector::contains)) return true
        val domains = line.substring(0, at)
        if (domains.isEmpty()) {
            (if (marker == "##") genericHide else genericHideExceptions) += selector
            return true
        }
        if (marker == "#@#") return true // for single sites: no counterpart
        val (on, off) = domainsIn(domains.split(','))
        val key = when {
            on.isNotEmpty() -> list("if-domain", on)
            off.isNotEmpty() -> list("unless-domain", off)
            else -> return true
        }
        specificHide.getOrPut(key, ::ArrayList) += selector
        return true
    }

    private fun network(text: String) {
        val isException = text.startsWith("@@")
        val line = if (isException) text.substring(2) else text
        if (line.length > 1 && line[0] == '/' && (line.endsWith('/') || "/$" in line)) return // a regular expression
        var pattern = line
        var options = ""
        val dollar = line.lastIndexOf('$')
        if (dollar >= 0 && dollar + 1 < line.length && line.indexOf('/', dollar) < 0) {
            pattern = line.substring(0, dollar)
            options = line.substring(dollar + 1)
        }

        val types = TreeSet<String>()
        val notTypes = HashSet<String>()
        var subdocument = false
        var document = false
        var popup = false
        var genericHide = false
        var matchCase = false
        var party = ""
        var on = emptyList<String>()
        var off = emptyList<String>()
        for (raw in options.split(',')) {
            if (raw.isEmpty()) continue
            val not = raw[0] == '~'
            val option = raw.removePrefix("~").substringBefore('=').lowercase()
            val type = when (option) {
                "script", "image", "font", "media", "websocket" -> option
                "stylesheet", "css" -> "style-sheet"
                "xmlhttprequest", "xhr" -> "fetch"
                "ping", "beacon" -> "ping"
                "other", "object", "object-subrequest" -> "other"
                "popup" -> { if (!not) popup = true; "popup" }
                "subdocument", "frame" -> { if (!not) subdocument = true; "document" }
                else -> null
            }
            if (type != null) { if (not) notTypes += type else types += type; continue }
            when (option) {
                "third-party", "3p" -> party = if (not) "first-party" else "third-party"
                "first-party", "1p" -> party = if (not) "third-party" else "first-party"
                "match-case" -> matchCase = true
                "domain", "from" -> domainsIn(raw.substringAfter('=', "").split('|')).let { on = it.first; off = it.second }
                "document", "doc" -> document = true
                "generichide", "ghide" -> genericHide = true
                "important", "all" -> {}
                else -> return // redirect, csp, removeparam, badfilter and others: no counterpart
            }
        }
        if (genericHide) {
            if (!isException || document || types.isNotEmpty() || notTypes.isNotEmpty() || !pattern.startsWith("||")) return
            siteIn(pattern)?.let { genericHideSites += it }
            return
        }
        if (document && !isException) return
        val childFrameOnly = types.size == 1 && subdocument
        if (types.isEmpty() && notTypes.isNotEmpty()) types += ALL_TYPES - notTypes

        val address: String
        if (document) {
            // @@||site^$document: nothing is blocked on the site.
            if (!pattern.startsWith("||")) return
            on = listOf(siteIn(pattern) ?: return)
            off = emptyList()
            address = ".*"
        } else {
            address = expressionFor(pattern) ?: return
            if (address == ".*" && on.isEmpty() && off.isEmpty() && party.isEmpty()) return // would block everything
        }
        val rule = buildString {
            append("""{"trigger":{"url-filter":""").append(quoted(address))
            if (matchCase) append(""","url-filter-is-case-sensitive":true""")
            if (!document && types.isNotEmpty()) append(list("resource-type", types))
            if (childFrameOnly) append(""","load-context":["child-frame"]""")
            if (party.isNotEmpty()) append(list("load-type", listOf(party)))
            if (on.isNotEmpty()) append(list("if-domain", on)) else if (off.isNotEmpty()) append(list("unless-domain", off))
            append("""},"action":{"type":"""").append(if (isException) "ignore-previous-rules" else "block").append("\"}}")
        }
        (if (isException) exceptions else if (popup) popupBlocks else blocks) += rule
    }

    /** The domains that a filter is for, and those that it is not for. */
    private fun domainsIn(names: List<String>): Pair<List<String>, List<String>> {
        val (off, on) = names.partition { it.startsWith('~') }
        return on.mapNotNull(::domain) to off.mapNotNull { domain(it.substring(1)) }
    }

    /** "*example.com" for the site and those under it, as WebKit writes it; null if it has wildcards. */
    private fun domain(name: String): String? {
        val clean = name.trim().trimEnd('.').lowercase()
        val fits = clean.isNotEmpty() && clean.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' || it == '_' }
        return if (fits) "*$clean" else null
    }

    private fun siteIn(pattern: String): String? {
        val host = pattern.removePrefix("||").trimEnd('^', '/', '|')
        return if ('/' in host || '*' in host) null else domain(host)
    }

    /**
     * The address part of a filter in the small part of regular expressions that WebKit takes: no alternatives, no
     * counted repeats, and ^ and $ only at the ends.
     */
    private fun expressionFor(filter: String): String? {
        if (filter.any { it.code !in 0x20..0x7f }) return null
        var pattern = filter
        val onDomain = pattern.startsWith("||")
        val atStart = !onDomain && pattern.startsWith('|')
        pattern = pattern.substring(if (onDomain) 2 else if (atStart) 1 else 0)
        val atEnd = pattern.endsWith('|')
        if (atEnd) pattern = pattern.dropLast(1)
        val out = StringBuilder(if (onDomain) "^[a-z][a-z0-9.+-]*:/+([^/:]*\\.)?" else if (atStart) "^" else "")
        for ((i, c) in pattern.withIndex()) when (c) {
            '*' -> if (!out.endsWith(".*")) out.append(".*")
            // A separator or the end of the address, which this syntax cannot say: after a host it is always a separator.
            '^' -> if (i + 1 < pattern.length || (onDomain && '/' !in pattern)) out.append("[^a-zA-Z0-9_.%-]")
            '.', '+', '?', '(', ')', '[', ']', '{', '}', '\\', '$', '|' -> out.append('\\').append(c)
            else -> out.append(c)
        }
        // Wildcards at the ends match anyway.
        if (!onDomain && !atStart && out.startsWith(".*")) out.delete(0, 2)
        if (!atEnd && out.endsWith(".*")) out.setLength(out.length - 2)
        if (atEnd) out.append('$')
        return out.toString().let { if (it.isEmpty() || it == "^" || it == "$") ".*" else it }
    }

    private fun list(key: String, items: Collection<String>) = ",\"$key\":" + items.joinToString(",", "[", "]", transform = ::quoted)

    private fun quoted(text: String) = buildString(text.length + 2) {
        append('"')
        for (c in text) when {
            c == '"' || c == '\\' -> append('\\').append(c)
            c < ' ' -> append("\\u%04x".format(c.code))
            else -> append(c)
        }
        append('"')
    }
}
