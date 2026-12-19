package xyz.znix.xftl.hangar

import xyz.znix.xftl.sys.XftlResources

import org.jdom2.JDOMException
import ftl.browser.BrowserSaxBuilder
import xyz.znix.xftl.*
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.ShipBlueprint
import xyz.znix.xftl.game.ShipFamily
import xyz.znix.xftl.game.RunConfiguration
import xyz.znix.xftl.Constants
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.Point
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.rendering.WindowRenderer
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input
import xyz.znix.xftl.sys.ResourceContext
import xyz.znix.xftl.ui.*
import java.io.IOException

/**
 * The ship hangar. [advancedEdition] is the toggle's position, which is a choice for the next run: the game content
 * (events, blueprints, sounds) only follows it when a run starts, so flipping the toggle never rebuilds it. A state
 * made by a toggle click takes the pictures, fonts and texts of the one it replaces ([previous]) instead of loading
 * them again.
 */
class SelectShipState(
    val datafile: Datafile,
    private val main: MainGame,
    val advancedEdition: Boolean = ftl.browser.BrowserFiles.enableAE,
    previous: SelectShipState? = null
) : MainGame.GameState(), xyz.znix.xftl.game.TouchRouter.LiftTargets {
    companion object {
        /** The pointer's place when no finger is down: over nothing. */
        private const val LIFTED = -10000

        /** ShipSystem ids 0..15 (the systemInfo map's key order), then Hyperspace's temporal (20). */
        private val PREVIEW_SYSTEM_IDS = listOf("shields", "engines", "oxygen", "weapons", "drones", "medbay", "pilot",
            "sensors", "doors", "teleporter", "cloaking", "artillery", "battery", "clonebay", "mind", "hacking", "temporal")

        // ShipBuilder's family order table (0x0087b660: ids 0,3,4,7,2,5,6,1,9,8),
        // which the arrows cycle through and the ship list lays out.
        val NATIVE_ORDER = listOf("PLAYER_SHIP_HARD", "PLAYER_SHIP_CIRCLE", "PLAYER_SHIP_FED",
            "PLAYER_SHIP_ENERGY", "PLAYER_SHIP_MANTIS", "PLAYER_SHIP_JELLY", "PLAYER_SHIP_ROCK",
            "PLAYER_SHIP_STEALTH", "PLAYER_SHIP_ANAEROBIC", "PLAYER_SHIP_CRYSTAL")

        /** ShipBuilder::OnRender's tint for an AE-only layout with AE off (the colour at 0x87b6f0). */
        private val AE_LOCKED_TINT = Colour(0.5f, 0.5f, 0.5f, 1f)
        /** The centre of advanced_warning.png (the static Point at 0x9158a0, set up at 0x868c53). */
        const val AE_WARNING_X = 630
        const val AE_WARNING_Y = 213
    }
    private val resourceContext: ResourceContext = previous?.resourceContext ?: ResourceContext()

    // The state that replaces this one on a toggle click takes the resources over, and frees them in the end.
    private var ownsResources = true

    val mousePos = Point(0, 0)
    val shipOffset = Point(0, 0)

    private val shipSelectorPos = ConstPoint(20, 50)

    // This is the size of the game window, not the full screen - but 'window'
    // also refers to in-game windows.
    val screenSize = Point(0, 0)

    val blueprints: BlueprintManager = main.getHangarBlueprints(advancedEdition)
    val translator: Translator = previous?.translator ?: Translator(datafile, xyz.znix.xftl.Languages.current)
    val animations: Animations = previous?.animations ?: Animations(datafile)

    val roomImageMeta: RoomImageMeta = previous?.roomImageMeta ?: RoomImageMeta.loadFromResource()

    val windowRenderer: WindowRenderer

    val shipFamilies: ShipFamily.FamilyTable
    val hangarFamilies get() = if (xyz.znix.xftl.hs.HS.active) shipFamilies.families // already in Hyperspace's order
        else shipFamilies.families.sortedBy { NATIVE_ORDER.indexOf(it.ships.first()) }
    val ships: List<LazyShipBlueprint>
    // Native List keeps AE-only silhouettes visible even with default content.
    val catalogBlueprints = main.getHangarBlueprints(true)
    val catalogShips get() = catalogBlueprints.blueprints.values.filterIsInstance<LazyShipBlueprint>()

    private val current: EditableShip get() = editor.ship
    private val currentBlueprint: ShipBlueprint get() = blueprints.getShip(current.baseBlueprint)
    val blueprint get() = currentBlueprint
    val previewEditor get() = editor
    val profile get() = main.profile
    val sounds get() = main.gameContent.sounds
    val achievements get() = main.gameContent.achievements
    private lateinit var presentation: HangarPresentation
    private val infoHold = xyz.znix.xftl.game.InfoStack.HoldScroll()
    val hangarPresentation get() = presentation
    val hoveredDifficulty get() = startGameButton.hoveredDifficulty
    val selectedDifficulty get() = startGameButton.selected
    val isShipListVisible get() = shipListVisible
    val isShipListTutorialOpen get() = shipListVisible && shipList.isTutorialOpen
    val shipListPage get() = shipList.diagnosticPage
    val shipListButtonHover get() = shipList.diagnosticButtonHover
    val shipListHover get() = shipList.diagnosticHover
    fun shipListCard(family: String) = shipList.diagnosticCard(family)
    val shipListCards get() = shipList.diagnosticCards
    val shipListPick get() = shipList.diagnosticPick
    val shipListAccept get() = shipList.diagnosticAccept
    val shipListTitleX get() = shipList.diagnosticTitleX
    val shipListAcceptBox get() = shipList.diagnosticAcceptBox

    var isShipEdited = false
        private set

    private val images: HashMap<String, Image> = previous?.images ?: HashMap<String, Image>()
    private val fonts: HashMap<String, SILFontLoader> = previous?.fonts ?: HashMap<String, SILFontLoader>()

    private val editFileControls: EditFileControls

    private lateinit var editor: ShipEditor

    private val startGameButton: StartGameButton

    /** Hyperspace's seed field (Seeds.cpp); null in vanilla. */
    val seedBox: xyz.znix.xftl.hs.render.HsSeedBox? by lazy {
        if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.render.HsSeedBox(this) else null
    }

    private val uiProvider: UIProvider = ShipSelectUIProvider()
    private val shipSelector: WidgetContainer

    private val shipList: ShipList
    private var shipListVisible = false
    private var musicStarted = false
    var roomsVisible = true
        private set
    val selectedShipId get() = currentBlueprint.name
    val isSelectedUnlocked get() = isShipUnlocked(selectedShipId)
    /**
     * ShipBuilder::OnRender (1.6.14 0x4edb80): with Advanced Edition off the Lanius (ship id 9) and every
     * C layout are still offered (GetShipUnlocked, GetNextShipId, CheckTypes and the random pick have no AE test), but
     * shown dimmed under advanced_warning.png with START inactive.
     */
    val aeLocked get() = !advancedEdition && isAeOnlyLayout(selectedShipId)
    /** START is active: the shown layout is unlocked and not [aeLocked] (GenericButton::SetActive in OnRender). */
    val canStart get() = isSelectedUnlocked && !aeLocked
    private fun isAeOnlyLayout(ship: String): Boolean {
        val family = shipFamilies.byShipId[ship] ?: return false
        val base = family.ships.first()
        return base in NATIVE_ORDER && (base == xyz.znix.xftl.game.ShipProgression.LANIUS || family.ships.indexOf(ship) == 2)
    }
    fun isShipUnlocked(ship: String) = main.profile.isShipUnlocked(ship)
    val lockReason: String get() = lockReasonFor(selectedShipId)
    fun lockReasonFor(ship: String): String {
        val family = shipFamilies.byShipId[ship] ?: return "Unavailable ship"
        fun title(id: String) = catalogBlueprints.getShip(id).shipClass?.let { translator[it] } ?: id
        fun format(key: String, first: String, second: String = "") = translator[key].replace("\\1",first).replace("\\2",second)
        return when (family.ships.indexOf(ship)) {
            1, 2 -> catalogBlueprints.getShip(ship).unlockHint?.let { translator[it] } ?: ""
            else -> when (ship) {
                // ShipSelect::MouseMove uses the blueprint's own unlock text, with no alternative.
                xyz.znix.xftl.game.ShipProgression.ENGI -> catalogBlueprints.getShip(ship).unlockHint?.let { translator[it] } ?: ""
                xyz.znix.xftl.game.ShipProgression.LANIUS -> catalogBlueprints.getShip(ship).unlockHint?.let { translator[it] } ?: ""
                xyz.znix.xftl.game.ShipProgression.CRYSTAL -> (catalogBlueprints.getShip(ship).unlockHint?.let { translator[it] } ?: "")+"\n"+format("alt_unlock",translator["alt_unlock_crystal"])
                else -> {
                    val preceding=mapOf("PLAYER_SHIP_FED" to "PLAYER_SHIP_CIRCLE","PLAYER_SHIP_ENERGY" to "PLAYER_SHIP_FED",
                        "PLAYER_SHIP_MANTIS" to "PLAYER_SHIP_ENERGY","PLAYER_SHIP_JELLY" to "PLAYER_SHIP_MANTIS",
                        "PLAYER_SHIP_ROCK" to "PLAYER_SHIP_JELLY","PLAYER_SHIP_STEALTH" to "PLAYER_SHIP_ROCK")[ship]
                    (catalogBlueprints.getShip(ship).unlockHint?.let { translator[it] } ?: "") + (preceding?.let {
                        "\n"+format("alt_unlock",format(if(isShipUnlocked(it)) "alt_unlock_victory" else "alt_unlock_victory_locked",title(it)))
                    } ?: "")
                }
            }
        }
    }

    val font = getFont("c&c")
    val fontHL2 = getFont("HL2")

    val missingImage = getImgOrNull("img/nullResource.png") ?: error("Missing nullResource.png")

    private val touchBackground = if (HangarLayout.touch) getImgOrNull("img/ipad/customizeUI/custom_background.png") else null
    val hasTouchBackground get() = touchBackground != null

    /** The hangar backdrop; vanilla art that is exactly the game's size, so
     *  it can be drawn 1:1 behind the ship-selection UI. */
    private val hangarBackground = touchBackground ?: getImg("img/customizeUI/custom_background.png")

    /** The touch layout's controls are in a 1024x768 block in the middle of the canvas. */
    private val blockX get() = if (HangarLayout.touch) xyz.znix.xftl.game.TouchMode.hudX else 0

    init {
        startGameButton = StartGameButton(this)
        editFileControls = EditFileControls(this)

        val background = getImg("img/window_base.png")
        val outline = getImg("img/window_outline.png")
        val mask = getImg("img/window_mask.png")
        windowRenderer = WindowRenderer(background, outline, mask)

        previous?.ownsResources = false

        // TODO load this via the usual asset system, so mods can override it
        // TODO de-duplicate with InGameState
        val builder = com.pocketwormhole.android.SafeXML.builder()
        try {
            shipFamilies = previous?.shipFamilies ?: ShipFamily.FamilyTable(builder.build(XftlResources.open("assets/data/xftl_ships.xml"))).let {
                // Hyperspace: the hangar entries of <ships> (vanilla first unless hideFirstShipPage).
                if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.ship.HsHangar.familyTable(it, NATIVE_ORDER) else it
            }
        } catch (e: IOException) {
            throw RuntimeException("Failed to load ship data", e);
        } catch (e: JDOMException) {
            throw RuntimeException("Failed to parse ship data", e);
        }
        val familyNames = shipFamilies.families.map { it.ships[0] }

        // With AE off the original still offers the Lanius and the C layouts ([aeLocked]); their blueprints come from
        // the AE files, which the AE-off blueprints answer by name.
        val aeOffLayouts = if (advancedEdition) emptySequence() else shipFamilies.families.asSequence()
            .filter { it.ships.first() in NATIVE_ORDER }
            .flatMap { it.ships.asSequence() }
            .filter { !blueprints.blueprints.containsKey(it) }
            .mapNotNull { blueprints.getOrNull(it) as? LazyShipBlueprint }
        ships = (blueprints.blueprints.values.asSequence() + aeOffLayouts)
            .filterIsInstance(LazyShipBlueprint::class.java)
            .filter { it.hasLayout }
            // Hyperspace: the hangar layouts of <ships> count whatever their name (MV's ELITE_SHIP_*).
            .filter { (it.name.startsWith("PLAYER_SHIP_") || (xyz.znix.xftl.hs.HS.active && xyz.znix.xftl.hs.ship.HsHangar.variantOf(it.name) != null)) &&
                it.name != "PLAYER_SHIP_EASY" && it.name != "PLAYER_SHIP_TUTORIAL" }
            .sortedBy { it.name }
            .sortedBy { ship -> familyNames.indexOfFirst { ship.name.startsWith(it) } }
            .toList()

        shipSelector = SpecDeserialiser(uiProvider).load("ship_list_abc").mainWidget

        shipSelector.addButtonListener("random") { selectShip(ships.filter { isShipUnlocked(it.name) }.random(ftl.browser.BrowserRandom).real) }

        shipSelector.addButtonListener("type_a") { selectShipVariant(0) }
        shipSelector.addButtonListener("type_b") { selectShipVariant(1) }
        shipSelector.addButtonListener("type_c") { selectShipVariant(2) }

        shipSelector.addButtonListener("list") { openShipList() }

        shipSelector.allWidgets.filterIsInstance<ImageButton>().forEachIndexed { index, button ->
            button.clickListener = { selectNextShip(if (index == 0) -1 else 1) }
        }
        val roomButton = shipSelector.allWidgets.filterIsInstance<UIKitButton>().last()
        roomButton.clickListener = {
            roomsVisible = !roomsVisible
            roomButton.children.filterIsInstance<Label>().firstOrNull()?.text = if (roomsVisible) translator["ship_hiderooms_button"] else "SHOW ROOMS"
        }

        shipList = ShipList(this, HangarLayout.touch) {
            shipListVisible = false
            if (it != null) {
                selectShip(it.real)
            }
        }

        presentation = HangarPresentation(this)
        selectShip(ships.first { it.name == shipFamilies.families.first().ships[0] }.real)
    }

    override fun init(container: GameContainer) {
        super.init(container)
        screenSize.x = container.width
        screenSize.y = container.height
        // ShipBuilder::Open: the hangar's boxes for the ship it opens on (a hangar made only to list ships has none).
        shownAsHangar = true
        if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.crew.HsHangarIds.takeOpenFirst()?.let { presentation.hangarFirstBuild(it) }
        presentation.hangarShipShown()
    }

    /** This hangar is the screen shown (its ships get Hyperspace's system boxes). */
    private var shownAsHangar = false

    /** Hyperspace: the shown ship (or [blueprint], Open's [first] one) as the hangar's ShipManager, with [crew] (HsHangarShip). */
    internal fun buildHangarShip(crew: List<xyz.znix.xftl.game.StartingCrew>, blueprint: ShipBlueprint = currentBlueprint, first: Boolean = false): xyz.znix.xftl.Ship? =
        xyz.znix.xftl.hs.ship.HsHangarShip.build(main, blueprint, crew, this, first)

    override fun shutdown() {
        if (ownsResources) resourceContext.freeAll()
    }

    // The first hangar on a new profile, in the touch layout: laid out for the 1280x720 frame, moved to the block's middle.
    private var welcome: xyz.znix.xftl.game.NativeChoiceBox? = null
    /** The first run's welcome box is up (diagnostics). */
    val diagnosticWelcome get() = welcome != null
    private val welcomeDx get() = xyz.znix.xftl.game.TouchMode.HUD_W / 2 - 640
    private val welcomeDy get() = xyz.znix.xftl.game.TouchMode.HUD_H / 2 - 360

    override fun render(container: GameContainer, g: Graphics) {
        g.clear(Colour.darkGray)
        // Hyperspace's MAIN_MENU render event: MainMenu::OnRender draws the ship builder while it is open (so Hyperspace
        // raises MAIN_MENU around the hangar ship's and the boxes' render events every frame)
        val lua = shownAsHangar && xyz.znix.xftl.hs.HS.luaActive
        val luaIdx = if (lua) xyz.znix.xftl.hs.lua.LuaEvents.renderPre(xyz.znix.xftl.hs.lua.LuaApi.RE_MAIN_MENU) else 0
        if (luaIdx >= 0) renderHangar(container, g)
        if (lua) xyz.znix.xftl.hs.lua.LuaEvents.renderPost(xyz.znix.xftl.hs.lua.LuaApi.RE_MAIN_MENU, luaIdx)
    }

    private fun renderHangar(container: GameContainer, g: Graphics) {
        val touch = HangarLayout.touch
        // The hangar art (1280x720, matching the game area exactly). The touch art covers the canvas.
        if (touch) {
            xyz.znix.xftl.game.TouchArt.cover(g, hangarBackground.width, hangarBackground.height, container.width, container.height) {
                hangarBackground.draw(0f, 0f)
                presentation.drawBackgroundAnimations()
            }
            g.pushTransform()
            g.translate(blockX.f, 0f)
        } else {
            hangarBackground.draw(0f, 0f)
            presentation.drawBackgroundAnimations()
        }

        screenSize.x = container.width
        screenSize.y = container.height

        // ShipBuilder::OnRender: the boxes and headings under the ship (on desktop), box_start and the buttons over it.
        presentation.drawUnderShip(g)

        // File-based ship editing is outside the browser game scope.

        // ShipBuilder::OnRender (1.6.14 0x4edb80): an AE-only layout with AE off is drawn, box_start with it,
        // under GL_SetColorTint(0.5, 0.5, 0.5, 1); advanced_warning.png follows untinted.
        val dimmed = !touch && aeLocked
        val savedTint = Graphics.tint
        if (dimmed) Graphics.tint = AE_LOCKED_TINT
        try {
            g.pushTransform()
            // Original ShipManager applies the layout's tile offset before the
            // hangar's fixed (365,30) translation. Hull padding is not a centering box.
            // ShipBuilder::OnRender translates by (365,30) plus the layout's shift.
            shipOffset.x = HangarLayout.pick(365, 377) + currentBlueprint.layoutShift.x + currentBlueprint.roomOffset.x * Constants.ROOM_SIZE
            shipOffset.y = 30 + currentBlueprint.layoutShift.y + currentBlueprint.roomOffset.y * Constants.ROOM_SIZE
            g.translate(shipOffset.x.f, shipOffset.y.f)
            // The hangar shows a real ShipManager: without powered sensors only crewed rooms
            // (and those next to a Slug's) are visible, and without a powered oxygen
            // system its rooms hold none, like the rooms Lanius crew stand in.
            val systems = current.rooms.mapNotNull { it.system }
            val oxygen = systems.any { it.type == "oxygen" && it.startingPower > 0 }
            val visible = previewVisibleRooms()
            val drained = presentation.anaerobicRooms()
            // Hyperspace: ShipBuilder::OnRender draws the hangar's ShipManager, ShipManager::OnRender(true, false) with
            // its render events (HsHangarShip.Stages), in FTL's ship frame: this one less the layout's room offset.
            val stages = if (shownAsHangar) xyz.znix.xftl.hs.ship.HsHangarShip.stages(this, g,
                currentBlueprint.roomOffset.x * Constants.ROOM_SIZE, currentBlueprint.roomOffset.y * Constants.ROOM_SIZE) else null
            val manager = stages?.managerPre() ?: 0
            if (manager >= 0) {
                current.draw(g, this, true, { it in visible }, { !oxygen || it in drained }, stages)
                if (stages?.engines != false) presentation.drawThrusters()
                presentation.drawShipCrew()
                stages?.crewHealth()
                stages?.shipAnims()
            }
            stages?.managerPost(manager)
            editor.editorWidth = container.width - shipOffset.x
            editor.editorHeight = container.height - shipOffset.y
            g.popTransform()
            presentation.drawOverShip(g)
            if (!touch) startGameButton.drawFrame()
        } finally {
            Graphics.tint = savedTint
        }
        if (dimmed) drawAeWarning()
        if (touch) {
            startGameButton.draw(g)
        } else {
            // ShipBuilder::OnRender (1.6.14 0x4edb80; Hyperspace CustomShipSelect.cpp 3048-3055): box_start (above), then
            // the hangar's animations and the walking man over the boxes, headings and hull, then the name box and buttons.
            presentation.drawHangarAnimations()
            startGameButton.drawButtons(g)
        }
        // Hyperspace's seed box (Seeds.cpp ShipBuilder::OnRender hook, after the original's).
        if (!touch) seedBox?.draw(g)
        presentation.draw(g)
        if (touch) seedBox?.draw(g)

        if (shipListVisible) {
            shipList.draw(container, g)
        }
        // ShipBuilder::OnRender ends with introScreen.OnRender, which Hyperspace's ChoiceBox::OnRender hook (Misc.cpp)
        // wraps in CHOICE_BOX every frame, the box open or not (one CHOICE_BOX after the system boxes in each hangar
        // frame).
        val lua = shownAsHangar && xyz.znix.xftl.hs.HS.luaActive
        val choice = if (lua) xyz.znix.xftl.hs.render.HsRenderEvents.preObj(xyz.znix.xftl.hs.lua.LuaApi.RE_CHOICE_BOX,
            xyz.znix.xftl.hs.events.HsEventsLua.HangarIntroBox, xyz.znix.xftl.hs.lua.LuaApi.T_ChoiceBox) else 0
        if (choice >= 0) welcome?.let {
            g.pushTransform()
            g.translate(welcomeDx.f, welcomeDy.f)
            it.draw(g)
            g.popTransform()
        }
        if (lua) xyz.znix.xftl.hs.render.HsRenderEvents.postObj(xyz.znix.xftl.hs.lua.LuaApi.RE_CHOICE_BOX, choice)
        if (touch) g.popTransform()
    }

    override fun update(container: GameContainer, delta: Float) {
        screenSize.x = container.width
        screenSize.y = container.height
        val input = container.input
        // A finger only hovers while it is down.
        if (HangarLayout.touch && !xyz.znix.xftl.game.TouchRouter.fingerDown && !input.isMouseButtonDown(Input.MOUSE_LEFT_BUTTON)) {
            mousePos.x = LIFTED
            mousePos.y = LIFTED
            infoHold.update(false, 0, false) {}
        } else if (HangarLayout.touch && infoHold.update(true, input.mouseY, presentation.infoScrolls) { presentation.infoScrollBy(it) }) {
            // The info box of what the finger holds is lower than its text: the finger's way up or down moves the
            // text (InfoStack.HoldScroll) and the hangar keeps showing what it held.
        } else {
            mousePos.x = input.mouseX - blockX
            mousePos.y = input.mouseY
        }

        if (HangarLayout.touch && main.consumeFirstRunHangar()) {
            welcome = xyz.znix.xftl.game.NativeChoiceBox(::getFont, windowRenderer, translator["welcome_hangar_ipad"],
                listOf(xyz.znix.xftl.game.NativeChoiceBox.Choice(translator["continue"])))
        }
        welcome?.mouseMove(mousePos.x - welcomeDx, mousePos.y - welcomeDy)

        shipSelector.updateMouse(mousePos.x - shipSelectorPos.x, mousePos.y - shipSelectorPos.y)
        presentation.update(delta)
        // ShipBuilder::OnLoop: the hangar's ShipManager loops (Hyperspace's SHIP_LOOP, CREW_LOOP, SET_BONUS_POWER)
        if (shownAsHangar && xyz.znix.xftl.hs.HS.luaActive) xyz.znix.xftl.hs.ship.HsHangarShip.loop(this, delta)
        seedBox?.update(delta)
        startGameButton.updateHover(!shipListVisible && !presentation.isEditing && !presentation.isCustomizing)
        if(shipListVisible)shipList.update()
        if(!musicStarted) {
            musicStarted=true
            val title=sounds.getTrack("title")
            if((sounds as? xyz.znix.xftl.game.RealSoundManager)?.currentMusic !== title) sounds.switchMusicList(listOf(title))
        }
        (sounds as? xyz.znix.xftl.game.RealSoundManager)?.let { it.updateLoopedSounds(false); it.updateMusic(delta) }
    }

    /**
     * ShipBuilder::MouseClick: the hangar acts on the press, as the rest of the title menus (CApp::OnLButtonDown hands
     * it to MainMenu::MouseClick); MainMenu::MouseUp gives the ship builder nothing. (The unused ship editor keeps its
     * own press, release and click.)
     */
    override fun mousePressed(button: Int, x: Int, y: Int) {
        hangarPress(button, x, y)
        if (shipListVisible)
            return

        if (isShipEdited) {
            editor.mousePressed(button, x - shipOffset.x, y - shipOffset.y)
        }
    }

    /** What a finger taps (TouchRouter): a welcome or ship list choice, the seed field, a control, a difficulty, Start. */
    override fun liftTarget(canvasX: Int, y: Int): Any? {
        // a finger that moved an info box's text is no tap
        if (infoHold.scrolled) return null
        val x = canvasX - blockX
        welcome?.let { w -> return w.liftTarget(x - welcomeDx, y - welcomeDy)?.let { listOf("welcome", it) } }
        if (shipListVisible) return shipList.liftTarget(x, y)
        if (isShipEdited) return null
        if (!presentation.isEditing && !presentation.isCustomizing && seedBox?.hits(x, y) == true) return "seed"
        return presentation.liftTarget(x, y) ?: startGameButton.liftTarget(x, y)
    }

    override fun mouseClicked(button: Int, canvasX: Int, y: Int, clickCount: Int) {
        if (welcome == null && !shipListVisible && isShipEdited) {
            val x = canvasX - blockX
            editor.mouseClicked(button, x - shipOffset.x, y - shipOffset.y, clickCount)
        }
    }

    private fun hangarPress(button: Int, canvasX: Int, y: Int) {
        val x = canvasX - blockX
        mousePos.x = x
        mousePos.y = y
        welcome?.let {
            if (button == Input.MOUSE_LEFT_BUTTON && it.click(x - welcomeDx, y - welcomeDy) != null) welcome = null
            return
        }
        if (shipListVisible) {
            shipList.mouseClicked(button, x, y)
            return
        }

        // ShipBuilder::MouseClick hook (Seeds.cpp): a click starts or stops the seed field and an active field keeps it.
        if (!presentation.isEditing && !presentation.isCustomizing && button == Input.MOUSE_LEFT_BUTTON &&
            seedBox?.click(x, y) == true) return

        if (presentation.click(button,x,y)) return

        startGameButton.mouseClicked(button, x, y)

        // No hidden file-editor hit targets.

    }

    override fun mouseReleased(button: Int, x: Int, y: Int) {
        if (shipListVisible)
            return

        if (isShipEdited) {
            editor.mouseReleased(button, x - shipOffset.x, y - shipOffset.y)
        }
    }

    override fun mouseDragged(oldX: Int, oldY: Int, newX: Int, newY: Int) {
        if (shipListVisible)
            return

        if (isShipEdited) {
            editor.mouseDragged(oldX - shipOffset.x, oldY - shipOffset.y, newX - shipOffset.x, newY - shipOffset.y)
        }
    }

    /** The preview's rooms that are not blacked out: all with powered sensors, else the crewed rooms and those a Slug sees. */
    fun previewVisibleRooms(): Set<EditableRoom> {
        val systems = current.rooms.mapNotNull { it.system }
        val sensors = systems.any { it.type == "sensors" && it.startingPower > 0 }
        if (sensors) return current.rooms.toSet()
        val seen = presentation.crewRooms().toHashSet()
        // A Slug shows the rooms that share a wall with its own, door or not: the native 1.6.14 Stealth C hangar
        // lights the drone room under the Slug's weapons room, which no door joins.
        for (slugRoom in presentation.slugRooms()) {
            for (room in current.rooms) {
                val sideBySide = (room.x + room.w == slugRoom.x || slugRoom.x + slugRoom.w == room.x) &&
                    room.y < slugRoom.y + slugRoom.h && slugRoom.y < room.y + room.h
                val stacked = (room.y + room.h == slugRoom.y || slugRoom.y + slugRoom.h == room.y) &&
                    room.x < slugRoom.x + slugRoom.w && slugRoom.x < room.x + room.w
                if (sideBySide || stacked) seen.add(room)
            }
        }
        return seen
    }

    /** The preview room at layout index [index] (diagnostics). */
    fun previewRoom(index: Int): EditableRoom = current.rooms[index]

    override fun mouseMoved(oldX: Int, oldY: Int, newX: Int, newY: Int) {
        if (shipListVisible)
            return

        if (isShipEdited) {
            editor.mouseMoved(newX - shipOffset.x, newY - shipOffset.y)
        }
    }

    override fun mouseWheelMoved(change: Int) {
        welcome?.let { it.wheel(change); return }
        if (presentation.infoScrollWheel(change)) return
        if (shipListVisible) {
            shipList.mouseWheelMoved(change)
            return
        }

        if (isShipEdited) {
            editor.mouseWheelMoved(change)
        }
    }

    override fun keyPressed(key: Int, c: Char) {
        welcome?.let {
            if (it.key(c) != null) welcome = null
            return
        }
        if (shipListVisible) {
            if (key == Input.KEY_ESCAPE)
                shipListVisible = false
            else shipList.keyPressed(c)
            return
        }

        // CApp::OnTextInput / OnTextEvent and ShipBuilder::OnKeyDown hooks (Seeds.cpp): an active seed field takes the keys.
        if (seedBox?.key(key, c) == true) return

        // ShipBuilder::OnKeyDown (1.6.14 0x4f1bd0; Hyperspace CustomShipSelect.cpp 3860-3910): while no name is being
        // typed, Right and Left go to the next and previous ship (CycleShipNext/Previous), Up and Down to the next and
        // previous unlocked layout.
        if (!HangarLayout.touch && !presentation.isEditing) when (key) {
            Input.KEY_RIGHT -> { cycleShipsByKey(1); return }
            Input.KEY_LEFT -> { cycleShipsByKey(-1); return }
            Input.KEY_UP -> { cycleShipVariant(1); return }
            Input.KEY_DOWN -> { cycleShipVariant(-1); return }
        }

        val input=main.gameContainer.input
        val shortcut=listOf(Input.KEY_LCTRL,Input.KEY_RCTRL,Input.KEY_LALT,Input.KEY_RALT,Input.KEY_LSUPER,Input.KEY_RSUPER).any { input.isKeyDown(it) }
        if (presentation.key(key,if(shortcut) '\u0000' else c)) return
        if (key == Input.KEY_ESCAPE) main.switchToMainMenu()
    }

    /**
     * advanced_warning.png, built by the ship builder's set-up (0x4f1dd0) as a primitive at the Point (630, 213) less
     * half its width and height.
     */
    private fun drawAeWarning() {
        val warning = getImg("img/customizeUI/advanced_warning.png")
        warning.draw((AE_WARNING_X - warning.width / 2).f, (AE_WARNING_Y - warning.height / 2).f)
    }

    fun getImg(path: String): Image {
        getImgOrNull(path)?.let { return it }

        println("[WARN] Invalid path for image: '$path'")
        images[path] = missingImage // Don't repeat the warning for each getImg call
        return missingImage
    }

    fun getImgOrNull(original: String): Image? {
        val path = xyz.znix.xftl.Languages.localImage(datafile, original)
        images[path]?.let { return it }

        val file = datafile.getOrNull(path) ?: return null
        val img = datafile.readImage(resourceContext, file)
        images[path] = img
        return img
    }

    fun getFont(name: String): SILFontLoader {
        // Always return a copy of the font, so our instance doesn't get broken
        // when a consumer sets their instance's scale property or anything
        // like that.
        fonts[name]?.let { return SILFontLoader(it) }

        val font = SILFontLoader(resourceContext, datafile, datafile["fonts/$name.font"])
        fonts[name] = font
        return SILFontLoader(font)
    }

    fun startGame(selected: Difficulty) {
        if (!canStart) return
        presentation.commit()
        // StarMap::NewGame hook (Seeds.cpp): the typed seed, if any, seeds the run.
        if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.sector.HsSeeds.requestedSeed = seedBox?.seedOrNull()
        val editedShip = if (isShipEdited) editor.ship else null
        xyz.znix.xftl.hs.systems.HsSystemBox.endHangar()
        // WorldManager::CreateNewGame keeps ShipBuilder's ShipManager as the run's ship
        xyz.znix.xftl.hs.ship.HsHangarShip.keepForRun(currentBlueprint.name, editedShip != null)
        main.startNewGame(RunConfiguration(currentBlueprint.name, selected, advancedEdition,
            presentation.shipName, presentation.crew.map { it.copy() }), editedShip)
    }

    fun restoreSelection(shipId: String, difficulty: Difficulty) {
        val available = ships.firstOrNull { it.name == shipId }
            ?: shipFamilies.byShipId[shipId]?.ships?.firstOrNull()?.let { id -> ships.firstOrNull { it.name == id } }
        if (available != null) selectShip(available.real)
        startGameButton.selected = difficulty
    }

    fun selectNextShip(direction: Int) {
        nextShip(direction)?.let { selectShip(it.real) }
    }

    /**
     * The Right and Left keys. The original's ShipBuilder::OnKeyDown (1.6.14 0x4f1bd0) calls CycleShipNext/Previous
     * only when GetNextShipId/GetPrevShipId names another ship. Hyperspace's rewrite of it (CustomShipSelect.cpp
     * 3860-3910) calls them always, and its CycleShipNext/Previous (2532-2568) hand a ship of the original's list to
     * the original SwitchShip, which builds it again when it is the one shown: new crew names, the boxes made again
     * (the original Hyperspace with only the Kestrel unlocked). For a custom ship that is the only one they destroy the
     * shown ShipManager and CustomShipSelect::SwitchShip returns for the ship and layout already shown, so the original
     * goes on with a destroyed ship and runs no frame after it (the original Hyperspace on Multiverse's first start);
     * the ship is kept here.
     */
    fun cycleShipsByKey(direction: Int) {
        if (!xyz.znix.xftl.hs.HS.active) { selectNextShip(direction); return }
        val ship = nextShip(direction, sameShip = true) ?: return
        if (ship.name == selectedShipId && xyz.znix.xftl.hs.ship.HsHangar.isCustomLayout(ship.name)) return
        selectShip(ship.real)
    }

    /**
     * ShipBuilder::GetNextShipId/GetPrevShipId: the next family unlocked for the current layout type; null when that is
     * the ship shown, unless [sameShip] (Hyperspace's CycleShipNext, which comes round to it).
     */
    private fun nextShip(direction: Int, sameShip: Boolean = false): LazyShipBlueprint? {
        val families = hangarFamilies
        val family = shipFamilies.byShipId[currentBlueprint.name]
        val index = families.indexOf(family).coerceAtLeast(0)
        val layout = family?.ships?.indexOf(currentBlueprint.name) ?: 0
        for (step in 1..families.size) {
            val next = families[(index + direction * step + families.size) % families.size]
            val id = next.ships.getOrNull(layout) ?: continue
            val ship = ships.firstOrNull { it.name == id && isShipUnlocked(id) } ?: continue
            return if (sameShip || ship.name != selectedShipId) ship else null
        }
        return null
    }

    /** The native arrows are inactive when cycling would keep the current ship. */
    fun canCycleShips(direction: Int) = nextShip(direction) != null

    /** ShipBuilder::OnLoop enables Random Ship only with more than one unlocked family. */
    val unlockedFamilyCount get() = hangarFamilies.count { family -> family.ships.firstOrNull()?.let { isShipUnlocked(it) } == true }

    /** The touch ship list shows the tapped ship in the hangar at once. */
    fun previewShip(ship: LazyShipBlueprint) { if (ship.name != selectedShipId) selectShip(ship.real) }

    fun selectRandomShip(random: kotlin.random.Random) { selectShip(ships.filter { isShipUnlocked(it.name) }.random(random).real) }
    fun setRoomsVisible(visible: Boolean) { roomsVisible=visible }
    fun openShipList() { presentation.commit(); shipListVisible=true; shipList.open() }
    fun back() { main.switchToMainMenu() }
    fun changeMode(enabled: Boolean) {
        if(enabled==advancedEdition) return
        presentation.commit()
        val selected=selectedShipId; val name=presentation.shipName;val crew=presentation.crew.map { it.copy() };val visible=roomsVisible
        main.selectHangarMode(enabled,selected,startGameButton.selected,this)
        val next=main.currentState as SelectShipState
        if(next.selectedShipId==selected) next.presentation.restore(name,crew,visible)
    }
    fun startEditingShip() {
        isShipEdited = true
    }

    fun stopEditingShip() {
        isShipEdited = false

        // Re-create the editor to throw away the changes
        editor = ShipEditor(this, EditableShip.fromBlueprint(currentBlueprint))
    }

    private fun selectShip(blueprint: ShipBlueprint) {
        // Hyperspace: the native hangar builds the shown ship, whose crew draw space ids (HsHangarIds)
        xyz.znix.xftl.hs.crew.HsHangarIds.shown(blueprint)
        val preview = EditableShip.fromBlueprint(blueprint)
        for (room in preview.rooms) {
            val system = room.system ?: continue
            // An AE-only layout shown with AE off keeps its AE systems: their blueprints answer by name.
            if (system.startingPower == 0 || blueprints.getOrNull(system.type) == null) room.system = null
        }
        // Multiverse's system preview (a SHIP_SPARKS render callback while no game has started; Hyperspace alone draws
        // none, as in the original): each room whose blueprint systems, artillery aside, all start uninstalled, its
        // systems in system id order (the blueprint's systemInfo map).
        if (xyz.znix.xftl.hs.HS.luaActive && xyz.znix.xftl.hs.lua.HsLua.hasRen[xyz.znix.xftl.hs.lua.LuaApi.RE_SHIP_SPARKS]) {
            val byRoom = blueprint.systems.filter { it.systemName != "artillery" }.groupBy { it.room.id }
            for ((roomId, list) in byRoom) {
                if (list.any { it.availableByDefault }) continue
                val room = preview.rooms.getOrNull(roomId) ?: continue
                preview.uninstalled[room] = list.map { it.systemName }.sortedBy { PREVIEW_SYSTEM_IDS.indexOf(it).let { i -> if (i < 0) 99 else i } }
            }
        }
        editor = ShipEditor(this, preview)
        presentation.select()
        // ShipBuilder::SwitchShip -> CreateSystemBoxes: the shown ship's boxes, each with its CONSTRUCT_SYSTEM_BOX.
        if (shownAsHangar) presentation.hangarShipShown()

        // Update the A/B/C variant buttons
        val family = shipFamilies.byShipId[blueprint.name]
        val typeId = family?.ships?.indexOf(blueprint.name) ?: 0

        fun updateTypeButton(id: String, idx: Int) {
            val button = shipSelector.byId[id] as UIKitButton

            // A family may only list variants that exist as blueprints - e.g.
            // there's no Crystal or Lanius type C.
            val variantExists = family?.ships?.getOrNull(idx)?.let { shipId ->
                ships.any { it.name == shipId } &&
                    // Hyperspace SwitchShip: a custom variant needs its a/b/c flag and must be unlocked.
                    (!xyz.znix.xftl.hs.HS.active || !xyz.znix.xftl.hs.ship.HsHangar.isCustomLayout(shipId) ||
                        xyz.znix.xftl.hs.ship.HsHangar.isCustomLayoutUnlocked(shipId))
            } == true

            if (idx == typeId) {
                // Disable to prevent clicking, but still show as selected.
                button.forceSelected = true
                button.disabled = true
            } else if (family == null || !variantExists) {
                button.forceSelected = false
                button.disabled = true
            } else {
                button.forceSelected = false
                button.disabled = false
            }
        }

        updateTypeButton("type_a", 0)
        updateTypeButton("type_b", 1)
        updateTypeButton("type_c", 2)
    }

    /**
     * Switch between the A/B/C variants of the current ship: ShipBuilder::CycleTypeNext (1.6.14 0x4f1ab0) and the
     * Down key's loop (0x4f1bd0); Hyperspace's custom ships CustomShipSelect::CycleType: the next (or previous) layout
     * of this ship that is unlocked, wrapping over A, B, C.
     */
    fun cycleShipVariant(direction: Int) {
        val family = shipFamilies.byShipId[current.baseBlueprint] ?: return
        val index = family.ships.indexOf(selectedShipId).coerceAtLeast(0)
        for (x in 1..3) {
            val candidate = (index + direction * x + 3) % 3
            val id = family.ships.getOrNull(candidate) ?: continue
            if (ships.none { it.name == id } || !isShipUnlocked(id)) continue
            if (candidate != index) selectShipVariant(candidate)
            return
        }
    }

    fun selectShipVariant(index: Int) {
        val family = shipFamilies.byShipId[current.baseBlueprint] ?: return
        val shipId = family.ships.getOrNull(index) ?: return

        val blueprint = ships.firstOrNull { it.name == shipId } ?: return
        selectShip(blueprint.real)
    }

    private inner class ShipSelectUIProvider : UIProvider {
        override fun getFont(name: String): SILFontLoader {
            return this@SelectShipState.getFont(name)
        }

        override fun getImg(path: String): Image {
            return this@SelectShipState.getImg(path)
        }

        override fun translate(key: String): String? {
            return translator.translations[key]
        }

        override fun getDebugOutlineColour(widget: Widget): Colour? {
            return null
        }

        override fun getWindowRenderer(): WindowRenderer {
            return windowRenderer
        }
    }
}
