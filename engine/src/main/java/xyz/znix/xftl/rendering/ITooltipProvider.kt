package xyz.znix.xftl.rendering

import xyz.znix.xftl.SILFontLoader
import xyz.znix.xftl.f
import xyz.znix.xftl.game.InGameState

/**
 * Represents something that can draw a tooltip.
 *
 * This is part of the rendering API, since it's convenient to track what
 * the cursor is on top of there.
 */
interface ITooltipProvider {
    fun drawTooltip(
        g: Graphics,
        mouseX: Int, mouseY: Int,
        firstFrame: Boolean,
        screenWidth: Int, screenHeight: Int
    )
}

abstract class StandardTooltip(private val font: SILFontLoader) : ITooltipProvider {
    constructor(game: InGameState) : this(game.getFont("JustinFont11Bold"))
    protected open val customMaxWidth: Int? = null

    abstract fun getText(): String

    override fun drawTooltip(
        g: Graphics,
        mouseX: Int, mouseY: Int,
        firstFrame: Boolean,
        screenWidth: Int, screenHeight: Int
    ) {
        NativeTooltip.draw(g, null, font, mouseX, mouseY, null, getText(), customMaxWidth)
    }
}

/**
 * A tooltip that only shows up if the user stops moving the mouse for a period.
 *
 * TODO: Don't use InGameState
 */
abstract class DelayedTooltip(font: SILFontLoader, private val deltaTime: () -> Float) : StandardTooltip(font) {
    constructor(game: InGameState) : this(game.getFont("JustinFont11Bold"), { game.renderingDeltaTime })
    open val delayPeriod: Float = NativeTooltip.DELAY

    private var showing: Boolean = false
    private var timer: Float = 0f
    private var lastX: Int = 0
    private var lastY: Int = 0

    override fun drawTooltip(
        g: Graphics,
        mouseX: Int, mouseY: Int,
        firstFrame: Boolean,
        screenWidth: Int, screenHeight: Int
    ) {
        // If the tooltip was un-hovered, reset the timer before it shows up again.
        if (firstFrame) {
            showing = false
            timer = 0f
        }

        // Implement the delay before the tooltip appears
        if (!showing) {
            timer += deltaTime()

            if (mouseX != lastX || mouseY != lastY) {
                timer = 0f
            } else if (timer >= delayPeriod) {
                showing = true
            }
            lastX = mouseX
            lastY = mouseY
            return
        }

        super.drawTooltip(g, mouseX, mouseY, false, screenWidth, screenHeight)
    }
}

/**
 * A [DelayedTooltip] instance that shows a translated string.
 */
class FixedDelayedTooltip(private val game: InGameState, val textKey: String) : DelayedTooltip(game) {
    override fun getText(): String {
        return game.translator[textKey]
    }
}

/**
 * A [StandardTooltip] instance that shows a translated string.
 */
class FixedStandardTooltip(private val game: InGameState, val textKey: String) : StandardTooltip(game) {
    override fun getText(): String {
        return game.translator[textKey]
    }
}

/**
 * Touch: a translated string centred above [centreX], with its bottom on [bottomY], kept on the canvas. The hand comes
 * from below, so a box under the finger could not be read.
 */
class AboveFingerTooltip(private val game: InGameState, private val textKey: String) : ITooltipProvider {
    var centreX = 0
    var bottomY = 0

    override fun drawTooltip(g: Graphics, mouseX: Int, mouseY: Int, firstFrame: Boolean, screenWidth: Int, screenHeight: Int) {
        val font = game.getFont("JustinFont11Bold")
        val text = game.translator[textKey]
        val (w, h) = NativeTooltip.measure(null, font, null, text)
        val x = (centreX - w / 2).coerceIn(0, maxOf(0, screenWidth - w))
        val y = (bottomY - h).coerceAtLeast(0)
        NativeTooltip.draw(g, null, font, mouseX, mouseY, null, text, null, x, y, true)
    }
}

/**
 * Similar to [FixedDelayedTooltip], this shows a translated string but with
 * the key bound to [hotkeyId] inserted in place of the '\1' template.
 */
class HotkeyDelayedTooltip(private val game: InGameState, val textKey: String, val hotkeyId: String?) : DelayedTooltip(game) {
    override fun getText(): String {
        return game.translator[textKey].replace("\\1", game.getButtonNameForHotkey(hotkeyId, ""))
    }
}

/**
 * MouseControl::RenderTooltip (0x004e5ed0). The box hangs from the mouse plus
 * (0,22) unless placed statically, wraps at 350 with a title or 275 without, and
 * is the text plus (27,18), 5 more with a title. A 0.95-black fill is outlined
 * by a 2px white border inside the box. The title uses font 13 from +13, the
 * body font 12 from +11, below the title block plus 5.
 */
object NativeTooltip {
    /** MouseControl shows a tooltip once the hover has lasted this long. */
    const val DELAY = 0.15f

