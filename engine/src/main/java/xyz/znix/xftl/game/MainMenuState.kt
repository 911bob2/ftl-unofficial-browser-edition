package xyz.znix.xftl.game

import xyz.znix.xftl.Datafile
import xyz.znix.xftl.f
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input
import xyz.znix.xftl.sys.ResourceContext

/**
 * The game's title screen, shown when the game opens (Pocket Wormhole issue #2).
 *
 * Vanilla-look layout: the logo in the top-right and a column of menu
 * buttons under it, right-aligned. Continue remains visible when disabled.
 * Tutorial uses an independent game session.
 */
class MainMenuState(private val main: MainGame, private val datafile: Datafile) : MainGame.GameState(), TouchRouter.LiftTargets, TouchRouter.Bare {
    private val resourceContext = ResourceContext()
    private val images = HashMap<String, Image>()

    private val touch = TouchMode.enabled

    // The iPad title art; a Hyperspace title screen and data without the art keep the desktop's.
    private val touchArt = touch && !xyz.znix.xftl.hs.HS.active &&
        datafile.getOrNull(xyz.znix.xftl.Languages.localImage(datafile, TOUCH_BACKGROUND)) != null
    private val background = getImg(if (touchArt) TOUCH_BACKGROUND else menuImage("img/main_menus/main_base2.png"))
    private val logo = getImg(menuImage("img/main_menus/main_FTL2.png"))
    // A phone is wider than the touch art: the desktop's picture fits it, with the column under the logo at the right.
    private val desktopBackground by lazy { getImg(menuImage("img/main_menus/main_base2.png")) }
    private val shownBackground get() = if (wideMenu) desktopBackground else background
    // Hyperspace <titleScreen>: MainMenu::Open picks the splash, drawn with the logo at its configured position.
    private val hsTitle = if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.render.HsTitleScreen.config().also { xyz.znix.xftl.hs.render.HsTitleScreen.open() } else null
    private val hsSplash get() = xyz.znix.xftl.hs.render.HsTitleScreen.current?.let { s -> datafile.getOrNull(xyz.znix.xftl.hs.render.HsTitleScreen.splashPath(s))?.let { getImg(it.name) } }
    private val promotion = if (touch) null else getImg("img/itb_mech_punch_a.png")

    private val buttons = ArrayList<MenuButton>()

    // All the buttons share a right edge (under the logo), and are stacked
    // one image-height apart - the images include their own visual padding.
    private val buttonsRightX = 1200
    private val firstButtonY = 275
    private val buttonSpacing = 58
    private var hoveredButton: MenuButton? = null

    private var mouseX = 0
    private var mouseY = 0

    private var musicStarted = false
    private var logoTime = 0f
    private var promotionTime = 0f
    private var confirmation: ConfirmationWindow? = null
    private var confirmedButton: MenuButton? = null
    // MainMenu::changelog: the native welcome ChoiceBox for a newly created profile.
    private var welcome: NativeChoiceBox? = if (main.consumeNewProfileWelcome()) SettingsContext(main, main.gameContainer.input).let { ctx ->
        NativeChoiceBox(ctx::getFont, ctx.getWindowRenderer(), ctx.translator["welcome"], listOf(NativeChoiceBox.Choice(ctx.translator["continue"])))
    } else null
    val diagnosticWindow get() = if (welcome != null) "WelcomeChoiceBox" else confirmation?.javaClass?.simpleName ?: "main"
    val diagnosticWindowRect get() = confirmation?.let {
        "{\"x\":${it.position.x},\"y\":${it.position.y},\"width\":${it.size.x},\"height\":${it.size.y}}"
    } ?: "null"
    val diagnosticConfirmation get() = confirmation?.diagnosticState ?: "null"
    /** The menu's buttons where they take a click, by name (tests/click-through.mjs). */
    val diagnosticButtons get() = buttons.filter { it.name.isNotEmpty() }.joinToString(",", "{", "}") {
        "\"${it.name}\":{\"x\":${it.hitLeft},\"y\":${it.hitTop},\"width\":${it.image.width},\"height\":${it.hitHeight},\"active\":${it.action != null}}"
    }
    val confirmationWindow get() = confirmation
    /** Whether the named button takes the pointer at ([x], [y]) (a hit box check for diagnostics). */
    fun diagnosticHovers(name: String, x: Int, y: Int) = buttons.first { it.name == name }.contains(x, y)

