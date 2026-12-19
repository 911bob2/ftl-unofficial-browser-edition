package ftl.browser

import org.lwjgl.opengl.GL11
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.ShipProgression
import xyz.znix.xftl.hangar.HangarLayout
import xyz.znix.xftl.hangar.SelectShipState
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.sys.GameContainer

/**
 * Hyperspace on screen:
 *
 * - Text load order. ResourceControl::LoadText (1.6.9 0x5a45a0) reads every `data/text*.xml` in ftl.dat's index order,
 *   which is sorted by path hash (rotate right by 5, xor the lower-case byte), and TextLibrary::LoadText (0x5aa3c0) lets
 *   the later definition of a name replace the earlier one. Every name two English text files define with different
 *   texts has the text of the later file in that order (in Multiverse the cloaking tooltip is text_misc.xml's,
 *   not text_tooltips.xml's).
 * - Hangar system boxes. Hyperspace's ShipBuilder::CreateSystemBoxes (CustomSystems.cpp 897-958) lists shields, engines,
 *   oxygen, weapons, drones, medbay, teleporter, cloaking, artillery, clonebay, mind, hacking, temporal, pilot, sensors,
 *   doors, battery, then the custom systems (in HS Lanius A shows the clone bay and hacking before piloting,
 *   sensors and doors; the original goes by system id).
 * - Hangar boxes and the ship. Hyperspace's ShipBuilder::OnRender rewrite (CustomShipSelect.cpp 2929-2993) draws the
 *   ship before the equipment, ship select, achievement and AE boxes and the headings; the original (1.6.14 0x4edb80)
 *   draws them before the ship. Drawn alone on a black frame, the panels come from the call after the ship under
 *   Hyperspace and from the one before it otherwise.
 * - Hyperspace's quest and victory marks. A custom entry's quest icon and victory icon show "New!" once the quest or
 *   victory is won, until a new run (see [newMarks]), centred in the icon's own frame (in HS the
 *   quest icon's "New!" starts at x 242); the stats screen's custom achievements and the pause
 *   menu's custom ship, victory and quest icons too ([statsMarks], [pauseMarks]).
 */
internal object GameplayParityR34HsChecks {
    private const val LANIUS_A = "PLAYER_SHIP_ANAEROBIC"

    /** CustomSystems.cpp 910, ShipBuilder::CreateSystemBoxes' list. */
    private val HS_BOX_ORDER = listOf("shields", "engines", "oxygen", "weapons", "drones", "medbay", "teleporter", "cloaking",
        "artillery", "clonebay", "mind", "hacking", "temporal", "pilot", "sensors", "doors", "battery")

    /** The systems by id (SystemBlueprint ids 0 to 15). */
    private val SYSTEM_IDS = listOf("shields", "engines", "oxygen", "weapons", "drones", "medbay", "pilot", "sensors", "doors",
        "teleporter", "cloaking", "artillery", "battery", "clonebay", "mind", "hacking")

    /** The seven files in alphabetical order, a plain sorted read (only to count the names the hash order decides). */
    private val OLD_ORDER = listOf("achievements", "blueprints", "events", "misc", "sectorname", "tooltips", "tutorial").map { "data/text_$it.xml" }

    /** Every case runs (each restores what it changed); the failures, if any, are reported together. */
    fun run(main: MainGame, container: GameContainer, graphics: Graphics): String {
        val failures = ArrayList<String>()
        fun case(name: String, body: () -> String): String =
            try { body() } catch (e: IllegalStateException) { failures += e.message ?: name; "$name: failed" }
        val text = case("text order") { textOrder(main) }
        val hangar = case("hangar") { hangar(main, container, graphics) }
        val marks = if (HS.active) case("new marks") { newMarks(main, container, graphics) } else "new marks: vanilla"
        val stats = if (HS.active) case("stats marks") { statsMarks(main, container, graphics) } else "stats marks: vanilla"
        val pause = if (HS.active) case("pause marks") { pauseMarks(main, container, graphics) } else "pause marks: vanilla"
        check(failures.isEmpty()) { failures.joinToString(" || ") }
        return "r34 hs: $text; $hangar; $marks; $stats; $pause"
    }

