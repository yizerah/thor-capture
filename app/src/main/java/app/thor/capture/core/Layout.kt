package app.thor.capture.core

import kotlin.math.roundToInt

/** Where one screen sits in a capture file, in the file's own pixels: [right] and [bottom] are the first pixels outside it. */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top

    fun scaled(x: Double, y: Double) = Box((left * x).roundToInt(), (top * y).roundToInt(), (right * x).roundToInt(), (bottom * y).roundToInt())

    /** `left,top,right,bottom`, the form used in the recorder's reply and inside the capture record. */
    fun text() = "$left,$top,$right,$bottom"

    companion object {
        fun parse(text: String): Box? =
            text.split(',').map { it.toIntOrNull() ?: return null }.takeIf { it.size == 4 }?.let { (l, t, r, b) -> Box(l, t, r, b) }
    }
}

/** The sizes to choose from for a screen with this [shortSide]: its own (0), then the next two below it. */
fun sizes(shortSide: Int) = listOf(0) + listOf(720, 480, 360).filter { it < shortSide }.take(2)

/** The scale for all screens that brings the largest of their [shortSides] down to [size]; a smaller screen is never enlarged. */
fun shrink(size: Int, shortSides: List<Int>) = if (size == 0) 1f else minOf(1f, size / shortSides.max().toFloat())

/** Screens of the given (width, height), stacked from the top and centred across the widest one. */
fun stack(sizes: List<Pair<Int, Int>>): List<Box> {
    val width = sizes.maxOf { it.first }
    var top = 0
    return sizes.map { (w, h) ->
        val left = (width - w) / 2
        Box(left, top, left + w, top + h).also { top += h }
    }
}
