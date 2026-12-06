package ftl.browser

import xyz.znix.xftl.Ship
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.FlagshipBoss
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.Artillery
import xyz.znix.xftl.weapons.AbstractProjectile
import xyz.znix.xftl.weapons.AbstractWeaponProjectile
import xyz.znix.xftl.weapons.BeamBlueprint
import xyz.znix.xftl.weapons.FlakBlueprint
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Round 33's report: "The boss beam comes from the center of the flagship instead of the actual beam weapon", "Same
 * artillery beam issue applies to the federation artillery ... coming from the center instead of the front" and "The
 * flak artillery always misses. Sometimes it doesn't even appear in the enemy ship box at all".
 * - An artillery's factory fires as a weapon's does (ArtillerySystem::OnLoop 1.6.9 0x60ef90 / 1.6.14 0x634f20 ->
 *   ProjectileFactory::Fire, Update): every shot and the beam start at WeaponAnimation::GetFireLocation +
 *   localPosition (Update 1.6.14 0x40dc80; Hyperspace's rewrite the same), the fire point of the launcher on the
 *   artillery's own mount (ShipManager::RenderWeapons 1.6.9 0x49a960 gives the artillery the mounts after the weapons').
 *   The beam's part in its own ship's space runs from there along the firing heading (0 for the player, 270 for an
 *   enemy). Held for the Federation cruiser A and B and the flagship's beam at stages 1 and 2, mouse and touch, and for
 *   the flagship's laser, missile and ion artillery at stages 1..3.
 * - The flak artillery (Federation cruiser C): one random room centre per piece (the BURST branch of OnLoop), each
 *   piece to its room centre plus a point within the blueprint radius; with Hyperspace too (its Update rewrite keeps
 *   one point per target for the artillery). Every real piece that enters the target's space has its point inside the
 *   target ship and flies to it; none leaves the target's space without reaching its point or being stopped. Also
 *   after a save and load with a volley in flight.
 */
internal object GameplayParityR33ArtyChecks {
    private const val DT = 1f / 30
    private var stage = ""

    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val touchWas = TouchMode.enabled
        val results = ArrayList<String>()
        val failures = ArrayList<String>()
        fun case(name: String, block: () -> String) {
            stage = ""
            try {
                results += block()
            } catch (e: Throwable) {
                failures += name + (if (stage.isEmpty()) "" else " ($stage)") + ": " + (e.message ?: e::class.simpleName)
            }
        }
        val known = main.gameContent.blueprintManager.blueprints.keys
        try {
            for (touch in listOf(false, true)) for (ship in listOf("PLAYER_SHIP_FED", "PLAYER_SHIP_FED_2")) {
                if (ship in known) case("$ship beam ${layout(touch)}") { playerBeam(main, container, ship, touch) }
            }
            for (s in 1..3) for (touch in listOf(false, true)) case("flagship stage $s ${layout(touch)}") { flagship(main, container, s, touch) }
            if ("PLAYER_SHIP_FED_3" in known) {
                case("PLAYER_SHIP_FED_3 flak") { flak(main, container, reload = false) }
                case("PLAYER_SHIP_FED_3 flak reload") { flak(main, container, reload = true) }
            }
        } finally {
            TouchMode.enabled = touchWas
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "r33 artillery shots: " + results.joinToString("; ")
    }

    private fun layout(touch: Boolean) = if (touch) "touch" else "mouse"
    private fun r1(v: Float) = Math.round(v * 10f) / 10f

    /**
     * The ship-space fire point of the artillery's launcher on its mount: the animation's fire point less its mount
     * point, mirrored and rotated as the mount says, from the mount's position.
     */
    private fun mountFirePoint(art: Artillery): Pair<Float, Float> {
        val hp = art.browserMount
        val w = art.browserWeapon
        val a = w.animation
        var x = a.firePoint.x + w.hsFireShiftX - a.mountPoint.x
        var y = a.firePoint.y + w.hsFireShiftY - a.mountPoint.y
        if (hp.mirror) x = -x
        if (hp.rotate) { val t = x; x = -y; y = t }
        return Pair((hp.position.x + x).toFloat(), (hp.position.y + y).toFloat())
    }

