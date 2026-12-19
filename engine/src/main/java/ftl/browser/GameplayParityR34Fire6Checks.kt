package ftl.browser

import xyz.znix.xftl.Constants
import xyz.znix.xftl.Ship
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.lua.HsLua
import xyz.znix.xftl.hs.systems.HsArtillery
import xyz.znix.xftl.hs.systems.HsSystemState
import xyz.znix.xftl.math.Matrix3f
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.Artillery
import xyz.znix.xftl.systems.Drones
import xyz.znix.xftl.systems.MainSystem
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.AbstractWeaponInstance
import xyz.znix.xftl.weapons.DroneBlueprint
import xyz.znix.xftl.weapons.WeaponHackSparks
import kotlin.math.abs

/**
 * Hacked-weapon pictures.
 *
 * A. The launcher's sparks (hack sparks). WeaponAnimation::OnInit (1.6.14 0x45fc10) loads stun_spark_big into hackSparks,
 *    masked to the launcher (MaskX/MaskY 0..min(spark, launcher)). WeaponSystem::OnLoop hands every weapon its level
 *    (SetHacked at 0x63727d through ProjectileFactory::SetHacked 0x40cc80 and WeaponAnimation::SetHacked 0x460d60, whose
 *    level of 0 or less stops them) before the weapon's Update, which ends in WeaponAnimation::Update (0x4609e0): above 1,
 *    with the launcher powered at its last Update, the sparks run (10 frames in 1 s), and at each end they move to
 *    (0, -(rand % (h - w))) with a random bAlwaysMirror and start again; otherwise they stop. ShipManager::OnLoop (0x4abd40)
 *    sets 0 on a ship that has lost its hull. Picture-only draws: the gameplay streams stay put.
 * B. Where they are drawn (spark draws). WeaponAnimation::OnRender (0x461690) draws them after the launcher, in its frame
 *    after the slide and the rotation but without the mount's mirror (the launcher's picture alone is mirrored), a quad of
 *    the mask's size at their place showing the frame's bottom rows (Animation::OnRender 0x5bc470, 0x5b70e0); player and
 *    enemy mounts, rotated or not, mirrored or not, every weapon kind.
 * C. Artillery (artillery sparks). ArtillerySystem::OnLoop (0x634f20) runs ProjectileFactory::Update (0x40dc80, called at 0x634f9b) before
 *    SetHacked (0x634fd5): the artillery's sparks start a loop after the hack; drawn on its mount as a weapon's.
 * D. The artillery box's colour (artillery box colour). ArtilleryBox::OnRender (0x4d9ec0, its read at 0x4da441) and Hyperspace's ArtilleryBarFix
 *    colour the bar purple while the system's iHackEffect is above 1 with bUnderAttack, in the mouse box, the Hyperspace bar and the touch cooldown mask.
 * E. The artillery drain (artillery drain). ProjectileFactory::Update's drain reads the weapon's iHackLevel, which
 *    ArtillerySystem::OnLoop sets to bUnderAttack ? iHackEffect : 0: a script's SetHackingLevel(2) alone keeps it charging.
 * F. A drone box under a hack (drone box hack). DroneBox::GetHacked (0x56d710) reads its drone's iHackLevel, which
 *    DroneSystem::OnLoop (0x639a50) sets on every drone, deployed or not.
 * G. Its colour (hack colour powered). WeaponBox::StatusColor (0x506a80) and DroneBox::StatusColor (0x56d760) give the hack
 *    colour only to a powered weapon or drone; an unpowered one keeps its own while the box's sparks run.
 * H. Hyperspace Lua (lua sparks). WeaponAnimation.iHackLevel and .hackSparks read the launcher's own level and sparks,
 *    a script's writes to them reach the picture, and ProjectileFactory:SetHacked(0) stops them.
 */
