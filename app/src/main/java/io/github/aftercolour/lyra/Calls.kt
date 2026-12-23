package io.github.aftercolour.lyra

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.IBinder
import android.util.Log
import org.wpewebkit.wpeview.WPEPermissionRequest
import org.wpewebkit.wpeview.WebView

/** What a page takes of the user now. */
data class Capture(val camera: Boolean, val microphone: Boolean)

/** The calls that pages make with the camera and the microphone. Used on the main thread. */
class Calls(private val browser: Browser) {
    private val activity = browser.activity
    private val settings = browser.settings
    private val audio = activity.getSystemService(AudioManager::class.java)
    private var hasFocus = false

    // The music of other apps, and that of other pages, waits until the call is over.
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setOnAudioFocusChangeListener { if (it == AudioManager.AUDIOFOCUS_LOSS) hasFocus = false }.build()

    private val busy get() = browser.tabs.filter { it.capture != null }

    /** The choices of the user for what the page asks for: the camera, the microphone or both. */
    private fun choicesFor(resources: Array<String>) = listOfNotNull(
        settings.camera.takeIf { WPEPermissionRequest.RESOURCE_CAMERA in resources },
        settings.microphone.takeIf { WPEPermissionRequest.RESOURCE_MICROPHONE in resources })

    internal fun isFor(resources: Array<String>) = resources.isNotEmpty() && choicesFor(resources).size == resources.size

    internal fun titleFor(resources: Array<String>) = when {
        resources.size > 1 -> R.string.ask_camera_microphone
        WPEPermissionRequest.RESOURCE_CAMERA in resources -> R.string.ask_camera
        else -> R.string.ask_microphone
    }

    /** What the user chose for all of it together, or null if some of it has to be asked. */
    internal fun choice(resources: Array<String>, origin: String, isPrivate: Boolean): Boolean? {
        val choices = choicesFor(resources).map { it[origin, isPrivate] }
        return if (false in choices) false else if (null in choices) null else true
    }

    internal fun keep(resources: Array<String>, origin: String, isPrivate: Boolean, choice: Boolean) =
        choicesFor(resources).forEach { if (choice || it[origin, isPrivate] == null) it[origin, isPrivate] = choice }

    internal fun permissions(resources: Array<String>) = listOfNotNull(
        Manifest.permission.CAMERA.takeIf { WPEPermissionRequest.RESOURCE_CAMERA in resources },
        Manifest.permission.RECORD_AUDIO.takeIf { WPEPermissionRequest.RESOURCE_MICROPHONE in resources })

    /** Changes what the site of the panel may do, also for what it does right now. */
    fun choose(tab: Tab, choices: Settings.YesOrNo, origin: String, choice: Boolean?) {
        // A choice of a private tab hides the one below it.
        if (choice == null && tab.isPrivate) choices[origin, false] = null
        choices[origin, tab.isPrivate] = choice
        if (choice != true) for (it in busy) if (originOf(it.url.orEmpty()) == origin && it.isPrivate == tab.isPrivate) it.view?.page?.stopCapture()
    }

    /** The page began to use the camera or the microphone, or no longer does. */
    internal fun changed(tab: Tab, view: WebView) {
        val page = view.page
        // Without them, the user cannot see from outside of Lyra which site it is.
        if (tab.capture == null && page?.isCapturing == true) activity.askOnce(Manifest.permission.POST_NOTIFICATIONS)
        val hadCamera = tab.capture?.camera == true
        tab.capture = if (page?.isCapturing == true) Capture(page.isUsingCamera, page.isUsingMicrophone) else null
        // The one who talks does not touch the screen.
        view.keepScreenOn = tab.capture != null
        update()
        // Android gives a camera to one page at a time, and the pages would take it from each other.
        if (!hadCamera && tab.capture?.camera == true) CallService.takeCamera(tab)
    }

    internal fun leave(tab: Tab) {
        if (tab.capture == null) return
        tab.capture = null
        update()
    }

