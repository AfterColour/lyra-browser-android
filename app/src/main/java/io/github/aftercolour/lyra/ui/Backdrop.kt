package io.github.aftercolour.lyra.ui

import android.graphics.Bitmap
import android.provider.Settings.Global
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.github.aftercolour.lyra.Browser
import io.github.aftercolour.lyra.Looks
import io.github.aftercolour.lyra.Wallpaper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** What is behind the start page. Everything that is drawn is the same as in Lyra for Windows. */
@Immutable
class Backdrop(val kind: Wallpaper?, val dark: Boolean, val base: Color, val dim: Float, val picture: Picture? = null)

class Picture(val sharp: ImageBitmap, val blurred: ImageBitmap, val brightness: Float)

val LocalBackdrop = staticCompositionLocalOf { Backdrop(Wallpaper.NIGHT, true, Color(0xFF121626), 0f) }

/** [wallpaper] without its picture, if it is one. */
fun drawnBackdrop(wallpaper: String, palette: Palette, dim: Float = 0f): Backdrop {
    val kind = Wallpaper.entries.find { it.id == wallpaper }
    return when (kind) {
        Wallpaper.NEBULA -> Backdrop(kind, true, Color(0xFF1C1445), dim)
        Wallpaper.AURORA -> Backdrop(kind, true, Color(0xFF09172A), dim)
        Wallpaper.DUSK -> Backdrop(kind, true, Color(0xFF3A2050), dim)
        Wallpaper.OCEAN -> Backdrop(kind, true, Color(0xFF071D33), dim)
        Wallpaper.MORNING -> Backdrop(kind, dim > .5f, Color(0xFFF6EAF0), dim)
        Wallpaper.PLAIN -> Backdrop(kind, palette.dark, palette.page, 0f)
        Wallpaper.NIGHT -> Backdrop(kind, palette.dark || dim > .5f, Color(if (palette.dark) 0xFF121626 else 0xFFF3EEE4), dim)
        else -> Backdrop(kind, true, Color(0xFF121626), dim)
    }
}

@Composable
fun rememberBackdrop(browser: Browser, palette: Palette): Backdrop {
    val settings = browser.settings
    val looks = browser.looks
    val wallpaper = settings.wallpaper
    val dim = settings.wallpaperDim / 100f
    val screen = LocalContext.current.resources.displayMetrics
    LaunchedEffect(wallpaper) { looks.refreshDaily() }
    val file = remember(wallpaper, looks.version, looks.themes.size) { looks.picture(wallpaper) }
    val picture by produceState<Picture?>(null, file, looks.version, settings.glassBlur) {
        value = if (file == null) null else withContext(Dispatchers.IO) {
            runCatching {
                val sharp = Looks.decode(file, screen.widthPixels, screen.heightPixels)
                val blurred = blur(sharp, settings.glassBlur * screen.density)
                val one = Bitmap.createScaledBitmap(blurred, 1, 1, true).getPixel(0, 0)
                Picture(sharp.asImageBitmap(), blurred.asImageBitmap(), Color(one).brightness)
            }.getOrNull()
        }
    }
    val shown = picture
    return remember(wallpaper, palette, dim, shown) {
        if (shown == null || file == null) drawnBackdrop(wallpaper, palette, dim)
        else (shown.brightness * (1 - dim) < .55f).let { dark ->
            Backdrop(null, dark, if (dark) Color(0xFF15171F) else Color(0xFFF5F5F7), dim, shown)
        }
    }
}

/** Small, because a blurred picture has no details to lose. */
private fun blur(picture: Bitmap, radius: Float): Bitmap {
    val times = 8
    val soft = picture.copy(Bitmap.Config.ARGB_8888, false)
    val width = (soft.width / times).coerceAtLeast(1)
    val height = (soft.height / times).coerceAtLeast(1)
    val small = Bitmap.createScaledBitmap(soft, width, height, true)
    val reach = (radius / times).toInt()
    if (reach < 1) return small
    var from = IntArray(width * height).also { small.getPixels(it, 0, width, 0, 0, width, height) }
    var to = IntArray(from.size)
    // Three plain averages look like one Gaussian blur.
    repeat(3) {
        for (sideways in listOf(true, false)) {
            val length = if (sideways) width else height
            val step = if (sideways) 1 else width
            for (line in 0 until if (sideways) height else width) {
                val start = if (sideways) line * width else line
                fun at(i: Int) = from[start + i.coerceIn(0, length - 1) * step]
                var red = 0; var green = 0; var blue = 0
                fun add(color: Int, sign: Int) {
                    red += sign * (color shr 16 and 255); green += sign * (color shr 8 and 255); blue += sign * (color and 255)
                }
                for (i in -reach..reach) add(at(i), 1)
                val count = 2 * reach + 1
                for (i in 0 until length) {
                    to[start + i * step] = 0xFF shl 24 or (red / count shl 16) or (green / count shl 8) or (blue / count)
                    add(at(i + reach + 1), 1)
                    add(at(i - reach), -1)
                }
            }
            from = to.also { to = from }
        }
    }
    return Bitmap.createBitmap(from, width, height, Bitmap.Config.ARGB_8888)
}

