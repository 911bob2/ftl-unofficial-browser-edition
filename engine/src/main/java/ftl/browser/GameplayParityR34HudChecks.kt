package ftl.browser

import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.crew.CrewCrystal
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.crew.Skill
import xyz.znix.xftl.crew.SkillLevel
import xyz.znix.xftl.game.Button
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.GlowColour
import xyz.znix.xftl.game.HudLayout
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.game.WarningFlasher
import xyz.znix.xftl.hs.render.HsConsole
import xyz.znix.xftl.hs.render.HsHotkeys
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.rendering.DrawProbe
import xyz.znix.xftl.rendering.DrawQueue
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input
import xyz.znix.xftl.systems.MainSystem
import kotlin.math.abs

/**
 * The mouse layout's in-flight HUD against the 1.6.14 code (vanilla, Hyperspace and Multiverse alike):
 *
 * - A. SystemBox::OnRender (0x4d8eb0) draws the power boxes and their marks, then the icon over them.
 * - B. ShipSystem::RenderSystemSymbol (0x63e030): a hacking pulse's icon is s_<name>_blue1 in the middle half of the
 *   0.75 s blink.
 * - C. WarningMessage (0x5d7330 / Start 0x5d7a50 / OnRender 0x5d7690): a 0.66 s flash from its start, bright in the first
 *   half, kept when started again while running.
 * - D. ShipStatus::RenderShields (0x54f490): the warning first, the box red only in the warning's bright half.
 * - E. ShipStatus::RenderEvadeOxygen (0x550ee0): the oxygen warning's line over the evade box.
 * - F. ShipStatus's noMoneyTracker (1.98 s) and flashTracker (0.66 s): the red scrap box and the purple hacked overlays.
 * - G. CrewControl::OnRender (0x504d60): the boxes and their skill-up marks (none for the hovered box and four after it),
 *   the station buttons, then the icons and names; CommandGui::RenderStatic (0x535070) draws it before ShipStatus.
 * - H. The crew selection rectangle once the drag is over 7 px.
 * - I. WeaponBox's charge bar chamfer (0x507590): row top - 1 - i from 1 + i px left of the slot.
 * - J. BatteryBox's constructor (0x4b86d0): the button (-1, +1) from CloakingBox's place.
 * - K. DroneControl::OnLoop (0x54f070): the drone boxes' numbers are slot + 5. WeaponControl / DroneControl re-text
 *   their power message with a colour (SetText 0x5d7890): SYSTEM BROKEN in (253, 84, 70).
 * - L. ShipStatus::OnRender (0x5579a0) / LinkShip (0x550330): the boarding message at (730, 210), noShipShift and
 *   intruderShift by ship.
 * - M, N. FTLButton (OnRender 0x559650, RenderPullout 0x5580d0): one button for the game (its fade and pullout kept when
 *   the buttons are built again), the pullout 320 px a second over 40 px, an off light pulsing its second picture, the
 *   lights off in a hacking pulse.
 * - O, P. CrewBox::OnRender (0x516aa0) / RenderIcon (0x512400) / 0x00512300: the health bar's green from its width, the
 *   low-health flash (1 s, (255, 100, 100), warnings/health_low beside the box), the stun strip over the icon.
 * - Q, R. CrewBox (constructor 0x512750, hit test 0x513b90, GetSkillTooltip 0x47fd20): the power's button row on the
 *   mouse layout, the panel kept open under the mouse, the skill and power tooltips, the health cut to a whole number.
 * - T. SystemControl::MouseMove's SUBSYSTEMS label: MouseControl::LoadTooltip (1.6.9 0x4d7df0) prefixes "tooltip_".
 * - U. CrewBox::RenderCloneDying (0x512690): the red half-alpha overlay from 1 px left of the box, 1 px wider.
 * - S. MouseControl::RenderTooltip (0x4e5ed0): the crew box's static tooltip wrapped at 275 px like any untitled one;
 *   every tooltip 10 px lower while the mouse aims the hacking drone or mind control.
 * - V. HackBox / MindBox / TeleportBox (constructors 0x4b9e70, 0x4b8990, 0x4df170): the super shield message's place
 *   and its 2.31 s.
 * - W. CommandGui::OnLoop (0x536770): the FTL button inactive (grey, no READY!) while the player ship is going down.
 * - X. CombatControl::RenderTarget (0x578950) -> ShipManager::RenderChargeBars (0x4a6e80): the enemy's weapon charge bars
 *   after the whole ship (over its hull, the box's stencil off), ceil(31 * charge) rows (WeaponAnimation 0x461b90).
 * - Y. The enemy's FTL imminent warning pulses with CombatControl's 0.66 s tracker (GetAlphaLevel 0x5bc000).
 * - Z. The cooldown buttons' hit boxes (CloakingBox 0x4e43c0, MindBox 0x4b8990, HackBox 0x4b9e70, BatteryBox 0x4b86d0):
 *   (10, 59 - 12 n) 20 x (7 + 12 n) from the picture's corner; the hack box's drone button (10, 36) 20 x 20 from buttonOffset.
 * - AA. FTLButton (MouseMove 0x55af50, OnRender 0x559650): its hit box, the pullout lights' hover and the tooltips saying
 *   what stops the jump (no fuel, no piloting / no crew, no engines; nothing while charging).
 * - AB. GenericButton::MouseMove (0x58dd90): every HUD button only strictly inside its hit box; the top row's hit boxes.
 * - AC. ShipStatus::OnMouseMove (0x552aa0): the status tooltips' areas, the Zoltan energy shield's tooltip.
 * - AD. SystemBox::MouseMove (0x4e2d20) for the enemy's system boxes.
 * - AE. CombatControl::RenderTarget (0x578950): the target box's lines while the enemy's engines, piloting or oxygen is
 *   hacked (ShipManager::IsSystemHacked2 0x49fc80).
 * - AF. CrewControl::UpdateCrewBoxes (0x5031c0) / CrewMember::CountForVictory (0x755630) / CrewBox::OnLoop (0x513a40):
 *   the boxes in CrewMemberFactory order, a dying crew member's box kept in the cloning colour only while clone_ready.
 * - AG. The touch layout's clone queue portraits at twice their size, sampled nearest.
 * - AH. GenericButton::MouseMove (0x58dd90) as every desktop button's default: the pause menu, the upgrade window.
 */
internal object GameplayParityR34HudChecks {
    private val graphics: Graphics get() = BrowserEngine.diagnosticGraphics()
    private const val W = 1280
    private const val H = 720

    fun run(main: MainGame, container: GameContainer): String {
        val results = ArrayList<String>()
        val failures = ArrayList<String>()
        guarded {
            for ((name, case) in cases) {
                try {
                    results += "$name: " + case(main, container)
                } catch (e: Throwable) {
                    failures += "$name: " + (e.message ?: e::class.simpleName)
                }
            }
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "r34-hud ok: " + results.joinToString("; ")
    }

    private val cases: List<Pair<String, (MainGame, GameContainer) -> String>> = listOf(
        "iconAfterBars" to ::iconAfterBars,
        "iconBlueBlink" to ::iconBlueBlink,
        "warningFlash" to ::warningFlash,
        "shieldsBox" to ::shieldsBox,
        "oxygenWarningOverBox" to ::oxygenWarningOverBox,
        "statusFlash" to ::statusFlash,
        "crewPasses" to ::crewPasses,
        "selectionRect" to ::selectionRect,
        "chargeBarChamfer" to ::chargeBarChamfer,
        "batteryButton" to ::batteryButton,
        "droneNumbers" to ::droneNumbers,
        "brokenWarningColour" to ::brokenWarningColour,
        "intruders" to ::intruders,
        "jumpCarry" to ::jumpCarry,
        "pullout" to ::pullout,
        "crewHealth" to ::crewHealth,
        "crewStrip" to ::crewStrip,
        "crystal" to ::crystal,
        "skillTooltip" to ::skillTooltip,
        "aimTooltip" to ::aimTooltip,
        "subsystemsTooltip" to ::subsystemsTooltip,
        "cloneDying" to ::cloneDying,
        "superShieldWarnings" to ::superShieldWarnings,
        "gameOverJump" to ::gameOverJump,
        "chargeBars" to ::chargeBars,
        "escapeFlash" to ::escapeFlash,
        "powerButtonHitBoxes" to ::powerButtonHitBoxes,
        "jumpTooltips" to ::jumpTooltips,
        "hitBoxEdges" to ::hitBoxEdges,
        "statusTooltipAreas" to ::statusTooltipAreas,
        "enemySystemHover" to ::enemySystemHover,
        "targetHackText" to ::targetHackText,
        "crewBoxOrder" to ::crewBoxOrder,
        "cloneQueueNearest" to ::cloneQueueNearest,
        "defaultStrictHitBox" to ::defaultStrictHitBox,
    )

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
            WarningFlasher.diagnosticClock = 0L
            DrawQueue.probe = null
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

    // ---- helpers ------------------------------------------------------------------------------------------------------

    /** The mouse layout at 1280 x 720 (game coordinates are the frame's), a fresh Kestrel (or [ship]) paused, the mouse away. */
    private fun paused(main: MainGame, container: GameContainer, ship: String = "PLAYER_SHIP_HARD"): InGameState {
        WarningFlasher.diagnosticClock = 0L
        TouchMode.enabled = false
        HudLayout.reset()
        BrowserEngine.diagnosticFrameW = 0
        BrowserEngine.diagnosticFrameH = 0
        BrowserEngine.viewSize(W, H)
        BrowserCanvasShot.size(W, H)
        HudLayout.configure(HudLayout.Mode.ORIGINAL.key, HudLayout.serialize(emptyMap()))
        HudLayout.desktopFrame(W, H).let { BrowserCanvasShot.size(it[0], it[1]) }
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, ship)
        if (!state.isPaused) state.toggleQuickPause()
        state.shipUI.diagnosticSelectCrew(emptyList())
        move(main, container, 1100, 400)
        frame(main, container)
        return state
    }

