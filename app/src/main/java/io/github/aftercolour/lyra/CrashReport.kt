package io.github.aftercolour.lyra

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What is known of the end of the last processes of pages, for a user to send to whoever can mend it. It has no
 * addresses of sites, and goes nowhere by itself.
 */
internal object CrashReport {
    /** Reads files and the log: not for the main thread. */
    fun collect(context: Context): String = buildString {
        appendLine("Lyra ${context.packageManager.getPackageInfo(context.packageName, 0).versionName}")
        appendLine("${Build.MANUFACTURER} ${Build.MODEL}, ${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}")
        appendLine("Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}), ${Build.DISPLAY}, " +
            "kernel ${System.getProperty("os.version")}")
        val ends = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 0)
            .filter { ":WPEWebProcess" in it.processName && it.reason !in EXPECTED }
            .filterNot { it.reason == ApplicationExitInfo.REASON_EXIT_SELF && it.status == 0 }.take(ENDS)
        appendLine()
        for (end in ends) {
            val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date(end.timestamp))
            val more = end.description?.takeUnless { it.isBlank() || hasAddress(it) }?.let { ", $it" }.orEmpty()
            appendLine("$time: reason ${end.reason}, status ${end.status}$more")
        }
        val log = runCatching { readLog() }.getOrDefault(emptyList())
        if (log.isNotEmpty()) {
            appendLine()
            log.forEach(::appendLine)
        }
    }

    private fun readLog(): List<String> {
        val process = ProcessBuilder("logcat", "-d", "-v", "tag", "-t", "5000").redirectErrorStream(true).start()
        return process.inputStream.bufferedReader().useLines { lines ->
            lines.filter { (it.startsWith("F/") || DRIVER.containsMatchIn(it) || REFUSED.containsMatchIn(it)) && !hasAddress(it) }
                .map { it.replace(PROCESS, "").take(LINE) }.distinct().toList().takeLast(LINES)
        }
    }

    private fun hasAddress(text: String) = "://" in text

    private val EXPECTED = setOf(ApplicationExitInfo.REASON_PACKAGE_UPDATED, ApplicationExitInfo.REASON_USER_REQUESTED,
        ApplicationExitInfo.REASON_USER_STOPPED)
    private val DRIVER = Regex("^[EW]/[^:]*(gralloc|mapper|egl|gles|mali|adreno|pvr|ged|linker)", RegexOption.IGNORE_CASE)
    private val REFUSED = Regex("Sandbox: cannot|FileBroker: refused /(dev|proc|sys|system|vendor|product|odm|mnt|data/(system|vendor))/")
    private val PROCESS = Regex("(web process|pid) \\d+")
    private const val ENDS = 3
    private const val LINE = 300
    private const val LINES = 100
}
