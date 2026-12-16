package io.github.aftercolour.lyra

import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID

const val EXTENSION_SCHEME = "lyra-extension"
internal const val BACKGROUND_PAGE = "_lyra_background.html"

internal fun JSONObject.text(key: String) = opt(key) as? String ?: ""

/** Whether the address fits one of Chrome's patterns, as in a manifest. */
internal fun fits(pattern: String, url: String): Boolean {
    if (pattern == "<all_urls>") return url.startsWith("http://") || url.startsWith("https://")
    val (scheme, rest) = pattern.split("://", limit = 2).takeIf { it.size == 2 } ?: return false
    val (ownScheme, ownRest) = url.split("://", limit = 2).takeIf { it.size == 2 } ?: return false
    if (if (scheme == "*") ownScheme != "http" && ownScheme != "https" else scheme != ownScheme) return false
    val host = rest.substringBefore('/').lowercase()
    val ownHost = ownRest.substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@').substringBefore(':').lowercase()
    if (host.startsWith("*.")) { if (ownHost != host.drop(2) && !ownHost.endsWith(host.drop(1))) return false }
    else if (host != "*" && host != ownHost) return false
    return glob("/" + rest.substringAfter('/', "*"), "/" + ownRest.substringAfter('/', "").substringBefore('#'))
}

/** Whether the text is like the pattern, whose * stands for anything. */
internal fun glob(pattern: String, text: String): Boolean {
    var p = 0
    var t = 0
    var star = -1
    var mark = 0
    while (t < text.length) when {
        p < pattern.length && pattern[p] == '*' -> { star = p++; mark = t }
        p < pattern.length && pattern[p] == text[t] -> { p++; t++ }
        star >= 0 -> { p = star + 1; t = ++mark }
        else -> return false
    }
    return pattern.drop(p).all { it == '*' }
}

/** Files and styles for the pages whose addresses fit, from the manifest or registered by the extension as it runs. */
internal class ContentScript(val matches: List<String>, val excludes: List<String>, val js: List<String>, val css: List<String>,
                             val atStart: Boolean, val allFrames: Boolean, val inPage: Boolean,
                             val code: List<String> = emptyList(), val style: List<String> = emptyList()) {
    val isUseful get() = matches.isNotEmpty() && (js.isNotEmpty() || css.isNotEmpty() || code.isNotEmpty() || style.isNotEmpty())

    companion object {
        /** As a manifest writes it, or as scripting.registerContentScripts does. */
        fun from(json: JSONObject): ContentScript {
            fun list(vararg names: String) = names.firstNotNullOfOrNull(json::optJSONArray)?.strings().orEmpty()
            return ContentScript(list("matches").flatMap(::patterns), list("exclude_matches", "excludeMatches").flatMap(::patterns), list("js"), list("css"),
                (json.text("run_at") + json.text("runAt")) == "document_start", json.optBoolean("all_frames") || json.optBoolean("allFrames"),
                json.text("world") == "MAIN", list("lyraJsCode"), list("lyraCssCode"))
        }
    }
}

/** A pattern as WebKit takes it. Local files are none of an extension's business. */
internal fun patterns(pattern: String) = when {
    pattern == "<all_urls>" -> listOf("http://*/*", "https://*/*")
    pattern.startsWith("file:") -> emptyList()
    else -> listOf(pattern)
}

/** What the manifest in the folder says. Throws if there is no good one. */
internal class Manifest(private val files: File) {
    private val source = JSONObject(File(files, "manifest.json").readText().removePrefix("﻿"))
    private val locale: String
    /** The texts by their names in lowercase: case does not count in them. */
    val messages: JSONObject

