package io.github.aftercolour.lyra

import org.wpewebkit.WPEApplication
import org.wpewebkit.wpeview.WebContext

class LyraApp : WPEApplication() {
    /** The engine's session of the ordinary tabs; its processes start with the first page. */
    val webContext: WebContext by lazy { WebContext(this, false, WebContext.shouldUseEphemeralSession()) }
}
