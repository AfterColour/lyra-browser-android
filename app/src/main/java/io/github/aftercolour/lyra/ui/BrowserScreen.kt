package io.github.aftercolour.lyra.ui

import android.content.Context
import android.os.Build
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.animation.*
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import io.github.aftercolour.lyra.BarButton
import io.github.aftercolour.lyra.BarStyle
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.Problem
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.SIDE_ICONS
import io.github.aftercolour.lyra.SIDE_LEAST
import io.github.aftercolour.lyra.SIDE_MOST
import io.github.aftercolour.lyra.Screen
import io.github.aftercolour.lyra.SyncPhase
import io.github.aftercolour.lyra.Tab
import io.github.aftercolour.lyra.TabPair
import io.github.aftercolour.lyra.siteOf
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import org.wpewebkit.wpeview.WebView

/** In dp: the narrowest page that most sites are made for, and the width of a usual phone. */
private const val LEAST_PAGE = 320f
private const val USUAL_PAGE = 360f

/** Holds the page of the selected tab, or that of one [tab] that gets selected with a touch, and tells which way the finger scrolls it. */
internal class PageHost(context: Context, private val browser: Browser, private val tab: Tab? = null) : FrameLayout(context) {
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
                heldAt = last
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            }
        }
    })
    private val slop = ViewConfiguration.get(context).scaledTouchSlop * 2
    private var fromY = 0f
    /** Where the finger was as it had been held on something. */
    private var heldAt: Offset? = null
    private var last = Offset.Zero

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

    /** The size of the page when it is not in the small window over other apps. */
    private var ownWidth = 0
    private var ownHeight = 0

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val page = getChildAt(0)
        val floats = browser.activity.isInPictureInPictureMode && ownWidth > 0 && ownHeight > 0 && width > 0 && height > 0
        if (!floats) {
            ownWidth = width
            ownHeight = height
            val dp = resources.displayMetrics.density
            val least = if (tab == null || width == 0) 0f else (width / dp / .8f).coerceIn(LEAST_PAGE, USUAL_PAGE) * dp
            if (page != null && width < least) {
                // Sites are made for no less than the width of a phone, so a narrower half shows them smaller.
                setMeasuredDimension(width, height)
                val scale = width / least
                ownWidth = least.roundToInt()
                ownHeight = (height / scale).roundToInt()
                page.run {
                    pivotX = 0f; pivotY = 0f; scaleX = scale; scaleY = scale; translationX = 0f; translationY = 0f
                    measure(MeasureSpec.makeMeasureSpec(ownWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ownHeight, MeasureSpec.EXACTLY))
                }
                return
            }
            page?.run { scaleX = 1f; scaleY = 1f; translationX = 0f; translationY = 0f }
            return super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }
        // The page keeps its size and knows nothing of that window, as some players stop when theirs gets small. The video
        // is in the middle of the page, as large as it can be, and that part of it is what the window shows.
        setMeasuredDimension(width, height)
        val scale = width / minOf(ownWidth.toFloat(), ownHeight * width / height.toFloat())
        page?.run {
            pivotX = 0f
            pivotY = 0f
            scaleX = scale
            scaleY = scale
            translationX = (width - ownWidth * scale) / 2
            translationY = (height - ownHeight * scale) / 2
            measure(MeasureSpec.makeMeasureSpec(ownWidth, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ownHeight, MeasureSpec.EXACTLY))
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && tab != null && tab !== browser.selected) browser.select(tab)
        presses.onTouchEvent(event)
        browser.edge.stir()
        last = Offset(event.x, event.y)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { ignored = false; heldAt = null; browser.drags.lift = null }
            MotionEvent.ACTION_MOVE -> heldAt?.let {
                if ((last - it).getDistance() > slop) {
                    heldAt = null
                    browser.drags.start(this)
                }
            }
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> browser.selection.touched(true)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> browser.selection.touched(false)
        }
        if (ignored) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> fromY = event.y
            MotionEvent.ACTION_MOVE -> if (event.pointerCount == 1) {
                val moved = event.y - fromY
                if (moved < -slop || moved > slop) {
                    val bar = browser.settings.bar
                    if (bar.hides && (!bar.top || bar.tools.isNotEmpty())) browser.compact = moved < 0
                    fromY = event.y
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }
}

