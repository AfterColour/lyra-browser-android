package io.github.aftercolour.lyra

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import android.util.AtomicFile
import android.webkit.MimeTypeMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import org.wpewebkit.wpeview.WPEDownload
import java.io.File
import java.util.concurrent.Executors

enum class DownloadState { RUNNING, DONE, FAILED, CANCELLED }

class Download(val name: String, val url: String, val type: String, val time: Long, val isPrivate: Boolean,
               state: DownloadState = DownloadState.RUNNING, received: Long = 0) {
    var state by mutableStateOf(state)
    var received by mutableLongStateOf(received)
    var total by mutableLongStateOf(-1)
    /** The file in the Downloads folder, once it is there. */
    var file: Uri? = null
    internal var task: WPEDownload? = null

    /** From 0 to 1, or null if the server did not tell the size. */
    val progress: Float? get() = if (total > 0) (received.toFloat() / total).coerceIn(0f, 1f) else null
}

private const val MAX_LISTED = 200

/** Saves files to the Downloads folder of the device and lists them. Used on the main thread. */
class Downloads(private val context: Context) {
    val items = mutableStateListOf<Download>() // newest first
    val running: List<Download> get() = items.filter { it.state == DownloadState.RUNNING }
    /** Called when a download came to its end. */
    var onEnd: (Download) -> Unit = {}

    private val listFile = AtomicFile(File(context.filesDir, "downloads.json"))
    // WebKit writes here, and Android's media store takes the whole file from here.
    private val parts = File(context.cacheDir, "downloads")
    private val worker = Executors.newSingleThreadExecutor()

    init {
        // What is left of downloads that Lyra did not live to finish.
        parts.deleteRecursively()
        runCatching {
            val list = JSONArray(String(listFile.readFully()))
            for (i in 0 until list.length()) list.getJSONObject(i).let {
                items += Download(it.getString("name"), it.getString("url"), it.getString("type"), it.getLong("time"), false,
                    DownloadState.valueOf(it.getString("state")), it.getLong("size")).apply {
                    file = it.optString("file").takeIf(String::isNotEmpty)?.let(Uri::parse)
                }
            }
        }
    }

    fun start(task: WPEDownload, isPrivate: Boolean): Download {
        val name = safeName(task.suggestedFileName)
        // The type that the name says: by any other, the media store would add an ending of its own to the name.
        val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
            ?: task.mimeType?.takeIf { '/' in it && '.' !in name } ?: "application/octet-stream"
        val item = Download(name, task.url.toString(), type, System.currentTimeMillis(), isPrivate)
        item.task = task
        item.total = task.contentLength
        items.add(0, item)
        val part = File(parts, "${item.time}-${items.size}").apply { mkdirs() }.resolve("file")
        task.start(part, object : WPEDownload.Listener {
            override fun onProgress(download: WPEDownload, received: Long, total: Long) {
                item.received = received
                item.total = total
                DownloadService.update()
            }

            override fun onFinished(download: WPEDownload) {
                item.received = part.length()
                worker.execute {
                    val saved = runCatching { publish(part, name, type) }.getOrNull()
                    part.parentFile?.deleteRecursively()
                    context.mainExecutor.execute {
                        item.file = saved
                        end(item, if (saved != null) DownloadState.DONE else DownloadState.FAILED)
                    }
                }
            }

            override fun onFailed(download: WPEDownload, errorCode: Int, description: String) {
                worker.execute { part.parentFile?.deleteRecursively() }
                end(item, if (errorCode == WPEDownload.ERROR_CANCELLED) DownloadState.CANCELLED else DownloadState.FAILED)
            }
        })
        if (item.state == DownloadState.RUNNING) DownloadService.start(context)
        return item
    }

    private fun end(item: Download, state: DownloadState) {
        item.task = null
        item.state = state
        save()
        DownloadService.update()
        onEnd(item)
    }

    private fun publish(part: File, name: String, type: String): Uri {
        val files = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, type)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = checkNotNull(files.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
        try {
            checkNotNull(files.openOutputStream(uri)).use { out -> part.inputStream().use { it.copyTo(out, 1 shl 18) } }
            files.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Exception) {
            files.delete(uri, null, null)
            throw e
        }
    }

    fun cancel(item: Download) { item.task?.cancel() }

    /** Takes the download off the list; its file stays. */
    fun forget(item: Download) { items.remove(item); save() }

    fun forgetAll() { items.removeAll { it.state != DownloadState.RUNNING }; save() }

    fun forgetPrivate() { items.removeAll { it.isPrivate && it.state != DownloadState.RUNNING } }

    fun delete(item: Download) {
        item.file?.let { runCatching { context.contentResolver.delete(it, null, null) } }
        forget(item)
    }

    /** Opens the file in the app for its type, or shows Android's list of downloads. */
    fun open(item: Download) {
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(item.file ?: return, item.type)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        // Only the Files app may install apps, so they are opened from there.
        val isApp = item.type == "application/vnd.android.package-archive"
        try {
            if (isApp) throw ActivityNotFoundException()
            context.startActivity(view)
        } catch (_: Exception) {
            runCatching {
                context.startActivity(Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    private fun save() {
        val list = JSONArray()
        items.filter { !it.isPrivate && it.state != DownloadState.RUNNING }.take(MAX_LISTED).forEach {
            list.put(JSONObject().put("name", it.name).put("url", it.url).put("type", it.type).put("time", it.time)
                .put("state", it.state.name).put("size", it.received).put("file", it.file?.toString().orEmpty()))
        }
        val bytes = list.toString().toByteArray()
        worker.execute {
            val out = listFile.startWrite()
            try { out.write(bytes); listFile.finishWrite(out) } catch (e: java.io.IOException) { listFile.failWrite(out) }
        }
    }
}

/** The name that the server gave without what could lead out of the folder, hide the file or disguise its ending. */
fun safeName(suggested: String?): String {
    val name = suggested.orEmpty().substringAfterLast('/').substringAfterLast('\\')
        .filterNot { it.isISOControl() || it in "<>:\"|?*" || it in '‎'..'‏' || it in '‪'..'‮' || it in '⁦'..'⁩' }
        .trim().trimStart('.')
    if (name.isEmpty()) return "download"
    val ending = name.substringAfterLast('.', "").take(16)
    return if (name.length <= 120) name else name.take(100).trim() + if (ending.isEmpty()) "" else ".$ending"
}
