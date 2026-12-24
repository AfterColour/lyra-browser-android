package io.github.aftercolour.lyra

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Rect
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.util.Rational
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import org.wpewebkit.wpeview.WPEScriptMessage
import org.wpewebkit.wpeview.WPEUserScript
import org.wpewebkit.wpeview.WebPage
import org.wpewebkit.wpeview.WebView
import java.util.UUID

private const val HANDLER = "lyraMedia"
private const val WORLD = "lyraMedia"

val VIDEO_SPEEDS = listOf(.25f, .5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)

// Shorter ones are the sounds that a page makes, and not something to listen to.
private const val SHORT = 5.0
// How long the controls stay for what is paused.
private const val PATIENCE = 5 * 60_000L
// How far the buttons skip, in seconds.
private const val SKIP = 10

/** What a frame of a page plays, as media.js tells it. */
class Playing(json: JSONObject) {
    val isVideo = json.optBoolean("video")
    val isOn = json.optBoolean("playing")
    val hasSound = json.optBoolean("sound")
    /** Someone who is there right now, whom nobody can pause. */
    val isCall = json.optBoolean("call")
    val time = json.optDouble("time", 0.0)
    /** In seconds, or -1 for one without an end. */
    val duration = json.optDouble("duration", -1.0)
    val speed = json.optDouble("speed", 1.0).toFloat()
    val width = json.optInt("width")
    val height = json.optInt("height")
    /** How wide it is on the page, in its pixels, as far as it is not flat. */
    val size = json.optDouble("size", 0.0)
    val isFull = json.optBoolean("full")
    /** Its left, top, right and bottom in the page, whose own are 0 and 1. */
    val place = json.optJSONArray("at")?.let { at -> List(4) { at.optDouble(it, 0.0) } }
    val at = SystemClock.elapsedRealtime()

    val isLong get() = duration < 0 || duration >= SHORT
}

/**
 * The videos and sounds of the pages outside of them: in the small window over other apps, in the notification with its
 * buttons, and with the headset. Used on the main thread.
 */
