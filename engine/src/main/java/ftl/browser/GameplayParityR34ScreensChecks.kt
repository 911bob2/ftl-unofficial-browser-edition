package ftl.browser

import xyz.znix.xftl.Constants
import xyz.znix.xftl.game.GameOverWindow
import xyz.znix.xftl.game.HudLayout
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.MainMenuState
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input
import kotlin.math.abs

/**
 * The layout of the screens outside the flight HUD, against the 1.6.14 Windows build's code and the original's frames:
 *
 * - The main menu's footer "Steam Version 1.6.14" (MainMenu::OnRender 0x004cbb70: font 10, right edge 1265, y 700):
 *   white glyphs over (1131, 702)..(1264, 711) as in the original's frame.
 * - STATS from the main menu draws the menu behind the scores under the 0.15 tint (Into the Breach banner and the
 *   CREDITS button show between and under the panels with the original's colours).
 * - "New!" (CAchievement::OnRender 0x0042b7d0, font 12, colour 255,255,50) on an achievement earned since the run began,
 *   over ACH_UNLOCK_ALL at (999, 211)..(1033, 221) as in the original's frame; a new run clears it (ResetFlags).
 * - The scores opened from the game over screen leave the window under the 0.15 tint (GameOver::OnRender
 *   0x004d5750), seen between the panels: its frame (235,245,229) at (646, 210) shows as (35,37,34).
 * - The crew dismiss popup: the other tabs are inactive (_off art) under TabbedWindow's 0.5 tint, so their glow is
 *   (11,21,22) over black, and the rename note shows (61,64,58), the original's frame.
 * - The star map background (StarMap mapsBottom) at the window origin: the original's colours at sample points.
 * - The sector map's name boxes: the label width plus 7 wide, 18 high, the outline on the box's own edge pixels.
 * - A choice's reward box (ChoiceBox::RenderResources 0x004f7f10 in the choice-row mode, PrintResourceBox 0x004fb9c0):
 *   the boxes and the texts in them where the original draws them (a Hyperspace frame of the original, the same
 *   vanilla ChoiceBox code: resources 110 wide, the Small Bomb 153, the augment 236, the combat drone 192).
 * - The star map's labels pulse with each beacon's 2 s flash tracker between half and full alpha, their text is the
 *   map's text colour (EXIT its own green 46,252,51), and the nebula circle is (50,50,255) at half alpha with radius 10
 *   (StarMap constructor 0x5f1d20, RenderLabels 0x5ef050).
 * - The map's connections (StarMap::DrawConnection): the dotted line's dash rows centred on the line between the two
 *   places, a dash from the start place and every 10 px after it, the alpha falling from 1 to 0.3, the art sampled
 *   linearly (slanted lines have part-lit edges, as in the original).
 * - The store an event brings opens with a hostile ship present, and the store key opens it in danger
 *   (WorldManager::CreateStore 0x613010 -> CommandGui::SetStore, CommandGui::KeyDown 0x534820: no danger check;
 *   as in Hyperspace).
 * - Over the crew limit the other tabs keep their normal art (TabbedWindow::OnLoop 0x518af0 asks only LockWindow;
 *   as in Hyperspace), and a click on one leaves the crew tab showing.
 * - The crew manifest's over-capacity box as DropBox::OnRender (0x4e8b30) draws it: the title in (28,21,21), its lines
 *   6 and 34 px below the box's white top, the text from 76 px (as in Hyperspace: 192, 198, 226, 268).
 * - The hangar's walking man moves as ShipBuilder::OnLoop (0x4eeb90) moves him from (1245, 136); he and the hangar's
 *   animations are drawn over the boxes and the hull, before the name box (ShipBuilder::OnRender 0x4edb80).
 * - The "You've unlocked a new ship!" box beside LIST (ShipBuilder encourageShipList) and the profile's list tutorial.
 * - The hangar's New! on a vanilla ship's achievement, victory and quest icons, under Hyperspace too, printed in the
 *   icon's frame (2 px left of a 32 px icon).
 * - With Advanced Edition off the hangar keeps the Lanius and the C layouts, dimmed under advanced_warning.png with
 *   START inactive (ShipBuilder::OnRender 0x4edb80).
 * - The hangar preview's horizontal doors cover their wall's cell as Door::OnRender (0x471870) draws them, its crew
 *   stand 3 px lower (CrewMember::OnRender 0x479250), idle where the start's power does not reach;
 *   the repair man at (1090, 100) mirrored and the typing man's frames random (set-up 0x4f1dd0).
 * - The screens' own buttons hover strictly inside (GenericButton::MouseMove 0x58dd90), the ship list's card icons
 *   without their gaps, and a card with no ship of the shown layout 20 px lower (ShipButton::OnInit 0x527690).
 * - The statistics: the difficulty line only on a multiDifficulty achievement's tooltip; SHIP BEST's arrows and keys in
 *   ship id order with the layout kept, Up/Down through the layouts; the Crystal's A and B 22 px right.
 * - Key 92 is named by a single backslash (Settings::GetHotkeyName 0x57cd90).
 * - The augments' price sits where StoreBox::OnRender prints every box's price (345, 14 from the box).
 * - Under Hyperspace a reward's replacement icon is centred at whole pixels (CustomWeapons.cpp 799).
 */
internal object GameplayParityR34ScreensChecks {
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
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        val noBackground = BrowserDebug.parityNoBackground
        val profileXml = BrowserXml.write(main.profile.snapshot())
        try {
            TouchMode.enabled = false
            HudLayout.reset()
            BrowserEngine.viewSize(1280, 720)
            BrowserCanvasShot.size(1280, 720)
            case("version footer") { versionFooter(main, container, graphics) }
            case("stats over the menu") { statsOverMenu(main, container, graphics) }
            case("new achievement") { newAchievement(main, container, graphics) }
            case("game over under the scores") { gameOverScores(main, container, graphics) }
            case("dismiss popup") { dismissPopup(main, container, graphics) }
            case("hangar walking man") { walkingMan(main) }
            case("hangar animation order") { hangarOrder(main, container, graphics) }
            case("ship list box") { encourageList(main, container, graphics) }
            case("hangar arrow keys") { hangarKeys(main) }
            case("hangar New! marks") { hangarMarks(main, container, graphics) }
            case("AE-off hangar") { aeOffHangar(main, container, graphics) }
            case("hangar preview") { hangarPreview(main, container, graphics) }
            case("strict hit boxes") { strictHitBoxes(main, container, graphics) }
            case("stats ship best") { statsShipBest(main, container, graphics) }
            case("backslash keycap") { backslashKeycap(main) }
            case("star map background") { starMap(main, container, graphics) }
            case("sector names") { sectorNames(main, container, graphics) }
            case("choice reward boxes") { choiceBoxes(main, container, graphics) }
            case("reward icon replacement") { rewardIconReplacement(main, container, graphics) }
            case("map labels and nebula circle") { mapLabels(main, container, graphics) }
            case("store in danger") { storeInDanger(main, container) }
            case("augment price") { augmentPrice(main, container, graphics) }
            case("tabs over the crew limit") { crewLimitTabs(main, container, graphics) }
        } finally {
            BrowserDebug.parityNoBackground = noBackground
            main.profile.restore(BrowserXml.parse(profileXml))
            main.profile.resetAchievementFlags()
            main.profile.clearNotifications()
            TouchMode.enabled = touch
            HudLayout.reset()
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserCanvasShot.size(shotWas[0], shotWas[1])
            BrowserEngine.resetInput()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "r34 screens ok: " + results.joinToString(", ")
    }

    /** Runs every part of a case and collects the failures, so that each one shows. */
    private class Parts {
        val problems = ArrayList<String>()
        fun part(name: String, block: () -> Unit) {
            try {
                block()
            } catch (e: IllegalStateException) {
                problems += "$name: ${e.message}"
            }
        }
        fun done() = check(problems.isEmpty()) { problems.joinToString("; ") }
    }

    /** Multiverse is loaded (its Lua table). */
    private val multiverse: Boolean
        get() = xyz.znix.xftl.hs.HS.luaActive && xyz.znix.xftl.hs.lua.HsLua.runString("r34-screens-mv", "assert(mods and mods.multiverse)") == null

    private fun px(x: Int, y: Int): IntArray {
        val b = BrowserPixels.read(x, y, 1, 1)
        return intArrayOf(b[0].toInt() and 0xff, b[1].toInt() and 0xff, b[2].toInt() and 0xff)
    }

    private fun near(p: IntArray, r: Int, g: Int, b: Int, tolerance: Int) =
        abs(p[0] - r) <= tolerance && abs(p[1] - g) <= tolerance && abs(p[2] - b) <= tolerance

    private fun expect(name: String, x: Int, y: Int, r: Int, g: Int, b: Int, tolerance: Int = 2) {
        val p = px(x, y)
        check(near(p, r, g, b, tolerance)) { "$name ($x, $y) is ${p.joinToString(",")}, the original $r,$g,$b" }
    }

    /** The bounds (left, top, right, bottom, count) of the pixels in a rectangle that pass [test], or null. */
    private fun bounds(x0: Int, y0: Int, w: Int, h: Int, test: (Int, Int, Int) -> Boolean): IntArray? {
        val data = BrowserPixels.read(x0, y0, w, h)
        var l = Int.MAX_VALUE; var t = Int.MAX_VALUE; var r = -1; var b = -1; var n = 0
        for (y in 0 until h) for (x in 0 until w) {
            val i = (y * w + x) * 4
            if (!test(data[i].toInt() and 0xff, data[i + 1].toInt() and 0xff, data[i + 2].toInt() and 0xff)) continue
            l = minOf(l, x0 + x); t = minOf(t, y0 + y); r = maxOf(r, x0 + x); b = maxOf(b, y0 + y); n++
        }
        return if (n == 0) null else intArrayOf(l, t, r, b, n)
    }

