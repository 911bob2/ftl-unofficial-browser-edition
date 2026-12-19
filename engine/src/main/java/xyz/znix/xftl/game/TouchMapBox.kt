package xyz.znix.xftl.game

import xyz.znix.xftl.f
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.rendering.NativeFonts
import kotlin.math.PI
import kotlin.math.cos

/**
 * The touch layout's text box on the beacon and sector maps: the side_text art (the right end 3 px above the rest, a
 * middle stretched under the text 60 px high) and, where the left end goes, the side_text_jump tab holding a button
 * (Jump, or Wait in the last stand) while that button can be used. [buttons] is the window's button list: the tab's
 * button is in it only while it is drawn.
 */
internal class TouchMapBox(private val game: InGameState, private val buttons: MutableList<Button>) {
    private val left = game.getImg("img/map/side_text_left.png")
    private val middle = game.getImg("img/map/side_text_middle.png")
    private val right = game.getImg("img/map/side_text_right.png")
    private val tabArt = game.getImg("img/map/side_text_jump.png")
    private val buttonFont = NativeFonts.font(game::getFont, 63)
    private val labelFont = game.getFont("HL2", 3f)
    private val targetBox = game.getImg("img/map/map_targetbox.png")

    private var tab: Button? = null
    private var tabKey: String? = null

    /** For the checks: the tab's button drawn last, null without one. */
    internal val diagnosticTab: Button? get() = tab

    /**
     * The tab's button labelled with text [label] for a box whose text area starts at [x] (window [origin]), the box
     * [y] from the window's top; null [label]: no tab. The button is as wide as its label plus 4 px a side, 36 high,
     * 19 px into the tab and 16 below its top.
     */
    fun tabButton(label: String?, x: Int, y: Int, origin: IPoint, action: () -> Unit): Button? {
        val key = label?.let { "$it@$x,$y" }
        if (key == tabKey) return tab
        tab?.let { buttons.remove(it) }
        tabKey = key
        tab = label?.let {
            val text = game.translator[it]
            val width = buttonFont.measure(text) + 4 * 2
            object : Buttons.BasicButton(
                game, ConstPoint(x - (width + 33) + 19, y + 16), ConstPoint(width, 36), text, 3, labelFont, 27, action
            ) {
                override val nativeFont = buttonFont
            }.also { b -> b.windowOffset = origin; buttons += b }
        }
        return tab
    }

    /**
     * The box with a text area [w] wide from ([x], [y]) in the window at ([ox], [oy]): the right end at ([x] + [w],
     * [y] - 3), the middle, then the tab of [button] (from [x] less the button's width and 33 px, its middle stretched
     * to 22 px short of [x]) or the 21 px left end.
     */
    fun draw(g: Graphics, ox: Int, oy: Int, x: Int, w: Int, y: Int, button: Button?) {
        right.draw(ox + x + w, oy + y - 3)
        middle.draw((ox + x).f, (oy + y).f, w.f, 60f)
        if (button == null) {
            left.draw(ox + x - 21, oy + y)
            return
        }
        val x0 = x - (button.size.x + 33)
        val h = tabArt.height
        tabArt.drawSection(ox + x0, oy + y, 27, h)
        tabArt.drawSection(ox + x0 + 27, oy + y, 1, h, 27, 0, x - x0 - 49)
        tabArt.drawSection(ox + x - 22, oy + y, 22, h, 28)
        button.draw(g)
    }

    /** For the checks: one target box drawn: its centre, art, time into the loop and pull. */
    internal class TargetBoxDraw(val centre: IPoint, val art: Image, val t: Float, val pull: Int)

    /** For the checks: the target boxes drawn since [beginFrame]. */
    internal val diagnosticBoxes = ArrayList<TargetBoxDraw>()

    /** The window starts a frame: forget the last frame's target boxes. */
    fun beginFrame() = diagnosticBoxes.clear()

    /**
     * A map's target box (the beacon map's, or a sector's [art]) on the place centred at ([cx], [cy]), [t] seconds into
     * its one-second loop: the corner art mirrored into the four corners, 20 px out from the centre less (1 - cos) * 2.5
     * px, a pixel further out.
     */
    fun drawTargetBox(g: Graphics, cx: Int, cy: Int, t: Float, art: Image = targetBox) {
        val pull = ((1f - cos(t * 2f * PI.toFloat())) * 0.5f * 5f).toInt() - 20
        diagnosticBoxes += TargetBoxDraw(ConstPoint(cx, cy), art, t, pull)
        for (sx in intArrayOf(1, -1)) for (sy in intArrayOf(1, -1)) {
            g.pushTransform()
            g.translate(cx.f, cy.f)
            g.scale(sx.f, sy.f)
            g.translate(pull.f, pull.f)
            art.draw(-1, -1)
            g.popTransform()
        }
    }

    companion object {
        /**
         * The lines of [text] in [font] for a box whose text fits one line of [single] px: one line when it does, else
         * the narrowest wrap (found by halving from [single] down to 1) that keeps the line count of a [single] px wrap.
         * Returns the lines, their width and their height (the [single] px wrap's).
         */
        fun layout(font: NativeFonts.NativeFont, text: String, single: Int): Triple<List<String>, Int, Int> {
            fun lines(wrap: Int) = font.font.wrapString(text, wrap)
            fun width(lines: List<String>) = lines.maxOfOrNull { font.measure(it) } ?: 0
            val one = lines(9999)
            val oneWidth = width(one)
            if (oneWidth <= single) return Triple(one, oneWidth, one.size * font.lineHeight)
            val target = lines(single).size
            var lo = 1
            var hi = single
            var best = single
            var bestWidth = oneWidth
            while (lo < hi) {
                val mid = (lo + hi) / 2
                val l = lines(mid)
                if (l.size > target) lo = mid + 1
                else {
                    hi = mid
                    best = mid
                    bestWidth = width(l)
                }
            }
            return Triple(lines(best), bestWidth, target * font.lineHeight)
        }
    }
}
