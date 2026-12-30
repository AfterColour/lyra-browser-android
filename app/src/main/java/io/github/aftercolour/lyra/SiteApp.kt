package io.github.aftercolour.lyra

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.roundToInt

private const val ACTION_APP = "io.github.aftercolour.lyra.APP"
private const val NAME = "name"

/** A site that has its own icon on the home screen, and opens in a window without the bar of Lyra. */
class SiteApp(val url: String, val name: String) {
    /** Whether the address is one of this site. */
    fun has(address: String): Boolean {
        val own = originOf(url) ?: return false
        val other = originOf(address) ?: return false
        return own == other || ownSite(own)?.let { it == ownSite(other) } == true
    }

    /** Opens the window of the app, or brings it to the front: Android tells the windows apart by the address. */
    fun intent(context: Context): Intent = Intent(ACTION_APP, Uri.parse(url), context, AppActivity::class.java).putExtra(NAME, name)

    companion object {
        fun from(intent: Intent): SiteApp? {
            val url = intent.dataString?.takeIf { originOf(it) != null } ?: return null
            return SiteApp(url, intent.getStringExtra(NAME) ?: siteOf(url))
        }

        /** The one that the user has on the home screen for the page. */
        fun on(context: Context, page: String): SiteApp? = runCatching {
            context.getSystemService(ShortcutManager::class.java).getShortcuts(ShortcutManager.FLAG_MATCH_PINNED).filter { it.isEnabled }
                .mapNotNull { it.intent?.let(::from) }.find { originOf(it.url) == originOf(page) }
        }.getOrNull()
    }
}

/** The window of a [SiteApp]. */
class AppActivity : MainActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val site = SiteApp.from(intent) ?: return
        // The list of recent apps shows this in place of Lyra's own.
        @Suppress("DEPRECATION")
        setTaskDescription(ActivityManager.TaskDescription(site.name, (application as LyraApp).store.iconFor(site.url)))
    }
}

// What the page says of itself.
private const val ASK_PAGE = """(() => {
    const meta = document.querySelector('meta[name="application-name"], meta[name="apple-mobile-web-app-title"], meta[property="og:site_name"]');
    const manifest = document.querySelector('link[rel~="manifest"]');
    return JSON.stringify({ manifest: manifest ? String(manifest.href) : '', name: meta ? String(meta.content).slice(0, 80) : '',
        icons: [...document.querySelectorAll('link[rel~="icon"], link[rel^="apple-touch-icon"]')].slice(0, 20).map(l =>
            ({ src: String(l.href), sizes: String(l.sizes), apple: l.rel.startsWith('apple') })) });
})()"""

private const val MOST = 2 shl 20
// How long the user waits for the name that the site gives itself, in milliseconds.
private const val PATIENCE = 1500L

/** Puts a site on the home screen: finds its name and its icon, and has Android ask the user. */
internal class AppMaker(private val browser: Browser) {
    private class Picture(val url: String, val size: Int, val fills: Boolean)

    private val activity = browser.activity
    private val handler = Handler(Looper.getMainLooper())
    private val shortcuts = activity.getSystemService(ShortcutManager::class.java)

    val isPossible: Boolean get() = browser.site == null && shortcuts?.isRequestPinShortcutSupported == true

    fun start(tab: Tab) {
        val page = tab.url ?: return
        val view = tab.view ?: return
        val small = view.getFavicon(192) ?: browser.store.iconFor(page)
        view.evaluateJavascript(ASK_PAGE) { json ->
            val told = runCatching { JSONObject(JSONTokener(json).nextValue().toString()) }.getOrDefault(JSONObject())
            var name = told.optString("name").trim()
            var start = page
            var picture: Pair<Bitmap, Boolean>? = null
            var ready = false
            var asked = false
            var chosen: String? = null
            val make = { title: String -> pin(SiteApp(start, title), picture?.let { draw(it.first, it.second) } ?: small?.let { draw(it, false) } ?: letter(title)) }
            val ask = ask@{
                // The user may have left the page meanwhile.
                if (asked || tab !== browser.selected || tab.url?.let(::originOf) != originOf(page)) return@ask
                asked = true
                browser.form = Form(activity.getString(R.string.to_home_screen), listOf(R.string.name to name.ifEmpty { siteOf(page) }), R.string.add_widget) { (text) ->
                    val title = text.trim().take(60)
                    if (title.isNotEmpty()) if (ready) make(title) else chosen = title
                    title.isNotEmpty()
                }
            }
            handler.postDelayed(ask, PATIENCE)
            thread {
                val address = told.optString("manifest")
                val manifest = load(address)?.let { runCatching { JSONObject(String(it)) }.getOrNull() }
                handler.post {
                    if (manifest != null) {
                        name = manifest.optString("short_name").ifBlank { manifest.optString("name") }.trim().take(60).ifEmpty { name }
                        // Another address of the site's choice, but never one of another site.
                        absolute(address, manifest.optString("start_url"))?.let { if (originOf(it) == originOf(page)) start = it }
                    }
                    ask()
                }
                val found = best(told.optJSONArray("icons"), page, manifest?.optJSONArray("icons"), address)
                handler.post {
                    picture = found
                    ready = true
                    chosen?.let(make)
                }
            }
        }
    }

