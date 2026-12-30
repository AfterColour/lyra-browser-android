package io.github.aftercolour.lyra

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.util.AtomicFile
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.wpewebkit.wpeview.WebContext
import org.wpewebkit.wpeview.WebPage
import java.io.File
import java.util.UUID

private const val TAG = "LyraPush"
private const val GOOGLE = "com.google.android.gms"
/** How Google calls subscriptions of web sites. */
private const val KIND = "wp:"
private const val JOB = 71
private const val PATIENCE = 20_000L
/** How long a service worker may take over a message. */
private const val LONGEST = 30_000L
private const val DAY = 24 * 60 * 60 * 1000L
private const val MOST_WAITING = 50
/** How often in a row a site may get a message without showing it to the user, as in Safari. */
private const val MOST_SILENT = 3

/**
 * Web Push: messages that sites send to their service workers, also while Lyra is closed.
 *
 * Google Play services, which holds one connection for all apps, brings them. It sees neither what they say, since each is
 * encrypted for a key that stays here, nor which site it is, beyond the site's public key. Phones without it have no push.
 */
class Push(private val app: LyraApp) {
    /** One of a service worker. [id] is the name that Google knows it by, and [keys] and [auth] are what messages are encrypted for. */
    private class Subscription(val id: String, val scope: String, val serverKey: String, val endpoint: String, val keys: ByteArray, val auth: ByteArray, var silent: Int) {
        val answer get() = JSONObject().put("endpoint", endpoint).put("applicationServerKey", serverKey).put("p256dh", url64(keys.copyOf(65))).put("auth", url64(auth))
        val json get() = JSONObject().put("id", id).put("scope", scope).put("serverKey", serverKey).put("endpoint", endpoint).put("keys", url64(keys)).put("auth", url64(auth)).put("silent", silent)
    }

    private class Received(val scope: String, val time: Long, val data: ByteArray?)

    private val handler = Handler(Looper.getMainLooper())
    private val file = AtomicFile(File(app.noBackupFilesDir, "push.json"))
    private val subscriptions = mutableListOf<Subscription>()
    private val waiting = ArrayDeque<Received>()
    private var isBusy = false
    private val ended = mutableListOf<() -> Unit>()
    private val settings get() = app.store.settings

    init {
        runCatching {
            val json = JSONObject(file.readFully().decodeToString())
            for (it in json.getJSONArray("subscriptions").objects()) subscriptions += Subscription(it.getString("id"), it.getString("scope"), it.getString("serverKey"), it.getString("endpoint"),
                bytes(it.getString("keys")), bytes(it.getString("auth")), it.optInt("silent"))
            for (it in json.getJSONArray("waiting").objects()) waiting += Received(it.getString("scope"), it.getLong("time"), if (it.has("data")) bytes(it.getString("data")) else null)
        }
        app.vpn.onChange += { if (waiting.isNotEmpty() && !app.vpn.holds) schedule() }
    }

    private fun save() {
        val json = JSONObject().put("subscriptions", JSONArray(subscriptions.map { it.json }))
            .put("waiting", JSONArray(waiting.map { JSONObject().put("scope", it.scope).put("time", it.time).apply { if (it.data != null) put("data", url64(it.data)) } }))
        runCatching { file.startWrite().let { it.write(json.toString().toByteArray()); file.finishWrite(it) } }.onFailure { Log.w(TAG, "Could not be saved", it) }
    }

    val isPossible: Boolean get() = runCatching { app.packageManager.getApplicationInfo(GOOGLE, 0).enabled }.getOrDefault(false)

    // ---- what the engine asks

    fun serve(context: WebContext) = context.setPushService { operation, details, request ->
        val m = JSONObject(details)
        val scope = m.text("scope")
        fun answer(json: Any?) = context.completePushRequest(request, json?.toString())
        when (operation) {
            "subscribe" -> subscribe(scope, m.text("applicationServerKey"), ::answer)
            "subscription" -> answer(subscriptions.find { it.scope == scope }?.answer)
            "unsubscribe" -> answer(subscriptions.find { it.scope == scope }?.let(::end) != null)
            "notifications" -> answer(app.notifications.ofWorkers(m.text("origin")))
            "show" -> app.notifications.show(m)
            "close" -> app.notifications.closeOfWorker(m.text("id"))
            "open" -> app.notifications.openWindow(m.text("url"))
            else -> if (request != 0L) answer(null)
        }
    }

    private fun subscribe(scope: String, serverKey: String, answer: (JSONObject?) -> Unit) {
        val origin = originOf(scope).orEmpty()
        if (settings.notifications[origin, false] != true || !app.notifications.areOn)
            return answer(JSONObject().put("denied", true).put("error", "Registration failed - permission denied"))
        if (!settings.pushWhenClosed || !isPossible) return answer(JSONObject().put("error", "Registration failed - push service not available"))
        val own = subscriptions.find { it.scope == scope }
        if (own?.serverKey == serverKey) return answer(own.answer)
        val id = "${UUID.randomUUID()}"
        ask(id, serverKey) { token ->
            if (token == null) return@ask answer(null)
            subscriptions.filter { it.scope == scope }.forEach(::end)
            val subscription = Subscription(id, scope, serverKey, "https://fcm.googleapis.com/fcm/send/$token", syncNewKeyPair(), syncRandom(16), 0)
            subscriptions += subscription
            save()
            answer(subscription.answer)
        }
    }

    // ---- Google Play services

