package io.github.aftercolour.lyra

import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject
import org.wpewebkit.wpeview.WPEContentFilter
import org.wpewebkit.wpeview.WPEContentFilterStore
import org.wpewebkit.wpeview.WPEResourceResponse
import org.wpewebkit.wpeview.WPEUriSchemeRequest
import org.wpewebkit.wpeview.WPEUserScript
import org.wpewebkit.wpeview.WebContext
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.zip.ZipFile

private const val TAG = "LyraExtensions"
private const val MAX_SIZE = 300L shl 20
// Google gives an extension that needs a newer Chrome as an empty file.
internal const val CHROME = "145.0.0.0"
internal const val AGENT = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$CHROME Mobile Safari/537.36 Lyra"
// A new number has every rule set compiled again, after a change to how that is done.
private const val RULES_VERSION = 1
internal const val MESSAGE_HANDLER = "lyraExt"
private const val STORE_HANDLER = "lyraStore"
private const val STORE_WORLD = "lyra-store"
private val STORES = listOf("https://chromewebstore.google.com/*", "https://chrome.google.com/*", "https://addons.mozilla.org/*")
private const val EXTENSION_POLICY = "script-src 'self' 'wasm-unsafe-eval'; object-src 'self'"

private val MIME = mapOf("js" to "text/javascript", "mjs" to "text/javascript", "css" to "text/css", "html" to "text/html", "htm" to "text/html",
    "json" to "application/json", "png" to "image/png", "gif" to "image/gif", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "svg" to "image/svg+xml",
    "webp" to "image/webp", "ico" to "image/x-icon", "woff" to "font/woff", "woff2" to "font/woff2", "ttf" to "font/ttf", "otf" to "font/otf",
    "wasm" to "application/wasm", "mp3" to "audio/mpeg", "ogg" to "audio/ogg", "wav" to "audio/wav", "mp4" to "video/mp4", "webm" to "video/webm",
    "xml" to "text/xml", "txt" to "text/plain", "map" to "application/json")

/** Where an extension comes from: "cws" is the Chrome Web Store, "amo" is Firefox's add-ons. */
class ExtensionSource(val store: String, val id: String)

/** An extension that is unpacked and waits for the user's word. */
class NewExtension internal constructor(internal val folder: File, internal val manifest: Manifest, internal val id: String,
                                        internal val source: ExtensionSource?, val replaces: Extension?) {
    val name get() = manifest.name
    val version get() = manifest.json.text("version")
}

/** The installed extensions: their files, their scripts for web pages and their rules for what is blocked. Used on the main thread. */
class Extensions(private val app: LyraApp) {
    private val root = File(app.filesDir, "extensions").apply { mkdirs() }
    private val incoming = File(app.cacheDir, "extensions")
    private val worker = Executors.newSingleThreadExecutor()
    // Not behind the work on rules, which takes seconds.
    private val readers = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private val api by lazy { app.assets.open("extension-api.js").bufferedReader().use { it.readText() }.let { it.substring(it.indexOf("function (EXT)")) } }
    private val storeScript by lazy { app.assets.open("extension-store.js").bufferedReader().use { it.readText() } }

    val items = mutableStateListOf<Extension>()
    internal val enabled get() = items.filter { it.enabled }
    /** Changes with what pages get from the extensions. */
    internal var revision = 1
        private set
    internal val webContext get() = app.webContext
    /** Gives the extensions their browser, while there is a window. */
    internal var host: ExtensionHost? = null
    internal var onChange: () -> Unit = {}

    private val filterStore by lazy { WPEContentFilterStore(File(root, ".rules").apply { mkdirs() }) }
    private val compiled = HashMap<String, WPEContentFilter>()
    private val ruleTurns = HashMap<String, Int>()
    /** What the extensions block in ordinary tabs. */
    internal var filters: List<WPEContentFilter> = emptyList()
        private set

    init {
        // What is left of extensions that the user did not want.
        incoming.deleteRecursively()
        root.listFiles { file -> file.isDirectory && !file.name.startsWith(".") }?.sortedBy { it.lastModified() }?.forEach { dir -> read(dir)?.let(items::add) }
    }

    private fun read(dir: File) = runCatching { Extension(dir, ::write).apply {
        state.put("registered", JSONArray(registered.filter { it.optBoolean("persistAcrossSessions", true) }))
    } }.onFailure { Log.w(TAG, "${dir.name}: $it") }.getOrNull()

