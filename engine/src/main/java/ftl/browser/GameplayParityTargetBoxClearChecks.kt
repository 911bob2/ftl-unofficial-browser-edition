package ftl.browser

import org.jdom2.Element
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.HudLayout
import xyz.znix.xftl.game.HudLuaMap
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.lua.HsLua
import xyz.znix.xftl.hs.render.HsEventButtons
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.shipgen.EnemyShipSpec
import xyz.znix.xftl.sys.GameContainer
import kotlin.math.abs

/**
 * No other HUD element is drawn over the target box's labels and bars (r31: on a 2000 x 900 phone, Original layout,
 * Multiverse's speed control was drawn over the boss frame's HULL label and hull number). On the desktop the box is
 * clear: CommandGui::RenderStatic draws CombatControl's target window first, the crew, systems and ShipStatus after it,
 * and nothing of those reaches it (HS oracle r31s-f3, Multiverse's Flagship Construction at 1280 x 720: the speed
 * control at x 537..608 on the top bar, the boss frame from x 752).
 *
 * The box's labels and bars are its strip from the top edge down to the shield row's bottom (title, class and
 * relationship, the HULL label, the hull number and bar, the SHIELDS label and bubbles: HostileShipUI's
 * `diagnosticLabelStrip`). A pixel of it covered is one that changes when the HUD drawn after the box is left out
 * (`InGameState.diagnosticHideHudOverTarget`), the same in two renders of each state. Every case: the touch layout on a
 * 2000 x 900 phone's, an S23 Ultra's and a 4:3 tablet's canvas, the mouse layout in a 1280 x 720, a 2000 x 900, a
 * 21:9 and a 1024 x 768 window; Original, Wide and Custom (the hud-layout check's arrangement); a normal box
 * (MANTIS_FIGHTER), the boss frame of the Advanced Edition's Flagship Construction (BOSS_SPECIAL) and of Multiverse's
 * (FLAGSHIP_CONSTRUCTION, a Hyperspace bossShip) where the data has them; the touch box at both focus states. With
 * Multiverse its speed control in each of its three looks (core.lua's speedui_setting 1, 2 and 0). With Hyperspace a
 * made-up mod's event buttons as well, one in each of the status bar's places (`<location>` 0 to 4, and a
 * `<customLocation>` in the status corner).
 *
 * The rooms are reported, not checked (the pause banners are drawn over the box's lower part, as the touch game does).
 */
internal object GameplayParityTargetBoxClearChecks {
    private class Shape(val name: String, val touch: Boolean, val w: Int, val h: Int)

    private val shapes = listOf(
        Shape("touch-phone", true, TouchMode.canvasWidthFor(2000, 900), TouchMode.HUD_H),
        Shape("touch-s23u", true, TouchMode.canvasWidthFor(3088, 1440), TouchMode.HUD_H),
        Shape("touch-tablet", true, TouchMode.HUD_W, TouchMode.HUD_H),
        Shape("mouse-1280", false, 1280, 720),
        Shape("mouse-phone", false, 2000, 900),
        Shape("mouse-21x9", false, 2560, 1080),
        Shape("mouse-tablet", false, 1024, 768),
    )

    /** A normal box, then the boss frames (the game's Flagship Construction, Multiverse's). */
    private val ships = listOf("MANTIS_FIGHTER", "BOSS_SPECIAL", "FLAGSHIP_CONSTRUCTION")

    /** The made-up mod's buttons: name and the `<eventButton>`'s place (the top row's locations, a second row, a corner). */
    private val madeUp = listOf("BOX_CLEAR_LOC0" to "<location>0</location>", "BOX_CLEAR_LOC1" to "<location>1</location>",
        "BOX_CLEAR_LOC2" to "<location>2</location>", "BOX_CLEAR_LOC3" to "<location>3</location>",
        "BOX_CLEAR_LOC4" to "<location>4</location>", "BOX_CLEAR_CORNER" to "<customLocation x=\"420\" y=\"60\"/>")