    private fun move(main: MainGame, container: GameContainer, x: Int, y: Int) {
        BrowserEngine.mouse(x, y, 0, 0); main.update(container, 0f)
    }

    private fun frame(main: MainGame, container: GameContainer, dt: Float = 0f) {
        main.update(container, dt)
        main.render(container, graphics)
    }

    /** One frame ([dt] first), each draw's rectangle (minX, minY, maxX, maxY) in drawing order. */
    private fun probe(main: MainGame, container: GameContainer, dt: Float = 0f): List<FloatArray> {
        main.update(container, dt)
        graphics.flushAll()
        val p = DrawProbe()
        DrawQueue.probe = p
        try {
            main.render(container, graphics)
            graphics.flushAll()
        } finally {
            DrawQueue.probe = null
        }
        p.end()
        return p.rects.map { it.copyOf() }
    }

    private fun near(a: Float, b: Float, tol: Float = 0.6f) = abs(a - b) <= tol

    private fun List<FloatArray>.at(x: Float, y: Float, tol: Float = 0.6f): List<Int> =
        indices.filter { near(this[it][0], x, tol) && near(this[it][1], y, tol) }

    private fun FloatArray.str() = "[${this[0]}, ${this[1]}, ${this[2]}, ${this[3]}]"

    private class Region(val x0: Int, val y0: Int, val x1: Int, val y1: Int)

    private fun read(r: Region): ByteArray = BrowserPixels.read(r.x0, r.y0, r.x1 - r.x0, r.y1 - r.y0)

    /** The largest channel difference between two reads of one region. */
    private fun maxDiff(a: ByteArray, b: ByteArray): Int {
        var m = 0
        for (i in a.indices) {
            if (i % 4 == 3) continue
            m = maxOf(m, abs((a[i].toInt() and 255) - (b[i].toInt() and 255)))
        }
        return m
    }

    /** Where two reads of [r] differ by [limit] or more in a channel, as "x0..x1, y0..y1" (rows as read), or "none". */
    private fun diffBox(a: ByteArray, b: ByteArray, r: Region, limit: Int = 40): String {
        val w = r.x1 - r.x0
        var x0 = Int.MAX_VALUE; var y0 = Int.MAX_VALUE; var x1 = -1; var y1 = -1
        for (i in a.indices) {
            if (i % 4 == 3 || abs((a[i].toInt() and 255) - (b[i].toInt() and 255)) < limit) continue
            val p = i / 4
            val x = r.x0 + p % w
            val y = r.y0 + p / w
            x0 = minOf(x0, x); x1 = maxOf(x1, x); y0 = minOf(y0, y); y1 = maxOf(y1, y)
        }
        return if (x1 < 0) "none" else "$x0..$x1, $y0..$y1"
    }

    private fun pixel(x: Int, y: Int): IntArray = BrowserPixels.read(x, y, 1, 1).let {
        intArrayOf(it[0].toInt() and 255, it[1].toInt() and 255, it[2].toInt() and 255)
    }

    private fun control(state: InGameState, name: String): IntArray =
        state.shipUI.diagnosticControls().firstOrNull { it.first == name }?.second ?: error("no control $name")

    private fun powerOff(state: InGameState, sys: MainSystem) {
        repeat(12) { sys.decreasePower() }
        state.player.updateAvailablePower()
    }

    // ---- A: the icon over the bars ------------------------------------------------------------------------------------

    private fun iconAfterBars(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val box = control(state, "systems:shields")
        val x = box[0] - 3f
        val y = box[1] - 3f
        val rects = probe(main, container)
        val icon = rects.indices.firstOrNull { near(rects[it][0], x - 19) && near(rects[it][1], y - 19) && rects[it][2] - rects[it][0] >= 40 }
            ?: error("no shields icon drawn at (${x - 19}, ${y - 19})")
        // the bottom bar: 16 x 6 at (x + 5, y - 11)
        val bars = rects.indices.filter {
            val r = rects[it]
            r[0] <= x + 13 && r[2] >= x + 13 && r[1] <= y - 8 && r[3] >= y - 8 && r[2] - r[0] <= 30 && r[3] - r[1] <= 30
        }
        check(bars.isNotEmpty()) { "no bottom bar drawn at (${x + 5}, ${y - 11})" }
        check(bars.all { it < icon }) { "the bottom bar (draws $bars) after the icon (draw $icon): SystemBox::OnRender draws the bars first" }
        return "bars ${bars.size} draws before the icon"
    }

    // ---- B: the icon's blue blink -------------------------------------------------------------------------------------

    private fun iconBlueBlink(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val shields = state.player.shields ?: return "no shields"
        val box = control(state, "systems:shields")
        val x = box[0] - 3
        val y = box[1] - 3
        val region = Region(x - 12, y, x + 38, y + 40)
        frame(main, container)
        val calm = read(region)
        shields.hsHackLevel = 2
        var blue = 0
        val seen = StringBuilder()
        repeat(12) {
            frame(main, container, 0.0625f)
            val differs = maxDiff(calm, read(region)) >= 48
            if (differs) blue++
            seen.append(if (differs) 'B' else '.')
        }
        shields.hsHackLevel = 0
        check(blue in 4..7) { "in a hacking pulse the icon was blue in $blue of 12 frames ($seen) over the 0.75 s blink; RenderSystemSymbol: its middle half" }
        return "blue $seen"
    }

    // ---- C: the warning's flash ---------------------------------------------------------------------------------------

    private fun warningFlash(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val w = state.shipUI.diagnosticWarnings.entries.firstOrNull { !it.value.alwaysOn }?.value ?: error("no started warning")
        val base = System.nanoTime()
        fun at(t: Double): Boolean {
            WarningFlasher.diagnosticClock = base + (t * 1e9).toLong()
            w.draw(graphics)
            graphics.flushAll()
            return w.isFlashingHigh
        }
        WarningFlasher.diagnosticClock = base
        w.stop()
        w.startFor(5f)
        val got = StringBuilder()
        val want = StringBuilder()
        fun expect(t: Double, high: Boolean) {
            got.append(if (at(t)) 'H' else 'L')
            want.append(if (high) 'H' else 'L')
        }
        expect(0.0, true); expect(0.1, true); expect(0.32, true); expect(0.34, false); expect(0.5, false)
        expect(0.65, false); expect(0.67, true)
        // started again while running: the flash keeps its phase
        WarningFlasher.diagnosticClock = base + 700_000_000L
        w.startFor(5f)
        expect(0.9, true); expect(1.0, false); expect(1.3, false); expect(1.34, true)
        // stopped and started: the flash starts over
        WarningFlasher.diagnosticClock = base + 2_000_000_000L
        w.stop()
        w.startFor(5f)
        expect(2.1, true); expect(2.4, false); expect(2.7, true)
        w.stop()
        WarningFlasher.diagnosticClock = 0L
        check(got.toString() == want.toString()) { "bright/dim at 0, .1, .32, .34, .5, .65, .67, (restart) .9, 1, 1.3, 1.34, (stop, start at 2) 2.1, 2.4, 2.7: $got, WarningMessage's 0.66 s flash: $want" }
        return "flash $got"
    }

    // ---- D: the shields box and its warning ---------------------------------------------------------------------------

    private fun shieldsBox(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val shields = state.player.shields ?: return "no shields"
        if (shields.energyLevels < 2) return "shields under 2 bars"
        val base = System.nanoTime()
        WarningFlasher.diagnosticClock = base
        shields.dealDamage(shields.energyLevels - 1, 0)
        val region = Region(0, 43, 135, 95)
        frame(main, container)
        val bright = read(region)
        WarningFlasher.diagnosticClock = base + 450_000_000L
        frame(main, container)
        val dim = read(region)
        WarningFlasher.diagnosticClock = base + 750_000_000L
        frame(main, container)
        val again = read(region)
        check(maxDiff(bright, dim) >= 48) { "the shields box looked the same in the warning's dim half (0.45 s): it is red only in the bright half" }
        check(maxDiff(bright, again) <= 2) { "the shields box differs between 0 s and 0.75 s (both bright halves of the 0.66 s flash)" }
        WarningFlasher.diagnosticClock = base
        val rects = probe(main, container)
        val line = rects.indices.firstOrNull { rects[it].let { r -> near(r[0], 150.5f) && near(r[1], 113.5f) && near(r[2], 251.5f) && near(r[3], 115.5f) } }
            ?: error("no shields warning line (151, 114)-(250, 114) drawn")
        val box = rects.indices.firstOrNull { near(rects[it][0], 0f) && near(rects[it][1], 43f) && rects[it][2] >= 100 } ?: error("no shields box at (0, 43)")
        check(line < box) { "the warning's line (draw $line) after the shields box (draw $box): RenderShields draws the warning first" }
        return "red in the bright half, warning first"
    }

    // ---- E: the oxygen warning over the evade box ---------------------------------------------------------------------

    private fun oxygenWarningOverBox(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        if (state.player.oxygen == null || state.player.type.name.contains("ANAEROBIC")) return "no oxygen warning on this ship"
        WarningFlasher.diagnosticClock = System.nanoTime()
        state.player.hsEmptyOxygenTotal()
        frame(main, container)
        val rects = probe(main, container)
        val box = rects.indices.firstOrNull { near(rects[it][0], 1f) && near(rects[it][1], 89f) && rects[it][2] - rects[it][0] >= 90 } ?: error("no evade/oxygen box at (1, 89)")
        val line = rects.indices.firstOrNull { rects[it].let { r -> near(r[0], 115.5f) && near(r[1], 169.5f) && near(r[2], 217.5f) && near(r[3], 171.5f) } }
            ?: error("no oxygen warning line (116, 170)-(216, 170) drawn")
        check(line > box) { "the oxygen warning's line (draw $line) under the evade box (draw $box): RenderEvadeOxygen draws the box first" }
        return "line over the box"
    }

    // ---- F: the status flash ------------------------------------------------------------------------------------------

