package io.github.aftercolour.lyra

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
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

/** Where the files are. */
enum class SyncPlace { NONE, GOOGLE, SERVER }

/** Another device, as it is shown. */
class SyncDevice(val id: String, val name: String, val isPhone: Boolean, val seen: Long, val tabs: List<SyncedTab>)

/**
 * The bookmarks, open tabs, history, settings and passwords of the user's devices, through encrypted files in a storage of their own: a [WebDavDrive] or [GoogleDrive]. Used on the main thread;
 * what takes time is done in steps on another one, one after the other.
 */
class Sync(private val context: Context, private val store: Store, private val history: History, passwordsOf: () -> Passwords) {
    /** Read from their file only when they are needed. */
    private val passwords by lazy(passwordsOf)

    // While a step runs these belong to it. The main thread shows what show() copied before.
    private val core = SyncCore()
    private val google = GoogleDrive()
    private val server = WebDavDrive()
    private var where = SyncPlace.NONE
    private val drive: SyncDrive get() = if (where == SyncPlace.SERVER) server else google

    private fun leavePlace(last: Boolean) {
        if (where == SyncPlace.GOOGLE) google.signOut(last)
        server.forget()
        where = SyncPlace.NONE
    }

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

    val offersGoogle get() = GoogleDrive.isAvailable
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
    var place by mutableStateOf(SyncPlace.NONE)
        private set
    /** Of Google, or the name of the server. */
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
        /** Settings were changed by another device. */
        fun applyChoices()
    }

    private var signIn: GoogleDrive.SignIn? = null
    /** The sign-in is for a synchronization that is on. */
    private var again = false
    /** The code that waits for the sign-in. */
    private var waiting: String? = null
    /** What the user has typed for a server, but for the password: for the next try. */
    var typed = "" to ""
        private set
    /** The code that was read before the password did not fit. */
    private var unused: String? = null
    /** The recovery code was not written down yet. */
    private var fresh = false
    /** The user wants a round now, and hears if there is no connection. */
    private var asked = false
    private var failures = 0
    private var nextRound = 0L
    private var awaitUntil = 0L          // a device was just connected and has not put its file there yet
    private var awaitMore = 0            // than this many devices
    private var lastRound = 0L
    private var nextPoll = 0L
    private var nextQuick = 0L           // when to see whether there is something new
    private var bookmarksThen = 0
    private var tabsThen = emptyList<SyncedTab>()
    /** The history and the settings that the last round had. */
    private var historyThen = -1
    private var removalsThen = 0
    private var choicesThen = emptyMap<String, String>()
    private var passwordsThen = 0
    private var visible = false

    private fun text(id: Int, vararg values: Any) = context.getString(id, *values)
    private val now get() = SystemClock.elapsedRealtime()

    init {
        isOn = load()
        if (core.name.isEmpty()) core.name = Global.getString(context.contentResolver, Global.DEVICE_NAME)?.take(40).orEmpty().ifBlank { android.os.Build.MODEL }
        history.trackRemovals(isOn && sharesHistory)
        if (isOn) phase = if (fresh) SyncPhase.NEW_CODE else SyncPhase.ON
        show()
    }

    // ---- kept on this device

    private fun save() {
        if (!core.on) return file.delete()
        val out = runCatching { file.startWrite() }.getOrNull() ?: return
        try {
            val hidden = secret.hide(JSONObject().put("v", 1).put("place", where.ordinal).put("google", google.refreshToken).put("account", google.account)
                .put("url", server.url).put("user", server.user).put("password", server.password).put("fresh", fresh).put("core", core.save()).toString())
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
            where = SyncPlace.entries[v.optInt("place", SyncPlace.GOOGLE.ordinal)]
            google.refreshToken = v.optString("google")
            google.account = v.optString("account")
            server.url = v.optString("url")
            server.user = v.optString("user")
            server.password = v.optString("password")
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
        SyncTrouble.SIGNED_OUT -> text(if (place == SyncPlace.SERVER) R.string.sync_password_changed else R.string.sync_signed_out)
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

    private fun textOf(why: WebDavDrive.Trouble) = text(when (why) {
        WebDavDrive.Trouble.BAD_ADDRESS -> R.string.sync_bad_address
        WebDavDrive.Trouble.NOT_SECURE -> R.string.sync_not_secure
        WebDavDrive.Trouble.NO_SERVER -> R.string.sync_no_server
        WebDavDrive.Trouble.UNTRUSTED -> R.string.sync_untrusted
        WebDavDrive.Trouble.NOT_WEBDAV -> R.string.sync_not_webdav
        WebDavDrive.Trouble.WRONG_PASSWORD -> R.string.sync_wrong_password
        WebDavDrive.Trouble.NO_FOLDER -> R.string.sync_no_folder
    })

    private fun show() {
        if (running) return
        place = where
        account = if (where == SyncPlace.SERVER) server.host else google.account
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

    /** Not while this phone is to keep none. */
    private val sharesHistory get() = settings.syncHistory && settings.recordHistory

    private fun mergeHistory() {
        history.trackRemovals(sharesHistory)
        removalsThen = history.removals
        if (!sharesHistory || historyThen == history.version && !core.historyWaits) return
        val now = System.currentTimeMillis()
        val h = history.forSync()
        if (core.mergeHistory(h, now)) {
            history.fromSync(h)
            Log.i(TAG, "${h.pages.size} pages in the history after the merge, ${System.currentTimeMillis() - now} ms")
        }
        // First the history, then which files of the others it has: as with the bookmarks.
        history.save()
        historyThen = if (core.planHistory(h, now)) history.version else -1
    }

    private fun mergeSettings() {
        if (!settings.syncSettings) return
        val set = core.mergeSettings(syncChoicesNow(settings), SYNC_USUAL_CHOICES, System.currentTimeMillis())
        if (set.isNotEmpty()) syncChoicesApply(settings, set, window)
        choicesThen = syncChoicesNow(settings)
        core.settings.set(choicesThen)
    }

    /** Not while others keep them: Lyra neither saves nor fills in then. */
    val sharesPasswords get() = settings.syncPasswords && settings.passwords == PASSWORDS_IN_LYRA

    private fun mergePasswords() {
        passwordsThen = passwords.version
        if (!sharesPasswords) return
        val l = passwords.forSync() ?: return
        // First the passwords, then what the others are told: as with the bookmarks.
        if (core.mergePasswords(l, System.currentTimeMillis()) && !passwords.keep()) core.keepPasswords()
    }

    private fun roundEnded(why: SyncTrouble?) {
        if (core.historyBase != 0L) history.setPublished(core.historyBase)
        core.historyBase = 0
        if (why != null) historyThen = -1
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
        if (devices.size > awaitMore || lastRound > awaitUntil) awaitUntil = 0 else if (why == null) nextRound = lastRound + 8000
    }

    private fun round() {
        if (!isOn || needsSignIn) return
        nextRound = Long.MAX_VALUE                       // none until this one has ended
        val withHistory = sharesHistory
        val withSettings = settings.syncSettings
        val withPasswords = sharesPasswords
        run(work = {
            core.shareHistory = withHistory
            core.shareSettings = withSettings
            core.sharePasswords = withPasswords
            core.fetch(drive, System.currentTimeMillis())
        }) { why ->
            // Another device, but still: web pages only.
            for (page in core.received) if (isWeb(page.url)) window?.receive(page)
            core.received.clear()
            if (why != null) return@run roundEnded(why)
            if (settings.syncBookmarks) mergeBookmarks()
            mergeHistory()
            mergeSettings()
            mergePasswords()
            save()
            val tabs = tabsNow ?: tabsThen
            tabsThen = tabs
            run(first = true, work = { core.push(drive, tabs, System.currentTimeMillis()) }) { roundEnded(it) }
        }
    }

    /** Nobody tells Lyra when another device writes something. While it is on the screen it looks often, so that a bookmark or a
     *  password made on the computer is there soon; a look is one small request, and a round follows only if there is news. */
    private fun quickLook() {
        if (context.getSystemService(PowerManager::class.java).isPowerSaveMode) { nextQuick = now + QUICK; return }
        nextQuick = Long.MAX_VALUE
        var news = false
        run(work = { news = core.look(drive) }) { why ->
            nextQuick = now + if (why == null && devices.isNotEmpty()) QUICK else 3 * QUICK
            when {
                !isOn -> Unit
                why == SyncTrouble.SIGNED_OUT -> roundEnded(why)     // no use to try again: the user hears of it
                why != null -> Unit                                  // the next round tells, if it lasts
                news -> roundSoon(0)
                else -> updated = System.currentTimeMillis()
            }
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
            if (lastRound != 0L && sharesHistory && removalsThen != history.removals) { removalsThen = history.removals; roundSoon(4000) }
            if (lastRound != 0L && sharesPasswords && passwordsThen != passwords.version) { passwordsThen = passwords.version; roundSoon(4000) }
            if (lastRound != 0L && settings.syncSettings && now - lastRound > 5000 && nextRound > now + 4000)
                syncChoicesNow(settings).let { if (it != choicesThen) { choicesThen = it; roundSoon(4000) } }
            if (lastRound != 0L && now - lastRound > 60_000 && nextRound > now + 4000) tabsNow?.let { if (it != tabsThen) { tabsThen = it; roundSoon(4000) } }
            if (now >= nextRound) round()
            else if (lastRound != 0L && failures == 0 && !needsSignIn && nextRound > now + 4000 && now >= nextQuick && now - lastRound >= QUICK) quickLook()
        }
    }

    /** Lyra comes to the screen, or leaves it. */
    fun setVisible(on: Boolean) {
        if (visible == on) return
        visible = on
        if (on) {
            // The pages come first.
            if (lastRound == 0L || now - lastRound > 60_000) roundSoon(2000)
            main.postDelayed(tick, 1000)
        } else if (isOn && nextRound != Long.MAX_VALUE && lastRound != 0L && (bookmarksThen != store.bookmarks.version && settings.syncBookmarks || (tabsNow ?: tabsThen) != tabsThen ||
                sharesHistory && historyThen != history.version || sharesPasswords && passwordsThen != passwords.version || settings.syncSettings && choicesThen != syncChoicesNow(settings))) {
            // The others see at once what was left open here. Android gives an app a moment for that.
            round()
        }
    }

    // ---- turning on

    private var last = false                   // it was the only device (the thread of the drive)

    private fun giveUp(first: Boolean = false) = run(first, work = { core.forget(); leavePlace(last); last = false }) {
        isOn = false
        history.trackRemovals(false)
        passwords.forgetSync()
        settings.syncPasswords = false                    // the next time it is asked again
        fresh = false
        needsSignIn = false
        updated = 0
        lastRound = 0
        save()
        go(SyncPhase.OFF)
    }

    private fun started() {
        isOn = true
        history.trackRemovals(false)                      // what was removed before does not concern the others
        passwords.forgetSync()
        historyThen = -1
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

    fun useGoogle(code: String? = null) {
        waiting = code
        again = false
        trouble = null
        run(work = { where = SyncPlace.GOOGLE }) {
            go(SyncPhase.SIGNING_IN)
            openSignIn()
        }
    }

    /** A server, or a new password for the one in use. */
    fun useServer(address: String, user: String, password: String, code: String? = null) {
        busy()
        val with = code ?: unused.takeIf { address to user == typed }
        typed = address to user
        unused = with
        var why: WebDavDrive.Trouble? = null
        run(work = {
            why = server.connect(address, user, password)
            if (why == null) where = SyncPlace.SERVER
        }) {
            why?.let {
                trouble = textOf(it)
                return@run go(if (isOn) SyncPhase.ON else SyncPhase.OFF)
            }
            typed = "" to ""
            unused = null
            if (!isOn) return@run signedIn(with)
            needsSignIn = false
            save()
            go(SyncPhase.ON)
            round()
        }
    }

    /** The server and the login of the synchronization, for a new password. */
    val serverNow get() = if (running) null else server.url to server.user

    private fun signedIn(code: String?) {
        show()
        if (code != null) connect(code) else lookThere()
    }

    /** What has to be done with a code that was read. */
    sealed interface Scanned {
        /** It is on its way. */
        object Fine : Scanned
        /** The password for this server is missing. */
        class Server(val address: String, val user: String) : Scanned
    }

    fun scanned(code: String): Scanned {
        if (isOn || place != SyncPlace.NONE) {
            connect(code)
            return Scanned.Fine
        }
        val to = SyncPairing.whereOf(code)
        if (to != null && to.startsWith("w") && '\n' in to) return Scanned.Server(to.substring(1).substringBefore('\n'), to.substringAfter('\n'))
        if (to == "g" && offersGoogle) useGoogle(code) else trouble = text(R.string.sync_not_a_code)
        return Scanned.Fine
    }

    fun signInAgain() {
        again = true
        openSignIn()
    }

    /** Whether the page belongs to the sign-in that is going on: nothing for the history. */
    fun isSignIn(url: String) = signIn?.let { siteOf(it.url) == siteOf(url) } ?: false

    /** Whether the address is the answer to the sign-in, which is for Lyra: no page opens there. */
    fun takes(url: String): Boolean {
        val sign = signIn ?: return false
        if (!sign.isAnswer(url)) return false
        signIn = null
        val before = account
        busy()
        main.post { window?.closeSignIn() }
        run(work = { google.finish(sign, url) }) { why ->
            window?.showSync()
            if (again) {
                again = false
                needsSignIn = why != null
                trouble = textOf(why)
                if (why == null && before.isNotEmpty() && google.account != before) {
                    // The files are on the other drive; a new set here would look like everything is gone.
                    trouble = text(R.string.sync_other_account, before)
                    needsSignIn = true
                    google.account = before
                } else if (why == null) save()
                go(SyncPhase.ON)
                round()
            } else if (why == null) signedIn(waiting)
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
            if (why == null && !there) return@run create()
            trouble = textOf(why)
            go(if (there) SyncPhase.CHOOSE else SyncPhase.OFF)
        }
    }

    fun cancel() {
        signIn = null
        waiting = null
        trouble = null
        val connected = phase in setOf(SyncPhase.SHOWING, SyncPhase.CONNECTING, SyncPhase.CONFIRM, SyncPhase.APPROVE)
        endPairing()
        if (isOn) return go(SyncPhase.ON)
        if (connected) return go(SyncPhase.CHOOSE)
        phase = SyncPhase.OFF
        isBusy = false
        run(work = { leavePlace(last = false) }) { show() }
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
        run(work = { new = System.currentTimeMillis().let { if (scanned == null) SyncPairing.show(drive, core, it, if (where == SyncPlace.SERVER) "w${server.url}\n${server.user}" else "g") else SyncPairing.scan(drive, core, scanned, it) } }) { why ->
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
                    nextRound = now + 8000                // most have put their file there by then
                    awaitUntil = now + 2 * 60_000
                    awaitMore = devices.size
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
    fun switched() {
        if (!sharesPasswords) passwords.forgetSync()
        roundSoon(1500)
    }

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

    private companion object {
        const val TAG = "LyraSync"
        const val QUICK = 20_000L
    }
}