    // Several changes soon after each other are written once.
    private val unwritten = LinkedHashMap<AtomicFile, () -> ByteArray>()
    private fun write(file: AtomicFile, content: () -> ByteArray) {
        if (unwritten.isEmpty()) main.postDelayed(::writeAll, 300)
        unwritten[file] = content
    }

    internal fun writeAll() {
        val all = unwritten.map { (file, content) -> file to content() }
        unwritten.clear()
        if (all.isNotEmpty()) worker.execute {
            for ((file, bytes) in all) if (file.baseFile.parentFile?.isDirectory == true) {
                val out = runCatching { file.startWrite() }.getOrNull() ?: continue
                try { out.write(bytes); file.finishWrite(out) } catch (e: IOException) { file.failWrite(out) }
            }
        }
    }

    internal fun changed() {
        revision++
        scripts = null
        onChange()
    }

    // ---- what pages get

    private var scripts: List<WPEUserScript>? = null

    /** The scripts of the extensions for the pages of an ordinary tab. */
    internal fun pageScripts(): List<WPEUserScript> = scripts ?: enabled.flatMap(::scriptsOf).plus(storeButton()).also { scripts = it }

    private fun scriptsOf(extension: Extension): List<WPEUserScript> {
        val result = mutableListOf<WPEUserScript>()
        if (extension.manifest.hasFrames) result += apiScript(extension)
        val entries = extension.manifest.scripts + extension.registered.map(ContentScript::from)
        val isolated = entries.filter { !it.inPage }
        if (isolated.isNotEmpty())
            result += WPEUserScript(apiCall(extension, true), isolated.none { it.allFrames }, false, extension.world, isolated.flatMap { it.matches }.distinct(), emptyList())
        for (entry in entries) {
            fun add(source: String, atEnd: Boolean) {
                result += WPEUserScript(source, !entry.allFrames, atEnd, if (entry.inPage) null else extension.world, entry.matches, entry.excludes)
            }
            val css = (entry.css.map { textOf(extension, it) } + entry.style).filter { it.isNotBlank() }
            if (css.isNotEmpty() && !entry.inPage) add("__lyraStyle.add(${JSONObject.quote(css.joinToString("\n"))})", false)
            for (file in entry.js) add(textOf(extension, file) + "\n//# sourceURL=${extension.base}${file.trimStart('/')}", !entry.atStart)
            for (code in entry.code) add(code, !entry.atStart)
        }
        return result
    }

    /** The API for the extension's own pages, also where a web page shows one. */
    internal fun apiScript(extension: Extension) =
        WPEUserScript(apiCall(extension, false), false, false, null, listOf(extension.base + "*"), emptyList())

    /** What gives the API to the world that it runs in, unless that has it. */
    internal fun apiCall(extension: Extension, forScripts: Boolean): String {
        val about = JSONObject().put("id", extension.id).put("base", extension.base).put("manifest", extension.manifest.json)
            .put("messages", extension.manifest.messages).put("lang", extension.manifest.lang).put("context", if (forScripts) "content" else "extension")
            .put("token", if (forScripts) extension.scriptToken else extension.pageToken)
        // Extensions for Chrome look for it there.
        if (!forScripts && !extension.manifest.isForFirefox) about.put("agent", AGENT)
        return "($api)($about);"
    }

    /** The worlds whose scripts may talk to Lyra; null is that of the pages, for those of extensions inside them. */
    internal fun worlds(): List<String?> = enabled.map { it.world } + (if (enabled.any { it.manifest.hasFrames }) listOf(null) else emptyList())

    internal fun textOf(extension: Extension, path: String): String {
        val text = extension.file(path)?.let { file -> runCatching { file.readText().removePrefix("﻿") }.getOrNull() }.orEmpty()
        return if (path.endsWith(".css")) styled(extension, text) else text
    }

    private fun styled(extension: Extension, text: String) =
        extension.manifest.localized(text.replace("__MSG_@@extension_id__", extension.host)).replace("chrome-extension://", "$EXTENSION_SCHEME://")

    // ---- the files of extensions as addresses

