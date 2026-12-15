package io.github.aftercolour.lyra

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.SystemClock
import android.util.Log

private const val CHANNEL = "downloads"
private const val ID = 1

/** Keeps Lyra running while it downloads, also in the background, and shows the progress in a notification. */
class DownloadService : Service() {
    private var shownAt = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.downloads), NotificationManager.IMPORTANCE_LOW))
        startForeground(ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        shown = this
        refresh()
        return START_NOT_STICKY
    }

    // Android lets such a service run for some hours a day. The downloads go on while Lyra is on the screen.
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    override fun onDestroy() {
        shown = null
        super.onDestroy()
    }

    private fun refresh() {
        if ((application as LyraApp).downloads.running.isEmpty()) {
            shown = null
            stopSelf()
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - shownAt < 1000) return
        shownAt = now
        getSystemService(NotificationManager::class.java).notify(ID, notification())
    }

    private fun notification(): Notification {
        val running = (application as LyraApp).downloads.running
        val first = running.firstOrNull()
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).setAction(ACTION_DOWNLOADS),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            // The names of private downloads stay in Lyra.
            .setContentTitle(if (running.size == 1 && !running[0].isPrivate) running[0].name else getString(R.string.downloads))
            .setProgress(1000, ((first?.progress ?: 0f) * 1000).toInt(), first?.progress == null)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).build()
    }

    companion object {
        const val ACTION_DOWNLOADS = "io.github.aftercolour.lyra.DOWNLOADS"
        private var shown: DownloadService? = null

        fun start(context: Context) {
            // Not allowed from the background: the download then runs as long as Android lets Lyra run.
            try { context.startForegroundService(Intent(context, DownloadService::class.java)) }
            catch (e: IllegalStateException) { Log.w("Lyra", "No download service: $e") }
        }

        fun update() { shown?.refresh() }
    }
}