@Composable
fun BrowserScreen(browser: Browser) {
    val context = LocalContext.current
    val settings = browser.settings
    val dark = browser.looks.forcedDark ?: isSystemInDarkTheme()
    // A change of the system's own accent comes with a new configuration.
    val configuration = LocalConfiguration.current
    val palette = remember(dark, settings.colors, settings.ownBackground, settings.accent, settings.ownAccent, browser.looks.themes.toList(),
        configuration) { paletteOf(context, browser.looks, settings, dark) }
    val backdrop = rememberBackdrop(browser, palette)
    val onBackdrop = remember(backdrop, palette) {
        paletteOn(backdrop, palette, accentOf(context, settings, browser.looks.theme(settings.colors), backdrop.dark))
    }
    val density = LocalDensity.current
    CompositionLocalProvider(LocalPalette provides palette, LocalBackdrop provides backdrop,
        LocalFont provides (FONTS.getOrNull(settings.font) ?: FONTS[0]).second,
        LocalDensity provides Density(density.density, density.fontScale * settings.interfaceSize / 100)) { Window(browser, onBackdrop) }
}

/** The colors of a clear bar over [page], the color of the page there: where the own ones are hard to read, the opposite ones. */
@Composable
private fun paletteOver(page: Color?, clear: Int, docked: Boolean): Palette? {
    val own = LocalPalette.current
    val other = remember(own) { (if (own.dark) LightPalette else DarkPalette).with(if (own.dark) LightPalette.accent else DarkPalette.accent) }
    var opposite by remember(own) { mutableStateOf(false) }
    if (page == null || clear == 0) return null
    val contrast = abs(mix(if (docked) own.side else own.card, page, clear / 100f).brightness - own.text.brightness)
    // Not back and forth while a page with many colors is scrolled.
    val now = if (opposite) contrast < .6f else contrast < .42f
    SideEffect { opposite = now }
    return if (now) other else null
}

