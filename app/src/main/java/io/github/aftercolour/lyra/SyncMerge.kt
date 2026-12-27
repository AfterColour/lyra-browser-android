package io.github.aftercolour.lyra

import org.json.JSONArray
import org.json.JSONObject
import java.util.Collections
import java.util.IdentityHashMap
import java.util.TreeMap

// How the bookmarks of several devices become one set.
//
// Every device writes only a file of its own, with all it knows. A record carries the time of its last change, separately
// for its text and its place, and the merge takes the later one of each, so any device that has read the same files has the
// same bookmarks, whatever the order. The rest of Lyra knows nothing of it: changes made there are found by comparing with
// the last state. Lyra for Windows has the same in src/sync/SyncMerge.cpp; a change of the format or of a rule has to be
// made in both.

/** The time of a change is "<13 digits, Unix ms>-<4 hex digits>-<device>", compared as text. It never goes back, and goes on from the latest one seen. */
class SyncClock(var device: String = "", var last: String = "") {
    fun tick(now: Long): String {
        var ms = maxOf(now, syncStampMs(last))
        var n = if (last.length >= 18 && ms == syncStampMs(last)) (last.substring(14, 18).toIntOrNull(16) ?: 0) + 1 else 0
        if (n > 0xFFFF) { ms++; n = 0 }
        last = ms.toString().padStart(13, '0') + "-" + n.toString(16).padStart(4, '0') + "-" + device
        return last
    }

    fun seen(stamp: String) { if (stamp.length >= 18 && stamp > last) last = stamp }
}

internal fun syncStampOk(stamp: String) = stamp.isEmpty() ||
    stamp.length in 19..64 && stamp[13] == '-' && stamp[18] == '-' && (0 until 13).all { stamp[it] in '0'..'9' }

internal fun syncStampMs(stamp: String) = if (stamp.length < 13) 0 else stamp.substring(0, 13).toLongOrNull() ?: 0

data class SyncRecord(val id: String, var folder: Boolean = false, var name: String = "", var url: String = "", var added: Long = 0,
                      var parent: String = "", /** Its order in the folder, compared as text. */ var pos: String = "",
                      /** When its name and address, and its place, were changed, and when it was removed. */
                      var text: String = "", var place: String = "", var gone: String = "") {
    val removed: Boolean get() = gone.isNotEmpty() && gone > text && gone > place
}

const val SYNC_FAVORITES = "favorites"
const val SYNC_BOOKMARKS = "bookmarks"

/** A bookmark as this device keeps it, in the order of the list. */
data class SyncItem(val id: Long, val parent: Long, val folder: Boolean, val name: String, val url: String, val added: Long = 0)

class SyncState {
    /** By id, the removed ones too. */
    val records = TreeMap<String, SyncRecord>()

    /** The record, and the folder it is shown in here. */
    data class Link(val id: String, val parent: String)

    /** By the id on this device. */
    val links = TreeMap<Long, Link>()
    /** The bookmarks of this device are among the records. */
    var joined = false
}

// Removed records are kept for two years, so that a device that was away for long learns of it.
private const val KEEP_REMOVED = 2L * 365 * 24 * 3600 * 1000

private const val DIGITS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
private fun digitOf(c: Char) = DIGITS.indexOf(c).coerceAtLeast(0)

/** At an open end the keys go on in steps, or each one added at the end would be longer than the last. */
private fun stepped(key: String, by: Int): String {
    var v = 0L
    for (i in 0 until 6) v = v * 62 + if (i < key.length) digitOf(key[i]) else 0
    v += by * 62L * 62
    if (v <= 0 || v >= 62L * 62 * 62 * 62 * 62 * 62) return ""
    val s = CharArray(6)
    for (i in 5 downTo 0) { s[i] = DIGITS[(v % 62).toInt()]; v /= 62 }
    return String(s).trimEnd('0')
}