class Media(private val browser: Browser) {
    private val activity = browser.activity
    private val audio = activity.getSystemService(AudioManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val source by lazy { activity.assets.open("media.js").bufferedReader().use { it.readText() } }
    internal val script by lazy { WPEUserScript(source, false, false, WORLD, emptyList(), emptyList()) }

    /** A frame of a page that plays something, or did. */
    private inner class Frame(val tab: Tab, val id: String) {
        var playing by mutableStateOf<Playing?>(null)
        private var waiting: WPEScriptMessage? = null
        private val words = JSONArray()

        fun waits(message: WPEScriptMessage) {
            waiting?.respond(null)
            waiting = message
            send()
        }

        fun tell(op: String, value: Any? = null) {
            words.put(JSONObject().put("op", op).put("value", value))
            send()
        }

        private fun send() {
            if (words.length() == 0) return
            waiting?.respond(words.toString()) ?: return
            waiting = null
            while (words.length() > 0) words.remove(0)
        }

        fun leave() {
            waiting?.respond(null)
            waiting = null
        }
    }

    private val frames = mutableStateMapOf<String, Frame>()
    /** The one with the notification: what played with sound last. */
    private var current: Frame? = null
    private var session: MediaSession? = null
    /** Another app took the sound for a moment, and gives it back. */
    private var resumes = false
    private var hasFocus = false

    private val canFloat = activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
    /** The page is in the small window over other apps, and shows its video only. */
    var floats by mutableStateOf(false)
        private set
    private var word: String? = null

    private fun frameOf(tab: Tab): Frame? = frames.values.filter { it.tab === tab && it.playing != null }
        .maxWithOrNull(compareBy({ it.playing?.isOn }, { it.playing?.hasSound }, { it.playing?.at }))

    /** What the page of the tab plays, or has paused. */
    fun of(tab: Tab): Playing? = frameOf(tab)?.playing

    // ---- what pages tell

    internal fun attach(tab: Tab, view: WebView) {
        view.page?.setScriptMessageHandler(HANDLER, listOf(WORLD)) { _, message -> receive(tab, message) }
    }

    /** The engine plays a sound that no frame has told of: players can hide from the script. */
    internal fun heard(tab: Tab, view: WebView) {
        if (of(tab)?.isOn == true) return
        view.page?.callAsyncJavascriptFunction("if (globalThis.lyraMedia) lyraMedia.look();", emptyMap<String, Any>(), WORLD) {}
    }

    private fun receive(from: Tab, message: WPEScriptMessage) {
        val json = runCatching { JSONObject(message.body) }.getOrNull() ?: return message.respond(null)
        val id = json.optString("id")
        // A window that a page opened shares its messages with it.
        val same = browser.tabs.filter { it.content === from.content }
        val tab = frames[id]?.tab ?: same.takeIf { it.size > 1 && json.optBoolean("top") }?.find { it.view?.url == json.optString("url") } ?: from
        when (json.optString("op")) {
            "state" -> {
                val frame = frames.getOrPut(id) { Frame(tab, id) }
                val before = frame.playing
                val now = Playing(json)
                frame.playing = now
                message.respond(null)
                changed(frame, before, now)
            }
            "wait" -> frames.getOrPut(id) { Frame(tab, id) }.waits(message)
            "mayFill" -> message.respond(if (floats && json.optString("word") == word) "yes" else "no")
            else -> {
                message.respond(null)
                frames[id]?.let(::drop)
            }
        }
    }

    private fun changed(frame: Frame, before: Playing?, now: Playing) {
        val counts = now.isOn && now.hasSound && now.isLong
        if (counts && (before == null || !before.isOn || !before.hasSound || frame !== current)) begin(frame)
        if (frame === current) {
            if (!now.isOn && !resumes) loseFocus()
            show()
        }
        if (floats && frame.tab === browser.selected && now.isOn && before?.isOn != true) fill()
    }

    private fun begin(frame: Frame) {
        // Two at once are of no use to anyone.
        frames.values.filter { it !== frame && it.playing?.let { other -> other.isOn && other.hasSound && other.isLong } == true }.forEach { it.tell("pause") }
        current = frame
        resumes = false
        if (!hasFocus) hasFocus = audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun drop(frame: Frame) {
        frame.leave()
        frames.remove(frame.id)
        if (frame !== current) return
        current = null
        loseFocus()
        // The next page may go on with the next one.
        handler.postDelayed({ if (current == null) hide() }, 2000)
    }

    /** The page of the tab is gone. */
    internal fun leave(tab: Tab) = frames.values.filter { it.tab === tab }.forEach(::drop)

    // ---- what the user wants

    fun toggle() { if (current?.playing?.isOn == true) pause() else play() }

    private fun play() {
        val frame = current ?: return
        frame.tell("play")
    }

    private fun pause() {
        resumes = false
        current?.tell("pause")
    }

    private fun skip(by: Int) { current?.tell("by", by) }

    fun setSpeed(tab: Tab, speed: Float) { frameOf(tab)?.tell("speed", speed) }

    fun chooseSpeed(tab: Tab) {
        val now = of(tab)?.speed ?: return
        browser.sheet = Sheet(activity.getString(R.string.video_speed), VIDEO_SPEEDS.indices.associate { it.toLong() to speedName(VIDEO_SPEEDS[it]) + if (VIDEO_SPEEDS[it] == now) "  ✓" else "" }) {
            setSpeed(tab, VIDEO_SPEEDS[it.toInt()])
        }
    }

    fun speedName(speed: Float): String =
        if (speed == 1f) activity.getString(R.string.normal_speed) else (if (speed % 1 == 0f) "${speed.toInt()}" else "$speed") + "×"

    // ---- the sound among that of other apps

    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
        .setOnAudioFocusChangeListener { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> {
                    hasFocus = false
                    pause()
                }
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (current?.playing?.isOn == true) {
                    pause()
                    resumes = true
                }
                AudioManager.AUDIOFOCUS_GAIN -> if (resumes) {
                    resumes = false
                    play()
                }
            }
        }.build()

    private fun loseFocus() {
        if (hasFocus) audio.abandonAudioFocusRequest(focus)
        hasFocus = false
    }

    /** The buttons of the small window, and the headset that is pulled out. */
    private val order = "$ORDER${++windows}."
    private val orders = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                order + "back" -> skip(-SKIP)
                order + "forward" -> skip(SKIP)
                order + "toggle" -> toggle()
                order + "end" -> {
                    pause()
                    hide()
                }
                AudioManager.ACTION_AUDIO_BECOMING_NOISY -> pause()
            }
        }
    }

    init {
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        for (name in listOf("back", "forward", "toggle", "end")) filter.addAction(order + name)
        ContextCompat.registerReceiver(activity, orders, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun order(name: String) = PendingIntent.getBroadcast(activity, 0, Intent(order + name).setPackage(activity.packageName),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    // ---- the notification

    private fun show() {
        val frame = current ?: return
        val playing = frame.playing ?: return
        val now = session ?: MediaSession(activity, "Lyra").also {
            session = it
            it.setCallback(callback, handler)
            it.isActive = true
        }
        // Nothing of a private page is told outside of it.
        val isPrivate = frame.tab.isPrivate
        val title = if (isPrivate) activity.getString(R.string.private_media) else frame.tab.title.ifBlank { siteOf(frame.tab.url.orEmpty()) }
        val site = if (isPrivate) null else siteOf(frame.tab.url.orEmpty())
        val picture = if (isPrivate) null else frame.tab.url?.let { browser.store.iconFor(it) }
        now.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).putString(MediaMetadata.METADATA_KEY_ARTIST, site)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, if (playing.duration < 0) -1 else (playing.duration * 1000).toLong())
            .apply { if (picture != null) putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, picture) }.build())
        val state = PlaybackState.Builder()
            .setState(if (playing.isOn) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, (playing.time * 1000).toLong(), if (playing.isOn) playing.speed else 0f, playing.at)
        var actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP
        if (playing.duration >= 0) {
            actions = actions or PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_REWIND or PlaybackState.ACTION_FAST_FORWARD
            state.addCustomAction("back", activity.getString(R.string.skip_back), R.drawable.media_back)
            state.addCustomAction("forward", activity.getString(R.string.skip_forward), R.drawable.media_forward)
        }
        now.setPlaybackState(state.setActions(actions).build())
        val open = PendingIntent.getActivity(activity, 1, (browser.site?.intent(activity) ?: Intent(activity, MainActivity::class.java)).setAction(ACTION_OPEN), PendingIntent.FLAG_IMMUTABLE)
        fun button(icon: Int, name: Int, order: String) = Notification.Action.Builder(Icon.createWithResource(activity, icon), activity.getString(name), order(order)).build()
        val style = Notification.MediaStyle().setMediaSession(now.sessionToken)
        val note = Notification.Builder(activity, CHANNEL).setSmallIcon(R.drawable.notification).setContentTitle(title).setContentText(site)
            .setContentIntent(open).setDeleteIntent(order("end")).setOngoing(playing.isOn).setOnlyAlertOnce(true).setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC).setStyle(style)
        if (picture != null) note.setLargeIcon(picture)
        if (playing.duration >= 0) note.addAction(button(R.drawable.media_back, R.string.skip_back, "back"))
        note.addAction(if (playing.isOn) button(R.drawable.media_pause, R.string.pause, "toggle") else button(R.drawable.media_play, R.string.play, "toggle"))
        if (playing.duration >= 0) note.addAction(button(R.drawable.media_forward, R.string.skip_forward, "forward"))
        style.setShowActionsInCompactView(*(if (playing.duration >= 0) intArrayOf(0, 1, 2) else intArrayOf(0)))
        MediaService.show(activity, note.build(), this, playing.isOn)
        handler.removeCallbacks(giveUp)
        if (!playing.isOn) handler.postDelayed(giveUp, PATIENCE)
    }

    private val giveUp = Runnable { if (current?.playing?.isOn != true) hide() }

    private fun hide() {
        handler.removeCallbacks(giveUp)
        MediaService.hide(activity, this)
        session?.release()
        session = null
        loseFocus()
    }

    private val callback = object : MediaSession.Callback() {
        override fun onPlay() = play()
        override fun onPause() = pause()
        override fun onStop() = pause()
        override fun onSeekTo(position: Long) { current?.tell("to", position / 1000.0) }
        override fun onRewind() = skip(-SKIP)
        override fun onFastForward() = skip(SKIP)
        override fun onCustomAction(action: String, extras: android.os.Bundle?) = skip(if (action == "back") -SKIP else SKIP)
    }

    /** The user tapped the notification. */
    internal fun open() { current?.tab?.takeIf { it in browser.tabs && it !== browser.selected }?.let(browser::select) }

    // ---- the small window over other apps

    /** Whether there is a video to take out of the page. */
    fun canFloat(tab: Tab) = canFloat && tab.reader == null && of(tab)?.isVideo == true

    /** Whether the video goes on in the small window as the user leaves Lyra. */
    private val goesOn: Boolean get() {
        val tab = browser.selected ?: return false
        val playing = of(tab) ?: return false
        // The small and the silent ones are ads and decorations as a rule.
        return browser.settings.videoOver && canFloat(tab) && playing.isOn && playing.isLong && (playing.isFull || (playing.hasSound || playing.isCall) && playing.size >= 200) &&
            !browser.overview && !browser.editing && browser.screen == null && browser.welcome == null
    }

    /** What the small window is like. Android has to know it before the user leaves. */
    internal fun params(): PictureInPictureParams? {
        if (!canFloat) return null
        val playing = browser.selected?.let(::of)
        val params = PictureInPictureParams.Builder().setAutoEnterEnabled(goesOn).setSeamlessResizeEnabled(true)
        if (playing == null || !playing.isVideo) return params.build()
        // Android allows no longer ones.
        val shape = (playing.width.toFloat() / playing.height.coerceAtLeast(1)).coerceIn(.42f, 2.38f)
        params.setAspectRatio(Rational((shape * 1000).toInt(), 1000))
        val view = browser.selected?.view
        val place = playing.place
        if (!floats && view != null && view.isShown && place != null) {
            val at = IntArray(2).also(view::getLocationInWindow)
            val wide = view.width * view.scaleX
            val high = view.height * view.scaleY
            val whole = Rect(at[0], at[1], at[0] + wide.toInt(), at[1] + high.toInt())
            val hint = Rect(at[0] + (place[0] * wide).toInt(), at[1] + (place[1] * high).toInt(), at[0] + (place[2] * wide).toInt(), at[1] + (place[3] * high).toInt())
            if (hint.intersect(whole) && hint.height() > 50) params.setSourceRectHint(hint)
        }
        fun action(icon: Int, name: Int, order: String) = activity.getString(name).let { RemoteAction(Icon.createWithResource(activity, icon), it, it, order(order)) }
        val toggle = if (playing.isOn) action(R.drawable.media_pause, R.string.pause, "toggle") else action(R.drawable.media_play, R.string.play, "toggle")
        params.setActions(if (playing.isCall) emptyList() else if (playing.duration < 0) listOf(toggle) else listOf(action(R.drawable.media_back, R.string.skip_back, "back"), toggle, action(R.drawable.media_forward, R.string.skip_forward, "forward")))
        return params.build()
    }

    /** Takes the video of the page into the small window now. */
    fun float() {
        val tab = browser.selected ?: return
        val frame = frameOf(tab) ?: return
        browser.menu = false
        // The buttons of the window are for this one, also if it is silent.
        current = frame
        if (frame.playing?.isOn == false) frame.tell("play")
        val entered = runCatching { activity.enterPictureInPictureMode(params() ?: return) }.getOrDefault(false)
        if (!entered) browser.notice = Notice(activity.getString(R.string.no_floating), R.string.settings, long = true) { activity.showFloatingSettings() }
    }

    private fun fill() {
        val frame = browser.selected?.let(::frameOf) ?: return
        word = UUID.randomUUID().toString()
        frame.tell("fill", word)
    }

    /** The window became small, or large again. If it was closed instead, the video ends with it. */
    internal fun floating(on: Boolean, closed: Boolean) {
        if (on == floats) return
        floats = on
        if (on) {
            browser.selected?.let(::frameOf)?.let { current = it }
            fill()
        } else {
            word = null
            for (frame in frames.values) if (frame.tab === browser.selected) frame.tell("unfill")
            if (closed && current?.playing?.isCall != true) pause()
        }
    }

    fun destroy() {
        frames.values.toList().forEach(::drop)
        handler.removeCallbacksAndMessages(null)
        hide()
        activity.unregisterReceiver(orders)
    }

    companion object {
        const val ACTION_OPEN = "io.github.aftercolour.lyra.MEDIA"
        private const val ORDER = "io.github.aftercolour.lyra.media."
        private var windows = 0
        internal const val CHANNEL = "media"
    }
}

