package ftl.browser

import xyz.znix.xftl.AbstractSystem
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.hs.systems.HsSystemState
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.layout.RoomHackSparks
import xyz.znix.xftl.math.Matrix3f
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.sys.GameContainer
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * A hacked room's sparks on the floor and on its console
 * (Room::stunSparks and Room::consoleSparks, [RoomHackSparks]).
 *
 * A. The loop (room sparks). ShipManager::OnLoop (1.6.14 0x4abd40) gives each room its system's iHackEffect while
 *    bUnderAttack (iHackLevel) and fHacked 1000 for one above 1; Room::OnLoop (0x476bc0, game time, not while paused)
 *    starts stopped stunSparks while fHacked, stops them otherwise, and at a cycle's end picks MaskX(rand() % 35, 35) in a
 *    room one cell wide or tall, else currentSparkRotation = rand() % 4 * 90, then bAlwaysMirror = rand() & 1. The first
 *    cycle keeps the constructor's (0x472790) MaskX(0, 35) and rotation 0, a new hack the last cycle's; consoleSparks loops
 *    from the room's creation.
 * B. The levels (hack levels). The console's sparks show while iHackLevel is above 0 (Room::OnRenderComputer 0x475e10),
 *    the floor's while fHacked: both need bUnderAttack.
 * C. Where the floor's are drawn (spark draws). Ship::OnRenderSparks (0x48da00 -> 0x475a50) runs after the fires, the
 *    walls, the doors and the systems' icons and before the crew (ShipManager::OnRender 0x4a3c00), for every room whether
 *    in sight or not: from the room's corner, a room one cell tall turned -90 degrees about (0, 35), then turned by
 *    currentSparkRotation about the room's middle, the mask's columns, flipped when mirrored.
 * D. Hyperspace's layer 2 room animations (sparks stage) are drawn by its Ship::OnRenderSparks hook before the original's,
 *    so after the systems' icons too.
 * E. The console's place (console place). Room::OnRenderComputer turns its console and the console's sparks about the
 *    cell's middle, translate (17.5, 17.5), rotate, translate (-17.5, -17.5) (0x878b04, 0x878b08).
 * F. The hacked room's sight (hack vision). ShipManager::OnLoop lights an enemy room for the loop while its system has
 *    bUnderAttack with an iHackEffect of 1 or more (ShipManager +0x814, CheckVision 0x4a05f0), a hack a script sets
 *    too.
 */
