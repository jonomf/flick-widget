package com.jono.flick

/** Where the touch spot's buttons go on screen (pixels). Pure, unit-tested. */
object SpotLayout {
    /** Two spots: the gap between them, shrunk if both wouldn't fit in a screen [h] tall. */
    fun gap(gap: Int, size: Int, h: Int): Int = gap.coerceIn(0, maxOf(0, h - 2 * size))

    /** How tall [count] spots are together. */
    fun height(count: Int, size: Int, gap: Int): Int = if (count == 2) 2 * size + gap else size

    /**
     * The top-left corner of each of [count] spots, top first, in one column whose own corner is
     * wanted at ([x], [y]). They move as one, so the distance between them never changes at an edge.
     */
    fun place(x: Int, y: Int, count: Int, size: Int, gap: Int, w: Int, h: Int): List<Pair<Int, Int>> {
        val g = gap(gap, size, h)
        val left = x.coerceIn(0, maxOf(0, w - size))
        val top = y.coerceIn(0, maxOf(0, h - height(count, size, g)))
        return (0 until count).map { left to top + it * (size + g) }
    }
}
