package io.github.aftercolour.lyra

import android.content.ClipData
import android.content.ClipDescription
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import android.graphics.RectF
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.text.TextPaint
import android.text.TextUtils
import android.util.Base64
import android.view.DragEvent
import android.view.HapticFeedbackConstants
import android.view.View
import android.webkit.MimeTypeMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.wpewebkit.wpeview.WPEDownload
import org.wpewebkit.wpeview.WebView
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private const val WORLD = "lyraSelect"
/** Files reach a page as text, which takes a multiple of their size for a moment. */
private const val MOST_BYTES = 20L shl 20
private const val MOST_FILES = 10
/** Android passes no more than about a megabyte from app to app. */
private const val MOST_TEXT = 100_000
/** How long the finger rests on a tab until that is shown. */
private const val REST = 550L

/** What the finger takes from a page: a text, a link or a picture. It is from another app if it is [from] no tab. */
class Lift(val from: Tab?, val text: String = "", val link: String = "", val picture: String = "") {
    /** The file of the picture, once the drag has begun. */
    internal var file: DragFile? = null
}

/** The picture that is dragged. It is still on its way as the drag begins, so who wants it waits. */
internal class DragFile(val file: File, val name: String, val type: String) {
    private val done = CountDownLatch(1)
    @Volatile var isThere = false
        private set

    fun end(there: Boolean) { isThere = there; done.countDown() }

    /** Not on the main thread. */
    fun await(): Boolean = done.await(20, TimeUnit.SECONDS) && isThere
}

/** Text, links and pictures that are dragged out of pages and into them, also from and to other apps. */
class Drags(private val browser: Browser) {
    private val activity = browser.activity
    private val folder = File(activity.cacheDir, "drags")
    private val worker = Executors.newSingleThreadExecutor()

    /** The user holds the finger on this. It is dragged once the finger moves. */
    internal var lift: Lift? = null
    /** The address of the picture that the engine loads for the drag. */
    private var wanted: Pair<String, DragFile>? = null
    private var shadowOf: View? = null

    /** The field that would take what is dragged, in the window. */
    var field by mutableStateOf<Rect?>(null)
        private set
    /** Something is dragged over Lyra. */
    var isOn by mutableStateOf(false)
        private set

    /** What opens when the finger rests on it with something that it drags. */
    internal class Door(var place: Rect, var open: () -> Unit)
    internal val doors = mutableMapOf<Any, Door>()
    private var door: Door? = null
    private val opening = Runnable { door?.open?.invoke() }

    /** Begins the drag from the view that has the touch. */
    internal fun start(view: View): Boolean {
        val lift = lift ?: return false
        this.lift = null
        val label = activity.getString(R.string.app_name)
        val clip = if (lift.picture.isEmpty()) ClipData.newPlainText(label, lift.link.ifEmpty { lift.text.take(MOST_TEXT) }) else {
            val file = load(lift)
            ClipData(ClipDescription(label, arrayOf(file.type)), ClipData.Item(DragFiles.offer(activity.packageName, file)))
        }
        val shadow = Shadow(view, lift, null)
        val flags = View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ
        val began = runCatching { view.startDragAndDrop(clip, shadow, lift, flags) }.getOrDefault(false)
        if (!began) return false
        browser.sheet = null
        shadowOf = view
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        return true
    }

    private fun load(lift: Lift): DragFile {
        val url = Uri.parse(lift.picture)
        val ending = MimeTypeMap.getFileExtensionFromUrl(lift.picture).orEmpty().lowercase()
        val type = lift.picture.takeIf { it.startsWith("data:") }?.substringAfter(':')?.substringBefore(',')?.substringBefore(';')?.takeIf { it.startsWith("image/") }
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(ending)?.takeIf { it.startsWith("image/") } ?: "image/jpeg"
        val end = MimeTypeMap.getSingleton().getExtensionFromMimeType(type) ?: "jpg"
        val own = if (url.scheme == "http" || url.scheme == "https") safeName(url.lastPathSegment) else "picture"
        val name = if (own.substringAfterLast('.', "").lowercase() == ending && ending.isNotEmpty()) own else "$own.$end"
        val place = File(folder, UUID.randomUUID().toString()).apply { mkdirs() }.resolve("file")
        val file = DragFile(place, name, type)
        lift.file = file
        wanted = lift.picture to file
        lift.from?.shownView?.downloadUrl(lift.picture) ?: file.end(false)
        return file
    }

