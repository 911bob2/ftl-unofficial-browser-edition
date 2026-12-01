package ftl.browser

import xyz.znix.xftl.Constants
import xyz.znix.xftl.Ship
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.HudLayout
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.shipgen.EnemyShipSpec
import xyz.znix.xftl.sys.GameContainer
import kotlin.math.roundToInt

/**
 * Where the enemy ship sits in the target box (player report r31, Multiverse's "Flagship Construction" low in the touch
 * box and cut off at its bottom), in every mode, on the touch layout (a 2000 x 900 phone's canvas and the 4:3 tablet's)
 * and the mouse layout (a 1280 x 720, a 2000 x 900 and a 1024 x 768 window), in Original, Wide and Custom:
 *
 * - the boss frame: CombatControl::AddEnemyShip (1.6.14 0x57ce70) uses it for a boss and for the blueprints named
 *   BOSS_SPECIAL (the Advanced Edition's "Flagship Construction") and BOSS_DEMO; Hyperspace adds its `<bossShip>` list
 *   (oracle r31s-f2 and r31s-f3: boss_visual true for both names). Before the fix both names had the normal box, where
 *   the layout's VERTICAL moves the ship (a big one pushed the ship down and out of the box).
 * - the mouse layout: the ship at the combat origin (747, 0) plus (328 - shipBox.w / 2, VERTICAL + 130), in the boss
 *   frame (269 - w / 2, 127), a Hyperspace boss (266 - w / 2, 7 + yOffset) (the oracle's targetPosition for BOSS_SPECIAL:
 *   (164, 127) with the vanilla data, (112, 127) with Multiverse's); the player's ship at x 150 beside a boss frame, 200
 *   otherwise (CommandGui::AddEnemyShip 0x5326b0), plus its layout's HORIZONTAL;
 * - the touch layout at full size: from (491, 0), (295 - w / 2, VERTICAL + 157), in the boss frame (240 - w / 2, 167),
 *   a Hyperspace boss lower by its yOffset less 120 (as on the desktop); at either focus the rooms stay in
 *   the box;
 * - Wide and Custom move the ship with the box (the same place in the box as in Original).
 *
 * Evidence probe `hsRuntimeProbe("ship-box <blueprint,...> [nopng] [event=NAME]")`: the same cases as JSON lines with the
 * target box, the rooms, the hull image and the shield ellipse on the screen and the frame as a PNG data URL.
 */
internal object GameplayParityTargetShipChecks {
    private class Shape(val name: String, val touch: Boolean, val w: Int, val h: Int)

    private val shapes = listOf(
        Shape("touch-phone", true, TouchMode.canvasWidthFor(2000, 900), TouchMode.HUD_H),
        Shape("touch-tablet", true, TouchMode.HUD_W, TouchMode.HUD_H),
        Shape("mouse-1280", false, 1280, 720),
        Shape("mouse-phone", false, 2000, 900),
        Shape("mouse-tablet", false, 1024, 768),
    )

    /** The blueprints the original puts in the boss frame by name (CombatControl::AddEnemyShip). */
    private val bossNames = setOf("BOSS_SPECIAL", "BOSS_DEMO")

    /** The oracle's targetPosition (from the combat origin) by blueprint and room graph width: r31s-f2 and r31s-f3. */
    private val oracle = mapOf("BOSS_SPECIAL/210" to (164 to 127), "BOSS_SPECIAL/315" to (112 to 127),
        "BOSS_DEMO/210" to (164 to 127), "BOSS_DEMO/315" to (112 to 127), "FLAGSHIP_CONSTRUCTION/315" to (109 to 127))

    /** The target box, the rooms, the hull image and the shield ellipse on the screen (x, y, w, h each). */
    class Placement(val boss: Boolean, val box: IntArray, val rooms: IntArray, val hull: IntArray, val shield: IntArray)

    private fun rect(x: Float, y: Float, w: Float, h: Float) = intArrayOf(Math.round(x), Math.round(y), Math.round(w), Math.round(h))

    private fun graphWidth(e: Ship) = (e.rooms.maxOf { it.x + it.width } - e.rooms.minOf { it.x }) * Constants.ROOM_SIZE

