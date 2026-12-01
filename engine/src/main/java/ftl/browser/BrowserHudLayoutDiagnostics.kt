package ftl.browser

import xyz.znix.xftl.Constants
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.HudLayout
import xyz.znix.xftl.game.HudLayout.Group
import xyz.znix.xftl.game.HudLayout.Place
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.game.TouchRouter
import xyz.znix.xftl.Ship
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.sys.GameContainer

/**
 * Settings > Screen's layout (docs/HUD_LAYOUT.md), engine side: on the touch layout (Android's canvas: a tablet's 4:3,
 * 16:9, the Galaxy S23 Ultra's 19.3:9, a 20:9 phone and the widest canvas, 2.5:1) and on the mouse layout (the website's
 * frame for a window of 16:9, 19.3:9, 2.2:1, 21:9 and 4:3), in Original, Wide and Custom, a new run with an enemy:
 *
 * - Original keeps every group where it always was (no shift, the 1280 x 720 frame on the website);
 * - Wide and Custom keep every group on the frame, add no overlap between groups the 4:3 / 16:9 base does not have, and
 *   cover no more of the player's ship than the base does; the enemy's rooms stay in the target box;
 * - what takes the pointer is what is drawn: every system box, the top row's buttons, pause and options (touch: a tap
 *   on the drawn place opens or presses it; mouse: the drawn control has the hover), the crew boxes, an enemy room;
 *   and the same pointer at the group's place before its shift does not reach it (the check sees what it is for);
 * - the arranger: a drag snaps to an edge, Done keeps the place (and hands it to the host), Cancel drops it, and the
 *   places survive their text form.
 */
internal object BrowserHudLayoutDiagnostics {
    private class Size(val name: String, val touch: Boolean, val w: Int, val h: Int)

    private val touchSizes = listOf(
        Size("tablet 4:3", true, 1024, 768), Size("16:9", true, 1365, 768), Size("S23 Ultra 19.3:9", true, 1647, 768),
        Size("phone 20:9", true, 1707, 768), Size("widest 2.5:1", true, 1920, 768),
    )
    private val deskSizes = listOf(
        Size("16:9", false, 1920, 1080), Size("S23 Ultra 19.3:9", false, 3088, 1440), Size("2.2:1", false, 2376, 1080),
        Size("21:9", false, 2560, 1080), Size("4:3", false, 1600, 1200),
    )

    /**
     * A Custom arrangement that differs from Wide: the crew list in the left middle; touch: the status bar in the top
     * middle, mouse: the target box in the right middle and the status bar a little in from the corner.
     */
    /** The same test arrangement for another check (GameplayParityTargetShipChecks): a touch canvas [w] wide, or the mouse layout. */
    internal fun customPlacesFor(touch: Boolean, w: Int): Map<Group, Place> = customPlaces(Size("", touch, w, 0))

    private fun customPlaces(size: Size): Map<Group, Place> = if (size.touch) mapOf(
        // the status bar in the top middle; on the 4:3 tablet's canvas it stays in its corner: the bar with a mod's pieces
        // in its row (Multiverse's) reaches below the target box's top, so in the middle it would cover more of the box
        // (the arranger marks that; a player's choice, not this arrangement's)
        Group.STATUS to (if (size.w < TouchMode.HUD_W + 100) Place(0f, 0f, 0, 0) else Place(0.5f, 0f, 0, 0)), Group.CREW to Place(0f, 0.5f, 0, 0), Group.SYSTEMS to Place(0f, 1f, 0, 0),
        Group.ENEMY to Place(1f, 0f, 0, 72), Group.OPTIONS to Place(1f, 0f, 0, 0), Group.PAUSE to Place(1f, 1f, 0, 0),
    ) else mapOf(
        Group.STATUS to Place(0f, 0f, 16, 6), Group.CREW to Place(0f, 0.5f, 0, 0), Group.SYSTEMS to Place(0f, 1f, 0, 0),
        Group.ENEMY to Place(1f, 0.5f, 0, -20), Group.SUBSYSTEMS to Place(1f, 1f, 0, 0),
    )

    private var touchTime = 1_000_000L

    private fun area(a: IntArray, b: IntArray): Int {
        val w = minOf(a[0] + a[2], b[0] + b[2]) - maxOf(a[0], b[0])
        val h = minOf(a[1] + a[3], b[1] + b[3]) - maxOf(a[1], b[1])
        return if (w > 0 && h > 0) w * h else 0
    }

