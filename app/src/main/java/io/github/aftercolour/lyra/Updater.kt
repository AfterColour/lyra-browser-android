package io.github.aftercolour.lyra

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import org.wpewebkit.wpe.services.WebProcessService
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

private const val TAG = "LyraUpdate"
private const val CHECK_AFTER = 20 * 3_600_000L
private const val CHANNEL = "updates"
private const val ID = 2

/** [AVAILABLE] waits for the user to agree to the download, [READY] for the installation. */
enum class UpdateState { IDLE, CHECKING, CURRENT, AVAILABLE, DOWNLOADING, READY, INSTALLING, FAILED }

/**
 * Keeps Lyra new: reads once a day which version is the last one, downloads it, and installs it when the user says so.
 * Android takes an update only if it is signed with the key of the Lyra that is installed. Used on the main thread.
 */
class Updater(private val context: Context, private val settings: Settings) {
    private class Release(val code: Long, val version: String, val url: String, val size: Long, val sha256: String)

    private val dir = File(context.filesDir, "update")
    private val prefs = context.getSharedPreferences("update", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val installed = context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode
    private var release: Release? = null
    @Volatile private var session = -1
    private var wasAllowed = false
    // Written before an installation, which ends this process.
    private val isNew = prefs.getLong("replacing", Long.MAX_VALUE) < installed
    private var opened = false

    var state by mutableStateOf(UpdateState.IDLE)
        private set
    var percent by mutableIntStateOf(0)
        private set
    /** The newer version, once it is known. */
    val version: String get() = release?.version.orEmpty()
    /** Called when there is something for the user to do. */
    var onNews: () -> Unit = {}

    private fun file(release: Release) = File(dir, "${release.code}.apk")

    /** Looks for an update if it is time to. A download that was cut off goes on. */
    fun start() {
        if (!settings.autoUpdate || state != UpdateState.IDLE) return
        val sinceLast = System.currentTimeMillis() - prefs.getLong("checked", 0)
        if (sinceLast !in 0..CHECK_AFTER || dir.list()?.isNotEmpty() == true) check(byUser = false)
    }

    fun check(byUser: Boolean = true) {
        if (state == UpdateState.CHECKING || state == UpdateState.DOWNLOADING || state == UpdateState.INSTALLING) return
        state = UpdateState.CHECKING
        thread {
            val found = runCatching { latest() }.onFailure { Log.w(TAG, "check: $it") }
            main.post {
                val new = found.getOrNull()
                release = new
                state = when {
                    found.isFailure -> if (byUser) UpdateState.FAILED else UpdateState.IDLE
                    new == null -> UpdateState.CURRENT
                    else -> UpdateState.AVAILABLE
                }
                if (found.isSuccess) prefs.edit().putLong("checked", System.currentTimeMillis()).apply()
                val metered = context.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
                if (new == null) return@post
                if (byUser || (settings.autoUpdate && !metered) || file(new).exists()) download(byUser) else onNews()
            }
        }
    }

    /** The newer version for this phone, or null. Forgets the files of all others. */
    private fun latest(): Release? {
        val connection = open(BuildConfig.UPDATE_URL)
        val json = try {
            if (connection.responseCode != 200) throw IOException("answer ${connection.responseCode}")
            JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        } finally {
            connection.disconnect()
        }
        val code = json.getLong("versionCode")
        val apk = Build.SUPPORTED_ABIS.firstNotNullOfOrNull { json.getJSONObject("apks").optJSONObject(it) }
        val newer = if (code <= installed || apk == null) null
            else Release(code, json.getString("version"), apk.getString("url"), apk.getLong("size"), apk.getString("sha256"))
        dir.listFiles()?.forEach { if (newer == null || !it.name.startsWith("${newer.code}.")) it.delete() }
        return newer
    }

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        useCaches = false
        setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) Lyra")
    }

    fun download(byUser: Boolean = true) {
        val wanted = release ?: return
        if (state != UpdateState.AVAILABLE && state != UpdateState.FAILED) return
        percent = 0
        state = UpdateState.DOWNLOADING
        thread {
            val done = runCatching { fetch(wanted) }.onFailure { Log.w(TAG, "download: $it") }
            main.post {
                // The next start goes on with what has come so far.
                state = if (done.isSuccess) UpdateState.READY else if (byUser) UpdateState.FAILED else UpdateState.AVAILABLE
                if (done.isSuccess) onNews()
            }
        }
    }

    private fun fetch(release: Release) {
        val whole = file(release)
        if (whole.exists() && sha256(whole) == release.sha256) return
        whole.delete()
        dir.mkdirs()
        val part = File(dir, "${release.code}.part")
        if (part.length() > release.size) part.delete()
        if (part.length() < release.size) {
            val connection = open(release.url)
            try {
                if (part.length() > 0) connection.setRequestProperty("Range", "bytes=${part.length()}-")
                val code = connection.responseCode
                if (code != 200 && code != 206) throw IOException("answer $code")
                FileOutputStream(part, code == 206).use { out ->
                    var have = if (code == 206) part.length() else 0
                    val buffer = ByteArray(1 shl 16)
                    connection.inputStream.use { input ->
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            have += count
                            if (have > release.size) throw IOException("too long")
                            out.write(buffer, 0, count)
                            val now = (have * 100 / release.size).toInt()
                            if (now != percent) main.post { percent = now }
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
        }
        if (part.length() < release.size) throw IOException("cut off")
        if (sha256(part) != release.sha256) {
            part.delete()
            throw IOException("not the file that was released")
        }
        if (!part.renameTo(whole)) throw IOException("no place for the file")
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Hands the update to Android, which closes Lyra to replace it, and may ask the user first. */
    fun install() {
        val apk = release?.let(::file) ?: return
        if (state != UpdateState.READY) return
        state = UpdateState.INSTALLING
        wasAllowed = context.packageManager.canRequestPackageInstalls()
        thread {
            runCatching {
                val installer = context.packageManager.packageInstaller
                installer.mySessions.forEach { installer.abandonSession(it.sessionId) }
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(context.packageName)
                params.setSize(apk.length())
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                session = installer.createSession(params)
                installer.openSession(session).use { open ->
                    open.openWrite("lyra", 0, apk.length()).use { out ->
                        apk.inputStream().use { it.copyTo(out) }
                        open.fsync(out)
                    }
                    // Android adds the answer to the intent, so it cannot be an immutable one.
                    val answer = PendingIntent.getBroadcast(context, 0, Intent(context, UpdateReceiver::class.java),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
                    prefs.edit().putLong("replacing", installed).commit()
                    open.commit(answer.intentSender)
                }
            }.onFailure {
                Log.w(TAG, "install: $it")
                main.post { state = UpdateState.FAILED }
            }
        }
    }

    internal fun answered(intent: Intent) {
        // An attempt that was given up for a newer one answers as well.
        if (intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1) != session) return
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            @Suppress("DEPRECATION") val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
            context.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        prefs.edit().remove("replacing").apply()
        Log.w(TAG, "install: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
        // The user said no, or Android did: the file stays for another try.
        state = if (status == PackageInstaller.STATUS_FAILURE_ABORTED && release != null) UpdateState.READY else UpdateState.FAILED
        // Android gives up the installation in which the user allows Lyra to install.
        if (!wasAllowed && context.packageManager.canRequestPackageInstalls()) install()
    }

    /** Whether the intent is another one than that which the version before the update was started with. */
    fun isFirst(intent: Intent): Boolean {
        val link = intent.dataString
        val known = isNew && !opened && link != null && link == prefs.getString("link", null)
        prefs.edit().putString("link", link).apply()
        return !known
    }

    /** Whether this is the first start after an update, which closed the tabs and so brings them back. */
    fun wasReplaced(): Boolean {
        val first = isNew && !opened
        opened = true
        if (first) {
            prefs.edit().remove("replacing").apply()
            context.getSystemService(NotificationManager::class.java).cancel(ID)
        }
        return first
    }

    /** Runs in the new version, which Android does not always open by itself. */
    internal fun replaced() {
        dir.deleteRecursively()
        if (!isNew || opened) return
        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.updates), NotificationManager.IMPORTANCE_HIGH))
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        val open = PendingIntent.getActivity(context, 1, Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER), PendingIntent.FLAG_IMMUTABLE)
        notifications.notify(ID, Notification.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(context.getString(R.string.updated_to, version)).setContentText(context.getString(R.string.tap_to_open))
            .setContentIntent(open).setAutoCancel(true).build())
    }
}

/** Hears from Android how the installation goes, and that it is done. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updater = (context.applicationContext as LyraApp).updater
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return updater.answered(intent)
        updater.replaced()
        // The first page of the new version would wait for this.
        val result = goAsync()
        thread {
            try { WebProcessService.installAssets(context.applicationContext) } finally { result.finish() }
        }
    }
}