    /** What one case found: the labels' covered pixels and the rooms' (left, top, right, bottom, count), the pieces over them. */
    class Found(val name: String, val strip: IntArray, val rooms: IntArray?, val covered: IntArray?, val roomsCovered: IntArray?, val over: List<String>)

    private fun frames(main: MainGame, container: GameContainer, graphics: Graphics, n: Int = 3) {
        repeat(n) {
            main.update(container, 0f)
            if (HS.luaActive) xyz.znix.xftl.hs.lua.LuaEvents.onTick()
            main.render(container, graphics)
            xyz.znix.xftl.rendering.DrawQueue.drain()
        }
    }

    private fun render(main: MainGame, container: GameContainer, graphics: Graphics) {
        main.render(container, graphics)
        xyz.znix.xftl.rendering.DrawQueue.drain()
    }

    private fun lua(code: String) {
        HsLua.runString("box-clear-test", code)?.let { error("Lua: $it") }
    }

    private val multiverse: Boolean
        get() = HS.luaActive && HsLua.runString("box-clear-test", "assert(mods and mods.multiverse)") == null

    /** A hostile ship of [blueprint] (as the console's LOAD <blueprint> 0); false when the data has no such blueprint. */
    private fun spawn(state: InGameState, blueprint: String): Boolean {
        if (state.blueprintManager.getOrNull(blueprint) == null) return false
        state.clearLocation()
        state.commandGuiClearLocation()
        val elem = Element("ship").setAttribute("name", "").setAttribute("auto_blueprint", blueprint)
        state.debugSpawnShip(EnemyShipSpec(elem, state.blueprintManager, state.eventManager), Difficulty.NORMAL, 0, 71)
        return true
    }

    private fun addMadeUp() {
        val nodes = madeUp.map { (name, place) ->
            BrowserXml.parse("<eventButton name=\"$name\"><event load=\"${name}_EVENT\"/><image>statusUI/top_ship</image>$place" +
                "<tooltip>Made-up mod button</tooltip><jumpClear>false</jumpClear></eventButton>").rootElement
        }
        for (n in nodes) HsEventButtons.parse(n) { e, _ -> e.getAttributeValue("load") ?: "" }
        HsEventButtons.apply(emptyList(), nodes)
    }

    private fun removeMadeUp() = HsEventButtons.apply(madeUp.map { it.first }, emptyList())

