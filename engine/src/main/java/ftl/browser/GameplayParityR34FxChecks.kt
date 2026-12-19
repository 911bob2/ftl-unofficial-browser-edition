package ftl.browser

import xyz.znix.xftl.AbstractSystem
import xyz.znix.xftl.game.HudLayout
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.ConsoleGlow
import kotlin.math.abs

/**
 * Ship, crew and combat visuals against frames of the original 1.6.14, fixed step:
 *
 * A. Console glow turn. ShipSystem's floor image setup (FTLGame.exe 0x641cd0, dir read at 0x640c80: LEFT 3, DOWN 0,
 *    RIGHT 1, anything else 2) turns a DOWN console's glow by 180 and leaves UP as drawn: the glow images hold the lit
 *    screen in their top rows (glow1.png rows 4-6, columns 4-17, opaque (213,255,253)), drawn at 0.75 over the room
 *    image's screen. Natively: the Kestrel's engines console (layout engines, DOWN) shows (192,230,227) over its screen,
 *    room pixels (9..22, 62..64), in every frame.
 *    Checked: the engines strip (DOWN) and, with a weapon powered, the
 *    weapons console's (layout weapons, UP: unturned).
 * B. Launcher slide. WeaponAnimation::GetSlide (0x460600): short of fully out, a launcher sits back from its mount
 *    against the slide direction by round((1 - progress) * half the frame across that axis), height for up and down,
 *    width for left and right, swapped on a rotated mount. Natively: the Kestrel's unpowered burst laser (23 px frame,
 *    rotated mount, slide down) sits 11 px in. Checked by the launcher's
 *    leading edge (the edge in the slide direction, never under the hull) off and fully out: Kestrel A lower mount
 *    (down, 11), upper mount (up, missiles_1 25 px: 12) and the Slug cruiser's rotated right-sliding mount (frame
 *    height over two).
 * C. Door click: toggled on the left button's release, frames floor(progress * 5) both ways (doorClick).
 * D, E. Console turn (consoleTurn) and typing frames in random order (typingOrder).
 * F. The room under the pointer outlined while crew are selected (crewRoomOutline).
 * G. The floor grid lines black at 0.25 (floorGrid).
 * H. The walking facing and its strip through a corner (walkStrips).
 * I. A door held open for the whole leg through it (doorLeg).
 * J. The hole a lost last shield layer opens, growing from the hit (shieldHole).
 * K. The clone bay's "<species>_clone" strip and gas only while cloning with power (cloneStrip).
 * L. A beam drawn under its own ship's shield bubble, over the other ship (beamLayer).
 * M. The player's flak pieces mark their points on the target with pulsing red discs (flakDiscs).
 * N. A visited beacon's backdrop and planet kept in the original's file, both ways (savedScene).
 * O. The jumping Kestrel's still thruster image over the flash (jumpThrusters).
 * P. The player's wreck lasts 6 s, an enemy's 3 s (wreckTime).
 * Q. Open-all and close-all play "doorOpen" once per door moved, at most 8 times (allDoorsSound).
 * R. A cloaked ship's launchers at half alpha (cloakedLaunchers).
 * S. The hull whole again the moment the cloak ends (decloakHull).
 * T. No suffocation while a clone arrives (cloneArrivalHealth).
 * U. The beam's aiming line, one column per whole pixel from a pixel behind its start, sampled linearly (beamLine).
 * V. The drones system's power hotkey launches the next drone (droneBoxPower).
 * W. A console drawn as computer1.png shows its lit screen (computerGlow).
 * X. One crew member's FakeClose turns a door back with "doorClose" while another still walks through (doorGroup).
 * Y. A weaponArt that names no weaponAnim draws the weaponAnim "default" (weaponArtFallback).
 * Z. A saboteur aims at its room's centre and fires there with its race's sound (saboteurShots).
 * AA. "shieldsDown" only when the last layer goes, by a hit or by power (shieldsDownLast).
 * BB. A shot that missed at the shield plays its miss sound once, not again at its target point (missOnce).
 * CC. A body the shield stops plays its own hitShieldSound: an asteroid's hitShield1-3 (asteroidShieldSound).
 * DD. The jump flash runs along the rooms' box (ShipGraph::shipBox), not the hull image (jumpFlashBox).
 * EE. The wreck's explosions start inside the rooms' box, the layout offset included (wreckBox).
 * FF. The jump flash's star sampled nearest inside the jump's zoom, not smoothed (jumpFlashPixels).
 * GG. The jump's zoomed scene (planet, fleet, asteroids, the player's bubble) sampled nearest, the player's hull
 *     linear (jumpSceneNearest).
 * HH. Scaled ship effects sampled nearest: the wreck's double-size blasts, the bubble growing as the first layer
 *     charges, nebula clouds, the repair drone's waves (scaledEffectsNearest).
 * II. Every ship's shield ellipse is its layout's; the vanilla player's bubble image drawn at its own size about the
 *     ellipse's centre (shieldEllipse).
 * JJ. The typing frames' picks draw from VisualRandom, never from the combat or the generation stream (typingStreams).
 */
internal object GameplayParityR34FxChecks {
    fun run(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        // one seed for every run: the cases' random draws (crew names, flak spreads) are the same each time
        BrowserRandom.restore("34")
        NativeRandom.restore("34")
        val results = ArrayList<String>()
        val failures = ArrayList<String>()
        fun case(name: String, block: () -> String) {
            try {
                results += block()
            } catch (e: Throwable) {
                failures += "$name: " + (e.message ?: e::class.simpleName)
            }
        }
        val touch = TouchMode.enabled
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        try {
            case("glow down") { BrowserGameplayParityDiagnostics.vanillaOnly("glow down") { glowDown(main, container, graphics) } }
            case("glow up") { BrowserGameplayParityDiagnostics.vanillaOnly("glow up") { glowUp(main, container, graphics) } }
            // a mod's Kestrel may carry other launchers: the rule's numbers, not the vanilla ones
            val modded = BrowserGameplayParityDiagnostics.modded
            case("slide kestrel lower") { slide(main, container, graphics, "PLAYER_SHIP_HARD", 1, if (modded) null else 11) }
            case("slide kestrel upper") { slide(main, container, graphics, "PLAYER_SHIP_HARD", 0, if (modded) null else 12) }
            case("slide slug right") { slide(main, container, graphics, "PLAYER_SHIP_JELLY", -1, null) }
            case("door click") { doorClick(main, container) }
            case("console turn") { BrowserGameplayParityDiagnostics.vanillaOnly("console turn") { consoleTurn(main, container) } }
            case("typing order") { BrowserGameplayParityDiagnostics.vanillaOnly("typing order") { typingOrder(main, container) } }
            case("walk strips") { walkStrips(main, container) }
            case("door held for the leg") { doorLeg(main, container) }
            case("crew room outline") { crewRoomOutline(main, container, graphics) }
            case("floor grid") { floorGrid(main, container, graphics) }
            case("shield hole") { shieldHole(main, container, graphics) }
            case("clone strip") { cloneStrip(main, container, graphics) }
            case("beam layer") { beamLayer(main, container) }
            case("flak discs") { flakDiscs(main, container, graphics) }
            case("saved scene") { BrowserGameplayParityDiagnostics.vanillaOnly("saved scene") { savedScene(main, container) } }
            case("jump thrusters") { BrowserGameplayParityDiagnostics.vanillaOnly("jump thrusters") { jumpThrusters(main, container, graphics) } }
            case("wreck time") { wreckTime(main, container) }
            case("all doors sound") { allDoorsSound(main, container) }
            case("cloaked launchers") { cloakedLaunchers(main, container, graphics) }
            case("decloak hull") { decloakHull(main, container) }
            case("clone arrival health") { cloneArrivalHealth(main, container) }
            case("beam line") { beamLine(main, container, graphics) }
            // the hotkey is vanilla's default (Hyperspace may give the key to one of its own)
            case("drone box power") { BrowserGameplayParityDiagnostics.vanillaOnly("drone box power") { droneBoxPower(main, container) } }
            case("computer glow") { computerGlow(main, container, graphics) }
            case("door group") { doorGroup(main, container) }
            case("weapon art fallback") { weaponArtFallback(main, container) }
            case("saboteur shots") { saboteurShots(main, container) }
            case("shields down last") { shieldsDownLast(main, container) }
            case("miss once") { missOnce(main, container) }
            case("asteroid shield sound") { asteroidShieldSound(main, container) }
            case("jump flash box") { jumpFlashBox(main, container) }
            case("wreck box") { wreckBox(main, container) }
            case("jump flash pixels") { jumpFlashPixels(main, container, graphics) }
            case("jump scene nearest") { jumpSceneNearest(main, container, graphics) }
            case("scaled effects nearest") { scaledEffectsNearest(main, container, graphics) }
            case("shield ellipse") { shieldEllipse(main, container, graphics) }
            case("typing streams") { typingStreams(main, container) }
        } finally {
            TouchMode.enabled = touch
            HudLayout.reset()
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserCanvasShot.size(shotWas[0], shotWas[1])
            BrowserEngine.resetInput()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "r34-fx ok: " + results.joinToString("; ")
    }

    /** A game at the start beacon in the mouse layout on a 1280 x 720 canvas. */
    private fun game(main: MainGame, container: GameContainer, ship: String = "PLAYER_SHIP_HARD"): InGameState {
        TouchMode.enabled = false
        HudLayout.reset()
        BrowserEngine.viewSize(1280, 720)
        BrowserCanvasShot.size(1280, 720)
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, ship)
        state.shipUI.diagnosticCloseWindow()
        main.update(container, 0f)
        return state
    }

    private fun px(a: ByteArray, i: Int) = intArrayOf(a[i].toInt() and 255, a[i + 1].toInt() and 255, a[i + 2].toInt() and 255)

    /** The glow strip of [system]'s console: glow1's lit rows 4-6 (turned 180: 9-11), columns 4-17, must show (192,230,227). */
    private fun strip(main: MainGame, container: GameContainer, graphics: Graphics, state: InGameState, system: AbstractSystem, dir: String): String {
        val glow = ConsoleGlow.of(state, system) ?: error("no console glow for ${system.codename}")
        check(glow.dir == dir) { "${system.codename}'s layout glow faces ${glow.dir}, not $dir" }
        check(ConsoleGlow.level(system) >= 1) { "${system.codename}'s console is not lit (level ${ConsoleGlow.level(system)})" }
        val room = system.room ?: error("${system.codename} has no room")
        main.render(container, graphics)
        val o = state.playerShipOffsetPoint
        val rows = if (dir == "DOWN") 9 else 4
        val x = o.x + room.offsetX + glow.x + 4
        val y = o.y + room.offsetY + glow.y + rows
        val p = BrowserPixels.read(x, y, 14, 3)
        val want = intArrayOf(192, 230, 227)
        var bad = 0
        var first = ""
        for (i in p.indices step 4) {
            // the lit strip's outer row is two pixels narrower (rounded corners: the original's rows 372 and 316 of the
            // engines and weapons strips light 12 of the 14 columns), so the end columns are not checked
            if ((i / 4) % 14 == 0 || (i / 4) % 14 == 13) continue
            val c = px(p, i)
            if ((0..2).any { abs(c[it] - want[it]) > 4 }) {
                if (bad++ == 0) first = "(${x + (i / 4) % 14},${y + (i / 4) / 14}) is (${c[0]},${c[1]},${c[2]})"
            }
        }
        check(bad == 0) { "$bad of 36 pixels of the ${system.codename} console's glow strip are not the lit screen (192,230,227): $first" }
        return "${system.codename} glow strip lit ($dir)"
    }

    private fun glowDown(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val state = game(main, container)
        val engines = state.player.engines ?: error("no engines")
        return strip(main, container, graphics, state, engines, "DOWN")
    }

    private fun glowUp(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val state = game(main, container)
        val weapons = state.player.weapons ?: error("no weapons")
        weapons.increasePower()
        main.update(container, 0f)
        return strip(main, container, graphics, state, weapons, "UP")
    }