internal object GameplayParityR34Fire8Checks {
    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val stream = BrowserRandom.nativeStream
        BrowserRandom.restore("3440")
        NativeRandom.restore("3440")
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
            case("room sparks") { roomSparks(main, container) }
            case("hack levels") { hackLevels(main, container) }
            case("spark draws") { sparkDraws(main, container) }
            case("sparks stage") { sparksStage(main, container) }
            case("console place") { consolePlace(main, container) }
            case("hack vision") { hackVision(main, container) }
        } finally {
            TouchMode.enabled = touchWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserRandom.nativeStream = stream
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "hacked room sparks ok: " + results.joinToString("; ")
    }

    private const val STEP = 1 / 60f

    /** The frame step these checks run at: 50125 / 3e6 s (about 1/60 s). */
    private const val CAPTURE_STEP = 50125f / 3000000f

    /** The Kestrel, against a pirate for [enemy]; the game running, autofire off. */
    private fun fixture(main: MainGame, container: GameContainer, enemy: Boolean = false): InGameState {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, "PLAYER_SHIP_HARD")
        if (enemy) state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        state.debugFlags.noEnemyFire.set = true
        state.debugFlags.noCrewDamage.set = true
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        state.player.weapons?.setAutofire(false)
        return state
    }

    /** iHackEffect [level] on [sys], bUnderAttack set when [underAttack] (as a landed drone's leaves them), or neither. */
    private fun hack(sys: AbstractSystem, level: Int, underAttack: Boolean) {
        sys.hsHackLevel = level
        HsSystemState.of(sys).underAttack = if (underAttack) true else null
    }

    private fun clear(sys: AbstractSystem) {
        sys.hsHackLevel = 0
        sys.hsState?.underAttack = null
    }

    /** The Kestrel's 2 x 2 weapons room, its 1 x 2 piloting room and its 2 x 1 sensors room. */
    private class Rooms(val square: Room, val tall: Room, val wide: Room) {
        val all get() = listOf(square, tall, wide)
    }

    private fun rooms(state: InGameState): Rooms {
        val ship = state.player
        val sys = ship.rooms.filter { it.system != null }
        val square = ship.weapons?.room ?: error("fixture: no weapons room")
        val tall = sys.firstOrNull { it.width == 1 && it.height >= 2 } ?: error("fixture: no system room one cell wide")
        val wide = sys.firstOrNull { it.height == 1 && it.width >= 2 && it.system?.configuration?.computerPoint != null }
            ?: error("fixture: no system room one cell tall with a console")
        check(square.width == 2 && square.height == 2) { "fixture: the weapons room is ${square.width} x ${square.height}" }
        return Rooms(square, tall, wide)
    }

    private fun narrow(r: Room) = r.width == 1 || r.height == 1

    // ---- A: the loop -------------------------------------------------------------------------------------------------

    private fun roomSparks(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val rs = rooms(state)
        val out = ArrayList<String>()
        try {
            repeat(30) { state.update(container, STEP) }
            for (r in rs.all) {
                val s = r.hackSparks
                check(!s.running && !s.hacked) { "room ${r.id}: sparks before any hack" }
                // consoleSparks runs from the room's constructor (SetLoop(true, 0), Start(true)) and every Room::OnLoop
                val t0 = s.consoleTime
                state.update(container, STEP)
                check(s.consoleTime != t0) {
                    "room ${r.id}: the console's sparks stand still before the hack (time $t0); consoleSparks loops from the " +
                        "room's creation (Room constructor 0x472790, Room::OnLoop 0x476bc0)"
                }
            }
            for (r in rs.all) hack(r.system!!, 2, true)
            state.update(container, STEP)
            for (r in rs.all) {
                val s = r.hackSparks
                check(s.running && s.hacked) { "room ${r.id}: no sparks running a loop after the hack" }
                check(abs(s.time - STEP) < 1e-4f) { "room ${r.id}: the first loop's time ${s.time}; Start(true) then Update in the same loop" }
                // the constructor's placement: MaskX(0, 35) for a narrow room, rotation 0, not mirrored
                if (narrow(r)) check(s.maskX == 0) { "room ${r.id}: first cycle's mask column ${s.maskX}; the constructor's MaskX(0, 35)" }
                else check(s.maskX == -1 && s.rotation == 0) { "room ${r.id}: first cycle mask ${s.maskX}, rotation ${s.rotation}; the constructor's 0" }
                check(!s.mirror) { "room ${r.id}: the first cycle is mirrored" }
            }
            out += "first cycle as made"
            // the cycles' picks: a place and a mirror at every end while running
            val rotations = HashSet<Int>()
            val masks = HashMap<Int, HashSet<Int>>()
            var mirrored = 0
            var plain = 0
            var restarts = 0
            repeat(40 * 4) {
                val before = rs.all.map { it.hackSparks.time }
                state.update(container, 0.26f)
                for ((k, r) in rs.all.withIndex()) {
                    val s = r.hackSparks
                    if (s.running && s.time == 0f && before[k] > 0f) {
                        restarts++
                        if (s.mirror) mirrored++ else plain++
                        if (narrow(r)) {
                            masks.getOrPut(r.id) { HashSet() } += s.maskX
                            check(s.maskX in 0 until 35) { "room ${r.id}: mask column ${s.maskX}" }
                            check(s.rotation == 0) { "room ${r.id}: a narrow room turned ${s.rotation}" }
                        } else {
                            rotations += s.rotation
                            check(s.rotation % 90 == 0 && s.rotation in 0..270) { "room ${r.id}: rotation ${s.rotation}" }
                            check(s.maskX == -1) { "room ${r.id}: a 2 x 2 room masked at ${s.maskX}" }
                        }
                    }
                }
            }
            check(restarts >= 100) { "only $restarts cycle ends in 40 s of three hacked rooms" }
            check(mirrored > 0 && plain > 0) { "$mirrored mirrored and $plain plain cycles; each cycle's end picks bAlwaysMirror = rand() & 1" }
            check(rotations.size >= 3) { "the weapons room's rotations $rotations; each end picks rand() % 4 * 90" }
            for (r in listOf(rs.tall, rs.wide)) check((masks[r.id]?.size ?: 0) >= 8) { "room ${r.id}'s mask columns ${masks[r.id]}" }
            out += "$restarts ends, $mirrored mirrored, rotations ${rotations.sorted()}"
            // paused: Room::OnLoop does not run
            val sq = rs.square.hackSparks
            if (!state.isPaused) state.toggleQuickPause()
            val held = Triple(sq.time, sq.frame, sq.consoleTime)
            repeat(20) { state.update(container, STEP) }
            check(Triple(sq.time, sq.frame, sq.consoleTime) == held) { "paused, the sparks moved from $held to (${sq.time}, ${sq.frame}, ${sq.consoleTime})" }
            state.toggleQuickPause()
            out += "held while paused"
            // the hack ends: stopped at once; a new one starts where the last cycle was
            val last = rs.all.map { Triple(it.hackSparks.maskX, it.hackSparks.rotation, it.hackSparks.mirror) }
            for (r in rs.all) clear(r.system!!)
            state.update(container, STEP)
            for (r in rs.all) check(!r.hackSparks.running && !r.hackSparks.hacked) { "room ${r.id}: sparks after the hack ended" }
            repeat(10) { state.update(container, STEP) }
            for (r in rs.all) hack(r.system!!, 2, true)
            state.update(container, STEP)
            for ((k, r) in rs.all.withIndex()) {
                val s = r.hackSparks
                val now = Triple(s.maskX, s.rotation, s.mirror)
                check(now == last[k]) { "room ${r.id}: a new hack starts at $now, the last cycle was at ${last[k]}; Start(true) picks nothing" }
                check(s.running && abs(s.time - STEP) < 1e-4f) { "room ${r.id}: the new hack's first loop at ${s.time}" }
            }
            out += "a new hack where the last cycle was"
        } finally {
            for (r in rs.all) clear(r.system!!)
        }
        return "room sparks: " + out.joinToString(", ")
    }

    // ---- B: the levels -----------------------------------------------------------------------------------------------

    private fun hackLevels(main: MainGame, container: GameContainer): String {
        val graphics = BrowserEngine.diagnosticGraphics()
        val state = fixture(main, container)
        val rs = rooms(state)
        val r = rs.wide
        val sys = r.system!!
        val out = ArrayList<String>()
        fun drawn(): Pair<Int, Int> {
            val draws = drawsOf(main, container, graphics)
            return stunDraws(state, graphics, draws, r).size to consoleDraws(state, draws).size
        }
        try {
            repeat(10) { state.update(container, STEP) }
            check(drawn() == 0 to 0) { "sparks drawn with no hack: ${drawn()}" }
            // a landed drone, no pulse: iHackEffect 1 with bUnderAttack
            hack(sys, 1, true)
            state.update(container, STEP)
            check(r.hackSparks.hackLevel == 1 && !r.hackSparks.hacked) { "level ${r.hackSparks.hackLevel} for iHackEffect 1 with bUnderAttack" }
            check(drawn() == 0 to 1) {
                "iHackEffect 1 with bUnderAttack draws ${drawn()} (floor, console); Room::OnRenderComputer (0x475e10) draws the " +
                    "console's sparks while iHackLevel is above 0, the floor's need fHacked"
            }
            out += "console only at level 1"
            // the pulse: both
            hack(sys, 2, true)
            state.update(container, STEP)
            check(drawn() == 1 to 1) { "iHackEffect 2 with bUnderAttack draws ${drawn()}" }
            // a script's level 2 with no bUnderAttack: ShipManager::OnLoop gives the room nothing
            hack(sys, 2, false)
            state.update(container, STEP)
            check(r.hackSparks.hackLevel == 0) { "level ${r.hackSparks.hackLevel} with no bUnderAttack" }
            check(drawn() == 0 to 0) {
                "iHackEffect 2 without bUnderAttack draws ${drawn()}; ShipManager::OnLoop (0x4abd40) hands the room iHackLevel and " +
                    "fHacked only while bUnderAttack"
            }
            out += "nothing without bUnderAttack"
            // the console phase: running all along, not from the hack
            clear(sys)
            repeat(17) { state.update(container, STEP) }
            hack(sys, 1, true)
            state.update(container, STEP)
            val cspec = state.animations[RoomHackSparks.CONSOLE]
            val draws = drawsOf(main, container, graphics)
            val c = consoleDraws(state, draws)
            check(c.size == 1) { "${c.size} console spark draws" }
            val f = (0 until cspec.length).first { same(draws[c[0]].image, cspec.spriteAt(state, it)) }
            check(f == r.hackSparks.consoleFrame) { "console frame $f drawn, its loop is at ${r.hackSparks.consoleFrame}" }
            out += "console frame $f from its own loop"
        } finally {
            clear(sys)
        }
        return "hack levels: " + out.joinToString(", ")
    }

    // ---- C: where they are drawn -------------------------------------------------------------------------------------

    private fun sparkDraws(main: MainGame, container: GameContainer): String {
        val graphics = BrowserEngine.diagnosticGraphics()
        val state = fixture(main, container)
        val rs = rooms(state)
        val spec = state.animations[RoomHackSparks.STUN]
        val out = ArrayList<String>()
        try {
            rs.square.startFires(1)
            for (r in rs.all) hack(r.system!!, 2, true)
            state.update(container, STEP)
            repeat(3) { state.update(container, 0.26f) }
            fun checkRooms(tag: String, hide: Room?) {
                // the room's own icon, the doors and the fires; the crew
                val icon = HashMap<Room, List<Pair<Image, FloatArray>>>()
                for (r in rs.all) icon[r] = logged(graphics) { r.renderSystemIcon(graphics) }
                val doors = logged(graphics) { for (d in state.player.doors) d.render(graphics, 1f) }
                val fires = logged(graphics) { for (f in rs.square.fires) f?.draw() }
                val crew = logged(graphics) { for (c in state.player.crew) c.draw(graphics) }
                hide?.let { it.playerHasVision = false }
                val draws = try { drawsOf(main, container, graphics) } finally { hide?.let { it.playerHasVision = true } }
                fun indices(l: List<Pair<Image, FloatArray>>) = draws.indices.filter { i -> l.any { same(it.first, draws[i].image) && it.second.contentEquals(draws[i].r) } }
                val doorAt = indices(doors)
                val fireAt = indices(fires)
                val crewAt = indices(crew)
                check(fireAt.isNotEmpty()) { "fixture: no fire drawn in the weapons room" }
                for (r in rs.all) {
                    val s = r.hackSparks
                    val at = stunDraws(state, graphics, draws, r)
                    check(at.size == 1) {
                        "$tag: ${at.size} spark draws for room ${r.id}${if (r === hide) " (out of sight)" else ""}; Ship::OnRenderSparks " +
                            "(0x48da00 -> 0x475a50) draws a hacked room's sparks whether it is in sight or not"
                    }
                    val i = at[0]
                    val iconAt = indices(icon[r]!!)
                    check(iconAt.isNotEmpty()) { "fixture: room ${r.id}'s icon not drawn" }
                    check(i > iconAt.last() && (doorAt.isEmpty() || i > doorAt.last()) && i > fireAt.last()) {
                        "$tag: room ${r.id}'s sparks drawn at $i, its icon at ${iconAt.last()}, the doors to ${doorAt.lastOrNull()}, " +
                            "the fire to ${fireAt.last()}; Ship::OnRenderSparks runs after the walls, doors and icons (ShipManager::OnRender 0x4a3c00)"
                    }
                    check(crewAt.isEmpty() || i < crewAt.first()) { "$tag: room ${r.id}'s sparks drawn at $i, after the crew from ${crewAt.first()}" }
                    // the transform and the mask
                    val d = draws[i]
                    val base = draws[iconAt.last()].t
                    val e = expected(r, s, spec.sheet.frameWidth.toFloat(), spec.sheet.frameHeight.toFloat())
                    val got = corners(base, d)
                    check(got.indices.all { abs(got[it] - e[it]) < 0.05f }) {
                        "$tag: room ${r.id} (${r.width} x ${r.height}, mask ${s.maskX}, rotation ${s.rotation}, mirror ${s.mirror}) drawn " +
                            "${got.joinToString(",")}, expected ${e.joinToString(",")} (corners in room space, then the source)"
                    }
                }
                out += "$tag ${rs.all.joinToString(" ") { "${it.id}:${it.hackSparks.maskX}/${it.hackSparks.rotation}${if (it.hackSparks.mirror) "m" else ""}" }}"
            }
            checkRooms("in sight", null)
            for (r in rs.all) r.hackSparks.mirror = true
            checkRooms("mirrored", rs.wide)
            for (r in rs.all) {
                r.hackSparks.mirror = false
                r.hackSparks.rotation = 270
                if (narrow(r)) r.hackSparks.maskX = 17 else r.hackSparks.rotation = 90
            }
            checkRooms("turned", rs.tall)
        } finally {
            for (r in rs.all) clear(r.system!!)
            for (i in rs.square.fires.indices) rs.square.fires[i] = null
        }
        return "spark draws: " + out.joinToString("; ")
    }

    /**
     * The original's quad for [s] in [r] (Room 0x475a50 with Animation::OnRender's partial primitive): corners (0, 0),
     * (w, 0), (0, h) in ship space, then the source rectangle.
     */
    private fun expected(r: Room, s: RoomHackSparks, fw: Float, fh: Float): FloatArray {
        val w = r.pixelWidth
        val h = r.pixelHeight
        // affine a b c / d e f, built as GL post-multiplies
        var m = floatArrayOf(1f, 0f, r.offsetX.toFloat(), 0f, 1f, r.offsetY.toFloat())
        fun tr(x: Float, y: Float) { m = floatArrayOf(m[0], m[1], m[0] * x + m[1] * y + m[2], m[3], m[4], m[3] * x + m[4] * y + m[5]) }
        fun rot(deg: Float) {
            val a = Math.toRadians(deg.toDouble())
            val c = cos(a).toFloat(); val sn = sin(a).toFloat()
            m = floatArrayOf(m[0] * c + m[1] * sn, -m[0] * sn + m[1] * c, m[2], m[3] * c + m[4] * sn, -m[3] * sn + m[4] * c, m[5])
        }
        if (h == 35) { tr(0f, 35f); rot(-90f) }
        tr((w / 2).toFloat(), (h / 2).toFloat())
        rot(s.rotation.toFloat())
        tr((-w / 2).toFloat(), (-h / 2).toFloat())
        val qw = if (s.maskX < 0) fw else 35f
        fun ap(x: Float, y: Float) = floatArrayOf(m[0] * x + m[1] * y + m[2], m[3] * x + m[4] * y + m[5])
        val left = if (s.maskX < 0) 0f else s.maskX.toFloat()
        return ap(0f, 0f) + ap(qw, 0f) + ap(0f, fh) +
            floatArrayOf(if (s.mirror) left + qw else left, 0f, if (s.mirror) left else left + qw, fh)
    }

    /** [d]'s quad corners (0, 0), (w, 0), (0, h) mapped through its transform and back through [base], then its source. */
    private fun corners(base: Matrix3f, d: Draw): FloatArray {
        val t = d.t
        val det = base.m00 * base.m11 - base.m01 * base.m10
        fun ap(x: Float, y: Float): FloatArray {
            val sx = t.m00 * x + t.m01 * y + t.m02 - base.m02
            val sy = t.m10 * x + t.m11 * y + t.m12 - base.m12
            return floatArrayOf((base.m11 * sx - base.m01 * sy) / det, (-base.m10 * sx + base.m00 * sy) / det)
        }
        val q = d.r
        return ap(q[0], q[1]) + ap(q[2], q[1]) + ap(q[0], q[3]) + floatArrayOf(q[4], q[5], q[6], q[7])
    }

    // ---- D: Hyperspace's layer 2 -------------------------------------------------------------------------------------

    private fun sparksStage(main: MainGame, container: GameContainer): String {
        if (!xyz.znix.xftl.hs.HS.active) return "sparks stage: no Hyperspace"
        val graphics = BrowserEngine.diagnosticGraphics()
        val state = fixture(main, container)
        val rs = rooms(state)
        val ship = state.player
        val r = rs.square
        val def = xyz.znix.xftl.hs.ship.RoomDefinition(r.id).apply {
            roomAnims += xyz.znix.xftl.hs.ship.RoomAnimDef(2, 0, 0, "custom_rock", "", "")
        }
        try {
            xyz.znix.xftl.hs.render.HsRoomAnims.create(ship, mapOf(r.id to def), true)
            hack(r.system!!, 2, true)
            state.update(container, STEP)
            val icon = logged(graphics) { r.renderSystemIcon(graphics) }
            val rock = state.animations["custom_rock"]
            val draws = drawsOf(main, container, graphics)
            val iconAt = draws.indices.filter { i -> icon.any { same(it.first, draws[i].image) && it.second.contentEquals(draws[i].r) } }
            val rockAt = draws.indices.filter { i -> (0 until rock.length).any { same(draws[i].image, rock.spriteAt(state, it)) } }
            val at = stunDraws(state, graphics, draws, r)
            check(iconAt.isNotEmpty() && rockAt.size == 1 && at.size == 1) { "fixture: icon $iconAt, layer 2 $rockAt, sparks $at" }
            check(rockAt[0] > iconAt.last() && rockAt[0] < at[0]) {
                "the layer 2 animation drawn at ${rockAt[0]}, the icon at ${iconAt.last()}, the sparks at ${at[0]}; Hyperspace's " +
                    "Ship::OnRenderSparks hook (CustomShips.cpp) draws layer 2 before the original's sparks, after the icons"
            }
            return "sparks stage: layer 2 after the icon, before the sparks"
        } finally {
            xyz.znix.xftl.hs.render.HsRoomAnims.create(ship, emptyMap(), true)
            clear(r.system!!)
        }
    }

    // ---- E: the console's place --------------------------------------------------------------------------------------

    private fun consolePlace(main: MainGame, container: GameContainer): String {
        val graphics = BrowserEngine.diagnosticGraphics()
        val state = fixture(main, container, enemy = true)
        val enemy = state.enemy ?: error("fixture: no enemy")
        fun consoles(ship: xyz.znix.xftl.Ship) = ship.rooms.filter {
            val c = it.system?.configuration
            c?.computerPoint != null && c.computerDirection != null && it.system?.hsLuaInterior == null
        }
        val player = consoles(state.player)
        val theirs = consoles(enemy)
        val bare = theirs.filter { it.system!!.configuration.spec.interiorImage == null }
        check(player.isNotEmpty() && bare.isNotEmpty()) { "fixture: player consoles ${player.size}, the enemy's without an interior image ${bare.size}" }
        val sight = enemy.rooms.associateWith { it.playerHasVision }
        try {
            for (r in player + theirs) hack(r.system!!, 1, true)
            state.update(container, STEP)
            for (r in enemy.rooms) r.playerHasVision = true
            val draws = drawsOf(main, container, graphics)
            val sparks = consoleDraws(state, draws)
            val computer = enemy.sys.getImg("img/ship/interior/computer1.png")
            val machines = draws.indices.filter { same(draws[it].image, computer) }
            /** The original's corners (0, 0), (35, 0), (0, 35) of [r]'s console cell in room space. */
            fun expected(r: Room): FloatArray {
                val c = r.system!!.configuration
                val x0 = r.offsetX + c.computerPoint!!.x * 35f
                val y0 = r.offsetY + c.computerPoint!!.y * 35f
                val a = Math.toRadians(c.computerDirection!!.angle.toDouble())
                val cs = cos(a).toFloat(); val sn = sin(a).toFloat()
                fun ap(u: Float, v: Float) = floatArrayOf(x0 + 17.5f + cs * (u - 17.5f) - sn * (v - 17.5f), y0 + 17.5f + sn * (u - 17.5f) + cs * (v - 17.5f))
                return ap(0f, 0f) + ap(35f, 0f) + ap(0f, 35f)
            }
            // every miss: the enemy's computer1.png, then the console's sparks
            val misses = ArrayList<String>()
            fun find(r: Room, at: List<Int>, what: String) {
                val b = base(graphics, draws, r) ?: error("fixture: room ${r.id}'s icon not drawn")
                val e = expected(r)
                // this room's draws: the quad's first corner within its cell and 35 px around
                val got = at.map { corners(b, draws[it]).copyOf(6) }.filter { abs(it[0] - e[0]) <= 35f && abs(it[1] - e[1]) <= 35f }
                if (got.none { g -> g.indices.all { abs(g[it] - e[it]) < 0.05f } })
                    misses += "${if (r.ship === enemy) "the enemy's" else "the player's"} room ${r.id} " +
                        "(${r.system!!.configuration.computerDirection}): $what not drawn at ${e.joinToString(",")}, drawn at " +
                        got.joinToString(" / ") { it.joinToString(",") }
            }
            for (r in bare) find(r, machines, "computer1.png")
            for (r in player + theirs) find(r, sparks, "the console's sparks")
            check(misses.isEmpty()) {
                misses.joinToString("; ") + "; Room::OnRenderComputer (0x475e10) turns the console and its sparks about the cell's " +
                    "middle (17.5, 17.5)"
            }
            fun angles(l: List<Room>) = l.map { it.system!!.configuration.computerDirection!!.angle }.distinct().sorted()
            return "console place: the player's sparks at ${angles(player)}, the enemy's at ${angles(theirs)}, its computer1 at ${angles(bare)}"
        } finally {
            for (r in player + theirs) clear(r.system!!)
            for ((r, v) in sight) r.playerHasVision = v
        }
    }

    // ---- F: the hacked room's sight -----------------------------------------------------------------------------------

    private fun hackVision(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container, enemy = true)
        val enemy = state.enemy ?: error("fixture: no enemy")
        val r = enemy.rooms.firstOrNull { it.system != null && !it.playerHasVision }
            ?: error("fixture: every enemy system room is in sight")
        val sys = r.system!!
        val mine = state.player.rooms.first { it.system != null }
        val out = ArrayList<String>()
        try {
            state.update(container, STEP)
            check(!r.playerHasVision) { "fixture: the enemy's room ${r.id} in sight before the hack" }
            hack(sys, 1, true)
            state.update(container, STEP)
            check(r.playerHasVision) {
                "the enemy's room ${r.id} (${sys.blueprint.name}) out of sight with iHackEffect 1 and bUnderAttack; ShipManager::OnLoop " +
                    "(0x4abd40) lights it for the loop (ShipManager +0x814, CheckVision 0x4a05f0)"
            }
            out += "lit at level 1"
            hack(sys, 2, false)
            state.update(container, STEP)
            check(!r.playerHasVision) { "the enemy's room ${r.id} in sight with iHackEffect 2 and no bUnderAttack" }
            out += "dark without bUnderAttack"
            clear(sys)
            state.update(container, STEP)
            check(!r.playerHasVision) { "the enemy's room ${r.id} still in sight after the hack" }
            out += "dark after"
            // the player's own ship: no flag (iShipId 0), its sight is the sensors' and the crew's
            val before = mine.playerHasVision
            hack(mine.system!!, 1, true)
            state.update(container, STEP)
            check(mine.playerHasVision == before) { "the player's room ${mine.id} sight ${mine.playerHasVision} under a hack, $before before" }
        } finally {
            clear(sys)
            clear(mine.system!!)
        }
        return "hack vision: " + out.joinToString(", ")
    }

    // ---- frames to compare with a recorded run of the original ---------------------------------------------------------

    /**
     * Frames of the Kestrel's hacked rooms, compared with a recorded run of the original (`hsRuntimeProbe("r34-fire8-shots
     * [args]")`): from the loop the script's hack begins (the weapons at iHackEffect 1 with
     * bUnderAttack, from loop 60 at 2, off for loops 300 to 329, then 2 again; the piloting and oxygen at 2, the sensors and
     * doors at 1 throughout), `n` loops of [CAPTURE_STEP] and 30 more paused, one JSON line per loop with each room's sparks and
     * the ship's crop; the whole frame for the loop before. Args: `n`, then per room id `id:console:place,mirror;...` with
     * the console loop's time at the hack's start and the places of the cycles after the first (rotation or mask column).
     */
    fun shots(main: MainGame, container: GameContainer, args: List<String>): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val touchWas = TouchMode.enabled
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        val rows = ArrayList<String>()
        val n = args.getOrNull(0)?.toIntOrNull() ?: 480
        val consoleAt = HashMap<Int, Float>()
        val forced = HashMap<Int, List<Pair<Int, Boolean>>>()
        for (a in args.drop(1)) {
            val p = a.split(':')
            val id = p[0].toInt()
            p.getOrNull(1)?.toFloatOrNull()?.let { consoleAt[id] = it }
            forced[id] = p.getOrNull(2).orEmpty().split(';').filter { it.isNotEmpty() }.map { c ->
                val q = c.split(','); q[0].toInt() to (q.getOrNull(1) == "1")
            }
        }
        try {
            BrowserRandom.restore("3440")
            NativeRandom.restore("3440")
            TouchMode.enabled = false
            BrowserEngine.diagnosticFrameW = 0
            BrowserEngine.viewSize(1280, 720)
            BrowserCanvasShot.size(1280, 720)
            val state = fixture(main, container)
            val ship = state.player
            val weapons = ship.weapons!!.room!!
            val pilot = ship.piloting!!.room!!
            val oxygen = ship.oxygen!!.room!!
            val sensors = ship.sensors!!.room!!
            val doors = ship.doorsSystem!!.room!!
            val rooms = listOf(weapons, pilot, oxygen, sensors, doors)
            repeat(120) { state.update(container, 1 / 60f) }
            val restarts = HashMap<Int, Int>()
            val region = region(main, container, ship)
            val b = base(BrowserEngine.diagnosticGraphics(), drawsOf(main, container, BrowserEngine.diagnosticGraphics()), weapons)!!
            fun frame(i: Int) {
                main.render(container, BrowserEngine.diagnosticGraphics())
                xyz.znix.xftl.rendering.DrawQueue.drain()
                val rs = rooms.joinToString(",") { r ->
                    val s = r.hackSparks
                    "{\"id\":${r.id},\"rect\":[${r.offsetX},${r.offsetY},${r.pixelWidth},${r.pixelHeight}],\"level\":${s.hackLevel}," +
                        "\"running\":${s.running},\"time\":${s.time},\"frame\":${s.frame},\"mask\":${s.maskX},\"rot\":${s.rotation}," +
                        "\"mirror\":${s.mirror},\"ctime\":${s.consoleTime},\"cframe\":${s.consoleFrame}," +
                        "\"console\":${r.system?.configuration?.computerPoint?.let { "[${it.x},${it.y}]" } ?: "null"}," +
                        "\"dir\":${r.system?.configuration?.computerDirection?.angle ?: "null"}}"
                }
                val png = if (i < 0) BrowserCanvasShot.png() else BrowserCanvasShot.pngRegion(region[0], region[1], region[2], region[3])
                rows += "{\"run\":\"room\",\"i\":$i,\"paused\":${state.isPaused},\"region\":[${region.joinToString(",")}]," +
                    "\"base\":[${b.m02},${b.m12}],\"rooms\":[$rs],\"png\":${BrowserDebug.quote(png)}}"
            }
            frame(-1)
            for (r in rooms) consoleAt[r.id]?.let { r.hackSparks.consoleTime = it }
            for (i in 0 until n + 30) {
                if (i == n && !state.isPaused) state.toggleQuickPause()
                val w = weapons.system!!
                when {
                    i < 60 -> hack(w, 1, true)
                    i in 300 until 330 -> clear(w)
                    else -> hack(w, 2, true)
                }
                hack(pilot.system!!, 2, true)
                hack(oxygen.system!!, 2, true)
                hack(sensors.system!!, 1, true)
                hack(doors.system!!, 1, true)
                val before = rooms.map { it.hackSparks.time }
                state.update(container, CAPTURE_STEP)
                for ((k, r) in rooms.withIndex()) {
                    val s = r.hackSparks
                    if (s.running && s.time == 0f && before[k] > 0f) {
                        val c = restarts.getOrDefault(r.id, 0)
                        restarts[r.id] = c + 1
                        val f = forced[r.id]?.getOrNull(c) ?: continue
                        if (narrow(r)) s.maskX = f.first else s.rotation = f.first
                        s.mirror = f.second
                    }
                }
                frame(i)
            }
            for (r in rooms) clear(r.system!!)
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

    /** The crop: every room of the ship and 40 px around (x, y, w, h on the 1280 x 720 frame). */
    private fun region(main: MainGame, container: GameContainer, ship: xyz.znix.xftl.Ship): IntArray {
        val g = BrowserEngine.diagnosticGraphics()
        val draws = drawsOf(main, container, g)
        val room = ship.rooms.first { it.system != null }
        val b = base(g, draws, room) ?: error("fixture: room ${room.id}'s icon not drawn")
        val minX = ship.rooms.minOf { it.offsetX } + b.m02
        val minY = ship.rooms.minOf { it.offsetY } + b.m12
        val maxX = ship.rooms.maxOf { it.offsetX + it.pixelWidth } + b.m02
        val maxY = ship.rooms.maxOf { it.offsetY + it.pixelHeight } + b.m12
        val x = (minX.toInt() - 40).coerceAtLeast(0)
        val y = (minY.toInt() - 40).coerceAtLeast(0)
        return intArrayOf(x, y, (maxX.toInt() + 40).coerceAtMost(1280) - x, (maxY.toInt() + 40).coerceAtMost(720) - y)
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

    /** The images and rectangles [block] draws. */
    private fun logged(graphics: Graphics, block: () -> Unit): List<Pair<Image, FloatArray>> {
        val out = ArrayList<Pair<Image, FloatArray>>()
        graphics.diagnosticDrawSrcLog = { image, r -> out += image to r }
        try {
            graphics.pushTransform()
            try { block() } finally { graphics.popTransform() }
            xyz.znix.xftl.rendering.DrawQueue.drain()
        } finally {
            graphics.diagnosticDrawSrcLog = null
        }
        return out
    }

    private fun same(a: Image, b: Image) =
        a.texture === b.texture && a.textureOffsetX == b.textureOffsetX && a.textureOffsetY == b.textureOffsetY

    /** The transform [r]'s icon is drawn through in the frame's [draws] (ship space to the frame). */
    private fun base(graphics: Graphics, draws: List<Draw>, r: Room): Matrix3f? {
        val icon = logged(graphics) { r.renderSystemIcon(graphics) }
        val i = draws.indices.lastOrNull { k -> icon.any { same(it.first, draws[k].image) && it.second.contentEquals(draws[k].r) } }
        return i?.let { draws[it].t }
    }

    /** The draws of [r]'s floor sparks: any frame of them whose quad's middle is in the room or 36 px around it. */
    private fun stunDraws(state: InGameState, graphics: Graphics, draws: List<Draw>, r: Room): List<Int> {
        val spec = state.animations[RoomHackSparks.STUN]
        val frames = (0 until spec.length).map { spec.spriteAt(state, it) }
        val b = base(graphics, draws, r) ?: error("fixture: room ${r.id}'s icon not drawn")
        val x0 = b.m02 + r.offsetX; val y0 = b.m12 + r.offsetY
        return draws.indices.filter { i ->
            val d = draws[i]
            if (frames.none { same(d.image, it) }) return@filter false
            val q = d.r
            val cx = (q[0] + q[2]) / 2; val cy = (q[1] + q[3]) / 2
            val x = d.t.m00 * cx + d.t.m01 * cy + d.t.m02
            val y = d.t.m10 * cx + d.t.m11 * cy + d.t.m12
            x >= x0 - 36 && x <= x0 + r.pixelWidth + 36 && y >= y0 - 36 && y <= y0 + r.pixelHeight + 36
        }
    }

    /** The draws of any console's sparks. */
    private fun consoleDraws(state: InGameState, draws: List<Draw>): List<Int> {
        val spec = state.animations[RoomHackSparks.CONSOLE]
        val frames = (0 until spec.length).map { spec.spriteAt(state, it) }
        return draws.indices.filter { i -> frames.any { same(draws[i].image, it) } }
    }
}