    private fun r(a: IntArray) = "${a[0]},${a[1]} ${a[2]}x${a[3]}"

    private fun rooms(ship: Ship, x: Int, y: Int, s: Float): IntArray {
        val rs = Constants.ROOM_SIZE
        val x0 = ship.rooms.minOf { it.x } + ship.offset.x
        val y0 = ship.rooms.minOf { it.y } + ship.offset.y
        val x1 = ship.rooms.maxOf { it.x + it.width } + ship.offset.x
        val y1 = ship.rooms.maxOf { it.y + it.height } + ship.offset.y
        return intArrayOf(x + (s * x0 * rs).toInt(), y + (s * y0 * rs).toInt(), (s * (x1 - x0) * rs).toInt(), (s * (y1 - y0) * rs).toInt())
    }

    /** One drawn frame and an update, [n] times: the HUD reports its groups, the layout moves them, buttons rebuild. */
    private fun frames(main: MainGame, container: GameContainer, n: Int = 3) {
        val g = BrowserEngine.diagnosticGraphics()
        repeat(n) { main.update(container, 0f); main.render(container, g) }
    }

    private fun tap(state: InGameState, x: Int, y: Int) {
        val hud = state.shipUI.touch ?: error("no touch HUD")
        val mouse = TouchRouter.Mouse { _, _, _, _ -> }
        touchTime += 100
        TouchRouter.route(hud, null, TouchRouter.DOWN, 0, x, y, touchTime, mouse)
        touchTime += 80
        TouchRouter.route(hud, null, TouchRouter.UP, 0, x, y, touchTime, mouse)
        var n = 0
        while (TouchRouter.afterStep() && n++ < 4) Unit
    }

    /** A fixed enemy: the first ship spec (by name) that builds a ship of four rooms or more, at a fixed seed. */
    fun spawnEnemy(state: InGameState): String {
        val specs = state.eventManager.getShips().filter { it.name.isNotEmpty() }.sortedBy { it.name }
        for ((i, spec) in specs.withIndex()) {
            state.debugSpawnShip(spec, Difficulty.NORMAL, 1, 4242 + i)
            val e = state.enemy ?: continue
            if (e.rooms.size >= 4 && !e.isUsingBossUI) return spec.name
        }
        error("no enemy ship built")
    }

    private fun start(main: MainGame, container: GameContainer): InGameState {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        spawnEnemy(state)
        state.shipUI.updateButtons()
        frames(main, container)
        // running, unless the arranger opened (it pauses the game itself)
        if (state.isPaused && !state.shipUI.isWindowOpen && !HudLayout.editor.isOpen) state.toggleQuickPause()
        return state
    }

    private class Layout(val groups: Map<Group, IntArray>, val player: IntArray, val enemyShip: IntArray?, val frameW: Int, val frameH: Int)

    private fun layout(state: InGameState): Layout {
        val p = state.playerShipOffsetPoint
        val e = state.enemy
        val ui = state.enemyShipUI
        return Layout(HudLayout.groups().associateWith { HudLayout.placed(it) },
            rooms(state.player, p.x, p.y, state.playerShipRenderScale),
            if (e != null && ui != null) rooms(e, ui.shipPos.x, ui.shipPos.y, ui.boxScale) else null,
            HudLayout.frameW, HudLayout.frameH)
    }