    /**
     * The launcher on mount [mount] (-1: the first mount with a weapon and a left/right slide) off (slide 0) and fully
     * out (slide 1): its leading edge in the slide direction must move by [want] (null: half the frame across the axis).
     */
    private fun slide(main: MainGame, container: GameContainer, graphics: Graphics, ship: String, mount: Int, want: Int?): String {
        val state = game(main, container, ship)
        val hps = state.player.hardpoints
        val hp = (if (mount >= 0) hps.getOrNull(mount) else hps.firstOrNull { it.weapon != null && it.spec.slide != null && it.spec.slide.x != 0 })
            ?: if (BrowserGameplayParityDiagnostics.modded) return "$ship: no such launcher in this data" else error("$ship: no weapon on a left/right sliding mount")
        val weapon = hp.weapon ?: if (BrowserGameplayParityDiagnostics.modded) return "$ship: no launcher on mount $mount in this data" else error("$ship: no weapon on mount $mount")
        val dir = hp.spec.slide ?: error("$ship: mount $mount does not slide")
        val sheet = weapon.animation.sheet
        val across = if ((dir.x == 0) == hp.spec.rotate) sheet.frameWidth else sheet.frameHeight
        val expect = want ?: (across / 2)
        val o = state.playerShipOffsetPoint
        val w = 1280
        val h = 600
        val slideWas = weapon.slide
        fun shot(slide: Float?): ByteArray {
            if (slide == null) hp.weapon = null else weapon.slide = slide
            try {
                main.render(container, graphics)
                return BrowserPixels.read(0, 0, w, h)
            } finally {
                hp.weapon = weapon
                weapon.slide = slideWas
            }
        }
        val bare = shot(null)
        // only around the mount: the HUD changes with the weapon list too, and other pictures move between frames
        val mx = o.x + hp.spec.position.x
        val my = o.y + hp.spec.position.y
        var at = ""
        fun edge(a: ByteArray): Int {
            var best = if (dir.x + dir.y > 0) Int.MIN_VALUE else Int.MAX_VALUE
            var n = 0
            for (i in a.indices step 4) {
                val px = (i / 4) % w
                val py = (i / 4) / w
                if (abs(px - mx) > 70 || abs(py - my) > 90) continue
                val d = abs((a[i].toInt() and 255) - (bare[i].toInt() and 255)) + abs((a[i + 1].toInt() and 255) - (bare[i + 1].toInt() and 255)) +
                    abs((a[i + 2].toInt() and 255) - (bare[i + 2].toInt() and 255))
                if (d <= 12) continue
                n++
                val v = if (dir.x != 0) px else py
                val better = if (dir.x + dir.y > 0) v > best else v < best
                if (better) { best = v; at = "($px,$py)" }
            }
            check(n > 0) { "$ship mount ${hps.indexOf(hp)}: the launcher drew nothing" }
            return best
        }
        val off = edge(shot(0f))
        val offAt = at
        val out = edge(shot(1f))
        val moved = abs(out - off)
        val axis = if (dir.x != 0) "x" else "y"
        check(moved == expect) {
            "$ship mount ${hps.indexOf(hp)} (${weapon.type.name}, ${sheet.frameWidth}x${sheet.frameHeight}, rotate ${hp.spec.rotate}, slide $dir): " +
                "the launcher's leading $axis edge moves $moved px from off to out, GetSlide gives $expect (ship at ${o.x},${o.y}, mount at $mx,$my; edge off $offAt, out $at)"
        }
        return "$ship mount ${hps.indexOf(hp)} slides $moved px ($dir)"
    }

    /**
     * C. A left click toggles a door on the release (CrewControl::LButtonUp 0x502dd0; the press, 0x5028c0, only starts
     *    the crew selection), and the door shows frame floor(progress * 5) of its 0.2 s animation. Natively
     *    the frame changes 3, 5, 8 and 10 game frames after the release, opening and closing.
     */
    private fun doorClick(main: MainGame, container: GameContainer): String {
        val state = game(main, container)
        val door = state.player.doors.firstOrNull { !it.isAirlock && !it.open && it.level > 0 } ?: error("no closed inner door")
        val o = xyz.znix.xftl.math.Point(0, 0)
        state.convertScreenToPlayerShip(o)
        val offset = xyz.znix.xftl.math.ConstPoint(-o.x, -o.y)
        val x = door.pixelCentre.x + offset.x
        val y = door.pixelCentre.y + offset.y
        val ui = state.shipUI
        val left = xyz.znix.xftl.sys.Input.MOUSE_LEFT_BUTTON
        ui.updateUI(x, y, offset)
        ui.mouseClick(left, x, y, offset)
        check(!door.open) { "the door at (${door.pixelCentre.x},${door.pixelCentre.y}) opened on the left button's press; the original opens it on the release" }
        ui.mouseUp(left, x, y, offset)
        check(door.open) { "the door at (${door.pixelCentre.x},${door.pixelCentre.y}) stayed shut after the left button's release" }
        val opening = (1..12).map { door.stepAnimation(1f / 60f); door.sheetFrame }
        val wantOpening = listOf(0, 0, 1, 1, 2, 2, 2, 3, 3, 4, 4, 4)
        check(opening == wantOpening) { "opening door frames over 12 game frames $opening, the original's $wantOpening" }
        ui.updateUI(x, y, offset)
        ui.mouseClick(left, x, y, offset)
        ui.mouseUp(left, x, y, offset)
        check(!door.open) { "the second click and release left the door open" }
        val closing = (1..12).map { door.stepAnimation(1f / 60f); door.sheetFrame }
        val wantClosing = listOf(4, 4, 3, 3, 2, 2, 2, 1, 1, 0, 0, 0)
        check(closing == wantClosing) { "closing door frames over 12 game frames $closing, the original's $wantClosing" }
        return "door toggles on the release, frames $opening / $closing"
    }

    /**
     * D. Console turn (AbstractCrew.consoleTurn: bActiveManning set after the crew's loop, the typing flag copied after
     *    the animation's update). Natively (weapons powered with the crew at its UP console): the loop
     *    of the power stands as before, the next stands facing up (walk strip, first frame), typing from the one after,
     *    another frame from the 14th loop. Stopping (power off; not in the recorded run): types on, types facing down
     *    for one loop, then stands.
     */
    private fun consoleTurn(main: MainGame, container: GameContainer): String {
        val state = game(main, container)
        if (state.isPaused) state.toggleQuickPause()
        val weapons = state.player.weapons ?: error("no weapons")
        val dt = 1f / 60f
        repeat(8) { weapons.decreasePower() }
        repeat(30) { state.updateGameState(dt) }
        val crew = weapons.room?.crew?.firstOrNull { it.currentAction == xyz.znix.xftl.crew.AbstractCrew.Action.IDLE }
            ?: error("no crew member stands idle at the unpowered weapons console")
        fun seen() = "${crew.icon.spec.name.substringAfter('_')}:${crew.icon.frame}"
        weapons.increasePower()
        val on = (1..15).map { state.updateGameState(dt); seen() }
        val stand = on[0]
        check(!stand.startsWith("type_") && !stand.startsWith("walk_")) { "power on: the crew member's first loop shows $stand, the original still stands as before" }
        val next = on[13]
        val wantOn = listOf(stand, "walk_up:0") + List(11) { "type_up:0" } + listOf(next, next)
        check(on == wantOn && next.startsWith("type_up:") && next != "type_up:0") {
            "power on: crew animation per loop $on, the original's $stand, walk_up:0, 11 x type_up:0, then another typing frame twice"
        }
        repeat(8) { weapons.decreasePower() }
        val off = (1..3).map { state.updateGameState(dt); seen() }
        check(off[0].startsWith("type_up:") && off[1].startsWith("type_down:") && off[2] == stand) {
            "power off: crew animation per loop $off, the original types on, types facing down for one loop, then stands ($stand)"
        }
        return "console turn on $on, off $off"
    }

    /**
     * E. Typing frames in random order (FTLAnimation.randomFrames). Natively every 11 or 12
     *    loops a typing frame other than the one shown, in no fixed order (C D A C, A C B A, A C D B).
     *    Checked over 1200 loops: frames held 11 or 12 loops, never repeated, all four seen, at most 60 % of
     *    the changes to the next frame in order (a third of them by chance).
     */
    private fun typingOrder(main: MainGame, container: GameContainer): String {
        val state = game(main, container)
        if (state.isPaused) state.toggleQuickPause()
        val weapons = state.player.weapons ?: error("no weapons")
        val dt = 1f / 60f
        repeat(8) { weapons.decreasePower() }
        repeat(30) { state.updateGameState(dt) }
        val crew = weapons.room?.crew?.firstOrNull { it.currentAction == xyz.znix.xftl.crew.AbstractCrew.Action.IDLE }
            ?: error("no crew member stands idle at the unpowered weapons console")
        weapons.increasePower()
        val runs = ArrayList<IntArray>() // typing frame, loops shown
        repeat(1200) {
            state.updateGameState(dt)
            if (crew.icon.spec.name.endsWith("_type_up")) {
                val f = crew.icon.frame
                if (runs.isNotEmpty() && runs.last()[0] == f) runs.last()[1]++ else runs += intArrayOf(f, 1)
            }
        }
        val inner = runs.drop(1).dropLast(1)
        check(inner.size > 60 && inner.all { it[1] == 11 || it[1] == 12 }) {
            "typing: frames held ${inner.map { it[1] }.distinct()} loops, the original's 0.75 s strip of 4 changes its frame every 11 or 12 loops, to a new one"
        }
        val inOrder = (1 until runs.size).count { runs[it][0] == (runs[it - 1][0] + 1) % 4 }
        check(inOrder * 10 < (runs.size - 1) * 6 && runs.map { it[0] }.toSet().size == 4) {
            "typing: ${runs.size - 1} frame changes, $inOrder of them to the next frame in order (${runs.take(12).map { it[0] }}...); the original picks a random other frame"
        }
        return "typing ${runs.size - 1} frame changes, $inOrder in order"
    }

    /**
     * JJ. The typing frames' picks (E) only show. The original takes them from its one stream, random32 (Animation::
     *     Update 0x5bb8e0); the port keeps that stream for generation (NativeRandom), combat on BrowserRandom and what
     *     only shows on VisualRandom. On BrowserRandom, every loop of a crew member typing would move the combat stream:
     *     each new game's settling loops would shift the seeds of the later gameplay-parity steps (vanilla events: the
     *     asteroid event's beacon a nebula, no REPAIR_STATION). Checked: a typing strip run for 1200 loops (about 100
     *     frame changes) leaves both streams as they were.
     */
    private fun typingStreams(main: MainGame, container: GameContainer): String {
        val state = game(main, container)
        val strip = state.animations.crewStrip("human_type_up").startLooping(state).also { it.randomFrames = true }
        val combat = BrowserRandom.snapshot()
        val generation = NativeRandom.snapshot()
        var changes = 0
        var last = strip.frame
        repeat(1200) {
            strip.update(1f / 60f)
            if (strip.frame != last) changes++
            last = strip.frame
        }
        check(changes > 60 && BrowserRandom.snapshot() == combat && NativeRandom.snapshot() == generation) {
            "typing strip: $changes frame changes in 1200 loops moved the combat stream ${BrowserRandom.snapshot() != combat}, " +
                "the generation stream ${NativeRandom.snapshot() != generation}; its picks only show (VisualRandom)"
        }
        return "typing streams: $changes frame changes, both streams as they were"
    }

    /**
     * F. CrewControl::MouseMove (0x5052c0) selects the player ship's room under the pointer while crew are selected and
     *    no press is held, and Room::OnRenderHighlight draws it: 3 px (255,255,0) and 1 px (255,188,0) inside the
     *    walls. Natively (a crew member sent to the room the pointer rests on): columns 772-774 yellow,
     *    775 orange next to the wall.
     */
    private fun crewRoomOutline(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val state = game(main, container)
        val crew = state.player.crew.firstOrNull { it.mode == xyz.znix.xftl.crew.AbstractCrew.SlotType.CREW } ?: error("no crew")
        val room = state.player.rooms.firstOrNull { r -> r != crew.room && r.height >= 2 && state.player.crew.none { it.room == r } }
            ?: error("no empty room of two rows")
        // the ship's place on the screen is set by the first render
        main.render(container, graphics)
        val o = state.playerShipOffsetPoint
        val cx = o.x + room.offsetX + room.pixelWidth / 2
        val cy = o.y + room.offsetY + room.pixelHeight / 2
        fun edge(): List<String> {
            BrowserEngine.mouse(cx, cy, 0, 0)
            main.update(container, 0f)
            main.render(container, graphics)
            val p = BrowserPixels.read(o.x + room.offsetX, cy, 7, 1)
            return (0 until 7).map { px(p, it * 4).joinToString(",") }
        }
        try {
            val plain = edge()
            state.shipUI.diagnosticSelectCrew(listOf(crew))
            val selected = edge()
            val want = listOf("255,255,0", "255,255,0", "255,255,0", "255,188,0")
            check(selected.subList(2, 6) == want && plain.subList(2, 6) != want) {
                "room ${room.id}'s left edge, pixels 0-6 in from its corner: crew selected $selected, none selected $plain; " +
                    "the original outlines the room under the pointer while crew are selected (2-4 yellow, 5 orange)"
            }
            return "room ${room.id} outlined under the pointer with crew selected: ${selected.subList(2, 6)}"
        } finally {
            state.shipUI.diagnosticSelectCrew(emptyList())
            BrowserEngine.mouse(0, 0, 0, 0)
        }
    }

