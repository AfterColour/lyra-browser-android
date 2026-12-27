package io.github.aftercolour.lyra

import org.json.JSONArray
import org.json.JSONObject
import java.util.TreeMap

// How the saved passwords of several devices become one list. Lyra for Windows has the same in src/sync/SyncPasswords.cpp:
// a change of the format or of a rule has to be made in both.
//
// A password goes with the time it was set, and the latest one counts; the one before it is kept for 30 days, so that no
// merge loses the password that works. A sign-in is removed on the others only when the user removed it on some device:
// that is noted where it happens, never concluded from a sign-in that is missing. So a list that was lost, or is an older
// copy, only gets back what the others have. A sign-in that a device brings along when it joins is never removed by what
// happened before.

/** A saved sign-in to the site at [origin], as "https://example.com". */
data class Login(val origin: String, val name: String, val password: String, /** On this device, or 0. */ val used: Long = 0,
                 /** A stamp of [SyncClock]; empty: the others were not told of it yet. */ val stamp: String = "",
                 /** Set here since [stamp]. */ val changed: Long = 0,
                 /** The password before this one. */ val old: String = "", val oldStamp: String = "") {
    // So that no log ever has the password.
    override fun toString() = "Login($origin)"

    val key: String by lazy { syncLoginKey(origin, name) }
    /** When the password was set, or 0, and by which device: the start of its id, or empty. */
    val since get() = if (changed != 0L) changed else syncStampMs(stamp)
    val by get() = if (changed != 0L) "" else stamp.drop(19)
}

/** [stamp]: when it was removed. [before]: the time of what was removed. [changed] as in [Login]. */
data class SyncRemoval(val stamp: String = "", val before: String = "", val changed: Long = 0)

/** [gone] is by [syncLoginKey]: the name of the site is not kept. [joined]: the list was put together with that of the others. */
class SyncLogins(val list: MutableList<Login> = mutableListOf(), val gone: TreeMap<String, SyncRemoval> = TreeMap(), var joined: Boolean = false)

const val SYNC_OLD_PASSWORD = 30L * 24 * 3600 * 1000
private const val KEEP_REMOVED = 2L * 365 * 24 * 3600 * 1000       // as with the bookmarks

fun syncLoginKey(origin: String, name: String) = syncHex(syncSha256("lyra login\n$origin\n$name".toByteArray()).copyOf(16))

private fun stampAt(ms: Long, device: String) = maxOf(1, ms).toString().padStart(13, '0') + "-0000-" + device

private fun SyncLogins.at(origin: String, name: String) = list.indexOfFirst { it.origin == origin && it.name == name }

// ---- what the user does here

/** Adds the sign-in or gives it another password. */
fun SyncLogins.set(origin: String, name: String, password: String, used: Long, now: Long) {
    val at = at(origin, name)
    if (at >= 0) {
        val e = list[at]
        list[at] = if (e.password == password) e.copy(used = used) else e.copy(password = password, used = used, changed = now, old = e.password,
            oldStamp = if (e.changed != 0L || e.stamp.isEmpty()) stampAt(if (e.changed != 0L) e.changed else e.used, "") else e.stamp)
        return
    }
    val key = syncLoginKey(origin, name)
    val r = gone[key]
    if (r != null) if (r.stamp.isEmpty()) gone.remove(key) else gone[key] = SyncRemoval(r.stamp)
    list += Login(origin, name, password, used, r?.let { maxOf(it.stamp, it.before) }.orEmpty(), now)
}

fun SyncLogins.remove(origin: String, name: String, now: Long) {
    val at = at(origin, name)
    if (at < 0) return
    val e = list.removeAt(at)
    if (e.stamp.isNotEmpty()) gone[e.key] = SyncRemoval(gone[e.key]?.stamp.orEmpty(), e.stamp, now)
}

/** The old passwords, after their time. True: there were some. */
fun SyncLogins.prune(now: Long): Boolean {
    var any = false
    for (i in list.indices) if (list[i].let { e -> e.old.isNotEmpty() && maxOf(e.changed, syncStampMs(e.stamp), syncStampMs(e.oldStamp)) + SYNC_OLD_PASSWORD < now }) {
        list[i] = list[i].copy(old = "", oldStamp = "")
        any = true
    }
    return any
}

/** Sync was turned off: later it begins as on a new device. True: there was something to forget. */
fun SyncLogins.forget(): Boolean {
    if (!joined && gone.isEmpty() && list.none { it.stamp.isNotEmpty() }) return false
    for (i in list.indices) if (list[i].stamp.isNotEmpty()) list[i] = list[i].copy(stamp = "")
    gone.clear()
    joined = false
    return true
}

// ---- together

private fun later(stamp: String, password: String, thanStamp: String, than: String): Boolean {
    if (stamp != thanStamp) return stamp > thanStamp
    val (a, b) = password.toByteArray() to than.toByteArray()          // as Windows compares them
    for (i in 0 until minOf(a.size, b.size)) if (a[i] != b[i]) return (a[i].toInt() and 255) > (b[i].toInt() and 255)
    return a.size > b.size
}

/** The two latest passwords that differ: whatever the order in which the files are read, they are the same two. */
private fun Login.take(password: String, stamp: String): Login = when {
    password.isEmpty() || stamp.isEmpty() -> this
    password == this.password -> copy(stamp = maxOf(this.stamp, stamp))
    later(stamp, password, this.stamp, this.password) -> copy(password = password, stamp = stamp, old = this.password, oldStamp = this.stamp)
    password == old -> copy(oldStamp = maxOf(oldStamp, stamp))
    later(stamp, password, oldStamp, old) -> copy(old = password, oldStamp = stamp)
    else -> this
}

