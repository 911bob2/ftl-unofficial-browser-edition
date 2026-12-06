package ftl.browser

import xyz.znix.xftl.AbstractSystem
import xyz.znix.xftl.crew.CrewBlueprint
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.crew.LivingCrewInfo
import xyz.znix.xftl.game.HudLayout
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.game.TouchPowerDrag
import xyz.znix.xftl.game.TouchRouter
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.Hacking
import xyz.znix.xftl.systems.MainSystem
import xyz.znix.xftl.systems.Shields
import xyz.znix.xftl.systems.SubSystem
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Round 33 (a player's report on 2.3.4, Hyperspace on an Android phone, touch layout):
 *
 * A. The hacking laptop over a hacked system's bars. ShipSystem::RenderPowerBoxes (1.6.14 0x63c310) stacks the marks
 *    from the top bar's top: the lock box k = gap / 2 + 2 around the bars (the desktop's gap 2, the touch boxes' 4) and
 *    up k, the padlock at (20, -24) unless a hack pulse runs and up 21, the laptop at (16, -27) while a powered probe is
 *    attached and up 22, the sabotage fist at (15, -29) and up 24, the fire at (15, -27). The touch layout drew the laptop
 *    only in a pulse, over the system icon (the enemy box's place), and none of the lock box, padlock or stacking.
 *    Every mode, mouse (1280 x 720, 21:9 Custom) and touch (4:3, 2000 x 900 Original, Wide, Custom with the systems
 *    moved): each mark's drawn pixels against those offsets, for one, two, three and eight bars, the shields' pairs, the
 *    raised weapons box and a subsystem.
 * B. Zoltan bars after a repair. ShipSystem::GetEffectivePower (0x63b750) is iBonusPower + powerState.first +
 *    iBatteryPower, so the Zoltans' bars count again as soon as the bars they stand on are repaired; Shields::OnLoop
 *    raises layers up to half of it. The report: two Zoltans in the shields, damaged to nothing and repaired, and no
 *    layer came back until the player added power.
 */
internal object GameplayParityR33SysChecks {
    private val graphics: Graphics get() = BrowserEngine.diagnosticGraphics()
    private const val DT = 0.05f

    private class Layout(val name: String, val touch: Boolean, val w: Int, val h: Int,
                         val mode: HudLayout.Mode = HudLayout.Mode.ORIGINAL, val places: Map<HudLayout.Group, HudLayout.Place> = emptyMap())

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
        val results = ArrayList<String>()
        val failures = ArrayList<String>()
        guarded {
            for (layout in layouts) {
                try {
                    results += layout.name + " " + marks(main, container, layout)
                } catch (e: Throwable) {
                    failures += "marks, ${layout.name}: " + (e.message ?: e::class.simpleName)
                }
            }
        }
        for ((name, case) in zoltanCases) {
            try {
                results += "$name " + case(main, container)
            } catch (e: Throwable) {
                failures += "$name: " + (e.message ?: e::class.simpleName)
            }
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "r33-sys ok: " + results.joinToString("; ")
    }

    private fun guarded(body: () -> Unit) {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val touchWas = TouchMode.enabled
        val canvasWas = TouchMode.canvasW
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        try {
            body()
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
    }

    private fun configure(layout: Layout) {
        TouchMode.enabled = layout.touch
        HudLayout.reset()
        if (layout.touch) {
            TouchMode.canvasW = layout.w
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

    /**
     * Evidence probe (`hsRuntimeProbe("r33-sys-shots")`): the marks' cases unchecked, one JSON line per layout and case
     * with the frame as a PNG data URL.
     */
    fun shots(main: MainGame, container: GameContainer): String {
        val rows = ArrayList<String>()
        guarded {
            for (layout in layouts) marks(main, container, layout) { case ->
                rows += "{\"layout\":${BrowserDebug.quote(layout.name)},\"case\":${BrowserDebug.quote(case)}," +
                    "\"png\":${BrowserDebug.quote(BrowserCanvasShot.png())}}"
            }
        }
        return rows.joinToString("\n")
    }

    // ---- A: the marks over the bars ---------------------------------------------------------------------------------

    /** The opaque part of each mark's picture (alpha over half): its offset in the 32 x 32 (padlock 23 x 27) picture. */
    private val opaque = mapOf("s_hacked" to intArrayOf(9, 8), "s_fire2" to intArrayOf(9, 8), "s_lock" to intArrayOf(6, 6))

    private class Region(val x0: Int, val y0: Int, val x1: Int, val y1: Int)

    /** The changed pixels' bounding box (x0, y0, x1, y1) between two frames in [r], or null when nothing changed. */
    private fun changed(a: ByteArray, b: ByteArray, r: Region): IntArray? {
        val w = r.x1 - r.x0
        var box: IntArray? = null
        for (y in 0 until r.y1 - r.y0) for (x in 0 until w) {
            val i = (y * w + x) * 4
            val d = (0 until 3).maxOf { abs((a[i + it].toInt() and 255) - (b[i + it].toInt() and 255)) }
            if (d < 48) continue
            val px = x + r.x0
            val py = y + r.y0
            box = box?.let { intArrayOf(minOf(it[0], px), minOf(it[1], py), maxOf(it[2], px), maxOf(it[3], py)) } ?: intArrayOf(px, py, px, py)
        }
        return box
    }

    private fun read(r: Region): ByteArray = BrowserPixels.read(r.x0, r.y0, r.x1 - r.x0, r.y1 - r.y0)

    private fun Region.clip(w: Int, h: Int) = Region(x0.coerceIn(0, w - 1), y0.coerceIn(0, h - 1), x1.coerceIn(1, w), y1.coerceIn(1, h))

    /**
     * The marks of one [layout]; with [shot] each frame goes there instead of being checked. The systems stand unmanned
     * (the crew moved to rooms without a system) and unpowered or without a crew slot, so the crew slot is not drawn.
     */
    private fun marks(main: MainGame, container: GameContainer, layout: Layout, shot: ((String) -> Unit)? = null): String {
        configure(layout)
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val hud = state.shipUI.touch
        if (layout.touch) check(hud != null) { "no touch HUD" }
        val ship = state.player
        ship.purchasedReactorPower = 30
        fun install(type: String) = ship.systemSlots.firstOrNull { it.system.type == type }?.let { it.room.setSystem(it) }
        if (ship.hacking == null) install("hacking")
        val hacking: Hacking = ship.hacking ?: return "no hacking slot on this ship"
        if (ship.backupBattery == null) install("battery")
        if (ship.oxygen == null) install("oxygen")
        if (ship.medbay == null) install("medbay")
        // nobody mans anything: the crew to rooms without a system
        val spare = ship.rooms.filter { it.system == null }
        for ((i, c) in ship.crew.toList().withIndex()) if (spare.isNotEmpty()) c.jumpTo(spare[i % spare.size], ConstPoint.ZERO)
        for (s in ship.systems) if (s is MainSystem) repeat(12) { s.decreasePower() }
        ship.updateAvailablePower()
        hacking.energyLevels = maxOf(hacking.energyLevels, 1)
        hacking.increasePower()
        ship.updateAvailablePower()
        state.shipUI.updateButtons()
        check(hacking.isPoweredUp) { "the probe's hacking system did not power (${hacking.powerSupplied})" }

        fun frame() {
            if (!state.isPaused) state.toggleQuickPause()
            repeat(2) { main.update(container, 0f); main.render(container, graphics) }
        }

        val fw = if (layout.touch) layout.w else BrowserCanvasShot.width()
        val fh = if (layout.touch) layout.h else BrowserCanvasShot.height()
        val seen = ArrayList<String>()

        class Target(val name: String, val sys: AbstractSystem, val levels: Int, val raised: Boolean = false)

        val targets = ArrayList<Target>()
        ship.oxygen?.let { targets += Target("oxygen 1 bar", it, 1) }
        ship.medbay?.let { targets += Target("medbay 2 bars", it, 2) }
        ship.engines?.let { targets += Target("engines 3 bars", it, 3) }
        ship.weapons?.let { targets += Target("weapons 8 bars", it, 8) }
        ship.shields?.let { targets += Target("shields 4 bars", it, 4) }
        // a subsystem: the touch box's battery; the mouse layout's sensors (the battery's own button over its bars
        // changes with the ion lock)
        if (layout.touch) ship.backupBattery?.let { targets += Target("battery subsystem", it, it.energyLevels) }
        else ship.sensors?.let { targets += Target("sensors subsystem", it, it.energyLevels) }
        if (layout.touch) ship.weapons?.let { targets += Target("weapons 3 bars, box open", it, 3, raised = true) }

        for (t in targets) {
            val sys = t.sys
            sys.energyLevels = t.levels
            fun clean() {
                sys.hackedBy = null
                sys.hsHackLevel = 0
                sys.ionTimer = 0f
                sys.room?.fires?.let { f -> f.indices.forEach { f[it] = null } }
            }
            clean()
            frame()
            if (t.raised) {
                val p = hud!!.diagnosticBoxPoint(sys) ?: error("${t.name}: no box")
                val mouse = TouchRouter.Mouse { _, _, _, _ -> }
                TouchRouter.route(hud, null, TouchRouter.DOWN, 0, p.x, p.y, 9_000_000L, mouse)
                TouchRouter.route(hud, null, TouchRouter.UP, 0, p.x, p.y, 9_000_080L, mouse)
                var n = 0
                while (TouchRouter.afterStep() && n++ < 4) Unit
                frame()
                check(hud.diagnosticOpenSystem === sys) { "${t.name}: a finger on the box opens ${hud.diagnosticOpenSystem?.codename}" }
            }
            // where RenderPowerBoxes starts: the box's x and the top bar's top; the bars' left and the lock box's k
            val boxX: Int?
            val top: Int
            val barsLeft: Int
            val k: Int
            if (layout.touch) {
                val p = hud!!.diagnosticBoxPoint(sys) ?: error("${t.name}: no box")
                val shift = if (t.raised) 19 else 0
                boxX = p.x - 32 + shift
                val paired = sys is Shields
                top = p.y - 30 - 4 - (if (t.raised) 16 else 0) - TouchPowerDrag.span(sys.energyLevels, paired).roundToInt()
                barsLeft = 17
                k = 4
            } else {
                val group = if (sys is SubSystem) HudLayout.Group.SUBSYSTEMS else HudLayout.Group.SYSTEMS
                check(sys.drawnPowerBarsTop != Int.MAX_VALUE) { "${t.name}: the bars were not drawn" }
                top = sys.drawnPowerBarsTop + HudLayout.dy(group)
                boxX = null
                barsLeft = 24
                k = 3
            }
            val tag = "${t.name}"
            // the column over the bars (the whole width in the mouse layout until the laptop gives the box's x)
            var region = if (boxX != null) Region(boxX - 12, top - 110, boxX + 80, top - 1).clip(fw, fh)
            else Region(0, top - 110, fw, top - 1).clip(fw, fh)
            val clean = read(region)
            if (shot != null) shot("$tag, clean")

            fun expect(case: String, what: String, got: IntArray?, x: Int?, y: Int) {
                if (shot != null) return
                check(got != null) { "$tag, $case: nothing drawn over the bars (top bar at y $top), RenderPowerBoxes draws the $what" }
                check(abs(got[1] - y) <= 2 && (x == null || abs(got[0] - x) <= 2)) {
                    "$tag, $case: the $what's drawn pixels start at (${got[0]}, ${got[1]}), RenderPowerBoxes puts them at " +
                        "(${x ?: "?"}, $y) (top bar's top $top${if (boxX != null) ", box x $boxX" else ""})"
                }
            }

            // the laptop alone: (16, -27) from the top bar
            sys.hackedBy = hacking
            frame(); shot?.invoke("$tag, probe attached")
            val hacked = read(region)
            val laptop = changed(clean, hacked, region)
            val o = opaque["s_hacked"]!!
            expect("probe attached", "laptop", laptop, boxX?.let { it + 16 + o[0] }, top - 27 + o[1])
            val x0 = boxX ?: laptop?.let { it[0] - 16 - o[0] }
            if (boxX == null && x0 != null) region = Region(x0 - 12, top - 110, x0 + 80, top - 1).clip(fw, fh)
            // the fire over the laptop: (15, -27) after the laptop's 22 (not on an open weapons box, whose slot column
            // stands over that height)
            if (!t.raised) {
                val hackedHere = if (boxX == null) { frame(); read(region) } else hacked
                sys.room?.spawnFireAt(0)
                frame(); shot?.invoke("$tag, probe attached, fire")
                val f = opaque["s_fire2"]!!
                expect("probe attached, fire", "fire over the laptop", changed(hackedHere, read(region), region),
                    x0?.let { it + 15 + f[0] }, top - 22 - 27 + f[1])
            }
            clean()
            // ionised: the lock box k around the bars, the padlock (20, -24) above it
            frame()
            val cleanHere = read(region)
            sys.ionTimer = 4f
            frame(); shot?.invoke("$tag, ionised")
            val ionised = read(region)
            val l = opaque["s_lock"]!!
            val lock = changed(cleanHere, ionised, region)
            expect("ionised", "padlock", lock, x0?.let { it + barsLeft - k }, top - k - 24 + l[1])
            // ionised with the probe: the laptop above the padlock
            if (!t.raised) {
                sys.hackedBy = hacking
                frame(); shot?.invoke("$tag, ionised, probe attached")
                expect("ionised, probe attached", "laptop over the padlock", changed(ionised, read(region), region),
                    x0?.let { it + 16 + o[0] }, top - k - 21 - 27 + o[1])
            }
            clean()
            // a hack pulse: the lock box in the hack colour, no padlock, the laptop over it (not on an open weapons box:
            // the pulse also changes its open panel's slots)
            if (!t.raised) {
                frame()
                val cleanAgain = read(region)
                sys.hackedBy = hacking
                sys.hsHackLevel = 2
                frame(); shot?.invoke("$tag, hack pulse")
                expect("hack pulse", "laptop over the lock box", changed(cleanAgain, read(region), region),
                    x0?.let { it + barsLeft - k }, top - k - 27 + o[1])
            }
            clean()
            if (t.raised) {
                state.shipUI.touch?.let { h ->
                    val p = h.diagnosticBoxPoint(sys)!!
                    val mouse = TouchRouter.Mouse { _, _, _, _ -> }
                    TouchRouter.route(h, null, TouchRouter.DOWN, 0, p.x, p.y, 9_100_000L, mouse)
                    TouchRouter.route(h, null, TouchRouter.UP, 0, p.x, p.y, 9_100_080L, mouse)
                    var n = 0
                    while (TouchRouter.afterStep() && n++ < 4) Unit
                }
            }
            frame()
            seen += t.name
        }
        return seen.joinToString(", ")
    }

    // ---- B: Zoltan bars after a repair ------------------------------------------------------------------------------

    /** One line of a system's power: health, Zoltan, reactor and battery bars, the demand, and the layers. */
    private fun row(label: String, sys: MainSystem): String {
        val zoltan = sys.forcedPower
        val battery = sys.sharedPowerInUse
        val reactor = sys.powerSupplied - zoltan - battery
        val layers = (sys as? Shields)?.let { " layers ${it.activeShields}" } ?: ""
        return "$label: health ${sys.undamagedEnergy}/${sys.energyLevels} zoltan $zoltan reactor $reactor battery $battery" +
            " demand ${sys.powerSelected}$layers"
    }

    private class Scenario(val state: InGameState, val sys: MainSystem, val zoltans: List<LivingCrew>, val rows: ArrayList<String>)

    /**
     * [sys] (from [pick]) at [level] with [reactor] reactor bars and [zoltans] Zoltans in its room, settled for a second.
     */
    private fun scenario(main: MainGame, container: GameContainer, level: Int, reactor: Int, zoltans: Int,
                         pick: (xyz.znix.xftl.Ship) -> MainSystem?, install: String? = null): Scenario? {
        TouchMode.enabled = false
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        if (state.isPaused) state.toggleQuickPause()
        val ship = state.player
        ship.purchasedReactorPower = 12
        if (install != null && pick(ship) == null)
            ship.systemSlots.firstOrNull { it.system.type == install }?.let { it.room.setSystem(it) }
        val sys = pick(ship) ?: return null
        sys.energyLevels = level
        repeat(12) { sys.decreasePower() }
        ship.updateAvailablePower()
        repeat(reactor) { sys.increasePower(); ship.updateAvailablePower() }
        val bp = state.blueprintManager["energy"] as CrewBlueprint
        val zs = (0 until zoltans).map { ship.addCrewMemberInRoom(LivingCrewInfo.generateRandom(bp, state), sys.room!!, false) }
        val rows = ArrayList<String>()
        repeat(20) { state.updateGameState(DT) }
        rows += row("set", sys)
        return Scenario(state, sys, zs, rows)
    }

    /** Runs [s] for up to [seconds] game seconds, a row half a second after each change of health. */
    private fun watch(s: Scenario, seconds: Float, until: () -> Boolean = { false }) {
        var last = s.sys.undamagedEnergy
        var due = -1f
        var t = 0f
        while (t < seconds) {
            s.state.updateGameState(DT)
            t += DT
            if (s.sys.undamagedEnergy != last) { last = s.sys.undamagedEnergy; due = t + 0.5f }
            if (due >= 0f && t >= due) { due = -1f; s.rows += row("rep${s.sys.undamagedEnergy}", s.sys) }
            if (until()) return
        }
    }

    private fun repaired(s: Scenario, seconds: Float = 120f) {
        watch(s, seconds) { !s.sys.damaged }
        check(!s.sys.damaged) { "the Zoltans did not repair it in $seconds s: ${s.rows.last()}" }
        watch(s, 6f)
        s.rows += row("end", s.sys)
    }

    /** After the repair the Zoltans' bars count again: Zoltan bars min(zoltans, level), all of them supplied. */
    private fun zoltansBack(s: Scenario, zoltans: Int, case: String) {
        // The Zoltans standing in the room now (a ship's layout can leave one in the next room when its slots are full;
        // Multiverse's Kestrel does), at most [zoltans] of them.
        val inRoom = xyz.znix.xftl.crew.ZoltanEnergySource.getSystemPower(s.sys)
        val want = minOf(zoltans, inRoom, s.sys.energyLevels)
        if (want == 0) {
            // Multiverse's Kestrel: the crew placed in a full room walk on (the HS oracle's MV runs keep one Zoltan of
            // two in the shields room, sometimes none here): nothing to count.
            s.rows += "no Zoltan stays in the room on this ship"
            return
        }
        check(s.sys.forcedPower == want && s.sys.powerSupplied >= want) {
            "$case: after the repair ${row("end", s.sys)}; GetEffectivePower counts the $want Zoltan bars (${s.rows.joinToString(" / ")})"
        }
        val sh = s.sys as? Shields ?: return
        check(sh.activeShields == s.sys.powerSupplied / 2) {
            "$case: ${sh.activeShields} layers on ${s.sys.powerSupplied} bars after the repair, Shields::OnLoop raises ${s.sys.powerSupplied / 2} (${s.rows.joinToString(" / ")})"
        }
    }

    private val zoltanCases: List<Pair<String, (MainGame, GameContainer) -> String>> = listOf(
        "shields 2, two Zoltans, no reactor" to { main, container ->
            guardedResult {
                val s = scenario(main, container, 2, 0, 2, { it.shields }) ?: return@guardedResult "no shields"
                s.sys.dealDamage(2, 0); s.rows += row("dmg", s.sys)
                repaired(s)
                zoltansBack(s, 2, "shields 2, two Zoltans, no reactor")
                s.rows.joinToString(" / ")
            }
        },
        "shields 4, two Zoltans, two reactor" to { main, container ->
            guardedResult {
                val s = scenario(main, container, 4, 2, 2, { it.shields }) ?: return@guardedResult "no shields"
                s.sys.dealDamage(4, 0); s.rows += row("dmg", s.sys)
                repaired(s)
                zoltansBack(s, 2, "shields 4, two Zoltans, two reactor")
                s.rows.joinToString(" / ")
            }
        },
        "shields 2, two Zoltans, hit a bar at a time to nothing" to { main, container ->
            guardedResult {
                val s = scenario(main, container, 2, 0, 2, { it.shields }) ?: return@guardedResult "no shields"
                s.sys.dealDamage(1, 0); s.rows += row("dmg1", s.sys)
                repeat(10) { s.state.updateGameState(DT) }
                s.sys.dealDamage(1, 0); s.rows += row("dmg2", s.sys)
                repaired(s)
                zoltansBack(s, 2, "shields 2, two Zoltans, hit a bar at a time to nothing")
                s.rows.joinToString(" / ")
            }
        },
        "shields 4, two Zoltans, two reactor, hit a bar at a time to nothing" to { main, container ->
            guardedResult {
                val s = scenario(main, container, 4, 2, 2, { it.shields }) ?: return@guardedResult "no shields"
                for (i in 1..4) {
                    s.sys.dealDamage(1, 0); s.rows += row("dmg$i", s.sys)
                    repeat(10) { s.state.updateGameState(DT) }
                }
                repaired(s, 200f)
                zoltansBack(s, 2, "shields 4, two Zoltans, two reactor, hit a bar at a time to nothing")
                s.rows.joinToString(" / ")
            }
        },
        "engines 3, two Zoltans, one reactor, one bar lost" to { main, container ->
            guardedResult {
                val s = scenario(main, container, 3, 1, 2, { it.engines }) ?: return@guardedResult "no engines"
                s.sys.dealDamage(1, 0); s.rows += row("dmg", s.sys)
                repaired(s)
                zoltansBack(s, 2, "engines 3, two Zoltans, one reactor, one bar lost")
                s.rows.joinToString(" / ")
            }
        },
        "shields 2, two Zoltans, one bar lost" to { main, container ->
            guardedResult {
                val s = scenario(main, container, 2, 0, 2, { it.shields }) ?: return@guardedResult "no shields"
                s.sys.dealDamage(1, 0); s.rows += row("dmg", s.sys)
                repaired(s)
                zoltansBack(s, 2, "shields 2, two Zoltans, one bar lost")
                s.rows.joinToString(" / ")
            }
        },
        "shields 2, two Zoltans, saved and loaded while broken" to { main, container ->
            guardedResult {
                val s0 = scenario(main, container, 2, 0, 2, { it.shields }) ?: return@guardedResult "no shields"
                s0.sys.dealDamage(2, 0); s0.rows += row("dmg", s0.sys)
                val state = BrowserGameplayParityDiagnostics.reload(main, s0.state)
                if (state.isPaused) state.toggleQuickPause()
                val sys = state.player.shields!!
                val zs = state.player.crew.filterIsInstance<LivingCrew>().filter { it.room === sys.room && it.blueprint.name == "energy" }
                val s = Scenario(state, sys, zs, s0.rows)
                s.rows += row("loaded", sys)
                repaired(s)
                zoltansBack(s, 2, "shields 2, two Zoltans, saved and loaded while broken")
                s.rows.joinToString(" / ")
            }
        },
        "shields 2, two Zoltans, ionised while broken" to { main, container ->
            guardedResult {
                val s = scenario(main, container, 2, 0, 2, { it.shields }) ?: return@guardedResult "no shields"
                s.sys.dealDamage(2, 0); s.sys.dealDamage(0, 1); s.rows += row("dmg+ion", s.sys)
                repaired(s, 140f)
                watch(s, 12f)
                s.rows += row("ion over", s.sys)
                zoltansBack(s, 2, "shields 2, two Zoltans, ionised while broken")
                s.rows.joinToString(" / ")
            }
        },
        "shields 2, a Zoltan leaves and comes back" to { main, container ->
            guardedResult {
                val s = scenario(main, container, 2, 0, 2, { it.shields }) ?: return@guardedResult "no shields"
                val away = s.state.player.rooms.first { it.system == null }
                s.zoltans[0].jumpTo(away, ConstPoint.ZERO)
                watch(s, 4f); s.rows += row("out", s.sys)
                s.sys.dealDamage(2, 0); s.rows += row("dmg", s.sys)
                repaired(s)
                s.zoltans[0].setTargetRoom(s.sys.room!!)
                watch(s, 12f); s.rows += row("back", s.sys)
                zoltansBack(s, 2, "shields 2, a Zoltan leaves and comes back")
                s.rows.joinToString(" / ")
            }
        },
        "shields 2, a Zoltan dies" to { main, container ->
            guardedResult {
                val s = scenario(main, container, 2, 0, 2, { it.shields }) ?: return@guardedResult "no shields"
                s.sys.dealDamage(2, 0); s.rows += row("dmg", s.sys)
                s.zoltans[0].health = 0f
                repaired(s, 200f)
                // one Zoltan left: one bar, no layer
                zoltansBack(s, 1, "shields 2, a Zoltan dies")
                s.rows.joinToString(" / ")
            }
        },
        "engines 2, two Zoltans" to { main, container ->
            guardedResult {
                val s = scenario(main, container, 2, 0, 2, { it.engines }) ?: return@guardedResult "no engines"
                s.sys.dealDamage(2, 0); s.rows += row("dmg", s.sys)
                repaired(s)
                zoltansBack(s, 2, "engines 2, two Zoltans")
                s.rows.joinToString(" / ")
            }
        },
        "oxygen 2, two Zoltans" to { main, container ->
            guardedResult {
                val s = scenario(main, container, 2, 0, 2, { it.oxygen }, "oxygen") ?: return@guardedResult "no oxygen"
                s.sys.dealDamage(2, 0); s.rows += row("dmg", s.sys)
                repaired(s)
                zoltansBack(s, 2, "oxygen 2, two Zoltans")
                s.rows.joinToString(" / ")
            }
        },
        "medbay 2, two Zoltans" to { main, container ->
            guardedResult {
                val s = scenario(main, container, 2, 0, 2, { it.medbay }, "medbay") ?: return@guardedResult "no medbay"
                s.sys.dealDamage(2, 0); s.rows += row("dmg", s.sys)
                repaired(s)
                zoltansBack(s, 2, "medbay 2, two Zoltans")
                s.rows.joinToString(" / ")
            }
        },
        "cloaking 2, two Zoltans" to { main, container ->
            guardedResult {
                val s = scenario(main, container, 2, 0, 2, { it.cloaking }, "cloaking") ?: return@guardedResult "no cloaking slot"
                s.sys.dealDamage(2, 0); s.rows += row("dmg", s.sys)
                repaired(s)
                zoltansBack(s, 2, "cloaking 2, two Zoltans")
                s.rows.joinToString(" / ")
            }
        },
    )

    private fun guardedResult(body: () -> String): String {
        var out = ""
        guarded { out = body() }
        return out
    }
}