    internal fun serve(context: WebContext) = context.registerUriScheme(EXTENSION_SCHEME, true) { request ->
        val url = request.url
        val extension = enabled.find { it.host == url.host }
        val path = url.path.orEmpty().trimStart('/')
        val fromWeb = request.referrer?.startsWith("http") == true
        when {
            extension == null || (fromWeb && !extension.manifest.isShared(path)) -> refuse(request)
            path == BACKGROUND_PAGE -> answer(request, "text/html", backgroundPage(extension).toByteArray())
            else -> readers.execute {
                val type = typeOf(path)
                val bytes = runCatching { extension.file(path)?.readBytes() }.getOrNull()
                    ?.let { if (type == "text/css") styled(extension, String(it)).toByteArray() else it }
                main.post {
                    if (bytes == null) refuse(request)
                    else answer(request, type, bytes, if (type == "text/html") policyOf(extension, path) else null)
                }
            }
        }
    }

    private fun refuse(request: WPEUriSchemeRequest) = request.respond(WPEResourceResponse("text/plain", 404, emptyMap()), ByteArray(0))

    private fun answer(request: WPEUriSchemeRequest, type: String, bytes: ByteArray, policy: String? = null) {
        val headers = mutableMapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "no-store")
        if (policy != null) headers["Content-Security-Policy"] = policy
        request.respond(WPEResourceResponse(if (type.startsWith("text/") || type == "application/json") "$type; charset=utf-8" else type, 200, headers), bytes)
    }

    private fun policyOf(extension: Extension, path: String): String {
        val json = extension.manifest.json
        val own = json.text("content_security_policy").ifEmpty { json.optJSONObject("content_security_policy")?.text("extension_pages").orEmpty() }
        return own.trim().trimEnd(';').ifEmpty { EXTENSION_POLICY } + if (extension.manifest.isShared(path)) "" else "; frame-ancestors 'self'"
    }

    /** A service worker runs as a page here, with what it expects to be around. */
    private fun backgroundPage(extension: Extension): String {
        val background = extension.manifest.background ?: return ""
        val worker = background.text("service_worker")
        fun tag(file: String, kind: String = "") = "<script$kind src=\"${file.replace("&", "&amp;").replace("\"", "&quot;")}\"></script>\n"
        val head = "<!doctype html><meta charset=\"utf-8\"><title>background</title>\n"
        val end = "<script type=\"module\">__lyraLoaded()</script>\n"
        val kind = if (background.text("type") == "module") " type=\"module\"" else ""
        if (worker.isEmpty()) return head + background.optJSONArray("scripts")?.strings().orEmpty().joinToString("") { tag(it, kind) } + end
        return head + """<script>self.importScripts = (...urls) => { for (const u of urls) { const x = new XMLHttpRequest();
            x.open('GET', new URL(u, location.href), false); x.send(); (0, eval)(x.responseText + '\n//# sourceURL=' + u); } };
            self.registration = { scope: location.href, showNotification: () => Promise.resolve(), unregister: () => Promise.resolve(true) };
            self.clients = { matchAll: () => Promise.resolve([]), claim: () => Promise.resolve(), openWindow: (u) => chrome.tabs.create({ url: u }) };
            self.skipWaiting = () => Promise.resolve();</script>
            """ + tag(worker, kind) + end
    }

    // ---- rules for declarativeNetRequest

    /** The ids of the rule sets that are on. */
    internal fun ruleSets(extension: Extension): List<String> {
        val chosen = extension.state.optJSONArray("ruleSets")?.strings()
        return extension.manifest.ruleSets.filter { if (chosen != null) it.text("id") in chosen else it.optBoolean("enabled") }.map { it.text("id") }
    }

    /** Has WebKit block what the rules of the extension say now. */
    internal fun applyRules(extension: Extension) {
        val turn = (ruleTurns[extension.id] ?: 0) + 1
        ruleTurns[extension.id] = turn
        val on = ruleSets(extension)
        val sets = extension.manifest.ruleSets.filter { it.text("id") in on }
        val off = extension.state.optJSONObject("rulesOff") ?: JSONObject()
        val added = listOf(extension.list("rules"), extension.sessionRules).filter { it.length() > 0 }.map { JSONArray(it.toString()) }
        if (extension !in items || !extension.enabled || (sets.isEmpty() && added.isEmpty())) return use(extension, null)
        val name = "ext-${extension.host}"
        val disabled = sets.associate { it.text("path") to (off.optJSONArray(it.text("id"))?.let { ids -> (0 until ids.length()).map(ids::optLong).toSet() } ?: emptySet()) }
        val signature = "$RULES_VERSION|${extension.version}|$on|$off|${added.joinToString("|").hashCode()}"
        fun isCurrent() = ruleTurns[extension.id] == turn
        fun compile(withRegex: Boolean): Unit = worker.execute {
            val file = File(root, "$name.json")
            val any = runCatching {
                val rules = ExtensionRules()
                for ((path, ids) in disabled) extension.file(path)?.let { rules.add(JSONArray(it.readText()), ids) }
                added.forEach { rules.add(it) }
                rules.write(file, withRegex)
            }.onFailure { Log.w(TAG, "rules of ${extension.name}: $it") }.getOrDefault(false)
            main.post {
                if (!isCurrent()) return@post
                if (!any) return@post use(extension, null)
                filterStore.compile(name, file) { filter ->
                    file.delete()
                    if (!isCurrent()) return@compile
                    if (filter == null && withRegex) return@compile compile(false)
                    Log.i(TAG, "rules of ${extension.name}: ${if (filter != null) "compiled" else "not compiled"}")
                    extension.state.put("rulesFrom", if (filter != null) signature else "")
                    extension.save()
                    use(extension, filter)
                }
            }
        }
        if (extension.state.text("rulesFrom") != signature) compile(true)
        else filterStore.load(name) { filter -> if (isCurrent()) { if (filter != null) use(extension, filter) else compile(true) } }
    }

    private fun use(extension: Extension, filter: WPEContentFilter?) {
        val before = if (filter != null) compiled.put(extension.id, filter) else compiled.remove(extension.id)
        if (before == null && filter == null) return
        filters = compiled.values.toList()
        onChange()
        if (before != null) main.post { before.release() }
    }

    /** Loads what the extensions block. WebKit must be loaded. */
    internal fun start() {
        if (enabled.isEmpty()) return
        webContext
        enabled.forEach(::applyRules)
    }

    // ---- installing

    private fun storeButton() = WPEUserScript(storeScript.replace("%INSTALL%", app.getString(R.string.add_to_lyra)).replace("%WAIT%", app.getString(R.string.adding)),
        true, true, STORE_WORLD, STORES, emptyList())

    internal fun listenToStores(page: org.wpewebkit.wpeview.WebPage, install: (ExtensionSource) -> Unit) =
        page.setScriptMessageHandler(STORE_HANDLER, listOf(STORE_WORLD)) { _, message ->
            val asked = runCatching { JSONObject(message.body) }.getOrNull()
            if (asked != null) sourceOf(asked)?.let(install)
            message.respond(null)
        }

    private fun sourceOf(json: JSONObject): ExtensionSource? {
        val source = ExtensionSource(json.text("store"), json.text("id"))
        return source.takeIf { if (it.store == "cws") Regex("[a-p]{32}").matches(it.id) else it.store == "amo" && it.id.length in 1..200 }
    }

    /** The store that the extension came from. */
    fun sourceOf(extension: Extension) = extension.state.optJSONObject("source")?.let(::sourceOf)

    /** Downloads the extension and unpacks it. [done] gets it, or the resource of a text about what is wrong. */
    fun fetch(source: ExtensionSource, done: (NewExtension?, Int) -> Unit) = prepare(done) {
        val file = File(incoming.apply { mkdirs() }, "${System.nanoTime()}.zip")
        try {
            val url = if (source.store == "cws")
                "https://clients2.google.com/service/update2/crx?response=redirect&prodversion=$CHROME&acceptformat=crx2,crx3&x=id%3D${source.id}%26uc"
            else {
                val about = JSONObject(String(download("https://addons.mozilla.org/api/v5/addons/addon/${android.net.Uri.encode(source.id)}/")))
                if (about.text("type") != "extension") throw Wrong(R.string.extension_theme)
                about.getJSONObject("current_version").getJSONObject("file").getString("url")
                    .also { if (!it.startsWith("https://addons.mozilla.org/") && !it.startsWith("https://addons.cdn.mozilla.net/")) throw IOException("from $it") }
            }
            val bytes = download(url)
            if (bytes.isEmpty()) throw Wrong(R.string.extension_not_given)
            file.writeBytes(bytes)
            unpack(file, source)
        } finally { file.delete() }
    }

    /** Unpacks the extension in a .crx, .xpi or .zip file, and deletes that. */
    fun open(file: File, done: (NewExtension?, Int) -> Unit) = prepare(done) { try { unpack(file, null) } finally { file.delete() } }

    private class Wrong(val text: Int) : Exception()

    private fun prepare(done: (NewExtension?, Int) -> Unit, work: () -> NewExtension) = Thread {
        val result = runCatching(work).onFailure { Log.w(TAG, "not installed: $it") }
        main.post { done(result.getOrNull(), when (val error = result.exceptionOrNull()) { is Wrong -> error.text; is IOException -> R.string.extension_failed; else -> R.string.extension_broken }) }
    }.start()

    private fun download(address: String): ByteArray {
        var url = URL(address)
        repeat(6) {
            val connection = connect(url)
            try {
                connection.connectTimeout = 15_000
                connection.readTimeout = 30_000
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) Lyra")
                val code = connection.responseCode
                if (code == 204) return ByteArray(0)
                if (code in 300..399) {
                    url = URL(url, connection.getHeaderField("Location") ?: throw IOException("no way on"))
                    if (url.protocol != "https") throw IOException("not secure")
                    return@repeat
                }
                if (code != 200) throw IOException("$code")
                return connection.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(1 shl 16)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        out.write(buffer, 0, count)
                        if (out.size() > MAX_SIZE) throw IOException("too big")
                    }
                    out.toByteArray()
                }
            } finally { connection.disconnect() }
        }
        throw IOException("too many redirects")
    }

    private fun unpack(file: File, source: ExtensionSource?): NewExtension {
        val (start, given) = RandomAccessFile(file, "r").use(::packageHead)
        val zip = if (start == 0L) file else File(incoming, file.name + ".part").also { part ->
            file.inputStream().use { input -> input.channel.position(start); part.outputStream().use { input.copyTo(it) } }
        }
        val folder = File(incoming, "x${System.nanoTime()}")
        try {
            val files = File(folder, "files").apply { mkdirs() }
            ZipFile(zip).use { archive ->
                val entries = archive.entries().toList().filter { !it.isDirectory }
                // The manifest may be in a folder with the rest.
                val at = entries.map { it.name }.filter { it == "manifest.json" || it.endsWith("/manifest.json") }.minByOrNull { it.count { c -> c == '/' } }
                    ?: throw Wrong(R.string.extension_broken)
                val prefix = at.removeSuffix("manifest.json")
                var left = MAX_SIZE
                for (entry in entries) {
                    if (!entry.name.startsWith(prefix)) continue
                    val target = File(files, entry.name.removePrefix(prefix))
                    if (!target.canonicalPath.startsWith(files.canonicalPath + File.separator)) throw Wrong(R.string.extension_broken)
                    target.parentFile?.mkdirs()
                    archive.getInputStream(entry).use { input -> target.outputStream().use { out ->
                        val buffer = ByteArray(1 shl 16)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            left -= count
                            if (left < 0) throw Wrong(R.string.extension_broken)
                            out.write(buffer, 0, count)
                        }
                    } }
                }
            }
            val manifest = Manifest(files)
            if (manifest.isTheme) throw Wrong(R.string.extension_theme)
            if (manifest.version !in 2..3) throw Wrong(R.string.extension_broken)
            val id = manifest.idFor(source?.takeIf { it.store == "cws" }?.id ?: given)
            return NewExtension(folder, manifest, id, source, items.find { it.id == id })
        } catch (e: Exception) {
            folder.deleteRecursively()
            throw e
        } finally { if (zip !== file) zip.delete() }
    }

    /** Where the zip file starts in Chrome's package, and the id that the package has. */
    private fun packageHead(file: RandomAccessFile): Pair<Long, String?> {
        fun int() = Integer.toUnsignedLong(Integer.reverseBytes(file.readInt()))
        if (file.length() < 16 || file.readInt() != 0x43723234) return 0L to null // "Cr24"
        if (int() != 3L) return (16 + int() + int()) to null
        val size = int()
        if (size > 1 shl 20) return 12 + size to null
        val head = ByteArray(size.toInt()).also(file::readFully)
        // The id is the first field of the data in the field 10000.
        return 12 + size to field(head, 10000)?.let { field(it, 1) }?.takeIf { it.size == 16 }?.let(Manifest::chromeId)
    }

    /** The bytes of a field in a protocol buffer. */
    private fun field(data: ByteArray, number: Int): ByteArray? {
        var at = 0
        fun varint(): Long {
            var value = 0L
            var shift = 0
            while (at < data.size) {
                val byte = data[at++].toInt()
                value = value or ((byte and 127).toLong() shl shift)
                if (byte >= 0) break
                shift += 7
            }
            return value
        }
        while (at < data.size) {
            val tag = varint()
            when (tag and 7) {
                0L -> varint()
                1L -> at += 8
                5L -> at += 4
                2L -> {
                    val size = varint()
                    if (size < 0 || size > data.size - at) return null
                    if (tag shr 3 == number.toLong()) return data.copyOfRange(at, at + size.toInt())
                    at += size.toInt()
                }
                else -> return null
            }
        }
        return null
    }

    /** Puts the extension in its place, where it takes over what a former version kept. Null if it could not. */
    fun install(new: NewExtension): Extension? {
        val old = items.find { it.id == new.id }
        val dir = File(root, new.id)
        old?.let { host?.stop(it) }
        // What the former version still has to write is there before this one reads it.
        writeAll()
        worker.submit {}.get()
        val formerFiles = File(dir, "files")
        val aside = File(incoming.apply { mkdirs() }, "old${System.nanoTime()}")
        dir.mkdirs()
        if (formerFiles.exists() && !formerFiles.renameTo(aside)) return null
        if (!File(new.folder, "files").renameTo(formerFiles)) {
            aside.renameTo(formerFiles)
            return null
        }
        worker.execute { aside.deleteRecursively(); new.folder.deleteRecursively() }
        val extension = read(dir) ?: return null
        new.source?.let { extension.state.put("source", JSONObject().put("store", it.store).put("id", it.id)) }
        extension.save()
        val at = items.indexOf(old)
        if (at >= 0) items[at] = extension else items += extension
        changed()
        applyRules(extension)
        host?.start(extension, if (old == null) "install" else "update", old?.version)
        return extension
    }

    fun enable(extension: Extension, on: Boolean) {
        if (extension.enabled == on) return
        if (!on) host?.stop(extension)
        extension.enabled = on
        changed()
        applyRules(extension)
        if (on) host?.start(extension)
    }

    fun remove(extension: Extension) {
        host?.stop(extension)
        items.remove(extension)
        unwritten.keys.filter { it.baseFile.parentFile == extension.dir }.forEach(unwritten::remove)
        changed()
        applyRules(extension)
        ruleTurns.remove(extension.id)
        worker.execute { extension.dir.deleteRecursively() }
    }
}

