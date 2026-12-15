package io.github.aftercolour.lyra

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.Executors
import java.util.zip.ZipInputStream

const val ACCENT_LYRA = -1
/** Out of the wallpaper of the phone. */
const val ACCENT_SYSTEM = -2
const val ACCENT_OWN = -3
/** The one of the [AddedTheme] whose colors Lyra has. */
const val ACCENT_THEME = -4

const val COLORS_OWN = "own"
const val THEME_PREFIX = "theme:"

/** The same as in Lyra for Windows. */
val ACCENTS = listOf(R.string.blue to 0xFF0A7CFF, R.string.purple to 0xFF7A52CC, R.string.pink to 0xFFC2389E, R.string.red to 0xFFD13438,
    R.string.orange to 0xFFC25E0A, R.string.yellow to 0xFF9A7B00, R.string.green to 0xFF2C8A3E, R.string.graphite to 0xFF69707A)

/** The background that the other colors are made from, for the light and for the dark theme. */
class ColorSet(val id: String, val title: Int, val light: Long, val dark: Long)

val COLOR_SETS = listOf(
    ColorSet("indigo", R.string.colors_indigo, 0xFFF3EEE4, 0xFF121626),
    ColorSet("black", R.string.colors_black, 0xFFFFFFFF, 0xFF000000),
    ColorSet("violet", R.string.colors_violet, 0xFFF4F0FB, 0xFF1C1445),
    ColorSet("ocean", R.string.colors_ocean, 0xFFEAF2F8, 0xFF0B1B2B),
    ColorSet("forest", R.string.colors_forest, 0xFFEEF3EC, 0xFF14201B),
    ColorSet("rose", R.string.colors_rose, 0xFFFBEFF2, 0xFF25161D),
    ColorSet("coffee", R.string.colors_coffee, 0xFFF6EFE6, 0xFF211A15))

enum class Wallpaper(val id: String, val title: Int) {
    NIGHT("night", R.string.wall_night), NEBULA("nebula", R.string.wall_nebula), AURORA("aurora", R.string.wall_aurora),
    DUSK("dusk", R.string.wall_dusk), OCEAN("ocean", R.string.wall_ocean), MORNING("morning", R.string.wall_morning),
    PLAIN("plain", R.string.wall_plain), DAILY("daily", R.string.wall_daily), PHOTO("photo", R.string.wall_photo)
}

enum class Widget(val title: Int) {
    CLOCK(R.string.widget_clock), SEARCH(R.string.widget_search), FAVORITES(R.string.favorites), FREQUENT(R.string.widget_frequent),
    NOTES(R.string.widget_notes), TASKS(R.string.widget_tasks)
}

/** A theme from a file: the format of themes.vivaldi.net, as in Lyra for Windows. */
class AddedTheme(val id: String, val name: String, val background: Int, val text: Int, val highlight: Int, val page: Int,
                 val picture: File?) {
    val isDark = luminanceOf(background) < .5f
}

private fun luminanceOf(color: Int) =
    (.2126f * (color shr 16 and 255) + .7152f * (color shr 8 and 255) + .0722f * (color and 255)) / 255

private const val MAX_THEME_SIZE = 60L shl 20
private const val MAX_PICTURE_SIDE = 2800

/** The themes that the user added and the pictures of the start page. Used on the main thread. */
class Looks(private val context: Context, private val settings: Settings) {
    private val themesDir = File(context.filesDir, "themes")
    private val picturesDir = File(context.filesDir, "wallpapers")
    private val photo = File(picturesDir, "photo.jpg")
    private val daily = File(picturesDir, "daily.jpg")
    private val dailyInfo = File(picturesDir, "daily.txt")
    private val worker = Executors.newSingleThreadExecutor()
    private var asking = false

    val themes = mutableStateListOf<AddedTheme>()
    /** Grows as pictures change, whose files keep their names. */
    var version by mutableIntStateOf(0)
        private set
    var dailyCredit by mutableStateOf("")
        private set

