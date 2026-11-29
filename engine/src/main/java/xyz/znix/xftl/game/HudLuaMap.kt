package xyz.znix.xftl.game

import xyz.znix.xftl.game.HudLayout.Group
import xyz.znix.xftl.math.Matrix3f
import xyz.znix.xftl.rendering.DrawQueue
import xyz.znix.xftl.rendering.Graphics
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import xyz.znix.xftl.hs.lua.LuaApi as A

/**
 * A script's HUD drawing in the desktop layout's Wide and Custom (docs/HUD_LAYOUT.md, "Mods"): Hyperspace scripts draw
 * the HUD's render stages ([STAGES]) in the 1280 x 720 frame, where FTL has its HUD. Each piece of that drawing moves
 * with the HUD group it lies in, and the mouse a script reads moves back the same way, so what a script draws and hit
 * tests (its buttons, icons, tooltips) stays together wherever the group stands.
 *
 * The map: a point of the 1280 x 720 frame inside a group's base place ([HudLayout.baseExtent]) is drawn moved by that
 * group's offset ([offset]: where the group is drawn now less its base place); any other point stays where it is (the
 * frame's own coordinates, which the engine's layout and every Hyperspace position a script reads use too: the player
 * ship's place, the screen). Pieces: every draw of a stage (each quad of a batch) is measured in the frame ([DrawQueue.remap]);
 * the last frame's draws of a stage joined into [clusters] (rectangles closer than [TouchExtras.CLUSTER_GAP]) each take
 * the group their middle is in, so a text box or a row of icons moves as one. A TutorialArrow moves with what its tip
 * points at ([arrow]). A rectangle over the whole 1280 x 720 frame (a screen fade) covers the whole frame ([stretch]).
 *
 * The mouse ([mouse]): over a piece's drawn place, the frame point of that piece; over a group's drawn place, that
 * group's frame point; over the place a moved piece left, nowhere (so a script's button is not pressed where it is no
 * longer drawn); anywhere else the point itself.
 *
 * Off (Original, the touch layout, outside the flight screen): nothing changes.
 */
object HudLuaMap {
    /** The render stages drawn over the flight HUD: beside the FTL button, SpaceStatus, ShipStatus and MouseControl. */
    @JvmField
    val STAGES = intArrayOf(A.RE_FTL_BUTTON, A.RE_SPACE_STATUS, A.RE_SHIP_STATUS, A.RE_MOUSE_CONTROL)

    @JvmStatic
    fun isStage(ev: Int): Boolean = ev == A.RE_FTL_BUTTON || ev == A.RE_SPACE_STATUS || ev == A.RE_SHIP_STATUS || ev == A.RE_MOUSE_CONTROL

    /** Where the mouse goes over the place a moved piece left. */
    const val NOWHERE = -10000

    /** A piece of one stage's drawing: its rectangle in the 1280 x 720 frame (x0, y0, x1, y1) and its group, or none. */
    class Cluster(@JvmField val stage: Int, @JvmField val base: FloatArray, @JvmField val group: Group?) {
        /** Where it is drawn now (x0, y0, x1, y1). */
        fun placed(): FloatArray {
            val o = group?.let { offset(it) } ?: ZERO
            return floatArrayOf(base[0] + o[0], base[1] + o[1], base[2] + o[0], base[3] + o[1])
        }
    }

    /** A TutorialArrow of the last frame: its tip in the frame, the group it pointed into and where its tip was drawn. */
    class Arrow(@JvmField val tipX: Float, @JvmField val tipY: Float, @JvmField val group: Group?, @JvmField val drawnX: Float, @JvmField val drawnY: Float)

    private val ZERO = intArrayOf(0, 0)

    /** The last frame's pieces, every stage. */
    @JvmStatic
    var clusters: List<Cluster> = emptyList()
        private set

    /** The last frame's arrows. */
    @JvmStatic
    var arrows: List<Arrow> = emptyList()
        private set

    private val frameArrows = ArrayList<Arrow>()
    private val rects = HashMap<Int, ArrayList<FloatArray>>()

    /** The stage drawing now, 0 between stages. */
    private var stage = 0
    private var depth = 0
    private var base: Matrix3f? = null