private fun middle(a: String, b: String): String {
    var same = 0
    while (same < b.length && (if (same < a.length) a[same] else '0') == b[same]) same++
    if (same > 0) return b.substring(0, same) + middle(a.drop(same), b.substring(same))
    val x = if (a.isEmpty()) 0 else digitOf(a[0])
    val y = if (b.isEmpty()) 62 else digitOf(b[0])
    if (y - x > 1) return DIGITS[(x + y) / 2].toString()
    if (b.length > 1) return b.substring(0, 1)
    return DIGITS[x] + middle(a.drop(1), "")
}

/** A key that sorts between two others, where "" is an open end. */
fun syncBetween(a: String, b: String): String {
    if (a.isEmpty() && b.isEmpty()) return "V"
    val s = if (b.isEmpty()) stepped(a, 1) else if (a.isEmpty()) stepped(b, -1) else ""
    return if (s.isNotEmpty() && (a.isEmpty() || s > a) && (b.isEmpty() || s < b)) s else middle(a, b)
}

private fun isRoot(id: String) = id == SYNC_FAVORITES || id == SYNC_BOOKMARKS

/** In the order of code points, as on Windows. */
private fun compareTexts(a: String, b: String): Int {
    val x = a.codePoints().toArray()
    val y = b.codePoints().toArray()
    for (i in 0 until minOf(x.size, y.size)) if (x[i] != y[i]) return x[i].compareTo(y[i])
    return x.size.compareTo(y.size)
}

private fun isLater(stamp: String, one: String, two: String, mStamp: String, mOne: String, mTwo: String): Boolean {
    val by = stamp.compareTo(mStamp)
    if (by != 0) return by > 0
    // The same time with other contents does not happen among honest devices; even so all of them have to choose the same.
    return (compareTexts(one, mOne).takeIf { it != 0 } ?: compareTexts(two, mTwo)) > 0
}

private fun mergeInto(all: MutableMap<String, SyncRecord>, r: SyncRecord) {
    if (r.id.isEmpty() || isRoot(r.id)) return
    val m = all[r.id]
    if (m == null) { all[r.id] = r.copy(); return }
    if (isLater(r.text, r.name, r.url, m.text, m.name, m.url)) { m.text = r.text; m.name = r.name; m.url = r.url }
    if (isLater(r.place, r.parent, r.pos, m.place, m.parent, m.pos)) { m.place = r.place; m.parent = r.parent; m.pos = r.pos }
    if (r.gone > m.gone) m.gone = r.gone
    if (r.added != 0L && (m.added == 0L || r.added < m.added)) m.added = r.added
    m.folder = m.folder || r.folder
}

private class Shown(val record: SyncRecord, var parent: String)

/**
 * What is there to see: the record and its folder by id. A removed folder in which another device has put something
 * meanwhile stays, with that; and folders moved into each other come apart.
 */
private fun visible(all: Map<String, SyncRecord>): TreeMap<String, Shown> {
    val out = TreeMap<String, Shown>()
    for (first in all.values) {
        if (first.removed) continue
        var r = first
        while (r.id !in out) {
            val s = Shown(r, r.parent)
            out[r.id] = s
            if (isRoot(r.parent)) break
            val p = all[r.parent]
            if (p == null || !p.folder) { s.parent = SYNC_BOOKMARKS; break }
            r = p
        }
    }
    val safe = mutableSetOf<String>()                 // known to lead to one of the two folders
    for (id in out.keys) {
        val way = mutableListOf<String>()
        var at = id
        while (!isRoot(at) && at !in safe && at !in way) { way += at; at = out.getValue(at).parent }
        val loop = way.indexOf(at)
        if (loop >= 0) out.getValue(way.drop(loop).min()).parent = SYNC_BOOKMARKS
        safe += way
    }
    return out
}

private val inOrder = Comparator<SyncRecord> { a, b -> a.pos.compareTo(b.pos).takeIf { it != 0 } ?: a.id.compareTo(b.id) }

