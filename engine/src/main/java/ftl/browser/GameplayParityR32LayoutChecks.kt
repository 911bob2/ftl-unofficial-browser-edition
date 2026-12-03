package ftl.browser

import xyz.znix.xftl.environment.SunEnvironment
import xyz.znix.xftl.game.FlagshipBoss
import xyz.znix.xftl.game.HudLayout
import xyz.znix.xftl.game.HudLayout.Group
import xyz.znix.xftl.game.HudLayout.Place
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.PlayerShipUI
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.game.TouchRouter
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.sector.Beacon
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.Artillery
import kotlin.math.abs

/**
 * Round 32's hazard HUD and artillery box in Settings > Screen's Wide and Custom (docs/HUD_LAYOUT.md), where the game
 * has no original: SpaceStatus keeps its relation to the status bar wherever the bar stands.
 *
 * - The player's report came from a 2000 x 900 phone in Wide (its camera cutout keeps the left groups 82 canvas units
 *   in). There the hazard countdown stood where the 1024 x 768 block has it, 259 units right of the status bar it belongs
 *   under; it now stays centred 243 right of the bar's left edge, its top 124 down.
 * - Custom: the hazard row (icons and DANGER!) stands in the status bar's strip, in the middle of the free stretch
 *   beside the top row: up to the options button or another group in that strip, else the screen's safe edge; on the
 *   bar's left when the right stretch is too narrow for the icons and the left one wider. It stood at the top of the
 *   screen whatever the bar's height, and with the options button left of the row (or below it) on the status bar itself.
 *   The countdown and the flagship's power surge message stand under the bar, or over it when the screen has no room
 *   under it (a bar at the bottom put them off the screen). A finger held on an icon finds it where it is drawn, its
 *   tooltip under the row and on the screen. The website's countdown moves with the status bar like the rest of
 *   SpaceStatus (it stayed at 825, 30 of the frame).
 * - The systems group's place now takes in a box's cooldown bar (it ended 4 units short of the last box's). Unchanged
 *   and covered: the flare's flash is centred on the Wide frame; the website's storm row moves with the bar; the
 *   artillery's charge bar (touch and mouse) is drawn with its box when the systems bar is moved, where Original has it
 *   beside the box, and a finger on the moved touch box opens the artillery.
 */
internal object GameplayParityR32LayoutChecks {
    /** The player's phone: 2000 x 900 gives a 1707 x 768 canvas, the camera cutout's safe inset 82 units on the left. */
    private val PHONE_W = TouchMode.canvasWidthFor(2000, 900)
    private const val CUTOUT = 82

    /** The 21:9 website window (a 1707 x 720 frame in Wide and Custom). */
    private val WIDE_VIEW = intArrayOf(2560, 1080)

    private class Arrangement(val name: String, val touchW: Int, val mode: HudLayout.Mode, val places: Map<Group, Place> = emptyMap(),
                              val safeLeft: Int = 0)

    private val wide = Arrangement("2000x900 wide", PHONE_W, HudLayout.Mode.WIDE, safeLeft = CUTOUT)
    private val lowered = Arrangement("2000x900 status centred lower", PHONE_W, HudLayout.Mode.CUSTOM,
        mapOf(Group.STATUS to Place(0.5f, 0.5f, 0, 0)), CUTOUT)
    private val optionsLeft = Arrangement("2000x900 options left of the top row", PHONE_W, HudLayout.Mode.CUSTOM,
        mapOf(Group.OPTIONS to Place(0f, 0f, 0, 0), Group.STATUS to Place(0f, 0f, 64, 0)), CUTOUT)
    private val bottom = Arrangement("2000x900 status at the bottom", PHONE_W, HudLayout.Mode.CUSTOM,
        mapOf(Group.STATUS to Place(0.5f, 1f, 0, 0), Group.SYSTEMS to Place(0f, 0f, 0, 0), Group.CREW to Place(0f, 1f, 0, 0)), CUTOUT)
    private val rightEdge = Arrangement("2000x900 status at the right edge", PHONE_W, HudLayout.Mode.CUSTOM,
        mapOf(Group.STATUS to Place(1f, 0f, 0, 0), Group.OPTIONS to Place(0.5f, 1f, 0, 0)), CUTOUT)
    private val tablet = Arrangement("4x3 options left of the top row", TouchMode.HUD_W, HudLayout.Mode.CUSTOM,
        mapOf(Group.OPTIONS to Place(0f, 0f, 0, 0), Group.STATUS to Place(0f, 0f, 60, 0)))
    private val systemsMoved = Arrangement("2000x900 systems bottom middle", PHONE_W, HudLayout.Mode.CUSTOM,
        mapOf(Group.SYSTEMS to Place(0.5f, 1f, 0, 0)), CUTOUT)
    private val phoneOriginal = Arrangement("2000x900 original", PHONE_W, HudLayout.Mode.ORIGINAL, safeLeft = CUTOUT)
    private val mouseOriginal = Arrangement("mouse 21x9 original", 0, HudLayout.Mode.ORIGINAL)
    private val mouseLowered = Arrangement("mouse 21x9 status centred", 0, HudLayout.Mode.CUSTOM, mapOf(Group.STATUS to Place(0.5f, 0.5f, 0, 0)))
    private val mouseWide = Arrangement("mouse 21x9 wide", 0, HudLayout.Mode.WIDE)
    private val mouseSystems = Arrangement("mouse 21x9 systems bottom middle", 0, HudLayout.Mode.CUSTOM, mapOf(Group.SYSTEMS to Place(0.5f, 1f, 0, 0)))

