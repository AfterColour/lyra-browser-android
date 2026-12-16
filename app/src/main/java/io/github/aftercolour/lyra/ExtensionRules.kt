package io.github.aftercolour.lyra

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private const val MAX_RULES = 149_000
private val TYPES = mapOf("main_frame" to "top-document", "sub_frame" to "child-document", "image" to "image",
    "stylesheet" to "style-sheet", "script" to "script", "font" to "font", "media" to "media", "object" to "svg-document",
    "ping" to "ping", "csp_report" to "csp-report", "xmlhttprequest" to "fetch", "websocket" to "websocket", "other" to "other")
private val METHODS = listOf("get", "head", "options", "trace", "put", "delete", "post", "patch", "connect")
private const val ALLOW = """{"type":"ignore-previous-rules"}"""

/**
 * Turns an extension's rules for declarativeNetRequest into WebKit's content blocker rules, as Lyra for Windows does.
 *
 * WebKit lets a later rule win, so that they are sorted by what wins in Chrome. Redirects and changes of headers need a
 * permission that the engine gives to no one here: a redirect to a file of the extension, which stands in for something
 * blocked, blocks instead, and the others are left out.
 */
internal class ExtensionRules {
    private class Rule(val priority: Long, val rank: Int, val isRegex: Boolean, val json: String)
    private val rules = ArrayList<Rule>()

    /** Adds the rules but for the [disabled] ones. */
    fun add(list: JSONArray, disabled: Set<Long> = emptySet()) {
        for (rule in list.objects()) if (rule.optLong("id") !in disabled) runCatching { convert(rule) }
    }

    /** Writes the rules as JSON, and tells whether there are any. Those [withRegex] may be more than WebKit can compile. */
    fun write(file: File, withRegex: Boolean): Boolean {
        val sorted = rules.filter { withRegex || !it.isRegex }.sortedWith(compareBy({ it.priority }, { it.rank })).takeLast(MAX_RULES)
        if (sorted.isEmpty()) return false
        file.bufferedWriter().use { out -> sorted.forEachIndexed { i, rule -> out.write(if (i == 0) "[" else ",\n"); out.write(rule.json) }; out.write("]") }
        return true
    }

    private fun convert(rule: JSONObject) {
        val action = rule.getJSONObject("action")
        val condition = rule.optJSONObject("condition") ?: JSONObject()
        if (condition.optJSONArray("tabIds")?.length() ?: 0 > 0 || condition.has("responseHeaders") || condition.has("excludedResponseHeaders")) return
        val priority = rule.optLong("priority", 1)
        val regex = condition.optString("regexFilter")
        val filter = condition.optString("urlFilter")
        val address = if (regex.isNotEmpty()) regex else if (filter.isNotEmpty()) expressionFor(filter) ?: return else ".*"
        if (address != ".*" && !isSupported(address)) return

        fun domains(key: String, former: String? = null) =
            (condition.optJSONArray(key) ?: former?.let(condition::optJSONArray))?.strings().orEmpty().mapNotNull(::cleanDomain)
        val trigger = JSONObject()
        if (condition.optBoolean("isUrlFilterCaseSensitive")) trigger.put("url-filter-is-case-sensitive", true)
        val from = domains("initiatorDomains", "domains")
        val notFrom = domains("excludedInitiatorDomains", "excludedDomains")
        if (from.isNotEmpty()) trigger.put("if-domain", JSONArray(from.map { "*$it" }))
        else if (notFrom.isNotEmpty()) trigger.put("unless-domain", JSONArray(notFrom.map { "*$it" }))
        val types = typesOf(condition)
        if (types.isEmpty()) return
        trigger.put("resource-type", JSONArray(types))
        when (condition.optString("domainType")) {
            "firstParty" -> trigger.put("load-type", JSONArray(listOf("first-party")))
            "thirdParty" -> trigger.put("load-type", JSONArray(listOf("third-party")))
        }

        // WebKit has no condition on the host of a request but its address. One that is bound to a host already stays.
        fun at(domain: String) = "^[a-z][a-z0-9.+-]*:/+([^/:]*\\.)?${domain.replace(".", "\\.")}[:/]"
            .let { if (address == ".*") it else if (address[0] == '^') address else "$it.*$address" }
        val to = domains("requestDomains")
        val addresses = if (condition.optJSONArray("requestDomains")?.length() ?: 0 == 0) listOf(address) else to.map(::at).distinct()
        fun emit(rank: Int, trigger: JSONObject, address: String?, action: String) {
            val full = JSONObject(trigger.toString())
            full.put("url-filter", address ?: ".*")
            rules += Rule(priority, rank, regex.isNotEmpty(), "{\"trigger\":$full,\"action\":$action}")
        }

        val type = action.optString("type")
        val (rank, result) = when (type) {
            "block" -> 4 to """{"type":"block"}"""
            "allow" -> 8 to ALLOW
            "upgradeScheme" -> 2 to """{"type":"make-https"}"""
            "redirect" -> if (action.optJSONObject("redirect")?.has("extensionPath") == true) 4 to """{"type":"block"}""" else return
            "allowAllRequests" -> {
                val documents = types.filter { it == "top-document" || it == "child-document" }
                for (url in addresses) {
                    trigger.put("resource-type", JSONArray(documents))
                    emit(6, trigger, url, ALLOW)
                    for (document in documents)
                        emit(6, JSONObject().put(if (document == "top-document") "if-top-url" else "if-frame-url", JSONArray(listOf(url))), null, ALLOW)
                }
                return
            }
            else -> return
        }
        val methods = condition.optJSONArray("requestMethods")?.strings()?.map { it.lowercase() }
            ?: condition.optJSONArray("excludedRequestMethods")?.strings()?.map { it.lowercase() }?.let { METHODS - it.toSet() } ?: listOf(null)
        for (url in addresses) for (method in methods) {
            if (method != null) trigger.put("request-method", method)
            emit(rank, trigger, url, result)
        }
        trigger.remove("request-method")
        if (type != "allow") for (domain in domains("excludedRequestDomains")) emit(rank + 1, trigger, at(domain), ALLOW)
    }

