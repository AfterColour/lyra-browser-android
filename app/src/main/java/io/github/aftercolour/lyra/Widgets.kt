package io.github.aftercolour.lyra

/** What can be on the start page. The smallest and the usual sizes are in cells of its grid. */
enum class Widget(val title: Int, val minWidth: Int, val minHeight: Int, val usualWidth: Int, val usualHeight: Int) {
    CLOCK(R.string.widget_clock, 1, 1, 2, 3), SEARCH(R.string.widget_search, 1, 1, 4, 1),
    FAVORITES(R.string.favorites, 1, 2, 4, 3), FREQUENT(R.string.widget_frequent, 1, 2, 4, 3),
    NOTES(R.string.widget_notes, 2, 2, 4, 3), TASKS(R.string.widget_tasks, 2, 2, 4, 3),
    WEATHER(R.string.widget_weather, 1, 1, 4, 3)
}

/** A widget and the cells that it takes. */
data class Placed(val widget: Widget, val x: Int, val y: Int, val width: Int = widget.usualWidth, val height: Int = widget.usualHeight) {
    val right get() = x + width
    val bottom get() = y + height

    fun meets(other: Placed) = x < other.right && other.x < right && y < other.bottom && other.y < bottom

    /** The nearest place and size that the grid has. */
    fun inGrid(): Placed {
        val wide = width.coerceIn(widget.minWidth, GRID_COLUMNS)
        return copy(x = x.coerceIn(0, GRID_COLUMNS - wide), y = y.coerceIn(0, GRID_ROWS), width = wide,
            height = height.coerceIn(widget.minHeight, MAX_WIDGET_HEIGHT))
    }
}

const val GRID_COLUMNS = 4
private const val GRID_ROWS = 60
private const val MAX_WIDGET_HEIGHT = 12

val USUAL_WIDGETS = listOf(Placed(Widget.CLOCK, 1, 0), Placed(Widget.FAVORITES, 0, 4))

val List<Placed>.rows get() = maxOfOrNull { it.bottom } ?: 0

/** Puts [item] where it says. The widgets in its way go down. */
fun List<Placed>.with(item: Placed): List<Placed> {
    val done = mutableListOf(item.inGrid())
    for (other in filter { it.widget != item.widget }.sortedWith(compareBy({ it.y }, { it.x }))) {
        var moved = other
        while (true) moved = moved.copy(y = done.find { it.meets(moved) }?.bottom ?: break)
        done += moved
    }
    return done
}

/** Adds [widget] at the first place that is free. */
fun List<Placed>.with(widget: Widget): List<Placed> {
    for (y in 0..rows) for (x in 0..GRID_COLUMNS - widget.usualWidth) {
        val item = Placed(widget, x, y)
        if (none { it.meets(item) }) return this + item
    }
    return this
}

fun List<Placed>.without(widget: Widget) = filter { it.widget != widget }

fun writeWidgets(list: List<Placed>) = list.joinToString(";") { "${it.widget.name} ${it.x} ${it.y} ${it.width} ${it.height}" }

fun readWidgets(text: String): List<Placed> {
    fun named(name: String) = Widget.entries.find { it.name == name }
    var list = emptyList<Placed>()
    // Up to 0.0.3 only the names were kept, in their order from the top down.
    if (text.none(Char::isDigit)) for (widget in text.split(",").mapNotNull(::named).distinct()) {
        val above = list.lastOrNull()
        list = list + Placed(widget, (GRID_COLUMNS - widget.usualWidth) / 2, list.rows + if (above?.widget == Widget.CLOCK) 1 else 0)
    } else for (entry in text.split(";")) {
        val parts = entry.split(" ")
        val widget = named(parts[0]) ?: continue
        val (x, y, width, height) = parts.drop(1).map { it.toInt() }
        list = list.with(Placed(widget, x, y, width, height))
    }
    return list
}
