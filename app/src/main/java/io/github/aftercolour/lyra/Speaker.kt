package io.github.aftercolour.lyra

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.wpewebkit.wpeview.WebView
import java.util.Locale

val SPEEDS = listOf(80, 100, 125, 150, 175, 200)

/** Reads the article of the reader view aloud, with the voices of Android. Used on the main thread. */
class Speaker(private val browser: Browser) {
    private val activity = browser.activity
    private val audio = activity.getSystemService(AudioManager::class.java)
    private var speech: TextToSpeech? = null
    private var ready = false
    /** The voice is for another language than that of the article. */
    private var stale = true
    private var view: WebView? = null
    private var blocks = emptyList<String>()
    private var language = ""
    private var at = 0
    /** Grows whenever something else is to be said, so that news of what was cut off is told apart. */
    private var turn = 0

    /** Its buttons are shown. */
    var isOpen by mutableStateOf(false)
        private set
    var isPlaying by mutableStateOf(false)
        private set

    private val voice = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    // Another app that plays something, or a call.
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setAudioAttributes(voice).setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener { if (it < 0) pause() }.build()

    /** Begins with the block [from], or with the first one that is on the screen. */
    fun start(reader: WebView, from: Int? = null) {
        if (isOpen && view === reader && from != null) {
            at = from
            return say()
        }
        reader.evaluateJavascript("window.__lyraBlocks ? window.__lyraBlocks() : ''") { answer ->
            val found = runCatching { JSONObject(JSONTokener(answer).nextValue().toString()) }.getOrNull() ?: return@evaluateJavascript
            if (reader !== browser.selected?.reader) return@evaluateJavascript
            blocks = found.getJSONArray("texts").let { list: JSONArray -> List(list.length()) { list.getString(it) } }
            if (blocks.isEmpty()) return@evaluateJavascript
            language = found.optString("lang")
            stale = true
            view = reader
            at = from ?: found.optInt("at")
            isOpen = true
            say()
        }
    }

    fun toggle() = if (isPlaying) pause() else say()

    fun skip(by: Int) {
        at = (at + by).coerceIn(blocks.indices)
        say()
    }

    fun nextSpeed() {
        val settings = browser.settings
        settings.speechSpeed = SPEEDS.firstOrNull { it > settings.speechSpeed } ?: SPEEDS[0]
        if (isPlaying) say()
    }

    fun pause() {
        if (!isPlaying) return
        turn++
        isPlaying = false
        speech?.stop()
        audio.abandonAudioFocusRequest(focus)
    }

    fun stop() {
        if (!isOpen) return
        pause()
        isOpen = false
        view?.evaluateJavascript("window.__lyraSay && window.__lyraSay(-1)", null)
        view = null
        blocks = emptyList()
    }

    fun destroy() {
        stop()
        speech?.shutdown()
        speech = null
        ready = false
    }

    private fun say() {
        isPlaying = true
        val engine = speech
        if (engine == null) {
            speech = TextToSpeech(activity) { status -> activity.runOnUiThread { if (speech != null) begun(status == TextToSpeech.SUCCESS) } }
            return
        }
        if (!ready || stale && !chooseVoice(engine)) return
        val mine = ++turn
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return pause()
        view?.evaluateJavascript("window.__lyraSay && window.__lyraSay($at)", null)
        engine.setSpeechRate(browser.settings.speechSpeed / 100f)
        val pieces = split(blocks[at], TextToSpeech.getMaxSpeechInputLength() - 1)
        engine.stop()
        pieces.forEachIndexed { i, text ->
            engine.speak(text, TextToSpeech.QUEUE_ADD, Bundle.EMPTY, if (i == pieces.lastIndex) "$mine end" else "$mine")
        }
    }

    private fun begun(works: Boolean) {
        val engine = speech ?: return
        if (!works) {
            browser.notice = Notice(activity.getString(R.string.no_speech))
            return destroy()
        }
        engine.setAudioAttributes(voice)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) {}
            override fun onDone(id: String) { if (id.endsWith(" end")) activity.runOnUiThread { next(id) } }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String) { activity.runOnUiThread { if (id.substringBefore(' ') == "$turn") pause() } }
        })
        ready = true
        if (isPlaying) say()
    }

    private fun chooseVoice(engine: TextToSpeech): Boolean {
        val wanted = language.takeIf(String::isNotEmpty)?.let(Locale::forLanguageTag) ?: Locale.getDefault()
        if (engine.setLanguage(wanted) < TextToSpeech.LANG_AVAILABLE) {
            browser.notice = Notice(activity.getString(R.string.no_voice, wanted.displayLanguage))
            stop()
            return false
        }
        // Some voices send the text to a server. One that does not is taken where there is one.
        if (engine.voice?.isNetworkConnectionRequired == true)
            engine.voices?.find { !it.isNetworkConnectionRequired && it.locale.language == wanted.language }?.let { engine.voice = it }
        stale = false
        return true
    }

    private fun next(id: String) {
        if (id.substringBefore(' ') != "$turn" || !isPlaying) return
        if (at + 1 >= blocks.size) return stop()
        at++
        say()
    }

    private fun split(text: String, most: Int): List<String> {
        val pieces = mutableListOf<String>()
        var rest = text
        while (rest.length > most) {
            val end = rest.lastIndexOfAny(charArrayOf('.', '!', '?', ';', ' '), most - 1).takeIf { it > 0 } ?: (most - 1)
            pieces += rest.substring(0, end + 1)
            rest = rest.substring(end + 1)
        }
        return pieces + rest
    }
}