    fun placement(state: InGameState): Placement {
        val e = state.enemy ?: error("no enemy")
        val ui = state.enemyShipUI ?: error("no target box")
        val s = ui.boxScale
        val px = ui.shipPos.x.toFloat()
        val py = ui.shipPos.y.toFloat()
        val rs = Constants.ROOM_SIZE
        val x0 = e.offset.x + e.rooms.minOf { it.x }
        val y0 = e.offset.y + e.rooms.minOf { it.y }
        val x1 = e.offset.x + e.rooms.maxOf { it.x + it.width }
        val y1 = e.offset.y + e.rooms.maxOf { it.y + it.height }
        val rooms = rect(px + s * x0 * rs, py + s * y0 * rs, s * (x1 - x0) * rs, s * (y1 - y0) * rs)
        val hull = rect(px + s * e.hullOffset.x, py + s * e.hullOffset.y, s * e.hullWidth, s * e.hullHeight)
        val shield = rect(px + s * (e.shieldOrigin.x - e.shieldHalfSize.x), py + s * (e.shieldOrigin.y - e.shieldHalfSize.y),
            s * 2 * e.shieldHalfSize.x, s * 2 * e.shieldHalfSize.y)
        val boss = e.isUsingBossUI
        val hud = state.shipUI.touch
        val box = if (hud != null) {
            val r = hud.targetBox(boss)
            intArrayOf(TouchMode.hudX + HudLayout.dx(HudLayout.Group.ENEMY) + r[0], HudLayout.dy(HudLayout.Group.ENEMY) + r[1], r[2], r[3])
        } else HudLayout.placed(HudLayout.Group.ENEMY)
        return Placement(boss, box, rooms, hull, shield)
    }

    private fun frames(main: MainGame, container: GameContainer, graphics: Graphics, n: Int = 3) {
        repeat(n) { main.update(container, 0f); main.render(container, graphics) }
    }

    /** A hostile ship of [blueprint] (as the console's LOAD <blueprint> 0); false when the data has no such blueprint. */
    private fun spawn(state: InGameState, blueprint: String): Boolean {
        if (state.blueprintManager.getOrNull(blueprint) == null) return false
        state.clearLocation()
        state.commandGuiClearLocation()
        val elem = org.jdom2.Element("ship").setAttribute("name", "").setAttribute("auto_blueprint", blueprint)
        state.debugSpawnShip(EnemyShipSpec(elem, state.blueprintManager, state.eventManager), Difficulty.NORMAL, 0, 71)
        return true
    }

    private fun configure(shape: Shape) {
        TouchMode.enabled = shape.touch
        HudLayout.reset()
        BrowserEngine.diagnosticFrameW = 0
        if (shape.touch) {
            TouchMode.canvasW = shape.w
            // the frame as on Android (the canvas whole, W x 768), so the shot shows the right edge too
            BrowserEngine.diagnosticFrameW = shape.w
            BrowserEngine.diagnosticFrameH = shape.h
            BrowserCanvasShot.size(shape.w, shape.h)
        } else BrowserEngine.viewSize(shape.w, shape.h)
    }

    private fun layout(shape: Shape, mode: HudLayout.Mode) {
        HudLayout.configure(mode.key, if (mode == HudLayout.Mode.CUSTOM)
            HudLayout.serialize(BrowserHudLayoutDiagnostics.customPlacesFor(shape.touch, shape.w)) else "")
        if (!shape.touch) HudLayout.desktopFrame(shape.w, shape.h).let { BrowserCanvasShot.size(it[0], it[1]) }
    }

    private fun json(a: IntArray) = a.joinToString(",", "[", "]")

