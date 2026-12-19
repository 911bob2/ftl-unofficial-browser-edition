package xyz.znix.xftl.game

import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.Image

/** Drawing helpers for the screens of the touch layout (TouchMode). */
object TouchArt {
    /**
     * Runs [draw] in the coordinates of a [artW]×[artH] picture scaled to cover the canvas, so the screen has no black
     * bars: centred across, and centred or from its top edge down when the top of the picture must stay on screen.
     */
    inline fun cover(g: Graphics, artW: Int, artH: Int, canvasW: Int, canvasH: Int, fromTop: Boolean = false, draw: () -> Unit) {
        val scale = maxOf(canvasW / artW.toFloat(), canvasH / artH.toFloat())
        g.pushTransform()
        g.translate((canvasW - artW * scale) / 2, if (fromTop) 0f else (canvasH - artH * scale) / 2)
        g.scale(scale, scale)
        draw()
        g.popTransform()
    }

    /**
     * A text button's base picture at ([x], [y]) for a button [extra] px wider than its minimum: as it is when not
     * wider, else its left half (its width / 2 columns, rounded down), the column there stretched over [extra], and the
     * rest from that column on.
     */
    fun baseImage(img: Image, x: Int, y: Int, extra: Int) {
        val w = img.width.toFloat()
        val h = img.height.toFloat()
        if (extra <= 0) return piece(img, x.toFloat(), y.toFloat(), x + w, y + h, 0f, 0f, w, h)
        val half = img.width / 2
        piece(img, x.toFloat(), y.toFloat(), (x + half).toFloat(), y + h, 0f, 0f, half.toFloat(), h)
        piece(img, (x + half).toFloat(), y.toFloat(), (x + half + extra).toFloat(), y + h, half.toFloat(), 0f, half.toFloat(), h)
        piece(img, (x + half + extra).toFloat(), y.toFloat(), x + w + extra, y + h, half.toFloat(), 0f, w, h)
    }

    /** A picture stretched to [w]×[h] with its [cap]-pixel edges and corners kept at their size. */
    fun frame(img: Image, x: Int, y: Int, w: Int, h: Int, cap: Int) {
        val c = cap.toFloat()
        val xs = floatArrayOf(x.toFloat(), x + c, x + w - c, (x + w).toFloat())
        val ys = floatArrayOf(y.toFloat(), y + c, y + h - c, (y + h).toFloat())
        val us = floatArrayOf(0f, c, img.width - c, img.width.toFloat())
        val vs = floatArrayOf(0f, c, img.height - c, img.height.toFloat())
        for (j in 0..2) for (i in 0..2) piece(img, xs[i], ys[j], xs[i + 1], ys[j + 1], us[i], vs[j], us[i + 1], vs[j + 1])
    }

    /** [img]'s source rectangle ([u1], [v1])-([u2], [v2]) in pixels drawn over ([x1], [y1])-([x2], [y2]). */
    fun piece(img: Image, x1: Float, y1: Float, x2: Float, y2: Float, u1: Float, v1: Float, u2: Float, v2: Float) {
        if (diagnosticRecord) diagnosticPieces += Piece(img, x1, y1, x2, y2, u1, v1, u2, v2)
        img.draw(x1, y1, x2, y2, u1, v1, u2, v2)
    }

    /** Diagnostics: a picture's piece drawn by these helpers. */
    internal class Piece(val img: Image, val x1: Float, val y1: Float, val x2: Float, val y2: Float,
                         val u1: Float, val v1: Float, val u2: Float, val v2: Float) {
        override fun toString() = "(${x1.toInt()}, ${y1.toInt()})-(${x2.toInt()}, ${y2.toInt()}) from (${u1.toInt()}, ${v1.toInt()})-(${u2.toInt()}, ${v2.toInt()})"
    }

    /** Diagnostics: the pieces drawn while [diagnosticRecord] is on. */
    internal val diagnosticPieces = ArrayList<Piece>()
    internal var diagnosticRecord = false
}
