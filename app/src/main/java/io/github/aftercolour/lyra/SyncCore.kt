package io.github.aftercolour.lyra

import org.json.JSONArray
import org.json.JSONObject
import java.util.TreeMap

// The devices, their files on the drive, and how a device joins or leaves. Lyra for Windows has the same in
// src/sync/SyncCore.cpp. The files, all sealed, with names that say nothing about the contents:
//   dev-<device>             what this device knows: its name, all bookmarks and settings. Only it writes the file (and the device
//                            that changes the key, once, for the others).
//   tabs-<device>            its open tabs: a small file, they change all the time
//   hist-<device>            the pages it has visited; written anew now and then
//   hnew-<device>            those since then, and the pages removed from the history
//   pass-<device>            the passwords, only when the user shares them; its size tells little of how many
//   key-<old key>-<new key>  a device was removed: the new key, wrapped for each of the others
//   send-<device>-<random>   a page sent to that device, which removes the file
//   pair-<id>-a, b, n, c     a device is being connected; gone after that

enum class SyncTrouble { OFFLINE, SIGNED_OUT, FULL, FAILED, /** This device was disconnected by another. */ REMOVED,
    ALREADY_THERE, NOTHING_THERE, WRONG_CODE, /** It was the code until a device was removed. */ OLD_CODE }

class SyncFailure(val why: SyncTrouble) : Exception(why.name)

/** [version] changes with the contents. */
data class SyncFile(val id: String, val name: String, val version: String, val modified: Long)

/** Its functions throw a [SyncFailure]. */
interface SyncDrive {
    fun list(): List<SyncFile>
    fun read(file: SyncFile): ByteArray
    /** Replaces the file [id], or makes a new one. */
    fun write(id: String?, name: String, data: ByteArray): SyncFile
    /** Fine when it is gone already. */
    fun delete(id: String)
}

/** Whether a file could be one of ours. A drive that the user can put things on lists no others: they are left alone. */
fun isSyncFile(name: String) = listOf("dev-", "tabs-", "hist-", "hnew-", "pass-", "key-", "send-", "pair-").any(name::startsWith) && name.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }

data class SyncedTab(val title: String, val url: String)
class SyncSent(val url: String, val title: String, val from: String)

class SyncPeer(val id: String) {
    var name = ""
    var kind = ""
    var pub = ByteArray(0)
    var seen = 0L
    var tabs = emptyList<SyncedTab>()
    var bookmarks = emptyList<SyncRecord>()
    /** Of the files this was read from. */
    var version = ""
    var tabsVersion = ""
    var settings = emptyMap<String, SyncChoice>()
    // The history: hist- and hnew-. Taken over by mergeHistory, which then notes the versions.
    var historyVersion = NONE
    var historyNext = NONE
    var visits = emptyList<Pair<String, SyncVisit>>()
    var gone = emptyMap<String, Long>()
    val historyWaits get() = historyVersion != historyNext
    /** The passwords, taken over by mergePasswords and not kept here after that. */
    var passwordsVersion = ""
    var logins = SyncLogins()

    fun copy() = SyncPeer(id).also { it.name = name; it.kind = kind; it.pub = pub; it.seen = seen; it.tabs = tabs; it.bookmarks = bookmarks; it.version = version; it.tabsVersion = tabsVersion
        it.settings = settings; it.historyVersion = historyVersion; it.historyNext = historyNext; it.visits = visits; it.gone = gone
        it.passwordsVersion = passwordsVersion; it.logins = logins }

    companion object { val NONE = listOf("", "") }
}

private val HISTORY = listOf("hist-", "hnew-")
/** The files of a device. */
private val PARTS = listOf("dev-", "tabs-", "hist-", "hnew-", "pass-")

private const val DAY = 24L * 3600 * 1000
/** Two devices removed "at the same time". */
private const val TOGETHER = 3600L * 1000

/** The same name can be there twice (a write whose answer was lost, repeated): the later one counts. */
private fun List<SyncFile>.newest(name: String) = filter { it.name == name }.maxWithOrNull(compareBy({ it.modified }, { it.id }))

private fun wrapKey(priv: ByteArray, pub: ByteArray, old: ByteArray) = syncShared(priv, pub)?.let { syncDerive(it + old, "lyra sync wrap", SYNC_SECRET) }

private fun jsonOf(data: ByteArray?) = data?.let { runCatching { JSONObject(String(it)) }.getOrNull() }