/** Everything but the stars, at the given size of the whole. */
fun DrawScope.paintBackdrop(backdrop: Backdrop, area: Size, blurred: Boolean) {
    val w = area.width
    val h = area.height
    fun slanted(vararg stops: Pair<Float, Color>) {
        // As 160 degrees in CSS.
        val angle = 160 * PI / 180
        val half = (w * sin(angle) - h * cos(angle)).toFloat() / 2
        val x = sin(angle).toFloat() * half
        val y = -cos(angle).toFloat() * half
        drawRect(Brush.linearGradient(*stops, start = Offset(w / 2 - x, h / 2 - y), end = Offset(w / 2 + x, h / 2 + y)), size = area)
    }
    fun down(vararg stops: Pair<Float, Color>) = drawRect(Brush.verticalGradient(*stops, startY = 0f, endY = h), size = area)
    /** An oval with the middle and the radii in parts of the area. */
    fun glow(x: Float, y: Float, rx: Float, ry: Float, vararg stops: Pair<Float, Color>) =
        translate(x * w, y * h) {
            scale(rx * w, ry * h, Offset.Zero) {
                drawRect(Brush.radialGradient(*stops, center = Offset.Zero, radius = 1f), Offset(-x / rx, -y / ry), Size(1 / rx, 1 / ry))
            }
        }
    fun glow(x: Float, y: Float, rx: Float, ry: Float, color: Color, end: Float) =
        glow(x, y, rx, ry, 0f to color, end to color.copy(alpha = 0f), 1f to color.copy(alpha = 0f))

    val picture = backdrop.picture
    when {
        picture != null -> {
            val image = if (blurred) picture.blurred else picture.sharp
            // Covers the area with the middle of the picture.
            val fit = minOf(image.width / w, image.height / h)
            val part = IntSize((w * fit).toInt().coerceIn(1, image.width), (h * fit).toInt().coerceIn(1, image.height))
            drawImage(image, IntOffset((image.width - part.width) / 2, (image.height - part.height) / 2), part,
                dstSize = IntSize(w.toInt(), h.toInt()), filterQuality = FilterQuality.Medium)
        }
        backdrop.kind == Wallpaper.NEBULA -> {
            slanted(0f to Color(0xFF141032), 1f to Color(0xFF2C1A58))
            glow(.5f, .4f, .7f, .55f, Color(0x4D785AE6), 1f)
        }
        backdrop.kind == Wallpaper.AURORA -> {
            down(0f to Color(0xFF071A24), 1f to Color(0xFF0B0F2A))
            glow(.85f, .15f, .55f, .5f, Color(0x73785AFF), .7f)
            glow(.18f, 0f, .6f, .45f, Color(0x6B3CDCA0), .7f)
        }
        backdrop.kind == Wallpaper.DUSK ->
            down(0f to Color(0xFF2B1B4F), .42f to Color(0xFF5D2B68), .78f to Color(0xFFC45F62), 1f to Color(0xFFF0A874))
        backdrop.kind == Wallpaper.OCEAN -> {
            down(0f to Color(0xFF04121F), 1f to Color(0xFF0A2A45))
            glow(.5f, 1.15f, .8f, .5f, Color(0xBF288CC8), .75f)
        }
        backdrop.kind == Wallpaper.MORNING -> {
            slanted(0f to Color(0xFFFDF6EC), .5f to Color(0xFFF3E3F1), 1f to Color(0xFFDFE9FB))
            glow(.8f, 0f, .6f, .5f, Color(0xB3FFD6AA), .75f)
        }
        backdrop.kind == Wallpaper.NIGHT -> {
            drawRect(backdrop.base, size = area)
            val edge = if (backdrop.base.brightness < .5f) Color(0x38000000) else Color(0x141E2233)
            glow(.5f, .3f, 1.2f, .9f, 0f to Color.Transparent, .55f to edge.copy(alpha = 0f), 1f to edge)
        }
        else -> drawRect(backdrop.base, size = area)
    }
    if (backdrop.dim > 0) drawRect(Color.Black.copy(alpha = backdrop.dim), size = area)
}