    init {
        themesDir.listFiles()?.sortedBy { it.lastModified() }?.mapNotNullTo(themes, ::readTheme)
        dailyCredit = runCatching { dailyInfo.readLines().getOrNull(1) }.getOrNull().orEmpty()
    }

    fun theme(choice: String) =
        if (choice.startsWith(THEME_PREFIX)) themes.find { it.id == choice.removePrefix(THEME_PREFIX) } else null

    /** Whether the chosen colors are dark or light ones whatever the theme is, or null if they have both. */
    val forcedDark: Boolean?
        get() = if (settings.colors == COLORS_OWN) luminanceOf(settings.ownBackground) < .5f else theme(settings.colors)?.isDark

    /** The file of a wallpaper that is a picture; null for the drawn ones, and for a picture that is not there yet. */
    fun picture(wallpaper: String): File? = when (wallpaper) {
        Wallpaper.PHOTO.id -> photo.takeIf { it.exists() }
        Wallpaper.DAILY.id -> daily.takeIf { it.exists() }
        else -> theme(wallpaper)?.picture
    }

    /** All that the theme brings; each part can be chosen otherwise later. */
    fun use(theme: AddedTheme) {
        settings.colors = THEME_PREFIX + theme.id
        settings.accent = ACCENT_THEME
        if (theme.picture != null) settings.wallpaper = THEME_PREFIX + theme.id
        // The picture of another theme doesn't go with these colors.
        else if (settings.wallpaper.startsWith(THEME_PREFIX)) settings.wallpaper = Wallpaper.NIGHT.id
    }

    fun remove(theme: AddedTheme) {
        val choice = THEME_PREFIX + theme.id
        if (settings.colors == choice) settings.colors = ""
        if (settings.accent == ACCENT_THEME) settings.accent = ACCENT_LYRA
        if (settings.wallpaper == choice) settings.wallpaper = Wallpaper.NIGHT.id
        themes.remove(theme)
        worker.execute { File(themesDir, theme.id).deleteRecursively() }
    }

