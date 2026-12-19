package ftl.browser

import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.SystemButtonTooltip
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.game.touchCooldownMaskTop
import xyz.znix.xftl.hs.systems.HsArtillery
import xyz.znix.xftl.hs.systems.HsArtilleryButton
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.StandardTooltip
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.Artillery

/**
 * The artillery's cooldown bar: the artillery charges in (1.5 - 0.25 power) times its weapon's
 * cooldown, so its bar is tallest at one bar of power and shortest at four, and fills from the bottom as it charges.
 * Every mode, the Federation cruisers and (Multiverse) a ship with two artillery systems, each
 * artillery at power 0..4 and charge 0, 1/4, 1/2, 3/4 and full, plus a hacking pulse:
 * - mouse layout: ArtilleryBox::OnRender (1.6.14 0x4d9ec0) draws systemUI/button_artillery_<p>.png (p the power, 1
 *   unpowered) and a bar (int)(charge * (1.5 - 0.25 p) * 40) px high for the 40 s weapons (Hyperspace ArtilleryBarFix:
 *   floor(charge * 10 * (6 - p))), white, (207, 70, 253) while hacked; vanilla draws it white while hacked.
 * - touch layout: the box's cooldown bar is bar_<5 - p> (kept within 1..4; unpowered the tall one while charge drains,
 *   then none) with whole segments of the charge from the bottom, white, the hack colour while hacked.
 * - hover text: the artillery box describes its weapon (ArtillerySystem::GetOverrideTooltip 0x634c50: the weapon's
 *   <tooltip>, so the flak artillery's own words), and Hyperspace's aim button shows that tooltip with its hotkey line.
 */
internal object GameplayParityR32ArtyChecks {
    private val white = Colour.white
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
        val ships = listOf("PLAYER_SHIP_FED", "PLAYER_SHIP_FED_3", "PLAYER_SHIP_FLAGSHIP_3").filter { it in known }
        try {
            for (ship in ships) for (touch in listOf(false, true))
                case("$ship ${if (touch) "touch" else "mouse"}") { bars(main, container, ship, touch) }
            for (ship in ships) case("$ship tooltip") { tooltip(main, container, ship) }
        } finally {
            TouchMode.enabled = touchWas
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "r32 artillery bar: " + results.joinToString("; ")
    }

    /**
     * A hacking pulse on [art] as a landed drone's leaves it, or its end: iHackEffect 2 with bUnderAttack. The bar's colour
     * reads both (ArtilleryBox::OnRender 1.6.14 0x4d9ec0, its read at 0x4da441; Hyperspace ArtilleryBarFix), not SetHackingLevel alone.
     */
    private fun hack(art: xyz.znix.xftl.systems.Artillery, on: Boolean) {
        art.hsHackLevel = if (on) 2 else 0
        xyz.znix.xftl.hs.systems.HsSystemState.of(art).underAttack = if (on) true else null
    }

    private fun same(a: Colour, b: Colour) = Math.abs(a.r - b.r) < 0.01f && Math.abs(a.g - b.g) < 0.01f && Math.abs(a.b - b.b) < 0.01f
    private fun rgb(c: Colour) = "(${Math.round(c.r * 255)}, ${Math.round(c.g * 255)}, ${Math.round(c.b * 255)})"

