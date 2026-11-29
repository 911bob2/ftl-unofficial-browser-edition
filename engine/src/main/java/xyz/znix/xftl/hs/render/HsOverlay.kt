// Ported from FTL-Hyperspace (GPL-3.0-or-later) 1b05a07 src/game/Debug/Debugging.cpp (MouseControl::OnRender hook)
// and src/game/Utilities/CustomOptions.h (altMode).
package xyz.znix.xftl.hs.render

import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.hs.HsConfig
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.NativeFonts

/**
 * Hyperspace's screen-wide overlay: while CustomOptionsManager::altMode is on (the default; the More Info button
 * and the console's INFO command toggle it), MouseControl::OnRender prints `HS-<version>` in white, font 51,
 * right-aligned at x 1280, y 0, before the cursor and tooltip are drawn. It shows on every screen (menu, hangar,
 * game), as on the oracle frames.
 */
object HsOverlay {
    /** CustomOptionsManager::altMode (default true) and altModeChanged. */
    @JvmField var altMode = true
    @JvmField var altModeChanged = true

    private var font: NativeFonts.NativeFont? = null
    private var fontContent: InGameState.GameContent? = null
    /** "HS-" + HS_Version.toIdentifierString(): "%s%s %s" of version, target system and identifier, both empty in
     *  the release build, so it ends in a space (FTL_HS.log: "Hyperspace: v1.23.2  Compiled"). */
    private const val LABEL = "HS-" + HsConfig.HS_VERSION + " "

    @JvmStatic
    fun reset() {
        altMode = true; altModeChanged = true
    }

    /** Call only while HS.active, where MouseControl::OnRender runs (before the tooltip). */
    @JvmStatic
    fun versionLabel(content: InGameState.GameContent) = versionLabel(content, 1280f)

    /**
     * [right]: the screen's right edge, frame units. The flight screen in Settings > Layout's Wide and Custom (HudLayout)
     * is wider than 1280 on a wider screen: the label keeps to that frame's top right corner (inside its safe area).
     */
    @JvmStatic
    fun versionLabel(content: InGameState.GameContent, right: Float) {
        if (!altMode || diagnosticHide) return
        // Rebuilt when the content (and its font textures) is reloaded.
        val f = font.takeIf { content === fontContent } ?: NativeFonts.font(content::getFont, 51).also { font = it; fontContent = content }
        f.printRight(right, 0f, LABEL, Colour.white)
        diagnosticRight = right
    }

    /** The checks: the right edge the label was last drawn to. */
    @JvmField var diagnosticRight = 0f

    /** The checks: the label left out of a frame, to find its pixels. */
    @JvmField var diagnosticHide = false

    /** The flight screen's right edge for the label: 1280, or the layout's frame (HudLayout) less its safe edge. */
    @JvmStatic
    fun flightRight(): Float = if (xyz.znix.xftl.game.HudLayout.on) (xyz.znix.xftl.game.HudLayout.frameW - xyz.znix.xftl.game.HudLayout.safeRight).toFloat() else 1280f
}