    private fun update() {
        val talks = busy.any { it.capture?.microphone == true }
        if (talks && !hasFocus) hasFocus = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (busy.isEmpty() && hasFocus) {
            audio.abandonAudioFocusRequest(focus)
            hasFocus = false
        }
        CallService.update(activity, this, busy)
    }

    internal fun stopAll() = busy.forEach { it.view?.page?.stopCapture() }

    /** The user tapped the notification. */
    internal fun open() { busy.firstOrNull()?.takeIf { it !== browser.selected }?.let(browser::select) }

    internal fun intent(): Intent = (browser.site?.intent(activity) ?: Intent(activity, MainActivity::class.java)).setAction(ACTION_OPEN)

    fun destroy() {
        if (hasFocus) audio.abandonAudioFocusRequest(focus)
        hasFocus = false
        CallService.update(activity, this, emptyList())
    }

    companion object { const val ACTION_OPEN = "io.github.aftercolour.lyra.CALL" }
}

/** Keeps a call going while Lyra is not on the screen, and shows which site has the camera or the microphone. */
class CallService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            calls.keys.toList().forEach { it.stopAll() }
            return START_NOT_STICKY
        }
        val note = note(this)
        // It was over before the service began, which has to be seen all the same.
        if (note == null) stopSelf()
        try {
            startForeground(ID, note ?: Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.notification).build(), types(this))
            running = note != null
        } catch (e: SecurityException) {
            Log.w("Lyra", "No service for calls: $e")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    companion object {
        private const val ID = 3
        private const val CHANNEL = "calls"
        private const val ACTION_STOP = "io.github.aftercolour.lyra.CALL_STOP"
        /** The tabs of each window that have a camera or the microphone. */
        private val calls = linkedMapOf<Calls, List<Tab>>()
        private var running = false

        fun update(context: Context, by: Calls, tabs: List<Tab>) {
            if (tabs.isEmpty()) calls.remove(by) ?: return else calls[by] = tabs
            if (calls.isEmpty()) {
                if (running) context.stopService(Intent(context, CallService::class.java))
                return
            }
            context.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.calls), NotificationManager.IMPORTANCE_LOW))
            // Also while it runs: the camera can join the microphone.
            try { context.startForegroundService(Intent(context, CallService::class.java)) }
            catch (e: IllegalStateException) { Log.w("Lyra", "No service for calls: $e") }
        }

        /** Ends the calls with the camera of all tabs but this one. */
        internal fun takeCamera(tab: Tab) = calls.values.flatten().filter { it !== tab && it.capture?.camera == true }
            .forEach { it.view?.page?.stopCapture() }

        /** Android wants only the types that it has allowed Lyra. */
        private fun types(context: Context): Int {
            fun has(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
            val all = (if (has(Manifest.permission.CAMERA)) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0) or
                (if (has(Manifest.permission.RECORD_AUDIO)) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
            val used = calls.values.flatten().mapNotNull { it.capture }
            val wanted = (if (used.any { it.camera }) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0) or
                (if (used.any { it.microphone }) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
            // Paused, both can go on later.
            return (wanted and all).takeIf { it != 0 } ?: all
        }

        private fun note(context: Context): Notification? {
            val (by, tabs) = calls.entries.lastOrNull() ?: return null
            val tab = tabs.last()
            val used = tab.capture ?: Capture(false, false)
            val text = context.getString(when {
                used.camera && used.microphone -> R.string.uses_camera_microphone
                used.camera -> R.string.uses_camera
                used.microphone -> R.string.uses_microphone
                else -> R.string.call_paused
            })
            // Nothing of a private page is told outside of it.
            val site = if (tab.isPrivate) context.getString(R.string.private_media) else siteOf(tab.url.orEmpty())
            val stop = PendingIntent.getService(context, 0, Intent(context, CallService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
            val open = PendingIntent.getActivity(context, 2, by.intent(), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            return Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.notification).setContentTitle(site).setContentText(text)
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_CALL)
                .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                .addAction(Notification.Action.Builder(null, context.getString(R.string.turn_off), stop).build()).build()
        }
    }
}