    private fun statusFlash(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val ship = state.player
        // a start that changes the resources (Multiverse) floats their numbers for 1 s over the scrap box: let them end
        repeat(60) { frame(main, container, 0.05f) }
        WarningFlasher.diagnosticClock = System.nanoTime()
        ship.shields?.hsHackLevel = 2
        ship.engines?.hsHackLevel = 2
        ship.oxygen?.hsHackLevel = 2
        val regions = linkedMapOf(
            "scrap" to Region(377, 0, 505, 55), "shields" to Region(23, 43, 135, 84),
            "evade" to Region(8, 96, 98, 116), "oxygen" to Region(8, 118, 98, 138)
        )
        state.shipUI.playInsufficientScrapAnimation()
        var t = 0
        val reads = LinkedHashMap<Int, Map<String, ByteArray>>()
        for (sample in intArrayOf(2, 9, 15, 22, 27, 35, 42, 49)) {
            while (t < sample) { main.update(container, 0.05f); t++ }
            frame(main, container)
            reads[sample] = regions.mapValues { read(it.value) }
        }
        ship.shields?.hsHackLevel = 0
        ship.engines?.hsHackLevel = 0
        ship.oxygen?.hsHackLevel = 0
        // the reference: 0.45 s, the second half, no red and no purple
        val ref = reads.getValue(9)
        val got = StringBuilder()
        val want = StringBuilder()
        // red scrap while noMoneyTracker runs (1.98 s) in the flash's first half; purple in every first half
        val redAt = setOf(2, 15, 27)
        val purpleAt = setOf(2, 15, 27, 42)
        for ((name, _) in regions) {
            got.append(name).append(' ')
            want.append(name).append(' ')
            for ((sample, r) in reads) {
                if (sample == 9) continue
                val differs = maxDiff(ref.getValue(name), r.getValue(name)) >= 40
                got.append(if (differs) '+' else '.')
                val on = if (name == "scrap") sample in redAt else sample in purpleAt
                want.append(if (on) '+' else '.')
            }
            got.append(' '); want.append(' ')
        }
        check(got.toString() == want.toString()) {
            val at22 = regions.entries.joinToString { (n, r) -> "$n " + diffBox(ref.getValue(n), reads.getValue(22).getValue(n), r) }
            "at 0.10, 0.75, 1.10, 1.35, 1.75, 2.10, 2.45 s after the no-scrap event against 0.45 s (+ red/purple): $got; " +
                "ShipStatus's 0.66 s flashTracker and 1.98 s noMoneyTracker: $want (1.10 s differs at $at22)"
        }
        return got.toString().trim()
    }

    // ---- G: the crew list's passes ------------------------------------------------------------------------------------

    private fun crewPasses(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val ui = state.shipUI
        val crew = ui.touchBoxCrew
        if (crew.size < 2) return "fewer than two crew boxes"
        crew[1].addSkillPoint(Skill.PILOTING)
        check(crew[1].lastTrainedSkill == Skill.PILOTING) { "the second crew did not gain a piloting point" }
        frame(main, container)
        val rects = probe(main, container)
        check(rects.at(97f, 185f).isNotEmpty()) { "no skill-up mark at (97, 185) beside the second box" }
        fun inside(r: FloatArray) = r[0] >= 9.5f && r[1] >= 154.5f && r[2] <= 96.5f && r[3] <= 182.5f
        val first = rects.indexOfFirst { inside(it) }
        val shieldBox = rects.indices.firstOrNull { near(rects[it][0], 0f) && near(rects[it][1], 43f) && rects[it][2] >= 100 } ?: error("no shields box")
        check(first in 0 until shieldBox) { "the first box's first draw ($first) after the shields box ($shieldBox): CrewControl draws before ShipStatus" }
        val baseY = 155 + 30 * (crew.size - 1) + 32 - 7
        val base = rects.at(12f, baseY.toFloat()).firstOrNull() ?: error("no station base at (12, $baseY)")
        check(rects.indices.any { it > base && inside(rects[it]) }) { "nothing of the first box drawn after the station base (draw $base): its icon and name come in later passes" }
        // the first box hovered: its panel, and no mark for it or the four boxes after it
        move(main, container, 50, 168)
        val hovered = probe(main, container)
        check(hovered.at(97f, 185f).none { hovered[it][2] - hovered[it][0] < 40 }) { "the second box's skill-up mark drawn while the first box shows its skills panel" }
        move(main, container, 1100, 400)
        return "boxes before the status, base before the icons, marks skipped under the panel"
    }

    // ---- H: the selection rectangle -----------------------------------------------------------------------------------

    private fun selectionRect(main: MainGame, container: GameContainer): String {
        paused(main, container)
        move(main, container, 900, 300)
        BrowserEngine.mouse(900, 300, 1, Input.MOUSE_LEFT_BUTTON); main.update(container, 0f)
        fun drawn(): Boolean = probe(main, container).at(900f, 300f, 1f).isNotEmpty()
        BrowserEngine.mouse(907, 300, 0, 0)
        val at7 = drawn()
        BrowserEngine.mouse(906, 305, 0, 0)
        val over7 = drawn()
        BrowserEngine.mouse(906, 305, 2, Input.MOUSE_LEFT_BUTTON); main.update(container, 0f)
        check(!at7) { "the rectangle drawn for a 7 px drag" }
        check(over7) { "no rectangle for a drag of (6, 5) (squared 61 over 49)" }
        return "drawn past 7 px"
    }

    // ---- I: the charge bar's chamfer ----------------------------------------------------------------------------------

    private fun chargeBarChamfer(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val ui = state.shipUI
        val rects = probe(main, container)
        var rows = 0
        for (slot in 0 until 4) {
            val cb = ui.diagnosticChargeBar(slot) ?: continue
            val px = cb[0].toFloat()
            val py = cb[1]
            val top = cb[2]
            for (j in 8 downTo -1) {
                val ty = j + top - 7
                if (ty < 0) continue
                val y = (py + ty).toFloat()
                val x0 = px - minOf(8, j + 1)
                check(rects.any { near(it[0], x0, 0.01f) && near(it[1], y, 0.01f) && near(it[2], px + 1, 0.01f) && near(it[3], y + 1, 0.01f) }) {
                    "slot $slot: no chamfer row ($x0, $y)-(${px + 1}, ${y + 1}); WeaponBox's row top - 1 - i starts 1 + i px left of the slot"
                }
                rows++
            }
        }
        check(rows > 0) { "no weapon with a charge bar" }
        return "$rows rows"
    }

    // ---- J, K: the battery button, the drone numbers ------------------------------------------------------------------

    private fun batteryButton(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val ship = state.player
        if (ship.backupBattery == null) ship.systemSlots.firstOrNull { it.system.type == "battery" }?.let { it.room.setSystem(it) }
        val battery = ship.backupBattery ?: return "no battery slot"
        val button = battery.makeExtraButtons(ConstPoint(500, 600)).single()
        val pos = button.pos
        // BatteryBox's hit box (9, 22) 20 x 43 from buttonOffset (517, 531)
        check(pos.x == 526 && pos.y == 553 && button.size.x == 20 && button.size.y == 43) {
            "the battery button's hit box at (${pos.x}, ${pos.y}) ${button.size.x} x ${button.size.y} from a box at (500, 600); BatteryBox: (526, 553) 20 x 43"
        }
        return "(526, 553) 20 x 43"
    }

    private fun droneNumbers(main: MainGame, container: GameContainer): String {
        for (hs in booleanArrayOf(false, true)) for (i in 0 until 3) {
            val n = HsHotkeys.armamentBoxNumber(hs, 4, 3, false, i)
            check(n == i + 5) { "drone box $i numbered $n (hs $hs); DroneControl::OnLoop: ${i + 5}" }
        }
        return "5, 6, 7"
    }

    /** WeaponControl / DroneControl's SetText with a colour: SYSTEM BROKEN red (253, 84, 70), the others white. */
    private fun brokenWarningColour(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val weapons = state.player.weapons ?: return "no weapons"
        val w = state.shipUI.diagnosticWarnings["weaponPower"] ?: error("no weapon power message")
        weapons.dealDamage(weapons.energyLevels, 0)
        state.shipUI.armamentPowerFailed(weapons, 1, w)
        check(w.text == state.translator["warning_system_broken"]) { "a broken weapons system's message reads '${w.text}'" }
        val c = w.textColour
        check(c != null && near(c.r * 255, 253f, 1f) && near(c.g * 255, 84f, 1f) && near(c.b * 255, 70f, 1f)) {
            "SYSTEM BROKEN's text colour ${c?.let { "${it.r * 255}, ${it.g * 255}, ${it.b * 255}" }}; WeaponControl: (253, 84, 70)"
        }
        state.shipUI.armamentPowerFailed(weapons, weapons.energyLevels + 1, w)
        check(w.text == state.translator["warning_needs_upgrade"] && w.textColour == null) { "the needs-upgrade message kept SYSTEM BROKEN's red" }
        w.stop()
        return "red, then white"
    }

    // ---- L: the boarding message --------------------------------------------------------------------------------------

    private fun intruders(main: MainGame, container: GameContainer): String {
        val ships = if (BrowserGameplayParityDiagnostics.modded) listOf("PLAYER_SHIP_HARD" to (0 to 0))
        else listOf("PLAYER_SHIP_HARD" to (0 to 0), "PLAYER_SHIP_FED" to (-100 to 0), "PLAYER_SHIP_CRYSTAL" to (150 to 125))
        val out = ArrayList<String>()
        for ((name, shift) in ships) {
            val state = paused(main, container, name)
            check(state.enemy == null) { "$name: an enemy at the start beacon" }
            frame(main, container)
            val w = state.shipUI.diagnosticWarnings["intruders"] ?: error("no intruders message")
            val x = 730 + shift.first
            val y = WarningFlasher.nativeCentreY(210 + shift.second, w.text.split("\n").size, w.warningWarning)
            check(w.centre.x == x && w.centre.y == y) { "$name: the boarding message at (${w.centre.x}, ${w.centre.y}); ShipStatus: ($x, $y)" }
            out += "$name ($x, $y)"
        }
        return out.joinToString(", ")
    }