/** One line, without blanks at the ends. */
fun syncClean(text: String) = String(CharArray(text.length) { if (text[it] < ' ') ' ' else text[it] }).trim(' ')

/**
 * The items of one folder in the order of this device: all but the [fresh] ones have a key already, those get one between
 * their neighbours. The fewest possible of the former get a new one.
 */
private fun arrange(list: List<SyncRecord>, fresh: Set<SyncRecord>, moved: (SyncRecord) -> Unit) {
    val tail = mutableListOf<Int>()                   // the longest run that is in order
    val from = IntArray(list.size) { -1 }
    for (i in list.indices) {
        if (list[i] in fresh) continue
        var at = 0
        var end = tail.size
        while (at < end) { val mid = (at + end) / 2; if (inOrder.compare(list[tail[mid]], list[i]) < 0) at = mid + 1 else end = mid }
        if (at > 0) from[i] = tail[at - 1]
        if (at == tail.size) tail += i else tail[at] = i
    }
    val kept = mutableSetOf<Int>()
    var last = tail.lastOrNull() ?: -1
    while (last >= 0) { kept += last; last = from[last] }
    if (kept.size == list.size) return
    fun fill(a: Int, b: Int, l: String, r: String) {
        if (a >= b) return
        fun set(k: Int, key: String) { list[k].pos = key; moved(list[k]) }
        // From the closed end on.
        if (r.isEmpty()) { set(a, syncBetween(l, r)); for (k in a + 1 until b) set(k, syncBetween(list[k - 1].pos, r)); return }
        if (l.isEmpty()) { set(b - 1, syncBetween(l, r)); for (k in b - 2 downTo a) set(k, syncBetween(l, list[k + 1].pos)); return }
        val mid = (a + b) / 2
        set(mid, syncBetween(l, r))
        val key = list[mid].pos
        fill(a, mid, l, key)
        fill(mid + 1, b, key, r)
    }
    var left = ""
    var i = 0
    while (i < list.size) {
        if (i in kept) { left = list[i++].pos; continue }
        var end = i
        while (end < list.size && end !in kept) end++
        // Two devices can have given the same key; then the next one needs another too.
        while (end < list.size && (end !in kept || list[end].pos <= left)) end++
        fill(i, end, left, if (end < list.size) list[end].pos else "")
        left = list[end - 1].pos
        i = end
    }
}

/** Only the order within a folder counts. */
private fun isSame(a: List<SyncItem>, b: List<SyncItem>): Boolean {
    fun plain(list: List<SyncItem>) = list.sortedBy { it.parent }.map { it.copy(added = 0) }
    return a.size == b.size && plain(a) == plain(b)
}

/**
 * Takes in what changed in [items] since the last call and what the other devices know. Returns what this device has to
 * show, or null if that is what was given. [newId] gives the next free id on this device, [newSyncId] a random one.
 */
