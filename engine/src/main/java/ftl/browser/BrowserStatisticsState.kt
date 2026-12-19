package ftl.browser

import xyz.znix.xftl.SILFontLoader
import xyz.znix.xftl.BlueprintManager
import xyz.znix.xftl.Constants
import xyz.znix.xftl.game.*
import xyz.znix.xftl.rendering.*
import xyz.znix.xftl.sys.*

/**
 * Independent score/ship and statistics/achievement panels from the original.
 * [menuBackground] is the main menu that opened the scores; it keeps drawing behind them and is freed with them.
 */
class BrowserStatisticsState(private val main: MainGame, private val previous: InGameState?,
                             private val menuBackground: MainGame.GameState? = null) : MainGame.GameState(),
    xyz.znix.xftl.game.TouchRouter.LiftTargets, xyz.znix.xftl.game.TouchRouter.Bare {
    private val touch = TouchMode.enabled
    private val resources = ResourceContext()
    private val content = main.gameContent
    // Scores remain visible for AE-only ships even when the next new run is
    // configured for vanilla. This metadata does not change gameplay content.
    private val blueprints = if (content.enableAdvancedEdition) content.blueprintManager else BlueprintManager(content.datafile, true)
    private val nativeFonts = HashMap<Int, NativeFonts.NativeFont>()
    private fun nf(id: Int) = nativeFonts.getOrPut(id) { NativeFonts.font(content::getFont, id) }
    private val white = Colour(1f, 1f, 1f)
    private val profile = main.profile
    private val run = previous?.browserProgress?.snapshot()
    private var shipBest = false
    private var achievements = false
    private var familyIndex = 0
    private var layoutIndex = 0
    private var shipList = false
    private var mouseX = 0
    private var mouseY = 0
    private val muted = Colour(.58f, .60f, .57f)
    // The scorekeeper's highlight colour (Victory, Advanced, New! and records set this run).
    private val highlightText = Colour(255, 255, 50)
    // Hyperspace (CustomScoreKeeper.cpp): the ship best panel walks the HS hangar entries (vanilla first unless the
    // first page is hidden); a layout counts when its variant exists and is unlocked.
    private val hs = xyz.znix.xftl.hs.HS.active
    private fun available(id: String) = profile.isShipUnlocked(id) &&
        (!hs || (xyz.znix.xftl.hs.ship.HsHangar.variantExists(id) && blueprints.getOrNull(id) != null))
    private val families = (if (hs) xyz.znix.xftl.hs.ship.HsHangar.familyTable(content.shipFamilies,
        xyz.znix.xftl.hangar.SelectShipState.NATIVE_ORDER) else content.shipFamilies).families
        .filter { family -> family.ships.any { available(it) } }.let { if (touch && !hs) touchOrder(it) else it }
    private val currentFamily get() = families[familyIndex]
    // ScoreKeeper::KeyDown's Up/Down can show a layout the ship lacks (the Crystal's and Lanius's C): its name, no layout
    // lit, no scores, the ship's class as the title (as in the original).
    private val ship get() = currentFamily.ships.getOrNull(layoutIndex) ?: (currentFamily.ships.first() + "_" + (layoutIndex + 1))
    val diagnosticTab get() = if (achievements) "ACHIEVEMENTS" else "STATISTICS"
    val diagnosticScoresTab get() = if (shipBest) "SHIP_BEST" else "TOP_SCORES"
    val diagnosticShip get() = ship
    val diagnosticShipList get() = shipList
    /** The SHIP BEST page of [id]'s ship and layout; false when that ship is not on the page's list. */
    internal fun diagnosticShowShip(id: String): Boolean {
        val f = families.indexOfFirst { id in it.ships }
        if (f < 0) return false
        shipBest = true; familyIndex = f; layoutIndex = families[f].ships.indexOf(id)
        return true
    }
    private data class HitAchievement(val achievement: Achievement, val x: Int, val y: Int, val size: Int)
    private val achievementHits = ArrayList<HitAchievement>()

    // Hyperspace custom achievement pages (CustomScoreKeeper::currentAchievementPage; 0 = the vanilla page).
    private val hsAch = xyz.znix.xftl.hs.HS.active && xyz.znix.xftl.hs.ship.HsAchievements.pages.isNotEmpty()
    private var hsPage = 0
    val diagnosticAchievementPage get() = hsPage
    private data class HitCustom(val ach: xyz.znix.xftl.hs.ship.HsAchievements.CustomAchievement, val x: Int, val y: Int)
    private val customHits = ArrayList<HitCustom>()

    override fun shutdown() { resources.freeAll(); listHost?.shutdown(); menuBackground?.shutdown() }
    override fun update(container: GameContainer, delta: Float) {
        mouseX = container.input.mouseX; mouseY = container.input.mouseY
        if (touch) return touchUpdate(container, delta)
        if (shipList) listHost?.let { it.mousePos.x = mouseX; it.mousePos.y = mouseY; nativeList?.update() }
        (content.sounds as? RealSoundManager)?.let { it.updateLoopedSounds(true); it.updateMusic(delta) }
    }
    private fun img(path: String) = content.getImg("img/$path")
    private fun label(id: String) = content.translator[id]
    override fun render(container: GameContainer, g: Graphics) {
        if (touch) return renderTouch(container, g)
        if (previous != null) {
            // ScoreKeeper::OnRender (0x0044ab10) opened from the game over screen: the game stays behind, dimmed
            // as that screen left it, without the game over box.
            val gameOver = previous.shipUI.gameOverWindow
            gameOver?.hiddenBehindScores = true
            previous.renderingDeltaTime = 0f
            previous.render(container, g)
            gameOver?.hiddenBehindScores = false
            g.tooltip = null
        } else if (menuBackground != null) {
            // MainMenu::OnRender (0x004cbb70) with the scores open: the whole menu (logo, buttons, the Into the
            // Breach banner, the version line) under the 0.15 colour tint, then ScoreKeeper::OnRender untinted.
            Graphics.tint = PlayerShipUI.FOCUS_TINT
            try { menuBackground.render(container, g) } finally { Graphics.tint = Colour.white }
            g.tooltip = null
        } else {
            img(if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.render.HsTitleScreen.imagePath("img/main_menus/main_base2.png").removePrefix("img/") else "main_menus/main_base2.png").draw(0, 0)
            g.colour = Colour(0f, 0f, 0f, .85f); g.fillRect(0, 0, 1280, 720)
        }
        img("scoreUI/score_main_left_${if (shipBest) 2 else 1}.png").draw(0, 0)
        if (!(achievements && hsPage > 0 && drawHsPageBackground(645, 0)))
            img("scoreUI/score_main_right_${if (achievements) 2 else 1}.png").draw(645, 0)
        tab("topscores", 43, 302, !shipBest)
        tab("shipbest", 338, 291, shipBest)
        tab("stats", 651, 193, !achievements)
        tab("achieve", 838, 387, achievements)
        drawTabLabels()
        achievementHits.clear(); customHits.clear(); drawScores(g)
        if (achievements && hsPage > 0) drawHsPage(g) else if (achievements) drawAchievements(g) else drawStatistics()
        if (achievements && hsAch) drawHsPageButtons()
        // ScoreKeeper::OnInit (0x0044eb10): CLOSE is a TextButton at (1086, 627), 138 x 46, corners 8, font 64,
        // in score_close_box 15 px up and left.
        img("scoreUI/score_close_box.png").draw(1071, 612)
        // ScoreKeeper's buttons hover through GenericButton::MouseMove (0x58dd90): strictly inside.
        val closeHovered = !shipList && xyz.znix.xftl.ui.NativeHit.inside(mouseX, mouseY, 1086, 627, 138, 46)
        g.colour = if (closeHovered) xyz.znix.xftl.hs.render.HsColors.tbSelected() else xyz.znix.xftl.hs.render.HsColors.tbActive()
        Buttons.drawChamfer(g, 1086, 627, 138, 46, 8)
        nf(64).printButtonLabel(1086, 627, 138, 46, label("button_close"), xyz.znix.xftl.hs.render.HsColors.tbText())
        if (shipList) nativeList?.draw(container, g)
        drawAchievementTooltip(g)
        drawHsTooltip(g)
    }

    // ---- Hyperspace: CustomAchievementPage / Section rendering and the page buttons (CustomScoreKeeper OnRender) ----
    // Ported from FTL-Hyperspace (GPL-3.0-or-later) 1b05a07 src/game/Gameplay/CustomAchievements.cpp and CustomScoreKeeper.cpp.

    private fun hsImg(path: String): Image? = if (content.datafile.getOrNull("img/$path") != null) img(path) else null

    /** CustomAchievementPage::RenderBackground: score_main_right_2a with 2b behind each visible section's box. */
    private fun drawHsPageBackground(x: Int, y: Int): Boolean {
        val tex1 = hsImg("scoreUI/score_main_right_2a.png") ?: return false
        val tex2 = hsImg("scoreUI/score_main_right_2b.png")
        if (tex2 == null) { tex1.draw(x, y); return true }
        val w = tex1.width.toFloat(); val h = tex1.height.toFloat()
        fun part(t: Image, px: Float, py: Float, pw: Float, ph: Float, u0: Float, u1: Float, v0: Float, v1: Float) =
            t.draw(px, py, px + pw, py + ph, u0 * t.width, v0 * t.height, u1 * t.width, v1 * t.height)
        part(tex1, x.toFloat(), y.toFloat(), 36f, h, 0f, 36f / w, 0f, 1f)
        part(tex1, x + 564f, y.toFloat(), w - 564f, h, 564f / w, 1f, 0f, 1f)
        var yy = 100f; var y0 = 0f
        val page = xyz.znix.xftl.hs.ship.HsAchievements.pages[hsPage - 1]
        for (section in page.sections) {
            if (!section.visible()) continue
            var y1 = yy + 53f
            part(tex1, x + 36f, y0, 528f, y1 - y0, 36f / w, 564f / w, y0 / h, y1 / h)
            y0 = y1
            yy += section.height()
            y1 = yy - 23f
            part(tex2, x + 36f, y0, 528f, y1 - y0, 36f / w, 564f / w, y0 / h, y1 / h)
            y0 = y1
        }
        part(tex1, x + 36f, y0, 528f, h - y0, 36f / w, 564f / w, y0 / h, 1f)
        return true
    }

    /** CustomAchievementPage::OnRender at (645, 0): sections from y 100 down, each its heading, box and rows of seven. */
    private fun drawHsPage(g: Graphics) {
        val tracker = xyz.znix.xftl.hs.ship.HsAchievements
        val page = tracker.pages.getOrNull(hsPage - 1) ?: return
        var y = 100
        val x = 645
        for (section in page.sections) {
            if (!section.visible()) continue
            val heading = if (section.unlockedCount() < 1 && section.secretHeading != null) section.secretHeading!! else section.heading
            nf(24).print(x + 60f, y.toFloat(), heading.get(content.translator), tracker.textColour)
            val height = section.height()
            val border = hsImg("scoreUI/score_main_right_border.png")
            if (border != null) {
                val w2 = border.width / 2; val h2 = border.height / 2
                val x0 = x + 300 - w2; val y0 = y + 95 - h2; val y1 = y + height - 65 + h2
                val half = h2.toFloat()
                border.draw(x0.toFloat(), y0.toFloat(), (x0 + border.width).toFloat(), (y0 + h2).toFloat(), 0f, 0f, border.width.toFloat(), half)
                border.draw(x0.toFloat(), (y0 + h2).toFloat(), (x0 + border.width).toFloat(), (y0 + h2 + height - 160).toFloat(), 0f, half, border.width.toFloat(), border.height - half)
                border.draw(x0.toFloat(), (y1 - h2).toFloat(), (x0 + border.width).toFloat(), y1.toFloat(), 0f, border.height - half, border.width.toFloat(), border.height.toFloat())
            } else {
                g.colour = tracker.outlineColour
                for (t in 0 until 4) g.drawRect(x + 36 + t, y + 53 + t, 528 - 1 - 2 * t, height - 76 - 1 - 2 * t)
            }
            var i = -1; var j = 0
            for (ach in section.achievements) {
                if (ach.hidden && !ach.unlocked) continue
                i++
                if (i >= 7) { i = 0; j++ }
                drawCustomAchievement(g, ach, x + 59 + 70 * i, y + 63 + 70 * j)
            }
            y += height
        }
    }

    /** CAchievement::OnRender for a custom achievement: its icon, and while locked the overlay and lock image. */
    private fun drawCustomAchievement(g: Graphics, ach: xyz.znix.xftl.hs.ship.HsAchievements.CustomAchievement, x: Int, y: Int) {
        if (ach.icon.isNotEmpty()) hsImg(ach.icon)?.draw(x, y)
        if (!ach.unlocked) {
            g.colour = Colour(0f, 0f, 0f, 0.75f); g.fillRect(x, y, 64, 64)
            (if (ach.lockImage.isNotEmpty()) hsImg(ach.lockImage) else null)?.draw(x, y) ?: img("customizeUI/box_lock_on.png").draw(x + 24, y + 21)
        }
        // CustomScoreKeeper::OnRender and CustomAchievementSection::OnRender ask for the hook's "New!"
        if (ach.newAchievement) xyz.znix.xftl.hs.render.HsNewMark.draw(nf(12), content.translator["new_achievement"], x, y, 64)
        val over = !shipList && mouseX > x && mouseX < x + 64 && mouseY > y && mouseY < y + 64
        g.colour = if (over) Constants.ACHIEVEMENT_OUTLINE_HIGHLIGHT else Constants.ACHIEVEMENT_OUTLINE
        g.drawRect(x, y, 63, 63); g.drawRect(x + 1, y + 1, 61, 61)
        customHits += HitCustom(ach, x, y)
    }

    /** The page buttons (customizeUI/button_arrow at (1152,95) and, mirrored, (1192,95)) and "page/pages" right-aligned at (1150,84). */
    private fun drawHsPageButtons() {
        val tracker = xyz.znix.xftl.hs.ship.HsAchievements
        for ((bx, mirror) in listOf(1152 to false, 1192 to true)) {
            val base = img("customizeUI/button_arrow_on.png")
            val hovered = !shipList && xyz.znix.xftl.ui.NativeHit.inside(mouseX, mouseY, bx, 95, base.width, base.height)
            val im = if (hovered) img("customizeUI/button_arrow_select2.png") else base
            if (mirror) im.draw((bx + im.width).toFloat(), 95f, bx.toFloat(), 95f + im.height, 0f, 0f, im.width.toFloat(), im.height.toFloat())
            else im.draw(bx, 95)
        }
        nf(24).printRight(1150f, 84f, "${hsPage + 1}/${tracker.pages.size + 1}", tracker.textColour)
    }

    private fun hsPageButtonAt(x: Int, y: Int): Int? {
        if (!hsAch || !achievements) return null
        val base = img("customizeUI/button_arrow_on.png")
        if (!xyz.znix.xftl.ui.NativeHit.insideY(y, 95, base.height)) return null
        return when { xyz.znix.xftl.ui.NativeHit.insideX(x, 1152, base.width) -> -1; xyz.znix.xftl.ui.NativeHit.insideX(x, 1192, base.width) -> 1; else -> null }
    }

    private fun drawHsTooltip(g: Graphics) {
        if (shipList) return
        val hit = customHits.firstOrNull { mouseX > it.x && mouseX < it.x + 64 && mouseY > it.y && mouseY < it.y + 64 } ?: return
        val a = hit.ach
        val difficulty = if (a.unlocked && a.multiDifficulty) "\n\n" + content.translator["ach_" + listOf("easy", "normal", "hard").getOrElse(a.difficulty) { "easy" }] else ""
        val progress = if (!a.unlocked && a.progressMax > 0) "\n\n${a.progress}/${a.progressMax}" else ""
        NativeTooltip.draw(g, tooltipTitleFont, tooltipFont, mouseX, mouseY, a.shownName?.get(content.translator) ?: a.nameId,
            (a.shownDescription?.get(content.translator) ?: "") + progress + difficulty)
    }
    /**
     * The selected tab is part of score_main_left/right; the other one is a button: its _on art, _select2 while
     * hovered.
     */
    private fun tab(asset: String, x: Int, width: Int, selected: Boolean) {
        if (selected) return
        // Under the open ship list the tabs keep their plain art.
        val hovered = !shipList && xyz.znix.xftl.ui.NativeHit.inside(mouseX, mouseY, x, 38, width, 53)
        img("scoreUI/tab_${asset}_${if (hovered) "select2" else "on"}.png").draw(x, 38)
    }

    /**
     * ScoreKeeper::OnRender (0x0044ab10): the four tab titles share the largest of fonts 64, 63, 62 that keeps
     * each inside its tab (254, 218, 134, 324 px), centred on 188, 477, 753 and 1023 with their top at 46, 4 px
     * lower per smaller font (3 more if STATS still overflows).
     */
    private fun drawTabLabels() {
        val labels = listOf("stats_topscores", "stats_shipbest", "stats_stats", "stats_achievements").map(::label)
        val limits = listOf(254f, 218f, 134f, 324f)
        var offset = 0
        var id = 64
        while (id > 62 && labels.indices.any { nf(id).measure(labels[it]) > limits[it] }) { id--; offset += 4 }
        if (nf(id).measure(labels[2]) > limits[2]) offset += 3
        for ((i, x) in listOf(188f, 477f, 753f, 1023f).withIndex())
            nf(id).printCenter(x, 46f + offset, labels[i], Constants.TEXT_BUTTON_TEXT)
    }

    /**
     * 0x0044ab10's records: headings in font 24 at x 695, rows in font 13 at x 700 with the values centred on 1165.
     * The session records start at 150, 20 apart, under their heading at 100; the crew heading is 30 below the
     * last one and its rows 75 below that row, 21 apart; the totals heading is 26 below the last crew row and its
     * four rows 76 below it, 20 apart, then games and victories (or the final score) at +176 and +196.
     */
    private fun drawStatistics() {
        val heading = nf(24)
        heading.print(695f, 100f, label("records_heading"), white)
        val bests = listOf("defeated_stat" to profile.browserMostShips, "beacons_stat" to profile.browserMostBeacons,
            "scrap_stat" to profile.browserMostScrap, "crew_stat" to profile.browserMostCrew)
        // From the game over screen a session record row is highlighted when this run's value equals it.
        val session = run?.let { listOf(it.ships, it.beacons, it.scrap, it.crew) }
        for ((i, pair) in bests.withIndex())
            row(150f + i * 20, label("most_${pair.first}"), pair.second.toLong(), if (session?.get(i) == pair.second) highlightText else white)
        heading.print(695f, 240f, label("crew_heading"), white)
        val crewLabels = mapOf(CrewRecordKind.REPAIRS to "repairs", CrewRecordKind.KILLS to "kills",
            CrewRecordKind.EVASIONS to "evasions", CrewRecordKind.JUMPS to "jumps", CrewRecordKind.SKILLS to "masteries")
        val body = nf(13)
        for ((i, kind) in CrewRecordKind.entries.withIndex()) {
            val y = 285f + i * 21
            // A crew record beaten this run is highlighted from the game over screen.
            val colour = if (run != null && profile.isNewCrewRecord(kind)) highlightText else white
            body.print(700f, y, label("most_crew_${crewLabels.getValue(kind)}"), colour)
            val record = profile.crewRecord(kind)
            if (record != null) {
                // The holder's name centred on 1065, the portrait 30 px left of it.
                body.printCenter(1065f, y, record.name, colour)
                // Female humans share the human portrait frame coordinates.
                // There is no female_portrait animation in the original DAT.
                val animation = content.animations["${record.species}_portrait"]
                val sheetPath = if (record.female) "img/people/female_base.png" else animation.sheet.sheetPath
                val portrait = animation.sheet.getSprite(content.getImg(sheetPath), animation.x, animation.y)
                portrait.draw(1065f - body.measure(record.name) / 2f - 30f - 11f, y + 8f - 11f, 22f, 22f)
            }
            body.printCenter(1165f, y, (record?.value ?: 0).toString(), colour)
        }
        heading.print(695f, 395f, label(if (run != null) "stats_heading" else "total_heading"), white)
        val values = if (run != null) listOf(run.ships.toLong(), run.beacons.toLong(), run.scrap.toLong(), run.crew.toLong())
            else listOf(profile.browserLifetimeShips, profile.browserLifetimeBeacons, profile.browserLifetimeScrap, profile.browserLifetimeCrew)
        for ((i, key) in listOf("defeated_stat", "beacons_stat", "scrap_stat", "crew_stat").withIndex())
            row(445f + i * 20, label(if (run != null) key else "total_$key"), values[i])
        if (run == null) {
            row(545f, label("total_games"), profile.browserGamesPlayed.toLong())
            row(565f, label("total_victories"), profile.browserVictories.toLong())
        } else {
            row(545f, label("final_score"), run.score.toLong())
            if (!run.complete || !run.crewComplete) body.print(700f, 565f, "Earlier history unavailable", muted)
        }
    }
    private fun row(y: Float, name: String, value: Long, colour: Colour = white) {
        nf(13).print(700f, y, name, colour); nf(13).printCenter(1165f, y, value.toString(), colour)
    }
    private fun drawScores(g: Graphics) {
        if (shipBest) {
            val blueprint = blueprints.getShip(currentFamily.ships.getOrNull(layoutIndex) ?: currentFamily.ships.first())
            val title = blueprint.shipClass?.let { content.translator[it] } ?: ship
            // 0x0044ab10: the ship's class in font 24, centred on 217 with its top at 91.
            nf(24).printCenter(217f, 91f, title, white)
            if (!touch) drawShipBestControls(g)
            // ScoreKeeper's ship achievements (0x004497a0): 64 px boxes from (410, 118), 70 apart.
            val custom = if (hs) xyz.znix.xftl.hs.ship.HsHangar.variantOf(ship) else null
            if (custom != null) {
                // SetupTopShip hook: up to three of the entry's ship achievements, centred on 515.
                val list = xyz.znix.xftl.hs.ship.HsAchievements.shipAchievements(custom.first.name, custom.second, false).take(3)
                for ((i, ach) in list.withIndex()) drawCustomAchievement(g, ach, 515 - 35 * list.size + 70 * i, 118)
            } else
            for ((i, id) in currentFamily.achievements.withIndex()) drawShipAchievement(g, content.achievements[id], 410 + i * 70, 118)
        }
        val scores = profile.browserHighScores(if (shipBest) ship else null)
        // ScoreKeeper::RenderTopScores (0x00442a50) from (112, 88), or 116 lower for a ship's best, 116 per row:
        // the rank in font 53 at (61, +45), the ship's miniship at the origin, its name in font 24 centred on 462
        // at the top, SCORE / SECTOR / difficulty in font 14 centred on 462 at +38, +62 and +85, and Victory (at
        // 317) and Advanced (at 542) in font 12 at +97, highlighted. An empty list draws nothing.
        // New! in font 12 at (312, +48) on the row the last submitted score took (ScoreKeeper +0x2c0; on a ship's
        // page +0x2c4, when that page shows the ship the score was for).
        val newRow = if (!shipBest) profile.browserNewTopIndex
            else if (profile.browserNewScoreShip == ship) profile.browserNewShipIndex else -1
        for ((i, score) in scores.withIndex()) {
            if (i == newRow) nf(12).print(312f, (if (shipBest) 204 else 88) + i * 116 + 48f, label("new_score"), highlightText)
            val y = (if (shipBest) 204 else 88) + i * 116
            nf(53).print(61f, y + 45f, label("stats_ranking").replace("\\1", (i + 1).toString()), white)
            val blueprint = blueprints.getShip(score.ship)
            val mini = "img/customizeUI/miniship_${blueprint.img}.png"
            if (content.datafile.getOrNull(mini) != null) content.getImg(mini).draw(112f, y.toFloat())
            nf(24).printCenter(462f, y + 1f, score.title, white)
            nf(14).printCenter(462f, y + 38f, content.translator["scorelist_score"].replace("\\1", score.score.toString()), white)
            nf(14).printCenter(462f, y + 62f, content.translator["scorelist_sector"].replace("\\1", score.sector.toString()), white)
            nf(14).printCenter(462f, y + 85f, label(score.difficulty.name.lowercase()), white)
            if (score.outcome == GameOverWindow.Outcome.WIN) nf(12).print(317f, y + 97f, label("victory"), highlightText)
            if (score.advanced) nf(12).print(542f, y + 97f, label("advanced"), highlightText)
        }
    }
    private val listLabel get() = label("ship_list_button")
    // ScoreKeeper::OnInit (0x0044eb10): LIST is a font 62 TextButton, 28 high with corners 3, auto-sized with a
    // margin of 3 about its centre at 141; the arrows (button_arrow, 32 x 28, the right one mirrored) sit 37 px
    // left of it and 5 px right of it, at y 157.
    private val listWidth get() = nf(62).measure(listLabel) + 6
    private val listX get() = 141 - listWidth / 2
    // HS CheckTypes: the arrows work while more than one entry has the current layout unlocked.
    private val canCycle get() = if (hs) families.count { f -> f.ships.getOrNull(layoutIndex)?.let(::available) == true } > 1 else families.size > 1
    private enum class ShipBestControl { PREVIOUS, LIST, NEXT, A, B, C }
    private fun shipBestControlAt(x: Int, y: Int): ShipBestControl? {
        // ScoreKeeper's buttons: GenericButton::MouseMove (0x58dd90), strictly inside.
        if (xyz.znix.xftl.ui.NativeHit.insideY(y, 157, 28)) {
            if (xyz.znix.xftl.ui.NativeHit.insideX(x, listX - 37, 32)) return ShipBestControl.PREVIOUS
            if (xyz.znix.xftl.ui.NativeHit.insideX(x, listX, listWidth)) return ShipBestControl.LIST
            if (xyz.znix.xftl.ui.NativeHit.insideX(x, listX + listWidth + 5, 32)) return ShipBestControl.NEXT
        }
        // The layout buttons: font 63, 36 x 34 with corners 7, from (250, 155), 45 apart.
        if (xyz.znix.xftl.ui.NativeHit.insideY(y, 155, 34)) for (i in currentFamily.ships.indices)
            if (xyz.znix.xftl.ui.NativeHit.insideX(x, typeX(i), 36)) return ShipBestControl.entries[3 + i]
        return null
    }
    /**
     * The A/B/C buttons from 250, 45 apart; ScoreKeeper::CheckTypes (0x00449510) moves the Crystal's and Lanius's (ids 8
     * and 9, two layouts) 22 px right (as in the original).
     */
    private fun typeX(i: Int) = 250 + i * 45 + if (currentFamily.ships.first().let { it == "PLAYER_SHIP_CRYSTAL" || it == "PLAYER_SHIP_ANAEROBIC" }) 22 else 0
    private fun drawShipBestControls(g: Graphics) {
        val hovered = if (shipList) null else shipBestControlAt(mouseX, mouseY)
        fun arrow(x: Int, mirrored: Boolean, control: ShipBestControl) {
            val state = if (!canCycle) "off" else if (hovered == control) "select2" else "on"
            val art = img("customizeUI/button_arrow_$state.png")
            if (mirrored) { g.pushTransform(); g.translate((x + art.width).toFloat(), 157f); g.scale(-1f, 1f); art.draw(0, 0); g.popTransform() }
            else art.draw(x, 157)
        }
        arrow(listX - 37, false, ShipBestControl.PREVIOUS)
        arrow(listX + listWidth + 5, true, ShipBestControl.NEXT)
        g.colour = if (hovered == ShipBestControl.LIST) xyz.znix.xftl.hs.render.HsColors.tbSelected() else xyz.znix.xftl.hs.render.HsColors.tbActive()
        Buttons.drawChamfer(g, listX, 157, listWidth, 28, 3)
        nf(62).printButtonLabel(listX, 157, listWidth, 28, listLabel, xyz.znix.xftl.hs.render.HsColors.tbText())
        for ((i, id) in currentFamily.ships.withIndex()) {
            val unlocked = available(id)
            g.colour = when {
                !unlocked -> xyz.znix.xftl.hs.render.HsColors.tbInactive()
                i == layoutIndex -> xyz.znix.xftl.hs.render.HsColors.tbSelected()
                hovered == ShipBestControl.entries[3 + i] -> xyz.znix.xftl.hs.render.HsColors.tbSelected()
                else -> xyz.znix.xftl.hs.render.HsColors.tbActive()
            }
            Buttons.drawChamfer(g, typeX(i), 155, 36, 34, 7)
            nf(63).printButtonLabel(typeX(i), 155, 36, 34, label("typebutton_${'a' + i}"), xyz.znix.xftl.hs.render.HsColors.tbText())
        }
    }
    /** CAchievement::OnRender (0x0042b7d0) as the hangar draws it: locked ones under a 0.75 black lock overlay. */
    private fun drawShipAchievement(g: Graphics, achievement: Achievement, x: Int, y: Int) {
        val earned = profile.getAchievement(achievement)
        img(achievement.img.removePrefix("img/")).draw(x, y)
        if (earned == null) {
            g.colour = Colour(0f, 0f, 0f, 0.75f); g.fillRect(x, y, 64, 64)
            img("customizeUI/box_lock_on.png").draw(x + 24, y + 21)
        }
        if (profile.isNewAchievement(achievement.id)) AchievementMarks.drawNew(nf(12), label("new_achievement"), x, y, 64)
        // ScoreKeeper's MouseMove (0x0044d9d0) hovers strictly inside the box.
        val over = !shipList && mouseX > x && mouseX < x + 64 && mouseY > y && mouseY < y + 64
        g.colour = if (over) Constants.ACHIEVEMENT_OUTLINE_HIGHLIGHT else Constants.ACHIEVEMENT_OUTLINE
        g.drawRect(x, y, 63, 63); g.drawRect(x + 1, y + 1, 61, 61)
        achievementHits += HitAchievement(achievement, x, y, 64)
    }
    /**
     * 0x00449bb0 lays the achievements out in three rows of seven from (704, 163), 70 apart and 170 rows apart,
     * each drawn like the ship's; 0x0044ab10 heads them in font 24 at (705, 100), (705, 260) and (705, 430).
     */
    private fun drawAchievements(g: Graphics) {
        val rows = listOf(
            listOf("ACH_SECTOR_5", "ACH_SECTOR_8", "ACH_WIN_EASY", "ACH_WIN_NORMAL", "ACH_UNLOCK_ALL", "ACH_SCRAP", "ACH_SHIPS"),
            listOf("ACH_PACIFIST", "ACH_NO_UPGRADES", "ACH_NO_REPAIR", "ACH_NO_MISSILES", "ACH_NO_DRONES", "ACH_NO_BUYING", "ACH_NO_DEATH"),
            listOf("ACH_BURNING", "ACH_BAD_DODGING", "ACH_BOARDING_DRONE", "ACH_ONE_VOLLEY", "ACH_INVADE_SHIP", "ACH_SLICE_DICE", "ACH_SUFFOCATE"))
        for ((i, heading) in listOf("progression_heading", "distance_heading", "skill_heading").withIndex())
            nf(24).print(705f, listOf(100f, 260f, 430f)[i], label(heading), white)
        for ((row, ids) in rows.withIndex()) for ((i, id) in ids.withIndex())
            drawShipAchievement(g, content.achievements[id], 704 + i * 70, 163 + row * 170)
    }
    private val tooltipTitleFont = SILFontLoader(resources, content.datafile, content.datafile["fonts/JustinFont12Bold.font"])
    private val tooltipFont = SILFontLoader(resources, content.datafile, content.datafile["fonts/JustinFont11Bold.font"])
    /** CAchievement's tooltip: the standard mouse tooltip with its name as the title, as in the hangar. */
    private fun drawAchievementTooltip(g: Graphics) {
        if (shipList) return
        val hit = achievementHits.firstOrNull { mouseX > it.x && mouseX < it.x + it.size && mouseY > it.y && mouseY < it.y + it.size } ?: return
        NativeTooltip.draw(g, tooltipTitleFont, tooltipFont, mouseX, mouseY, content.translator[hit.achievement.name],
            achievementTooltipBody(hit.achievement))
    }
    /**
     * AchievementTracker::SetTooltip (0x0042ed30): the description, then " \n\n" (0x008773a6) and the difficulty only on
     * an unlocked multiDifficulty achievement.
     */
    internal fun achievementTooltipBody(achievement: Achievement): String =
        content.translator[achievement.desc] + (profile.getAchievement(achievement)?.takeIf { achievement.isMultiDifficulty }
            ?.let { " \n\n" + content.translator["ach_" + it.difficulty.name.lowercase()] } ?: "")
    // ScoreKeeper's LIST opens the hangar's ShipSelect (ShipSelect::Open 0x00529940, from 0x0044dce0), tutorial
    // included; picking a ship shows its page.
    private var listHost: xyz.znix.xftl.hangar.SelectShipState? = null
    private var nativeList: xyz.znix.xftl.hangar.ShipList? = null
    private fun openShipList() {
        val host = listHost ?: xyz.znix.xftl.hangar.SelectShipState(content.datafile, main).also { listHost = it }
        val list = nativeList ?: xyz.znix.xftl.hangar.ShipList(host) { picked ->
            shipList = false
            if (picked != null) {
                val family = families.indexOfFirst { picked.name in it.ships }
                if (family >= 0) { familyIndex = family; layoutIndex = families[family].ships.indexOf(picked.name) }
            }
        }.also { nativeList = it }
        shipList = true
        list.open()
    }
    private fun selectFamily(index: Int) {
        if (hs) {
            // CycleShipNext / CycleShipPrevious: the next entry with the current layout unlocked; the layout stays.
            val step = if (index < familyIndex) -1 else 1
            var i = familyIndex
            for (n in families.indices) {
                i = (i + step + families.size) % families.size
                if (families[i].ships.getOrNull(layoutIndex)?.let(::available) == true) { familyIndex = i; return }
            }
            return
        }
        stepShip(if (index < familyIndex) -1 else 1)
    }
    /**
     * ScoreKeeper::MouseClick (0x0044a660) and KeyDown (0x0044a920): the arrows step the ship id 0..9 (the order of the
     * ship table 0x914ce0), wrapping, to the next ship whose shown layout is unlocked (GetShipUnlocked(id, type)); the
     * layout stays (in the original: Kestrel, Right Stealth, Right Mantis, Left Stealth; layout C kept).
     */
    private fun stepShip(step: Int) {
        var i = SHIP_IDS.indexOf(currentFamily.ships.first())
        for (n in SHIP_IDS.indices) {
            i = (i + step + SHIP_IDS.size) % SHIP_IDS.size
            val f = families.indexOfFirst { it.ships.first() == SHIP_IDS[i] }
            if (f >= 0 && families[f].ships.getOrNull(layoutIndex)?.let(::available) == true) { familyIndex = f; return }
        }
    }
    /**
     * ScoreKeeper::KeyDown's Up and Down: the layout A -> B -> C -> A (Down the other way), unlocked or not, while one of
     * the A/B/C buttons is active (CheckTypes 0x00449510: A when not shown, B and C when unlocked and not shown); as in
     * the original (the Crystal's B -> C, nothing lit).
     */
    private fun cycleLayout(up: Boolean) {
        val ships = currentFamily.ships
        if ((0..2).none { it != layoutIndex && (it == 0 || ships.getOrNull(it)?.let(::available) == true) }) return
        layoutIndex = (layoutIndex + if (up) 1 else 2) % 3
    }
    fun close() { if (previous != null) main.setCurrentState(previous) else main.switchToMainMenu() }
    override fun keyPressed(key: Int, c: Char) {
        when (key) {
            Input.KEY_ESCAPE -> if (shipList) shipList = false else close()
            // HS ScoreKeeper::KeyDown swallows the arrow keys.
            Input.KEY_LEFT -> if (shipBest && !shipList && !hs) selectFamily(familyIndex - 1)
            Input.KEY_RIGHT -> if (shipBest && !shipList && !hs) selectFamily(familyIndex + 1)
            Input.KEY_UP -> if (shipBest && !shipList && !hs) cycleLayout(true)
            Input.KEY_DOWN -> if (shipBest && !shipList && !hs) cycleLayout(false)
        }
        if (shipList && key != Input.KEY_ESCAPE) nativeList?.keyPressed(c)
        when (key) {
        }
    }
    /** What a finger taps (TouchRouter): a tab, Back, a page arrow, a ship control, the ship list's. */
    override fun liftTarget(x: Int, y: Int): Any? {
        if (touch) return touchLiftTarget(x - TouchMode.hudX, y)
        if (shipList) return nativeList?.liftTarget(x, y)
        if (y in 38 until 91) when (x) {
            in 43 until 338 -> return "tab-scores"
            in 338 until 629 -> return "tab-ships"
            in 651 until 838 -> return "tab-stats"
            in 838 until 1225 -> return "tab-achievements"
        }
        if (y in 627 until 673 && x in 1086 until 1224) return "close"
        hsPageButtonAt(x, y)?.let { return listOf("page", it) }
        return if (shipBest) shipBestControlAt(x, y) else null
    }

    /** ScoreKeeper::MouseClick: on the press (CApp::OnLButtonDown, MainMenu::MouseClick); the release does nothing. */
    override fun mousePressed(button: Int, x: Int, y: Int) {
        if (button != Input.MOUSE_LEFT_BUTTON) return
        if (touch) return touchPressed(x - TouchMode.hudX, y)
        if (shipList) {
            listHost?.let { it.mousePos.x = x; it.mousePos.y = y }
            nativeList?.mouseClicked(button, x, y)
            return
        }
        // ScoreKeeper::MouseClick (0x0044a660): a tab pair's other tab, or CLOSE, takes the click when hovered (strictly
        // inside its button, GenericButton::MouseMove); the shown tab is part of the background.
        if (if (shipBest) xyz.znix.xftl.ui.NativeHit.inside(x, y, 43, 38, 302, 53) else xyz.znix.xftl.ui.NativeHit.inside(x, y, 338, 38, 291, 53)) shipBest = !shipBest
        if (if (achievements) xyz.znix.xftl.ui.NativeHit.inside(x, y, 651, 38, 193, 53) else xyz.znix.xftl.ui.NativeHit.inside(x, y, 838, 38, 387, 53)) achievements = !achievements
        if (xyz.znix.xftl.ui.NativeHit.inside(x, y, 1086, 627, 138, 46)) close()
        hsPageButtonAt(x, y)?.let { d ->
            val t = xyz.znix.xftl.hs.ship.HsAchievements
            hsPage = if (d < 0) t.prevPage(hsPage) else t.nextPage(hsPage)
        }
        if (shipBest) when (val control = shipBestControlAt(x, y)) {
            ShipBestControl.PREVIOUS -> if (canCycle) selectFamily(familyIndex - 1)
            ShipBestControl.NEXT -> if (canCycle) selectFamily(familyIndex + 1)
            ShipBestControl.LIST -> openShipList()
            null -> {}
            else -> {
                val layout = control.ordinal - 3
                if (available(currentFamily.ships[layout])) layoutIndex = layout
            }
        }
    }

    // ---- The touch layout (TouchMode): the touch game's statistics, one page at a time in the 1024 x 768 block ----
    // The pages show the desktop panels' contents, each moved as a whole: a ship's best by (-29, 36), the top scores by
    // (169, 36), the achievements by (-625, 73) and the statistics by (-433, 73).

    /** The page shown: 0 a ship's best, 1 the top scores, 2 the achievements, 3 the statistics. */
    private var touchPage = 0
    internal val diagnosticTouchPage get() = touchPage
    /** The achievement the finger was on last ([HitAchievement] or [HitCustom] where it is drawn): its box shows. */
    private var touchHit: Any? = null
    internal val diagnosticTouchHit get() = when (val h = touchHit) { is HitAchievement -> h.achievement.id; is HitCustom -> h.ach.nameId; else -> null }
    /** The ship arrows work: set as the screen opens. */
    private var touchArrows = false
    /** The finger on the block while it is down, else -1. */
    private var pointerX = -1
    private var pointerY = -1
    /** Where the page's content was last drawn on the block. */
    private var contentDx = 0
    private var contentDy = 0

    init {
        if (touch) {
            // On opening the arrows work when a ship other than the Kestrel has the layout shown when the screen last
            // closed; the ship of a score just made (else the first) shows in layout A; from game over the statistics
            // page opens, from the menu a ship's best.
            touchArrows = if (hs) canCycle else families.any { it.ships.first() != "PLAYER_SHIP_HARD" &&
                it.ships.getOrNull(touchLastLayout)?.let(::available) == true }
            if (profile.browserNewTopIndex != -1 || profile.browserNewShipIndex != -1)
                families.indexOfFirst { f -> f.ships.any { it == profile.browserNewScoreShip } }.takeIf { it >= 0 }?.let { familyIndex = it }
            setLayout(0)
            setTouchPage(if (previous != null) 3 else 0)
        }
    }

    private fun touchOrder(list: List<ShipFamily>) = list.sortedBy { TOUCH_ORDER.indexOf(it.ships.first()) }
    private fun setLayout(layout: Int) { layoutIndex = layout; touchLastLayout = layout }
    private fun setTouchPage(page: Int) {
        touchPage = page
        if (page < 2) shipBest = page == 0 else achievements = page == 2
    }

    private fun touchUpdate(container: GameContainer, delta: Float) {
        // A finger only lights what it is on while it is down.
        val down = TouchRouter.fingerDown || container.input.isMouseButtonDown(Input.MOUSE_LEFT_BUTTON)
        pointerX = if (down && !shipList) mouseX - TouchMode.hudX else -1
        pointerY = if (down && !shipList) mouseY else -1
        listHost?.let { it.mousePos.x = if (down) mouseX - TouchMode.hudX else -10000; it.mousePos.y = if (down) mouseY else -10000 }
        if (shipList) nativeList?.update()
        (content.sounds as? RealSoundManager)?.let { it.updateLoopedSounds(true); it.updateMusic(delta) }
    }

    /** Every move of the finger shows the box of the achievement under it, or none. */
    override fun mouseMoved(oldx: Int, oldy: Int, newx: Int, newy: Int) {
        if (touch && !shipList && TouchRouter.fingerDown) touchHit = touchHitAt(newx - TouchMode.hudX, newy)
    }

    /** The achievement strictly inside whose 64 px box ([x], [y]) on the block lies, where the last frame drew it. */
    private fun touchHitAt(x: Int, y: Int): Any? {
        val cx = x - contentDx
        val cy = y - contentDy
        return achievementHits.firstOrNull { cx > it.x && cx < it.x + 64 && cy > it.y && cy < it.y + 64 }
            ?: customHits.firstOrNull { cx > it.x && cx < it.x + 64 && cy > it.y && cy < it.y + 64 }
    }

    private fun renderTouch(container: GameContainer, g: Graphics) {
        if (previous != null) {
            // From game over the game stays behind, its window at the focus tint (GameOverWindow).
            val gameOver = previous.shipUI.gameOverWindow
            gameOver?.hiddenBehindScores = true
            previous.renderingDeltaTime = 0f
            previous.render(container, g)
            gameOver?.hiddenBehindScores = false
            g.tooltip = null
        } else {
            // The menu stays behind at the focus tint.
            Graphics.tint = PlayerShipUI.FOCUS_TINT
            if (menuBackground != null) menuBackground.render(container, g)
            else {
                val art = img(if (hs) xyz.znix.xftl.hs.render.HsTitleScreen.imagePath("img/main_menus/main_base2.png").removePrefix("img/") else "main_menus/main_base2.png")
                TouchArt.cover(g, art.width, art.height, container.width, container.height, fromTop = true) { art.draw(0f, 0f) }
            }
            Graphics.tint = Colour.white
        }
        val list = shipList
        // Under the ship list the statistics are drawn at a quarter.
        if (list) Graphics.tint = TOUCH_LIST_TINT
        g.pushTransform()
        g.translate(TouchMode.hudX.toFloat(), 0f)
        try {
            drawTouchBar(g, touchTabs())
            val box = touchPageBox(touchPage)
            if (touchPage < 2) touchPageArt(touchPage)?.draw(box[0], box[1])
            else content.windowRenderer.render(box[0] + 7, box[1] + 7, 574, 513)
            if (touchPage == 2 && hsPage == 0) drawTouchAchievementBoxes(g, box)
            achievementHits.clear(); customHits.clear()
            when (touchPage) {
                0 -> { touchContent(g, -29, 36) { drawScores(g) }; drawTouchShipControls(g) }
                1 -> touchContent(g, 169, 36) { drawScores(g) }
                2 -> {
                    touchContent(g, -625, 73) { if (hsPage > 0) { drawHsPageBackground(645, 0); drawHsPage(g) } else drawAchievements(g) }
                    if (hsAch) touchContent(g, -625, 73, pointer = true) { drawHsPageButtons() }
                }
                else -> touchContent(g, -433, 73) { drawStatistics() }
            }
            drawTouchInfoBox(box[1])
            drawTouchClose(g)
        } finally {
            g.popTransform()
            Graphics.tint = Colour.white
        }
        if (list) {
            g.pushTransform()
            g.translate(TouchMode.hudX.toFloat(), 0f)
            nativeList?.draw(container, g)
            g.popTransform()
        }
    }

    /**
     * Draws the desktop content [dx], [dy] along. Its hover test sees the pointer in the middle of the achievement
     * touched last (drawn lit, also under the ship list), or the finger itself with [pointer].
     */
    private inline fun touchContent(g: Graphics, dx: Int, dy: Int, pointer: Boolean = false, draw: () -> Unit) {
        contentDx = dx
        contentDy = dy
        val mx = mouseX
        val my = mouseY
        val list = shipList
        if (pointer) {
            mouseX = if (pointerX < 0) -10000 else pointerX - dx
            mouseY = if (pointerY < 0) -10000 else pointerY - dy
        } else {
            val at = when (val h = touchHit) { is HitAchievement -> h.x to h.y; is HitCustom -> h.x to h.y; else -> null }
            mouseX = at?.first?.plus(32) ?: -10000
            mouseY = at?.second?.plus(32) ?: -10000
            shipList = false
        }
        g.pushTransform()
        g.translate(dx.toFloat(), dy.toFloat())
        try { draw() } finally { g.popTransform(); mouseX = mx; mouseY = my; shipList = list }
    }

    private class TouchTabs(val font: Int, val x: IntArray, val width: IntArray)

    /**
     * The tabs, laid out each frame: each label's width + 6 in font 64 (63, then 62, while together they are 960 or
     * more), the room left of 959 shared out a quarter, a quarter, then the rest in halves, from x 10 with 15 between.
     */
    private fun touchTabs(): TouchTabs {
        val labels = TOUCH_TABS.map(::label)
        var font = 64
        var w = labels.map { nf(font).measure(it) + 6 }
        while (w.sum() >= 960 && font > 62) {
            font--
            w = labels.map { nf(font).measure(it) + 6 }
        }
        val r = 959 - w.sum()
        val rest = r - r / 2
        val gaps = intArrayOf(r / 4, r / 2 - r / 4, rest / 2, rest - rest / 2)
        val xs = IntArray(4)
        val ws = IntArray(4)
        var x = 10
        for (i in 0 until 4) {
            xs[i] = x
            ws[i] = w[i] + gaps[i]
            x += ws[i] + 15
        }
        return TouchTabs(font, xs, ws)
    }
    internal val diagnosticTouchTabs get() = touchTabs().let { t -> "font ${t.font} " + (0 until 4).joinToString { "${t.x[it]}+${t.width[it]}" } }

    /**
     * score_upperbar behind the tabs: its left 15 columns, then for each tab its column (c - 11) stretched from 5 px
     * into the tab to 5 px before its end, and the 25 columns from c - 10 (15 for the last tab) from there; each tab a
     * button 42 high at y 10 with corners 5.
     */
    private fun drawTouchBar(g: Graphics, tabs: TouchTabs) {
        val bar = hsImg("ipad/scoreUI/score_upperbar.png")
        val h = bar?.height?.toFloat() ?: 0f
        if (bar != null) TouchArt.piece(bar, 0f, 0f, 15f, h, 0f, 0f, 15f, h)
        for (i in 0 until 4) {
            val x = tabs.x[i]
            val w = tabs.width[i]
            val c = TOUCH_BAR_COLUMNS[i]
            val n = if (i == 3) 15 else 25
            if (bar != null) {
                TouchArt.piece(bar, x + 5f, 0f, x + w - 5f, h, c - 11f, 0f, c - 10f, h)
                TouchArt.piece(bar, x + w - 5f, 0f, x + w - 5f + n, h, c - 10f, 0f, c - 10f + n, h)
            }
            val r = intArrayOf(x, 10, w, 42)
            touchButton(g, r, 5, tabs.font, label(TOUCH_TABS[i]), if (pointerIn(r)) TouchColour.SELECTED else TouchColour.ACTIVE)
        }
    }

    /** The page's art (a ship's best, the top scores): the other pages have a window frame. */
    private fun touchPageArt(page: Int) = when (page) {
        0 -> hsImg("ipad/scoreUI/score_main_shipbest.png")
        1 -> hsImg("ipad/scoreUI/score_main_topscores.png")
        else -> null
    }

    /** The page's box: its art or 588 x 527 (a frame 7 px in), right edge at 614 (pages 0 and 2) or centred on 512; centred on y 416. */
    private fun touchPageBox(page: Int): IntArray {
        val art = touchPageArt(page)
        val w = if (page < 2) art?.width ?: 1 else 588
        val h = if (page < 2) art?.height ?: 1 else 527
        return intArrayOf(if (page == 0 || page == 2) 614 - w else 512 - w / 2, 416 - h / 2)
    }
    internal val diagnosticTouchPageBox get() = touchPageBox(touchPage).joinToString(",")

    /** The achievements' three rows: 536 x 92 boxes 26 in and 69 down, 170 apart, black at 0.75 with a 4 px edge. */
    private fun drawTouchAchievementBoxes(g: Graphics, box: IntArray) {
        for (i in 0 until 3) {
            val x = box[0] + 26
            val y = box[1] + 69 + 170 * i
            g.colour = Colour(0f, 0f, 0f, 0.75f)
            g.fillRect(x, y, 536, 92)
            g.colour = TOUCH_BOX_OUTLINE
            g.fillRect(x, y, 536, 4)
            g.fillRect(x, y + 88, 536, 4)
            g.fillRect(x, y + 4, 4, 84)
            g.fillRect(x + 532, y + 4, 4, 84)
        }
    }

    private enum class TouchColour { INACTIVE, ACTIVE, SELECTED }

    /** A text button: the box with corners [chamfer] in its state's colour and its label in [font]. */
    private fun touchButton(g: Graphics, r: IntArray, chamfer: Int, font: Int, text: String, state: TouchColour) {
        val colours = xyz.znix.xftl.hs.render.HsColors
        g.colour = when (state) {
            TouchColour.INACTIVE -> colours.tbInactive()
            TouchColour.ACTIVE -> colours.tbActive()
            TouchColour.SELECTED -> colours.tbSelected()
        }
        Buttons.drawChamfer(g, r[0], r[1], r[2], r[3], chamfer)
        nf(font).printButtonLabel(r[0], r[1], r[2], r[3], text, colours.tbText())
    }

    /** The finger is down strictly inside [r] (x, y, w, h on the block). */
    private fun pointerIn(r: IntArray) = pointerX > r[0] && pointerX < r[0] + r[2] && pointerY > r[1] && pointerY < r[1] + r[3]
    private fun inside(x: Int, y: Int, r: IntArray) = x > r[0] && x < r[0] + r[2] && y > r[1] && y < r[1] + r[3]

    /**
     * A ship's controls, from the point (112, 193): LIST (font 62, label + 6 wide, 28 high, corners 3) centred on it with
     * the arrows (button_arrow, the right one mirrored) 5 px either side; the layouts 46 x 44 (font 63, corners 7) at
     * (211, 185), 49 apart.
     */
    private fun touchControlRects(): List<Pair<ShipBestControl, IntArray>> {
        val arrow = img("customizeUI/button_arrow_on.png")
        val lw = nf(62).measure(listLabel) + 6
        val left = 112 - lw / 2 - 37
        val listX = left + arrow.width + 5
        return listOf(
            ShipBestControl.PREVIOUS to intArrayOf(left, 193, arrow.width, arrow.height),
            ShipBestControl.LIST to intArrayOf(listX, 193, lw, 28),
            ShipBestControl.NEXT to intArrayOf(listX + lw + 5, 193, arrow.width, arrow.height),
            ShipBestControl.A to intArrayOf(211, 185, 46, 44),
            ShipBestControl.B to intArrayOf(260, 185, 46, 44),
            ShipBestControl.C to intArrayOf(309, 185, 46, 44))
    }
    internal val diagnosticTouchControls get() = touchControlRects().joinToString { (c, r) -> "$c ${r.joinToString(",")} ${touchControlActive(c)}" }

    private fun layoutAvailable(i: Int) = currentFamily.ships.getOrNull(i)?.let(::available) == true

    /** The arrows as the screen opened; a layout while not shown (B and C when the ship has them). */
    private fun touchControlActive(control: ShipBestControl) = when (control) {
        ShipBestControl.PREVIOUS, ShipBestControl.NEXT -> touchArrows
        ShipBestControl.LIST -> true
        ShipBestControl.A -> layoutIndex != 0
        else -> (control.ordinal - 3).let { layoutAvailable(it) && layoutIndex != it }
    }

    private fun drawTouchShipControls(g: Graphics) {
        for ((control, r) in touchControlRects()) {
            val active = touchControlActive(control)
            when (control) {
                ShipBestControl.PREVIOUS, ShipBestControl.NEXT -> {
                    val art = img("customizeUI/button_arrow_${if (!active) "off" else if (pointerIn(r)) "select2" else "on"}.png")
                    if (control == ShipBestControl.NEXT) {
                        g.pushTransform(); g.translate((r[0] + art.width).toFloat(), r[1].toFloat()); g.scale(-1f, 1f)
                        art.draw(0, 0)
                        g.popTransform()
                    } else art.draw(r[0], r[1])
                }
                ShipBestControl.LIST -> touchButton(g, r, 3, 62, listLabel, if (pointerIn(r)) TouchColour.SELECTED else TouchColour.ACTIVE)
                else -> {
                    val i = control.ordinal - 3
                    // The layout shown keeps its lit colour though it does not take a tap.
                    val shown = i == layoutIndex && (i == 0 || layoutAvailable(i))
                    val state = when {
                        shown -> TouchColour.SELECTED
                        !active -> TouchColour.INACTIVE
                        pointerIn(r) -> TouchColour.SELECTED
                        else -> TouchColour.ACTIVE
                    }
                    touchButton(g, r, 7, 63, label("typebutton_${'a' + i}"), state)
                }
            }
        }
    }

    /** CLOSE: 138 x 46 at (861, 694) with corners 8 in font 64, widened leftwards to its label + 8 when that is wider. */
    private fun touchCloseRect(): IntArray {
        val w = maxOf(138, nf(64).measure(label("button_close")) + 8)
        return intArrayOf(999 - w, 694, w, 46)
    }

    /** CLOSE takes a finger in (846, 679) 168 x 76 until a longer label widens it; then in the button. */
    private fun touchCloseHit() = touchCloseRect().let { if (it[2] == 138) intArrayOf(846, 679, 168, 76) else it }
    internal val diagnosticTouchClose get() = touchCloseRect().joinToString(",") + " / " + touchCloseHit().joinToString(",")

    private fun drawTouchClose(g: Graphics) {
        val r = touchCloseRect()
        hsImg("scoreUI/score_close_box.png")?.let { TouchArt.baseImage(it, r[0] - 15, r[1] - 15, r[2] - 138) }
        touchButton(g, r, 8, 64, label("button_close"), if (pointerIn(touchCloseHit())) TouchColour.SELECTED else TouchColour.ACTIVE)
    }

    private val touchHost: xyz.znix.xftl.hangar.SelectShipState
        get() = listHost ?: xyz.znix.xftl.hangar.SelectShipState(content.datafile, main).also { listHost = it }
    private val touchInfoPanel by lazy { InfoPanel(touchHost) }

    /** The touched achievement's name and text (+ " \n\n" and the difficulty it was won on, if it has difficulties). */
    private fun touchInfoText(): Pair<String, String>? = when (val h = touchHit) {
        is HitAchievement -> {
            val a = h.achievement
            val earned = profile.getAchievement(a)
            val difficulty = if (earned != null && a.isMultiDifficulty) " \n\n" + content.translator["ach_" + earned.difficulty.name.lowercase()] else ""
            content.translator[a.name] to content.translator[a.desc] + difficulty
        }
        is HitCustom -> {
            val a = h.ach
            val difficulty = if (a.unlocked && a.multiDifficulty) " \n\n" + content.translator["ach_" + listOf("easy", "normal", "hard").getOrElse(a.difficulty) { "easy" }] else ""
            val progress = if (!a.unlocked && a.progressMax > 0) "\n\n${a.progress}/${a.progressMax}" else ""
            (a.shownName?.get(content.translator) ?: a.nameId) to (a.shownDescription?.get(content.translator) ?: "") + progress + difficulty
        }
        else -> null
    }
    internal val diagnosticTouchInfo get() = touchInfoText()?.let { "${it.first}|${it.second}" }

    /** The box at (631, the page box's top - 47), 368 x 150: its frame 7 px in and 74 px down, 136 high. */
    private fun touchInfoPlace(boxY: Int) = xyz.znix.xftl.math.ConstPoint(631 + 7, boxY - 47 + 74)
    internal val diagnosticTouchInfoPlace get() = touchInfoPlace(touchPageBox(touchPage)[1]).let { "${it.x},${it.y}" }

    private fun drawTouchInfoBox(boxY: Int) {
        val (title, body) = touchInfoText() ?: return
        val panel = touchInfoPanel
        panel.frame()
        panel.position = touchInfoPlace(boxY)
        panel.customWidth = 368
        try {
            panel.drawDescriptionBox(xyz.znix.xftl.GameText.literal(title), xyz.znix.xftl.GameText.literal(body), null, emptyList(), 150 - 14)
        } finally {
            panel.customWidth = null
        }
    }

    /** What a finger lifted at ([x], [y]) on the block taps: CLOSE, a tab, a ship's control, a page arrow, the list's. */
    private fun touchLiftTarget(x: Int, y: Int): Any? {
        if (shipList) return nativeList?.liftTarget(x, y)
        if (inside(x, y, touchCloseHit())) return "close"
        val tabs = touchTabs()
        for (i in 0 until 4) if (inside(x, y, intArrayOf(tabs.x[i], 10, tabs.width[i], 42))) return listOf("tab", i)
        if (touchPage == 0) for ((control, r) in touchControlRects()) if (touchControlActive(control) && inside(x, y, r)) return control
        if (touchPage == 2) hsPageButtonAt(x + 625, y - 73)?.let { return listOf("page", it) }
        return null
    }

    /** Nothing but those takes a finger: one that comes down elsewhere only points (and shows what it is on). */
    override fun pointsAt(x: Int, y: Int): Boolean = touch && !shipList && liftTarget(x, y) == null

    private fun touchPressed(x: Int, y: Int) {
        if (shipList) {
            listHost?.let { it.mousePos.x = x; it.mousePos.y = y }
            nativeList?.mouseClicked(Input.MOUSE_LEFT_BUTTON, x, y)
            return
        }
        val target = touchLiftTarget(x, y)
        // Every touch clears the achievement shown (a button is never on one).
        touchHit = if (target == null) touchHitAt(x, y) else null
        when (target) {
            "close" -> close()
            is List<*> -> if (target[0] == "tab") setTouchPage(target[1] as Int) else {
                val t = xyz.znix.xftl.hs.ship.HsAchievements
                hsPage = if ((target[1] as Int) < 0) t.prevPage(hsPage) else t.nextPage(hsPage)
            }
            ShipBestControl.PREVIOUS -> touchStep(-1)
            ShipBestControl.NEXT -> touchStep(1)
            ShipBestControl.LIST -> touchOpenShipList()
            is ShipBestControl -> setLayout(target.ordinal - 3)
        }
    }

    /** The arrows: the next ship that way (wrapping) that has the layout shown; the layout stays. */
    private fun touchStep(step: Int) {
        var i = familyIndex
        for (n in families.indices) {
            i = (i + step + families.size) % families.size
            if (families[i].ships.getOrNull(layoutIndex)?.let(::available) == true) {
                familyIndex = i
                return
            }
        }
    }

    /** LIST: the touch ship list opens on this ship; its Accept shows the ship picked in the layout its tab shows. */
    private fun touchOpenShipList() {
        val host = touchHost
        host.ships.firstOrNull { it.name == ship }?.let { host.previewShip(it) }
        val list = nativeList ?: xyz.znix.xftl.hangar.ShipList(host, true) { picked ->
            shipList = false
            if (picked != null) touchPick(picked.name, nativeList?.shownLayout ?: layoutIndex)
        }.also { it.dimsScreen = false; nativeList = it }
        shipList = true
        list.open()
    }

    private fun touchPick(shipId: String, layout: Int) {
        val family = families.indexOfFirst { shipId in it.ships }
        if (family < 0) return
        familyIndex = family
        setLayout(if (layout < currentFamily.ships.size) layout else currentFamily.ships.indexOf(shipId))
    }

    private companion object {
        /** The touch game's order of the ships, which its arrows step through. */
        val TOUCH_ORDER = listOf("PLAYER_SHIP_HARD", "PLAYER_SHIP_STEALTH", "PLAYER_SHIP_MANTIS", "PLAYER_SHIP_CIRCLE",
            "PLAYER_SHIP_FED", "PLAYER_SHIP_JELLY", "PLAYER_SHIP_ROCK", "PLAYER_SHIP_ENERGY", "PLAYER_SHIP_CRYSTAL",
            "PLAYER_SHIP_ANAEROBIC")
        val TOUCH_TABS = listOf("stats_shipbest", "stats_topscores", "stats_achievements", "stats_stats")
        /** score_upperbar's column at the end of each tab's art. */
        val TOUCH_BAR_COLUMNS = intArrayOf(238, 515, 863, 1019)
        val TOUCH_BOX_OUTLINE = Colour(235, 245, 229)
        val TOUCH_LIST_TINT = Colour(0.25f, 0.25f, 0.25f, 1f)
        /** The layout shown when the screen last closed (the arrows' rule reads it as the screen opens). */
        var touchLastLayout = 0
        /** The ship table 0x914ce0 by ship id (its static set-up 0x8673e0). */
        val SHIP_IDS = listOf("PLAYER_SHIP_HARD", "PLAYER_SHIP_STEALTH", "PLAYER_SHIP_MANTIS", "PLAYER_SHIP_CIRCLE",
            "PLAYER_SHIP_FED", "PLAYER_SHIP_JELLY", "PLAYER_SHIP_ROCK", "PLAYER_SHIP_ENERGY", "PLAYER_SHIP_CRYSTAL",
            "PLAYER_SHIP_ANAEROBIC")
    }
}