    private fun configure(shape: Shape) {
        TouchMode.enabled = shape.touch
        HudLayout.reset()
        // no pointer over the HUD (a tooltip would be drawn over the box only while the HUD is)
        BrowserEngine.resetInput()
        BrowserEngine.diagnosticFrameW = 0
        if (shape.touch) {
            TouchMode.canvasW = shape.w
            // the frame as on Android: the canvas whole, W x 768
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

    /**
     * The pixels of [rect] (x0, y0, x1, y1) that change when the HUD drawn after the box is left out: left, top, right,
     * bottom, count, or null. Each state is drawn twice before it is read (a script's drawing is placed by the last
     * frame's pieces), and read twice: only pixels the same in both reads of each state count. Null too when [rect] is off
     * the frame.
     */
    private fun covered(main: MainGame, container: GameContainer, graphics: Graphics, rect: IntArray): IntArray? {
        val fw = BrowserCanvasShot.width()
        val fh = BrowserCanvasShot.height()
        val x0 = rect[0].coerceIn(0, fw); val y0 = rect[1].coerceIn(0, fh)
        val x1 = rect[2].coerceIn(0, fw); val y1 = rect[3].coerceIn(0, fh)
        val w = x1 - x0; val h = y1 - y0
        if (w <= 0 || h <= 0) return null
        fun state(hide: Boolean): ByteArray {
            InGameState.diagnosticHideHudOverTarget = hide
            try {
                render(main, container, graphics); render(main, container, graphics)
            } finally {
                InGameState.diagnosticHideHudOverTarget = false
            }
            return BrowserPixels.read(x0, y0, w, h)
        }
        val shown = state(false)
        val hidden = state(true)
        val shown2 = state(false)
        val hidden2 = state(true)
        render(main, container, graphics); render(main, container, graphics)
        fun c(a: ByteArray, i: Int) = a[i].toInt() and 255
        fun d(a: ByteArray, b: ByteArray, i: Int) = abs(c(a, i) - c(b, i)) + abs(c(a, i + 1) - c(b, i + 1)) + abs(c(a, i + 2) - c(b, i + 2))
        var l = Int.MAX_VALUE; var t = Int.MAX_VALUE; var r = -1; var b = -1; var n = 0
        for (i in shown.indices step 4) {
            if (d(shown, hidden, i) <= 6 || d(shown, shown2, i) > 6 || d(hidden, hidden2, i) > 6) continue
            val p = i / 4
            val x = x0 + p % w; val y = y0 + p / w
            if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y; n++
        }
        return if (n == 0) null else intArrayOf(l, t, r, b, n)
    }

    private fun meets(a: FloatArray, b: IntArray) = a[0] <= b[2] && b[0] <= a[2] && a[1] <= b[3] && b[1] <= a[3]

    /** The status bar's pieces (touch: TouchExtras' placed pieces; mouse: the scripts' drawing) that reach [area]. */
    private fun piecesOver(state: InGameState, area: IntArray): List<String> {
        val out = ArrayList<String>()
        val hud = state.shipUI.touch
        if (hud != null) {
            for (p in hud.extras.all) {
                if (!p.placed || p.desk == null) continue
                val s = p.solidPlace()
                val r = floatArrayOf(s[0] + TouchMode.hudX, s[1], s[2] + TouchMode.hudX, s[3])
                if (meets(r, area)) out += "${p.key} (${p.zone}) ${r.joinToString(",") { it.toInt().toString() }}"
            }
        } else for (c in HudLuaMap.clusters) {
            val r = c.placed()
            if (meets(r, area)) out += "lua:${c.stage} ${r.joinToString(",") { it.toInt().toString() }}"
        }
        return out
    }

    private fun json(a: IntArray?) = a?.joinToString(",", "[", "]") ?: "null"

    /** The enemy's rooms on the screen (x0, y0, x1, y1). */
    private fun rooms(state: InGameState): IntArray {
        val p = GameplayParityTargetShipChecks.placement(state).rooms
        return intArrayOf(p[0], p[1], p[0] + p[2], p[1] + p[3])
    }

    /**
     * Runs [each] for every case of the class comment with the frame drawn; [shot] after each, for the probe. One new game
     * per shape; restores the engine afterwards.
     */
    private fun cases(main: MainGame, container: GameContainer, graphics: Graphics, each: (String, InGameState) -> Unit) {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val touchWas = TouchMode.enabled
        val canvasWas = TouchMode.canvasW
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        val mv = multiverse
        try {
            for (shape in shapes) {
                configure(shape)
                val state = BrowserGameplayParityDiagnostics.fresh(main, container)
                for (extra in if (HS.active) listOf(false, true) else listOf(false)) {
                    if (extra) addMadeUp()
                    for (mode in HudLayout.Mode.entries) {
                        layout(shape, mode)
                        for (ship in ships) {
                            // the made-up buttons with a normal box and the game's boss frame
                            if (extra && ship == "FLAGSHIP_CONSTRUCTION") continue
                            if (!spawn(state, ship)) continue
                            repeat(4) { state.updateGameState(0.05f) }
                            state.shipUI.diagnosticCloseWindow()
                            state.shipUI.updateButtons()
                            frames(main, container, graphics)
                            if (!state.isPaused) state.toggleQuickPause()
                            val hud = state.shipUI.touch
                            val focus = if (hud == null) listOf(true) else if (extra) listOf(true) else listOf(true, false)
                            for (large in focus) {
                                hud?.diagnosticFocus(!large)
                                // Multiverse's speed control in its three looks, at Original's place with the boss frame
                                val looks = if (mv && !extra && mode == HudLayout.Mode.ORIGINAL && large && ship != "MANTIS_FIGHTER") listOf(1, 2, 0) else listOf(-1)
                                for (look in looks) {
                                    if (look >= 0) lua("Hyperspace.metaVariables.speedui_setting = $look")
                                    try {
                                        frames(main, container, graphics, 3)
                                        val name = "$ship ${shape.name}-${mode.key}" + (if (hud != null) (if (large) "-large" else "-small") else "") +
                                            (if (look >= 0) " speedui $look" else "") + (if (extra) " +mod buttons" else "")
                                        each(name, state)
                                    } finally {
                                        if (look >= 0) lua("Hyperspace.metaVariables.speedui_setting = 1")
                                    }
                                }
                            }
                        }
                    }
                    if (extra) removeMadeUp()
                }
            }
        } finally {
            if (HS.active) removeMadeUp()
            InGameState.diagnosticHideHudOverTarget = false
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

    private fun find(main: MainGame, container: GameContainer, graphics: Graphics, name: String, state: InGameState): Found {
        val ui = state.enemyShipUI ?: error("$name: no target box")
        val strip = ui.diagnosticLabelStrip ?: error("$name: the box's labels were not drawn")
        val covered = covered(main, container, graphics, strip)
        val rooms = rooms(state)
        val roomsCovered = covered(main, container, graphics, rooms)
        val over = ArrayList<String>()
        covered?.let { over += piecesOver(state, it) }
        return Found(name, strip, rooms, covered, roomsCovered, over)
    }

    /** The check (gameplay-parity): see the class comment. */
    fun run(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val failures = ArrayList<String>()
        val roomNotes = LinkedHashMap<String, Int>()
        var n = 0
        cases(main, container, graphics) { name, state ->
            n++
            val f = find(main, container, graphics, name, state)
            f.covered?.let { c ->
                failures += "$name: ${c[4]} px of the box's labels and bars (${json(f.strip)}) covered at ${c[0]}..${c[2]} x ${c[1]}..${c[3]}" +
                    (if (f.over.isNotEmpty()) " by " + f.over.joinToString("; ")
                    else if (name.contains(" touch-")) " (the touch HUD's own)" else " (a HUD button drawn after the box)")
            }
            f.roomsCovered?.let { c ->
                val kind = "rooms covered at y ${c[1]}..${c[3]}"
                roomNotes[kind.replace(Regex("[0-9]+"), "#")] = (roomNotes[kind.replace(Regex("[0-9]+"), "#")] ?: 0) + 1
            }
        }
        check(failures.isEmpty()) {
            val kinds = LinkedHashMap<String, MutableList<String>>()
            for (f in failures) kinds.getOrPut(f.substringAfter(": ").replace(Regex("-?[0-9]+"), "#").substringBefore(" by ")) { ArrayList() } += f
            "${failures.size} of $n cases: " + kinds.values.joinToString(" | ") { (if (it.size > 1) "${it.size}x " else "") + it[0] }
        }
        return "target box clear: $n cases" + (if (roomNotes.isEmpty()) "" else "; " + roomNotes.entries.joinToString { "${it.value}x ${it.key}" })
    }

    /**
     * Evidence probe (`hsRuntimeProbe("box-clear [nopng]")`): one JSON line per case with the label strip, the rooms,
     * what covers them and the frame as a PNG data URL.
     */
    fun shots(main: MainGame, container: GameContainer, graphics: Graphics, args: List<String>): String {
        val png = "nopng" !in args
        val rows = ArrayList<String>()
        cases(main, container, graphics) { name, state ->
            val f = find(main, container, graphics, name, state)
            render(main, container, graphics)
            val hudX = if (TouchMode.enabled) TouchMode.hudX else 0
            rows += "{\"name\":${BrowserDebug.quote(name)},\"frame\":[${BrowserCanvasShot.width()},${BrowserCanvasShot.height()}],\"hudX\":$hudX," +
                "\"boss\":${state.enemy!!.isUsingBossUI},\"strip\":${json(f.strip)},\"rooms\":${json(f.rooms)}," +
                "\"covered\":${json(f.covered)},\"roomsCovered\":${json(f.roomsCovered)}," +
                "\"over\":[${f.over.joinToString(",") { BrowserDebug.quote(it) }}]" +
                (if (png) ",\"png\":${BrowserDebug.quote(BrowserCanvasShot.png())}" else "") + "}"
        }
        return rows.joinToString("\n")
    }
}