    private fun overlapPairs(l: Layout): Map<String, Int> {
        val out = HashMap<String, Int>()
        val list = l.groups.entries.toList()
        for (i in list.indices) for (j in i + 1 until list.size) {
            val a = area(list[i].value, list[j].value)
            if (a > 0) out[list[i].key.id + "/" + list[j].key.id] = a
        }
        return out
    }

    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val touchWas = TouchMode.enabled
        val canvasWas = TouchMode.canvasW
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        val failures = ArrayList<String>()
        val results = ArrayList<String>()
        BrowserHudLayoutElementDiagnostics.reset()
        try {
            for (touch in listOf(true, false)) {
                // the base: Original on the layout's own frame (the tablet canvas, the 1280 x 720 frame)
                val base = case(main, container, failures, if (touch) touchSizes[0] else Size("1280x720", false, 1280, 720), HudLayout.Mode.ORIGINAL, null)
                for (size in if (touch) touchSizes else deskSizes) for (mode in HudLayout.Mode.entries)
                    results += (if (touch) "touch " else "mouse ") + size.name + " " + mode.key + ": " + case(main, container, failures, size, mode, base)
            }
            results += arranger(main, container, failures)
            results += glyphs(main, container, failures)
        } finally {
            HudLayout.reset()
            TouchMode.enabled = touchWas
            TouchMode.canvasW = canvasWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserCanvasShot.size(shotWas[0], shotWas[1])
            BrowserEngine.resetInput()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) {
            // one line per kind of failure (numbers aside), with its count and first case
            val kinds = LinkedHashMap<String, MutableList<String>>()
            for (f in failures) kinds.getOrPut(f.substringAfter(": ").replace(Regex("-?[0-9]+"), "#")) { ArrayList() } += f
            "${failures.size} broken: " + kinds.values.joinToString(" | ") { (if (it.size > 1) "${it.size}x " else "") + it[0] }
        }
        return "PASS hud layout: " + results.joinToString("; ")
    }

    private fun configure(size: Size, mode: HudLayout.Mode) {
        TouchMode.enabled = size.touch
        if (size.touch) TouchMode.canvasW = size.w else BrowserEngine.viewSize(size.w, size.h)
        HudLayout.reset()
        HudLayout.configure(mode.key, if (mode == HudLayout.Mode.CUSTOM) HudLayout.serialize(customPlaces(size)) else "")
        // the mouse layout's frame is the canvas (web/game.mjs sizes it between frames; these run in one go)
        if (!size.touch) HudLayout.desktopFrame(size.w, size.h).let { BrowserCanvasShot.size(it[0], it[1]) }
    }

    /** One size in one mode; [base] null: this is the base, whose layout is returned through [baseLayout]. */
    private var baseLayout: Layout? = null

    private fun case(main: MainGame, container: GameContainer, failures: MutableList<String>, size: Size, mode: HudLayout.Mode, base: String?): String {
        configure(size, mode)
        val state = start(main, container)
        val what = (if (size.touch) "touch " else "mouse ") + size.name + " " + mode.key
        fun fail(t: String) { failures += "$what: $t" }
        val frameW = HudLayout.frameW
        val frameH = HudLayout.frameH
        val l = layout(state)
        if (base == null) {
            baseLayout = l
            return "base"
        }
        val b = baseLayout!!
        // the frame
        if (size.touch) {
            if (frameW != size.w || frameH != TouchMode.HUD_H) fail("the frame is ${frameW}x$frameH, not the canvas ${size.w}x768")
        } else {
            val want = HudLayout.desktopFrame(size.w, size.h)
            if (frameW != want[0] || frameH != want[1]) fail("the frame is ${frameW}x$frameH, not ${want[0]}x${want[1]}")
            if (mode == HudLayout.Mode.ORIGINAL && (frameW != 1280 || frameH != 720)) fail("Original's frame is ${frameW}x$frameH, not 1280x720")
        }
        // Original: nothing moves
        if (mode == HudLayout.Mode.ORIGINAL) {
            for (g in HudLayout.groups()) if (HudLayout.dx(g) != 0 || HudLayout.dy(g) != 0) fail("Original moves ${g.id} by ${HudLayout.dx(g)},${HudLayout.dy(g)}")
            if (HudLayout.shipShiftX(true) != 0 || HudLayout.shipShiftY() != 0) fail("Original moves the ship")
        } else {
            for ((g, rect) in l.groups) {
                // as far past an edge as the game itself draws it (the desktop target box's frame ends 2 px past 1280)
                val o = b.groups[g]
                val left = if (o == null) 0 else maxOf(0, -o[0])
                val top = if (o == null) 0 else maxOf(0, -o[1])
                val right = if (o == null) 0 else maxOf(0, o[0] + o[2] - b.frameW)
                val bottom = if (o == null) 0 else maxOf(0, o[1] + o[3] - b.frameH)
                if (rect[0] < -left || rect[1] < -top || rect[0] + rect[2] > frameW + right || rect[1] + rect[3] > frameH + bottom)
                    fail("${g.id} at ${r(rect)} leaves the ${frameW}x$frameH frame")
            }
            // no overlap the base does not have
            val baseOverlaps = overlapPairs(b)
            for ((pair, a) in overlapPairs(l)) if (a > (baseOverlaps[pair] ?: 0)) fail("$pair overlap $a px (base ${baseOverlaps[pair] ?: 0})")
            // the player's ship: no more covered than in the base
            for ((g, rect) in l.groups) {
                if (g == Group.ENEMY) continue
                val now = area(l.player, rect)
                val was = b.groups[g]?.let { area(b.player, it) } ?: 0
                if (now > was) fail("${g.id} at ${r(rect)} covers $now px of the player's rooms ${r(l.player)} (base $was)")
            }
            l.enemyShip?.let { es -> if (area(es, l.player) > 0) fail("the ships' rooms meet: ${r(l.player)} and ${r(es)}") }
            // the ships stay apart at least as far as in the base
            val gap = (l.enemyShip?.get(0) ?: 0) - (l.player[0] + l.player[2])
            val baseGap = (b.enemyShip?.get(0) ?: 0) - (b.player[0] + b.player[2])
            // (Custom: less only by as far as the player moved the target box towards the ship)
            val allowed = baseGap + if (mode == HudLayout.Mode.CUSTOM) minOf(0, HudLayout.dx(Group.ENEMY)) else 0
            if (l.enemyShip != null && gap < allowed) fail("the ships are $gap apart, base $baseGap")
        }
        l.enemyShip?.let { es ->
            val box = l.groups[Group.ENEMY]!!
            if (area(es, box) < es[2] * es[3] * 9 / 10) fail("the enemy's rooms ${r(es)} leave the target box ${r(box)}")
        }
        val hits = if (size.touch) touchHits(main, container, state, ::fail) else mouseHits(main, container, state, ::fail)
        // what Hyperspace and the mods add: in their groups' places (mouse: by their pixels; touch: the version label)
        val elements = try {
            if (size.touch) touchElements(::fail) else BrowserHudLayoutElementDiagnostics.check(main, container, state, ::fail)
        } catch (e: Throwable) {
            fail("elements: " + (e.message ?: e::class.simpleName)); ""
        }
        return "frame ${frameW}x$frameH, " + l.groups.entries.joinToString(" ") { "${it.key.id}@${it.value[0]},${it.value[1]}" } +
            ", ship ${l.player[0]},${l.player[1]}, enemy ${l.enemyShip?.let { "${it[0]},${it[1]}" }}, $hits" +
            (if (elements.isNotEmpty()) ", $elements" else "")
    }

    /**
     * The touch layout: Hyperspace's version label at the canvas's top right (inside the safe area) in Wide and Custom,
     * at 1280 in Original; every element the touch HUD carries for Hyperspace and the mods (TouchExtras) in its group's
     * place.
     */
    private fun touchElements(fail: (String) -> Unit): String {
        val out = ArrayList<String>()
        if (xyz.znix.xftl.hs.HS.active) {
            val right = xyz.znix.xftl.hs.render.HsOverlay.diagnosticRight
            val want = if (HudLayout.on) (HudLayout.frameW - HudLayout.safeRight).toFloat() else 1280f
            if (right != want) fail("the version label ends at x $right, not $want")
            out += "label to ${right.toInt()}"
        }
        var n = 0
        for (m in HudLayout.members) {
            val p = HudLayout.placedMember(m)
            val g = HudLayout.placed(m.group)
            if (p[0] < g[0] || p[1] < g[1] || p[0] + p[2] > g[0] + g[2] || p[1] + p[3] > g[1] + g[3])
                fail("the ${m.key} element ${r(p)} is outside its group ${m.group.id}'s place ${r(g)}")
            n++
        }
        if (n > 0) out += "$n added elements in their groups"
        return out.joinToString(", ")
    }

    private fun touchHits(main: MainGame, container: GameContainer, state: InGameState, fail: (String) -> Unit): String {
        val hud = state.shipUI.touch ?: run { fail("no touch HUD"); return "" }
        var n = 0
        var refused = 0
        for ((sys, p) in hud.diagnosticSystemPoints()) {
            tap(state, p.x, p.y)
            frames(main, container, 1)
            if (hud.diagnosticOpenSystem !== sys) fail("a tap on ${sys.codename}'s drawn box (${p.x},${p.y}) opens ${hud.diagnosticOpenSystem?.codename}")
            tap(state, p.x, p.y)
            frames(main, container, 1)
            if (hud.diagnosticOpenSystem != null) { tap(state, p.x, p.y); frames(main, container, 1) }
            // the place before the shift: not this box (when the group moved far enough)
            val dx = HudLayout.dx(Group.SYSTEMS)
            val dy = HudLayout.dy(Group.SYSTEMS)
            if (Math.abs(dx) > 70 || Math.abs(dy) > 70) {
                tap(state, p.x - dx, p.y - dy)
                frames(main, container, 1)
                if (hud.diagnosticOpenSystem === sys) fail("a tap where ${sys.codename}'s box was before the layout (${p.x - dx},${p.y - dy}) still opens it")
                else refused++
                if (hud.diagnosticOpenSystem != null) { tap(state, p.x - dx, p.y - dy); frames(main, container, 1) }
                state.shipUI.diagnosticCloseWindow()
            }
            n++
        }
        if (n == 0) fail("no system boxes")
        // the pause button: a tap pauses, a second resumes
        for ((name, rect) in hud.diagnosticButtons()) {
            if (name != "pause:pause") continue
            val was = state.isPaused
            tap(state, rect[0] + rect[2] / 2, rect[1] + rect[3] / 2)
            frames(main, container, 1)
            if (state.isPaused == was) fail("a tap on the drawn pause button ${r(rect)} does not pause")
            tap(state, rect[0] + rect[2] / 2, rect[1] + rect[3] / 2)
            frames(main, container, 1)
            n++
        }
        // the jump button opens the map, options the menu
        for ((name, rect) in hud.diagnosticButtons()) {
            if (name != "status:jump" && name != "options:options") continue
            tap(state, rect[0] + rect[2] / 2, rect[1] + rect[3] / 2)
            frames(main, container, 1)
            if (!state.shipUI.isWindowOpen) fail("a tap on the drawn $name ${r(rect)} opens nothing")
            state.shipUI.diagnosticCloseWindow()
            state.shipUI.diagnosticClosePause()
            frames(main, container, 1)
            n++
        }
        // the crew boxes: a tap selects that crew member
        val anchors = hud.anchors().filter { it.key.startsWith("crew:") }
        for (a in anchors) {
            val rect = a.touch()
            // the box itself, left of the power buttons' strip
            val x = (rect[0] + 30).toInt() + TouchMode.hudX
            val y = ((rect[1] + rect[3]) / 2).toInt()
            tap(state, x, y)
            frames(main, container, 1)
            if (state.shipUI.touchSelected.isEmpty()) fail("a tap on the drawn ${a.key} ($x,$y) selects nobody")
            state.shipUI.touchSelected.clear()
            n++
        }
        return "$n taps on the drawn places" + (if (refused > 0) ", $refused at the old places refused" else "")
    }

    private fun mouseHits(main: MainGame, container: GameContainer, state: InGameState, fail: (String) -> Unit): String {
        var n = 0
        var refused = 0
        fun mouse(x: Int, y: Int) {
            BrowserEngine.diagnosticMouse(x, y, 0, 0)
            frames(main, container, 2)
        }
        val controls = state.shipUI.diagnosticControls()
        for ((name, rect, _) in controls) {
            val x = rect[0] + rect[2] / 2
            val y = rect[1] + rect[3] / 2
            mouse(x, y)
            val now = state.shipUI.diagnosticControls().firstOrNull { it.first == name }
            if (now == null) { fail("$name went away"); continue }
            if (!now.third) fail("the mouse on the drawn $name ${r(now.second)} does not hover it")
            val group = Group.of(name.substringBefore(':')) ?: continue
            val dx = HudLayout.dx(group)
            val dy = HudLayout.dy(group)
            if (Math.abs(dx) > rect[2] || Math.abs(dy) > rect[3]) {
                mouse(x - dx, y - dy)
                if (state.shipUI.diagnosticControls().firstOrNull { it.first == name }?.third == true)
                    fail("the mouse where $name was before the layout (${x - dx},${y - dy}) still hovers it")
                else refused++
            }
            n++
        }
        if (controls.none { it.first.startsWith("systems:") }) fail("no system boxes")
        // an enemy room: the mouse on its drawn place hovers it
        val e = state.enemy
        val ui = state.enemyShipUI
        if (e != null && ui != null) {
            val room = e.rooms.first()
            val c = ui.shipRenderToScreen(((room.x + room.width / 2f + e.offset.x) * Constants.ROOM_SIZE).toInt(),
                ((room.y + room.height / 2f + e.offset.y) * Constants.ROOM_SIZE).toInt())
            // the mouse path's mapping (a room is hovered only while a weapon aims; the mapping is the same)
            val hovered = state.diagnosticEnemyRoomAt(c.x, c.y)
            if (hovered !== room) fail("the mouse on the enemy's drawn room ${room.id} (${c.x},${c.y}) maps to room ${hovered?.id}")
            n++
        }
        mouse(2, 2)
        return "$n controls hovered at the drawn places" + (if (refused > 0) ", $refused at the old places refused" else "")
    }

    /**
     * The arranger's words in each of the game's languages have their glyphs in the fonts it draws them with (62 for the
     * title and buttons, 12 for the group names), as the language's own fonts give them (Japanese bitmap
     * fonts, the Chinese TrueType font); a language whose fonts lack one shows the English words instead.
     */
    private fun glyphs(main: MainGame, container: GameContainer, failures: MutableList<String>): String {
        configure(touchSizes[0], HudLayout.Mode.CUSTOM)
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val was = xyz.znix.xftl.Languages.current
        val fallbacks = ArrayList<String>()
        try {
            for (lang in xyz.znix.xftl.game.HudLayoutText.ALL.keys) {
                xyz.znix.xftl.Languages.select(lang)
                val t = xyz.znix.xftl.game.HudLayoutText.forLanguage(lang)
                val missing = xyz.znix.xftl.game.HudArranger.missingGlyphs(state, t)
                if (missing.isNotEmpty()) {
                    fallbacks += "$lang lacks ${missing.take(12).joinToString("")}"
                    if (xyz.znix.xftl.game.HudArranger.words(state, lang) !== xyz.znix.xftl.game.HudLayoutText.forLanguage("en"))
                        failures += "arranger $lang: glyphs missing (${missing.joinToString("")}) and the English words not used"
                }
            }
        } finally {
            xyz.znix.xftl.Languages.select(was)
        }
        return "arranger words: " + (if (fallbacks.isEmpty()) "every language's glyphs present" else "English for " + fallbacks.joinToString(", "))
    }

    /** The arranger on the touch S23 Ultra canvas and on the mouse 21:9 frame: snap, Done, Cancel, the text form. */
    private fun arranger(main: MainGame, container: GameContainer, failures: MutableList<String>): String {
        val out = ArrayList<String>()
        for (size in listOf(touchSizes[2], deskSizes[3])) {
            val what = (if (size.touch) "touch " else "mouse ") + size.name + " arranger"
            configure(size, HudLayout.Mode.CUSTOM)
            var saved: String? = null
            HudLayout.onSaved = { saved = it }
            HudLayout.arrangeRequested = true
            val state = start(main, container)
            if (!HudLayout.editor.isOpen) { failures += "$what: Arrange does not open the arranger"; continue }
            if (!state.isPaused) failures += "$what: the game runs while arranging"
            // drag the crew list 200 right and to 7 below the screen's middle line: it snaps onto the line
            val crew = HudLayout.placed(Group.CREW)
            val gx = crew[0] + crew[2] / 2
            val gy = crew[1] + crew[3] / 2
            val dy = HudLayout.frameH / 2 + 7 - gy
            // touch: the fingers the touch HUD hands the arranger; mouse: the game's own mouse input (InGameState feeds it)
            fun pointer(kind: Int, x: Int, y: Int) {
                if (size.touch) xyz.znix.xftl.game.HudArranger.touch(kind, x, y)
                else BrowserEngine.diagnosticMouse(x, y, when (kind) { TouchRouter.DOWN -> 1; TouchRouter.UP -> 2; else -> 0 }, 0)
                frames(main, container, 1)
            }
            pointer(TouchRouter.MOVE, gx, gy)
            pointer(TouchRouter.DOWN, gx, gy)
            pointer(TouchRouter.MOVE, gx + 100, gy + dy / 2)
            pointer(TouchRouter.MOVE, gx + 200, gy + dy)
            // held 7 px past the middle line it snaps to a line within SNAP: the middle line or a nearer edge (shown as guides)
            val held = HudLayout.placed(Group.CREW)
            val guides = ArrayList(HudLayout.editor.guidesY)
            val heldLines = listOf(held[1], held[1] + held[3] / 2, held[1] + held[3])
            if (guides.isEmpty() || guides.none { it in heldLines }) failures += "$what: 7 px past the middle line the crew list (y ${held[1]}..${held[1] + held[3]}) shows no snap guide it sits on (guides $guides)"
            if (Math.abs(held[1] + held[3] / 2 - (gy + dy)) > HudLayout.SNAP) failures += "$what: the held crew list is ${held[1] + held[3] / 2 - (gy + dy)} px from the pointer's place"
            pointer(TouchRouter.UP, gx + 200, gy + dy)
            val moved = HudLayout.placed(Group.CREW)
            if (Math.abs(moved[0] - (crew[0] + 200)) > HudLayout.SNAP) failures += "$what: the crew list moved to x ${moved[0]}, not about ${crew[0] + 200}"
            if (moved[1] != held[1]) failures += "$what: let go, the crew list is at y ${moved[1]}, not where it was held (${held[1]})"
            // Done keeps it, and hands its text to the host
            val done = xyz.znix.xftl.game.HudArranger.button(2)
            pointer(TouchRouter.DOWN, done[0] + done[2] / 2, done[1] + done[3] / 2)
            pointer(TouchRouter.UP, done[0] + done[2] / 2, done[1] + done[3] / 2)
            if (HudLayout.editor.isOpen) failures += "$what: Done leaves the arranger open"
            val keptAt = HudLayout.placed(Group.CREW)
            if (keptAt[0] != moved[0] || keptAt[1] != moved[1]) failures += "$what: after Done the crew list is at ${r(keptAt)}, not ${r(moved)}"
            val text = saved
            if (text == null) failures += "$what: Done hands nothing to the host"
            else if (HudLayout.parse(text) != HudLayout.places) failures += "$what: the places do not survive their text form: $text"
            // Cancel drops a move
            HudLayout.arrangeRequested = true
            frames(main, container, 1)
            val before = HudLayout.placed(Group.STATUS)
            val st = HudLayout.placed(Group.STATUS)
            pointer(TouchRouter.DOWN, st[0] + 20, st[1] + 20)
            pointer(TouchRouter.MOVE, st[0] + 20 + 150, st[1] + 20 + 150)
            pointer(TouchRouter.UP, st[0] + 20 + 150, st[1] + 20 + 150)
            xyz.znix.xftl.game.HudArranger.cancel()
            frames(main, container, 1)
            val after = HudLayout.placed(Group.STATUS)
            if (after[0] != before[0] || after[1] != before[1]) failures += "$what: Cancel leaves the status bar moved to ${r(after)}"
            out += "$what: snapped to y $guides, kept, cancelled" + (if (text != null) " ($text)" else "")
            HudLayout.onSaved = null
        }
        return out.joinToString("; ")
    }
}

