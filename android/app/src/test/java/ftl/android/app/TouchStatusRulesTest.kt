package ftl.android.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.game.TouchStatusRules

/**
 * The touch layout's top row and status bar rules (TouchStatusRules) against the touch game's own layout and
 * animations: the store button's hit area, the oxygen percentage's place, the energy box's place, where resource changes
 * show, which shields art shows, the scrap flash, the FTL button's pulse and pullout, the pause banners and what a finger
 * held on the status bar shows.
 */
class TouchStatusRulesTest {
    private val frame = 1f / 60f

    @Test
    fun storeButtonHitAreaAndTab() {
        // the ship button's step ends at 690: the store's hit area is 692..779 x 0..65, its tab art at 687
        assertEquals(692, TouchStatusRules.storeHitX(690f))
        assertEquals(87, TouchStatusRules.STORE_W)
        assertEquals(65, TouchStatusRules.STORE_H)
        assertEquals(687, TouchStatusRules.storeTabX(692))
        assertEquals(785f, TouchStatusRules.afterStore(692), 0f)
    }

    @Test
    fun oxygenPercentSitsFurtherRightThanEvade() {
        assertEquals(317, TouchStatusRules.percentX("100", oxygen = false))
        assertEquals(327, TouchStatusRules.percentX("9", oxygen = false))
        assertEquals(322, TouchStatusRules.percentX("100", oxygen = true))
        assertEquals(326, TouchStatusRules.percentX("84", oxygen = true))
    }

    @Test
    fun energyBoxPlace() {
        assertEquals(55, TouchStatusRules.ENERGY_BOX_Y)
        assertEquals(58, TouchStatusRules.ENERGY_BAR_Y)
        assertTrue(TouchStatusRules.energyBoxShown(hasShields = true, superShield = 0))
        assertTrue(TouchStatusRules.energyBoxShown(hasShields = false, superShield = 2))
        assertFalse(TouchStatusRules.energyBoxShown(hasShields = false, superShield = 0))
    }

    @Test
    fun resourceChangePlaces() {
        val want = listOf(intArrayOf(153, 81), intArrayOf(213, 81), intArrayOf(273, 81), intArrayOf(465, 70))
        assertEquals(want.size, TouchStatusRules.RESOURCE_PLACES.size)
        for ((i, p) in want.withIndex()) assertArrayEquals("place $i", p, TouchStatusRules.RESOURCE_PLACES[i])
    }

    private fun shields(lit: Boolean, hacked: Boolean, firstHalf: Boolean, layers: Int) =
        TouchStatusRules.shieldsArt(lit, hacked, firstHalf, layers).substringAfterLast('/')

    @Test
    fun shieldsArtFollowsTheWarningAndTheFlash() {
        // broken shields: red only while the warning is in its bright half, the plain art in the other half
        assertEquals("top_shields4_on.png", shields(false, false, true, 2))
        assertEquals("top_shields4_red.png", shields(true, false, true, 2))
        // the warning's red wins over the hacked purple
        assertEquals("top_shields4_red.png", shields(true, true, true, 2))
        // hacked: purple in the flash's first half, else the plain art
        assertEquals("top_shields4_purple.png", shields(false, true, true, 2))
        assertEquals("top_shields4_on.png", shields(false, true, false, 2))
        assertEquals("top_shields4_off.png", shields(false, true, false, 0))
        assertEquals("top_shields4_off.png", shields(false, false, true, 0))
    }

    @Test
    fun hackedEvadeAndOxygenPurple() {
        assertTrue(TouchStatusRules.hackedPurple(hacked = true, flashFirstHalf = true))
        assertFalse(TouchStatusRules.hackedPurple(hacked = true, flashFirstHalf = false))
        assertFalse(TouchStatusRules.hackedPurple(hacked = false, flashFirstHalf = true))
    }

