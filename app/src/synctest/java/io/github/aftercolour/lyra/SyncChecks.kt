package io.github.aftercolour.lyra

import java.io.File

// Tests of the synchronization, the same as in tests/sync of Lyra for Windows. They are only in a build with -PsyncServer
// and are run on the phone or the emulator:
//   adb push <Lyra for Windows>/tests/sync/vectors.txt /data/local/tmp/
//   adb shell 'CLASSPATH=$(pm path io.github.aftercolour.lyra | cut -d: -f2) app_process / io.github.aftercolour.lyra.SyncChecks /data/local/tmp/vectors.txt'
// The line "digest" has to be the one that "merge_test digest" prints there: both have merged the same to the letter.

object SyncChecks {
    private var failed = 0
    private fun check(good: Boolean, what: () -> String) {
        if (!good) { failed++; println("FAILED " + what() + " at " + Throwable().stackTrace.first { "check" !in it.methodName }) }
    }

    @JvmStatic fun main(args: Array<String>) {
        fun part(name: String, run: () -> Unit) {
            failed = 0
            val start = System.nanoTime()
            try { run() } catch (e: Throwable) { failed++; e.printStackTrace(System.out) }
            println("$name: " + (if (failed == 0) "all checks passed" else "$failed checks failed") + ", ${(System.nanoTime() - start) / 1_000_000} ms")
        }
        part("merge", ::merge)
        part("crypto") { crypto(File(args[0])) }
        part("core", ::core)
        part("places", ::places)
        part("codes", ::codes)
    }

    /** What one phone draws, another reads: small, large, turned and in dark colors. */
    private fun codes() {
        val me = SyncCore().also { it.name = "A" }
        for (size in listOf(3, 5, 9)) for (turn in 0..3) for (dark in listOf(false, true)) {
            val text = SyncPairing.show(Memory(), me, now, "whttps://cloud.example.com/remote.php/webdav/\nanna").qr
            val rows = io.github.aftercolour.lyra.ui.drawCode(text)
            val n = rows.size
            val width = 1280
            val light = ByteArray((width + 32) * 720) { i ->
                val x = (i % (width + 32) - 300).floorDiv(size)
                val y = (i / (width + 32) - 100).floorDiv(size)
                val on = x in 0 until n && y in 0 until n && when (turn) { 0 -> rows[y][x]; 1 -> rows[n - 1 - x][y]; 2 -> rows[n - 1 - y][n - 1 - x]; else -> rows[x][n - 1 - y] }
                (if (on != dark) 40 else 210).toByte()
            }
            check(io.github.aftercolour.lyra.ui.readCode(light, width + 32, width, 720) == text) { "size $size turn $turn dark $dark" }
        }
        check(io.github.aftercolour.lyra.ui.readCode(ByteArray(1280 * 720), 1280, 1280, 720) == null) { "nothing" }
    }

    /** The random numbers of std::mt19937. */
    private class Twister(seed: Int) {
        private val s = IntArray(624)
        private var at = 624
        init { s[0] = seed; for (i in 1 until 624) s[i] = 1812433253 * (s[i - 1] xor (s[i - 1] ushr 30)) + i }
        fun next(): Int {
            if (at == 624) {
                for (i in 0 until 624) {
                    val y = (s[i] and Int.MIN_VALUE) or (s[(i + 1) % 624] and Int.MAX_VALUE)
                    s[i] = s[(i + 397) % 624] xor (y ushr 1) xor (if (y and 1 != 0) 0x9908b0df.toInt() else 0)
                }
                at = 0
            }
            var y = s[at++]
            y = y xor (y ushr 11)
            y = y xor ((y shl 7) and 0x9d2c5680.toInt())
            y = y xor ((y shl 15) and 0xefc60000.toInt())
            return y xor (y ushr 18)
        }
        fun below(n: Int) = Integer.remainderUnsigned(next(), n)
    }
    private var random = Twister(5489)
    private fun rnd(n: Int) = random.below(n)

    private class Device(n: Int) {
        val state = SyncState()
        val clock = SyncClock("dev$n")
        var items = mutableListOf<SyncItem>()
        var nextId = 3L
        var skew = 0L
        var file: String? = null
        var made = 0

        fun named(name: String) = items.find { it.name == name }
        fun at(name: String) = items.indexOfFirst { it.name == name }
        fun add(parent: Long, name: String, folder: Boolean = false, at: Int = -1): Long {
            val id = nextId++
            items.add(if (at < 0 || at > items.size) items.size else at, SyncItem(id, parent, folder, name, if (folder) "" else "https://$name.example/", 1000 + id))
            return id
        }
        fun within(id: Long, folder: Long) = generateSequence(items.find { it.id == id }) { i -> items.find { it.id == i.parent } }.any { it.id == folder }
        fun remove(id: Long) { items = items.filterNot { within(it.id, id) }.toMutableList() }
        fun move(id: Long, parent: Long, at: Int) {
            if (within(parent, id)) return
            val i = items.indexOfFirst { it.id == id }
            val m = items.removeAt(i).copy(parent = parent)
            items.add(minOf(at, items.size), m)
        }
        fun rename(name: String, new: String) { val i = at(name); items[i] = items[i].copy(name = new) }
        fun sync(all: List<Device>, now: Long, every: Boolean = true): Boolean {
            val others = mutableListOf<List<SyncRecord>>()
            for (d in all) if (d !== this && d.file != null && (every || rnd(2) != 0)) others += syncRecordsFrom(org.json.JSONArray(d.file))
            val changed = syncMerge(state, items, others, clock, now + skew, { nextId++ }) { clock.device + "-" + ++made }
            // Folder by folder, as the one for Windows leaves them: the changes below are chosen by the place in the list.
            fun inside(folder: Long): List<SyncItem> = items.filter { it.parent == folder }.flatMap { listOf(it) + if (it.folder) inside(it.id) else emptyList() }
            items = (changed ?: (inside(1) + inside(2))).toMutableList()
            file = syncRecordsToJson(state.records.values).toString()
            return changed != null
        }
        fun tree(folder: Long = 0): String = if (folder == 0L) "F{" + tree(1) + "} B{" + tree(2) + "}" else items.filter { it.parent == folder }.joinToString("") {
            if (it.folder) it.name + "{" + tree(it.id) + "} " else it.name + if (it.url == "https://${it.name}.example/") " " else "(${it.url}) "
        }
    }

