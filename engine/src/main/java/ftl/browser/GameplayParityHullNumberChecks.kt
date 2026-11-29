package ftl.browser

import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.render.HsHullNumbers
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.NativeFonts
import xyz.znix.xftl.sys.GameContainer
import kotlin.math.abs

/**
 * The target box's hull number (player report r28-2, "Health HP number is misaligned", Android), every mode:
 * - vanilla: 1.6.14 draws none (CombatControl::RenderTarget 0x578950 prints only the class and relationship; native
 *   capture u3v-a): no pixel of either layout's box changes when the number is hidden.
 * - Hyperspace, mouse layout: CombatControl::RenderTarget (HullNumbers.cpp) prints `enemyText` (`bossText`) at its x and
 *   y in the 1280 x 720 frame, centred (MV and HS both say align="center"), in the box image's number field, red
 *   (1, 0.2, 0.2) for a hostile ship; a `language` entry for TextLibrary::currentLanguage wins (HS's es, it and ja
 *   entries, for those languages' own box images). The number is found as the pixels that change when it is hidden.
 * - Hyperspace, touch layout (the box has no title strip, so no number field): the number stands after the HULL label,
 *   centred on the label's art, inside the box, at every focus and on a 4:3, an S23 Ultra (3088 x 1440) and a 2.2:1 phone
 *   canvas, clear of the hull bar under the label. Before the fix it kept the mouse layout's offset from the box corner
 *   and floated on the box's top frame.
 */
internal object GameplayParityHullNumberChecks {
    /** Touch canvases: 4:3 (the HUD block alone), a Galaxy S23 Ultra (3088 x 1440) and a 2400 x 1080 phone. */
    private val canvases = listOf("4x3" to 1024, "s23u" to TouchMode.canvasWidthFor(3088, 1440), "2.2x1" to TouchMode.canvasWidthFor(2400, 1080))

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
        try {
            case("mouse") { mouse(main, container, graphics, null) }
            if (HS.active) {
                val loc = HsHullNumbers.config().enemyLoc.keys.sorted().firstOrNull()
                if (loc != null) case("mouse-$loc") { mouse(main, container, graphics, loc) }
            }
            case("touch") { touch(main, container, graphics) }
        } finally {
            TouchMode.enabled = touch
            TouchMode.canvasW = canvasW
            HsHullNumbers.diagnosticHide = false
            if (xyz.znix.xftl.Languages.current != "en") xyz.znix.xftl.game.LanguageSwitch.apply(main, "en", persist = false)
            BrowserEngine.resetInput()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "hull number ok: " + results.joinToString(", ")
    }

    /** A paused fight with a pirate, the target box drawn. */
    private fun fight(main: MainGame, container: GameContainer): InGameState {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        repeat(4) { state.updateGameState(0.05f) }
        state.shipUI.diagnosticCloseWindow()
        if (!state.isPaused) state.toggleQuickPause()
        val enemy = state.enemy ?: error("no enemy")
        enemy.health = minOf(enemy.maxHealth, 12)
        return state
    }