    init {
        val own = Locale.getDefault()
        val wanted = listOf("${own.language}_${own.country}", own.language, if (own.language == "pt") "pt_BR" else "", source.text("default_locale"), "en", "en_US")
        val all = File(files, "_locales").list().orEmpty()
        val found = wanted.mapNotNull { name -> all.find { it.equals(name, true) } }.distinct()
        locale = found.firstOrNull() ?: "en"
        messages = JSONObject()
        // What the language of the user lacks is in that of the extension.
        for (name in listOfNotNull(found.firstOrNull(), all.find { it.equals(source.text("default_locale"), true) }).distinct().reversed()) {
            val texts = runCatching { JSONObject(File(files, "_locales/$name/messages.json").readText().removePrefix("﻿")) }.getOrNull() ?: continue
            for (key in texts.keys()) messages.put(key.lowercase(), texts.get(key))
        }
    }

    val lang get() = locale.replace('_', '-')
    val json = localized(source) as JSONObject
    val version = json.optInt("manifest_version", 2)
    val name = json.text("name").ifBlank { "Extension" }
    val isTheme get() = json.has("theme")
    private val gecko = listOf("browser_specific_settings", "applications").firstNotNullOfOrNull { json.optJSONObject(it)?.optJSONObject("gecko") }
    val isForFirefox = gecko != null
    private val asked = listOf("permissions", "host_permissions", "optional_host_permissions", "optional_permissions")
        .associateWith { json.optJSONArray(it)?.strings().orEmpty() }
    private fun isHost(permission: String) = "://" in permission || permission == "<all_urls>"
    val permissions = asked.getValue("permissions").filterNot(::isHost).toSet()
    /** The sites whose pages it may read and change whenever it wants. */
    val hosts = asked.values.flatten().filter(::isHost).distinct()
    val scripts = json.optJSONArray("content_scripts")?.objects().orEmpty().map(ContentScript::from).filter { it.isUseful }
    private val shared = json.optJSONArray("web_accessible_resources")?.let { list ->
        list.strings() + list.objects().flatMap { it.optJSONArray("resources")?.strings().orEmpty() }
    }.orEmpty().map { it.trimStart('/') }
    /** Web pages may show pages of the extension. */
    val hasFrames = shared.any { it.endsWith("*") || it.endsWith(".html") || it.endsWith(".htm") }
    val action = listOf("action", "browser_action", "page_action").firstNotNullOfOrNull(json::optJSONObject)
    val options = json.text("options_page").ifEmpty { json.optJSONObject("options_ui")?.text("page").orEmpty() }
    val background = json.optJSONObject("background")
    /** Its background page ends when it has nothing to do, and starts again for events. */
    val isLazy = background != null && (version > 2 || background.optBoolean("persistent", true).not())
    val ruleSets = json.optJSONObject("declarative_net_request")?.optJSONArray("rule_resources")?.objects().orEmpty()
        .filter { it.text("id").isNotEmpty() && it.text("path").isNotEmpty() }
    val icons: JSONObject? = json.optJSONObject("icons")

    fun isShared(path: String) = shared.any { glob(it, path) }

    /** An id that stays the same from version to version. [given] is that of the package. */
    fun idFor(given: String?): String {
        gecko?.text("id")?.map { if (it.isLetterOrDigit() || it in "-_.") it else '_' }?.joinToString("")?.trimStart('.')
            ?.takeIf { it.isNotEmpty() && it.length < 80 }?.let { return it }
        given?.let { return it }
        json.text("key").takeIf { it.isNotEmpty() }?.let { key ->
            runCatching { java.util.Base64.getMimeDecoder().decode(key) }.getOrNull()?.let { return chromeId(MessageDigest.getInstance("SHA-256").digest(it)) }
        }
        val name = source.text("name") + messages.optJSONObject("appname")?.text("message").orEmpty()
        val words = this.name.lowercase().map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }.joinToString("").trim('-').take(32)
        return "x-" + words + "-" + chromeId(MessageDigest.getInstance("SHA-256").digest((name + words).toByteArray())).take(8)
    }

    /** The text with the __MSG_name__ in it filled in. */
    fun localized(text: String): String = if ("__MSG_" !in text) text else MESSAGE.replace(text) {
        messages.optJSONObject(it.groupValues[1].lowercase())?.text("message") ?: it.value
    }

    private fun localized(value: Any?): Any? = when (value) {
        is JSONObject -> JSONObject().also { for (key in value.keys()) it.put(key, localized(value.get(key))) }
        is JSONArray -> JSONArray().also { for (i in 0 until value.length()) it.put(localized(value.get(i))) }
        is String -> localized(value)
        else -> value
    }

    companion object {
        private val MESSAGE = Regex("__MSG_([A-Za-z0-9_@]+?)__")
        fun chromeId(hash: ByteArray) = hash.take(16).joinToString("") { b -> "${'a' + (b.toInt() shr 4 and 15)}${'a' + (b.toInt() and 15)}" }
    }
}