    /** The cases, each adding its line or its failure (GameplayParityR32HazChecks.run). */
    fun cases(main: MainGame, container: GameContainer, graphics: Graphics, case: (String, () -> String) -> Unit) {
        for (a in listOf(wide, lowered, optionsLeft, bottom, rightEdge, tablet))
            case("${a.name} storm row") { row(main, container, graphics, a) }
        for (a in listOf(wide, lowered, optionsLeft, rightEdge, tablet))
            case("${a.name} tooltips") { tips(main, container, graphics, a) }
        for (a in listOf(wide, lowered, bottom, tablet))
            case("${a.name} flare countdown") { countdown(main, container, graphics, a) }
        for (a in listOf(wide, bottom))
            case("${a.name} surge") { surge(main, container, graphics, a) }
        case("${mouseLowered.name} countdown and row") { mouseStatus(main, container, graphics, mouseLowered) }
        for (a in listOf(wide, mouseWide))
            case("${a.name} flash") { flash(main, container, graphics, a) }
        for (a in listOf(systemsMoved, mouseSystems))
            case("${a.name} artillery") { artillery(main, container, graphics, a) }
    }

    /**
     * Frames of the arrangements for the report (hsRuntimeProbe "r32-wide"): an ion storm (nebula and storm), a flare 3 s
     * away, and in the player's Wide and at the bottom the stage-2 flagship's surge; name and PNG per row.
     */
    fun shots(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val rows = ArrayList<String>()
        val touchWas = TouchMode.enabled
        val canvasWas = TouchMode.canvasW
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        fun shot(name: String) {
            main.render(container, graphics)
            xyz.znix.xftl.rendering.DrawQueue.drain()
            rows += "{\"name\":${BrowserDebug.quote(name)},\"png\":${BrowserDebug.quote(BrowserCanvasShot.png())}}"
        }
        try {
            for (a in listOf(wide, lowered, optionsLeft, bottom, rightEdge, tablet, mouseLowered, mouseWide)) {
                val state = arranged(main, container, graphics, a)
                environment(state, Beacon.EnvironmentType.ION_STORM)
                frames(main, container, graphics)
                shot("${a.name} storm")
                environment(state, Beacon.EnvironmentType.SUN)
                frames(main, container, graphics)
                (state.currentBeacon.getEnvironment(state) as SunEnvironment).diagnosticFlareIn(3f)
                shot("${a.name} flare")
                if (a === wide || a === bottom) {
                    val sector = state.gameMap.generateSector(state.gameMap.sectors[7].first(), state)
                    val boss = sector.bosses.filterIsInstance<FlagshipBoss>().first()
                    boss.stage = 2
                    state.currentBeacon = boss.beacon!!
                    if (state.enemy == null) state.browserSpawnBossHere()
                    state.shipUI.diagnosticDialogue?.selectOption(0)
                    state.shipUI.diagnosticCloseWindow()
                    if (!state.isPaused) state.toggleQuickPause()
                    frames(main, container, graphics)
                    boss.diagnosticSurgeIn(3f)
                    shot("${a.name} surge")
                    boss.diagnosticSurgeIn(30f)
                }
            }
        } finally {
            restore(main)
            TouchMode.enabled = touchWas
            TouchMode.canvasW = canvasWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserCanvasShot.size(shotWas[0], shotWas[1])
            BrowserEngine.resetInput()
        }
        return rows.joinToString("\n")
    }