    @Test
    fun scrapFlashAfterARefusedPurchase() {
        val flash = TouchStatusRules.StatusFlash()
        assertFalse(flash.scrapRed)
        // never started: the hacked overlays stay on
        assertTrue(flash.firstHalf)
        val red = ArrayList<Boolean>()
        val half = ArrayList<Boolean>()
        flash.refused()
        for (i in 1..200) {
            flash.update(frame)
            red += flash.scrapRed
            half += flash.firstHalf
        }
        // red through the first half of each 0.66 s flash, for 1.98 s
        assertTrue(red[0])
        assertTrue(red[18]) // 0.317 s
        assertFalse(red[19]) // 0.333 s
        assertFalse(red[39]) // the flash's end
        assertTrue(red[40]) // the next flash
        assertTrue(red[98]) // the third flash's first half
        assertFalse(red[99])
        // over after 1.98 s: the fourth flash's first half (from 2.0 s) stays plain
        assertTrue(red.drop(118).none { it })
        // the flash itself keeps going
        assertTrue(half.drop(118).any { it })
        assertTrue(half.drop(118).any { !it })
    }

    @Test
    fun ftlPulseTurnsWithoutReflecting() {
        val b = TouchStatusRules.Bounce()
        b.update(0.5f)
        assertEquals(0.5f, b.t, 1e-6f)
        b.update(0.5f)
        assertEquals(1.0f, b.t, 1e-6f)
        b.update(0.5f)
        assertEquals(0.5f, b.t, 1e-6f)
        b.update(1.0f)
        assertEquals(-0.5f, b.t, 1e-6f)
        b.update(0.25f)
        assertEquals(-0.25f, b.t, 1e-6f)
    }

    @Test
    fun ftlTexts() {
        assertEquals(0.898f, TouchStatusRules.chargingBlue(0f), 1e-6f)
        assertEquals(0f, TouchStatusRules.chargingBlue(0.75f), 1e-6f)
        // READY pulses as CHARGING does
        assertEquals(0.898f, TouchStatusRules.readyBlue(0f), 1e-6f)
        assertEquals(0.449f, TouchStatusRules.readyBlue(0.375f), 1e-6f)
        assertEquals(51, TouchStatusRules.ftlTextFont("ja"))
        assertEquals(61, TouchStatusRules.ftlTextFont("en"))
        assertEquals(61, TouchStatusRules.ftlTextFont("de"))
    }

    @Test
    fun offLightsPulse() {
        assertEquals(0f, TouchStatusRules.offLightPulse(0f), 1e-6f)
        assertEquals(0.5f, TouchStatusRules.offLightPulse(0.375f), 1e-6f)
        assertEquals(1f, TouchStatusRules.offLightPulse(0.75f), 1e-6f)
    }

    @Test
    fun pulloutSlides() {
        val p = TouchStatusRules.Pullout()
        // the game starts with it out
        assertEquals(0f, p.offset, 0f)
        p.update(frame, out = false)
        assertEquals(-320f / 60f, p.offset, 1e-4f)
        assertTrue(p.shown)
        repeat(7) { p.update(frame, out = false) }
        assertEquals(-40f, p.offset, 0f)
        assertFalse(p.shown)
        p.update(frame, out = true)
        assertEquals(-40f + 320f / 60f, p.offset, 1e-4f)
        repeat(10) { p.update(frame, out = true) }
        assertEquals(0f, p.offset, 0f)
    }

    @Test
    fun bannersCentreOnWholePixels() {
        assertEquals(360f, TouchStatusRules.bannerX(305), 0f)
        assertEquals(362f, TouchStatusRules.bannerX(300), 0f)
        assertEquals(563f, TouchStatusRules.bannerY(599, 73), 0f)
        assertEquals(500f, TouchStatusRules.bannerY(536, 72), 0f)
    }

    @Test
    fun pausedBannerRisesDuringTheCombatLessons() {
        assertEquals(-63, TouchStatusRules.pauseLift(tutorial = true, eventOpen = false, step = 5, afterStep = 3, beforeStep = 10))
        assertEquals(0, TouchStatusRules.pauseLift(tutorial = true, eventOpen = false, step = 3, afterStep = 3, beforeStep = 10))
        assertEquals(0, TouchStatusRules.pauseLift(tutorial = true, eventOpen = false, step = 10, afterStep = 3, beforeStep = 10))
        assertEquals(0, TouchStatusRules.pauseLift(tutorial = true, eventOpen = true, step = 5, afterStep = 3, beforeStep = 10))
        assertEquals(0, TouchStatusRules.pauseLift(tutorial = false, eventOpen = false, step = 5, afterStep = 3, beforeStep = 10))
    }