/** Not for two threads at once. */
class SyncCore {
    var secret: ByteArray? = null
        private set
    private var before: ByteArray? = null
    var id = ""
        private set
    private var priv = ByteArray(0)
    val pub: ByteArray get() = priv.copyOf(65)
    var name = ""
    var kind = "phone"
    var state = SyncState()
        private set
    var clock = SyncClock()
        private set
    val peers = TreeMap<String, SyncPeer>()
    var settings = SyncSettings()
        private set
    /** The user's choice, set before each round. */
    var shareHistory = false
    var shareSettings = false
    var sharePasswords = false
    /** After [push]: the new [SyncHistory.base], if not 0. */
    var historyBase = 0L
    /** Pages sent to this device: the caller takes them out. */
    val received = mutableListOf<SyncSent>()

    private var files = mutableListOf<SyncFile>()
    /** What our files hold. */
    private var pushed = ""
    private var pushedTabs = ""
    private var pushedAt = 0L
    /** When the key was changed last. */
    private var followedAt = 0L
    /** The key our files with the history are under, and the devices at the last merge. */
    private var historyKey = ""
    private var historyPeers = ""
    private var planAll = ""
    private var planNew = ""
    private var pushedNew = ""
    private var goneSent = ""
    private var goneNow = ""
    private var planAt = 0L
    private var historyAt = 0L
    private var planPasswords: ByteArray? = null
    private var pushedPasswords = ""

    val on: Boolean get() = secret != null
    val code: String get() = secret?.let(::syncCodeOf).orEmpty()

    private fun put(drive: SyncDrive, name: String, sealed: ByteArray) {
        val old = files.newest(name)
        val written = drive.write(old?.id, name, sealed)
        files.remove(old)
        files += written
    }

    private fun begin(secret: ByteArray?) {
        id = if (secret == null) "" else syncHex(syncRandom(8))
        priv = if (secret == null) ByteArray(0) else syncNewKeyPair()
        clock = SyncClock(id.take(8))
        state = SyncState()
        peers.clear()
        received.clear()
        files.clear()
        before = null
        pushed = ""
        pushedTabs = ""
        pushedAt = 0
        followedAt = 0
        settings = SyncSettings()
        historyKey = ""; historyPeers = ""; planAll = ""; planNew = ""; pushedNew = ""; goneSent = ""
        historyBase = 0; planAt = 0; historyAt = 0
        planPasswords = null; pushedPasswords = ""
        this.secret = secret
    }

    /** This device has no part in it any more. */
    fun forget() = begin(null)

    fun create(drive: SyncDrive) {
        val there = drive.list()
        if (there.any { it.name.startsWith("dev-") }) throw SyncFailure(SyncTrouble.ALREADY_THERE)
        begin(syncRandom(SYNC_SECRET))
        files += there
    }

    fun join(drive: SyncDrive, new: ByteArray) {
        if (new.size != SYNC_SECRET) throw SyncFailure(SyncTrouble.WRONG_CODE)
        val there = drive.list()
        if (there.any { it.name.startsWith("key-" + syncHex(syncKeyId(new)) + "-") }) throw SyncFailure(SyncTrouble.OLD_CODE)
        val devices = there.filter { it.name.startsWith("dev-") }
        if (devices.isEmpty()) throw SyncFailure(SyncTrouble.NOTHING_THERE)
        if (devices.none { syncOpen(new, it.name, drive.read(it)) != null }) throw SyncFailure(SyncTrouble.WRONG_CODE)
        begin(new)
        files += there
    }

    /** Off again. With [everything], nothing stays on the drive. Returns whether this was the only device. */
    fun leave(drive: SyncDrive, everything: Boolean): Boolean {
        val there = drive.list()
        val own = "dev-$id"
        // The last device leaves its file, or what is to be kept would be gone.
        val others = there.any { it.name.startsWith("dev-") && it.name != own }
        for (f in there) if (everything || (others && f.name in PARTS.map { it + id }) || f.name.startsWith("send-$id-")) drive.delete(f.id)
        forget()
        return !others
    }

    /**
     * Another device was removed: on to the new key. Were two removed at the same time by two devices, everybody takes the
     * smaller key, also those who already followed the other one.
     */
    private fun followKeys(drive: SyncDrive, now: Long) {
        repeat(100) { if (!followKey(drive, now)) return }
        throw SyncFailure(SyncTrouble.FAILED)
    }

    private class Way(val name: String, val by: String, val fresh: ByteArray?, val receivers: Set<String>)

