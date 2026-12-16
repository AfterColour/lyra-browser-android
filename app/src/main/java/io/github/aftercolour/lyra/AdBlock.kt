package io.github.aftercolour.lyra

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.wpewebkit.wpeview.WPEContentFilter
import org.wpewebkit.wpeview.WPEContentFilterStore
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

private val LISTS = mapOf(
    "easylist" to "https://easylist.to/easylist/easylist.txt",
    "easyprivacy" to "https://easylist.to/easylist/easyprivacy.txt",
    "ruadlist" to "https://easylist-downloads.adblockplus.org/advblock.txt")
private const val REFRESH_AFTER = 4 * 86_400_000L
private const val TAG = "LyraAdBlock"

// What the lists block and sites need, added to each of them, as an exception only holds in its own list.
private val EXCEPTIONS = listOf(
    // The question of Google and YouTube about cookies shows an error, and stays, when it cannot send its log.
    "@@||play.google.com/log?\$domain=consent.google.com|consent.youtube.com")

// A new number makes every list be converted again, after a change to how that is done.
private const val VERSION = "lyra2-"
private fun compiledName(list: String) = "$VERSION$list"

/**
 * Keeps the filter lists: downloads them, has [FilterConverter] turn them into WebKit's rules, and WebKit compile those,
 * which the next start only loads. Used on the main thread.
 */
class AdBlock(context: Context, private val settings: Settings) {
    private val dir = File(context.filesDir, "adblock").apply { mkdirs() }
    private val store by lazy { WPEContentFilterStore(File(dir, "compiled").apply { mkdirs() }) }
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val loaded = mutableStateMapOf<String, WPEContentFilter>()
    private var waiting: MutableList<() -> Unit>? = mutableListOf()
    private var started = false

    var updating by mutableStateOf(false)
        private set
    /** When the newest list came, or 0. */
    var updated by mutableLongStateOf(newestList())
        private set
    val listCount: Int get() = loaded.size
    /** The filters of pages whose ads are blocked. */
    var filters: List<WPEContentFilter> = emptyList()
        private set
    /** Called when [filters] changed. */
    var onChange: () -> Unit = {}

    private fun file(list: String) = File(dir, "$list.txt")
    private fun newestList() = LISTS.keys.maxOf { file(it).lastModified() }

    /** Loads the compiled lists. WebKit must be loaded. */
    fun start() {
        if (started) return
        started = true
        // What an earlier version of Lyra compiled.
        File(dir, "compiled").listFiles()?.filter { it.name.startsWith("ContentRuleList-lyra") && VERSION !in it.name }?.forEach(File::delete)
        var left = LISTS.size
        for (list in LISTS.keys) store.load(compiledName(list)) { filter ->
            if (filter != null) use(list, filter)
            if (--left > 0) return@load
            waiting?.forEach { it() }
            waiting = null
            refresh()
        }
    }

    /** Runs [action] once the compiled lists are there, which is at once but for the first page. */
    fun whenReady(action: () -> Unit) { waiting?.add(action) ?: action() }

    /** Downloads the lists that are old, or all of them, and compiles what is not compiled. */
    fun refresh(all: Boolean = false) {
        if (!started || updating || !settings.blockAds) return
        val now = System.currentTimeMillis()
        val old = LISTS.keys.filter { all || now - file(it).lastModified() > REFRESH_AFTER }
        val work = LISTS.keys.filter { it in old || it !in loaded }
        if (work.isEmpty()) return
        updating = true
        next(work, old)
    }

    private fun next(work: List<String>, old: List<String>) {
        val list = work.firstOrNull()
        if (list == null) {
            updating = false
            return
        }
        worker.execute {
            val rules = runCatching {
                val fresh = list in old && download(list)
                if (file(list).exists() && (fresh || list !in loaded)) convert(list) else null
            }.onFailure { Log.w(TAG, "$list: $it") }.getOrNull()
            main.post {
                updated = newestList()
                if (rules == null) next(work.drop(1), old)
                else store.compile(compiledName(list), rules) { filter ->
                    rules.delete()
                    if (filter != null) {
                        use(list, filter)
                        onChange()
                    } else Log.w(TAG, "$list: not compiled")
                    next(work.drop(1), old)
                }
            }
        }
    }

    private fun use(list: String, filter: WPEContentFilter) {
        val before = loaded.put(list, filter)
        filters = loaded.values.toList()
        // The pages take the new filters before the old one goes.
        if (before != null) main.post { before.release() }
    }

    private fun download(list: String): Boolean {
        val connection = URL(LISTS.getValue(list)).openConnection() as HttpURLConnection
        val part = File(dir, "$list.part")
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) Lyra")
            if (connection.responseCode != 200) return false
            connection.inputStream.use { input -> part.outputStream().use { input.copyTo(it) } }
            val isList = part.length() > 1000 && part.bufferedReader().use { "[Adblock" in it.readLine().orEmpty() }
            return isList && part.renameTo(file(list))
        } catch (e: java.io.IOException) {
            Log.w(TAG, "$list: $e")
            return false
        } finally {
            part.delete()
            connection.disconnect()
        }
    }

    private fun convert(list: String): File {
        val started = System.currentTimeMillis()
        val converter = FilterConverter()
        file(list).useLines { it.forEach(converter::add) }
        EXCEPTIONS.forEach(converter::add)
        val rules = File(dir, "$list.json")
        val count = rules.bufferedWriter().use(converter::write)
        Log.i(TAG, "$list: $count rules in ${System.currentTimeMillis() - started} ms")
        return rules
    }

    /** Whether ads are blocked on the site of the address, unless they are everywhere. */
    fun isOn(url: String, isPrivate: Boolean): Boolean {
        if (!settings.blockAds) return false
        var site = siteOf(url)
        while (true) {
            settings.ads[site, isPrivate]?.let { return it }
            site = site.substringAfter('.', "").ifEmpty { return true }
        }
    }

    fun set(url: String, isPrivate: Boolean, on: Boolean) {
        val site = siteOf(url)
        settings.ads[site, isPrivate] = if (on) null else false
        // A choice for a parent domain covers this site as well.
        if (on && !isOn(url, isPrivate)) settings.ads[site, isPrivate] = true
    }
}