/** Keeps Lyra running while a page plays something that can be heard, with the buttons of [Media] in a notification. */
class MediaService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val note = shown
        if (note == null) {
            // It was over before the service began, which has to be seen all the same.
            startForeground(ID, Notification.Builder(this, Media.CHANNEL).setSmallIcon(R.drawable.notification).build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            stopSelf()
        } else {
            startForeground(ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            running = true
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    companion object {
        private const val ID = 2
        private var shown: Notification? = null
        private var running = false
        /** Whose it is. Another window takes it over as it begins to play. */
        private var owner: Media? = null

        fun show(context: Context, note: Notification, by: Media, isOn: Boolean) {
            if (owner != null && owner !== by && !isOn) return
            owner = by
            val notes = context.getSystemService(NotificationManager::class.java)
            if (shown == null) notes.createNotificationChannel(NotificationChannel(Media.CHANNEL, context.getString(R.string.media), NotificationManager.IMPORTANCE_LOW))
            shown = note
            if (running) return notes.notify(ID, note)
            // Not allowed from the background: the page then plays as long as Android lets Lyra run.
            try { context.startForegroundService(Intent(context, MediaService::class.java)) }
            catch (e: IllegalStateException) { Log.w("Lyra", "No media service: $e") }
        }

        fun hide(context: Context, by: Media) {
            if (owner !== by) return
            owner = null
            shown = null
            if (running) context.stopService(Intent(context, MediaService::class.java))
        }
    }
}
