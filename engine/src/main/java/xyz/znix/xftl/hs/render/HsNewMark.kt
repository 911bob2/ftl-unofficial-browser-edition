// Ported from FTL-Hyperspace (GPL-3.0-or-later) src/game/Gameplay/ShipUnlocks.cpp (the CAchievement::OnRender hook);
// the browser engine is AGPL-3.0, see docs/HYPERSPACE.md.
package xyz.znix.xftl.hs.render

import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.NativeFonts

/**
 * The "New!" Hyperspace's CAchievement::OnRender hook prints on a custom achievement (quest, victory, victory type,
 * ship and other custom achievements) earned since the run began, when the caller asks for it (ShipUnlocks.cpp
 * 1523-1529; the hangar, the stats screen and the pause menu ask): text new_achievement in font 12, colour
 * (255, 255, 50), centred on the icon, 17 px down on a 32 px icon and 47 px on a 64 px one, after the icon and its lock
 * and before the pips and the outline. The hook draws in the icon's own frame (GL_Translate(pos)), so a line of odd
 * width rounds to the pixel left of the centre ([NativeFonts.centredStart] with the icon's x).
 */
object HsNewMark {
    private val COLOUR = Colour(255, 255, 50)

    fun draw(font: NativeFonts.NativeFont, text: String, x: Int, y: Int, size: Int) {
        font.printCenter(x + size / 2f, y + if (size == 32) 17f else 47f, text, COLOUR, x.toFloat())
    }
}