    /** A draw placed by its own rule ([arrow], [stretch]): not moved again and not measured. */
    private var skip = false

    /** The move given to the last finished draw, frame units. */
    private var lastDx = 0
    private var lastDy = 0

    /** True while the desktop layout moves groups on the flight screen. */
    @JvmStatic
    val active: Boolean
        get() = HudLayout.on && !HudLayout.touch && !TouchMode.enabled && xyz.znix.xftl.hs.lua.HsLua.game?.currentState is InGameState

    /** Where [g] is drawn now less its base place (x, y), frame units. */
    @JvmStatic
    fun offset(g: Group): IntArray {
        val p = HudLayout.placed(g)
        val b = HudLayout.baseExtent(g)
        return intArrayOf(p[0] - b[0], p[1] - b[1])
    }

    /** The group whose base place holds the frame point ([x], [y]) (the smallest of several), or null. */
    @JvmStatic
    fun groupAt(x: Float, y: Float): Group? {
        var best: Group? = null
        var area = Long.MAX_VALUE
        for (g in HudLayout.groups()) {
            val e = HudLayout.baseExtent(g)
            if (x >= e[0] && x < e[0] + e[2] && y >= e[1] && y < e[1] + e[3]) {
                val a = e[2].toLong() * e[3]
                if (a < area) { area = a; best = g }
            }
        }
        return best
    }

    /** Once per flight frame (HudLayout.beginFrame): the last frame's draws become [clusters]. */
    @JvmStatic
    fun newFrame() {
        if (rects.isEmpty() && clusters.isEmpty() && frameArrows.isEmpty()) return
        val out = ArrayList<Cluster>()
        for ((ev, list) in rects) {
            for (c in TouchExtras.cluster(list)) out += Cluster(ev, c, groupAt((c[0] + c[2]) / 2, (c[1] + c[3]) / 2))
        }
        clusters = out
        rects.clear()
        arrows = ArrayList(frameArrows)
        frameArrows.clear()
    }

    /** Tests and Original: nothing remembered. */
    @JvmStatic
    fun reset() {
        clusters = emptyList()
        arrows = emptyList()
        rects.clear()
        frameArrows.clear()
        stage = 0
        depth = 0
        base = null
        skip = false
        DrawQueue.remap = null
    }

    /** A stage's Lua drawing starts under [g] (pair with [leave]); false (and nothing to undo) while the map is off. */
    @JvmStatic
    fun enter(ev: Int, g: Graphics?): Boolean {
        if (g == null || !isStage(ev) || !active) return false
        if (depth++ > 0) return true
        g.flushAll()
        DrawQueue.finishPending()
        stage = ev
        base = g.copyTransform()
        DrawQueue.remap = remap
        return true
    }

    @JvmStatic
    fun leave(g: Graphics?) {
        if (depth == 0) return
        if (--depth > 0) return
        g?.flushAll()
        DrawQueue.finishPending()
        DrawQueue.remap = null
        stage = 0
        base = null
    }

    private val remap = DrawQueue.Remap { first, count, triangles ->
        if (skip || stage == 0) return@Remap
        if (triangles && count > 6 && count % 6 == 0) {
            var q = first
            while (q < first + count) { place(q, 6); q += 6 }
        } else place(first, count)
    }

    private val pt = FloatArray(2)

    /** One draw (or one quad of a batch) of the current stage: measured, and moved with the piece it is part of. */
    private fun place(first: Int, count: Int) {
        val b = base ?: return
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (i in first until first + count) {
            val x = DrawQueue.vertexX(i); val y = DrawQueue.vertexY(i)
            if (x < x0) x0 = x; if (x > x1) x1 = x
            if (y < y0) y0 = y; if (y > y1) y1 = y
        }
        if (x0 > x1) return
        val r = unmap(b, x0, y0, x1, y1)
        rects.getOrPut(stage) { ArrayList() } += r
        val cx = (r[0] + r[2]) / 2
        val cy = (r[1] + r[3]) / 2
        val piece = clusters.firstOrNull { it.stage == stage && cx >= it.base[0] - 1 && cx <= it.base[2] + 1 && cy >= it.base[1] - 1 && cy <= it.base[3] + 1 }
        val group = if (piece != null) piece.group else groupAt(cx, cy)
        val o = group?.let { offset(it) } ?: ZERO
        lastDx = o[0]; lastDy = o[1]
        if (o[0] == 0 && o[1] == 0) return
        DrawQueue.moveVertices(first, count, b.m00 * o[0] + b.m01 * o[1], b.m10 * o[0] + b.m11 * o[1])
    }