    /**
     * The number's pixels in the rectangle ([x0], [y0], [w], [h]) of the screen: those that change when it is hidden, as
     * (left, top, right, bottom, red, count, on the hull bar) in screen pixels, or null; the last counts those that cover
     * the hull bar's green. The rectangle is the box's top part, clear of
     * the ships (their shields and engines move from frame to frame).
     */
    private fun number(main: MainGame, container: GameContainer, graphics: Graphics, x0: Int, y0: Int, w: Int, h: Int): IntArray? {
        HsHullNumbers.diagnosticHide = false
        main.render(container, graphics)
        val shown = BrowserPixels.read(x0, y0, w, h)
        HsHullNumbers.diagnosticHide = true
        main.render(container, graphics)
        val hidden = BrowserPixels.read(x0, y0, w, h)
        HsHullNumbers.diagnosticHide = false
        main.render(container, graphics)
        check(BrowserPixels.read(x0, y0, w, h).contentEquals(shown)) { "two renders of the same state differ in $x0,$y0 ${w}x$h" }
        var l = Int.MAX_VALUE; var t = Int.MAX_VALUE; var r = -1; var b = -1; var red = 0; var n = 0; var onBar = 0
        for (i in shown.indices step 4) {
            val d = abs(shown[i].toInt() - hidden[i].toInt()) + abs(shown[i + 1].toInt() - hidden[i + 1].toInt()) +
                abs(shown[i + 2].toInt() - hidden[i + 2].toInt())
            if (d <= 6) continue
            val p = i / 4
            val x = x0 + p % w
            val y = y0 + p / w
            l = minOf(l, x); t = minOf(t, y); r = maxOf(r, x); b = maxOf(b, y); n++
            val sr = shown[i].toInt() and 255
            val sg = shown[i + 1].toInt() and 255
            if (sr > 200 && sg < 90) red++
            // The hull bar (Constants.SHIP_HEALTH_HIGH, 120 255 120) under the number.
            if ((hidden[i + 1].toInt() and 255) > 200 && (hidden[i].toInt() and 255) < 160) onBar++
        }
        return if (n == 0) null else intArrayOf(l, t, r, b, red, n, onBar)
    }

    private fun mouse(main: MainGame, container: GameContainer, graphics: Graphics, language: String?): String {
        TouchMode.enabled = false
        if (language != null) xyz.znix.xftl.game.LanguageSwitch.apply(main, language, persist = false)
        try {
            fight(main, container)
            // The mouse layout's box: its title strip and the bars under it (CombatControl's box at x 872, y 45).
            val box = number(main, container, graphics, 860, 30, 420, 90)
            if (!HS.active) {
                check(box == null) { "vanilla: the target box changed in ${box!![5]} pixels without a hull number" }
                return "mouse: none (vanilla)"
            }
            val c = HsHullNumbers.config()
            val i = (if (language != null) c.enemyLoc[language] else null) ?: c.enemy
            check(box != null) { "no hull number drawn" }
            val centre = (box[0] + box[2]) / 2f
            val spec = NativeFonts.spec(i.type)
            // HullNumbers::PrintAlignment: easy_printCenter, easy_printRightAlign or easy_print at x.
            val placed = when (i.align) {
                "center" -> abs(centre - i.x) <= 2f
                "right" -> abs(box[2] + 1 - i.x) <= 2
                else -> abs(box[0] - i.x) <= 2
            }
            check(placed) { "number at x ${box[0]}..${box[2]}, not ${i.align} at ${i.x}, language ${language ?: "en"}" }
            // y is the top of the line (freetype's print); a glyph may stand a few pixels above it (num_font's digits: 2).
            check(box[1] >= i.y - 4 && box[3] <= i.y + spec.lineHeight) { "number rows ${box[1]}..${box[3]}, not in ${i.y - 4}..${i.y + spec.lineHeight}" }
            check(box[4] * 2 > box[5]) { "a hostile ship's number is not red (${box[4]} of ${box[5]} pixels)" }
            return "mouse${language?.let { " $it" } ?: ""}: centred at ${centre.toInt()},${box[1]}"
        } finally {
            if (language != null) xyz.znix.xftl.game.LanguageSwitch.apply(main, "en", persist = false)
        }
    }