/** [skyPalette] has the colors of what lies on the start page. */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Window(browser: Browser, skyPalette: Palette) {
    val palette = LocalPalette.current
    val activity = LocalContext.current as ComponentActivity
    val tab = browser.selected ?: return
    // Private tabs and passwords stay out of the pictures in the list of recent apps.
    val isHidden = tab.isPrivate || browser.screen == Screen.PASSWORDS
    val showsCode = browser.screen == Screen.SYNC && (browser.sync.phase == SyncPhase.NEW_CODE || browser.syncCodeShown)
    val isSecret = browser.form?.secret == true || showsCode || (isHidden && Build.VERSION.SDK_INT < 33)
    LaunchedEffect(isHidden, isSecret) {
        if (Build.VERSION.SDK_INT >= 33) activity.setRecentsScreenshotEnabled(!isHidden)
        if (isSecret) activity.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE) else activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    if (browser.privateLock.hides) return PrivateLockScreen(browser, skyPalette)
    val onSky = tab.url == null && !browser.overview && !browser.editing && browser.screen == null || browser.welcome != null
    // The window of a site names the site only where it is another one, or not safe.
    val site = browser.site
    val strays = site != null && tab.url.let { it == null || !it.startsWith("https:") || !site.has(it) }
    val bar = if (site != null) appBar(strays && !browser.fullscreen) else browser.settings.bar
    val compact = browser.compact && bar.hides && tab.url != null
    val typing = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val edge = browser.edge
    val underBar = browser.settings.barClear > 0
    var window by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var pageAt by remember { mutableStateOf(Offset.Zero) }
    var pageSize by remember { mutableStateOf(Size.Zero) }
    /** Where the pages of two tabs side by side are. */
    val halves = remember { mutableStateMapOf<Tab, Rect>() }
    val shown by rememberUpdatedState(tab)
    BoxWithConstraints(Modifier.fillMaxSize().background(palette.page).onGloballyPositioned { window = it }.takesDrops(browser) { at ->
        val pages = if (browser.pairs.shown != null) listOfNotNull(shown, browser.pairs.beside).map { it to (browser.carry.halves[it] ?: Rect.Zero) }
            else listOf(shown to if (shown.url == null) browser.carry.pages ?: Rect(Offset.Zero, window?.size?.toSize() ?: Size.Zero) else Rect(pageAt, pageSize))
        pages.find { (_, place) -> at in place }.takeUnless { browser.overview || browser.editing || browser.screen != null || browser.welcome != null }
    }) {
        // The small window over other apps says nothing about the screen.
        val wide = if (activity.isInPictureInPictureMode) browser.pairs.isWide else maxWidth >= 600.dp && browser.settings.sideTabs && site == null
        val covered = browser.overview || browser.editing || browser.screen != null || browser.welcome != null
        val isCovered by rememberUpdatedState(covered)
        // The page goes on under the bar to the end of the screen, unless the bar hides all that is behind it.
        val hidesPage = !wide && !bar.floating && !underBar && bar.bottomRoom(compact) > 0.dp
        // The page has the whole window, large or small.
        val alone = browser.fullscreen || browser.media.floats
        val pair = tab.pair?.takeIf { wide }
        LaunchedEffect(pair) { halves.keys.retainAll(setOfNotNull(pair?.left, pair?.right)) }
        SideEffect { browser.pairs.isWide = wide }
        val shownPalette = if (onSky && pair == null) skyPalette else palette
        val pageShows = !covered && !hidesPage && !typing && !browser.finding && !alone && pair == null
        // What WebKit shows before the page has anything.
        val blank = if (palette.dark) Color(0xFF1E1E1E) else Color.White
        val pageView = tab.shownView
        val blurs = underBar && browser.settings.barBlur > 0 && !wide
        if (pageView != null && pair == null) {
            LaunchedEffect(pageView, tab.url, tab.progress in 1..99) { edge.watch(pageView) }
            LaunchedEffect(pageView, blurs) { edge.look(pageView, blurs) }
        }
        val overTop = paletteOver(edge.top.takeIf { tab.url != null && pageShows }, browser.settings.barClear, !bar.floating)
        val overBottom = paletteOver((if (edge.lifted) edge.bottom else edge.behind).takeIf { tab.url != null && pageShows }, browser.settings.barClear, !bar.floating)
        val system = WindowInsets.safeDrawing.getBottom(LocalDensity.current)
        val room = with(LocalDensity.current) { bar.bottomRoom(false).roundToPx() }
        SideEffect {
            edge.barFrom = if (bar.floating) system else 0
            edge.barTo = system + room
            val bars = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
            bars.isAppearanceLightStatusBars = if (site != null && !strays && pageShows && edge.top != null) edge.top!!.brightness > .5f else !(if (wide && browser.welcome == null) palette else overTop?.takeIf { bar.top && !bar.floating } ?: shownPalette).dark
            bars.isAppearanceLightNavigationBars = edge.bottom?.takeIf { tab.url != null && pageShows }?.let { it.brightness > .5f } ?: !shownPalette.dark
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (browser.fullscreen) bars.hide(WindowInsetsCompat.Type.systemBars())
            else bars.show(WindowInsetsCompat.Type.systemBars())
        }
        val most = (maxWidth.value * .6f).toInt().coerceAtMost(SIDE_MOST)
        val side = (if (pair != null && pair.leaving == null) browser.settings.pairSideWidth else browser.settings.sideWidth).coerceAtMost(most)
        // The wide ones follow the finger by themselves.
        val sideShown by animateDpAsState(side.dp, if (side > SIDE_LEAST) spring(1f, 3000f) else spring(.95f, 700f), label = "side")
        val iconsOnly = sideShown < ((SIDE_ICONS + SIDE_LEAST) / 2).dp
        // The menu needs more room than narrow tabs have.
        val menuAside = sideShown < 250.dp
        val start = WindowInsets.safeDrawing.asPaddingValues().calculateStartPadding(LocalLayoutDirection.current)
        Row(Modifier.fillMaxSize()) {
            if (wide && !alone && sideShown > 0.dp) Box(Modifier.width(sideShown + start).fillMaxHeight().clipToBounds()) {
                // On its way out, it keeps the width of the icons.
                SideTabs(browser, iconsOnly, Modifier.requiredWidth(maxOf(sideShown, SIDE_ICONS.dp) + start).fillMaxHeight()) {
                    androidx.compose.animation.AnimatedVisibility(browser.menu && !menuAside && pair == null, enter = fadeIn(tween(180)) + expandVertically(spring(.9f, 420f)), exit = fadeOut(tween(120)) + shrinkVertically(tween(200))) {
                        MenuCard(browser, Modifier.padding(vertical = 8.dp).heightIn(max = 480.dp))
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight().onGloballyPositioned { browser.carry.pages = if (wide && !alone) it.boundsInWindow() else null }) {
                SideEffect { browser.carry.share = pair?.share ?: .5f }
                // Without the tabs, the page begins where the screen does.
                val pageSides = if (sideShown > 0.dp) WindowInsetsSides.End else WindowInsetsSides.Horizontal
                val around = when {
                    alone -> Modifier
                    wide && !typing && !browser.finding -> Modifier.windowInsetsPadding(
                        WindowInsets.safeDrawing.only((if (edge.lifted) WindowInsetsSides.Vertical else WindowInsetsSides.Top) + pageSides))
                    wide -> Modifier.windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + pageSides))
                    typing || browser.finding -> Modifier.safeDrawingPadding().padding(bottom = if (browser.finding) BAR_HEIGHT + 8.dp
                        else if (browser.signIns.offered.isNotEmpty()) STRIP_ROOM else 0.dp)
                    hidesPage -> Modifier.safeDrawingPadding().padding(top = bar.topRoom, bottom = bar.pageBottomRoom(compact))
                    // The same when the bar is small, so that the page is not laid out again each time.
                    edge.lifted -> Modifier.safeDrawingPadding().padding(top = bar.topRoom, bottom = bar.bottomRoom(false))
                    else -> Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .padding(top = bar.topRoom)
                }
                // Where the page ends before the screen does, its color goes on.
                val below by animateColorAsState(edge.bottom ?: tab.ground?.takeIf { wide }?.let(::Color) ?: blank, tween(120), label = "below")
                if (tab.url != null && !alone && pair == null) {
                    if (pageShows) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(200.dp).background(below))
                    val above by animateColorAsState(edge.top ?: blank, tween(120), label = "above")
                    if ((underBar || site != null) && bar.top && !wide) Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top))
                        .height(bar.topRoom).background(above))
                }
                if (wide) PairView(browser, pair, !typing && !browser.finding, alone, this@BoxWithConstraints.maxWidth - browser.settings.sideWidth.coerceAtMost(most).dp - start, skyPalette, when {
                    alone -> Modifier
                    // A start page lies behind the bars of the system.
                    pair == null -> if (tab.url == null) Modifier else around
                    else -> Modifier.background(palette.side).windowInsetsPadding(WindowInsets.safeDrawing.only(pageSides))
                        .pairRoom(pair, WindowInsets.safeDrawing, edge.lifted || typing || browser.finding, if (sideShown > 0.dp) 0.dp else 8.dp, if (browser.finding) BAR_HEIGHT + 8.dp else 4.dp)
                }.fillMaxSize()) { half, page ->
                    window?.takeIf(LayoutCoordinates::isAttached)?.let {
                        val place = Rect(it.localPositionOf(page, Offset.Zero), page.size.toSize())
                        if (pair != null) halves[half] = place
                        else {
                            pageAt = place.topLeft
                            pageSize = place.size
                        }
                    }
                }
                else AndroidView({ PageHost(it, browser) }, Modifier.fillMaxSize().then(around).onGloballyPositioned { page ->
                    window?.takeIf(LayoutCoordinates::isAttached)?.let {
                        pageAt = it.localPositionOf(page, Offset.Zero)
                        pageSize = page.size.toSize()
                    }
                }) { it.show(tab.shownView) }
                // The page has whole CSS pixels, so it can end a little before its view does.
                if (tab.url != null && pageShows) Spacer(Modifier.fillMaxSize().then(around).drawBehind {
                    val right = ceil(size.width % density)
                    val end = ceil(size.height % density)
                    drawRect(edge.side ?: below, Offset(size.width - right, 0f), Size(right, size.height))
                    drawRect(below, Offset(0f, size.height - end), Size(size.width, end))
                })
                if (tab.url == null && !wide) CompositionLocalProvider(LocalPalette provides skyPalette) {
                    StartPage(browser, tab.isPrivate, PaddingValues(top = bar.topRoom, bottom = bar.bottomRoom(false)),
                        // The keys of a keyboard are for what covers it.
                        Modifier.fillMaxSize().focusProperties { enter = { if (isCovered) FocusRequester.Cancel else FocusRequester.Default } }.focusGroup())
                }
                if (!wide) tab.problem?.let { ProblemCard(browser, it, siteOf(tab.url.orEmpty()), Modifier.fillMaxSize()) }
                if ((wide || browser.finding || site != null) && !covered) Column(Modifier.align(Alignment.BottomCenter).safeDrawingPadding()
                    .padding(8.dp).padding(bottom = if (pair != null && !typing && !browser.finding) BAR_HEIGHT else 0.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Questions(browser, browser.question)
                    if (!browser.finding) SpeakerBar(browser)
                    if (browser.finding) FindBar(browser)
                }
                if (wide && !alone) DropSide(browser.carry, Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + pageSides)).padding(8.dp))
                if (wide && !alone && !covered) {
                    if (menuAside && pair == null) {
                        if (browser.menu) Box(Modifier.fillMaxSize().clickable(null, null) { browser.menu = false })
                        val button = TransformOrigin(0f, 1f)
                        androidx.compose.animation.AnimatedVisibility(browser.menu, Modifier.align(Alignment.BottomStart).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical)),
                            fadeIn(tween(120)) + scaleIn(spring(.72f, 420f), .35f, button), fadeOut(tween(150)) + scaleOut(tween(190, easing = LEAVE), .5f, button)) {
                            MenuCard(browser, Modifier.padding(8.dp).width(290.dp))
                        }
                    }
                    if (!typing) SideGrip(browser, most, pair != null, Modifier.align(Alignment.CenterStart)
                        .offset(x = if (sideShown > 8.dp) (-14).dp else (start - 6.dp)))
                }
            }
        }
        val place = halves[tab]?.takeIf { pair != null } ?: Rect(pageAt, pageSize)
        if (tab.shownView != null && !covered && !alone && !browser.menu && browser.sheet == null && !browser.drags.isOn) {
            val under = if (typing) WindowInsets.ime.getBottom(LocalDensity.current) else system + if (wide) 0 else with(LocalDensity.current) { bar.bottomRoom(compact).roundToPx() }
            SelectionMarks(browser, place, minOf(place.bottom, constraints.maxHeight - under.toFloat()))
        }
        CarriedTab(browser)
        DropField(browser.drags)
        if (strays && !alone && !covered) SiteStrip(browser, tab, Modifier.align(Alignment.TopCenter))
        if (site == null && !wide && !alone && !browser.finding && (!typing || browser.question != null)) {
            val backdrop = LocalBackdrop.current
            val glass = BarGlass(browser.settings.barClear, browser.settings.barBlur, overTop, overBottom, { window }) {
                val whole = window?.size?.toSize() ?: return@BarGlass
                if (tab.url == null) return@BarGlass paintBackdrop(backdrop, whole, false)
                drawRect(edge.bottom ?: blank, size = whole)
                if (bar.top) drawRect(edge.top ?: blank, size = Size(whole.width, whole.height / 2))
                val picture = edge.picture ?: return@BarGlass
                drawImage(picture, pageAt)
            }
            CompositionLocalProvider(LocalPalette provides shownPalette, LocalBarGlass provides glass) {
                if (browser.menu) Box(Modifier.fillMaxSize().clickable(null, null) { browser.menu = false })
                // It makes way for the settings of the widgets.
                val away = { height: Int -> if (bar.top && bar.tools.isEmpty()) -height / 10 else height / 10 }
                AnimatedVisibility(!browser.arranging, Modifier.fillMaxSize(), fadeIn(tween(200)) + slideInVertically(spring(.85f, 380f), away),
                    fadeOut(tween(140)) + slideOutVertically(tween(200, easing = LEAVE), away)) {
                    Box(Modifier.fillMaxSize()) { Bars(browser, bar, compact, typing) }
                }
            }
        }
        // It moves by itself, and is here until it has gone.
        AnimatedVisibility(browser.overview, enter = EnterTransition.None, exit = ExitTransition.None) {
            Overview(browser, place, Modifier.fillMaxSize())
        }
        AnimatedVisibility(browser.editing, enter = fadeIn(tween(200)), exit = fadeOut(tween(180))) {
            AddressEditor(browser, Modifier.fillMaxSize())
        }
        // The settings stay where they were while one of their own pages is open.
        val scrolls = remember { mutableMapOf<Screen, ScrollState>() }
        LaunchedEffect(browser.screen == null) {
            if (browser.screen != null) return@LaunchedEffect
            delay(500)
            scrolls.clear()
        }
        AnimatedContent(browser.screen, Modifier.fillMaxSize(), { screenChange(initialState, targetState) }, label = "screen") { screen ->
            if (screen == null) Spacer(Modifier.fillMaxSize())
            else ScreenFrame(browser, screen, scrolls.getOrPut(screen) { ScrollState(0) })
        }
        AnimatedVisibility(browser.welcome != null, enter = fadeIn(tween(240)), exit = fadeOut(tween(260)) + scaleOut(tween(300, easing = LEAVE), 1.08f)) {
            CompositionLocalProvider(LocalPalette provides skyPalette) { Welcome(browser, palette) }
        }
        SiteLookCard(browser, browser.styling && tab.url != null && tab.reader == null && !covered && !alone && !browser.finding, maxHeight * .58f,
            if (wide) Modifier.align(Alignment.BottomEnd).padding(start = sideShown) else Modifier.align(Alignment.BottomCenter))
        SignInStrip(browser, browser.signIns.offered.takeIf { !covered && !alone && !browser.menu && browser.question == null }.orEmpty(),
            Modifier.align(Alignment.BottomCenter).safeDrawingPadding()
                .padding(bottom = if (browser.finding) BAR_HEIGHT + 8.dp else if (typing || wide) 0.dp else bar.bottomRoom(compact)))
        val noticeRoom = if (browser.welcome != null) 68.dp else if (wide || browser.finding) BAR_HEIGHT else if (browser.screen != null) 0.dp else bar.bottomRoom(compact)
        if (!browser.media.floats) NoticePill(browser, Modifier.align(Alignment.BottomCenter).safeDrawingPadding()
            .padding(bottom = noticeRoom + 10.dp, start = 12.dp, end = 12.dp))
        ExtensionCard(browser)
        SheetCard(browser)
        GroupCard(browser)
        SitePanel(browser)
        VpnPanel(browser)
        FormCard(browser)
    }
}

