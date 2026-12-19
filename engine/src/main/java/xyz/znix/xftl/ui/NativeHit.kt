package xyz.znix.xftl.ui

import xyz.znix.xftl.game.TouchMode

/**
 * The original's button hit test for the screens' own boxes (main menu, hangar, ship list, statistics, options and
 * confirmation buttons): GenericButton::MouseMove (1.6.14 0x58dd90) and EquipmentBox::MouseMove (0x53fa00) take a
 * point strictly inside the hit box (x < px < x + w, y < py < y + h), so neither the left column nor the top row
 * counts. The touch layout keeps its whole box.
 */
object NativeHit {
    fun inside(px: Int, py: Int, x: Int, y: Int, w: Int, h: Int): Boolean =
        insideX(px, x, w) && insideY(py, y, h)

    fun insideX(px: Int, x: Int, w: Int): Boolean = if (TouchMode.enabled) px in x until x + w else px > x && px < x + w

    fun insideY(py: Int, y: Int, h: Int): Boolean = if (TouchMode.enabled) py in y until y + h else py > y && py < y + h
}
