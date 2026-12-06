package ftl.browser

import xyz.znix.xftl.Ship
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.FlagshipBoss
import xyz.znix.xftl.game.HudLayout
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.RealSoundManager
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.weapons.AbstractProjectile
import xyz.znix.xftl.weapons.AbstractWeaponProjectile
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Round 33 (a player's report: "the stage 3 power surge behaves very weird and not all of the lasers go towards the
 * ship", Hyperspace on Android): the flagship's power surges.
 *
 * - ShipManager::PrepareSuperBarrage (1.6.14 0x4a6a90; Hyperspace's hook in CustomBoss.cpp) makes every shot with the
 *   ship's centre as its position, a random room centre of the target as its target and a random heading; the shot
 *   leaves on the heading and, entering the target's space, Projectile::EnterDestinationSpace turns it to that target.
 *   Under Hyperspace the surge's shots kept the far point of their outgoing heading as their target, so in the
 *   player's space each flew on in a random direction and passed the ship by (Multiverse's flak pieces too).
 */
internal object GameplayParityR33SurgeChecks {
    private const val DT = 1f / 30f

    private class Layout(val name: String, val touchW: Int, val mode: HudLayout.Mode, val places: Map<HudLayout.Group, HudLayout.Place> = emptyMap())

    private val PHONE_W = TouchMode.canvasWidthFor(2000, 900)
    private val WIDE_VIEW = intArrayOf(2560, 1080)
    private val mouse = Layout("mouse original", 0, HudLayout.Mode.ORIGINAL)
    private val phoneWide = Layout("touch 2000x900 wide", PHONE_W, HudLayout.Mode.WIDE)
    private val layouts = listOf(
        mouse,
        Layout("mouse 21x9 wide", -1, HudLayout.Mode.WIDE),
        Layout("touch 4x3", TouchMode.HUD_W, HudLayout.Mode.ORIGINAL),
        Layout("touch 2000x900 original", PHONE_W, HudLayout.Mode.ORIGINAL),
        phoneWide,
        Layout("touch 2000x900 custom target box left", PHONE_W, HudLayout.Mode.CUSTOM,
            mapOf(HudLayout.Group.ENEMY to HudLayout.Place(0f, 0.5f, 0, 0), HudLayout.Group.STATUS to HudLayout.Place(1f, 0f, 0, 0))),
    )

    /** One surge shot, followed from its launch until it is gone. */
    private class Shot(val p: AbstractProjectile, val surge: Int, val frame: Int, val player: Ship) {
        val kind: String = p.javaClass.simpleName
        val start = floatArrayOf(p.position.xf, p.position.yf)
        val rot0 = deg(p.rotation)
        val aim0 = floatArrayOf(p.targetPos.x.toFloat(), p.targetPos.y.toFloat())
        val room = (p as? AbstractWeaponProjectile)?.target
        var space = "E"
        var enterFrame = -1
        var enterPos: FloatArray? = null
        var enterRot = 0f
        var enterAim: FloatArray? = null
        var enterRoom = -1
        var endFrame = -1
        var endPos = floatArrayOf(0f, 0f)
        var endSpace = ""
        var impact = false
        var missed = false
        var passed = false
        var closest = Float.MAX_VALUE

        /** The aim after entering the player's space: a point inside the target room (flak pieces: within its radius). */
        val aimOnShip: Boolean get() = enterAim?.let { a -> player.rooms.any { r -> r.containsShipSpace(xyz.znix.xftl.math.ConstPoint(a[0].toInt(), a[1].toInt())) } } == true ||
            enterAim?.let { a -> room != null && dist(a[0], a[1], room.pixelCentre.x.toFloat(), room.pixelCentre.y.toFloat()) <= 60f } == true

        /** The heading after the entry points at the aim (within 2 degrees). */
        val headingOk: Boolean get() {
            val pos = enterPos ?: return false
            val aim = enterAim ?: return false
            val want = deg(atan2(aim[1] - pos[1], aim[0] - pos[0]))
            var d = abs(want - enterRot) % 360f
            if (d > 180f) d = 360f - d
            return d <= 2f
        }

        /** Flew out of the player's space without reaching its target point. */
        val stray: Boolean get() = enterFrame >= 0 && !impact && !passed

        fun json(): String {
            fun pt(a: FloatArray?) = if (a == null) "null" else "[${r1(a[0])},${r1(a[1])}]"
            return "{\"surge\":$surge,\"kind\":${BrowserDebug.quote(kind)},\"frame\":$frame,\"start\":${pt(start)},\"rot0\":${r1(rot0)}," +
                "\"aim0\":${pt(aim0)},\"room\":${room?.id ?: -1},\"roomCentre\":${room?.let { "[${it.pixelCentre.x},${it.pixelCentre.y}]" } ?: "null"}," +
                "\"enterFrame\":$enterFrame,\"enterPos\":${pt(enterPos)},\"enterRot\":${r1(enterRot)},\"enterAim\":${pt(enterAim)},\"enterRoom\":$enterRoom," +
                "\"aimOnShip\":$aimOnShip,\"headingOk\":$headingOk,\"endFrame\":$endFrame,\"endSpace\":${BrowserDebug.quote(endSpace)}," +
                "\"endPos\":${pt(endPos)},\"impact\":$impact,\"missed\":$missed,\"passedTarget\":$passed,\"closestToAim\":${r1(closest)},\"stray\":$stray}"
        }
    }

    private fun deg(rad: Float) = Math.toDegrees(rad.toDouble()).toFloat()
    private fun r1(v: Float) = Math.round(v * 10f) / 10f
    private fun dist(ax: Float, ay: Float, bx: Float, by: Float) = sqrt((ax - bx) * (ax - bx) + (ay - by) * (ay - by))

    /** Sets the layout (touch canvas or the 21:9 website frame) before a game is made. */
    private fun layout(main: MainGame, l: Layout) {
        TouchMode.enabled = l.touchW > 0
        HudLayout.reset()
        BrowserEngine.diagnosticFrameW = 0
        BrowserEngine.diagnosticFrameH = 0
        if (l.touchW > 0) {
            TouchMode.canvasW = l.touchW
            BrowserEngine.diagnosticFrameW = l.touchW
            BrowserEngine.diagnosticFrameH = TouchMode.HUD_H
            BrowserCanvasShot.size(l.touchW, TouchMode.HUD_H)
        } else if (l.touchW < 0) {
            BrowserEngine.viewSize(WIDE_VIEW[0], WIDE_VIEW[1])
        } else {
            BrowserEngine.viewSize(1280, 720)
            BrowserCanvasShot.size(1280, 720)
        }
        HudLayout.configure(l.mode.key, HudLayout.serialize(l.places))
        if (l.touchW < 0) HudLayout.desktopFrame(WIDE_VIEW[0], WIDE_VIEW[1]).let { BrowserCanvasShot.size(it[0], it[1]) }
    }

    /** The flagship of the last sector at [stage], the fight running (no pause, no box). */
    private fun flagshipFight(main: MainGame, container: GameContainer, stage: Int, difficulty: Difficulty = Difficulty.NORMAL): Pair<InGameState, FlagshipBoss> {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, difficulty = difficulty)
        state.shipUI.diagnosticCloseWindow()
        val sector = state.gameMap.generateSector(state.gameMap.sectors.last().first(), state)
        val boss = sector.bosses.filterIsInstance<FlagshipBoss>().firstOrNull() ?: error("no flagship in the last sector")
        boss.stage = stage
        state.currentBeacon = boss.beacon
        if (state.enemy == null) check(state.browserSpawnBossHere()) { "the flagship did not spawn" }
        repeat(5) {
            state.shipUI.diagnosticDialogue?.selectOption(0)
            state.shipUI.diagnosticCloseWindow()
        }
        if (state.isPaused) state.toggleQuickPause()
        check(state.enemy?.boss === boss) { "the enemy is not the flagship" }
        return state to boss
    }

    private class SurgeLog(val index: Int, val frame: Int, val kind: String) {
        var warnFrame = -1
        var sounds = ArrayList<String>()
        var drones = 0
        var superShield = 0
        var hullLost = 0
        val shots = ArrayList<Shot>()
    }

    /**
     * Runs the fight [frames] frames at 30 fps (the surge timer its own, or the first surge [firstIn] s away), following
     * every surge: its warning, the shots (start, heading, aim, entry, where each ends), drones, the super shield, the
     * launch sounds and the hull the player lost (put back every frame so the fight lasts).
     */
    private fun follow(main: MainGame, container: GameContainer, state: InGameState, boss: FlagshipBoss?, frames: Int,
                       firstIn: Float?, graphics: Graphics? = null, track: List<AbstractProjectile> = emptyList(),
                       shotAt: ((String) -> Unit)? = null): List<SurgeLog> {
        val flagship = state.enemy!!
        val player = state.player
        firstIn?.let { boss?.diagnosticSurgeIn(it) }
        val surges = ArrayList<SurgeLog>()
        val shots = ArrayList<Shot>()
        // shots already in flight (a reloaded volley)
        if (track.isNotEmpty()) {
            val log = SurgeLog(1, 0, "in flight")
            for (p in track) Shot(p, 1, 0, player).also { log.shots += it; shots += it }
            surges += log
        }
        val known = HashSet<Any>(flagship.projectiles + player.projectiles)
        val knownDrones = HashSet<Any>(player.externalDrones)
        var warnFrame = -1
        var lastWarn = false
        var sounds = ArrayList<String>()
        val soundManager = main.gameContent.sounds as? RealSoundManager
        soundManager?.traceSink = { kind, name -> if (kind == "play") sounds += name }
        var lastSuper = flagship.superShield
        try {
            framesRun = 0; pausedFrames = 0; endReason = "frames"
            for (f in 0 until frames) {
                // the boss's arrival text and any other box are answered, the game kept running
                state.shipUI.diagnosticDialogue?.selectOption(0)
                if (state.shipUI.isWindowOpen) state.shipUI.diagnosticCloseWindow()
                if (state.isPaused) { pausedFrames++; state.toggleQuickPause() }
                val hullBefore = player.health
                main.update(container, DT)
                framesRun++
                val lost = hullBefore - player.health
                player.health = player.maxHealth
                if (state.enemy !== flagship) { endReason = "enemy changed at frame $f: ${state.enemy?.type?.name}"; break }
                val warn = boss?.incomingFire == true
                if (warn && !lastWarn) warnFrame = f
                lastWarn = warn
                // new shots in either space (bombs go straight to the player's)
                val fresh = (flagship.projectiles + player.projectiles).filter { it !in known }
                known.addAll(fresh)
                val freshDrones = player.externalDrones.filter { it !in knownDrones }
                knownDrones.addAll(freshDrones)
                val shieldSurge = flagship.superShield > lastSuper && flagship.superShield == flagship.maxSuperShield && flagship.maxSuperShield > 0 && f > 0
                lastSuper = flagship.superShield
                val surgeShots = fresh.filterIsInstance<AbstractProjectile>()
                if (surgeShots.isNotEmpty() || freshDrones.isNotEmpty() || shieldSurge) {
                    val kind = when {
                        surgeShots.isNotEmpty() -> "barrage"
                        freshDrones.isNotEmpty() -> "drones"
                        else -> "shield"
                    }
                    val log = SurgeLog(surges.size + 1, f, kind)
                    log.warnFrame = warnFrame
                    log.sounds.addAll(sounds)
                    log.drones = freshDrones.size
                    log.superShield = flagship.superShield
                    for (p in surgeShots) Shot(p, log.index, f, player).also { log.shots += it; shots += it }
                    surges += log
                    warnFrame = -1
                }
                if (lost > 0) surges.lastOrNull()?.let { it.hullLost += lost }
                sounds = ArrayList()
                for (s in shots) {
                    if (s.endFrame >= 0) continue
                    val p = s.p
                    val space = when (p) {
                        in player.projectiles -> "P"
                        in flagship.projectiles -> "E"
                        else -> ""
                    }
                    if (space == "") {
                        s.endFrame = f
                        s.endSpace = s.space
                        continue
                    }
                    if (space == "P" && s.space == "E") {
                        s.enterFrame = f
                        s.enterPos = floatArrayOf(p.position.xf, p.position.yf)
                        s.enterRot = deg(p.rotation)
                        s.enterAim = floatArrayOf(p.targetPos.x.toFloat(), p.targetPos.y.toFloat())
                        s.enterRoom = (p as? AbstractWeaponProjectile)?.target?.id ?: -1
                    }
                    s.space = space
                    s.endPos = floatArrayOf(p.position.xf, p.position.yf)
                    if (p.deathAnimationRunning) s.impact = true
                    if (p.nativePassedTarget) s.passed = true
                    if ((p as? AbstractWeaponProjectile)?.diagnosticMissed() == true) s.missed = true
                    if (space == "P") s.closest = minOf(s.closest, dist(p.position.xf, p.position.yf, p.targetPos.x.toFloat(), p.targetPos.y.toFloat()))
                }
                if (graphics != null && shotAt != null) {
                    val sinceLast = surges.lastOrNull()?.let { f - it.frame }
                    if (sinceLast == 12 || sinceLast == 30) shotAt("surge ${surges.last().index} +${sinceLast}f")
                }
            }
        } finally {
            soundManager?.traceSink = null
        }
        return surges
    }

    /** The last [follow]'s frames, the frames it found the game paused, and why it stopped (diagnostics). */
    private var framesRun = 0
    private var pausedFrames = 0
    private var endReason = ""

    private fun surgesJson(surges: List<SurgeLog>): String = surges.joinToString(",", "[", "]") { s ->
        "{\"surge\":${s.index},\"frame\":${s.frame},\"kind\":${BrowserDebug.quote(s.kind)},\"warnFrame\":${s.warnFrame}," +
            "\"sounds\":${s.sounds.joinToString(",", "[", "]") { BrowserDebug.quote(it) }},\"drones\":${s.drones}," +
            "\"superShield\":${s.superShield},\"hullLost\":${s.hullLost},\"shots\":${s.shots.joinToString(",", "[", "]") { it.json() }}}"
    }

    private inline fun <T> keepingLayout(main: MainGame, block: () -> T): T {
        val touch = TouchMode.enabled
        val canvasW = TouchMode.canvasW
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        try {
            return block()
        } finally {
            TouchMode.enabled = touch
            TouchMode.canvasW = canvasW
            HudLayout.reset()
            BrowserEngine.diagnosticFrameW = 0
            BrowserEngine.diagnosticFrameH = 0
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserCanvasShot.size(shotWas[0], shotWas[1])
            BrowserEngine.resetInput()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
    }

    /**
     * Evidence (hsRuntimeProbe "r33-surge [stage] [layouts|all] [frames]"): the stage's fight in each layout, every surge
     * over [frames] frames from a first surge 1 s away; JSON rows per layout, PNG frames 12 and 30 frames after each of
     * the first two surges.
     */
    fun trace(main: MainGame, container: GameContainer, graphics: Graphics, args: List<String>): String = keepingLayout(main) {
        val stage = args.getOrNull(0)?.toIntOrNull() ?: 3
        val which = args.getOrNull(1) ?: "all"
        val frames = args.getOrNull(2)?.toIntOrNull() ?: 2700
        val rows = ArrayList<String>()
        // every layout from the same random state: the fights are the same unless the layout changes the simulation
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        for (l in layouts) {
            if (which != "all" && !l.name.startsWith(which.replace('_', ' '))) continue
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
            layout(main, l)
            val (state, boss) = flagshipFight(main, container, stage)
            val flagship = state.enemy!!
            val pngs = ArrayList<String>()
            val surges = follow(main, container, state, boss, frames, 1f, graphics) { name: String ->
                if (pngs.size < 4) {
                    main.render(container, graphics)
                    xyz.znix.xftl.rendering.DrawQueue.drain()
                    pngs += "{\"name\":${BrowserDebug.quote("${l.name} $name")},\"png\":${BrowserDebug.quote(BrowserCanvasShot.png())}}"
                }
            }
            val rooms = state.player.rooms.joinToString(",", "[", "]") { "[${it.id},${it.offsetX},${it.offsetY},${it.pixelWidth},${it.pixelHeight}]" }
            val centre = xyz.znix.xftl.hs.ship.HsBoss.shipCentre(flagship)
            rows += "{\"layout\":${BrowserDebug.quote(l.name)},\"hs\":${xyz.znix.xftl.hs.HS.active},\"stage\":$stage,\"flagship\":${BrowserDebug.quote(flagship.type.name)}," +
                "\"framesRun\":$framesRun,\"pausedFrames\":$pausedFrames,\"end\":${BrowserDebug.quote(endReason)},\"centre\":[${centre.x},${centre.y}],\"playerRooms\":$rooms,\"shieldOrigin\":[${state.player.shieldOrigin.x},${state.player.shieldOrigin.y}]," +
                "\"surges\":${surgesJson(surges)}}"
            rows += pngs
        }
        main.switchToMainMenu()
        rows.joinToString("\n")
    }

    /** Every shot entered the player's space aimed at the ship, turned to its aim, and reached it. */
    private fun verify(name: String, shots: List<Shot>) {
        val notEntered = shots.filter { it.enterFrame < 0 && !it.impact }
        check(notEntered.isEmpty()) { "$name: ${notEntered.size} of ${shots.size} surge shots never entered the player's space" }
        val offAim = shots.filter { it.enterFrame >= 0 && (!it.aimOnShip || !it.headingOk) }
        check(offAim.isEmpty()) {
            "$name: ${offAim.size} of ${shots.size} surge shots entered the player's space not aimed at the ship " +
                "(first: aim ${offAim.first().enterAim?.toList()} from ${offAim.first().enterPos?.toList()}, heading ${offAim.first().enterRot})"
        }
        val strays = shots.filter { it.stray }
        check(strays.isEmpty()) { "$name: ${strays.size} of ${shots.size} surge shots left the player's space without reaching their target" }
    }

    /**
     * The check (gameplay-parity, every mode): three barrages of the stage 3 flagship, with the mouse layout and with the
     * touch layout of a 2000 x 900 phone in Wide, and a barrage saved and loaded while its shots are still in the
     * flagship's space. Every shot enters the player's space aimed at a point of the ship (a room centre; a flak piece
     * around one), its heading turned to that point, and reaches it (hits, or passes it after a miss) instead of flying
     * out of the space.
     */
    fun run(main: MainGame, container: GameContainer): String = keepingLayout(main) {
        val out = ArrayList<String>()
        for (l in listOf(mouse, phoneWide)) {
            layout(main, l)
            val (state, boss) = flagshipFight(main, container, 3)
            val surges = ArrayList<SurgeLog>()
            repeat(3) { surges += follow(main, container, state, boss, 300, 0.05f) }
            check(surges.size == 3 && surges.all { it.kind == "barrage" && it.shots.isNotEmpty() }) {
                "${l.name}: surges ${surges.map { "${it.kind} ${it.shots.size}" }}"
            }
            val shots = surges.flatMap { it.shots }
            verify(l.name, shots)
            out += "${l.name} ${shots.size} shots on the ship"
        }

        // saved and loaded with the volley leaving the flagship
        layout(main, mouse)
        val (state, boss) = flagshipFight(main, container, 3)
        boss.diagnosticSurgeIn(0.05f)
        val before = state.enemy!!.projectiles.size
        // as in follow: a box (the Hyperspace arrival text) answered and the game kept running
        fun frame() {
            state.shipUI.diagnosticDialogue?.selectOption(0)
            if (state.shipUI.isWindowOpen) state.shipUI.diagnosticCloseWindow()
            if (state.isPaused) state.toggleQuickPause()
            main.update(container, DT)
        }
        var frames = 0
        while (state.enemy!!.projectiles.size == before && frames++ < 60) frame()
        frame()
        val saved = state.enemy!!.projectiles.size
        check(saved > before) { "reload: no surge in $frames frames (paused ${state.isPaused}, box ${state.shipUI.isWindowOpen})" }
        val reloaded = BrowserGameplayParityDiagnostics.reload(main, state)
        reloaded.shipUI.diagnosticCloseWindow()
        if (reloaded.isPaused) reloaded.toggleQuickPause()
        val flagship = reloaded.enemy ?: error("no flagship after the reload")
        val inFlight = flagship.projectiles.filterIsInstance<AbstractProjectile>()
        check(inFlight.isNotEmpty()) { "reload: no surge shot in the flagship's space ($saved saved, ${flagship.projectiles.size} loaded)" }
        val shots = follow(main, container, reloaded, flagship.boss as? FlagshipBoss, 300, null, track = inFlight).flatMap { it.shots }.filter { it.surge == 1 }
        verify("reload", shots)
        out += "${shots.size} shots on the ship after a reload"

        // BossShip::OnLoop (1.6.14 0x407d40): no surge while the flagship jumps away; its timer waits
        val (state2, boss2) = flagshipFight(main, container, 2)
        val flagship2 = state2.enemy!!
        val drones = state2.player.externalDrones.size
        boss2.diagnosticSurgeIn(0.05f)
        flagship2.browserJumping = true
        repeat(30) { boss2.updateShip(flagship2, DT) }
        check(state2.player.externalDrones.size == drones) { "a drone surge while the flagship jumps away (${state2.player.externalDrones.size - drones} drones)" }
        flagship2.browserJumping = false
        repeat(3) { boss2.updateShip(flagship2, DT) }
        check(state2.player.externalDrones.size > drones) { "no drone surge once the jump is off" }
        out += "no surge while jumping"
        main.switchToMainMenu()
        "r33 surge ok: " + out.joinToString(", ")
    }
}