internal object GameplayParityR34Fire6Checks {
    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val stream = BrowserRandom.nativeStream
        BrowserRandom.restore("3438")
        NativeRandom.restore("3438")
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
            case("hack sparks") { hackSparks(main, container) }
            case("spark draws") { sparkDraws(main, container) }
            case("artillery sparks") { artillerySparks(main, container) }
            case("artillery box colour") { artilleryColour(main, container) }
            case("artillery drain") { artilleryDrain(main, container) }
            case("drone box hack") { droneBoxHack(main, container) }
            case("hack colour powered") { hackColourPowered(main, container) }
            case("lua sparks") { luaSparks(main, container) }
        } finally {
            TouchMode.enabled = touchWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserRandom.nativeStream = stream
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "hacked weapon pictures ok: " + results.joinToString("; ")
    }

    /**
     * Frames of an Auto-Scout's two Heavy Laser I launchers (mounts 0, mirrored, and 1) in the target box through the first
     * 160 loops of 1/60 s of a hacking pulse on its weapons (`hsRuntimeProbe("r34-fire6-shots")`), compared with a
     * recorded run of the original: one JSON line per loop with each launcher's corners on screen and its sparks' state,
     * and the whole 1280 x 720 mouse-layout frame for frame -1 (the last loop before the pulse) and the middle loop of each
     * spark frame. The second and third cycles are put at fixed places and mirrors, so their pixels compare too.
     */
    fun shots(main: MainGame, container: GameContainer): String {
        val graphics = BrowserEngine.diagnosticGraphics()
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val touchWas = TouchMode.enabled
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        val rows = ArrayList<String>()
        try {
            BrowserRandom.restore("3438")
            NativeRandom.restore("3438")
            TouchMode.enabled = false
            BrowserEngine.diagnosticFrameW = 0
            BrowserEngine.viewSize(1280, 720)
            BrowserCanvasShot.size(1280, 720)
            val state = fixture(main, container, enemy = false)
            val enemy = autoScout(state) ?: return "{\"error\":\"no AUTO_BASIC blueprint\"}"
            val ws = arm(state, enemy, listOf("LASER_HEAVY_1", "LASER_HEAVY_1"))
            if (!state.isPaused) state.toggleQuickPause()
            val weapons = enemy.weapons!!
            // powered long enough to have slid out, as in the original
            repeat(90) { weapons.update(1 / 60f) }
            fun frame(i: Int) {
                val draws = drawsOf(main, container, graphics)
                val corners = ws.withIndex().joinToString(",") { (k, w) ->
                    // the same launcher twice: the k-th draw of its picture is mount k's
                    val l = launcherDraws(draws, w).getOrNull(k)
                    if (l == null) "null" else {
                        val d = draws[l]
                        val a = apply(d.t, d.r[0], d.r[1])
                        val b = apply(d.t, d.r[2], d.r[3])
                        "[${a[0]},${a[1]},${b[0]},${b[1]}]"
                    }
                }
                val sparks = ws.joinToString(",") { w ->
                    val s = w.hackSparks
                    "{\"running\":${s.running},\"time\":${s.time},\"frame\":${s.frame},\"x\":${s.x},\"y\":${s.y},\"mirror\":${s.mirror}," +
                        "\"mask\":[${s.maskW},${s.maskH}],\"mount\":${w.ship.hardpoints.first { it.weapon === w }.spec.mirror}}"
                }
                // the whole frame for the frame before the pulse and the middle loop of each animation frame
                val t = ws[0].hackSparks.time * 10f
                val whole = i < 0 || (t - kotlin.math.floor(t)).let { it >= 0.4f && it < 0.567f }
                rows += "{\"i\":$i,\"launchers\":[$corners],\"sparks\":[$sparks]," +
                    "\"png\":${if (whole) BrowserDebug.quote(BrowserCanvasShot.png()) else "null"}}"
            }
            frame(-1)
            hack(weapons, true)
            // the second and third cycles at fixed places and mirrors, so their pixels compare too
            val forced = listOf(listOf(-10f to false, -33f to true), listOf(-28f to true, -6f to false))
            val restarts = IntArray(ws.size)
            for (i in 0 until 160) {
                val before = ws.map { it.hackSparks.time }
                weapons.update(1 / 60f)
                for ((k, w) in ws.withIndex()) {
                    val s = w.hackSparks
                    if (s.running && s.time == 0f && before[k] > 0f) {
                        val f = forced.getOrNull(restarts[k]++)?.get(k) ?: continue
                        s.y = f.first
                        s.mirror = f.second
                    }
                }
                frame(i)
            }
            hack(weapons, false)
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

    /** An Auto-Scout (AUTO_BASIC, built for sector 1 as the console's LOAD AUTO_BASIC 1) as the enemy; null without one. */
    private fun autoScout(state: InGameState): Ship? {
        if (state.blueprintManager.getOrNull("AUTO_BASIC") == null) return null
        val elem = org.jdom2.Element("ship").setAttribute("name", "").setAttribute("auto_blueprint", "AUTO_BASIC")
        val spec = xyz.znix.xftl.shipgen.EnemyShipSpec(elem, state.blueprintManager, state.eventManager)
        state.debugSpawnShip(spec, Difficulty.NORMAL, 1, 0)
        state.debugFlags.noEnemyFire.set = true
        return state.enemy
    }

    private fun blueprint(state: InGameState, name: String): AbstractWeaponBlueprint =
        state.blueprintManager.getOrNull(name) as? AbstractWeaponBlueprint ?: error("no $name blueprint")

    /** [ship]'s first weapon slots hold [names], every one powered, the reactor ample and the weapons system at 8 bars. */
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

    /** The indices of the draws of [w]'s launcher picture (its charge frame at the frame's origin). */
    private fun launcherDraws(draws: List<Draw>, w: AbstractWeaponInstance): List<Int> {
        val l = w.animation.spriteAt(w.ship.sys, w.chargeAnimFrame)
        return draws.indices.filter { i ->
            val d = draws[i]
            same(d.image, l) && d.r[0] == 0f && d.r[1] == 0f && d.r[2] == l.width.toFloat() && d.r[3] == l.height.toFloat()
        }
    }

    /** The index of [w]'s launcher draw that the draw of [sparks] follows. */
    private fun launcherDraw(draws: List<Draw>, w: AbstractWeaponInstance, sparks: Image): Int? =
        launcherDraws(draws, w).firstOrNull { i -> sparkAfter(draws, i, sparks) != null }

    /** The draw of [sparks] among the few that follow the launcher draw [i] (chain lights and charge glow first). */
    private fun sparkAfter(draws: List<Draw>, i: Int, sparks: Image): Int? =
        (i + 1..minOf(i + 4, draws.size - 1)).firstOrNull { same(draws[it].image, sparks) }

    private fun apply(m: Matrix3f, x: Float, y: Float) =
        floatArrayOf(m.m00 * x + m.m01 * y + m.m02, m.m10 * x + m.m11 * y + m.m12)

    private fun inverse(m: Matrix3f): Matrix3f {
        val det = m.m00 * m.m11 - m.m01 * m.m10
        val r = Matrix3f()
        r.m00 = m.m11 / det; r.m01 = -m.m01 / det
        r.m10 = -m.m10 / det; r.m11 = m.m00 / det
        r.m02 = -(r.m00 * m.m02 + r.m01 * m.m12)
        r.m12 = -(r.m10 * m.m02 + r.m11 * m.m12)
        return r
    }

    private fun near(a: Float, b: Float) = abs(a - b) < 0.02f

    /**
     * [w]'s sparks as the frame drew them: after its launcher, within its frame at their place (the launcher's own frame
     * mirrored back for a mirrored mount, so a native x is the port's frame width - x), the mask's size, the frame's
     * bottom rows and the current frame's picture, mirrored by bAlwaysMirror alone. Returns a short description.
     */
    private fun checkDraw(draws: List<Draw>, w: AbstractWeaponInstance, mountMirror: Boolean, tag: String): String {
        val sp = w.hackSparks
        val spec = w.ship.sys.animations[WeaponHackSparks.SPARKS]
        val want = spec.spriteAt(w.ship.sys, sp.frame)
        val li = launcherDraw(draws, w, want) ?: error(
            "$tag: no sparks drawn after the ${w.type.name} launcher (running ${sp.running}, frame ${sp.frame}); " +
                "WeaponAnimation::OnRender (0x461690) draws hackSparks after the launcher while they run"
        )
        val si = sparkAfter(draws, li, want)!!
        val l = draws[li]
        val s = draws[si]
        val back = inverse(l.t)
        fun local(x: Float, y: Float): FloatArray { val p = apply(s.t, x, y); return apply(back, p[0], p[1]) }
        val q1 = local(s.r[0], s.r[1])
        val q2 = local(s.r[2], s.r[3])
        val fw = w.animation.sheet.frameWidth.toFloat()
        val mw = sp.maskW.toFloat()
        val mh = sp.maskH.toFloat()
        check(sp.maskW == minOf(spec.sheet.frameWidth, w.animation.sheet.frameWidth) &&
            sp.maskH == minOf(spec.sheet.frameHeight, w.animation.sheet.frameHeight)) {
            "$tag: mask ${sp.maskW} x ${sp.maskH} for a ${w.animation.sheet.frameWidth} x ${w.animation.sheet.frameHeight} launcher; " +
                "OnInit (0x45fc10) masks to min(spark, launcher)"
        }
        val e1 = if (mountMirror) floatArrayOf(fw - sp.x, sp.y) else floatArrayOf(sp.x, sp.y)
        val e2 = if (mountMirror) floatArrayOf(fw - sp.x - mw, sp.y + mh) else floatArrayOf(sp.x + mw, sp.y + mh)
        check(near(q1[0], e1[0]) && near(q1[1], e1[1]) && near(q2[0], e2[0]) && near(q2[1], e2[1])) {
            "$tag: the sparks at (${q1[0]}, ${q1[1]})-(${q2[0]}, ${q2[1]}) in the launcher's frame, the original's " +
                "(${e1[0]}, ${e1[1]})-(${e2[0]}, ${e2[1]}) (place (${sp.x}, ${sp.y}), mask $mw x $mh, mount mirror $mountMirror): " +
                "they are drawn in the launcher's frame without the mount's mirror"
        }
        val fh = spec.sheet.frameHeight.toFloat()
        val u = if (sp.mirror) floatArrayOf(mw, 0f) else floatArrayOf(0f, mw)
        check(near(s.r[4], u[0]) && near(s.r[6], u[1]) && near(s.r[5], fh - mh) && near(s.r[7], fh)) {
            "$tag: source (${s.r[4]}, ${s.r[5]})-(${s.r[6]}, ${s.r[7]}), the original's (${u[0]}, ${fh - mh})-(${u[1]}, $fh): " +
                "the frame's bottom $mh rows (Animation::OnRender 0x5bc470), mirrored by bAlwaysMirror ${sp.mirror}"
        }
        return "${w.type.name} f${sp.frame} (${sp.x.toInt()}, ${sp.y.toInt()})${if (sp.mirror) " m" else ""}"
    }

    // ---- A: the sparks' loop -----------------------------------------------------------------------------------------

    private fun hackSparks(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val ship = state.player
        val weapons = ship.weapons!!
        val (laser, beam) = arm(state, ship, listOf("LASER_BURST_1", "BEAM_1"), listOf(0))
        val sp = laser.hackSparks
        val bp = beam.hackSparks
        val sheet = laser.animation.sheet
        val d = sheet.frameHeight - sheet.frameWidth
        try {
            weapons.update(0.05f)
            check(!sp.running && !bp.running) { "fixture: sparks before any hack" }
            hack(weapons, true)
            weapons.update(0.05f)
            check(sp.level == 2 && sp.running) {
                "a powered Burst Laser in a hacking pulse (level ${sp.level}) shows no sparks after a loop; WeaponAnimation::Update " +
                    "(0x4609e0) starts hackSparks when iHackLevel > 1 and the launcher was powered"
            }
            check(near(sp.time, 0.05f) && sp.frame == 0 && sp.x == 0f && sp.y == 0f && !sp.mirror) {
                "the first sparks at time ${sp.time}, frame ${sp.frame}, (${sp.x}, ${sp.y}) mirror ${sp.mirror}; the original's " +
                    "start at (0, 0), not mirrored, one loop in"
            }
            check(!bp.running && bp.level == 2) { "an unpowered Mini Beam shows sparks (level ${bp.level}); Update needs bPowered" }
            weapons.update(0.5f)
            check(sp.frame == 5) { "frame ${sp.frame} at 0.55 s; stun_spark_big has 10 frames in 1 s" }
            weapons.update(0.4f)
            check(sp.frame == 9 && sp.running) { "frame ${sp.frame} at 0.95 s" }
            val rng = BrowserRandom.snapshot()
            val nat = NativeRandom.snapshot()
            weapons.update(0.1f)
            check(sp.running && sp.time == 0f && sp.frame == 0) {
                "after 1.05 s the sparks are running ${sp.running} at ${sp.time} s frame ${sp.frame}; they start again as they end"
            }
            val ys = HashSet<Int>()
            val mirrors = HashSet<Boolean>()
            fun seen() {
                check(sp.x == 0f && sp.y <= 0f && (d <= 0 || sp.y > -d)) {
                    "sparks moved to (${sp.x}, ${sp.y}) on a ${sheet.frameWidth} x ${sheet.frameHeight} launcher; the original's " +
                        "(0, -(rand % ${d}))"
                }
                ys += sp.y.toInt(); mirrors += sp.mirror
            }
            seen()
            repeat(40) {
                repeat(3) { weapons.update(0.35f) }
                check(sp.running && sp.time == 0f) { "the sparks did not start again after 1.05 s (time ${sp.time})" }
                seen()
            }
            check(mirrors.size == 2 && (d <= 1 || ys.size > 1)) {
                "41 restarts gave mirrors $mirrors and places $ys; each end draws a place and a mirror"
            }
            check(BrowserRandom.snapshot() == rng && NativeRandom.snapshot() == nat) {
                "the sparks' restarts moved the gameplay streams; they are picture-only draws"
            }

            // a weapon powered since the last loop: no sparks until the next
            hack(weapons, false)
            check(weapons.setWeaponPower(beam, true)) { "fixture: the beam did not power" }
            hack(weapons, true)
            weapons.update(0.05f)
            check(!bp.running) { "a weapon powered this loop shows sparks; Update tests bPowered as the last loop left it" }
            weapons.update(0.05f)
            check(bp.running) { "a powered weapon shows no sparks a loop after it was powered" }

            // a weapon switched off: its sparks run a loop more
            hack(weapons, false)
            check(weapons.setWeaponPower(beam, false)) { "fixture: the beam did not switch off" }
            hack(weapons, true)
            weapons.update(0.05f)
            check(bp.running) { "a weapon switched off this loop lost its sparks at once; bPowered is the last loop's" }
            weapons.update(0.05f)
            check(!bp.running && bp.time == 0f) { "an unpowered weapon's sparks still run a loop later" }

            // level 1 (a drone landed, no pulse) stops them
            weapons.hsHackLevel = 1
            weapons.update(0.05f)
            check(sp.level == 1 && !sp.running && sp.time == 0f) {
                "level 1 left the sparks running ${sp.running} at ${sp.time} s; Update stops them unless the level is above 1"
            }
            weapons.hsHackLevel = 2
            weapons.update(0.05f)
            check(sp.running) { "fixture: the sparks did not come back at level 2" }

            // a ship that has lost its hull: ShipManager::OnLoop's SetHacked(0)
            ship.nativeDestroyed = true
            try {
                weapons.update(0.05f)
                check(sp.level == 0 && !sp.running) {
                    "a destroyed ship's weapons keep level ${sp.level}, sparks ${sp.running}; ShipManager::OnLoop (0x4abd40) sets 0"
                }
            } finally {
                ship.nativeDestroyed = false
            }

            // the end of the pulse
            hack(weapons, false)
            weapons.update(0.05f)
            check(sp.level == 0 && !sp.running) { "the pulse's end left level ${sp.level}, sparks ${sp.running}" }
            return "hack sparks: start a loop after power at (0, 0), 10 frames a second, restart within ${d} px up with both " +
                "mirrors (${ys.size} places), stop at level 1, unpowered and destroyed; streams untouched"
        } finally {
            hack(weapons, false)
        }
    }

    // ---- B: where they are drawn -------------------------------------------------------------------------------------

    private fun sparkDraws(main: MainGame, container: GameContainer): String {
        val graphics = BrowserEngine.diagnosticGraphics()
        val state = fixture(main, container, enemy = false)
        val enemy = autoScout(state) ?: state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71).let { state.enemy }
            ?: error("fixture: no enemy")
        val mine = arm(state, state.player, listOf("LASER_BURST_1", "BEAM_1", "MISSILES_1", "BOMB_1"))
        val theirs = arm(state, enemy, listOf("LASER_HEAVY_1", "ION_1").take(enemy.hardpoints.size))
        val all = mine + theirs
        val systems = listOf(state.player.weapons!!, enemy.weapons!!)
        if (!state.isPaused) state.toggleQuickPause()
        val out = ArrayList<String>()
        val kinds = HashSet<String>()
        try {
            for (s in systems) hack(s, true)
            repeat(2) { for (s in systems) s.update(0.05f) }
            for (w in all) check(w.hackSparks.running) { "fixture: no sparks on ${w.type.name} (powered ${w.isPowered})" }
            for (w in all) {
                val hp = w.ship.hardpoints.first { it.weapon === w }.spec
                kinds += "rotate ${hp.rotate}"; kinds += "mirror ${hp.mirror}"; if (hp.slide != null) kinds += "slide"
                val who = if (w.ship.isPlayerShip) "player" else "enemy"
                // the first cycle, then one that moved up and is mirrored
                for (phase in 0..1) {
                    val sp = w.hackSparks
                    if (phase == 1) {
                        val d = w.animation.sheet.frameHeight - w.animation.sheet.frameWidth
                        var n = 0
                        do { repeat(3) { sp.update(0.35f) }; n++ } while (n < 200 && !(sp.mirror && (d <= 1 || sp.y < 0f)))
                        check(sp.mirror) { "fixture: no mirrored restart in 200" }
                        sp.update(0.25f)
                    }
                    for (o in all) o.hackSparks.running = false
                    sp.running = true
                    val draws = drawsOf(main, container, graphics)
                    out += "$who " + checkDraw(draws, w, hp.mirror, "$who ${w.type.name} (rotate ${hp.rotate}, mirror ${hp.mirror}, " +
                        "slide ${hp.slide != null}) ${if (phase == 0) "first" else "moved"}")
                }
                for (o in all) o.hackSparks.running = true
            }
        } finally {
            for (s in systems) hack(s, false)
        }
        for (k in listOf("rotate true", "rotate false", "mirror true", "mirror false"))
            check(k in kinds) { "fixture: no mount with $k among the Kestrel's and the ${enemy.type.name}'s" }
        return "spark draws: ${out.size} draws (${kinds.sorted().joinToString("/")}): " + out.joinToString(", ")
    }

    // ---- C, D, E: artillery ------------------------------------------------------------------------------------------

    private fun artilleryShip(main: MainGame, container: GameContainer): Pair<InGameState, Artillery>? {
        val known = main.gameContent.blueprintManager.blueprints.keys
        val name = listOf("PLAYER_SHIP_FED", "PLAYER_SHIP_FED_2").firstOrNull { it in known } ?: return null
        val state = fixture(main, container, name, enemy = false)
        val art = state.player.artillery.firstOrNull() ?: return null
        state.player.purchasedReactorPower = maxOf(state.player.purchasedReactorPower, 25)
        state.player.updateAvailablePower()
        art.energyLevels = 4
        if (art.powerSupplied == 0) art.increasePower()
        state.player.update(0f)
        check(art.powerSupplied > 0) { "fixture: the artillery is not powered" }
        return state to art
    }

    private fun artillerySparks(main: MainGame, container: GameContainer): String {
        val (state, art) = artilleryShip(main, container) ?: return "artillery sparks: no Federation cruiser"
        val sp = art.browserWeapon.hackSparks
        try {
            art.update(0.05f)
            check(!sp.running) { "fixture: sparks before the hack" }
            hack(art, true)
            art.update(0.05f)
            check(sp.level == 2 && !sp.running) {
                "the artillery's sparks ran ${sp.running} (level ${sp.level}) in the loop the hack began; ArtillerySystem::OnLoop " +
                    "updates its weapon (0x634f9b) before SetHacked (0x634fd5)"
            }
            art.update(0.05f)
            check(sp.running) { "no artillery sparks a loop after the hack began" }
            if (!state.isPaused) state.toggleQuickPause()
            val graphics = BrowserEngine.diagnosticGraphics()
            val drawn = checkDraw(drawsOf(main, container, graphics), art.browserWeapon, art.hsHardpoint.mirror, "artillery")
            hack(art, false)
            art.update(0.05f)
            check(!sp.running && sp.level == 0) { "the artillery's sparks outlast the hack" }
            return "artillery sparks: a loop late, drawn on the mount ($drawn), stopped with the hack"
        } finally {
            hack(art, false)
        }
    }

    private fun sameColour(a: Colour, b: Colour) = abs(a.r - b.r) < 0.01f && abs(a.g - b.g) < 0.01f && abs(a.b - b.b) < 0.01f

    private fun artilleryColour(main: MainGame, container: GameContainer): String {
        val out = ArrayList<String>()
        for (touch in listOf(false, true)) {
            TouchMode.enabled = touch
            try {
                val (state, art) = artilleryShip(main, container) ?: return "artillery box colour: no Federation cruiser"
                if (!state.isPaused) state.toggleQuickPause()
                val graphics = BrowserEngine.diagnosticGraphics()
                val st = HsSystemState.of(art)
                art.browserSetCharge(0.5f)
                fun colour(): Colour? {
                    main.render(container, graphics)
                    xyz.znix.xftl.rendering.DrawQueue.drain()
                    return if (!touch) art.browserBarDrawn?.colour else state.shipUI.touch?.diagnosticCooldownBars?.get(art)?.third
                }
                val layout = if (touch) "touch" else if (HS.active) "Hyperspace bar" else "mouse box"
                try {
                    art.hsHackLevel = 2
                    st.underAttack = null
                    val plain = colour() ?: error("$layout: no bar drawn")
                    check(sameColour(plain, Colour.white)) {
                        "$layout: SetHackingLevel(2) without bUnderAttack coloured the artillery bar; ArtilleryBox::OnRender " +
                            "(0x4da441) and ArtilleryBarFix read iHackEffect > 1 && bUnderAttack"
                    }
                    st.underAttack = true
                    val hacked = colour() ?: error("$layout: no bar drawn while hacked")
                    check(sameColour(hacked, HsArtillery.hackColour)) { "$layout: a hacking pulse with bUnderAttack left the bar white" }
                    out += layout
                } finally {
                    hack(art, false)
                }
            } finally {
                TouchMode.enabled = false
            }
        }
        return "artillery box colour: white without bUnderAttack, purple with it (${out.joinToString(", ")})"
    }

    private fun artilleryDrain(main: MainGame, container: GameContainer): String {
        val (_, art) = artilleryShip(main, container) ?: return "artillery drain: no Federation cruiser"
        val st = HsSystemState.of(art)
        try {
            art.hsHackLevel = 2
            st.underAttack = null
            art.browserSetCharge(0.5f)
            art.update(0.5f)
            check(art.touchCharge > 0.5f) {
                "SetHackingLevel(2) without bUnderAttack took the artillery's charge from 0.5 to ${art.touchCharge}; " +
                    "ProjectileFactory::Update drains on the weapon's iHackLevel, bUnderAttack ? iHackEffect : 0 (0x634f20)"
            }
            st.underAttack = true
            art.browserSetCharge(0.5f)
            art.update(0.5f)
            check(art.touchCharge < 0.5f) { "with bUnderAttack too the artillery's charge went from 0.5 to ${art.touchCharge}" }
        } finally {
            hack(art, false)
        }
        return "artillery drain: charges under a bare SetHackingLevel(2), drains with bUnderAttack"
    }

    // ---- F, G: the boxes ---------------------------------------------------------------------------------------------

    private fun droneBoxHack(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val ui = state.shipUI
        val drones = droneFixture(state, listOf("DEFENSE_1", "COMBAT_1")) ?: return "drone box hack: no drone slot"
        try {
            hack(drones, true)
            drones.update(0.05f)
            check(drones.drones[0]?.instance == null) { "fixture: the defence drone is out" }
            rebuild(main, container, state)
            val box = ui.diagnosticArmamentBox(drones, 0) ?: error("fixture: no drone box 0")
            check(ui.diagnosticBoxHacked(box) == true) {
                "the box of a drone in the hangar of a hacked drone system is not hacked; DroneBox::GetHacked (0x56d710) reads " +
                    "the drone's iHackLevel, which DroneSystem::OnLoop (0x639a50) sets on every drone"
            }
            hack(drones, false)
            drones.update(0.05f)
            check(ui.diagnosticBoxHacked(box) == false) { "a drone box stays hacked after the pulse" }
            drones.drones[0]!!.iHackLevel = 2
            check(ui.diagnosticBoxHacked(box) == true) {
                "a drone whose iHackLevel a script set to 2 has no hacked box; GetHacked reads the drone's own level"
            }
            drones.drones[0]!!.iHackLevel = 0
        } finally {
            hack(drones, false)
        }
        return "drone box hack: an undeployed drone's box and a script's drone level"
    }

    private fun hackColourPowered(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val ui = state.shipUI
        val weapons = state.player.weapons!!
        arm(state, state.player, listOf("LASER_BURST_1", "BEAM_1"), listOf(0))
        val out = ArrayList<String>()
        try {
            hack(weapons, true)
            weapons.update(0.05f)
            rebuild(main, container, state)
            fun colourOf(sys: MainSystem, slot: Int) = ui.diagnosticBoxColour(ui.diagnosticArmamentBox(sys, slot) ?: error("fixture: no box $slot"))!!
            check(sameColour(colourOf(weapons, 0), Constants.SYSTEM_HACKED)) { "a powered hacked weapon's box is not purple" }
            check(sameColour(colourOf(weapons, 1), Constants.WEAPONS_ITEM_DESELECTED)) {
                "an unpowered weapon's box in a hacking pulse is drawn purple; WeaponBox::StatusColor (0x506a80) answers the " +
                    "unpowered colour before the hack"
            }
            out += "weapons"
        } finally {
            hack(weapons, false)
        }
        val drones = droneFixture(state, listOf("DEFENSE_1", "COMBAT_1")) ?: return "hack colour powered: weapons; no drone slot"
        try {
            check(drones.setDronePower(0, true)) { "fixture: the defence drone did not launch" }
            hack(drones, true)
            drones.update(0.05f)
            rebuild(main, container, state)
            val on = ui.diagnosticBoxColour(ui.diagnosticArmamentBox(drones, 0)!!)!!
            val off = ui.diagnosticBoxColour(ui.diagnosticArmamentBox(drones, 1)!!)!!
            check(sameColour(on, Constants.SYSTEM_HACKED)) { "a powered hacked drone's box is not purple" }
            check(!sameColour(off, Constants.SYSTEM_HACKED)) {
                "an unpowered drone's box in a hacking pulse is drawn purple; DroneBox::StatusColor (0x56d760) gives the hack " +
                    "colour only to a powered drone"
            }
            out += "drones"
        } finally {
            hack(drones, false)
        }
        return "hack colour powered: only powered boxes purple (${out.joinToString(", ")})"
    }

    // ---- H: Hyperspace Lua -------------------------------------------------------------------------------------------

    private fun lua(code: String): String? {
        var line: String? = null
        HsLua.sink = { _, t -> if (t.startsWith("R34F6 ")) line = t.trim().removePrefix("R34F6 ") }
        try {
            HsLua.runString("hack-sparks-check", code)?.let { error("lua: $it") }
        } finally {
            HsLua.sink = null
        }
        return line
    }

    private fun luaSparks(main: MainGame, container: GameContainer): String {
        if (!HS.luaActive) return "lua sparks: no Hyperspace Lua"
        val state = fixture(main, container)
        val weapons = state.player.weapons!!
        val laser = arm(state, state.player, listOf("LASER_BURST_1"))[0]
        val sp = laser.hackSparks
        val v = "Hyperspace.ships.player.weaponSystem.weapons[0].weaponVisual"
        try {
            hack(weapons, true)
            repeat(2) { weapons.update(0.05f) }
            weapons.update(0.3f)
            check(sp.running && sp.frame == 3) { "fixture: sparks running ${sp.running}, frame ${sp.frame}" }
            val read = lua("local v = $v; local s = v.hackSparks; print('R34F6 ' .. v.iHackLevel .. ' ' .. tostring(s.tracker.running) .. ' ' .. " +
                "s.currentFrame .. ' ' .. s.position.y .. ' ' .. s.mask_x_size .. ' ' .. s.mask_y_size)")
            val want = "2 true 3 0 ${sp.maskW} ${sp.maskH}"
            check(read?.split(' ')?.map { it.removeSuffix(".0") } == want.split(' ')) {
                "WeaponAnimation.iHackLevel / hackSparks read '$read', the launcher's '$want' (level, running, frame, y, mask)"
            }
            lua("local s = $v.hackSparks; s.position.y = -7; s.bAlwaysMirror = true")
            check(sp.y == -7f && sp.mirror) { "a script's hackSparks.position.y and bAlwaysMirror did not reach the sparks (${sp.y}, ${sp.mirror})" }
            lua("Hyperspace.ships.player.weaponSystem.weapons[0]:SetHacked(0)")
            check(sp.level == 0 && !sp.running) { "ProjectileFactory:SetHacked(0) left level ${sp.level}, sparks ${sp.running}" }
            val after = lua("local v = $v; print('R34F6 ' .. v.iHackLevel .. ' ' .. tostring(v.hackSparks.tracker.running))")
            check(after?.split(' ')?.map { it.removeSuffix(".0") } == listOf("0", "false")) { "after SetHacked(0) Lua reads '$after'" }
        } finally {
            hack(weapons, false)
        }
        return "lua sparks: iHackLevel and hackSparks live, writes reach the picture, SetHacked(0) stops them"
    }
}