    /** The middle of the rooms' bounding box (where the beams started before). */
    private fun roomsCentre(ship: Ship): Pair<Float, Float> {
        val minX = ship.rooms.minOf { it.offsetX }; val minY = ship.rooms.minOf { it.offsetY }
        val maxX = ship.rooms.maxOf { it.offsetX + it.pixelWidth }; val maxY = ship.rooms.maxOf { it.offsetY + it.pixelHeight }
        return Pair((minX + maxX) / 2f, (minY + maxY) / 2f)
    }

    private fun run(main: MainGame, container: GameContainer, state: InGameState, seconds: Float, each: () -> Unit = {}) {
        var left = seconds
        while (left > 1e-4f) {
            val dt = minOf(DT, left)
            main.update(container, dt)
            state.shipUI.diagnosticDialogue?.selectOption(0)
            if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
            state.enemy?.let { it.health = it.maxHealth }
            state.player.health = state.player.maxHealth
            each()
            left -= dt
        }
    }

    /** Charges [art] fully and runs until its beam is in the world; returns the beam. */
    private fun fireBeam(main: MainGame, container: GameContainer, state: InGameState, art: Artillery): xyz.znix.xftl.weapons.BeamProjectile {
        val w = art.browserWeapon as BeamBlueprint.BeamInstance
        art.browserSetCharge(1f)
        var beam: xyz.znix.xftl.weapons.BeamProjectile? = null
        var t = 0f
        while (beam == null && t < 6f) {
            run(main, container, state, DT)
            t += DT
            beam = w.liveBeam
            if (beam == null && art.touchCharge < 0.9f && !w.isFiring && t > 1f) art.browserSetCharge(1f)
        }
        return checkNotNull(beam) { "no beam from ${w.type.name} within 6 s (charge ${art.touchCharge}, shots ${art.browserShots})" }
    }

    private fun checkStart(what: String, art: Artillery, beam: xyz.znix.xftl.weapons.BeamProjectile, heading: Float): String {
        val (ex, ey) = mountFirePoint(art)
        val p = beam.position
        val (cx, cy) = roomsCentre(art.browserWeapon.ship)
        check(abs(p.xf - ex) <= 1f && abs(p.yf - ey) <= 1f) {
            "$what: the beam starts at (${r1(p.xf)}, ${r1(p.yf)}), the artillery's mount fire point is (${r1(ex)}, ${r1(ey)}) " +
                "(the rooms' centre is (${r1(cx)}, ${r1(cy)}))"
        }
        check(beam.nativeHeading == heading) { "$what: the beam heads ${beam.nativeHeading}, $heading" }
        return "$what from (${r1(p.xf)}, ${r1(p.yf)}) = mount, not the centre (${r1(cx)}, ${r1(cy)})"
    }

