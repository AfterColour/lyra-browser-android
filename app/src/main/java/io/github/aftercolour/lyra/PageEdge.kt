package io.github.aftercolour.lyra

import android.graphics.Bitmap
import android.graphics.HardwareRenderer
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.media.ImageReader
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener
import org.wpewebkit.wpeview.WebView
import java.lang.ref.WeakReference
import kotlin.coroutines.resume

/** What the page has at its edges, where Lyra's bars and the line for gestures lie over it. */
class PageEdge {
    /** The page ends above the bar: it has something of its own at its lower edge, or it is scrolled to its end. */
    var lifted by mutableStateOf(false)
        private set
    /** The colors of the page at its upper and its lower edge. */
    var top by mutableStateOf<Color?>(null)
        private set
    var bottom by mutableStateOf<Color?>(null)
        private set
    /** The color that its right edge has for the most part. */
    var side by mutableStateOf<Color?>(null)
        private set
    /** The color of the part of the page that is behind a bar over its lower end. */
    var behind by mutableStateOf<Color?>(null)
        private set
    /** Where that part is, in pixels above the lower edge. */
    var barFrom = 0
    var barTo = 0
    /** The page as it is on the screen, for a bar that blurs it. Set again with each frame. */
    var picture by mutableStateOf<ImageBitmap?>(null, neverEqualPolicy())
        private set

    private val moves = Channel<Unit>(Channel.CONFLATED)
    private var movingUntil = 0L
    private var watched: WeakReference<WebView>? = null

    /** The page moves now, or is about to. */
    fun stir() {
        movingUntil = System.nanoTime() + 1_500_000_000
        moves.trySend(Unit)
    }

    /** Waits for the page to tell that its lower edge changed, again and again. Starts anew for each page: one that leaves gives no answer. */
    suspend fun watch(view: WebView) {
        if (watched?.get() !== view) lifted = false
        watched = WeakReference(view)
        while (true) {
            val answer = suspendCancellableCoroutine { next ->
                view.callAsyncJavascriptFunction(WATCH_EDGE, mapOf("lifted" to if (lifted) 1 else 0), "lyra-edge") {
                    if (next.isActive) next.resume(it)
                }
            }
            // Null when the page leaves.
            val now = runCatching { JSONTokener(answer).nextValue() as? Number }.getOrNull()
            if (now == null) delay(200) else lifted = now.toInt() == 1
            stir()
        }
    }

    /**
     * Has the page of [view] answer [watch] before it goes. The web process of a page ends only once all calls into it are
     * answered, and this one may wait for as long as the page is open.
     */
    fun leave(view: WebView) =
        view.callAsyncJavascriptFunction("if (globalThis.stopLooking) globalThis.stopLooking();", emptyMap<String, Any>(), "lyra-edge", null)

    /** The color at the end of the page, if that is the one that is looked at. */
    fun colorOf(view: WebView?): Int? = bottom?.takeIf { view != null && watched?.get() === view }?.toArgb()

    /** Keeps the colors, and the picture if it is [wanted], as the page moves. */
    suspend fun look(view: WebView, wanted: Boolean) {
        top = null
        bottom = null
        behind = null
        side = null
        picture = null
        // The page shows a few buffers in turn.
        val frames = LinkedHashMap<Long, Bitmap>()
        var shown = 0L
        // The page may show the same buffer again with another frame in it.
        var shownCount = 0L
        var colorsAt = 0L
        stir()
        while (true) {
            if (System.nanoTime() > movingUntil) withTimeoutOrNull(250) { moves.receive() }
            withFrameNanos {}
            val id = view.shownFrameId
            if (id == 0L) {
                delay(50)
                continue
            }
            val now = System.nanoTime()
            val count = view.shownFrameCount
            val isNew = id != shown || count != shownCount
            if (!isNew && now > movingUntil) continue
            if (isNew) {
                shown = id
                shownCount = count
                // Something moves in the page by itself.
                movingUntil = maxOf(movingUntil, now + 400_000_000)
                val known = frames.remove(id)
                val frame = known ?: view.shownFrame?.use { Bitmap.wrapHardwareBuffer(it, null) } ?: continue
                // Buffers of another size are not shown again.
                if (known == null) frames.values.removeAll { it.width != frame.width || it.height != frame.height }
                frames[id] = frame
                if (frames.size > 4) frames.remove(frames.keys.first())
                if (wanted) picture = frame.asImageBitmap()
            }
            if (now - colorsAt > 100_000_000) {
                colorsAt = now
                val frame = frames.getValue(shown)
                val colors = withContext(Dispatchers.Default) { runCatching { colorsOf(frame) }.getOrNull() }
                if (colors != null) {
                    top = colors[0]
                    bottom = colors[1]
                    behind = colors[2]
                    side = colors[3]
                }
                // Reading takes a while on a slow device, and the frame may have been painted no sooner than that.
                if (isNew) movingUntil = maxOf(movingUntil, System.nanoTime() + 150_000_000)
            } else if (!wanted) delay(50)
        }
    }

