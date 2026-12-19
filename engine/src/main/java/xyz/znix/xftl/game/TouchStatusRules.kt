package xyz.znix.xftl.game

import kotlin.math.roundToInt

/**
 * The touch layout's top row and status bar rules that are not drawing as such: hit areas, text places, which art a
 * box shows and the small animations. TouchHud draws with them; they are kept apart so the checks can hold them.
 */
object TouchStatusRules {
    // ---- top row ---------------------------------------------------------------------------------------------------

    /** The store button's hit area left edge when the row reaches [x] after the ship button. */
    fun storeHitX(x: Float): Int = (x + 2).roundToInt()

    const val STORE_W = 87
    const val STORE_H = 65

    /** The store tab's art for a button whose hit area starts at [hitX] (its word 12 px further right). */
    fun storeTabX(hitX: Int): Int = hitX - 5

    /** Where the top row goes on after a store button whose hit area starts at [hitX]. */
    fun afterStore(hitX: Int): Float = hitX + 95f - 2

    // ---- status bar ------------------------------------------------------------------------------------------------

    /**
     * The evade or oxygen percentage's left edge: right-aligned on the box, the oxygen row's 5 px further right than the
     * evade row's, a leading 1 two pixels further right.
     */
    fun percentX(value: String, oxygen: Boolean): Int =
        (if (value.startsWith("1")) 335 else 333) + (if (oxygen) 5 else 0) - value.length * 6

    /** The super-shield and shield recharge box's top, and its bars' top. */
    const val ENERGY_BOX_Y = 55
    const val ENERGY_BAR_Y = 58

    /** Whether the energy box shows: with a shields system, or with super shield (Zoltan) and none. */
    fun energyBoxShown(hasShields: Boolean, superShield: Int): Boolean = hasShields || superShield > 0

    /**
     * The tooltip (its key less "tooltip_") a finger held at ([x], [y]) on the status bar, in the bar's own frame, shows.
     * The game asks the desktop status bar's hover boxes, first match first, whatever the touch layout draws there: the
     * hull 6..373 x 8..44; drone parts 261..319, missiles 191..252 and fuel 121..185 in the row 51..74; scrap 383..503
     * x 12..44; shields 7..127 x 51..75; evade 8..97 x 96..115; oxygen 8..97 x 118..137; the energy shield 30..127 x
     * 77..87 while the ship has shield layers ([shieldLayers]). The top half of the fuel, missiles and drone parts boxes
     * thus shows the hull's tooltip.
     */
    fun holdBox(x: Int, y: Int, shieldLayers: Int): String? = when {
        x in 6 until 374 && y in 8 until 45 -> "hull"
        x in 261 until 320 && y in 51 until 75 -> "droneCount"
        x in 191 until 253 && y in 51 until 75 -> "missileCount"
        x in 121 until 186 && y in 51 until 75 -> "fuelCount"
        x in 383 until 504 && y in 12 until 45 -> "scrapCount"
        x in 7 until 128 && y in 51 until 76 -> "shieldDisplay"
        x in 8 until 98 && y in 96 until 116 -> "evadeDisplay"
        x in 8 until 98 && y in 118 until 138 -> "oxygenDisplay"
        x in 30 until 128 && y in 77 until 88 && shieldLayers != 0 -> "energyShieldDisplay"
        else -> null
    }

    /** Where a change of fuel, missiles, drone parts and scrap is shown, each (x, y). */
    val RESOURCE_PLACES: List<IntArray> = listOf(intArrayOf(153, 81), intArrayOf(213, 81), intArrayOf(273, 81), intArrayOf(465, 70))

    /**
     * The shields box's art: [warningLit] the shields warning (shields fallen under a layer) is in its bright half,
     * [hacked] the system is hacked, [flashFirstHalf] the status flash is in its first half, [layers] the most layers the
     * shields give now.
     */
    fun shieldsArt(warningLit: Boolean, hacked: Boolean, flashFirstHalf: Boolean, layers: Int): String = when {
        warningLit -> "ipad/statusUI/top_shields4_red.png"
        hacked && flashFirstHalf -> "statusUI/top_shields4_purple.png"
        layers == 0 -> "ipad/statusUI/top_shields4_off.png"
        else -> "ipad/statusUI/top_shields4_on.png"
    }

