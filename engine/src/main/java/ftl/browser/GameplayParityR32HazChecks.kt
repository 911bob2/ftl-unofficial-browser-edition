package ftl.browser

import xyz.znix.xftl.environment.PulsarEnvironment
import xyz.znix.xftl.environment.SunEnvironment
import xyz.znix.xftl.game.FlagshipBoss
import xyz.znix.xftl.game.HudLayout
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.game.TouchRouter
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.StandardTooltip
import xyz.znix.xftl.sector.Beacon
import xyz.znix.xftl.sys.GameContainer
import kotlin.math.abs

/**
 * Round 32 (environment hazards, the user's ion storm on an Android phone): SpaceStatus on the touch layout.
 *
 * - The hazard icons and DANGER! stand in the middle of the touch spot (between the top row and the options button):
 *   a storm's nebula and storm icons 36 px either side of it, the text under their middle. The touch layout drew the
 *   desktop's row, whose first icon is on the spot, so the pair and the text stood 36 px right of it.
 * - SOLAR FLARE / ION PULSE IMMINENT (the 5 s before a flare or pulse) is drawn on the touch layout too, centred at
 *   x 243 under the status bar with its top at y 124, and the flagship's POWER SURGE DETECTED with WARNING! at (255, 130).
 *   The touch layout drew neither; the desktop's stays at (825, 30) and (692, 84).
 * - A finger held on a hazard icon shows its tooltip, hanging still 80 px left of the icon's box middle as it stood
 *   before the row was centred, 20 px under the boxes (y 90).
 */
internal object GameplayParityR32HazChecks {
    /** Touch canvases: a 4:3 tablet (the HUD block alone) and a 2000 x 900 phone (the user's). */
    private val canvases = listOf("4x3" to TouchMode.canvasWidthFor(2048, 1536), "2000x900" to TouchMode.canvasWidthFor(2000, 900))