    // ---- M, N: the FTL button -----------------------------------------------------------------------------------------

    private fun jumpCarry(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val engines = state.player.engines ?: return "no engines"
        WarningFlasher.diagnosticClock = System.nanoTime()
        val j = control(state, "status:jump")
        val region = Region(j[0] - 15, j[1] - 10, j[0] + 100, j[1] + 80)
        repeat(10) { frame(main, container, 0.05f) }
        powerOff(state, engines)
        frame(main, container, 0.05f)
        frame(main, container)
        val before = read(region)
        state.shipUI.updateButtons()
        frame(main, container)
        val after = read(region)
        val d = maxDiff(before, after)
        check(d <= 2) { "the FTL button changed when the buttons were built again (largest difference $d): the original's one FTLButton keeps its pullout and fade" }
        return "unchanged"
    }

    private fun pullout(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val engines = state.player.engines ?: return "no engines"
        WarningFlasher.diagnosticClock = System.nanoTime()
        val j = control(state, "status:jump")
        val jx = j[0].toFloat()
        val jy = j[1].toFloat()
        val sizes = listOf("img/buttons/FTL/FTL_pullout.png", "img/buttons/FTL/ftl_pullout_red.png").map { state.getImg(it) }
        fun pulloutTop(rects: List<FloatArray>): Float? = rects.firstOrNull { r ->
            near(r[0], jx + 4) && sizes.any { near(r[2] - r[0], it.width.toFloat()) && near(r[3] - r[1], it.height.toFloat()) }
        }?.get(1)
        repeat(3) { frame(main, container, 0.05f) }
        val start = pulloutTop(probe(main, container, 0.05f))
        check(start == null) { "the pullout drawn (top $start) with the pilot and engines working; the Kestrel starts manned" }
        powerOff(state, engines)
        val steps = ArrayList<Float?>()
        var lights = 0
        repeat(3) {
            val rects = probe(main, container, 0.05f)
            val top = pulloutTop(rects)
            steps += top
            if (it == 0 && top != null) lights = rects.at(jx + 45, top + 7 + 10).size
        }
        val want = listOf(jy + 10, jy + 26, jy + 34)
        check(steps.indices.all { steps[it] != null && near(steps[it]!!, want[it]) }) {
            "the pullout's top over three 0.05 s frames with the engines off: $steps; RenderPullout's 320 px a second from -40: $want"
        }
        check(lights == 2) { "the off engine light drew $lights pictures; FTLButton: off1 and off2 at the fade's alpha" }
        // a hacking pulse on powered engines: their light off
        engines.increasePower(); engines.increasePower()
        state.player.updateAvailablePower()
        engines.hsHackLevel = 2
        val rects = probe(main, container, 0.05f)
        val top = pulloutTop(rects)
        engines.hsHackLevel = 0
        check(top != null && near(top, jy + 34)) { "in a hacking pulse on powered engines the pullout's top is $top; it stays out (${jy + 34})" }
        val hacked = rects.at(jx + 45, top + 17).size
        check(hacked == 2) { "the engine light in a hacking pulse drew $hacked pictures; FTLButton shows it off (off1, off2)" }
        return "pullout ${steps.joinToString()}, lights pulse"
    }

    // ---- O, P: the crew box's health and icon -------------------------------------------------------------------------

    private fun crewHealth(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val crew0 = state.shipUI.touchBoxCrew.firstOrNull() ?: return "no crew"
        if (crew0.maxHealth != 100f) return "first crew's maximum health ${crew0.maxHealth}"
        crew0.health = 40f
        frame(main, container)
        val bar = pixel(55, 176)
        check(bar[0] >= 250 && bar[1] in 196..199 && bar[2] <= 4) {
            "the health bar at 40/100 is (${bar.joinToString()}); CrewBox: (255, 19 px / 24.5 = 198, 0)"
        }
        crew0.health = 20f
        val seen = StringBuilder()
        val outline = ArrayList<IntArray>()
        repeat(4) {
            val rects = probe(main, container, 0.25f)
            seen.append(if (rects.at(94f, 150f).isNotEmpty()) 'W' else '.')
            // the outline's bottom row, right of the portrait
            outline += pixel(70, 181)
        }
        check(seen.toString() == "W..W") { "warnings/health_low beside the box over four 0.25 s frames at 20 health: $seen; the 1 s flash's first half: W..W" }
        val red = outline[0]
        check(abs(red[0] - 255) <= 2 && abs(red[1] - 100) <= 2 && abs(red[2] - 100) <= 2) { "the box outline in the flash is (${red.joinToString()}); CrewBox: (255, 100, 100)" }
        crew0.health = 100f
        return "bar green 198, flash $seen"
    }

    private fun crewStrip(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val crew0 = state.shipUI.touchBoxCrew.firstOrNull() ?: return "no crew"
        crew0.stunTime = 5f
        val rects = probe(main, container, 0.1f)
        crew0.stunTime = 0f
        check(rects.any { near(it[0], 19f) && near(it[1], 156f) && near(it[2], 33f) && near(it[3], 170f) }) {
            "no stun strip frame (14 x 14) at (19, 156) over a stunned crew's icon"
        }
        return "stun strip"
    }

    // ---- Q, R: the skills panel -----------------------------------------------------------------------------------------

    private fun crystal(main: MainGame, container: GameContainer): String = BrowserGameplayParityDiagnostics.vanillaOnly("crystal") {
        val state = paused(main, container)
        val ui = state.shipUI
        HsConsole.run(state, "CREW crystal")
        frame(main, container)
        val crystal = state.player.crew.lastOrNull() as? CrewCrystal ?: error("CREW crystal added no crystal")
        val index = ui.touchBoxCrew.indexOfFirst { it === crystal }
        check(index >= 0) { "the crystal has no box" }
        val by = 155 + 30 * index
        crystal.resetLockdown()
        move(main, container, 50, by + 13)
        fun panel(): Boolean = probe(main, container).any { near(it[0], 99f) && near(it[1], by.toFloat()) && near(it[2], 179f) && near(it[3], by + 170f) }
        check(panel()) { "no 170 px skills panel for the crystal (the power's button row on top)" }
        // the panel stays open with the mouse on it; the lockdown button's tooltip and click
        move(main, container, 140, by + 36)
        check(panel()) { "the crystal's skills panel closed with the mouse on it" }
        move(main, container, 130, by + 14)
        val tip = ui.diagnosticCrewBoxTooltip(crystal)
        val ready = state.translator["power_ready"].split("\n")[0]
        check(tip != null && tip.firstOrNull() == ready) { "the lockdown button's tooltip: $tip; CrewBox: $ready" }
        BrowserEngine.mouse(130, by + 14, 1, Input.MOUSE_LEFT_BUTTON); main.update(container, 0f)
        BrowserEngine.mouse(130, by + 14, 2, Input.MOUSE_LEFT_BUTTON); main.update(container, 0f)
        check(!crystal.lockdownReady) { "a click on LOCKDOWN in the crystal's panel did not use the power" }
        // charging: power_not_ready, in MouseControl::RenderTooltip's untitled box (0x4e5ed0) wrapped at 275 px
        move(main, container, 130, by + 14)
        val notReady = ui.diagnosticCrewBoxTooltip(crystal)
        check(notReady == state.translator["power_not_ready"].split("\n")) { "the charging button's tooltip: $notReady" }
        val box = probe(main, container).firstOrNull { near(it[1], by.toFloat()) && it[0] > 150f && it[0] < 260f && it[2] - it[0] > 100f }
        check(box != null && box[2] - box[0] <= 302.5f && box[3] - box[1] >= 57.5f) {
            "the charging tooltip's box ${box?.str()}: wrapped at 275 px it is at most 302 wide and two lines (58 px) high"
        }
        move(main, container, 1100, 400)
        "panel 170, kept open, lockdown tooltip and click, the charging tooltip wrapped (${box[2] - box[0]} x ${box[3] - box[1]})"
    }

    private fun skillTooltip(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val ui = state.shipUI
        val tr = state.translator
        val crew0: LivingCrew = ui.touchBoxCrew.firstOrNull() ?: return "no crew"
        if (crew0 is CrewCrystal) return "a crystal first"
        crew0.health = 45.7f
        crew0.info.skills[Skill.PILOTING] = 0.75f
        crew0.info.skills[Skill.REPAIRS] = 0f
        move(main, container, 50, 168)
        frame(main, container)
        val box = ui.diagnosticCrewBoxTooltip(crew0)
        val health = tr["health"].replace("\\1", "45").replace("\\2", crew0.maxHealth.toInt().toString())
        check(box?.firstOrNull() == health) { "the box's tooltip $box; CrewBox: $health (GetIntegerHealth cuts 45.7 to 45)" }
        val half = Skill.PILOTING.actionsPerLevel(crew0.blueprint)
        if (!BrowserGameplayParityDiagnostics.modded && crew0.blueprint.name == "human") check(half == 13) { "a human's piloting colour takes $half" }
        val points = Math.round(0.75f * half * 2)
        fun want(skill: Skill, level: SkillLevel, current: Int, of: Int): List<String> =
            (tr["${skill.xmlName}_skill_tooltip"].replace("\\1", skill.getDescription(state, level)) + "\n" +
                tr["next_level"].replace("\\1", current.toString()).replace("\\2", of.toString())).split("\n")
        // piloting's row: 3 px into the panel, 18 high
        move(main, container, 140, 167)
        frame(main, container)
        val pilot = ui.diagnosticCrewBoxTooltip(crew0)
        val wantPilot = want(Skill.PILOTING, SkillLevel.PARTIAL, points - half, half)
        check(pilot == wantPilot) { "over the piloting row: $pilot; GetSkillTooltip: $wantPilot" }
        // between the rows: nothing
        move(main, container, 140, 178)
        frame(main, container)
        check(ui.diagnosticCrewBoxTooltip(crew0) == null) { "a tooltip between the piloting and engines rows" }
        // repair's row (the fifth)
        move(main, container, 140, 262)
        frame(main, container)
        val repair = ui.diagnosticCrewBoxTooltip(crew0)
        val wantRepair = want(Skill.REPAIRS, SkillLevel.BASE, 0, Skill.REPAIRS.actionsPerLevel(crew0.blueprint))
        check(repair == wantRepair) { "over the repair row: $repair; GetSkillTooltip: $wantRepair" }
        move(main, container, 1100, 400)
        crew0.health = crew0.maxHealth
        return "health 45, piloting ${points - half}/$half, repair_0"
    }