    // Kept, as it takes much longer to set up than to draw. (Bitmap.createBitmap(Picture) sets one up each time.)
    private val small by lazy {
        ImageReader.newInstance(COLUMNS, ROWS, PixelFormat.RGBA_8888, 2, HardwareBuffer.USAGE_CPU_READ_OFTEN or HardwareBuffer.USAGE_GPU_COLOR_OUTPUT)
    }
    private val node = RenderNode("edge").apply { setPosition(0, 0, COLUMNS, ROWS) }
    private val renderer by lazy {
        HardwareRenderer().apply {
            setSurface(small.surface)
            setContentRoot(node)
            start()
        }
    }

    /** The mean colors of the first rows, of the last ones, and of those behind the bar, and the color of the right edge. */
    @Synchronized
    private fun colorsOf(frame: Bitmap): List<Color>? {
        val w = frame.width
        val h = frame.height
        val canvas = node.beginRecording()
        val smooth = Paint(Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(frame, Rect(0, 0, w, 2), Rect(0, 0, COLUMNS, 1), smooth)
        canvas.drawBitmap(frame, Rect(0, h - 2, w, h), Rect(0, 1, COLUMNS, 2), smooth)
        val from = (h - barTo).coerceIn(0, h - 2)
        val to = (h - barFrom).coerceIn(from + 2, h)
        for (row in 0 until BAR_ROWS) {
            val y = from + (to - 2 - from) * row / (BAR_ROWS - 1)
            canvas.drawBitmap(frame, Rect(0, y, w, y + 2), Rect(0, 2 + row, COLUMNS, 3 + row), smooth)
        }
        for (i in 0 until COLUMNS) {
            val y = h * i / COLUMNS
            canvas.drawBitmap(frame, Rect(w - 8, y, w - 6, y + 2), Rect(i, ROWS - 1, i + 1, ROWS), smooth)
        }
        node.endRecording()
        renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        val pixels = small.acquireLatestImage()?.use { image ->
            val plane = image.planes[0]
            IntArray(COLUMNS * ROWS) {
                val at = it / COLUMNS * plane.rowStride + it % COLUMNS * plane.pixelStride
                fun part(i: Int) = plane.buffer.get(at + i).toInt() and 255
                255 shl 24 or (part(0) shl 16) or (part(1) shl 8) or part(2)
            }
        } ?: return null
        fun mean(row: Int, rows: Int = 1): Color {
            val count = COLUMNS * rows
            fun part(shift: Int) = (0 until count).sumOf { pixels[row * COLUMNS + it] shr shift and 255 } / count
            return Color(part(16), part(8), part(0))
        }
        val most = pixels.takeLast(COLUMNS).groupingBy { it }.eachCount().maxBy { it.value }.key
        return listOf(mean(0), mean(1), mean(2, BAR_ROWS), Color(most))
    }

    private companion object {
        const val COLUMNS = 16
        const val BAR_ROWS = 8
        const val ROWS = 2 + BAR_ROWS + 1
    }
}

// Ends once the page is not as "lifted" says. The distances differ, so that the change itself does not undo it.
private const val WATCH_EDGE = """
const look = () => {
  const page = document.scrollingElement || document.documentElement, w = innerWidth, h = innerHeight;
  if (page.scrollHeight - page.scrollTop - h < (lifted ? 420 : 160)) return 1;
  for (const y of [h - 4, h - 44]) for (const x of [w * .1, w * .5, w * .9])
    for (let e = document.elementFromPoint(x, y); e && e !== page && e !== document.body; e = e.parentElement || e.getRootNode().host) {
      const style = getComputedStyle(e);
      if (style.position === 'fixed' || (style.position === 'sticky' && style.bottom !== 'auto')) return 1;
    }
  return 0;
};
if (globalThis.stopLooking) globalThis.stopLooking();
return new Promise(done => {
  let timer = 0, every = 0;
  const end = result => {
    clearTimeout(timer); clearInterval(every);
    removeEventListener('scroll', later, true); removeEventListener('resize', later);
    done(result);
  };
  const check = () => {
    timer = 0;
    if (document.readyState === 'loading' || document.hidden) return;
    const now = look();
    if (now !== lifted) end(now);
  };
  const later = () => { if (!timer) timer = setTimeout(check, 100); };
  globalThis.stopLooking = () => end(null);
  addEventListener('scroll', later, true); addEventListener('resize', later);
  every = setInterval(check, 1500);
  check();
});"""