/** The room of two pages: a frame around their cards, which grows out of the room that one page has alone. */
private fun Modifier.pairRoom(pair: TabPair, insets: WindowInsets, ends: Boolean, start: Dp, bottom: Dp) = layout { it, limits ->
    val together = pair.joined.coerceIn(0f, 1f)
    // The start page goes on behind the bars of the system.
    val onSky = pair.other(pair.leaving ?: pair.arriving ?: pair.left).url == null
    fun part(alone: Float, both: Float) = (alone + (both - alone) * together).roundToInt()
    val over = insets.getTop(this).toFloat()
    val under = insets.getBottom(this).toFloat()
    val top = part(if (onSky) 0f else over, over + 8.dp.toPx())
    val end = part(if (onSky || !ends) 0f else under, under + bottom.toPx())
    val left = part(0f, start.toPx())
    val right = part(0f, 8.dp.toPx())
    val width = (limits.maxWidth - left - right).coerceAtLeast(0)
    val height = (limits.maxHeight - top - end).coerceAtLeast(0)
    val room = it.measure(Constraints.fixed(width, height))
    layout(limits.maxWidth, limits.maxHeight) { room.place(left, top) }
}

/** A screen comes up over the page. One that belongs to it comes in from the side, and leaves to that side again. */
private fun AnimatedContentTransitionScope<Screen?>.screenChange(from: Screen?, to: Screen?): ContentTransform {
    val time = tween<IntOffset>(360, easing = ARRIVE)
    val change = when {
        from == null -> (fadeIn(tween(200)) + slideInVertically(time) { it / 8 } + scaleIn(tween(360, easing = ARRIVE), .96f)) togetherWith ExitTransition.None
        to == null -> EnterTransition.None togetherWith (fadeOut(tween(200)) + slideOutVertically(tween(240, easing = LEAVE)) { it / 8 })
        to.depth >= from.depth -> slideInHorizontally(time) { it } togetherWith slideOutHorizontally(time) { -it / 4 }
        else -> slideInHorizontally(time) { -it / 4 } togetherWith slideOutHorizontally(time) { it }
    }
    // The one that goes away is on top of what it was opened from.
    change.targetContentZIndex = (to?.depth ?: -1).toFloat()
    return change using null
}