    /**
     * The removed one still has the old key and may put files under it there, with any date. So a file counts by what it
     * proves: 0, a device this one knows made it (only that one can wrap a key for this device); 1, this device is not among
     * the receivers; 2, a device this one does not know yet made it. The last two prove nothing: only without one of the
     * first, and once a key was followed, 1 only when it came together with that and 2 never.
     */
    private fun followKey(drive: SyncDrive, now: Long): Boolean {
        val current = secret ?: return false
        for (from in listOfNotNull(before, current)) {
            val again = from !== current                              // instead of the key followed before
            val start = "key-" + syncHex(syncKeyId(from)) + "-"
            val present = start + syncHex(syncKeyId(current))
            val followed = if (again) files.newest(present) else null
            val best = arrayOfNulls<Way>(3)
            for (f in files) {
                if (!f.name.startsWith(start) || (again && f.name >= present)) continue
                val v = jsonOf(syncOpen(from, f.name, drive.read(f))) ?: continue
                val by = v.optString("by")
                val theirs = syncUnbase64(v.optString("pub"))
                val peer = peers[by]?.takeIf { it.pub.isNotEmpty() }
                if (by == id || (peer != null && !peer.pub.contentEquals(theirs))) continue
                val wraps = v.optJSONObject("for") ?: JSONObject()
                val mine = wraps.optString(id)
                val fresh = if (mine.isEmpty()) null else wrapKey(priv, theirs, from)?.let { syncOpen(it, f.name + "/" + id, syncUnbase64(mine)) }
                if (mine.isNotEmpty() && (fresh?.size != SYNC_SECRET || f.name != start + syncHex(syncKeyId(fresh)))) continue
                val kind = if (fresh == null) 1 else if (peer != null) 0 else 2
                if (again && (kind == 2 || (kind == 1 && (followed == null || f.modified > followed.modified + TOGETHER)))) continue
                if (best[kind].let { it == null || f.name < it.name }) best[kind] = Way(f.name, by, fresh, peers.keys.filterTo(HashSet(), wraps::has))
            }
            val way = best.firstOrNull { it != null } ?: continue
            val fresh = way.fresh ?: throw SyncFailure(SyncTrouble.REMOVED)
            before = from
            secret = fresh
            followedAt = now
            // Those who are not among the receivers are the removed ones.
            peers.keys.removeAll { it != way.by && it !in way.receivers }
            peers.values.forEach { it.version = ""; it.tabsVersion = ""; it.passwordsVersion = ""; it.historyVersion = SyncPeer.NONE; it.historyNext = SyncPeer.NONE }
            pushed = ""
            pushedTabs = ""
            return true
        }
        return false
    }

    /** Makes a new key. If that fails once the others follow it, [peers] has the device no more all the same. */
    fun removeDevice(drive: SyncDrive, device: String, now: Long) {
        fetch(drive, now)                                 // with the latest of the others
        val old = secret ?: return
        val fresh = syncRandom(SYNC_SECRET)
        val name = "key-" + syncHex(syncKeyId(old)) + "-" + syncHex(syncKeyId(fresh))
        val wraps = JSONObject()
        val theirs = mutableListOf<Pair<String, ByteArray>>()       // the others' files under the new key
        for ((other, p) in peers) {
            if (other == device) continue
            wraps.put(other, syncBase64(syncSeal(wrapKey(priv, p.pub, old) ?: continue, "$name/$other", fresh)))
            for (part in PARTS) {
                val f = files.newest(part + other) ?: continue
                syncOpen(old, f.name, drive.read(f))?.let { theirs += f.name to syncSeal(fresh, f.name, it) }
            }
        }
        // From here on the others follow; what fails later is made good by the devices themselves.
        put(drive, name, syncSeal(old, name, JSONObject().put("v", 1).put("by", id).put("pub", syncBase64(pub)).put("for", wraps).toString().toByteArray()))
        before = old
        secret = fresh
        followedAt = now
        peers.remove(device)
        pushed = ""
        pushedTabs = ""
        var failure: SyncFailure? = null
        fun attempt(what: () -> Unit) { try { what() } catch (e: SyncFailure) { failure = e } }
        for ((file, sealed) in theirs) attempt { put(drive, file, sealed) }
        for (f in files) if (f.name in PARTS.map { it + device } || f.name.startsWith("send-$device-")) attempt { drive.delete(f.id) }
        failure?.let { throw it }
    }

    private fun readDevice(drive: SyncDrive, file: SyncFile, peer: SyncPeer) {
        val data = drive.read(file)
        peer.version = file.version                       // not readable: not again until it changes
        val v = jsonOf(syncOpen(secret ?: return, file.name, data)) ?: return
        if (v.optString("id") != peer.id) return
        peer.name = v.optString("name")
        peer.kind = v.optString("kind")
        if (peer.pub.isEmpty()) peer.pub = syncUnbase64(v.optString("pub"))
        peer.bookmarks = v.optJSONArray("bookmarks")?.let(::syncRecordsFrom).orEmpty()
        peer.settings = v.optJSONObject("settings")?.let(::syncChoicesFrom).orEmpty()
    }