    /**
     * Has Google make the address of a subscription, or end it, as Firebase does for apps. A site has its key in place of the
     * number of a sender. [then] gets the token that the address ends with, or null.
     */
    private fun ask(id: String, serverKey: String, ends: Boolean = false, then: (String?) -> Unit) {
        var connection: ServiceConnection? = null
        var isDone = false
        val done = { token: String? ->
            if (!isDone) {
                isDone = true
                connection?.let { runCatching { app.unbindService(it) } }
                then(token)
            }
        }
        val ears = Messenger(Handler(Looper.getMainLooper()) { message ->
            val answer = message.data.getBundle("data")
            // The words of the request come back before the token.
            val token = answer?.getString("registration_id")?.substringAfterLast("|:")?.takeIf { it.isNotEmpty() }
            if (token == null) Log.i(TAG, "Google Play services answered: ${answer?.getString("error")}")
            done(token)
            true
        })
        connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) {
                // Tells Google which app asks, and does nothing otherwise.
                val sign = PendingIntent.getBroadcast(app, 0, Intent().setPackage("com.google.example.invalidpackage"), PendingIntent.FLAG_IMMUTABLE)
                val request = Bundle().apply {
                    putParcelable("app", sign)
                    putString("scope", "GCM")
                    putString("sender", serverKey)
                    putString("subscription", serverKey)
                    putString("X-subscription", serverKey)
                    putString("subtype", KIND + id)
                    putString("X-subtype", KIND + id)
                    putString("kid", "|ID|1|")
                    if (ends) {
                        putString("delete", "1")
                        putString("X-delete", "1")
                    }
                }
                val message = Message.obtain().apply {
                    what = 1
                    arg1 = 1
                    replyTo = ears
                    data = Bundle().apply {
                        putBoolean("oneWay", false)
                        putString("pkg", app.packageName)
                        putBundle("data", request)
                    }
                }
                runCatching { Messenger(service).send(message) }.onFailure { done(null) }
            }

            override fun onServiceDisconnected(name: ComponentName) = done(null)
        }
        val service = Intent("com.google.android.c2dm.intent.REGISTER").setPackage(GOOGLE)
        if (!runCatching { app.bindService(service, connection, Context.BIND_AUTO_CREATE) }.getOrDefault(false)) return done(null)
        handler.postDelayed({ done(null) }, PATIENCE)
    }

    private fun end(subscription: Subscription) {
        subscriptions -= subscription
        waiting.removeAll { it.scope == subscription.scope }
        save()
        ask(subscription.id, subscription.serverKey, true) {}
    }

    /** The sites whose scopes match have no push any more. */
    fun forget(isMeant: (scope: String) -> Boolean) = subscriptions.filter { isMeant(it.scope) }.forEach(::end)

    // ---- messages

    internal fun received(intent: Intent) {
        val id = intent.getStringExtra("subtype")?.removePrefix(KIND) ?: return
        val subscription = subscriptions.find { it.id == id } ?: return
        val data = intent.getByteArrayExtra("rawData")
        val plain = data?.let { pushOpen(subscription.keys, subscription.auth, it, intent.getStringExtra("encryption"), intent.getStringExtra("crypto-key")) }
        if (data != null && plain == null) return Unit.also { Log.w(TAG, "A message could not be decrypted") }
        waiting += Received(subscription.scope, System.currentTimeMillis(), plain)
        while (waiting.size > MOST_WAITING) waiting.removeFirst()
        save()
        schedule()
    }

    /** Android gives an app that has no window its time for a job. */
    private fun schedule() {
        // It would end the one that runs, which takes them all.
        if (isBusy) return
        app.getSystemService(JobScheduler::class.java).schedule(JobInfo.Builder(JOB, ComponentName(app, PushJob::class.java)).setExpedited(true).build())
    }

    /** Gives the messages to the service workers, one after the other. */
    internal fun deliver(then: () -> Unit) {
        // Nothing goes around the VPN: they wait until Lyra is open and has it.
        if (waiting.isEmpty() || app.vpn.holds) return then()
        ended += then
        if (isBusy) return
        isBusy = true
        val context = app.webContext
        // The service workers have their settings from a page.
        val page = if (app.hasPages) null else WebPage(context).also {
            it.settings.fingerprintingProtectionEnabled = settings.hideFromTrackers
            if (settings.hideFromTrackers) it.settings.userAgentString = plainAgent(it.settings.userAgentString)
        }
        fun next() {
            val message = if (app.vpn.holds) null else waiting.removeFirstOrNull()
            if (message == null) {
                save()
                isBusy = false
                page?.destroy()
                ended.toList().also { ended.clear() }.forEach { it() }
                return
            }
            if (System.currentTimeMillis() - message.time > DAY) return next()
            val before = app.notifications.shownByWorkers
            var isDone = false
            val done = { isLate: Boolean ->
                if (!isDone) {
                    isDone = true
                    if (!isLate) judge(message.scope, app.notifications.shownByWorkers != before)
                    next()
                }
            }
            handler.postDelayed({ done(true) }, LONGEST)
            context.processPushMessage(message.scope, message.data) { done(false) }
        }
        next()
    }

    /** Sites have promised to show each message, as a site could follow the user with silent ones. */
    private fun judge(scope: String, shown: Boolean) {
        val subscription = subscriptions.find { it.scope == scope } ?: return
        subscription.silent = if (shown || app.isInSight(scope)) 0 else subscription.silent + 1
        if (subscription.silent >= MOST_SILENT) {
            Log.i(TAG, "A site showed nothing of $MOST_SILENT messages, and gets no more")
            end(subscription)
        }
    }
}

private fun url64(data: ByteArray) = Base64.encodeToString(data, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
private fun bytes(text: String): ByteArray = Base64.decode(text, Base64.URL_SAFE)

/** Hears Google Play services. No other app may send these. */
class PushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = (context.applicationContext as LyraApp).push.received(intent)
}

class PushJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        (application as LyraApp).push.deliver { jobFinished(params, false) }
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}
