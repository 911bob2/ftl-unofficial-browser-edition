package ftl.browser

import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.crew.CrewBlueprint
import xyz.znix.xftl.crew.CrewCrystal
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.crew.LivingCrewInfo
import xyz.znix.xftl.game.HudLayout
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.TouchHud
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.game.TouchRouter
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.Weapons
import kotlin.math.abs

/**
 * The touch layout's drawing, on the touch layouts (4:3, 2000 x 900 Original, Wide,
 * Custom with the systems moved):
 *
 * - Info drawers: the tab stays beside the box and the panel slides out over it, cut flat on the tab's side, its text in
 *   font 12 at 10 (18 when mirrored) across; the shields box's tab sits 4 below its panel's middle (the mannable slack);
 *   a top weapon slot's panel drops so its top stays within the column.
 * - The super shield's bars at y 58 under the status bar's energy box.
 * - A hacked oxygen system's purple overlay and numbers on the evade and oxygen box.
 * - A weapon refused for want of missiles: the icon on its slot.
 * - Resource changes at the touch status bar's places.
 * - The FTL button's pullout slides out over 40 px at 320 px/s when the piloting is hacked.
 * - The weapons column: a dragged weapon takes only a filled slot's place; a finger that leaves a slot's box to the right,
 *   more across than up or down, slides that slot's drawer from where it left; a finger from AUTO FIRE that goes right
 *   past its drawer, level with it, slides that drawer and leaves AUTO FIRE as it was; a finger in the gap between AUTO
 *   FIRE and the weapons box keeps the box open.
 * - A hack the enemy's super shield refuses: the warning over the hacking box's button, 86 above the buttons' top and 28
 *   across, for 2.31 s.
 * - A top-row button keeps the finger that came down on it: slid off and back on, a lift there clicks it.
 * - A crew finger on a ship where none of the player's crew stands selects nothing, unless it came down on the crew
 *   list; one on the list then shows the other ship as it comes down.
 * - A finger that came down on the crew list shows the ship of the crew member it picks as it comes down; one that came
 *   down on a ship leaves the view where it is.
 * - The FTL button keeps a finger that comes down on it even when it cannot jump, and one on its pullout's lights; held
 *   there it says what stops the jump.
 * - In danger the SHIP button is off (a tap does nothing) and the store button is gone.
 * - The ship screen's equipment: a weapon tapped in cargo shows how to equip it in place of its tip; one fitted keeps it.
 * - The crystal's lockdown button (without Hyperspace): it looks pressed only while the finger is on it; a lift on it
 *   locks the room down wherever the finger came down, and a finger slid off it orders the crystal where it lifts; a
 *   lift on the crystal's room beside the button keeps the selection and shows no room; the button's edge pixels are
 *   outside it.
 * - The enemy's FTL warning on the target box: the short lines each centred at (70, 97) in the big box, the one-line
 *   text centred 22 above the small box.
 * - The sector map: a finger picks the nearest beacon within sqrt(1000) px among those of its own 110 px map cell, not
 *   one just over the cell's edge.
 * - The beacon map sits at (136, 87) of the HUD block and opens with the ship's own beacon picked; a picked beacon
 *   sets no tooltip; a neighbour's box has the Jump button (its label and 4 px a side, 36 high) 486 px down the map; a
 *   finger from the map lifted on that button jumps; the picked beacon's target box pulses (20 px out less
 *   (1 - cos) * 2.5 px over a one-second loop).
 * - The sector map: a finger on a next sector selects it and its box gets the Jump button 259 px below the sector art's
 *   top; a finger on a far sector clears the selection (no button, no tooltip); a finger from the map lifted on Jump
 *   goes. The target boxes pulse like the beacon map's: yellow on every next sector while none is picked, green on the
 *   picked sector, none on the other next sectors.
 * - The hangar: LIST fits its label (font 63) with 3 px a side, centred in the ship-select box, the right arrow 11 px past
 *   it; MAIN MENU fits its label with 5 px a side, its right edge at 1010; the equipment box's top at y 524; a crew
 *   member's details box at (25, 588); MAIN MENU's base picture 7 px out, its left half, the column there stretched over
 *   the width past 17, then the rest from that column; no frame around the type buttons.
 * - The ship list's tab frames: 13 px out from each tab, 59 high, the picture's left 21 columns, its column 21 stretched
 *   over the tab's width less 16, then its columns 22 to 43; the tabs' corners cut 4 px.
 * - The ship list in font 63, in every language of the game: the tabs as wide as the widest label and 6 px, 20 px
 *   apart; the title half its width left of the upper panel art's middle; Accept 132 wide or its label and 4 px a side,
 *   its right edge at 861, its base picture 23 px left and 7 px up, grown past 132 like MAIN MENU's; the English tab
 *   and Accept labels drawn as wide as font 63 prints them.
 * - The ship list: it opens with the hangar's ship picked; a finger picks the card it comes down or moves onto; the
 *   hangar keeps its ship until Accept, which is there only while the pick is unlocked; a type without the picked ship
 *   leaves nothing picked; a finger that comes down outside closes the list at once, the lower right counting as
 *   outside only while nothing is picked.
 * - The options' volume bars: a finger that came down on a choice or an empty place and slides onto a bar takes it (the
 *   knob centred under the finger, then following it) and taps no choice where it lifts; a finger on the knob leaves it
 *   in place until it moves.
 * - The credits' skip hint: full while a finger is down, fading by one a second of game time after it lifts; its text
 *   yellow (1, 1, 0).
 * - The statistics: from the menu they open on a ship's best with the menu behind at the focus tint and its Statistics
 *   button dark after the lift; the tab bar's pieces of score_upperbar and the tabs laid out from their labels; the
 *   pages' boxes; CLOSE's base picture at (846, 679) and its touch area strictly inside 168 x 76; the achievements'
 *   rows edged in (235, 245, 229); a finger shows the achievement it is on (strictly inside) in a box at (638, page
 *   top + 27) that stays after the lift; a ship's LIST 5 px after its left arrow (at 112 less half LIST less 37) and
 *   the shown layout's button taking no tap; from
 *   game over the statistics page, with the game over window drawn behind at the focus tint.
 * - The options opened from the menu: no menu button stays lit behind them.
 * - A finger held on the status bar shows what the desktop status bar's boxes there show: the hull's tooltip over the
 *   top half of the fuel, missiles and drone parts boxes and over the evade box, drone parts' over the left of the
 *   evade and oxygen box and nothing over its right, the energy shield's under the shields box, evade's under that.
 */
internal object GameplayParityR34TouchChecks {
    private val graphics: Graphics get() = BrowserEngine.diagnosticGraphics()
    private const val DT = 0.05f

    private class Layout(val name: String, val w: Int, val mode: HudLayout.Mode = HudLayout.Mode.ORIGINAL,
                         val places: Map<HudLayout.Group, HudLayout.Place> = emptyMap())

    private val systemsMoved = mapOf(HudLayout.Group.SYSTEMS to HudLayout.Place(0.5f, 1f, 0, 0))

    private val layouts = listOf(
        Layout("touch 4:3", TouchMode.canvasWidthFor(2048, 1536)),
        Layout("touch 2000x900", TouchMode.canvasWidthFor(2000, 900)),
        Layout("touch 2000x900 wide", TouchMode.canvasWidthFor(2000, 900), HudLayout.Mode.WIDE),
        Layout("touch 2000x900 custom, systems moved", TouchMode.canvasWidthFor(2000, 900), HudLayout.Mode.CUSTOM, systemsMoved),
    )

    private val cases: List<Pair<String, (MainGame, GameContainer, Layout) -> String>> = listOf(
        "drawers" to ::drawers,
        "super shield bars" to ::superBars,
        "hacked oxygen" to ::hackedOxygen,
        "refused weapon" to ::refusedWeapon,
        "resource changes" to ::resourcePlaces,
        "FTL pullout" to ::pullout,
        "slot reorder" to ::slotReorder,
        "slot drawer handover" to ::slotHandover,
        "AUTO FIRE drawer handover" to ::autofireHandover,
        "AUTO FIRE gap" to ::autofireGap,
        "super shield refusal" to ::shieldRefusal,
        "button slid off and back" to ::buttonBack,
        "crew finger on a ship without the player's crew" to ::crewNoneAboard,
        "crew list finger shows the crew's ship" to ::crewListFocus,
        "FTL button finger and pullout lights" to ::jumpFinger,
        "top row in danger" to ::topRowDanger,
        "cargo item tip" to ::cargoTip,
        "crystal button look" to ::crystalLook,
        "crystal button lift after a slide" to ::crystalSlideOn,
        "crystal's room keeps the selection" to ::crystalRoom,
        "crystal button edge" to ::crystalEdge,
        "enemy FTL warning" to ::escapeWarning,
        "map pick within the finger's cell" to ::mapCell,
        "beacon map place and box" to ::mapBox,
        "sector map pick and box" to ::sectorBox,
        "hangar ship box and main menu" to ::hangarBox,
        "ship list tab frames" to ::shipListTabs,
        "ship list title, tabs and Accept in font 63" to ::shipListFont,
        "ship list pick, Accept and a finger outside" to ::shipListPick,
        "options volume bar takes a finger slid onto it" to ::optionsBarSlideOn,
        "credits skip hint" to ::creditsHint,
        "statistics from the menu" to ::statsFromMenu,
        "statistics tabs, pages and close" to ::statsLayout,
        "statistics achievement box and ship controls" to ::statsAchievementBox,
        "statistics from game over" to ::statsFromGameOver,
        "options from the menu" to ::optionsFromMenu,
        "status bar held" to ::statusHold,
    )

