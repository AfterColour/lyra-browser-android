package io.github.aftercolour.lyra

import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.wpewebkit.wpeview.WebView
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import java.util.Locale
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

const val TRANSLATE_GOOGLE = 0
const val TRANSLATE_DEEPL = 1

/** A language to translate into, with its name at DeepL if that is another one, and the scripts it is written in. */
class Language(val tag: String, private val deepL: String? = null, val scripts: String = "Latin") {
    val forDeepL get() = deepL ?: tag.uppercase()
    val code get() = tag.substringBefore('-')
    /** In the language of the interface. */
    val name: String get() = Locale.getDefault().let { own -> Locale.forLanguageTag(code).getDisplayLanguage(own).replaceFirstChar { it.titlecase(own) } }
}

val LANGUAGES = listOf(
    Language("en", "EN-US"), Language("ru", scripts = "Cyrillic"), Language("uk", scripts = "Cyrillic"), Language("de"), Language("fr"),
    Language("es"), Language("it"), Language("pt", "PT-BR"), Language("pl"), Language("nl"), Language("tr"), Language("cs"), Language("sv"),
    Language("da"), Language("fi"), Language("hu"), Language("ro"), Language("id"), Language("bg", scripts = "Cyrillic"),
    Language("el", scripts = "Greek"), Language("ar", scripts = "Arabic"), Language("ja", scripts = "Hiragana Katakana Han"),
    Language("zh-CN", "ZH", "Han"), Language("ko", scripts = "Hangul"))

// The languages that sites name for these scripts; all the others are taken for Latin ones.
private val SCRIPTS = mapOf("Cyrillic" to setOf("ru", "uk", "bg", "be", "sr", "mk", "kk", "ky", "mn", "tg"), "Greek" to setOf("el"),
    "Arabic" to setOf("ar", "fa", "ur", "ps"), "Han" to setOf("ja", "zh"), "Hangul" to setOf("ko"))

private fun scriptOf(language: String) = SCRIPTS.entries.find { language in it.value }?.key ?: "Latin"

private const val WORLD = "lyra-translate"
private const val TAG = "LyraTranslator"

// How much one request may hold.
private const val MOST_TEXTS = 60
private const val MOST_LETTERS = 3000
private const val LONGEST = 4000

/** Translates pages in place, with the service that the user chose, and only when the user wants it. Used on the main thread. */
class Translator(private val browser: Browser) {
    private val settings = browser.settings
    private val main = Handler(Looper.getMainLooper())
    private val network = Executors.newFixedThreadPool(3)
    private val script by lazy { browser.activity.assets.open("translate.js").bufferedReader().use { it.readText() } }
    private val key = Secret("lyra.translate")
    private var nextId = 1

    /** The translation of one page. */
    internal class Work(val id: Int, val language: Language, val byDeepL: Boolean) {
        /** The user, a new page or a mistake put an end to it. */
        @Volatile var isOver = false
    }

    val language: Language get() = LANGUAGES.find { it.tag == settings.translateTo }
        ?: LANGUAGES.find { it.code == Locale.getDefault().language } ?: LANGUAGES[0]

    val hasKey: Boolean get() = settings.deepLKey.isNotEmpty()

    private fun run(view: WebView, work: String, id: Int, argument: Any = "", done: (String) -> Unit = {}) {
        view.page?.callAsyncJavascriptFunction(script, mapOf("WORK" to work, "ID" to id, "ARG" to argument), WORLD) { done(it) }
    }

    /** Finds out whether the page of [tab] is in another language, and translates it if the pages before it were. */
    internal fun check(tab: Tab) {
        val view = tab.view ?: return
        val url = tab.url ?: return
        if (tab.translation != null || !url.startsWith("http")) return
        val into = language
        run(view, "probe", 0, into.scripts) { answer ->
            if (tab.view !== view || tab.url != url || tab.translation != null) return@run
            val found = runCatching { JSONObject(answer) }.getOrNull() ?: return@run
            val id = found.optInt("id")
            // The page that was to take its place did not come.
            if (id != 0) return@run go(tab, view, Work(id, into, settings.translator == TRANSLATE_DEEPL))
            tab.isForeign = isForeign(found, into)
            if (tab.isForeign && tab.translates) begin(tab)
        }
    }