/** The address bar and the toolbar, with the menu and the questions next to them. */
@Composable
private fun BoxScope.Bars(browser: Browser, bar: BarStyle, compact: Boolean, typing: Boolean) {
    val insets = WindowInsets.safeDrawing
    val above = insets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
    val below = insets.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)
    // The menu opens where its button is.
    val menuBelow = !bar.top || (BarButton.MENU in bar.tools && listOf(bar.left, bar.inside, bar.right).none { BarButton.MENU in it })
    val sides = Modifier.windowInsetsPadding(insets.only(WindowInsetsSides.Horizontal))
        .widthIn(max = if (bar.floating) 580.dp else Dp.Unspecified).fillMaxWidth()
    @Composable
    fun ColumnScope.Cards() {
        val question = browser.question.takeIf { !browser.menu }
        Questions(browser, question)
        if (!browser.menu) SpeakerBar(browser)
        // It grows out of its button, and goes back into it.
        val button = TransformOrigin(.9f, if (menuBelow) 1f else 0f)
        AnimatedVisibility(browser.menu, Modifier.weight(1f, false).align(Alignment.End),
            fadeIn(tween(120)) + scaleIn(spring(.72f, 420f), .35f, button),
            fadeOut(tween(150)) + scaleOut(tween(190, easing = LEAVE), .5f, button)) {
            // The room is for the shadow, which a half-transparent layer cuts off.
            MenuCard(browser, Modifier.padding(horizontal = 10.dp, vertical = 8.dp))
        }
    }
    Column(Modifier.align(Alignment.TopCenter), horizontalAlignment = Alignment.CenterHorizontally) {
        if (bar.top && !typing) AddressBar(browser, bar, above)
        // Below the address, or away from the system's bar at the top.
        if (!menuBelow) Column(sides.weight(1f, false).windowInsetsPadding(below), horizontalAlignment = Alignment.CenterHorizontally) { Cards() }
    }
    Column(Modifier.align(Alignment.BottomCenter).windowInsetsPadding(insets.only(WindowInsetsSides.Top)),
        horizontalAlignment = Alignment.CenterHorizontally) {
        if (menuBelow) Column(sides.weight(1f, false).then(if (typing) Modifier.windowInsetsPadding(below) else Modifier),
            horizontalAlignment = Alignment.CenterHorizontally) { Cards() }
        if (!typing) {
            if (!bar.top) AddressBar(browser, bar, below)
            else AnimatedVisibility(bar.tools.isNotEmpty() && !compact, enter = fadeIn() + slideInVertically { it },
                exit = fadeOut() + slideOutVertically { it }) { ToolBar(browser, bar, below) }
        }
    }
}

@Composable
internal fun ProblemCard(browser: Browser, what: Problem, site: String, modifier: Modifier) {
    val palette = LocalPalette.current
    if (what.awaitsVpn) return VpnProblem(browser, site, modifier.clickable(null, null) {})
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
        if (what.dangerous != null) {
            TextButton(stringResource(R.string.back), main = true) { if (!browser.back()) browser.activity.finish() }
            Spacer(Modifier.height(10.dp))
            TextButton(stringResource(R.string.open_dangerous)) { browser.openDangerous(what.dangerous) }
        } else TextButton(stringResource(R.string.try_again), main = true) { browser.reload() }
        if (what.insecure != null) {
            Spacer(Modifier.height(10.dp))
            TextButton(stringResource(R.string.open_anyway)) { browser.openInsecure(what.insecure) }
        }
        if (what.isCrash) {
            Spacer(Modifier.height(10.dp))
            TextButton(stringResource(R.string.share_report)) { browser.activity.shareCrashReport() }
        }
    }
}