    // ---- S: MouseControl::RenderTooltip ---------------------------------------------------------------------------------

    /** The tooltip under the mouse 22 px below it, 10 more while the mouse aims mind control (iMindControlling). */
    private fun aimTooltip(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        fun top(): Float? {
            move(main, container, 180, 33)
            frame(main, container, 0.2f)
            return probe(main, container).lastOrNull { near(it[0], 180f) && it[2] - it[0] > 40f && it[1] > 40f && it[1] < 90f }?.get(1)
        }
        val plain = top()
        state.shipUI.mindControlSelected()
        val aiming = try {
            top()
        } finally {
            state.clickEvent = null
            move(main, container, 1100, 400)
        }
        check(plain != null && near(plain, 55f)) { "the hull's tooltip box top at $plain; MouseControl puts it 22 px under the mouse (55)" }
        check(aiming != null && near(aiming, 65f)) { "aiming mind control the hull's tooltip box top at $aiming; RenderTooltip adds 10 (65)" }
        return "hull tooltip top $plain, $aiming aiming"
    }

    /** The SUBSYSTEMS label's tooltip: LoadTooltip's "tooltip_" + "subsystems" (text_tooltips.xml), a real text. */
    private fun subsystemsTooltip(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val text = state.shipUI.subSystemsLabelTooltip.getText()
        val want = state.translator["tooltip_subsystems"]
        check(text == want && !text.startsWith("Could not find")) { "the SUBSYSTEMS label's tooltip reads '$text'; LoadTooltip: '$want'" }
        return "subsystems label text"
    }

    /** A clone's dying overlay on a box at (18, 155), half done: (17, 155) 87 x 13.5. */
    private fun cloneDying(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        graphics.flushAll()
        val p = DrawProbe()
        DrawQueue.probe = p
        try {
            state.shipUI.diagnosticCloneDying(graphics, 18, 155, 0.5f)
            graphics.flushAll()
        } finally {
            DrawQueue.probe = null
        }
        p.end()
        val r = p.rects.singleOrNull() ?: error("the clone-dying overlay made ${p.rects.size} draws")
        check(near(r[0], 17f) && near(r[1], 155f) && near(r[2], 104f) && near(r[3], 168.5f)) {
            "the clone-dying overlay at ${r.str()}; RenderCloneDying: [17, 155, 104, 168.5]"
        }
        return "overlay ${r.str()}"
    }

    /** Each draw's rectangle made by [body] alone. */
    private fun probeDraw(body: () -> Unit): List<FloatArray> {
        graphics.flushAll()
        val p = DrawProbe()
        DrawQueue.probe = p
        try {
            body()
            graphics.flushAll()
        } finally {
            DrawQueue.probe = null
        }
        p.end()
        return p.rects.map { it.copyOf() }
    }

    private fun bounds(rects: List<FloatArray>): FloatArray? = if (rects.isEmpty()) null else floatArrayOf(
        rects.minOf { it[0] }, rects.minOf { it[1] }, rects.maxOf { it[2] }, rects.maxOf { it[3] }
    )

    // ---- V: the super shield refusals ---------------------------------------------------------------------------------

    /**
     * HackBox, MindBox and TeleportBox's super shield message (constructors 0x4b9e70, 0x4b8990, 0x4df170): InitText at
     * (17, -74) from the hack box's base picture (buttonOffset + (0, 2)), (-9, -74) from the mind button's corner and
     * (0, -74) from the teleporter box's corner, centred, flashing, 2.31 s. With a power spot at (500, 600) the box's
     * location is (481, 581): the base pictures sit at (517, 542), (517, 531) and (516, 545).
     */
    private fun superShieldWarnings(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val ship = state.player
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        val enemy = state.enemy ?: error("no enemy ship spawned")
        enemy.nativeSetSuperShield(5)
        check(enemy.superShield > 0) { "the enemy's super shield did not take" }
        ship.weapons?.let { powerOff(state, it) }
        ship.shields?.let { powerOff(state, it) }
        for (name in listOf("hacking", "mind", "teleporter")) {
            if (ship.systems.any { it.codename == name }) continue
            val slot = ship.systemSlots.firstOrNull { it.system.name == name && it.room.system == null } ?: error("no free $name slot")
            slot.room.setSystem(slot)
        }
        val hacking = ship.hacking ?: error("no hacking")
        val mind = ship.mindControl ?: error("no mind control")
        val teleporter = ship.teleporter ?: error("no teleporter")
        for (sys in listOf<MainSystem>(hacking, mind, teleporter)) {
            ship.updateAvailablePower()
            if (sys.powerSelected == 0) sys.increasePower()
        }
        ship.updateAvailablePower()
        for (sys in listOf<MainSystem>(hacking, mind, teleporter)) check(sys.powerSupplied > 0) { "${sys.codename} unpowered" }
        // a crew member in the teleporter room, for the send button
        val crew = ship.crew.filterIsInstance<LivingCrew>().first()
        crew.jumpTo(ship.findSpaceForCrew(teleporter.room!!, AbstractCrew.SlotType.CREW))
        crew.nextTargetPos = null
        teleporter.room!!.updateCrewInRoom()
        ship.update(0f)
        frame(main, container)
        check(teleporter.isSendAvailable) {
            "precondition: no teleport send (locked ${teleporter.isPowerLocked}, power ${teleporter.powerSelected}, " +
                "room crew ${teleporter.room!!.crew.size}, standing ${crew.standingPosition != null})"
        }

        val pp = ConstPoint(500, 600)
        val loc = ConstPoint(pp.x - 19, pp.y - 19)
        class Case(
            val name: String, val key: String, val draw: Button, val click: Button, val base: ConstPoint, val at: ConstPoint,
            val clickAt: ConstPoint
        )
        val hackButtons = hacking.makeExtraButtons(pp)
        val mindButtons = mind.makeExtraButtons(pp)
        val teleButtons = teleporter.makeExtraButtons(pp)
        val cases = listOf(
            Case("hack", "warning_super_shield_hacking", hackButtons.single(), hackButtons.single(),
                ConstPoint(loc.x + 36, loc.y - 41 + 2), ConstPoint(loc.x + 36 + 17, loc.y - 41 + 2 - 74),
                ConstPoint(loc.x + 36 + 20, loc.y - 41 + 46)),
            Case("mind", "warning_super_shield_mind", mindButtons.single(), mindButtons.single(),
                ConstPoint(loc.x + 36, loc.y - 50), ConstPoint(loc.x + 36 - 9, loc.y - 50 - 74),
                ConstPoint(loc.x + 36 + 20, loc.y - 50 + 50)),
            Case("teleport", "warning_super_shield_teleporter", teleButtons[0], teleButtons[1],
                ConstPoint(loc.x + 35, loc.y - 36), ConstPoint(loc.x + 35, loc.y - 36 - 74),
                ConstPoint(teleButtons[1].pos.x + teleButtons[1].size.x / 2, teleButtons[1].pos.y + teleButtons[1].size.y / 2)),
        )
        val out = ArrayList<String>()
        for (c in cases) {
            val t0 = 1_000_000_000_000L
            WarningFlasher.diagnosticClock = t0
            val before = probeDraw { c.draw.draw(graphics) }
            val first = before.firstOrNull() ?: error("${c.name}: the box drew nothing")
            check(near(first[0], c.base.x.toFloat()) && near(first[1], c.base.y.toFloat())) {
                "${c.name}: the base picture at (${first[0]}, ${first[1]}); the box: (${c.base.x}, ${c.base.y})"
            }
            check(!c.click.disabled) { "${c.name}: the button is off (precondition)" }
            check(c.click.mouseDown(Input.MOUSE_LEFT_BUTTON, c.clickAt.x, c.clickAt.y)) {
                "${c.name}: the button refused the click"
            }
            WarningFlasher.diagnosticClock = t0 + 2_300_000_000L
            val shown = probeDraw { c.draw.draw(graphics) }
            val ref = WarningFlasher.atNative(state, c.at.x, c.at.y, c.key, false, GlowColour.WHITE, true)
            ref.startFor(10f)
            val want = bounds(probeDraw { ref.draw(graphics) }) ?: error("the reference message drew nothing")
            val got = bounds(shown.drop(before.size)) ?: error("${c.name}: no super shield message 2.30 s after the refused click")
            check((0 until 4).all { near(got[it], want[it]) }) {
                "${c.name}: the super shield message drawn over ${got.str()}; InitText at (${c.at.x}, ${c.at.y}) centred: ${want.str()}"
            }
            WarningFlasher.diagnosticClock = t0 + 2_320_000_000L
            val after = probeDraw { c.draw.draw(graphics) }
            check(after.size == before.size) { "${c.name}: the super shield message still drawn 2.32 s after the click; InitText: 2.31 s" }
            out += "${c.name} (${c.at.x}, ${c.at.y})"
        }
        return out.joinToString(", ") + ", 2.31 s"
    }

    // ---- W: the FTL button at game over -------------------------------------------------------------------------------

    /** CommandGui::OnLoop (0x536770, its check at 0x536e5d): the FTL button inactive while the player ship is going down (GetIsDying). */
    private fun gameOverJump(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val jump = state.shipUI.jumpButton ?: error("no FTL button")
        state.player.ftlChargeProgress = 1f
        frame(main, container)
        check(jump.statusKey == "ftl_ready") { "precondition: a charged Kestrel's FTL button reads ${jump.statusKey}" }
        val px = jump.pos.x + 9
        val py = jump.pos.y + 31
        val ready = pixel(px, py)
        state.player.nativeDestroyed = true
        try {
            frame(main, container)
            val key = jump.statusKey
            val dead = pixel(px, py)
            check(jump.disabled && key == null) {
                "with the ship going down the FTL button reads $key (inactive ${jump.disabled}); CommandGui::OnLoop: inactive, no READY!"
            }
            check(dead.indices.any { abs(dead[it] - ready[it]) > 30 }) {
                "the FTL button's fill stayed (${ready.joinToString()}) with the ship going down; FTLButton: the inactive grey"
            }
            return "inactive, fill (${ready.joinToString()}) to (${dead.joinToString()})"
        } finally {
            state.player.nativeDestroyed = false
        }
    }

