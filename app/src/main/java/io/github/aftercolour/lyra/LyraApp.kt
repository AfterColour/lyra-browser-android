package io.github.aftercolour.lyra

import org.wpewebkit.WPEApplication
import org.wpewebkit.wpeview.WebContext

/** Holds what outlives the window: the engine's session, the downloads and the history. */
class LyraApp : WPEApplication() {
    val store by lazy { Store(this) }
    val history by lazy { History(this) }
    val downloads by lazy { Downloads(this) }
    val adBlock by lazy { AdBlock(this, store.settings) }
    val dangerousSites by lazy { DangerousSites(this, store.settings) }
    val looks by lazy { Looks(this, store.settings) }
    val passwords by lazy { Passwords(this) }
    val notifications by lazy { SiteNotifications(this) }
    val extensions by lazy { Extensions(this) }
    val sync by lazy { Sync(this, store, history) { passwords } }
    val updater by lazy { Updater(this, store.settings) }

    /** The engine's session of the ordinary tabs; its processes start with the first page. */
    val webContext: WebContext by lazy { 
        WebContext(this, false, false).also(notifications::apply).also(extensions::serve).also { it.isTrackingPreventionEnabled = store.settings.hideFromTrackers }
    }
}