/** An installed extension: its files, and what Lyra keeps for it. */
class Extension internal constructor(val dir: File, private val write: (AtomicFile, () -> ByteArray) -> Unit) {
    val id: String = dir.name
    internal val files = File(dir, "files")
    internal val manifest = Manifest(files)
    val name get() = manifest.name
    val version get() = manifest.json.text("version")
    val hasAction get() = manifest.action != null
    val hasOptions get() = manifest.options.isNotEmpty()

    private val stateFile = AtomicFile(File(dir, "state.json"))
    /** What outlives the run: whether it is on, where it came from, what it registered. */
    internal val state = runCatching { JSONObject(String(stateFile.readFully())) }.getOrDefault(JSONObject())
    /** Where its files are, unknown to web pages until it tells them. */
    internal val host: String = state.text("host").ifEmpty { UUID.randomUUID().toString().also { state.put("host", it) } }
    internal val base = "$EXTENSION_SCHEME://$host/"
    internal val world = "lyra-extension-$host"
    /** Say where a message comes from: only the scripts of the extension know them. */
    internal val scriptToken = UUID.randomUUID().toString()
    internal val pageToken = UUID.randomUUID().toString()

    private var on by mutableStateOf(state.optBoolean("enabled", true))
    var enabled: Boolean
        get() = on
        internal set(value) { on = value; state.put("enabled", value); save() }

    private val areas = HashMap<String, JSONObject>()
    private fun areaFile(name: String) = AtomicFile(File(dir, "storage-$name.json"))

    /** The values of storage.local and the like. Those of "session" go with the run. */
    internal fun area(name: String) = areas.getOrPut(name) {
        if (name == "session" || name == "managed") JSONObject()
        else runCatching { JSONObject(String(areaFile(name).readFully())) }.getOrDefault(JSONObject())
    }

    internal fun saveArea(name: String) {
        if (name == "local" || name == "sync") write(areaFile(name)) { area(name).toString().toByteArray() }
    }

    internal fun sourceIs(source: ExtensionSource?) = source != null && state.optJSONObject("source")?.let { it.text("store") == source.store && it.text("id") == source.id } == true

    internal fun save() = write(stateFile) { state.toString().toByteArray() }

    internal fun part(name: String): JSONObject = state.optJSONObject(name) ?: JSONObject().also { state.put(name, it) }
    internal fun list(name: String): JSONArray = state.optJSONArray(name) ?: JSONArray().also { state.put(name, it) }

    /** A file of the extension, or null if there is none or the path leads out of its folder. */
    internal fun file(path: String): File? {
        val file = File(files, path.trimStart('/').substringBefore('?').substringBefore('#'))
        return file.takeIf { it.canonicalPath.startsWith(files.canonicalPath + File.separator) && it.isFile }
    }

    internal fun resolve(url: String) = if ("://" in url || url.startsWith("about:") || url.startsWith("data:")) url else base + url.trimStart('/')

    /** Whether it may read and change the page whenever it wants. */
    internal fun mayTouch(url: String) = manifest.hosts.any { fits(it, url) }

    internal var sessionRules = JSONArray()
    internal val registered get() = list("registered").objects()
}