    private fun menu(main: MainGame, container: GameContainer, graphics: Graphics): MainMenuState {
        main.switchToMainMenu()
        val menu = main.currentState as MainMenuState
        main.update(container, 0f)
        main.render(container, graphics)
        return menu
    }

    private fun versionFooter(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val menu = menu(main, container, graphics)
        // The original's footers: vanilla 1.6.14, Hyperspace 1.23.2 on 1.6.9 and Multiverse 5.5.1 (its menu frames).
        val modText = main.gameContent.translator["version"]
        val (text, want) = when {
            !xyz.znix.xftl.hs.HS.active -> "Steam Version 1.6.14" to intArrayOf(1131, 702, 1264, 711)
            "\\1" in modText -> "Steam 1.6.9 (Hyperspace 1.23.2)" to intArrayOf(1063, 702, 1264, 713)
            else -> "Steam Version 5.5.1 [Mod]" to intArrayOf(1100, 702, 1264, 713)
        }
        check(menu.versionText == text) { "the footer reads '${menu.versionText}', the original '$text'" }
        val box = bounds(900, 695, 368, 21) { r, g, b -> r >= 250 && g >= 250 && b >= 250 }
            ?: error("no footer text left of 1265 at y 700")
        check(box[0] == want[0] && box[1] == want[1] && box[2] == want[2] && box[3] == want[3]) {
            "footer glyphs at (${box[0]}, ${box[1]})..(${box[2]}, ${box[3]}), " +
                "the original (${want[0]}, ${want[1]})..(${want[2]}, ${want[3]})"
        }
        return "footer '$text' ${box[4]} px"
    }

    private fun statsOverMenu(main: MainGame, container: GameContainer, graphics: Graphics): String {
        if (xyz.znix.xftl.hs.HS.active) return "stats menu skipped (Hyperspace title)"
        val menu = menu(main, container, graphics)
        menu.openStats()
        val stats = main.currentState as BrowserStatisticsState
        main.render(container, graphics)
        // The original's frame: the CREDITS button's letters and the banner's backdrop, tinted.
        expect("CREDITS", 1060, 607, 37, 37, 38)
        expect("CREDITS", 1117, 611, 37, 37, 38)
        expect("banner", 404, 686, 11, 14, 18)
        expect("banner", 242, 687, 11, 14, 18)
        stats.close()
        check(main.currentState is MainMenuState) { "CLOSE did not return to the menu" }
        return "stats menu tinted"
    }

    private fun newAchievement(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val profile = main.profile
        val ach = main.gameContent.achievements["ACH_UNLOCK_ALL"]
        profile.deleteAchievement(ach)
        profile.resetAchievementFlags()
        profile.unlockAchievement(ach, Difficulty.NORMAL)
        profile.clearNotifications()
        check(profile.isNewAchievement(ach.id)) { "an unlock did not set the new flag" }
        val yellow = { r: Int, g: Int, b: Int -> r >= 253 && g >= 253 && abs(b - 50) <= 2 }
        fun drawn(): IntArray? {
            val stats = BrowserStatisticsState(main, null)
            try {
                stats.mousePressed(Input.MOUSE_LEFT_BUTTON, 1030, 64)
                stats.render(container, graphics)
                return bounds(970, 195, 90, 45, yellow)
            } finally {
                stats.shutdown()
            }
        }
        val box = drawn() ?: error("no New! over ACH_UNLOCK_ALL")
        check(abs(box[0] - 999) <= 0 && abs(box[1] - 211) <= 0 && abs(box[2] - 1033) <= 0 && abs(box[3] - 221) <= 0) {
            "New! at (${box[0]}, ${box[1]})..(${box[2]}, ${box[3]}), the original (999, 211)..(1033, 221)"
        }
        // WorldManager::CreateNewGame clears the flags.
        BrowserGameplayParityDiagnostics.fresh(main, container)
        check(!profile.isNewAchievement(ach.id)) { "a new run kept the new flag" }
        main.switchToMainMenu()
        check(drawn() == null) { "New! still drawn after a new run" }
        return "New! ${box[4]} px"
    }

    private fun gameOverScores(main: MainGame, container: GameContainer, graphics: Graphics): String {
        // The reference is the original's gameover_main.png colour; Multiverse ships its own img/scoreUI/gameover_main.png.
        if (multiverse) return "game over tint: Multiverse art, no reference"
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        state.shipUI.showGameOverScreen(GameOverWindow.Outcome.LOOSE_HULL)
        main.render(container, graphics)
        expect("game over frame", 646, 210, 235, 245, 229, 0)
        val stats = BrowserStatisticsState(main, state)
        try {
            stats.render(container, graphics)
            expect("game over frame under the scores", 646, 210, 35, 37, 34, 1)
        } finally {
            stats.shutdown()
        }
        return "game over tinted"
    }

    private fun dismissPopup(main: MainGame, container: GameContainer, graphics: Graphics): String {
        // The reference colours are the original's tab art; Multiverse ships its own upgradeUI/Equipment/tabButtons.
        if (multiverse) return "dismiss popup: Multiverse tab art, no reference"
        BrowserDebug.parityNoBackground = true
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        state.shipUI.openUpgrades()
        val window = state.shipUI.diagnosticOpenShipWindow ?: error("no ship window")
        window.diagnosticConfirmDismiss()
        repeat(2) { main.render(container, graphics) }
        // The original's frame of the dismiss confirmation.
        expect("inactive tab", 400, 95, 82, 86, 80, 1)
        expect("inactive tab glow", 400, 84, 11, 21, 22, 1)
        expect("inactive tab glow", 400, 82, 6, 11, 11, 1)
        val note = bounds(380, 138, 270, 20) { r, g, b -> abs(r - 61) <= 1 && abs(g - 64) <= 1 && abs(b - 58) <= 1 }
            ?: error("no rename note in 61,64,58")
        check(note[4] >= 400) { "only ${note[4]} note pixels in 61,64,58" }
        state.shipUI.diagnosticCloseWindow()
        BrowserDebug.parityNoBackground = false
        return "dismiss popup ${note[4]} px"
    }

    /** The original's beacon map frame (sector 1's zone art), points of the background clear of the first beacon map. */
    private val mapPoints = arrayOf(
        intArrayOf(440, 396, 66, 53, 55), intArrayOf(447, 207, 54, 46, 47), intArrayOf(468, 424, 109, 112, 112),
        intArrayOf(482, 326, 120, 113, 103), intArrayOf(496, 417, 116, 99, 86), intArrayOf(510, 361, 122, 116, 104),
        intArrayOf(545, 284, 142, 130, 114), intArrayOf(552, 361, 149, 145, 139), intArrayOf(580, 270, 143, 137, 128),
        intArrayOf(650, 270, 146, 140, 133), intArrayOf(692, 431, 85, 66, 55), intArrayOf(699, 396, 126, 122, 115),
        intArrayOf(755, 431, 73, 67, 63), intArrayOf(853, 438, 46, 46, 44), intArrayOf(923, 151, 29, 29, 34),
        intArrayOf(1042, 130, 26, 23, 26))

    private fun starMap(main: MainGame, container: GameContainer, graphics: Graphics): String {
        // The reference points are the original's sector 1 zone art; Multiverse ships its own img/map/zone_*.png.
        if (multiverse) return "star map background: Multiverse zone art, no reference"
        BrowserDebug.parityNoBackground = true
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        state.player.ftlChargeProgress = 1f
        state.shipUI.openJumpMap()
        state.shipUI.diagnosticJumpWindow ?: error("the map did not open")
        repeat(2) { main.render(container, graphics) }
        val missed = mapPoints.filterNot { near(px(it[0], it[1]), it[2], it[3], it[4], 3) }
        state.shipUI.diagnosticCloseWindow()
        BrowserDebug.parityNoBackground = false
        // Beacons, lines and clouds of this map may cover a few points.
        check(missed.size <= 4) { "${missed.size} of ${mapPoints.size} background points off: " + missed.joinToString(" ") { "(${it[0]},${it[1]})" } }
        return "map background ${mapPoints.size - missed.size}/${mapPoints.size}"
    }

    private fun sectorNames(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        state.shipUI.openSectorMap()
        val map = state.shipUI.diagnosticSectorMap ?: error("the sector map did not open")
        BrowserEngine.resetInput()
        repeat(2) { main.render(container, graphics) }
        val boxes = map.diagnosticNameBoxes
        check(boxes.isNotEmpty()) { "no name boxes" }
        val c = Constants.SECTOR_NAME_TEXT
        val outline = intArrayOf((c.r * 255).toInt(), (c.g * 255).toInt(), (c.b * 255).toInt())
        for ((i, box) in boxes.withIndex()) {
            val (x, y, w, h) = box.toList()
            check(w == map.diagnosticLabelWidth(i) + 7 && h == 18) { "box $i is $w x $h for a label ${map.diagnosticLabelWidth(i)} wide" }
            fun on(ax: Int, ay: Int) = near(px(ax, ay), outline[0], outline[1], outline[2], 2)
            check(on(x, y + 9) && on(x + w - 1, y + 9) && on(x + 2, y) && on(x + 2, y + h - 1)) { "box $i outline not on its edge pixels" }
            check(!on(x - 1, y + 9) && !on(x + w, y + 9) && !on(x + 2, y + h)) { "box $i outline outside its box" }
        }
        state.shipUI.diagnosticCloseWindow()
        return "sector names ${boxes.size}"
    }