    private fun bars(main: MainGame, container: GameContainer, ship: String, touch: Boolean): String {
        TouchMode.enabled = touch
        stage = "start"
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, ship)
        if (!state.isPaused) state.toggleQuickPause()
        val arts = state.player.artillery
        check(arts.isNotEmpty()) { "no artillery" }
        val graphics = BrowserEngine.diagnosticGraphics()
        var cases = 0
        for ((i, art) in arts.withIndex()) {
            art.energyLevels = 4
            val levels = ArrayList<Int>()
            for (p in 0..4) for (f in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) for (hacked in listOf(false, true)) {
                if (hacked && (f == 0f || p == 0)) continue
                stage = "artillery $i power $p charge $f${if (hacked) " hacked" else ""}"
                art.hsWritePowerSupplied(p)
                art.browserSetCharge(f)
                hack(art, hacked)
                main.render(container, graphics)
                val colour = if (hacked) HsArtillery.hackColour else white
                if (!touch) {
                    val drawn = art.browserBarDrawn ?: error("the box drew no bar")
                    val q = maxOf(p, 1)
                    check(drawn.image == "img/systemUI/button_artillery_$q.png") { "box picture ${drawn.image}, button_artillery_$q" }
                    val full = if (xyz.znix.xftl.hs.HS.active) 10f * (6 - q) else (1.5f - 0.25f * q) * art.browserWeapon.chargeTime
                    val want = if (xyz.znix.xftl.hs.HS.active) Math.floor((f * full).toDouble()).toInt() else (f * full).toInt()
                    check(drawn.height == want) { "bar ${drawn.height} px high, $want" }
                    check(same(drawn.colour, colour)) { "bar colour ${rgb(drawn.colour)}, ${rgb(colour)}" }
                    if (f == 1f && !hacked) levels += drawn.height
                } else {
                    val hud = state.shipUI.touch ?: error("no touch HUD")
                    val drawn = hud.diagnosticCooldownBars[art]
                    if (p == 0 && f == 0f) {
                        check(drawn == null) { "an unpowered, empty artillery shows a bar_${drawn?.first}" }
                        continue
                    }
                    drawn ?: error("no bar")
                    val level = if (p == 0) 4 else 5 - p
                    check(drawn.first == level) { "bar_${drawn.first}, bar_$level (tallest at one bar, shortest at four)" }
                    val mask = state.getImg("img/ipad/systemUI/bar_${level}_mask.png")
                    val top = touchCooldownMaskTop(level, f, mask.height)
                    check(drawn.second == top) { "mask from row ${drawn.second}, $top" }
                    if (f > 0f) check(same(drawn.third, colour)) { "mask colour ${rgb(drawn.third)}, ${rgb(colour)}" }
                    if (f == 1f && !hacked) levels += drawn.first
                }
                cases++
            }
            hack(art, false)
            // One to four bars: the bar gets smaller.
            val powered = levels.takeLast(4)
            check(powered.zipWithNext().all { (a, b) -> a > b }) { "artillery $i: full bar by power 1..4 $powered, not shrinking" }
        }
        stage = ""
        return "$ship ${if (touch) "touch" else "mouse"} ${arts.size} artillery, $cases cases"
    }

    /**
     * The screenshot probe (`arty-shots [ships]`): per ship, the touch phone canvas (2000 x 900) and the 1280 x 720 mouse
     * frame, each artillery set to the case's power and charge (cases `p<power>-f<percent>`, `-hack` with a hacking
     * pulse), paused; one JSON line per frame with the PNG.
     */
    fun shots(main: MainGame, container: GameContainer, args: List<String>): String {
        val known = main.gameContent.blueprintManager.blueprints.keys
        val ships = (args.firstOrNull()?.split(',') ?: listOf("PLAYER_SHIP_FED", "PLAYER_SHIP_FED_3", "PLAYER_SHIP_CEL")).filter { it in known }
        val graphics = BrowserEngine.diagnosticGraphics()
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val touchWas = TouchMode.enabled
        val canvasWas = TouchMode.canvasW
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        val rows = ArrayList<String>()
        // (power, charge, hacked) per artillery: the second artillery of a ship with two takes another state.
        val cases = ArrayList<List<Triple<Int, Float, Boolean>>>()
        for (p in 1..4) for (f in listOf(0f, 0.25f, 0.5f, 0.75f, 1f)) cases += listOf(Triple(p, f, false), Triple(5 - p, 1f - f, false))
        cases += listOf(Triple(0, 0f, false), Triple(0, 0f, false))
        cases += listOf(Triple(0, 0.5f, false), Triple(0, 0.5f, false))
        cases += listOf(Triple(2, 0.5f, true), Triple(3, 0.5f, true))
        try {
            for (touch in listOf(true, false)) {
                TouchMode.enabled = touch
                xyz.znix.xftl.game.HudLayout.reset()
                BrowserEngine.diagnosticFrameW = 0
                if (touch) {
                    val w = TouchMode.canvasWidthFor(2000, 900)
                    TouchMode.canvasW = w
                    BrowserEngine.diagnosticFrameW = w
                    BrowserEngine.diagnosticFrameH = TouchMode.HUD_H
                    BrowserCanvasShot.size(w, TouchMode.HUD_H)
                } else BrowserEngine.viewSize(1280, 720)
                for (ship in ships) {
                    val state = BrowserGameplayParityDiagnostics.fresh(main, container, ship)
                    repeat(3) { main.update(container, 0f); main.render(container, graphics) }
                    if (!state.isPaused) state.toggleQuickPause()
                    val arts = state.player.artillery
                    for (c in cases) {
                        for ((i, art) in arts.withIndex()) {
                            val (p, f, h) = c[minOf(i, c.size - 1)]
                            art.energyLevels = 4
                            art.hsWritePowerSupplied(p)
                            art.browserSetCharge(f)
                            hack(art, h)
                        }
                        repeat(2) { main.render(container, graphics) }
                        xyz.znix.xftl.rendering.DrawQueue.drain()
                        val (p, f, h) = c[0]
                        val name = "p$p-f${(f * 100).toInt()}" + (if (h) "-hack" else "")
                        rows += "{\"ship\":${BrowserDebug.quote(ship)},\"layout\":\"${if (touch) "touch-phone" else "mouse-1280"}\",\"case\":\"$name\"," +
                            "\"arty\":${arts.size},\"png\":${BrowserDebug.quote(BrowserCanvasShot.png())}}"
                    }
                    for (art in arts) hack(art, false)
                }
            }
        } finally {
            BrowserEngine.diagnosticFrameW = 0
            xyz.znix.xftl.game.HudLayout.reset()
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

    private fun tooltip(main: MainGame, container: GameContainer, ship: String): String {
        TouchMode.enabled = false
        stage = "start"
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, ship)
        val out = ArrayList<String>()
        for ((i, art) in state.player.artillery.withIndex()) {
            stage = "artillery $i"
            val own = art.browserWeapon.type.tooltipText?.let { state.translator[it] } ?: ""
            if (own.isEmpty()) { out += "a$i no weapon tooltip"; continue }
            val text = SystemButtonTooltip(state, art).getText()
            check(text.startsWith(own)) { "the box's text starts '${text.lineSequence().first()}', the weapon's tooltip is '$own'" }
            if (xyz.znix.xftl.hs.HS.active && i < 4) {
                val button = HsArtilleryButton(state, art, ConstPoint(100, 600))
                val hover = (button.tooltip as? StandardTooltip)?.getText() ?: error("the aim button has no text tooltip")
                val key = state.getButtonNameForHotkey("aim_artillery${i + 1}", "")
                val want = own + "\n" + state.translator["hotkey"].replace("\\1", key)
                check(hover == want) { "aim button text '${hover.replace("\n", "/")}', '${want.replace("\n", "/")}'" }
            }
            out += "a$i"
        }
        stage = ""
        return "$ship tooltip ${out.joinToString(" ")}"
    }
}
