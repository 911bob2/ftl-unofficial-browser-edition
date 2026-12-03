package ftl.browser

import xyz.znix.xftl.game.HudLayout
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.ReactorEnergySource
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.sector.Beacon
import xyz.znix.xftl.sector.EventStatus
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.MainSystem
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Round 32 (a player's report on 2.3.3, Hyperspace on an Android phone, touch layout): in an ion storm the reactor bars
 * the storm takes were drawn as ordinary empty bars. Every mode (vanilla, F2, F3), in the mouse layout (1280 x 720) and
 * the touch layout (the 4:3 and the 2000 x 900 phone canvas):
 * - SystemControl::RenderPowerBar (1.6.14 0x4c7530; Hyperspace's RenderReactorBar.cpp keeps it) draws each bar from
 *   PowerManager::GetMaxPower() + the battery's up with GetPowerBars' "damaged" primitive (1.6.14 0x4c67f0) in
 *   (40, 210, 230): the 1 px outline and one line from the bottom-left corner to the top-right, column c of a 28 x 7 bar
 *   at row round((1 - c / 27) * 6). The touch layout's column draws them the same way.
 * - The look follows the cause: a nebula with an ion storm (the reactor halved, rounded up) with power spare and with all
 *   of it in use, a 25-bar reactor, the storm gone (no lost bars), and under Hyperspace a reactor status (`<status
 *   system="reactor" type="loss">`, MV's events) without a storm.
 */
internal object GameplayParityR32StormChecks {
    private val graphics: Graphics get() = BrowserEngine.diagnosticGraphics()

    private class Layout(val name: String, val touch: Boolean, val w: Int, val h: Int,
                         val mode: HudLayout.Mode = HudLayout.Mode.ORIGINAL, val places: Map<HudLayout.Group, HudLayout.Place> = emptyMap())

    /** Settings > Screen's Custom with the systems bar (and the reactor column in it) moved to the bottom middle. */
    private val systemsMoved = mapOf(HudLayout.Group.SYSTEMS to HudLayout.Place(0.5f, 1f, 0, 0))

    private val layouts = listOf(
        Layout("mouse", false, 1280, 720),
        Layout("touch 4:3", true, TouchMode.canvasWidthFor(2048, 1536), 768),
        Layout("touch 2000x900", true, TouchMode.canvasWidthFor(2000, 900), 768),
        Layout("touch 2000x900 wide", true, TouchMode.canvasWidthFor(2000, 900), 768, HudLayout.Mode.WIDE),
        Layout("touch 2000x900 custom, systems moved", true, TouchMode.canvasWidthFor(2000, 900), 768, HudLayout.Mode.CUSTOM, systemsMoved),
        Layout("mouse 21:9 custom, systems moved", false, 2560, 1080, HudLayout.Mode.CUSTOM, systemsMoved),
    )

    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val touchWas = TouchMode.enabled
        val canvasWas = TouchMode.canvasW
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        val results = ArrayList<String>()
        val failures = ArrayList<String>()
        try {
            for (layout in layouts) {
                try {
                    results += layout.name + " " + stormBars(main, container, layout)
                } catch (e: Throwable) {
                    failures += "${layout.name}: " + (e.message ?: e::class.simpleName)
                }
            }
        } finally {
            BrowserEngine.diagnosticFrameW = 0
            BrowserEngine.diagnosticFrameH = 0
            HudLayout.reset()
            TouchMode.enabled = touchWas
            TouchMode.canvasW = canvasWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserCanvasShot.size(shotWas[0], shotWas[1])
            BrowserEngine.resetInput()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "r32-storm ok: " + results.joinToString("; ")
    }

    private fun configure(layout: Layout) {
        TouchMode.enabled = layout.touch
        HudLayout.reset()
        if (layout.touch) {
            TouchMode.canvasW = layout.w
            // the whole canvas as on Android (W x 768), so the reactor column's bottom rows are in the frame
            BrowserEngine.diagnosticFrameW = layout.w
            BrowserEngine.diagnosticFrameH = layout.h
        } else {
            BrowserEngine.diagnosticFrameW = 0
            BrowserEngine.diagnosticFrameH = 0
            BrowserEngine.viewSize(layout.w, layout.h)
        }
        BrowserCanvasShot.size(layout.w, layout.h)
        HudLayout.configure(layout.mode.key, HudLayout.serialize(layout.places))
        if (!layout.touch) HudLayout.desktopFrame(layout.w, layout.h).let { BrowserCanvasShot.size(it[0], it[1]) }
    }

    /** The top-left corner of the reactor column's bar [i] (0 at the bottom) in frame pixels. */
    private fun barAt(layout: Layout, i: Int): IntArray =
        if (layout.touch) intArrayOf(TouchMode.hudX + HudLayout.dx(HudLayout.Group.SYSTEMS) + 16, 729 - 9 * i + HudLayout.dy(HudLayout.Group.SYSTEMS))
        else intArrayOf(12 + HudLayout.dx(HudLayout.Group.SYSTEMS), HudLayout.frameH - 34 - 9 * i + HudLayout.dy(HudLayout.Group.SYSTEMS))

    private fun blue(p: IntArray) = abs(p[0] - 40) <= 8 && abs(p[1] - 210) <= 8 && abs(p[2] - 230) <= 8

    /** The row GetPowerBars lights in column [c] of a 28 x 7 lost bar. */
    private fun diagonalRow(c: Int) = ((1f - c / 27f) * 6f).roundToInt()

    /**
     * Evidence probe (`hsRuntimeProbe("storm-shots")`): the same cases unchecked, one JSON line per layout and case with
     * the frame as a PNG data URL.
     */
    fun shots(main: MainGame, container: GameContainer): String {
        val rows = ArrayList<String>()
        val touchWas = TouchMode.enabled
        val canvasWas = TouchMode.canvasW
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        try {
            for (layout in layouts) stormBars(main, container, layout) { case ->
                rows += "{\"layout\":${BrowserDebug.quote(layout.name)},\"case\":${BrowserDebug.quote(case)}," +
                    "\"png\":${BrowserDebug.quote(BrowserCanvasShot.png())}}"
            }
        } finally {
            BrowserEngine.diagnosticFrameW = 0
            BrowserEngine.diagnosticFrameH = 0
            HudLayout.reset()
            TouchMode.enabled = touchWas
            TouchMode.canvasW = canvasWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserCanvasShot.size(shotWas[0], shotWas[1])
            BrowserEngine.resetInput()
        }
        return rows.joinToString("\n")
    }

    /** The cases of one [layout]; with [shot] each frame goes there instead of being checked. */
    private fun stormBars(main: MainGame, container: GameContainer, layout: Layout, shot: ((String) -> Unit)? = null): String {
        configure(layout)
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        if (layout.touch) check(state.shipUI.touch != null) { "no touch HUD" }
        val ship = state.player
        val beacon = state.currentBeacon
        val seen = ArrayList<String>()

        fun frame() {
            if (!state.isPaused) state.toggleQuickPause()
            repeat(2) { main.update(container, 0f); main.render(container, graphics) }
        }

        fun depowerAll() {
            for (s in ship.systems) if (s is MainSystem) repeat(12) { s.decreasePower() }
            ship.updateAvailablePower()
        }

        fun powerUntilNoSpare() {
            for (round in 0 until 30) for (s in ship.systems) if (s is MainSystem) {
                if ((ship.powerAvailableTypes[ReactorEnergySource] ?: 0) <= 0) return
                s.increasePower()
                ship.updateAvailablePower()
            }
        }

        /**
         * Renders and checks every bar the column shows: [lost] bars at the top drawn as the "damaged" primitive in blue,
         * the rest not; the bars in use as the white outline.
         */
        fun expect(case: String, lost: Int) {
            frame()
            if (shot != null) { shot(case); return }
            val total = ship.purchasedReactorPower + (ship.backupBattery?.contributedPower ?: 0)
            check(ship.blockedReactorPower == lost) { "$case: the reactor cannot give ${ship.blockedReactorPower} of $total bars, expected $lost" }
            val shown = if (layout.touch) minOf(total, 30) else total
            val from = total - lost
            for (i in 0 until shown) {
                val (x, y) = barAt(layout, i).let { it[0] to it[1] }
                val px = BrowserPixels.read(x, y, 28, 7)
                fun at(c: Int, r: Int) = IntArray(3) { px[(r * 28 + c) * 4 + it].toInt() and 255 }
                if (i >= from) {
                    for ((c, r) in listOf(0 to 0, 27 to 0, 0 to 6, 27 to 6, 13 to 0, 13 to 6, 0 to 3, 27 to 3))
                        check(blue(at(c, r))) { "$case: bar $i of $total (lost to the reactor's limit) has ${at(c, r).toList()} at its outline ($c, $r), RenderPowerBar draws the outline in (40, 210, 230)" }
                    for (c in 1 until 27) {
                        val r = diagonalRow(c)
                        check(blue(at(c, r))) { "$case: bar $i of $total (lost) is not crossed: ${at(c, r).toList()} at ($c, $r) on GetPowerBars' diagonal, (40, 210, 230) there" }
                        for (o in listOf(r - 2, r + 2)) if (o in 1..5)
                            check(!blue(at(c, o))) { "$case: bar $i of $total (lost): ($c, $o) off the diagonal is ${at(c, o).toList()}" }
                    }
                } else {
                    check(!blue(at(0, 0)) && !blue(at(13, diagonalRow(13)))) {
                        "$case: bar $i of $total is drawn as lost (${at(0, 0).toList()}), the reactor gives it (${total - lost} bars)"
                    }
                    // A bar in use: GetPowerBars' outline primitive, white (RenderPowerBar draws it without a colour).
                    if (i >= ship.powerAvailable) for ((c, r) in listOf(0 to 0, 27 to 6, 13 to 0))
                        check(at(c, r).all { it >= 250 }) { "$case: bar $i of $total (in use) has ${at(c, r).toList()} at its outline ($c, $r), RenderPowerBar's outline is white" }
                }
            }
            seen += "$case $lost/$total"
        }

        // A nebula with an ion storm: the reactor halved, rounded up (8 -> 4 lost).
        ship.purchasedReactorPower = 8
        depowerAll()
        beacon.debugSetEnvironment(Beacon.EnvironmentType.ION_STORM.create(state, beacon))
        ship.updateAvailablePower()
        state.shipUI.updateButtons()
        expect("storm, power spare", 4)
        powerUntilNoSpare()
        check((ship.powerAvailableTypes[ReactorEnergySource] ?: 0) == 0) { "storm: the systems leave ${ship.powerAvailableTypes[ReactorEnergySource]} reactor bars spare" }
        expect("storm, all power in use", 4)
        // A 25-bar reactor (vanilla's largest): 12 lost.
        ship.purchasedReactorPower = 25
        depowerAll()
        ship.systems.filterIsInstance<MainSystem>().first().increasePower()
        ship.updateAvailablePower()
        expect("storm, 25-bar reactor", 12)
        // The storm over: every bar the reactor's again.
        beacon.clearEnvironment()
        ship.updateAvailablePower()
        expect("storm over", 0)
        // Hyperspace's reactor statuses (MV's events) take bars the same way, no storm needed.
        if (xyz.znix.xftl.hs.HS.active) {
            ship.purchasedReactorPower = 8
            depowerAll()
            xyz.znix.xftl.hs.systems.HsPower.status(ship, true, EventStatus.Operation.LOSS, 3)
            expect("reactor status loss 3", 3)
            xyz.znix.xftl.hs.systems.HsPower.status(ship, true, EventStatus.Operation.CLEAR, 0)
            expect("reactor status cleared", 0)
            // RenderReactorBar.cpp's "+N" over a column of more than 29 bars counts the spare power the reactor gives
            // (GetAvailablePower less the bars above GetMaxPower): 60 bars in a storm, none used, give 30, so "+3".
            if (!layout.touch) {
                ship.purchasedReactorPower = 60
                depowerAll()
                beacon.debugSetEnvironment(Beacon.EnvironmentType.ION_STORM.create(state, beacon))
                ship.updateAvailablePower()
                val text = state.shipUI.hsReactorOverflowText()
                if (shot == null) check(text == "+3") { "60-bar reactor in a storm, none used: \"$text\" over the column, RenderReactorBar's unusedPower 30 gives \"+3\"" }
                seen += "+N $text"
                // The HS oracle's columns (r32t-f2: reactor, bars in use, storm -> the text it drew): 40/2/storm "+" (white,
                // bars 20..26 of the 27 shown crossed), 60/2/storm "+1", 70/2/storm "+6", 70/3/storm "+5", 35/2 "+6", 31/2 "+2".
                fun use(reactor: Int, used: Int) {
                    ship.purchasedReactorPower = reactor
                    depowerAll()
                    fun spare() = ship.powerAvailableTypes[ReactorEnergySource] ?: 0
                    val free = spare()
                    // one bar at a time; a step that takes more than the bars still wanted (a 2-bar weapon) is undone
                    for (round in 0 until 12) for (s in ship.systems) if (s is MainSystem && free - spare() < used) {
                        s.increasePower()
                        ship.updateAvailablePower()
                        if (free - spare() > used) {
                            s.decreasePower()
                            ship.updateAvailablePower()
                        }
                    }
                    val n = free - spare()
                    check(n == used) { "the systems take $n bars of a $reactor-bar reactor, $used wanted" }
                }
                for ((reactor, used, want) in listOf(Triple(40, 2, "+"), Triple(60, 2, "+1"), Triple(70, 2, "+6"), Triple(70, 3, "+5"))) {
                    use(reactor, used)
                    val got = state.shipUI.hsReactorOverflowText()
                    if (shot == null) check(got == want) { "$reactor-bar reactor in a storm, $used in use: \"$got\" over the column, the HS oracle drew \"$want\"" }
                    if (reactor == 40) {
                        frame()
                        if (shot != null) shot("storm, 40-bar reactor") else for (i in 0 until 27) {
                            val (x, y) = barAt(layout, i).let { it[0] to it[1] }
                            val px = BrowserPixels.read(x, y, 28, 7)
                            val p = IntArray(3) { px[(diagonalRow(13) * 28 + 13) * 4 + it].toInt() and 255 }
                            check(blue(p) == (i >= 20)) { "40-bar reactor in a storm: bar $i of the 27 shown is ${p.toList()} on the diagonal, the HS oracle crosses bars 20..26" }
                        }
                    }
                    seen += "$reactor/$used $got"
                }
                beacon.clearEnvironment()
                for ((reactor, want) in listOf(35 to "+6", 31 to "+2")) {
                    use(reactor, 2)
                    val got = state.shipUI.hsReactorOverflowText()
                    if (shot == null) check(got == want) { "$reactor-bar reactor, 2 in use, no storm: \"$got\" over the column, the HS oracle drew \"$want\"" }
                    seen += "$reactor/2 $got"
                }
            }
        }
        return seen.joinToString(", ")
    }
}