    /** The test event: plain, met, unmet and hidden choices, then four rewards. */
    private const val CHOICE_EVENT = "<event><text>r34 choices: a plain one, a system requirement met, a weapon requirement " +
        "not met, a hidden one and a fixed reward.</text>" +
        "<choice><text>Plain choice.</text><event/></choice>" +
        "<choice req=\"pilot\" lvl=\"1\"><text>Pilot requirement (met).</text><event/></choice>" +
        "<choice req=\"LASER_BURST_5\"><text>Weapon requirement (not met).</text><event/></choice>" +
        "<choice req=\"LASER_BURST_5\" hidden=\"true\"><text>Hidden requirement.</text><event/></choice>" +
        "<choice><text>Fixed reward.</text><event><item_modify><item type=\"scrap\" min=\"10\" max=\"10\"/>" +
        "<item type=\"fuel\" min=\"-2\" max=\"-2\"/></item_modify></event></choice>" +
        "<choice><text>Weapon reward.</text><event><weapon name=\"BOMB_1\"/></event></choice>" +
        "<choice><text>Augment reward.</text><event><augment name=\"SCRAP_COLLECTOR\"/></event></choice>" +
        "<choice><text>Drone reward.</text><event><drone name=\"COMBAT_1\"/></event></choice></event>"

    /**
     * The original's boxes (outline left, top, right, bottom) and the white text in each (its bounds):
     * fuel -2 and scrap 10, the Small Bomb, the Scrap Recovery Arm, the Combat Drone Mark I.
     */
    private val choiceBoxRects = arrayOf(
        intArrayOf(494, 311, 603, 342, 529, 322, 592, 331), intArrayOf(512, 353, 664, 396, 580, 365, 648, 374),
        intArrayOf(521, 407, 756, 438, 526, 417, 745, 430), intArrayOf(501, 449, 692, 486, 544, 458, 680, 467))

    private fun choiceBoxes(main: MainGame, container: GameContainer, graphics: Graphics): String {
        // The reference boxes are a Hyperspace frame of the original on the base data; Multiverse replaces the bitmap fonts
        // (fonts/c&c.font, c&cnew.font) the box texts are measured in.
        if (multiverse) return "choice boxes: Multiverse fonts, no reference"
        BrowserDebug.parityNoBackground = true
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val elem = BrowserXml.parse(CHOICE_EVENT).detachRootElement()
        val event = state.eventManager.loadEmbeddedEvent(elem, "R34S_BOX").value as xyz.znix.xftl.sector.Event
        state.shipUI.showEventDialogue(event, 1)
        BrowserEngine.resetInput()
        repeat(2) { main.render(container, graphics) }
        val white = { r: Int, g: Int, b: Int -> r >= 250 && g >= 250 && b >= 250 }
        val problems = ArrayList<String>()
        for ((i, want) in choiceBoxRects.withIndex()) {
            val (l, t, r, b) = want.toList()
            // The 2px outline: its top and bottom rows run from l to r, and stop there.
            fun row(y: Int) = bounds(l - 3, y, r - l + 7, 1, white)
            val top = row(t)
            val bottom = row(b)
            val ok = top != null && bottom != null && top[0] == l && top[2] == r && bottom[2] == r &&
                row(t - 1) == null && row(b + 1) == null
            if (!ok) problems += "box $i outline rows ${top?.let { "${it[0]}..${it[2]}" }} / ${bottom?.let { "${it[0]}..${it[2]}" }} " +
                "(the original $l..$r at $t and $b)"
            val text = bounds(l + 3, t + 3, r - l - 4, b - t - 4) { rr, gg, bb -> rr >= 230 && gg >= 230 && bb >= 230 }
            if (text == null || abs(text[0] - want[4]) > 1 || abs(text[1] - want[5]) > 1 || abs(text[2] - want[6]) > 1 || abs(text[3] - want[7]) > 1)
                problems += "box $i text ${text?.take(4)?.joinToString(",")} (the original ${want.drop(4).joinToString(",")})"
        }
        state.shipUI.diagnosticCloseWindow()
        BrowserDebug.parityNoBackground = false
        check(problems.isEmpty()) { problems.joinToString("; ") }
        return "choice boxes ${choiceBoxRects.size}"
    }

    /**
     * Hyperspace <iconReplace> in a choice's reward box: ChoiceBox::RenderResources translates to (w / 2 + the item's x,
     * y + 16) and the replacement draws at minus half its frame (CustomWeapons.cpp 799), so an odd-width replacement
     * still lands on whole pixels, the launcher's own left edge.
     */
    private fun rewardIconReplacement(main: MainGame, container: GameContainer, graphics: Graphics): String {
        if (!xyz.znix.xftl.hs.HS.active) return "reward icon: Hyperspace only"
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val weapons = state.blueprintManager.blueprints.values.filterIsInstance<xyz.znix.xftl.weapons.AbstractWeaponBlueprint>()
        var bp = weapons.firstOrNull { b -> b.hs?.iconScale == 1f && xyz.znix.xftl.hs.weapons.HsWeapons.iconSize(b, state)?.let { it.x % 2 == 1 } == true }
        // Data without one: a weapon borrows an animation whose first frame is odd-sized as its <iconReplace>.
        var restore: (() -> Unit)? = null
        if (bp == null) {
            val odd = state.animations.animations.keys.sorted().firstOrNull { name ->
                state.animations.getOrNull(name)?.spriteAt(state, 0)?.let { it.width % 2 == 1 && it.height % 2 == 1 } == true
            } ?: return "reward icon: no odd-sized animation in this data"
            val borrower = weapons.firstOrNull { it.hs != null && it.hs!!.iconScale == 1f && it.hs!!.iconReplace.isEmpty() }
                ?: return "reward icon: no Hyperspace weapon definition in this data"
            borrower.hs!!.iconReplace = odd
            restore = { borrower.hs!!.iconReplace = "" }
            bp = borrower
        }
        try {
            return rewardIcon(state, graphics, bp!!)
        } finally {
            restore?.invoke()
        }
    }

    private fun rewardIcon(state: InGameState, graphics: Graphics, bp: xyz.znix.xftl.weapons.AbstractWeaponBlueprint): String {
        val size = xyz.znix.xftl.hs.weapons.HsWeapons.iconSize(bp, state)!!
        val elem = BrowserXml.parse(CHOICE_EVENT).detachRootElement()
        val event = state.eventManager.loadEmbeddedEvent(elem, "R34S_ICON").value as xyz.znix.xftl.sector.Event
        state.shipUI.showEventDialogue(event, 1)
        val window = state.shipUI.diagnosticDialogue ?: error("no event window")
        val set = xyz.znix.xftl.game.ResourceSet()
        set.items += bp
        val probe = xyz.znix.xftl.rendering.DrawProbe()
        graphics.flushAll()
        probe.reset()
        xyz.znix.xftl.rendering.DrawQueue.probe = probe
        try {
            window.diagnosticDrawChoiceRewards(graphics, set, 200, 200)
            graphics.flushAll()
        } finally {
            xyz.znix.xftl.rendering.DrawQueue.probe = null
        }
        probe.end()
        state.shipUI.diagnosticCloseWindow()
        val icon = probe.rects.firstOrNull { abs(it[2] - it[0] - size.x) < 0.01f && abs(it[3] - it[1] - size.y) < 0.01f }
            ?: error("${bp.name}: no ${size.x} x ${size.y} draw among ${probe.rects.size}")
        check(icon[0] == kotlin.math.floor(icon[0]) && icon[1] == kotlin.math.floor(icon[1])) {
            "${bp.name}: the ${size.x} px replacement drawn from (${icon[0]}, ${icon[1]}), off whole pixels"
        }
        return "reward icon ${bp.name} ${size.x} px at whole pixels"
    }