    fun run(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val results = ArrayList<String>()
        val failures = ArrayList<String>()
        fun case(name: String, block: () -> String) {
            try {
                results += block()
            } catch (e: Throwable) {
                failures += "$name: " + (e.message ?: e::class.simpleName)
            }
        }
        val touch = TouchMode.enabled
        val canvasW = TouchMode.canvasW
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        try {
            case("mouse countdown") { mouseCountdown(main, container, graphics) }
            for ((name, w) in canvases) {
                case("$name storm") { touchRow(main, container, graphics, name, w, Beacon.EnvironmentType.ION_STORM) }
                case("$name nebula") { touchRow(main, container, graphics, name, w, Beacon.EnvironmentType.NEBULA) }
                case("$name tooltip") { touchTip(main, container, graphics, name, w) }
                case("$name flare") { touchCountdown(main, container, graphics, name, w, Beacon.EnvironmentType.SUN) }
            }
            case("2000x900 pulse") { touchCountdown(main, container, graphics, "2000x900", canvases[1].second, Beacon.EnvironmentType.PULSAR) }
            case("2000x900 surge") { touchSurge(main, container, graphics, canvases[1].second) }
            case("mouse flash") { flash(main, container, graphics, 0) }
            case("4x3 flash") { flash(main, container, graphics, canvases[0].second) }
            // the same in Settings > Screen's Wide and Custom (the player's phone was in Wide)
            GameplayParityR32LayoutChecks.cases(main, container, graphics) { name, block -> case(name, block) }
        } finally {
            GameplayParityR32LayoutChecks.restore(main)
            TouchMode.enabled = touch
            TouchMode.canvasW = canvasW
            HudLayout.reset()
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserCanvasShot.size(shotWas[0], shotWas[1])
            BrowserEngine.resetInput()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "r32 hazards ok: " + results.joinToString(", ")
    }

    /** A game at the start beacon (updated only with no time passing), in the touch layout on a canvas [w] wide when [w] > 0, else the mouse layout. */
    private fun game(main: MainGame, container: GameContainer, w: Int): InGameState {
        TouchMode.enabled = w > 0
        if (w > 0) TouchMode.canvasW = w
        HudLayout.reset()
        BrowserEngine.viewSize(1280, 720)
        BrowserCanvasShot.size(1280, 720)
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        state.shipUI.diagnosticCloseWindow()
        return state
    }

    private fun environment(state: InGameState, type: Beacon.EnvironmentType) {
        val beacon = state.currentBeacon
        beacon.debugSetEnvironment(type.create(state, beacon))
    }

    private fun frames(main: MainGame, container: GameContainer, graphics: Graphics) {
        repeat(3) { main.update(container, 0f); main.render(container, graphics) }
    }

    /** The bounds (left, top, right, bottom, count) of the pixels that differ between two reads, or null. */
    private fun diff(a: ByteArray, b: ByteArray, x0: Int, y0: Int, w: Int): IntArray? {
        var l = Int.MAX_VALUE; var t = Int.MAX_VALUE; var r = -1; var bt = -1; var n = 0
        for (i in a.indices step 4) {
            val d = abs((a[i].toInt() and 255) - (b[i].toInt() and 255)) + abs((a[i + 1].toInt() and 255) - (b[i + 1].toInt() and 255)) + abs((a[i + 2].toInt() and 255) - (b[i + 2].toInt() and 255))
            if (d <= 6) continue
            val p = i / 4
            val x = x0 + p % w
            val y = y0 + p / w
            l = minOf(l, x); t = minOf(t, y); r = maxOf(r, x); bt = maxOf(bt, y); n++
        }
        return if (n == 0) null else intArrayOf(l, t, r, bt, n)
    }

    /** The icons (and DANGER!, where the data has a text) centred on the touch spot. */
    private fun touchRow(main: MainGame, container: GameContainer, graphics: Graphics, name: String, w: Int, type: Beacon.EnvironmentType): String {
        val state = game(main, container, w)
        environment(state, type)
        frames(main, container, graphics)
        val spot = state.shipUI.diagnosticTouchHazardSpot
        val x0 = (spot - 110).coerceIn(0, 1279)
        val x1 = (spot + 110).coerceIn(x0 + 1, 1280)
        // what the row adds to the frame (a mod's own icon art, as Multiverse's, need not be red)
        state.shipUI.diagnosticNoHazardRow = true
        main.render(container, graphics)
        val offIcons = BrowserPixels.read(x0, 0, x1 - x0, 50)
        val offText = BrowserPixels.read(x0, 52, x1 - x0, 48)
        state.shipUI.diagnosticNoHazardRow = false
        main.render(container, graphics)
        val icons = diff(offIcons, BrowserPixels.read(x0, 0, x1 - x0, 50), x0, 0, x1 - x0)
            ?: error("$type: no hazard icon drawn near x $spot")
        val iconMiddle = (icons[0] + icons[2]) / 2f
        check(abs(iconMiddle - spot) <= 3f) { "$type: the icons span x ${icons[0]}..${icons[2]} (middle $iconMiddle), the spot is $spot" }
        val width = icons[2] - icons[0]
        val pair = type == Beacon.EnvironmentType.ION_STORM
        // one icon (with any shadow of DANGER! over it) is at most 81 px wide; a pair is wider
        check(if (pair) width in 100..143 else width in 28..80) { "$type: the icons span ${width + 1} px (x ${icons[0]}..${icons[2]}, y ${icons[1]}..${icons[3]})" }
        var text = "no text in this data"
        if (state.translator["warning_environment_danger"].isNotEmpty()) {
            val t = diff(offText, BrowserPixels.read(x0, 52, x1 - x0, 48), x0, 52, x1 - x0) ?: error("$type: no DANGER! under the icons")
            val textMiddle = (t[0] + t[2]) / 2f
            check(abs(textMiddle - spot) <= 3f) { "$type: DANGER! spans x ${t[0]}..${t[2]} (middle $textMiddle), the spot is $spot" }
            text = "text ${t[0]}..${t[2]} x ${t[1]}..${t[3]}"
        }
        return "$name ${type.name.lowercase()}: icons ${icons[0]}..${icons[2]} x ${icons[1]}..${icons[3]} on $spot, $text"
    }

    /** A finger held on each icon of a storm: its tooltip, hanging still from the icon's box. */
    private fun touchTip(main: MainGame, container: GameContainer, graphics: Graphics, name: String, w: Int): String {
        val state = game(main, container, w)
        environment(state, Beacon.EnvironmentType.ION_STORM)
        frames(main, container, graphics)
        val hud = state.shipUI.touch ?: error("no touch HUD")
        val spot = state.shipUI.diagnosticTouchHazardSpot
        val mouse = TouchRouter.Mouse { _, _, _, _ -> }
        var time = 1000L
        val out = ArrayList<String>()
        for ((i, key) in listOf("nebula", "storm").withIndex()) {
            val x = spot - 36 + 72 * i
            TouchRouter.route(hud, null, TouchRouter.DOWN, 0, x, 30, time, mouse)
            time += 100
            TouchRouter.route(hud, null, TouchRouter.MOVE, 0, x + 1, 31, time, mouse)
            val tip = hud.diagnosticStatusTip
            time += 100
            TouchRouter.route(hud, null, TouchRouter.UP, 0, x + 1, 31, time, mouse)
            var n = 0
            while (TouchRouter.afterStep() && n++ < 4) Unit
            time += 500
            check(tip is StandardTooltip && tip.getText() == state.translator["tooltip_$key"]) {
                "a finger on the $key icon at x $x shows ${(tip as? StandardTooltip)?.getText()?.take(40) ?: tip}"
            }
            val st = tip as xyz.znix.xftl.game.PlayerShipUI.StaticTooltip
            check(st.x == spot + 72 * i - 80 && st.y == 90) { "the $key tooltip hangs at ${st.x},${st.y}, not ${spot + 72 * i - 80},90" }
        }
        // a finger past the icons shows none
        TouchRouter.route(hud, null, TouchRouter.DOWN, 0, spot + 120, 30, time, mouse)
        val none = hud.diagnosticStatusTip
        TouchRouter.route(hud, null, TouchRouter.UP, 0, spot + 120, 30, time + 100, mouse)
        var n = 0
        while (TouchRouter.afterStep() && n++ < 4) Unit
        check(none == null) { "a finger right of the icons shows ${(none as? StandardTooltip)?.getText()?.take(40)}" }
        out += "nebula and storm"
        return "$name tooltips: " + out.joinToString()
    }

    /** Two renders with the hazard's flash [far] and 3 s away: what differs is the countdown message. */
    private fun countdown(main: MainGame, container: GameContainer, graphics: Graphics, state: InGameState, type: Beacon.EnvironmentType,
                          x0: Int, y0: Int, w: Int, h: Int): IntArray? {
        environment(state, type)
        frames(main, container, graphics)
        val env = state.currentBeacon.getEnvironment(state)
        fun set(seconds: Float) = when (env) {
            is SunEnvironment -> env.diagnosticFlareIn(seconds)
            is PulsarEnvironment -> env.diagnosticPulseIn(seconds)
            else -> error("$type made ${env.javaClass.simpleName}")
        }
        set(20f)
        main.render(container, graphics)
        val off = BrowserPixels.read(x0, y0, w, h)
        set(3f)
        main.render(container, graphics)
        val on = BrowserPixels.read(x0, y0, w, h)
        return diff(off, on, x0, y0, w)
    }

    private fun placed(what: String, box: IntArray?, centreX: Int, top: Int): String {
        box ?: error("$what: no message drawn")
        val middle = (box[0] + box[2]) / 2f
        check(abs(middle - centreX) <= 4f) { "$what: the message spans x ${box[0]}..${box[2]} (middle $middle), not centred on $centreX" }
        check(box[1] in top - 10..top + 8 && box[3] - box[1] >= 24) { "$what: the message's rows ${box[1]}..${box[3]}, its top not at $top" }
        return "${box[0]}..${box[2]} x ${box[1]}..${box[3]}"
    }

    /** The desktop's countdown stays at (825, 30). */
    private fun mouseCountdown(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val state = game(main, container, 0)
        val box = countdown(main, container, graphics, state, Beacon.EnvironmentType.SUN, 645, 10, 360, 110)
        return "mouse flare " + placed("mouse flare", box, 825, 30)
    }

    private fun touchCountdown(main: MainGame, container: GameContainer, graphics: Graphics, name: String, w: Int, type: Beacon.EnvironmentType): String {
        val state = game(main, container, w)
        val x = TouchMode.hudX + 243
        val box = countdown(main, container, graphics, state, type, x - 170, 100, 340, 120)
        return "$name ${type.name.lowercase()} " + placed("$name $type", box, x, 124)
    }

    /** The flagship (stage 2) with its power surge 30 s and then 3 s away: POWER SURGE DETECTED under WARNING!. */
    private fun touchSurge(main: MainGame, container: GameContainer, graphics: Graphics, w: Int): String {
        val state = game(main, container, w)
        val sector = state.gameMap.generateSector(state.gameMap.sectors[7].first(), state)
        val boss = sector.bosses.filterIsInstance<FlagshipBoss>().first()
        boss.stage = 2
        state.currentBeacon = boss.beacon!!
        if (state.enemy == null) check(state.browserSpawnBossHere()) { "Flagship did not spawn" }
        state.shipUI.diagnosticDialogue?.selectOption(0)
        state.shipUI.diagnosticCloseWindow()
        frames(main, container, graphics)
        val x = TouchMode.hudX + HudLayout.dx(HudLayout.Group.STATUS) + 255
        val y = HudLayout.dy(HudLayout.Group.STATUS) + 130
        boss.diagnosticSurgeIn(30f)
        main.render(container, graphics)
        val off = BrowserPixels.read(x - 170, y - 10, 340, 130)
        boss.diagnosticSurgeIn(3f)
        main.render(container, graphics)
        val on = BrowserPixels.read(x - 170, y - 10, 340, 130)
        boss.diagnosticSurgeIn(30f)
        return "surge " + placed("power surge", diff(off, on, x - 170, y - 10, 340), x, y)
    }

    /**
     * The solar flare's flash at its peak is centred on the screen: the mouse layout's 1280 x 720 at x 640, the 4:3 touch
     * canvas (1024 wide) at x 512. Measured as the flash's own alpha against the frame without it (the red channel, the
     * flare's 248), weighted by its square over rows 150..450 of the screen's width.
     */
    private fun flash(main: MainGame, container: GameContainer, graphics: Graphics, w: Int): String {
        val state = game(main, container, w)
        environment(state, Beacon.EnvironmentType.SUN)
        frames(main, container, graphics)
        val sun = state.currentBeacon.getEnvironment(state) as SunEnvironment
        val width = if (w > 0) w else 1280
        val want = width / 2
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
            val a = ((r1 - r0) / (248.0 - r0)).coerceIn(0.0, 1.0)
            val x = (i / 4) % width
            num += a * a * x
            den += a * a
        }
        check(den > 0.0) { "no flash drawn" }
        val middle = num / den
        check(abs(middle - want) <= 14.0) { "the flash's middle at x ${middle.toInt()}, the screen's at $want" }
        return "${if (w > 0) "touch $w" else "mouse"} flash middle ${middle.toInt()}"
    }