    init {
        buildButtons()
        // Hyperspace MAIN_MENU: MainMenu::Open hook, after the original
        if (xyz.znix.xftl.hs.HS.luaActive) xyz.znix.xftl.hs.lua.LuaEvents.mainMenu()
    }

    /** The language the buttons were made for: CApp::OnLoop calls OnLanguageChange once it changes. */
    private var buttonsLanguage = xyz.znix.xftl.Languages.current

    private fun buildButtons() {
        buttons.clear()
        var y = firstButtonY

        // The desktop keeps this slot even without a saved run.
        buttons.add(makeButton("continue", y, if (main.hasRunSave()) ({ main.continueSavedRun() }) else null))
        y += buttonSpacing

        buttons.add(makeButton("start", y, this::newGameClicked))
        y += buttonSpacing

        for (name in listOf("tutorial", "stats", "options", "credits")) {
            val action: (() -> Unit)? = when (name) {
                "tutorial" -> { { main.startTutorialSession(); Unit } }
                "stats" -> { { openStats() } }
                "options" -> { { keepForOverlay = true; if (touch) touchOverlay(); main.setCurrentState(SettingsMenuState(main, main::switchToMainMenu, this)) } }
                "credits" -> { { main.setCurrentState(CreditsState(main, main::switchToMainMenu)) } }
                else -> null
            }
            buttons.add(makeButton(name, y, action))
            y += buttonSpacing
        }

        buttons.add(makeButton("quit", y) { main.exitGame() })
        // MainMenu::itbButton: image and hit box at (0,595), 414x109 (as in the original).
        // Hyperspace (Windows build) removes it from the menu in MainMenu::Open. The touch layout has no banner.
        if (hsTitle == null && !touch) buttons.add(MenuButton(getImg("img/itb_banner_ftl_on.png"),getImg("img/itb_banner_ftl_select2.png"),
            0,595,ftl.browser.BrowserEngine::openOriginalGamePromotion,0))
    }

    /**
     * MainMenu::OnLanguageChange: UpdateButtonLanguage gives every button its image in the new
     * language (img/loc-<language>/main_menus/...), right-aligned again; it runs on the first frame after a switch.
     */
    private fun checkLanguage() {
        if (buttonsLanguage == xyz.znix.xftl.Languages.current) return
        buttonsLanguage = xyz.znix.xftl.Languages.current
        val hovered = buttons.indexOf(hoveredButton)
        buildButtons()
        hoveredButton = buttons.getOrNull(hovered)
    }

    // The options screen keeps drawing this menu behind it, and frees it when it closes.
    private var keepForOverlay = false

    /** On touch the button lit under the finger goes dark as the finger lifts, before the screen opens over the menu. */
    private fun touchOverlay() { keepForOverlay = true; mouseX = -1; mouseY = -1; hoveredButton = null }

    /** For the checks: the button drawn lit. */
    internal val diagnosticLitButton get() = buttons.indexOfFirst { it.action != null && it.contains(mouseX, mouseY) }
    internal fun diagnosticButtonCentre(name: String) = buttons.firstOrNull { it.name == name }?.let { intArrayOf(it.hitLeft + it.image.width / 2, it.hitTop + it.hitHeight / 2) }

    /**
     * STATS: the scores draw this menu behind them under the window tint (MainMenu::OnRender); the touch game does the
     * same, after the button lit under the finger goes dark.
     */
    internal fun openStats() {
        if (touch) touchOverlay()
        keepForOverlay = true
        main.setCurrentState(ftl.browser.BrowserStatisticsState(main, null, this))
    }