    private var popupsWere: Boolean? = null

    /** Restores what [arranged] changes. */
    fun restore(main: MainGame) {
        popupsWere?.let { main.profile.achievementPopups = it }
        popupsWere = null
        BrowserEngine.diagnosticFrameW = 0
        BrowserEngine.diagnosticFrameH = 0
        HudLayout.reset()
    }

    private fun frames(main: MainGame, container: GameContainer, graphics: Graphics, n: Int = 3) {
        repeat(n) { main.update(container, 0f); main.render(container, graphics) }
    }

    /** A new game in [a] (the touch canvas whole, or the 21:9 website frame), at the start beacon, [ship] the player's. */
    private fun arranged(main: MainGame, container: GameContainer, graphics: Graphics, a: Arrangement, ship: String = "PLAYER_SHIP_HARD"): InGameState {
        TouchMode.enabled = a.touchW > 0
        HudLayout.reset()
        BrowserEngine.diagnosticFrameW = 0
        BrowserEngine.diagnosticFrameH = 0
        if (a.touchW > 0) {
            TouchMode.canvasW = a.touchW
            BrowserEngine.diagnosticFrameW = a.touchW
            BrowserEngine.diagnosticFrameH = TouchMode.HUD_H
            BrowserCanvasShot.size(a.touchW, TouchMode.HUD_H)
        } else BrowserEngine.viewSize(WIDE_VIEW[0], WIDE_VIEW[1])
        HudLayout.configure(a.mode.key, HudLayout.serialize(a.places))
        HudLayout.safeLeft = a.safeLeft
        if (a.touchW == 0) HudLayout.desktopFrame(WIDE_VIEW[0], WIDE_VIEW[1]).let { BrowserCanvasShot.size(it[0], it[1]) }
        // no achievement box over the HUD (one stays up while no time passes)
        if (popupsWere == null) popupsWere = main.profile.achievementPopups
        main.profile.achievementPopups = false
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, ship)
        main.profile.clearNotifications()
        repeat(3) { main.progressNotifications.update(10f) }
        state.shipUI.diagnosticCloseWindow()
        if (!state.isPaused) state.toggleQuickPause()
        frames(main, container, graphics)
        if (a.touchW > 0) check(state.shipUI.touch != null) { "no touch HUD" }
        check(HudLayout.mode == a.mode) { "the layout is ${HudLayout.mode}" }
        return state
    }

    private fun environment(state: InGameState, type: Beacon.EnvironmentType) {
        val beacon = state.currentBeacon
        beacon.debugSetEnvironment(type.create(state, beacon))
    }

    /**
     * The bounds (left, top, right, bottom) of what [on] draws over [off] on the whole frame, counting only the pixels it
     * changes in both pairs of renders ([off2], [on2] the second: a storm's lightning and flashing warnings change between
     * renders), or null.
     */
    private fun added(off: ByteArray, on: ByteArray, off2: ByteArray, on2: ByteArray, w: Int): IntArray? {
        var l = Int.MAX_VALUE; var t = Int.MAX_VALUE; var r = -1; var b = -1
        fun d(a: ByteArray, c: ByteArray, i: Int) =
            abs((a[i].toInt() and 255) - (c[i].toInt() and 255)) + abs((a[i + 1].toInt() and 255) - (c[i + 1].toInt() and 255)) + abs((a[i + 2].toInt() and 255) - (c[i + 2].toInt() and 255))
        for (i in on.indices step 4) {
            if (d(off, on, i) <= 6 || d(off2, on2, i) <= 6) continue
            val p = i / 4
            val x = p % w; val y = p / w
            l = minOf(l, x); t = minOf(t, y); r = maxOf(r, x); b = maxOf(b, y)
        }
        return if (r < 0) null else intArrayOf(l, t, r, b)
    }

    /**
     * Frames without [set] (false) and with it, twice, and what it adds: the frame's pixels four times. Each frame is an
     * update (no time passing) and a render, as the game's loop has them: the pieces a mod adds to a group are reported
     * in the update, and a render alone would size the group without them.
     */
    private fun what(main: MainGame, container: GameContainer, graphics: Graphics, set: (Boolean) -> Unit): IntArray? {
        val w = HudLayout.frameW
        val h = HudLayout.frameH
        fun frame(on: Boolean): ByteArray {
            set(on); main.update(container, 0f); main.render(container, graphics)
            return BrowserPixels.read(0, 0, w, h)
        }
        val off = frame(false)
        val on = frame(true)
        val off2 = frame(false)
        val on2 = frame(true)
        set(false)
        return added(off, on, off2, on2, w)
    }

    private fun box(b: IntArray) = "x ${b[0]}..${b[2]} y ${b[1]}..${b[3]}"

    private fun onFrame(what: String, b: IntArray) =
        check(b[0] >= 0 && b[1] >= 0 && b[2] < HudLayout.frameW && b[3] < HudLayout.frameH) { "$what (${box(b)}) leaves the ${HudLayout.frameW}x${HudLayout.frameH} frame" }

    // ---- the touch hazard row ---------------------------------------------------------------------------------------
    /** Frame rectangles (x0, y0, x1, y1) of the options button and every other group but the status bar. */
    private fun obstacles(state: InGameState): List<IntArray> {
        val hud = state.shipUI.touch!!
        val out = ArrayList<IntArray>()
        hud.diagnosticButtons().firstOrNull { it.first == "options:options" }?.second?.let { out += intArrayOf(it[0], it[1], it[0] + it[2], it[1] + it[3]) }
        for (g in HudLayout.groups()) if (g != Group.STATUS && g != Group.OPTIONS) {
            val r = HudLayout.placed(g)
            out += intArrayOf(r[0], r[1], r[0] + r[2], r[1] + r[3])
        }
        return out
    }

    /**
     * Where the row's middle belongs (frame x) and its top: the middle of the free stretch of the status bar's strip
     * right of the top row (to the first obstacle there or the safe edge), or of the one left of the bar when the right
     * is narrower than the icons ([need]) and the left wider; the top the bar's, kept on the screen with the row's 100.
     */
    private fun rowSpot(state: InGameState, need: Int): IntArray {
        val hud = state.shipUI.touch!!
        val status = HudLayout.placed(Group.STATUS)
        val top = status[1]
        val rowEnd = hud.diagnosticTopRowEnd
        val inStrip = obstacles(state).filter { it[3] > top && it[1] < top + 64 }
        val end = (inStrip.filter { it[0] >= rowEnd }.minOfOrNull { it[0] } ?: Int.MAX_VALUE).coerceAtMost(HudLayout.frameW - HudLayout.safeRight)
        val start = (inStrip.filter { it[2] <= status[0] }.maxOfOrNull { it[2] } ?: Int.MIN_VALUE).coerceAtLeast(HudLayout.safeLeft)
        val x = if (end - rowEnd >= need || end - rowEnd >= status[0] - start) (rowEnd + end) / 2 else (start + status[0]) / 2
        return intArrayOf(x, top.coerceIn(0, TouchMode.HUD_H - 100))
    }

    /** An ion storm's row (nebula and storm icons, DANGER!) in [a]: centred on its spot, on the frame, its top the bar's. */
    private fun row(main: MainGame, container: GameContainer, graphics: Graphics, a: Arrangement): String {
        val state = arranged(main, container, graphics, a)
        environment(state, Beacon.EnvironmentType.ION_STORM)
        frames(main, container, graphics)
        val spot = rowSpot(state, 144)
        val b = what(main, container, graphics) { state.shipUI.diagnosticNoHazardRow = !it } ?: error("no hazard row drawn")
        state.shipUI.diagnosticNoHazardRow = false
        val middle = (b[0] + b[2]) / 2f
        check(abs(middle - spot[0]) <= 3f) { "the row spans ${box(b)} (middle $middle), its spot is x ${spot[0]} (the free stretch beside the top row)" }
        check(b[1] in spot[1] - 2..spot[1] + 8) { "the row spans ${box(b)}, its top belongs at y ${spot[1]} (the status bar's strip)" }
        check(b[3] < spot[1] + 100) { "the row spans ${box(b)}, more than 100 rows from its top ${spot[1]}" }
        onFrame("the row", b)
        val status = HudLayout.placed(Group.STATUS)
        check(b[0] >= status[0] + status[2] || b[2] < status[0] || b[1] >= status[1] + status[3] || b[3] < status[1]) {
            "the row (${box(b)}) lies on the status bar ${status.toList()}"
        }
        return "${a.name}: row ${box(b)} on ${spot.toList()}"
    }

    /** A finger held on each storm icon where it is drawn: its tooltip, hanging under the row, on the screen. */
    private fun tips(main: MainGame, container: GameContainer, graphics: Graphics, a: Arrangement): String {
        val state = arranged(main, container, graphics, a)
        environment(state, Beacon.EnvironmentType.ION_STORM)
        frames(main, container, graphics)
        val hud = state.shipUI.touch!!
        val spot = rowSpot(state, 144)
        val mouse = TouchRouter.Mouse { _, _, _, _ -> }
        var time = 5_000_000L
        val out = ArrayList<String>()
        for ((i, key) in listOf("nebula", "storm").withIndex()) {
            val x = spot[0] - 36 + 72 * i
            val y = spot[1] + 30
            TouchRouter.route(hud, null, TouchRouter.DOWN, 0, x, y, time, mouse)
            time += 100
            TouchRouter.route(hud, null, TouchRouter.MOVE, 0, x + 1, y + 1, time, mouse)
            main.render(container, graphics)
            val tip = hud.diagnosticStatusTip
            time += 100
            TouchRouter.route(hud, null, TouchRouter.UP, 0, x + 1, y + 1, time, mouse)
            var n = 0
            while (TouchRouter.afterStep() && n++ < 4) Unit
            time += 500
            check(tip is PlayerShipUI.StaticTooltip && tip.getText() == state.translator["tooltip_$key"]) {
                "a finger on the drawn $key icon ($x, $y) shows ${(tip as? xyz.znix.xftl.rendering.StandardTooltip)?.getText()?.take(40) ?: tip}"
            }
            val st = tip as PlayerShipUI.StaticTooltip
            check(st.y == spot[1] + 90) { "the $key tooltip hangs at y ${st.y}, not ${spot[1] + 90} (20 under the icons' boxes)" }
            val d = st.drawn
            check(d[2] > 0 && d[0] >= 0 && d[1] >= 0 && d[0] + d[2] <= HudLayout.frameW && d[1] + d[3] <= HudLayout.frameH) {
                "the $key tooltip box ${d.toList()} leaves the ${HudLayout.frameW}x${HudLayout.frameH} frame"
            }
            out += "$key at ${d[0]},${d[1]}"
        }
        return "${a.name}: tooltips " + out.joinToString()
    }

    /**
     * Where a message the game puts [nativeTop] under the status bar's top (centred [nativeX] right of its left edge) is
     * drawn: under the bar, or over it, as far over the bar's top as it was under its strip, without room under it.
     */
    private fun underBar(nativeX: Int, nativeTop: Int, height: Int): IntArray {
        val s = HudLayout.placed(Group.STATUS)
        val y = s[1] + nativeTop
        return intArrayOf(s[0] + nativeX, if (y + height <= HudLayout.frameH) y else s[1] - (nativeTop - 64) - height)
    }

    private fun message(what: String, b: IntArray?, at: IntArray): String {
        b ?: error("$what: nothing drawn")
        val middle = (b[0] + b[2]) / 2f
        check(abs(middle - at[0]) <= 4f) { "$what spans ${box(b)} (middle $middle), its place is centred on x ${at[0]} (the status bar's left edge + its own)" }
        check(b[1] in at[1] - 10..at[1] + 8) { "$what spans ${box(b)}, its top belongs at y ${at[1]}" }
        onFrame(what, b)
        return "${box(b)} on ${at.toList()}"
    }

    /** SOLAR FLARE IMMINENT (the flare 3 s against 20 s away) under the status bar, centred 243 right of its left edge. */
    private fun countdown(main: MainGame, container: GameContainer, graphics: Graphics, a: Arrangement): String {
        val state = arranged(main, container, graphics, a)
        environment(state, Beacon.EnvironmentType.SUN)
        frames(main, container, graphics)
        val sun = state.currentBeacon.getEnvironment(state) as SunEnvironment
        val b = what(main, container, graphics) { sun.diagnosticFlareIn(if (it) 3f else 20f) }
        return "${a.name}: countdown " + message("the flare countdown", b, underBar(243, 124, state.shipUI.touchCountdownHeight))
    }

    /** The stage-2 flagship's POWER SURGE DETECTED with WARNING! (3 s against 30 s away) under the bar at (255, 130). */
    private fun surge(main: MainGame, container: GameContainer, graphics: Graphics, a: Arrangement): String {
        val state = arranged(main, container, graphics, a)
        val sector = state.gameMap.generateSector(state.gameMap.sectors[7].first(), state)
        val boss = sector.bosses.filterIsInstance<FlagshipBoss>().first()
        boss.stage = 2
        state.currentBeacon = boss.beacon!!
        if (state.enemy == null) check(state.browserSpawnBossHere()) { "Flagship did not spawn" }
        state.shipUI.diagnosticDialogue?.selectOption(0)
        state.shipUI.diagnosticCloseWindow()
        if (!state.isPaused) state.toggleQuickPause()
        frames(main, container, graphics)
        val b = what(main, container, graphics) { boss.diagnosticSurgeIn(if (it) 3f else 30f) }
        boss.diagnosticSurgeIn(30f)
        return "${a.name}: surge " + message("the power surge message", b, underBar(255, 130, state.shipUI.touchSurgeHeight))
    }

    /**
     * The website, the status bar moved: the countdown with it at (825, 30) of the bar, the storm row where Original draws
     * it moved by the bar's shift.
     */
    private fun mouseStatus(main: MainGame, container: GameContainer, graphics: Graphics, a: Arrangement): String {
        val r0 = mouseRow(main, container, graphics, arranged(main, container, graphics, mouseOriginal))
        val state = arranged(main, container, graphics, a)
        val s = HudLayout.placed(Group.STATUS)
        val dx = HudLayout.dx(Group.STATUS)
        val dy = HudLayout.dy(Group.STATUS)
        check(dy > 100) { "the status bar did not move down (${s.toList()})" }
        environment(state, Beacon.EnvironmentType.SUN)
        frames(main, container, graphics)
        val sun = state.currentBeacon.getEnvironment(state) as SunEnvironment
        val c = what(main, container, graphics) { sun.diagnosticFlareIn(if (it) 3f else 20f) }
        val countdown = message("the website's flare countdown", c, intArrayOf(s[0] + 825, s[1] + 30))
        val r = mouseRow(main, container, graphics, state)
        check(abs(r[0] - r0[0] - dx) <= 1 && abs(r[2] - r0[2] - dx) <= 1 && abs(r[1] - r0[1] - dy) <= 1 && abs(r[3] - r0[3] - dy) <= 1) {
            "the website's storm row (${box(r)}) is not where Original draws it (${box(r0)}) moved with the status bar ($dx, $dy)"
        }
        return "${a.name}: countdown $countdown, row ${box(r)} (Original ${box(r0)}, bar moved $dx, $dy)"
    }

    /** What the website's storm row (icons and DANGER!) adds to the frame in an ion storm. */
    private fun mouseRow(main: MainGame, container: GameContainer, graphics: Graphics, state: InGameState): IntArray {
        environment(state, Beacon.EnvironmentType.ION_STORM)
        frames(main, container, graphics)
        val r = what(main, container, graphics) { state.shipUI.diagnosticNoHazardRow = !it } ?: error("no hazard row drawn")
        state.shipUI.diagnosticNoHazardRow = false
        return r
    }

    /** The solar flare's flash at its peak centred on the Wide frame (the flare's alpha from the red channel). */
    private fun flash(main: MainGame, container: GameContainer, graphics: Graphics, a: Arrangement): String {
        val state = arranged(main, container, graphics, a)
        environment(state, Beacon.EnvironmentType.SUN)
        frames(main, container, graphics)
        val sun = state.currentBeacon.getEnvironment(state) as SunEnvironment
        val width = HudLayout.frameW
        sun.diagnosticFlareIn(20f)
        main.render(container, graphics)
        val off = BrowserPixels.read(0, 150, width, 301)
        sun.diagnosticFlareIn(0.01f)
        main.render(container, graphics)
        val on = BrowserPixels.read(0, 150, width, 301)
        sun.diagnosticFlareIn(20f)
        var num = 0.0
        var den = 0.0
        for (i in on.indices step 4 * 7) {
            val r0 = off[i].toInt() and 255
            val r1 = on[i].toInt() and 255
            if (r0 > 230) continue
            val al = ((r1 - r0) / (248.0 - r0)).coerceIn(0.0, 1.0)
            num += al * al * ((i / 4) % width)
            den += al * al
        }
        check(den > 0.0) { "no flash drawn" }
        val middle = num / den
        check(abs(middle - width / 2) <= 14.0) { "the flash's middle at x ${middle.toInt()}, the ${width}-wide frame's at ${width / 2}" }
        return "${a.name}: flash middle ${middle.toInt()} of $width"
    }

    // ---- the artillery box with the systems bar moved -----------------------------------------------------------------
    /**
     * The Federation cruiser's artillery at one bar, full against empty: what the charge adds lies in the systems group's
     * place (and, touch, where Original draws it beside the artillery's box); a finger on the box opens the artillery.
     */
    private fun artillery(main: MainGame, container: GameContainer, graphics: Graphics, a: Arrangement): String {
        val ship = "PLAYER_SHIP_FED"
        if (ship !in main.gameContent.blueprintManager.blueprints.keys) return "${a.name}: no $ship in this data"
        // Original: where the charge bar stands from the box's point
        val near = if (a.touchW > 0) {
            val s0 = arranged(main, container, graphics, phoneOriginal, ship)
            val (b0, _) = charge(main, container, graphics, s0)
            val p0 = s0.shipUI.touch!!.diagnosticBoxPoint(s0.player.artillery.first()) ?: error("no artillery box in Original")
            intArrayOf(b0[0] - p0.x, b0[1] - p0.y, b0[2] - p0.x, b0[3] - p0.y)
        } else null
        val state = arranged(main, container, graphics, a, ship)
        check(HudLayout.dx(Group.SYSTEMS) != 0 || HudLayout.dy(Group.SYSTEMS) != 0) { "the systems bar did not move" }
        val (b, art) = charge(main, container, graphics, state)
        val g = HudLayout.placed(Group.SYSTEMS)
        check(b[0] >= g[0] && b[2] < g[0] + g[2] && b[1] >= g[1] && b[3] < g[1] + g[3]) {
            "the artillery's charge bar (${box(b)}) is outside the systems group's place ${g.toList()}"
        }
        var opened = ""
        if (near != null) {
            val hud = state.shipUI.touch!!
            val p = hud.diagnosticBoxPoint(art) ?: error("no artillery box")
            val rel = intArrayOf(b[0] - p.x, b[1] - p.y, b[2] - p.x, b[3] - p.y)
            check((0 until 4).all { abs(rel[it] - near[it]) <= 1 }) {
                "the touch charge bar (${box(b)}) stands ${rel.toList()} from the artillery's box point (${p.x}, ${p.y}), Original ${near.toList()}"
            }
            art.browserSetCharge(1f)
            frames(main, container, graphics, 1)
            val mouse = TouchRouter.Mouse { _, _, _, _ -> }
            val x = p.x
            val y = p.y
            TouchRouter.route(hud, null, TouchRouter.DOWN, 0, x, y, 9_000_000L, mouse)
            TouchRouter.route(hud, null, TouchRouter.UP, 0, x, y, 9_000_080L, mouse)
            var n = 0
            while (TouchRouter.afterStep() && n++ < 4) Unit
            frames(main, container, graphics, 1)
            check(hud.diagnosticOpenSystem === art) { "a finger on the drawn artillery box ($x, $y) opens ${hud.diagnosticOpenSystem?.codename}" }
            opened = ", a finger on its box opens it"
        }
        return "${a.name}: charge bar ${box(b)} in the systems' place$opened"
    }

    /** The artillery at one bar: what a full charge adds over an empty one, and the system. */
    private fun charge(main: MainGame, container: GameContainer, graphics: Graphics, state: InGameState): Pair<IntArray, Artillery> {
        val art = state.player.artillery.firstOrNull() ?: error("no artillery")
        art.hsWritePowerSupplied(1)
        frames(main, container, graphics, 1)
        val b = what(main, container, graphics) { art.browserSetCharge(if (it) 1f else 0f) } ?: error("the artillery's charge draws nothing")
        return b to art
    }
}