    /** Adds the theme in a .zip file, which is deleted after that. Answers with null if there is none in it. */
    fun install(zip: File, answer: (AddedTheme?) -> Unit) = worker.execute {
        val temporary = File(context.cacheDir, "theme").apply { deleteRecursively(); mkdirs() }
        val theme = runCatching {
            unpack(zip, temporary)
            val wanted = JSONObject(File(temporary, "settings.json").readText()).optString("id")
            val id = wanted.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '-' }.take(48)
                .ifEmpty { "theme-${System.currentTimeMillis()}" }
            checkNotNull(readTheme(temporary))
            val folder = File(themesDir, id)
            folder.deleteRecursively()
            themesDir.mkdirs()
            check(temporary.copyRecursively(folder))
            checkNotNull(readTheme(folder))
        }.getOrNull()
        temporary.deleteRecursively()
        zip.delete()
        context.mainExecutor.execute {
            if (theme != null) {
                themes.removeAll { it.id == theme.id }
                themes += theme
                version++
            }
            answer(theme)
        }
    }

    private fun unpack(zip: File, folder: File) = ZipInputStream(zip.inputStream().buffered()).use { input ->
        var left = MAX_THEME_SIZE
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val entry = input.nextEntry ?: break
            // The files of a theme lie side by side: without folders none can get out of this one.
            val name = entry.name.substringAfterLast('/').substringAfterLast('\\')
            if (entry.isDirectory || name.isEmpty() || name.startsWith(".")) continue
            File(folder, name).outputStream().use { out ->
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    left -= count
                    if (left < 0) throw IOException("too big")
                    out.write(buffer, 0, count)
                }
            }
        }
    }

    private fun readTheme(folder: File): AddedTheme? = runCatching {
        val json = JSONObject(File(folder, "settings.json").readText())
        fun color(name: String) = colorFrom(json.optString(name))
        val background = color("colorBg") ?: return null
        val text = color("colorFg") ?: return null
        val picture = json.optString("backgroundImage").takeIf { it.isNotEmpty() && '/' !in it && '\\' !in it && ':' !in it }
        AddedTheme(folder.name, json.optString("name").ifBlank { context.getString(R.string.theme) }, background, text,
            color("colorHighlightBg") ?: text, color("colorWindowBg") ?: background, picture?.let { File(folder, it) }?.takeIf { it.isFile })
    }.getOrNull()

    /** Keeps a copy of the picture, no bigger than a screen needs. */
    fun setPhoto(from: File, answer: (Boolean) -> Unit) = worker.execute {
        val done = runCatching {
            val picture = decode(from, MAX_PICTURE_SIDE, MAX_PICTURE_SIDE, software = true)
            picturesDir.mkdirs()
            val part = File(picturesDir, "photo.part")
            part.outputStream().use { check(picture.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
            check(part.renameTo(photo))
        }.isSuccess
        from.delete()
        context.mainExecutor.execute {
            if (done) {
                settings.wallpaper = Wallpaper.PHOTO.id
                version++
            }
            answer(done)
        }
    }

    /** Fetches Bing's picture of today, if that is the wallpaper and it is not here yet. */
    fun refreshDaily() {
        if (settings.wallpaper != Wallpaper.DAILY.id || asking) return
        asking = true
        worker.execute {
            val today = LocalDate.now().toString()
            val known = runCatching { dailyInfo.readLines().firstOrNull() }.getOrNull()
            val credit = if (known == today && daily.exists()) null else runCatching {
                val answer = JSONObject(String(fetch("https://www.bing.com/HPImageArchive.aspx?format=js&idx=0&n=1&mkt=${market()}", 1 shl 20)))
                    .getJSONArray("images").getJSONObject(0)
                // The address of the wide picture also has one for screens that are higher than wide.
                val wide = "https://www.bing.com" + answer.getString("url")
                val high = wide.replace("1920x1080", "1080x1920")
                val bytes = runCatching { fetch(high, 20 shl 20) }.getOrElse { fetch(wide, 20 shl 20) }
                picturesDir.mkdirs()
                val part = File(picturesDir, "daily.part").apply { writeBytes(bytes) }
                check(part.renameTo(daily))
                answer.optString("copyright").also { dailyInfo.writeText("$today\n$it") }
            }.getOrNull()
            context.mainExecutor.execute {
                asking = false
                if (credit != null) {
                    dailyCredit = credit
                    version++
                }
            }
        }
    }

    private fun market() = when (Locale.getDefault().language) {
        "ru" -> "ru-RU"; "de" -> "de-DE"; "fr" -> "fr-FR"; "es" -> "es-ES"; "pt" -> "pt-BR"; "it" -> "it-IT"
        "ja" -> "ja-JP"; "zh" -> "zh-CN"; "pl" -> "pl-PL"; "tr" -> "tr-TR"
        else -> "en-US"
    }

    private fun fetch(address: String, most: Int): ByteArray {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        try {
            if (connection.responseCode != 200) throw IOException("answer ${connection.responseCode}")
            val out = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(1 shl 16)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    out.write(buffer, 0, count)
                    if (out.size() > most) throw IOException("too big")
                }
            }
            return out.toByteArray()
        } finally { connection.disconnect() }
    }

    companion object {
        /** The picture, made smaller while it still covers the given size. */
        fun decode(file: File, width: Int, height: Int, software: Boolean = false): Bitmap =
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                val scale = maxOf(width.toFloat() / info.size.width, height.toFloat() / info.size.height)
                if (scale < 1) decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1),
                    (info.size.height * scale).toInt().coerceAtLeast(1))
                if (software) decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }

        /** The color of a text such as #1b2 or #11BB22. */
        fun colorFrom(text: String): Int? {
            var digits = text.trim().removePrefix("#")
            if (digits.length == 3) digits = digits.map { "$it$it" }.joinToString("")
            if (digits.length != 6) return null
            return digits.toIntOrNull(16)?.or(0xFF000000.toInt())
        }
    }
}