    private fun mapLabels(main: MainGame, container: GameContainer, graphics: Graphics): String {
        BrowserDebug.parityNoBackground = true
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        // Location::flashTracker: 2 s, looping, its alpha level 0 at the ends and 1 halfway (AnimationTracker).
        val beacon = state.currentBeacon.sector.beacons.first()
        beacon.flashTime = 0f
        check(beacon.flashAlpha == 0f) { "flash level ${beacon.flashAlpha} at the start" }
        beacon.advanceFlash(1f)
        check(abs(beacon.flashAlpha - 1f) < 1e-4f) { "flash level ${beacon.flashAlpha} at 1 s" }
        beacon.advanceFlash(1.5f)
        check(beacon.flashTime == 2f && beacon.flashAlpha == 0f) { "the loop's end is not held (${beacon.flashTime})" }
        beacon.advanceFlash(0.25f)
        check(abs(beacon.flashTime - 0.25f) < 1e-4f) { "the loop did not restart (${beacon.flashTime})" }

        state.player.ftlChargeProgress = 1f
        state.shipUI.openJumpMap()
        val map = state.shipUI.diagnosticJumpWindow ?: error("the map did not open")
        repeat(2) { main.render(container, graphics) }
        val g = graphics
        fun black(x: Int, y: Int, w: Int, h: Int) {
            g.colour = xyz.znix.xftl.rendering.Colour.black
            g.fillRect(x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat())
        }
        val parts = Parts()
        // The EXIT label at full and at half alpha over black: the same pixels, half as bright.
        parts.part("EXIT alpha") {
            black(60, 60, 260, 80)
            map.diagnosticDrawExitLabel(xyz.znix.xftl.math.ConstPoint(80, 90), 1f)
            val data = BrowserPixels.read(60, 60, 260, 80)
            var at = -1
            for (i in 0 until 260 * 80) {
                val r = data[i * 4].toInt() and 0xff; val gg = data[i * 4 + 1].toInt() and 0xff; val b = data[i * 4 + 2].toInt() and 0xff
                if (gg >= 240 && r < 80 && b < 80) { at = i; break }
            }
            check(at >= 0) { "no EXIT box line at full alpha" }
            val lx = 60 + at % 260
            val ly = 60 + at / 260
            val linePixel = px(lx, ly)
            black(60, 60, 260, 80)
            map.diagnosticDrawExitLabel(xyz.znix.xftl.math.ConstPoint(80, 90), 0.5f)
            val half = px(lx, ly)
            check(near(half, linePixel[0] / 2, linePixel[1] / 2, linePixel[2] / 2, 2)) {
                "EXIT box at half alpha ${half.joinToString(",")}, at full ${linePixel.joinToString(",")}"
            }
        }
        // The label texts (RenderLabels: EXIT in (46,252,51) from 0x883abc, the others in the map's text colour, also
        // the quest's and BASE's purple boxes): their glyphs over black at full alpha.
        fun count(r: Int, gg: Int, b: Int): Int {
            val px = BrowserPixels.read(60, 60, 260, 80)
            return (0 until 260 * 80).count { i ->
                abs((px[i * 4].toInt() and 0xff) - r) <= 1 && abs((px[i * 4 + 1].toInt() and 0xff) - gg) <= 1 && abs((px[i * 4 + 2].toInt() and 0xff) - b) <= 1
            }
        }
        parts.part("label texts") {
            black(60, 60, 260, 80)
            map.diagnosticDrawExitLabel(xyz.znix.xftl.math.ConstPoint(80, 90), 1f)
            val exitText = count(46, 252, 51)
            val exitOld = count(46, 236, 54)
            check(exitText >= 20 && exitOld == 0) { "EXIT text: $exitText px in 46,252,51, $exitOld in 46,236,54" }
            black(60, 60, 260, 80)
            map.diagnosticDrawBaseLabel(xyz.znix.xftl.math.ConstPoint(80, 90))
            val baseText = count(235, 245, 229)
            val baseOld = count(177, 190, 179)
            check(baseText >= 20 && baseOld == 0) { "BASE text: $baseText px in 235,245,229, $baseOld in 177,190,179" }
        }
        // The nebula circle over black: (25,25,128) within radius 10 of the beacon's place plus (1, 1).
        parts.part("nebula circle") {
            black(300, 60, 60, 60)
            map.drawNebulaCircle(g, xyz.znix.xftl.math.ConstPoint(330, 90))
            expect("nebula circle", 331, 91, 25, 25, 128, 1)
            expect("nebula circle", 331 - 8, 91, 25, 25, 128, 1)
            expect("outside the nebula circle", 331 + 12, 91, 0, 0, 0, 0)
        }
        // StarMap::DrawConnection (0x5cbe10): white over black from (100, 160) to (195, 160). The art's dash rows lie
        // centred on the line (rows 159 and 160), a dash starts at the start place and every 10 px after it, and the
        // alpha falls from 1 towards 0.3 at the far place.
        parts.part("connection") {
            black(90, 140, 130, 40)
            map.drawConnection(g, xyz.znix.xftl.math.ConstPoint(100, 160), xyz.znix.xftl.math.ConstPoint(195, 160), xyz.znix.xftl.rendering.Colour.white)
            val line = bounds(90, 140, 130, 40) { r, gg, b -> r + gg + b > 60 } ?: error("no connection drawn")
            check(line[0] == 100 && line[1] == 159 && line[2] <= 194 && line[3] == 160) { "connection over ${line.take(4)}, the original 100,159..194,160" }
            val row = BrowserPixels.read(100, 160, 95, 1)
            val lit = (0 until 95).map { (row[it * 4].toInt() and 0xff) > 20 }
            val starts = (0 until 95).filter { lit[it] && (it == 0 || !lit[it - 1]) }.map { 100 + it }
            check(starts == (0..9).map { 100 + 10 * it }) { "dashes start at $starts, the original 100, 110 .. 190" }
            expect("connection at its start", 100, 160, 254, 254, 254, 2)
            expect("connection 80 px along", 180, 160, 104, 104, 104, 3)
        }
        // Downwards from (250, 140): the band over columns 249 and 250, the first dash from row 140.
        parts.part("downward connection") {
            black(230, 130, 40, 120)
            map.drawConnection(g, xyz.znix.xftl.math.ConstPoint(250, 140), xyz.znix.xftl.math.ConstPoint(250, 235), xyz.znix.xftl.rendering.Colour.white)
            val down = bounds(230, 130, 40, 120) { r, gg, b -> r + gg + b > 60 } ?: error("no downward connection drawn")
            check(down[0] == 249 && down[1] == 140 && down[2] == 250) { "downward connection over ${down.take(4)}, the original 249,140..250" }
        }
        // A slanted line (10 px across 95 down, like the original's beacon map line at 480,195): its first two dashes spread
        // the band's two rows over three columns with part-lit edges (linear sampling); nearest sampling lights whole
        // pixels only.
        parts.part("connection sampling") {
            black(285, 290, 40, 40)
            map.drawConnection(g, xyz.znix.xftl.math.ConstPoint(300, 300), xyz.znix.xftl.math.ConstPoint(310, 395), xyz.znix.xftl.rendering.Colour.white)
            val slant = BrowserPixels.read(294, 300, 16, 17)
            val partial = (0 until 16 * 17).count { (slant[it * 4].toInt() and 0xff) in 30..190 }
            check(partial >= 3) { "slanted connection: $partial part-lit pixels in its first two dashes (the original's edges are part-lit)" }
        }
        state.shipUI.diagnosticCloseWindow()
        BrowserDebug.parityNoBackground = false
        parts.done()
        return "labels pulse, nebula circle, connections"
    }

    /**
     * ShipBuilder's walking man: from (1245, 136), y up by the speed factor (16 a second, 0.5 a frame at most), x too
     * past y 400, back to (1275, 100) past y 460, x down to 1245 while y is under 400 (ShipBuilder::OnLoop 0x4eeb90).
     */
    private fun walkingMan(main: MainGame): String {
        val hangar = xyz.znix.xftl.hangar.SelectShipState(main.gameContent.datafile, main).hangarPresentation
        val seen = ArrayList<String>()
        fun at(steps: Int) {
            repeat(steps) { hangar.update(1f / 32f) }
            seen += "${hangar.walkingMan.x},${hangar.walkingMan.y}"
        }
        seen += "${hangar.walkingMan.x},${hangar.walkingMan.y}"
        at(100); at(500); at(49); at(11)
        val want = listOf("1245,136", "1245,186", "1281,436", "1274,100", "1269,105")
        check(seen == want) { "walking man at $seen after 0, 100, 600, 649 and 660 half-step frames, the original $want" }
        return "walking man"
    }

    private fun probeRender(main: MainGame, container: GameContainer, graphics: Graphics): xyz.znix.xftl.rendering.DrawProbe {
        val probe = xyz.znix.xftl.rendering.DrawProbe()
        graphics.flushAll()
        probe.reset()
        xyz.znix.xftl.rendering.DrawQueue.probe = probe
        try {
            main.render(container, graphics)
            graphics.flushAll()
        } finally {
            xyz.znix.xftl.rendering.DrawQueue.probe = null
        }
        probe.end()
        return probe
    }

    /**
     * ShipBuilder::OnRender (1.6.14 0x4edb80; Hyperspace CustomShipSelect.cpp 3048-3055): the hangar's animations (the
     * typing man at (87, 96)) and the walking man come after the boxes, headings, hull and box_start, before the name
     * box (as in Hyperspace: the typing man over the ship select box's glow).
     */
    private fun hangarOrder(main: MainGame, container: GameContainer, graphics: Graphics): String {
        main.switchToShipSelect()
        main.update(container, 0f)
        val rects = probeRender(main, container, graphics).rects
        main.switchToMainMenu()
        fun at(x: Int, y: Int) = rects.indices.filter { abs(rects[it][0] - x) < 0.01f && abs(rects[it][1] - y) < 0.01f }
        val typing = at(87, 96).firstOrNull() ?: error("no typing man at (87, 96)")
        val walking = at(1245, 136).firstOrNull() ?: error("no walking man at (1245, 136)")
        val selectBox = at(0, 106).lastOrNull() ?: error("no ship select box at (0, 106)")
        val nameBox = at(6, 8).firstOrNull() ?: error("no name box at (6, 8)")
        check(typing > selectBox && walking > selectBox && walking < nameBox && typing < nameBox) {
            "draw order: ship select box $selectBox, typing man $typing, walking man $walking, name box $nameBox; " +
                "the original draws the men after the box, before the name box"
        }
        return "hangar animations over the boxes"
    }

    /**
     * ShipBuilder's encourageShipList (OnLoop 0x4eeb90, OnRender 0x4edb80): with the profile's list tutorial unseen and
     * the Engi Cruiser unlocked the hangar shows "You've unlocked a new ship!" beside LIST (the arrow twice, red then
     * pulsing white; once in white under Hyperspace, CustomShipSelect.cpp 3128-3139), marks the tutorial encouraged;
     * the open list clears it and shows the list tutorial; the next hangar has no box (as in Hyperspace).
     */
    private fun encourageList(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val profile = main.profile
        profile.listTutorialState = 0
        profile.unlockLayout("PLAYER_SHIP_CIRCLE", Difficulty.EASY, false)
        main.switchToShipSelect()
        val hangar = main.currentState as xyz.znix.xftl.hangar.SelectShipState
        main.update(container, 1f / 32f)
        check(hangar.hangarPresentation.diagnosticEncourageList) { "no ship list box with the Engi Cruiser unlocked" }
        val rects = probeRender(main, container, graphics).rects
        val list = hangar.hangarPresentation.controls().first { it.id == "list" }
        val arrows = rects.count {
            abs(it[0] - (list.x + 75)) < 0.01f && abs(it[1] - (list.y - 4)) < 0.01f && abs(it[2] - it[0] - 164) < 0.01f && abs(it[3] - it[1] - 38) < 0.01f
        }
        val wantArrows = if (xyz.znix.xftl.hs.HS.active) 1 else 2
        check(arrows == wantArrows) { "$arrows arrows of 164 x 38 at (${list.x + 75}, ${list.y - 4}), the original $wantArrows" }
        val text = bounds(list.x + 262, list.y - 30, 310, 100) { r, g, b -> r == 255 && g == 255 && b == 255 }
        // Multiverse's window_outline.png reaches into the box, so there only the text's presence is checked.
        check(text != null && text[4] > 300 && (multiverse || text[0] >= list.x + 265 && text[1] >= list.y - 27)) {
            "the box's text: ${text?.joinToString(",")}, the original from (${list.x + 265}, ${list.y - 27})"
        }
        check(profile.listTutorialState == 1) { "the list tutorial is ${profile.listTutorialState} after the box, the original 1" }
        hangar.openShipList()
        main.update(container, 1f / 32f)
        check(!hangar.hangarPresentation.diagnosticEncourageList) { "the box stays with the list open" }
        check(profile.listTutorialState == 2) { "the list tutorial is ${profile.listTutorialState} with the list open" }
        profile.listTutorialState = 1
        main.switchToShipSelect()
        main.update(container, 1f / 32f)
        val again = (main.currentState as xyz.znix.xftl.hangar.SelectShipState).hangarPresentation.diagnosticEncourageList
        main.switchToMainMenu()
        check(!again) { "the box came back in the next hangar" }
        return "ship list box ($arrows arrows, ${text!![4]} text px)"
    }

