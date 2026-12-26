package io.github.aftercolour.lyra

import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.TreeMap

// How the visited pages of several devices become one history.
//
// Every device publishes the pages whose last visit was its own; what came from another is marked with its id and not told
// again, unless that device is gone. The later visit counts. A removed page leaves a mark, a digest of its address and the
// time, and the others remove theirs up to that time. Lyra for Windows has the same in src/sync/SyncHistory.cpp; a change
// of the format or of a rule has to be made in both.

/** [from] is the device of the last visit, "" for this one. */
data class SyncVisit(val title: String, val last: Long, val visits: Int, val from: String = "")

class SyncHistory(val pages: MutableMap<String, SyncVisit> = HashMap(),
                  /** "u<digest>": the page was removed; "r<ms>": all since then were. Up to the time that is the value. */
                  val gone: TreeMap<String, Long> = TreeMap(),
                  /** When all pages of this device were published last; 0: they have to be again. */
                  var base: Long = 0)

private const val DAY = 24L * 3600 * 1000
private const val KEEP = 180 * DAY                          // as long as the history itself
private const val MAX_GONE = 3000

fun syncGoneKey(url: String) = "u" + syncHex(syncSha256("lyra page\n$url".toByteArray()).copyOf(8))

private fun isGoneKey(k: String) = when (k.firstOrNull()) {
    'u' -> k.length == 17 && k.drop(1).all { it in '0'..'9' || it in 'a'..'f' }
    'r' -> k.length in 2..17 && k.drop(1).all { it in '0'..'9' }
    else -> false
}

/** Asked for thousands of pages at a time on the main thread. */
private class GoneMarks(gone: Map<String, Long>) {
    private val spans = gone.filterKeys { it[0] == 'r' }.map { it.key.drop(1).toLong()..it.value }
    private val pages = gone.filterKeys { it[0] == 'u' }.mapKeys { it.key.drop(1).toULong(16).toLong() }
    private val digest = MessageDigest.getInstance("SHA-256")
    fun cover(url: String, last: Long): Boolean {
        if (spans.any { last in it }) return true
        if (pages.isEmpty()) return false
        val hash = ByteBuffer.wrap(digest.digest("lyra page\n$url".toByteArray())).getLong()
        return last <= (pages[hash] ?: -1)
    }
}

/** True when the history is another now. */
fun SyncHistory.remove(marks: Map<String, Long>, now: Long): Boolean {
    val fresh = marks.filter { (key, until) -> isGoneKey(key) && until + KEEP >= now && until <= now + DAY && until > (gone[key] ?: 0) }
    if (fresh.isEmpty()) return false
    gone += fresh
    val all = GoneMarks(fresh)
    pages.entries.removeAll { (url, v) ->
        // It is among what this device has published: that has to be written anew, without it.
        all.cover(url, v.last).also { if (it && v.from.isEmpty()) base = 0 }
    }
    gone.values.removeAll { it + KEEP < now }
    if (gone.size > MAX_GONE) gone.entries.sortedWith(compareBy({ it.value }, { it.key })).take(gone.size - MAX_GONE).map { it.key }.forEach(gone::remove)
    return true
}

/** True when the history is another now. */
fun SyncHistory.add(visits: List<Pair<String, SyncVisit>>, now: Long): Boolean {
    val marks = GoneMarks(gone)
    var changed = false
    for ((url, v) in visits) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) continue
        if (url.length >= 8192 || v.last + KEEP < now || v.last > now + DAY || v.visits < 1) continue
        val known = pages[url]
        if (known != null && known.last >= v.last || marks.cover(url, v.last)) continue
        pages[url] = SyncVisit(v.title.ifEmpty { known?.title.orEmpty() }, v.last, maxOf(v.visits, known?.visits ?: 0), v.from)
        changed = true
    }
    return changed
}

/** The pages of devices that have no part in it any more become those of this one. */
fun SyncHistory.adopt(devices: Set<String>): Boolean {
    val left = pages.filterValues { it.from.isNotEmpty() && it.from !in devices }
    for ((url, v) in left) pages[url] = v.copy(from = "")
    if (left.isNotEmpty()) base = 0
    return left.isNotEmpty()
}

/** The visits of this device after [since]. */
fun SyncHistory.visitsToJson(since: Long) = JSONArray().apply {
    for ((url, v) in pages.toSortedMap()) if (v.from.isEmpty() && v.last > since) put(JSONArray().put(v.last).put(v.visits).put(url).put(v.title))
}

fun syncVisitsFrom(json: JSONArray, from: String): List<Pair<String, SyncVisit>> = List(json.length()) { json.optJSONArray(it) }.mapNotNull { e ->
    if (e == null || e.length() < 4) return@mapNotNull null
    val url = e.opt(2) as? String ?: return@mapNotNull null
    val title = e.opt(3) as? String ?: return@mapNotNull null
    val last = e.optDouble(0, 0.0)
    val visits = e.optDouble(1, 0.0)
    if (last > 0 && last < 1e15 && visits >= 1 && visits < 1e9) url to SyncVisit(title, last.toLong(), visits.toInt(), from) else null
}

fun syncGoneToJson(gone: Map<String, Long>) = JSONObject().apply { for ((key, until) in gone) put(key, until) }
fun syncGoneFrom(json: JSONObject): Map<String, Long> = json.keys().asSequence().filter(::isGoneKey).associateWith { json.optDouble(it, 0.0) }.filterValues { it > 0 && it < 1e15 }.mapValues { it.value.toLong() }
