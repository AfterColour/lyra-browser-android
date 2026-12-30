package io.github.aftercolour.lyra

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import org.wpewebkit.wpeview.WPENotification
import org.wpewebkit.wpeview.WebContext
import java.util.UUID

private const val CHANNEL = "sites"
private const val MOST_OF_A_TAB = 10
private const val MOST_TEXT = 1000
private const val MOST_DATA = 16_384
private const val TIDY = "tidy"

/** The notifications of the sites that the user allowed them. They come from open pages, and from service workers, see [Push]. */
class SiteNotifications(private val app: LyraApp) {
    /** [live] is null once the page is gone. The tab stays a way back to it. */
    private class Shown(val tab: Tab, val origin: String, var live: WPENotification?)

    // By the tag that each has for Android, oldest first.
    private val shown = LinkedHashMap<String, Shown>()
    // Those of service workers, by the same, as WebKit told them. They outlive the process.
    private val ofWorkers by lazy {
        val all = LinkedHashMap<String, JSONObject>()
        for (it in manager.activeNotifications.sortedBy { it.postTime }) it.notification.extras.getString(OF_WORKER)?.let { json -> all[it.tag] = JSONObject(json) }
        all
    }
    /** How many of them there were. */
    var shownByWorkers = 0
        private set
    /** Takes the address that a service worker opens for the notification that the user tapped. */
    private var opener: ((String) -> Unit)? = null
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
        if (choice != true) {
            forget(origin)
            app.push.forget { originOf(it) == origin }
        }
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
        notify(key, origin, tab.url ?: origin, tab.site, notification.title, notification.body)
    }

    private fun notify(key: String, origin: String, url: String, site: SiteApp?, title: String, body: String, ofWorker: String? = null) {
        manager.createNotificationChannel(NotificationChannel(CHANNEL, app.getString(R.string.site_notifications), NotificationManager.IMPORTANCE_DEFAULT))
        val block = Notification.Action.Builder(null, app.getString(R.string.block_notifications), broadcast(ACTION_BLOCK, key, origin)).build()
        val more = Bundle().apply { if (ofWorker != null) putString(OF_WORKER, ofWorker) }
        manager.notify(key, 0, builder(key, origin, url, site, ofWorker).addExtras(more).setContentTitle(title).setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body)).setLargeIcon(app.store.iconFor(origin))
            .setDeleteIntent(broadcast(ACTION_DISMISS, key, origin, ofWorker)).addAction(block).build())
        // Android shows it in place of several ones of the site. It would make its own, which leads to no tab.
        manager.notify(origin, 0, builder(origin, origin, origin).setGroupSummary(true).build())
    }

    // ---- those of service workers

    internal fun show(notification: JSONObject) {
        val scope = notification.text("scope")
        val origin = originOf(scope) ?: return
        if (!areOn || choices[origin, false] != true) return
        shownByWorkers++
        // What the site keeps with it has to fit where Android keeps it.
        if (notification.text("data").length > MOST_DATA) notification.put("data", "")
        val tag = notification.text("tag")
        val key = ofWorkers.entries.find { tag.isNotEmpty() && it.value.text("scope") == scope && it.value.text("tag") == tag }?.key ?: notification.text("id")
        ofWorkers.remove(key)
        ofWorkers[key] = notification
        ofWorkers.filter { it.value.text("scope") == scope }.keys.toList().dropLast(MOST_OF_A_TAB).forEach(::cancel)
        notify(key, origin, scope, SiteApp.on(app, scope), notification.text("title").take(MOST_TEXT), notification.text("body").take(MOST_TEXT), notification.toString())
    }

    internal fun ofWorkers(origin: String) = JSONArray(ofWorkers.values.filter { originOf(it.text("scope")) == origin })

    internal fun closeOfWorker(id: String) { ofWorkers.entries.find { it.value.text("id") == id }?.let { cancel(it.key) } }

    /** Tells the service worker of the tap. [open] gets the address that it opens, or null if that is none after a moment. */
    internal fun clicked(notification: JSONObject, open: (String?) -> Unit) {
        ofWorkers.entries.removeAll { it.value.text("id") == notification.text("id") }
        tidy()
        // Nothing goes around the VPN.
        if (app.vpn.holds) return open(null)
        opener = open
        // A service worker may do both: say that it is done, and open a window right after.
        app.webContext.processNotificationEvent(notification.toString(), true) { handler.postDelayed({ if (opener === open) { opener = null; open(null) } }, 300) }
        handler.postDelayed({ open(null) }, 2500)
        handler.postDelayed({ if (opener === open) opener = null }, 10_000)
    }

    internal fun openWindow(url: String) {
        val open = opener ?: return
        if (originOf(url) == null) return
        opener = null
        open(url)
    }

    private fun builder(key: String, origin: String, url: String, site: SiteApp? = null, ofWorker: String? = null): Notification.Builder {
        val open = (site?.intent(app) ?: Intent(app, MainActivity::class.java).setData(Uri.parse(url))).setAction(ACTION_OPEN).setIdentifier(key).putExtra(OF_WORKER, ofWorker)
        return Notification.Builder(app, CHANNEL).setSmallIcon(R.drawable.notification)
            // Always there, so that no site can pass for another one or for the phone.
            .setSubText(siteOf(origin)).setGroup(origin).setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN)
            .setContentIntent(PendingIntent.getActivity(app, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true).setOnlyAlertOnce(true)
    }

    private fun broadcast(action: String, key: String, origin: String, ofWorker: String? = null) = PendingIntent.getBroadcast(app, 0,
        Intent(app, NotificationReceiver::class.java).setAction(action).setData(Uri.parse(origin)).setIdentifier(key).putExtra(OF_WORKER, ofWorker),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** The page took it back. */
    fun closed(notification: WPENotification) { shown.entries.find { it.value.live === notification }?.let { cancel(it.key) } }

    private fun cancel(key: String) {
        shown.remove(key)
        ofWorkers.remove(key)
        manager.cancel(key, 0)
        tidy()
    }

    /** Takes down what stands for several notifications once there are none. Android needs a moment to know. */
    private fun tidy() {
        handler.removeCallbacksAndMessages(TIDY)
        handler.postDelayed({
            val (groups, single) = manager.activeNotifications.filter { it.notification.channelId == CHANNEL }
                .partition { it.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0 }
            for (it in groups) if (single.none { one -> one.notification.group == it.tag }) manager.cancel(it.tag, it.id)
        }, TIDY, 500)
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
            ofWorkers.remove(intent.identifier)
            // Nobody would hear it without a process, which is not worth starting one.
            intent.getStringExtra(OF_WORKER)?.let { if (app.hasPages && !app.vpn.holds) app.webContext.processNotificationEvent(it, false) {} }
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
        ofWorkers.filter { originOf(it.value.text("scope")) == origin }.keys.forEach(::cancel)
        // Those of an earlier run.
        for (it in manager.activeNotifications)
            if (it.notification.channelId == CHANNEL && it.notification.group == origin) manager.cancel(it.tag, it.id)
    }

    /** The window goes, and its tabs with it. */
    fun leaveAll() = shown.clear()

    companion object {
        const val ACTION_OPEN = "io.github.aftercolour.lyra.SITE_NOTIFICATION"
        /** Holds what WebKit told of the notification of a service worker. */
        internal const val OF_WORKER = "io.github.aftercolour.lyra.OF_WORKER"
        private const val ACTION_BLOCK = "io.github.aftercolour.lyra.BLOCK_NOTIFICATIONS"
        private const val ACTION_DISMISS = "io.github.aftercolour.lyra.DISMISS_NOTIFICATION"
    }
}

/** Hears what the user does with a notification besides opening it. */
class NotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = (context.applicationContext as LyraApp).notifications.answered(intent)
}