    private fun typesOf(condition: JSONObject): List<String> {
        fun set(list: JSONArray) = list.strings().flatMap { if (it == "object") listOf("svg-document", "other") else listOf(TYPES[it] ?: "other") }.toSet()
        val only = condition.optJSONArray("resourceTypes")
        val not = condition.optJSONArray("excludedResourceTypes")
        if (only != null && only.length() > 0) return set(only).toList()
        // Without any, a rule is for everything but the page itself. "other" also stands for types that are not excluded.
        return TYPES.values - (if (not == null) setOf("top-document") else set(not) - "other")
    }

    companion object {
        private fun cleanDomain(domain: String) = domain.lowercase().trimEnd('.')
            .takeIf { it.isNotEmpty() && it.all { c -> c in 'a'..'z' || c in '0'..'9' || c == '.' || c == '-' || c == '_' } }

        /** Whether WebKit's content blockers, which know only a part of the syntax, can take the expression. */
        fun isSupported(expression: String): Boolean {
            if (expression.isEmpty() || expression.any { it.code !in 0x20..0x7f }) return false
            fun isWord(i: Int) = expression.getOrNull(i)?.isLetterOrDigit() != false
            var depth = 0
            var inClass = false
            var repeatable = false
            var i = 0
            while (i < expression.length) {
                val c = expression[i]
                when {
                    c == '\\' -> { if (isWord(i + 1)) return false; i++; repeatable = true }
                    inClass -> if (c == ']') { inClass = false; repeatable = true }
                    c == '[' -> {
                        inClass = true
                        if (expression.getOrNull(i + 1) == '^') i++
                        if (expression.getOrNull(i + 1) == ']') i++
                    }
                    c == '(' -> {
                        if (expression.getOrNull(i + 1) == '?') { if (expression.getOrNull(i + 2) != ':') return false; i += 2 }
                        depth++
                        repeatable = false
                    }
                    c == ')' -> { if (--depth < 0) return false; repeatable = true }
                    c == '|' || c == '{' || c == '}' || (c == '^' && i > 0) || (c == '$' && i < expression.lastIndex) -> return false
                    c == '*' || c == '+' || c == '?' -> {
                        if (!repeatable) return false
                        if (expression.getOrNull(i + 1) == '?') i++
                        repeatable = false
                    }
                    else -> repeatable = true
                }
                i++
            }
            return !inClass && depth == 0
        }
    }
}

internal fun JSONArray.objects() = (0 until length()).mapNotNull(::optJSONObject)
internal fun JSONArray.strings() = (0 until length()).mapNotNull { opt(it) as? String }