    // ---- X: the enemy's weapon charge bars ----------------------------------------------------------------------------

    /** The bars draw after the enemy's hull; 40 % charged shows ceil(12.4) = 13 rows. */
    private fun chargeBars(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        val enemy = state.enemy ?: error("no enemy ship spawned")
        val weapons = enemy.hardpoints.mapNotNull { it.weapon }
        check(weapons.isNotEmpty()) { "the enemy has no mounted weapon" }
        state.debugFlags.showEverything.set = true
        try {
            for (w in weapons) {
                w.forceSetPowered(true)
                w.timeCharged = 0.4f * w.chargeTime
            }
            frame(main, container)
            for (w in weapons) w.timeCharged = 0.4f * w.chargeTime
            val rects = probe(main, container)
            val hull = rects.indexOfLast { near(it[2] - it[0], enemy.hullWidth.toFloat()) && near(it[3] - it[1], enemy.hullHeight.toFloat()) && it[0] > 600f }
            check(hull >= 0) { "no ${enemy.hullWidth} x ${enemy.hullHeight} enemy hull draw" }
            val boxes = rects.indices.filter { near(rects[it][2] - rects[it][0], 8f) && near(rects[it][3] - rects[it][1], 35f) && rects[it][0] > 600f }
            check(boxes.isNotEmpty()) { "no 8 x 35 charge box drawn for the enemy's weapons" }
            check(boxes.all { it > hull }) { "charge boxes at draws ${boxes.joinToString()}, the enemy hull at $hull; RenderTarget draws the bars after the ship" }
            val bars = boxes.mapNotNull { rects.getOrNull(it + 1) }.filter { near(it[2] - it[0], 4f) }
            check(bars.isNotEmpty() && bars.all { near(it[3] - it[1], 13f) }) {
                "40 % charge bars ${bars.joinToString { (it[3] - it[1]).toString() }} rows high; RenderChargeBar: ceil(31 * 0.4) = 13"
            }
            return "${boxes.size} bars after the hull, 13 rows"
        } finally {
            state.debugFlags.showEverything.set = false
        }
    }

    /** The imminent warning's alpha: full at 0.33 s, out at 0.66 s. */
    private fun escapeFlash(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        val enemy = state.enemy ?: error("no enemy ship spawned")
        val ui = xyz.znix.xftl.game.HostileShipUI(state, enemy)
        val top = ui.escapeFlashAlpha(330_000_000L)
        val end = ui.escapeFlashAlpha(660_000_000L)
        check(near(top, 1f, 0.01f) && near(end, 0f, 0.01f)) {
            "the imminent warning's alpha $top at 0.33 s and $end at 0.66 s; GetAlphaLevel over 0.66 s: 1 and 0"
        }
        return "1 at 0.33 s, 0 at 0.66 s"
    }

    /** Cooldown buttons of 1 to 4 power from a power spot at (500, 600): (527, 590 - 12 n) 20 x (7 + 12 n); hack drone (527, 576) 20 x 20. */
    private fun powerButtonHitBoxes(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val ship = state.player
        val pp = ConstPoint(500, 600)
        val out = ArrayList<String>()
        for (n in 1..4) {
            val b = object : xyz.znix.xftl.game.SystemPowerButton(state, n, pp) {
                override val timeRemaining: Float? get() = null
                override val duration: Float get() = 1f
                override val isOff: Boolean get() = false
                override fun click(button: Int) {}
            }
            check(b.pos.x == 527 && b.pos.y == 590 - 12 * n && b.size.x == 20 && b.size.y == 7 + 12 * n) {
                "the $n-power cooldown button's hit box (${b.pos.x}, ${b.pos.y}) ${b.size.x} x ${b.size.y}; CloakingBox: (527, ${590 - 12 * n}) 20 x ${7 + 12 * n}"
            }
            out += "${b.size.y}"
        }
        if (ship.hacking == null) {
            val slot = ship.systemSlots.firstOrNull { it.system.name == "hacking" && it.room.system == null } ?: error("no free hacking slot")
            slot.room.setSystem(slot)
        }
        val two = object : xyz.znix.xftl.game.SystemPowerButton(state, 2, pp) {
            override val timeRemaining: Float? get() = null
            override val duration: Float get() = 1f
            override val isOff: Boolean get() = false
            override fun click(button: Int) {}
        }
        // strictly inside (GenericButton::MouseMove): x 528..546, y 567..596 for (527, 566) 20 x 31
        val twoIn = two.contains(528, 567) && two.contains(546, 596)
        val twoOut = two.contains(527, 580) || two.contains(530, 566) || two.contains(547, 580) || two.contains(530, 597)
        check(twoIn && !twoOut) {
            "the 2-power cooldown button takes (527, 580) ${two.contains(527, 580)}, (530, 566) ${two.contains(530, 566)}, " +
                "(528, 567) ${two.contains(528, 567)}, (546, 596) ${two.contains(546, 596)}; GenericButton::MouseMove: strictly inside (527, 566) 20 x 31"
        }
        val hack = (ship.hacking ?: error("no hacking")).makeExtraButtons(pp).single()
        val inside = hack.contains(528, 577) && hack.contains(546, 595)
        val outside = hack.contains(527, 580) || hack.contains(530, 576) || hack.contains(547, 590) || hack.contains(530, 596)
        check(inside && !outside) { "the hack box's drone button hit box isn't strictly inside (527, 576) 20 x 20 (HackBox: (10, 36) from (517, 540))" }
        return "heights ${out.joinToString()}, strict edges, hack drone 20 x 20"
    }

    // ---- AA: the FTL button's hit box and tooltips --------------------------------------------------------------------

    /** The tooltip text [b] sets with the mouse at ([x], [y]), or null. */
    private fun tooltipOf(b: Button, x: Int, y: Int): String? {
        b.update(x, y)
        graphics.tooltip = null
        b.draw(graphics)
        graphics.flushAll()
        val t = graphics.tooltip
        graphics.tooltip = null
        return (t as? xyz.znix.xftl.rendering.StandardTooltip)?.getText()
    }

    /**
     * FTLButton (constructor 0x558690, MouseMove 0x55af50, OnRender 0x559650, GetPilotTooltip 0x5583d0, GetEngineTooltip
     * 0x558590): hovered strictly inside (5, 6) 73 x 30 from the button's spot; the tooltip says what stops the jump.
     */
    private fun jumpTooltips(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val ship = state.player
        val jump = state.shipUI.jumpButton ?: error("no FTL button")
        val p = jump.pos
        val tr = state.translator
        val cx = p.x + 40
        val cy = p.y + 20
        val pilotLight = p.x + 20 to p.y + 55
        val engineLight = p.x + 50 to p.y + 55
        ship.ftlChargeProgress = 1f
        val ready = xyz.znix.xftl.rendering.HotkeyDelayedTooltip(state, "jump_button", xyz.znix.xftl.game.VanillaHotkeys.FTL_JUMP).getText()
        val got = ArrayList<String>()
        fun want(name: String, x: Int, y: Int, text: String?) {
            jump.pulloutOffset = 0f
            val t = tooltipOf(jump, x, y)
            check(t == text) { "$name: the FTL button's tooltip '${t?.replace("\n", "\\n")}'; FTLButton::OnRender: '${text?.replace("\n", "\\n")}'" }
            got += name
        }
        try {
            want("charged", cx, cy, ready)
            ship.ftlChargeProgress = 0.5f
            want("charging", cx, cy, null)
            ship.ftlChargeProgress = 1f
            ship.engines?.let { powerOff(state, it) } ?: error("no engines")
            want("engines off, the button", cx, cy, tr["tooltip_jump_noEngines"])
            want("engines off, the engine light", engineLight.first, engineLight.second, tr["tooltip_jump_noEngines"])
            want("engines off, the pilot light", pilotLight.first, pilotLight.second, null)
            val piloting = ship.piloting ?: error("no piloting")
            val away = ship.rooms.first { it.system == null && it !== piloting.room }
            for (c in ship.crew.filterIsInstance<LivingCrew>().filter { it.room === piloting.room }) {
                c.jumpTo(ship.findSpaceForCrew(away, AbstractCrew.SlotType.CREW))
                c.nextTargetPos = null
            }
            piloting.room!!.updateCrewInRoom()
            away.updateCrewInRoom()
            check(!piloting.pilotLight) { "precondition: the pilot is still in the cockpit" }
            want("no pilot, engines off, the button", cx, cy, tr["tooltip_jump_noCrew"] + "\n\n" + tr["tooltip_jump_noEngines"])
            want("no pilot, the pilot light", pilotLight.first, pilotLight.second, tr["tooltip_jump_noCrew"])
            state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
            ship.fuelCount = 0
            want("no fuel at a hostile ship", cx, cy, tr["tooltip_jump_noFuel"])
        } finally {
            jump.update(1100, 400)
        }
        val inside = jump.contains(p.x + 6, cy) && jump.contains(p.x + 77, cy) && jump.contains(cx, p.y + 7) && jump.contains(cx, p.y + 35)
        val outside = jump.contains(p.x + 5, cy) || jump.contains(p.x + 78, cy) || jump.contains(cx, p.y + 6) || jump.contains(cx, p.y + 36)
        check(inside && !outside) { "the FTL button's hit box isn't strictly inside (${p.x + 5}, ${p.y + 6}) 73 x 30" }
        return got.joinToString(", ") + ", hit box strict"
    }

