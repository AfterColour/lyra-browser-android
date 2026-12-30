package io.github.aftercolour.lyra

import android.content.pm.PackageManager
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import org.wpewebkit.wpeview.WebView
import java.io.File
import java.io.FileOutputStream
import kotlin.concurrent.thread

/** After the user has left the print dialog, the page cannot bring it back for so long. */
private const val REST = 5000L
/** A third of an inch or so, in thousandths of one. */
private const val USUAL_MARGIN = 400

/** Pages on paper, or as PDF files: Android's own dialog offers both. Used on the main thread. */
class Printing(private val browser: Browser) {
    private val activity = browser.activity
    private var isOpen = false
    private var closedAt = 0L

    val isPossible by lazy { activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PRINTING) }

    fun print(tab: Tab) {
        val view = tab.view ?: return
        if (isOpen || !isPossible) return
        val name = tab.title.ifBlank { siteOf(tab.url.orEmpty()) }.take(80)
        isOpen = true
        activity.expectAnswer()
        activity.getSystemService(PrintManager::class.java).print(name, PageForPrint(view, name), null)
    }

    /** The page wants to be printed. */
    fun asked(tab: Tab) {
        val isShown = tab === browser.selected && tab.reader == null && !browser.privateLock.hides
        if (isShown && SystemClock.elapsedRealtime() - closedAt > REST) print(tab)
    }

    private inner class PageForPrint(private val view: WebView, private val name: String) : PrintDocumentAdapter() {
        private val file = File(activity.cacheDir, "print.pdf")

        override fun onLayout(old: PrintAttributes?, new: PrintAttributes, cancel: CancellationSignal, callback: LayoutResultCallback, extras: Bundle?) {
            val size = new.mediaSize ?: PrintAttributes.MediaSize.ISO_A4
            val least = new.minMargins ?: PrintAttributes.Margins.NO_MARGINS
            fun margin(least: Int) = points(maxOf(least, USUAL_MARGIN))
            view.printToPdf(points(size.widthMils), points(size.heightMils), margin(least.topMils), margin(least.rightMils),
                margin(least.bottomMils), margin(least.leftMils)) { pdf ->
                when {
                    cancel.isCanceled -> callback.onLayoutCancelled()
                    pdf == null -> callback.onLayoutFailed(activity.getString(R.string.print_failed))
                    else -> thread {
                        val pages = runCatching {
                            file.writeBytes(pdf)
                            PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { it.pageCount }
                        }.getOrDefault(0)
                        activity.runOnUiThread {
                            when {
                                cancel.isCanceled -> callback.onLayoutCancelled()
                                pages == 0 -> callback.onLayoutFailed(activity.getString(R.string.print_failed))
                                else -> callback.onLayoutFinished(PrintDocumentInfo.Builder("$name.pdf")
                                    .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).setPageCount(pages).build(), true)
                            }
                        }
                    }
                }
            }
        }

        override fun onWrite(pages: Array<out PageRange>, target: ParcelFileDescriptor, cancel: CancellationSignal, callback: WriteResultCallback) {
            thread {
                val done = runCatching { FileOutputStream(target.fileDescriptor).use { out -> file.inputStream().use { it.copyTo(out) } } }.isSuccess
                activity.runOnUiThread {
                    when {
                        cancel.isCanceled -> callback.onWriteCancelled()
                        // Android takes what it needs of them.
                        done -> callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                        else -> callback.onWriteFailed(activity.getString(R.string.print_failed))
                    }
                }
            }
        }

        override fun onFinish() {
            file.delete()
            isOpen = false
            closedAt = SystemClock.elapsedRealtime()
        }
    }

    private fun points(mils: Int) = mils * 72 / 1000f
}