    /** Takes the download if it is the picture that is dragged. */
    internal fun takes(download: WPEDownload): Boolean {
        val (url, file) = wanted ?: return false
        if (!download.isRequestedByApp || download.requestedUrl?.toString() != url) return false
        wanted = null
        download.start(file.file, object : WPEDownload.Listener {
            override fun onProgress(download: WPEDownload, received: Long, total: Long) {}
            override fun onFinished(download: WPEDownload) {
                file.end(true)
                worker.execute {
                    val picture = thumbnail(file.file) ?: return@execute
                    activity.runOnUiThread { shadowOf?.let { view -> view.updateDragShadow(Shadow(view, null, picture)) } }
                }
            }
            override fun onFailed(download: WPEDownload, errorCode: Int, description: String) = file.end(false)
        })
        return true
    }

    private fun thumbnail(file: File): Bitmap? = runCatching {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, size)
        var less = 1
        while (minOf(size.outWidth, size.outHeight) / (less * 2) >= 300) less *= 2
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = less })
    }.getOrNull()

    // Where the finger is over the pages, as the screen tells.

    fun begins(event: DragEvent): Boolean {
        val what = event.clipDescription
        val takes = event.localState is Lift || what != null && (0 until what.mimeTypeCount).any { !what.getMimeType(it).startsWith("application/vnd.android.") }
        isOn = takes && browser.screen == null
        return isOn
    }

    private var overTab: Tab? = null
    private var isBusy = false
    private var next: (() -> Unit)? = null

    /** [page] is the tab at the finger, if there is one, and the [place] of its page. */
    fun over(event: DragEvent, at: Offset, page: Tab?, place: Rect) {
        val under = doors.values.find { at in it.place }
        if (under !== door) {
            activity.window.decorView.removeCallbacks(opening)
            door = under
            if (under != null) activity.window.decorView.postDelayed(opening, REST)
        }
        if (page !== overTab) leavePage()
        overTab = page
        val view = page?.takeIf { it.url != null }?.shownView ?: return
        val x = (at.x - place.left) / place.width
        val y = (at.y - place.top) / place.height
        val (files, texts) = kinds(event)
        next = {
            call(view, "lyraSelect.over(X, Y, F === 1, T === 1)", mapOf("X" to x.toDouble(), "Y" to y.toDouble(), "F" to files, "T" to texts)) { found ->
                isBusy = false
                val box = runCatching { JSONArray(found) }.getOrNull()?.takeIf { it.length() == 4 }
                field = if (overTab !== page || box == null) null else Rect(place.left + box.getDouble(0).toFloat() * place.width, place.top + box.getDouble(1).toFloat() * place.height,
                    place.left + box.getDouble(2).toFloat() * place.width, place.top + box.getDouble(3).toFloat() * place.height).intersect(place)
                go()
            }
        }
        if (!isBusy) go()
    }

    private fun go() {
        val now = next ?: return
        next = null
        isBusy = true
        now()
    }

    /** Whether files are dragged, and whether text is: 1 or 0. */
    private fun kinds(event: DragEvent): Pair<Int, Int> {
        (event.localState as? Lift)?.let { return (if (it.picture.isEmpty()) 0 else 1) to 1 }
        val what = event.clipDescription ?: return 0 to 1
        val isText = (0 until what.mimeTypeCount).all { what.getMimeType(it).startsWith("text/") }
        return if (isText) 0 to 1 else 1 to 0
    }

    private fun leavePage() {
        overTab?.shownView?.let { call(it, "lyraSelect.out()") }
        overTab = null
        next = null
        isBusy = false
        field = null
    }

    fun leave() {
        activity.window.decorView.removeCallbacks(opening)
        door = null
        leavePage()
    }

    /** The finger let go, wherever that was. */
    fun ends(event: DragEvent) {
        leave()
        isOn = false
        shadowOf = null
        lift = null
        val file = (event.localState as? Lift)?.file ?: return
        // The app that got it may still read it.
        activity.window.decorView.postDelayed({
            DragFiles.forget(file)
            worker.execute { file.file.parentFile?.deleteRecursively() }
        }, 60_000)
    }

    fun drop(event: DragEvent, at: Offset, page: Tab?, place: Rect): Boolean {
        val lift = event.localState as? Lift
        leave()
        if (page == null) return false
        val x = (at.x - place.left) / place.width
        val y = (at.y - place.top) / place.height
        if (page !== browser.selected) browser.select(page)
        if (lift != null) {
            val file = lift.file
            if (file == null) give(page, x, y, lift, emptyList())
            else worker.execute {
                val got = if (file.await()) read(file) else null
                activity.runOnUiThread {
                    if (got == null) tell(if (file.isThere) R.string.drop_large else R.string.drop_failed) else give(page, x, y, lift, listOf(got))
                }
            }
            return true
        }
        val clip = event.clipData ?: return false
        val items = List(clip.itemCount) { clip.getItemAt(it) }
        val texts = items.mapNotNull { it.text?.toString() }
        val uris = items.mapNotNull { it.uri }.filter { it.scheme == "content" }
        if (uris.isEmpty()) {
            val text = texts.joinToString("\n").ifEmpty { return false }
            val isLink = text.trim().let { (it.startsWith("https://") || it.startsWith("http://")) && it.none(Char::isWhitespace) }
            give(page, x, y, if (isLink) Lift(null, link = text.trim()) else Lift(null, text), emptyList())
            return true
        }
        val leave = runCatching { activity.requestDragAndDropPermissions(event) }.getOrNull()
        worker.execute {
            var room = MOST_BYTES
            var isLarge = uris.size > MOST_FILES
            val files = uris.take(MOST_FILES).mapNotNull { uri ->
                runCatching { read(uri, room) }.onFailure { if (it is TooLarge) isLarge = true }.getOrNull()?.also { room -= it.size }
            }
            activity.runOnUiThread {
                leave?.release()
                if (isLarge || files.isEmpty()) tell(if (isLarge) R.string.drop_large else R.string.drop_failed)
                if (files.isNotEmpty()) give(page, x, y, Lift(null), files)
            }
        }
        return true
    }

    private class TooLarge : Exception()
    private class Given(val name: String, val type: String, val size: Int, val data: String)

    private fun read(file: DragFile): Given? {
        if (file.file.length() > MOST_BYTES) return null
        val bytes = file.file.readBytes()
        return Given(file.name, file.type, bytes.size, Base64.encodeToString(bytes, Base64.NO_WRAP))
    }

    private fun read(uri: Uri, most: Long): Given {
        // Lyra's own files are none of what another app may have a page read, but for a picture from another window of Lyra.
        if (uri.authority.orEmpty().substringAfterLast('@').startsWith(activity.packageName) && uri.authority != "${activity.packageName}.drags") throw FileNotFoundException()
        val files = activity.contentResolver
        val name = files.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        val bytes = checkNotNull(files.openInputStream(uri)).use { from ->
            val all = java.io.ByteArrayOutputStream()
            val part = ByteArray(1 shl 16)
            while (true) {
                val count = from.read(part)
                if (count < 0) break
                all.write(part, 0, count)
                if (all.size() > most) throw TooLarge()
            }
            all.toByteArray()
        }
        return Given(safeName(name), files.getType(uri) ?: "application/octet-stream", bytes.size, Base64.encodeToString(bytes, Base64.NO_WRAP))
    }

    private fun give(page: Tab, x: Float, y: Float, lift: Lift, files: List<Given>) {
        val view = page.takeIf { it.url != null }?.shownView
        // The start page and pages that did not load.
        if (view == null || page.problem != null) return instead(page, lift)
        val what = mapOf("text" to lift.text, "link" to lift.link, "picture" to lift.picture.takeUnless { it.startsWith("blob:") }.orEmpty())
        val all = files.withIndex().associate { (at, file) -> "f$at" to mapOf("name" to file.name, "type" to file.type, "data" to file.data) }
        val clean = what.mapValues { it.value.replace("\u0000", "") }
        call(view, "lyraSelect.drop(X, Y, W, F)", mapOf("X" to x.toDouble(), "Y" to y.toDouble(), "W" to clean, "F" to all)) {
            if (it == "none" && page === browser.selected) instead(page, lift)
        }
    }

    /** The page has no use for it at that place. A link opens there, as long as it comes from somewhere else. */
    private fun instead(page: Tab, lift: Lift) {
        // Put back where it was.
        if (lift.from === page) return
        if (lift.link.isNotEmpty() && lift.picture.isEmpty()) return browser.go(lift.link)
        if (lift.text.isNotEmpty() && page.url == null) return browser.go(browser.settings.search.url + Uri.encode(lift.text.replace(Regex("\\s+"), " ").trim().take(400)))
        tell(R.string.drop_nowhere)
    }

    private fun tell(what: Int) { browser.notice = Notice(activity.getString(what)) }

    private fun call(view: WebView, code: String, arguments: Map<String, Any> = emptyMap(), then: (String) -> Unit = {}) =
        view.callAsyncJavascriptFunction("return globalThis.lyraSelect ? $code : null;", arguments, WORLD) { json ->
            then(runCatching { JSONTokener(json).nextValue() as? String }.getOrNull().orEmpty())
        }

    init { worker.execute { if (!cleaned) { cleaned = true; folder.deleteRecursively() } } }

    private companion object { @Volatile var cleaned = false }
}