/** Takes in what the others have. True: this is another list now and has to be kept before it is told to them. */
fun SyncLogins.merge(others: List<SyncLogins>, clock: SyncClock, now: Long): Boolean {
    var different = false
    val until = TreeMap<String, String>()
    fun gone(key: String, stamp: String) { until[key] = maxOf(until[key].orEmpty(), stamp) }
    for (o in others) {
        for (e in o.list) { clock.seen(e.stamp); clock.seen(e.oldStamp) }
        for ((key, r) in o.gone) { clock.seen(r.stamp); gone(key, r.stamp) }
    }
    // The time of what was done here: that of the act, unless it has to be after something that was known then.
    fun stamp(ms: Long, after: String): String {
        val s = stampAt(ms, clock.device)
        if (ms > now || s <= after) return clock.tick(now)
        clock.seen(s)
        return s
    }
    for (entry in gone) {
        val r = entry.value
        if (r.changed != 0L) { entry.setValue(SyncRemoval(stamp(r.changed, maxOf(r.stamp, r.before)))); different = true }
        gone(entry.key, entry.value.stamp)
    }
    val all = TreeMap<String, Login>()
    for (o in others) for (e in o.list) {
        val end = until[e.key].orEmpty()
        if (e.stamp <= end) continue
        val m = (all[e.key] ?: Login(e.origin, e.name, "")).take(e.password, e.stamp)
        all[e.key] = if (e.oldStamp > end) m.take(e.old, e.oldStamp) else m
    }
    val result = mutableListOf<Login>()
    for (mine in list) {
        val end = until[mine.key].orEmpty()
        var e = mine
        var theirs = all[mine.key]
        if (!joined && e.stamp.isEmpty()) {
            // This device brings it along. The one that was used later counts, and from now on, so that the other one
            // is kept its 30 days.
            e = e.copy(stamp = stamp(if (e.changed != 0L) e.changed else maxOf(1, e.used), end))
            if (theirs != null && theirs.password != e.password) {
                if (e.stamp > theirs.stamp) e = e.copy(stamp = clock.tick(now)) else theirs = theirs.copy(stamp = clock.tick(now))
            }
        } else if (e.changed != 0L || e.stamp.isEmpty()) e = e.copy(stamp = stamp(if (e.changed != 0L) e.changed else e.used, e.stamp))
        e = e.copy(changed = 0)
        if (e.stamp <= end) { different = true; continue }
        if (theirs != null) {
            e = e.take(theirs.password, theirs.stamp).take(theirs.old, theirs.oldStamp)
            all.remove(mine.key)
        }
        if (e.oldStamp <= end) e = e.copy(old = "", oldStamp = "")
        different = different || e != mine
        result += e
    }
    if (all.isNotEmpty()) { result += all.values; different = true }
    if (result != list.toList()) { list.clear(); list.addAll(result) }
    different = different || !joined
    joined = true
    for ((key, stamp) in until) {
        if (stamp.isEmpty() || syncStampMs(stamp) + KEEP_REMOVED < now) { different = gone.remove(key) != null || different; continue }
        val r = gone[key] ?: SyncRemoval()
        if (r.stamp != stamp) { gone[key] = r.copy(stamp = stamp); different = true }
    }
    return prune(now) || different
}

// ---- as text

private fun quote(text: String) = buildString(text.length + 2) {
    append('"')
    for (c in text) when {
        c == '"' || c == '\\' -> append('\\').append(c)
        c < ' ' -> append("\\u").append(c.code.toString(16).padStart(4, '0'))
        else -> append(c)
    }
    append('"')
}

/** The same list is the same text. */
fun syncLoginsToJson(l: SyncLogins): String =
    l.list.filter { it.stamp.isNotEmpty() }.sortedBy { it.key }.joinToString(",\n", "{\"v\":1,\"logins\":[", "],") { e ->
        (listOf(e.origin, e.name, e.password, e.stamp) + if (e.old.isEmpty()) emptyList() else listOf(e.old, e.oldStamp)).joinToString(",", "[", "]", transform = ::quote)
    } + l.gone.entries.filter { it.value.stamp.isNotEmpty() }.joinToString(",", "\"gone\":{", "}}") { (key, r) -> quote(key) + ":" + quote(r.stamp) }

private fun isOrigin(text: String): Boolean {
    val host = if (text.startsWith("https://")) text.substring(8) else if (text.startsWith("http://")) text.substring(7) else return false
    return host.isNotEmpty() && text.toByteArray().size <= 300 && host.none { it <= ' ' || it in "/\\@?#" || it.code == 127 }
}

/** What makes no sense is left out. */
fun syncLoginsFrom(json: JSONObject): SyncLogins {
    val l = SyncLogins()
    val list = json.optJSONArray("logins") ?: JSONArray()
    for (i in 0 until list.length()) {
        val e = list.optJSONArray(i) ?: continue
        if (e.length() != 4 && e.length() != 6) continue
        val one = Login(e.optString(0), e.optString(1), e.optString(2), 0, e.optString(3), 0, e.optString(4), e.optString(5))
        fun size(text: String) = text.toByteArray().size
        if (!isOrigin(one.origin) || size(one.name) > 4000 || one.password.isEmpty() || size(one.password) > 40000 || one.stamp.isEmpty() || !syncStampOk(one.stamp) ||
            size(one.old) > 40000 || !syncStampOk(one.oldStamp) || one.old.isEmpty() != one.oldStamp.isEmpty()) continue
        l.list += one
    }
    val gone = json.optJSONObject("gone") ?: JSONObject()
    for (key in gone.keys()) gone.optString(key).let { if (key.length == 32 && it.isNotEmpty() && syncStampOk(it)) l.gone[key] = SyncRemoval(it) }
    return l
}