    private fun absolute(base: String, address: String): String? =
        if (address.isBlank()) null else runCatching { URI(base).resolve(address.trim()).toString() }.getOrNull()

    private fun largest(sizes: String) = Regex("(\\d+)[xX]\\d+").findAll(sizes).maxOfOrNull { it.groupValues[1].toIntOrNull() ?: 0 } ?: 0

    /** The picture that will look best, and whether it was made to be cut to the shape of the phone's icons. */
    private fun best(page: JSONArray?, pageUrl: String, manifest: JSONArray?, manifestUrl: String): Pair<Bitmap, Boolean>? {
        val pictures = mutableListOf<Picture>()
        for (i in 0 until (manifest?.length() ?: 0).coerceAtMost(40)) {
            val it = manifest?.optJSONObject(i) ?: continue
            val purpose = it.optString("purpose", "any")
            // One color, for the system to paint.
            if (purpose.trim() == "monochrome") continue
            pictures += Picture(absolute(manifestUrl, it.optString("src")) ?: continue, largest(it.optString("sizes")), "maskable" in purpose)
        }
        for (i in 0 until (page?.length() ?: 0)) {
            val it = page?.optJSONObject(i) ?: continue
            val size = largest(it.optString("sizes"))
            pictures += Picture(absolute(pageUrl, it.optString("src")) ?: continue, if (size == 0 && it.optBoolean("apple")) 180 else size, false)
        }
        val order = compareBy<Picture>({ it.size < 128 }, { !it.fills }, { if (it.size < 128) -it.size else it.size })
        for (it in pictures.filter { !it.url.substringBefore('?').endsWith(".svg", true) }.sortedWith(order).take(4))
            decode(load(it.url) ?: continue)?.let { bitmap -> return bitmap to it.fills }
        return null
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        val size = max(options.outWidth, options.outHeight)
        if (size !in 1..8192) return null
        options.inJustDecodeBounds = false
        options.inSampleSize = max(1, Integer.highestOneBit(max(1, size / 512)))
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    private fun load(address: String): ByteArray? {
        if (!address.startsWith("https://")) return null
        return try {
            val connection = connect(URL(address))
            connection.connectTimeout = 4000
            connection.readTimeout = 4000
            connection.useCaches = false
            try {
                if (connection.responseCode != 200) return null
                val result = ByteArrayOutputStream()
                val part = ByteArray(16384)
                connection.inputStream.use { from ->
                    while (true) {
                        val count = from.read(part)
                        if (count < 0) break
                        result.write(part, 0, count)
                        if (result.size() > MOST) return null
                    }
                }
                result.toByteArray()
            } finally { connection.disconnect() }
        } catch (_: IOException) { null } catch (_: RuntimeException) { null }
    }

    // Android cuts its shape out of the middle two thirds of an icon.
    private fun canvas(color: Int): Pair<Bitmap, Canvas> {
        val size = (108 * activity.resources.displayMetrics.density).roundToInt()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        return bitmap to Canvas(bitmap).apply { drawColor(color) }
    }

    private fun draw(picture: Bitmap, fills: Boolean): Bitmap {
        val w = picture.width
        val h = picture.height
        val corners = listOf(0.02f to .02f, .98f to .02f, .02f to .98f, .98f to .98f).map { (x, y) ->
            picture.getPixel((w * x).toInt().coerceAtMost(w - 1), (h * y).toInt().coerceAtMost(h - 1))
        }
        val isWhole = fills || (w >= 96 && corners.all { Color.alpha(it) == 255 })
        val (bitmap, canvas) = canvas(if (isWhole) picture.getPixel(w / 2, 0) or Color.BLACK else Color.WHITE)
        val side = bitmap.width * if (fills) .76f else if (isWhole) .67f else if (w < 64) .3f else .4f
        val scale = side / max(w, h)
        val left = (bitmap.width - w * scale) / 2
        val top = (bitmap.height - h * scale) / 2
        canvas.drawBitmap(picture, null, RectF(left, top, left + w * scale, top + h * scale), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return bitmap
    }

    private fun letter(name: String): Bitmap {
        val (bitmap, canvas) = canvas(Color.rgb(0x6B, 0x4F, 0xC8))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = bitmap.height * .32f; textAlign = Paint.Align.CENTER }
        canvas.drawText(name.take(1).uppercase(Locale.getDefault()), bitmap.width / 2f, (bitmap.height - paint.ascent() - paint.descent()) / 2, paint)
        return bitmap
    }

    private fun pin(site: SiteApp, icon: Bitmap) {
        val shortcut = ShortcutInfo.Builder(activity, "site:" + site.url).setShortLabel(site.name).setLongLabel(site.name)
            .setIcon(Icon.createWithAdaptiveBitmap(icon)).setIntent(site.intent(activity)).build()
        val done = runCatching {
            // The one that is there already gets the new name and picture.
            shortcuts.updateShortcuts(listOf(shortcut))
            shortcuts.requestPinShortcut(shortcut, null)
        }.getOrDefault(false)
        if (!done) browser.notice = Notice(activity.getString(R.string.no_home_screen))
    }
}