    /**
     * G. Ship::OnInit's grid line primitive (0x496720): black at 0.25 over the floor. Natively: (172,169,164) over
     *    (230,226,219) in every frame of the original's recording.
     */
    private fun floorGrid(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val state = game(main, container)
        val room = state.player.rooms.firstOrNull { r -> r.system == null && r.width >= 2 && state.player.crew.none { it.room == r } }
            ?: error("no empty room without a system two cells wide")
        // Drawn and read twice at most: a first frame can read (55,55,55) for both pixels
        // while the page settles its canvas under the probe; the second frame is the one judged.
        var x = 0
        var y = 0
        var line = IntArray(3)
        var floor = IntArray(3)
        for (attempt in 0 until 2) {
            main.render(container, graphics)
            val o = state.playerShipOffsetPoint
            x = o.x + room.offsetX + 34
            y = o.y + room.offsetY + 12
            line = px(BrowserPixels.read(x, y, 1, 1), 0)
            floor = px(BrowserPixels.read(x - 6, y, 1, 1), 0)
            if (floor.contentEquals(intArrayOf(230, 226, 219))) break
        }
        val want = intArrayOf(172, 169, 164)
        check(floor.contentEquals(intArrayOf(230, 226, 219)) && (0..2).all { abs(line[it] - want[it]) <= 1 }) {
            "room ${room.id}'s grid line at ($x,$y) is (${line.joinToString(",")}) over floor (${floor.joinToString(",")}); " +
                "the original's black at 0.25 gives (172,169,164) over (230,226,219)"
        }
        return "grid line (${line.joinToString(",")})"
    }
    /**
     * H. CrewAnimation::SetDirection (0x47e550) faces right or left only for a step wider than tall (a tie faces up or
     *    down), and the walk strip of a facing runs on while the facing stays (Start(false) keeps its time, 0x482420).
     *    Natively: down-right (29, 28) then right through a corner, the strip ran on (frames 0 1 2 3,
     *    15 loops each).
     */
    private fun walkStrips(main: MainGame, container: GameContainer): String {
        val state = game(main, container)
        if (state.isPaused) state.toggleQuickPause()
        val dt = 1f / 60f
        val crew = state.player.crew.firstOrNull { it.mode == xyz.znix.xftl.crew.AbstractCrew.SlotType.CREW } ?: error("no crew")
        // an empty room of 2 x 2 cells, from its top-left cell: every step below stays inside it
        val room = state.player.rooms.firstOrNull { r -> r.width >= 2 && r.height >= 2 && state.player.crew.none { it.room == r } }
            ?: error("no empty room of 2 x 2 cells")
        crew.jumpTo(room, xyz.znix.xftl.math.ConstPoint(0, 0))
        fun step(dx: Int, dy: Int): String {
            crew.nextTargetPos = xyz.znix.xftl.math.ConstPoint(crew.diagnosticPixelX.toInt() + dx, crew.diagnosticPixelY.toInt() + dy)
            state.updateGameState(dt)
            return crew.icon.spec.name.substringAfter('_')
        }
        // each facing from the cell's centre (a whole pixel), so a step of (10, 10) is an exact tie
        fun facing(dx: Int, dy: Int): String {
            crew.jumpTo(room, xyz.znix.xftl.math.ConstPoint(0, 0))
            return step(dx, dy)
        }
        val cases = listOf(Triple(10, 20, "walk_down"), Triple(20, 19, "walk_right"), Triple(10, 10, "walk_down"), Triple(-20, -19, "walk_left"),
            Triple(-10, -10, "walk_up"), Triple(20, -19, "walk_right"), Triple(19, -20, "walk_up"))
        val bad = cases.map { (dx, dy, want) -> Triple(dx, dy, facing(dx, dy)) to want }.filter { it.first.third != it.second }
        crew.jumpTo(room, xyz.znix.xftl.math.ConstPoint(0, 0))
        check(bad.isEmpty()) {
            "walking facings " + bad.joinToString { "(${it.first.first}, ${it.first.second}) ${it.first.third}, the original's ${it.second}" }
        }
        step(40, 38)
        repeat(10) { step(40, 38) }
        val strip = crew.icon
        val before = strip.timer
        step(40, 0)
        check(crew.icon === strip && crew.icon.timer > before) {
            "the walk strip restarted at a corner from down-right (40, 38) to right (${crew.icon.spec.name} at ${crew.icon.timer} s, was ${strip.spec.name} at $before s); the original runs it on"
        }
        return "walking facings ${cases.size} ok, the strip runs on through a corner (${strip.spec.name} ${before} -> ${crew.icon.timer} s)"
    }
    /**
     * I. CrewMember::GetNewGoal (0x47d490) holds the door of a leg through it (FakeOpen every loop short of the goal)
     *    and lets it go with the next goal (FakeClose): the door stays fully open until the crew member stands in the
     *    cell past it. Natively the oxygen room's lower door starts closing as the crew member stops
     *    past it.
     *    Checked: one leg from the cell next to an inner door to the cell past it.
     */
    private fun doorLeg(main: MainGame, container: GameContainer): String {
        val state = game(main, container)
        if (state.isPaused) state.toggleQuickPause()
        val dt = 1f / 60f
        val ship = state.player
        val crew = ship.crew.firstOrNull { it.mode == xyz.znix.xftl.crew.AbstractCrew.SlotType.CREW } ?: error("no crew")
        val door = ship.doors.firstOrNull { d ->
            !d.isAirlock && !d.open && d.left!!.system == null && d.right!!.system == null &&
                ship.crew.none { it.room == d.left || it.room == d.right }
        } ?: ship.doors.firstOrNull { d -> !d.isAirlock && !d.open && ship.crew.none { it.room == d.left || it.room == d.right } }
            ?: error("no shut inner door between two empty rooms")
        val from = door.leftPos!!
        val to = door.rightPos!!
        crew.jumpTo(from)
        check(crew.setTargetRoom(to.room, xyz.znix.xftl.math.ConstPoint(to.x, to.y))) { "the crew member cannot walk to ${to.room.id} (${to.x},${to.y})" }
        val goalX = to.room.offsetX.toFloat() + to.x * xyz.znix.xftl.Constants.ROOM_SIZE
        val goalY = to.room.offsetY.toFloat() + to.y * xyz.znix.xftl.Constants.ROOM_SIZE
        val id = ship.doors.indexOf(door)
        val seen = ArrayList<Float>()
        var arrived = -1
        for (i in 0 until 60) {
            state.updateGameState(dt)
            // the door's picture moves on in the frame's render (Door.stepAnimation)
            door.stepAnimation(dt)
            seen += door.diagnosticProgress
            if (crew.diagnosticPixelX == goalX && crew.diagnosticPixelY == goalY) { arrived = i; break }
        }
        val shown = seen.joinToString(" ") { ((it * 1000).toInt() / 1000.0).toString() }
        check(arrived > 16) { "the crew member did not walk the leg through door $id ($shown)" }
        val early = (14 until arrived).filter { seen[it] != 1f }
        check(early.isEmpty()) {
            "door $id closed before the crew member stood past it (loop $arrived): progress $shown; the original holds it to the leg's goal"
        }
        return "door $id held open for the leg, $arrived loops"
    }

    /**
     * J. Shields::OnRenderBaseShield (0x632410): a hit that takes the player's last layer opens a hole in the bubble
     *    from the hit, a circle growing with the shieldsDown tracker, and the rest of the bubble still shows. Natively
     *    the bubble goes from the hit's side to the far side over 10 to 19
     *    frames. Checked: a hit at the bubble's left end, the right end 3 frames and 1 s later.
     */
    private fun shieldHole(main: MainGame, container: GameContainer, graphics: Graphics): String {
        // on black: the start beacon's random backdrop and planet under the bubble's end can outweigh its blue
        val backgroundWas = BrowserDebug.parityNoBackground
        BrowserDebug.parityNoBackground = true
        try {
            return shieldHoleOnBlack(main, container, graphics)
        } finally {
            BrowserDebug.parityNoBackground = backgroundWas
        }
    }

    private fun shieldHoleOnBlack(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val state = game(main, container)
        if (state.isPaused) state.toggleQuickPause()
        val ship = state.player
        val sh = ship.shields ?: error("no shields")
        sh.activeShields = 1
        main.render(container, graphics)
        val o = state.playerShipOffsetPoint
        val x = o.x + ship.shieldOrigin.x + ship.shieldHalfSize.x - 8
        val y = o.y + ship.shieldOrigin.y - 2
        var read = ""
        fun bubble(): Int {
            main.render(container, graphics)
            val p = BrowserPixels.read(x, y, 1, 5)
            read = (0 until 5).joinToString(" ") { px(p, it * 4).joinToString(",") }
            return (0 until 5).count { val c = px(p, it * 4); c[2] > c[0] + 12 }
        }
        fun trackers() = "layers ${sh.activeShields}, shieldsDown ${sh.downTracker.running} ${sh.downTracker.progress}, shieldsUp ${sh.upTracker.running} ${sh.upTracker.progress}"
        val before = bubble()
        check(before >= 4) { "no bubble at ($x,$y) before the hit ($before of 5 pixels bluish: $read; ${trackers()})" }
        // a shot's collision with the bubble (ShipManager::CollisionMoving into Shields::CollisionReal), just inside its
        // left end
        val hit = xyz.znix.xftl.weapons.Damage().also { it.hullDamage = 1 }
        val at = xyz.znix.xftl.math.ConstFPoint((ship.shieldOrigin.x - ship.shieldHalfSize.x + 2).toFloat(), ship.shieldOrigin.y.toFloat())
        val response = xyz.znix.xftl.weapons.ShieldCollisionRules.real(ship, at, hit)
        check(response.type == 2 && sh.activeShields == 0) { "the shot at (${at.xf},${at.yf}) did not take the layer (response ${response.type}; ${trackers()})" }
        repeat(3) { state.updateGameState(1f / 60f) }
        val early = bubble()
        val earlyState = trackers()
        repeat(57) { state.updateGameState(1f / 60f) }
        val late = bubble()
        check(early >= 4 && late == 0) {
            "the far end of the bubble after the hit took the last layer: $early of 5 pixels bluish 3 frames on ($earlyState), " +
                "$late 1 s on (${trackers()}); the original's hole grows from the hit over the shieldsDown time"
        }
        return "the hole reaches the far end between 3 frames and 1 s ($earlyState)"
    }

    /**
     * L. SpaceManager's projectile passes (0x41a8b0): a body draws in layer 2 (before the ship, so under its shield
     *    bubble) in the space of the ship that owns it, in layer 1 (over the ship) in another space. Natively
     *    (the player's fire beam inside the player's bubble): centre (160,56,66), the bubble tinting the beam; past the
     *    bubble (190,33,33).
     *    Checked: beams built as BeamWeapon is, owned by the player in its own space, by a drone in the enemy's.
     */
    private fun beamLayer(main: MainGame, container: GameContainer): String {
        val state = game(main, container)
        val ship = state.player
        val bp = main.gameContent.blueprintManager.getOrNull("BEAM_1") as? xyz.znix.xftl.weapons.AbstractWeaponBlueprint
            ?: if (BrowserGameplayParityDiagnostics.modded) return "no BEAM_1 in this data" else error("no BEAM_1")
        fun beam(owner: Int, space: Int, destination: Int): xyz.znix.xftl.weapons.BeamProjectile {
            val position = xyz.znix.xftl.math.ConstFPoint(300f, 220f)
            val context = xyz.znix.xftl.hs.weapons.HsProjectileConstruction.Context(position, position, ship, owner, space, destination)
            return xyz.znix.xftl.hs.weapons.HsProjectileConstruction.with(context) {
                xyz.znix.xftl.weapons.BeamProjectile(state, null, xyz.znix.xftl.math.ConstFPoint(700f, 220f), 400, 0f).also {
                    it.hsOwnerId = owner
                    it.initialize(bp)
                }
            }
        }
        fun layers(b: xyz.znix.xftl.weapons.BeamProjectile) = (1..2).filter { xyz.znix.xftl.weapons.ProjectileRuntime.rendersInLayer(b, it) }
        val own = layers(beam(0, 0, 1))
        val enemy = layers(beam(1, 1, 0))
        val drone = layers(beam(0, 1, 1))
        check(own == listOf(2) && enemy == listOf(2) && drone == listOf(1)) {
            "beam layers: the player's in its own space $own, the enemy's in its own $enemy, a player drone's in the enemy's $drone; " +
                "the original draws a body in layer 2 (under the ship and its bubble) in its owner's space, else in layer 1"
        }
        return "beams: own space layer 2, other space layer 1"
    }

    /**
     * K. CloneSystem's floor render (0x6447d0) and OnLoop (0x645780): with someone in the queue and the bay powered,
     *    the "<species>_clone" strip at the clone's progress under the gas; unpowered, the bare tub (no strip, no gas).
     *    Checked on the Lanius cruiser's bay: the tub at progress 0.05 and 0.95 must differ (frames 0 and 5 of the
     *    strip), and unpowered must match the empty bay.
     */
    private fun cloneStrip(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val state = game(main, container, "PLAYER_SHIP_ANAEROBIC")
        val ship = state.player
        val bay = ship.clonebay ?: if (BrowserGameplayParityDiagnostics.modded) return "no clone bay on this data's Lanius cruiser" else error("no clone bay")
        val room = bay.room ?: error("the clone bay has no room")
        val crew = ship.crew.filterIsInstance<xyz.znix.xftl.crew.LivingCrew>().firstOrNull { it.room != room } ?: error("no crew outside the bay")
        main.render(container, graphics)
        val o = state.playerShipOffsetPoint
        val x = o.x + room.offsetX
        val y = o.y + room.offsetY
        val w = room.pixelWidth
        val h = room.pixelHeight
        val power = bay.powerSupplied
        val progress = bay.cloneProgress
        fun shot(queued: Boolean, at: Float, powered: Boolean): ByteArray {
            bay.queue.clear()
            if (queued) bay.queue.add(crew)
            bay.cloneProgress = at
            bay.hsWritePowerSupplied(if (powered) maxOf(power, 1) else 0)
            try {
                main.render(container, graphics)
                return BrowserPixels.read(x, y, w, h)
            } finally {
                bay.queue.clear()
                bay.cloneProgress = progress
                bay.hsWritePowerSupplied(power)
            }
        }
        fun differ(a: ByteArray, b: ByteArray) = a.indices.count { a[it] != b[it] }
        // the room's icon shows the power: the unpowered queue against the unpowered empty bay
        val empty = shot(false, 0f, false)
        val start = shot(true, 0.05f, true)
        val end = shot(true, 0.95f, true)
        val off = shot(true, 0.5f, false)
        val strip = differ(start, end)
        val unpowered = differ(off, empty)
        check(strip > 0 && unpowered == 0) {
            "the clone bay with ${crew.codename} queued: progress 0.05 against 0.95 differs in $strip bytes (the strip's " +
                "frames 0 and 5 must differ), unpowered against empty in $unpowered (the original draws neither strip nor gas off)"
        }
        return "clone strip ${crew.codename}_clone: $strip bytes between its first and last frame, unpowered bay bare"
    }