    // ---- AB: the HUD's buttons taken strictly inside their hit boxes --------------------------------------------------

    /** [b] takes the mouse strictly inside ([x], [y]) [w] x [h] and not on its edges (GenericButton::MouseMove 0x58dd90). */
    private fun strictEdges(name: String, b: Button, x: Int, y: Int, w: Int, h: Int) {
        val mx = x + w / 2
        val my = y + h / 2
        val inside = b.contains(x + 1, my) && b.contains(x + w - 1, my) && b.contains(mx, y + 1) && b.contains(mx, y + h - 1)
        val outside = b.contains(x, my) || b.contains(x + w, my) || b.contains(mx, y) || b.contains(mx, y + h)
        check(inside && !outside) {
            "$name (spot ${b.pos.x}, ${b.pos.y}): x $x ${b.contains(x, my)}, ${x + 1} ${b.contains(x + 1, my)}, ${x + w - 1} " +
                "${b.contains(x + w - 1, my)}, ${x + w} ${b.contains(x + w, my)}; y $y ${b.contains(mx, y)}, ${y + 1} ${b.contains(mx, y + 1)}, " +
                "${y + h - 1} ${b.contains(mx, y + h - 1)}, ${y + h} ${b.contains(mx, y + h)}; the original: strictly inside ($x, $y) $w x $h"
        }
    }

    /**
     * The top row (CommandGui::OnInit 0x532090 / OnLoop 0x536770, the store hit box at 0x5368bd: ship (631, 25) 62 x 49, store its TextButton - (6, 9)
     * + (12, 18), options the wrench picture), the door and teleporter buttons ((10, 10) and (10, 33) 20 x 20), the
     * autofire TextButton, the crew station buttons (their pictures) and the weapon box (ArmamentBox 0x50c740: 95 x 39 from
     * 8 px left of the drawn box).
     */
    private fun hitBoxEdges(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val ui = state.shipUI
        val ship = state.player
        // vanilla places: ship (631, 25) 62 x 49 for the spot (632, 29), options (702, 22) 55 x 55 for (709, 29), FTL
        // (536, 35) 73 x 30 for (531, 29); Hyperspace event buttons move the options button right
        val shipB = ui.diagnosticShipButton ?: error("no ship button")
        strictEdges("ship button", shipB, shipB.pos.x - 1, shipB.pos.y - 4, 62, 49)
        // the options hit box is its picture (Button init 0x58e4d0); Multiverse blanks the wrench to 1 x 1, so nothing
        // is strictly inside and its own labelled button takes the place
        val optionsB = ui.diagnosticOptionsButton as? xyz.znix.xftl.game.SimpleButton ?: error("no options button")
        val ow = optionsB.normal.width
        val oh = optionsB.normal.height
        if (ow > 2 && oh > 2) {
            strictEdges("options button", optionsB, optionsB.pos.x - 7, optionsB.pos.y - 7, ow, oh)
        } else {
            val hit = (optionsB.pos.x - 8..optionsB.pos.x + 48).filter { x -> (optionsB.pos.y - 8..optionsB.pos.y + 48).any { optionsB.contains(x, it) } }
            check(hit.isEmpty()) { "the blank ($ow x $oh) options picture's button takes the mouse at x ${hit.first()}..${hit.last()}; Button init: its picture" }
        }
        strictEdges("store button", xyz.znix.xftl.game.Buttons.StoreButton(ConstPoint(709, 29), state) {}, 708, 25, 90, 49)
        val ftlB = ui.jumpButton ?: error("no FTL button")
        strictEdges("FTL button", ftlB, ftlB.pos.x + 5, ftlB.pos.y + 6, 73, 30)
        // the buttons the HUD builds while it draws, before a teleporter is fitted (a new system builds the list again)
        val autofire = ui.diagnosticAutofire ?: error("no autofire button")
        strictEdges("autofire", autofire, autofire.pos.x, autofire.pos.y, autofire.size.x, autofire.size.y)
        val stations = ui.diagnosticStationButtons
        check(stations.size == 2) { "${stations.size} crew station buttons" }
        for ((i, b) in stations.withIndex()) strictEdges("station button ${i + 1}", b, b.pos.x, b.pos.y, b.size.x, b.size.y)
        val box = ui.diagnosticArmamentBoxes.firstOrNull() ?: error("no weapon box")
        strictEdges("weapon box 1", box, box.pos.x - 8, box.pos.y, 95, 39)
        val pp = ConstPoint(500, 600)
        val doors = (ship.doorsSystem ?: error("no doors")).makeExtraButtons(pp)
        strictEdges("door button 1", doors[0], 526, 555, 20, 20)
        strictEdges("door button 2", doors[1], 526, 578, 20, 20)
        if (ship.teleporter == null) {
            val slot = ship.systemSlots.firstOrNull { it.system.name == "teleporter" && it.room.system == null } ?: error("no free teleporter slot")
            slot.room.setSystem(slot)
        }
        val tele = (ship.teleporter ?: error("no teleporter")).makeExtraButtons(pp)
        strictEdges("teleport send", tele[1], 526, 555, 20, 20)
        strictEdges("teleport receive", tele[2], 526, 578, 20, 20)
        return "ship, options, store, FTL, autofire, stations, weapon box, doors, teleporter"
    }

    // ---- AC: ShipStatus's tooltip areas -------------------------------------------------------------------------------

    /**
     * ShipStatus::OnMouseMove (0x552aa0): hull 6..373 x 8..44, shields 7..127 x 51..75, fuel 121..185, missiles 191..252
     * (51..74), scrap 383..503 x 12..44, evade / oxygen 8..97 x 96..115 / 118..137, the Zoltan shield 30..127 x 77..87.
     */
    private fun statusTooltipAreas(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val ship = state.player
        fun tooltipAt(x: Int, y: Int): Boolean {
            move(main, container, x, y)
            frame(main, container)
            return probe(main, container).any { near(it[0], x.toFloat()) && it[2] - it[0] > 40f && near(it[1], y + 22f) }
        }
        val setWas = ship.hsSuperShieldSet
        val points = listOf(
            Triple("hull (6, 9)", 6 to 9, true), Triple("(5, 9)", 5 to 9, false), Triple("hull (373, 30)", 373 to 30, true),
            Triple("(200, 45)", 200 to 45, false), Triple("shields (7, 60)", 7 to 60, true), Triple("(98, 100)", 98 to 100, false),
            Triple("(187, 60)", 187 to 60, false), Triple("(504, 30)", 504 to 30, false), Triple("oxygen (97, 137)", 97 to 137, true),
        )
        try {
            for ((name, at, want) in points) {
                val got = tooltipAt(at.first, at.second)
                check(got == want) { "status tooltip at $name: ${if (got) "shown" else "none"}; ShipStatus::OnMouseMove: ${if (want) "shown" else "none"}" }
            }
            ship.hsSuperShieldSet = 1
            check(tooltipAt(60, 80)) { "no Zoltan shield tooltip at (60, 80) for a ship with a super shield maximum (ShipStatus: energyShieldDisplay)" }
        } finally {
            ship.hsSuperShieldSet = setWas
            move(main, container, 1100, 400)
        }
        return "${points.size} points, Zoltan shield"
    }

    // ---- AD: the enemy system boxes' hover ----------------------------------------------------------------------------

    /** SystemBox::MouseMove (0x4e2d20) from CombatControl: location + 22..41, the box drawn from location + 19. */
    private fun enemySystemHover(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        val ui = xyz.znix.xftl.game.HostileShipUI(state, state.enemy ?: error("no enemy ship spawned"))
        val x = 100
        val y = 200
        val inside = ui.enemySystemHovered(x + 3, y + 10, x, y) && ui.enemySystemHovered(x + 22, y + 10, x, y) &&
            ui.enemySystemHovered(x + 10, y + 3, x, y) && ui.enemySystemHovered(x + 10, y + 22, x, y)
        val outside = ui.enemySystemHovered(x + 2, y + 10, x, y) || ui.enemySystemHovered(x + 23, y + 10, x, y) ||
            ui.enemySystemHovered(x + 10, y + 2, x, y) || ui.enemySystemHovered(x + 10, y + 23, x, y)
        check(inside && !outside) { "the enemy system box's hover isn't x + 3..x + 22, y + 3..y + 22 from its drawn place" }
        return "x + 3..22, y + 3..22"
    }

    // ---- AE: the target box's hacked lines ----------------------------------------------------------------------------