/** What follows the finger: the text on a card, or the picture as soon as it is there. Both are as large, since Android keeps the size. */
private class Shadow(view: View, private val lift: Lift?, private val picture: Bitmap?) : View.DragShadowBuilder(view) {
    private val dp = view.resources.displayMetrics.density
    private val isPicture = picture != null || lift?.picture?.isNotEmpty() == true
    private val width = (if (isPicture) 124 else 220) * dp
    private val height = (if (isPicture) 124 else 60) * dp

    override fun onProvideShadowMetrics(size: Point, touch: Point) {
        size.set(width.toInt(), height.toInt())
        // Above the finger, which would hide it.
        touch.set((width / 2).toInt(), (height * if (isPicture) .8f else .95f).toInt())
    }

    override fun onDrawShadow(canvas: Canvas) {
        val box = RectF(2 * dp, 2 * dp, width - 2 * dp, height - 2 * dp)
        val round = 14 * dp
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { color = 0xF026272B.toInt() }
        canvas.drawRoundRect(box, round, round, paint)
        if (picture != null) {
            canvas.save()
            canvas.clipPath(android.graphics.Path().apply { addRoundRect(box, round, round, android.graphics.Path.Direction.CW) })
            val scale = maxOf(box.width() / picture.width, box.height() / picture.height)
            canvas.translate(box.centerX() - picture.width * scale / 2, box.centerY() - picture.height * scale / 2)
            canvas.scale(scale, scale)
            canvas.drawBitmap(picture, 0f, 0f, paint)
            canvas.restore()
        } else {
            val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFF1F1F3.toInt(); textSize = 14 * dp }
            val words = when {
                lift == null -> ""
                lift.picture.isNotEmpty() -> lift.file?.name.orEmpty()
                lift.link.isNotEmpty() -> bareAddress(lift.link)
                else -> lift.text.trim().replace(Regex("\\s+"), " ").take(200)
            }
            val line = TextUtils.ellipsize(words, text, box.width() - 28 * dp, TextUtils.TruncateAt.END).toString()
            canvas.drawText(line, box.left + 14 * dp, box.centerY() - (text.ascent() + text.descent()) / 2, text)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp
        paint.color = 0x40FFFFFF
        canvas.drawRoundRect(box, round, round, paint)
    }
}