fun syncMerge(state: SyncState, items: List<SyncItem>, others: List<List<SyncRecord>>, clock: SyncClock, now: Long,
              newId: () -> Long, newSyncId: () -> String): List<SyncItem>? {
    val theirs = TreeMap<String, SyncRecord>()
    for (r in others.flatten()) {
        mergeInto(theirs, r)
        clock.seen(r.text); clock.seen(r.place); clock.seen(r.gone)
    }
    val joining = !state.joined
    val mine = state.records
    val links = state.links
    val fresh: MutableSet<SyncRecord> = Collections.newSetFromMap(IdentityHashMap())      // need a place in their folder
    val byId = items.associateBy { it.id }

    // 1. What this device has that is there already: the same address (a folder: the same name) in the same folder. For a
    // device that comes to the others with bookmarks of its own, for a page bookmarked on two devices, and for a merge that
    // was not written down before Lyra was ended.
    // Or the file with the bookmarks was lost: then the records of this device are what is there.
    if (joining) {
        links.clear()
        mine.values.forEach { mergeInto(theirs, it) }
    }
    val adopted = mutableSetOf<Long>()
    if (theirs.isNotEmpty() && items.any { it.id !in links }) {
        val inside = visible(theirs).values.groupBy({ it.parent }, { it.record }).mapValues { it.value.sortedWith(inOrder) }
        val used = links.values.mapTo(mutableSetOf()) { it.id }
        val here = items.groupBy { it.parent }
        fun match(folder: Long, there: String) {
            val list = inside[there] ?: return
            for (it in here[folder].orEmpty()) {
                val known = links[it.id]
                if (known != null) {
                    if (it.folder) match(it.id, known.id)
                    continue
                }
                val r = list.find { r -> r.folder == it.folder && r.id !in used && if (it.folder) syncClean(it.name) == r.name else syncClean(it.url) == r.url } ?: continue
                used += r.id
                links[it.id] = SyncState.Link(r.id, there)
                mine[r.id] = r.copy()
                adopted += it.id
                if (it.folder) match(it.id, r.id)
            }
        }
        match(FAVORITES, SYNC_FAVORITES)
        match(BOOKMARKS, SYNC_BOOKMARKS)
    }

    // 2. What was changed on this device since the last time.
    fun stamp() = clock.tick(now)
    for ((id, link) in links.filterKeys { it !in byId }) {
        mine[link.id]?.gone = stamp()
        links.remove(id)
    }
    for (it in items) if (it.id !in links) {
        val r = SyncRecord(newSyncId(), it.folder, added = it.added)
        links[it.id] = SyncState.Link(r.id, "")
        mine[r.id] = r
        fresh += r
    }
    for (it in items) {
        val link = links.getValue(it.id)
        val r = mine.getOrPut(link.id) { SyncRecord(link.id, it.folder) }
        val name = syncClean(it.name)
        val url = syncClean(it.url)
        if (r.text.isEmpty() || (it.id !in adopted && (name != r.name || url != r.url))) { r.name = name; r.url = url; r.text = stamp() }
        val parent = when (it.parent) {
            FAVORITES -> SYNC_FAVORITES
            BOOKMARKS -> SYNC_BOOKMARKS
            else -> links[it.parent]?.id ?: SYNC_BOOKMARKS
        }
        if (parent == link.parent) continue
        r.parent = parent
        links[it.id] = SyncState.Link(link.id, parent)
        r.place = stamp()
        fresh += r
    }
    // The order: each folder as it is here.
    for ((folder, own) in items.map { links.getValue(it.id) }.groupBy({ it.parent }, { mine.getValue(it.id) }).toSortedMap()) {
        val list = if (!joining) own else {
            // The others' order stays, and what is new comes after it.
            val (new, known) = own.partition { it in fresh }
            val ids = known.mapTo(mutableSetOf()) { it.id }
            (known + theirs.values.filter { it.parent == folder && !it.removed && it.id !in ids }).sortedWith(inOrder) + new
        }
        arrange(list, fresh) { it.place = stamp() }
    }

    // 3. Together with the others, and back to this device.
    theirs.values.forEach { mergeInto(mine, it) }
    mine.values.removeAll { it.removed && syncStampMs(it.gone) + KEEP_REMOVED < now }
    val here = links.entries.associate { it.value.id to it.key }
    val inside = visible(mine).values.groupBy({ it.parent }, { it.record })
    val result = mutableListOf<SyncItem>()
    links.clear()
    fun put(folder: String, parent: Long) {
        for (r in inside[folder].orEmpty().sortedWith(inOrder)) {
            val id = here[r.id] ?: newId()
            links[id] = SyncState.Link(r.id, folder)
            result += SyncItem(id, parent, r.folder, r.name, r.url, r.added)
            if (r.folder) put(r.id, id)
        }
    }
    put(SYNC_FAVORITES, FAVORITES)
    put(SYNC_BOOKMARKS, BOOKMARKS)
    state.joined = true
    return result.takeUnless { isSame(items, it) }
}