    /**
     * MouseControl::RenderTooltip (1.6.14 0x4e5ed0): the box 10 px lower while the mouse aims the hacking drone or mind
     * control (iHacking, iMindControlling), a static one too; Hyperspace's rewrite (RedesignedTooltips.cpp) only moves
     * the box under the mouse. Set by the game around the frame's tooltip.
     */
    @JvmField var aimDrop = 0

    /** The body's font: 10 in Japanese, else 12 (the same glyphs there, two pixels less leading). */
    private fun bodyFontId() = if (xyz.znix.xftl.Languages.current == "ja") 10 else 12

    /** MouseControl::MeasureTooltip: the (width, height) of the box [draw] makes for the texts (a custom width wraps them). */
    fun measure(titleFont: SILFontLoader?, bodyFont: SILFontLoader, title: String?, body: String, customWidth: Int? = null): Pair<Int, Int> {
        val wrap = customWidth?.takeIf { it > 0 } ?: if (title != null) 350 else 275
        val titleLines = if (title != null && titleFont != null) titleFont.wrapString(title, wrap) else emptyList()
        val bodyLines = bodyFont.wrapString(body, wrap)
        val textWidth = maxOf(titleLines.maxOfOrNull { titleFont!!.getWidth(it) } ?: 0, bodyLines.maxOfOrNull(bodyFont::getWidth) ?: 0)
        val height = titleLines.size * NativeFonts.spec(13).lineHeight + bodyLines.size * NativeFonts.spec(bodyFontId()).lineHeight + 18 + if (titleLines.isEmpty()) 0 else 5
        return Pair(textWidth + 27, height)
    }

    fun draw(
        g: Graphics, titleFont: SILFontLoader?, bodyFont: SILFontLoader,
        mouseX: Int, mouseY: Int, title: String?, body: String, customWidth: Int? = null,
        anchorX: Int = mouseX, anchorY: Int = mouseY + 22,
        /** RenderTooltip's staticPos: the box stays at the anchor, not moved on screen against the mouse. */
        staticPos: Boolean = false
    ) {
        val titleSpec = NativeFonts.spec(13)
        val bodySpec = NativeFonts.spec(bodyFontId())
        val wrap = customWidth?.takeIf { it > 0 } ?: if (title != null) 350 else 275
        val titleLines = if (title != null && titleFont != null) titleFont.wrapString(title, wrap) else emptyList()
        val bodyLines = bodyFont.wrapString(body, wrap)
        val textWidth = maxOf(titleLines.maxOfOrNull { titleFont!!.getWidth(it) } ?: 0, bodyLines.maxOfOrNull(bodyFont::getWidth) ?: 0)
        val titleHeight = titleLines.size * titleSpec.lineHeight
        val width = textWidth + 27
        val height = titleHeight + bodyLines.size * bodySpec.lineHeight + 18 + if (titleLines.isEmpty()) 0 else 5

        // Edges are tested against the mouse, then the box is moved.
        val hs = xyz.znix.xftl.hs.HS.active
        var x = anchorX
        var y = anchorY + if (staticPos && hs) 0 else aimDrop
        if (!staticPos && mouseY + height > 670) {
            x += 16
            y -= mouseY + height - 670
            // Hyperspace's rewrite (RedesignedTooltips.cpp) keeps the top on screen: no higher than y 50
            // (a box taller than the screen scrolls in every mode, see below, and keeps its top on screen the same way)
            if (mouseY < y + height) y = if (hs || (height > 620 && xyz.znix.xftl.game.InfoStack.enabled)) maxOf(50, mouseY - height - 10) else y - (y + height - mouseY + 10)
        }
        if (!staticPos && mouseX + width > 1260) {
            // Hyperspace: a box beside the cursor's row goes to the cursor's left instead of over it
            if (hs && y <= mouseY && mouseY <= y + height) x -= width + 31
            else x -= mouseX + width - 1240
        }

        // Hyperspace: a box taller than 620 is cut at y 670 and scrolls (ScrollingTooltip)
        // Without Hyperspace the original has no such limit (its own tooltips are short); a mod's taller one would leave
        // the screen, so here it scrolls the same way (InfoStack's rule: no text out of reach).
        val scrolling = height > 620 && (hs || xyz.znix.xftl.game.InfoStack.enabled)
        val visualHeight = if (scrolling) 670 - y else height
        g.colour = Colour(0f, 0f, 0f, 0.95f)
        g.fillRect(x, y, width, visualHeight)
        g.colour = Colour.white
        g.fillRect(x, y, width, 2)
        g.fillRect(x, y + visualHeight - 2, width, 2)
        g.fillRect(x, y + 2, 2, visualHeight - 4)
        g.fillRect(x + width - 2, y + 2, 2, visualHeight - 4)

        var scroll = 0f
        if (scrolling) {
            val key = (title ?: "") + "\u0000" + body
            if (key == HsScroll.tooltip) scroll = HsScroll.amount
            else { HsScroll.tooltip = key; HsScroll.amount = 0f; HsScroll.max = height - 580f }
            HsScroll.shown = key
            // The touch layout has no wheel, and the tooltip is only there while a finger holds what it belongs to:
            // that finger's way up or down moves the text (InfoStack.HoldScroll).
            if (xyz.znix.xftl.game.TouchMode.enabled && xyz.znix.xftl.game.InfoStack.enabled) {
                HsScroll.hold.update(HsScroll.diagnosticFinger ?: xyz.znix.xftl.game.TouchRouter.fingerDown, mouseY, true) {
                    HsScroll.amount = (HsScroll.amount + it).coerceIn(0f, maxOf(0f, HsScroll.max))
                }
                scroll = HsScroll.amount
            }
            y += 20
        }
        val text = {
            var top = y + 13
            for (line in titleLines) {
                titleFont!!.drawString(x + 15f, (top + titleSpec.baseline).f - scroll, line, Colour.white)
                top += titleSpec.lineHeight
            }
            top = y + 11 + if (titleLines.isEmpty()) 0 else titleHeight + 5
            for (line in bodyLines) {
                bodyFont.drawString(x + 15f, (top + bodySpec.baseline).f - scroll, line, Colour.white)
                top += bodySpec.lineHeight
            }
        }
        if (!scrolling) { text(); return }
        xyz.znix.xftl.Utils.drawStenciled(xyz.znix.xftl.Utils.StencilMode.MASKING, {
            g.fillRect(x.toFloat(), y.toFloat(), width.toFloat(), (visualHeight - 40).toFloat())
        }, text)
        // the crew list's arrows, centred on the box at y 54 and 652
        val ax = x + width / 2f - 6f
        if (scroll != 0f) HsScroll.image("img/statusUI/button_crew_up_on.png")?.draw(ax, 54f)
        if (scroll != HsScroll.max) HsScroll.image("img/statusUI/button_crew_down_on.png")?.draw(ax, 652f)
    }

