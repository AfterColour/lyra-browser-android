package io.github.aftercolour.lyra

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.AtomicFile
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.wireguard.android.backend.GoBackend
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.concurrent.thread

private const val TAG = "LyraVpn"

enum class VpnState { OFF, CONNECTING, ON, LOST }

/** A server of the user. [zone] is the time zone of its city, or "" if that is not known, and [text] its WireGuard file with the key. */
class VpnServer(val id: String, val name: String, val zone: String, val text: String)

/** A WireGuard file that was downloaded and is not added yet. */
class FoundServer(val name: String, val text: String)

/** Every request of Lyra itself goes this way, and waits for the VPN as pages do. Not on the main thread. */
internal fun connect(url: URL): HttpURLConnection {
    gate()
    return url.openConnection() as HttpURLConnection
}

/** Set as Lyra starts. */
@Volatile internal var gate: () -> Unit = {}

/**
 * The VPN of the browser: WireGuard, in the VPN that Android has for apps. Other apps keep the usual connection. While it is
 * to be on, nothing of Lyra goes around it: not before it is there, and not after it was lost.
 */
class Vpn(private val context: Context, private val settings: Settings) {
    private val main = context.mainExecutor
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val box = ServerBox(context)

    var servers by mutableStateOf(box.read())
        private set
    var state by mutableStateOf(VpnState.OFF)
        private set
    /** It is not there after some seconds. */
    var isSlow by mutableStateOf(false)
        private set
    /** Android has no tunnel of Lyra any more, so that pages would go around it: they are closed until it is back. */
    var isRevoked by mutableStateOf(false)
        private set
    var found by mutableStateOf<FoundServer?>(null)
    /** Everything that the VPN changes hears of it here, on the main thread. */
    val onChange = mutableListOf<() -> Unit>()

    val chosen: VpnServer? get() = servers.find { it.id == settings.vpnServer } ?: servers.firstOrNull()
    /** Pages wait. While the server has yet to answer they may begin already, since the tunnel holds what they send. */
    val holds: Boolean get() = state == VpnState.LOST || (state == VpnState.CONNECTING && (isSlow || !isRouted))

    init { if (settings.vpnOn && chosen != null) state = VpnState.CONNECTING }

    /** Some devices, such as televisions, have none. */
    val isPossible = runCatching { VpnService.prepare(context) }.isSuccess

    // ---- what the user does

    /** Goes on with what the user had chosen, as Lyra starts. */
    fun start() {
        if (state != VpnState.CONNECTING || wanted != null) return
        // Another one that the user turned on since is not ended without a word.
        if (!isOtherOn && question() == null) return want()
        isRevoked = true
        set(VpnState.LOST)
    }

    /** What Android asks the user before the first time, or null if it does not. The VPN of another app ends with it. */
    fun question(): Intent? = VpnService.prepare(context)

    /** Lyra is closed: the tunnel comes back with it. Not while there is a window, whose pages would go around it. */
    fun rest() {
        if (state == VpnState.OFF || isRevoked || windows > 0 || onChange.size > 1) return
        synchronized(lock) { wanted = null; number++; lock.notifyAll() }
        set(VpnState.CONNECTING)
    }

    /** Android has no [question] any more. */
    fun turn(on: Boolean) {
        settings.vpnOn = on
        if (on) return want()
        if (state == VpnState.OFF) return
        synchronized(lock) { wanted = null; number++; lock.notifyAll() }
        set(VpnState.OFF)
    }

    private fun want() {
        val server = chosen ?: return
        val conf = WireGuard.read(server.text)?.takeIf { it.isUsable } ?: return
        synchronized(lock) { wanted = conf; number++; lock.notifyAll() }
        set(VpnState.CONNECTING)
        worker
    }

    fun choose(server: VpnServer) {
        if (server.id == chosen?.id) return
        settings.vpnServer = server.id
        if (state == VpnState.OFF || isRevoked) tell() else want()
    }

    /** The place of the server goes to sites, in place of one that was chosen by hand. */
    fun follow(on: Boolean) {
        settings.vpnPlace = on
        if (on) settings.otherPlace = false
        tell()
    }

    fun setZone(server: VpnServer, zone: String) = keep(servers.map { if (it.id == server.id) VpnServer(it.id, it.name, zone, it.text) else it })