private val ABILITIES = listOf("tabs" to R.string.can_tabs, "scripting" to R.string.can_scripting, "history" to R.string.can_history, "bookmarks" to R.string.can_bookmarks,
    "notifications" to R.string.can_notifications, "declarativeNetRequest" to R.string.can_block, "declarativeNetRequestWithHostAccess" to R.string.can_block, "webRequestBlocking" to R.string.can_block)

/** What a file of an extension is, by its name. */
internal fun typeOf(path: String) = MIME[path.substringAfterLast('.', "").lowercase()] ?: "application/octet-stream"

private val LACKING = setOf("webNavigation", "cookies", "downloads", "nativeMessaging", "proxy", "debugger", "identity", "tabCapture",
    "desktopCapture", "pageCapture", "management", "privacy", "contextualIdentities", "topSites", "sessions", "declarativeNetRequestFeedback", "userScripts", "browsingData")

/** Tells the user what the extension may do. */
internal fun describeExtension(context: android.content.Context, new: NewExtension): String {
    val manifest = new.manifest
    val sites = (manifest.hosts + manifest.scripts.flatMap { it.matches }).distinct()
    val names = sites.filter { !it.startsWith("file:") }.map { it.substringAfter("://").substringBefore('/').removePrefix("*.") }.distinct()
    val abilities = mutableListOf<String>()
    if ("<all_urls>" in sites || "*" in names) abilities += context.getString(R.string.can_all_sites)
    else if (names.size > 4) abilities += context.getString(R.string.can_sites_more, names.take(3).joinToString(", "), names.size - 3)
    else if (names.isNotEmpty()) abilities += context.getString(R.string.can_sites, names.joinToString(", "))
    ABILITIES.filter { it.first in manifest.permissions }.mapTo(abilities) { context.getString(it.second) }
    val text = if (abilities.isEmpty()) context.getString(R.string.can_nothing)
        else abilities.distinct().joinToString("\n", context.getString(R.string.can_do) + "\n") { "•  $it" }
    return text + if (manifest.permissions.any(LACKING::contains)) "\n\n" + context.getString(R.string.may_lack) else ""
}