    /** Hyperspace's ScrollingTooltip: the tooltip that scrolls, its offset and the most it scrolls. */
    object HsScroll {
        @JvmField var tooltip = ""
        @JvmField var amount = 0f
        @JvmField var max = 0f
        /** The scrolling tooltip drawn last frame (MouseControl::lastTooltipText), "" for none. */
        @JvmField var shown = ""
        @JvmField var images: ((String) -> xyz.znix.xftl.rendering.Image?)? = null
        fun image(path: String) = images?.invoke(path)

        /** ScrollingTooltip::OnScrollWheel: true when the shown tooltip scrolls (the wheel is taken). */
        @JvmStatic
        fun wheel(change: Int): Boolean {
            if (shown.isEmpty() || shown != tooltip || change == 0) return false
            amount = (amount + if (change > 0) -50f else 50f).coerceIn(0f, maxOf(0f, max))
            return true
        }

        /** Each frame starts with no scrolling tooltip shown. */
        @JvmStatic
        fun frame() {
            shown = ""
            if (!xyz.znix.xftl.game.TouchRouter.fingerDown) hold.update(false, 0, false) {}
        }

        @JvmField val hold = xyz.znix.xftl.game.InfoStack.HoldScroll()

        /** For the checks: a finger is down (true) or lifted (false) whatever the touch router says; null: ask it. */
        @JvmField var diagnosticFinger: Boolean? = null
    }
}

object TooltipConstants {
    const val LINE_SPACING = 20 // px between lines
    const val BOX_TOP_OFFSET = 23
    const val BOX_BOTTOM_OFFSET = 15
    const val BOX_LEFT_OFFSET = 15
    const val BOX_RIGHT_OFFSET = 12

    fun widthOf(lines: List<String>, font: SILFontLoader): Int {
        return BOX_LEFT_OFFSET + lines.maxOf(font::getWidth) + BOX_RIGHT_OFFSET
    }

    fun heightOf(lines: List<String>): Int {
        return BOX_TOP_OFFSET + (lines.size - 1) * LINE_SPACING + BOX_BOTTOM_OFFSET
    }

    fun drawTooltip(g: Graphics, font: SILFontLoader, x: Int, y: Int, width: Int, height: Int, lines: List<String>) {
        // Same box as NativeTooltip, for statically placed tooltips.
        g.colour = Colour(0f, 0f, 0f, 0.95f)
        g.fillRect(x, y, width, height)
        g.colour = Colour.white
        g.fillRect(x, y, width, 2)
        g.fillRect(x, y + height - 2, width, 2)
        g.fillRect(x, y + 2, 2, height - 4)
        g.fillRect(x + width - 2, y + 2, 2, height - 4)

        for ((i, line) in lines.withIndex()) {
            font.drawString(x.f + BOX_LEFT_OFFSET, y.f + BOX_TOP_OFFSET + i * LINE_SPACING, line, Colour.white)
        }
    }
}
