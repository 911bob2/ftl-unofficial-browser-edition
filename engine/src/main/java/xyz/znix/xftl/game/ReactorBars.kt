package xyz.znix.xftl.game

import xyz.znix.xftl.Constants
import xyz.znix.xftl.Ship
import xyz.znix.xftl.rendering.Graphics
import kotlin.math.roundToInt

/**
 * The reactor column's bars the reactor cannot supply right now (an ion storm, a Hyperspace reactor status or script).
 *
 * SystemControl::RenderPowerBar (1.6.14 0x4c7530, 1.6.9 0x4bb6a0; Hyperspace's RenderReactorBar.cpp keeps it) draws every
 * bar from PowerManager::GetMaxPower() + the battery's bars up (GetMaxPower, 1.6.14 0x647830: min(cap, reactor - loss -
 * hacked)) with GetPowerBars' third ("damaged") primitive in (40, 210, 230): the empty bar's 1 px outline plus one line
 * from the bottom-left corner to the top-right one, column c lit at row round((1 - c / (w - 1)) * (h - 1))
 * (GetPowerBars, 1.6.14 0x4c67f0). The touch layout's column draws them the same way.
 */
object ReactorBars {
    /** Bars at this index or above are lost; [Ship.blockedReactorPower] is total - (GetMaxPower + battery). */
    fun lostFrom(ship: Ship, total: Int): Int = total - ship.blockedReactorPower

    /** One lost bar at [x], [y] (top-left), [w] x [h] (28 x 7 in the reactor column). */
    fun drawLost(g: Graphics, x: Int, y: Int, w: Int = 28, h: Int = 7) {
        g.colour = Constants.SYS_ENERGY_ION_STORM
        g.drawRect(x, y, w - 1, h - 1)
        for (c in 0 until w) {
            val row = ((1f - c.toFloat() / (w - 1)) * (h - 1)).roundToInt()
            g.fillRect(x + c, y + row, 1, 1)
        }
    }
}
