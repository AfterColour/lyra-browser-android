package io.github.aftercolour.lyra

import android.content.Context
import android.util.AtomicFile
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.concurrent.Executors

class Visited(val url: String, var title: String, var lastVisit: Long, var visits: Int)

private const val DAY = 86_400_000L
private const val KEEP = 180 * DAY
private const val MAX_ENTRIES = 10_000

/** The pages of ordinary tabs, one entry for each address. Used on the main thread. */
class History(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "history.tsv"))
    private val writer = Executors.newSingleThreadExecutor()
    private val loading = writer.submit<Map<String, Visited>> { load() }
    private val entries by lazy { HashMap(loading.get()) }
    private var dirty = false

    /** Grows with every change, so that what shows the history follows it. */
    var version by mutableIntStateOf(0)
        private set

    fun visit(url: String) {
        if (!url.startsWith("http://") && !url.startsWith("https://") || url.length >= 2048) return
        val entry = entries.getOrPut(url) { Visited(url, "", 0, 0) }
        entry.visits++
        entry.lastVisit = System.currentTimeMillis()
        changed()
    }

    fun setTitle(url: String, title: String) {
        val entry = entries[url] ?: return
        // A page without a title has its address for one.
        if (title.isBlank() || title == entry.title || bareAddress(title) == bareAddress(url)) return
        entry.title = title.replace(Regex("\\s+"), " ")
        changed()
    }

    fun remove(url: String) { if (entries.remove(url) != null) changed() }

    /** Forgets what was last visited since [time]. */
    fun clear(time: Long = 0) {
        entries.values.removeAll { it.lastVisit >= time }
        changed()
        save()
    }

    fun newest(text: String = ""): List<Visited> {
        val words = wordsOf(text)
        return entries.values.filter { fits(it, words) }.sortedByDescending { it.lastVisit }
    }

    /** The sites that the user goes to most, each by the address it is visited at most. */
    fun frequent(count: Int, without: Set<String>): List<Visited> {
        val now = System.currentTimeMillis()
        return entries.values.groupBy { siteOf(it.url).removePrefix("m.") }.filter { it.key !in without && it.value.sumOf(Visited::visits) > 1 }
            .entries.sortedByDescending { (_, pages) ->
                pages.sumOf { it.visits / (1 + (now - it.lastVisit).coerceAtLeast(0).toDouble() / (7 * DAY)) }
            }.take(count).map { (_, pages) -> pages.maxBy { it.visits } }
    }

    /** The addresses that the typed text most likely means, best first. */
    fun match(text: String, count: Int): List<Visited> {
        val typed = text.trim().lowercase()
        val words = wordsOf(text)
        if (words.isEmpty()) return emptyList()
        val now = System.currentTimeMillis()
        return entries.values.mapNotNull { entry ->
            val address = bareAddress(entry.url)
            val base = if (address.startsWith(typed, true)) 1000.0 else if (fits(entry, words)) 100.0 else return@mapNotNull null
            val often = entry.visits / (1 + (now - entry.lastVisit).coerceAtLeast(0).toDouble() / (7 * DAY))
            entry to base + often * 10 + (40 - address.length).coerceAtLeast(0) * .5
        }.sortedByDescending { it.second }.take(count).map { it.first }
    }

    private fun wordsOf(text: String) = text.trim().lowercase().split(Regex("\\s+")).filter(String::isNotEmpty)
    private fun fits(entry: Visited, words: List<String>) =
        words.all { entry.url.contains(it, true) || entry.title.contains(it, true) }

    private fun changed() { dirty = true; version++ }

    fun save() {
        if (!dirty) return
        dirty = false
        val oldest = System.currentTimeMillis() - KEEP
        entries.values.removeAll { it.lastVisit < oldest }
        if (entries.size > MAX_ENTRIES)
            entries.values.sortedBy { it.lastVisit }.take(entries.size - MAX_ENTRIES).forEach { entries.remove(it.url) }
        val text = StringBuilder()
        for (e in entries.values)
            text.append(e.url).append('\t').append(e.lastVisit).append('\t').append(e.visits).append('\t').append(e.title).append('\n')
        writer.execute {
            val out = file.startWrite()
            try { out.write(text.toString().toByteArray()); file.finishWrite(out) }
            catch (e: java.io.IOException) { file.failWrite(out) }
        }
    }

    private fun load(): Map<String, Visited> = runCatching {
        file.openRead().bufferedReader().useLines { lines ->
            lines.mapNotNull { line ->
                val part = line.split('\t', limit = 4)
                if (part.size < 4) null
                else Visited(part[0], part[3], part[1].toLongOrNull() ?: 0, part[2].toIntOrNull() ?: 1)
            }.associateBy { it.url }
        }
    }.getOrDefault(emptyMap())
}