    private fun isForeign(page: JSONObject, into: Language): Boolean {
        val all = page.optInt("all")
        if (all < 80) return false
        if (page.optInt("mine") * 2 < all) return true
        // Many sites name a language that they are not in, which shows where that one has another script.
        val named = page.optString("lang").lowercase().split('-', '_')[0]
        if (named.isEmpty()) return into.scripts == "Latin"
        return named != into.code && scriptOf(named) == scriptOf(into.code)
    }

    /** Translates the page, or shows it as it was. */
    fun toggle(tab: Tab) {
        if (tab.translation != null) return showOriginal(tab)
        val activity = browser.activity
        if (settings.translator == TRANSLATE_DEEPL && !hasKey) return askKey { toggle(tab) }
        if (settings.translateKnown) return translate(tab)
        val service = activity.getString(if (settings.translator == TRANSLATE_DEEPL) R.string.deepl else R.string.google)
        browser.form = Form(activity.getString(R.string.translate_page), emptyList(), R.string.translate, text = activity.getString(R.string.translate_about, service)) {
            settings.translateKnown = true
            translate(tab)
            true
        }
    }

    private fun translate(tab: Tab) {
        tab.translates = true
        begin(tab)
        browser.notice = Notice(browser.activity.getString(R.string.translating, language.name), R.string.languages) { chooseLanguage(tab) }
    }

    fun chooseLanguage(tab: Tab? = null) {
        val choices = LANGUAGES.sortedBy { it.name }.withIndex().associate { (i, it) -> i.toLong() to it }
        browser.sheet = Sheet(browser.activity.getString(R.string.translate_to), choices.mapValues { it.value.name }) {
            settings.translateTo = choices.getValue(it).tag
            if (tab?.translation != null) {
                showOriginal(tab)
                translate(tab)
            } else browser.selected?.let(::check)
        }
    }

    /** Takes the user's key for DeepL. An empty one removes the key that is there. */
    fun askKey(then: () -> Unit = {}) {
        val activity = browser.activity
        browser.form = Form(activity.getString(R.string.deepl_key), listOf(R.string.key to ""), R.string.save, secret = true,
            text = activity.getString(R.string.deepl_key_text)) { (typed) ->
            val text = typed.trim()
            if (text.any { it <= ' ' || it > '~' }) return@Form false
            settings.deepLKey = if (text.isEmpty()) "" else runCatching { key.hide(text) }.getOrNull() ?: return@Form false
            // Once this form is gone: what follows may have one of its own.
            if (text.isNotEmpty()) main.post(then)
            true
        }
    }

    private fun begin(tab: Tab) {
        val view = tab.view ?: return
        val work = Work(nextId++, language, settings.translator == TRANSLATE_DEEPL)
        // This call lasts as long as the translation, and the others need it.
        run(view, "start", work.id) { leave(tab, work) }
        go(tab, view, work)
    }

    private fun go(tab: Tab, view: WebView, work: Work) {
        if (work.isOver) return
        tab.translation = work
        // A long page comes in several parts, so that its beginning does not wait for its end.
        run(view, "next", work.id, 15_000) { answer ->
            if (work.isOver || tab.view !== view) return@run
            val texts = runCatching {
                JSONArray(answer).let { list -> List(list.length()) { i -> list.getJSONArray(i).run { getInt(0) to getString(1).take(LONGEST) } } }
            }.getOrNull()
            // The page is gone.
            if (texts.isNullOrEmpty()) return@run leave(tab, work)
            send(tab, view, work, texts)
        }
    }

    private fun send(tab: Tab, view: WebView, work: Work, texts: List<Pair<Int, String>>) {
        val secret = if (work.byDeepL) key.show(settings.deepLKey).orEmpty() else ""
        val batches = mutableListOf(mutableListOf<Pair<Int, String>>())
        var letters = 0
        for (text in texts) {
            if (batches.last().size >= MOST_TEXTS || (letters > 0 && letters + text.second.length > MOST_LETTERS)) {
                batches += mutableListOf<Pair<Int, String>>()
                letters = 0
            }
            batches.last() += text
            letters += text.second.length
        }
        var waiting = batches.size
        for (batch in batches) network.execute {
            if (work.isOver) return@execute
            val words = batch.map { it.second }
            val result = runCatching { if (work.byDeepL) askDeepL(words, work.language, secret) else askGoogle(words, work.language) }
            main.post {
                if (work.isOver || tab.view !== view) return@post
                val done = result.getOrElse { return@post fail(tab, view, work, it) }
                run(view, "put", work.id, JSONArray(batch.indices.map { JSONArray(listOf(batch[it].first, done[it])) }).toString())
                if (--waiting == 0) go(tab, view, work)
            }
        }
    }