    private fun readHistory(drive: SyncDrive, file: SyncFile, part: Int, peer: SyncPeer) {
        val data = drive.read(file)
        peer.historyNext = peer.historyNext.toMutableList().also { it[part] = file.version }
        val v = jsonOf(syncOpen(secret ?: return, file.name, data)) ?: return
        v.optJSONArray("visits")?.let { peer.visits += syncVisitsFrom(it, peer.id) }
        v.optJSONObject("gone")?.let { for ((key, until) in syncGoneFrom(it)) peer.gone += key to maxOf(until, peer.gone[key] ?: 0) }
    }

    private fun readPasswords(drive: SyncDrive, file: SyncFile, peer: SyncPeer) {
        val data = drive.read(file)
        peer.passwordsVersion = file.version
        peer.logins = jsonOf(syncOpen(secret ?: return, file.name, data))?.let(::syncLoginsFrom) ?: SyncLogins()
    }

    private fun readTabs(drive: SyncDrive, file: SyncFile, peer: SyncPeer) {
        val data = drive.read(file)
        peer.tabsVersion = file.version
        val v = jsonOf(syncOpen(secret ?: return, file.name, data)) ?: return
        peer.seen = v.optLong("seen")
        val list = v.optJSONArray("tabs") ?: JSONArray()
        peer.tabs = List(list.length()) { list.optJSONObject(it) }.filterNotNull().map { SyncedTab(it.optString("t"), it.optString("u")) }
    }

    /** The files that a round here would read, with their versions. */
    private fun marks(list: List<SyncFile>) = list.mapNotNull {
        when {
            it.name.startsWith("pair-") || it.name.startsWith("send-") && !it.name.startsWith("send-$id-") -> null
            !sharePasswords && it.name.startsWith("pass-") || !shareHistory && HISTORY.any(it.name::startsWith) -> null
            it.name == "dev-$id" -> it.name                          // gone: this device was removed
            PARTS.any { part -> it.name == part + id } -> null
            else -> it.name + " " + it.version
        }
    }.sorted()

    /** Between two rounds: whether another device has written something since the last one. One request, nothing is read. */
    fun look(drive: SyncDrive) = secret != null && marks(drive.list()) != marks(files)

    /** The first part of a round; [merge] and [push] follow. */
    fun fetch(drive: SyncDrive, now: Long) {
        files = drive.list().toMutableList()
        followKeys(drive, now)
        val there = TreeMap<String, SyncPeer>()
        for (f in files) {
            if (!f.name.startsWith("dev-") || f.name == "dev-$id" || f !== files.newest(f.name)) continue
            val p = f.name.substring(4).let { peers[it]?.copy() ?: SyncPeer(it) }
            if (p.version != f.version) readDevice(drive, f, p)
            files.newest("tabs-" + p.id)?.let { if (it.version != p.tabsVersion) readTabs(drive, it, p) }
            if (shareHistory) for ((part, start) in HISTORY.withIndex())
                files.newest(start + p.id)?.let { if (it.version != p.historyNext[part]) readHistory(drive, it, part, p) }
            if (sharePasswords) files.newest("pass-" + p.id)?.let { if (it.version != p.passwordsVersion) readPasswords(drive, it, p) }
            // One whose file cannot be read (it does not have the new key yet) is known by its name from before, or not shown.
            if (p.pub.isNotEmpty()) there[p.id] = p
        }
        peers.clear()
        peers += there
        for (f in files.toList()) {
            if (f.name.startsWith("pair-") && f.modified != 0L && f.modified + DAY < now) drive.delete(f.id)
            // Of a device that was disconnected by a Lyra that did not know of these files.
            if ((HISTORY + "pass-").any(f.name::startsWith) && f.modified != 0L && f.modified + DAY < now && f.name.substring(5) != id && files.newest("dev-" + f.name.substring(5)) == null) drive.delete(f.id)
            if (!f.name.startsWith("send-$id-")) continue
            val data = drive.read(f)
            // Under the key before this one only shortly after the change: the removed device still has it.
            val open = listOfNotNull(secret, before.takeIf { now <= followedAt + TOGETHER }).firstNotNullOfOrNull { syncOpen(it, f.name, data) }
            if (open == null && f.modified + 30 * DAY > now) continue       // under a key still to come
            drive.delete(f.id)                            // first, or it would come twice
            jsonOf(open)?.let { received += SyncSent(it.optString("u"), it.optString("t"), it.optString("from")) }
        }
    }