    private fun merge() {
        random = Twister(5489)
        for (end in listOf(true, false)) {
            var k = syncBetween("", "")
            repeat(5000) { val n = if (end) syncBetween(k, "") else syncBetween("", k); check(n.isNotEmpty() && (n > k) == end && n != k) { "$k $n" }; k = n }
            check(k.length <= 8) { k }
        }
        val keys = mutableListOf("V")
        repeat(20000) {
            val at = rnd(keys.size + 1)
            val l = if (at > 0) keys[at - 1] else ""
            val r = keys.getOrElse(at) { "" }
            val n = syncBetween(l, r)
            check((l.isEmpty() || l < n) && (r.isEmpty() || n < r) && n.last() != '0') { "'$l' '$n' '$r'" }
            keys.add(at, n)
        }
        cases()
        var hash = -0x340d631b7bdddcdbL                              // FNV-1a
        for (seed in 1..600) if (failed < 5) for (line in random(seed)) for (b in line.toByteArray()) hash = (hash xor (b.toLong() and 255)) * 0x100000001b3L
        println("digest %016x".format(hash))
    }

    private fun two() = listOf(Device(1), Device(2))
    private fun both(d: List<Device>, t: Long) { for (i in 0..2) for (x in d) x.sync(d, t + i) }
    private fun same(d: List<Device>, tree: String) = check(d.all { it.tree() == tree }) { d.joinToString(" | ") { it.tree() } }

    private fun cases() {
        fun started() = two().also { d ->
            val f = d[0].add(2, "Work", true)
            d[0].add(f, "w1"); d[0].add(2, "x"); d[0].add(2, "y"); d[0].add(2, "z")
            both(d, 1000)
        }
        two().let { d ->
            d[0].add(1, "a"); d[0].add(1, "b"); d[0].add(d[0].add(2, "Work", true), "w1")
            d[1].add(1, "b"); d[1].add(1, "c"); d[1].add(1, "a"); val f = d[1].add(2, "Work", true); d[1].add(f, "w2"); d[1].add(f, "w1")
            both(d, 1000)
            same(d, "F{a b c } B{Work{w1 w2 } }")
            val before = d.map { it.file }
            check(!d[0].sync(d, 9000) && !d[1].sync(d, 9000) && before == d.map { it.file }) { "not at rest" }
        }
        listOf(Device(1)).let { d ->                                 // the file with the bookmarks is missing
            d[0].add(1, "a"); d[0].add(1, "b"); d[0].add(d[0].add(2, "Work", true), "w"); d[0].sync(d, 1000)
            val file = d[0].file
            d[0].state.joined = false
            check(!d[0].sync(d, 2000) && d[0].file == file) { d[0].tree() }
            d[0].state.joined = false; d[0].items.clear(); d[0].sync(d, 3000)
            same(d, "F{a b } B{Work{w } }")
        }
        started().let { d ->
            d[0].rename("x", "x2")
            d[1].move(d[1].named("x")!!.id, d[1].named("Work")!!.id, 99)
            both(d, 2000)
            same(d, "F{} B{Work{w1 x2(https://x.example/) } y z }")
        }
        started().let { d ->
            d[0].remove(d[0].named("x")!!.id); d[0].sync(d, 2000)
            d[1].rename("x", "kept"); d[1].sync(d, 3000)
            both(d, 4000)
            check(d.all { it.named("kept") != null }) { d[0].tree() }
        }
        started().let { d ->
            d[0].remove(d[0].named("Work")!!.id)
            d[1].add(d[1].named("Work")!!.id, "new")
            both(d, 2000)
            same(d, "F{} B{Work{new } x y z }")
        }
        two().let { d ->
            d[1].skew = -86400000
            d[0].add(2, "x"); both(d, 1000)
            d[0].rename("x", "first"); both(d, 100000000)
            d[1].rename("first", "second"); both(d, 100001000)
            same(d, "F{} B{second(https://x.example/) }")
        }
        two().let { d ->
            for (i in 0 until 300) d[0].add(2, "n$i")
            both(d, 1000)
            val old = d[0].state.records.mapValues { it.value.place }
            d[0].move(d[0].named("n250")!!.id, 2, 3); d[0].sync(d, 2000)
            check(d[0].state.records.values.count { it.place != old[it.id] } == 1) { "more than one place" }
        }
    }

    private fun random(seed: Int): List<String> {
        random = Twister(seed)
        val devices = 2 + rnd(3)
        val d = List(devices) { i -> Device(i).also { it.skew = (if (rnd(3) != 0) rnd(2000) - 1000 else rnd(100000000)).toLong() } }
        val removed = mutableSetOf<String>()
        val all = mutableSetOf<String>()
        var now = 1000000000000L
        var names = 0
        repeat(250) {
            val x = d[rnd(devices)]
            now += rnd(500)
            val op = rnd(12)
            val any = if (x.items.isEmpty()) -1 else rnd(x.items.size)
            val folders = listOf(1L, 2L) + x.items.filter { it.folder }.map { it.id }
            val folder = folders[rnd(folders.size)]
            val item = x.items.getOrNull(any)
            if (op < 4) { val n = "n${++names}"; x.add(folder, n, false, rnd(20)); all += n }
            else if (op == 4) x.add(folder, "f${++names}", true)
            else if (op == 5 && item != null) x.items[any] = if (item.folder) item.copy(name = item.name + "'") else item.copy(url = item.url + "r")
            else if (op == 6 && item != null) { x.items.filter { x.within(it.id, item.id) }.mapTo(removed) { it.name }; x.remove(item.id) }
            else if (op < 9 && item != null) x.move(item.id, folder, rnd(x.items.size))
            else x.sync(d, now, rnd(4) != 0)
        }
        repeat(4) { for (x in d) x.sync(d, ++now) }
        for (x in d) {
            check(x.tree() == d[0].tree()) { "seed $seed: ${x.tree()} | ${d[0].tree()}" }
            val before = x.file
            check(!x.sync(d, now + 100000) && x.file == before) { "seed $seed goes on changing" }
        }
        for (n in all) if (n !in removed) check(d[0].named(n) != null) { "seed $seed: $n is lost" }
        return d.map { x -> x.tree() + x.state.records.values.joinToString("") { listOf(it.id, it.name, it.url, it.parent, it.pos, it.text, it.place, it.gone, it.added).joinToString("|") + "\n" } }
    }