    /**
     * CombatControl::RenderTarget (0x578950) with the player's hacking drone landed on the enemy (IsSystemHacked2 0x49fc80:
     * 1 while the hacking system has power, 2 in the pulse): piloting reads pilot_hacked and current_evasion (its
     * GetNetDodgeFactor), the second line red in the pulse; oxygen reads oxygen_hacked and current_oxygen; engines come first
     * in the title. Not hacked: the class and the relationship.
     */
    private fun targetHackText(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val ship = state.player
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        val enemy = state.enemy ?: error("no enemy ship spawned")
        if (ship.hacking == null) {
            val slot = ship.systemSlots.firstOrNull { it.system.name == "hacking" && it.room.system == null } ?: error("no free hacking slot")
            slot.room.setSystem(slot)
        }
        val hacking = ship.hacking ?: error("no hacking")
        ship.updateAvailablePower()
        if (hacking.powerSelected == 0) hacking.increasePower()
        ship.updateAvailablePower()
        if (hacking.powerSupplied == 0) {
            ship.weapons?.let { w -> repeat(8) { w.decreasePower() } }
            ship.updateAvailablePower()
            hacking.increasePower()
            ship.updateAvailablePower()
        }
        check(hacking.powerSupplied > 0) { "hacking unpowered (precondition)" }
        val ui = state.enemyShipUI ?: error("no target box")
        val t = state.translator
        val plain = xyz.znix.xftl.Constants.SHIP_STATUS_PLAIN
        val red = xyz.znix.xftl.Constants.SHIP_STATUS_HOSTILE
        val pilot = enemy.piloting ?: error("no enemy piloting")
        val oxygen = enemy.oxygen ?: error("no enemy oxygen")
        val engines = enemy.engines ?: error("no enemy engines")
        fun show(l: List<Pair<String, xyz.znix.xftl.rendering.Colour>?>) = l.joinToString(" / ") { it?.first ?: "-" }
        fun arg(key: String, v: String) = t[key].replace("\\1", v)
        val evasion = arg("current_evasion", enemy.evasion.toString())
        val oxygenLine = arg("current_oxygen", kotlin.math.round(enemy.averageOxygen * 100).toInt().toString())
        try {
            val idle = ui.statusLines(true)
            check(idle[1]?.first == arg("combat_relationship", t["hostile"])) { "unhacked: ${show(idle)}; RenderTarget: the class and relationship" }
            pilot.hackedBy = hacking
            frame(main, container)
            val p = ui.statusLines(true)
            check(p[0]?.first == t["pilot_hacked"] && p[1]?.first == evasion && p[1]?.second == plain && p[0]?.second == plain) {
                "pilot hacked: ${show(p)}; RenderTarget: ${t["pilot_hacked"]} / $evasion, both plain"
            }
            pilot.hsHackLevel = 2
            val pulse = ui.statusLines(true)
            check(pulse[1]?.second == red && pulse[0]?.second == plain) { "the pulse leaves the evasion line ${pulse[1]?.second}; RenderTarget: red" }
            pilot.hsHackLevel = 0
            pilot.hackedBy = null
            oxygen.hackedBy = hacking
            val o = ui.statusLines(true)
            check(o[0]?.first == t["oxygen_hacked"] && o[1]?.first == oxygenLine) {
                "oxygen hacked: ${show(o)}; RenderTarget: ${t["oxygen_hacked"]} / $oxygenLine"
            }
            engines.hackedBy = hacking
            val e = ui.statusLines(true)
            check(e[0]?.first == t["engines_hacked"] && e[1]?.first == oxygenLine) {
                "engines and oxygen hacked: ${show(e)}; RenderTarget: ${t["engines_hacked"]} / $oxygenLine"
            }
            return "${show(p)}; pulse red; ${show(o)}; ${show(e)}"
        } finally {
            for (s in listOf(pilot, oxygen, engines)) { s.hackedBy = null; s.hsHackLevel = 0 }
        }
    }

    // ---- AF: the crew boxes' order through death and cloning ----------------------------------------------------------

    /**
     * CrewControl::UpdateCrewBoxes (0x5031c0) lists CrewMemberFactory's crew that count for victory (CountForVictory
     * 0x755630: dead or dying only while clone_ready), in the factory's order; CrewBox::OnLoop (0x513a40) gives a dead or
     * dying, clone_ready crew member the cloning colour. On the Lanius A (a clone bay) the first box stays first, cloning
     * from the frame its crew member starts dying, through the queue, and normal after the clone; on the Kestrel (no clone
     * bay) it goes from that frame.
     */
    private fun crewBoxOrder(main: MainGame, container: GameContainer): String {
        val state = paused(main, container, "PLAYER_SHIP_ANAEROBIC")
        val ship = state.player
        val bay = ship.clonebay ?: error("the Lanius A has no clone bay")
        ship.updateAvailablePower()
        if (bay.powerSelected == 0) bay.increasePower()
        ship.updateAvailablePower()
        check(bay.powerSupplied > 0) { "the clone bay is unpowered (precondition)" }
        val ui = state.shipUI
        fun boxes() = ui.diagnosticCrewBoxes
        fun at(c: LivingCrew) = boxes().indexOfFirst { it.first === c }
        fun cloning(c: LivingCrew) = boxes().firstOrNull { it.first === c }?.second
        val first = boxes().map { it.first }
        check(first.size >= 2) { "${first.size} crew boxes on the Lanius A (precondition)" }
        val victim = first[0]
        val out = ArrayList<String>()
        state.toggleQuickPause()
        try {
            repeat(3) { main.update(container, 0.05f) }
            victim.health = 0f
            main.update(container, 0.05f)
            check(at(victim) == 0 && cloning(victim) == true) {
                "dying: box ${at(victim)} cloning ${cloning(victim)}; CountForVictory / CrewBox::OnLoop: box 0 in the cloning colour"
            }
            var n = 0
            while (victim !in bay.queue && n++ < 200) main.update(container, 0.05f)
            check(victim in bay.queue) { "the crew member never reached the clone queue" }
            check(at(victim) == 0 && cloning(victim) == true) {
                "queued: box ${at(victim)} cloning ${cloning(victim)}; UpdateCrewBoxes: box 0 in the cloning colour"
            }
            out += "dying and queued in box 0"
            n = 0
            while (victim.health <= 0f && n++ < 800) main.update(container, 0.05f)
            check(victim.health > 0f) { "no clone after ${n * 0.05f} s" }
            check(at(victim) == 0 && cloning(victim) == false) {
                "cloned: box ${at(victim)} cloning ${cloning(victim)}; UpdateCrewBoxes: box 0, the normal colour"
            }
            out += "cloned in box 0"
        } finally {
            if (!state.isPaused) state.toggleQuickPause()
        }

        val kestrel = paused(main, container)
        check(kestrel.player.clonebay == null) { "the Kestrel has a clone bay (precondition)" }
        val kBoxes = kestrel.shipUI.diagnosticCrewBoxes.map { it.first }
        val gone = kBoxes[0]
        kestrel.toggleQuickPause()
        try {
            repeat(3) { main.update(container, 0.05f) }
            gone.health = 0f
            main.update(container, 0.05f)
            val left = kestrel.shipUI.diagnosticCrewBoxes.map { it.first }
            check(gone !in left && left.size == kBoxes.size - 1) {
                "no clone bay: the dying crew member's box is ${left.indexOf(gone)} of ${left.size}; CountForVictory: gone"
            }
            out += "no clone bay: gone at once"
        } finally {
            if (!kestrel.isPaused) kestrel.toggleQuickPause()
        }
        return out.joinToString(", ")
    }

    // ---- AG: the touch clone queue's portraits ------------------------------------------------------------------------

    /** The open clone bay box (touch layout): a queued portrait twice its size, sampled nearest: whole 2 x 2 blocks. */
    private fun cloneQueueNearest(main: MainGame, container: GameContainer): String {
        val state = paused(main, container, "PLAYER_SHIP_ANAEROBIC")
        val bay = state.player.clonebay ?: error("the Lanius A has no clone bay")
        val crew = state.player.crew.filterIsInstance<LivingCrew>().first()
        bay.queue.add(crew)
        // No progress fill under the portrait (drawn 1:1, it would show through the portrait's clear pixels).
        val progressWas = bay.cloneProgress to bay.dyingProgress
        bay.cloneProgress = 0f
        bay.dyingProgress = 0f
        try {
            val cx = 300
            val cy = 400
            val w = crew.portraitImage.width * 2
            val h = crew.portraitImage.height * 2
            val r = Region(cx - 31, cy - 30, cx - 31 + w, cy - 30 + h)
            graphics.flushAll()
            graphics.colour = xyz.znix.xftl.rendering.Colour.black
            graphics.fillRect(r.x0 - 4f, r.y0 - 4f, w + 8f, h + 8f)
            bay.touchDrawLargeQueue(state, graphics, cx, cy)
            graphics.flushAll()
            val px = read(r)
            var mixed = 0
            val where = ArrayList<String>()
            val colours = HashSet<Int>()
            for (by in 0 until h step 2) for (bx in 0 until w step 2) {
                val p = IntArray(4) { k ->
                    val i = ((by + k / 2) * w + bx + k % 2) * 4
                    ((px[i].toInt() and 255) shl 16) or ((px[i + 1].toInt() and 255) shl 8) or (px[i + 2].toInt() and 255)
                }
                colours += p[0]
                if (p.any { it != p[0] }) {
                    if (mixed < 3) where += "($bx, $by) " + p.joinToString("/") { Integer.toHexString(it) }
                    mixed++
                }
            }
            check(colours.size > 3) { "the portrait drew ${colours.size} colours (precondition)" }
            check(mixed == 0) { "$mixed of ${(w / 2) * (h / 2)} 2 x 2 blocks mixed (${where.joinToString(", ")}): the portrait is sampled linearly; the original: nearest" }
            return "${(w / 2) * (h / 2)} blocks whole, ${colours.size} colours"
        } finally {
            bay.queue.remove(crew)
            bay.cloneProgress = progressWas.first
            bay.dyingProgress = progressWas.second
        }
    }

    // ---- AH: every desktop button strictly inside ---------------------------------------------------------------------

    /**
     * GenericButton::MouseMove (0x58dd90) for buttons without a box of their own: the pause menu's first TextButton
     * (MenuScreen) and the upgrade window's ACCEPT (TabbedWindow) take the mouse strictly inside; the touch layout keeps the
     * left column and top row.
     */
    private fun defaultStrictHitBox(main: MainGame, container: GameContainer): String {
        val state = paused(main, container)
        val menu = xyz.znix.xftl.game.PauseWindow(state) {}.buttons.firstOrNull() ?: error("no pause menu button")
        strictEdges("pause menu button", menu, menu.pos.x, menu.pos.y, menu.size.x, menu.size.y)
        val window = xyz.znix.xftl.game.ShipWindow(state, state.player, xyz.znix.xftl.game.ShipWindow.Tab.UPGRADES) {}
        val accept = window.buttons.filterIsInstance<xyz.znix.xftl.game.Buttons.BasicButton>().firstOrNull() ?: error("no ACCEPT button")
        strictEdges("upgrade window button", accept, accept.pos.x, accept.pos.y, accept.size.x, accept.size.y)
        TouchMode.enabled = true
        try {
            check(menu.contains(menu.pos.x, menu.pos.y + menu.size.y / 2) && menu.contains(menu.pos.x + menu.size.x / 2, menu.pos.y)) {
                "the touch layout lost the pause menu button's left column or top row"
            }
        } finally {
            TouchMode.enabled = false
        }
        return "pause menu, upgrade window ACCEPT; touch keeps its box"
    }
}
