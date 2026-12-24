package io.github.aftercolour.lyra

import android.content.Context
import android.net.ConnectivityManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.IDN
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.Executors

private const val LIST = "https://phish.co.za/latest/phishing-domains-ACTIVE.txt"
private const val DAY = 86_400_000L
private const val RETRY_AFTER = 3_600_000L
private const val LEAST = 1000
private const val MOST = 5_000_000
private const val TAG = "LyraDangerousSites"

/** Never warned about, whatever the list says: a wrong entry would cut the user off from what they sign in to. */
private val NEVER = setOf("google.com", "youtube.com", "gmail.com", "microsoft.com", "live.com", "outlook.com", "office.com",
    "microsoftonline.com", "bing.com", "apple.com", "icloud.com", "amazon.com", "facebook.com", "instagram.com", "whatsapp.com",
    "twitter.com", "x.com", "github.com", "wikipedia.org", "paypal.com", "yandex.ru", "ya.ru", "vk.com", "mail.ru", "ok.ru",
    "telegram.org", "cloudflare.com", "mozilla.org")

/** Where anyone can have a site: the sites of their customers are on the list one by one. */
private val HOSTS = setOf("github.io", "githubusercontent.com", "web.app", "firebaseapp.com", "pages.dev", "workers.dev",
    "netlify.app", "vercel.app", "herokuapp.com", "blogspot.com", "wordpress.com", "weebly.com", "wixsite.com",
    "azurewebsites.net", "blob.core.windows.net", "windows.net", "appspot.com", "glitch.me", "ngrok.io", "ngrok-free.app",
    "googleusercontent.com", "sharepoint.com", "dropbox.com", "amazonaws.com", "cloudfront.net", "r2.dev", "onrender.com")

/** The name itself, then each domain above it. */
private fun domains(host: String) = generateSequence(host) { it.substringAfter('.', "").ifEmpty { null } }.filter { '.' in it }

private fun isLeftOut(domain: String) = domain in HOSTS || domains(domain).any(NEVER::contains)

/** FNV-1a. */
private fun hash(domain: String) = domain.fold(-3750763034362895579L) { hash, char -> (hash xor char.code.toLong()) * 1099511628211L }

/**
 * Knows the sites that pose as others to get passwords and card numbers, from the list of Phishing.Database. The list
 * comes to the phone once a day and addresses are looked up in it here, so that nobody learns of them. Only hashes of the
 * names are kept. Used on the main thread.
 */
class DangerousSites(context: Context, private val settings: Settings) {
    private val dir = File(context.filesDir, "dangerous").apply { mkdirs() }
    private val file = File(dir, "sites")
    private val tag = File(dir, "tag")
    private val network = context.getSystemService(ConnectivityManager::class.java)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var sites: LongArray? = null
    private var busy = false
    private var tried = 0L

    /** Whether there is a list to look addresses up in. */
    var isReady by mutableStateOf(false)
        private set
    /** Called when there is a list, or a newer one. */
    var onChange: () -> Unit = {}

    /** Loads the list, and gets a new one once a day. */
    fun refresh() {
        if (!settings.warnDangerous || busy) return
        val now = System.currentTimeMillis()
        val isLoaded = sites != null
        val age = now - file.lastModified()
        // An old list is better than one paid for by the megabyte, up to a week.
        val isDue = age !in 0..DAY && now - tried !in 0..RETRY_AFTER && (age !in 0..7 * DAY || !network.isActiveNetworkMetered)
        if (isLoaded && !isDue) return
        busy = true
        worker.execute {
            if (!isLoaded) runCatching { read() }.getOrNull()?.let { main.post { use(it) } }
            val fresh = if (isDue) runCatching(::download).onFailure { Log.w(TAG, "no list: $it") }.getOrNull() else null
            main.post {
                if (isDue) tried = now
                fresh?.let(::use)
                busy = false
            }
        }
    }

    private fun use(list: LongArray) {
        sites = list
        isReady = true
        onChange()
    }

    operator fun contains(host: String): Boolean {
        refresh()
        val list = sites ?: return false
        val name = runCatching { IDN.toASCII(host) }.getOrDefault(host).lowercase().trimEnd('.')
        return domains(name).any { list.binarySearch(hash(it)) >= 0 && !isLeftOut(it) }
    }

    private fun read(): LongArray? {
        if (!file.exists()) return null
        val longs = ByteBuffer.wrap(file.readBytes()).asLongBuffer()
        return LongArray(longs.remaining()).also(longs::get)
    }

    /** The new list, or null if it has not changed. */
    private fun download(): LongArray? {
        val connection = URL(LIST).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) Lyra")
            if (file.exists() && tag.exists()) connection.setRequestProperty("If-None-Match", tag.readText())
            when (val code = connection.responseCode) {
                200 -> {}
                304 -> return null.also { file.setLastModified(System.currentTimeMillis()) }
                else -> throw IOException("answer $code")
            }
            val list = connection.inputStream.use(::parse)
            if (list.size < LEAST) throw IOException("only ${list.size} sites")
            val part = File(dir, "part")
            part.writeBytes(ByteBuffer.allocate(list.size * Long.SIZE_BYTES).also { it.asLongBuffer().put(list) }.array())
            tag.delete()
            if (!part.renameTo(file)) throw IOException("not saved")
            connection.getHeaderField("ETag")?.let(tag::writeText)
            Log.i(TAG, "${list.size} sites")
            return list
        } finally {
            connection.disconnect()
        }
    }

    /** One domain a line. */
    private fun parse(input: InputStream): LongArray {
        var hashes = LongArray(1 shl 19)
        var count = 0
        input.bufferedReader(Charsets.ISO_8859_1).forEachLine { line ->
            val name = line.trim().trimEnd('.').lowercase()
            if ('.' !in name || name.any { it !in 'a'..'z' && it !in '0'..'9' && it !in "-._" } || isLeftOut(name)) return@forEachLine
            if (count == MOST) throw IOException("too long")
            if (count == hashes.size) hashes = hashes.copyOf(count * 2)
            hashes[count++] = hash(name)
        }
        return hashes.copyOf(count).also(LongArray::sort)
    }
}