    /**
     * ShipBuilder::OnKeyDown (1.6.14 0x4f1bd0; Hyperspace CustomShipSelect.cpp 3860-3910): Right and Left do what the
     * ship arrows do (CycleShipNext/Previous), Up and Down go to the next and previous unlocked layout (CycleTypeNext,
     * wrapping past a locked C); nothing while a name is typed.
     */
    private fun hangarKeys(main: MainGame): String {
        val profile = main.profile
        profile.unlockLayout("PLAYER_SHIP_CIRCLE", Difficulty.EASY, false)
        profile.unlockLayout("PLAYER_SHIP_HARD_2", Difficulty.EASY, false)
        main.switchToShipSelect()
        val hangar = main.currentState as xyz.znix.xftl.hangar.SelectShipState
        val seen = ArrayList<String>()
        fun kestrel() = hangar.restoreSelection("PLAYER_SHIP_HARD", Difficulty.EASY)
        fun press(key: Int) { hangar.keyPressed(key, '\u0000'); seen += hangar.selectedShipId }
        fun button(id: String): String {
            kestrel()
            (hangar.hangarPresentation.controls().firstOrNull { it.id == id } ?: error("no '$id' button in the hangar")).action()
            return hangar.selectedShipId
        }
        val byNext = button("next")
        val byPrevious = button("previous")
        kestrel(); press(Input.KEY_RIGHT)
        kestrel(); press(Input.KEY_LEFT)
        kestrel(); press(Input.KEY_UP); press(Input.KEY_UP); press(Input.KEY_DOWN)
        // The layouts the hangar's A/B/C buttons offer (enabled = exists and unlocked), as CycleTypeNext walks them.
        kestrel()
        val layouts = (0..2).map { i -> hangar.hangarPresentation.controls().firstOrNull { it.id == "layout$i" }?.takeIf { it.enabled } }
        val ids = layouts.map { c -> c?.let { hangar.shipFamilies.byShipId["PLAYER_SHIP_HARD"]?.ships?.getOrNull(it.id.removePrefix("layout").toInt()) } }
        main.switchToMainMenu()
        fun step(from: Int, dir: Int): Int = (1..3).map { (from + dir * it + 3) % 3 }.first { it == 0 || ids[it] != null }
        val up1 = step(0, 1); val up2 = step(up1, 1); val down = step(up2, -1)
        fun id(i: Int) = if (i == 0) "PLAYER_SHIP_HARD" else ids[i]!!
        val want = listOf(byNext, byPrevious, id(up1), id(up2), id(down))
        check(ids[1] == "PLAYER_SHIP_HARD_2" || multiverse) { "the B button is not offered with the Kestrel B unlocked (${layouts.map { it?.id }})" }
        check(byNext != "PLAYER_SHIP_HARD" && seen == want) {
            "Right, Left, Up, Up, Down from the Kestrel A gave $seen, the original $want"
        }
        return "hangar keys"
    }

    /**
     * The hangar's New! on a vanilla ship's achievement, victory and quest icons: ShipBuilder::OnRender (0x4edb80) asks
     * CAchievement::OnRender for it, and under Hyperspace a vanilla ship's icons go through the same vanilla
     * CAchievement::OnRender with the mark asked for (CustomShipSelect.cpp 3180-3197). The pixels a flagged icon has
     * over the same icon unflagged are the mark's yellow (255,255,50), centred on the icon (a 32 px icon's mark is
     * wider than the icon). A hangar without the vanilla page (Hyperspace hideFirstPage) has no vanilla icons to mark.
     */
    private fun hangarMarks(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val profile = main.profile
        // HsHangar.familyTable leaves the vanilla families out of a hideFirstPage hangar (no extra hangar is opened for
        // that: a Multiverse run's browser is short of memory).
        if (xyz.znix.xftl.hs.HS.active && xyz.znix.xftl.hs.ship.HsShips.hideFirstPage) return "hangar New!: no vanilla ships in this hangar (hideFirstPage)"
        val family = main.gameContent.shipFamilies.families.firstOrNull {
            it.hasQuest && it.unlockId != null && it.achievements.isNotEmpty() &&
                !(xyz.znix.xftl.hs.HS.active && xyz.znix.xftl.hs.ship.HsHangar.variantOf(it.ships.first()) != null)
        } ?: error("no vanilla ship family with a quest and achievements")
        val ship = family.ships.first()
        val ach = main.gameContent.achievements[family.achievements.first()]
        val toggle = xyz.znix.xftl.hs.render.HsHangarUi.showShipAchievementsToggle
        try {
            xyz.znix.xftl.hs.render.HsHangarUi.showShipAchievementsToggle = true
            profile.listTutorialState = 2
            profile.resetAchievementFlags()
            profile.unlockLayout(ship, Difficulty.EASY, false)
            profile.unlockShip(family, Difficulty.HARD)
            profile.recordLayoutVictory(ship, Difficulty.HARD)
            profile.deleteAchievement(ach)
            profile.unlockAchievement(ach, Difficulty.NORMAL)
            profile.clearNotifications()
            val keys = listOf(ach.id, xyz.znix.xftl.game.SaveProfile.victoryKey(family), xyz.znix.xftl.game.SaveProfile.questKey(family))
            check(keys.all { profile.isNewAchievement(it) }) { "flags not set: ${keys.filter { !profile.isNewAchievement(it) }}" }
            main.switchToShipSelect()
            val hangar = main.currentState as xyz.znix.xftl.hangar.SelectShipState
            hangar.restoreSelection(ship, Difficulty.EASY)
            check(hangar.selectedShipId == ship) { "the hangar shows ${hangar.selectedShipId}, not $ship" }
            val x0 = 0; val y0 = 398; val w = 300; val h = 80
            main.render(container, graphics)
            val flagged = BrowserPixels.read(x0, y0, w, h)
            profile.resetAchievementFlags()
            main.render(container, graphics)
            val plain = BrowserPixels.read(x0, y0, w, h)
            val parts = Parts()
            val drawn = ArrayList<String>()
            fun icon(name: String, x: Int, y: Int, size: Int) = parts.part(name) {
                var l = Int.MAX_VALUE; var r = -1; var n = 0; var yellow = 0
                for (yy in y until y + size) for (xx in x - 16 until x + size + 16) {
                    val i = ((yy - y0) * w + (xx - x0)) * 4
                    if (flagged[i] == plain[i] && flagged[i + 1] == plain[i + 1] && flagged[i + 2] == plain[i + 2]) continue
                    n++; l = minOf(l, xx); r = maxOf(r, xx)
                    val cr = flagged[i].toInt() and 0xff; val cg = flagged[i + 1].toInt() and 0xff; val cb = flagged[i + 2].toInt() and 0xff
                    if (cr >= 253 && cg >= 253 && abs(cb - 50) <= 2) yellow++
                }
                check(n > 0) { "no New! on the $name at ($x, $y)" }
                check(yellow >= 10) { "the $name's New! has $yellow of $n changed pixels in (255,255,50)" }
                // Printed in the icon's frame (CAchievement::OnRender 0x42b7d0): the 35 px mark starts at roundf(size / 2
                // - 17.5) from the icon, 15 on a 64 px icon, -2 on a 32 px one (in HS: x 242 by an icon at 244).
                val want = x + if (size == 32) -2 else 15
                check(l == want && r - l == 34) { "the $name's New! spans x $l..$r, the original $want..${want + 34}" }
                drawn += "$name $l..$r"
            }
            icon("achievement", 21, 404, 64)
            icon("victory icon", 244, 438, 32)
            icon("quest icon", 244, 404, 32)
            parts.done()
            return "hangar New! (${drawn.joinToString(", ")})"
        } finally {
            xyz.znix.xftl.hs.render.HsHangarUi.showShipAchievementsToggle = toggle
            main.switchToMainMenu()
        }
    }

