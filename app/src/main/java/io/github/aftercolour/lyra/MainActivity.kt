package io.github.aftercolour.lyra

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import io.github.aftercolour.lyra.ui.BrowserScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

class MainActivity : ComponentActivity() {
    private lateinit var browser: Browser

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (android.os.Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        browser = Browser(this, Store(this))
        browser.start()
        // A recreated activity still has the intent that it has already opened.
        if (savedInstanceState == null) openFrom(intent)
        setContent {
            // Lyra can be killed while it is on the screen, so the tabs are written soon after they change.
            LaunchedEffect(Unit) {
                snapshotFlow { browser.session() }.collectLatest {
                    delay(1000)
                    browser.save()
                }
            }
            BackHandler(enabled = browser.canGoBack) { browser.back() }
            BrowserScreen(browser)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openFrom(intent)
    }

    private fun openFrom(intent: Intent) {
        val uri = intent.data?.takeIf { intent.action == Intent.ACTION_VIEW } ?: return
        // Other apps may open web pages only.
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return
        // An empty tab takes the address; a private one never does.
        val empty = browser.selected?.let { it.url == null && !it.isPrivate } == true
        if (empty) browser.open(uri.toString()) else browser.newTab(uri.toString())
    }

    override fun onStop() {
        browser.save()
        super.onStop()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) browser.freeAllHiddenPages()
    }

    override fun onDestroy() {
        browser.destroy()
        super.onDestroy()
    }
}
