package io.github.aftercolour.lyra.ui

import androidx.compose.animation.animateColor
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// How things in Lyra move. Compose itself leaves all of it out when animations are turned off in Android.

/** Starts fast and comes to rest slowly, for what appears. */
val ARRIVE = CubicBezierEasing(.05f, .7f, .1f, 1f)

/** For what goes away. */
val LEAVE = CubicBezierEasing(.3f, 0f, .8f, .15f)

/** The same colors, which flow into those of another palette when it takes the place of this one. */
@Composable
fun Palette.eased(): Palette {
    val change = updateTransition(this, "palette")
    @Composable
    fun color(name: String, of: (Palette) -> Color) = change.animateColor({ tween(420) }, name) { of(it) }
    val page by color("page", Palette::page)
    val side by color("side", Palette::side)
    val card by color("card", Palette::card)
    val line by color("line", Palette::line)
    val text by color("text", Palette::text)
    val text2 by color("text2", Palette::text2)
    val accent by color("accent", Palette::accent)
    val field by color("field", Palette::field)
    return if (change.isRunning) Palette(page, side, card, line, text, text2, accent, field, dark) else this
}

/** One of several things that come in one after the other, from [from] its place. */
@Composable
fun Modifier.arrive(order: Int = 0, from: Dp = 14.dp): Modifier {
    val here = remember { Animatable(0f) }
    LaunchedEffect(Unit) { here.animateTo(1f, tween(300, minOf(order, 12) * 22, ARRIVE)) }
    return graphicsLayer {
        alpha = here.value
        translationY = from.toPx() * (1 - here.value)
    }
}

/** A choice between a few things, with a mark that slides to the chosen one. */
@Composable
fun Segments(names: List<String>, chosen: Int, modifier: Modifier = Modifier, height: Dp = 34.dp, size: TextUnit = 13.sp,
             mark: Color = LocalPalette.current.accent.copy(alpha = .25f), choose: (Int) -> Unit) {
    val palette = LocalPalette.current
    val at by animateFloatAsState(chosen.toFloat(), spring(.78f, 420f), label = "chosen")
    val shape = RoundedCornerShape(height / 2)
    BoxWithConstraints(modifier.clip(RoundedCornerShape(height / 2 + 3.dp)).background(palette.field).padding(3.dp)) {
        val each = maxWidth / names.size
        if (chosen in names.indices) Box(Modifier.offset { androidx.compose.ui.unit.IntOffset((each.toPx() * at).toInt(), 0) }
            .size(each, height).clip(shape).background(mark))
        Row {
            names.forEachIndexed { i, name ->
                val color by animateColorAsState(if (i == chosen) palette.text else palette.text2, label = "name")
                Box(Modifier.size(each, height).tap(Role.RadioButton) { choose(i) }.semantics { selected = i == chosen }.padding(horizontal = 4.dp),
                    Alignment.Center) { Label(name, size = size, color = color) }
            }
        }
    }
}
