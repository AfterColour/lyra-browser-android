package io.github.aftercolour.lyra

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings.Global
import android.text.format.DateUtils
import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

enum class SyncPhase { OFF, SIGNING_IN, /** The drive has a synchronization already. */ CHOOSE, /** A code is shown. */ SHOWING,
    /** The other device has read the code or shows it: it wants to be let in, or has to let this one in. */ CONNECTING, CONFIRM, APPROVE,
    /** There is a recovery code to keep. */ NEW_CODE, ON }

/** Another device, as it is shown. */
class SyncDevice(val id: String, val name: String, val isPhone: Boolean, val seen: Long, val tabs: List<SyncedTab>)

/**
 * The bookmarks and open tabs of the user's devices, through encrypted files on their Google Drive. Used on the main thread;
 * what takes time is done in steps on another one, one after the other.
 */
class Sync(private val context: Context, private val store: Store) {
    // While a step runs these belong to it. The main thread shows what show() copied before.
    private val core = SyncCore()
    private val drive = GoogleDrive()
    private var pairing: SyncPairing? = null

    private class Step(val work: () -> Unit, val then: (SyncTrouble?) -> Unit)
    private val steps = ArrayDeque<Step>()
    private var running = false
    /** The main thread is not done with the last step yet. */
    private var held = false

    private val main = Handler(Looper.getMainLooper())
    private val file = AtomicFile(File(context.filesDir, "sync.dat"))
    private val secret = Secret("sync")
    private val settings get() = store.settings

    val isAvailable get() = GoogleDrive.isAvailable
    var isOn by mutableStateOf(false)
        private set
    var phase by mutableStateOf(SyncPhase.OFF)
        private set
    var isBusy by mutableStateOf(false)
        private set
    var needsSignIn by mutableStateOf(false)
        private set
    /** What went wrong, or null. */
    var trouble by mutableStateOf<String?>(null)
        private set
    var account by mutableStateOf("")
        private set
    var deviceName by mutableStateOf("")
        private set
    var code by mutableStateOf("")
        private set
    var devices by mutableStateOf(emptyList<SyncDevice>())
        private set
    /** When the last round went well. */
    var updated by mutableStateOf(0L)
        private set
    var otherName by mutableStateOf("")
        private set
    var number by mutableStateOf(-1)
        private set
    /** What the code to show says. */
    var qr by mutableStateOf("")
        private set

    /** The window with the tabs. */
    var window: Window? = null

    interface Window {
        val openTabs: List<SyncedTab>
        fun openSignIn(url: String)
        fun closeSignIn()
        fun showSync()
        fun receive(page: SyncSent)
        fun tell(text: String)
    }

    private var signIn: GoogleDrive.SignIn? = null
    /** The sign-in is for joining, or for a synchronization that is on. */
    private var joins = false
    private var again = false
    /** The recovery code was not written down yet. */
    private var fresh = false
    /** The user wants a round now, and hears if there is no connection. */
    private var asked = false
    private var failures = 0
    private var nextRound = 0L
    private var lastRound = 0L
    private var nextPoll = 0L
    private var bookmarksThen = 0
    private var tabsThen = emptyList<SyncedTab>()
    private var visible = false

    private fun text(id: Int, vararg values: Any) = context.getString(id, *values)
    private val now get() = SystemClock.elapsedRealtime()

    init {
        if (isAvailable) {
            isOn = load()
            if (core.name.isEmpty()) core.name = Global.getString(context.contentResolver, Global.DEVICE_NAME)?.take(40).orEmpty().ifBlank { android.os.Build.MODEL }
            if (isOn) phase = if (fresh) SyncPhase.NEW_CODE else SyncPhase.ON
            show()
        }
    }

    // ---- kept on this device