    fun remove(server: VpnServer) {
        if (server.id == chosen?.id) turn(false)
        keep(servers.filter { it.id != server.id })
    }

    /** Adds the server of the file, or gives what is wrong with it: a string of Lyra. */
    fun add(file: String, text: String, places: List<Place>): Int? {
        val conf = WireGuard.read(text)
        if (conf?.isAmnezia == true) return R.string.vpn_amnezia
        if (conf?.isUsable != true) return R.string.vpn_bad_file
        val name = file.substringAfterLast('/').removeSuffix(".conf").take(80)
        // The same server again: this file is newer.
        val same = servers.find { old -> WireGuard.read(old.text)?.let { it.endpoint == conf.endpoint && it.publicKey == conf.publicKey } == true }
        val new = VpnServer(same?.id ?: java.util.UUID.randomUUID().toString(), same?.name ?: name, same?.zone ?: zoneOfServer(name, conf, places), text)
        if (state == VpnState.OFF || same != null) settings.vpnServer = new.id
        keep(if (same == null) servers + new else servers.map { if (it === same) new else it })
        if (same != null && state != VpnState.OFF && !isRevoked) want()
        return null
    }

    private fun keep(list: List<VpnServer>) {
        servers = list
        box.write(list)
        tell()
    }

    /** A window of Lyra came onto the screen, or left it. */
    fun setVisible(visible: Boolean) = synchronized(lock) { windows += if (visible) 1 else -1; lock.notifyAll() }

    /** Android took the tunnel away. */
    fun revoke() {
        if (state == VpnState.OFF) return
        Log.i(TAG, "Android ended the tunnel")
        synchronized(lock) { isRouted = false; wanted = null; number++; lock.notifyAll() }
        isRevoked = true
        set(VpnState.LOST)
    }

    /** Whether Android has the VPN of another app now, which ends as this one begins. */
    val isOtherOn: Boolean get() = wanted == null && connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.let {
        it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && it.ownerUid != Process.myUid()
    } == true

    private fun set(to: VpnState, slow: Boolean = false) {
        if (to != VpnState.LOST) isRevoked = false
        if (state != to) Log.i(TAG, "$to")
        state = to
        isSlow = slow
        tell()
    }

    private fun tell() = onChange.toList().forEach { it() }

    // ---- the connection, on a thread of its own

    private val lock = Object()
    // Under the lock: what is to run now, with a number that changes with it.
    private var wanted: WireGuard? = null
    private var number = 0
    @Volatile private var windows = 0
    private val isVisible get() = windows > 0
    @Volatile private var isRouted = false
    private var outside: Network? = null
    private var movedAt = 0L

    // Of the thread alone.
    private var tunnel: ParcelFileDescriptor? = null
    private var handle = -1

