package io.github.aftercolour.lyra.ui

import android.content.Context
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import io.github.aftercolour.lyra.Problem
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.siteOf
import org.wpewebkit.wpeview.WebView

/** Holds the page of the selected tab, and tells which way the finger scrolls it. */
private class PageHost(context: Context, private val browser: Browser) : FrameLayout(context) {
    private var ignored = false
    private val presses = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onLongPress(event: MotionEvent) {
            if (event.pointerCount > 1 || width == 0 || height == 0) return
            browser.pressed(event.x / width, event.y / height) {
                // The page gets no tap out of this touch.
                val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                super@PageHost.dispatchTouchEvent(cancel)
                cancel.recycle()
                ignored = true
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            }
        }
    })
    private val slop = ViewConfiguration.get(context).scaledTouchSlop * 2
    private var fromY = 0f

    fun show(page: WebView?) {
        if (getChildAt(0) === page) return
        removeAllViews()
        if (page == null) return
        (page.parent as? FrameLayout)?.removeView(page)
        addView(page, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        // Android makes the surface of the page as it draws the window, and Compose may have nothing to draw now.
        post {
            page.requestLayout()
            rootView.invalidate()
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        presses.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_DOWN) ignored = false
        if (ignored) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> fromY = event.y
            MotionEvent.ACTION_MOVE -> if (event.pointerCount == 1) {
                val moved = event.y - fromY
                if (moved < -slop || moved > slop) {
                    if (!browser.settings.barOnTop) browser.compact = moved < 0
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
    val onSky = tab.url == null && !browser.overview && !browser.editing && browser.screen == null
    val top = browser.settings.barOnTop
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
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
                    if (browser.menu) MenuCard(browser, Modifier.heightIn(max = 480.dp))
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    // The page ends where the small capsule begins, so that the end of a page is never covered.
                    val around = when {
                        browser.fullscreen -> Modifier
                        wide -> Modifier.windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End))
                        typing -> Modifier.safeDrawingPadding().padding(bottom = if (browser.finding) CAPSULE_HEIGHT + 8.dp else 0.dp)
                        browser.finding -> Modifier.safeDrawingPadding().padding(bottom = CAPSULE_HEIGHT + 8.dp)
                        top -> Modifier.safeDrawingPadding().padding(top = CAPSULE_HEIGHT + 8.dp)
                        else -> Modifier.safeDrawingPadding().padding(bottom = CAPSULE_COMPACT_HEIGHT + 4.dp)
                    }
                    AndroidView({ PageHost(it, browser) }, Modifier.fillMaxSize().then(around)) { it.show(tab.shownView) }
                    if (tab.url == null) StartPage(browser, tab.isPrivate, Modifier.fillMaxSize())
                    tab.problem?.let { ProblemCard(browser, it, siteOf(tab.url.orEmpty()), Modifier.fillMaxSize()) }
                    val covered = browser.overview || browser.editing || browser.screen != null
                    if ((wide || browser.finding) && !covered) Column(Modifier.align(Alignment.BottomCenter).safeDrawingPadding()
                        .padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        browser.question?.let { QuestionCard(browser, it) }
                        if (browser.finding) FindBar(browser)
                    }
                }
            }
            if (!wide && !browser.fullscreen && !browser.finding && (!typing || browser.question != null)) {
                CompositionLocalProvider(LocalPalette provides if (onSky) SkyPalette else palette) {
                    if (browser.menu) Box(Modifier.fillMaxSize().clickable(null, null) { browser.menu = false })
                    Column(Modifier.align(if (top) Alignment.TopCenter else Alignment.BottomCenter).safeDrawingPadding()
                        .padding(horizontal = 10.dp, vertical = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        if (top && !typing) Capsule(browser)
                        val question = browser.question.takeIf { !browser.menu }
                        if (question != null) QuestionCard(browser, question)
                        AnimatedVisibility(browser.menu, Modifier.weight(1f, false).align(Alignment.End).padding(vertical = 8.dp),
                            fadeIn() + scaleIn(initialScale = .92f), fadeOut() + scaleOut(targetScale = .92f)) {
                            MenuCard(browser)
                        }
                        if (!top && !typing) Capsule(browser)
                    }
                }
            }
            AnimatedVisibility(browser.overview, enter = fadeIn() + scaleIn(initialScale = 1.06f),
                exit = fadeOut() + scaleOut(targetScale = 1.06f)) { Overview(browser, Modifier.fillMaxSize()) }
            AnimatedVisibility(browser.editing, enter = fadeIn(), exit = fadeOut()) {
                AddressEditor(browser, Modifier.fillMaxSize())
            }
            // The settings stay where they were while one of their own pages is open.
            val settingsScroll = remember(browser.screen == null) { ScrollState(0) }
            AnimatedContent(browser.screen, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen") { screen ->
                if (screen != null) ScreenFrame(browser, screen, settingsScroll)
            }
            NoticePill(browser, Modifier.align(Alignment.BottomCenter).safeDrawingPadding()
                .padding(bottom = CAPSULE_HEIGHT + 14.dp, start = 12.dp, end = 12.dp))
            SheetCard(browser)
        }
    }
}

@Composable
private fun ProblemCard(browser: Browser, what: Problem, site: String, modifier: Modifier) {
    val palette = LocalPalette.current
    Column(modifier.background(palette.page).clickable(null, null) {}.padding(32.dp), Arrangement.Center,
        Alignment.CenterHorizontally) {
        Label(stringResource(what.title), size = 20.sp, weight = FontWeight.Medium, align = TextAlign.Center, lines = 3)
        Spacer(Modifier.height(6.dp))
        Label(site, color = palette.text2)
        if (what.text != null) {
            Spacer(Modifier.height(14.dp))
            Label(stringResource(what.text), Modifier.widthIn(max = 420.dp), palette.text2, align = TextAlign.Center, lines = 8)
        }
        Spacer(Modifier.height(20.dp))
        TextButton(stringResource(R.string.try_again), main = true) { browser.reload() }
        if (what.insecure != null) {
            Spacer(Modifier.height(10.dp))
            TextButton(stringResource(R.string.open_anyway)) { browser.openInsecure(what.insecure) }
        }
    }
}
