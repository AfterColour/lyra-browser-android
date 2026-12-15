package io.github.aftercolour.lyra.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.R
import io.github.aftercolour.lyra.Sheet
import kotlinx.coroutines.delay
import java.util.Date
import kotlin.random.Random

private class Star(val x: Float, val y: Float, val radius: Float, val alpha: Float)

@Composable
fun Sky(modifier: Modifier = Modifier) {
    val stars = remember {
        val random = Random(17)
        List(90) { Star(random.nextFloat(), random.nextFloat(), .5f + random.nextFloat() * 1.1f, .25f + random.nextFloat() * .6f) }
    }
    Canvas(modifier) {
        drawRect(Brush.linearGradient(listOf(Color(0xFF141032), Color(0xFF2C1A58))))
        drawRect(Brush.radialGradient(listOf(Color(0x4D785AE6), Color.Transparent),
            Offset(size.width / 2, size.height * .4f), size.maxDimension * .5f))
        for (star in stars)
            drawCircle(Color(0xFFE4DEFF), star.radius.dp.toPx(), Offset(star.x * size.width, star.y * size.height), star.alpha)
    }
}

@Composable
private fun Clock() {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = Date()
            delay(60_000 - now.time % 60_000)
        }
    }
    val time = android.text.format.DateFormat.getTimeFormat(context).format(now)
    val pattern = android.text.format.DateFormat.getBestDateTimePattern(locale, "EEEEdMMMM")
    val day = java.text.SimpleDateFormat(pattern, locale).format(now).replaceFirstChar { it.titlecase(locale) }
    Label(time, size = 72.sp, weight = FontWeight.Thin, align = TextAlign.Center)
    Label(day, color = LocalPalette.current.text2, size = 16.sp)
}

@Composable
fun StartPage(browser: Browser, isPrivate: Boolean, modifier: Modifier = Modifier) = Box(modifier) {
    Sky(Modifier.matchParentSize())
    CompositionLocalProvider(LocalPalette provides SkyPalette) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).safeDrawingPadding()
            .padding(horizontal = 16.dp).padding(top = 72.dp, bottom = 88.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Clock()
            Spacer(Modifier.height(72.dp))
            val card = Modifier.widthIn(max = 460.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(Color(0x6B14102C)).border(1.dp, LocalPalette.current.line, RoundedCornerShape(24.dp)).padding(16.dp)
            if (isPrivate) {
                Column(card) {
                    Label(stringResource(R.string.private_tabs), weight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                    Label(stringResource(R.string.private_note), color = LocalPalette.current.text2, lines = 6)
                }
            } else if (browser.store.favorites.isNotEmpty()) {
                Column(card) {
                    Label(stringResource(R.string.favorites), color = LocalPalette.current.text2, size = 14.sp)
                    Spacer(Modifier.height(12.dp))
                    browser.store.favorites.chunked(4).forEach { row ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            for (item in row) {
                                Column(Modifier.weight(1f).tap(hold = {
                                    browser.sheet = Sheet(item.name, listOf(
                                        R.string.open_new_tab to { browser.openInBackground(item.url) },
                                        R.string.copy_link to { browser.activity.copy(item.url) },
                                        R.string.remove_favorite to { browser.store.toggleFavorite(item.name, item.url) }))
                                }) { browser.go(item.url) },
                                    horizontalAlignment = Alignment.CenterHorizontally) {
                                    SiteIcon(browser, item.url, item.name, 52)
                                    Spacer(Modifier.height(7.dp))
                                    Label(item.name, size = 12.sp, align = TextAlign.Center)
                                }
                            }
                            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }
    }
}

/** A site's own icon once it has been visited, its first letter before that. */
@Composable
fun SiteIcon(browser: Browser, url: String, name: String, size: Int) {
    val palette = LocalPalette.current
    val shape = RoundedCornerShape((size * .27f).dp)
    Box(Modifier.size(size.dp).clip(shape).background(palette.field).border(1.dp, palette.line, shape), Alignment.Center) {
        val icon = browser.store.iconFor(url)
        if (icon != null) Image(remember(icon) { icon.asImageBitmap() }, null, Modifier.size((size * .54f).dp))
        else Label(name.take(1).uppercase(), size = (size * .42f).sp, weight = FontWeight.Medium)
    }
}