/** Hands the picture that is dragged to the app that it is dropped into. Android lets only that one read it. */
class DragFiles : ContentProvider() {
    override fun onCreate() = true
    private fun find(uri: Uri) = uri.lastPathSegment?.let(files::get)
    override fun getType(uri: Uri) = find(uri)?.type

    override fun query(uri: Uri, columns: Array<String>?, where: String?, arguments: Array<String>?, order: String?): Cursor? {
        val file = find(uri) ?: return null
        val names = (columns ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
        return MatrixCursor(names, 1).apply {
            addRow(names.map { when (it) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> if (file.isThere) file.file.length() else null
                else -> null
            } })
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = find(uri) ?: throw FileNotFoundException()
        if (mode != "r" || !file.await()) throw FileNotFoundException()
        return ParcelFileDescriptor.open(file.file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, where: String?, arguments: Array<String>?) = 0
    override fun delete(uri: Uri, where: String?, arguments: Array<String>?) = 0

    companion object {
        private val files = ConcurrentHashMap<String, DragFile>()

        internal fun offer(app: String, file: DragFile): Uri {
            val id = UUID.randomUUID().toString()
            files[id] = file
            return Uri.Builder().scheme("content").authority("$app.drags").appendPath(id).build()
        }

        internal fun forget(file: DragFile) { files.values.remove(file) }
    }
}