    private val worker by lazy {
        // The network below the VPN, for the address of the server.
        connectivity.registerBestMatchingNetworkCallback(NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = synchronized(lock) {
                    if (outside != null || movedAt != 0L) movedAt = now()
                    outside = network
                    lock.notifyAll()
                }
                override fun onLost(network: Network) = synchronized(lock) { if (outside == network) { outside = null; movedAt = now() } }
            }, android.os.Handler(android.os.Looper.getMainLooper()))
        thread(name = "Vpn", isDaemon = true) { run() }
    }

    private fun now() = SystemClock.elapsedRealtime()

    private fun run() {
        var done = -1
        while (true) {
            val (conf, turn) = synchronized(lock) {
                while (number == done) lock.wait()
                wanted to number
            }
            done = turn
            try {
                if (conf == null) end() else hold(conf, turn)
            } catch (e: Exception) {
                // Without a name of a server or an address.
                Log.w(TAG, "The tunnel cannot be made: ${e.javaClass.simpleName}")
                end()
                report(turn) { isRevoked = true; set(VpnState.LOST) }
            }
        }
    }

    private fun isOver(turn: Int) = synchronized(lock) { number != turn }

    /** Runs on the main thread, unless something else is wanted by then. */
    private fun report(turn: Int, what: () -> Unit) = main.execute { if (!isOver(turn)) what() }

    private fun route(on: Boolean) = synchronized(lock) { isRouted = on; lock.notifyAll() }

    private fun stopWireGuard() {
        if (handle >= 0) GoBackend.wgTurnOff(handle)
        handle = -1
    }

    private fun end() {
        route(false)
        stopWireGuard()
        tunnel?.close()
        tunnel = null
        VpnTunnel.end()
    }

    private fun hold(conf: WireGuard, turn: Int) {
        // The new tunnel takes the place of the old one, which goes on until then.
        val service = VpnTunnel.get(context)
        val new = service.make(conf, "Lyra") ?: throw IOException("not allowed")
        stopWireGuard()
        tunnel?.close()
        tunnel = new
        // Android tells apps of it a moment later, and until then they still go around it.
        val limit = now() + 5000
        while (!isInside()) {
            if (now() > limit) throw IOException("no route")
            if (isOver(turn)) return
            Thread.sleep(10)
        }
        route(true)
        report(turn) { tell() }
        val began = now()
        var wasOn = false
        var server: InetAddress? = null
        while (!isOver(turn)) {
            server = find(conf) ?: server
            if (server == null) {
                if (now() - began > 4000 && !wasOn) report(turn) { if (!isSlow) set(VpnState.CONNECTING, true) }
                pause(turn, 1000)
                continue
            }
            stopWireGuard()
            drain(new)
            // WireGuard closes the one that it gets. The tunnel is there for as long as this one is open.
            handle = GoBackend.wgTurnOn("lyra", new.dup().detachFd(), conf.settings(server))
            if (handle < 0) throw IOException("WireGuard: $handle")
            for (socket in listOf(GoBackend.wgGetSocketV4(handle), GoBackend.wgGetSocketV6(handle))) if (socket >= 0) service.protect(socket)
            wasOn = watch(conf, turn, began, wasOn) || wasOn
            // Less often while nobody looks.
            if (!isVisible) pause(turn, 60_000)
        }
    }

    /** Drops what pages have sent into the tunnel by now. They send it again, and WireGuard is not to call the server for it too early. */
    private fun drain(tunnel: ParcelFileDescriptor) {
        val poll = StructPollfd().apply { fd = tunnel.fileDescriptor; events = OsConstants.POLLIN.toShort() }
        val packet = ByteArray(65536)
        var most = 5000
        while (most-- > 0 && Os.poll(arrayOf(poll), 0) > 0 && poll.revents.toInt() and OsConstants.POLLIN != 0) Os.read(tunnel.fileDescriptor, packet, 0, packet.size)
    }

    private fun isInside(): Boolean {
        val network = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return false
        return network.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && network.ownerUid == Process.myUid()
    }

    private fun find(conf: WireGuard): InetAddress? {
        WireGuard.address(conf.host)?.let { return it }
        val network = synchronized(lock) { outside } ?: return null
        val all = runCatching { network.getAllByName(conf.host) }.getOrNull() ?: return null
        return all.find { it.address.size == 4 } ?: all.firstOrNull()
    }

    private fun pause(turn: Int, time: Long) = synchronized(lock) { if (number == turn) lock.wait(time) }

    /** Until the server falls silent, or something else is wanted. Whether it ever answered. */
    private fun watch(conf: WireGuard, turn: Int, began: Long, wasOn: Boolean): Boolean {
        val start = now()
        var isOn = false
        var received = 0L
        var sent = 0L
        // Since when something is sent and nothing comes.
        var silent = 0L
        var asked = 0L
        var last = start
        var isLate = wasOn
        DatagramSocket().use { socket ->
            socket.soTimeout = 1
            var answers = false
            fun ask() {
                asked = now()
                // For the servers of the root: a question that says nothing of the user.
                runCatching { socket.send(DatagramPacket(QUESTION, QUESTION.size, conf.dns[0], 53)) }
            }
            ask()
            while (true) {
                val every = if (!isOn) 100L else if (isVisible) 1000L else 15_000L
                pause(turn, every)
                if (isOver(turn)) return isOn
                val now = now()
                // The phone was asleep.
                if (now - last > every + 5000) silent = 0
                last = now
                if (runCatching { socket.receive(DatagramPacket(ByteArray(1500), 1500)) }.isSuccess) answers = true
                var handshake = 0L
                var comes = 0L
                var goes = 0L
                for (line in GoBackend.wgGetConfig(handle).orEmpty().lineSequence()) when {
                    line.startsWith("last_handshake_time_sec=") -> handshake = line.substringAfter('=').toLong()
                    line.startsWith("rx_bytes=") -> comes = line.substringAfter('=').toLong()
                    line.startsWith("tx_bytes=") -> goes = line.substringAfter('=').toLong()
                }
                if (!isOn) {
                    if (handshake > 0) {
                        isOn = true
                        Log.i(TAG, "Connected after ${now - start} ms")
                        report(turn) { set(VpnState.ON) }
                    // The network came back, or is another one: what was sent before is lost, and WireGuard would wait before it calls again.
                    } else if (now - start > 15_000 || (movedAt > start && outside != null)) return false
                    else {
                        if (now - began > 4000 && !isLate) { isLate = true; report(turn) { set(VpnState.CONNECTING, true) } }
                        if (now - asked > 1000) ask()
                    }
                } else if (comes != received) silent = 0
                else if (goes != sent || silent != 0L || movedAt > asked) {
                    if (silent == 0L) silent = now
                    if (now - silent > (if (answers) 8000 else 20_000)) {
                        Log.i(TAG, "No answer from the server")
                        report(turn) { set(VpnState.LOST) }
                        return true
                    }
                    ask()
                } else if (now - asked > conf.keepalive * 1000L) ask()
                received = comes
                sent = goes
            }
        }
    }

    /** Waits until requests go through the VPN, if it is to be on. */
    fun pass() {
        if (!settings.vpnOn || chosen == null) return
        val limit = now() + 20_000
        synchronized(lock) {
            while (!isRouted) {
                val left = limit - now()
                if (!settings.vpnOn) return
                if (isRevoked || left <= 0) throw IOException("The VPN is not there")
                lock.wait(minOf(left, 1000))
            }
        }
    }
}

