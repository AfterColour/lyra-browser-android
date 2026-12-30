package io.github.aftercolour.lyra

import org.wpewebkit.WPEApplication
import org.wpewebkit.wpeview.WebContext

/** Holds what outlives the window: the engine's session, the downloads and the history. */
class LyraApp : WPEApplication() {
    // Also the processes of WebKit begin here.
    override fun onCreate() {
        super.onCreate()
        gate = { vpn.pass() }
    }

    val store by lazy { Store(this) }
    val history by lazy { History(this) }
    val downloads by lazy { Downloads(this) }
    val adBlock by lazy { AdBlock(this, store.settings) }
    val dangerousSites by lazy { DangerousSites(this, store.settings) }
    val looks by lazy { Looks(this, store.settings) }
    val passwords by lazy { Passwords(this) }
    val notifications by lazy { SiteNotifications(this) }
    val push by lazy { Push(this) }
    val extensions by lazy { Extensions(this) }
    val sync by lazy { Sync(this, store, history) { passwords } }
    val vpn: Vpn by lazy { Vpn(this, store.settings).also { it.onChange += places::apply } }
    val places: Places by lazy { Places(this, store.settings) { vpn } }
    val updater by lazy { Updater(this, store.settings) }

    /** The engine's session of the ordinary tabs; its processes start with the first page. */
    val webContext: WebContext by lazy {
        WebContext(this, false, false).also(push::serve).also(notifications::apply).also(extensions::serve).also { it.isTrackingPreventionEnabled = store.settings.hideFromTrackers }.also(places::equip)
    }

    /** Some page of a window has given WebKit the settings by now. */
    internal var hasPages = false
    internal val windows = mutableListOf<Browser>()

    /** Whether the user sees a page of the site of that address. */
    internal fun isInSight(url: String) = windows.any { it.isInSight(url) }
}