    private fun save() {
        if (!core.on) return file.delete()
        val out = runCatching { file.startWrite() }.getOrNull() ?: return
        try {
            val hidden = secret.hide(JSONObject().put("v", 1).put("google", drive.refreshToken).put("account", drive.account).put("fresh", fresh).put("core", core.save()).toString())
            out.write(hidden.toByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            Log.w(TAG, "cannot save: $e")
            file.failWrite(out)
        }
    }

    private fun load(): Boolean {
        if (!file.baseFile.exists()) return false
        return runCatching {
            val v = JSONObject(checkNotNull(secret.show(String(file.readFully()))))
            core.load(v.getJSONObject("core"))
            drive.refreshToken = v.getString("google")
            drive.account = v.getString("account")
            fresh = v.optBoolean("fresh")
        }.onFailure { Log.w(TAG, "cannot read: $it") }.isSuccess
    }

    // ---- the other thread

    private fun next() {
        if (running || held) return
        val step = steps.firstOrNull() ?: return
        running = true
        thread(name = "sync") {
            val why = try { step.work(); null } catch (e: SyncFailure) { e.why } catch (e: Exception) { Log.w(TAG, "step", e); SyncTrouble.FAILED }
            main.post { ended(why) }
        }
    }

    private fun ended(why: SyncTrouble?) {
        val step = steps.removeFirst()
        running = false
        held = true                     // what it starts begins after it, not in the middle
        if (isOn && why == SyncTrouble.SIGNED_OUT) needsSignIn = true
        step.then(why)
        held = false
        next()
    }

    private fun run(first: Boolean = false, work: () -> Unit, then: (SyncTrouble?) -> Unit) {
        val step = Step(work, then)
        if (first) steps.add(if (running) 1 else 0, step) else steps += step
        next()
    }

    // ---- what is shown

    private fun textOf(why: SyncTrouble?) = when (why) {
        null -> null
        SyncTrouble.OFFLINE -> text(R.string.sync_offline)
        SyncTrouble.SIGNED_OUT -> text(R.string.sync_signed_out)
        SyncTrouble.FULL -> text(R.string.sync_full)
        SyncTrouble.REMOVED -> text(R.string.sync_removed)
        SyncTrouble.NOTHING_THERE -> text(R.string.sync_nothing_there)
        SyncTrouble.WRONG_CODE -> text(R.string.sync_wrong_code)
        SyncTrouble.OLD_CODE -> text(R.string.sync_old_code)
        else -> text(R.string.sync_failed)
    }

    private fun textOf(why: SyncPairing.Trouble?) = text(when (why) {
        SyncPairing.Trouble.EXPIRED -> R.string.sync_code_expired
        SyncPairing.Trouble.NOBODY_HAS_KEY -> R.string.sync_nobody_has
        SyncPairing.Trouble.TWO_KEYS -> R.string.sync_both_have
        SyncPairing.Trouble.OTHER_ACCOUNT -> R.string.sync_other_drive
        SyncPairing.Trouble.BAD_CODE -> R.string.sync_not_a_code
        else -> R.string.sync_not_connected
    })

    private fun show() {
        if (running) return
        account = drive.account
        deviceName = core.name
        code = core.code
        devices = core.peers.values.map { SyncDevice(it.id, it.name, it.kind == "phone", it.seen, it.tabs.filter { tab -> isWeb(tab.url) }) }
        pairing?.let {
            otherName = it.otherName
            number = it.number
            phase = when (it.step) {
                SyncPairing.Step.CONFIRM -> SyncPhase.CONFIRM
                SyncPairing.Step.APPROVE -> SyncPhase.APPROVE
                else -> if (qr.isEmpty()) SyncPhase.CONNECTING else SyncPhase.SHOWING
            }
        }
    }

    private fun go(to: SyncPhase) {
        phase = to
        isBusy = false
        show()
    }

    private fun busy() {
        isBusy = true
        trouble = null
    }

    private fun isWeb(url: String) = url.startsWith("https://") || url.startsWith("http://")

    // ---- a round: read, merge, write

    private val tabsNow get() = if (!settings.syncTabs) emptyList()
        else window?.openTabs?.filter { isWeb(it.url) && it.url.length < 4000 }?.take(500)?.map { SyncedTab(it.title.take(300), it.url) }

    private fun mergeBookmarks() {
        val bookmarks = store.bookmarks
        // The sites that every new Lyra begins with are not something to bring along.
        val left = !core.state.joined && core.peers.values.any { it.bookmarks.isNotEmpty() } && bookmarks.isUntouched
        val items = if (left) emptyList() else bookmarks.all.map { SyncItem(it.id, it.folder, it.url == null, it.name, it.url.orEmpty()) }
        // The file with the bookmarks was lost: that is not the same as removing them all.
        if (core.state.joined && bookmarks.wasMissing) core.state.joined = false
        val changed = core.merge(items, System.currentTimeMillis(), bookmarks::newId) ?: items.takeIf { left }
        // First the bookmarks, then what is known of them: the other way round, a Lyra ended in between would take
        // bookmarks that are not in its file yet for removed ones.
        if (changed != null) bookmarks.replaceAll(changed.map { Bookmark(it.id, it.parent, it.name, if (it.folder) null else it.url) })
        bookmarksThen = bookmarks.version
    }

    private fun roundEnded(why: SyncTrouble?) {
        isBusy = false
        lastRound = now
        if (why == SyncTrouble.REMOVED) {
            trouble = textOf(why)
            giveUp(first = true)
            window?.tell(textOf(why).orEmpty())
            return
        }
        failures = if (why == null) 0 else failures + 1
        needsSignIn = why == SyncTrouble.SIGNED_OUT
        // One lost packet is no news.
        trouble = if (why == SyncTrouble.OFFLINE && failures < 3 && !asked) null else textOf(why)
        asked = false
        if (why == null) updated = System.currentTimeMillis() else Log.w(TAG, "round: $why")
        nextRound = lastRound + if (why == null) 5 * 60_000 else minOf(30_000L shl minOf(failures, 6), 30 * 60_000)
        save()
        show()
    }

    private fun round() {
        if (!isOn || needsSignIn) return
        nextRound = Long.MAX_VALUE                       // none until this one has ended
        run(work = { core.fetch(drive, System.currentTimeMillis()) }) { why ->
            // Another device, but still: web pages only.
            for (page in core.received) if (isWeb(page.url)) window?.receive(page)
            core.received.clear()
            if (why != null) return@run roundEnded(why)
            if (settings.syncBookmarks) {
                mergeBookmarks()
                save()
            }
            val tabs = tabsNow ?: tabsThen
            tabsThen = tabs
            run(first = true, work = { core.push(drive, tabs, System.currentTimeMillis()) }) { roundEnded(it) }
        }
    }

    private fun roundSoon(inMs: Long) { if (nextRound != Long.MAX_VALUE) nextRound = minOf(nextRound, now + inMs) }

    private val tick = object : Runnable {
        override fun run() {
            if (!visible) return
            main.postDelayed(this, 1000)
            if (pairing != null && now >= nextPoll) {
                nextPoll = Long.MAX_VALUE
                val asks = pairing
                run(work = { asks?.poll(drive, System.currentTimeMillis()) }) { pairingMoved() }
            }
            if (!isOn) return
            // A changed bookmark goes out a moment later, the tabs not more often than once a minute.
            if (settings.syncBookmarks && lastRound != 0L && bookmarksThen != store.bookmarks.version) {
                bookmarksThen = store.bookmarks.version
                roundSoon(4000)
            }
            if (lastRound != 0L && now - lastRound > 60_000 && nextRound > now + 4000) tabsNow?.let { if (it != tabsThen) { tabsThen = it; roundSoon(4000) } }
            if (now >= nextRound) round()
        }
    }

    /** Lyra comes to the screen, or leaves it. */
    fun setVisible(on: Boolean) {
        if (!isAvailable || visible == on) return
        visible = on
        if (on) {
            // The pages come first.
            if (lastRound == 0L || now - lastRound > 60_000) roundSoon(2000)
            main.postDelayed(tick, 1000)
        } else if (isOn && nextRound != Long.MAX_VALUE && lastRound != 0L && (bookmarksThen != store.bookmarks.version && settings.syncBookmarks || (tabsNow ?: tabsThen) != tabsThen)) {
            // The others see at once what was left open here. Android gives an app a moment for that.
            round()
        }
    }

    // ---- turning on

    private var last = false                   // it was the only device (the thread of the drive)

    private fun giveUp(first: Boolean = false) = run(first, work = { core.forget(); drive.signOut(last); last = false }) {
        isOn = false
        fresh = false
        needsSignIn = false
        updated = 0
        lastRound = 0
        save()
        go(SyncPhase.OFF)
    }

    private fun started() {
        isOn = true
        needsSignIn = false
        trouble = null
        failures = 0
        save()
        go(if (fresh) SyncPhase.NEW_CODE else SyncPhase.ON)
        round()
    }

    private fun create() = run(work = { core.create(drive) }) { why ->
        if (why == null) {
            fresh = true
            return@run started()
        }
        if (why != SyncTrouble.ALREADY_THERE) trouble = textOf(why)
        go(if (why == SyncTrouble.ALREADY_THERE) SyncPhase.CHOOSE else SyncPhase.OFF)
    }

    private fun join(with: ByteArray) = run(work = { core.join(drive, with) }) { why ->
        if (why == null) {
            fresh = false
            return@run started()
        }
        trouble = textOf(why)
        go(SyncPhase.CHOOSE)
    }

    private fun openSignIn() {
        val new = GoogleDrive.SignIn()
        signIn = new
        window?.openSignIn(new.url)
    }

    /** With [join], for the synchronization that another device has begun. */
    fun turnOn(join: Boolean) {
        joins = join
        again = false
        trouble = null
        go(SyncPhase.SIGNING_IN)
        openSignIn()
    }

    fun signInAgain() {
        again = true
        openSignIn()
    }

    /** Whether the address is the answer to the sign-in, which is for Lyra: no page opens there. */
    fun takes(url: String): Boolean {
        val sign = signIn ?: return false
        if (!sign.isAnswer(url)) return false
        signIn = null
        val before = account
        busy()
        main.post { window?.closeSignIn() }
        run(work = { drive.finish(sign, url) }) { why ->
            window?.showSync()
            if (again) {
                again = false
                needsSignIn = why != null
                trouble = textOf(why)
                if (why == null && before.isNotEmpty() && drive.account != before) {
                    // The files are on the other drive; a new set here would look like everything is gone.
                    trouble = text(R.string.sync_other_account, before)
                    needsSignIn = true
                    drive.account = before
                } else if (why == null) save()
                go(SyncPhase.ON)
                round()
            } else if (why == null) lookThere()
            else {
                trouble = if (why == SyncTrouble.SIGNED_OUT) text(R.string.sync_not_allowed) else textOf(why)
                go(SyncPhase.OFF)
            }
        }
        return true
    }

    /** Signed in: is there something on the drive? */
    private fun lookThere() {
        var there = false
        run(work = { there = drive.list().any { it.name.startsWith("dev-") } }) { why ->
            if (why == null && !there && !joins) return@run create()
            trouble = textOf(why ?: if (there) null else SyncTrouble.NOTHING_THERE)
            go(if (there) SyncPhase.CHOOSE else SyncPhase.OFF)
        }
    }

    fun cancel() {
        signIn = null
        trouble = null
        val connected = phase in setOf(SyncPhase.SHOWING, SyncPhase.CONNECTING, SyncPhase.CONFIRM, SyncPhase.APPROVE)
        endPairing()
        if (isOn) return go(SyncPhase.ON)
        if (connected) return go(SyncPhase.CHOOSE)
        phase = SyncPhase.OFF
        isBusy = false
        run(work = { drive.signOut(last = false) }) { show() }
    }

    fun startAnew() {
        busy()
        run(work = { core.leave(drive, true) }) { why ->
            if (why == null) return@run create()
            trouble = textOf(why)
            go(SyncPhase.CHOOSE)
        }
    }

    fun joinBy(code: String): Boolean {
        val with = syncSecretOf(code) ?: return false
        busy()
        join(with)
        return true
    }

    // ---- connecting a device

    /** Shows a code for another device, or takes the one that it shows. */
    fun connect(scanned: String? = null) {
        endPairing()
        busy()
        var new: SyncPairing? = null
        run(work = { new = System.currentTimeMillis().let { if (scanned == null) SyncPairing.show(drive, core, it) else SyncPairing.scan(drive, core, scanned, it) } }) { why ->
            isBusy = false
            trouble = textOf(why)
            pairing = new
            qr = if (scanned == null) new?.qr.orEmpty() else ""
            nextPoll = now + 1500
            if (new?.step == SyncPairing.Step.FAILED) pairingMoved() else show()
        }
    }

    private fun endPairing() {
        val old = pairing ?: return
        pairing = null
        run(work = { old.end(drive) }) { show() }
    }

    private fun pairingMoved() {
        val it = pairing ?: return
        when (it.step) {
            SyncPairing.Step.FAILED -> {
                trouble = textOf(it.trouble)
                phase = if (isOn) SyncPhase.ON else SyncPhase.CHOOSE
                endPairing()
            }
            SyncPairing.Step.DONE -> {
                phase = if (isOn) SyncPhase.ON else SyncPhase.CHOOSE
                val new = it.newSecret
                if (new != null) {
                    isBusy = true
                    join(new)
                } else {
                    window?.tell(text(R.string.sync_connected, it.otherName))
                    nextRound = now + 8000                // it has put its file there by then
                }
                endPairing()
            }
            else -> nextPoll = now + 2000
        }
        show()
    }

    /** Whether the number is the same on the other device. */
    fun answer(yes: Boolean) {
        val it = pairing ?: return
        if (!yes) return cancel()
        busy()
        run(work = { it.allow(drive) }) { why ->
            isBusy = false
            trouble = textOf(why)
            pairingMoved()
        }
    }

    // ---- while it is on

    fun codeKept() = run(work = {}) {
        fresh = false
        save()
        go(SyncPhase.ON)
    }

    /** The user looks at the other devices: a round, if the last one was a while ago. */
    fun look() { if (now - lastRound > 20_000) roundSoon(0) }

    fun refresh() {
        busy()
        asked = true
        needsSignIn = false
        if (nextRound != Long.MAX_VALUE) round()
    }

    fun rename(name: String) {
        val new = syncClean(name.take(40))
        if (new.isNotEmpty()) run(work = {}) {
            core.name = new
            show()
            save()
            roundSoon(0)
        }
    }

    /** The others get a new key, and the user a new recovery code. */
    fun remove(device: SyncDevice) {
        busy()
        run(work = { core.removeDevice(drive, device.id, System.currentTimeMillis()) }) { why ->
            save()                                       // the new key, whatever else happened
            if (device.id in core.peers) {
                trouble = textOf(why)
                isBusy = false
                return@run show()
            }
            fresh = true
            save()
            go(SyncPhase.NEW_CODE)
            round()
        }
    }

    fun turnOff(everything: Boolean) {
        endPairing()
        busy()
        run(work = { last = core.leave(drive, everything) }) { why ->
            // Without a connection it can still be turned off here; what is on the drive stays then.
            if (why != null && everything) {
                trouble = textOf(why)
                go(SyncPhase.ON)
            } else giveUp(first = true)
        }
    }

    /** The user chose anew what goes to the other devices. */
    fun switched() = roundSoon(1500)

    fun send(device: SyncDevice, page: SyncedTab) {
        if (isWeb(page.url)) run(work = { core.send(drive, device.id, page) }) { why ->
            window?.tell(textOf(why) ?: text(R.string.sync_sent, device.name))
        }
    }

    /** "5 minutes ago" */
    fun ago(time: Long): String {
        val current = System.currentTimeMillis()
        return if (current - time < 60_000) text(R.string.just_now)
            else DateUtils.getRelativeTimeSpanString(time, current, DateUtils.MINUTE_IN_MILLIS).toString().replaceFirstChar(Char::lowercase)
    }

    private companion object { const val TAG = "LyraSync" }
}
