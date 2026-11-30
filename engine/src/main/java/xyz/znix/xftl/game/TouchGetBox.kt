package xyz.znix.xftl.game

import xyz.znix.xftl.Constants
import xyz.znix.xftl.f
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.NativeFonts
import xyz.znix.xftl.sys.Input

/**
 * The touch layout's purchase box in the info column: the price in a scrap box with a text button to its right. Tapping
 * an item only selects it; this button is what spends the scrap (the store's BUY, the upgrades' UPGRADE, the sell tab's
 * SELL).
 *
 * It sits right under the description box ([InfoPanel.purchaseY]); the boxes under the description make room for it
 * ([InfoPanel.purchase]). It is drawn only while its button is active, and only hit once it has been drawn.
 */
class TouchGetBox(
    game: InGameState, label: String,
    private val price: () -> Int?,
    private val active: () -> Boolean,
    action: () -> Unit
) : Buttons.BasicButton(
    game, ConstPoint.ZERO, ConstPoint(widthFor(game, label), BUTTON_H), label,
    3, game.getFont("HL2", 3f), 25, action
) {
    override val nativeFont = NativeFonts.font(game::getFont, 63)
    override val disabled: Boolean get() = !active()

    private val priceFont = NativeFonts.font(game::getFont, 0)
    private val scrapBox = game.getImgIfExists("img/ipad/upgradeUI/get_box_scrap.png")
    private val buttonBase = game.getImgIfExists("img/ipad/upgradeUI/get_box_button.png")

    /** Drawn last frame, so a press can hit it. */
    private var shown = false

    /** How the box is centred under the info boxes. */
    enum class Place {
        /** The store's BUY and the sell tab's SELL: centred on an item's box (323 wide), whatever box is shown. */
        STORE,
        /** The upgrades' UPGRADE: centred on the info boxes' own width. */
        UPGRADES
    }

    fun hide() {
        shown = false
    }

    /**
     * Draws the box under the description [panel] drew this frame (or with its button's top at [y]) while the button is
     * active; else hides it.
     */
    fun drawUnder(g: Graphics, panel: InfoPanel, place: Place, y: Int = panel.purchaseY) {
        if (disabled || y < 0) {
            hide()
            return
        }
        // the info boxes' anchor: their description box's frame lies FRAME_LEFT right of it
        val left = panel.position.x - InfoPanel.FRAME_LEFT
        val x = when (place) {
            Place.STORE -> left + 249 - (size.x + 95) / 2
            // centred on the width the boxes are made for: the frame's and 18
            Place.UPGRADES -> left + 79 + (panel.width + 18 - size.x - 95) / 2
        }
        val priceX = x - if (place == Place.UPGRADES) 26 else 25
        if (windowOffset.x != x || windowOffset.y != y) windowOffset = ConstPoint(x, y)
        shown = true

        if (scrapBox != null) {
            scrapBox.draw(x - 79, y - 2)
        } else {
            g.colour = Colour(0f, 0f, 0f, 0.5f)
            g.fillRect(x - 79f, y - 2f, 82f, ART_H.f)
        }
        val priceText = price()?.takeIf { it != Int.MAX_VALUE }?.toString() ?: "--"
        priceFont.printCenter(priceX.f, y + 13f, priceText, Constants.SECTOR_CUTOUT_TEXT)

        if (buttonBase != null) {
            // The art's first column stretches under the text; the rest (the rounded end) follows as it is.
            val texW = buttonBase.width
            val stretch = maxOf(size.x + 10, texW) - texW + 1
            val left = x + 3f
            val top = y - 2f
            val bottom = top + buttonBase.height
            buttonBase.draw(left, top, left + stretch, bottom, 0f, 0f, 1f, buttonBase.height.f)
            buttonBase.draw(left + stretch, top, left + stretch + texW - 1, bottom, 1f, 0f, texW.f, buttonBase.height.f)
        }
        draw(g)
    }

    /** For the checks: the whole box (the price and the button) as last drawn, or null when hidden. */
    fun diagnosticRect(): IntArray? = if (!shown) null else intArrayOf(windowOffset.x - 79, windowOffset.y - 2, 79 + 3 + size.x + 10, ART_H)

    /** For the checks: the button alone (x, y, width, height) as last drawn, or null when hidden. */
    fun diagnosticButton(): IntArray? = if (!shown) null else intArrayOf(windowOffset.x, windowOffset.y, size.x, size.y)

    /** Drawn last frame and under ([x], [y]). */
    fun hits(x: Int, y: Int): Boolean = shown && contains(x, y)

    /** The finger came down: true if it hit the active button, which has then acted. */
    fun press(x: Int, y: Int): Boolean {
        if (!shown || disabled || !contains(x, y)) return false
        mouseDown(Input.MOUSE_LEFT_BUTTON, x, y)
        return true
    }

    fun updateHover(x: Int, y: Int) {
        if (shown) update(x, y) else update(-1, -1)
    }

    companion object {
        /** The art's height; it starts 2 above the button. */
        const val ART_H = 45
        private const val BUTTON_H = 34

        /** The button fits its label with 4 on each side. */
        private fun widthFor(game: InGameState, label: String) = NativeFonts.font(game::getFont, 63).measure(label) + 8
    }
}