    override fun shutdown() {
        if (keepForOverlay) {
            keepForOverlay = false
            return
        }
        resourceContext.freeAll()
    }

    override fun update(container: GameContainer, delta: Float) {
        logoTime = (logoTime + delta) % 3f
        promotionTime = (promotionTime + delta) % 1.2f
        // A finger only hovers while it is down.
        val lifted = touch && !TouchRouter.fingerDown && !container.input.isMouseButtonDown(Input.MOUSE_LEFT_BUTTON)
        mouseX = if (lifted) -1 else container.input.mouseX
        mouseY = if (lifted) -1 else container.input.mouseY
        welcome?.mouseMove(mouseX - welcomeDx, mouseY - welcomeDy)
        val hovered = if (confirmation == null && welcome == null) buttons.firstOrNull { it.action != null && it.contains(mouseX, mouseY) } else null
        if (hovered != null && hovered !== hoveredButton) main.gameContent.sounds.getSample("hoverBeep").play()
        hoveredButton = hovered
        confirmation?.let {
            it.centre(container.width, container.height)
            it.updateUI(mouseX, mouseY)
        }

        // Play the title music. Switching is a one-off, but the streaming
        // refills need pumping every frame like InGameState does.
        val sounds = main.gameContent.sounds
        if (!musicStarted) {
            musicStarted = true
            val title=sounds.getTrack("title")
            if((sounds as? RealSoundManager)?.currentMusic !== title) sounds.switchMusicList(listOf(title))
        }
        (sounds as? RealSoundManager)?.let {
            it.updateLoopedSounds(false)
            it.updateMusic(delta)
        }
    }

    override fun render(container: GameContainer, g: Graphics) {
        // Hyperspace MAIN_MENU render event around MainMenu::OnRender (a pre-empting callback skips the menu)
        val luaIdx = if (xyz.znix.xftl.hs.HS.luaActive) xyz.znix.xftl.hs.lua.LuaEvents.renderPre(xyz.znix.xftl.hs.lua.LuaApi.RE_MAIN_MENU) else 0
        if (luaIdx >= 0) renderMenu(g)
        if (xyz.znix.xftl.hs.HS.luaActive) xyz.znix.xftl.hs.lua.LuaEvents.renderPost(xyz.znix.xftl.hs.lua.LuaApi.RE_MAIN_MENU, luaIdx)
    }

    private fun renderMenu(g: Graphics) {
        checkLanguage()
        // Under a ConfirmWindow the menu is drawn at the 0.15 focus tint, with the
        // button that opened it left highlighted.
        val confirming = confirmation != null
        if (confirming) Graphics.tint = PlayerShipUI.FOCUS_TINT
        // The art has the title in it, so on the touch canvas it keeps its top on screen.
        if (touch) TouchArt.cover(g, shownBackground.width, shownBackground.height, main.gameContainer.width, main.gameContainer.height, fromTop = true) { drawTitle() }
        else drawTitle()

        for (button in buttons) {
            button.draw(if (confirming) button === confirmedButton else button.action != null && button.contains(mouseX, mouseY))
        }
        if (hsTitle == null) promotion?.getSubImage((promotionTime/0.3f).toInt().coerceAtMost(3)*80,0,80,68)?.draw(25,610)
        if (!touch) drawVersion()
        if (confirming) Graphics.tint = xyz.znix.xftl.rendering.Colour.white
        welcome?.let {
            if (touch) {
                g.pushTransform()
                g.translate(welcomeDx.f, welcomeDy.f)
                it.draw(g)
                g.popTransform()
            } else it.draw(g)
        }
        confirmation?.draw(g)
    }

    private val versionFont by lazy { xyz.znix.xftl.rendering.NativeFonts.font(main.gameContent::getFont, 10) }