    /**
     * M. Projectile::OnRender (0x45d290): a real flak piece of the player's (bBroadcastTarget, ProjectileFactory::Update
     *    0x40dc80) draws, in its destination space's pass and until it misses, a red disc of radius 5 at its target
     *    point, alpha flashTracker.GetAlphaLevel(false) * 0.5; every OnRenderProjectiles pass that lets the body through
     *    moves the tracker, so with both ships present it moves twice a frame. Natively (the Kestrel's
     *    Flak I at the Auto-Scout): three discs on the aimed room pulsing 0 to 0.5 every 60 frames until the pieces
     *    land. Checked: a Flak I volley at the enemy's first room, paused while the pieces are still
     *    in the player's space, 30 frames drawn: the discs over the target at about half alpha (the tracker at 1 of 2 s).
     */
    private fun flakDiscs(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val state = game(main, container)
        val bp = state.blueprintManager.getOrNull("SHOTGUN") as? xyz.znix.xftl.weapons.FlakBlueprint
            ?: if (BrowserGameplayParityDiagnostics.modded) return "no SHOTGUN in this data" else error("no SHOTGUN")
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), xyz.znix.xftl.game.Difficulty.NORMAL, 0, 71)
        val enemy = state.enemy ?: error("no enemy ship")
        state.debugFlags.noEnemyFire.set = true
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        val player = state.player
        val weapons = player.weapons ?: error("no weapons system")
        for (hp in player.hardpoints) hp.weapon?.let { weapons.setWeaponPower(it, false) }
        player.purchasedReactorPower = 25
        player.updateAvailablePower()
        weapons.energyLevels = 8
        repeat(8) { weapons.increasePower() }
        val w = bp.buildInstance(player) as xyz.znix.xftl.weapons.FlakBlueprint.FlakInstance
        player.hardpoints[0].weapon = w
        w.bindToWeaponsSystem(weapons)
        if (!weapons.setWeaponPower(w, true)) w.forceSetPowered(true)
        w.timeCharged = w.chargeTime
        player.projectiles.clear(); enemy.projectiles.clear()
        val room = enemy.rooms.first()
        weapons.selectedTargets.targetRoom(0, room)
        fun pieces() = player.projectiles.filterIsInstance<xyz.znix.xftl.weapons.AbstractWeaponProjectile>().filter { it.type === bp }
        var n = 0
        while (pieces().isEmpty() && n++ < 300) main.update(container, 1f / 60f)
        val out = pieces()
        check(out.isNotEmpty()) { "the Flak I never fired at ${room.id}" }
        if (!state.isPaused) state.toggleQuickPause()
        val sf = xyz.znix.xftl.hs.lua.LuaFps.speedFactor
        try {
            xyz.znix.xftl.hs.lua.LuaFps.speedFactor = 16f / 60f
            state.setRenderingDeltaTime(1f / 60f)
            repeat(30) { main.render(container, graphics) }
            val a = BrowserPixels.read(640, 0, 640, 720)
            for (p in out) p.nativeFields.broadcastTarget = false
            main.render(container, graphics)
            val b = BrowserPixels.read(640, 0, 640, 720)
            // a pixel under one disc keeps about half its green; where two discs overlap, a quarter
            var red = 0
            var single = 0
            var deepest = 1f
            for (i in a.indices step 4) {
                val ca = px(a, i); val cb = px(b, i)
                if (cb[1] < 24 || ca[0] < cb[0]) continue
                val ratio = ca[1].toFloat() / cb[1]
                if (ratio <= .8f) { red++; deepest = minOf(deepest, ratio) }
                if (ratio in .4f..0.62f) single++
            }
            check(single >= 60 && deepest >= .1f) {
                "${out.size} flak pieces out, after 30 frames drawn: $red pixels over the enemy tinted red, $single at about " +
                    "half their green, the deepest at x$deepest; the original marks each real piece's point with a red disc " +
                    "of radius 5 at alpha 0.5 here"
            }
            return "flak discs: $red pixels, $single at green x0.4-0.62, deepest x$deepest at the tracker's peak (${out.size} pieces)"
        } finally {
            xyz.znix.xftl.hs.lua.LuaFps.speedFactor = sf
        }
    }

    /**
     * N. StarMap::LoadGame (0x5fb9a0): a visited Location's backdrop and planet come back from the file (their paths,
     *    the planet's x, y and rotation), and StarMap::SaveGame writes them. Natively the start
     *    beacon shows the saved stars/planet_red.png.
     *    Checked: the start beacon given the red planet at (123, 234), turned, and
     *    the lonely star, written as the original's file and imported: the same backdrop, planet, place and turn.
     */
    private fun savedScene(main: MainGame, container: GameContainer): String {
        val state = game(main, container)
        val scene = state.currentBeacon.scene ?: error("the start beacon has no scene")
        val planet = "img/stars/planet_red.png"
        val back = "img/stars/bg_lonelystar.png"
        val img = state.getImg(planet)
        scene.backdrop = back
        scene.planet = planet
        scene.planetW = img.width
        scene.planetH = img.height
        scene.planetX = 123
        scene.planetY = 234
        scene.planetTurned = true
        val bytes = xyz.znix.xftl.vanillasave.VanillaSaveWriter.writeToByteArray(state)
        main.startVanillaSaveForParity(bytes)
        val imported = main.currentState as InGameState
        val env = imported.currentBeacon.getEnvironment(imported)
        val got = env.diagnosticPlanet
        val path = env.diagnosticPlanetImage?.path
        val shown = env.diagnosticBackgroundPath
        check(path == planet && got != null && got[0] == 123 && got[1] == 234 && got[4] == 1 && shown == back) {
            "the start beacon written with $planet at (123, 234) turned over $back comes back as $path at $got over $shown; " +
                "the original keeps a visited beacon's scene in its file"
        }
        return "saved scene: $path at (${got[0]}, ${got[1]}) turned, over $shown"
    }

    /**
     * O. Ship::OnRenderJump (0x0048cad0): while the player's Kestrel jumps, its thrusters are the still
     *    effects/thrusters_on_img.png, drawn over the flash at alpha 1 - p, not the running animations. Natively (at
     *    the arrival) the flames stand still for the 28 frames before the flash. Checked:
     *    the jump drawn at p 0.04 over black with the animations at two different frames: the upper thruster's 30 x 70
     *    pixels the same both times, with its flames lit.
     */
    private fun jumpThrusters(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val state = game(main, container)
        val ship = state.player
        // the ship's place on screen is laid out by a render
        main.render(container, graphics)
        val o = state.playerShipOffsetPoint
        val x = o.x + ship.hullOffset.x + 60
        val y = o.y + ship.hullOffset.y + 39
        fun shot(time: Float): ByteArray {
            ship.diagnosticThrusterTime(time)
            main.render(container, graphics)
            graphics.markCurrentImageTransformSource()
            graphics.pushTransform()
            try {
                graphics.loadIdentityMatrix()
                graphics.translate(o.x.toFloat(), o.y.toFloat())
                graphics.colour = xyz.znix.xftl.rendering.Colour.black
                graphics.fillRect(ship.hullOffset.x.toFloat(), ship.hullOffset.y.toFloat(), 120f, 400f)
                graphics.colour = xyz.znix.xftl.rendering.Colour.white
                ship.renderJump(graphics, .03f)
            } finally { graphics.popTransform() }
            return BrowserPixels.read(x, y, 30, 70)
        }
        val a = shot(.01f)
        val b = shot(.26f)
        val changed = a.indices.count { a[it] != b[it] }
        var lit = 0
        for (i in a.indices step 4) { val c = px(a, i); if (c[0] > 180 && c[1] > 120 && c[2] < 120) lit++ }
        check(changed == 0 && lit >= 80) {
            "the jumping Kestrel's upper thruster: $changed bytes change between animation frames 0 and 2, $lit flame pixels; " +
                "the original draws the still thrusters_on_img.png there while the jump runs"
        }
        return "jump thrusters: still, $lit flame pixels"
    }

    /**
     * P. ExplosionAnimation::OnInit (0x4927a0): the player's ship gets a 6 s explosion tracker, an enemy keeps the
     *    constructor's 3 s, and the game over waits for Ship::DestroyedDone. Natively the
     *    hull blows apart 1.5 s in, the gibs drift on and Game Over opens 6.0 s after the kill.
     *    Checked: each ship alone at hull 0 (an enemy's reward box would pause the other), stepped by 0.05 s until gone.
     */
    private fun wreckTime(main: MainGame, container: GameContainer): String {
        fun gone(enemyShip: Boolean): Float {
            val state = game(main, container)
            val ship = if (enemyShip) {
                state.debugSpawnShip(state.eventManager.getShip("PIRATE"), xyz.znix.xftl.game.Difficulty.NORMAL, 0, 71)
                state.debugFlags.noEnemyFire.set = true
                state.enemy ?: error("no enemy ship")
            } else state.player
            if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
            ship.health = 0
            var t = 0f
            while (t < 8f && !ship.isGone) {
                main.update(container, .05f)
                t += .05f
            }
            return if (ship.isGone) t else -1f
        }
        val playerGone = gone(false)
        val enemyGone = gone(true)
        check(playerGone in 5.9f..6.2f && enemyGone in 2.9f..3.2f) {
            "the player's wreck is gone after $playerGone s and the enemy's after $enemyGone s; the original's trackers run 6 s and 3 s"
        }
        return "wreck time: player $playerGone s, enemy $enemyGone s"
    }

    /**
     * Q. ShipManager::ManipulateAllDoors (0x49ccd0) and its Ship helper (0x48e8a0) count the doors they open (or close)
     *    and play "doorOpen" that many times, at most 8, for close-all too; each door's own animation sound comes on
     *    top when it starts moving (in 1.6.14: 26 doorOpen on the Lanius A's open-all, 18 doors).
     *    Checked: the plays during the two calls alone, on the Kestrel's closed inner doors and then all open doors.
     */
    private fun allDoorsSound(main: MainGame, container: GameContainer): String {
        val state = game(main, container)
        val sounds = state.content.sounds as? xyz.znix.xftl.game.RealSoundManager ?: return "all doors sound: no sound manager"
        val log = ArrayList<String>()
        fun plays(action: () -> Unit): Int {
            log.clear()
            sounds.traceSink = { kind, name -> log += "$kind $name" }
            try {
                action()
            } finally {
                sounds.traceSink = null
            }
            return log.count { it == "play doorOpen" }
        }
        val ship = state.player
        val closed = ship.doors.count { !it.isAirlock && !it.open }
        val opened = plays { state.shipUI.openAllDoors() }
        val open = ship.doors.count { it.open }
        val closing = plays { state.shipUI.closeAllDoors() }
        check(closed > 0 && opened == minOf(closed, 8) && closing == minOf(open, 8)) {
            "open-all over $closed closed doors played doorOpen $opened times and close-all over $open open doors " +
                "$closing times; the original plays it once per door moved, at most 8"
        }
        return "all doors sound: $opened and $closing plays for $closed and $open doors"
    }

    /**
     * R. ShipManager's weapon pass (0x4a1fc0) gives ProjectileFactory::OnRender the ship's cloak alpha (Ship::GetCloakAlpha
     *    0x48d070: 0.5 + 0.5 x the uncloaked part) and WeaponAnimation::OnRender (0x461690) draws the launcher with it.
     *    Natively (the Stealth cruiser A cloaking): its top launcher's pixel (828,296) goes from
     *    (167,153,155) to (77,88,93).
     *    Checked: the Stealth's unpowered launchers drawn alone over black before and after a full cloak fade-in: every
     *    lit launcher pixel at half its value.
     */
    private fun cloakedLaunchers(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val state = game(main, container, "PLAYER_SHIP_STEALTH")
        val ship = state.player
        val weapons = ship.weapons ?: error("no weapons system")
        val cloak = ship.cloaking ?: error("no cloaking system")
        for (hp in ship.hardpoints) hp.weapon?.let { if (it.isPowered) weapons.setWeaponPower(it, false) }
        if (cloak.powerSupplied == 0) cloak.increasePower()
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        repeat(20) { main.update(container, .05f) }
        // the ship's place on screen is laid out by a render
        main.render(container, graphics)
        val o = state.playerShipOffsetPoint
        val x0 = maxOf(0, o.x + ship.hullOffset.x - 40)
        val y0 = maxOf(0, o.y + ship.hullOffset.y - 40)
        val w = minOf(1280 - x0, (ship.hullImage?.width ?: 600) + 80)
        val h = minOf(720 - y0, (ship.hullImage?.height ?: 300) + 80)
        fun shot(): ByteArray {
            main.render(container, graphics)
            graphics.markCurrentImageTransformSource()
            graphics.pushTransform()
            try {
                graphics.loadIdentityMatrix()
                graphics.colour = xyz.znix.xftl.rendering.Colour.black
                graphics.fillRect(x0.toFloat(), y0.toFloat(), w.toFloat(), h.toFloat())
                graphics.colour = xyz.znix.xftl.rendering.Colour.white
                graphics.translate(o.x.toFloat(), o.y.toFloat())
                weapons.drawBackground(graphics)
            } finally { graphics.popTransform() }
            return BrowserPixels.read(x0, y0, w, h)
        }
        val bare = shot()
        cloak.activateCloak()
        repeat(12) { main.update(container, .05f) }
        check(cloak.active && cloak.cloakFade == 1f) { "the Stealth's cloak did not come on (active ${cloak.active}, fade ${cloak.cloakFade})" }
        val cloaked = shot()
        var lit = 0
        var half = 0
        for (i in bare.indices step 4) {
            val v = maxOf(bare[i].toInt() and 255, bare[i + 1].toInt() and 255, bare[i + 2].toInt() and 255)
            if (v < 60) continue
            lit++
            val c = maxOf(cloaked[i].toInt() and 255, cloaked[i + 1].toInt() and 255, cloaked[i + 2].toInt() and 255)
            if (kotlin.math.abs(c - v / 2f) <= 3f) half++
        }
        check(lit >= 100 && half * 10 >= lit * 9) {
            "a cloaked Stealth's launchers: $half of $lit lit pixels at half their value; the original draws them at the cloak alpha 0.5"
        }
        return "cloaked launchers: $half of $lit pixels at half"
    }

    /**
     * S. Ship::OnRenderBase (0x48d200) draws the hull at 0.75 x the cloak alpha only while the cloaked flag (+0x3b8) is
     *    set; it clears when the cloak ends, so the hull is whole at once while the cloak image and the rooms fade back.
     *    Natively (the Stealth cruiser A's cloak ending): the hull's mean brightness jumps 91.5 -> 99.0 in
     *    the first frame, then climbs to 114.0 over 0.5 s.
     *    Checked: the hull's alpha just after the cloak comes on, while it holds and in the first frame after it ends.
     */
    private fun decloakHull(main: MainGame, container: GameContainer): String {
        val state = game(main, container, "PLAYER_SHIP_STEALTH")
        val ship = state.player
        val cloak = ship.cloaking ?: error("no cloaking system")
        if (cloak.powerSupplied == 0) cloak.increasePower()
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        main.update(container, .05f)
        cloak.activateCloak()
        check(cloak.active) { "the Stealth's cloak did not come on" }
        val start = ship.hullRenderAlpha
        repeat(20) { main.update(container, .05f) }
        val held = ship.hullRenderAlpha
        var t = 0f
        while (cloak.active && t < 40f) {
            main.update(container, .05f)
            t += .05f
        }
        check(!cloak.active) { "the cloak did not end in 40 s" }
        val fade = cloak.cloakFade
        val ended = ship.hullRenderAlpha
        check(kotlin.math.abs(start - .75f) < .01f && kotlin.math.abs(held - .375f) < .01f && fade > 0f && ended == 1f) {
            "the hull's alpha: $start as the cloak comes on, $held while it holds, $ended as it ends (cloak image $fade); " +
                "the original's: 0.75, 0.375, then 1 at once"
        }
        return "decloak hull: $start, $held, $ended with the cloak image at $fade"
    }

    /**
     * T. CrewMember::OnLoop (0x482a80) skips UpdateHealth (0x47c240: medbay, suffocation, fire) while the crew animation
     *    is in its teleport state (status 6, which CrewMember::Clone 0x47be80 sets for the arrival). Natively (on
     *    the Lanius A vented): each clone of the human shows a full bar on its first frame in the airless clone bay and
     *    loses its first pixel 0.5 s later. Checked: a Kestrel crew member
     *    cloned in an airless room keeps its full health through the arrival and loses health after it.
     */
    private fun cloneArrivalHealth(main: MainGame, container: GameContainer): String {
        val state = game(main, container)
        val ship = state.player
        val crew = ship.crew.filterIsInstance<xyz.znix.xftl.crew.LivingCrew>().first { it.ownerShip === ship }
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        crew.room.oxygen = 0f
        main.update(container, .05f)
        crew.onCloned()
        var t = 0f
        while (crew.hsAnimTeleport && t < 3f) {
            crew.room.oxygen = 0f
            main.update(container, .05f)
            t += .05f
        }
        val during = crew.health
        repeat(10) {
            crew.room.oxygen = 0f
            main.update(container, .05f)
        }
        val after = crew.health
        check(t >= .2f && during == crew.maxHealth && after < crew.maxHealth) {
            "a clone arriving in an airless room has $during health after the arrival's $t s and $after 0.5 s later; " +
                "the original's keeps the full ${crew.maxHealth} through the arrival"
        }
        return "clone arrival health: ${crew.maxHealth} through $t s, then $after"
    }

    /**
     * U. The beam's aiming line (FTLGame.exe 0x56b200), aimed (CombatControl::RenderTarget 0x578950) and placed
     *    (WeaponControl::RenderAiming 0x56b530) alike: turned about the start, one 1 x 18 beam_center.png column per
     *    whole pixel of the beam's length, column i at (start.x + i - 1, start.y - 9), the texture sampled linearly.
     *    Natively (a Pike beam aimed down-right): the lit core runs from 0.7 px behind the start and
     *    blends into the dark rows (233,78,65), (120,41,37).
     *    Checked on a level aim: the first and last lit column of the bright centre row; turned, that
     *    the core blends (pixels between the bright and the dark row's colours).
     */
    private fun beamLine(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val state = game(main, container)
        val bp = main.gameContent.blueprintManager.getOrNull("BEAM_1") as? xyz.znix.xftl.weapons.BeamBlueprint
            ?: if (BrowserGameplayParityDiagnostics.modded) return "no BEAM_1 in this data" else error("no BEAM_1")
        val ship = state.player
        val beam = bp.buildInstance(ship) as xyz.znix.xftl.weapons.BeamBlueprint.BeamInstance
        val length = bp.length
        val aim = xyz.znix.xftl.systems.SelectedTarget.BeamAim(beam, 0, ship, xyz.znix.xftl.math.ConstPoint(0, 0))
        aim.angle = 0f
        aim.visible = true
        val sx = 200
        val sy = 400
        val w = length + 80
        // the line's bright centre row and the dark row under it, as drawn (a mod may recolour beam_center.png)
        var bright = intArrayOf(253, 84, 70)
        var dark = intArrayOf(9, 5, 10)
        fun lit(): IntRange {
            main.render(container, graphics)
            graphics.markCurrentImageTransformSource()
            graphics.pushTransform()
            try {
                graphics.loadIdentityMatrix()
                graphics.colour = xyz.znix.xftl.rendering.Colour.black
                graphics.fillRect(sx - 40f, sy - 20f, w.toFloat(), 40f)
                graphics.colour = xyz.znix.xftl.rendering.Colour.white
                graphics.translate(sx.toFloat(), sy.toFloat())
                ship.renderTargetingBeam(graphics, aim, false)
            } finally { graphics.popTransform() }
            val row = BrowserPixels.read(sx - 40, sy, w, 1)
            bright = px(row, (40 + 10) * 4)
            dark = px(BrowserPixels.read(sx + 10, sy + 1, 1, 1), 0)
            val xs = (0 until w).filter { (row[it * 4].toInt() and 255) > 200 }
            check(xs.isNotEmpty()) { "no lit centre row drawn" }
            return (sx - 40 + xs.first())..(sx - 40 + xs.last())
        }
        val aimed = lit()
        check(aimed == (sx - 1)..(sx + length - 2)) {
            "a level $length px beam from x $sx lights $aimed; the original lights ${sx - 1}..${sx + length - 2}"
        }
        // turned by atan2(50, 70) as natively: some core pixel must be a blend of the bright (vanilla (253,84,70)) and the
        // dark (9,5,10) rows
        val k = (0..2).maxByOrNull { abs(bright[it] - dark[it]) }!!
        check(abs(bright[k] - dark[k]) >= 100) { "the level line's centre row ${bright.toList()} and the row under it ${dark.toList()} are alike" }
        aim.angle = kotlin.math.atan2(50f, 70f)
        main.render(container, graphics)
        graphics.markCurrentImageTransformSource()
        graphics.pushTransform()
        try {
            graphics.loadIdentityMatrix()
            graphics.colour = xyz.znix.xftl.rendering.Colour.black
            graphics.fillRect(sx - 40f, sy - 40f, w.toFloat(), w.toFloat())
            graphics.colour = xyz.znix.xftl.rendering.Colour.white
            graphics.translate(sx.toFloat(), sy.toFloat())
            ship.renderTargetingBeam(graphics, aim, false)
        } finally { graphics.popTransform() }
        val turned = BrowserPixels.read(sx - 40, sy - 40, w, w)
        var blends = 0
        for (i in turned.indices step 4) {
            val c = px(turned, i)
            // on the segment between the dark and the bright row's colour, a fifth to four fifths along, every channel
            val t = (c[k] - dark[k]).toFloat() / (bright[k] - dark[k])
            if (t in 0.2f..0.8f && (0..2).all { abs(c[it] - (dark[it] + t * (bright[it] - dark[it]))) <= 3f }) blends++
        }
        check(blends >= 20) {
            "a turned beam line has $blends core pixels blending its bright ${bright.toList()} and dark ${dark.toList()} rows; the original samples it linearly"
        }
        return "beam line: level $aimed, $blends blended core pixels turned"
    }

    /**
     * V. SystemBox::KeyDown (0x4dc9e0) and MouseClick1 (0x4da730) power a system with ShipSystem::IncreasePower (0x63d650),
     *    which the drone system answers by powering its next drone that fits, launching one not out yet. Natively (
     *    the Kestrel with a drone system and an undeployed combat drone): the first drones hotkey plays
     *    droneLaunch with powerUpSystem and the drone flies (drone parts 2 -> 1).
     *    Checked: the Engi cruiser's drones hotkey with a crew repair drone in slot 0.
     */
    private fun droneBoxPower(main: MainGame, container: GameContainer): String {
        val state = game(main, container, "PLAYER_SHIP_CIRCLE")
        val ship = state.player
        val drones = ship.drones ?: error("no drone system")
        val bp = main.gameContent.blueprintManager.getOrNull("REPAIR") as? xyz.znix.xftl.weapons.DroneBlueprint
            ?: if (BrowserGameplayParityDiagnostics.modded) return "no REPAIR in this data" else error("no REPAIR")
        drones.drones.indices.forEach { drones.setDronePower(it, false); drones.drones[it]?.instance?.removeInstance(); drones.drones[it] = null }
        drones.drones[0] = xyz.znix.xftl.systems.Drones.DroneInfo(bp)
        ship.dronesCount = 3
        main.update(container, 0f)
        val sounds = state.content.sounds as? xyz.znix.xftl.game.RealSoundManager
        val log = ArrayList<String>()
        sounds?.traceSink = { kind, name -> log += "$kind $name" }
        try {
            BrowserEngine.key(xyz.znix.xftl.sys.Input.KEY_E, 0, true)
            BrowserEngine.key(xyz.znix.xftl.sys.Input.KEY_E, 0, false)
            main.update(container, 0f)
        } finally {
            sounds?.traceSink = null
        }
        val info = drones.drones[0]!!
        val out = info.instance != null && info.instance!!.isPowered
        check(out && ship.dronesCount == 2 && (sounds == null || ("play droneLaunch" in log && "play powerUpSystem" in log))) {
            "the drones hotkey with an undeployed crew repair drone: deployed and powered $out, drone parts ${ship.dronesCount}, " +
                "sounds $log; the original launches it (droneLaunch, powerUpSystem, a part used)"
        }
        return "drone box power: launched, parts 3 -> ${ship.dronesCount}, sounds $log"
    }

    /**
     * W. A system with no room image draws computer1.png at its console slot; the original lights its screen with
     *    computer1_glow<level>.png over it at full alpha, the level the console's (ConsoleGlow.level). A recorded run of
     *    the original (the tutorial pirate's shields console at (1040,255)) shows computer1 turned with
     *    computer1_glow1 at alpha 1.
     *    Checked: the tutorial pirate's powered shields console, seen into, shows its glow image's opaque screen pixels.
     */
    private fun computerGlow(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val state = game(main, container)
        val spec = try { state.eventManager.getShip("TUTORIAL_PIRATE") } catch (e: Exception) { null }
            ?: if (BrowserGameplayParityDiagnostics.modded) return "no TUTORIAL_PIRATE in this data" else error("no TUTORIAL_PIRATE")
        state.debugSpawnShip(spec, xyz.znix.xftl.game.Difficulty.EASY, 0, 71)
        val enemy = state.enemy ?: error("the tutorial pirate did not spawn")
        state.debugFlags.noEnemyFire.set = true
        // the enemy's rooms are drawn only to a player who sees into them (sensors; here the debug view); the
        // rooms take it in their next loop
        state.debugFlags.showEverything.set = true
        try {
            if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
            repeat(4) { main.update(container, .05f) }
            val shields = enemy.shields ?: error("the tutorial pirate has no shields")
            val cp = shields.configuration.computerPoint ?: error("its shields have no console")
            check(shields.configuration.spec.interiorImage == null) { "its shields have a room image" }
            val level = ConsoleGlow.level(shields)
            check(level in 1..3) { "its shields console is not lit (level $level)" }
            val room = shields.room ?: error("no shields room")
            main.render(container, graphics)
            val at = state.enemyShipRenderToScreen(room.offsetX + cp.x * 35, room.offsetY + cp.y * 35)
            val p = BrowserPixels.read(at.x, at.y, 35, 35)
            fun count(c: IntArray) = (p.indices step 4).count {
                abs((p[it].toInt() and 255) - c[0]) <= 8 && abs((p[it + 1].toInt() and 255) - c[1]) <= 8 && abs((p[it + 2].toInt() and 255) - c[2]) <= 8
            }
            val frame = count(intArrayOf(65, 61, 52))
            check(frame >= 20) { "the console tile at $at shows $frame pixels of computer1's frame (65,61,52): not drawn there" }
            // the opaque screen pixels of computer1_glow1/2/3.png
            val screen = when (level) { 1 -> intArrayOf(213, 255, 253); 2 -> intArrayOf(153, 255, 155); else -> intArrayOf(255, 240, 153) }
            val lit = count(screen)
            check(lit >= 30) {
                "the tutorial pirate's shields console (level $level) shows $lit pixels of the lit screen " +
                    "${screen.joinToString(",", "(", ")")}; the original draws computer1_glow$level.png's 40 over computer1"
            }
            return "computer glow: level $level, $lit lit screen pixels, $frame frame"
        } finally {
            state.debugFlags.showEverything.set = false
        }
    }

    /**
     * X. Door+0x20 is one flag for every crew member: FakeOpen (0x4702c0) sets it each loop of a leg through the door,
     *    FakeClose (0x4703a0, the leg's end) clears it whoever else still walks through, and the start rules
     *    (0x471100) turn the animation back at once: from fully open with "doorClose"; another crew
     *    member's FakeOpen cannot turn it forward again while it still shows the last frame (Door+0xb4 == 4), so it dips
     *    to frame 3 and opens again in silence. In 1.6.14 (crew walking in groups):
     *    doorOpen 9 and 6, doorClose 15 and 10.
     *    Checked: two crew members hold a shut inner door, one lets it go, the other holds on, then lets it go too.
     */
    private fun doorGroup(main: MainGame, container: GameContainer): String {
        val state = game(main, container)
        val ship = state.player
        val sounds = state.content.sounds as? xyz.znix.xftl.game.RealSoundManager ?: return "door group: no sound manager"
        val crew = ship.crew.filter { it.mode == xyz.znix.xftl.crew.AbstractCrew.SlotType.CREW }
        check(crew.size >= 2) { "fewer than two crew members" }
        val (a, b) = crew
        val door = ship.doors.firstOrNull { !it.isAirlock && !it.open && it.level > 0 } ?: error("no shut inner door")
        door.loadSavedOpen(false)
        val dt = 1f / 60f
        val log = ArrayList<String>()
        val progress = ArrayList<Float>()
        fun loops(n: Int, vararg holding: xyz.znix.xftl.crew.AbstractCrew) = repeat(n) {
            door.update(dt)
            for (c in holding) door.crewRequestOpen(c)
            door.stepAnimation(dt)
            progress += door.diagnosticProgress
        }
        sounds.traceSink = { kind, name -> if ("door" in name) log += "$kind $name" }
        try {
            loops(20, a, b)
            val open = door.diagnosticProgress
            door.crewRelease()
            progress.clear()
            loops(20, b)
            val dip = progress.minOrNull() ?: 1f
            val back = door.diagnosticProgress
            door.crewRelease()
            loops(20)
            val shut = door.diagnosticProgress
            check(open == 1f && log == listOf("play doorOpen", "play doorClose", "play doorClose") && dip < .8f && dip > .6f &&
                back == 1f && shut == 0f) {
                "two crew members through one door: sounds $log, open $open, the second still holding dips to $dip and " +
                    "comes back to $back, shut $shut; the original closes it from fully open at the first one's FakeClose " +
                    "(doorClose), dips to frame 3 and reopens silently, then doorClose again"
            }
            return "door group: $log, dip $dip"
        } finally {
            sounds.traceSink = null
            door.loadSavedOpen(false)
        }
    }

    /**
     * Y. The weapon animation lookup (0x5a7d30, for ProjectileFactory and WeaponBlueprint::GetDimensions) falls back to
     *    the weaponAnim "default" when the weaponArt names none. Natively CRYSTAL_1 (weaponArt
     *    crystal_shard, an <anim>) shows the burst laser's launcher on the Kestrel's lower mount.
     *    Checked: CRYSTAL_1's launcher is the "default" weaponAnim.
     */
    private fun weaponArtFallback(main: MainGame, container: GameContainer): String {
        val state = game(main, container)
        val anims = state.animations.weaponAnimations
        val default = anims["default"] ?: return "weapon art fallback: no default weaponAnim in this data"
        val bp = main.gameContent.blueprintManager.getOrNull("CRYSTAL_1") as? xyz.znix.xftl.weapons.AbstractWeaponBlueprint
            ?: if (BrowserGameplayParityDiagnostics.modded) return "weapon art fallback: no CRYSTAL_1 in this data" else error("no CRYSTAL_1")
        if (anims.containsKey(bp.launcher)) return "weapon art fallback: CRYSTAL_1's ${bp.launcher} is a weaponAnim in this data"
        val got = bp.getLauncher(state)
        check(got === default) {
            "CRYSTAL_1's weaponArt ${bp.launcher} names no weaponAnim and its launcher is ${got.sheet.sheetPath}; the original " +
                "draws the weaponAnim \"default\" (${default.sheet.sheetPath})"
        }
        return "weapon art fallback: CRYSTAL_1 -> default"
    }

    /**
     * Z. CrewMember::StartRepair (0x47e610, each loop of the crew AI) aims a saboteur at its room's centre (0x47a6f0),
     *    so CrewAnimation::UpdateShooting (0x481de0) fires its shots inside the room, each with the race's shooting
     *    sound. In 1.6.14 the mind-controlled pirate breaking a system alone fires crewLaser
     *    23 times in 18 s.
     *    Checked: a human of the Kestrel alone on the pirate, in its shields room, for 4 s; the pirate's last crew
     *    member waits in an empty room of the Kestrel so the fight goes on (a ship with no crew of its own left is
     *    beaten, CompleteShip::DeadCrew 0x40a2f0). Each shot and its sound come from the same call (fireCrewShot).
     */
    private fun saboteurShots(main: MainGame, container: GameContainer): String {
        val state = game(main, container)
        val spec = try { state.eventManager.getShip("PIRATE") } catch (e: Exception) { null }
            ?: if (BrowserGameplayParityDiagnostics.modded) return "saboteur shots: no PIRATE in this data" else error("no PIRATE")
        state.debugSpawnShip(spec, xyz.znix.xftl.game.Difficulty.EASY, 0, 71)
        val enemy = state.enemy ?: error("the pirate did not spawn")
        val player = state.player
        state.debugFlags.noEnemyFire.set = true
        val slot = xyz.znix.xftl.crew.AbstractCrew.SlotType.INTRUDER
        val pirates = enemy.crew.filterIsInstance<xyz.znix.xftl.crew.LivingCrew>()
        val kept = pirates.firstOrNull() ?: error("the pirate has no crew")
        enemy.crew.toList().forEach { it.removeFromShip() }
        val waiting = player.rooms.firstOrNull { r -> r.system == null && player.crew.none { it.room === r } }
            ?: player.rooms.first { r -> player.crew.none { it.room === r } }
        player.crew.add(kept)
        kept.jumpTo(player.findSpaceForCrew(waiting, slot))
        val room = enemy.shields?.room ?: error("the pirate has no shields room")
        val crew = player.crew.filterIsInstance<xyz.znix.xftl.crew.LivingCrew>().firstOrNull { it.codename == "human" }
            ?: return "saboteur shots: no human aboard the Kestrel in this data"
        crew.removeFromShip()
        enemy.crew.add(crew)
        crew.jumpTo(enemy.findSpaceForCrew(room, slot))
        state.updatePlayerCrew()
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        val sounds = state.content.sounds as? xyz.znix.xftl.game.RealSoundManager ?: return "saboteur shots: no sound manager"
        val log = ArrayList<String>()
        val shots = java.util.IdentityHashMap<Any, Boolean>()
        sounds.traceSink = { kind, name -> if (name.startsWith("crewLaser")) log += "$kind $name" }
        try {
            repeat(80) {
                main.update(container, .05f)
                enemy.crewShots.forEach { if (it.room === room) shots[it] = true }
            }
        } finally {
            sounds.traceSink = null
        }
        check(state.enemy === enemy && crew.room === room && shots.size >= 2 && log.size >= shots.size) {
            "a human breaking the pirate's shields alone (still there: ${crew.room === room}) fired ${shots.size} shots " +
                "in its room with ${log.size} crewLaser in 4 s; the original aims a saboteur at its room's centre and " +
                "fires there with the race's sound"
        }
        return "saboteur shots: ${shots.size} shots, ${log.size} crewLaser in 4 s"
    }

    /**
     * AA. Shields::CollisionReal (0x6336f0) plays "shieldsDown" after a hit that leaves no layer up, Shields::OnLoop
     *    (0x6342b0) when the shields' power falls below a layer while one was up; nothing else does. In 1.6.14
     *    a crystal shard taking one of the pirate's two layers plays hitShield alone, the shot taking the
     *    Kestrel's only layer hitShield and shieldsDown.
     *    Checked: the Kestrel's shields at two layers, two hits; charged again, two bars taken away twice.
     */
    private fun shieldsDownLast(main: MainGame, container: GameContainer): String {
        val state = game(main, container)
        if (state.isPaused) state.toggleQuickPause()
        val ship = state.player
        val sh = ship.shields ?: error("no shields")
        ship.purchasedReactorPower = 25
        ship.updateAvailablePower()
        sh.energyLevels = 4
        repeat(2) { sh.increasePower() }
        check(sh.selectedShieldBars == 2) { "the Kestrel's shields run ${sh.selectedShieldBars} layers on 4 bars" }
        sh.instantCharge()
        val sounds = state.content.sounds as? xyz.znix.xftl.game.RealSoundManager ?: return "shields down last: no sound manager"
        var downs = 0
        sounds.traceSink = { _, name -> if (name == "shieldsDown") downs++ }
        val at = xyz.znix.xftl.math.ConstFPoint((ship.shieldOrigin.x - ship.shieldHalfSize.x + 2).toFloat(), ship.shieldOrigin.y.toFloat())
        fun step(action: () -> Unit): String {
            val before = downs
            action()
            return "${sh.activeShields}:${downs - before}"
        }
        fun hit(id: Int) = step {
            val d = xyz.znix.xftl.weapons.Damage().also { it.hullDamage = 1; it.hsSelfId = id }
            xyz.znix.xftl.weapons.ShieldCollisionRules.real(ship, at, d)
        }
        fun unpower() = step {
            sh.decreasePower()
            repeat(2) { state.updateGameState(1f / 60f) }
        }
        try {
            val hits = listOf(hit(34001), hit(34002))
            sh.instantCharge()
            val power = listOf(unpower(), unpower())
            // layers left : shieldsDown plays, for each step
            check(hits == listOf("1:0", "0:1") && power == listOf("1:0", "0:1")) {
                "layers left and shieldsDown plays after each hit $hits and each two bars of power taken $power; the " +
                    "original plays it only with the last layer (1:0 then 0:1 both ways)"
            }
            return "shields down last: hits $hits, power $power"
        } finally {
            sounds.traceSink = null
        }
    }

    /**
     * BB. Projectile::CollisionCheck (0x459550) tests a body against its target point only while it is not marked
     *     missed (+0x220, 0x45978f): a shot the shield's dodge roll missed (response 3, which plays its missSound)
     *     flies on silently. In 1.6.14 (the Kestrel's Flak I at the Auto-Scout): six
     *     pieces, three flakImpact and three miss: a piece aimed outside every room that dodged at the shield does not
     *     play its miss again on reaching its point.
     *     Checked: Flak I volleys at a pirate that dodges every roll (dodge factor 100, GetDodged 0x4a00d0) with its
     *     shields up, until a piece was aimed outside every room: one miss per piece.
     */
    private fun missOnce(main: MainGame, container: GameContainer): String {
        val state = game(main, container)
        val bp = state.blueprintManager.getOrNull("SHOTGUN") as? xyz.znix.xftl.weapons.FlakBlueprint
            ?: if (BrowserGameplayParityDiagnostics.modded) return "miss once: no SHOTGUN in this data" else error("no SHOTGUN")
        val spec = try { state.eventManager.getShip("PIRATE") } catch (e: Exception) { null }
            ?: if (BrowserGameplayParityDiagnostics.modded) return "miss once: no PIRATE in this data" else error("no PIRATE")
        state.debugSpawnShip(spec, xyz.znix.xftl.game.Difficulty.NORMAL, 0, 71)
        val enemy = state.enemy ?: error("no enemy ship")
        state.debugFlags.noEnemyFire.set = true
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        val player = state.player
        val weapons = player.weapons ?: error("no weapons system")
        for (hp in player.hardpoints) hp.weapon?.let { weapons.setWeaponPower(it, false) }
        player.purchasedReactorPower = 25
        player.updateAvailablePower()
        weapons.energyLevels = 8
        repeat(8) { weapons.increasePower() }
        val w = bp.buildInstance(player) as xyz.znix.xftl.weapons.FlakBlueprint.FlakInstance
        player.hardpoints[0].weapon = w
        w.bindToWeaponsSystem(weapons)
        if (!weapons.setWeaponPower(w, true)) w.forceSetPowered(true)
        val es = enemy.shields ?: error("the pirate has no shields")
        if (es.selectedShieldBars < 1) {
            enemy.purchasedReactorPower = 25
            enemy.updateAvailablePower()
            es.energyLevels = maxOf(es.energyLevels, 2)
            repeat(2) { es.increasePower() }
        }
        val room = enemy.rooms.minByOrNull { it.width * it.height } ?: error("the pirate has no rooms")
        val sounds = state.content.sounds as? xyz.znix.xftl.game.RealSoundManager ?: return "miss once: no sound manager"
        fun pieces() = (player.projectiles + enemy.projectiles)
            .filterIsInstance<xyz.znix.xftl.weapons.AbstractWeaponProjectile>().filter { it.type === bp }
        val seen = java.util.IdentityHashMap<Any, Boolean>()
        var outside = 0
        var misses = 0
        var volleys = 0
        sounds.traceSink = { kind, name -> if (kind == "play" && name == "miss") misses++ }
        try {
            while (outside == 0 && volleys < 5) {
                volleys++
                // the last volley's pieces have long reached their points (and played what they play)
                player.projectiles.clear(); enemy.projectiles.clear()
                es.instantCharge()
                check(es.activeShields >= 1) { "the pirate's shields are down (${es.selectedShieldBars} bars)" }
                enemy.browserDiagnosticDodge = 100
                w.timeCharged = w.chargeTime
                weapons.selectedTargets.targetRoom(0, room)
                var n = 0
                while (pieces().isEmpty() && n++ < 300) main.update(container, 1f / 60f)
                val volley = pieces()
                check(volley.isNotEmpty()) { "the Flak I never fired at room ${room.id}" }
                for (p in volley) if (seen.put(p, true) == null && enemy.rooms.none { it.containsShipSpace(p.calculateTargetPosition()) }) outside++
                n = 0
                while (pieces().isNotEmpty() && n++ < 900) main.update(container, 1f / 60f)
            }
        } finally {
            sounds.traceSink = null
            enemy.browserDiagnosticDodge = null
        }
        check(outside >= 1) { "no piece of $volleys Flak I volleys was aimed outside every room of the pirate" }
        check(misses == seen.size) {
            "${seen.size} Flak I pieces at a pirate dodging every roll ($outside aimed outside every room) " +
                "played miss $misses times; the original plays it once a piece, at the shield"
        }
        return "miss once: ${seen.size} pieces in $volleys volleys ($outside aimed outside every room), $misses miss"
    }

    /**
     * CC. Projectile::CollisionCheck (0x459550) plays the body's own hitShieldSound (+0x23c) when a shield stops it.
     *     An asteroid's is one of hitShield1-3 (GetAsteroid 0x40aa00); no blueprint list stands behind it. In
     *     1.6.14 every asteroid that took the Kestrel's layer played hitShield.
     *     Checked: an asteroid carrying "hitShield2" flown at the Kestrel's layer with no dodge: the layer goes and
     *     hitShield2 plays once.
     */
    private fun asteroidShieldSound(main: MainGame, container: GameContainer): String {
        val state = game(main, container)
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        val ship = state.player
        val sh = ship.shields ?: error("no shields")
        if (sh.selectedShieldBars < 1) {
            ship.purchasedReactorPower = 25
            ship.updateAvailablePower()
            sh.energyLevels = maxOf(sh.energyLevels, 2)
            repeat(2) { sh.increasePower() }
        }
        sh.instantCharge()
        val before = sh.activeShields
        check(before >= 1) { "the Kestrel's shields are down (${sh.selectedShieldBars} bars)" }
        val sounds = state.content.sounds as? xyz.znix.xftl.game.RealSoundManager ?: return "asteroid shield sound: no sound manager"
        val room = ship.rooms.maxByOrNull { it.width * it.height } ?: error("the Kestrel has no rooms")
        val rock = xyz.znix.xftl.environment.AsteroidProjectile(room, intArrayOf(0, 0))
        rock.nativeFields.hitShieldSound = "hitShield2"
        rock.nativeFields.hitSolidSound = "hitHull1"
        rock.nativeFields.missSound = "miss"
        rock.setInitialPath(xyz.znix.xftl.math.ConstPoint(-400, room.pixelCentre.y), room.pixelCentre)
        val plays = ArrayList<String>()
        sounds.traceSink = { kind, name -> if (kind == "play") plays.add(name) }
        ship.browserDiagnosticDodge = 0
        var n = 0
        try {
            ship.projectiles.add(rock)
            while (!rock.deathAnimationRunning && rock in ship.projectiles && n++ < 1800) main.update(container, 1f / 60f)
        } finally {
            sounds.traceSink = null
            ship.browserDiagnosticDodge = null
            ship.projectiles.remove(rock)
        }
        val shieldPlays = plays.filter { it.startsWith("hitShield") }
        check(rock.deathAnimationRunning && sh.activeShields == before - 1 && shieldPlays == listOf("hitShield2")) {
            "an asteroid carrying hitShield2 at the Kestrel's $before layers: stopped ${rock.deathAnimationRunning} after " +
                "$n frames, ${sh.activeShields} layers left, plays $plays; the original plays its hitShield2 once"
        }
        return "asteroid shield sound: stopped after $n frames, plays $plays"
    }

    /** ShipGraph::shipBox (ComputeCenter 0x464880) worked out here from the rooms: {x, y, w, h}, the layout offset in. */
    private fun roomsBox(s: xyz.znix.xftl.Ship): IntArray {
        val minX = s.rooms.minOf { it.offsetX }; val minY = s.rooms.minOf { it.offsetY }
        val maxX = s.rooms.maxOf { it.offsetX + it.pixelWidth }; val maxY = s.rooms.maxOf { it.offsetY + it.pixelHeight }
        return intArrayOf(minX, minY, maxX - minX, maxY - minY)
    }

    /**
     * DD. Ship::OnRenderJump (0x48cad0) translates by ShipGraph::shipBox's corner and puts the flash at (w p, h / 2) for
     *     the player and at (w / 2, h - h p) for a ship in the target box: the rooms' box (the layout loader 0x4919e0
     *     adds X_OFFSET/Y_OFFSET to each room), not the hull image, which sits at that corner plus the blueprint's img
     *     offset. Natively the Mantis ship escaping from the target box runs its flash up its 175 px
     *     rooms' box (the bright centre rises 41 and 50 px a frame), not the 316 px hull image.
     *     Checked: the player's start, middle and end (Kestrel A: box (0, 70, 525, 210), hull image at (-59, -33)
     *     652 x 418), and a pirate's bottom and top.
     */
    private fun jumpFlashBox(main: MainGame, container: GameContainer): String {
        val state = game(main, container)
        val player = state.player
        val b = roomsBox(player)
        if (!BrowserGameplayParityDiagnostics.modded)
            check(b.contentEquals(intArrayOf(0, 70, 525, 210))) { "Kestrel A's rooms' box ${b.toList()}, the layout gives (0, 70, 525, 210)" }
        val p0 = player.jumpFlareCentre(0f); val pm = player.jumpFlareCentre(0.5f); val p1 = player.jumpFlareCentre(1f)
        val mid = (b[1] + b[3] / 2).toFloat()
        check(p0 == Pair(b[0].toFloat(), mid) && pm == Pair(b[0] + b[2] * 0.5f, mid) && p1 == Pair((b[0] + b[2]).toFloat(), mid)) {
            "the player's flash at $p0, $pm, $p1; the original's runs from (${b[0]}, $mid) to (${b[0] + b[2]}, $mid) over the rooms' box ${b.toList()}"
        }
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), xyz.znix.xftl.game.Difficulty.NORMAL, 3, 71)
        val enemy = state.enemy ?: error("no enemy ship")
        val e = roomsBox(enemy)
        val e0 = enemy.jumpFlareCentre(0f); val e1 = enemy.jumpFlareCentre(1f)
        val cx = (e[0] + e[2] / 2).toFloat()
        check(e0 == Pair(cx, (e[1] + e[3]).toFloat()) && e1 == Pair(cx, e[1].toFloat())) {
            "the enemy's flash from $e0 to $e1; the original's runs from ($cx, ${e[1] + e[3]}) up to ($cx, ${e[1]}) over the rooms' box ${e.toList()}"
        }
        check(enemy.hullOffset.y != e[1] || enemy.hullHeight != e[3]) { "the pirate's hull image lies on its rooms' box: no test" }
        return "jump flash box: player ${b.toList()}, enemy ${e.toList()}"
    }

    /**
     * EE. Ship::OnLoop (0x493f70) starts each wreck explosion at (x + rand() % (w - 32), y + rand() % h) of
     *     ShipGraph::shipBox, the rooms' box with the layout offset. Kestrel A's layout has Y_OFFSET 2, so its box
     *     starts 70 px down. Natively
     *     (the first 3 s) the original's explosion pixels lie in rows 240-460.
     *     Checked: the box the wreck draws its explosions in is the rooms' box, and every explosion of
     *     the first 1.5 s (one every 0 to 0.45 s, so at least 3) starts inside it.
     */
    private fun wreckBox(main: MainGame, container: GameContainer): String {
        val state = game(main, container)
        val ship = state.player
        val b = roomsBox(ship)
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        val wreck = ship.diagnosticWreckBox.toList()
        check(wreck == b.toList()) { "the wreck's explosions start in $wreck, not the rooms' box ${b.toList()}" }
        ship.health = 0
        val spots = LinkedHashSet<xyz.znix.xftl.math.ConstPoint>()
        var t = 0f
        while (t < 1.5f) {
            main.update(container, .02f)
            t += .02f
            spots += ship.diagnosticBlastSpots
        }
        check(spots.size >= 3) { "${spots.size} explosions on the wreck in 1.5 s" }
        val out = spots.filter { it.x < b[0] || it.x >= b[0] + maxOf(b[2] - 32, 1) || it.y < b[1] || it.y >= b[1] + b[3] }
        check(out.isEmpty()) {
            "${out.size} of ${spots.size} explosions start outside the rooms' box ${b.toList()}: ${out.take(4).map { "(${it.x}, ${it.y})" }}"
        }
        return "wreck box: ${spots.size} explosions inside ${b.toList()}"
    }

    /**
     * FF. Ship::OnRenderJump (0x48cad0) draws the flash with CSurface::GL_BlitPixelImage (0x5b31a0): glowing_star.png
     *     sampled nearest, also inside the player's jump zoom, where only the player's hull primitive is antialiased
     *     (GL_SetPrimitiveAntialias(shipId == 0)). Natively the original's star shows blocks
     *     of about 2.5 px at the ship's zoom. Checked: the Kestrel's flash at
     *     p 0.5 (600 ship px from the 64 px star) under a 0.5 scale, 4.7 screen px a texel: in its top ray at least
     *     half the lit pixels equal their right neighbour (nearest gives about 0.8, linear about 0.02).
     */
    private fun jumpFlashPixels(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val state = game(main, container)
        val ship = state.player
        val (cx, cy) = ship.jumpFlareCentre(0.5f)
        main.render(container, graphics)
        graphics.markCurrentImageTransformSource()
        graphics.pushTransform()
        try {
            graphics.loadIdentityMatrix()
            graphics.colour = xyz.znix.xftl.rendering.Colour.black
            graphics.fillRect(440f, 200f, 400f, 400f)
            graphics.colour = xyz.znix.xftl.rendering.Colour.white
            // the flash's centre at (640, 400) on the canvas
            graphics.translate(640f - cx * 0.5f, 400f - cy * 0.5f)
            graphics.scale(0.5f, 0.5f)
            ship.drawJumpFlare(graphics, 0.375f)
        } finally { graphics.popTransform() }
        val w = 100
        val px = BrowserPixels.read(590, 250, w, 100)
        var lit = 0
        var same = 0
        for (y in 0 until 100) for (x in 0 until w - 1) {
            val i = (y * w + x) * 4
            val a = intArrayOf(px[i].toInt() and 255, px[i + 1].toInt() and 255, px[i + 2].toInt() and 255)
            if (maxOf(a[0], a[1], a[2]) <= 20) continue
            lit++
            if (a[0] == (px[i + 4].toInt() and 255) && a[1] == (px[i + 5].toInt() and 255) && a[2] == (px[i + 6].toInt() and 255)) same++
        }
        check(lit >= 500) { "only $lit lit pixels in the flash's top ray" }
        check(same * 2 >= lit) {
            "the flash's top ray under a 0.5 scale: $same of $lit lit pixels equal their right neighbour; the original samples the star nearest (blocks of 4-5 px)"
        }
        return "jump flash pixels: $same of $lit equal neighbours"
    }

    /**
     * GG. CSurface::GL_RenderPrimitive (0x5b4cf0) binds a texture linear only for a primitive flagged antialiased
     *     (GL_SetPrimitiveAntialias 0x5b4cd0, whose only caller is Ship::OnRenderJump, for the player's hull) or under
     *     GL_ForceAntialias, which nothing calls: inside the jump's zoom (CommandGui::RenderStatic 0x535070: the planet
     *     and fleet at 0.95, the asteroid field at 0.7, the player's ship at 0.25) all else samples nearest. Natively
     *     the original's planet_red shows its texels through the jump.
     *     Checked on the 1280 x 720 frame, 0.6 s into a jump: the scene's and
     *     the asteroids' zoom pick nearest sampling and end with their matrix; drawn on black, the zoomed bubble differs
     *     from an all-linear frame while the hull's middle equals it.
     */
    private fun jumpSceneNearest(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val backgroundWas = BrowserDebug.parityNoBackground
        BrowserDebug.parityNoBackground = true
        try {
            return jumpSceneNearestOnBlack(main, container, graphics)
        } finally {
            BrowserDebug.parityNoBackground = backgroundWas
        }
    }

    private fun jumpSceneNearestOnBlack(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val state = game(main, container)
        if (state.isPaused) state.toggleQuickPause()
        val ship = state.player
        ship.shields?.activeShields = 1
        ship.fuelCount = 5
        state.beginJumpOut(state.currentBeacon.neighbours.first())
        var t = 0f
        while (t < 0.6f) { main.update(container, .05f); t += .05f }
        check(state.isPlayerJumping) { "the jump ended within 0.6 s" }
        main.render(container, graphics)
        check(state.isNativeCanvas) { "not drawn on the 1280 x 720 frame" }
        check(state.jumpSceneScale < 1f) { "the scene is not zoomed 0.6 s into the jump: ${state.jumpSceneScale}" }
        graphics.markCurrentImageTransformSource()
        val nearestWas = graphics.nearestFiltering
        graphics.pushTransform()
        state.applyJumpScene(graphics)
        val scene = Graphics.currentImageFiltering()
        graphics.popTransform()
        graphics.pushTransform()
        state.applyJumpAsteroids(graphics)
        val asteroids = Graphics.currentImageFiltering()
        graphics.popTransform()
        check(scene == org.lwjgl.opengl.GL11.GL_NEAREST && asteroids == org.lwjgl.opengl.GL11.GL_NEAREST) {
            "the jump's zoomed planet samples ${if (scene == org.lwjgl.opengl.GL11.GL_NEAREST) "nearest" else "linear"}, the asteroids " +
                "${if (asteroids == org.lwjgl.opengl.GL11.GL_NEAREST) "nearest" else "linear"}; the original draws both nearest"
        }
        check(graphics.nearestFiltering == nearestWas) { "nearest sampling outlives the zoom's matrix" }

        // the ship's zoom about its hull centre: screen = offset + centre + s (p - centre)
        val o = state.playerShipOffsetPoint
        val s = 1f - 0.75f
        val cx = ship.hullCentreX
        val cy = ship.hullCentreY
        fun sx(x: Float) = (o.x + cx + s * (x - cx)).toInt()
        fun sy(y: Float) = (o.y + cy + s * (y - cy)).toInt()
        val x0 = sx(ship.shieldOrigin.x - ship.shieldHalfSize.x.toFloat()) - 4
        val y0 = sy(ship.shieldOrigin.y - ship.shieldHalfSize.y.toFloat()) - 4
        val w = sx(ship.shieldOrigin.x + ship.shieldHalfSize.x.toFloat()) + 4 - x0
        val h = sy(ship.shieldOrigin.y + ship.shieldHalfSize.y.toFloat()) + 4 - y0
        val a = BrowserPixels.read(x0, y0, w, h)
        val linearWas = graphics.linearFiltering
        graphics.linearFiltering = true
        val b = try {
            main.render(container, graphics)
            BrowserPixels.read(x0, y0, w, h)
        } finally { graphics.linearFiltering = linearWas }
        val (fx, fy) = ship.jumpFlareCentre(0f)
        val flashX = sx(fx); val flashY = sy(fy)
        val box = roomsBox(ship)
        val hx0 = sx(box[0] + box[2] * 0.55f); val hx1 = sx(box[0] + box[2] * 0.8f)
        val hy0 = sy(box[1] + box[3] * 0.35f); val hy1 = sy(box[1] + box[3] * 0.65f)
        var bubble = 0
        var hull = 0
        var hullDiff = 0
        for (y in 0 until h) for (x in 0 until w) {
            val px = x0 + x; val py = y0 + y
            if (abs(px - flashX) <= 12 && abs(py - flashY) <= 12) continue
            val i = (y * w + x) * 4
            val d = maxOf(abs((a[i].toInt() and 255) - (b[i].toInt() and 255)), abs((a[i + 1].toInt() and 255) - (b[i + 1].toInt() and 255)),
                abs((a[i + 2].toInt() and 255) - (b[i + 2].toInt() and 255)))
            if (px in hx0 until hx1 && py in hy0 until hy1) {
                hull++
                if (d > 2) hullDiff++
            } else if (d > 2) bubble++
        }
        check(hull >= 100) { "only $hull pixels of the hull's middle at ($hx0, $hy0)-($hx1, $hy1)" }
        check(hullDiff == 0) {
            "$hullDiff of the zoomed hull's $hull middle pixels differ from linear sampling; the original's player hull is antialiased in the jump"
        }
        check(bubble >= 30) {
            "the zoomed ship around its hull ($x0, $y0, $w x $h) draws as linear sampling does ($bubble pixels apart); the original samples the bubble nearest"
        }
        return "jump scene nearest: planet and asteroids nearest, bubble $bubble pixels from linear, hull's middle $hull equal"
    }

    /**
     * HH. Animation::OnRender (0x5bc470) scales by the animation's own scale (the wreck's blow-apart sets 2 on its
     *     explosion_random, Ship::OnLoop 0x493f70) and Shields::OnRenderBaseShield (0x632410) by the shieldsUp
     *     tracker, then draw with GL_RenderPrimitive (0x5b4cf0): nearest, as nothing there is antialiased. Natively
     *     the original's double-size blasts show 2 x 2 pixel blocks.
     *     Checked on the 1280 x 720 frame: a double-size explosion1 drawn as the wreck draws it is made of
     *     uniform 2 x 2 blocks, and the player's bubble half grown samples nearest.
     */
    private fun scaledEffectsNearest(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val state = game(main, container)
        main.render(container, graphics)
        check(state.isNativeCanvas) { "not drawn on the 1280 x 720 frame" }
        graphics.markCurrentImageTransformSource()
        val blast = xyz.znix.xftl.Ship.FloatingAnimation(state, state.animations["explosion1"], xyz.znix.xftl.math.ConstPoint(0, 0), 2f)
        blast.update(0.1f)
        val frame = state.animations["explosion1"].startSingle(state).currentFrame
        val w = frame.width * 2
        val h = frame.height * 2
        graphics.pushTransform()
        try {
            graphics.loadIdentityMatrix()
            graphics.colour = xyz.znix.xftl.rendering.Colour.black
            graphics.fillRect(380f, 180f, w + 40f, h + 40f)
            graphics.colour = xyz.znix.xftl.rendering.Colour.white
            graphics.translate(400f, 200f)
            blast.render(graphics)
        } finally { graphics.popTransform() }
        val px = BrowserPixels.read(400, 200, w, h)
        var lit = 0
        var uniform = 0
        for (by in 0 until h / 2) for (bx in 0 until w / 2) {
            val corners = listOf(0 to 0, 1 to 0, 0 to 1, 1 to 1).map { (dx, dy) ->
                val i = ((by * 2 + dy) * w + bx * 2 + dx) * 4
                ((px[i].toInt() and 255) shl 16) or ((px[i + 1].toInt() and 255) shl 8) or (px[i + 2].toInt() and 255)
            }
            if (corners.all { it == 0 }) continue
            lit++
            if (corners.all { it == corners[0] }) uniform++
        }
        check(lit >= 50) { "only $lit lit blocks in the double-size explosion1" }
        check(uniform * 10 >= lit * 9) {
            "the wreck's double-size explosion1: $uniform of $lit lit 2 x 2 blocks uniform; the original samples it nearest (every block uniform)"
        }

        val ship = state.player
        val sh = ship.shields ?: error("no shields")
        sh.activeShields = 1
        sh.upTracker.start()
        sh.upTracker.current = sh.upTracker.time / 2f
        val filters = ArrayList<Int>()
        graphics.diagnosticFilterLog = { image, filter -> if (image.texture === ship.shieldImage.texture) filters += filter }
        try {
            main.render(container, graphics)
        } finally { graphics.diagnosticFilterLog = null }
        sh.upTracker.current = sh.upTracker.time
        check(filters.isNotEmpty()) { "the half-grown bubble drew nothing" }
        check(filters.all { it == org.lwjgl.opengl.GL11.GL_NEAREST }) {
            "the player's bubble half grown samples ${filters.map { if (it == org.lwjgl.opengl.GL11.GL_NEAREST) "nearest" else "linear" }}; the original draws it nearest"
        }
        return "scaled effects nearest: $uniform of $lit blast blocks uniform, bubble growing ${filters.size} draws nearest"
    }

    /**
     * II. Shields::SetBaseEllipse (0x631830) takes Ship::GetBaseEllipse (0x48bd90), the layout's ELLIPSE, for every
     *     ship: collisions, hit ripples (GL_DrawShield with +0x1d4 and the b/a ratio) and drone orbits. Shields::RenderBase
     *     (0x631cb0) draws the player's bubble image at its own size, translated by the ellipse's centre less half the
     *     image; an enemy's, and under Hyperspace (CustomSuperShield.cpp Shields::RenderBase) every ship's, scaled to
     *     2a x 2b.
     *     Checked: both ships'
     *     ellipses and the Federation cruiser's bubble's corners as drawn (the Stealth starts without shields).
     */
    private fun shieldEllipse(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val out = ArrayList<String>()
        for (name in listOf("PLAYER_SHIP_STEALTH", "PLAYER_SHIP_FED")) {
            val state = game(main, container, name)
            val ship = state.player
            val e = ship.type.shieldEllipse.size
            check(ship.shieldHalfSize.x == e.x && ship.shieldHalfSize.y == e.y) {
                "$name's shield ellipse is ${ship.shieldHalfSize.x} x ${ship.shieldHalfSize.y}, its layout's ${e.x} x ${e.y}; " +
                    "the original collides and ripples on the layout's"
            }
            // the Stealth starts without a shield system: only its ellipse is checked
            val sh = ship.shields ?: if (name == "PLAYER_SHIP_STEALTH") {
                out += "$name ellipse ${e.x} x ${e.y}"
                continue
            } else error("$name has no shields")
            sh.activeShields = 1
            val img = ship.shieldImage
            val rects = ArrayList<FloatArray>()
            graphics.diagnosticDrawLog = { image, r -> if (image.texture === img.texture) rects += r }
            try {
                main.render(container, graphics)
            } finally { graphics.diagnosticDrawLog = null }
            check(rects.isNotEmpty()) { "$name's bubble drew nothing" }
            val o = ship.shieldOrigin
            val hs = xyz.znix.xftl.hs.HS.active
            val hw = if (hs) e.x.toFloat() else img.width / 2f
            val hh = if (hs) e.y.toFloat() else img.height / 2f
            val want = floatArrayOf(o.x - hw, o.y - hh, o.x + hw, o.y + hh)
            val r = rects[0]
            check(r.indices.all { abs(r[it] - want[it]) < 0.01f }) {
                "$name's bubble (image ${img.width} x ${img.height}, ellipse ${e.x} x ${e.y}) drawn over ${r.toList()}; the original's " +
                    "${want.toList()}" + if (hs) " (Hyperspace: the ellipse)" else " (the image's own size)"
            }
            out += "$name ellipse ${e.x} x ${e.y}, bubble ${r[2] - r[0]} x ${r[3] - r[1]} from (${r[0]}, ${r[1]})"
        }
        return "shield ellipse: " + out.joinToString(", ")
    }
}
