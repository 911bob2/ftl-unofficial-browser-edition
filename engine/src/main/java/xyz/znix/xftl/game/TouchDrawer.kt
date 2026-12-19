package xyz.znix.xftl.game

/**
 * A touch info drawer: a tab beside a box that a finger taps or pulls, and the text panel that slides out of it.
 *
 * The tab stays where it is. The panel opens from the tab's flat side and is drawn over the tab; it is shut by
 * sliding it back. [x] and [y] are the panel's anchor: the tab's flat side and the panel's middle. The tab's middle
 * is [tabDy] below the panel's.
 */
class TouchDrawer(val mirrored: Boolean) {
    /** The panel's size: the text's measured size and 20 across, 24 down. */
    var w = 0
        private set
    var h = 0
        private set

    /** How far the panel is out, in whole pixels, 0 to [w]. */
    var open = 0
        private set

    /** The side the panel goes to: out or in. */
    var isOpen = false
        private set

    /** The panel slides by itself towards [isOpen]'s side. */
    var animating = false
        private set

    /** The finger on the drawer opened it with a tap on the tab; until the next finger comes down it does nothing more. */
    var tapped = false
        private set

    private var dragStart = 0

    /** How far the last move slid the panel. */
    var lastDelta = 0
        private set

    var x = 0
    var y = 0
    var tabDy = 0

    private val tab = IntArray(4)
    private val body = IntArray(4)

    fun size(textW: Int, textH: Int) {
        w = textW + 20
        h = textH + 24
    }

    /** A frame: the slide, then the touch areas at the places set for it. */
    fun update(dt: Float) {
        if (animating) {
            val step = (dt * SPEED).toInt()
            if (!isOpen) {
                open -= step
                if (open < 1) {
                    open = 0
                    animating = false
                }
            } else {
                open += step
                if (open >= w) {
                    open = w
                    animating = false
                }
            }
        } else if (isOpen) {
            // An open panel that is not sliding stays all the way out, under a finger too.
            open = w
        }
        place()
    }

    /** The touch areas for the current places and slide. */
    fun place() {
        tab[0] = if (mirrored) x - (TAB_W + 20) else x - 12
        tab[1] = y + tabDy - TAB_H / 2 - 10
        tab[2] = if (mirrored) TAB_W + 32 else TAB_W + 20
        tab[3] = TAB_H + 20
        body[0] = if (mirrored) x - open else x
        body[1] = y - h / 2
        body[2] = open
        body[3] = h
    }

    fun inTab(px: Int, py: Int) = inside(tab, px, py)

    fun inBody(px: Int, py: Int) = inside(body, px, py)

    private fun inside(r: IntArray, px: Int, py: Int) = px > r[0] && px < r[0] + r[2] && py > r[1] && py < r[1] + r[3]

    /** A finger down: a tap on the closed tab opens it; otherwise on the tab or the panel the finger slides it. */
    fun down(px: Int, py: Int): Boolean {
        tapped = false
        if (inTab(px, py)) {
            if (!isOpen) {
                isOpen = true
                animating = true
                tapped = true
                return true
            }
        } else if (!inBody(px, py)) {
            return false
        }
        dragStart = open
        lastDelta = 0
        return true
    }

    /**
     * A drag that began on the box or a slot carries on as the drawer's, from [px] where it crossed over; [startX] is
     * where the finger came down. An open drawer does not take it.
     */
    fun beginDrag(px: Int, startX: Int): Boolean {
        if (isOpen) return false
        dragStart = startX - px + open
        lastDelta = 0
        return true
    }

    /** The finger moved to [px]; it came down at [startX]. */
    fun move(px: Int, startX: Int) {
        if (tapped) return
        val before = open
        val delta = if (mirrored) startX - px else px - startX
        open = (delta + dragStart).coerceIn(0, w)
        lastDelta = open - before
    }

    /** The finger lifted: a last slide of 6 or more decides, else how far out the panel is. */
    fun up() {
        if (tapped) return
        isOpen = when {
            lastDelta >= 6 -> true
            lastDelta <= -6 -> false
            !isOpen -> open >= w / 10
            else -> open > w * 9 / 10
        }
        animating = true
    }

    /** Shuts the drawer: sliding in, or at once. */
    fun close(instant: Boolean) {
        if (instant) {
            animating = false
            open = 0
        } else if (isOpen || !animating) {
            animating = true
        }
        isOpen = false
    }

    companion object {
        /** Pixels a second the panel slides by itself. */
        const val SPEED = 2500f

        /** The tab picture's size. */
        const val TAB_W = 17
        const val TAB_H = 61

        /** Where the text starts in the panel: across from the panel's left edge, and down from its top. */
        fun textX(mirrored: Boolean) = if (mirrored) 18 else 10
        const val TEXT_TOP = 12

        /** The text's wrap width. */
        const val TEXT_WIDTH = 250

        /**
         * The panel's border picture, a [bw] by [bh] frame from a [iw] by [ih] picture: corners and edges keep their
         * size and the middle stretches. The tab's side has no edge: the panel is cut flat there. Each piece is x, y,
         * width, height in the frame and the picture's left, top, right, bottom.
         */
        fun borderPieces(mirrored: Boolean, bw: Int, bh: Int, iw: Int, ih: Int): List<FloatArray> {
            val left = iw / 2 - 1
            val right = iw - (iw / 2 + 1)
            val top = ih / 2 - 1
            val bottom = ih - (ih / 2 + 1)
            val uA = (iw / 2 - 1).toFloat()
            val uB = (iw / 2 + 1).toFloat()
            val vA = (ih / 2 - 1).toFloat()
            val vB = (ih / 2 + 1).toFloat()
            // Two columns: the stretched middle and the far edge, or the near edge and the stretched middle.
            val cols = if (!mirrored) listOf(
                floatArrayOf(0f, (bw - right).toFloat(), uA, uB),
                floatArrayOf((bw - right).toFloat(), right.toFloat(), uB, iw.toFloat()),
            ) else listOf(
                floatArrayOf(0f, left.toFloat(), 0f, uA),
                floatArrayOf(left.toFloat(), (bw - left).toFloat(), uA, uB),
            )
            val rows = listOf(
                floatArrayOf(0f, top.toFloat(), 0f, vA),
                floatArrayOf(top.toFloat(), (bh - bottom - top).toFloat(), vA, vB),
                floatArrayOf((bh - bottom).toFloat(), bottom.toFloat(), vB, ih.toFloat()),
            )
            return rows.flatMap { r -> cols.map { c -> floatArrayOf(c[0], r[0], c[1], r[1], c[2], r[2], c[3], r[3]) } }
        }

        /**
         * A weapon or drone slot's drawer: its panel's middle is this far below its tab's so the panel's top stays
         * within the column, whose top is [toTop] above the tab's middle.
         */
        fun slotPanelDrop(h: Int, toTop: Int): Int = if (toTop <= h / 2) h / 2 - toTop else 0

        /** From slot [i]'s tab middle up to the column's top, of [count] slots 88 apart; slot 0 is the bottom one. */
        fun slotToTop(i: Int, count: Int) = (count - 1 - i) * 88 + 38
    }
}
