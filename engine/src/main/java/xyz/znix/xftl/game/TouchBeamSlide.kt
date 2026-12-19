package xyz.znix.xftl.game

/** The second finger's slide of an aimed beam: the line moves as one and stays inside the target ship's bounds. */
object TouchBeamSlide {
    /**
     * The shift to apply on one axis for a line with ends [a] and [b], asked to move by [delta], inside [min]..[max]:
     * moved, then brought back so its near end is not before [min], or else its far end not past [max]. A line longer
     * than the bounds so lines up with one edge.
     */
    fun clampAxis(delta: Int, a: Int, b: Int, min: Int, max: Int): Int {
        val lo = minOf(a, b) + delta
        val hi = maxOf(a, b) + delta
        return when {
            lo < min -> delta + (min - lo)
            hi > max -> delta + (max - hi)
            else -> delta
        }
    }
}