    fun run(main: MainGame, container: GameContainer): String {
        val results = ArrayList<String>()
        val failures = ArrayList<String>()
        guarded {
            for (layout in layouts) for ((name, case) in cases) {
                try {
                    configure(layout)
                    results += "${layout.name} $name: " + case(main, container, layout)
                } catch (e: Throwable) {
                    failures += "${layout.name} $name: " + (e.message ?: e::class.simpleName)
                }
            }
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "r34-touch ok: " + results.joinToString("; ")
    }

    private fun guarded(body: () -> Unit) {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val touchWas = TouchMode.enabled
        val canvasWas = TouchMode.canvasW
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        try {
            body()
        } finally {
            BrowserEngine.diagnosticFrameW = 0
            BrowserEngine.diagnosticFrameH = 0
            HudLayout.reset()
            TouchMode.enabled = touchWas
            TouchMode.canvasW = canvasWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserCanvasShot.size(shotWas[0], shotWas[1])
            BrowserEngine.resetInput()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
    }

    private fun configure(layout: Layout) {
        TouchMode.enabled = true
        HudLayout.reset()
        TouchMode.canvasW = layout.w
        BrowserEngine.diagnosticFrameW = layout.w
        BrowserEngine.diagnosticFrameH = 768
        BrowserCanvasShot.size(layout.w, 768)
        HudLayout.configure(layout.mode.key, HudLayout.serialize(layout.places))
    }

    private class Game(val main: MainGame, val container: GameContainer, val state: InGameState, val hud: TouchHud) {
        /** A paused frame; [dt] moves the touch layout's own animations. */
        fun frame(dt: Float = 0f) {
            if (!state.isPaused) state.toggleQuickPause()
            main.update(container, dt)
            main.render(container, graphics)
            main.update(container, 0f)
            main.render(container, graphics)
        }

        fun touch(action: Int, x: Int, y: Int, t: Long) {
            TouchRouter.route(hud, null, action, 0, x, y, t, TouchRouter.Mouse { _, _, _, _ -> })
            var n = 0
            while (TouchRouter.afterStep() && n++ < 4) Unit
        }

        fun tap(x: Int, y: Int, t: Long) {
            val mouse = TouchRouter.Mouse { _, _, _, _ -> }
            TouchRouter.route(hud, null, TouchRouter.DOWN, 0, x, y, t, mouse)
            TouchRouter.route(hud, null, TouchRouter.UP, 0, x, y, t + 80, mouse)
            var n = 0
            while (TouchRouter.afterStep() && n++ < 4) Unit
        }
    }

    private fun start(main: MainGame, container: GameContainer): Game {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val hud = state.shipUI.touch ?: error("no touch HUD")
        return Game(main, container, state, hud).also { it.frame() }
    }

    private fun rgb(b: ByteArray, i: Int) = intArrayOf(b[i].toInt() and 255, b[i + 1].toInt() and 255, b[i + 2].toInt() and 255)

    private fun pixel(x: Int, y: Int): IntArray = rgb(BrowserPixels.read(x, y, 1, 1), 0)

    private fun white(p: IntArray) = p.all { it >= 200 }

    /** The changed pixels' bounding box (x0, y0, x1, y1) between two reads of the region at ([x], [y]), [w] x [h]. */
    private fun changed(a: ByteArray, b: ByteArray, x: Int, y: Int, w: Int, h: Int): IntArray? {
        var box: IntArray? = null
        for (j in 0 until h) for (i in 0 until w) {
            val k = (j * w + i) * 4
            val d = (0 until 3).maxOf { abs((a[k + it].toInt() and 255) - (b[k + it].toInt() and 255)) }
            if (d < 48) continue
            val px = x + i
            val py = y + j
            box = box?.let { intArrayOf(minOf(it[0], px), minOf(it[1], py), maxOf(it[2], px), maxOf(it[3], py)) } ?: intArrayOf(px, py, px, py)
        }
        return box
    }

    /** The leftmost white text pixel in the band [y0], [y1) between [x0] and [x1], or null. */
    private fun textLeft(x0: Int, x1: Int, y0: Int, y1: Int): Int? {
        val w = x1 - x0
        val h = y1 - y0
        val b = BrowserPixels.read(x0, y0, w, h)
        var left: Int? = null
        for (j in 0 until h) for (i in 0 until w) {
            if (white(rgb(b, (j * w + i) * 4)) && (left == null || x0 + i < left)) left = x0 + i
        }
        return left
    }

    // ---- info drawers -----------------------------------------------------------------------------------------------

    private fun drawers(main: MainGame, container: GameContainer, layout: Layout): String {
        val g = start(main, container)
        val ship = g.state.player
        val out = ArrayList<String>()

        fun openBox(sys: xyz.znix.xftl.AbstractSystem, t: Long) {
            val p = g.hud.diagnosticBoxPoint(sys) ?: error("no ${sys.codename} box")
            // A finger on another box first shuts the open one.
            for (n in 0 until 2) {
                if (g.hud.diagnosticOpenSystem === sys) break
                g.tap(p.x, p.y, t + n * 100_000L)
                g.frame()
            }
            check(g.hud.diagnosticOpenSystem === sys) { "a finger on the ${sys.codename} box opens ${g.hud.diagnosticOpenSystem?.codename}" }
        }

        fun openDrawer(index: Int, t: Long): IntArray {
            val d = g.hud.diagnosticDrawers()[index]
            val mirrored = d[6] == 1
            g.tap(if (mirrored) d[0] - 5 else d[0] + 5, d[2], t)
            repeat(6) { g.frame(DT) }
            val o = g.hud.diagnosticDrawers()[index]
            check(o[3] == o[4]) { "a tap on the tab leaves the drawer ${o[3]} of ${o[4]} out" }
            return o
        }

        // The shields box: a mannable main system without a cooldown bar.
        val shields = ship.shields ?: error("no shields")
        openBox(shields, 20_000_000L)
        val closed = g.hud.diagnosticDrawers()[0]
        check(closed[2] - closed[1] == 4) {
            "shields drawer: tab middle ${closed[2]}, panel middle ${closed[1]}: the tab sits 4 lower (the panel without the mannable slack)"
        }
        val beyond = BrowserPixels.read(closed[0] + closed[4] + 8, closed[2] - 6, 8, 12)
        val d = openDrawer(0, 20_200_000L)
        val (x, y) = d
        val w = d[4]
        val h = d[5]
        check(h == d[7] * d[8] + 24) { "shields drawer: panel $h high for ${d[7]} lines of ${d[8]}: the text's height and 24" }
        val top = y - h / 2
        check(white(pixel(x + 1, top + 1))) { "shields drawer: the panel's top line does not run to the tab's side at (${x + 1}, ${top + 1}): ${pixel(x + 1, top + 1).toList()}" }
        val after = BrowserPixels.read(closed[0] + closed[4] + 8, closed[2] - 6, 8, 12)
        check(changed(beyond, after, 0, 0, 8, 12) == null) { "shields drawer: something was drawn right of the open panel at the tab's height: the tab stays beside the box" }
        val left = textLeft(x + 4, x + 40, top + 12, top + 30) ?: error("shields drawer: no text on the open panel")
        check(left in x + 9..x + 12) { "shields drawer: the text starts at x $left, the panel's left at $x: the text is 10 across" }
        out += "shields tab +4, text at ${left - x}"

        // A subsystem: the drawer opens to the left, cut flat on its right.
        val sub = ship.piloting ?: ship.sensors ?: error("no subsystem")
        openBox(sub, 20_400_000L)
        val m = openDrawer(0, 20_600_000L)
        check(m[6] == 1) { "the ${sub.codename} drawer is not mirrored" }
        val mTop = m[1] - m[5] / 2
        check(white(pixel(m[0] - 2, mTop + 1))) { "${sub.codename} drawer: the panel's top line does not run to the tab's side at (${m[0] - 2}, ${mTop + 1})" }
        val mLeft = textLeft(m[0] - m[4] + 12, m[0] - m[4] + 40, mTop + 12, mTop + 30) ?: error("${sub.codename} drawer: no text")
        check(mLeft in m[0] - m[4] + 17..m[0] - m[4] + 20) { "${sub.codename} drawer: the text starts at x $mLeft, the panel's left at ${m[0] - m[4]}: the text is 18 across" }
        out += "${sub.codename} text at ${mLeft - (m[0] - m[4])}"

        // The weapons column: the Artemis moved to the top slot; its panel's top stays within the column.
        val weapons = ship.weapons ?: error("no weapons")
        val slots = ship.weaponSlots ?: 0
        val from = ship.hardpoints.indexOfFirst { it.weapon != null && (it.weapon?.type?.missilesUsed ?: 0) > 0 }
        if (from >= 0 && slots >= 2 && from != slots - 1) check(weapons.swapSlots(from, slots - 1)) { "the missile weapon would not move to the top slot" }
        openBox(weapons, 20_800_000L)
        val all = g.hud.diagnosticDrawers()
        val topSlot = all.lastOrNull() ?: error("no slot drawers")
        val drop = maxOf(0, topSlot[5] / 2 - 38)
        check(drop > 0) { "the top slot's text is ${topSlot[5]} high: too short for this case" }
        check(topSlot[1] - topSlot[2] == drop) {
            "top slot's drawer: panel middle ${topSlot[1]}, tab middle ${topSlot[2]}, ${topSlot[5]} high: the panel drops $drop so its top stays within the column"
        }
        out += "top slot drop $drop"
        return out.joinToString(", ")
    }

    // ---- status bar -------------------------------------------------------------------------------------------------

    private fun statusX() = TouchMode.hudX + HudLayout.dx(HudLayout.Group.STATUS)
    private fun statusY() = HudLayout.dy(HudLayout.Group.STATUS)

    private fun superBars(main: MainGame, container: GameContainer, layout: Layout): String {
        val g = start(main, container)
        val ship = g.state.player
        val x0 = statusX()
        val y0 = statusY() + 50
        ship.nativeSetSuperShield(0)
        g.frame()
        val before = BrowserPixels.read(x0, y0, 160, 24)
        ship.nativeSetSuperShield(2)
        g.frame()
        val box = changed(before, BrowserPixels.read(x0, y0, 160, 24), x0, y0, 160, 24) ?: error("no super shield bars drawn under the status bar")
        ship.nativeSetSuperShield(0)
        check(box[1] - statusY() == 58) { "the super shield's bars start at y ${box[1] - statusY()} of the status bar: the touch game draws them at 58" }
        return "bars at y 58"
    }

    private fun hackedOxygen(main: MainGame, container: GameContainer, layout: Layout): String {
        val g = start(main, container)
        val oxygen = g.state.player.oxygen ?: error("no oxygen")
        val x0 = statusX() + 270
        val y0 = statusY() + 15
        val w = 100
        val h = 55
        oxygen.hsHackLevel = 0
        g.frame()
        val before = BrowserPixels.read(x0, y0, w, h)
        oxygen.hsHackLevel = 2
        var purple = 0
        var box: IntArray? = null
        for (attempt in 0 until 2) {
            g.frame(if (attempt == 0) 0f else 0.33f)
            val now = BrowserPixels.read(x0, y0, w, h)
            box = changed(before, now, x0, y0, w, h)
            purple = (0 until w * h).count { val p = rgb(now, it * 4); p[0] in 170..235 && p[1] in 30..110 && p[2] >= 215 }
            if (purple >= 8) break
        }
        oxygen.hsHackLevel = 0
        check(box != null && purple >= 8) { "a hacked oxygen system changes nothing purple on the evade and oxygen box (changed $box, purple $purple)" }
        check(box!![0] >= x0 + 10 && box[1] - statusY() in 20..50) { "the hacked overlay starts at (${box[0] - statusX()}, ${box[1] - statusY()}) of the status bar: the art is at (280, 20)" }
        return "overlay from (${box[0] - statusX()}, ${box[1] - statusY()}), $purple purple"
    }

    private fun resourcePlaces(main: MainGame, container: GameContainer, layout: Layout): String {
        val g = start(main, container)
        val ship = g.state.player
        ship.fuelCount += 2
        g.main.render(g.container, graphics)
        val places = g.state.shipUI.touchResourceMessagePlaces
        ship.fuelCount -= 2
        val fuel = places.lastOrNull() ?: error("a fuel change shows nothing")
        check(fuel[1] == 81f && fuel[0] in 143f..163f) { "a fuel change shows at (${fuel[0]}, ${fuel[1]}): the touch game's place is (153, 81), 10 either way across" }
        return "fuel at (${fuel[0]}, ${fuel[1]})"
    }

    // ---- weapons column ---------------------------------------------------------------------------------------------

    private fun refusedWeapon(main: MainGame, container: GameContainer, layout: Layout): String {
        val g = start(main, container)
        val ship = g.state.player
        val weapons = ship.weapons ?: error("no weapons")
        val slot = ship.hardpoints.indexOfFirst { (it.weapon?.type?.missilesUsed ?: 0) > 0 }
        check(slot >= 0) { "no missile weapon on this ship" }
        g.state.shipUI.touchSlotPower(weapons, slot, false)
        ship.missilesCount = 0
        val p = g.hud.diagnosticBoxPoint(weapons) ?: error("no weapons box")
        g.tap(p.x, p.y, 30_000_000L)
        g.frame()
        check(g.hud.diagnosticOpenSystem === weapons) { "a finger on the weapons box does not open it" }
        val at = g.hud.diagnosticSlotPoint(slot) ?: error("no slot $slot")
        val before = BrowserPixels.read(at.x - 40, at.y - 40, 80, 80)
        g.tap(at.x, at.y, 30_200_000L)
        g.frame()
        val icon = g.hud.diagnosticRefusedIcon ?: error("a weapon refused for want of missiles shows no icon on its slot")
        val box = changed(before, BrowserPixels.read(at.x - 40, at.y - 40, 80, 80), at.x - 40, at.y - 40, 80, 80)
        check(box != null && box[0] <= icon[0] + 32 && box[2] >= icon[0] && box[1] <= icon[1] + 32 && box[3] >= icon[1]) {
            "the refused weapon's icon place (${icon[0]}, ${icon[1]}) shows no change on the slot (changed $box)"
        }
        return "icon at (${icon[0]}, ${icon[1]})"
    }

    // ---- FTL button -------------------------------------------------------------------------------------------------

    private fun pullout(main: MainGame, container: GameContainer, layout: Layout): String {
        val g = start(main, container)
        val piloting = g.state.player.piloting ?: error("no piloting")
        piloting.hsHackLevel = 0
        repeat(4) { g.frame(DT) }
        val x0 = statusX() + 500
        val y0 = statusY() + 40
        val before = BrowserPixels.read(x0, y0, 120, 100)
        piloting.hsHackLevel = 2
        g.frame(DT)
        val part = changed(before, BrowserPixels.read(x0, y0, 120, 100), x0, y0, 120, 100)
        repeat(4) { g.frame(DT) }
        val full = changed(before, BrowserPixels.read(x0, y0, 120, 100), x0, y0, 120, 100)
        piloting.hsHackLevel = 0
        repeat(4) { g.frame(DT) }
        check(full != null) { "hacked piloting brings out no pullout under the FTL button" }
        // The pullout's last row is part see-through: whether it differs enough from what lies under it depends on
        // the background there, so either end may read a pixel short.
        check(part != null && abs(full[3] - part[3] - 24) <= 1) {
            "a frame of ${DT}s into the slide the pullout's bottom is at ${part?.get(3)?.minus(statusY())}, all the way out at ${full[3] - statusY()}: it slides 320 px/s"
        }
        return "pullout to ${full[3] - statusY()}, ${full[3] - part[3]} short after one frame"
    }

    // ---- weapons column: reorder and drawer hand-over ---------------------------------------------------------------

    private fun openWeapons(g: Game, t: Long): Weapons {
        val weapons = g.state.player.weapons ?: error("no weapons")
        val p = g.hud.diagnosticBoxPoint(weapons) ?: error("no weapons box")
        g.tap(p.x, p.y, t)
        g.frame()
        check(g.hud.diagnosticOpenSystem === weapons) { "a finger on the weapons box does not open it" }
        return weapons
    }

    private fun slotReorder(main: MainGame, container: GameContainer, layout: Layout): String {
        val g = start(main, container)
        val ship = g.state.player
        openWeapons(g, 40_000_000L)
        val hp = ship.hardpoints
        val slots = minOf(ship.weaponSlots ?: 0, hp.size)
        fun drag(from: Int, t: Long) {
            val a = g.hud.diagnosticSlotPoint(from) ?: error("no slot $from")
            g.touch(TouchRouter.DOWN, a.x, a.y, t)
            for ((k, dy) in listOf(-25, -60, -88).withIndex()) g.touch(TouchRouter.MOVE, a.x, a.y + dy, t + 20L * (k + 1))
            g.touch(TouchRouter.UP, a.x, a.y - 88, t + 100)
            g.frame()
        }
        // A filled slot below an empty one: the drag moves nothing.
        val toEmpty = (0 until slots - 1).firstOrNull { hp[it].weapon != null && hp[it + 1].weapon == null } ?: error("no filled slot under an empty one")
        val kept = hp[toEmpty].weapon
        drag(toEmpty, 40_200_000L)
        check(hp[toEmpty].weapon === kept && hp[toEmpty + 1].weapon == null) {
            "a weapon dragged from slot $toEmpty onto the empty slot ${toEmpty + 1} moved there: only a filled slot takes its place"
        }
        // Two filled slots: they swap.
        val pair = (0 until slots - 1).firstOrNull { hp[it].weapon != null && hp[it + 1].weapon != null } ?: error("no two filled slots")
        val a = hp[pair].weapon
        val b = hp[pair + 1].weapon
        drag(pair, 40_400_000L)
        check(hp[pair].weapon === b && hp[pair + 1].weapon === a) { "a weapon dragged from slot $pair onto the filled slot ${pair + 1} did not swap with it" }
        return "empty slot $toEmpty+1 refused, $pair and ${pair + 1} swapped"
    }

    private fun slotHandover(main: MainGame, container: GameContainer, layout: Layout): String {
        val g = start(main, container)
        val ship = g.state.player
        openWeapons(g, 50_000_000L)
        val slot = ship.hardpoints.indexOfFirst { it.weapon != null }
        val a = g.hud.diagnosticSlotPoint(slot) ?: error("no slot $slot")
        // The drawers: the box's, AUTO FIRE's, then the filled slots'.
        val index = 2 + (0 until slot).count { ship.hardpoints[it].weapon != null }
        // Down near the box's bottom, out through its bottom 10 across and 7 down, then 60 further right.
        g.touch(TouchRouter.DOWN, a.x - 4, a.y + 32, 50_200_000L)
        g.touch(TouchRouter.MOVE, a.x + 6, a.y + 39, 50_200_020L)
        g.touch(TouchRouter.MOVE, a.x + 66, a.y + 42, 50_200_040L)
        val d = g.hud.diagnosticDrawers().getOrNull(index) ?: error("no drawer for slot $slot")
        g.touch(TouchRouter.UP, a.x + 66, a.y + 42, 50_200_060L)
        check(d[3] == minOf(60, d[4])) {
            "slot $slot's drawer is ${d[3]} out after the finger left the box's bottom 10 across and went 60 further: it follows from where the finger left"
        }
        return "slot $slot drawer ${d[3]} out"
    }

    private fun autofireHandover(main: MainGame, container: GameContainer, layout: Layout): String {
        val g = start(main, container)
        val weapons = openWeapons(g, 60_000_000L)
        val was = weapons.autofire
        val p = g.hud.diagnosticAutofirePoints() ?: error("no AUTO FIRE on the open column")
        val auto = g.hud.diagnosticDrawers().getOrNull(1) ?: error("no AUTO FIRE drawer")
        val over = auto[0] + 20
        g.touch(TouchRouter.DOWN, p[0], p[1], 60_200_000L)
        g.touch(TouchRouter.MOVE, over, p[1] + 2, 60_200_020L)
        g.touch(TouchRouter.MOVE, over + 50, p[1] + 2, 60_200_040L)
        val d = g.hud.diagnosticDrawers()[1]
        g.touch(TouchRouter.UP, over + 50, p[1] + 2, 60_200_060L)
        g.frame()
        check(weapons.autofire == was) { "a finger from AUTO FIRE that slid right past its drawer turned AUTO FIRE ${if (weapons.autofire) "on" else "off"}" }
        check(d[3] == minOf(50, d[4])) {
            "AUTO FIRE's drawer is ${d[3]} out after a finger from the button went right past it, then 50 further: the drag is the drawer's from there"
        }
        return "AUTO FIRE drawer ${d[3]} out"
    }

    private fun autofireGap(main: MainGame, container: GameContainer, layout: Layout): String {
        val g = start(main, container)
        val weapons = openWeapons(g, 70_000_000L)
        val p = g.hud.diagnosticAutofirePoints() ?: error("no AUTO FIRE on the open column")
        g.tap(p[2], p[3], 70_200_000L)
        g.frame()
        check(g.hud.diagnosticOpenSystem === weapons) { "a tap at (${p[2]}, ${p[3]}), between AUTO FIRE and the weapons box, shut the weapons column" }
        return "gap at y ${p[3]} keeps the column"
    }

    private fun shieldRefusal(main: MainGame, container: GameContainer, layout: Layout): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val ship = state.player
        if (ship.hacking == null) ship.systemSlots.firstOrNull { it.system.type == "hacking" }?.let { it.room.setSystem(it) }
        val hacking = ship.hacking ?: error("no hacking room on this ship")
        ship.purchasedReactorPower = 12
        hacking.energyLevels = 2
        ship.updateAvailablePower()
        repeat(2) { hacking.increasePower(); ship.updateAvailablePower() }
        ship.dronesCount = 3
        BrowserHudLayoutDiagnostics.spawnEnemy(state)
        val enemy = state.enemy ?: error("no enemy")
        enemy.nativeSetSuperShield(5)
        state.shipUI.updateButtons()
        val g = Game(main, container, state, state.shipUI.touch ?: error("no touch HUD")).also { it.frame() }
        val p = g.hud.diagnosticBoxPoint(hacking) ?: error("no hacking box")
        g.tap(p.x, p.y, 80_000_000L)
        g.frame()
        check(g.hud.diagnosticOpenSystem === hacking) { "a finger on the hacking box does not open it" }
        val b = g.hud.diagnosticPanelButtonPoint() ?: error("no button on the hacking box")
        val x0 = b.x - 120
        val y0 = b.y - 28 - 120
        val before = BrowserPixels.read(x0, y0, 240, 110)
        g.tap(b.x, b.y, 80_200_000L)
        g.frame()
        val w = g.hud.diagnosticShieldWarning(hacking) ?: error("a hack the super shield refuses shows no warning on the touch HUD")
        val box = changed(before, BrowserPixels.read(x0, y0, 240, 110), x0, y0, 240, 110)
        enemy.nativeSetSuperShield(0)
        check(w[0] == b.x && w[1] == b.y - 28 - 86) { "the refusal is placed at (${w[0]}, ${w[1]}), the button's frame at (${b.x - 28}, ${b.y - 28}): it goes 28 across and 86 up" }
        check(w[2] in 2000..2310) { "the refusal runs ${w[2]} ms: the touch game's runs 2.31 s" }
        check(box != null && box[0] <= w[0] && box[2] >= w[0] && box[1] >= w[1] - 4 && box[1] <= w[1] + 12) {
            "the refusal drawn at $box (changed), its place (${w[0]}, ${w[1]}): centred there, its top there"
        }
        return "refusal at (${w[0] - (b.x - 28)}, ${w[1] - (b.y - 28)}) from the button, ${w[2]} ms"
    }

    private fun buttonBack(main: MainGame, container: GameContainer, layout: Layout): String {
        val g = start(main, container)
        val ship = g.hud.diagnosticButtons().firstOrNull { it.first == "status:ship" }?.second ?: error("no SHIP button")
        val x = ship[0] + ship[2] / 2
        val y = ship[1] + ship[3] / 2
        val away = intArrayOf(TouchMode.hudX + 800, 380)
        g.touch(TouchRouter.DOWN, x, y, 90_000_000L)
        g.touch(TouchRouter.MOVE, away[0], away[1], 90_000_040L)
        g.touch(TouchRouter.MOVE, x + 3, y + 2, 90_000_080L)
        g.touch(TouchRouter.UP, x + 3, y + 2, 90_000_120L)
        g.frame()
        val open = g.state.shipUI.isWindowOpen
        check(open) { "a finger that came down on SHIP, went to (${away[0]}, ${away[1]}) and back and lifted there opened nothing: the button keeps its finger" }
        return "SHIP opened"
    }

    // ---- crew control -------------------------------------------------------------------------------------------------

    /** [crew] stands in [room], on the other ship, at once (as after a teleport). */
    private fun board(state: InGameState, crew: LivingCrew, room: Room) {
        crew.removeFromShip()
        room.ship.crew.add(crew)
        crew.jumpTo(room, ConstPoint(0, 0))
        state.updatePlayerCrew()
    }

    /** The focus after its slide has had time to finish: 1 the player's ship, 0 the enemy's. */
    private fun settledFocus(g: Game): Float {
        g.frame(0.2f)
        return g.hud.focusAmount
    }

    private fun enemyGame(main: MainGame, container: GameContainer): Game {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        BrowserHudLayoutDiagnostics.spawnEnemy(state)
        return Game(main, container, state, state.shipUI.touch ?: error("no touch HUD")).also { it.frame() }
    }

    private fun slide(g: Game, from: xyz.znix.xftl.math.IPoint, to: xyz.znix.xftl.math.IPoint, t: Long) {
        g.touch(TouchRouter.DOWN, from.x, from.y, t)
        g.touch(TouchRouter.MOVE, to.x, to.y, t + 40)
        g.touch(TouchRouter.UP, to.x, to.y, t + 80)
        g.frame()
    }

    private fun crewNoneAboard(main: MainGame, container: GameContainer, layout: Layout): String {
        val g = enemyGame(main, container)
        val ui = g.state.shipUI
        val enemy = g.state.enemy ?: error("no enemy")
        val box0 = g.hud.diagnosticCrewBoxPoint(0) ?: error("no crew box")
        g.hud.diagnosticFocus(false)
        g.frame()
        val e = ui.touchRoomCentre(enemy.rooms.first())
        slide(g, e, box0, 96_000_000L)
        check(ui.touchSelected.isEmpty()) {
            "a finger that came down on the enemy's ship at (${e.x}, ${e.y}), none of the player's crew aboard, and lifted on the first crew box selected ${ui.touchSelected.size}: it selects nothing"
        }
        val crew = g.state.player.crew.filterIsInstance<LivingCrew>().filter { it.mode == AbstractCrew.SlotType.CREW }
        for ((i, c) in crew.withIndex()) board(g.state, c, enemy.rooms[i % enemy.rooms.size])
        g.hud.diagnosticFocus(true)
        g.frame()
        val far = g.state.player.rooms.maxByOrNull { it.x + it.width } ?: error("no rooms")
        val p = ui.touchRoomCentre(far)
        check(p.x - box0.x > 43 + 40 + 20) { "the player's room at (${p.x}, ${p.y}) is within 40 of the crew list" }
        slide(g, p, box0, 96_200_000L)
        check(ui.touchSelected.isEmpty()) {
            "a finger that came down on the player's ship at (${p.x}, ${p.y}), all its crew on the enemy's ship, and lifted on the first crew box selected ${ui.touchSelected.size}: it selects nothing"
        }
        g.touch(TouchRouter.DOWN, box0.x, box0.y, 96_400_000L)
        val held = settledFocus(g)
        g.touch(TouchRouter.UP, box0.x, box0.y, 96_400_080L)
        g.frame()
        check(held == 0f) { "a finger held on the first crew box, all the crew on the enemy's ship, left the focus at $held: the enemy's ship comes into view as it comes down" }
        check(ui.touchSelected.size == 1) { "a tap on the first crew box selected ${ui.touchSelected.size}" }
        return "${crew.size} aboard the enemy: nothing from either ship, the list shows the enemy's ship"
    }

    private fun crewListFocus(main: MainGame, container: GameContainer, layout: Layout): String {
        val g = enemyGame(main, container)
        val ui = g.state.shipUI
        val enemy = g.state.enemy ?: error("no enemy")
        val crew = g.state.player.crew.filterIsInstance<LivingCrew>().filter { it.mode == AbstractCrew.SlotType.CREW }
        check(crew.size >= 2) { "the ship has ${crew.size} crew" }
        val away = crew.last()
        board(g.state, away, enemy.rooms.first())
        g.hud.diagnosticFocus(true)
        g.frame()
        val i = ui.touchBoxCrew.indexOf(away)
        val box = g.hud.diagnosticCrewBoxPoint(i) ?: error("no crew box for the boarder")
        g.touch(TouchRouter.DOWN, box.x, box.y, 97_000_000L)
        val held = settledFocus(g)
        g.touch(TouchRouter.UP, box.x, box.y, 97_000_080L)
        g.frame()
        check(held == 0f) { "a finger held on crew box $i, its crew member on the enemy's ship, left the focus at $held: the enemy's ship comes into view as it comes down" }
        ui.touchSelected.clear()
        g.hud.diagnosticFocus(true)
        g.frame()
        val home = crew.first().room
        val p = ui.touchRoomCentre(home)
        g.touch(TouchRouter.DOWN, p.x, p.y, 97_200_000L)
        g.touch(TouchRouter.MOVE, box.x, box.y, 97_200_040L)
        val dragged = settledFocus(g)
        g.touch(TouchRouter.UP, box.x, box.y, 97_200_080L)
        val lifted = settledFocus(g)
        check(dragged == 1f && lifted == 1f) {
            "a finger from the player's ship on to crew box $i moved the focus to $dragged, $lifted once lifted: one that came down on a ship leaves the view"
        }
        return "box $i shows the enemy's ship at once; a drag from the ship leaves the view"
    }

    // ---- the top row --------------------------------------------------------------------------------------------------

    private fun jumpFinger(main: MainGame, container: GameContainer, layout: Layout): String {
        val g = enemyGame(main, container)
        val ui = g.state.shipUI
        val tr = g.state.translator
        val ship = g.state.player
        ship.fuelCount = 0
        g.frame()
        val bx = statusX() + 511 + 46
        val by = statusY() + 27
        g.touch(TouchRouter.DOWN, bx, by, 98_000_000L)
        g.frame()
        val noFuel = g.hud.jumpTipText()
        val crew = ship.crew.filterIsInstance<LivingCrew>().first { it.mode == AbstractCrew.SlotType.CREW }
        val c = ui.touchCrewCentre(crew)
        g.touch(TouchRouter.MOVE, c.x, c.y, 98_000_040L)
        g.touch(TouchRouter.UP, c.x, c.y, 98_000_080L)
        g.frame()
        check(noFuel == tr["tooltip_jump_noFuel"]) { "a finger held on the FTL button out of fuel beside a hostile ship shows \"$noFuel\"" }
        check(ui.touchSelected.isEmpty()) {
            "a finger from the FTL button, which cannot jump, on to ${crew.info.name} selected ${ui.touchSelected.size}: the button keeps the finger"
        }
        ship.fuelCount = 3
        val piloting = ship.piloting ?: error("no piloting")
        piloting.damagedEnergyLevels = piloting.energyLevels
        repeat(4) { g.frame(DT) }
        val lx = statusX() + 540
        val ly = statusY() + 65
        g.touch(TouchRouter.DOWN, lx, ly, 98_200_000L)
        g.frame()
        val light = g.hud.jumpTipText()
        g.touch(TouchRouter.UP, lx, ly, 98_200_080L)
        g.touch(TouchRouter.DOWN, bx, by, 98_400_000L)
        g.frame()
        val button = g.hud.jumpTipText()
        g.touch(TouchRouter.UP, bx, by, 98_400_080L)
        piloting.damagedEnergyLevels = 0
        repeat(4) { g.frame(DT) }
        check(light == tr["tooltip_jump_noPiloting"]) { "a finger held on the pullout's pilot light, piloting broken, shows \"$light\"" }
        check(button == tr["tooltip_jump_noPiloting"]) { "a finger held on the FTL button, piloting broken, shows \"$button\"" }
        return "out of fuel, the pilot light and the button say why"
    }

    // ---- the target box -----------------------------------------------------------------------------------------------

    private fun escapeWarning(main: MainGame, container: GameContainer, layout: Layout): String {
        val g = enemyGame(main, container)
        val enemy = g.state.enemy ?: error("no enemy")
        val ox = TouchMode.hudX + HudLayout.dx(HudLayout.Group.ENEMY)
        val oy = HudLayout.dy(HudLayout.Group.ENEMY)

        /** The warning's pixels at a settled focus: the changed box in the region ([dx0], [dy0])-([dx1], [dy1]) of the box. */
        fun warning(onPlayer: Boolean, dx0: Int, dy0: Int, dx1: Int, dy1: Int): Pair<IntArray, IntArray> {
            g.hud.diagnosticFocus(onPlayer)
            enemy.escapeTimer = null
            g.frame()
            val r = g.hud.targetBox(false)
            val x0 = ox + r[0] + dx0
            val y0 = oy + r[1] + dy0
            val w = dx1 - dx0
            val h = dy1 - dy0
            val before = BrowserPixels.read(x0, y0, w, h)
            enemy.escapeTimer = 30f
            g.frame()
            val after = BrowserPixels.read(x0, y0, w, h)
            enemy.escapeTimer = null
            val box = changed(before, after, x0, y0, w, h) ?: error("no warning drawn at ${if (onPlayer) "the small" else "the big"} box")
            return r to box
        }

        val (big, b) = warning(false, 0, 60, 260, 170)
        val bigCentre = (b[0] + b[2]) / 2 - (ox + big[0])
        check(abs(bigCentre - 70) <= 3) { "the big box's warning is centred $bigCentre across the box: its lines are centred at 70" }
        check(b[3] - b[1] >= 24) { "the big box's warning is ${b[3] - b[1] + 1} px high: it is the short lines, one under the other" }

        // A mod's text may bring its own line breaks and spaces (Multiverse's opens with two breaks and a run of
        // spaces): then only its one visible line is checked, not where it is centred.
        val text = g.state.translator["warning_ftl_charging"]
        val plain = text == text.trim()
        val (small, s) = warning(true, -80, -70, 292 + 80, if (plain) 0 else 60)
        val smallCentre = (s[0] + s[2]) / 2 - (ox + small[0])
        if (plain) check(abs(smallCentre - small[2] / 2) <= 3) { "the small box's warning is centred $smallCentre across the box: it is centred at ${small[2] / 2}" }
        check(s[3] - s[1] < 20) { "the small box's warning is ${s[3] - s[1] + 1} px high: it is the one-line text" }
        return "big box lines centred at $bigCentre, ${b[3] - b[1] + 1} px high; small box text centred at $smallCentre, ${s[3] - s[1] + 1} px high"
    }

    private fun topRowDanger(main: MainGame, container: GameContainer, layout: Layout): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val beacon = state.currentBeacon ?: error("no beacon")
        beacon.hasStore = true
        val g = Game(main, container, state, state.shipUI.touch ?: error("no touch HUD")).also { it.frame() }
        val buttons = g.hud.diagnosticButtons()
        val ship = buttons.firstOrNull { it.first == "status:ship" }?.second ?: error("no SHIP button")
        check(buttons.any { it.first == "status:store" }) { "no store button at a store" }
        val calm = BrowserPixels.read(ship[0], ship[1], ship[2], ship[3])
        BrowserHudLayoutDiagnostics.spawnEnemy(state)
        g.frame()
        check(state.isInDanger) { "a hostile ship is no danger" }
        val danger = BrowserPixels.read(ship[0], ship[1], ship[2], ship[3])
        val inDanger = g.hud.diagnosticButtons()
        g.tap(ship[0] + ship[2] / 2, ship[1] + ship[3] / 2, 99_000_000L)
        g.frame()
        val warned = state.shipUI.diagnosticWarnings.getValue("inDanger").isRunning
        val opened = state.shipUI.isWindowOpen
        beacon.hasStore = false
        check(!inDanger.any { it.first == "status:store" }) { "the store button stays in danger" }
        check(changed(calm, danger, ship[0], ship[1], ship[2], ship[3]) != null) { "the SHIP button looks the same in danger: it is off" }
        check(!opened && !warned) { "a tap on the SHIP button in danger opened a window ($opened) or IN DANGER ($warned): it does nothing" }
        return "SHIP off, store gone"
    }

