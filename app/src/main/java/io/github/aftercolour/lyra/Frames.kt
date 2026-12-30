package io.github.aftercolour.lyra

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import org.wpewebkit.wpeview.WebView

/** How often pages draw: as often as the screen, or about 60 times a second. */
class Frames(private val browser: Browser) {
    private val activity = browser.activity
    private val power = activity.getSystemService(PowerManager::class.java)
    private val powerChanged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = apply()
    }

    init {
        ContextCompat.registerReceiver(activity, powerChanged, IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    /** Whether a screen of the phone can do more than 60. */
    val areUseful get() = activity.display.supportedModes.any { it.refreshRate > 65 }

    fun apply(view: WebView) {
        val spares = !browser.settings.smoothPages || power.isPowerSaveMode
        if (view.settings.near60FpsEnabled != spares) view.settings.near60FpsEnabled = spares
    }

    fun apply() {
        for (tab in browser.tabs) tab.view?.let(::apply)
        browser.extensionPage?.view?.let(::apply)
    }

    fun destroy() = activity.unregisterReceiver(powerChanged)
}