// The servers of the root, asked over DNS.
private val QUESTION = byteArrayOf(0x4c, 0x79, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 2, 0, 1)

/** The servers in a file of their own, encrypted with a key that Android keeps. */
private class ServerBox(private val context: Context) {
    private val path = File(context.filesDir, "vpn")
    private val file = AtomicFile(path)
    private var isUnread = false

    fun read(): List<VpnServer> {
        if (!path.exists()) return emptyList()
        return try {
            val data = file.readFully()
            val plain = Cipher.getInstance(CIPHER).run { init(Cipher.DECRYPT_MODE, checkNotNull(key()), GCMParameterSpec(128, data, 0, 12)); doFinal(data, 12, data.size - 12) }
            val list = JSONArray(String(plain))
            List(list.length()) { i -> list.getJSONObject(i).let { VpnServer(it.getString("id"), it.getString("name"), it.getString("zone"), it.getString("conf")) } }
        } catch (e: Exception) {
            Log.w(TAG, "The servers cannot be read: ${e.javaClass.simpleName}")
            isUnread = true
            emptyList()
        }
    }

    fun write(servers: List<VpnServer>) {
        // Android may have the key again later.
        if (isUnread) path.renameTo(File(path.path + ".lost"))
        isUnread = false
        try {
            val json = JSONArray(servers.map { JSONObject().put("id", it.id).put("name", it.name).put("zone", it.zone).put("conf", it.text) }).toString()
            val data = Cipher.getInstance(CIPHER).run { init(Cipher.ENCRYPT_MODE, key() ?: newKey()); iv + doFinal(json.toByteArray()) }
            val out = file.startWrite()
            try { out.write(data); file.finishWrite(out) } catch (e: IOException) { file.failWrite(out); throw e }
        } catch (e: Exception) {
            Log.w(TAG, "The servers cannot be written: ${e.javaClass.simpleName}")
        }
    }

    private fun key() = KeyStore.getInstance(KEYSTORE).apply { load(null) }.getKey(KEY_NAME, null) as SecretKey?

    private fun newKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
        init(KeyGenParameterSpec.Builder(KEY_NAME, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
    }.generateKey()
}

private const val KEYSTORE = "AndroidKeyStore"
private const val KEY_NAME = "lyra.vpn"
private const val CIPHER = "AES/GCM/NoPadding"