/** Draws the wallpaper; a [zoom] under 1 makes a small picture of it. */
@Composable
fun BackdropView(backdrop: Backdrop, modifier: Modifier = Modifier, zoom: Float = 1f, moving: Boolean = false) {
    Box(modifier.clipToBounds().drawBehind { paintBackdrop(backdrop, size, false) }) {
        if (backdrop.picture != null) return@Box
        if (backdrop.kind == Wallpaper.NEBULA) Stars(backdrop, zoom, 17, 4200f, false)
        if (backdrop.kind != Wallpaper.NIGHT) return@Box
        Box(Modifier.fillMaxSize().drawWithCache {
            val paper = ShaderBrush(ImageShader(grain(backdrop.base.brightness < .5f), TileMode.Repeated, TileMode.Repeated))
            onDrawBehind { drawRect(paper) }
        })
        val context = LocalContext.current
        val still = !moving || remember { Global.getFloat(context.contentResolver, Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
        // Three quarters of the stars are still, the others go dim and bright again at two paces.
        Stars(backdrop, zoom, 683, 1 / .75f)
        var time by remember { mutableLongStateOf(0) }
        if (!still) LaunchedEffect(Unit) {
            val start = System.nanoTime()
            while (true) {
                delay(200)
                // Waits while Lyra is not on the screen.
                withFrameNanos { time = (it - start).coerceAtLeast(0) / 1_000_000 }
            }
        }
        fun light(period: Int, phase: Float) =
            if (still) 1f else .35f + .65f * (.5f - .5f * cos(2 * PI * (time.toFloat() / period + phase)).toFloat())
        Stars(backdrop, zoom, 829, 8f, modifier = Modifier.graphicsLayer { alpha = light(4800, 0f) })
        Stars(backdrop, zoom, 977, 8f, modifier = Modifier.graphicsLayer { alpha = light(7200, .5f) })
        if (!still) ShootingStar(backdrop)
    }
}

private class Star(val path: Path, val lines: Boolean, val alpha: Float)

private fun inkOf(backdrop: Backdrop) = if (backdrop.base.brightness < .5f) Color(0xFFECE6D8) else Color(0xFF1E2233)

/** As if drawn by hand with a pencil: four-pointed stars, crosses, and dots that are not quite round. */
@Composable
private fun Stars(backdrop: Backdrop, zoom: Float, seed: Int, rarity: Float, drawn: Boolean = true, modifier: Modifier = Modifier) {
    val ink = if (drawn) inkOf(backdrop) else Color(0xFFE4DEFF)
    val dark = backdrop.base.brightness < .5f
    Box(modifier.fillMaxSize().drawWithCache {
        val unit = 1.dp.toPx() * zoom
        val space = if (!drawn) rarity else (if (dark) 5200f else 7400f) * rarity
        val count = (size.width * size.height / unit / unit / space + .5f).toInt()
        val random = Random(seed)
        val strongest = if (!drawn || dark) .85f else .5f
        val stars = List(count) {
            fun between(from: Float, to: Float) = from + random.nextFloat() * (to - from)
            val at = Offset(random.nextFloat() * size.width, random.nextFloat() * size.height)
            val alpha = between(.35f, 1f) * strongest
            val kind = if (drawn) random.nextFloat() else 1f
            val turn = between(-.4f, .4f)
            fun point(angle: Float, r: Float) =
                Offset(at.x + cos(angle + turn) * r * unit, at.y + sin(angle + turn) * r * unit)
            val path = Path()
            when {
                kind < .07f -> {
                    val r = between(3f, 5.5f)
                    val quarter = (PI / 2).toFloat()
                    point(0f, r).let { path.moveTo(it.x, it.y) }
                    for (i in 0..3) {
                        val bend = point(quarter * (i + .5f), r * .2f)
                        val tip = point(quarter * (i + 1), r)
                        path.quadraticTo(bend.x, bend.y, tip.x, tip.y)
                    }
                    path.close()
                }
                kind < .19f -> {
                    val r = between(2f, 3f)
                    for (i in 0..1) {
                        val angle = (PI / 2).toFloat() * i
                        point(angle, r).let { path.moveTo(it.x, it.y) }
                        point(angle + PI.toFloat(), r).let { path.lineTo(it.x, it.y) }
                    }
                }
                else -> {
                    val r = between(.6f, 1.6f)
                    for (i in 0..6) {
                        val p = point((2 * PI * i / 7).toFloat(), r * between(.78f, 1.15f))
                        if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
                    }
                    path.close()
                }
            }
            Star(path, kind >= .07f && kind < .19f, alpha)
        }
        val line = Stroke(.9f * unit, cap = StrokeCap.Round)
        onDrawBehind {
            for (star in stars)
                if (star.lines) drawPath(star.path, ink, star.alpha, line) else drawPath(star.path, ink, star.alpha)
        }
    })
}

private val grains = HashMap<Boolean, ImageBitmap>()

/** The unevenness of paper. */
private fun grain(dark: Boolean) = grains.getOrPut(dark) {
    val random = Random(5)
    val strength = if (dark) .05f else .085f
    Bitmap.createBitmap(IntArray(GRAIN * GRAIN) {
        val alpha = random.nextFloat().let { it * it } * strength * 2 * 255
        alpha.toInt().coerceIn(0, 255) shl 24 or (128 shl 16) or (115 shl 8) or 102
    }, GRAIN, GRAIN, Bitmap.Config.ARGB_8888).asImageBitmap()
}

private const val GRAIN = 160

/** Once in a while, a line across a part of the sky. */
@Composable
private fun ShootingStar(backdrop: Backdrop) {
    var at by remember { mutableStateOf(Offset.Zero) }
    var part by remember { mutableFloatStateOf(-1f) }
    LaunchedEffect(Unit) {
        delay(20_000)
        while (true) {
            at = Offset(Random.nextFloat() * .6f + .05f, Random.nextFloat() * .4f + .1f)
            val start = withFrameNanos { it }
            while (part < 1) withFrameNanos { part = ((it - start) / 1_100_000_000f).coerceIn(0f, 1f) }
            part = -1f
            delay(40_000 + Random.nextLong(30_000))
        }
    }
    val ink = inkOf(backdrop)
    Canvas(Modifier.fillMaxSize()) {
        if (part < 0) return@Canvas
        val length = 130.dp.toPx()
        val angle = -24 * PI.toFloat() / 180
        val from = Offset(at.x * size.width, at.y * size.height + length / 2)
        fun along(way: Float) = Offset(from.x + cos(angle) * length * way, from.y + sin(angle) * length * way)
        // It is drawn in the first half, and goes out from its tail in the second.
        val head = along((part * 2).coerceAtMost(1f))
        val tail = along((part * 2 - 1).coerceAtLeast(0f))
        drawLine(Brush.linearGradient(listOf(ink.copy(alpha = 0f), ink), tail, head + Offset(.1f, 0f)), tail, head, 1.3.dp.toPx(),
            StrokeCap.Round, alpha = .8f * (1 - (part * 2 - 1).coerceAtLeast(0f)))
    }
}

/** The colors of what lies on the wallpaper: light ones on a dark one, dark ones on a light one. */
fun paletteOn(backdrop: Backdrop, palette: Palette, accent: Color): Palette =
    if (backdrop.kind == Wallpaper.PLAIN) palette
    else if (backdrop.dark) mix(backdrop.base, Color.Black, if (backdrop.base.brightness > .5f) .85f else 0f).let { base ->
        Palette(base, base.copy(alpha = .6f), mix(base, Color.White, .09f), Color(0x1FFFFFFF), Color(0xFFF4F2FF),
            Color(0xA8ECE8FF), accent, Color(0x14FFFFFF), true)
    } else Palette(backdrop.base, backdrop.base.copy(alpha = .6f), mix(backdrop.base, Color.White, .7f), Color(0x14000000),
        Color(0xFF1B1D21), Color(0xFF5A6070), accent, Color(0x0D000000), false)