    /**
     * Screenshot probe (`hsRuntimeProbe("r34-hs-shots [ship]")`, not part of the check): the hangar on the given ship
     * (default Multiverse's PLAYER_SHIP_FLAGSHIP) after its quest was won by an event
     * (CustomShipUnlocks::UnlockShip with isEvent) and the run lost, back in the hangar: JSON with the frame as a PNG
     * data URL. The profile is restored afterwards.
     */
    fun shots(main: MainGame, container: GameContainer, graphics: Graphics, args: List<String>): String {
        check(HS.active) { "Hyperspace is not active" }
        val ship = args.firstOrNull() ?: "PLAYER_SHIP_FLAGSHIP"
        val unlocks = xyz.znix.xftl.hs.ship.HsShipUnlocks
        val storedProfile = BrowserFiles.getProfile(); val storedRun = BrowserFiles.getRun()
        val profileXml = BrowserXml.write(main.profile.snapshot())
        val mode = main.gameContent.enableAdvancedEdition
        val savedPreference = main.profile.lastAdvancedEdition
        val savedGlobal = BrowserFiles.enableAE
        val savedSeed = xyz.znix.xftl.hs.sector.HsSeeds.isCustomSeed
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        try {
            xyz.znix.xftl.hs.ship.HsAchievements.resetFlags()
            xyz.znix.xftl.hs.sector.HsSeeds.isCustomSeed = false
            unlocks.unlockAllShips()
            unlocks.unlockShip(ship, true, true, true, 1)
            main.changeHangarMode(true, ship, Difficulty.NORMAL)
            val hangar = main.currentState as SelectShipState
            repeat(3) { main.render(container, graphics) }
            xyz.znix.xftl.rendering.DrawQueue.drain()
            return "{\"ship\":${BrowserDebug.quote(hangar.selectedShipId)},\"quest\":${unlocks.checkCustomShipUnlockQuest(ship)}," +
                "\"png\":${BrowserDebug.quote(BrowserCanvasShot.png())}}"
        } finally {
            main.profile.restore(BrowserXml.parse(profileXml))
            BrowserFiles.setProfile(storedProfile); BrowserFiles.setRun(storedRun)
            xyz.znix.xftl.hs.ship.HsAchievements.resetFlags()
            xyz.znix.xftl.hs.sector.HsSeeds.isCustomSeed = savedSeed
            main.changeHangarMode(mode, ShipProgression.KESTREL, Difficulty.NORMAL)
            main.profile.lastAdvancedEdition = savedPreference
            BrowserFiles.enableAE = savedGlobal
            main.switchToMainMenu()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
    }

    /** The 32 px icon box at ([x], [y]) of the drawn frame. */
    private fun box(x: Int, y: Int) = BrowserPixels.read(x + HangarLayout.achievementDx, y + HangarLayout.achievementDy, 32, 32)

    private fun yellow(p: ByteArray, i: Int) = (p[i].toInt() and 255) >= 235 && (p[i + 1].toInt() and 255) >= 235 && (p[i + 2].toInt() and 255) in 30..80

    /** Pixels of [a] in the "New!" colour (255, 255, 50) that [b] does not have. */
    private fun newPixels(a: ByteArray, b: ByteArray): Int {
        var n = 0
        for (i in a.indices step 4) if (yellow(a, i) && !yellow(b, i)) n++
        return n
    }

    /**
     * The leftmost "New!" column on the 32 px icon at ([x], [y]) of the drawn frame, or null. CAchievement::OnRender's
     * hook prints it centred on x + 16 inside GL_Translate(pos) (ShipUnlocks.cpp 1488, 1523-1529), so roundf takes an
     * odd width's half pixel away from the icon's 16: English "New!" in font 12 (35 px) starts 2 px left of the icon,
     * as the original's quest icon at 244 shows it at 242.
     */
    private fun newMarkLeft(x: Int, y: Int, dx: Int = 0, dy: Int = 0): Int? {
        val px = BrowserPixels.read(x - 8 + dx, y + 14 + dy, 48, 16)
        var left: Int? = null
        for (i in px.indices step 4) if (yellow(px, i)) { val c = (i / 4) % 48; if (left == null || c < left) left = c }
        return left?.let { it - 8 }
    }

    /** Whether the English "New!" applies, so the original's left edge holds. */
    private fun englishNewMark(main: MainGame) = main.gameContent.translator["new_achievement"] == "New!"

    /**
     * Hyperspace's custom quest and victory marks: CustomShipUnlocks::UnlockShip with isEvent and SetVictoryAchievement
     * set the achievement's newAchievement (ShipUnlocks.cpp 408-416, 1215-1228), ShipBuilder::OnRender draws the quest
     * icon at (244, 404) and the victory icon at (244, 438) with CAchievement::OnRender's "New!" (CustomShipSelect.cpp
     * 3217-3238, ShipUnlocks.cpp 1523-1529), and AchievementTracker::ResetFlags (a new run) clears them. The first entry
     * with a quest (an EVENT unlock on one of its layouts) is shown before and after its quest and victory and after the
     * reset. The profile is restored afterwards.
     */
    private fun newMarks(main: MainGame, container: GameContainer, graphics: Graphics): String {
        if (HangarLayout.touch) return "new marks: touch layout"
        val event = xyz.znix.xftl.hs.ship.HsShipUnlocks.Type.EVENT
        val button = xyz.znix.xftl.hs.ship.HsShips.buttons.firstOrNull { b ->
            (0..2).any { v -> xyz.znix.xftl.hs.ship.HsShipUnlocks.unlocksOf(xyz.znix.xftl.hs.ship.HsShips.variantName(b.name, v)).any { it.type == event } }
        } ?: return "new marks: no Hyperspace entry with a quest"
        val layout = (0..2).map { xyz.znix.xftl.hs.ship.HsShips.variantName(button.name, it) }
            .first { n -> xyz.znix.xftl.hs.ship.HsShipUnlocks.unlocksOf(n).any { it.type == event } }
        val unlocks = xyz.znix.xftl.hs.ship.HsShipUnlocks
        val storedProfile = BrowserFiles.getProfile(); val storedRun = BrowserFiles.getRun()
        val profileXml = BrowserXml.write(main.profile.snapshot())
        val mode = main.gameContent.enableAdvancedEdition
        val savedPreference = main.profile.lastAdvancedEdition
        val savedGlobal = BrowserFiles.enableAE
        val savedPopup = unlocks.victoryPopup
        val savedSeed = xyz.znix.xftl.hs.sector.HsSeeds.isCustomSeed
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        try {
            xyz.znix.xftl.hs.ship.HsAchievements.resetFlags()
            unlocks.victoryPopup = { _, _ -> }
            // an unseeded run's quest and victory (a seeded one records neither without <seeds allowAchievements>)
            xyz.znix.xftl.hs.sector.HsSeeds.isCustomSeed = false
            main.changeHangarMode(true, layout, Difficulty.NORMAL)
            val hangar = main.currentState as SelectShipState
            main.render(container, graphics)
            check(hangar.selectedShipId == layout) { "could not select $layout (${hangar.selectedShipId})" }
            // a quest from an event (silent: no popup), then a victory with the layout
            unlocks.unlockShip(layout, true, false, true, 1)
            unlocks.victory(layout, 1)
            check(unlocks.isNewQuest(if (button.splitUnlockQuestAchievement) layout else button.name)) { "$layout: the quest is not new" }
            main.render(container, graphics); main.render(container, graphics)
            val marked = listOf(box(244, 404), box(244, 438))
            val markedLeft = newMarkLeft(244, 404, HangarLayout.achievementDx, HangarLayout.achievementDy)
            xyz.znix.xftl.hs.ship.HsAchievements.resetFlags()
            main.render(container, graphics); main.render(container, graphics)
            val reset = listOf(box(244, 404), box(244, 438))
            val shown = IntArray(2) { newPixels(marked[it], reset[it]) }
            val left = IntArray(2) { newPixels(reset[it], marked[it]) }
            val where = "$layout: quest/victory New! pixels ${shown.joinToString("/")}, after the reset ${left.joinToString("/")}"
            check(shown.all { it > 0 }) { "Hyperspace hangar: no New! mark on the quest or victory icon after they were won ($where)" }
            check(left.all { it == 0 }) { "Hyperspace hangar: New! colour left after a new run's reset ($where)" }
            if (englishNewMark(main)) check(markedLeft == -2) {
                "Hyperspace hangar: the quest icon's New! starts ${markedLeft?.let { "at icon x ${if (it >= 0) "+" else ""}$it" } ?: "nowhere"}, the original 2 px left of the icon (242 for the icon at 244)"
            }
            return "new marks: $where, quest New! from icon x $markedLeft"
        } finally {
            unlocks.victoryPopup = savedPopup
            xyz.znix.xftl.hs.sector.HsSeeds.isCustomSeed = savedSeed
            main.profile.restore(BrowserXml.parse(profileXml))
            BrowserFiles.setProfile(storedProfile); BrowserFiles.setRun(storedRun)
            xyz.znix.xftl.hs.ship.HsAchievements.resetFlags()
            main.changeHangarMode(mode, ShipProgression.KESTREL, Difficulty.NORMAL)
            main.profile.lastAdvancedEdition = savedPreference
            BrowserFiles.enableAE = savedGlobal
            main.switchToMainMenu()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
    }

    /**
     * The stats screen's custom achievements: CustomScoreKeeper::OnRender and CustomAchievementSection::OnRender ask
     * CAchievement::OnRender for its "New!" (CustomScoreKeeper.cpp 589, 606; CustomAchievements.cpp 704), which
     * CustomAchievementTracker::SetAchievement sets on a new unlock (CustomAchievements.cpp 486) and a new run clears.
     * The first shown custom page's first shown achievement, at (645 + 59, 100 + 63), with and without the flag.
     */
    private fun statsMarks(main: MainGame, container: GameContainer, graphics: Graphics): String {
        if (xyz.znix.xftl.game.TouchMode.enabled) return "stats marks: touch layout"
        val pages = xyz.znix.xftl.hs.ship.HsAchievements.pages
        if (pages.none { it.visible() }) return "stats marks: no shown custom achievement page"
        val stats = BrowserStatisticsState(main, null)
        var ach: xyz.znix.xftl.hs.ship.HsAchievements.CustomAchievement? = null
        var saved = false
        try {
            stats.render(container, graphics)
            stats.mousePressed(xyz.znix.xftl.sys.Input.MOUSE_LEFT_BUTTON, 900, 60)
            stats.render(container, graphics)
            stats.mousePressed(xyz.znix.xftl.sys.Input.MOUSE_LEFT_BUTTON, 1200, 100)
            stats.update(container, 0f)
            val page = pages.getOrNull(stats.diagnosticAchievementPage - 1)
                ?: error("stats: no custom achievement page opened (${stats.diagnosticAchievementPage})")
            // the first shown section is drawn from y 100, its first shown achievement at (645 + 59, 100 + 63)
            val a = page.sections.firstOrNull { it.visible() }?.achievements?.firstOrNull { !(it.hidden && !it.unlocked) }
                ?: error("stats: no shown achievement in the first section of custom page ${stats.diagnosticAchievementPage}")
            ach = a
            saved = a.newAchievement
            a.newAchievement = true
            stats.render(container, graphics)
            val marked = BrowserPixels.read(704, 163, 64, 64)
            a.newAchievement = false
            stats.render(container, graphics)
            val plain = BrowserPixels.read(704, 163, 64, 64)
            val shown = newPixels(marked, plain); val left = newPixels(plain, marked)
            check(shown > 0 && left == 0) {
                "Hyperspace stats screen: no New! on a new custom achievement (${a.nameId}: $shown px with the flag, $left without)"
            }
            return "stats marks: ${a.nameId} New! $shown px"
        } finally {
            ach?.newAchievement = saved
            stats.shutdown()
        }
    }

    /**
     * The pause menu of a custom ship: MenuScreen::OnRender asks CAchievement::OnRender for its "New!" (1.6.14 0x5109e0
     * passes 1), and Hyperspace's MenuScreen::Open lists the entry's ship achievements, its victory at (859, 396) and
     * its quest at (859, 362) (CustomShipSelect.cpp 3566-3634). A run on the first entry with an event quest, the quest
     * won by an event and a victory recorded, the menu opened; then a new run's reset. The profile is restored.
     */
    private fun pauseMarks(main: MainGame, container: GameContainer, graphics: Graphics): String {
        if (xyz.znix.xftl.game.TouchMode.enabled) return "pause marks: touch layout"
        val ships = xyz.znix.xftl.hs.ship.HsShips
        val unlocks = xyz.znix.xftl.hs.ship.HsShipUnlocks
        val event = xyz.znix.xftl.hs.ship.HsShipUnlocks.Type.EVENT
        val button = ships.buttons.firstOrNull { b -> (0..2).any { v -> unlocks.unlocksOf(ships.variantName(b.name, v)).any { it.type == event } } }
            ?: return "pause marks: no Hyperspace entry with a quest"
        val layout = (0..2).map { ships.variantName(button.name, it) }.first { n -> unlocks.unlocksOf(n).any { it.type == event } }
        val storedProfile = BrowserFiles.getProfile(); val storedRun = BrowserFiles.getRun()
        val profileXml = BrowserXml.write(main.profile.snapshot())
        val mode = main.gameContent.enableAdvancedEdition
        val savedPreference = main.profile.lastAdvancedEdition
        val savedGlobal = BrowserFiles.enableAE
        val savedPopup = unlocks.victoryPopup
        val savedSeed = xyz.znix.xftl.hs.sector.HsSeeds.isCustomSeed
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        try {
            xyz.znix.xftl.hs.ship.HsAchievements.resetFlags()
            unlocks.victoryPopup = { _, _ -> }
            xyz.znix.xftl.hs.sector.HsSeeds.isCustomSeed = false
            val state = BrowserGameplayParityDiagnostics.fresh(main, container, layout)
            val menu = xyz.znix.xftl.hs.render.HsPauseMenu(state.player)
            if (!(menu.panel && menu.custom && menu.hasQuest))
                return "pause marks: $layout shows no achievements panel with a quest (panel ${menu.panel}, custom ${menu.custom}, quest ${menu.hasQuest})"
            unlocks.unlockShip(layout, true, false, true, 1)
            unlocks.victory(layout, 1)
            state.shipUI.showPauseWindow()
            main.render(container, graphics); main.render(container, graphics)
            val marked = listOf(BrowserPixels.read(859, 362, 32, 32), BrowserPixels.read(859, 396, 32, 32))
            val questLeft = newMarkLeft(859, 362)
            xyz.znix.xftl.hs.ship.HsAchievements.resetFlags()
            main.render(container, graphics); main.render(container, graphics)
            val reset = listOf(BrowserPixels.read(859, 362, 32, 32), BrowserPixels.read(859, 396, 32, 32))
            state.shipUI.escapePressed()
            val shown = IntArray(2) { newPixels(marked[it], reset[it]) }
            val left = IntArray(2) { newPixels(reset[it], marked[it]) }
            val where = "$layout: quest/victory New! pixels ${shown.joinToString("/")}, after the reset ${left.joinToString("/")}, quest New! from icon x $questLeft"
            check(shown.all { it > 0 }) { "Hyperspace pause menu: no New! mark on the quest or victory icon after they were won ($where)" }
            check(left.all { it == 0 }) { "Hyperspace pause menu: New! colour left after a new run's reset ($where)" }
            if (englishNewMark(main)) check(questLeft == -2) { "Hyperspace pause menu: the quest icon's New! is not 2 px left of the icon ($where)" }
            return "pause marks: $where"
        } finally {
            unlocks.victoryPopup = savedPopup
            xyz.znix.xftl.hs.sector.HsSeeds.isCustomSeed = savedSeed
            main.profile.restore(BrowserXml.parse(profileXml))
            BrowserFiles.setProfile(storedProfile); BrowserFiles.setRun(storedRun)
            xyz.znix.xftl.hs.ship.HsAchievements.resetFlags()
            main.changeHangarMode(mode, ShipProgression.KESTREL, Difficulty.NORMAL)
            main.profile.lastAdvancedEdition = savedPreference
            BrowserFiles.enableAE = savedGlobal
            main.switchToMainMenu()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
    }

    /** The ftl.dat index hash of a path. */
    private fun pathHash(path: String): Long {
        var h = 0L
        for (b in path.toByteArray(Charsets.UTF_8)) {
            var c = b.toInt() and 0xff
            if (c in 'A'.code..'Z'.code) c += 32
            h = (((h ushr 5) or (h shl 27)) and 0xffffffffL) xor c.toLong()
        }
        return h
    }

    private fun textOrder(main: MainGame): String {
        val content = main.gameContent
        val df = content.datafile
        val files = df.getAllFiles().map { it.name }
            .filter { it.startsWith("data/text") && it.endsWith(".xml") && !it.startsWith("data/text-") }
            .sortedWith(compareBy<String>({ pathHash(it) }, { it }))
        check(files.isNotEmpty()) { "no data/text*.xml" }
        // The port's own lines (assets/lang/en.xml) are read after the game's and are not part of the rule.
        val own = HashSet<String>()
        val builder = com.pocketwormhole.android.SafeXML.builder()
        builder.expandEntities = false
        builder.build(xyz.znix.xftl.sys.XftlResources.open("assets/lang/en.xml")!!).rootElement.children
            .forEach { e -> e.getAttributeValue("name")?.let { own += it } }
        val defs = LinkedHashMap<String, MutableList<Pair<String, String>>>()
        for (f in files) for (e in df.parseXML(df[f]).rootElement.children) {
            if (e.name != "text") continue
            val name = e.getAttributeValue("name") ?: continue
            defs.getOrPut(name) { ArrayList() } += f to e.text.replace("\\n", "\n")
        }
        val tr = content.translator
        var twice = 0; var decided = 0
        val wrong = ArrayList<String>()
        for ((name, list) in defs) {
            if (name in own || list.map { it.second }.distinct().size < 2) continue
            twice++
            val want = list.last()
            val old = list.filter { it.first in OLD_ORDER }.maxByOrNull { OLD_ORDER.indexOf(it.first) }
            if (old?.second != want.second) decided++
            val got = tr.getIn("en", name)
            if (got != want.second) wrong += "$name is '${got.take(48)}', the last file in ftl.dat's order " +
                "(${want.first.substringAfterLast('/')}) has '${want.second.take(48)}'"
        }
        check(wrong.isEmpty()) { "texts not from the last file: ${wrong.take(4).joinToString(" | ")}" + (if (wrong.size > 4) " (+${wrong.size - 4})" else "") }
        return "text order: ${files.size} files (${files.joinToString(",") { it.removePrefix("data/").removeSuffix(".xml") }}), " +
            "$twice names with two texts, each the later file's ($decided where the old fixed order gave the other)"
    }

    /** Pixels [draw] leaves lit on a black frame (game coordinates, no transform). */
    private fun drawn(graphics: Graphics, draw: (Graphics) -> Unit): Int {
        GL11.glClearColor(0f, 0f, 0f, 1f)
        GL11.glClear(GL11.GL_COLOR_BUFFER_BIT)
        graphics.markCurrentImageTransformSource()
        graphics.pushTransform()
        try { graphics.loadIdentityMatrix(); draw(graphics) } finally { graphics.popTransform() }
        val px = BrowserPixels.read(0, 0, 1280, 720)
        var n = 0
        for (i in px.indices step 4) {
            if ((px[i].toInt() and 255) > 8 || (px[i + 1].toInt() and 255) > 8 || (px[i + 2].toInt() and 255) > 8) n++
        }
        return n
    }

    private fun hangar(main: MainGame, container: GameContainer, graphics: Graphics): String {
        if (HangarLayout.touch) return "hangar: touch layout, panels over the ship"
        val mode = main.gameContent.enableAdvancedEdition
        val savedPreference = main.profile.lastAdvancedEdition
        val savedGlobal = BrowserFiles.enableAE
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        try {
            main.changeHangarMode(true, LANIUS_A, Difficulty.NORMAL)
            val hangar = main.currentState as SelectShipState
            main.render(container, graphics)
            check(hangar.selectedShipId == LANIUS_A) { "could not select $LANIUS_A (${hangar.selectedShipId})" }
            val p = hangar.hangarPresentation
            val before = drawn(graphics) { p.drawUnderShip(it) }
            val after = drawn(graphics) { p.drawOverShip(it) }
            main.render(container, graphics)
            val boxes = p.diagnosticSystemBoxes
            if (!HS.active) {
                check(before > 0 && after == 0) { "the hangar panels are drawn after the ship ($before px before, $after px after)" }
                return "hangar: panels before the ship ($before px); Lanius A boxes ${boxes.joinToString(",")}"
            }
            val problems = ArrayList<String>()
            if (!(before == 0 && after > 0)) problems += "Hyperspace: the hangar panels are drawn before the ship ($before px before, $after px after)"
            val listed = boxes.filter { it in HS_BOX_ORDER }
            if (!(listed == listed.sortedBy { HS_BOX_ORDER.indexOf(it) } && boxes.take(listed.size) == listed)) {
                problems += "Hyperspace hangar system boxes of Lanius A: ${boxes.joinToString(",")}, CreateSystemBoxes' order " +
                    listed.sortedBy { HS_BOX_ORDER.indexOf(it) }.joinToString(",") + " then the custom systems"
            }
            check(problems.isEmpty()) { problems.joinToString(" || ") }
            // Lanius A (the recorded HS hangar) has the clone bay and hacking, which system id puts last.
            val decisive = listed != listed.sortedBy { SYSTEM_IDS.indexOf(it) }
            return "hangar: panels after the ship ($after px); Lanius A boxes ${boxes.joinToString(",")}" +
                if (decisive) " (system id order differs)" else " (same as by system id)"
        } finally {
            main.changeHangarMode(mode, ShipProgression.KESTREL, Difficulty.NORMAL)
            main.profile.lastAdvancedEdition = savedPreference
            BrowserFiles.enableAE = savedGlobal
            main.switchToMainMenu()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
    }
}