    /** Framebuffer pixels (x0, y0)-(x1, y1) in the frame of [b] (x0, y0, x1, y1). */
    private fun unmap(b: Matrix3f, x0: Float, y0: Float, x1: Float, y1: Float): FloatArray {
        val det = b.m00 * b.m11 - b.m01 * b.m10
        fun ux(x: Float, y: Float) = (b.m11 * (x - b.m02) - b.m01 * (y - b.m12)) / det
        fun uy(x: Float, y: Float) = (-b.m10 * (x - b.m02) + b.m00 * (y - b.m12)) / det
        val ax = ux(x0, y0); val ay = uy(x0, y0); val bx = ux(x1, y1); val by = uy(x1, y1)
        return floatArrayOf(minOf(ax, bx), minOf(ay, by), maxOf(ax, bx), maxOf(ay, by))
    }

    /** The move the last draw of a stage got (frame units): finishes it first. */
    @JvmStatic
    fun lastMove(): IntArray {
        DrawQueue.finishPending()
        return intArrayOf(lastDx, lastDy)
    }

    /**
     * A TutorialArrow at ([x], [y]), [w] x [h], turned [degrees] (its tip at the right end before turning), drawn by
     * [draw] at a new x, y: moved with the group its tip points into (a little ahead of the tip, else at it), or where
     * it is. False while the map is off (the caller draws it).
     */
    @JvmStatic
    fun arrow(g: Graphics, x: Float, y: Float, w: Float, h: Float, degrees: Float, draw: (Float, Float, Float) -> Unit): Boolean {
        val b = base ?: return false
        if (stage == 0) return false
        g.map(x + w / 2, y + h / 2, pt)
        val c = unmap(b, pt[0], pt[1], pt[0], pt[1])
        val r = Math.toRadians(degrees.toDouble())
        // the arrow's direction in the frame (the live transform may turn it)
        g.map(x + w / 2 + cos(r).toFloat(), y + h / 2 + sin(r).toFloat(), pt)
        val c2 = unmap(b, pt[0], pt[1], pt[0], pt[1])
        var dx = c2[0] - c[0]; var dy = c2[1] - c[1]
        val len = maxOf(1e-3f, Math.hypot(dx.toDouble(), dy.toDouble()).toFloat())
        dx /= len; dy /= len
        // the tip, half the arrow's length (in the frame) from its middle
        g.map(x + w, y + h / 2, pt)
        val tipEnd = unmap(b, pt[0], pt[1], pt[0], pt[1])
        val half = Math.hypot((tipEnd[0] - c[0]).toDouble(), (tipEnd[1] - c[1]).toDouble()).toFloat()
        val tipX = c[0] + dx * half
        val tipY = c[1] + dy * half
        val group = groupAt(tipX + dx * REACH, tipY + dy * REACH) ?: groupAt(tipX, tipY)
        val o = group?.let { offset(it) } ?: ZERO
        // the move in the live transform's own units
        val t = g.copyTransform()
        val det = t.m00 * t.m11 - t.m01 * t.m10
        val px = b.m00 * o[0] + b.m01 * o[1]
        val py = b.m10 * o[0] + b.m11 * o[1]
        val lx = (t.m11 * px - t.m01 * py) / det
        val ly = (-t.m10 * px + t.m00 * py) / det
        g.flushAll()
        DrawQueue.finishPending()
        skip = true
        try {
            draw(x + lx, y + ly, degrees)
            g.flushAll()
            DrawQueue.finishPending()
        } finally {
            skip = false
        }
        frameArrows += Arrow(tipX, tipY, group, tipX + o[0], tipY + o[1])
        return true
    }

    /** How far ahead of its tip an arrow's target is looked for, frame units. */
    private const val REACH = 12f

