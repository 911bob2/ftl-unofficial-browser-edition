package xyz.znix.xftl.game

import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.NativeFonts

/**
 * CAchievement::OnRender (0x0042b7d0) of an achievement whose newAchievement flag is set ([SaveProfile.isNewAchievement]),
 * where the caller asks for the mark (the hangar's ShipBuilder::OnRender, the pause menu's MenuScreen::OnRender and the
 * statistics' ScoreKeeper::OnRender do; the achievement popup does not): text `new_achievement` in font 12, colour
 * (255, 255, 50) (0x913920), centred on the box 47 px below its top (17 for a 32 px icon), after the icon and its lock
 * and before the outline. It prints inside GL_Translate(pos), so the line's start rounds in the icon's own frame: a
 * 35 px "New!" starts 15 px into a 64 px icon and 2 px left of a 32 px one ([NativeFonts.centredStart]).
 */
object AchievementMarks {
    @JvmField
    val NEW_COLOUR = Colour(255, 255, 50)

    fun drawNew(font: NativeFonts.NativeFont, text: String, x: Int, y: Int, size: Int) {
        font.printCenter(x + size / 2f, y + if (size == 32) 17f else 47f, text, NEW_COLOUR, x.toFloat())
    }
}