    @Test
    fun bannerPulseHoldsWhileHidden() {
        assertTrue(TouchStatusRules.bannerPulseMoves(shown = true))
        assertFalse(TouchStatusRules.bannerPulseMoves(shown = false))
    }

    @Test
    fun heldFingerAsksTheDesktopStatusBoxes() {
        // the hull's box spans the top half of the fuel, missiles and drone parts boxes
        assertEquals("hull", TouchStatusRules.holdBox(6, 8, 0))
        assertEquals("hull", TouchStatusRules.holdBox(373, 44, 0))
        assertEquals("hull", TouchStatusRules.holdBox(140, 30, 0))
        assertEquals(null, TouchStatusRules.holdBox(5, 20, 0))
        assertEquals(null, TouchStatusRules.holdBox(374, 20, 0))
        assertEquals(null, TouchStatusRules.holdBox(200, 7, 0))
        assertEquals(null, TouchStatusRules.holdBox(200, 45, 0))
        // the counters' row: drone parts, missiles, fuel
        assertEquals("droneCount", TouchStatusRules.holdBox(261, 51, 0))
        assertEquals("droneCount", TouchStatusRules.holdBox(319, 74, 0))
        assertEquals(null, TouchStatusRules.holdBox(320, 60, 0))
        assertEquals("missileCount", TouchStatusRules.holdBox(191, 60, 0))
        assertEquals("missileCount", TouchStatusRules.holdBox(252, 60, 0))
        assertEquals(null, TouchStatusRules.holdBox(255, 60, 0))
        assertEquals("fuelCount", TouchStatusRules.holdBox(121, 51, 0))
        assertEquals("fuelCount", TouchStatusRules.holdBox(185, 74, 0))
        assertEquals(null, TouchStatusRules.holdBox(187, 60, 0))
        assertEquals(null, TouchStatusRules.holdBox(150, 75, 0))
        // scrap
        assertEquals("scrapCount", TouchStatusRules.holdBox(383, 12, 0))
        assertEquals("scrapCount", TouchStatusRules.holdBox(503, 44, 0))
        assertEquals(null, TouchStatusRules.holdBox(504, 30, 0))
        assertEquals(null, TouchStatusRules.holdBox(450, 11, 0))
        // shields: fuel wins where they meet; one row lower than the counters
        assertEquals("shieldDisplay", TouchStatusRules.holdBox(7, 51, 0))
        assertEquals("shieldDisplay", TouchStatusRules.holdBox(120, 75, 0))
        assertEquals("fuelCount", TouchStatusRules.holdBox(125, 60, 0))
        assertEquals("shieldDisplay", TouchStatusRules.holdBox(125, 75, 0))
        assertEquals(null, TouchStatusRules.holdBox(6, 60, 0))
        // evade and oxygen under the bar
        assertEquals("evadeDisplay", TouchStatusRules.holdBox(8, 96, 0))
        assertEquals("evadeDisplay", TouchStatusRules.holdBox(97, 115, 0))
        assertEquals(null, TouchStatusRules.holdBox(50, 116, 0))
        assertEquals("oxygenDisplay", TouchStatusRules.holdBox(8, 118, 0))
        assertEquals("oxygenDisplay", TouchStatusRules.holdBox(97, 137, 0))
        assertEquals(null, TouchStatusRules.holdBox(98, 120, 0))
        assertEquals(null, TouchStatusRules.holdBox(50, 138, 0))
        // the energy shield only with shield layers
        assertEquals("energyShieldDisplay", TouchStatusRules.holdBox(30, 77, 1))
        assertEquals("energyShieldDisplay", TouchStatusRules.holdBox(127, 87, 2))
        assertEquals(null, TouchStatusRules.holdBox(60, 80, 0))
        assertEquals(null, TouchStatusRules.holdBox(29, 80, 1))
        assertEquals(null, TouchStatusRules.holdBox(60, 88, 1))
    }
}