    /** What this device has to show, or null if that is [items]. */
    fun merge(items: List<SyncItem>, now: Long, newId: () -> Long) =
        syncMerge(state, items, peers.values.map { it.bookmarks }, clock, now, newId) { syncHex(syncRandom(8)) }

    /** Between [fetch] and [push], when they are shared. Returns what to set; then [SyncSettings.set]. */
    fun mergeSettings(values: Map<String, String>, usual: Map<String, String>, now: Long) = settings.merge(values, usual, peers.values.map { it.settings }, clock, now)

    // ---- the passwords

    /** Between [fetch] and [push], when they are shared and could be read here; without it [push] leaves them as they are.
     *  True when [l] changed: it has to be kept, or [keepPasswords] called. */
    fun mergePasswords(l: SyncLogins, now: Long): Boolean {
        val others = peers.values.map { p -> p.logins.also { p.logins = SyncLogins() } }
        val changed = l.merge(others, clock, now)
        val text = syncLoginsToJson(l).toByteArray()
        // Blanks up to the next 4 KB: the drive cannot tell from the size that a password was added.
        planPasswords = text.copyOf((text.size / 4096 + 1) * 4096).also { it.fill(' '.code.toByte(), text.size) }
        return changed
    }

    /** Nothing is told to the others this time. */
    fun keepPasswords() { planPasswords = null }

    private fun dropOwn(drive: SyncDrive, name: String) {
        for (f in files.toList()) if (f.name == name) { drive.delete(f.id); files.remove(f) }
    }

    private fun pushPasswords(drive: SyncDrive, secret: ByteArray) {
        val file = "pass-$id"
        if (!sharePasswords) {
            for (p in peers.values) { p.logins = SyncLogins(); p.passwordsVersion = "" }
            planPasswords = null
            return dropOwn(drive, file)
        }
        val plan = planPasswords ?: return
        val hash = syncHex(syncSha256(secret, plan))
        if (hash != pushedPasswords || files.newest(file) == null) {
            put(drive, file, syncSeal(secret, file, plan))
            pushedPasswords = hash
        }
        planPasswords = null
    }

    // ---- the history

    private fun peerNames() = peers.keys.joinToString("") { "$it " }
    private fun keyName() = secret?.let { syncHex(syncKeyId(it)) }.orEmpty()

    /** There is something for [mergeHistory], whatever happened here. */
    val historyWaits get() = shareHistory && (historyPeers != peerNames() || historyKey != keyName() || peers.values.any { it.historyWaits } || HISTORY.any { files.newest(it + id) == null })

    /** True when [h] changed. */
    fun mergeHistory(h: SyncHistory, now: Long): Boolean {
        var changed = false
        for (p in peers.values) changed = h.remove(p.gone, now) || changed
        for (p in peers.values) {
            changed = h.add(p.visits, now) || changed
            p.visits = emptyList()
            p.gone = emptyMap()
            p.historyVersion = p.historyNext
        }
        // One device is enough to go on with the pages of one that left.
        if (peers.keys.all { id < it }) changed = h.adopt(peers.keys) || changed
        historyPeers = peerNames()
        return changed
    }

    /** What [push] has to write; false: later, it was just written. */
    fun planHistory(h: SyncHistory, now: Long): Boolean {
        planAll = ""
        planNew = ""
        val gone = syncGoneToJson(h.gone).toString()
        // The title of a page comes a little after the visit: the last minutes before the base are told again.
        var latest = if (h.base != 0L) h.visitsToJson(h.base - 10 * 60_000) else JSONArray()
        val all = h.base == 0L || latest.length() > 300 || historyKey != keyName() || files.newest("hist-$id") == null
        if (!all && files.newest("hnew-$id") != null && gone == goneSent && now - historyAt < 5 * 60_000) return false
        if (all) {
            planAll = JSONObject().put("v", 1).put("visits", h.visitsToJson(0)).toString()
            planAt = now
            latest = JSONArray()
        }
        planNew = JSONObject().put("v", 1).put("gone", JSONObject(gone)).put("visits", latest).toString()
        goneNow = gone
        return true
    }

