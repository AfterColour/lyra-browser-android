package io.github.aftercolour.lyra.ui

import android.content.Context
import android.content.Intent
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.siteOf
import org.wpewebkit.wpeview.WebView

/** Holds the page of the selected tab, and tells which way the finger scrolls it. */
private class PageHost(context: Context) : FrameLayout(context) {
    var onScroll: (down: Boolean) -> Unit = {}
    private val slop = ViewConfiguration.get(context).scaledTouchSlop * 2
    private var fromY = 0f

    fun show(page: WebView?) {
        if (getChildAt(0) === page) return
        removeAllViews()
        if (page == null) return
        (page.parent as? FrameLayout)?.removeView(page)
        addView(page, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> fromY = event.y
            MotionEvent.ACTION_MOVE -> if (event.pointerCount == 1) {
                val moved = event.y - fromY
                if (moved < -slop || moved > slop) {
                    onScroll(moved < 0)
                    fromY = event.y
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }
}

@Composable
fun BrowserScreen(browser: Browser) {
    val palette = if (isSystemInDarkTheme()) DarkPalette else LightPalette
    val activity = LocalContext.current as ComponentActivity
    val tab = browser.selected ?: return
    val onSky = tab.url == null && !browser.overview && !browser.editing
    val top = browser.store.barOnTop
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val share: (String) -> Unit = {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, it)
        activity.startActivity(Intent.createChooser(send, null))
    }

    CompositionLocalProvider(LocalPalette provides palette) {
        BoxWithConstraints(Modifier.fillMaxSize().background(palette.page)) {
            val wide = maxWidth >= 600.dp
            SideEffect {
                val bars = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
                bars.isAppearanceLightStatusBars = !palette.dark && !(onSky && !wide)
                bars.isAppearanceLightNavigationBars = !palette.dark && !onSky
                bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (browser.fullscreen) bars.hide(WindowInsetsCompat.Type.systemBars())
                else bars.show(WindowInsetsCompat.Type.systemBars())
            }
            Row(Modifier.fillMaxSize()) {
                if (wide && !browser.fullscreen) SideTabs(browser, Modifier.width(260.dp).fillMaxHeight()) {
                    if (browser.menu) MenuCard(browser, share = share)
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    // The page ends where the small capsule begins, so that the end of a page is never covered.
                    val around = when {
                        browser.fullscreen -> Modifier
                        wide -> Modifier.windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End))
                        typing -> Modifier.safeDrawingPadding()
                        top -> Modifier.safeDrawingPadding().padding(top = CAPSULE_HEIGHT + 8.dp)
                        else -> Modifier.safeDrawingPadding().padding(bottom = CAPSULE_COMPACT_HEIGHT + 4.dp)
                    }
                    AndroidView({ PageHost(it) }, Modifier.fillMaxSize().then(around)) { host ->
                        host.onScroll = { down -> if (!browser.store.barOnTop) browser.compact = down }
                        host.show(tab.view)
                    }
                    if (tab.url == null) StartPage(browser, tab.isPrivate, Modifier.fillMaxSize())
                    tab.problem?.let { Problem(it, siteOf(tab.url.orEmpty()), Modifier.fillMaxSize(), browser::reload) }
                }
            }
            if (!wide && !browser.fullscreen && !browser.overview && !browser.editing && !typing) {
                CompositionLocalProvider(LocalPalette provides if (onSky) SkyPalette else palette) {
                    if (browser.menu) Box(Modifier.fillMaxSize().clickable(null, null) { browser.menu = false })
                    Column(Modifier.align(if (top) Alignment.TopCenter else Alignment.BottomCenter).safeDrawingPadding()
                        .padding(horizontal = 10.dp, vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (top) Capsule(browser)
                        AnimatedVisibility(browser.menu, Modifier.align(Alignment.End).padding(vertical = 8.dp),
                            fadeIn() + scaleIn(initialScale = .92f), fadeOut() + scaleOut(targetScale = .92f)) {
                            MenuCard(browser, share = share)
                        }
                        if (!top) Capsule(browser)
                    }
                }
            }
            AnimatedVisibility(browser.overview, enter = fadeIn() + scaleIn(initialScale = 1.06f),
                exit = fadeOut() + scaleOut(targetScale = 1.06f)) { Overview(browser, Modifier.fillMaxSize()) }
            AnimatedVisibility(browser.editing, enter = fadeIn(), exit = fadeOut()) {
                AddressEditor(browser, Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun Problem(what: Int, site: String, modifier: Modifier, retry: () -> Unit) {
    val palette = LocalPalette.current
    Column(modifier.background(palette.page).clickable(null, null) {}.padding(32.dp), Arrangement.Center,
        Alignment.CenterHorizontally) {
        Label(stringResource(what), size = 20.sp, weight = FontWeight.Medium, align = TextAlign.Center, lines = 3)
        Spacer(Modifier.height(6.dp))
        Label(site, color = palette.text2)
        Spacer(Modifier.height(20.dp))
        Box(Modifier.clip(RoundedCornerShape(22.dp)).background(palette.field).tap(action = retry)
            .padding(horizontal = 22.dp, vertical = 12.dp)) { Label(stringResource(R.string.try_again)) }
    }
}