    private fun fail(tab: Tab, view: WebView, work: Work, why: Throwable) {
        val code = (why as? Refused)?.code
        Log.w(TAG, "not translated: ${why.javaClass.simpleName} ${code ?: ""}")
        run(view, "end", work.id)
        tab.translates = false
        leave(tab, work)
        if (tab !== browser.selected) return
        val text = browser.activity.getString(when {
            work.byDeepL && code == 403 -> R.string.deepl_refused
            work.byDeepL && code == 456 -> R.string.deepl_used_up
            code == 429 -> R.string.translate_too_much
            else -> R.string.translate_failed
        })
        browser.notice = if (work.byDeepL && code == 403) Notice(text, R.string.change) { askKey { toggle(tab) } }
        else Notice(text, R.string.try_again) { if (tab === browser.selected && tab.translation == null) toggle(tab) }
    }

    /** The pages that follow in the tab stay as they are, too. */
    private fun showOriginal(tab: Tab) {
        val work = tab.translation ?: return
        tab.view?.let { run(it, "end", work.id) }
        tab.translates = false
        tab.isForeign = true
        leave(tab, work)
    }

    private fun leave(tab: Tab, work: Work) {
        work.isOver = true
        if (tab.translation === work) tab.translation = null
    }

    /** Another page takes the place of the one in [tab], or its page goes. */
    internal fun left(tab: Tab) {
        tab.translation?.let { leave(tab, it) }
        tab.isForeign = false
    }

    fun destroy() { network.shutdownNow() }

    private class Refused(val code: Int) : IOException("answer $code")

    private fun askGoogle(texts: List<String>, into: Language): List<String> {
        val answer = JSONArray(post("https://translate.googleapis.com/translate_a/t?client=gtx&sl=auto&tl=${into.tag}&format=text", texts.map { "q" to it }, null))
        // For one text it is the translation and its language; for more, a list of such pairs or of the translations alone.
        if (texts.size == 1) return listOf(answer.optJSONArray(0)?.getString(0) ?: answer.getString(0))
        if (answer.length() != texts.size) throw IOException("other answer")
        return texts.indices.map { answer.optJSONArray(it)?.getString(0) ?: answer.getString(it) }
    }

    private fun askDeepL(texts: List<String>, into: Language, key: String): List<String> {
        val host = if (key.endsWith(":fx")) "api-free.deepl.com" else "api.deepl.com"
        val answer = JSONObject(post("https://$host/v2/translate", listOf("target_lang" to into.forDeepL) + texts.map { "text" to it }, "DeepL-Auth-Key $key"))
            .getJSONArray("translations")
        if (answer.length() != texts.size) throw IOException("other answer")
        return texts.indices.map { answer.getJSONObject(it).getString("text") }
    }

    private fun post(address: String, fields: List<Pair<String, String>>, key: String?): String {
        val body = fields.joinToString("&") { (name, value) -> name + "=" + URLEncoder.encode(value, "UTF-8") }.toByteArray()
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.instanceFollowRedirects = false
            // The usual one names the phone.
            connection.setRequestProperty("User-Agent", "Mozilla/5.0")
            connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
            if (key != null) connection.setRequestProperty("Authorization", key)
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            if (connection.responseCode != 200) throw Refused(connection.responseCode)
            return connection.inputStream.bufferedReader().use { it.readText() }
        } finally { connection.disconnect() }
    }
}

/** Hides a short text with a key that never leaves Android's keystore. */
internal class Secret(private val name: String) {
    private fun stored() = KeyStore.getInstance(STORE).apply { load(null) }.getKey(name, null) as SecretKey?

    private fun create(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).apply {
        init(KeyGenParameterSpec.Builder(name, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
    }.generateKey()

    // The hidden text comes after the 12 bytes that make each encryption different.
    fun hide(text: String): String = Cipher.getInstance(HOW).run {
        init(Cipher.ENCRYPT_MODE, stored() ?: create())
        Base64.encodeToString(iv + doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    /** Null if the key is gone, as after the app's data came from another device. */
    fun show(hidden: String): String? = runCatching {
        val data = Base64.decode(hidden, Base64.NO_WRAP)
        Cipher.getInstance(HOW).run { init(Cipher.DECRYPT_MODE, stored(), GCMParameterSpec(128, data, 0, 12)); String(doFinal(data, 12, data.size - 12)) }
    }.getOrNull()

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val HOW = "AES/GCM/NoPadding"
    }
}