    /**
     * GenericButton::MouseMove (1.6.14 0x58dd90) and EquipmentBox::MouseMove (0x53fa00) take a point strictly inside
     * the hit box, so a button's left column and top row do not hover it: the main menu (MouseMove 0x4d1a00), the
     * hangar's buttons (ShipBuilder::MouseMove 0x4ebea0), the ship list's tabs and cards (ShipSelect 0x527b00, whose
     * card icons are 32 px wide every 37 px from 6, between y 123 and 155, the gaps hovering nothing) and the
     * statistics' tabs (ScoreKeeper::MouseClick 0x44a660 acts on the hovered button only).
     */
    private fun strictHitBoxes(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val parts = Parts()
        val profile = main.profile
        fun move(x: Int, y: Int) { BrowserEngine.diagnosticMouse(x, y, 0, 0); main.update(container, 0f) }
        try {
            parts.part("main menu") {
                val menu = menu(main, container, graphics)
                val r = Regex("\"start\":\\{\"x\":(\\d+),\"y\":(\\d+)").find(menu.diagnosticButtons) ?: error("no start button")
                val (x, y) = r.destructured.toList().map { it.toInt() }
                check(!menu.diagnosticHovers("start", x, y + 5) && !menu.diagnosticHovers("start", x + 20, y) &&
                    menu.diagnosticHovers("start", x + 1, y + 1)) { "NEW GAME's left column or top row at ($x, $y) hovers it" }
            }
            if (!(xyz.znix.xftl.hs.HS.active && xyz.znix.xftl.hs.ship.HsShips.hideFirstPage)) parts.part("hangar") {
                profile.listTutorialState = 2
                main.switchToShipSelect()
                val hangar = main.currentState as xyz.znix.xftl.hangar.SelectShipState
                hangar.restoreSelection("PLAYER_SHIP_HARD", Difficulty.NORMAL)
                val list = hangar.hangarPresentation.controls().first { it.id == "list" }
                check(!list.contains(list.x, list.y + list.h / 2) && !list.contains(list.x + list.w / 2, list.y) &&
                    list.contains(list.x + 1, list.y + 1)) { "LIST's left column or top row at (${list.x}, ${list.y}) hovers it" }
                hangar.openShipList()
                move(685, 130)
                val edge = hangar.shipListButtonHover
                move(686, 131)
                val inside = hangar.shipListButtonHover
                check(edge.startsWith("tab=null") && inside.startsWith("tab=0")) { "the Type A tab at its left column: $edge, inside: $inside" }
                val card = hangar.shipListCard("PLAYER_SHIP_HARD") ?: error("no Kestrel card")
                fun at(dx: Int, dy: Int): String? { move(card[0] + dx, card[1] + dy); return hangar.shipListHover }
                val seen = listOf(at(0, 60), at(20, 130), at(40, 130), at(6, 130), at(130, 130))
                val want = listOf(null, "PLAYER_SHIP_HARD:achievement0", "PLAYER_SHIP_HARD:ship", "PLAYER_SHIP_HARD:ship", "PLAYER_SHIP_HARD:victory")
                check(seen == want) { "the Kestrel card's left column, first icon, gap, icon edge, trophy: $seen, the original $want" }
                main.switchToMainMenu()
            }
            // ShipButton::OnInit (0x527690): a card with no ship of the shown layout sits 20 px lower, like a locked one
            // (in 1.6.14: the Crystal's "No Type C" text over (1032, 232)..(1109, 245)).
            if (!xyz.znix.xftl.hs.HS.active) parts.part("No Type C card") {
                profile.listTutorialState = 2
                for (s in listOf("PLAYER_SHIP_CRYSTAL", "PLAYER_SHIP_ANAEROBIC")) profile.unlockLayout(s, Difficulty.EASY, false)
                main.switchToShipSelect()
                val hangar = main.currentState as xyz.znix.xftl.hangar.SelectShipState
                hangar.openShipList()
                move(900, 133)
                hangar.mousePressed(Input.MOUSE_LEFT_BUTTON, 900, 133)
                move(640, 700)
                main.render(container, graphics)
                val text = bounds(985, 150, 175, 180) { r, g, b -> r > 250 && g > 250 && b > 250 }
                main.switchToMainMenu()
                check(text != null && text.take(4) == listOf(1032, 232, 1109, 245)) {
                    "the Crystal's No Type C text over ${text?.take(4)}, the original's (1032, 232)..(1109, 245)"
                }
            }
            parts.part("statistics") {
                val stats = BrowserStatisticsState(main, null)
                val before = stats.diagnosticScoresTab
                stats.mousePressed(Input.MOUSE_LEFT_BUTTON, 338, 60)
                val edge = stats.diagnosticScoresTab
                stats.mousePressed(Input.MOUSE_LEFT_BUTTON, 339, 60)
                check(before == "TOP_SCORES" && edge == "TOP_SCORES" && stats.diagnosticScoresTab == "SHIP_BEST") {
                    "SHIP BEST's tab: $before, after a click on its left column $edge, inside ${stats.diagnosticScoresTab}"
                }
            }
            parts.done()
            return "strict hit boxes (menu, hangar, list tabs, cards and icons, statistics tabs), No Type C card"
        } finally {
            BrowserEngine.resetInput()
            main.switchToMainMenu()
        }
    }

    /**
     * The vanilla hangar with Advanced Edition off (ShipBuilder::OnRender 0x4edb80): the Lanius and the C
     * layouts stay on offer (GetShipUnlocked, GetNextShipId/GetPrevShipId and the random pick have no AE test, and the
     * AE-off button, 0x4eff20, keeps the shown layout); such a layout and box_start are drawn under the 0.5 tint,
     * advanced_warning.png centred on (630, 213) over them, and START is inactive. In the original: the
     * Kestrel C's hull at (450, 330), (480, 300), (700, 150), the warning's red over (426, 183)..(833, 242), START's
     * face (1100, 40) 164,171,160 (the Kestrel A's 235,245,229), and Left twice from the Kestrel reaches the Lanius.
     */
    private fun aeOffHangar(main: MainGame, container: GameContainer, graphics: Graphics): String {
        if (xyz.znix.xftl.hs.HS.active) return "AE-off hangar: vanilla only"
        val mode = main.gameContent.enableAdvancedEdition
        val savedPreference = main.profile.lastAdvancedEdition
        val savedGlobal = BrowserFiles.enableAE
        val profile = main.profile
        for (s in listOf("PLAYER_SHIP_HARD_3", "PLAYER_SHIP_CRYSTAL", "PLAYER_SHIP_ANAEROBIC")) profile.unlockLayout(s, Difficulty.EASY, false)
        val parts = Parts()
        try {
            main.changeHangarMode(false, "PLAYER_SHIP_HARD_3", Difficulty.NORMAL)
            val hangar = main.currentState as xyz.znix.xftl.hangar.SelectShipState
            fun draw() {
                BrowserEngine.diagnosticMouse(700, 480, 0, 0)
                main.update(container, 0f)
                main.render(container, graphics)
            }
            parts.part("offer") {
                check(hangar.ships.size == 28 && hangar.ships.any { it.name == "PLAYER_SHIP_ANAEROBIC" }) {
                    "${hangar.ships.size} layouts on offer with AE off, the original's 28 with the Lanius"
                }
                check(hangar.selectedShipId == "PLAYER_SHIP_HARD_3" && hangar.aeLocked && !hangar.canStart) {
                    "the Kestrel C with AE off: shown ${hangar.selectedShipId}, locked ${hangar.aeLocked}, START ${hangar.canStart}"
                }
            }
            parts.part("frame") {
                draw()
                val red = bounds(380, 150, 520, 130) { r, g, b -> r > 200 && g < 60 && b < 60 }
                check(red != null && red.take(4) == listOf(426, 183, 833, 242)) {
                    "the warning's red over ${red?.take(4)}, the original's (426, 183)..(833, 242)"
                }
                expect("the dimmed hull", 450, 330, 70, 50, 76)
                expect("the dimmed hull", 480, 300, 101, 101, 94)
                expect("the dimmed hull", 700, 150, 115, 113, 110)
                expect("the inactive START", 1100, 40, 164, 171, 160)
            }
            parts.part("START") {
                hangar.mousePressed(Input.MOUSE_LEFT_BUTTON, 1170, 50)
                hangar.startGame(Difficulty.NORMAL)
                check(main.currentState === hangar) { "START took an AE layout with AE off" }
            }
            parts.part("Kestrel A") {
                hangar.restoreSelection("PLAYER_SHIP_HARD", Difficulty.NORMAL)
                check(!hangar.aeLocked && hangar.canStart) { "the Kestrel A is locked with AE off" }
                draw()
                expect("the active START", 1100, 40, 235, 245, 229)
                check(bounds(380, 150, 520, 130) { r, g, b -> r > 200 && g < 60 && b < 60 } == null) { "the warning over the Kestrel A" }
            }
            parts.part("Lanius") {
                hangar.restoreSelection("PLAYER_SHIP_HARD", Difficulty.NORMAL)
                hangar.keyPressed(Input.KEY_LEFT, '\u0000'); hangar.keyPressed(Input.KEY_LEFT, '\u0000')
                check(hangar.selectedShipId == "PLAYER_SHIP_ANAEROBIC" && hangar.aeLocked && !hangar.canStart) {
                    "Left twice from the Kestrel: ${hangar.selectedShipId} (locked ${hangar.aeLocked}), the original's Lanius, dimmed"
                }
            }
            parts.done()
            return "AE-off hangar (28 layouts, the C and the Lanius dimmed under the warning, START inactive)"
        } finally {
            main.changeHangarMode(mode, xyz.znix.xftl.game.ShipProgression.KESTREL, Difficulty.NORMAL)
            main.profile.lastAdvancedEdition = savedPreference
            BrowserFiles.enableAE = savedGlobal
            main.switchToMainMenu()
        }
    }

