package io.github.aftercolour.lyra

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.wpewebkit.wpeview.WPENotification
import org.wpewebkit.wpeview.WebContext
import java.util.UUID

private const val CHANNEL = "sites"
private const val MOST_OF_A_TAB = 10

/** The notifications of the sites that the user allowed them. They come from open pages only. */
class SiteNotifications(private val app: LyraApp) {
    /** [live] is null once the page is gone. The tab stays a way back to it. */
    private class Shown(val tab: Tab, val origin: String, var live: WPENotification?)

    // By the tag that each has for Android, oldest first.
    private val shown = LinkedHashMap<String, Shown>()
    private val choices get() = app.store.settings.notifications
    private val handler = Handler(Looper.getMainLooper())
    private val manager = app.getSystemService(NotificationManager::class.java)

    /** Whether Android lets Lyra show any. */
    val areOn: Boolean get() = manager.areNotificationsEnabled()

    /** Tells the engine what the user chose: pages ask it, rather than Lyra, whether they may. */
    fun apply(context: WebContext) {
        val all = choices.all(false).entries
        context.setNotificationPermissions(all.filter { it.value }.map { Uri.parse(it.key) }, all.filter { !it.value }.map { Uri.parse(it.key) })
    }

    /** Null has the site ask again. */
    fun choose(origin: String, choice: Boolean?) {
        choices[origin, false] = choice
        apply(app.webContext)
        if (choice != true) forget(origin)
    }

    fun show(tab: Tab, notification: WPENotification) {
        val origin = notification.origin.toString()
        val replaced = notification.replaced
        val old = shown.entries.find { replaced != null && it.value.live === replaced }?.key
        // A page that runs goes on showing them after the user blocked them.
        if (!areOn || choices[origin, tab.isPrivate] != true) {
            old?.let(::cancel)
            notification.close()
            return
        }
        val key = old ?: UUID.randomUUID().toString()
        shown.remove(key)
        shown[key] = Shown(tab, origin, notification)
        shown.entries.filter { it.value.tab === tab }.dropLast(MOST_OF_A_TAB).forEach {
            it.value.live?.close()
            cancel(it.key)
        }
        manager.createNotificationChannel(NotificationChannel(CHANNEL, app.getString(R.string.site_notifications), NotificationManager.IMPORTANCE_DEFAULT))
        val block = Notification.Action.Builder(null, app.getString(R.string.block_notifications), broadcast(ACTION_BLOCK, key, origin)).build()
        manager.notify(key, 0, builder(key, origin, tab.url ?: origin, tab.site)
            .setContentTitle(notification.title).setContentText(notification.body)
            .setStyle(Notification.BigTextStyle().bigText(notification.body)).setLargeIcon(app.store.iconFor(origin))
            .setDeleteIntent(broadcast(ACTION_DISMISS, key, origin)).addAction(block).build())
        // Android shows it in place of several ones of the site. It would make its own, which leads to no tab.
        manager.notify(origin, 0, builder(origin, origin, origin).setGroupSummary(true).build())
    }

    private fun builder(key: String, origin: String, url: String, site: SiteApp? = null): Notification.Builder {
        val open = (site?.intent(app) ?: Intent(app, MainActivity::class.java).setData(Uri.parse(url))).setAction(ACTION_OPEN).setIdentifier(key)
        return Notification.Builder(app, CHANNEL).setSmallIcon(R.drawable.notification)
            // Always there, so that no site can pass for another one or for the phone.
            .setSubText(siteOf(origin)).setGroup(origin).setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
            .setContentIntent(PendingIntent.getActivity(app, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true).setOnlyAlertOnce(true)
    }

    private fun broadcast(action: String, key: String, origin: String) = PendingIntent.getBroadcast(app, 0,
        Intent(app, NotificationReceiver::class.java).setAction(action).setData(Uri.parse(origin)).setIdentifier(key), PendingIntent.FLAG_IMMUTABLE)

    /** The page took it back. */
    fun closed(notification: WPENotification) { shown.entries.find { it.value.live === notification }?.let { cancel(it.key) } }

    private fun cancel(key: String) {
        shown.remove(key)
        manager.cancel(key, 0)
        tidy()
    }

    /** Takes down what stands for several notifications once there are none. Android needs a moment to know. */
    private fun tidy() {
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({
            val (groups, single) = manager.activeNotifications.filter { it.notification.channelId == CHANNEL }
                .partition { it.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0 }
            for (it in groups) if (single.none { one -> one.notification.group == it.tag }) manager.cancel(it.tag, it.id)
        }, 500)
    }

    /** The user tapped it. Gives the tab that it came from, if there is one, and what tells the page. */
    fun opened(key: String): Pair<Tab, () -> Unit>? {
        tidy()
        val several = shown.filter { it.value.origin == key }
        if (several.isNotEmpty()) {
            forget(key)
            return several.values.last().tab to {}
        }
        val it = shown.remove(key) ?: return null
        return it.tab to { it.live?.run { click(); close() }; Unit }
    }

    internal fun answered(intent: Intent) {
        if (intent.action == ACTION_BLOCK) choose(intent.dataString ?: return, false)
        else {
            shown.remove(intent.identifier)?.live?.close()
            tidy()
        }
    }

    /** The page of the tab goes, and its notifications stay as a way back. */
    fun leave(tab: Tab) = shown.values.forEach { if (it.tab === tab) it.live = null }

    /** The user closed the tab. */
    fun close(tab: Tab) = shown.filter { it.value.tab === tab }.keys.forEach(::cancel)

    private fun forget(origin: String) {
        shown.filter { it.value.origin == origin }.forEach { (key, it) ->
            it.live?.close()
            cancel(key)
        }
        // Those of an earlier run.
        for (it in manager.activeNotifications)
            if (it.notification.channelId == CHANNEL && it.notification.group == origin) manager.cancel(it.tag, it.id)
    }

    /** The window goes, and its tabs with it. */
    fun leaveAll() = shown.clear()

    companion object {
        const val ACTION_OPEN = "io.github.aftercolour.lyra.SITE_NOTIFICATION"
        private const val ACTION_BLOCK = "io.github.aftercolour.lyra.BLOCK_NOTIFICATIONS"
        private const val ACTION_DISMISS = "io.github.aftercolour.lyra.DISMISS_NOTIFICATION"
    }
}

/** Hears what the user does with a notification besides opening it. */
class NotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = (context.applicationContext as LyraApp).notifications.answered(intent)
}