    /**
     * MainMenu::OnRender (0x004cbb70, 1.6.9 0x004bfdf0): the footer "Steam " + text `version` with \1 the game's
     * version, font 10, its measured width left of x 1265 at y 700, after the buttons and under the window tint.
     * Multiverse's text replaces `version` ("Version 5.5.1 [Mod]"), so its menu shows that. Hyperspace's text is
     * "\1 (Hyperspace 1.23.2)" and Hyperspace runs on the 1.6.9 game, so its menu shows "Steam 1.6.9 (Hyperspace 1.23.2)"
     * (as in Hyperspace).
     */
    internal val versionText: String
        get() {
            val number = if (xyz.znix.xftl.hs.HS.active) HS_GAME_VERSION else GAME_VERSION
            return "Steam " + main.gameContent.translator["version"].replace("\\1", number)
        }

    private fun drawVersion() {
        val text = versionText
        // The width is that of the function at 0x00595f30: freetype::measurePrintLines' extent, truncated.
        versionFont.print((1265 - versionFont.measure(text).toInt()).f, 700f, text, xyz.znix.xftl.rendering.Colour.white)
    }

    private fun drawTitle() {
        shownBackground.draw(0f, 0f)
        val alpha = (1.5f - kotlin.math.abs(logoTime - 1.5f)) / 1.5f
        if (hsTitle != null) {
            // ResourceControl::RenderImage hook on MainMenu::glowy: the splash first, then the logo moved.
            val splash = xyz.znix.xftl.hs.render.HsTitleScreen.current
            hsSplash?.let { img ->
                val sx = if (splash!!.center) splash.x - img.width / 2 else splash.x
                val sy = if (splash.center) splash.y - img.height / 2 else splash.y
                img.draw(sx.f, sy.f)
            }
            logo.draw(hsTitle.logoX.f, hsTitle.logoY.f, xyz.znix.xftl.rendering.Colour(1f, 1f, 1f, alpha))
        } else
        logo.draw((if (touchArt && !wideMenu) TOUCH_LOGO_X else LOGO_X).f, (if (touchArt && !wideMenu) TOUCH_LOGO_Y else LOGO_Y).f, xyz.znix.xftl.rendering.Colour(1f, 1f, 1f, alpha))
    }

    /** The welcome box's text, when a mod's is longer than its room (InfoStack). */
    override fun mouseWheelMoved(change: Int) { welcome?.wheel(change) }

    /**
     * MainMenu::MouseClick: the menu, its confirmation and its welcome box act on the press; the release does nothing
     * here (MainMenu::MouseUp only lets go of the options' sliders).
     */
    override fun mousePressed(button: Int, x: Int, y: Int) {
        confirmation?.let { it.mouseClick(button, x, y); return }
        welcome?.let { if (button == Input.MOUSE_LEFT_BUTTON && it.click(x - welcomeDx, y - welcomeDy) != null) welcome = null; return }
        if (button != Input.MOUSE_LEFT_BUTTON)
            return

        for (b in buttons) {
            if (b.contains(x, y) && b.action != null) {
                b.action.invoke()
                return
            }
        }
    }

    /** What a finger taps (TouchRouter): a confirmation button, a welcome choice, a menu button. */
    override fun liftTarget(x: Int, y: Int): Any? {
        confirmation?.let { c -> return c.liftTarget(x, y)?.let { listOf("confirm", it) } }
        welcome?.let { w -> return w.liftTarget(x - welcomeDx, y - welcomeDy)?.let { listOf("welcome", it) } }
        return buttons.firstOrNull { it.contains(x, y) && it.action != null }
    }

    /** The bare menu takes a press only on its buttons: a finger that came down beside them taps the one it lifts on. */
    override fun pointsAt(x: Int, y: Int): Boolean = confirmation == null && welcome == null

    override fun keyPressed(key: Int, c: Char) {
        welcome?.let { if (it.key(c) != null) welcome = null; return }
        confirmation?.onTextInput(key, c)
    }