    private fun touch(main: MainGame, container: GameContainer, graphics: Graphics): String {
        TouchMode.enabled = true
        val out = ArrayList<String>()
        for ((name, w) in canvases) {
            TouchMode.canvasW = w
            val state = fight(main, container)
            val hud = state.shipUI.touch ?: error("no touch HUD")
            for (onPlayer in listOf(false, true)) {
                hud.diagnosticFocus(onPlayer)
                // The touch box from its top frame to below the HULL bar, on the screen.
                val rect = hud.targetBox(state.enemy!!.isUsingBossUI)
                val x0 = (TouchMode.hudX + rect[0] - 8).coerceIn(0, 1279)
                val x1 = (TouchMode.hudX + rect[0] + rect[2] + 8).coerceIn(x0 + 1, 1280)
                val box = number(main, container, graphics, x0, (rect[1] - 8).coerceAtLeast(0), x1 - x0, 80)
                val where = "$name ${if (onPlayer) "small" else "large"} box"
                if (!HS.active) {
                    check(box == null) { "vanilla $where: the target box changed in ${box!![5]} pixels without a hull number" }
                    continue
                }
                check(box != null) { "$where: no hull number drawn" }
                val hudX = TouchMode.hudX
                val label = state.enemyShipUI?.diagnosticHullLabel ?: error("$where: no HULL label")
                val labelRight = hudX + label[2]
                val boxL = hudX + rect[0]; val boxT = rect[1]; val boxR = boxL + rect[2]
                check(box[0] > labelRight && box[0] <= labelRight + 8) {
                    "$where: the number starts at x ${box[0]}, not right after the HULL label (ends at $labelRight)"
                }
                // Centred on the label's drawn art (rounded to a whole pixel, glyph edges may be half covered).
                val middle = (box[1] + box[3]) / 2f
                val labelMiddle = (label[1] + label[3] - 1) / 2f
                check(abs(middle - labelMiddle) <= 1.5f) { "$where: the number's rows ${box[1]}..${box[3]} are not centred on the HULL label's ${label[1]}..${label[3] - 1}" }
                check(box[1] > boxT + 4 && box[2] < boxR - 4) { "$where: the number ${box[0]}..${box[2]} x ${box[1]}..${box[3]} is not inside the box $boxL..$boxR from $boxT" }
                check(box[6] == 0) { "$where: the number covers the hull bar in ${box[6]} pixels (rows ${box[1]}..${box[3]})" }
                check(box[4] * 2 > box[5]) { "$where: a hostile ship's number is not red (${box[4]} of ${box[5]} pixels)" }
                out += "$where at +${box[0] - labelRight},${box[1] - label[1]}"
            }
        }
        return if (HS.active) "touch: " + out.joinToString("; ") else "touch: none (vanilla)"
    }

    /**
     * Evidence probe (`hsRuntimeProbe("hull-shots")`): the frame of each case above as a PNG data URL, with its name,
     * JSON lines. Not part of the check.
     */
    fun shots(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val rows = ArrayList<String>()
        val touch = TouchMode.enabled
        val canvasW = TouchMode.canvasW
        fun shot(name: String) {
            main.render(container, graphics)
            xyz.znix.xftl.rendering.DrawQueue.drain()
            rows += "{\"name\":${BrowserDebug.quote(name)},\"hudX\":${if (TouchMode.enabled) TouchMode.hudX else 0},\"png\":${BrowserDebug.quote(BrowserCanvasShot.png())}}"
        }
        try {
            TouchMode.enabled = false
            fight(main, container)
            shot("mouse-en")
            if (HS.active) for (loc in HsHullNumbers.config().enemyLoc.keys.sorted()) {
                xyz.znix.xftl.game.LanguageSwitch.apply(main, loc, persist = false)
                fight(main, container)
                shot("mouse-$loc")
                xyz.znix.xftl.game.LanguageSwitch.apply(main, "en", persist = false)
            }
            TouchMode.enabled = true
            for ((name, w) in canvases) {
                TouchMode.canvasW = w
                val state = fight(main, container)
                val hud = state.shipUI.touch ?: error("no touch HUD")
                hud.diagnosticFocus(false); shot("touch-$name-large")
                hud.diagnosticFocus(true); shot("touch-$name-small")
            }
        } finally {
            TouchMode.enabled = touch
            TouchMode.canvasW = canvasW
            if (xyz.znix.xftl.Languages.current != "en") xyz.znix.xftl.game.LanguageSwitch.apply(main, "en", persist = false)
        }
        return rows.joinToString("\n")
    }
}