    /** Frames of the cases above for the report (hsRuntimeProbe "r32-haz"): name and PNG per row. */
    fun shots(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val rows = ArrayList<String>()
        val touch = TouchMode.enabled
        val canvasW = TouchMode.canvasW
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        fun shot(name: String) {
            main.render(container, graphics)
            xyz.znix.xftl.rendering.DrawQueue.drain()
            rows += "{\"name\":${BrowserDebug.quote(name)},\"png\":${BrowserDebug.quote(BrowserCanvasShot.png())}}"
        }
        try {
            for ((name, w) in listOf("mouse" to 0) + canvases) {
                val state = game(main, container, w)
                environment(state, Beacon.EnvironmentType.ION_STORM)
                frames(main, container, graphics)
                shot("$name-storm")
                environment(state, Beacon.EnvironmentType.SUN)
                frames(main, container, graphics)
                (state.currentBeacon.getEnvironment(state) as SunEnvironment).diagnosticFlareIn(3f)
                shot("$name-flare")
                (state.currentBeacon.getEnvironment(state) as SunEnvironment).diagnosticFlareIn(0.01f)
                shot("$name-flash")
            }
        } finally {
            TouchMode.enabled = touch
            TouchMode.canvasW = canvasW
            HudLayout.reset()
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserCanvasShot.size(shotWas[0], shotWas[1])
        }
        return rows.joinToString("\n")
    }
}