    private fun pushHistory(drive: SyncDrive, secret: ByteArray, now: Long) {
        val all = "hist-$id"
        val latest = "hnew-$id"
        if (!shareHistory) {
            dropOwn(drive, all)
            dropOwn(drive, latest)
            // Turned on again it reads everything anew.
            for (p in peers.values) { p.visits = emptyList(); p.gone = emptyMap(); p.historyVersion = SyncPeer.NONE; p.historyNext = SyncPeer.NONE }
            historyKey = ""
            return
        }
        if (planAll.isNotEmpty()) {
            put(drive, all, syncSeal(secret, all, planAll.toByteArray()))
            historyBase = planAt
            historyKey = keyName()
            planAll = ""
        }
        if (planNew.isEmpty()) return
        val hash = syncHex(syncSha256(secret, planNew.toByteArray()))
        if (hash != pushedNew || files.newest(latest) == null) {
            put(drive, latest, syncSeal(secret, latest, planNew.toByteArray()))
            pushedNew = hash
            historyAt = now
        }
        goneSent = goneNow
        planNew = ""
    }

    fun push(drive: SyncDrive, tabs: List<SyncedTab>, now: Long) {
        historyBase = 0
        val secret = secret ?: return
        val about = "dev-$id"
        val open = "tabs-$id"
        fun hash(text: String) = syncHex(syncSha256(secret, text.toByteArray()))
        val json = JSONObject().put("v", 1).put("id", id).put("name", name).put("kind", kind).put("pub", syncBase64(pub))
            .put("bookmarks", syncRecordsToJson(state.records.values)).also { if (shareSettings) it.put("settings", syncChoicesToJson(settings.choices)) }.toString()
        if (hash(json) != pushed || files.newest(about) == null) {
            put(drive, about, syncSeal(secret, about, json.toByteArray()))
            pushed = hash(json)
        }
        val list = JSONArray()
        tabs.forEach { list.put(JSONObject().put("t", it.title).put("u", it.url)) }
        // Also when nothing changed, once an hour: the others show when this device was last here.
        if (hash(list.toString()) != pushedTabs || files.newest(open) == null || now - pushedAt > DAY / 24) {
            put(drive, open, syncSeal(secret, open, JSONObject().put("v", 1).put("seen", now).put("tabs", list).toString().toByteArray()))
            pushedTabs = hash(list.toString())
            pushedAt = now
        }
        pushPasswords(drive, secret)
        pushHistory(drive, secret, now)
    }

    fun send(drive: SyncDrive, device: String, page: SyncedTab) {
        val file = "send-$device-" + syncHex(syncRandom(6))
        drive.write(null, file, syncSeal(secret ?: return, file, JSONObject().put("u", page.url).put("t", page.title).put("from", name).toString().toByteArray()))
    }

    /** To be kept, encrypted, on this device. The tabs and bookmarks of the others are read again. */
    fun save(): JSONObject {
        val links = JSONArray()
        for ((local, link) in state.links) links.put(JSONArray().put(local).put(link.id).put(link.parent))
        val others = JSONArray()
        for (p in peers.values) others.put(JSONObject().put("id", p.id).put("name", p.name).put("kind", p.kind).put("pub", syncBase64(p.pub)).put("seen", p.seen).put("h", p.historyVersion[0]).put("hn", p.historyVersion[1]))
        return JSONObject().put("v", 1).put("secret", syncBase64(secret ?: ByteArray(0))).put("before", syncBase64(before ?: ByteArray(0))).put("followed", followedAt).put("id", id)
            .put("priv", syncBase64(priv)).put("name", name).put("clock", clock.last).put("joined", state.joined)
            .put("historyKey", historyKey).put("historyPeers", historyPeers).put("looked", settings.looked).put("here", JSONObject(settings.here)).put("choices", syncChoicesToJson(settings.choices))
            .put("links", links).put("peers", others).put("records", syncRecordsToJson(state.records.values))
    }

    /** Throws if it is none. */
    fun load(json: JSONObject) {
        val key = syncUnbase64(json.getString("secret"))
        val own = syncUnbase64(json.getString("priv"))
        val records = syncRecordsFrom(json.getJSONArray("records"))
        check(key.size == SYNC_SECRET && own.size == 97 && json.getString("id").isNotEmpty())
        begin(null)
        secret = key
        before = syncUnbase64(json.optString("before")).takeIf { it.size == SYNC_SECRET }
        followedAt = json.optLong("followed")
        id = json.getString("id")
        priv = own
        name = json.optString("name")
        clock = SyncClock(id.take(8), json.optString("clock"))
        state.joined = json.optBoolean("joined")
        records.associateByTo(state.records) { it.id }
        val links = json.getJSONArray("links")
        for (i in 0 until links.length()) links.getJSONArray(i).let { state.links[it.getLong(0)] = SyncState.Link(it.getString(1), it.getString(2)) }
        historyKey = json.optString("historyKey")
        historyPeers = json.optString("historyPeers")
        settings.looked = json.optBoolean("looked")
        json.optJSONObject("here")?.let { here -> settings.here = here.keys().asSequence().associateWith(here::optString) }
        json.optJSONObject("choices")?.let { settings.choices += syncChoicesFrom(it) }
        val others = json.getJSONArray("peers")
        for (i in 0 until others.length()) others.getJSONObject(i).let {
            val p = SyncPeer(it.getString("id"))
            p.name = it.optString("name")
            p.kind = it.optString("kind")
            p.pub = syncUnbase64(it.optString("pub"))
            p.seen = it.optLong("seen")
            p.historyVersion = listOf(it.optString("h"), it.optString("hn"))
            p.historyNext = p.historyVersion
            peers[p.id] = p
        }
    }
}

