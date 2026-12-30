package io.github.aftercolour.lyra.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.aftercolour.lyra.*
import io.github.aftercolour.lyra.R
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.format.TextStyle

private fun signOf(sky: Sky) = when (sky.code) {
    0, 1 -> if (sky.isNight) Icons.moon else Icons.sun
    2 -> if (sky.isNight) Icons.cloud else Icons.sunCloud
    45, 48 -> Icons.fog
    71, 73, 75, 77, 85, 86 -> Icons.snow
    95, 96, 99 -> Icons.storm
    in 51..82 -> Icons.rain
    else -> Icons.cloud
}

/** The weather now, and that of the next days where there is room for them. */
@Composable
internal fun WeatherCard(browser: Browser, item: Placed) {
    val palette = LocalPalette.current
    val weather = browser.weather
    val city = weather.city
    LaunchedEffect(city) {
        while (true) {
            // Waits while Lyra is not on the screen.
            withFrameNanos {}
            weather.refresh()
            delay(60_000)
        }
    }
    val narrow = item.width == 1
    Column(Modifier.fillMaxSize().tap { browser.chooseWeatherCity() }.padding(horizontal = if (narrow) 4.dp else 16.dp, vertical = if (item.height > 3) 12.dp else 4.dp), Arrangement.Center) {
        val forecast = weather.forecast
        if (city == null || forecast == null) {
            val text = if (city == null) R.string.weather_none else if (weather.failed) R.string.weather_failed else return@Column
            Label(stringResource(text), Modifier.fillMaxWidth(), palette.text2, if (narrow) 12.sp else 14.sp, align = TextAlign.Center, lines = item.height + 1)
            return@Column
        }
        val now = forecast.now
        if (narrow) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                if (item.height > 1) Glyph(signOf(now), 30.dp)
                Label(degrees(now.high), size = 22.sp, weight = FontWeight.Light)
            }
            return@Column
        }
        // Large letters leave no room for the next days in a low card.
        val large = item.width > 2 && item.height > (if (LocalConfiguration.current.fontScale > 1.15f) 3 else 2)
        val low = item.height == 3
        Row(Modifier.fillMaxWidth(), if (item.width == 2) Arrangement.Center else Arrangement.Start, Alignment.CenterVertically) {
            Glyph(signOf(now), if (!large) 32.dp else if (low) 40.dp else 48.dp)
            Label(degrees(now.high), Modifier.padding(start = 10.dp), size = if (!large) 28.sp else if (low) 34.sp else 42.sp, weight = FontWeight.Light)
            if (item.width > 2) Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Label(city.name, size = 15.sp, weight = FontWeight.Medium)
                Label(stringResource(weatherName(now.code)) + (forecast.days.firstOrNull()?.let { ", ${degrees(it.high)} / ${degrees(it.low)}" } ?: ""), color = palette.text2, size = 13.sp,
                    lines = if (item.height > 1) 2 else 1)
            }
        }
        if (item.width == 2 && item.height > 1) Label(city.name, Modifier.fillMaxWidth().padding(top = 4.dp), palette.text2, 13.sp, align = TextAlign.Center)
        if (!large) return@Column
        val locale = LocalConfiguration.current.locales[0]
        Row(Modifier.fillMaxWidth().padding(top = if (low) 6.dp else 12.dp), Arrangement.spacedBy(6.dp)) {
            for (day in forecast.days.drop(1).take(if (item.width > 3) 5 else 3)) Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(palette.field).padding(vertical = if (low) 4.dp else 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Label(runCatching { LocalDate.parse(day.date).dayOfWeek.getDisplayName(TextStyle.SHORT_STANDALONE, locale) }.getOrDefault(""), color = palette.text2, size = 12.sp)
                Glyph(signOf(day), if (low) 20.dp else 22.dp)
                Label(degrees(day.high), size = 14.sp, weight = FontWeight.Medium)
                if (item.height > 3) Label(degrees(day.low), color = palette.text2, size = 12.sp)
            }
        }
    }
}

/** Finds the city for the weather. */
@Composable
internal fun WeatherCities(browser: Browser) {
    val palette = LocalPalette.current
    val chosen = browser.weather.city
    var text by remember { mutableStateOf(TextFieldValue()) }
    val name = text.text.trim()
    // Null while there is no answer.
    var found by remember { mutableStateOf<List<City>?>(emptyList()) }
    var searched by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(name) {
        if (name.length < 2) { found = emptyList(); searched = ""; return@LaunchedEffect }
        delay(400)
        found = browser.weather.find(name)
        searched = name
    }
    @Composable
    fun City(city: City) = Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).tap {
        if (city != chosen) browser.weather.city = city
        browser.leaveScreen()
    }.padding(horizontal = 18.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Label(city.name, size = 16.sp)
            if (city.area.isNotEmpty()) Label(city.area, color = palette.text2, size = 13.sp)
        }
        if (city == chosen) Glyph(Icons.check, 20.dp, palette.accent)
    }
    TextInput(text, stringResource(R.string.city), Modifier.focusRequester(focus).padding(horizontal = 12.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(palette.field)
        .height(44.dp).padding(horizontal = 18.dp), KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search)) { text = it }
    // The list begins at the best match again after each search.
    LazyColumn(Modifier.fillMaxSize(), remember(searched) { LazyListState() }, contentPadding = PaddingValues(vertical = 8.dp)) {
        val list = found
        if (searched.isNotEmpty() && list.isNullOrEmpty()) item("none") {
            Label(stringResource(if (list == null) R.string.weather_failed else R.string.nothing_found), Modifier.fillMaxWidth().padding(24.dp), palette.text2, align = TextAlign.Center, lines = 3)
        }
        if (searched.isEmpty() && chosen != null) item("chosen") { City(chosen) }
        items(list.orEmpty()) { City(it) }
        item("credit") { Label(stringResource(R.string.weather_credit), Modifier.padding(horizontal = 18.dp, vertical = 12.dp), palette.text2, 13.sp, lines = 5) }
    }
}