    private fun crypto(vectors: File) {
        fun yes(good: Boolean) = check(good) { "" }
        yes(syncHex(syncDerive(ByteArray(22) { 11 }, "", 42)) == "8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8")
        val secret = syncRandom(16)
        val text = "bookmarks and tabs".toByteArray()
        val file = syncSeal(secret, "dev-1", text)
        yes(syncOpen(secret, "dev-1", file).contentEquals(text) && !syncSeal(secret, "dev-1", text).contentEquals(file))
        yes(syncOpen(syncRandom(16), "dev-1", file) == null && syncOpen(secret, "dev-2", file) == null)
        for (i in file.indices) {
            yes(syncOpen(secret, "dev-1", file.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }) == null)
            yes(syncOpen(secret, "dev-1", file.copyOf(i)) == null)
        }
        for (s in List(300) { syncRandom(16) } + ByteArray(16) + ByteArray(16) { -1 }) {
            val code = syncCodeOf(s)
            yes(code.length == 34 && syncSecretOf(code).contentEquals(s))
            yes(syncSecretOf(code.replace('1', 'l').replace('0', 'o').lowercase().replace('-', ' ')).contentEquals(s))
        }
        val code = syncCodeOf(secret)
        yes(code.indices.sumOf { i -> "0123456789ABCDEFGHJKMNPQRSTVWXYZ".count { c -> code[i] != '-' && code[i] != c && syncSecretOf(code.replaceRange(i, i + 1, "$c")) != null } } < 6)
        yes(listOf("", code + "0", code.drop(1), "U" + code.drop(1)).all { syncSecretOf(it) == null })
        for (i in 0 until 40) {
            val (one, two) = List(2) { syncNewKeyPair() }
            yes(one.size == 97 && syncShared(one, two.copyOf(65))!!.contentEquals(syncShared(two, one.copyOf(65))!!))
            yes(syncShared(one, two.copyOf(65).also { it[40] = (it[40].toInt() xor 1).toByte() }) == null && syncShared(one, ByteArray(0)) == null)
        }
        val v = vectors.readLines().filter { ' ' in it }.associate { it.substringBefore(' ') to it.substringAfter(' ').trim() }
        val s = ByteArray(16) { (it * 17 + 3).toByte() }
        yes(v.size == 9 && v["secret"] == syncHex(s) && v["code"] == syncCodeOf(s) && v["id"] == syncHex(syncKeyId(s)))
        yes(v["sealed"] == syncBase64(syncSeal(s, "dev-1", "Закладки".toByteArray(), ByteArray(12) { 7 })))
        yes(String(syncOpen(s, "dev-1", syncUnbase64(v.getValue("sealed")))!!) == "Закладки")
        for ((mine, theirs) in listOf("priv1" to "pub2", "priv2" to "pub1"))
            yes(syncBase64(syncShared(syncUnbase64(v.getValue(mine)), syncUnbase64(v.getValue(theirs)))!!) == v["shared"])
    }

    /** The answers of two servers, the same as in core_test.cpp. */
    private fun places() {
        yes(isSyncFile("dev-0a1b") && isSyncFile("pair-0a-n"))
        yes(!isSyncFile("notes.txt") && !isSyncFile("dev-0a (1)") && !isSyncFile("dev-0a.tmp") && !isSyncFile(""))
        val where = "whttps://cloud.example.com/remote.php/webdav/\nanna"
        yes(SyncPairing.whereOf(SyncPairing.show(Memory(), SyncCore(), now, where).qr) == where)
        yes(SyncPairing.whereOf("https://example.com/") == null && SyncPairing.whereOf("LYRA:AAAA") == null && SyncPairing.whereOf("") == null)
        var f = webDavFiles(("<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\" xmlns:oc=\"x\"><d:response><d:href>/remote.php/webdav/Lyra/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype>" +
            "<d:getetag>&quot;1&quot;</d:getetag></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat><d:propstat><d:prop><d:getcontentlength/></d:prop><d:status>HTTP/1.1 404 Not Found</d:status></d:propstat></d:response>" +
            "<d:response><d:href>/remote.php/webdav/Lyra/dev-0a1b</d:href><d:propstat><d:prop><d:resourcetype/><d:getetag>&quot;ab&amp;c&quot;</d:getetag><d:getlastmodified>Thu, 24 Dec 2026 18:03:07 GMT</d:getlastmodified>" +
            "<d:getcontentlength>12</d:getcontentlength></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response></d:multistatus>").toByteArray())
        yes(f.singleOrNull() == SyncFile("dev-0a1b", "dev-0a1b", "\"ab&c\"/Thu, 24 Dec 2026 18:03:07 GMT/12", 1798135387000))
        f = webDavFiles("<!-- <response> --><multistatus xmlns=\"DAV:\">\r\n<response>\r\n<href>\r\n https://x.example/a/Lyra/a%20b.txt </href><propstat><prop><getlastmodified>Sun, 29 Feb 2032 00:00:00 GMT</getlastmodified></prop></propstat></response></multistatus>".toByteArray())
        yes(f.singleOrNull()?.let { it.name to it.modified } == "a b.txt" to 1961625600000)
    }

    // ---- whole devices with a drive in memory

    private var now = 1766000000000L

    private class Memory(val files: MutableMap<String, Pair<SyncFile, ByteArray>> = sortedMapOf()) : SyncDrive {
        var n = 0
        var writes = 0
        /** One of so many calls fails. */
        var failing = 0
        private fun may() { if (failing != 0 && rnd(failing) == 0) throw SyncFailure(SyncTrouble.OFFLINE) }
        override fun list(): List<SyncFile> { may(); return files.values.map { it.first } }
        override fun read(file: SyncFile): ByteArray { may(); return files[file.id]?.second ?: throw SyncFailure(SyncTrouble.FAILED) }
        override fun write(id: String?, name: String, data: ByteArray): SyncFile {
            writes++
            may()
            val at = id ?: "file${++n}"
            val file = SyncFile(at, name, "${++n}", now)
            files[at] = file to data
            may()                                                    // the answer is lost
            return file
        }
        override fun delete(id: String) { may(); files.remove(id) }
        fun count(start: String) = files.values.count { it.first.name.startsWith(start) }
        fun copy() = Memory(files.toSortedMap()).also { it.n = n }
    }

    private class Whole(name: String, kind: String) {
        val core = SyncCore().also { it.name = name; it.kind = kind }
        var items = mutableListOf<SyncItem>()
        var tabs = emptyList<SyncedTab>()
        var nextId = 3L
        fun add(name: String) { items += SyncItem(nextId++, 2, false, name, "https://$name/") }
        fun has(name: String) = items.any { it.name == name }

        val h = SyncHistory()
        var values: Map<String, String> = USUAL
        fun visit(name: String, at: Long = 0) {
            if (at == 0L) now += 1000
            val url = "https://$name/"
            h.pages[url] = SyncVisit("T $name", if (at != 0L) at else now, (h.pages[url]?.visits ?: 0) + 1)
        }
        fun been(name: String) = "https://$name/" in h.pages
        fun forget(name: String) { now += 1000; h.remove(mapOf(syncGoneKey("https://$name/") to now), now) }
        fun clear(since: Long) { now += 1000; h.remove(mapOf("r$since" to now), now) }
        fun set(key: String, value: String?) { values = if (value == null) values - key else values + (key to value) }
        val l = SyncLogins()
        var keepsPasswords = false
        /** The file cannot be read just now. */
        var locked = false
        fun login(site: String, password: String, name: String = "anna") { now += 1000; l.set("https://$site", name, password, now, now) }
        fun logout(site: String) { now += 1000; l.remove("https://$site", "anna", now) }
        fun at(site: String, name: String = "anna") = l.list.find { it.origin == "https://$site" && it.name == name }
        fun word(site: String) = at(site)?.password.orEmpty()
        fun old(site: String) = at(site)?.old.orEmpty()
        fun become(other: SyncLogins) { l.list.clear(); l.list += other.list; l.gone.clear(); l.gone.putAll(other.gone); l.joined = other.joined }
        fun pages() = h.pages.toSortedMap().map { (url, v) -> "$url ${v.title} ${v.last}" }
        /** As Sync does it, [ms] later. */
        fun full(d: SyncDrive, ms: Long = 6 * 60_000, share: Boolean = true) = trouble {
            now += ms
            core.shareHistory = share
            core.shareSettings = true
            core.sharePasswords = keepsPasswords
            core.fetch(d, now)
            core.merge(items, now) { nextId++ }?.let { items = it.toMutableList() }
            for ((key, value) in core.mergeSettings(values, USUAL, now)) set(key, value.ifEmpty { null })
            core.settings.set(values)
            if (share) { core.mergeHistory(h, now); core.planHistory(h, now) }
            if (keepsPasswords && !locked) core.mergePasswords(l, now)
            try { core.push(d, tabs, now) } finally { if (core.historyBase != 0L) h.base = core.historyBase }
            if (restarts && rnd(3) == 0) core.load(org.json.JSONObject(core.save().toString()))
        }
        var restarts = true
        /** What went wrong, or null. */
        fun round(d: SyncDrive) = trouble {
            now += 1000
            core.fetch(d, now)
            core.merge(items, now) { nextId++ }?.let { items = it.toMutableList() }
            val saved = core.save()                                  // as if Lyra was started anew
            if (rnd(3) == 0) {
                val got = core.received.toList()
                core.load(org.json.JSONObject(saved.toString()))
                core.received += got
                runCatching { core.fetch(d, now) }
            }
            core.push(d, tabs, now)
        }
    }

    private val USUAL = mapOf("ads" to "1", "search" to "duck")

    private fun trouble(what: () -> Unit) = try { what(); null } catch (e: SyncFailure) { e.why }
    private fun ok(why: SyncTrouble?) = check(why == null) { "$why" }
    private fun yes(good: Boolean) = check(good) { "" }

    private fun pair(m: Memory, shows: Whole, scans: Whole) {
        val a = SyncPairing.show(m, shows.core, now)
        val b = SyncPairing.scan(m, scans.core, a.qr, now)
        yes(b.step == SyncPairing.Step.WAITING && b.number < 0)
        a.poll(m, now); b.poll(m, now)
        yes(a.number >= 0 && a.number == b.number && a.otherName == scans.core.name && b.otherName == shows.core.name)
        val (holder, joins) = if (shows.core.on) a to b else b to a
        yes(holder.step == SyncPairing.Step.CONFIRM && joins.step == SyncPairing.Step.APPROVE)
        joins.poll(m, now); yes(joins.step == SyncPairing.Step.APPROVE)
        holder.allow(m); joins.poll(m, now)
        yes(joins.step == SyncPairing.Step.DONE && holder.newSecret == null)
        (if (shows.core.on) scans else shows).core.join(m, joins.newSecret!!)
        joins.end(m); holder.end(m)
        yes(m.count("pair-") == 0)
    }

    private fun story() {
        val m = Memory()
        val pc = Whole("PC", "pc"); val phone = Whole("Phone", "phone"); val old = Whole("Laptop", "pc")
        pc.add("a"); phone.add("p"); phone.add("a"); old.add("o")
        pc.tabs = listOf(SyncedTab("One", "https://one/"))
        yes(trouble { phone.core.join(m, syncRandom(16)) } == SyncTrouble.NOTHING_THERE)
        pc.core.create(m); ok(pc.round(m))
        yes(trouble { phone.core.create(m) } == SyncTrouble.ALREADY_THERE && !phone.core.on)
        yes(trouble { phone.core.join(m, syncRandom(16)) } == SyncTrouble.WRONG_CODE)
        pair(m, pc, phone)
        old.core.join(m, syncSecretOf(pc.core.code)!!)
        val three = listOf(pc, phone, old)
        repeat(3) { three.forEach { ok(it.round(m)) } }
        for (d in three) yes(d.items.size == 3 && d.has("o") && d.has("p") && d.core.peers.size == 2)
        yes(phone.core.peers[pc.core.id]!!.tabs == pc.tabs)
        m.writes = 0; pc.core.fetch(m, now); pc.core.push(m, pc.tabs, now); yes(m.writes == 0)
        // between the rounds: only what another device wrote is news, and only if this one would read it
        fun news(d: Whole) = d.core.look(m)
        repeat(2) { three.forEach { ok(it.round(m)) } }
        three.forEach { it.core.fetch(m, now) }                  // one that was started anew has written its files again
        yes(three.none(::news))
        pc.add("n"); ok(pc.round(m)); yes(!news(pc) && news(phone)); ok(phone.round(m)); yes(!news(phone))
        pc.items.removeAll { it.name == "n" }; repeat(3) { three.forEach { ok(it.round(m)) } }
        three.forEach { it.core.fetch(m, now) }
        yes(three.none(::news))
        val stray = m.write(null, "pass-" + old.core.id, ByteArray(1))
        yes(!news(pc)); pc.core.sharePasswords = true; yes(news(pc)); pc.core.sharePasswords = false; m.delete(stray.id)
        yes(pc.core.look(m.copy().also { c -> c.files.values.map { it.first }.filter { it.name == "dev-" + pc.core.id }.forEach { c.files.remove(it.id) } }))
        pc.core.send(m, phone.core.id, SyncedTab("T", "https://sent/"))
        yes(news(phone) && !news(old))
        ok(old.round(m)); yes(old.core.received.isEmpty())
        ok(phone.round(m)); yes(phone.core.received.single().let { it.from == "PC" && it.url == "https://sent/" })
        phone.core.received.clear(); ok(phone.round(m)); yes(phone.core.received.isEmpty() && m.count("send-") == 0)
        val code = pc.core.code
        pc.core.removeDevice(m, old.core.id, now); ok(pc.round(m))
        yes(pc.core.code != code && m.count("dev-") == 2)
        yes(old.round(m) == SyncTrouble.REMOVED && old.items.size == 3)
        old.core.forget()
        yes(trouble { old.core.join(m, syncSecretOf(code)!!) } == SyncTrouble.OLD_CODE && !old.core.on)
        phone.add("late"); ok(phone.round(m)); ok(pc.round(m))
        yes(phone.core.code == pc.core.code && pc.has("late") && pc.core.peers.size == 1)
        for ((f, data) in m.files.values) if (f.name.startsWith("dev-")) yes(syncOpen(syncSecretOf(code)!!, f.name, data) == null)
        pair(m, old, phone); ok(old.round(m)); yes(old.has("late") && old.items.size == 4)
        ok(phone.round(m)); ok(pc.round(m))
        val tablet = Whole("Tablet", "phone"); tablet.core.join(m, pc.core.secret!!); ok(tablet.round(m))
        three.forEach { ok(it.round(m)) }
        val copy = m.copy()                                          // two devices remove at the same moment
        pc.core.removeDevice(m, old.core.id, now); phone.core.removeDevice(copy, old.core.id, now)
        for ((f, data) in copy.files.values) if (f.name.startsWith("key-")) m.write(null, f.name, data)
        repeat(3) { for (d in listOf(pc, tablet, phone)) ok(d.round(m)) }
        yes(pc.core.code == phone.core.code && tablet.core.code == pc.core.code && old.round(m) == SyncTrouble.REMOVED)
        for (d in listOf(pc, tablet, phone)) yes(d.core.peers.size == 2)
        yes(!tablet.core.leave(m, false)); yes(!tablet.core.on && tablet.core.name == "Tablet"); ok(pc.round(m)); yes(pc.core.peers.size == 1)
        phone.core.leave(m, false); val last = pc.core.secret!!; yes(pc.core.leave(m, false)); yes(m.count("dev-") == 1)
        val fresh = Whole("New", "pc"); fresh.core.join(m, last); ok(fresh.round(m)); yes(fresh.items.size == 4)
        fresh.core.leave(m, true); yes(m.files.isEmpty())
    }

    /** A removed device still has the old key and the drive. */
    private fun revenge(stranger: Boolean, late: Boolean) {
        val m = Memory()
        val pc = Whole("PC", "pc"); val phone = Whole("Phone", "phone"); val away = Whole("Away", "pc"); val bad = Whole("Bad", "pc")
        pc.core.create(m); ok(pc.round(m))
        for (d in listOf(phone, away, bad)) d.core.join(m, pc.core.secret!!)
        repeat(2) { for (d in listOf(pc, phone, away, bad)) ok(d.round(m)) }
        val old = pc.core.secret!!
        pc.core.removeDevice(m, bad.core.id, now); ok(pc.round(m)); ok(phone.round(m))
        val good = pc.core.secret!!
        fun name(key: ByteArray) = "key-" + syncHex(syncKeyId(old)) + "-" + syncHex(syncKeyId(key))
        val fresh = generateSequence { syncRandom(16) }.first { name(it) < name(good) }
        val priv = syncNewKeyPair()
        val wraps = org.json.JSONObject()
        if (stranger) for (d in listOf(pc, phone, away)) wraps.put(d.core.id, syncBase64(syncSeal(syncDerive(syncShared(priv, d.core.pub)!! + old, "lyra sync wrap", 16), name(fresh) + "/" + d.core.id, fresh)))
        if (late) now += 2 * 3_600_000
        m.write(null, name(fresh), syncSeal(old, name(fresh), org.json.JSONObject().put("v", 1).put("by", if (stranger) "0123456789abcdef" else phone.core.id)
            .put("pub", syncBase64(if (stranger) priv.copyOf(65) else phone.core.pub)).put("for", wraps).toString().toByteArray()))
        repeat(2) { for (d in listOf(pc, away)) {
            val why = d.round(m)
            yes(d.core.secret?.contentEquals(fresh) != true)
            if (stranger || late) yes(why == null && d.core.secret.contentEquals(good))
        } }
        if (!stranger) return
        now += 2 * 3_600_000                                         // mail under the old key: only just after the change
        val mail = "send-" + away.core.id + "-00"
        m.write(null, mail, syncSeal(old, mail, """{"u":"https://bad/","t":"","from":"PC"}""".toByteArray()))
        ok(away.round(m)); yes(away.core.received.isEmpty())
    }

    private fun pairings() {
        val m = Memory()
        val pc = Whole("PC", "pc"); val pc2 = Whole("PC2", "pc"); val phone = Whole("Phone", "phone"); val thief = Whole("Thief", "phone")
        fun shows(d: Whole) = SyncPairing.show(m, d.core, now)
        fun scans(d: Whole, qr: String, from: Memory = m) = SyncPairing.scan(from, d.core, qr, now)
        pc.core.create(m); ok(pc.round(m)); pc2.core.create(Memory())
        yes(scans(phone, "https://example.com/").trouble == SyncPairing.Trouble.BAD_CODE)
        var a = shows(pc)
        yes(scans(phone, a.qr, Memory()).trouble == SyncPairing.Trouble.OTHER_ACCOUNT)
        yes(scans(pc2, a.qr).trouble == SyncPairing.Trouble.TWO_KEYS)
        val c = scans(thief, a.qr); yes(scans(phone, a.qr).trouble == SyncPairing.Trouble.EXPIRED)
        a.end(m); c.end(m); yes(m.count("pair-") == 0)
        a = shows(phone); yes(scans(thief, a.qr).trouble == SyncPairing.Trouble.NOBODY_HAS_KEY); a.end(m)
        a = shows(pc); a.poll(m, now + 5 * 60_000 + 1); yes(a.trouble == SyncPairing.Trouble.EXPIRED); a.end(m)
    }

    private fun unreliable(seed: Int) {
        random = Twister(seed)
        val m = Memory()
        val d = listOf(Whole("A", "pc"), Whole("B", "phone"), Whole("C", "pc"))
        d[0].core.create(m); ok(d[0].round(m)); for (x in d.drop(1)) x.core.join(m, d[0].core.secret!!)
        m.failing = 6
        for (i in 0 until 60) { val x = d[rnd(3)]; if (rnd(2) != 0) x.add("n$i"); x.round(m) }
        m.failing = 0
        repeat(3) { for (x in d) ok(x.round(m)) }
        for (x in d) yes(x.items.map { it.name } == d[0].items.map { it.name } && x.core.peers.size == 2)
        yes(d[0].core.state.records.values.count { !it.removed } == d[0].items.size)
    }

    private fun histories() {
        val m = Memory()
        val pc = Whole("PC", "pc"); val phone = Whole("Phone", "phone"); val third = Whole("Third", "pc")
        pc.visit("a"); pc.visit("b"); phone.visit("b"); phone.visit("c"); phone.visit("old", now - 200L * 24 * 3600 * 1000)
        pc.core.create(m); ok(pc.full(m)); phone.core.join(m, pc.core.secret!!); ok(phone.full(m)); ok(pc.full(m))
        yes(pc.been("c") && phone.been("a") && !pc.been("old") && m.count("hist-") == 2 && m.count("hnew-") == 2)
        pc.restarts = false; phone.restarts = false
        repeat(2) { ok(pc.full(m)); ok(phone.full(m)) }
        m.writes = 0; ok(pc.full(m)); ok(phone.full(m)); yes(m.writes == 0)
        pc.restarts = true; phone.restarts = true
        fun whole() = m.files.values.single { it.first.name == "hist-" + pc.core.id }.first.version
        val before = whole()
        now += 20 * 60_000; pc.visit("d"); ok(pc.full(m)); ok(phone.full(m)); yes(phone.been("d") && phone.h.pages["https://d/"]!!.title == "T d" && whole() == before)
        phone.forget("d"); phone.forget("a"); ok(phone.full(m, 1000)); ok(pc.full(m, 1000))
        yes(!pc.been("a") && !pc.been("d") && pc.been("c") && whole() != before)
        ok(phone.full(m)); third.core.join(m, pc.core.secret!!); ok(third.full(m))
        yes(!third.been("a") && !third.been("d") && third.been("b") && third.been("c") && !phone.been("a"))
        pc.visit("a"); ok(pc.full(m)); ok(phone.full(m)); yes(phone.been("a"))
        now += 3 * 3_600_000; val since = now; pc.visit("x"); phone.visit("y"); ok(phone.full(m)); ok(pc.full(m)); yes(pc.been("y"))
        pc.clear(since); ok(pc.full(m)); ok(phone.full(m)); yes(!phone.been("x") && !phone.been("y") && phone.been("a") && phone.been("c"))
        val then = whole(); for (i in 0 until 400) pc.visit("many$i"); ok(pc.full(m)); yes(whole() != then); ok(phone.full(m)); yes(phone.been("many399"))
        pc.core.removeDevice(m, phone.core.id, now); ok(pc.full(m)); ok(third.full(m)); ok(pc.full(m)); yes(m.count("hist-") == 2 && m.count("hnew-") == 2)
        val next = Whole("Next", "phone"); next.visit("n"); next.core.join(m, pc.core.secret!!); ok(next.full(m)); yes(next.been("c") && next.been("many7"))
        ok(third.full(m)); yes(third.been("n"))
        ok(third.full(m, share = false)); yes(m.count("hist-") == 2 && m.count("hnew-") == 2 && next.been("c"))
    }

    private fun choices() {
        val m = Memory()
        val pc = Whole("PC", "pc"); val phone = Whole("Phone", "phone"); val both = listOf(pc, phone)
        pc.set("search", "kagi"); pc.set("ads:shop.example", "0"); phone.set("ads:news.example", "0"); phone.set("ads", "0")
        pc.core.create(m); ok(pc.full(m)); phone.core.join(m, pc.core.secret!!); ok(phone.full(m)); ok(pc.full(m))
        for (d in both) yes(d.values["search"] == "kagi" && d.values["ads"] == "0" && "ads:shop.example" in d.values && "ads:news.example" in d.values)
        phone.set("ads:shop.example", null); pc.set("search", "duck"); phone.set("ads:new.example", "0")
        repeat(2) { ok(phone.full(m)); ok(pc.full(m)) }
        for (d in both) yes(d.values["search"] == "duck" && "ads:shop.example" !in d.values && "ads:new.example" in d.values)
        phone.set("search", "bing"); ok(phone.full(m)); pc.set("search", "brave"); ok(pc.full(m)); ok(phone.full(m)); for (d in both) yes(d.values["search"] == "brave")
        val third = Whole("Third", "pc"); third.set("search", "own"); third.core.join(m, pc.core.secret!!); ok(third.full(m)); yes(third.values["search"] == "brave")
        // One that cannot be set here is kept for the others.
        val s = SyncSettings(); val c = SyncClock("x"); val a = mapOf("a" to "1")
        yes(s.merge(a, a, listOf(mapOf("later" to SyncChoice("5", "1766000000000-0000-y"))), c, now) == mapOf("later" to "5")); s.set(a)
        s.merge(a, a, emptyList(), c, now); yes(s.choices["later"]!!.value == "5" && s.choices.size == 1)
    }

    private fun passwords() {
        val m = Memory()
        val pc = Whole("PC", "pc"); val phone = Whole("Phone", "phone"); val third = Whole("Third", "pc"); val both = listOf(pc, phone)
        // before sync: the same site with two passwords, the one of the PC was used later
        phone.login("shop", "phone-old"); pc.login("shop", "pc-new"); pc.login("mail", "m1"); phone.login("bank", "b1")
        pc.l.set("https://imported", "anna", "from-csv", 0, now)
        pc.core.create(m)
        // off by default: nothing on the drive
        ok(pc.full(m)); phone.core.join(m, pc.core.secret!!); ok(phone.full(m)); yes(m.count("pass-") == 0 && phone.at("mail") == null)
        pc.keepsPasswords = true; ok(pc.full(m)); yes(m.count("pass-") == 1); ok(phone.full(m)); yes(phone.at("mail") == null)
        now += 100L * 24 * 3600 * 1000                                // long after: the lost one is still kept from now on
        phone.keepsPasswords = true; ok(phone.full(m)); ok(pc.full(m))
        for (d in both) yes(d.word("shop") == "pc-new" && d.old("shop") == "phone-old" && d.word("mail") == "m1" && d.word("bank") == "b1" && d.word("imported") == "from-csv")
        for ((f, data) in m.files.values) {
            yes("pc-new" !in String(data, Charsets.ISO_8859_1) && "shop" !in String(data, Charsets.ISO_8859_1))
            if (f.name.startsWith("pass-")) yes(data.size % 4096 == 4 + 1 + 8 + 12 + 16)
        }
        yes(pc.core.peers.values.all { it.logins.list.isEmpty() } && "pc-new" !in pc.core.save().toString())
        // nothing to do: nothing is written
        for (d in both) d.restarts = false
        repeat(2) { ok(pc.full(m)); ok(phone.full(m)) }
        m.writes = 0; ok(pc.full(m)); ok(phone.full(m)); yes(m.writes == 0)
        for (d in both) d.restarts = true
        // another password, a removal, and back again
        phone.login("mail", "m2"); ok(phone.full(m)); ok(pc.full(m)); yes(pc.word("mail") == "m2" && pc.old("mail") == "m1")
        pc.logout("bank"); ok(pc.full(m)); ok(phone.full(m)); yes(phone.at("bank") == null && pc.at("bank") == null)
        phone.login("bank", "b2"); ok(phone.full(m)); ok(pc.full(m)); yes(pc.word("bank") == "b2" && pc.old("bank").isEmpty())
        // removed here, changed there later: the change holds; and the other way round
        pc.logout("mail"); phone.login("mail", "m3"); ok(phone.full(m)); ok(pc.full(m)); ok(phone.full(m)); yes(both.all { it.word("mail") == "m3" })
        phone.login("mail", "m4"); pc.logout("mail"); ok(pc.full(m)); ok(phone.full(m)); ok(pc.full(m)); yes(both.all { it.at("mail") == null })
        // the time of the act counts, not of the round
        pc.login("shop", "s-early"); phone.login("shop", "s-late"); ok(phone.full(m)); ok(pc.full(m)); ok(phone.full(m))
        yes(both.all { it.word("shop") == "s-late" } && phone.old("shop") == "s-early")
        // the file is lost, or cannot be read: nobody loses anything
        val older = SyncLogins(pc.l.list.toMutableList(), java.util.TreeMap(pc.l.gone), pc.l.joined)
        pc.login("new", "n1"); ok(pc.full(m)); ok(phone.full(m))
        pc.locked = true; pc.become(SyncLogins()); ok(pc.full(m)); ok(phone.full(m)); yes(phone.word("shop") == "s-late" && phone.word("new") == "n1" && m.count("pass-") == 2)
        pc.locked = false; ok(pc.full(m)); ok(phone.full(m)); yes(pc.word("shop") == "s-late" && pc.word("new") == "n1" && phone.word("new") == "n1")
        pc.become(older); pc.core.peers.clear(); ok(pc.full(m)); ok(phone.full(m)); yes(pc.word("new") == "n1" && phone.word("new") == "n1")
        // a new device brings a sign-in along that was removed here once: it stays
        third.l.list += Login("https://mail", "anna", "third", 1000)
        third.keepsPasswords = true; third.core.join(m, pc.core.secret!!); ok(third.full(m)); ok(pc.full(m)); yes(third.word("mail") == "third" && pc.word("mail") == "third" && third.word("shop") == "s-late")
        // turned off: the file goes, the passwords stay on all; on again later it brings everything together
        third.keepsPasswords = false; ok(third.full(m)); third.l.forget(); yes(m.count("pass-") == 2 && third.word("shop") == "s-late")
        pc.logout("new"); ok(pc.full(m)); third.keepsPasswords = true; ok(third.full(m)); ok(pc.full(m)); yes(pc.word("new") == "n1" && third.word("new") == "n1")
        // a device is disconnected: the others go on under the new key, its file is gone
        pc.core.removeDevice(m, phone.core.id, now); yes(m.count("pass-") == 2); ok(pc.full(m)); ok(third.full(m)); pc.login("after", "a1"); ok(pc.full(m)); ok(third.full(m))
        yes(third.word("after") == "a1" && phone.full(m) == SyncTrouble.REMOVED && phone.at("after") == null && phone.word("shop") == "s-late")
        // the old password goes after 30 days
        yes(pc.old("shop").isNotEmpty()); now += 31L * 24 * 3600 * 1000; ok(pc.full(m)); ok(third.full(m)); yes(pc.old("shop").isEmpty() && third.old("shop").isEmpty() && pc.word("shop") == "s-late")
        // what makes no sense is left out
        val got = syncLoginsFrom(org.json.JSONObject("""{"logins":[["javascript:x","a","p","1766000000000-0000-y"],["https://a/b","a","p","1766000000000-0000-y"],["https://ok","","p","1766000000000-0000-y"],
            ["https://no","","p","soon"],[1]],"gone":{"x":"1766000000000-0000-y"}}   """))
        yes(got.list.single().origin == "https://ok" && got.gone.isEmpty())
        yes(syncLoginKey("https://example.com", "anna") == "f4108d4783c59d8f7d7ff7fd0bdc02a8")
        // names and passwords with everything in them
        val odd = "tab\t \"q\" \\ пар\n\u0001\u2028\uD83D\uDE00"
        pc.login("odd", odd, "А \"b\""); ok(pc.full(m)); ok(third.full(m)); yes(third.at("odd", "А \"b\"")?.password == odd)
    }

    /** The merge alone, with fixed devices and times: the line has to be the one that core_test prints on Windows. */
    private fun passwordsAlike() {
        var x = 88172645463325252L
        fun rnd(n: Int): Int { x = x xor (x shl 13); x = x xor (x ushr 7); x = x xor (x shl 17); return java.lang.Long.remainderUnsigned(x, n.toLong()).toInt() }
        val l = List(3) { SyncLogins() }
        val c = List(3) { SyncClock("dev$it") }
        var time = 1766000000000L
        var digest = 0xcbf29ce484222325uL
        repeat(3000) {
            val at = rnd(3); val site = "https://s" + rnd(7); val name = if (rnd(3) != 0) "anna" else ""
            time += if (rnd(100) != 0) rnd(100000).toLong() else 40L * 24 * 3600 * 1000
            val here = time + at * 5000 - 5000
            when (rnd(5)) {
                0, 1 -> { val used = if (rnd(4) != 0) here else 0; l[at].set(site, name, "p" + rnd(12), used, here) }
                2 -> l[at].remove(site, name, here)
                3 -> if (rnd(12) == 0) l[at].forget()
                else -> {
                    l[at].merge(List(3) { it }.filter { it != at }.map { syncLoginsFrom(org.json.JSONObject(syncLoginsToJson(l[it]))) }, c[at], here)
                    for (b in syncLoginsToJson(l[at]).toByteArray()) digest = (digest xor b.toUByte().toULong()) * 0x100000001b3uL
                }
            }
        }
        println("passwords " + digest.toString(16).padStart(16, '0'))
        yes(digest == 0x244e0ed6b89ac912uL)
    }

    /** Three devices, a failing drive: in the end all have the same, and what was done last holds. */
    private fun wildPasswords(seed: Int) {
        random = Twister(seed)
        val m = Memory()
        val d = listOf(Whole("A", "pc"), Whole("B", "phone"), Whole("C", "pc"))
        for (x in d) { x.keepsPasswords = true; repeat(3) { x.login("s" + rnd(6), "first" + rnd(9)) } }
        d[0].core.create(m); ok(d[0].full(m)); for (x in d.drop(1)) x.core.join(m, d[0].core.secret!!)
        repeat(2) { for (x in d) ok(x.full(m)) }
        m.failing = if (seed % 2 != 0) 8 else 0
        val last = HashMap<String, String>()
        repeat(80) { i ->
            val x = d[rnd(3)]
            val site = "s" + rnd(6)
            val what = rnd(6)
            if (what < 2) { x.login(site, "p$i"); last[site] = "p$i" }
            else if (what == 2 && x.at(site) != null) { x.logout(site); last[site] = "" }
            x.locked = rnd(9) == 0
            x.full(m, rnd(400000).toLong())
        }
        m.failing = 0
        for (x in d) { x.restarts = false; x.locked = false }
        repeat(3) { for (x in d) ok(x.full(m)) }
        for (x in d) yes(syncLoginsToJson(x.l) == syncLoginsToJson(d[0].l) && last.all { (site, p) -> x.word(site) == p })
        fun state() = m.files.values.filter { it.first.name.startsWith("pass-") }.map { it.first.version }
        val rest = state(); for (x in d) ok(x.full(m)); yes(state() == rest)
    }

    /** Three devices, a failing drive, visits and removals: in the end all have the same. */
    private fun wild(seed: Int) {
        random = Twister(seed)
        val m = Memory()
        val d = listOf(Whole("A", "pc"), Whole("B", "phone"), Whole("C", "pc"))
        d[0].core.create(m); ok(d[0].full(m)); for (x in d.drop(1)) x.core.join(m, d[0].core.secret!!)
        m.failing = if (seed % 2 != 0) 8 else 0
        val there = HashMap<String, Boolean>()
        repeat(80) {
            val x = d[rnd(3)]
            val page = "p" + rnd(12)
            when (rnd(5)) {
                0, 1 -> { x.visit(page); there[page] = true }
                2 -> if (x.been(page)) { x.forget(page); there[page] = false }
                3 -> if (rnd(6) == 0) { x.clear(0); there.clear() }
                else -> x.set("ads:$page", "0")
            }
            x.full(m, rnd(400000).toLong())
        }
        m.failing = 0
        for (x in d) x.restarts = false
        repeat(3) { for (x in d) ok(x.full(m)) }
        for (x in d) yes(x.pages() == d[0].pages() && x.values == d[0].values && there.all { (page, on) -> x.been(page) == on })
        fun state() = m.files.values.filter { !it.first.name.startsWith("tabs-") }.map { it.first.version }
        val rest = state(); for (x in d) ok(x.full(m)); yes(state() == rest)
    }

    private fun core() {
        histories()
        choices()
        passwords()
        passwordsAlike()
        for (seed in 1..60) if (failed < 9) wildPasswords(seed)
        for (seed in 1..60) if (failed < 9) wild(seed)
        repeat(5) { story() }
        for (stranger in listOf(true, false)) for (late in listOf(true, false)) repeat(3) { revenge(stranger, late) }
        pairings()
        for (seed in 1..60) if (failed < 9) unreliable(seed)
    }
}