    /**
     * A rectangle ([x], [y], [w], [h], the live transform's units) that a script draws over the whole 1280 x 720 frame
     * (MV's screen fade, GL_DrawRect(0, 0, 1280, 720)): drawn over the whole frame by [draw] (given x, y, w, h).
     * False when it is not one, or the map is off.
     */
    @JvmStatic
    fun stretch(g: Graphics, x: Float, y: Float, w: Float, h: Float, draw: (Float, Float, Float, Float) -> Unit): Boolean {
        val b = base ?: return false
        if (stage == 0) return false
        g.map(x, y, pt)
        val p0 = unmap(b, pt[0], pt[1], pt[0], pt[1])
        g.map(x + w, y + h, pt)
        val p1 = unmap(b, pt[0], pt[1], pt[0], pt[1])
        if (minOf(p0[0], p1[0]) > 0.5f || minOf(p0[1], p1[1]) > 0.5f || maxOf(p0[0], p1[0]) < 1279.5f || maxOf(p0[1], p1[1]) < 719.5f) return false
        val extraW = HudLayout.frameW - 1280f
        val extraH = HudLayout.frameH - 720f
        if (extraW <= 0f && extraH <= 0f) return false
        val t = g.copyTransform()
        // the frame's extra width and height in the live transform's units (axis-aligned: a fade is not turned)
        val sx = (t.m00 / b.m00).takeIf { it.isFinite() && it != 0f } ?: 1f
        val sy = (t.m11 / b.m11).takeIf { it.isFinite() && it != 0f } ?: 1f
        g.flushAll()
        DrawQueue.finishPending()
        skip = true
        try {
            draw(x, y, w + extraW / sx, h + extraH / sy)
            g.flushAll()
            DrawQueue.finishPending()
        } finally {
            skip = false
        }
        return true
    }

    /**
     * Where a script reads the mouse at the frame point ([x], [y]) (MouseControl::position, the mouse events' x and y):
     * the frame point of what is drawn under it (see the class comment). Into [out] as x, y.
     */
    @JvmStatic
    fun mouse(x: Int, y: Int, out: IntArray) {
        out[0] = x; out[1] = y
        if (!active) return
        val fx = x.toFloat(); val fy = y.toFloat()
        // a piece's drawn place
        for (c in clusters) {
            val g = c.group ?: continue
            val o = offset(g)
            if (fx >= c.base[0] + o[0] && fx < c.base[2] + o[0] && fy >= c.base[1] + o[1] && fy < c.base[3] + o[1]) {
                out[0] = x - o[0]; out[1] = y - o[1]; return
            }
        }
        // a group's drawn place (the smallest of several)
        var best: Group? = null
        var area = Long.MAX_VALUE
        for (g in HudLayout.groups()) {
            val p = HudLayout.placed(g)
            if (x >= p[0] && x < p[0] + p[2] && y >= p[1] && y < p[1] + p[3]) {
                val a = p[2].toLong() * p[3]
                if (a < area) { area = a; best = g }
            }
        }
        if (best != null) {
            val o = offset(best)
            out[0] = x - o[0]; out[1] = y - o[1]; return
        }
        // the place a moved piece left
        for (c in clusters) {
            val g = c.group ?: continue
            val o = offset(g)
            if ((o[0] != 0 || o[1] != 0) && fx >= c.base[0] && fx < c.base[2] && fy >= c.base[1] && fy < c.base[3]) {
                out[0] = NOWHERE; out[1] = NOWHERE; return
            }
        }
    }

    /** [mouse] as a new pair. */
    @JvmStatic
    fun mouse(x: Int, y: Int): IntArray = IntArray(2).also { mouse(x, y, it) }

    /** The pieces of [group] drawn now, frame rectangles (x0, y0, x1, y1), for its extent and the arranger. */
    @JvmStatic
    fun piecesOf(group: Group): List<FloatArray> = clusters.filter { it.group == group }.map { it.base }

    /** The frame point of a base point rounded, for the checks. */
    @JvmStatic
    fun placedPoint(x: Float, y: Float): IntArray {
        val g = groupAt(x, y)
        val o = g?.let { offset(it) } ?: ZERO
        return intArrayOf((x + o[0]).roundToInt(), (y + o[1]).roundToInt())
    }
}