    /**
     * The hangar preview drawn by the ship's own render (1.6.14,
     * the Kestrel A): Door::OnRender (0x471870) puts a door's corner at its centre less (17, 17), a horizontal door's
     * 35 px further right before its 90-degree turn (the top airlock's bars at (583..601, 98..101), an upright door's at
     * (363..366, 178..196)); CrewMember::OnRender (0x479250) draws a crew member PositionShift (3 px) below its place,
     * and a crew member stands idle facing down where the start's power does not reach: at the weapons (outline over
     * (547, 181)..(565, 194); the engines' typing crew member's from y 216) and at the Zoltan C's shields, the reactor's
     * two bars gone to the oxygen and the engines ((477, 111)..(495, 124)).
     */
    private fun hangarPreview(main: MainGame, container: GameContainer, graphics: Graphics): String {
        if (xyz.znix.xftl.hs.HS.active) return "hangar preview: vanilla only (the reference frames are the vanilla Kestrel A and Zoltan C)"
        val mode = main.gameContent.enableAdvancedEdition
        val savedPreference = main.profile.lastAdvancedEdition
        val savedGlobal = BrowserFiles.enableAE
        main.switchToShipSelect()
        val parts = Parts()
        try {
            val hangar = main.currentState as xyz.znix.xftl.hangar.SelectShipState
            hangar.restoreSelection("PLAYER_SHIP_HARD", Difficulty.NORMAL)
            hangar.setRoomsVisible(true)
            // Male humans, as in the reference frames.
            for (c in hangar.hangarPresentation.crew) c.colour = 0
            BrowserEngine.diagnosticMouse(700, 480, 0, 0)
            main.update(container, 0f)
            main.render(container, graphics)
            parts.part("doors") {
                fun door(x: Int, y: Int, w: Int, h: Int) = bounds(x, y, w, h) { r, g, b -> r == 255 && g == 150 && b == 48 }?.toList()
                val across = door(576, 94, 32, 12)
                check(across == listOf(583, 98, 601, 101, 72)) { "the top airlock's bars over $across, the original's (583, 98)..(601, 101), 72 px" }
                val upright = door(356, 174, 16, 26)
                check(upright == listOf(363, 178, 366, 196, 72)) { "the upright door's bars over $upright, the original's (363, 178)..(366, 196), 72 px" }
            }
            fun outline(x: Int, y: Int, w: Int, h: Int) = bounds(x, y, w, h) { r, g, b -> r > 235 && g > 235 && b < 90 }?.take(4)
            parts.part("crew") {
                val weapons = outline(520, 150, 70, 65)
                check(weapons == listOf(547, 181, 565, 194)) { "the weapons crew member's outline over $weapons, the original's (547, 181)..(565, 194) (standing)" }
                val engines = outline(380, 185, 70, 70)
                check(engines != null && engines[0] == 407 && engines[1] == 216) { "the engines crew member's outline over $engines, the original's from (407, 216)" }
            }
            parts.part("repair man") {
                // Both repair men show the same frame; the one at (1090, 100) has bAlwaysMirror (the set-up 0x4f1dd0),
                // so it matches the other mirrored (the original's frames: 238 px mirrored against 107 straight).
                val a = BrowserPixels.read(1090, 100, 35, 35)
                val b = BrowserPixels.read(1077, 342, 35, 35)
                fun same(i: Int, j: Int) = (0..2).all { abs((a[i + it].toInt() and 0xff) - (b[j + it].toInt() and 0xff)) <= 2 }
                var mirrored = 0
                var straight = 0
                for (y in 0 until 35) for (x in 0 until 35) {
                    val i = (y * 35 + x) * 4
                    if (same(i, (y * 35 + 34 - x) * 4)) mirrored++
                    if (same(i, i)) straight++
                }
                check(mirrored > straight + 40) { "the repair man at (1090, 100) against the one at (1077, 342): $mirrored px alike mirrored, $straight straight; the original draws him mirrored" }
            }
            parts.part("typing man") {
                // randomizeFrames (Animation::Update 0x5bb8e0): at each frame change a random other frame.
                val presentation = hangar.hangarPresentation
                val seen = ArrayList<Int>()
                repeat(24) {
                    main.update(container, 0.26f)
                    main.render(container, graphics)
                    seen += presentation.diagnosticTypeFrame
                }
                check(seen.zipWithNext().all { (p, q) -> p != q }) { "the typing man kept a frame across a frame change: $seen" }
                check(!seen.zipWithNext().all { (p, q) -> q == (p + 1) % 4 }) { "the typing man's frames ran in order: $seen; the original picks them at random" }
            }
            parts.part("Zoltan C") {
                main.profile.unlockLayout("PLAYER_SHIP_ENERGY_3", Difficulty.EASY, false)
                main.changeHangarMode(true, "PLAYER_SHIP_ENERGY_3", Difficulty.NORMAL)
                val zoltan = main.currentState as xyz.znix.xftl.hangar.SelectShipState
                zoltan.setRoomsVisible(true)
                BrowserEngine.diagnosticMouse(700, 480, 0, 0)
                main.update(container, 0f)
                main.render(container, graphics)
                val shields = outline(460, 95, 50, 45)
                check(shields == listOf(477, 111, 495, 124)) { "the shields crew member's outline over $shields, the original's (477, 111)..(495, 124) (standing)" }
            }
            parts.done()
            return "hangar preview (doors from x 583, the crew 3 px lower, standing where the start's power does not reach, the repair man mirrored, the typing man's frames random)"
        } finally {
            main.changeHangarMode(mode, xyz.znix.xftl.game.ShipProgression.KESTREL, Difficulty.NORMAL)
            main.profile.lastAdvancedEdition = savedPreference
            BrowserFiles.enableAE = savedGlobal
            main.switchToMainMenu()
        }
    }

    /**
     * The statistics' SHIP BEST page and achievement tooltips: AchievementTracker::SetTooltip (0x0042ed30) adds " \n\n"
     * and the difficulty only to an unlocked multiDifficulty achievement;
     * ScoreKeeper::MouseClick (0x0044a660) and KeyDown (0x0044a920) step the ship id 0..9 to the next
     * ship with the shown layout unlocked, the layout kept, and Up/Down cycle the layout (vanilla; Hyperspace swallows
     * the keys and walks its own list); CheckTypes (0x00449510) moves the Crystal's A and B 22 px right (as in the original).
     */
    private fun statsShipBest(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val profile = main.profile
        val achs = main.gameContent.achievements
        for (s in listOf("PLAYER_SHIP_HARD_2", "PLAYER_SHIP_STEALTH", "PLAYER_SHIP_STEALTH_2", "PLAYER_SHIP_CRYSTAL", "PLAYER_SHIP_CRYSTAL_2"))
            profile.unlockLayout(s, Difficulty.EASY, false)
        val single = achs["ACH_UNLOCK_ALL"]
        val multi = achs["ACH_UNITED_FEDERATION"]
        profile.unlockAchievement(single, Difficulty.NORMAL)
        profile.unlockAchievement(multi, Difficulty.EASY)
        profile.clearNotifications()
        val stats = BrowserStatisticsState(main, null)
        val parts = Parts()
        val done = ArrayList<String>()
        try {
            parts.part("tooltips") {
                check(!single.isMultiDifficulty && multi.isMultiDifficulty) { "achievements.xml: ACH_UNLOCK_ALL multiDifficulty ${single.isMultiDifficulty}, ACH_UNITED_FEDERATION ${multi.isMultiDifficulty}" }
                val one = stats.achievementTooltipBody(single)
                check(!one.contains("\n\n")) { "ACH_UNLOCK_ALL's tooltip has a difficulty line: '$one'" }
                val level = main.gameContent.translator["ach_" + profile.getAchievement(multi)!!.difficulty.name.lowercase()]
                val two = stats.achievementTooltipBody(multi)
                check(two == main.gameContent.translator[multi.desc] + " \n\n" + level) { "ACH_UNITED_FEDERATION's tooltip: '$two'" }
                done += "tooltips"
            }
            if (!(xyz.znix.xftl.hs.HS.active && xyz.znix.xftl.hs.ship.HsShips.hideFirstPage)) parts.part("hangar tooltips") {
                val t = main.gameContent.translator
                main.switchToShipSelect()
                val hangar = (main.currentState as xyz.znix.xftl.hangar.SelectShipState).hangarPresentation
                val one = hangar.achievementHint(single.id)
                val two = hangar.achievementHint(multi.id)
                main.switchToMainMenu()
                check(one == t[single.name] + "\n" + t[single.desc]) { "the hangar's ACH_UNLOCK_ALL tooltip: '$one'" }
                check(two.endsWith(t[multi.desc] + " \n\n" + t["ach_" + profile.getAchievement(multi)!!.difficulty.name.lowercase()])) {
                    "the hangar's ACH_UNITED_FEDERATION tooltip: '$two'"
                }
            }
            stats.mousePressed(Input.MOUSE_LEFT_BUTTON, 480, 64)
            val hs = xyz.znix.xftl.hs.HS.active
            if (!hs) parts.part("ship best keys and arrows") {
                check(stats.diagnosticShip == "PLAYER_SHIP_HARD") { "the page opens on ${stats.diagnosticShip}" }
                val seen = ArrayList<String>()
                fun key(k: Int) { stats.keyPressed(k, '\u0000'); seen += stats.diagnosticShip }
                fun click(x: Int, y: Int) { stats.mousePressed(Input.MOUSE_LEFT_BUTTON, x, y); seen += stats.diagnosticShip }
                key(Input.KEY_UP); key(Input.KEY_RIGHT); key(Input.KEY_LEFT); key(Input.KEY_UP); key(Input.KEY_UP); key(Input.KEY_DOWN)
                key(Input.KEY_DOWN); click(187, 171); click(96, 171)
                val want = listOf("PLAYER_SHIP_HARD_2", "PLAYER_SHIP_STEALTH_2", "PLAYER_SHIP_HARD_2", "PLAYER_SHIP_HARD_3",
                    "PLAYER_SHIP_HARD", "PLAYER_SHIP_HARD_3", "PLAYER_SHIP_HARD_2", "PLAYER_SHIP_STEALTH_2", "PLAYER_SHIP_HARD_2")
                check(seen == want) { "Up, Right, Left, Up, Up, Down, Down, next, previous gave $seen, the original $want" }
                done += "keys and arrows"
            }
            parts.part("Crystal layout buttons") {
                if (!stats.diagnosticShowShip("PLAYER_SHIP_CRYSTAL_2")) {
                    check(hs && xyz.znix.xftl.hs.ship.HsShips.hideFirstPage) { "no Crystal B page" }
                    done += "no Crystal page (hideFirstPage)"
                    return@part
                }
                // A sits at 272..308 (not 250..286): a click at 300 is on A, not on B.
                stats.mousePressed(Input.MOUSE_LEFT_BUTTON, 300, 172)
                check(stats.diagnosticShip == "PLAYER_SHIP_CRYSTAL") { "a click at (300, 172) on the Crystal B page shows ${stats.diagnosticShip}, the original the A layout" }
                stats.render(container, graphics)
                val lit = bounds(240, 172, 80, 1) { r, g, b -> r >= 250 && g in 220..240 && b in 84..104 }
                check(lit != null && lit[0] == 272) { "the lit A starts at x ${lit?.get(0)}, the original 272" }
                done += "Crystal A at 272"
            }
            parts.done()
        } finally {
            stats.shutdown()
        }
        return "stats ship best (${done.joinToString(", ")})"
    }