fun syncRecordsToJson(records: Collection<SyncRecord>) = JSONArray().apply {
    for (r in records) put(JSONObject().apply {
        fun text(key: String, value: String) { if (value.isNotEmpty()) put(key, value) }
        put("id", r.id)
        if (r.folder) put("f", 1)
        // Of a removed one only the times are needed. A folder may have to be shown again.
        if (!r.removed || r.folder) text("n", r.name)
        if (!r.removed) {
            text("u", r.url)
            if (r.added != 0L) put("a", r.added)
        }
        text("in", r.parent)
        text("o", r.pos)
        text("t", r.text)
        text("p", r.place)
        text("g", r.gone)
    })
}

private fun isStamp(s: String) = s.isEmpty() || (s.length in 19..64 && s[13] == '-' && s[18] == '-' && s.take(13).all { it in '0'..'9' })

fun syncRecordsFrom(json: JSONArray): List<SyncRecord> = List(json.length()) { json.optJSONObject(it) }.mapNotNull { e ->
    if (e == null) return@mapNotNull null
    SyncRecord(e.optString("id"), e.optDouble("f", 0.0) != 0.0, e.optString("n"), e.optString("u"), e.optLong("a"), e.optString("in"), e.optString("o"),
        e.optString("t"), e.optString("p"), e.optString("g")).takeIf { it.id.length in 1..64 && isStamp(it.text) && isStamp(it.place) && isStamp(it.gone) }
}

// ---- settings

/** A choice in the settings that is the same on all devices, as text, and the stamp of its time. */
data class SyncChoice(val value: String, val at: String) : Comparable<SyncChoice> {
    override fun compareTo(other: SyncChoice) = compareValuesBy(this, other, SyncChoice::at, SyncChoice::value)
}

class SyncSettings {
    /** By key; also those that this Lyra does not know: another one may. */
    val choices = TreeMap<String, SyncChoice>()
    /** What this device had when it was looked at last. */
    var here: Map<String, String> = emptyMap()
    var looked = false

    fun set(now: Map<String, String>) { here = now.toMap(); looked = true }

    /**
     * Takes in what the user changed here since the last call and what the other devices know. [usual] is as in a new Lyra,
     * nothing to tell the others of. A key with a colon ("ads:example.com") is there only while the user has chosen something
     * for it; "" stands for none. Returns what has to be set here; [set] then takes what is there.
     */
    fun merge(now: Map<String, String>, usual: Map<String, String>, others: List<Map<String, SyncChoice>>, clock: SyncClock, nowMs: Long): Map<String, String> {
        val theirs = TreeMap<String, SyncChoice>()
        for (list in others) for ((key, c) in list) {
            clock.seen(c.at)
            theirs[key] = maxOf(c, theirs[key] ?: c)
        }
        for (key in (now.keys + usual.keys + here.keys).toSortedSet()) {
            val value = now[key].orEmpty()
            val changed = if (key in here || looked && ':' in key) value != here[key].orEmpty()
                else key !in choices && key !in theirs && value != usual[key].orEmpty()
            if (changed) choices[key] = SyncChoice(value, clock.tick(nowMs))
        }
        for ((key, c) in theirs) choices[key] = maxOf(c, choices[key] ?: c)
        return choices.filter { (key, c) -> c.value != now[key].orEmpty() }.mapValues { it.value.value }
    }
}

fun syncChoicesToJson(choices: Map<String, SyncChoice>) = JSONObject().apply { for ((key, c) in choices) put(key, JSONArray().put(c.value).put(c.at)) }

fun syncChoicesFrom(json: JSONObject): Map<String, SyncChoice> = json.keys().asSequence().mapNotNull { key ->
    val c = json.optJSONArray(key) ?: return@mapNotNull null
    val at = c.optString(1)
    if (key.length in 1..300 && c.length() == 2 && c.optString(0).length <= 4000 && at.isNotEmpty() && isStamp(at)) key to SyncChoice(c.optString(0), at) else null
}.toMap()