    /**
     * Runs [each] for every shape, mode, ship (blueprint) and (touch) focus with the frame drawn: one new game per shape,
     * the ships spawned in turn; restores the engine afterwards.
     */
    private fun cases(main: MainGame, container: GameContainer, graphics: Graphics, ships: List<String>,
                      each: (ship: String, shape: Shape, mode: HudLayout.Mode, large: Boolean, state: InGameState) -> Unit) {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val touchWas = TouchMode.enabled
        val canvasWas = TouchMode.canvasW
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        try {
            for (shape in shapes) {
                configure(shape)
                val state = BrowserGameplayParityDiagnostics.fresh(main, container)
                for (mode in HudLayout.Mode.entries) {
                    layout(shape, mode)
                    for (ship in ships) {
                        if (!spawn(state, ship)) continue
                        repeat(4) { state.updateGameState(0.05f) }
                        state.shipUI.diagnosticCloseWindow()
                        state.shipUI.updateButtons()
                        frames(main, container, graphics)
                        if (!state.isPaused) state.toggleQuickPause()
                        val hud = state.shipUI.touch
                        if (hud == null) {
                            frames(main, container, graphics, 2)
                            each(ship, shape, mode, true, state)
                        } else for (large in listOf(true, false)) {
                            hud.diagnosticFocus(!large)
                            frames(main, container, graphics, 2)
                            each(ship, shape, mode, large, state)
                        }
                    }
                }
            }
        } finally {
            BrowserEngine.diagnosticFrameW = 0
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

    private fun caseName(shape: Shape, mode: HudLayout.Mode, large: Boolean) =
        "${shape.name}-${mode.key}" + if (shape.touch) (if (large) "-large" else "-small") else ""

    /** The check (gameplay-parity): see the class comment. */
    fun run(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val failures = ArrayList<String>()
        val seen = LinkedHashMap<String, String>()
        val ships = listOf("BOSS_SPECIAL", "BOSS_DEMO", "MANTIS_FIGHTER", "FLAGSHIP_CONSTRUCTION", "MU_KYLE")
        cases(main, container, graphics, ships) { ship, shape, mode, large, state ->
            val e = state.enemy!!
            val ui = state.enemyShipUI!!
            val where = "$ship ${caseName(shape, mode, large)}"
            fun fail(t: String) { failures += "$where: $t" }
            val hs = e.hsBossShip?.takeIf { e.boss?.useBossShipUI != true }
            val wantBoss = ship in bossNames || hs != null
            if (e.isUsingBossUI != wantBoss) fail(if (wantBoss) "drawn in the normal box, not the boss frame" else "drawn in the boss frame")
            val w = graphWidth(e)
            val v = e.type.layoutShift.y
            val p = placement(state)
            val at: String
            if (shape.touch) {
                val ox = TouchMode.hudX + HudLayout.dx(HudLayout.Group.ENEMY)
                val oy = HudLayout.dy(HudLayout.Group.ENEMY)
                val got = intArrayOf(ui.shipPos.x - ox, ui.shipPos.y - oy)
                at = "${got[0]},${got[1]}"
                if (large) {
                    val want = when {
                        hs != null -> intArrayOf((491 + 240 - w / 2f).roundToInt(), 167 + hs.yOffset - 120)
                        wantBoss -> intArrayOf((491 + 240 - w / 2f).roundToInt(), 167)
                        else -> intArrayOf((491 + 295 - w / 2f).roundToInt(), v + 157)
                    }
                    if (!got.contentEquals(want)) fail("the ship at ${got[0]},${got[1]} from the HUD block, not ${want[0]},${want[1]}")
                }
                val b = p.box
                val r = p.rooms
                if (r[0] < b[0] || r[1] < b[1] || r[0] + r[2] > b[0] + b[2] || r[1] + r[3] > b[1] + b[3])
                    fail("the rooms ${json(r)} leave the target box ${json(b)}")
            } else {
                val ox = HudLayout.frameW - 1280 + HudLayout.dx(HudLayout.Group.ENEMY)
                val oy = HudLayout.dy(HudLayout.Group.ENEMY)
                val want = when {
                    hs != null -> intArrayOf(747 + 266 - w / 2, 7 + hs.yOffset)
                    wantBoss -> intArrayOf(747 + 269 - w / 2, 127)
                    else -> intArrayOf(747 + 328 - w / 2, v + 130)
                }
                oracle["$ship/$w"]?.let { (x, y) -> if (want[0] != 747 + x || want[1] != y) fail("the rule gives ${want[0] - 747},${want[1]}, the oracle $x,$y") }
                val got = intArrayOf(ui.shipPos.x - ox, ui.shipPos.y - oy)
                at = "${got[0] - 747},${got[1]}"
                if (!got.contentEquals(want)) fail("the ship at ${got[0] - 747},${got[1]} from the combat origin, not ${want[0] - 747},${want[1]}")
                if (mode == HudLayout.Mode.ORIGINAL) {
                    val px = state.playerShipOffsetPoint.x
                    val wantPx = (if (wantBoss) 150 else 200) + state.player.type.layoutShift.x
                    if (px != wantPx) fail("the player's ship at x $px, not $wantPx")
                }
            }
            if (mode == HudLayout.Mode.ORIGINAL && large && (shape.name == "touch-tablet" || shape.name == "mouse-1280"))
                seen[ship] = (seen[ship]?.let { "$it, " } ?: "") + (if (e.isUsingBossUI) "boss frame" else "normal box") + " " + shape.name + " $at"
        }
        if ("BOSS_SPECIAL" !in seen) failures += "no BOSS_SPECIAL blueprint in this data"
        check(failures.isEmpty()) {
            val kinds = LinkedHashMap<String, MutableList<String>>()
            for (f in failures) kinds.getOrPut(f.substringAfter(": ").replace(Regex("-?[0-9]+"), "#")) { ArrayList() } += f
            "${failures.size} broken: " + kinds.values.joinToString(" | ") { (if (it.size > 1) "${it.size}x " else "") + it[0] }
        }
        return "target ship ok: " + seen.entries.joinToString("; ") { "${it.key} ${it.value}" }
    }

    /** The evidence probe: one JSON line per case (see the class comment). */
    fun shots(main: MainGame, container: GameContainer, graphics: Graphics, args: List<String>): String {
        val ships = args.firstOrNull()?.takeIf { !it.startsWith("event=") && it != "nopng" }?.split(',')?.filter { it.isNotEmpty() }
            ?: listOf("BOSS_SPECIAL", "MANTIS_FIGHTER")
        val png = "nopng" !in args
        val rows = ArrayList<String>()
        // event=NAME: the event ships NAME's choices load (which definition of a name the data uses)
        for (a in args.filter { it.startsWith("event=") }) {
            val state = BrowserGameplayParityDiagnostics.fresh(main, container)
            val found = ArrayList<String>()
            fun walk(e: xyz.znix.xftl.sector.IEvent?, depth: Int) {
                if (e !is xyz.znix.xftl.sector.Event || depth > 8) return
                e.loadShipName?.let { found += it }
                for (c in e.choices) walk(c.event, depth + 1)
            }
            walk(state.eventManager.getOrNull(a.substringAfter('=')), 0)
            rows += "{\"event\":${BrowserDebug.quote(a.substringAfter('='))},\"ships\":${BrowserDebug.quote(found.joinToString(","))}}"
        }
        cases(main, container, graphics, ships) { ship, shape, mode, large, state ->
            val p = placement(state)
            val e = state.enemy!!
            main.render(container, graphics)
            xyz.znix.xftl.rendering.DrawQueue.drain()
            rows += "{\"ship\":${BrowserDebug.quote(ship)},\"blueprint\":${BrowserDebug.quote(e.type.name)},\"case\":${BrowserDebug.quote(caseName(shape, mode, large))}," +
                "\"boss\":${p.boss},\"frame\":[${HudLayout.frameW},${HudLayout.frameH}],\"vertical\":${e.type.layoutShift.y}," +
                "\"shipPos\":[${state.enemyShipUI!!.shipPos.x},${state.enemyShipUI!!.shipPos.y}],\"player\":[${state.playerShipOffsetPoint.x},${state.playerShipOffsetPoint.y}]," +
                "\"box\":${json(p.box)},\"rooms\":${json(p.rooms)},\"hull\":${json(p.hull)},\"shield\":${json(p.shield)}" +
                (if (png) ",\"png\":${BrowserDebug.quote(BrowserCanvasShot.png())}" else "") + "}"
        }
        return rows.joinToString("\n")
    }
}