    // ---- the sector map -----------------------------------------------------------------------------------------------

    private fun mapCell(main: MainGame, container: GameContainer, layout: Layout): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val window = xyz.znix.xftl.game.JumpWindow(state, {}, {})
        window.draw(graphics)
        val beacons = state.currentBeacon.sector.beacons
        fun cell(v: Int) = Math.floorDiv(v, 110)
        fun d2(b: xyz.znix.xftl.sector.Beacon, x: Int, y: Int) = (b.pos.x - x) * (b.pos.x - x) + (b.pos.y - y) * (b.pos.y - y)
        // A beacon near its cell's edge, and a point 2 px over that edge nearer to it than to any other beacon, with no
        // beacon of the point's own cell within reach.
        for (b in beacons) {
            val cx = cell(b.pos.x)
            val cy = cell(b.pos.y)
            val points = listOf(cx * 110 - 2 to b.pos.y, (cx + 1) * 110 + 1 to b.pos.y, b.pos.x to cy * 110 - 2, b.pos.x to (cy + 1) * 110 + 1)
            for ((x, y) in points) {
                if (x < 0 || y < 0 || d2(b, x, y) >= 1000) continue
                if (beacons.any { it !== b && d2(it, x, y) <= d2(b, x, y) }) continue
                if (beacons.any { cell(it.pos.x) == cell(x) && cell(it.pos.y) == cell(y) && d2(it, x, y) < 1000 }) continue
                val on = window.diagnosticTouchPick(b.pos.x, b.pos.y)
                if (on !== b) continue
                val over = window.diagnosticTouchPick(x, y)
                check(over == null) {
                    "a finger at map point ($x, $y), ${kotlin.math.sqrt(d2(b, x, y).toFloat()).toInt()} px from the beacon at (${b.pos.x}, ${b.pos.y}) over its cell's edge, picked that beacon: only the finger's own cell counts"
                }
                return "a finger 2 px over a cell's edge picks nothing (beacon at (${b.pos.x}, ${b.pos.y}), finger at ($x, $y))"
            }
        }
        error("no beacon within reach of a cell's edge in this sector")
    }

    private fun mapBox(main: MainGame, container: GameContainer, layout: Layout): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        var jumped: xyz.znix.xftl.sector.Beacon? = null
        val window = xyz.znix.xftl.game.JumpWindow(state, {}, { jumped = it })
        window.placeIn(layout.w, 768)
        val hudX = TouchMode.hudX
        check(window.position.x == hudX + 136 && window.position.y == 87) {
            "the map is at (${window.position.x - hudX}, ${window.position.y}) of the HUD block: it is at (136, 87)"
        }
        graphics.tooltip = null
        window.draw(graphics)
        check(window.hovered === state.currentBeacon) { "the map opened with ${window.hovered} picked: the ship's own beacon is" }
        check(window.diagnosticTouchTab == null) { "the box of the ship's own beacon has a button: it has the plain left end" }
        val target = state.currentBeacon.neighbours.firstOrNull() ?: error("no neighbour")
        window.diagnosticTouchPick(target.pos.x, target.pos.y)
        graphics.tooltip = null
        window.draw(graphics)
        check(graphics.tooltip == null) { "a picked beacon set a tooltip: the touch map shows its text in the box only" }
        targetBoxes("the picked beacon", window.diagnosticTouchTargetBoxes,
            listOf(window.diagnosticBeaconPlace(target) to state.getImg("img/map/map_targetbox.png")))
        val tab = window.diagnosticTouchTab ?: error("no Jump button in the box of a neighbour")
        val font = xyz.znix.xftl.rendering.NativeFonts.font(state::getFont, 63)
        val width = font.measure(state.translator["button_jump"]) + 8
        check(tab.size.x == width && tab.size.y == 36) { "the Jump button is ${tab.size.x} x ${tab.size.y}: it is $width x 36 (its label and 4 px a side)" }
        val y = tab.pos.y - window.position.y
        check(y == 486) { "the Jump button is $y px down the map: it is 486" }
        // A finger that came down on the map and lifts on the Jump button taps it.
        val c = tab.pos.x + tab.size.x / 2
        val on = window.diagnosticBeaconPlace(target)
        window.mouseClick(xyz.znix.xftl.sys.Input.MOUSE_LEFT_BUTTON, on.x, on.y)
        window.mouseReleased(xyz.znix.xftl.sys.Input.MOUSE_LEFT_BUTTON, c, tab.pos.y + 18)
        check(jumped != null) { "a finger from the map lifted on the Jump button at ($c, ${tab.pos.y + 18}) did not jump: the map's buttons take any finger's lift" }
        return "map at (136, 87), Jump ${tab.size.x} x 36 at y 486, a lift from the map jumps, the target box pulses"
    }

    private fun sectorBox(main: MainGame, container: GameContainer, layout: Layout): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        var chosen: xyz.znix.xftl.sector.GameMap.SectorInfo? = null
        val window = xyz.znix.xftl.game.SectorMapWindow(state) { chosen = it }
        window.placeIn(layout.w, 768)
        window.draw(graphics)
        val current = state.currentBeacon.sector.info
        val next = current.nextSectors.firstOrNull() ?: error("no next sector")
        val far = state.gameMap.sectors.drop(current.columnNumber + 2).flatten().firstOrNull() ?: error("no far sector")
        val green = state.getImg("img/map/map_targetbox_sector_g.png")
        val yellow = state.getImg("img/map/map_targetbox_sector_y.png")
        val options = current.nextSectors.map { window.diagnosticSectorCentre(it) to yellow }
        targetBoxes("nothing picked", window.diagnosticTargetBoxes, options)
        val n = window.diagnosticSectorCentre(next)
        check(window.diagnosticTouchPick(n.x, n.y).second === next) { "a finger on a next sector's centre did not select it" }
        graphics.tooltip = null
        window.draw(graphics)
        targetBoxes("a next sector picked", window.diagnosticTargetBoxes, listOf(n to green))
        val tab = window.diagnosticTab ?: error("no Jump button in the box with a next sector selected")
        check(tab.pos.y - (window.position.y - 7) == 259) { "the Jump button is ${tab.pos.y - (window.position.y - 7)} px below the sector art's top: it is 259" }
        val f = window.diagnosticSectorCentre(far)
        val (picked, selected) = window.diagnosticTouchPick(f.x, f.y)
        check(picked === far && selected == null) { "a finger on a far sector left ${selected?.columnNumber} selected: a pick that is no next sector clears the selection" }
        graphics.tooltip = null
        window.draw(graphics)
        check(graphics.tooltip == null) { "a picked far sector set a tooltip: the touch map names it in the box only" }
        targetBoxes("a far sector picked", window.diagnosticTargetBoxes, listOf(f to green) + options)
        check(window.diagnosticTab == null) { "the box has a Jump button with no next sector selected" }
        window.diagnosticTouchPick(n.x, n.y)
        window.draw(graphics)
        val jump = window.diagnosticTab ?: error("no Jump button again")
        window.mouseClick(xyz.znix.xftl.sys.Input.MOUSE_LEFT_BUTTON, n.x, n.y)
        window.mouseReleased(xyz.znix.xftl.sys.Input.MOUSE_LEFT_BUTTON, jump.pos.x + jump.size.x / 2, jump.pos.y + 18)
        check(chosen === next) { "a finger from the sector lifted on the Jump button did not go: the buttons take any finger's lift" }
        return "Jump at 259 below the art, a far pick clears, no tooltip, a lift from the map goes, ${options.size} pulsing option boxes"
    }

    /**
     * The touch maps' target boxes of the last frame are [want] (centre and art, any order), each pulled in by the
     * one-second loop's 20 px less (1 - cos) * 2.5 px.
     */
    private fun targetBoxes(
        what: String,
        got: List<xyz.znix.xftl.game.TouchMapBox.TargetBoxDraw>,
        want: List<Pair<xyz.znix.xftl.math.IPoint, xyz.znix.xftl.rendering.Image>>
    ) {
        check(got.size == want.size) { "$what: ${got.size} target boxes drawn by the touch map's pulse: ${want.size}" }
        for ((c, art) in want) {
            val b = got.firstOrNull { it.centre.x == c.x && it.centre.y == c.y } ?: error("$what: no target box on (${c.x}, ${c.y})")
            check(b.art === art) { "$what: the target box on (${c.x}, ${c.y}) has other art" }
            val pull = ((1f - kotlin.math.cos(b.t * 2f * Math.PI.toFloat())) * 0.5f * 5f).toInt() - 20
            check(b.t >= 0f && b.t < 1f && b.pull == pull) { "$what: the target box is pulled ${b.pull} at ${b.t} s into its loop: $pull" }
        }
    }

    // ---- the hangar ---------------------------------------------------------------------------------------------------

    private fun hangarBox(main: MainGame, container: GameContainer, layout: Layout): String {
        val hangar = xyz.znix.xftl.hangar.SelectShipState(main.gameContent.datafile, main)
        val controls = hangar.hangarPresentation.controls().associateBy { it.id }
        fun font(id: Int) = xyz.znix.xftl.rendering.NativeFonts.font(hangar::getFont, id)
        val tr = hangar.translator
        val list = controls["list"] ?: error("no LIST")
        val next = controls["next"] ?: error("no right arrow")
        val menu = controls["mainMenu"] ?: error("no MAIN MENU")
        val listText = font(63).measure(tr["ship_list_button"])
        check(list.w == listText + 6) { "LIST is ${list.w} wide: it is ${listText + 6} (its label in font 63 and 3 px a side)" }
        check(next.x - (list.x + list.w) == 11) { "the right arrow is ${next.x - (list.x + list.w)} px past LIST: it is 11" }
        val menuText = font(63).measure(tr["hangar_exit_button"])
        check(menu.w == menuText + 10 && menu.x + menu.w == 1010) {
            "MAIN MENU is ${menu.w} wide with its right edge at ${menu.x + menu.w}: it is ${menuText + 10} wide, right edge 1010"
        }
        check(hangar.hangarPresentation.diagnosticEquipmentBoxY == 524) { "the equipment box's top is at ${hangar.hangarPresentation.diagnosticEquipmentBoxY}: it is 524" }
        val crewBox = hangar.hangarPresentation.diagnosticCrewBox
        check(crewBox.x == 25 && crewBox.y == 588) { "a crew member's details box opens at (${crewBox.x}, ${crewBox.y}): it opens at (25, 588)" }
        // MAIN MENU's base picture (31 x 50), 7 px up and left of the button, grown past the 17 px minimum: its left 15
        // columns, the column there stretched, then the rest from that column on. No frames around the type buttons.
        // The pictures are looked up while the hangar is the current screen: leaving it frees its resources.
        val (pieces, typeBox, base) = try {
            main.setCurrentState(hangar)
            val typeBox = hangar.getImgOrNull("img/ipad/customizeUI/button_type_box.png") ?: error("no type box picture")
            val base = hangar.getImgOrNull("img/ipad/customizeUI/box_mainmenu.png") ?: error("no MAIN MENU base picture")
            Triple(drawnPieces { main.render(container, graphics) }, typeBox, base)
        } finally {
            main.switchToMainMenu()
        }
        check(pieces.none { it.img === typeBox }) { "the hangar drew ${pieces.count { it.img === typeBox }} pieces of the ship list's tab frame: the touch game frames no type button" }
        val x0 = 1010 - menu.w - 7
        val extra = menu.w - 17
        val (bw, bh) = base.width to base.height
        val half = bw / 2
        pieceList("MAIN MENU's base picture", pieces.filter { it.img === base }, listOf(
            intArrayOf(x0, 8, x0 + half, 8 + bh, 0, 0, half, bh),
            intArrayOf(x0 + half, 8, x0 + half + extra, 8 + bh, half, 0, half, bh),
            intArrayOf(x0 + half + extra, 8, x0 + bw + extra, 8 + bh, half, 0, bw, bh),
        ))
        return "LIST ${list.w} at ${list.x}, arrow ${next.x}, MAIN MENU ${menu.w} at ${menu.x}, its base picture in three"
    }

    private fun shipListTabs(main: MainGame, container: GameContainer, layout: Layout): String {
        val hangar = xyz.znix.xftl.hangar.SelectShipState(main.gameContent.datafile, main)
        // The tabs' corners are cut 4 px: the top row starts 4 px in.
        val tx = TouchMode.hudX + 85 + 448
        val ty = 50 + 437
        var corner = IntArray(0)
        var inside = IntArray(0)
        var tab = 0
        val (pieces, typeBox) = try {
            main.setCurrentState(hangar)
            hangar.openShipList()
            val typeBox = hangar.getImgOrNull("img/ipad/customizeUI/button_type_box.png") ?: error("no type box picture")
            tab = shipListTab(hangar)
            drawnPieces { main.render(container, graphics) }.also {
                corner = pixel(tx + 3, ty)
                inside = pixel(tx + 4, ty)
            } to typeBox
        } finally {
            main.switchToMainMenu()
        }
        pieceList("the ship list's tab frames", pieces.filter { it.img === typeBox }, tabFrames(tab, typeBox.height))
        check(!corner.contentEquals(inside)) { "the first tab's top row is filled from 3 px in (${corner.joinToString()}): its corners are cut 4 px" }
        return "three tab frames ${tab + 26} wide in three pieces each, tab corners cut 4 px"
    }

    /** The touch list's tab width: the widest type label in font 63 and 6 px. */
    private fun shipListTab(hangar: xyz.znix.xftl.hangar.SelectShipState): Int {
        val font = xyz.znix.xftl.rendering.NativeFonts.font(hangar::getFont, 63)
        return (0..2).maxOf { font.measure(hangar.translator["typebutton_type_" + ('a' + it)]) } + 6
    }

    /** The three tabs' frames (block places, then the picture's columns) for tabs [tab] wide, 20 px apart. */
    private fun tabFrames(tab: Int, h: Int): List<IntArray> = (0..2).flatMap { i ->
        val x = 85 + 448 + i * (tab + 20) - 13
        val y = 50 + 437 - 13
        listOf(
            intArrayOf(x, y, x + 21, y + 59, 0, 0, 21, h),
            intArrayOf(x + 21, y, x + 5 + tab, y + 59, 21, 0, 22, h),
            intArrayOf(x + 5 + tab, y, x + 26 + tab, y + 59, 22, 0, 43, h),
        )
    }

    private fun shipListFont(main: MainGame, container: GameContainer, layout: Layout): String {
        val hangar = xyz.znix.xftl.hangar.SelectShipState(main.gameContent.datafile, main)
        val profile = main.profile
        val tutorialWas = profile.listTutorialState
        val languageWas = xyz.znix.xftl.Languages.current
        val hx = TouchMode.hudX
        val notes = ArrayList<String>()
        try {
            profile.listTutorialState = 2
            main.setCurrentState(hangar)
            BrowserEngine.resetInput()
            hangar.openShipList()
            val upper = hangar.getImgOrNull("img/ipad/customizeUI/ship_list_main_up.png") ?: error("no upper panel picture")
            val typeBox = hangar.getImgOrNull("img/ipad/customizeUI/button_type_box.png") ?: error("no type box picture")
            val base = hangar.getImgOrNull("img/upgradeUI/buttons_accept_base.png") ?: error("no Accept base picture")
            val font = xyz.znix.xftl.rendering.NativeFonts.font(hangar::getFont, 63)
            val small = xyz.znix.xftl.rendering.NativeFonts.font(hangar::getFont, 62)
            val tr = hangar.translator
            // The width of the dark label pixels in the rows [y0], [y1) between [x0] and [x1] (canvas places).
            fun inkWidth(x0: Int, x1: Int, y0: Int, y1: Int): Int {
                val w = x1 - x0
                val b = BrowserPixels.read(x0, y0, w, y1 - y0)
                var left = Int.MAX_VALUE
                var right = Int.MIN_VALUE
                for (j in 0 until y1 - y0) for (i in 0 until w) {
                    if (rgb(b, (j * w + i) * 4).sum() < 300) { left = minOf(left, i); right = maxOf(right, i) }
                }
                return if (right < left) 0 else right - left + 1
            }
            fun printed(what: String, ink: Int, label: String) {
                val big = font.measure(label)
                val other = small.measure(label)
                check(abs(ink - big) <= 8 && abs(ink - big) < abs(ink - other)) {
                    "$what is printed $ink px wide: '$label' is $big in font 63 ($other in font 62)"
                }
            }
            var grown: String? = null
            for (lang in listOf("en") + xyz.znix.xftl.Languages.VANILLA.filter { it.isNotEmpty() }) {
                xyz.znix.xftl.game.LanguageSwitch.apply(main, lang, persist = false)
                val pieces = drawnPieces { main.render(container, graphics) }
                val titleX = 85 - font.measure(tr["shiplist_title"]) / 2 + upper.width / 2
                check(hangar.shipListTitleX == titleX) {
                    "$lang: the title is at x ${hangar.shipListTitleX}: it is $titleX (half its width in font 63 left of the panel art's middle)"
                }
                val tab = shipListTab(hangar)
                pieceList("$lang: the ship list's tab frames", pieces.filter { it.img === typeBox }, tabFrames(tab, typeBox.height))
                if (hangar.shipListPage != 0 || !hangar.shipListAccept) {
                    notes += "$lang: no Accept on page ${hangar.shipListPage}"
                    continue
                }
                val label = tr["shiplist_accept_button"]
                val aw = maxOf(132, font.measure(label) + 8)
                val box = hangar.shipListAcceptBox
                check(box.contentEquals(intArrayOf(861 - aw, 681, aw, 32))) {
                    "$lang: Accept is ${box.joinToString()}: it is ${861 - aw}, 681, $aw, 32 (132 wide or its label in font 63 and 4 px a side, its right edge at 861)"
                }
                if (aw > 132 && grown == null) grown = "$lang $aw"
                val (bw, bh) = base.width to base.height
                val half = bw / 2
                val bx = 861 - aw - 23
                val extra = aw - 132
                pieceList("$lang: Accept's base picture", pieces.filter { it.img === base }, if (extra <= 0)
                    listOf(intArrayOf(bx, 674, bx + bw, 674 + bh, 0, 0, bw, bh))
                else listOf(
                    intArrayOf(bx, 674, bx + half, 674 + bh, 0, 0, half, bh),
                    intArrayOf(bx + half, 674, bx + half + extra, 674 + bh, half, 0, half, bh),
                    intArrayOf(bx + half + extra, 674, bx + bw + extra, 674 + bh, half, 0, bw, bh),
                ))
                if (lang == "en") {
                    printed("Accept's label", inkWidth(hx + 861 - aw + 5, hx + 856, 687, 707), label)
                    printed("the first tab's label", inkWidth(hx + 533 + 5, hx + 533 + tab - 5, 493, 514), tr["typebutton_type_a"])
                }
            }
            return "title, tabs and Accept laid out by font 63 in ${xyz.znix.xftl.Languages.VANILLA.size} languages" +
                (grown?.let { ", Accept grown in $it" } ?: ", Accept 132 in all") + notes.joinToString("") { "; $it" }
        } finally {
            xyz.znix.xftl.game.LanguageSwitch.apply(main, languageWas, persist = false)
            profile.listTutorialState = tutorialWas
            BrowserEngine.resetInput()
            main.switchToMainMenu()
        }
    }

    private fun shipListPick(main: MainGame, container: GameContainer, layout: Layout): String {
        val hangar = xyz.znix.xftl.hangar.SelectShipState(main.gameContent.datafile, main)
        val profile = main.profile
        val tutorialWas = profile.listTutorialState
        main.setCurrentState(hangar)
        try {
            BrowserEngine.resetInput()
            profile.listTutorialState = 2
            // No first visit's welcome box over the hangar: the list is opened from it only once that box is gone.
            main.consumeFirstRunHangar()
            val hx = TouchMode.hudX
            hangar.ships.firstOrNull { it.name == "PLAYER_SHIP_CIRCLE" }?.let { hangar.previewShip(it) }
            val start = hangar.selectedShipId
            fun open() {
                hangar.openShipList()
                main.update(container, 0f)
                main.render(container, graphics)
            }
            fun finger(action: Int, x: Int, y: Int) = screenFinger(main, container, action, hx + x, y)
            open()
            if (hangar.shipListPage != 0) {
                finger(TouchRouter.DOWN, 30, 300)
                check(!hangar.isShipListVisible) { "a finger down outside the list (page ${hangar.shipListPage}) leaves it open until the lift" }
                finger(TouchRouter.UP, 30, 300)
                return "page ${hangar.shipListPage}: a finger down outside closes the list"
            }
            // The cards of the Kestrel (109, 101), the Engi (314, 101) and the Crystal (311, 502), 191 wide.
            check(hangar.shipListPick == start) { "the list opens with ${hangar.shipListPick} picked: the hangar's $start" }
            finger(TouchRouter.DOWN, 204, 181)
            check(hangar.shipListPick == "PLAYER_SHIP_HARD") { "a finger down on the Kestrel's card picks ${hangar.shipListPick}" }
            finger(TouchRouter.MOVE, 409, 181)
            check(hangar.shipListPick == "PLAYER_SHIP_CIRCLE") { "the finger moved onto the Engi's card picks ${hangar.shipListPick}" }
            finger(TouchRouter.MOVE, 204, 181)
            finger(TouchRouter.UP, 204, 181)
            check(hangar.isShipListVisible && hangar.shipListPick == "PLAYER_SHIP_HARD") {
                "lifted on the Kestrel's card: list ${hangar.isShipListVisible}, picked ${hangar.shipListPick}"
            }
            check(hangar.selectedShipId == start) { "the hangar shows ${hangar.selectedShipId} before Accept: $start" }
            check(hangar.shipListAccept) { "no Accept with the Kestrel picked" }
            val accept = hangar.shipListAcceptBox
            screenTap(main, container, hx + accept[0] + accept[2] / 2, accept[1] + accept[3] / 2)
            check(!hangar.isShipListVisible && hangar.selectedShipId == "PLAYER_SHIP_HARD") {
                "Accept tapped: list ${hangar.isShipListVisible}, the hangar's ${hangar.selectedShipId}: closed, the Kestrel"
            }
            // The Crystal picked, then type C: nothing picked, no Accept, the lower right outside.
            open()
            screenTap(main, container, hx + 406, 582)
            check(hangar.shipListPick == "PLAYER_SHIP_CRYSTAL") { "a tap on the Crystal's card picks ${hangar.shipListPick}" }
            val crystalTaken = hangar.isShipUnlocked("PLAYER_SHIP_CRYSTAL") && hangar.ships.any { it.name == "PLAYER_SHIP_CRYSTAL" }
            check(hangar.shipListAccept == crystalTaken) { "Accept with the Crystal picked: ${hangar.shipListAccept}, its A unlocked and offered: $crystalTaken" }
            val font = xyz.znix.xftl.rendering.NativeFonts.font(hangar::getFont, 63)
            val tab = (0..2).maxOf { font.measure(hangar.translator["typebutton_type_" + ('a' + it)]) } + 6
            screenTap(main, container, hx + 533 + 2 * (tab + 20) + tab / 2, 487 + 16)
            check(hangar.shipListPick == null && !hangar.shipListAccept) { "type C with the Crystal picked: picked ${hangar.shipListPick}, Accept ${hangar.shipListAccept}" }
            finger(TouchRouter.DOWN, 700, 700)
            check(!hangar.isShipListVisible) { "with nothing picked a finger down at (700, 700) leaves the list open" }
            finger(TouchRouter.UP, 700, 700)
            check(hangar.selectedShipId == "PLAYER_SHIP_HARD") { "closed from outside, the hangar shows ${hangar.selectedShipId}" }
            // With a ship picked the lower right is the list's; elsewhere outside closes it as the finger comes down.
            open()
            finger(TouchRouter.DOWN, 700, 700)
            finger(TouchRouter.UP, 700, 700)
            check(hangar.isShipListVisible) { "with the Kestrel picked a tap at (700, 700) closes the list" }
            finger(TouchRouter.DOWN, 30, 300)
            check(!hangar.isShipListVisible) { "a finger down outside the list leaves it open until the lift" }
            finger(TouchRouter.UP, 30, 300)
            return "picked on the finger, the hangar's ship kept until Accept, Accept only with a ship to take, closed on a finger down outside"
        } finally {
            profile.listTutorialState = tutorialWas
            BrowserEngine.resetInput()
            main.switchToMainMenu()
        }
    }

    /** The pieces the touch art helpers drew in [render]. */
    private fun drawnPieces(render: () -> Unit): List<xyz.znix.xftl.game.TouchArt.Piece> {
        val art = xyz.znix.xftl.game.TouchArt
        art.diagnosticPieces.clear()
        art.diagnosticRecord = true
        try {
            render()
        } finally {
            art.diagnosticRecord = false
        }
        return art.diagnosticPieces.toList().also { art.diagnosticPieces.clear() }
    }

    /** [got] is [want] (x1, y1, x2, y2 on screen, then the source u1, v1, u2, v2), in order. */
    private fun pieceList(what: String, got: List<xyz.znix.xftl.game.TouchArt.Piece>, want: List<IntArray>) {
        fun text(p: IntArray) = "(${p[0]}, ${p[1]})-(${p[2]}, ${p[3]}) from (${p[4]}, ${p[5]})-(${p[6]}, ${p[7]})"
        check(got.size == want.size) { "$what: drawn in ${got.size} pieces ${got.joinToString()}: ${want.size}, ${want.joinToString { text(it) }}" }
        for ((g, w) in got.zip(want)) {
            val p = intArrayOf(g.x1.toInt(), g.y1.toInt(), g.x2.toInt(), g.y2.toInt(), g.u1.toInt(), g.v1.toInt(), g.u2.toInt(), g.v2.toInt())
            check(p.contentEquals(w)) { "$what: a piece is $g: ${text(w)}" }
        }
    }

    // ---- the options ---------------------------------------------------------------------------------------------------

    private fun optionsBarSlideOn(main: MainGame, container: GameContainer, layout: Layout): String {
        val profile = main.profile
        val was = Triple(profile.soundVolume, profile.musicVolume, profile.showBeaconPaths)
        try {
            profile.soundVolume = 1f
            profile.musicVolume = 1f
            val left = xyz.znix.xftl.sys.Input.MOUSE_LEFT_BUTTON
            val options = xyz.znix.xftl.game.OptionsWindow(xyz.znix.xftl.game.SettingsContext(main, container.input), {}, {})
            options.draw(graphics)
            val mouse = TouchRouter.Mouse { x, y, type, _ ->
                when (type) {
                    0 -> options.updateUI(x, y)
                    1 -> options.mouseClick(left, x, y)
                    else -> options.mouseReleased(left, x, y)
                }
            }
            val targets = object : TouchRouter.LiftTargets, TouchRouter.Grabs {
                override fun liftTarget(x: Int, y: Int): Any? = options.liftTarget(x, y)
                override fun grabsAt(x: Int, y: Int): Boolean = options.grabsAt(x, y)
            }
            fun finger(action: Int, x: Int, y: Int) {
                TouchRouter.route(null, targets, action, 0, x, y, 0L, mouse)
                var n = 0
                while (TouchRouter.afterStep() && n++ < 4) Unit
            }
            val ox = options.position.x
            val oy = options.position.y
            // The bars: 200 x 20 at (330, 341) and (330, 391) of the window; the 15 x 30 knob between x + 5 and x + 180.
            fun value(knob: Int) = (knob - 335) / 175f
            val paths = (0 until 800 step 2).firstNotNullOfOrNull { x ->
                (0 until 340 step 2).firstOrNull { y -> options.liftTarget(ox + x, oy + y) == 2 }?.let { ox + x to oy + it }
            } ?: error("no Show Paths choice to tap")
            val pathsWas = profile.showBeaconPaths
            // A finger on the knob (at 510, the volume full), 3 px into it: the knob stays, then moves with the finger.
            finger(TouchRouter.DOWN, ox + 513, oy + 351)
            check(profile.soundVolume == 1f) { "a finger 3 px into the knob moved it: ${profile.soundVolume}" }
            finger(TouchRouter.MOVE, ox + 503, oy + 351)
            finger(TouchRouter.UP, ox + 503, oy + 351)
            check(abs(profile.soundVolume - value(500)) < 1e-4f) { "the knob did not keep its place under the finger: ${profile.soundVolume}, not ${value(500)}" }
            // A finger from a choice slid onto the sound bar beside the knob: the knob comes under it, then follows it.
            finger(TouchRouter.DOWN, paths.first, paths.second)
            finger(TouchRouter.MOVE, ox + 390, oy + 351)
            check(abs(profile.soundVolume - value(383)) < 1e-4f) {
                "a finger from a choice slid onto the sound bar at x 390 left the volume ${profile.soundVolume}: the bar takes it, knob centred under it (${value(383)})"
            }
            finger(TouchRouter.MOVE, ox + 410, oy + 351)
            check(abs(profile.soundVolume - value(403)) < 1e-4f) { "the knob did not follow the finger 20 px on: ${profile.soundVolume}, not ${value(403)}" }
            // Back on the choice and lifted there: the bar has the finger, the choice gets no tap.
            finger(TouchRouter.MOVE, paths.first, paths.second)
            finger(TouchRouter.UP, paths.first, paths.second)
            check(profile.showBeaconPaths == pathsWas) { "the finger the sound bar took tapped Show Paths when it lifted there" }
            // A finger from an empty place slid onto the music bar.
            val empty = (300 until 330 step 2).firstNotNullOfOrNull { x ->
                (395 until 420 step 2).firstOrNull { y -> options.liftTarget(ox + x, oy + y) == null }?.let { ox + x to oy + it }
            } ?: error("no empty place beside the music bar")
            finger(TouchRouter.DOWN, empty.first, empty.second)
            finger(TouchRouter.MOVE, ox + 430, oy + 401)
            finger(TouchRouter.UP, ox + 430, oy + 401)
            check(abs(profile.musicVolume - value(423)) < 1e-4f) {
                "a finger from an empty place slid onto the music bar at x 430 left the volume ${profile.musicVolume}: ${value(423)}"
            }
            return "a finger slid onto a bar takes it (knob under it), not the choice it came from; on the knob it keeps its place"
        } finally {
            profile.soundVolume = was.first
            profile.musicVolume = was.second
            profile.showBeaconPaths = was.third
            main.applyAudioSettings()
        }
    }

    // ---- the credits ---------------------------------------------------------------------------------------------------

    private fun creditsHint(main: MainGame, container: GameContainer, layout: Layout): String {
        val credits = xyz.znix.xftl.game.CreditsState(main, main::switchToMainMenu)
        main.setCurrentState(credits)
        try {
            val step = 1f / 32f
            BrowserEngine.diagnosticMouse(400, 300, 1, 0)
            main.update(container, step)
            check(credits.diagnosticHint == 1f) { "the skip hint is ${credits.diagnosticHint} with a finger down: 1" }
            BrowserEngine.diagnosticMouse(400, 300, 2, 0)
            repeat(8) { main.update(container, step) }
            check(abs(credits.diagnosticHint - 0.75f) < 1e-4f) {
                "a quarter of a second after the finger lifted the skip hint is ${credits.diagnosticHint}: it fades by one a second (0.75)"
            }
            main.render(container, graphics)
            val c = credits.diagnosticHintColour ?: error("no skip hint drawn")
            check(c.r == 1f && c.g == 1f && c.b == 0f && abs(c.a - 1f) < 1e-4f) { "the skip hint's text is (${c.r}, ${c.g}, ${c.b}, ${c.a}): (1, 1, 0, 1)" }
            return "hint 0.75 a quarter second after the lift, yellow text"
        } finally {
            BrowserEngine.resetInput()
            main.switchToMainMenu()
        }
    }

    // ---- the statistics ------------------------------------------------------------------------------------------------

    /** A finger on the current screen as TouchRouter hands it to screens (as the mouse), then a step of the game. */
    private fun screenFinger(main: MainGame, container: GameContainer, action: Int, x: Int, y: Int) {
        val mouse = TouchRouter.Mouse { mx, my, type, b -> BrowserEngine.diagnosticMouse(mx, my, type, b) }
        TouchRouter.route(null, main.currentState as? TouchRouter.LiftTargets, action, 0, x, y, 0L, mouse)
        main.update(container, 0f)
        var n = 0
        while (TouchRouter.afterStep() && n++ < 4) main.update(container, 0f)
    }

    private fun screenTap(main: MainGame, container: GameContainer, x: Int, y: Int) {
        screenFinger(main, container, TouchRouter.DOWN, x, y)
        screenFinger(main, container, TouchRouter.UP, x, y)
    }

    /** The brightest pixel of the canvas column strip x0 until x1, y0 until y1: its place. */
    private fun brightest(x0: Int, x1: Int, y0: Int, y1: Int): IntArray {
        val b = BrowserPixels.read(x0, y0, x1 - x0, y1 - y0)
        fun sum(i: Int) = (b[i * 4].toInt() and 255) + (b[i * 4 + 1].toInt() and 255) + (b[i * 4 + 2].toInt() and 255)
        var best = 0
        for (i in 0 until (x1 - x0) * (y1 - y0)) if (sum(i) > sum(best)) best = i
        return intArrayOf(x0 + best % (x1 - x0), y0 + best / (x1 - x0))
    }

    private fun tinted(what: String, full: IntArray, got: IntArray, tint: Float) {
        for (c in 0..2) check(abs(got[c] - Math.round(full[c] * tint)) <= 3) {
            "$what: (${got.joinToString()}) where it is (${full.joinToString()}) untinted: ${tint}x is (${full.joinToString { Math.round(it * tint).toString() }})"
        }
    }

    /** The tabs as the touch game lays them out from their labels: font, then each tab's x and width. */
    private fun statsTabs(main: MainGame): Pair<Int, List<IntArray>> {
        val tr = main.gameContent.translator
        val labels = listOf("stats_shipbest", "stats_topscores", "stats_achievements", "stats_stats").map { tr[it] }
        var font = 64
        fun widths(f: Int) = labels.map { xyz.znix.xftl.rendering.NativeFonts.font(main.gameContent::getFont, f).measure(it) + 6 }
        var w = widths(font)
        while (w.sum() >= 960 && font > 62) { font--; w = widths(font) }
        val r = 959 - w.sum()
        val rest = r - r / 2
        val gaps = listOf(r / 4, r / 2 - r / 4, rest / 2, rest - rest / 2)
        var x = 10
        val tabs = (0 until 4).map { i -> intArrayOf(x, w[i] + gaps[i]).also { x += it[1] + 15 } }
        return font to tabs
    }

    private fun statsFromMenu(main: MainGame, container: GameContainer, layout: Layout): String {
        main.switchToMainMenu()
        try {
            BrowserEngine.resetInput()
            val menu = main.currentState as xyz.znix.xftl.game.MainMenuState
            main.update(container, 0f)
            main.render(container, graphics)
            // Beside the block, and in it between a ship's best (to x 614) and CLOSE (from 846) under the tabs, only the
            // menu is drawn behind the statistics.
            val hx = TouchMode.hudX
            val w = TouchMode.canvasW
            val at = listOfNotNull(brightest(hx + 620, hx + 840, 75, 675),
                if (hx > 0) brightest(0, hx, 0, 768) else null,
                if (w > hx + 1024) brightest(hx + 1024, w, 0, 768) else null).maxByOrNull { pixel(it[0], it[1]).sum() }!!
            val full = pixel(at[0], at[1])
            check(full.sum() >= 150) { "the menu is dark at (${at[0]}, ${at[1]}): (${full.joinToString()})" }
            val c = menu.diagnosticButtonCentre("stats") ?: error("no Statistics on the menu")
            screenFinger(main, container, TouchRouter.DOWN, c[0], c[1])
            check(menu.diagnosticLitButton >= 0) { "Statistics is not lit under the finger" }
            screenFinger(main, container, TouchRouter.UP, c[0], c[1])
            val stats = main.currentState as? BrowserStatisticsState
                ?: error("Statistics tapped: ${main.currentState?.javaClass?.simpleName}, not the statistics")
            check(stats.diagnosticTouchPage == 0) { "the statistics opened on page ${stats.diagnosticTouchPage}: a ship's best (0)" }
            check(menu.diagnosticLitButton == -1) { "behind the statistics the menu keeps button ${menu.diagnosticLitButton} lit: the lift darkened it" }
            main.render(container, graphics)
            tinted("the menu behind the statistics at (${at[0]}, ${at[1]})", full, pixel(at[0], at[1]), 0.15f)
            return "page 0, the menu behind at 0.15 with no button lit"
        } finally {
            BrowserEngine.resetInput()
            main.switchToMainMenu()
        }
    }

    private fun statsLayout(main: MainGame, container: GameContainer, layout: Layout): String {
        val stats = BrowserStatisticsState(main, null)
        main.setCurrentState(stats)
        try {
            BrowserEngine.resetInput()
            val hx = TouchMode.hudX
            main.update(container, 0f)
            val pieces = drawnPieces { main.render(container, graphics) }
            val (font, tabs) = statsTabs(main)
            check(stats.diagnosticTouchTabs == "font $font " + tabs.joinToString { "${it[0]}+${it[1]}" }) {
                "the tabs are ${stats.diagnosticTouchTabs}: font $font " + tabs.joinToString { "${it[0]}+${it[1]}" }
            }
            val want = arrayListOf(intArrayOf(0, 0, 15, 70, 0, 0, 15, 70))
            for ((i, t) in tabs.withIndex()) {
                val c = intArrayOf(238, 515, 863, 1019)[i]
                val n = if (i == 3) 15 else 25
                want += intArrayOf(t[0] + 5, 0, t[0] + t[1] - 5, 70, c - 11, 0, c - 10, 70)
                want += intArrayOf(t[0] + t[1] - 5, 0, t[0] + t[1] - 5 + n, 70, c - 10, 0, c - 10 + n, 70)
            }
            pieceList("the tab bar", pieces.filter { it.img.width == 1024 && it.img.height == 70 }, want)
            pieceList("CLOSE's base picture", pieces.filter { it.img.width == 168 && it.img.height == 76 },
                listOf(intArrayOf(846, 679, 1014, 755, 0, 0, 168, 76)))
            check(stats.diagnosticTouchClose == "861,694,138,46 / 846,679,168,76") { "CLOSE (place / touch area) is ${stats.diagnosticTouchClose}" }
            for ((x, y, close) in listOf(Triple(846, 700, false), Triple(847, 700, true), Triple(1013, 754, true), Triple(1014, 754, false), Triple(900, 679, false)))
                check((stats.liftTarget(hx + x, y) == "close") == close) { "a finger lifted at ($x, $y) of the block ${if (close) "misses" else "takes"} CLOSE" }
            val boxes = listOf("14,116", "212,116", "26,153", "218,153")
            for (p in listOf(1, 2, 3, 0)) {
                val t = tabs[p]
                screenTap(main, container, hx + t[0] + t[1] / 2, 31)
                check(stats.diagnosticTouchPage == p) { "tab $p tapped: page ${stats.diagnosticTouchPage}" }
                check(stats.diagnosticTouchPageBox == boxes[p]) { "page $p's box is at ${stats.diagnosticTouchPageBox}: ${boxes[p]}" }
                if (p == 2) {
                    main.render(container, graphics)
                    for ((x, y) in listOf(53 to 223, 586 to 312, 53 to 563)) {
                        val px = pixel(hx + x, y)
                        check(px.contentEquals(intArrayOf(235, 245, 229))) { "the achievements' row edge at ($x, $y) is (${px.joinToString()}): (235, 245, 229)" }
                    }
                }
            }
            return "font $font, tabs ${tabs.joinToString { "${it[0]}+${it[1]}" }}, boxes and CLOSE in place"
        } finally {
            BrowserEngine.resetInput()
            main.switchToMainMenu()
        }
    }

    private fun statsAchievementBox(main: MainGame, container: GameContainer, layout: Layout): String {
        val stats = BrowserStatisticsState(main, null)
        main.setCurrentState(stats)
        try {
            BrowserEngine.resetInput()
            val hx = TouchMode.hudX
            val tr = main.gameContent.translator
            main.update(container, 0f)
            main.render(container, graphics)
            // A ship's best: the left arrow at 112 - half LIST - 37, LIST (label + 6 in font 62) 5 px after it at y 193;
            // the layout shown takes no tap.
            val lw = xyz.znix.xftl.rendering.NativeFonts.font(main.gameContent::getFont, 62).measure(tr["ship_list_button"]) + 6
            val arrow = main.gameContent.getImg("img/customizeUI/button_arrow_on.png").width
            val lx = 112 - lw / 2 - 37 + arrow + 5
            val controls = stats.diagnosticTouchControls
            check("LIST $lx,193,$lw,28 true" in controls) { "LIST: $controls" }
            check("A 211,185,46,44 false" in controls && "B 260,185,46,44" in controls && "C 309,185,46,44" in controls) { "the layouts: $controls" }
            check(stats.liftTarget(hx + 112, 207)?.toString() == "LIST") { "a lift on LIST's middle taps ${stats.liftTarget(hx + 112, 207)}" }
            check(stats.liftTarget(hx + 234, 207) == null) { "a lift on the shown layout's button taps it" }
            // The achievements: the first two of the top row at (79, 236) and (149, 236), 64 px.
            val (_, tabs) = statsTabs(main)
            screenTap(main, container, hx + tabs[2][0] + tabs[2][1] / 2, 31)
            main.render(container, graphics)
            screenFinger(main, container, TouchRouter.DOWN, hx + 111, 268)
            check(stats.diagnosticTouchHit == "ACH_SECTOR_5") { "a finger on the first achievement shows ${stats.diagnosticTouchHit}" }
            screenFinger(main, container, TouchRouter.MOVE, hx + 181, 268)
            screenFinger(main, container, TouchRouter.UP, hx + 181, 268)
            check(stats.diagnosticTouchHit == "ACH_SECTOR_8") { "a finger moved onto the second achievement and lifted shows ${stats.diagnosticTouchHit}" }
            main.render(container, graphics)
            check(stats.diagnosticTouchInfoPlace == "638,180") { "the achievement's box is at ${stats.diagnosticTouchInfoPlace}: (638, 180)" }
            val a = main.gameContent.achievements["ACH_SECTOR_8"]
            val info = stats.diagnosticTouchInfo ?: ""
            check(info.startsWith(tr[a.name] + "|" + tr[a.desc])) { "the box says '$info'" }
            screenFinger(main, container, TouchRouter.DOWN, hx + 79, 268)
            screenFinger(main, container, TouchRouter.UP, hx + 79, 268)
            check(stats.diagnosticTouchHit == null) { "a finger on the first achievement's left edge shows ${stats.diagnosticTouchHit}" }
            return "LIST $lx+$lw; ACH_SECTOR_5, then ACH_SECTOR_8 kept after the lift, box at (638, 180)"
        } finally {
            BrowserEngine.resetInput()
            main.switchToMainMenu()
        }
    }

    private fun statsFromGameOver(main: MainGame, container: GameContainer, layout: Layout): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        try {
            val window = xyz.znix.xftl.game.GameOverWindow(state, xyz.znix.xftl.game.GameOverWindow.Outcome.LOOSE_HULL)
            window.position = ConstPoint(TouchMode.hudX + 100, 100)
            fun drawn(hidden: Boolean) {
                graphics.colour = xyz.znix.xftl.rendering.Colour.black
                graphics.fillRect(0, 0, layout.w, 768)
                window.hiddenBehindScores = hidden
                window.draw(graphics)
                window.hiddenBehindScores = false
            }
            drawn(false)
            val at = brightest(window.position.x, window.position.x + window.size.x, 100, 100 + window.size.y)
            val full = pixel(at[0], at[1])
            check(full.sum() >= 150) { "the game over window is dark: (${full.joinToString()}) at (${at[0]}, ${at[1]})" }
            drawn(true)
            tinted("the game over window behind the statistics at (${at[0]}, ${at[1]})", full, pixel(at[0], at[1]), 0.15f)
            val stats = BrowserStatisticsState(main, state)
            val page = stats.diagnosticTouchPage
            stats.shutdown()
            check(page == 3) { "from game over the statistics open on page $page: the statistics (3)" }
            return "the game over window at 0.15, page 3"
        } finally {
            BrowserEngine.resetInput()
            main.switchToMainMenu()
        }
    }

    private fun optionsFromMenu(main: MainGame, container: GameContainer, layout: Layout): String {
        main.switchToMainMenu()
        try {
            BrowserEngine.resetInput()
            val menu = main.currentState as xyz.znix.xftl.game.MainMenuState
            main.update(container, 0f)
            val c = menu.diagnosticButtonCentre("options") ?: error("no Options on the menu")
            screenTap(main, container, c[0], c[1])
            check(main.currentState is xyz.znix.xftl.game.SettingsMenuState) { "Options tapped: ${main.currentState?.javaClass?.simpleName}" }
            check(menu.diagnosticLitButton == -1) { "behind the options the menu keeps button ${menu.diagnosticLitButton} lit: the lift darkened it" }
            return "the options open with no menu button lit behind them"
        } finally {
            BrowserEngine.resetInput()
            main.switchToMainMenu()
        }
    }

    // ---- the ship screen ----------------------------------------------------------------------------------------------

    private fun cargoTip(main: MainGame, container: GameContainer, layout: Layout): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val tr = state.translator
        val ship = state.player
        for (c in 0 until xyz.znix.xftl.Ship.CARGO_SLOTS) ship.cargoBlueprints[c] = null
        ship.cargoBlueprints[0] = state.blueprintManager["LASER_BURST_1"] as xyz.znix.xftl.Blueprint
        ship.cargoUpdated()
        val panel = xyz.znix.xftl.game.ShipEquipmentPanel(state, ship)
        panel.diagnosticRelayout()
        val info = xyz.znix.xftl.game.InfoPanel(state)
        info.diagnosticDry = true
        fun tipAfterTap(kind: String): String? {
            val box = panel.diagnosticItemBoxes().first { it.kind == kind && it.item != null }
            panel.mouseClick(xyz.znix.xftl.sys.Input.MOUSE_LEFT_BUTTON, box.x + box.w / 2, box.y + box.h / 2)
            info.frame()
            info.diagnosticTip = null
            panel.drawInfoPanel(info)
            return info.diagnosticTip?.get(tr)
        }
        val cargo = tipAfterTap("cargo")
        val fitted = tipAfterTap("weapon")
        val drag = tr["tip_weapon_drag"]
        check(cargo == drag) { "a weapon tapped in cargo shows the tip \"$cargo\": it says how to equip it" }
        check(fitted != drag) { "a fitted weapon shows the cargo tip" }
        return "cargo tip shown"
    }

    // ---- the crystal's lockdown button --------------------------------------------------------------------------------

    private class Crystal(val g: Game, val crew: CrewCrystal, val room: Room, val other: Room) {
        val ui get() = g.state.shipUI
        val c: xyz.znix.xftl.math.IPoint get() = ui.touchRoomCentre(room)
        val o: xyz.znix.xftl.math.IPoint get() = ui.touchRoomCentre(other)

        /** The 52 px square the button is drawn in. */
        fun look(): ByteArray = BrowserPixels.read(c.x - 26, c.y - 26, 52, 52)

        fun lookChanged(a: ByteArray, b: ByteArray): Boolean = changed(a, b, c.x - 26, c.y - 26, 52, 52) != null

        /** The room the touch layout shows under the finger, once a frame has taken it. */
        fun shown(): Room? {
            g.main.update(g.container, 0f)
            return g.state.hoveredRoom
        }

        /** The crystal alone selected, its lockdown ready, the button drawn. */
        fun select() {
            crew.resetLockdown()
            ui.touchSelected.clear()
            ui.touchSelected += crew
            g.frame()
        }

        val lockedDown: Boolean get() = !crew.lockdownReady
    }

    /** A crystal in the player's largest room (at least two tiles each way), selected and ready; null with Hyperspace. */
    private fun crystalGame(main: MainGame, container: GameContainer): Crystal? {
        if (xyz.znix.xftl.hs.HS.active) return null
        val g = start(main, container)
        val ui = g.state.shipUI
        val ship = g.state.player
        val room = ship.rooms.filter { it.width >= 2 && it.height >= 2 }.maxByOrNull { it.width * it.height }
            ?: error("no room two tiles each way")
        val info = LivingCrewInfo.generateRandom(g.state.blueprintManager["crystal"] as CrewBlueprint, g.state)
        val crew = ship.addCrewMemberInRoom(info, room, false) as CrewCrystal
        val rc = ui.touchRoomCentre(room)
        val other = ship.rooms.maxByOrNull { val p = ui.touchRoomCentre(it); abs(p.x - rc.x) + abs(p.y - rc.y) }!!
        return Crystal(g, crew, room, other).also { it.select() }
    }

    private const val NO_HS = "no button with Hyperspace: its powers sit on the crew panel"

    private fun crystalLook(main: MainGame, container: GameContainer, layout: Layout): String {
        val k = crystalGame(main, container) ?: return NO_HS
        val g = k.g
        val idle = k.look()
        g.touch(TouchRouter.DOWN, k.c.x, k.c.y, 98_000_000L)
        val shownOn = k.shown()
        g.frame()
        val on = k.look()
        g.touch(TouchRouter.MOVE, k.o.x, k.o.y, 98_000_040L)
        g.frame()
        val off = k.look()
        check(k.lookChanged(idle, on)) { "a finger on the lockdown button at (${k.c.x}, ${k.c.y}) leaves it looking as before" }
        check(shownOn == null) { "a finger on the lockdown button shows room ${shownOn?.id}: it shows none" }
        check(!k.lookChanged(idle, off)) { "the finger slid off the lockdown button to (${k.o.x}, ${k.o.y}) leaves it looking pressed" }
        g.touch(TouchRouter.MOVE, k.c.x, k.c.y, 98_000_080L)
        g.frame()
        check(k.lookChanged(idle, k.look())) { "the finger slid back on the lockdown button leaves it looking as before" }
        g.touch(TouchRouter.MOVE, k.o.x, k.o.y, 98_000_120L)
        g.touch(TouchRouter.UP, k.o.x, k.o.y, 98_000_160L)
        g.frame()
        check(!k.lockedDown) { "a finger from the lockdown button lifted on another room locked the crystal's room down" }
        check(k.ui.touchSelected.isEmpty()) { "a finger from the lockdown button lifted on another room kept the selection" }
        check(k.crew.currentSlotPoint.room == k.other) {
            "a finger from the lockdown button lifted on room ${k.other.id} sends the crystal to room ${k.crew.currentSlotPoint.room.id}"
        }
        return "pressed only under the finger; slid off, the lift orders the crystal there"
    }

    private fun crystalSlideOn(main: MainGame, container: GameContainer, layout: Layout): String {
        val k = crystalGame(main, container) ?: return NO_HS
        val g = k.g
        g.touch(TouchRouter.DOWN, k.o.x, k.o.y, 98_100_000L)
        g.touch(TouchRouter.MOVE, k.c.x, k.c.y, 98_100_040L)
        g.touch(TouchRouter.UP, k.c.x, k.c.y, 98_100_080L)
        g.frame()
        check(k.lockedDown) { "a finger from room ${k.other.id} lifted on the lockdown button did not lock the room down" }
        check(k.ui.touchSelected.isEmpty()) { "the lockdown left the crystal selected" }
        return "a lift on the button locks down"
    }

    private fun crystalRoom(main: MainGame, container: GameContainer, layout: Layout): String {
        val k = crystalGame(main, container) ?: return NO_HS
        val g = k.g
        val ship = g.state.player
        val p = g.state.playerShipRenderToScreen((k.room.x + ship.offset.x) * 35 + 3, (k.room.y + ship.offset.y) * 35 + 3)
        check(k.ui.touchRoomOnPlayer(p.x, p.y) == k.room) { "(${p.x}, ${p.y}) is not in the crystal's room" }
        check(p.x <= k.c.x - 26 || p.y <= k.c.y - 26) { "(${p.x}, ${p.y}) is on the lockdown button" }
        g.touch(TouchRouter.DOWN, k.o.x, k.o.y, 98_200_000L)
        g.touch(TouchRouter.MOVE, p.x, p.y, 98_200_040L)
        val shown = k.shown()
        g.touch(TouchRouter.UP, p.x, p.y, 98_200_080L)
        g.frame()
        check(shown == null) { "a finger on the crystal's room beside the button shows room ${shown?.id}: it shows none" }
        check(k.ui.touchSelected.size == 1) { "a lift on the crystal's room beside the button left ${k.ui.touchSelected.size} selected: the crystal stays selected" }
        check(!k.lockedDown) { "a lift beside the button locked the room down" }
        return "the selection stays"
    }

    private fun crystalEdge(main: MainGame, container: GameContainer, layout: Layout): String {
        val k = crystalGame(main, container) ?: return NO_HS
        val g = k.g
        g.tap(k.c.x - 26, k.c.y, 98_300_000L)
        g.frame()
        check(!k.lockedDown) { "a tap 26 left of the button's centre, on its edge, locked the room down" }
        k.select()
        g.tap(k.c.x - 25, k.c.y, 98_300_200L)
        g.frame()
        check(k.lockedDown) { "a tap 25 left of the button's centre did not lock the room down" }
        return "edge at 26 outside, 25 inside"
    }

    // ---- the status bar held -------------------------------------------------------------------------------------------

    private fun statusHold(main: MainGame, container: GameContainer, layout: Layout): String {
        val g = start(main, container)
        val shields = g.state.player.shields ?: error("no shields system")
        check(shields.selectedShieldBars > 0) { "the start's shields give no layer" }
        // places in the status bar's own frame and the tooltip (less "tooltip_") a finger held there shows
        val want = listOf(
            intArrayOf(140, 30) to "hull",
            intArrayOf(330, 30) to "hull",
            intArrayOf(150, 60) to "fuelCount",
            intArrayOf(220, 60) to "missileCount",
            intArrayOf(290, 60) to "droneCount",
            intArrayOf(340, 60) to null,
            intArrayOf(450, 30) to "scrapCount",
            intArrayOf(60, 60) to "shieldDisplay",
            intArrayOf(60, 82) to "energyShieldDisplay",
            intArrayOf(50, 105) to "evadeDisplay",
        )
        val mouse = TouchRouter.Mouse { _, _, _, _ -> }
        var t = 11_000_000L
        val out = ArrayList<String>()
        for ((p, wantKey) in want) {
            val x = statusX() + p[0]
            val y = statusY() + p[1]
            // A mod's piece drawn there (the shelf under the status bar) takes the finger: no status box shows. The
            // finger leaves it cancelled, so the piece is not clicked.
            val piece = g.hud.extras.at(x - TouchMode.hudX, y)
            val key = if (piece != null) null else wantKey
            TouchRouter.route(g.hud, null, TouchRouter.DOWN, 0, x, y, t, mouse)
            TouchRouter.route(g.hud, null, TouchRouter.MOVE, 0, x, y, t + 100, mouse)
            val tip = g.hud.diagnosticStatusTip
            TouchRouter.route(g.hud, null, if (piece != null) TouchRouter.CANCEL else TouchRouter.UP, 0, x, y, t + 200, mouse)
            var n = 0
            while (TouchRouter.afterStep() && n++ < 4) Unit
            main.render(container, graphics)
            val after = g.hud.diagnosticStatusTip
            t += 1000
            val text = (tip as? xyz.znix.xftl.rendering.StandardTooltip)?.getText()
            val wanted = key?.let { g.state.translator["tooltip_$it"] }
            check(text == wanted) {
                "a finger held at (${p[0]}, ${p[1]}) of the status bar shows ${text?.take(30) ?: tip}, not ${key ?: "nothing"}"
            }
            check(after == null) { "the tooltip of (${p[0]}, ${p[1]}) stays after the lift" }
            out += "${p[0]},${p[1]} ${piece?.let { "piece ${it.key}" } ?: key ?: "none"}"
        }
        return out.joinToString()
    }
}