    private fun newGameClicked() {
        if (!main.hasRunSave()) { main.switchToShipSelect(); return }
        confirmedButton = hoveredButton
        confirmation = ConfirmationWindow(SettingsContext(main, main.gameContainer.input),
            "confirm_new_game", 380, "button_confirm", "button_cancel", accept = {
                confirmation = null
                main.discardSavedRun()
                main.switchToShipSelect()
            }, cancel = { confirmation = null }).also {
                it.centre(main.gameContainer.width, main.gameContainer.height)
            }
        ftl.browser.BrowserDebug.event("ui", "confirmation.open", "message", "confirm_new_game")
    }

    private fun makeButton(name: String, y: Int, action: (() -> Unit)? = null): MenuButton {
        // The buttons are right-aligned, anchored by the on-state texture width like vanilla (0x004ca260).
        val onImage = getImg("img/main_menus/${name}_on.png")
        val image = if (action == null) getImg("img/main_menus/${name}_off.png") else onImage
        val hovered = getImg("img/main_menus/${name}_select2.png")
        return MenuButton(image, hovered, if (touch) TOUCH_BUTTONS_X else buttonsRightX - onImage.width, y, action, name = name)
    }

    // The welcome box is laid out for the 1280x720 frame: on the touch canvas it moves to the middle.
    private val welcomeDx get() = if (touch) main.gameContainer.width / 2 - 640 else 0
    private val welcomeDy get() = if (touch) main.gameContainer.height / 2 - 360 else 0

    private fun menuImage(path: String) = if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.render.HsTitleScreen.imagePath(path) else path

    private fun getImg(original: String): Image {
        val path = xyz.znix.xftl.Languages.localImage(datafile, original)
        images[path]?.let { return it }

        val file = datafile.getOrNull(path)
            ?: error("Missing main menu image '$path'")
        val img = datafile.readImage(resourceContext, file)
        images[path] = img
        return img
    }

    private class MenuButton(
        val image: Image,
        val hovered: Image,
        val x: Int,
        val y: Int,
        val action: (() -> Unit)?,
        /** Menu items have a hit box 2px inside their art vertically; the banner has none. */
        private val hitInset: Int = 2,
        val name: String = ""
    ) {
        /** On the touch canvas [x] is inside the centred block. */
        private val left get() = when {
            wideMenu -> TouchMode.canvasW * 1200 / 1280 - image.width
            TouchMode.enabled -> x + TouchMode.hudX
            else -> x
        }
        private val top get() = if (wideMenu) y + WIDE_MENU_DOWN else y

        val hitLeft get() = left
        val hitTop get() = top + hitInset
        val hitHeight get() = image.height - 2 * hitInset

        /** MainMenu's MouseMove (1.6.14 0x4d1a00) asks each Button's GenericButton::MouseMove: strictly inside. */
        fun contains(px: Int, py: Int): Boolean =
            xyz.znix.xftl.ui.NativeHit.inside(px, py, left, top + hitInset, image.width, image.height - 2 * hitInset)

        fun draw(highlighted: Boolean) {
            val img = if (highlighted) hovered else image
            img.draw(left.f, top.f)
        }
    }

    companion object {
        private const val LOGO_X = 820
        private const val LOGO_Y = 60
        private const val TOUCH_BACKGROUND = "img/ipad/main_menus/main_base2.png"
        private const val TOUCH_LOGO_X = 590
        private const val TOUCH_LOGO_Y = 51
        private const val TOUCH_BUTTONS_X = 544
        private const val WIDE_MENU_DOWN = 75
        /** The version the footer names: the engine follows FTL 1.6.14 (MainMenu::OnRender streams 1, 6 and 14). */
        const val GAME_VERSION = "1.6.14"
        /** Hyperspace 1.23.2 runs on the Windows 1.6.9 game. */
        const val HS_GAME_VERSION = "1.6.9"
        private val wideMenu get() = TouchMode.enabled && TouchMode.canvasW >= 1280
    }
}
