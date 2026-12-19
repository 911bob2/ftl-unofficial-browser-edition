package ftl.browser

import xyz.znix.xftl.Ship
import xyz.znix.xftl.drones.AbstractExternalDrone
import xyz.znix.xftl.game.ArmamentHackSparks
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.hs.systems.HsSystemState
import xyz.znix.xftl.math.Matrix3f
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.Drones
import xyz.znix.xftl.systems.MainSystem
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.AbstractWeaponInstance
import xyz.znix.xftl.weapons.DroneBlueprint
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The sparks on hacked weapon and drone boxes, and stun pictures.
 *
 * A. The box sparks' loop (box sparks). Every ArmamentBox holds a hackAnimation (stun_spark_big, 10 frames of 70 x 70 in
 *    1 s) that its constructor (1.6.14 0x50cfd0) puts at (0, 0) with MaskY(0, 39) and the frame's whole width.
 *    ArmamentControl::OnLoop (0x56ff00, from CommandGui::OnLoop, which runs paused or not) runs every box's OnLoop
 *    (0x50bab0): GetHacked() (WeaponBox 0x506a30 and DroneBox 0x56d710: not empty, the armament's iHackLevel above 1)
 *    starts stopped sparks, otherwise they stop; Animation::Update; at the end of a cycle bAlwaysMirror = rand() & 1,
 *    position (rand() % 25, 0), MaskY(rand() % 31, 39), MaskX(0, 69) and a new start. The boxes live for the run, so
 *    rebuilding the HUD keeps them, and a new hack starts where the last cycle was.
 * B. Where they are drawn (box spark draws). ArmamentBox::OnRender (0x50b2b0) draws them after RenderBox (the missile and
 *    drone icons, the charges, the chain icon, Hyperspace's cooldown numbers) from the box's location (the weapon slot's
 *    8 px left, WeaponBox's constructor 0x506e30), a quad of the mask's size showing the frame's rows counted from the
 *    bottom (Animation::OnRender 0x5bc470, GL_CreateImagePartialPrimitive), mirrored by bAlwaysMirror.
 * C. A destroyed ship (dead ship sparks). ShipManager::OnLoop (0x4abd40) gives every weapon of the weapons system
 *    WeaponAnimation::SetHacked(0) once the hull is gone, which stops its launcher's sparks.
 *    (ArtillerySystem's ShipDestroyed is the empty base 0x7568c0: the artillery's stay as they are.)
 * D. A drone's stun (drone stun). Drone::GetStunned (0x76a4c0) and SpaceDrone::GetStunned (0x756a10) read the drone's
 *    own iHackLevel, which DroneSystem::OnLoop (0x639a50) sets through SetHacked; the hacking drone's is set by
 *    HackingSystem::OnLoop (0x62dc80) from the hacking system's own bUnderAttack ? iHackEffect : 0.
 * E. The sparks on a stunned drone (drone sparks). SpaceDrone::UpdatePoweredDown (0x427be0) runs hackSparks while the
 *    drone is stunned (stopped when it is unpowered), a new mirror at each cycle's end; RenderDrone draws its current frame
 *    at (-16, -16) from the drone whenever it is stunned, masked to the frame's left 32 columns and bottom 32 rows
 *    (constructor 0x426930).
 */
internal object GameplayParityR34Fire7Checks {
    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val stream = BrowserRandom.nativeStream
        BrowserRandom.restore("3439")
        NativeRandom.restore("3439")
        BrowserRandom.nativeStream = false
        val touchWas = TouchMode.enabled
        val viewWas = BrowserEngine.diagnosticView()
        val results = ArrayList<String>()
        val failures = ArrayList<String>()
        fun case(name: String, block: () -> String) {
            try {
                results += block()
            } catch (e: Throwable) {
                failures += "$name: " + (e.message ?: e::class.simpleName)
            } finally {
                BrowserEngine.resetInput()
            }
        }
        try {
            TouchMode.enabled = false
            BrowserEngine.viewSize(1280, 720)
            case("box sparks") { boxSparks(main, container) }
            case("box spark draws") { boxSparkDraws(main, container) }
            case("dead ship sparks") { deadShipSparks(main, container) }
            case("drone stun") { droneStun(main, container) }
            case("hacking drone stun") { hackingDroneStun(main, container) }
            case("drone sparks") { droneSparks(main, container) }
        } finally {
            TouchMode.enabled = touchWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserRandom.nativeStream = stream
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "hacked box and stun sparks ok: " + results.joinToString("; ")
    }

    /** The weapon box strip the shots crop (x, y, w, h): the four boxes, the cooldown numbers above them. */
    private val BOX_REGION = intArrayOf(230, 596, 420, 74)

    /**
     * Fixed places, rows and mirrors of the box sparks' cycles after the first, by weapon box (0: Artemis, 1: Burst
     * Laser II).
     */
    private val FORCED: List<List<Triple<Int, Int, Boolean>>> = listOf(
        listOf(Triple(1, 20, true), Triple(2, 22, true), Triple(4, 9, true), Triple(19, 20, true), Triple(8, 0, true)),
        listOf(Triple(0, 26, false), Triple(17, 19, false), Triple(13, 26, false), Triple(24, 29, true), Triple(10, 2, false))
    )

    /** The frame step these checks run at: 50125 / 3e6 s (about 1/60 s). */
    private const val CAPTURE_STEP = 50125f / 3000000f

    /**
     * Frames of the Kestrel's weapon boxes (the start loadout, both weapons unpowered) through 220 loops of
     * [CAPTURE_STEP] of a hacking pulse on its weapons and 90 more paused
     * (`hsRuntimeProbe("r34-fire7-shots")`), compared with a recorded run of the original: one JSON line per loop with each box's location and sparks, and the [BOX_REGION]
     * crop; the whole frame for the loop before the pulse. Later cycles are put at fixed places ([FORCED]).
     */
    fun shots(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val touchWas = TouchMode.enabled
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        val rows = ArrayList<String>()
        try {
            BrowserRandom.restore("3439")
            NativeRandom.restore("3439")
            TouchMode.enabled = false
            BrowserEngine.diagnosticFrameW = 0
            BrowserEngine.viewSize(1280, 720)
            BrowserCanvasShot.size(1280, 720)
            val state = fixture(main, container, enemy = false)
            val ui = state.shipUI
            val weapons = state.player.weapons!!
            // both weapons unpowered
            for (hp in state.player.hardpoints) hp.weapon?.let { weapons.setWeaponPower(it, false) }
            repeat(120) { state.update(container, 1 / 60f) }
            val restarts = IntArray(2)
            fun frame(i: Int) {
                main.render(container, BrowserEngine.diagnosticGraphics())
                xyz.znix.xftl.rendering.DrawQueue.drain()
                val boxes = (0 until 4).joinToString(",") { k ->
                    val b = ui.diagnosticArmamentBox(weapons, k)
                    val s = ui.diagnosticBoxSparks(false, k)
                    if (b == null || s == null) "null" else
                        "{\"loc\":[${b.pos.x - 8},${b.pos.y}],\"running\":${s.running},\"time\":${s.time},\"frame\":${s.frame}," +
                            "\"x\":${s.x},\"p\":${s.maskYPos},\"w\":${s.maskW},\"mirror\":${s.mirror}}"
                }
                val r = BOX_REGION
                val png = if (i < 0) BrowserCanvasShot.png() else BrowserCanvasShot.pngRegion(r[0], r[1], r[2], r[3])
                rows += "{\"run\":\"box\",\"i\":$i,\"paused\":${state.isPaused},\"region\":[${r.joinToString(",")}],\"boxes\":[$boxes]," +
                    "\"png\":${BrowserDebug.quote(png)}}"
            }
            frame(-1)
            hack(weapons, true)
            for (i in 0 until 310) {
                if (i == 220 && !state.isPaused) state.toggleQuickPause()
                val before = (0 until 2).map { ui.diagnosticBoxSparks(false, it)?.time ?: 0f }
                state.update(container, CAPTURE_STEP)
                for (k in 0 until 2) {
                    val s = ui.diagnosticBoxSparks(false, k) ?: continue
                    if (s.running && s.time == 0f && before[k] > 0f) {
                        val f = FORCED[k].getOrNull(restarts[k]++) ?: continue
                        s.x = f.first.toFloat()
                        s.maskYPos = f.second
                        s.mirror = f.third
                    }
                }
                frame(i)
            }
            hack(weapons, false)
            mountShots(main, container, rows)
        } finally {
            BrowserEngine.diagnosticFrameW = 0
            TouchMode.enabled = touchWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserCanvasShot.size(shotWas[0], shotWas[1])
            BrowserEngine.resetInput()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        return rows.joinToString("\n")
    }

    /**
     * The player's Artemis launcher (powered) through 75 loops of a hacking pulse:
     * rows with run "mount", the launcher's corners on screen, its sparks' state and a crop 30 px around it (the whole
     * frame for the loop before the pulse). Only the first cycle (place (0, 0), not mirrored) needs no pick.
     */
    private fun mountShots(main: MainGame, container: GameContainer, rows: ArrayList<String>) {
        val graphics = BrowserEngine.diagnosticGraphics()
        val state = fixture(main, container, enemy = false)
        val ship = state.player
        val weapons = ship.weapons!!
        val w = ship.hardpoints[0].weapon ?: return
        for (hp in ship.hardpoints) hp.weapon?.let { weapons.setWeaponPower(it, false) }
        check(weapons.setWeaponPower(w, true)) { "fixture: the ${w.type.name} did not power" }
        repeat(120) { state.update(container, 1 / 60f) }
        fun corners(): FloatArray? {
            val draws = drawsOf(main, container, graphics)
            val l = w.animation.spriteAt(w.ship.sys, w.chargeAnimFrame)
            val d = draws.firstOrNull { same(it.image, l) && it.r[0] == 0f && it.r[1] == 0f } ?: return null
            val m = d.t
            fun ap(x: Float, y: Float) = floatArrayOf(m.m00 * x + m.m01 * y + m.m02, m.m10 * x + m.m11 * y + m.m12)
            val a = ap(d.r[0], d.r[1])
            val b = ap(d.r[2], d.r[3])
            return floatArrayOf(minOf(a[0], b[0]), minOf(a[1], b[1]), maxOf(a[0], b[0]), maxOf(a[1], b[1]))
        }
        val c0 = corners() ?: return
        val region = intArrayOf(c0[0].toInt() - 30, c0[1].toInt() - 30, (c0[2] - c0[0]).toInt() + 60, (c0[3] - c0[1]).toInt() + 60)
        fun frame(i: Int) {
            val c = corners()
            val sp = w.hackSparks
            val png = if (i < 0) BrowserCanvasShot.png() else BrowserCanvasShot.pngRegion(region[0], region[1], region[2], region[3])
            rows += "{\"run\":\"mount\",\"i\":$i,\"region\":[${region.joinToString(",")}],\"launcher\":" +
                "${if (c == null) "null" else "[${c.joinToString(",")}]"},\"sparks\":{\"running\":${sp.running},\"time\":${sp.time}," +
                "\"frame\":${sp.frame},\"x\":${sp.x},\"y\":${sp.y},\"mirror\":${sp.mirror},\"mask\":[${sp.maskW},${sp.maskH}]}," +
                "\"png\":${BrowserDebug.quote(png)}}"
        }
        frame(-1)
        hack(weapons, true)
        try {
            for (i in 0 until 75) {
                state.update(container, CAPTURE_STEP)
                frame(i)
            }
        } finally {
            hack(weapons, false)
        }
    }

    // ---- fixtures ----------------------------------------------------------------------------------------------------

    /** The Kestrel, against a pirate for [enemy]; the game running, autofire off. */
    private fun fixture(main: MainGame, container: GameContainer, ship: String = "PLAYER_SHIP_HARD", enemy: Boolean = true): InGameState {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, ship)
        if (enemy) state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        state.debugFlags.noEnemyFire.set = true
        state.debugFlags.noCrewDamage.set = true
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        state.player.weapons?.setAutofire(false)
        return state
    }

    private fun blueprint(state: InGameState, name: String): AbstractWeaponBlueprint =
        state.blueprintManager.getOrNull(name) as? AbstractWeaponBlueprint ?: error("no $name blueprint")

    /** [ship]'s first weapon slots hold [names] (the others empty), [powered] powered, the reactor ample. */
    private fun arm(state: InGameState, ship: Ship, names: List<String>, powered: List<Int> = names.indices.toList()): List<AbstractWeaponInstance> {
        val weapons = ship.weapons ?: error("fixture: ${ship.type.name} has no weapons system")
        check(ship.hardpoints.size >= names.size) { "fixture: ${ship.hardpoints.size} mounts" }
        for (hp in ship.hardpoints) hp.weapon?.let { weapons.setWeaponPower(it, false) }
        ship.purchasedReactorPower = maxOf(ship.purchasedReactorPower, 25)
        ship.updateAvailablePower()
        weapons.energyLevels = 8
        for (hp in ship.hardpoints) hp.weapon = null
        val out = names.mapIndexed { i, n ->
            blueprint(state, n).buildInstance(ship).also { w ->
                ship.hardpoints[i].weapon = w
                w.bindToWeaponsSystem(weapons)
            }
        }
        if (ship.isPlayerShip) ship.cargoUpdated()
        ship.updateAvailablePower()
        for (i in powered) check(weapons.setWeaponPower(out[i], true) && out[i].isPowered) { "fixture: ${names[i]} in slot $i did not power" }
        if (ship.isPlayerShip) {
            state.shipUI.onJump()
            state.clickEvent = null
        }
        return out
    }

    /** A hacking pulse on [sys] as a landed drone's leaves it, or its end: iHackEffect 2 with bUnderAttack. */
    private fun hack(sys: MainSystem, on: Boolean) {
        sys.hsHackLevel = if (on) 2 else 0
        HsSystemState.of(sys).underAttack = if (on) true else null
    }

    /** The player's [name] system ([get]), installed in its free slot when the ship has none; null without a slot. */
    private fun <T> install(state: InGameState, name: String, get: (Ship) -> T?): T? {
        val ship = state.player
        get(ship)?.let { return it }
        val slot = ship.systemSlots.firstOrNull { it.system.name == name && it.room.system == null } ?: return null
        slot.room.setSystem(slot)
        state.shipUI.updateButtons()
        return get(ship)
    }

    /** The drone system with its slots emptied, the reactor ample, then [names] in the first slots, off. */
    private fun droneFixture(state: InGameState, names: List<String>): Drones? {
        val ship = state.player
        val drones = install(state, "drones") { it.drones } ?: return null
        ship.purchasedReactorPower = maxOf(ship.purchasedReactorPower, 25)
        ship.updateAvailablePower()
        drones.energyLevels = 8
        drones.drones.indices.forEach { drones.setDronePower(it, false); drones.drones[it]?.instance?.removeInstance(); drones.drones[it] = null }
        check(drones.drones.size >= names.size) { "fixture: ${drones.drones.size} drone slots" }
        for ((i, n) in names.withIndex())
            drones.drones[i] = Drones.DroneInfo(state.blueprintManager[n] as? DroneBlueprint ?: error("no $n blueprint"))
        state.shipUI.updateButtons()
        return drones
    }

    /** The HUD's boxes built again (PlayerShipUI builds them in the frame after updateButtons). */
    private fun rebuild(main: MainGame, container: GameContainer, state: InGameState) {
        state.shipUI.updateButtons()
        main.render(container, BrowserEngine.diagnosticGraphics())
        xyz.znix.xftl.rendering.DrawQueue.drain()
    }

    private fun near(a: Float, b: Float) = abs(a - b) < 0.02f

    // ---- draws -------------------------------------------------------------------------------------------------------

    private class Draw(val image: Image, val r: FloatArray, val t: Matrix3f)

    /** Every image draw of one frame, with its corners, source corners and the transform it was drawn through. */
    private fun drawsOf(main: MainGame, container: GameContainer, graphics: Graphics): List<Draw> {
        val out = ArrayList<Draw>()
        graphics.diagnosticDrawSrcLog = { image, r -> out += Draw(image, r, graphics.copyTransform()) }
        try {
            main.render(container, graphics)
            xyz.znix.xftl.rendering.DrawQueue.drain()
        } finally {
            graphics.diagnosticDrawSrcLog = null
        }
        return out
    }

    private fun same(a: Image, b: Image) =
        a.texture === b.texture && a.textureOffsetX == b.textureOffsetX && a.textureOffsetY == b.textureOffsetY

    /** The draws of the sparks' current frame. */
    private fun sparkDraws(state: InGameState, draws: List<Draw>, frame: Int): List<Int> {
        val spec = state.animations[ArmamentHackSparks.SPARKS]
        val img = spec.spriteAt(state, frame)
        return draws.indices.filter { same(draws[it].image, img) }
    }

    /**
     * The box sparks [s] as ArmamentBox::OnRender draws them from the box location ([boxX], [boxY]): the quad of the mask's
     * size at the place, the frame's rows mask_y_pos..+39 counted from the bottom, mirrored by bAlwaysMirror.
     */
    private fun expectBox(s: ArmamentHackSparks, boxX: Float, boxY: Float, frameW: Int, frameH: Int): FloatArray {
        val w = (if (s.maskW < 0) frameW else s.maskW).toFloat()
        val h = ArmamentHackSparks.ROWS.toFloat()
        val top = frameH - s.maskYPos - h
        return floatArrayOf(
            boxX + s.x, boxY + s.y, boxX + s.x + w, boxY + s.y + h,
            if (s.mirror) w else 0f, top, if (s.mirror) 0f else w, top + h
        )
    }

    /** [d] drew [e]: its corners as given to the draw (the HUD's own coordinates) and its source corners. */
    private fun matches(d: Draw, e: FloatArray): Boolean {
        val q = d.r
        return near(q[0], e[0]) && near(q[1], e[1]) && near(q[2], e[2]) && near(q[3], e[3]) &&
            near(d.r[4], e[4]) && near(d.r[5], e[5]) && near(d.r[6], e[6]) && near(d.r[7], e[7])
    }

    // ---- A: the box sparks' loop -------------------------------------------------------------------------------------

    private fun boxSparks(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val ui = state.shipUI
        val ship = state.player
        val weapons = ship.weapons!!
        arm(state, ship, listOf("LASER_BURST_1", "BEAM_1"), listOf(0))
        rebuild(main, container, state)
        val xs = HashSet<Int>()
        val ps = HashSet<Int>()
        val mirrors = HashSet<Boolean>()
        if (!state.isPaused) state.toggleQuickPause()
        try {
            state.update(container, 1 / 60f)
            val s0 = ui.diagnosticBoxSparks(false, 0) ?: error(
                "no sparks state for weapon box 0; ArmamentBox (constructor 0x50cfd0) holds its hackAnimation for the run"
            )
            val s1 = ui.diagnosticBoxSparks(false, 1)!!
            val s2 = ui.diagnosticBoxSparks(false, 2) ?: error("no sparks state for the empty weapon box 2")
            check(!s0.running && !s1.running) { "box sparks before any hack" }
            hack(weapons, true)
            state.update(container, 0.05f)
            check(state.isPaused) { "fixture: the game is not paused" }
            check(s0.running && near(s0.time, 0.05f) && s0.frame == 0) {
                "a hacked weapon's box sparks in a paused game: running ${s0.running} at ${s0.time} s frame ${s0.frame}; " +
                    "CommandGui::OnLoop runs ArmamentControl::OnLoop (0x56ff00) paused or not, and ArmamentBox::OnLoop " +
                    "(0x50bab0) starts them when GetHacked() and advances them by the frame's time"
            }
            check(s1.running) {
                "an unpowered hacked weapon's box shows no sparks; WeaponBox::GetHacked (0x506a30) reads the weapon's iHackLevel, " +
                    "not its power"
            }
            check(!s2.running) { "an empty weapon box runs sparks; GetHacked is false for an empty box" }
            check(s0.x == 0f && s0.y == 0f && !s0.mirror && s0.maskW < 0 && s0.maskYPos == 0) {
                "the first cycle at (${s0.x}, ${s0.y}) mirror ${s0.mirror} mask x ${s0.maskW} y ${s0.maskYPos}; the constructor " +
                    "(0x50cfd0) leaves (0, 0), not mirrored, the frame's whole width and MaskY(0, 39)"
            }
            // the HUD built again keeps the boxes' sparks (ArmamentControl keeps its boxes)
            rebuild(main, container, state)
            check(ui.diagnosticBoxSparks(false, 0) === s0 && s0.running && near(s0.time, 0.05f)) {
                "rebuilding the HUD lost the box sparks (time ${s0.time}); the boxes live for the run"
            }
            ui.updateAlways(0.5f)
            check(s0.frame == 5) { "frame ${s0.frame} at 0.55 s; stun_spark_big has 10 frames in 1 s" }
            ui.updateAlways(0.4f)
            check(s0.frame == 9 && s0.running) { "frame ${s0.frame} at 0.95 s" }
            val rng = BrowserRandom.snapshot()
            val nat = NativeRandom.snapshot()
            ui.updateAlways(0.1f)
            check(s0.running && s0.time == 0f && s0.frame == 0 && s0.maskW == 69) {
                "after 1.05 s the sparks are running ${s0.running} at ${s0.time} s frame ${s0.frame} mask x ${s0.maskW}; at the " +
                    "end of a cycle OnLoop masks them to MaskX(0, 69) and starts them again"
            }
            fun seen() {
                check(s0.x >= 0f && s0.x < 25f && s0.x == s0.x.toInt().toFloat() && s0.y == 0f && s0.maskYPos in 0..30) {
                    "sparks moved to (${s0.x}, ${s0.y}) mask y ${s0.maskYPos}; the original's (rand % 25, 0), MaskY(rand % 31, 39)"
                }
                xs += s0.x.toInt(); ps += s0.maskYPos; mirrors += s0.mirror
            }
            seen()
            repeat(60) {
                repeat(3) { ui.updateAlways(0.35f) }
                check(s0.running && s0.time == 0f) { "the box sparks did not start again after 1.05 s (time ${s0.time})" }
                seen()
            }
            check(mirrors.size == 2 && xs.size > 5 && ps.size > 5) {
                "61 restarts gave mirrors $mirrors, places $xs and mask rows $ps; each end draws a place, rows and a mirror"
            }
            check(BrowserRandom.snapshot() == rng && NativeRandom.snapshot() == nat) {
                "the box sparks drew from a gameplay stream; their picks only show (VisualRandom)"
            }
            // the pulse ends: stopped where they are, and the next starts at the last cycle's place
            val place = Triple(s0.x, s0.maskYPos, s0.mirror)
            hack(weapons, false)
            ui.updateAlways(0.2f)
            check(!s0.running && s0.time == 0f) { "the box sparks run on after the pulse (running ${s0.running}, ${s0.time} s)" }
            hack(weapons, true)
            ui.updateAlways(0.1f)
            check(s0.running && near(s0.time, 0.1f) && Triple(s0.x, s0.maskYPos, s0.mirror) == place) {
                "a new pulse's first cycle at (${s0.x}, ${s0.maskYPos}, ${s0.mirror}), the last at $place; Start(true) keeps " +
                    "the animation's place, mask and mirror"
            }
        } finally {
            hack(weapons, false)
            if (state.isPaused) state.toggleQuickPause()
        }
        // a drone box: the drone's own iHackLevel, deployed or not
        val drones = droneFixture(state, listOf("DEFENSE_1")) ?: return "box sparks: weapons; no drone slot"
        try {
            hack(drones, true)
            drones.update(0.05f)
            ui.updateAlways(0.05f)
            val d = ui.diagnosticBoxSparks(true, 0) ?: error("no sparks state for drone box 0")
            check(d.running) { "a hacked drone's box shows no sparks; DroneBox::GetHacked (0x56d710) reads the drone's iHackLevel" }
            check(ui.diagnosticBoxSparks(true, 1)?.running == false) { "an empty drone box runs sparks" }
        } finally {
            hack(drones, false)
        }
        return "box sparks: paused game, first cycle, ${xs.size} places, ${ps.size} mask rows, kept across HUD rebuilds, drone box"
    }

    // ---- B: where they are drawn -------------------------------------------------------------------------------------

    private fun boxSparkDraws(main: MainGame, container: GameContainer): String {
        val graphics = BrowserEngine.diagnosticGraphics()
        val state = fixture(main, container)
        val ui = state.shipUI
        val ship = state.player
        val weapons = ship.weapons!!
        arm(state, ship, listOf("MISSILES_2_PLAYER", "LASER_BURST_1"))
        rebuild(main, container, state)
        val spec = state.animations[ArmamentHackSparks.SPARKS]
        val fw = spec.sheet.frameWidth
        val fh = spec.sheet.frameHeight
        val missile = state.getImg("img/Missile.png")
        val out = ArrayList<String>()
        try {
            hack(weapons, true)
            weapons.update(0.05f)
            ui.updateAlways(0.25f)
            fun box(slot: Int, sys: MainSystem) = ui.diagnosticArmamentBox(sys, slot) ?: error("fixture: no box $slot")
            fun checkBox(slot: Int, tag: String) {
                val s = ui.diagnosticBoxSparks(false, slot) ?: error("no sparks state for weapon box $slot")
                val b = box(slot, weapons)
                // WeaponBox's location is the slot's 8 px left (constructor 0x506e30 passes xOffset 8)
                val e = expectBox(s, b.pos.x - 8f, b.pos.y.toFloat(), fw, fh)
                val draws = drawsOf(main, container, graphics)
                val hits = sparkDraws(state, draws, s.frame).filter { matches(draws[it], e) }
                check(hits.size == 1) {
                    val got = sparkDraws(state, draws, s.frame).joinToString { i ->
                        val q = draws[i].r.copyOfRange(0, 4); "(${q.joinToString(",")}) src (${draws[i].r.copyOfRange(4, 8).joinToString(",")})"
                    }
                    "$tag: no sparks drawn at (${e.copyOfRange(0, 4).joinToString(",")}) src (${e.copyOfRange(4, 8).joinToString(",")}) " +
                        "for weapon box $slot (frame ${s.frame}, place ${s.x}, rows ${s.maskYPos}, mirror ${s.mirror}); drawn: $got. " +
                        "ArmamentBox::OnRender (0x50b2b0) draws from the box location, the frame's rows counted from the bottom"
                }
                if (slot == 0) {
                    val m = draws.indices.filter { same(draws[it].image, missile) && draws[it].r.let { q -> q[0] >= b.pos.x - 8 && q[0] < b.pos.x + 95 && q[1] >= b.pos.y && q[1] < b.pos.y + 39 } }
                    check(m.isNotEmpty()) { "fixture: no missile icon in the Artemis box" }
                    check(hits[0] > m.last()) {
                        "$tag: the missile icon is drawn over the box sparks; ArmamentBox::OnRender draws them after RenderBox"
                    }
                }
                out += "$tag ${s.x.toInt()},${s.maskYPos}${if (s.mirror) " m" else ""}"
            }
            checkBox(0, "first cycle")
            checkBox(1, "first cycle")
            // later cycles: every place, mirror and mask the picks give
            repeat(6) { k ->
                ui.updateAlways(1.0f)
                ui.updateAlways(0.25f)
                checkBox(k % 2, "cycle ${k + 2}")
            }
        } finally {
            hack(weapons, false)
        }
        // a drone box: from the slot itself, after the deployed drone's icon
        val drones = droneFixture(state, listOf("DEFENSE_1")) ?: return "box spark draws: ${out.joinToString("; ")}; no drone slot"
        try {
            check(drones.setDronePower(0, true)) { "fixture: the defence drone did not launch" }
            hack(drones, true)
            drones.update(0.05f)
            rebuild(main, container, state)
            ui.updateAlways(0.25f)
            val s = ui.diagnosticBoxSparks(true, 0) ?: error("no sparks state for drone box 0")
            val b = ui.diagnosticArmamentBox(drones, 0) ?: error("fixture: no drone box 0")
            val e = expectBox(s, b.pos.x.toFloat(), b.pos.y.toFloat(), fw, fh)
            val draws = drawsOf(main, container, graphics)
            val hits = sparkDraws(state, draws, s.frame).filter { matches(draws[it], e) }
            check(hits.size == 1) { "no sparks drawn on the drone box at (${e.copyOfRange(0, 4).joinToString(",")}); DroneBox's location is its slot" }
            val icon = state.getImg("img/ui_icons/icon_drones.png")
            val ic = draws.indices.filter { same(draws[it].image, icon) && draws[it].r.let { q -> q[0] >= b.pos.x && q[0] < b.pos.x + 95 && q[1] >= b.pos.y && q[1] < b.pos.y + 39 } }
            check(ic.isNotEmpty() && hits[0] > ic.last()) {
                "the deployed drone's icon is drawn over the box sparks (icon draws $ic, sparks ${hits[0]}); they come after RenderBox"
            }
            out += "drone box"
        } finally {
            hack(drones, false)
        }
        return "box spark draws: ${out.joinToString("; ")}"
    }

    // ---- C: a destroyed ship -----------------------------------------------------------------------------------------

    private fun deadShipSparks(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val enemy = state.enemy ?: error("fixture: no enemy")
        val ws = arm(state, enemy, listOf("LASER_BURST_1"))
        val weapons = enemy.weapons!!
        hack(weapons, true)
        repeat(30) { enemy.update(1 / 60f) }
        val sp = ws[0].hackSparks
        check(sp.running && sp.level == 2) { "fixture: the enemy's hacked laser shows no sparks (running ${sp.running}, level ${sp.level})" }
        enemy.health = 0
        enemy.update(1 / 60f)
        enemy.update(1 / 60f)
        check(enemy.isDead) { "fixture: the enemy is not dead" }
        check(!sp.running && sp.level == 0) {
            "a destroyed ship's weapon keeps its hack sparks (running ${sp.running}, level ${sp.level}); ShipManager::OnLoop " +
                "(0x4abd40) gives every weapon of the weapons system WeaponAnimation::SetHacked(0) once the hull is gone"
        }
        hack(weapons, false)
        return "dead ship sparks: stopped on the gibs"
    }

    // ---- D: a drone's stun -------------------------------------------------------------------------------------------

    private fun droneStun(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val drones = droneFixture(state, listOf("DEFENSE_1")) ?: return "drone stun: no drone slot"
        try {
            check(drones.setDronePower(0, true)) { "fixture: the defence drone did not launch" }
            drones.update(0.05f)
            val info = drones.drones[0]!!
            val drone = info.instance ?: error("fixture: the defence drone is not out")
            check(!drone.isStunned) { "fixture: a stunned drone before any hack" }
            info.iHackLevel = 2
            check(drone.isStunned) {
                "a drone whose iHackLevel a script set to 2 is not stunned; Drone::GetStunned (0x76a4c0) reads the drone's own level"
            }
            info.iHackLevel = 0
            hack(drones, true)
            check(!drone.isStunned) {
                "a drone is stunned before its system's loop handed it the hack; GetStunned reads the level SetHacked gave it"
            }
            drones.update(0.05f)
            check(info.iHackLevel == 2 && drone.isStunned) { "a drone in a hacking pulse on its system is not stunned after its loop" }
        } finally {
            hack(drones, false)
            drones.update(0.05f)
        }
        return "drone stun: the drone's own level"
    }

    private fun hackingDroneStun(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val ship = state.player
        val enemy = state.enemy ?: error("fixture: no enemy")
        val hacking = install(state, "hacking") { it.hacking } ?: return "hacking drone stun: no hacking slot"
        val drones = install(state, "drones") { it.drones }
        ship.purchasedReactorPower = maxOf(ship.purchasedReactorPower, 25)
        ship.updateAvailablePower()
        ship.dronesCount = 3
        hacking.increasePower()
        ship.update(0f)
        hacking.selectTarget(enemy.weapons?.room ?: enemy.rooms.first { it.system != null })
        state.updateGameState(0.05f)
        check(hacking.droneInFlight) { "fixture: the hacking drone is not in flight" }
        try {
            check(hacking.diagnosticDroneHackStunned == false) { "fixture: a stunned hacking drone before any hack" }
            hack(hacking, true)
            check(hacking.diagnosticDroneHackStunned == true) {
                "a hacking pulse on the hacking system leaves its drone unstunned; HackingSystem::OnLoop (0x62dc80) gives it " +
                    "SetHacked(the hacking system's bUnderAttack ? iHackEffect : 0), and SpaceDrone::GetStunned reads that"
            }
            hack(hacking, false)
            if (drones != null) {
                hack(drones, true)
                check(hacking.diagnosticDroneHackStunned == false) {
                    "a hacking pulse on the drone system stuns the hacking drone; only the hacking system's own hack does"
                }
            }
        } finally {
            hack(hacking, false)
            drones?.let { hack(it, false) }
        }
        return "hacking drone stun: the hacking system's level${if (drones == null) " (no drone slot)" else ""}"
    }

    // ---- E: the sparks on a stunned drone ----------------------------------------------------------------------------

    private fun droneSparks(main: MainGame, container: GameContainer): String {
        val graphics = BrowserEngine.diagnosticGraphics()
        val state = fixture(main, container)
        val drones = droneFixture(state, listOf("DEFENSE_1")) ?: return "drone sparks: no drone slot"
        val spec = state.animations[AbstractExternalDrone.STUN_SPARKS]
        val m = AbstractExternalDrone.STUN_SPARKS_MASK.toFloat()
        val fh = spec.sheet.frameHeight.toFloat()
        try {
            check(drones.setDronePower(0, true)) { "fixture: the defence drone did not launch" }
            drones.update(0.05f)
            val drone = drones.drones[0]!!.instance as? AbstractExternalDrone ?: error("fixture: the defence drone is not out")
            repeat(20) { drone.update(0.05f) }
            hack(drones, true)
            drones.update(1 / 60f)
            check(drone.isStunned) { "fixture: the drone is not stunned" }
            drone.update(0.05f)
            check(drone.stunSparksRunning && drone.stunSparksFrame == 0 && !drone.stunSparksMirror) {
                "a stunned powered drone's sparks: running ${drone.stunSparksRunning} frame ${drone.stunSparksFrame} mirror " +
                    "${drone.stunSparksMirror}; SpaceDrone::UpdatePoweredDown (0x427be0) starts them, not mirrored at first"
            }
            fun checkDraw(tag: String) {
                val draws = drawsOf(main, container, graphics)
                val img = spec.spriteAt(state, drone.stunSparksFrame)
                // where the drone itself is drawn (rounded for a pixel-aligned flight)
                val fc = drone.flightController
                val px = if (fc.pixelAligned) fc.position.xf.roundToInt().toFloat() else fc.position.xf
                val py = if (fc.pixelAligned) fc.position.yf.roundToInt().toFloat() else fc.position.yf
                val src = if (drone.stunSparksMirror) floatArrayOf(m, fh - m, 0f, fh) else floatArrayOf(0f, fh - m, m, fh)
                val hit = draws.firstOrNull { d ->
                    same(d.image, img) && d.r.let { q -> near(q[0], px - 16) && near(q[1], py - 16) && near(q[2], px + 16) && near(q[3], py + 16) } &&
                        near(d.r[4], src[0]) && near(d.r[5], src[1]) && near(d.r[6], src[2]) && near(d.r[7], src[3])
                }
                check(hit != null) {
                    val got = draws.filter { d -> spec.sheet.let { d.image.texture === img.texture } }.joinToString { d ->
                        "(${d.r.copyOfRange(0, 4).joinToString(",")}) src (${d.r.copyOfRange(4, 8).joinToString(",")})"
                    }
                    "$tag: the stunned drone's sparks (frame ${drone.stunSparksFrame}, mirror ${drone.stunSparksMirror}) are not drawn " +
                        "at (${px - 16}, ${py - 16}) from the frame's left 32 columns and bottom 32 rows; drawn: $got. RenderDrone " +
                        "(0x422c40) draws hackSparks at (-16, -16), masked by the constructor (0x426930) to MaskX(0, 32), MaskY(0, 32)"
                }
            }
            checkDraw("first cycle")
            val mirrors = HashSet<Boolean>()
            repeat(30) {
                // a stunned drone's own roll (Drone::OnLoop, past two seconds) would blow it up: kept under it
                drone.stunTotalTimer = 0f
                drone.update(0.5f); drone.update(0.55f)
                check(drone.stunSparksRunning && drone.stunSparksFrame == 0) { "the drone's sparks did not start again after 1.05 s" }
                mirrors += drone.stunSparksMirror
                if (it < 4) checkDraw("cycle ${it + 2}")
                if (!drone.isStunned) return@repeat
            }
            check(mirrors.size == 2) { "30 restarts gave mirrors $mirrors; each end picks bAlwaysMirror = rand() & 1" }
            // unpowered while stunned: stopped at frame 0, still drawn
            drone.stunTotalTimer = 0f
            drone.update(0.3f)
            check(drone.stunSparksFrame == 3) { "fixture: frame ${drone.stunSparksFrame} at 0.3 s" }
            drones.setDronePower(0, false)
            drones.update(1 / 60f)
            if (!drone.isPowered && drone.isStunned) {
                drone.update(0.2f)
                check(!drone.stunSparksRunning && drone.stunSparksFrame == 0) {
                    "an unpowered stunned drone's sparks run on (running ${drone.stunSparksRunning}, frame ${drone.stunSparksFrame}); " +
                        "UpdatePoweredDown stops them for an unpowered drone"
                }
                checkDraw("unpowered")
            }
        } finally {
            hack(drones, false)
        }
        return "drone sparks: bottom left 32 x 32 at (-16, -16), mirror per cycle, stopped unpowered"
    }
}