/**
 * Test-only: the flight HUD's layout as the last frame drew it (docs/HUD_LAYOUT.md), for tests/hud-layout.mjs. Frame
 * coordinates: the layout's mode, the frame, each group's drawn rectangle, the ships' room boxes and the controls the
 * mouse can take (their hit rectangles and whether they have the mouse now).
 */
internal object BrowserHudLayoutProbe {
    private fun rect(r: IntArray) = "[${r[0]},${r[1]},${r[2]},${r[3]}]"

    /** The rooms' box of [ship] drawn at [x], [y] (render scale [s]), frame coordinates. */
    private fun rooms(ship: Ship, x: Int, y: Int, s: Float): IntArray? {
        if (ship.rooms.isEmpty()) return null
        val r = Constants.ROOM_SIZE
        val x0 = ship.rooms.minOf { it.x } + ship.offset.x
        val y0 = ship.rooms.minOf { it.y } + ship.offset.y
        val x1 = ship.rooms.maxOf { it.x + it.width } + ship.offset.x
        val y1 = ship.rooms.maxOf { it.y + it.height } + ship.offset.y
        return intArrayOf(x + (s * x0 * r).toInt(), y + (s * y0 * r).toInt(), (s * (x1 - x0) * r).toInt(), (s * (y1 - y0) * r).toInt())
    }