private const val QR_START = "LYRA:"
private const val QR_DIGITS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

private fun to32(data: ByteArray): String {
    val out = StringBuilder()
    var v = 0
    var bits = 0
    for (b in data) {
        v = (v shl 8 or (b.toInt() and 255)) and 0xFFFF
        bits += 8
        while (bits >= 5) { bits -= 5; out.append(QR_DIGITS[v shr bits and 31]) }
    }
    if (bits > 0) out.append(QR_DIGITS[v shl (5 - bits) and 31])
    return out.toString()
}

private fun from32(text: String): ByteArray? {
    var out = ByteArray(0)
    var v = 0
    var bits = 0
    for (c in text) {
        val at = QR_DIGITS.indexOf(c)
        if (at < 0) return null
        v = (v shl 5 or at) and 0xFFFF
        bits += 5
        if (bits >= 8) { bits -= 8; out += (v shr bits).toByte() }
    }
    return out
}

/**
 * Connecting a device. One shows a QR code, the other scans it; either of them may be the one that has the key. Both then
 * show the same two digits, and the one with the key asks its user.
 *   The code holds a random password (it opens the files of this pairing), the hash of the public key of the one that
 * shows it, so the scanning side knows whom it talks to, and where the drive is. The other way round the two digits tell: they come from both public
 * keys and a number that the showing side gives away only after it has seen the other's key, so nobody can try keys until
 * the digits match.
 */
class SyncPairing private constructor(me: SyncCore, private val shows: Boolean, private var password: ByteArray, private val until: Long, private val where: String = "") {
    enum class Step { WAITING, CONFIRM, APPROVE, DONE, FAILED }
    enum class Trouble { DRIVE, BAD_CODE, OTHER_ACCOUNT, NOBODY_HAS_KEY, TWO_KEYS, EXPIRED }

    var step = Step.WAITING
        private set
    var trouble: Trouble? = null
        private set
    var otherName = ""
        private set
    /** Once it is done, if this device was to join. */
    var newSecret: ByteArray? = null
        private set
    var number = -1
        private set

    private val secret = me.secret
    private val name = me.name
    private val kind = me.kind
    private val priv = syncNewKeyPair()
    private val pub = priv.copyOf(65)
    private val id get() = syncHex(syncSha256("lyra pair".toByteArray(), password).copyOf(8))
    private var otherPub = ByteArray(0)
    private var otherKey = ""
    private var nonce = ByteArray(0)
    private val mine = mutableListOf<String>()

    /** What the code says. */
    val qr get() = QR_START + to32(byteArrayOf(1) + password + syncSha256(pub).copyOf(16) + where.toByteArray())

    private fun file(part: String) = "pair-$id-$part"
    private fun between() = wrapKey(priv, otherPub, password)
    private fun hello() = JSONObject().put("v", 1).put("pub", syncBase64(pub)).put("name", name).put("kind", kind)
        .put("key", secret?.let { syncHex(syncKeyId(it)) }.orEmpty())

    private fun put(drive: SyncDrive, part: String, key: ByteArray, json: JSONObject) {
        mine += drive.write(null, file(part), syncSeal(key, file(part), json.toString().toByteArray())).id
    }

    private fun get(drive: SyncDrive, files: List<SyncFile>, part: String, key: ByteArray): JSONObject? =
        files.newest(file(part))?.let { jsonOf(syncOpen(key, it.name, drive.read(it))) }

    private fun fail(why: Trouble) { step = Step.FAILED; trouble = why }

    private fun meet(json: JSONObject): Boolean {
        otherPub = syncUnbase64(json.optString("pub"))
        otherName = json.optString("name")
        otherKey = json.optString("key")
        if (between() == null) return false
        if (secret == null && otherKey.isEmpty()) fail(Trouble.NOBODY_HAS_KEY)
        else if (secret != null && otherKey.isNotEmpty()) fail(Trouble.TWO_KEYS)
        return true
    }

