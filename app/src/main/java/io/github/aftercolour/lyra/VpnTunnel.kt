package io.github.aftercolour.lyra

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Handler
import android.os.ParcelFileDescriptor
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * The VPN as Android knows it, for Lyra alone: whatever Lyra sends goes into the tunnel for as long as it is there, or
 * nowhere, also while the server does not answer.
 */
class VpnTunnel : VpnService() {
    override fun onCreate() {
        super.onCreate()
        current.complete(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Also one that was about to end.
        current.complete(this)
        return START_NOT_STICKY
    }

    /** Another app has the VPN now, or the user turned this one off in Android. */
    override fun onRevoke() {
        // Not on the main thread, as Android tells.
        mainExecutor.execute { (application as LyraApp).vpn.revoke() }
        super.onRevoke()
    }

    /** The user took a window of Lyra off the list of recent apps. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val app = application as LyraApp
        // The windows go a moment later.
        Handler(mainLooper).postDelayed({
            if (getSystemService(ActivityManager::class.java).appTasks.isEmpty() && app.windows.isEmpty() && app.downloads.running.isEmpty()) app.vpn.rest()
        }, 3000)
    }

    override fun onDestroy() {
        if (current.getNow(null) === this) current = CompletableFuture()
        super.onDestroy()
    }

    /** Makes the tunnel, in the place of the one before it without a gap. Null if Android does not allow that any more. */
    fun make(conf: WireGuard, name: String): ParcelFileDescriptor? = Builder().run {
        setSession(name)
        addAllowedApplication(packageName)
        for ((address, length) in conf.addresses) addAddress(address, length)
        for (server in conf.dns) addDnsServer(server)
        // Everything goes in, also what the server does not take. Android itself blocks IPv6 where the tunnel has no address for it.
        addRoute("0.0.0.0", 0)
        if (conf.addresses.any { it.first.address.size == 16 }) addRoute("::", 0)
        setMtu(conf.mtu)
        setMetered(false)
        setBlocking(true)
        setUnderlyingNetworks(null)
        establish()
    }

    companion object {
        @Volatile private var current = CompletableFuture<VpnTunnel>()

        /** The service, which starts for it. Not on the main thread, where it starts. */
        fun get(context: Context): VpnTunnel {
            if (!current.isDone) context.startService(Intent(context, VpnTunnel::class.java))
            return current.get(5, TimeUnit.SECONDS)
        }

        fun end() {
            current.getNow(null)?.stopSelf()
            current = CompletableFuture()
        }
    }
}