    /** Lua [code] in the running session: what it printed (one line each), or "error: ...". */
    fun lua(code: String): String {
        if (!xyz.znix.xftl.hs.HS.luaActive) return "error: no Lua"
        val lines = ArrayList<String>()
        val was = xyz.znix.xftl.hs.lua.HsLua.sink
        xyz.znix.xftl.hs.lua.HsLua.sink = { k, t -> if (k == 1) lines += t.trimEnd(); was?.invoke(k, t) }
        // the test's own prints are read here, not left on the game's screen (PrintHelper)
        val print = xyz.znix.xftl.hs.lua.LuaPrint
        val queued = ArrayList(print.messages); val timer = print.timer
        try {
            xyz.znix.xftl.hs.lua.HsLua.runString("hud-layout-page", code)?.let { return "error: $it" }
        } finally {
            xyz.znix.xftl.hs.lua.HsLua.sink = was
            print.messages.clear(); print.messages.addAll(queued); print.timer = timer
        }
        return lines.joinToString("\n")
    }

    fun probe(state: InGameState?, mouseX: Int, mouseY: Int): String {
        val sb = StringBuilder("{")
        sb.append("\"mode\":\"").append(HudLayout.mode.key).append("\",\"touch\":").append(HudLayout.touch)
        sb.append(",\"frame\":[").append(HudLayout.frameW).append(',').append(HudLayout.frameH).append(']')
        sb.append(",\"editor\":").append(HudLayout.editor.isOpen)
        if (HudLayout.editor.isOpen) sb.append(",\"arranger\":[").append((0..2).joinToString(",") { rect(xyz.znix.xftl.game.HudArranger.button(it)) }).append(']')
        sb.append(",\"safe\":[").append(HudLayout.safeLeft).append(',').append(HudLayout.safeTop).append(',')
            .append(HudLayout.safeRight).append(',').append(HudLayout.safeBottom).append(']')
        sb.append(",\"groups\":{")
        sb.append(HudLayout.groups().joinToString(",") { "\"${it.id}\":${rect(HudLayout.placed(it))}" })
        sb.append("},\"natural\":{")
        sb.append(HudLayout.groups().joinToString(",") { "\"${it.id}\":${rect(HudLayout.natural(it))}" })
        sb.append("},\"shift\":{")
        sb.append(HudLayout.groups().joinToString(",") { "\"${it.id}\":[${HudLayout.dx(it)},${HudLayout.dy(it)}]" })
        sb.append("}")
        if (state != null) {
            val p = state.playerShipOffsetPoint
            rooms(state.player, p.x, p.y, state.playerShipRenderScale)?.let { sb.append(",\"player\":").append(rect(it)) }
            val enemy = state.enemy
            val ui = state.enemyShipUI
            if (enemy != null && ui != null) {
                val pos = ui.shipPos
                rooms(enemy, pos.x, pos.y, ui.boxScale)?.let { sb.append(",\"enemyShip\":").append(rect(it)) }
                // the first room's middle as drawn, and the enemy room the mouse path maps the pointer to now
                // (a room is hovered only while a weapon aims; the mapping is the same: InGameState.updateClickEvent)
                val room = enemy.rooms.firstOrNull()
                if (room != null) {
                    val c = ui.shipRenderToScreen(((room.x + room.width / 2f + enemy.offset.x) * Constants.ROOM_SIZE).toInt(),
                        ((room.y + room.height / 2f + enemy.offset.y) * Constants.ROOM_SIZE).toInt())
                    sb.append(",\"enemyRoom\":{\"id\":").append(room.id).append(",\"at\":[").append(c.x).append(',').append(c.y).append("]}")
                }
                sb.append(",\"enemyRoomAtMouse\":").append(state.diagnosticEnemyRoomAt(mouseX, mouseY)?.id ?: -1)
            }
            sb.append(",\"controls\":[")
            sb.append(state.shipUI.diagnosticControls().joinToString(",") { (name, r, hovered) ->
                "{\"name\":\"$name\",\"rect\":${rect(r)},\"hovered\":$hovered}"
            })
            sb.append("]")
            // what Hyperspace and the mods add (docs/HUD_LAYOUT.md "Mods"): the version label's right edge, each group's
            // offset from its place on the 1280 x 720 frame, the scripts' pieces and the elements each group carries
            if (xyz.znix.xftl.hs.HS.active) sb.append(",\"label\":").append(xyz.znix.xftl.hs.render.HsOverlay.diagnosticRight.toInt())
            sb.append(",\"offsets\":{").append(HudLayout.groups().joinToString(",") { g ->
                val p = HudLayout.placed(g); val e = HudLayout.baseExtent(g); "\"${g.id}\":[${p[0] - e[0]},${p[1] - e[1]}]" }).append('}')
            sb.append(",\"pieces\":[").append(xyz.znix.xftl.game.HudLuaMap.clusters.joinToString(",") { c ->
                val p = c.placed()
                "{\"stage\":${c.stage},\"group\":${c.group?.let { "\"${it.id}\"" } ?: "null"},\"rect\":[${p[0].toInt()},${p[1].toInt()},${(p[2] - p[0]).toInt()},${(p[3] - p[1]).toInt()}]}"
            }).append(']')
            sb.append(",\"members\":[").append(HudLayout.members.joinToString(",") { m ->
                "{\"key\":\"${m.key}\",\"group\":\"${m.group.id}\",\"grows\":${m.grows},\"rect\":${rect(HudLayout.placedMember(m))}}" }).append(']')
            sb.append(",\"hoveredRoom\":").append(state.diagnosticHoveredRoom()?.let { "\"" + (if (it.ship === state.player) "player:" else "enemy:") + it.id + "\"" } ?: "null")
        }
        return sb.append('}').toString()
    }
}