    private fun digits() {
        val h = syncSha256("lyra digits".toByteArray(), if (shows) pub else otherPub, if (shows) otherPub else pub, nonce)
        number = ((h[0].toInt() and 255 shl 16) or (h[1].toInt() and 255 shl 8) or (h[2].toInt() and 255)) % 100
        step = if (secret == null) Step.APPROVE else Step.CONFIRM
    }

    private fun begin(drive: SyncDrive, text: String?) {
        if (text == null) {
            nonce = syncRandom(16)
            return put(drive, "a", password, hello())
        }
        val code = inside(text) ?: return fail(Trouble.BAD_CODE)
        password = code.copyOfRange(1, 17)
        val files = drive.list()
        val json = get(drive, files, "a", password) ?: return fail(Trouble.OTHER_ACCOUNT)
        if (files.newest(file("b")) != null) return fail(Trouble.EXPIRED)            // the code was used already
        if (!meet(json) || !syncSha256(otherPub).copyOf(16).contentEquals(code.copyOfRange(17, 33))) return fail(Trouble.BAD_CODE)
        if (step != Step.FAILED) put(drive, "b", password, hello())
    }

    /** Every two seconds until it is done or has failed. While it is to confirm, this device asks "is it [number] there?" and calls [allow]. */
    fun poll(drive: SyncDrive, now: Long) {
        if (step == Step.DONE || step == Step.FAILED) return
        if (now > until) return fail(Trouble.EXPIRED)
        if (step == Step.CONFIRM) return
        val files = drive.list()
        if (step == Step.WAITING && shows) {
            val json = get(drive, files, "b", password) ?: return
            if (!meet(json)) return fail(Trouble.BAD_CODE)
            if (step == Step.FAILED) return
            put(drive, "n", between() ?: return, JSONObject().put("n", syncBase64(nonce)))
            return digits()
        }
        val key = between() ?: return fail(Trouble.BAD_CODE)
        if (step == Step.WAITING) {
            if (files.newest(file("a")) == null) return fail(Trouble.EXPIRED)        // the other side gave up
            nonce = syncUnbase64((get(drive, files, "n", key) ?: return).optString("n"))
            return if (nonce.size == 16) digits() else fail(Trouble.BAD_CODE)
        }
        // The other one's user has to say yes.
        val json = get(drive, files, "c", key)
        if (json == null) {
            if (files.newest(file(if (shows) "b" else "a")) == null) fail(Trouble.EXPIRED)
            return
        }
        val fresh = syncUnbase64(json.optString("s"))
        if (fresh.size != SYNC_SECRET || syncHex(syncKeyId(fresh)) != otherKey) return fail(Trouble.BAD_CODE)
        newSecret = fresh
        step = Step.DONE
    }

    fun allow(drive: SyncDrive) {
        if (step != Step.CONFIRM) throw SyncFailure(SyncTrouble.FAILED)
        put(drive, "c", between() ?: return, JSONObject().put("s", syncBase64(secret ?: return)))
        // Its own files stay until the other device has the key: then that one clears up.
        step = Step.DONE
        mine.clear()
    }

    /** Removes the files of this pairing. */
    fun end(drive: SyncDrive) {
        if (step == Step.DONE && newSecret != null) for (f in drive.list()) if (f.name.startsWith("pair-$id-")) drive.delete(f.id)
        mine.forEach(drive::delete)
        mine.clear()
    }

    companion object {
        private const val LASTS = 5L * 60 * 1000

        /** What a code says, if it is one. */
        private fun inside(text: String): ByteArray? =
            if (text.startsWith(QR_START)) from32(text.substring(QR_START.length))?.takeIf { it.size > 33 && it[0] == 1.toByte() } else null

        /** Where the drive is: "g" (Google Drive) or "w<address>\n<user>" (WebDAV). Null if [text] is no code. */
        fun whereOf(text: String): String? = inside(text)?.let { String(it, 33, it.size - 33) }

        /** Shows a code. If [me] has no key, this device wants to join. [where] is for a device that is not on the drive yet; never a password. */
        fun show(drive: SyncDrive, me: SyncCore, now: Long, where: String = "g") = SyncPairing(me, true, syncRandom(16), now + LASTS, where).apply { begin(drive, null) }
        fun scan(drive: SyncDrive, me: SyncCore, text: String, now: Long) = SyncPairing(me, false, ByteArray(16), now + LASTS).apply { begin(drive, text) }
    }
}