    /** The player's Federation cruiser (A, B): its beam artillery's beam starts at its mount at the bow. */
    private fun playerBeam(main: MainGame, container: GameContainer, shipName: String, touch: Boolean): String {
        TouchMode.enabled = touch
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, shipName)
        state.player.purchasedReactorPower = 25
        state.player.update(0f)
        val art = state.player.artillery.firstOrNull { it.browserWeapon is BeamBlueprint.BeamInstance } ?: error("no beam artillery")
        art.energyLevels = 4
        repeat(6) { art.increasePower() }
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        state.debugFlags.noEnemyFire.set = true
        state.debugFlags.noDmg.set = true
        stage = "fire"
        val beam = fireBeam(main, container, state, art)
        val maxX = state.player.rooms.maxOf { it.offsetX + it.pixelWidth }
        val out = checkStart("$shipName ${layout(touch)}", art, beam, 0f) + " (rooms end at x $maxX)"
        if (touch) TouchMode.enabled = false
        stage = ""
        return out
    }

    /**
     * The flagship at [s]: every artillery fires once from its mount, the beam (stages 1, 2) heading up, the laser,
     * missile and ion volleys with their first shot at the mount's fire point (the missile 16 px further up).
     */
    private fun flagship(main: MainGame, container: GameContainer, s: Int, touch: Boolean): String {
        TouchMode.enabled = touch
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val sector = state.gameMap.generateSector(state.gameMap.sectors[7].first(), state)
        val boss = sector.bosses.filterIsInstance<FlagshipBoss>().firstOrNull() ?: return "no flagship (stage $s)"
        boss.stage = s
        state.currentBeacon = boss.beacon!!
        if (state.enemy == null) check(state.browserSpawnBossHere()) { "the flagship did not spawn" }
        val flagship = state.enemy!!
        state.shipUI.diagnosticDialogue?.selectOption(0)
        BrowserDiagnostics.closeBoxes(main, container)
        state.debugFlags.noEnemyFire.set = false
        state.debugFlags.noDmg.set = true
        val arts = flagship.artillery
        check(arts.isNotEmpty()) { "stage $s flagship without artillery" }
        val out = ArrayList<String>()
        for (art in arts) {
            stage = "stage $s ${art.browserWeapon.type.name}"
            for (other in arts) if (other !== art) other.browserSetCharge(0f)
            val w = art.browserWeapon
            if (w is BeamBlueprint.BeamInstance) {
                val beam = fireBeam(main, container, state, art)
                out += checkStart("stage $s ${w.type.name}", art, beam, 270f)
                run(main, container, state, 4f)
            } else {
                val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Any, Boolean>())
                for (p in flagship.projectiles) seen += p
                for (p in state.player.projectiles) seen += p
                art.browserSetCharge(1f)
                var first: AbstractWeaponProjectile? = null
                var firstAt: Pair<Float, Float>? = null
                var t = 0f
                while (first == null && t < 4f) {
                    run(main, container, state, DT); t += DT
                    for (p in flagship.projectiles) if (seen.add(p) && p is AbstractWeaponProjectile && p.type === w.type && first == null) {
                        first = p; firstAt = Pair(p.position.xf, p.position.yf)
                    }
                }
                checkNotNull(first) { "stage $s: no shot from ${w.type.name} within 4 s" }
                val (ex, ey) = mountFirePoint(art)
                val (px, py) = firstAt!!
                // Seen at the end of the frame it left in: up to two frames' flight up the screen; a missile starts
                // 16 px further along the firing direction.
                val slack = 16f + first.speed * DT * 2f + 1f
                check(abs(px - ex) <= 1f && py <= ey + 1f && py >= ey - slack) {
                    "stage $s ${w.type.name}: the first shot is at (${r1(px)}, ${r1(py)}), the mount fire point (${r1(ex)}, ${r1(ey)})"
                }
                out += "stage $s ${w.type.name} from (${r1(px)}, ${r1(py)})"
                run(main, container, state, 4f)
            }
        }
        if (touch) TouchMode.enabled = false
        stage = ""
        return out.joinToString(", ")
    }

    /** One real flak piece's fate in the target's space. */
    private class Piece(val p: AbstractWeaponProjectile) {
        var entered = false
        var pointInside = false
        var reached = false
        var stopped = false
        var gone = false
    }

    /**
     * The Federation cruiser C's flak artillery at a pirate: every real piece that enters the target's space flies to
     * a point inside the target ship (its room centre and the blueprint radius) and gets there, unless something stops
     * it on the way (shields, a defence drone). [reload]: a save and load while the first volley is in flight.
     */
    private fun flak(main: MainGame, container: GameContainer, reload: Boolean): String {
        var state = BrowserGameplayParityDiagnostics.fresh(main, container, "PLAYER_SHIP_FED_3")
        state.player.purchasedReactorPower = 25
        state.player.update(0f)
        var art = state.player.artillery.firstOrNull { it.browserWeapon is FlakBlueprint.FlakInstance } ?: error("no flak artillery")
        art.energyLevels = 4
        repeat(6) { art.increasePower() }
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        state.debugFlags.noEnemyFire.set = true
        state.debugFlags.noDmg.set = true
        val flakType = art.browserWeapon.type as FlakBlueprint
        val pieces = java.util.IdentityHashMap<AbstractProjectile, Piece>()
        var starts = 0
        var startsAtMount = 0
        var mount = mountFirePoint(art)
        fun track() {
            val enemy = state.enemy ?: return
            val live = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<AbstractProjectile, Boolean>())
            for (ship in listOf(state.player, enemy)) for (p in ship.projectiles) {
                if (p !is AbstractWeaponProjectile || p.type !== flakType || !p.collisionsEnabled) continue
                live += p
                val piece = pieces.getOrPut(p) {
                    starts++
                    if (ship === state.player && abs(p.position.xf - mount.first) <= 1f + p.speed * DT * 2f &&
                        abs(p.position.yf - mount.second) <= 1f) startsAtMount++
                    Piece(p)
                }
                if (ship === enemy && p.hsInTargetSpace && !piece.entered) {
                    piece.entered = true
                    val tp = p.targetPos
                    val tx = if (tp is xyz.znix.xftl.math.FPoint) tp.xf else tp.x.toFloat()
                    val ty = if (tp is xyz.znix.xftl.math.FPoint) tp.yf else tp.y.toFloat()
                    piece.pointInside = enemy.rooms.any { r ->
                        val c = r.pixelCentre
                        val dx = tx - c.x; val dy = ty - c.y
                        sqrt(dx * dx + dy * dy) <= flakType.radius + 2f
                    }
                }
                if (p.nativePassedTarget) piece.reached = true
                if (p.deathAnimationRunning && !piece.reached) piece.stopped = true
            }
            for ((p, piece) in pieces) if (!piece.gone && p !in live) piece.gone = true
        }
        fun inFlight(targetSpaceOnly: Boolean): Int {
            val enemy = state.enemy ?: return 0
            val lists = if (targetSpaceOnly) listOf(enemy) else listOf(state.player, enemy)
            return lists.sumOf { sh -> sh.projectiles.count { it is AbstractWeaponProjectile && it.type === flakType && (!targetSpaceOnly || it.hsInTargetSpace) } }
        }
        fun reloadNow(what: String) {
            stage = "reload $what"
            pieces.clear()
            state = BrowserGameplayParityDiagnostics.reload(main, state)
            if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
            state.debugFlags.noEnemyFire.set = true
            state.debugFlags.noDmg.set = true
            art = state.player.artillery.first { it.browserWeapon is FlakBlueprint.FlakInstance }
            mount = mountFirePoint(art)
            stage = "volleys"
        }
        val volleys = 6
        val reloads = ArrayList<String>()
        stage = "volleys"
        for (v in 0 until volleys) {
            val shots = art.browserShots
            art.browserSetCharge(1f)
            var t = 0f
            if (reload && v == 0) {
                // Saved while the pieces fly in the target's space.
                while (t < 4f && inFlight(true) == 0) { run(main, container, state, DT) { track() }; t += DT }
                check(inFlight(true) > 0) { "volley 1: no piece in the target's space within 4 s to save" }
                reloads += "${inFlight(false)} pieces in flight"
                reloadNow("in flight")
            } else if (reload && v == 1) {
                // Saved on the frame the volley went off (the launcher's fire animation; Hyperspace's queue).
                while (t < 2f && art.browserShots == shots) { run(main, container, state, DT) { track() }; t += DT }
                check(art.browserShots > shots) { "volley 2 did not fire" }
                reloads += "the frame it fired"
                reloadNow("fired")
            }
            run(main, container, state, maxOf(0f, 1f - t)) { track() }
            check(art.browserShots > shots || (reload && v <= 1)) { "volley ${v + 1} did not fire" }
            run(main, container, state, 7f) { track() }
        }
        val real = pieces.values.filter { it.gone || it.entered }
        val entered = real.count { it.entered }
        val inside = real.count { it.entered && it.pointInside }
        val reached = real.count { it.reached }
        val stopped = real.count { it.stopped && !it.reached }
        val lost = real.count { it.gone && !it.reached && !it.stopped }
        val summary = "flak${if (reload) " (saved and loaded: ${reloads.joinToString(", ")})" else ""}: $starts real pieces from ${volleys} volleys" +
            "${if (reload) "" else ", $startsAtMount at the mount"}, $entered entered the target's space, $inside with " +
            "their point in the ship, $reached reached it, $stopped stopped on the way, $lost lost"
        check(entered > 0) { "$summary: no piece reached the target's space" }
        check(inside == entered) { "$summary: pieces aimed outside the target ship" }
        check(lost == 0) { "$summary" }
        check(reload || startsAtMount == starts) { "$summary: pieces left elsewhere than the mount (${r1(mount.first)}, ${r1(mount.second)})" }
        stage = ""
        return summary
    }
    /**
     * Evidence probe (`r33-arty-shots`): frames of the Federation cruiser A's beam, the flagship's stage 1 beam and the
     * cruiser C's flak volley in flight, in the touch phone canvas (Wide and Original) and the 1280x720 mouse frame,
     * each with the beam's start in its ship's space.
     */
    fun shots(main: MainGame, container: GameContainer, args: List<String>): String {
        val graphics = BrowserEngine.diagnosticGraphics()
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val touchWas = TouchMode.enabled
        val canvasWas = TouchMode.canvasW
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        val popupsWas = main.profile.achievementPopups
        val rows = ArrayList<String>()
        val layouts = listOf("touch-wide", "touch-original", "mouse-original").filter { args.isEmpty() || it in args }
        try {
            main.profile.achievementPopups = false
            for (layout in layouts) {
                val touch = layout.startsWith("touch")
                fun setUp() {
                    TouchMode.enabled = touch
                    xyz.znix.xftl.game.HudLayout.reset()
                    BrowserEngine.diagnosticFrameW = 0
                    BrowserEngine.diagnosticFrameH = 0
                    if (touch) {
                        val w = TouchMode.canvasWidthFor(2000, 900)
                        TouchMode.canvasW = w
                        BrowserEngine.diagnosticFrameW = w
                        BrowserEngine.diagnosticFrameH = TouchMode.HUD_H
                        BrowserCanvasShot.size(w, TouchMode.HUD_H)
                    } else {
                        BrowserEngine.viewSize(1280, 720)
                        BrowserCanvasShot.size(1280, 720)
                    }
                    xyz.znix.xftl.game.HudLayout.configure(if (layout.endsWith("wide")) "wide" else "original", "")
                }
                fun shot(name: String, state: InGameState, extra: String) {
                    if (!state.isPaused) state.toggleQuickPause()
                    repeat(2) { main.update(container, 0f); main.render(container, graphics) }
                    xyz.znix.xftl.rendering.DrawQueue.drain()
                    rows += "{\"layout\":\"$layout\",\"case\":\"$name\",$extra,\"png\":${BrowserDebug.quote(BrowserCanvasShot.png())}}"
                }
                fun beamRow(art: Artillery, beam: xyz.znix.xftl.weapons.BeamProjectile): String {
                    val (ex, ey) = mountFirePoint(art)
                    val (cx, cy) = roomsCentre(art.browserWeapon.ship)
                    return "\"start\":[${r1(beam.position.xf)},${r1(beam.position.yf)}],\"mount\":[${r1(ex)},${r1(ey)}]," +
                        "\"centre\":[${r1(cx)},${r1(cy)}],\"heading\":${beam.nativeHeading}"
                }
                // Federation cruiser A: its beam half way.
                setUp()
                run {
                    val state = BrowserGameplayParityDiagnostics.fresh(main, container, "PLAYER_SHIP_FED")
                    state.player.purchasedReactorPower = 25
                    state.player.update(0f)
                    val art = state.player.artillery.first()
                    art.energyLevels = 4
                    repeat(6) { art.increasePower() }
                    state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
                    state.debugFlags.noEnemyFire.set = true
                    state.debugFlags.noDmg.set = true
                    val beam = fireBeam(main, container, state, art)
                    run(main, container, state, 0.4f)
                    shot("fed-a-beam", state, beamRow(art, beam))
                }
                // The flagship at stage 1: its beam artillery.
                setUp()
                run {
                    val state = BrowserGameplayParityDiagnostics.fresh(main, container)
                    val sector = state.gameMap.generateSector(state.gameMap.sectors[7].first(), state)
                    val boss = sector.bosses.filterIsInstance<FlagshipBoss>().firstOrNull() ?: return@run
                    boss.stage = 1
                    state.currentBeacon = boss.beacon!!
                    if (state.enemy == null) check(state.browserSpawnBossHere()) { "the flagship did not spawn" }
                    state.shipUI.diagnosticDialogue?.selectOption(0)
                    BrowserDiagnostics.closeBoxes(main, container)
                    state.debugFlags.noEnemyFire.set = false
                    state.debugFlags.noDmg.set = true
                    val arts = state.enemy!!.artillery
                    val art = arts.firstOrNull { it.browserWeapon is BeamBlueprint.BeamInstance } ?: return@run
                    for (other in arts) if (other !== art) other.browserSetCharge(0f)
                    val beam = fireBeam(main, container, state, art)
                    run(main, container, state, 0.4f)
                    shot("flagship-1-beam", state, beamRow(art, beam))
                }
                // Federation cruiser C: its flak volley over the target.
                setUp()
                run {
                    val state = BrowserGameplayParityDiagnostics.fresh(main, container, "PLAYER_SHIP_FED_3")
                    state.player.purchasedReactorPower = 25
                    state.player.update(0f)
                    val art = state.player.artillery.first()
                    art.energyLevels = 4
                    repeat(6) { art.increasePower() }
                    state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
                    state.debugFlags.noEnemyFire.set = true
                    state.debugFlags.noDmg.set = true
                    art.browserSetCharge(1f)
                    val flak = art.browserWeapon.type
                    var t = 0f
                    while (t < 6f && state.enemy!!.projectiles.none { it is AbstractWeaponProjectile && it.type === flak && it.hsInTargetSpace }) {
                        run(main, container, state, DT); t += DT
                    }
                    // Pieces enter 600 px out; the frame is taken when the first is within 120 px of its point (or 2 s on).
                    var w = 0f
                    while (w < 2f && state.enemy!!.projectiles.none { p ->
                            p is AbstractWeaponProjectile && p.type === flak && p.hsInTargetSpace &&
                                abs(p.position.x - p.targetPos.x) + abs(p.position.y - p.targetPos.y) < 120 }) {
                        run(main, container, state, DT); w += DT
                    }
                    t += w
                    val inBox = state.enemy!!.projectiles.filterIsInstance<AbstractWeaponProjectile>().filter { it.type === flak }
                    val far = inBox.count { p ->
                        val tp = p.targetPos
                        state.enemy!!.rooms.none { r -> abs(tp.x - r.pixelCentre.x) <= 40 && abs(tp.y - r.pixelCentre.y) <= 40 }
                    }
                    shot("fed-c-flak", state, "\"inTargetSpace\":${inBox.size},\"aimedOutside\":$far,\"t\":${r1(t)}")
                }
            }
        } finally {
            BrowserEngine.diagnosticFrameW = 0
            BrowserEngine.diagnosticFrameH = 0
            xyz.znix.xftl.game.HudLayout.reset()
            main.profile.achievementPopups = popupsWas
            TouchMode.enabled = touchWas
            TouchMode.canvasW = canvasWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserCanvasShot.size(shotWas[0], shotWas[1])
            BrowserEngine.resetInput()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        return rows.joinToString("\n")
    }
}
