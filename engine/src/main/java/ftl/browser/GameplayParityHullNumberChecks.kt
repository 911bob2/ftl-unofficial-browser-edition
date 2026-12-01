package ftl.browser

import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.HudLayout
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
 * The target box's hull number (player reports r28-2, "Health HP number is misaligned", and r31, "the 13 HP is misaligned
 * again", Android), every mode:
 * - vanilla: 1.6.14 draws none (CombatControl::RenderTarget 0x578950 prints only the class and relationship; native
 *   capture u3v-a): no pixel of either layout's box changes when the number is hidden.
 * - Hyperspace, mouse layout: CombatControl::RenderTarget (HullNumbers.cpp) prints `enemyText` (`bossText`) at its x and
 *   y in the 1280 x 720 frame, centred (MV and HS both say align="center"), in the box image's number field, red
 *   (1, 0.2, 0.2) for a hostile ship; a `language` entry for TextLibrary::currentLanguage wins (HS's es, it and ja
 *   entries, for those languages' own box images). The number is found as the pixels that change when it is hidden.
 *   In the boss frame (the Flagship Constructions, [BOSSES], when drawn in it) the digits' bounds equal the HS oracle's
 *   (r31s-f2/f3) within a pixel: `bossText` in the title field right of "TARGET".
 * - Hyperspace, touch layout (the box has no title strip, so no number field): the number stands after the HULL label,
 *   centred on the label's tab (its drawn rows, measured in the frame: 12), within the tab's rows or, for digits taller
 *   than the tab (HS's num_font: 14 rows), over its top and bottom by the same row, with at least two clear rows above
 *   the hull bar; inside the box, red. Every screen layout (Original, Wide, Custom) on a 4:3 tablet, an S23 Ultra
 *   (3088 x 1440) and a 2000 x 900 phone canvas, both focus states; at the phone in Wide every language, and the
 *   Flagship Constructions (the game's BOSS_SPECIAL, Multiverse's boss) in each layout. The tab must show (nothing else
 *   drawn over it); where the language's font for the number's type is the size-by-ID fallback only a speck may change,
 *   as the original prints (named in the result). Before r28 it kept the mouse layout's
 *   offset from the box corner and floated on the box's top frame; r28 centred it on 14 rows, two of them below the
 *   tab, so it sat 2 rows (num_font) or 1 row (Multiverse's type 3) below the tab.
 */
internal object GameplayParityHullNumberChecks {
    /** Touch canvases: a 4:3 tablet (the HUD block alone), a Galaxy S23 Ultra (3088 x 1440) and a 2000 x 900 phone. */
    private val canvases = listOf("4x3" to TouchMode.canvasWidthFor(2048, 1536), "s23u" to TouchMode.canvasWidthFor(3088, 1440),
        "2000x900" to TouchMode.canvasWidthFor(2000, 900))

    /**
     * Custom: the target box off its Wide place, at the right below the top buttons, where at every canvas and focus
     * nothing else covers its HULL label (lower down the player's ship does on a 4:3 canvas).
     */
    private const val CUSTOM = "enemy:1,0,-30,100"

    /**
     * The bosses of the r31 report's kind, drawn at the phone canvas when the data has them: the game's own Flagship
     * Construction (the blueprint BOSS_SPECIAL) and Multiverse's (a ship event, one of its <bossShip>s: the boss box).
     */
    private val BOSSES = listOf("BOSS_SPECIAL", "SHIP_FLASHSHIP_CONSTRUCTION")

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
            case("mouse") { mouse(main, container, graphics, null) }
            if (HS.active) {
                val loc = HsHullNumbers.config().enemyLoc.keys.sorted().firstOrNull()
                if (loc != null) case("mouse-$loc") { mouse(main, container, graphics, loc) }
            }
            if (HS.active) case("mouse-boss") { mouseBoss(main, container, graphics) }
            case("touch") { touch(main, container, graphics) }
        } finally {
            TouchMode.enabled = touch
            TouchMode.canvasW = canvasW
            HudLayout.reset()
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserCanvasShot.size(shotWas[0], shotWas[1])
            HsHullNumbers.diagnosticHide = false
            if (xyz.znix.xftl.Languages.current != "en") xyz.znix.xftl.game.LanguageSwitch.apply(main, "en", persist = false)
            BrowserEngine.resetInput()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "hull number ok: " + results.joinToString(", ")
    }

    /** A paused fight with a pirate, the target box drawn, the enemy at [hull] (or its most). */
    private fun fight(main: MainGame, container: GameContainer, hull: Int = 12): InGameState {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        spawn(state, "PIRATE", hull)
        return state
    }

    /** A hostile [ship]: a ship event's name, or else a blueprint (as the console's LOAD <blueprint> 0). */
    private fun spawn(state: InGameState, ship: String, hull: Int) {
        val spec = if (state.eventManager.hasShip(ship)) state.eventManager.getShip(ship)
        else xyz.znix.xftl.shipgen.EnemyShipSpec(org.jdom2.Element("ship").setAttribute("name", "").setAttribute("auto_blueprint", ship),
            state.blueprintManager, state.eventManager)
        state.debugSpawnShip(spec, Difficulty.NORMAL, 0, 71)
        repeat(4) { state.updateGameState(0.05f) }
        state.shipUI.diagnosticCloseWindow()
        if (!state.isPaused) state.toggleQuickPause()
        val enemy = state.enemy ?: error("no enemy")
        enemy.health = minOf(enemy.maxHealth, hull)
    }

    /**
     * The number's pixels in the rectangle ([x0], [y0], [w], [h]) of the screen: those that change when it is hidden, as
     * (left, top, right, bottom, red, count, on the hull bar) in screen pixels, or null; the last counts those that cover
     * the hull bar's green. The rectangle is the box's top part, clear of
     * the ships (their shields and engines move from frame to frame).
     */
    private fun number(main: MainGame, container: GameContainer, graphics: Graphics, x0: Int, y0: Int, w: Int, h: Int,
                       hiddenOut: Array<ByteArray?>? = null): IntArray? {
        HsHullNumbers.diagnosticHide = false
        main.render(container, graphics)
        val shown = BrowserPixels.read(x0, y0, w, h)
        HsHullNumbers.diagnosticHide = true
        main.render(container, graphics)
        val hidden = BrowserPixels.read(x0, y0, w, h)
        if (hiddenOut != null) hiddenOut[0] = hidden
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

    /**
     * The original's number in the boss frame, mouse layout (HS oracle r31s-f2 and r31s-f3, 1280 x 720: the Flagship
     * Constructions at full hull): `bossText` (864, 16), in the frame's title field right of "TARGET". Bounds of the
     * digits by font type and hull: num_font "10" 856..871 x 14..27; Multiverse's type 3 "10" 857..872 x 17..27 and
     * "15" 857..871 x 17..27.
     */
    private val bossOracle = mapOf((0 to 10) to intArrayOf(856, 14, 871, 27), (3 to 10) to intArrayOf(857, 17, 872, 27),
        (3 to 15) to intArrayOf(857, 17, 871, 27))

    /** Each of [BOSSES] the data has and draws in the boss frame, at the oracle's hull: the number where the original's is. */
    private fun mouseBoss(main: MainGame, container: GameContainer, graphics: Graphics): String {
        TouchMode.enabled = false
        val state = fight(main, container)
        val out = ArrayList<String>()
        for (ship in BOSSES) {
            if (!state.eventManager.hasShip(ship) && state.blueprintManager.getOrNull(ship) == null) continue
            val hull = if (ship == "BOSS_SPECIAL") 10 else 15
            spawn(state, ship, hull)
            val enemy = state.enemy ?: error("$ship: no enemy")
            if (!enemy.isUsingBossUI) {
                out += "$ship in the normal box"
                continue
            }
            check(enemy.health == hull) { "$ship: hull ${enemy.health}, not $hull" }
            val type = HsHullNumbers.config().boss.type
            val box = number(main, container, graphics, 800, 0, 140, 45) ?: error("$ship: no hull number in the boss frame's title field")
            val want = bossOracle[type to hull] ?: error("$ship: no oracle frame for font type $type at hull $hull")
            check((0..3).all { abs(box[it] - want[it]) <= 1 }) {
                "$ship: the boss frame's number at ${box[0]}..${box[2]} x ${box[1]}..${box[3]}, the original's at ${want[0]}..${want[2]} x ${want[1]}..${want[3]}"
            }
            check(box[4] * 2 > box[5]) { "$ship: a hostile ship's number is not red (${box[4]} of ${box[5]} pixels)" }
            out += "$ship ${box[0]}..${box[2]} x ${box[1]}..${box[3]}"
        }
        return "mouse boss: " + out.ifEmpty { listOf("none in this data") }.joinToString(", ")
    }

    /**
     * Every touch case: per canvas a new fight (the enemy at 13, as in the r31 report); in it each screen layout and both
     * focus states; at the phone canvas the Flagship Constructions ([BOSSES]) in each layout, and in Wide every
     * language. [each] runs with the case drawn 1:1 on the canvas ([frameFor]), so a box at a wide frame's right edge is
     * read whole.
     */
    private fun touchCases(main: MainGame, container: GameContainer, each: (name: String, state: InGameState) -> Unit) {
        TouchMode.enabled = true
        for ((canvasName, w) in canvases) {
            TouchMode.canvasW = w
            HudLayout.reset()
            frameFor(w)
            val state = fight(main, container, 13)
            val hud = state.shipUI.touch ?: error("no touch HUD")
            val phone = canvasName == "2000x900"
            val ships = listOf("PIRATE") + BOSSES.filter {
                phone && HS.active && (state.eventManager.hasShip(it) || state.blueprintManager.getOrNull(it) != null)
            }
            for (ship in ships) {
                if (ship != "PIRATE") spawn(state, ship, 13)
                for (mode in HudLayout.Mode.entries) {
                    layout(main, container, w, mode)
                    for (onPlayer in listOf(false, true)) {
                        hud.diagnosticFocus(onPlayer)
                        each("$canvasName ${mode.key} ${if (onPlayer) "small" else "large"}${if (ship != "PIRATE") " $ship" else ""}", state)
                    }
                }
            }
            if (phone && HS.active) {
                if (ships.size > 1) spawn(state, "PIRATE", 13)
                layout(main, container, w, HudLayout.Mode.WIDE)
                hud.diagnosticFocus(false)
                for (language in xyz.znix.xftl.Languages.list.toList()) {
                    if (language.isEmpty() || language == "en") continue
                    xyz.znix.xftl.game.LanguageSwitch.apply(main, language, persist = false)
                    try {
                        each("$canvasName wide large $language", state)
                    } finally {
                        xyz.znix.xftl.game.LanguageSwitch.apply(main, "en", persist = false)
                    }
                }
            }
        }
    }

    /**
     * The frame on a touch canvas [w] wide, drawn 1:1 on the canvas: 1280 x 720, or in Wide and Custom on a canvas wider
     * than that the canvas's width (HudLayout.desktopFrame of a view [w] x 720), so a box at the right edge is read whole.
     * Original keeps the 1280 frame (its HUD is placed in it); a box reaching past it is read up to its edge.
     */
    private fun frameFor(w: Int) {
        val f = if (HudLayout.on && w > 1280) intArrayOf(w, 720) else intArrayOf(1280, 720)
        BrowserEngine.viewSize(f[0], f[1])
        BrowserCanvasShot.size(f[0], f[1])
    }

    private fun layout(main: MainGame, container: GameContainer, w: Int, mode: HudLayout.Mode) {
        HudLayout.reset()
        HudLayout.configure(mode.key, if (mode == HudLayout.Mode.CUSTOM) CUSTOM else "")
        frameFor(w)
        // The HUD reports its groups, the layout moves them (BrowserHudLayoutDiagnostics.frames).
        val g = BrowserEngine.diagnosticGraphics()
        repeat(3) { main.update(container, 0f); main.render(container, g) }
    }

    private fun touch(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val placed = LinkedHashMap<String, Int>()
        val failures = ArrayList<String>()
        var cases = 0
        touchCases(main, container) { name, state ->
            cases++
            try {
                val at = touchCase(main, container, graphics, name, state) ?: return@touchCases
                placed[at] = (placed[at] ?: 0) + 1
            } catch (e: IllegalStateException) {
                failures += e.message ?: name
            }
        }
        check(failures.isEmpty()) { "${failures.size} of $cases touch cases: " + failures.take(6).joinToString("; ") }
        return if (HS.active) "touch: $cases cases, " + placed.entries.joinToString(", ") { "${it.value} at ${it.key}" }
        else "touch: none in $cases cases (vanilla)"
    }

    /**
     * One touch case: the number's place against the HULL label's tab and the hull bar, all measured in the frame. Answers
     * where it stands ("+gap,top..bottom against the tab's rows"), null in vanilla.
     */
    private fun touchCase(main: MainGame, container: GameContainer, graphics: Graphics, name: String, state: InGameState): String? {
        val hud = state.shipUI.touch ?: error("$name: no touch HUD")
        val rect = hud.targetBox(state.enemy!!.isUsingBossUI)
        // The box's group shift (HostileShipUI.renderTouch): the HUD block's place and the layout's move.
        val dx = TouchMode.hudX + HudLayout.dx(HudLayout.Group.ENEMY)
        val dy = HudLayout.dy(HudLayout.Group.ENEMY)
        val frameW = BrowserCanvasShot.width()
        val boxL = dx + rect[0]
        val boxT = dy + rect[1]
        val boxR = boxL + rect[2]
        val x0 = (boxL - 8).coerceIn(0, frameW - 1)
        val x1 = (boxR + 8).coerceIn(x0 + 1, frameW)
        val y0 = (boxT - 8).coerceAtLeast(0)
        val h = 80
        val hiddenOut = arrayOfNulls<ByteArray>(1)
        val box = number(main, container, graphics, x0, y0, x1 - x0, h, hiddenOut)
        if (!HS.active) {
            check(box == null) { "vanilla $name: the target box changed in ${box!![5]} pixels without a hull number" }
            return null
        }
        val label = state.enemyShipUI?.diagnosticHullLabel ?: error("$name: no HULL label")
        // A language whose font for the number's type is the size-by-ID fallback (Multiverse's type 3 in Japanese and
        // Chinese: GetJapaneseFont / GetChineseFont of an unknown ID, 3 px): the original prints a speck there too (HS
        // oracle r31h-f3-ja, r31h-f3-zh-hans). Then only a speck after the label, nothing legible elsewhere.
        val cfg = HsHullNumbers.config()
        val lang = xyz.znix.xftl.Languages.current
        val type = (if (state.enemy!!.isUsingBossUI) cfg.bossLoc[lang] ?: cfg.boss else cfg.enemyLoc[lang] ?: cfg.enemy).type
        if (NativeFonts.spec(type).lineHeight < 8) {
            if (box != null) check(box[0] > dx + label[2] && box[0] <= dx + label[2] + 8 && box[3] - box[1] < 6) {
                "$name: font $type is ${NativeFonts.spec(type).lineHeight} px here, but ${box[5]} pixels changed at ${box[0]}..${box[2]} x ${box[1]}..${box[3]}"
            }
            return "speck (font $type ${NativeFonts.spec(type).lineHeight} px, as the original)"
        }
        check(box != null) { "$name: no hull number drawn" }
        val labelL = dx + label[0]
        val labelT = dy + label[1]
        val labelR = dx + label[2]
        val labelB = dy + label[3] - 1
        check(box[0] > labelR && box[0] <= labelR + 8) {
            "$name: the number starts at x ${box[0]}, not right after the HULL label (ends at $labelR)"
        }
        val px = hiddenOut[0]!!
        val w = x1 - x0
        fun rgb(x: Int, y: Int): IntArray {
            val i = ((y - y0) * w + (x - x0)) * 4
            return intArrayOf(px[i].toInt() and 255, px[i + 1].toInt() and 255, px[i + 2].toInt() and 255)
        }
        fun inside(x: Int, y: Int) = x in x0 until x1 && y in y0 until y0 + h
        // The tab's drawn rows, in the frame without the number: the rows of its middle piece (right of the left piece's
        // foot, left of the right piece's slant) with a pixel of the label's art, much lighter than the box behind the
        // number and redder than green (the hull bar below is green).
        val bg = rgb(box[0] + 1, labelT + 3).sum()
        val tabRows = (labelT - 4..labelT + 20).filter { y ->
            (labelL + 8 until labelR - 11).any { x -> inside(x, y) && rgb(x, y).let { c -> c.sum() > bg + 150 && c[0] > c[1] + 20 } }
        }
        // No tab rows: another HUD element is drawn over the tab (as Multiverse's speed control was over the boss frame
        // in the Original layout before r31; GameplayParityTargetBoxClearChecks holds the whole strip).
        check(tabRows.isNotEmpty()) { "$name: no row of the HULL tab is drawn (another HUD element covers it)" }
        val tabT = tabRows.first()
        var tabB = tabT
        while (tabB + 1 in tabRows) tabB++
        // Within the tab's rows; digits taller than the tab over its top and bottom alike (by the half of the excess).
        val over = maxOf(0, (box[3] - box[1] + 1) - (tabB - tabT + 1) + 1) / 2
        check(box[1] >= tabT - over && box[3] <= tabB + over) {
            "$name: the number's rows ${box[1]}..${box[3]} leave the HULL tab's $tabT..$tabB (${tabT - box[1]} above, ${box[3] - tabB} below)"
        }
        check(abs((box[1] + box[3]) / 2f - (tabT + tabB) / 2f) <= 0.5f) {
            "$name: the number's rows ${box[1]}..${box[3]} are not centred on the HULL tab's $tabT..$tabB"
        }
        // The rows HostileShipUI centres on are the tab's (HULL_LABEL_TAB_ROWS against the art).
        check(tabT == labelT && tabB == labelB) { "$name: the HULL tab is drawn on rows $tabT..$tabB, the number is centred on $labelT..$labelB" }
        check(box[6] == 0) { "$name: the number covers the hull bar in ${box[6]} pixels (rows ${box[1]}..${box[3]})" }
        // Clear of the hull bar (Constants.SHIP_HEALTH_HIGH) under the number's columns: two rows at least.
        val barTop = (labelT until y0 + h).firstOrNull { y ->
            (box[0] - 2..box[2] + 2).any { x -> inside(x, y) && rgb(x, y).let { c -> c[1] > 200 && c[0] < 160 } }
        }
        if (barTop != null) check(barTop - box[3] - 1 >= 2) {
            "$name: the number's bottom row ${box[3]} is ${barTop - box[3] - 1} rows above the hull bar (row $barTop)"
        }
        check(box[1] > boxT + 4 && box[2] < boxR - 4) { "$name: the number ${box[0]}..${box[2]} x ${box[1]}..${box[3]} is not inside the box $boxL..$boxR from $boxT" }
        check(box[4] * 2 > box[5]) { "$name: a hostile ship's number is not red (${box[4]} of ${box[5]} pixels)" }
        return "+${box[0] - labelR} rows ${box[1] - tabT}..${box[3] - tabB}" +
            (if (barTop != null) " bar +${barTop - box[3] - 1}" else "")
    }

    /**
     * Evidence probe (`hsRuntimeProbe("hull-shots")`): the frame of each case above as a PNG data URL, with its name,
     * JSON lines. Not part of the check.
     */
    fun shots(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val rows = ArrayList<String>()
        val touch = TouchMode.enabled
        val canvasW = TouchMode.canvasW
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        fun shot(name: String) {
            main.render(container, graphics)
            xyz.znix.xftl.rendering.DrawQueue.drain()
            val hudX = if (TouchMode.enabled) TouchMode.hudX + HudLayout.dx(HudLayout.Group.ENEMY) else 0
            rows += "{\"name\":${BrowserDebug.quote(name)},\"hudX\":$hudX,\"png\":${BrowserDebug.quote(BrowserCanvasShot.png())}}"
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
            if (HS.active) {
                val state = fight(main, container)
                for (ship in BOSSES) {
                    if (!state.eventManager.hasShip(ship) && state.blueprintManager.getOrNull(ship) == null) continue
                    spawn(state, ship, if (ship == "BOSS_SPECIAL") 10 else 15)
                    shot("mouse-boss-$ship")
                }
            }
            touchCases(main, container) { name, _ -> shot("touch-" + name.replace(' ', '-')) }
        } finally {
            TouchMode.enabled = touch
            TouchMode.canvasW = canvasW
            HudLayout.reset()
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserCanvasShot.size(shotWas[0], shotWas[1])
            if (xyz.znix.xftl.Languages.current != "en") xyz.znix.xftl.game.LanguageSwitch.apply(main, "en", persist = false)
        }
        return rows.joinToString("\n")
    }
}