    /** Whether a hacked system's purple overlay (and purple text) shows on the evade and oxygen box. */
    fun hackedPurple(hacked: Boolean, flashFirstHalf: Boolean): Boolean = hacked && flashFirstHalf

    /** Animation progress as the game keeps it: a running time against its length, or a loop. */
    class Tracker(private val length: Float, private val loop: Boolean) {
        var running = false
            private set
        var current = 0f
            private set
        var done = true
            private set

        fun start() {
            running = true
            current = 0f
            done = false
        }

        fun stop() {
            running = false
            current = 0f
        }

        fun update(dt: Float) {
            if (!running) return
            if (loop && current == length) current = 0f
            current += dt
            if (current > length) {
                if (!loop) done = true
                current = length
            }
        }

        /** How far it has got, 0 to 1; 0 while it does not run. */
        val progress: Float get() = if (running) (current / length).coerceAtLeast(0f) else 0f
    }

    /**
     * The status bar's flash: a refused purchase (not enough scrap) starts a 1.98 s spell and a 0.66 s flash that loops
     * from then on. The scrap box is red while the spell lasts and the flash is in its first half; the hacked overlays
     * show in the flash's first half, which is always before the first refusal.
     */
    class StatusFlash {
        private val spell = Tracker(1.98f, false)
        private val flash = Tracker(0.66f, true)

        fun refused() {
            flash.start()
            spell.start()
        }

        fun update(dt: Float) {
            flash.update(dt)
            spell.update(dt)
            if (spell.done) spell.stop()
        }

        val scrapRed: Boolean get() = spell.running && flash.progress <= 0.5f

        /** The hacked overlays' phase. */
        val firstHalf: Boolean get() = flash.progress <= 0.5f
    }

    // ---- FTL button ------------------------------------------------------------------------------------------------

    /**
     * The FTL button's text and light pulse: up and down between 0 and 0.75 s, turning on the step that passes an end
     * (the step itself is kept, so it can go a little past).
     */
    class Bounce {
        var t = 0f
            private set
        private var dir = 1f

        fun update(dt: Float) {
            t += dir * dt
            if (t > 0.75f) dir = -1f
            if (t < 0f) dir = 1f
        }
    }

    /** The blue of the CHARGING text's colour (235, 245, blue) at pulse [t]. */
    fun chargingBlue(t: Float): Float = (t / -0.75f + 1f) * 0.898f

    /** The blue of the READY text's colour at pulse [t]. */
    fun readyBlue(t: Float): Float = chargingBlue(t)

    /** The font of CHARGING and READY under the button, by the game's language. */
    fun ftlTextFont(language: String): Int = if (language == "ja") 51 else 61

    /** The alpha of the second, deeper red over an off light at pulse [t]. */
    fun offLightPulse(t: Float): Float = t / 0.75f

    /**
     * The tab with the pilot and engine lights under the FTL button: it comes out while either system cannot drive the
     * jump and goes back in when both can. [offset] is its distance up from fully out (-40 is all the way in).
     */
    class Pullout {
        var offset = 0f
            private set

        /** It moves 320 px a second. */
        fun update(dt: Float, out: Boolean) {
            offset = if (out) minOf(offset + 320f * dt, 0f) else maxOf(offset - 320f * dt, -40f)
        }

        val shown: Boolean get() = offset > -40f
    }

    // ---- pause banners ---------------------------------------------------------------------------------------------

    /** The left edge of a banner [w] wide, centred on the HUD block. */
    fun bannerX(w: Int): Float = (512 - (w shr 1)).toFloat()

    /** The top of a banner [h] high, centred on [cy]. */
    fun bannerY(cy: Int, h: Int): Float = (cy - (h shr 1)).toFloat()

    /**
     * How far the PAUSED banner moves down (up when negative): with the tutorial running, no event box open, and its
     * lesson after the star map's first step and before the inventory's ([step], [afterStep], [beforeStep] the steps'
     * places in the lesson).
     */
    fun pauseLift(tutorial: Boolean, eventOpen: Boolean, step: Int, afterStep: Int, beforeStep: Int): Int =
        if (tutorial && !eventOpen && step > afterStep && step < beforeStep) -63 else 0

    /** Whether the banners' pulse moves this frame: only while they show. */
    fun bannerPulseMoves(shown: Boolean): Boolean = shown
}