    /** Settings::GetHotkeyName (1.6.9 0x57cd90): key 92 is named by a single backslash (as in HS). */
    private fun backslashKeycap(main: MainGame): String {
        val key = xyz.znix.xftl.game.HotkeyButton.ALL.first { it.id == "hash" }
        val text = key.text.get(main.gameContent.translator)
        check(text == "\\") { "the backslash key is labelled '$text'" }
        return "keycap \\"
    }

    /**
     * The augments' price: AugmentStoreBox has no OnRender of its own, so StoreBox::OnRender prints it at (345, 14)
     * as for the systems (HS CustomStoreBox.cpp 117 the same).
     */
    private fun augmentPrice(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val elem = BrowserXml.parse("<event><text>r34 store.</text><store/></event>").detachRootElement()
        val event = state.eventManager.loadEmbeddedEvent(elem, "R34S_STORE2").value as xyz.znix.xftl.sector.Event
        state.shipUI.showEventDialogue(event, 1)
        BrowserDiagnostics.closeBoxes(main, container)
        state.shipUI.diagnosticCloseWindow()
        val store = state.currentBeacon.getStore(state) ?: error("the event made no store")
        val augments = state.blueprintManager.blueprints.values.filterIsInstance<xyz.znix.xftl.augments.AugmentBlueprint>().take(3)
        fun offsets(): List<String> {
            state.shipUI.hotkeyPressed(state.hotkeyManager.byID.getValue(xyz.znix.xftl.game.VanillaHotkeys.OPEN_STORE), container.input)
            val window = state.shipUI.hsDiagnosticWindow as? xyz.znix.xftl.game.StoreWindow ?: error("the store did not open")
            // The vanilla sections make their boxes as they are drawn.
            main.render(container, graphics)
            val boxes = window.diagnosticBuyItems.filter { it.diagnosticKind.startsWith("augment-") }
            state.shipUI.diagnosticCloseWindow()
            check(boxes.size == 3) { "${boxes.size} augment boxes" }
            return boxes.map { "${it.priceOffset.x},${it.priceOffset.y}" }.distinct()
        }
        store.hs = null
        store.sections.clear()
        store.sections += xyz.znix.xftl.game.StoreData.Section.AUGMENTS
        store.augments.clear()
        store.augments += augments
        val plain = offsets()
        check(plain == listOf("345,26")) { "augment prices at $plain from the box, the systems' 345,26" }
        if (!xyz.znix.xftl.hs.HS.active) return "augment price"
        // Hyperspace's custom store: an augments section (CustomStoreBox).
        val hs = xyz.znix.xftl.hs.ship.HsStoreState("R34S_AUGMENTS")
        val section = xyz.znix.xftl.hs.ship.HsStores.Section(2, "")
        section.storeBoxes += ArrayList(augments.map { xyz.znix.xftl.hs.ship.HsStores.Box(2, it, null, null, it.cost) })
        hs.pages += xyz.znix.xftl.hs.ship.HsStores.Page().also { it.sections += section }
        store.hs = hs
        val custom = offsets()
        check(custom == listOf("345,26")) { "custom store augment prices at $custom from the box, CustomStoreBox's 345,26" }
        return "augment price, custom store too"
    }

    private fun storeInDanger(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        BrowserHudLayoutDiagnostics.spawnEnemy(state)
        check(state.isInDanger) { "the probe enemy is not hostile" }
        val elem = BrowserXml.parse("<event><text>r34 store with an enemy.</text><store/></event>").detachRootElement()
        val event = state.eventManager.loadEmbeddedEvent(elem, "R34S_STORE").value as xyz.znix.xftl.sector.Event
        state.shipUI.showEventDialogue(event, 1)
        BrowserDiagnostics.closeBoxes(main, container)
        val opened = state.shipUI.diagnosticWindows
        check("window=StoreWindow" in opened) { "the event's store did not open with an enemy present ($opened)" }
        state.shipUI.diagnosticCloseWindow()
        check(state.isInDanger) { "the enemy left" }
        state.shipUI.hotkeyPressed(state.hotkeyManager.byID.getValue(xyz.znix.xftl.game.VanillaHotkeys.OPEN_STORE), container.input)
        val keyed = state.shipUI.diagnosticWindows
        check("window=StoreWindow" in keyed) { "the store key did not open the store in danger ($keyed)" }
        state.shipUI.diagnosticCloseWindow()
        return "store opens in danger"
    }

    private fun crewLimitTabs(main: MainGame, container: GameContainer, graphics: Graphics): String {
        BrowserDebug.parityNoBackground = true
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val crewKey = state.hotkeyManager.byID.getValue(xyz.znix.xftl.game.VanillaHotkeys.SHIP_CREW)
        state.shipUI.hotkeyPressed(crewKey, container.input)
        state.shipUI.diagnosticOpenShipWindow ?: error("no ship window")
        BrowserEngine.resetInput()
        // The tab row (in the original's dismiss confirmation frame the tabs are at y 82..95 about x 400).
        val x0 = 250; val y0 = 70; val w = 500; val h = 48
        repeat(2) { main.render(container, graphics) }
        val under = BrowserPixels.read(x0, y0, w, h)
        // Crew join with the windows shut, and the manifest opens by itself (CommandGui::OnLoop: IsCrewOverFull).
        state.shipUI.diagnosticCloseWindow()
        val human = state.blueprintManager["human"] as xyz.znix.xftl.crew.CrewBlueprint
        while (!state.playerHasTooManyCrew())
            state.player.addCrewMember(xyz.znix.xftl.crew.LivingCrewInfo.generateRandom(human, state), false)
        state.updatePlayerCrew()
        repeat(3) { main.render(container, graphics) }
        val window = state.shipUI.diagnosticOpenShipWindow ?: error("the crew manifest did not open over the crew limit")
        val over = BrowserPixels.read(x0, y0, w, h)
        val parts = Parts()
        parts.part("tab row") {
            var differ = 0
            var first = ""
            for (i in 0 until w * h) {
                // The HUD's FTL label (CHARGING over 552..594 x 70..84) pulses on its own clock.
                if (x0 + i % w in 545..600 && y0 + i / w < 86) continue
                if ((0 until 3).all { under[i * 4 + it] == over[i * 4 + it] }) continue
                if (differ++ == 0) first = "(${x0 + i % w}, ${y0 + i / w})"
            }
            check(differ == 0) { "$differ tab-row pixels change over the crew limit, the first at $first" }
        }
        // The over-capacity box, inside its side edges: the first row of its light top, the title's (28,21,21) lines and
        // the first row of the light text on the dark panel below.
        parts.part("over-capacity box") {
            val drop = window.buttons.filterIsInstance<xyz.znix.xftl.game.ShipEquipmentPanel.SellDropBox>()
                .firstOrNull { it.boxType == xyz.znix.xftl.game.ShipEquipmentPanel.SellDropBox.Type.TOO_MANY_CREW }
                ?: error("no over-capacity box")
            val art = drop.diagnosticArtOrigin
            val bx = art.x + 30; val by = art.y - 2; val bw = 210; val bh = 175
            val box = BrowserPixels.read(bx, by, bw, bh)
            fun rowCount(y: Int, test: (Int, Int, Int) -> Boolean) = (0 until bw).count { x ->
                val i = (y * bw + x) * 4
                test(box[i].toInt() and 0xff, box[i + 1].toInt() and 0xff, box[i + 2].toInt() and 0xff)
            }
            val light = { r: Int, g: Int, b: Int -> r >= 225 && g >= 225 && b >= 225 }
            val top = (0 until bh).firstOrNull { y -> rowCount(y, light) >= 100 }
                ?: error("no light top on the over-capacity box (art at ${art.x}, ${art.y})")
            val titleRows = (0 until bh).filter { y -> rowCount(y) { r, g, b -> abs(r - 28) <= 2 && abs(g - 21) <= 2 && abs(b - 21) <= 2 } > 0 }
            val second = titleRows.zipWithNext().firstOrNull { it.second - it.first > 1 }?.second
            val lastTitle = titleRows.lastOrNull() ?: error("no title on the over-capacity box")
            val bodyTop = (lastTitle until bh).firstOrNull { y -> rowCount(y, light) in 1..99 }
            val rel = listOf(titleRows.firstOrNull(), second, bodyTop).map { it?.minus(top) }
            check(rel == listOf(6, 34, 76)) { "over-capacity box title, second line and text at $rel below its top, the original 6, 34, 76" }
        }
        // A click on another tab: the crew tab stays.
        parts.part("tab click") {
            val before = window.diagnosticState
            window.diagnosticClickTab(xyz.znix.xftl.game.ShipWindow.Tab.UPGRADES)
            check(state.shipUI.diagnosticOpenShipWindow === window && window.diagnosticState == before) {
                "a tab click left the crew tab over the limit (${window.diagnosticState})"
            }
        }
        state.shipUI.diagnosticCloseWindow()
        BrowserDebug.parityNoBackground = false
        parts.done()
        return "tabs over the crew limit"
    }
}
