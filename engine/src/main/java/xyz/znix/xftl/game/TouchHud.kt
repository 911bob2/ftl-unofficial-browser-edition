package xyz.znix.xftl.game

import xyz.znix.xftl.AbstractSystem
import xyz.znix.xftl.Constants
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.f
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.Point
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.rendering.NativeFonts
import xyz.znix.xftl.rendering.StandardTooltip
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input
import xyz.znix.xftl.systems.BackupBattery
import xyz.znix.xftl.systems.Doors
import xyz.znix.xftl.systems.Drones
import xyz.znix.xftl.systems.Hacking
import xyz.znix.xftl.systems.MainSystem
import xyz.znix.xftl.systems.Piloting
import xyz.znix.xftl.systems.Sensors
import xyz.znix.xftl.systems.Teleporter
import xyz.znix.xftl.systems.Weapons
import xyz.znix.xftl.weapons.AbstractWeaponInstance
import xyz.znix.xftl.weapons.BeamBlueprint
import xyz.znix.xftl.Utils
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The flight HUD and touch controls of the touch layout (TouchMode): one primary finger, the widgets in a 1024×768
 * block. The game state underneath is the ordinary one: selection, power, weapons and doors go through PlayerShipUI's
 * own operations, so hotkeys and saves behave the same. Coordinates are in the HUD block unless named canvas.
 */
class TouchHud(private val ui: PlayerShipUI, private val game: InGameState) : TouchRouter.Hud {
    private val ship get() = ui.ship
    private val hudX get() = TouchMode.hudX

    // Settings > Screen's layout (HudLayout): each group is drawn moved by its shift from the block, and a finger is
    // taken back by the same shift before the group's own code sees it. Original: every shift is zero.
    private fun sx(g: HudLayout.Group) = HudLayout.dx(g)
    private fun sy(g: HudLayout.Group) = HudLayout.dy(g)

    private inline fun shifted(g: Graphics, group: HudLayout.Group, draw: () -> Unit) {
        val x = sx(group)
        val y = sy(group)
        if (x == 0 && y == 0) return draw()
        g.pushTransform()
        g.translate(x.f, y.f)
        try { draw() } finally { g.popTransform() }
    }

    private fun img(path: String): Image = game.getImg("img/$path")

    // ---- ship focus: T = 1 the player's ship is large, T = 0 the enemy's ------------------------------------------
    private var focusOnPlayer = true
    private var focusT = 1f
    private var lastEnemy: Any? = null

    private val hasTarget get() = game.enemy != null

    val playerScale: Float get() = 0.75f + 0.25f * focusT
    val enemyScale: Float get() = 0.75f + 0.25f * (1f - focusT)
    val playerOnTop: Boolean get() = focusT > 0.5f
    val focusAmount: Float get() = focusT

    /** The status bar's messages by name: hull, shields, oxygen, intruders (device checks). */
    val statusWarnings: Map<String, WarningFlasher> get() = ui.touchStatusWarnings

    // What the tutorial watches.
    val doorsSelected: Boolean get() = selected?.system is Doors
    val weaponsSelected: Boolean get() = selected?.system is Weapons

    /** The open box has its own or AUTO FIRE's info drawer open; a weapon or drone slot's does not count. */
    val drawerOpened: Boolean get() = selected?.let { box -> box.drawer.isOpen || box.autofireDrawer.isOpen } == true

    /**
     * The tutorial's iPad lessons open a system's box (the box of that system is selected, as
     * on the iPad); [keep] holds it open against a finger elsewhere and the lift after a power drag, as the box's own flag
     * does there. Nothing happens when the ship has no box for [system].
     */
    fun tutorialOpenBox(system: AbstractSystem?, keep: Boolean) {
        val box = boxes().firstOrNull { it.system === system } ?: return
        if (selected !== box) closeBox()
        selected = box
        boxDragging = false
        keepOpen = keep
    }

    /** Every box closed and none kept open (as the iPad tutorial closes them all). */
    fun tutorialCloseBoxes() = closeBox()

    private var keepOpen = false
    private var strayFinger = false

    private fun updateFocus(dt: Float) {
        val enemy = game.enemy
        if (enemy !== lastEnemy) {
            lastEnemy = enemy
            focusOnPlayer = enemy == null
            focusT = if (focusOnPlayer) 1f else 0f
        }
        val goal = if (focusOnPlayer) 1f else 0f
        focusT = when {
            focusT < goal -> minOf(goal, focusT + dt / FOCUS_TIME)
            focusT > goal -> maxOf(goal, focusT - dt / FOCUS_TIME)
            else -> focusT
        }
    }

    /** The focus settled on the player's ship ([onPlayer]) or the enemy's at once; for the gameplay checks. */
    internal fun diagnosticFocus(onPlayer: Boolean) {
        lastEnemy = game.enemy
        focusOnPlayer = onPlayer
        focusT = if (onPlayer) 1f else 0f
    }

    private fun toggleFocus() {
        if (!hasTarget) return
        focusOnPlayer = !focusOnPlayer
    }

    /** The target box's rectangle at the current focus. */
    fun targetBox(boss: Boolean): IntArray {
        val t = focusT
        val w = (292 + (1 - t) * (if (boss) 250 else 140)).roundToInt()
        val h = (381 + (1 - t) * 153).roundToInt()
        val x = if (boss) TouchExtras.TARGET_BOX_LEFT + (542 - w) else 491 + 80 + (432 - w)
        val y = 72 + (534 - h) / 2
        return intArrayOf(x, y, w, h)
    }

    /** The target box at its largest (the enemy in focus), block coordinates: the group's extent (HudLayout). */
    private fun targetBoxLargest(boss: Boolean): IntArray = if (boss) intArrayOf(TouchExtras.TARGET_BOX_LEFT, 72, 542, 534) else intArrayOf(571, 72, 432, 534)

    /** The player's ship's origin on the canvas at the current focus: its scale goes about the hull's centre. */
    fun layOutPlayerShip(offset: Point, player: xyz.znix.xftl.Ship) {
        val shift = player.type.layoutShift
        val s = playerScale
        // As it shrinks the ship moves left, clear of the target box.
        val x = shift.x + 222 - 2 * (1 - s) * (290 - shift.x) + (1 - s) * player.hullCentreX
        val y = shift.y + 184 + (1 - s) * player.hullCentreY
        // HudLayout: the ship keeps the middle of the room the groups at the sides leave.
        offset.x = hudX + x.roundToInt() + HudLayout.shipShiftX(hasTarget)
        offset.y = y.roundToInt() + HudLayout.shipShiftY()
    }

    // ---- buttons ---------------------------------------------------------------------------------------------------
    private open inner class TouchButton(var x: Int, val y: Int, var w: Int, val h: Int, val group: HudLayout.Group) {
        /** A lift on the button clicks it. */
        var active = true
        /** Drawn and touched at all (the store button only where it can be used). */
        var shown = true
        /** The finger that came down on the button is on it: drawn pressed. */
        var pressed = false
        /** The button keeps the finger that came down on it until it lifts, on the button or off it. */
        var held = false
        var clicked = false
        /** The finger's last place while held, in the button's group's coordinates. */
        var fingerX = 0
        var fingerY = 0
        /** [px], [py]: block coordinates of the finger; the button is drawn moved by its group's shift. */
        fun contains(px: Int, py: Int) = (px - sx(group)).let { lx -> (py - sy(group)).let { ly -> lx > x && lx < x + w && ly > y && ly < y + h } }

        /** Where a finger coming down is the button's ([contains] unless the button reaches further). */
        open fun takes(px: Int, py: Int) = contains(px, py)

        /**
         * True while the button has the finger: it takes one that comes down on it, active or not, and keeps it until it
         * lifts; nothing else gets that finger. It is drawn pressed while the finger is on it, and a lift there clicks it
         * when active.
         */
        fun touch(action: Int, px: Int, py: Int): Boolean {
            when (action) {
                TouchRouter.DOWN -> {
                    held = shown && takes(px, py)
                    pressed = held && contains(px, py)
                    fingerX = px - sx(group)
                    fingerY = py - sy(group)
                    return held
                }
                TouchRouter.MOVE -> {
                    if (!held) return false
                    pressed = contains(px, py)
                    fingerX = px - sx(group)
                    fingerY = py - sy(group)
                    return true
                }
                TouchRouter.UP -> {
                    val was = held
                    val on = held && contains(px, py)
                    held = false
                    pressed = false
                    if (on && active) clicked = true
                    return was
                }
                else -> {
                    release()
                    return false
                }
            }
        }

        fun release() {
            held = false
            pressed = false
        }

        fun consumeClick(): Boolean = clicked.also { clicked = false }
    }

    /** The FTL button also has a finger that comes down on its pullout, as far as the pullout is out. */
    private val jumpButton = object : TouchButton(511, 0, 93, 54, HudLayout.Group.STATUS) {
        override fun takes(px: Int, py: Int): Boolean {
            val lx = px - sx(group)
            val ly = py - sy(group)
            return lx > x && lx < x + w && ly > y && ly < y + (pullout.offset + 40f + h).toInt()
        }
    }
    /** The touch JUMP button takes a tap (set by [update]); for the gameplay checks. */
    internal val diagnosticJumpActive: Boolean get() = jumpButton.active
    private val shipButton = TouchButton(606, 0, 82, 63, HudLayout.Group.STATUS)
    private val storeButton = TouchButton(692, 0, TouchStatusRules.STORE_W, TouchStatusRules.STORE_H, HudLayout.Group.STATUS)
    private val optionsButton = TouchButton(968, 0, 56, 56, HudLayout.Group.OPTIONS)
    private val pauseButton = TouchButton(842, 686, 182, 82, HudLayout.Group.PAUSE)
    private val hudButtons = listOf(jumpButton, shipButton, storeButton, optionsButton, pauseButton)
    /** The store button is there at a store, out of danger. */
    private val storeHere get() = game.currentBeacon?.hasStore == true && !game.isInDanger

    /** The desktop HUD's other buttons and Hyperspace's elements (TouchExtras). */
    val extras = TouchExtras(ui, game)

    /** Where the top row's buttons end: the hazards go between here and the options button. */
    private var topRowEnd = 0f

    private val labelFont = NativeFonts.font(game::getFont, 62)
    private val tabSmallFont = NativeFonts.font(game::getFont, 12)
    private val pauseFont = NativeFonts.font(game::getFont, 64)
    private val statusFont = NativeFonts.font(game::getFont, 61)
    private val numberFont = game.getFont("num_font")
    private val smallFont = NativeFonts.font(game::getFont, 5)
    private val crewNoteFont = NativeFonts.font(game::getFont, 10)
    private val ftlJapaneseFont = NativeFonts.font(game::getFont, 51)
    private val tooltipFont = game.getFont("JustinFont11Bold")
    private val drawerFont = tabSmallFont
    private val slotFont = game.getFont("JustinFont8")
    private val autofireFont = NativeFonts.font(game::getFont, 62)

    private fun updateButtons() {
        // The desktop button's rule (CommandGui::OnLoop): out of fuel only a hostile ship keeps the jump inactive.
        val readyToJump = ship.isFtlReady && ship.canChargeFTL && !Buttons.JumpButton.outOfFuel(game, ship) &&
            game.mainGame?.tutorialAdapter?.controller?.mapOpeningAllowed != false && !game.isPlayerJumping
        jumpButton.active = readyToJump
        // In danger the ship button is off and the store button gone.
        shipButton.active = !game.isInDanger && game.mainGame?.tutorialAdapter?.controller?.shipOpeningAllowed != false
        storeButton.active = storeHere
        storeButton.shown = storeHere
        // Multiverse blanks the wrench: a labelled button then stands in its place.
        val blank = img("statusUI/top_optionswrench_on.png").width <= 1
        optionsButton.x = if (blank) 910 else 968
        optionsButton.w = if (blank) 114 else 56
        layOutExtras()
    }

    /**
     * The top row as Hyperspace orders it (ShipStatus::OnLoop): jump, event buttons of location 1, ship, location 2, store,
     * location 3, then 4 and the other top-bar pieces, all smaller when they would reach the options button. Then the
     * rest of TouchExtras' places.
     */
    private fun layOutExtras() {
        extras.sync()
        extras.beginLayout()
        val zones = listOf(TouchExtras.Zone.BEFORE_SHIP, TouchExtras.Zone.AFTER_SHIP, TouchExtras.Zone.AFTER_STORE, TouchExtras.Zone.TOP_END)
        val need = zones.sumOf { extras.topWidth(it).toDouble() }.toFloat()
        val fixed = SHIP_STEP + if (storeHere) STORE_STEP else 0f
        val room = optionsButton.x + sx(HudLayout.Group.OPTIONS) - sx(HudLayout.Group.STATUS) - 8f - SHIP_X - fixed
        val scale = if (need > room && need > 0f) maxOf(0.5f, room / need) else 1f
        var x = extras.placeTop(TouchExtras.Zone.BEFORE_SHIP, SHIP_X.toFloat(), scale)
        shipButton.x = x.roundToInt()
        x = extras.placeTop(TouchExtras.Zone.AFTER_SHIP, shipButton.x + SHIP_STEP, scale)
        if (storeHere) {
            storeButton.x = TouchStatusRules.storeHitX(x)
            x = TouchStatusRules.afterStore(storeButton.x)
        }
        x = extras.placeTop(TouchExtras.Zone.AFTER_STORE, x, scale)
        topRowEnd = extras.placeTop(TouchExtras.Zone.TOP_END, x, scale)
        extras.placeRest(CREW_X, stationButtonsY + 50, CREW_X + 55 + 36, stationButtonsY, TouchMode.canvasW, hudX)
        extras.shiftByGroups()
    }

    private fun doButtons() {
        if (shipButton.consumeClick()) {
            cancelSystemSelection()
            ui.openUpgrades()
            return
        }
        if (storeButton.consumeClick()) {
            ui.openStore()
            return
        }
        if (optionsButton.consumeClick()) {
            ui.showPauseWindow()
            return
        }
        if (pauseButton.consumeClick()) {
            togglePause()
            return
        }
        if (jumpButton.consumeClick()) {
            cancelSystemSelection()
            ui.openJumpMap()
        }
    }

    // ---- pause and Touch Command Auto-Pause ------------------------------------------------------------------------
    private var autoPaused = false
    private var commandMode = false
    private var commandReason = 0

    private fun togglePause() {
        if (game.isPlayerJumping) return
        val window = ui.isWindowOpen
        if (window && !ui.isEventOpen) return
        if (ui.isEventOpen && game.isPlayerPaused && !autoPaused) {
            autoPaused = true
            return
        }
        game.setPlayerPaused(if (window) true else !game.isPlayerPaused)
        autoPaused = false
    }

    private fun updateAutoPause() {
        val prev = commandMode
        commandMode = false
        if (game.mainGame?.profile?.touchAutoPause == true) {
            if (doorMode) {
                commandMode = true
                commandReason = REASON_DOORS
            }
            if (dragging && dragSeconds() > 0.1f) {
                commandMode = true
                commandReason = REASON_CREW_DRAG
            } else if (ui.touchSelected.isNotEmpty()) {
                commandMode = true
                commandReason = REASON_ROOM
            }
            if (isTargeting) {
                commandMode = true
                commandReason = ui.touchTargetingReason()
            }
            if (!prev && commandMode && !game.isPlayerPaused) {
                game.setPlayerPaused(true)
                autoPaused = true
            } else if (!commandMode) releaseAutoPause()
        } else releaseAutoPause()
    }

    private fun releaseAutoPause() {
        if (!ui.isEventOpen && autoPaused) {
            game.setPlayerPaused(false)
            autoPaused = false
        }
    }

    private val isTargeting get() = ui.touchIsTargeting

    private fun pausedLook() = game.isPlayerPaused || ui.isWindowOpen || commandMode

    private fun drawBanners() {
        if (!pausedLook()) return
        val pulse = pulseT * 0.3f / 0.75f + 0.6f
        val paused = game.isPlayerPaused || ui.isEventOpen
        if (paused) {
            val image = if (autoPaused) img("autopause.png") else img("ipad/pause.png")
            val y = 536 + if (ui.isEventOpen) 50 else pauseLift()
            image.draw(TouchStatusRules.bannerX(image.width), TouchStatusRules.bannerY(y, image.height), pulse)
        }
        if (commandMode) {
            val image = img(when (commandReason) {
                REASON_CREW_DRAG -> "pause_crewselection.png"
                REASON_ROOM -> "pause_roomselection.png"
                REASON_DOORS -> "pause_doors.png"
                REASON_MIND -> "pause_mind.png"
                REASON_TELE_ARRIVE -> "pause_teleport_arrive.png"
                REASON_TELE_LEAVE -> "pause_teleport_leave.png"
                else -> if (ui.touchArmedIsBeam) "pause_target_beam.png" else "pause_target.png"
            })
            image.draw(TouchStatusRules.bannerX(image.width), TouchStatusRules.bannerY(599, image.height), Colour(pulse, pulse, pulse, 1f))
        }
    }

    /** The PAUSED banner rises out of the way of the tutorial's combat lessons, which point at the bottom of the screen. */
    private fun pauseLift(): Int {
        val main = game.mainGame ?: return 0
        val lesson = main.tutorialAdapter?.controller ?: return 0
        val running = main.isTutorialRunning && !lesson.completed
        return TouchStatusRules.pauseLift(running, ui.isEventOpen, lesson.index, lesson.stepIndex("STAR_MAP_1"), lesson.stepIndex("INVENTORY_1"))
    }

    private fun advancePulse(dt: Float) {
        pulseT += pulseDir * dt
        if (pulseT > 0.75f) {
            pulseT = 1.5f - pulseT
            pulseDir = -1f
        } else if (pulseT < 0f) {
            pulseT = -pulseT
            pulseDir = 1f
        }
    }

    // ---- drawing ---------------------------------------------------------------------------------------------------
    /** The store button's look: a dark word on the light base, a highlight under it while pressed. */
    private fun drawTextTab(g: Graphics, x: Int, textKey: String, pressed: Boolean) {
        img("statusUI/top_store_base.png").draw(x.f, 1f)
        if (pressed) {
            g.colour = Constants.UI_BUTTON_HOVER
            Buttons.drawChamfer(g, x + 12, 13, 78, 31, 3)
        }
        // A long word (OPTIONS, some languages' STORE) takes the smaller font to stay on the tab.
        val text = game.translator[textKey]
        val font = if (labelFont.measure(text) > 78) tabSmallFont else labelFont
        font.printButtonLabel(x + 12, 13, 78, 31, text, Constants.JUMP_DISABLED_TEXT)
    }

    fun renderTopButtons(g: Graphics) {
        g.pushTransform()
        g.translate(hudX.f, 0f)
        shifted(g, HudLayout.Group.STATUS) {
            drawJump(g)
            val ship = when {
                !shipButton.active -> "off"
                shipButton.pressed -> "select2"
                else -> "on"
            }
            img("statusUI/top_ship_$ship.png").draw(shipButton.x + 4f, 1f)
            ui.touchDrawInDanger(g)
            if (storeHere) {
                drawTextTab(g, TouchStatusRules.storeTabX(storeButton.x), "button_store", storeButton.pressed)
            }
        }
        shifted(g, HudLayout.Group.OPTIONS) {
            if (optionsButton.w == 56) {
                img(if (optionsButton.pressed) "statusUI/top_optionswrench_select2.png" else "statusUI/top_optionswrench_on.png").draw(968f, 1f)
            } else {
                drawTextTab(g, 910, "button_options", optionsButton.pressed)
            }
        }
        g.translate(sx(HudLayout.Group.PAUSE).f, sy(HudLayout.Group.PAUSE).f)
        img("ipad/pause_large_base.png").draw(845f, 689f)
        var colour = BUTTON_TEXT
        if (pauseButton.pressed) colour = BUTTON_PRESSED
        else if (pausedLook()) {
            val k = pulseT / (0.75f * 0.5f)
            val f = if (k <= 1f) k else 2f - k
            colour = Colour(BUTTON_TEXT.r * (1 - f) + PAUSE_FLASH.r * f, BUTTON_TEXT.g * (1 - f) + PAUSE_FLASH.g * f, BUTTON_TEXT.b * (1 - f) + PAUSE_FLASH.b * f, 1f)
        }
        g.colour = colour
        Buttons.drawChamfer(g, 859, 703, 140, 40, 4)
        pauseFont.printButtonLabel(859, 703, 140, 40, game.translator["button_pause"], Constants.JUMP_DISABLED_TEXT)
        g.popTransform()
    }

    /** Whether piloting can drive the jump: it works (powered and manned) and is not hacked. */
    private fun pilotWorks(): Boolean {
        val piloting = ship.piloting ?: return false
        return piloting.pilotLight && !piloting.isHackActive
    }

    /** Whether the engines can drive the jump: powered and not hacked. */
    private fun enginesWork(): Boolean {
        val engines = ship.engines ?: return false
        return engines.powerSelected >= 1 && !engines.isHackActive
    }

    private fun drawJump(g: Graphics) {
        val ready = ship.isFtlCharged
        val red = ui.touchEnginesWarningRed
        // The tab with the two lights slides out from under the button to say what stops the jump; the button's face
        // hides it on its way. A light that is off pulses to a deeper red.
        if (pullout.shown) {
            val oy = pullout.offset
            val glow = TouchStatusRules.offLightPulse(ftlPulse.t)
            fun light(name: String, on: Boolean, x: Float, y: Float) {
                if (on) {
                    img("buttons/FTL/FTL_${name}_on.png").draw(x, y)
                } else {
                    img("buttons/FTL/FTL_${name}_off1.png").draw(x, y)
                    img("buttons/FTL/FTL_${name}_off2.png").draw(x, y, glow)
                }
            }
            Utils.drawStenciled(Utils.StencilMode.BLOCKING, { Buttons.drawChamfer(g, 521, 14, 74, 29, 3) }) {
                img(if (red) "buttons/FTL/ftl_pullout_red.png" else "buttons/FTL/FTL_pullout.png").draw(520f, 42f + oy)
                light("pilot", pilotWorks(), 534f, 59f + oy)
                light("engine", enginesWork(), 561f, 58f + oy)
            }
        }
        if (red) img("buttons/FTL/FTL_base_red.png").draw(503f, -5f) else img("buttons/FTL/FTL_base.png").draw(509f, 1f)
        val canCharge = ship.canChargeFTL
        if (!ready) {
            val bars = img(if (canCharge) "buttons/FTL/FTL_loadingbars.png" else "buttons/FTL/FTL_loadingbars_off.png")
            val w = 74f * ship.ftlChargeProgress
            bars.draw(521f, 14f, 521f + w, 14f + bars.height, 0f, 0f, w, bars.height.f)
            if (canCharge) {
                val blue = TouchStatusRules.chargingBlue(ftlPulse.t)
                ftlTextFont().printCenter(558f, 51f, game.translator["ftl_charging"], Colour(235 / 255f, 245 / 255f, blue, 1f))
            }
        } else {
            val hs = xyz.znix.xftl.hs.HS.active
            val noFuel = Buttons.JumpButton.outOfFuel(game, ship)
            val down = !jumpButton.active && !noFuel
            g.colour = when {
                noFuel -> if (hs) xyz.znix.xftl.hs.render.HsColors.jump(6) else Constants.WARNING_COLOUR_RED
                hs -> xyz.znix.xftl.hs.render.HsColors.jump(if (down) 0 else if (jumpButton.pressed) 3 else 2)
                down -> Constants.JUMP_DISABLED
                jumpButton.pressed -> BUTTON_PRESSED
                else -> Constants.JUMP_READY
            }
            Buttons.drawChamfer(g, 521, 14, 74, 29, 3)
            val text = when {
                noFuel -> if (hs) xyz.znix.xftl.hs.render.HsColors.jump(7) else Constants.JUMP_DISABLED_TEXT
                hs -> xyz.znix.xftl.hs.render.HsColors.jump(if (down) 1 else if (jumpButton.pressed) 5 else 4)
                down -> Constants.JUMP_DISABLED_TEXT
                jumpButton.pressed -> Constants.JUMP_READY_TEXT_HOVER
                else -> Constants.JUMP_READY_TEXT
            }
            labelFont.printButtonLabel(521, 14, 74, 29, game.translator["button_jump"], text)
            if (noFuel) {
                g.colour = text
                g.fillRect(523f, 27f, 70f, 2f)
            }
            if (jumpButton.active) {
                val blue = TouchStatusRules.readyBlue(ftlPulse.t)
                ftlTextFont().printCenter(558f, 51f, game.translator["ftl_ready"], Colour(235 / 255f, 245 / 255f, blue, 1f))
            }
        }
    }

    // ---- a finger held on the FTL button or its pullout's lights says what stops the jump -----------------------------
    /** The FTL button's own activity: the tutorial lets the map open, no hostile ship holds an empty tank, no jump yet. */
    private fun jumpLive(): Boolean = !Buttons.JumpButton.outOfFuel(game, ship) &&
        game.mainGame?.tutorialAdapter?.controller?.mapOpeningAllowed != false && !game.isPlayerJumping

    /** Why piloting does not drive the jump: nothing when it works, else no power (or hacked) or no pilot. */
    private fun pilotTipText(): String {
        val piloting = ship.piloting
        if (piloting != null && piloting.pilotLight) return ""
        val powered = piloting != null && xyz.znix.xftl.hs.systems.HsSystemsLua.effectivePower(piloting) > 0
        return game.translator[if (!powered || piloting!!.isHackActive) "tooltip_jump_noPiloting" else "tooltip_jump_noCrew"]
    }

    /** Why the engines do not drive the jump: nothing while they are powered. */
    private fun engineTipText(): String =
        if ((ship.engines?.powerSelected ?: 0) >= 1) "" else game.translator["tooltip_jump_noEngines"]

    /** The text a finger held on the FTL button or its pullout shows, or null. */
    internal fun jumpTipText(): String? {
        if (!jumpButton.held) return null
        if (!jumpLive()) return if (jumpButton.pressed && ship.fuelCount == 0) game.translator["tooltip_jump_noFuel"] else null
        val pilotOk = pilotWorks()
        val enginesOk = enginesWork()
        if (!jumpButton.pressed) {
            // The lights' places on the pullout (the button's text box at 521, 14): pilot 530-555, engines 558-584 across,
            // from 49 down to the pullout's bottom.
            val fx = jumpButton.fingerX
            val fy = jumpButton.fingerY
            val lightRow = fy >= 14 + 35 && fy < 14 + 67 - pullout.offset
            return when {
                lightRow && fx >= 521 + 9 && fx < 521 + 35 && !pilotOk -> pilotTipText()
                lightRow && fx >= 521 + 37 && fx < 521 + 64 && !enginesOk -> engineTipText()
                else -> null
            }
        }
        if (!(pilotOk && enginesOk)) {
            var text = pilotTipText()
            if (!enginesOk) {
                if (text.isNotEmpty()) text += "\n\n"
                text += engineTipText()
            }
            return text
        }
        if (!ship.isFtlCharged) return null
        return game.translator["jump_button"].replace("\\1", game.translator["keycap_none"])
    }

    private val jumpTip = object : xyz.znix.xftl.rendering.StandardTooltip(game) {
        override fun getText(): String = jumpTipText() ?: ""
    }

    /** CHARGING and READY take a smaller font in Japanese. */
    private fun ftlTextFont() = if (TouchStatusRules.ftlTextFont(xyz.znix.xftl.Languages.current) == 51) ftlJapaneseFont else statusFont

    private fun drawStatus(g: Graphics) {
        val hullFraction = ship.health.f / ship.maxHealth
        val hullRed = ui.touchHullWarningRed
        img(if (hullRed) "ipad/statusUI/top_hull_red.png" else "ipad/statusUI/top_hull.png").draw(-4f, -4f)
        val mask = img("ipad/statusUI/top_hull_bar_mask.png")
        val w = 360f * hullFraction
        val colour = hullBarColour(ship.health, ship.maxHealth)
        mask.draw(9f, -4f, 9f + w, -4f + mask.height, 0f, 0f, mask.width * hullFraction, mask.height.f, 1f, colour)

        // The status bar draws in two passes, as the game does: the boxes' art (hull, shields, evade and oxygen,
        // resources), then their numbers, then the hull warning over all of it.
        val shields = ship.shields
        val broken = shields != null && shields.energyLevels >= 2 && shields.energyLevels - shields.damagedEnergyLevels < 2
        val shieldsHacked = shields?.isHackActive == true
        // The shields warning goes under the box's art; the box turns red in the warning's bright half.
        ui.touchUpdateShieldWarning(broken, shields != null, g)
        val layers = shields?.selectedShieldBars ?: 0
        img(TouchStatusRules.shieldsArt(ui.touchShieldsWarningRed, shieldsHacked, statusFlash.firstHalf, layers)).draw(-4f, 20f)
        val barY = TouchStatusRules.ENERGY_BAR_Y.f
        if (shields != null) ShieldSquares.render(game, g, shields.activeShields, layers, shieldsHacked, 3f, 24f, 6f, barY)
        if (TouchStatusRules.energyBoxShown(shields != null, ship.superShield))
            img("statusUI/energy_shield_box.png").draw(3f, TouchStatusRules.ENERGY_BOX_Y.f)
        if (ship.superShield > 0) {
            g.colour = Constants.SYS_ENERGY_ACTIVE
            for (i in 0 until ship.superShield)
                g.fillRect(6f + ShieldSquares.segmentX(i), barY, ShieldSquares.segmentWidth(i).f, 6f)
        } else if (shields != null && shields.rechargeTimer > 0f) {
            g.colour = if (shieldsHacked) Constants.SHIELD_BAR_HACKED else Constants.SHIELD_BAR_NORMAL
            g.fillRect(6f, barY, 92f * (shields.rechargeTimer / shields.rechargeDelay).coerceIn(0f, 1f), 6f)
        }

        val avgOxygen = Math.round(ship.averageOxygen * 100)
        val lowOxygen = avgOxygen < 25 && ship.oxygen != null && !ship.type.name.contains("ANAEROBIC")
        val oxygenRed = lowOxygen && ui.touchOxygenWarningRed()
        val evadeRed = ship.evasion == 0
        img(when {
            evadeRed && oxygenRed -> "ipad/statusUI/top_evade_oxygen_both_red.png"
            evadeRed -> "ipad/statusUI/top_evade_oxygen_up_red.png"
            oxygenRed -> "ipad/statusUI/top_evade_oxygen_down_red.png"
            else -> "ipad/statusUI/top_evade_oxygen.png"
        }).draw(280f, 20f)
        // A hacked oxygen system tints the oxygen half purple, hacked engines or piloting the evade half, with the
        // status flash.
        val oxygenPurple = TouchStatusRules.hackedPurple(ship.oxygen?.isHackActive == true, statusFlash.firstHalf)
        val evadePurple = TouchStatusRules.hackedPurple(
            ship.engines?.isHackActive == true || ship.piloting?.isHackActive == true, statusFlash.firstHalf)
        if (oxygenPurple) img("ipad/statusUI/top_evade_oxygen_down_purple.png").draw(280f, 20f)
        if (evadePurple) img("ipad/statusUI/top_evade_oxygen_up_purple.png").draw(280f, 20f)
        // The low-oxygen warning lies over the box it points past.
        if (lowOxygen) ui.touchDrawOxygenWarning(g)

        img("ipad/statusUI/top_fuel_on${if (ship.fuelCount <= 3) "_red" else ""}.png").draw(101f, 20f)
        img("ipad/statusUI/top_missiles_on${if (ship.missilesCount <= 0) "_red" else ""}.png").draw(161f, 20f)
        img("ipad/statusUI/top_drones_on${if (ship.dronesCount <= 0) "_red" else ""}.png").draw(221f, 20f)
        img(if (statusFlash.scrapRed) "statusUI/top_scrap_red.png" else "statusUI/top_scrap.png").draw(378f, 0f)

        // The evade and oxygen numbers keep the game's own digits in every language.
        fun percent(y: Float, value: String, oxygen: Boolean, purple: Boolean) =
            smallFont.english.print(TouchStatusRules.percentX(value, oxygen).f, y, value, if (purple) Constants.SYSTEM_HACKED else BUTTON_TEXT)
        percent(26f, "${ship.evasion}", false, evadePurple)
        percent(41f, "$avgOxygen", true, oxygenPurple)
        fun count(x: Float, value: Int) = numberFont.drawStringCentred(x, 35f + 8f, 0f, value.toString(), Constants.UI_SCRAP_TEXT_COLOUR)
        count(146f, ship.fuelCount)
        count(206f, ship.missilesCount)
        count(266f, ship.dronesCount)
        numberFont.drawStringCentred(460f, 23f + 8f, 0f, ship.scrap.toString(), Constants.UI_SCRAP_TEXT_COLOUR)
        ui.touchUpdateHullWarnings(g)
        // over the player's ship: drawn where the ship is, not with the status bar
        g.pushTransform()
        g.translate((HudLayout.shipShiftX(hasTarget) - sx(HudLayout.Group.STATUS)).f, (HudLayout.shipShiftY() - sy(HudLayout.Group.STATUS)).f)
        ui.touchUpdateIntrudersWarning(g)
        g.popTransform()
    }

    // ---- crew list ---------------------------------------------------------------------------------------------------
    private fun crewBoxY(index: Int) = CREW_TOP + CREW_SPACING * index
    private val boxCrew: List<LivingCrew> get() = ui.touchBoxCrew
    private val stationButtonsY: Int get() = crewBoxY(boxCrew.size - 1) + CREW_H + 10
    private var stationMessage = 0f
    private var stationMessageKey = ""
    private var assignPressed = false
    private var returnPressed = false

    private fun drawCrew(g: Graphics) {
        ui.touchClearPowerButtons()
        val tooltip = g.tooltip
        val lifted = reorderCrew
        for ((i, crew) in boxCrew.withIndex()) if (crew !== lifted) ui.touchDrawCrewBox(g, crew, CREW_X, crewBoxY(i))
        // The crew member a held finger picked up follows it up and down the list (CrewBox::OnRender hook).
        if (lifted != null && lifted in boxCrew) ui.touchDrawCrewBox(g, lifted, CREW_X, reorderFingerY - CREW_H / 2)
        // A crew box's tooltip lasts as long as the finger stays down.
        if (primary == -1) g.tooltip = tooltip
        if (boxCrew.isEmpty()) return
        val y = stationButtonsY
        val base = img("ipad/statusUI/button_station_base.png")
        base.draw(CREW_X + 5f - 12, y - 12f)
        base.draw(CREW_X + 55f - 12, y - 12f)
        img("ipad/statusUI/button_station_assign_${if (assignPressed) "select2" else "on"}.png").draw(CREW_X + 5f, y.f)
        img("ipad/statusUI/button_station_return_${if (returnPressed) "select2" else "on"}.png").draw(CREW_X + 55f, y.f)
        if (stationMessage > 0f) {
            stationMessage -= game.renderingDeltaTime
            crewNoteFont.print(CREW_X.f, y + 38f, game.translator[stationMessageKey], Colour.white)
        }
    }

    private fun stationButtonAt(bx: Int, by: Int): Int {
        val x = bx - sx(HudLayout.Group.CREW)
        val y = by - sy(HudLayout.Group.CREW)
        if (boxCrew.isEmpty()) return 0
        val top = stationButtonsY - 10
        if (y <= top || y >= top + 49) return 0
        if (x > CREW_X + 5 - 10 && x < CREW_X + 5 + 36) return 1
        if (x > CREW_X + 55 - 10 && x < CREW_X + 55 + 36) return 2
        return 0
    }

    // ---- crew control: paint to select, lift on a room to move ------------------------------------------------------
    private var dragging = false
    private var dragStartNanos = 0L
    private var selectOnPlayer = true
    private var touchedBox = -1
    private var shipHit = false

    private fun dragSeconds() = (System.nanoTime() - dragStartNanos) / 1e9f

    /** The crew draw and hit size: twice as large while a selecting finger stays on their ship past 0.1 s. */
    fun crewScale(crew: AbstractCrew): Float {
        if (!dragging || dragSeconds() <= 0.1f || !shipHit) return 1f
        val onPlayer = crew.room.ship === ship
        return if (onPlayer == selectOnPlayer) 2f else 1f
    }

    private fun crewAt(cx: Int, cy: Int): AbstractCrew? {
        var best: AbstractCrew? = null
        var bestDist = Float.MAX_VALUE
        for (crew in ui.touchControllableCrew) {
            if (!crew.playerControllable) continue
            val onPlayer = crew.room.ship === ship
            if (onPlayer != selectOnPlayer) continue
            val half = (crewScale(crew) * 35).roundToInt() / 2
            val p = ui.touchCrewCentre(crew)
            val dx = abs(cx - p.x)
            val dy = abs(cy - p.y)
            if (dx <= half && dy <= half) {
                val d = (dx * dx + dy * dy).f
                if (d < bestDist) {
                    bestDist = d
                    best = crew
                }
            }
        }
        return best
    }

    // ---- Hyperspace's crew list reorder on touch: hold a crew box, then slide it up or down ---------------------------
    // The desktop drags a box with the right button (CustomCommandGui.cpp: CrewControl::RButton picks the crew member up,
    // MouseMove moves it to the box under the mouse with CrewMemberFactory::MoveCrewMemberToSpot, the button's release
    // drops it). Touch has no right button: a finger held still on a box for REORDER_HOLD picks it up; then the same
    // move runs for the box under the finger. Until the finger moves the crew member to another box, the touch acts as
    // usual (lifted, the box is selected; its tooltip shows while held), so a long press to read a box still works.

    /** The box a finger went down on, while it may still become a hold (-1: none). */
    private var reorderBox = -1
    private var reorderDownNanos = 0L
    private var reorderDownX = 0
    private var reorderDownY = 0

    /** The finger's y while it holds a crew member. */
    private var reorderFingerY = 0

    /** The crew member a held finger picked up; null when none. */
    internal var reorderCrew: LivingCrew? = null
        private set

    /** For the checks: the crew list's names top to bottom, and the held crew member's. */
    val crewOrderNames: List<String> get() = boxCrew.map { it.info.name }
    val heldCrewName: String? get() = reorderCrew?.info?.name

    /** The held crew member moved to another box during this touch. */
    private var reordered = false

    /** Reorder's part of a crew list touch; true when it took the touch. */
    private fun reorderTouch(action: Int, bx: Int, by: Int): Boolean {
        val x = bx - sx(HudLayout.Group.CREW)
        val y = by - sy(HudLayout.Group.CREW)
        when (action) {
            TouchRouter.DOWN -> {
                reorderCrew = null
                reordered = false
                reorderBox = if (xyz.znix.xftl.hs.HS.active) boxCrew.indices.firstOrNull { i ->
                    val by = crewBoxY(i)
                    x > CREW_X && x < CREW_X + CREW_W && y > by && y < by + CREW_H
                } ?: -1 else -1
                reorderDownNanos = System.nanoTime()
                reorderDownX = x
                reorderDownY = y
                return false
            }
            TouchRouter.MOVE -> {
                val crew = reorderCrew
                if (crew == null) {
                    if (reorderBox >= 0 && Math.hypot((x - reorderDownX).toDouble(), (y - reorderDownY).toDouble()) > REORDER_SLOP)
                        reorderBox = -1
                    return false
                }
                reorderFingerY = y
                // CrewControl::MouseMove hook: (mY - top) / spacing, truncated towards zero, clamped to the boxes
                if (ui.touchCrewMoveToSpot(crew, (y - CREW_TOP) / CREW_SPACING)) {
                    reordered = true
                    ui.touchSkillsCrew = null
                    ui.touchPotential.clear()
                }
                return true
            }
            else -> {
                val took = reorderCrew != null && reordered
                reorderCrew = null
                reorderBox = -1
                if (!took) return false
                dragging = false
                touchedBox = -1
                ui.touchPotential.clear()
                ui.touchSkillsCrew = null
                return true
            }
        }
    }

    /** A finger held still on a crew box long enough picks its crew member up (from [update]). */
    private fun updateReorder() {
        if (reorderBox < 0 || reorderCrew != null || primary == -1) return
        if ((System.nanoTime() - reorderDownNanos) / 1e9f < REORDER_HOLD) return
        reorderCrew = boxCrew.getOrNull(reorderBox)
        reorderFingerY = reorderDownY
        reorderBox = -1
    }

    /** The finger came down (or came down anew) on the crew list, not on a ship. */
    private var crewListFinger = false

    /**
     * For a finger that came down on the crew list, wherever it is now: the view goes to the ship of the first selected
     * crew member, or while none is selected, of the first one being picked.
     */
    private fun followCrew() {
        if (!crewListFinger) return
        val first = ui.touchSelected.firstOrNull() ?: ui.touchPotential.firstOrNull() ?: return
        if (hasTarget && (first.room.ship === ship) != focusOnPlayer) toggleFocus()
    }

    /**
     * [crewControl] for a finger that may have come down on nothing (no ship, no crew box, no system box): where it then
     * reaches a ship or the crew list, it comes down there first, so a slide from empty space onto a crew box or a crew
     * member selects as a tap there does.
     */
    private fun crewControlRedown(action: Int, x: Int, y: Int, cx: Int, cy: Int) {
        if (pendingRedown && action != TouchRouter.DOWN) crewControl(TouchRouter.DOWN, x, y, cx, cy)
        crewControl(action, x, y, cx, cy)
    }

    /**
     * Whether crew of the player's side stand on the player's ship ([onPlayer]) or the enemy's: living crew, drones
     * not counted, whose side (their own ship's, swapped by mind control) is the player's.
     */
    private fun friendlyCrewOn(onPlayer: Boolean): Boolean {
        val on = (if (onPlayer) ship else game.enemy) ?: return false
        val friendly = if (onPlayer) AbstractCrew.SlotType.CREW else AbstractCrew.SlotType.INTRUDER
        return on.crew.any { it is LivingCrew && it.mode == friendly }
    }

    private fun crewControl(action: Int, x: Int, y: Int, cx: Int, cy: Int) {
        if (reorderTouch(action, x, y)) return
        if (action == TouchRouter.CANCEL) {
            dragging = false
            ui.touchPotential.clear()
            return
        }
        val selected = ui.touchSelected
        val room = roomUnderFinger(cx, cy)
        ui.touchHighlightRoom(if (action == TouchRouter.UP) null else if (selected.isNotEmpty()) room else null)

        if (selected.isNotEmpty()) {
            if (crystalTouch(action, cx, cy, room)) return
            if (action != TouchRouter.UP) return
            if (room != null) ui.touchMoveSelected(room)
            selected.clear()
            touchedBox = -1
            ui.touchSkillsCrew = null
            return
        }

        touchedBox = -1
        if (action == TouchRouter.DOWN) {
            ui.touchPotential.clear()
            dragging = true
            dragStartNanos = System.nanoTime()
            selectOnPlayer = when {
                !hasTarget -> true
                focusOnPlayer -> true
                else -> !targetBoxContains(x, y)
            }
            if (!friendlyCrewOn(selectOnPlayer)) {
                // No crew of the player's side stands on the chosen ship: the selection is called off, unless the
                // finger is on the player's side within 40 px of the crew list; then it selects on the other ship.
                val lx = x - sx(HudLayout.Group.CREW)
                val ly = y - sy(HudLayout.Group.CREW)
                val nearList = selectOnPlayer && boxCrew.isNotEmpty() && lx <= CREW_X + CREW_W + 40 &&
                    ly >= crewBoxY(0) - 40 && ly <= crewBoxY(boxCrew.size - 1) + CREW_H + 40
                if (!nearList) {
                    dragging = false
                    return
                }
                selectOnPlayer = false
                if (focusOnPlayer) toggleFocus()
            }
        }
        if (!dragging) return
        var boxHit = false
        val lx = x - sx(HudLayout.Group.CREW)
        val ly = y - sy(HudLayout.Group.CREW)
        for ((i, crew) in boxCrew.withIndex()) {
            val by = crewBoxY(i)
            if (lx > CREW_X && lx < CREW_X + CREW_W && ly > by && ly < by + CREW_H) {
                touchedBox = i
                selectOnPlayer = crew.room.ship === ship
                boxHit = true
                // A crew member waiting in the clone queue can't be selected and shows no skills.
                if (crew.health <= 0f || ship.clonebay?.queue?.contains(crew) == true) continue
                if (crew.playerControllable) {
                    ui.touchPotential.clear()
                    ui.touchPotential += crew
                }
                ui.touchSkillsCrew = crew
            }
        }
        if (!boxHit) ui.touchSkillsCrew = null
        crewAt(cx, cy)?.let { if (it !in ui.touchPotential) ui.touchPotential += it }
        if (action == TouchRouter.UP) {
            dragging = false
            for (crew in ui.touchPotential) if (crew !in selected) selected += crew
            ui.touchPotential.clear()
        }
    }

    // The crystal crew's lockdown: a button on the room of a lone selected crystal, shown while the power is ready.
    // It looks pressed while the crew finger is on it, wherever that finger came down; a lift on it locks the room
    // down. Only a finger that comes down on it, or moves, changes that look, and a lift clears it.
    private var crystalHover = false

    private val crystalCrew: xyz.znix.xftl.crew.CrewCrystal?
        get() {
            if (xyz.znix.xftl.hs.HS.active) return null
            val crew = ui.touchSelected.singleOrNull() as? xyz.znix.xftl.crew.CrewCrystal ?: return null
            return crew.takeIf { it.playerControllable && it.lockdownReady && it.stunTime <= 0f }
        }

    /** Strictly inside the 52 px button centred on the crystal's room. */
    private fun overCrystal(crew: xyz.znix.xftl.crew.CrewCrystal, cx: Int, cy: Int): Boolean {
        val c = ui.touchRoomCentre(crew.room)
        return cx > c.x - 26 && cx < c.x + 26 && cy > c.y - 26 && cy < c.y + 26
    }

    /**
     * True when the lockdown button takes this crew finger event: a lift on the button, or the finger on the button or
     * on a room with the crystal's room number (on either ship). Those show no room and give no order; the selection
     * stays unless the lift was on the button.
     */
    private fun crystalTouch(action: Int, cx: Int, cy: Int, room: Room?): Boolean {
        val crew = crystalCrew ?: return false
        val over = overCrystal(crew, cx, cy)
        when (action) {
            TouchRouter.DOWN -> if (over) crystalHover = true
            TouchRouter.MOVE -> crystalHover = over
            TouchRouter.UP -> {
                crystalHover = false
                if (over) {
                    crew.activateLockdown()
                    ui.touchSelected.clear()
                    touchedBox = -1
                    ui.touchSkillsCrew = null
                    ui.touchHighlightRoom(null)
                    return true
                }
            }
        }
        if (!crystalHover && room?.id != crew.room.id) return false
        ui.touchHighlightRoom(null)
        return true
    }

    private fun drawCrystal() {
        val crew = crystalCrew ?: return
        val c = ui.touchRoomCentre(crew.room)
        img("ipad/people/crystal_button_${if (crystalHover) "select2" else "on"}.png").draw(c.x - hudX - 26f, c.y - 26f)
    }

    // The panel beside a touched crew box: Hyperspace's power buttons are on it.
    private var crewPanelFinger = false

    /** [x], [y]: crew list coordinates (the group's shift taken off). */
    private fun overCrewPanel(x: Int, y: Int): Boolean {
        val i = boxCrew.indexOf(ui.touchSkillsCrew)
        if (i < 0) return false
        val by = crewBoxY(i)
        return x > CREW_X + 84 && x < CREW_X + 84 + 85 && y > by && y < by + 170
    }

    private fun crewPanelTouch(action: Int, bx: Int, by: Int): Boolean {
        val x = bx - sx(HudLayout.Group.CREW)
        val y = by - sy(HudLayout.Group.CREW)
        if (action == TouchRouter.DOWN) crewPanelFinger = overCrewPanel(x, y)
        if (!crewPanelFinger) return false
        if (action == TouchRouter.UP || action == TouchRouter.CANCEL) {
            crewPanelFinger = false
            val i = boxCrew.indexOf(ui.touchSkillsCrew)
            val fired = action == TouchRouter.UP && (ui.touchPowerButtonClick(x, y) ||
                (i >= 0 && ui.touchLockdownClick(ui.touchSkillsCrew, CREW_X, crewBoxY(i), x, y)))
            if (fired) {
                ui.touchSelected.clear()
                touchedBox = -1
                ui.touchSkillsCrew = null
            }
        }
        return true
    }

    private fun roomUnderFinger(cx: Int, cy: Int): Room? {
        if (!hasTarget || focusOnPlayer) ui.touchRoomOnPlayer(cx, cy)?.let { return it }
        if (hasTarget && !focusOnPlayer) return ui.touchRoomOnEnemy(cx, cy)
        return null
    }

    private fun targetBoxContains(bx: Int, by: Int): Boolean {
        val enemy = game.enemy ?: return false
        val x = bx - sx(HudLayout.Group.ENEMY)
        val y = by - sy(HudLayout.Group.ENEMY)
        val b = targetBox(enemy.isUsingBossUI)
        return x > b[0] && x < b[0] + b[2] && y > b[1] && y < b[1] + b[3]
    }

    private fun overSystemsForFinger(bx: Int, by: Int): Boolean {
        val open = selected
        if (open != null) {
            val x = bx - sx(open.group)
            val y = by - sy(open.group)
            if (extraAt(open, x, y) != null || open.hit(x, y)) return true
            val panelTop = open.buttonTops.firstOrNull()
            if (panelTop != null && x > open.x + 6 && x < open.x + 58 && y > panelTop && y < BOX_Y + 66) return true
            if (drawersOf(open).any { it.onTab(x, y) || it.onPanel(x, y) }) return true
            if (open.wide) {
                val lx = panelX(open)
                for (i in 0 until slotCount(open)) {
                    val sy = slotY(open, i)
                    if (x > lx - 78 && x < lx + 68 && y > sy && y < sy + 76) return true
                }
                // AUTO FIRE and the gap down to the box's own area, across the box.
                val ay = autofireY(open)
                if (open.system is Weapons && x > open.x + 6 && x < open.x + 96 && y > ay && y < open.hitTop) return true
            }
        }
        return boxes().any { it.hit(bx - sx(it.group), by - sy(it.group)) }
    }

    private fun overCrewArea(bx: Int, by: Int): Boolean {
        val x = bx - sx(HudLayout.Group.CREW)
        val y = by - sy(HudLayout.Group.CREW)
        if (boxCrew.isEmpty()) return false
        return x > CREW_X && x < CREW_X + CREW_W && y > crewBoxY(0) && y < crewBoxY(boxCrew.size - 1) + CREW_H
    }

    // ---- systems: a box per system, drag for power, flick for all or nothing ----------------------------------------
    private inner class Box(val system: AbstractSystem, val x: Int, val wide: Boolean) {
        val extras: List<Button> = system.makeTouchPanelButtons()
        val isMain get() = system is MainSystem

        /** HudLayout: the main bar moves with the reactor, the subsystems with the pause button beside them. */
        val group: HudLayout.Group get() = if (isMain) HudLayout.Group.SYSTEMS else HudLayout.Group.PAUSE
        val tooltip = system.createTooltip()
        val drawer = Drawer(!isMain) { (tooltip as? StandardTooltip)?.getText() }
        val slotDrawers = ArrayList<Drawer>()
        val autofireDrawer = Drawer(false) {
            game.translator[if (ship.weapons?.autofire == true) "autofire_tooltip_on" else "autofire_tooltip_off"]
        }

        /** Whether the box's and AUTO FIRE's drawers were open last frame: the one that opens shuts the other. */
        var drawerWasOpen = false
        var autofireWasOpen = false

        val rows: Int get() = system.energyLevels
        val raised: Boolean get() = wide && this === selected

        private val paired: Boolean get() = system is xyz.znix.xftl.systems.Shields

        /** The bars' height on the canvas (TouchPowerDrag): past eight levels the height of eight, so a 16-level shield does not reach the ship. */
        val barScale: Float get() = TouchPowerDrag.barScale(rows)

        /** One level's drag step on the canvas: the iPad's up to eight levels, the drawn bars' spacing past that. */
        val barStep: Float get() = TouchPowerDrag.step(rows, paired)

        /** From the bottom bar's top to the top bar's: the bars go in pairs on the shields box, with a gap between the pairs. */
        private val barsSpan: Int get() = TouchPowerDrag.span(rows, paired).roundToInt()

        /** The y of the top power bar. */
        val barsTop: Int get() = BOX_Y - 4 - (if (raised) 16 else 0) - barsSpan

        /**
         * The box's height modifier, which lifts the marks over its bars: 23 a row plus 9 for a closed clone bay's queue
         * (up to three rows), 0 for the rest, as on the iPad.
         */
        val statusLift: Int get() {
            val bay = system as? xyz.znix.xftl.systems.Clonebay ?: return 0
            val rows = minOf(bay.queue.size, 3)
            return if (rows == 0 || this === selected) 0 else rows * 23 + 9
        }

        val mannable: Boolean get() = system.info.canBeManned
        /** The cooldown bar's picture, bar_<level>, five segments a level; 0 for no bar. */
        val cooldownLevel: Int get() = when (system) {
            is xyz.znix.xftl.systems.Cloaking, is BackupBattery, is Hacking, is xyz.znix.xftl.systems.MindControl,
            is xyz.znix.xftl.hs.systems.Temporal -> maxOf((system as? MainSystem)?.powerSupplied ?: 1, 1).coerceAtMost(4)
            is xyz.znix.xftl.systems.Artillery -> touchArtilleryBarLevel(system.powerSupplied, system.touchCharge).let { if (it < 0) 0 else it.coerceIn(1, 4) }
            else -> 0
        }

        /** The 20 px rows the cooldown bar keeps above the box (an unpowered artillery still draining keeps five). */
        val cooldownRows: Int get() = when (system) {
            is xyz.znix.xftl.systems.Artillery -> maxOf(touchArtilleryBarLevel(system.powerSupplied, system.touchCharge), 0)
            else -> cooldownLevel
        }

        private val rowsUsed: Int get() = cooldownRows * 20 + (if (mannable) 16 else 0)
        private val rowsKeep: Int get() = if (!mannable) 0 else if (isMain) 24 else 16

        /** The height the status rows above the base take, the slack a mannable box always keeps included. */
        val rowsHeight: Int get() = maxOf(rowsUsed, rowsKeep) - 4 + barsSpan

        /** The middle of the drawer's tab: on the panel without that slack, whatever the drawer's own height. */
        val drawerTabY: Int get() = PANEL_BASE - (baseHeight - maxOf(rowsKeep - rowsUsed, 0)) / 2

        /** The stretch of the open panel above its bottom piece, without any button sections. */
        val baseHeight: Int get() = rowsHeight + if (wide) 78 else 62

        /** The heights of the panel's sections above its stretch, the bottom one first. */
        private val sections: List<Int> get() = when (system) {
            is Doors, is Teleporter -> listOf(56, 56)
            is xyz.znix.xftl.systems.Clonebay -> List(minOf(system.queue.size, 3)) { 34 }
            else -> List(extras.size) { 56 }
        }

        private val sectionsShare: Int get() = sections.sumOf { it + 8 }

        /** The tops of the sections, the top one first: the buttons or queue rows on the open panel go here. */
        val buttonTops: List<Int> get() {
            var y = PANEL_BASE - panelStretch
            return sections.map { h ->
                y -= 12 + h
                y
            }.asReversed()
        }

        private val drawerExcess: Int get() = if (drawer.open >= 1) (drawer.h - baseHeight).coerceAtLeast(0) else 0

        /** The stretch of the panel: an open drawer taller than it grows it, buttons going up with it. */
        val panelStretch: Int get() {
            val excess = drawerExcess
            return if (sectionsShare < excess) baseHeight + excess - sectionsShare else baseHeight
        }

        /** The middle of the drawer's panel: centred on the panel, its bottom on the panel's base when it is the taller. */
        val drawerCentreY: Int get() {
            return PANEL_BASE - panelStretch / 2 - minOf(sectionsShare, drawerExcess) / 2
        }

        val panelButtons: List<Button> get() = when (system) {
            is Teleporter -> extras.drop(1)
            is xyz.znix.xftl.systems.Clonebay -> emptyList()
            else -> extras
        }

        /** The top of the box's own touch area. */
        val hitTop: Int get() = barsTop - (if (mannable) 16 else 0) - cooldownRows * 20 + 16

        fun hit(px: Int, py: Int): Boolean {
            val w = if (wide) 90 else 52
            return px > x + 6 && px < x + 6 + w && py > hitTop && py < BOX_Y + 66
        }

        /** How far each slot's power tab has slid out, 0 to 1. */
        val tabSlide = HashMap<Int, Float>()

        fun slotDrawer(i: Int): Drawer {
            while (slotDrawers.size <= i) {
                val index = slotDrawers.size
                slotDrawers += Drawer(false) { slotText(this, index) }
            }
            return slotDrawers[i]
        }
    }

    /**
     * The slide-out information panel of a system box, a weapon or drone slot, or AUTO FIRE: an info drawer
     * ([TouchDrawer]) with its text, in font 12 wrapped at 250.
     */
    private inner class Drawer(mirrored: Boolean, val text: () -> String?) {
        val state = TouchDrawer(mirrored)
        var lines: List<String> = emptyList()
        val isOpen: Boolean get() = state.isOpen
        val open: Int get() = state.open
        val h: Int get() = state.h

        fun refresh() {
            val value = text()
            if (value == null) {
                lines = emptyList()
                return
            }
            lines = drawerFont.font.wrapString(value, TouchDrawer.TEXT_WIDTH)
            state.size(lines.maxOfOrNull { drawerFont.measure(it) } ?: 0, lines.size * drawerFont.lineHeight)
        }

        fun onTab(px: Int, py: Int): Boolean = lines.isNotEmpty() && state.inTab(px, py)

        fun onPanel(px: Int, py: Int): Boolean = lines.isNotEmpty() && state.inBody(px, py)

        fun close(instant: Boolean) = state.close(instant)
    }

    private fun slotText(box: Box, i: Int): String? {
        if (box.system is Weapons) {
            val tip = ship.hardpoints.getOrNull(i)?.weapon?.weaponBarTooltip as? StandardTooltip ?: return null
            // The keyboard and mouse lines at the end do not apply to a finger.
            return tip.getText().substringBeforeLast("\n\n" + game.translator["hotkey"].substringBefore("\\1"))
        }
        val drone = ship.drones?.drones?.getOrNull(i) ?: return null
        val title = drone.type.translateTitle(game)
        val desc = drone.type.desc?.let { game.translator[it] }
        return if (desc == null) title else "$title\n\n$desc"
    }

    /** What weapon slot [i]'s info drawer says (null: no weapon), for the checks. */
    fun weaponDrawerText(i: Int): String? = boxes().firstOrNull { it.system is Weapons }?.let { slotText(it, i) }

    /**
     * The drawers of an open box with their texts and places for this frame, in drawing order: the box's, AUTO FIRE's,
     * then the slots'. A slot's panel stays within the column: it drops below its tab when it would reach past the top.
     */
    private fun drawersOf(box: Box): List<Drawer> {
        val e = if (box.wide) 19 else 11
        val main = box.drawer
        main.refresh()
        main.state.x = if (box.isMain) box.x + e + (if (box.wide) 19 else 0) + 58 else box.x + 6 - e
        main.state.y = box.drawerCentreY
        main.state.tabDy = box.drawerTabY - box.drawerCentreY
        if (!box.wide) return listOf(main)
        val all = arrayListOf(main)
        if (box.system is Weapons && ship.hardpoints.any { it.weapon != null }) {
            val auto = box.autofireDrawer
            auto.refresh()
            auto.state.x = main.state.x
            auto.state.y = autofireY(box) + 24
            auto.state.tabDy = 0
            all += auto
        }
        val count = slotCount(box)
        for (i in 0 until count) {
            if (slotEmpty(box, i)) continue
            val d = box.slotDrawer(i)
            d.refresh()
            val drop = TouchDrawer.slotPanelDrop(d.h, TouchDrawer.slotToTop(i, count))
            d.state.x = main.state.x
            d.state.y = slotY(box, i) + 38 + drop
            d.state.tabDy = -drop
            all += d
        }
        return all
    }

    /** The drawers in the order a finger reaches them: AUTO FIRE's before the box's, the slots' last. */
    private fun drawersForFinger(box: Box): List<Drawer> {
        val all = drawersOf(box)
        val auto = all.firstOrNull { it === box.autofireDrawer } ?: return all
        return listOf(auto) + all.filter { it !== auto }
    }

    private fun allDrawers(box: Box) = listOf(box.drawer, box.autofireDrawer) + box.slotDrawers

    private var boxKey: List<AbstractSystem> = emptyList()
    private var boxCache: List<Box> = emptyList()

    private fun boxes(): List<Box> {
        val all = ship.mainSystems + ship.subSystems
        if (all == boxKey) return boxCache
        boxKey = all
        val made = ArrayList<Box>()
        val weapons = ship.weapons
        val drones = ship.drones
        if (weapons != null) made += Box(weapons, 54, true)
        if (drones != null) made += Box(drones, if (weapons != null) 148 else 54, true)
        var next = (if (weapons != null) 92 else -2) + (if (drones != null) 94 else 0) + 56
        for (s in ship.mainSystems) {
            if (s === weapons || s === drones) continue
            made += Box(s, next, false)
            next += 56
        }
        val subs = ship.subSystems.sortedBy {
            when (it) {
                is Piloting -> 0
                is Sensors -> 1
                is BackupBattery -> 2
                else -> 3
            }
        }
        var x = 830 - 56 * subs.size
        for (s in subs) {
            made += Box(s, x, false)
            x += 56
        }
        boxCache = made
        return made
    }

    /** Tests: the canvas point a finger opens [system]'s box at, or null without a box. */
    fun diagnosticBoxPoint(system: AbstractSystem): ConstPoint? =
        boxes().firstOrNull { it.system === system }?.let { ConstPoint(hudX + sx(it.group) + it.x + 32, BOX_Y + 30 + sy(it.group)) }

    /** Tests (HudLayout checks): the system whose box is open, or null. */
    val diagnosticOpenSystem: AbstractSystem? get() = selected?.system

    /**
     * Tests: the open box's drawers as placed, the box's own first: canvas x and y of the panel's anchor, the tab's
     * middle y, how far out, w, h, 1 when mirrored, the text's lines and line height.
     */
    fun diagnosticDrawers(): List<IntArray> {
        val box = selected ?: return emptyList()
        val ox = hudX + sx(box.group)
        val oy = sy(box.group)
        return drawersOf(box).map { d ->
            val s = d.state
            intArrayOf(s.x + ox, s.y + oy, s.y + s.tabDy + oy, s.open, s.w, s.h, if (s.mirrored) 1 else 0, d.lines.size, drawerFont.lineHeight)
        }
    }

    /** Tests: on the open weapons column, the canvas points of AUTO FIRE's middle and of the gap under it, or null. */
    fun diagnosticAutofirePoints(): IntArray? {
        val box = selected?.takeIf { it.wide && it.system is Weapons } ?: return null
        val ox = hudX + sx(box.group)
        val oy = sy(box.group)
        val ay = autofireY(box)
        return intArrayOf(box.x + 15 + 37 + ox, ay + 23 + oy, box.x + 50 + ox, (ay + 47 + box.hitTop) / 2 + oy)
    }

    /** Tests: the canvas point a finger taps the open column's slot [i] at, or null. */
    fun diagnosticSlotPoint(i: Int): ConstPoint? {
        val box = selected?.takeIf { it.wide } ?: return null
        if (i !in 0 until slotCount(box)) return null
        return ConstPoint(hudX + sx(box.group) + panelX(box) + 34, slotY(box, i) + 38 + sy(box.group))
    }

    /** Tests: the middle of crew box [i] on the canvas, or null past the list. */
    fun diagnosticCrewBoxPoint(i: Int): ConstPoint? {
        if (i !in boxCrew.indices) return null
        val g = HudLayout.Group.CREW
        return ConstPoint(hudX + sx(g) + CREW_X + CREW_W / 2, sy(g) + crewBoxY(i) + CREW_H / 2)
    }

    /** Tests (HudLayout checks): the top row's and the pause button's canvas rectangles (x, y, w, h) as drawn, by name. */
    fun diagnosticButtons(): List<Pair<String, IntArray>> {
        val out = ArrayList<Pair<String, IntArray>>()
        fun add(name: String, b: TouchButton) { out += name to intArrayOf(hudX + b.x + sx(b.group), b.y + sy(b.group), b.w, b.h) }
        add("status:jump", jumpButton)
        add("status:ship", shipButton)
        if (storeHere) add("status:store", storeButton)
        add("options:options", optionsButton)
        add("pause:pause", pauseButton)
        return out
    }

    /** Tests: the canvas x where the top row's buttons (and the pieces Hyperspace and the mods add to it) end as drawn. */
    val diagnosticTopRowEnd: Int
        get() = hudX + sx(HudLayout.Group.STATUS) +
            maxOf(if (storeHere) storeButton.x + storeButton.w else shipButton.x + shipButton.w - 10, topRowEnd.roundToInt())

    /** Tests (HudLayout checks): the main systems' boxes, the canvas point a finger opens each at. */
    fun diagnosticSystemPoints(): List<Pair<AbstractSystem, ConstPoint>> =
        boxes().filter { it.isMain }.mapNotNull { b -> diagnosticBoxPoint(b.system)?.let { b.system to it } }

    /** Tests: the canvas rectangles (x, y, w, h) of the buttons on [system]'s open panel, the top one first; none while closed. */
    fun diagnosticPanelButtons(system: AbstractSystem): List<IntArray> {
        val box = selected?.takeIf { it.system === system } ?: return emptyList()
        val tops = box.buttonTops
        return box.panelButtons.indices.mapNotNull { i -> tops.getOrNull(i)?.let { intArrayOf(hudX + sx(box.group) + box.x + 4, it + sy(box.group), 56, 56) } }
    }

    private var selected: Box? = null
    private var boxDragging = false
    private var startPower = 0
    private var startX = 0
    private var startY = 0
    private val flick = TouchPowerDrag.Flick()
    private var pressedExtra: Button? = null
    private var drawerOwner: Drawer? = null

    private val doorMode: Boolean get() = selected?.system is Doors

    private fun closeBox() {
        selected?.let { box ->
            allDrawers(box).forEach { it.close(instant = true) }
            box.drawerWasOpen = false
            box.autofireWasOpen = false
            box.tabSlide.clear()
        }
        drawerOwner = null
        selected = null
        keepOpen = false
        strayFinger = false
        boxDragging = false
        pressedExtra = null
        slotFinger = false
        draggedSlot = -1
        autofirePressed = false
        autofireBandFinger = false
    }

    private fun cancelSystemSelection() = closeBox()

    private fun setPower(system: MainSystem, target: Int) {
        val goal = target.coerceIn(0, system.energyLevels)
        val moved = TouchHaptics.stepTowards({ system.powerSelected }, goal) { up -> ui.touchChangePower(system, up) }
        TouchHaptics.play(TouchHaptics.POWER, moved)
    }

    private fun extraAt(box: Box, px: Int, py: Int): Button? {
        val tops = box.buttonTops
        for ((i, b) in box.panelButtons.withIndex()) {
            val top = tops.getOrNull(i) ?: continue
            val bx = box.x + 4
            if (px > bx && px < bx + 56 && py > top && py < top + 56) return b
        }
        return null
    }

    private fun fire(b: Button) {
        // The aim button of a targetable artillery answers at the desktop box's place, which the panel does not use.
        if (b is xyz.znix.xftl.hs.systems.HsArtilleryButton) {
            b.arm()
            return
        }
        // A press the enemy's super shield refuses: the touch game's warning runs its own time.
        val warning = (b as? TouchShieldWarning)?.superShieldWarning
        val running = warning?.isRunning == true
        b.mouseDown(Input.MOUSE_LEFT_BUTTON, b.pos.x, b.pos.y)
        if (warning != null && !running && warning.isRunning) warning.startFor(TouchShieldWarning.TIME)
    }

    /**
     * True while the system bar holds the finger. The touch goes on to [systemTouchLocal] in block coordinates: the
     * open box's group, else the group of the box under the finger.
     */
    private fun systemTouch(action: Int, x: Int, y: Int, time: Long): Boolean {
        val open = selected
        if (open != null) return systemTouchLocal(action, x - sx(open.group), y - sy(open.group), time)
        for (b in boxes()) {
            val lx = x - sx(b.group)
            val ly = y - sy(b.group)
            if (b.hit(lx, ly)) return systemTouchLocal(action, lx, ly, time)
        }
        return false
    }

    private fun systemTouchLocal(action: Int, x: Int, y: Int, time: Long): Boolean {
        val open = selected
        if (open != null) {
            drawerOwner?.let { if (drawerTouch(open, it, action, x)) return true }
            if (action == TouchRouter.DOWN && drawersForFinger(open).any { drawerDown(open, it, x, y) }) return true
            if (action == TouchRouter.DOWN) pressedExtra = extraAt(open, x, y)
            pressedExtra?.let { pressed ->
                if (action == TouchRouter.UP) {
                    if (extraAt(open, x, y) === pressed) fire(pressed)
                    pressedExtra = null
                }
                if (action == TouchRouter.CANCEL) pressedExtra = null
                return true
            }
            if (open.wide && armamentTouch(open, action, x, y)) return true
            return boxTouch(open, action, x, y, time)
        }
        if (action != TouchRouter.DOWN && action != TouchRouter.MOVE) return false
        for (b in boxes()) if (b.hit(x, y)) {
            selected = b
            boxDragging = false
            startX = x
            startY = y
            flick.start(y, time)
            return true
        }
        return false
    }

    private fun boxTouch(box: Box, action: Int, x: Int, y: Int, time: Long): Boolean {
        // A finger that came down away from a box kept open is not the box's.
        if (action == TouchRouter.DOWN) strayFinger = false
        else if (strayFinger) {
            if (action == TouchRouter.UP || action == TouchRouter.CANCEL) strayFinger = false
            return false
        }
        when (action) {
            TouchRouter.DOWN -> {
                startX = x
                startY = y
                if (box.hit(x, y)) {
                    boxDragging = true
                    startPower = (box.system as? MainSystem)?.powerSelected ?: 0
                    flick.start(y, time)
                    return true
                }
                // A finger on the panel around the buttons does nothing; it does not close the box.
                val panelTop = box.buttonTops.firstOrNull()
                if (panelTop != null && x > box.x + 6 && x < box.x + 58 && y > panelTop && y < BOX_Y + 66) return true
                // A box the tutorial keeps open stays open; the finger goes on to what is under it.
                if (keepOpen) strayFinger = true else closeBox()
                return false
            }
            TouchRouter.MOVE -> {
                val dx = x - startX
                val dy = y - startY
                drawersOf(box)
                // Sideways past the tab the drag is the drawer's; an open drawer lets it go by.
                val pastTab = if (box.isMain) x > box.drawer.state.x else x < box.drawer.state.x
                if (box.drawer.lines.isNotEmpty() && pastTab && abs(dx) > abs(dy)) {
                    boxDragging = false
                    beginDrawerDrag(box.drawer, x, startX)
                    return true
                }
                val system = box.system as? MainSystem ?: return true
                if (!boxDragging) {
                    if (abs(dy) < 18) return true
                    boxDragging = true
                    startPower = system.powerSelected
                    flick.start(y, time)
                }
                flick.move(y, time)
                // A level per bar step, with a dead band at each step's ends so a finger on the line does not flicker.
                TouchPowerDrag.level(startPower, dy, box.barStep)?.let { setPower(system, it) }
                return true
            }
            TouchRouter.UP -> {
                // A tap leaves the box open, a drag or the tap that follows closes it.
                if (boxDragging) {
                    val system = box.system as? MainSystem
                    if (system != null) flick.target(system.energyLevels)?.let { setPower(system, it) }
                    if (keepOpen) boxDragging = false else closeBox()
                }
                return true
            }
            else -> {
                closeBox()
                return false
            }
        }
    }

    /** Where the finger driving [drawerOwner] came down (for a drag handed over, where it came down on the box or slot). */
    private var drawerStartX = 0

    /** A drag from the box or slot carries on as the drawer's from [x], where it crossed over. */
    private fun beginDrawerDrag(d: Drawer, x: Int, startX: Int) {
        if (!d.state.beginDrag(x, startX)) return
        drawerOwner = d
        drawerStartX = startX
    }

    /** A finger coming down on a drawer: a tap on the closed tab opens it, otherwise on the tab or panel it slides it. */
    private fun drawerDown(box: Box, d: Drawer, x: Int, y: Int): Boolean {
        if (d.lines.isEmpty()) return false
        val wasOpen = d.isOpen
        if (!d.state.down(x, y)) return false
        drawerOwner = d
        drawerStartX = x
        slotDrawerOpened(box, d, wasOpen)
        return true
    }

    private fun drawerTouch(box: Box, d: Drawer, action: Int, x: Int): Boolean {
        // A new finger: the one that held the drawer is gone.
        if (action == TouchRouter.DOWN) {
            drawerOwner = null
            return false
        }
        val wasOpen = d.isOpen
        when (action) {
            TouchRouter.MOVE -> d.state.move(x, drawerStartX)
            TouchRouter.UP -> {
                d.state.up()
                drawerOwner = null
            }
            else -> drawerOwner = null
        }
        slotDrawerOpened(box, d, wasOpen)
        return true
    }

    /** A slot's drawer that a finger opened shuts the box's, AUTO FIRE's and the other slots' (sliding in). */
    private fun slotDrawerOpened(box: Box, d: Drawer, wasOpen: Boolean) {
        if (wasOpen || !d.isOpen || d !in box.slotDrawers) return
        box.drawer.close(instant = false)
        box.autofireDrawer.close(instant = false)
        for (other in box.slotDrawers) if (other !== d) other.close(instant = false)
    }

    private fun advanceDrawers(dt: Float) {
        val box = selected ?: return
        if (box.wide) {
            for (i in 0 until slotCount(box)) {
                val goal = if (slotPowered(box, i)) 1f else 0f
                val now = box.tabSlide[i] ?: 0f
                box.tabSlide[i] = if (now < goal) minOf(goal, now + dt / TAB_SLIDE_TIME) else maxOf(goal, now - dt / TAB_SLIDE_TIME)
            }
        }
        drawersOf(box)
        for (d in allDrawers(box)) d.state.update(dt)
        // The box's drawer and AUTO FIRE's: the one that opens shuts the other; either open shuts the slots'.
        val main = box.drawer
        val auto = box.autofireDrawer
        if (box.system is Weapons) {
            if (!box.drawerWasOpen && main.isOpen) auto.close(instant = false)
            else if (!box.autofireWasOpen && auto.isOpen) main.close(instant = false)
            box.drawerWasOpen = main.isOpen
            box.autofireWasOpen = auto.isOpen
        }
        if (main.isOpen || auto.isOpen) for (d in box.slotDrawers) d.close(instant = false)
    }

    /** The open box's drawers: every tab, then every open panel over the tabs. */
    private fun drawDrawers(g: Graphics, drawers: List<Drawer>) {
        val tab = img("ipad/tooltips_tab.png")
        for (d in drawers) {
            if (d.lines.isEmpty()) continue
            val s = d.state
            val top = (s.y + s.tabDy - tab.height / 2).f
            if (s.mirrored) tab.draw(s.x.f, top, (s.x - tab.width).f, top + tab.height, 0f, 0f, tab.width.f, tab.height.f)
            else tab.draw(s.x.f, top)
        }
        val border = img("ipad/tooltips_border.png")
        for (d in drawers) {
            val s = d.state
            if (d.lines.isEmpty() || s.open <= 0) continue
            val left = if (s.mirrored) s.x - s.open else s.x + s.open - s.w
            val top = s.y - s.h / 2
            val clipX = if (s.mirrored) s.x - s.open - 6 else s.x
            Utils.drawStenciled(Utils.StencilMode.MASKING, { g.colour = Colour.white; g.fillRect(clipX.f, (top - 6).f, (s.open + 6).f, (s.h + 12).f) }) {
                for (p in TouchDrawer.borderPieces(s.mirrored, s.w + 6, s.h + 12, border.width, border.height)) {
                    val px = left + p[0]
                    val py = top - 6 + p[1]
                    border.draw(px, py, px + p[2], py + p[3], p[4], p[5], p[6], p[7])
                }
                val tx = (left + TouchDrawer.textX(s.mirrored)).f
                for ((i, line) in d.lines.withIndex()) {
                    drawerFont.print(tx, (top + TouchDrawer.TEXT_TOP + i * drawerFont.lineHeight).f, line, Colour.white)
                }
            }
        }
    }

    private fun drawWires(main: Boolean) {
        if (main) drawMainWires() else drawSubWires()
    }

    private fun drawMainWires() {
        val mains = boxes().filter { it.isMain }
        for ((i, b) in mains.withIndex()) {
            when {
                i == 0 -> img("ipad/wireUI/wire_left.png").draw(b.x - 32f, BOX_Y + 47f)
                i == mains.lastIndex -> img("ipad/wireUI/wire_right.png").draw(b.x - 24f, BOX_Y + 49f)
                mains[i - 1].wide -> img("ipad/wireUI/wire_94.png").draw(b.x - 62f, BOX_Y + 49f)
                else -> img("ipad/wireUI/wire_56.png").draw(b.x - 24f, BOX_Y + 49f)
            }
        }
    }

    private fun drawSubWires() {
        val subs = boxes().filter { !it.isMain }
        // The subsystems' wires run the other way, so their pictures are mirrored.
        fun mirrored(name: String, x: Float) {
            val wire = img("ipad/wireUI/$name.png")
            wire.draw(x + wire.width, BOX_Y + 49f, x, BOX_Y + 49f + wire.height, 0f, 0f, wire.width.f, wire.height.f)
        }
        for ((i, b) in subs.withIndex()) {
            when (i) {
                0 -> mirrored(if (subs.size == 1) "wire_left2" else "wire_right", b.x + 26f)
                subs.lastIndex -> mirrored("wire_left2", b.x + 32f)
                else -> mirrored("wire_56", b.x + 32f)
            }
        }
    }

    private fun iconColour(s: AbstractSystem): Colour = when (s.iconColourName) {
        "red" -> ICON_RED
        "orange" -> ICON_ORANGE
        "grey" -> ICON_GREY
        else -> ICON_GREEN
    }

    private fun drawBox(g: Graphics, box: Box) {
        val system = box.system
        val isOpen = box === selected
        if (isOpen) drawPanel(g, box)
        // A weapon or drone box moves right and up while open, under its column.
        val raised = box.raised
        val shift = if (raised) 19 else 0
        val cx = box.x + 2 + shift
        val iconY = BOX_Y + 2f - (if (raised) 8 else 0)
        val rows = box.rows
        if (rows > 0) {
            g.pushTransform()
            g.translate(box.x + 17f + shift, BOX_Y + 8f - (if (raised) 16 else 0))
            g.scale(30f / 16f, box.barScale)
            system.touchDrawBars(g)
            g.popTransform()
        }
        if (system.room != null) {
            val bottom = BOX_Y + 8 - (if (raised) 16 else 0)
            diagnosticStatusMarks[system] = system.touchDrawStatus(g, game, box.x + shift, box.barsTop, bottom, box.statusLift)
        } else diagnosticStatusMarks.remove(system)
        drawCooldownBar(box, shift)
        if (system is xyz.znix.xftl.systems.Clonebay) {
            if (isOpen) box.buttonTops.lastOrNull()?.let { system.touchDrawLargeQueue(game, g, box.x + 32, it + 17) }
            else system.touchDrawQueue(game, g, box.x + 6, BOX_Y - 16 * rows.coerceIn(1, 3) + 3, box.x, box.barsTop)
        }
        if (system.isIonised) {
            val levels = minOf(9, Math.ceil((system.ionTimer / AbstractSystem.TIME_PER_ION).toDouble()).toInt()).coerceAtLeast(1)
            val type = if (system is MainSystem) "ring" else "octa"
            img("ipad/icons/locking/s_${type}_${levels}_base.png").draw(cx.f, iconY)
            // The iPad's box draws the lock's timer ring over the number as the desktop's does, from its own picture.
            AbstractSystem.drawLockRing(g, img("ipad/icons/locking/s_${type}_timer.png"), cx.f, iconY, system.ionTimer)
        } else {
            val large = game.getImgIfExists("img/ipad/icons/s_${system.codename}_large.png")
            if (raised) {
                // The open box shows the filled picture, twice its size.
                val icon = game.getImg("img/icons/s_${system.codename}_${system.iconColourName}2.png")
                icon.draw(box.x + 19f - 32f, BOX_Y - 40f, box.x + 19f - 32f + 128f, BOX_Y - 40f + 128f, 0f, 0f, 64f, 64f)
            } else if (large != null) large.draw(cx.f, iconY, iconColour(system))
            else game.getImg("img/icons/s_${system.codename}_${system.iconColourName}1.png").draw(cx.f, BOX_Y + 2f, cx + 60f, BOX_Y + 62f, 0f, 0f, 64f, 64f)
        }
        drawShieldWarning(g, box)
        if (isOpen) drawPanelButtons(g, box)
    }

    /** The box's super shield warning while it runs, open or not, under its buttons. */
    private fun drawShieldWarning(g: Graphics, box: Box) {
        val warning = box.panelButtons.firstNotNullOfOrNull { (it as? TouchShieldWarning)?.superShieldWarning } ?: return
        val top = box.buttonTops.firstOrNull() ?: return
        // Drawn every frame (it draws nothing while stopped), so its start is noticed for the haptic.
        warning.placeNative(box.x + 4 + TouchShieldWarning.dx(box.system), top + TouchShieldWarning.DY)
        warning.draw(g)
    }

    /**
     * Tests: where [system]'s box draws its super shield warning (canvas x of its middle, canvas y of its top) and the ms
     * it has left, or null when none runs.
     */
    fun diagnosticShieldWarning(system: AbstractSystem): IntArray? {
        val box = boxes().firstOrNull { it.system === system } ?: return null
        val warning = box.panelButtons.firstNotNullOfOrNull { (it as? TouchShieldWarning)?.superShieldWarning } ?: return null
        if (!warning.isRunning) return null
        val top = box.buttonTops.firstOrNull() ?: return null
        return intArrayOf(hudX + sx(box.group) + box.x + 4 + TouchShieldWarning.dx(box.system), top + TouchShieldWarning.DY + sy(box.group),
            ((warning.stopNanos - System.nanoTime()) / 1_000_000L).toInt())
    }

    /** Tests: the open box's top panel button's canvas middle, or null. */
    fun diagnosticPanelButtonPoint(): ConstPoint? {
        val box = selected ?: return null
        val top = box.buttonTops.firstOrNull() ?: return null
        return ConstPoint(hudX + sx(box.group) + box.x + 4 + 28, top + 28 + sy(box.group))
    }

    /** Tests: the status marks the last frame drew over each system's bars ([AbstractSystem.touchDrawStatus]). */
    internal val diagnosticStatusMarks = java.util.IdentityHashMap<AbstractSystem, List<Pair<String, xyz.znix.xftl.math.IPoint>>>()

    /** How far the system's timer has run, 0 to 1, for a system that has one. */
    private fun cooldownFraction(box: Box): Float = when (val s = box.system) {
        is xyz.znix.xftl.systems.Clonebay -> (s.hsTimeToClone / s.cloneDuration).coerceIn(0f, 1f)
        is xyz.znix.xftl.systems.Artillery -> s.touchCharge
        // Hyperspace's TemporalBox is a CooldownSystemBox: the dilation's time left at the effective power.
        is xyz.znix.xftl.hs.systems.Temporal -> s.chargeLeft
        else -> {
            val b = box.extras.firstOrNull { it is SystemPowerButton } as? SystemPowerButton
            val left = b?.timeRemaining
            if (b == null || left == null || b.duration <= 0f) 0f else (left / b.duration).coerceIn(0f, 1f)
        }
    }

    /** The cooldown mask's colour: the system's icon colour; an artillery's white, purple while a hacking pulse runs. */
    private fun cooldownColour(box: Box): Colour = when (val s = box.system) {
        is xyz.znix.xftl.systems.Artillery -> if (s.barHacked) xyz.znix.xftl.hs.systems.HsArtillery.hackColour else Colour.white
        else -> iconColour(s)
    }

    /** Tests: what the last frame drew as each system's cooldown bar (level, mask's first row, colour; level 0: none). */
    internal val diagnosticCooldownBars = java.util.IdentityHashMap<AbstractSystem, Triple<Int, Int, Colour>>()

    private fun drawCooldownBar(box: Box, shift: Int) {
        val n = box.cooldownLevel
        diagnosticCooldownBars.remove(box.system)
        if (n <= 0) return
        val frame = img("ipad/systemUI/bar_${n}_box.png")
        val mask = img("ipad/systemUI/bar_${n}_mask.png")
        val x = box.x + 43f + shift
        val y = BOX_Y + 15f - frame.height
        frame.draw(x, y)
        // The iPad's cooldown box: five segments a level, the mask drawn from row 20n + 10 - 4k to its bottom (k the
        // whole segments of the fraction), both pictures sharing the box's bottom edge, so each segment shows whole.
        val top = touchCooldownMaskTop(n, cooldownFraction(box), mask.height)
        val colour = cooldownColour(box)
        diagnosticCooldownBars[box.system] = Triple(n, top, colour)
        if (top in 0 until mask.height)
            mask.draw(x, y + top, x + mask.width, y + mask.height, 0f, top.f, mask.width.f, mask.height.f, 1f, colour)
    }

    private fun drawPanel(g: Graphics, box: Box) {
        val prefix = if (box.wide) "ipad/systemUI/sysbox" else "ipad/systemUI/sysbox2"
        val e = if (box.wide) 19 else 11
        val px = box.x - e + (if (box.wide) 19 else 0)
        val bottom = img("${prefix}_bottom.png")
        val line = img("${prefix}_1px.png")
        val cap = img("${prefix}_top.png")
        val separator = img("${prefix}_separator.png")
        bottom.draw(px.f, PANEL_BASE.f)
        fun stretch(from: Int, to: Int) = line.draw(px.f, from.f, px + line.width.f, to.f, 0f, 0f, line.width.f, 1f)
        var y = PANEL_BASE - box.panelStretch
        stretch(y, PANEL_BASE)
        for (top in box.buttonTops.asReversed()) {
            separator.draw(px.f, y - 12f)
            stretch(top, y - 12)
            y = top
        }
        cap.draw(px.f, (y - cap.height).f)
    }

    private fun drawPanelButtons(g: Graphics, box: Box) {
        val tops = box.buttonTops
        for ((i, b) in box.panelButtons.withIndex()) {
            val top = tops.getOrNull(i) ?: continue
            if (b is xyz.znix.xftl.hs.systems.Temporal.TouchButton) {
                b.drawAt(g, box.x + 4, top, b === pressedExtra)
                continue
            }
            val name = when (box.system) {
                is Doors -> if (i == 0) "button_door_top" else "button_door_bottom"
                is Teleporter -> if (i == 0) "button_tele_up" else "button_tele_down"
                // The hacking box: the launch button until the probe is out, then the plain pulse button.
                is Hacking -> if (box.system.droneLaunched) "button_default" else "button_hacklaunch"
                else -> "button_default"
            }
            val state = when {
                b.disabled -> "off"
                b === pressedExtra -> "select2"
                else -> "on"
            }
            img("ipad/systemUI/${name}_$state.png").draw(box.x + 4f, top.f)
            // No drone parts to launch a probe with: the drones warning over the launch button.
            if (box.system is Hacking && !box.system.droneLaunched && ship.dronesCount < 1)
                img("ipad/warnings/warning_icon_drones.png").draw(box.x + 4f + 3f, top + 3f)
        }
    }

    // ---- weapons and drones: the column of the open panel ---------------------------------------------------------
    private var slotFinger = false
    private var pressedSlot = -1
    private var pressedPower = -1
    private var draggedSlot = -1
    /** The finger left the column's 69 px: it reorders nothing more, though a tap can still end on its slot. */
    private var reorderOff = false
    /** The pressed slot's box was under the finger at its last move. */
    private var slotInside = false
    private var dragAnchorY = 0
    private var slotDragY = 0
    private var autofirePressed = false
    /** A finger that came down between AUTO FIRE's top and the weapons box's own area: it keeps the box open. */
    private var autofireBandFinger = false

    private fun slotCount(box: Box) = if (box.system is Weapons) ship.weaponSlots ?: 0 else ship.droneSlots ?: 0
    private fun panelX(box: Box) = box.x + 17
    private fun panelY(box: Box) = BOX_Y - 28 - box.rowsHeight
    private fun slotY(box: Box, i: Int) = panelY(box) - (if (box.system is Weapons) 145 else 88) - 88 * i
    private fun autofireY(box: Box) = panelY(box) - 59

    private fun slotEmpty(box: Box, i: Int): Boolean =
        if (box.system is Weapons) ship.hardpoints.getOrNull(i)?.weapon == null else ship.drones?.drones?.getOrNull(i) == null

    private fun slotPowered(box: Box, i: Int): Boolean =
        if (box.system is Weapons) ship.hardpoints.getOrNull(i)?.weapon?.isPowered == true
        else ship.drones?.drones?.getOrNull(i)?.instance?.isPowered == true

    private fun armamentTouch(box: Box, action: Int, x: Int, y: Int): Boolean {
        val lx = panelX(box)
        if (box.system is Weapons) {
            val ay = autofireY(box)
            val inAuto = x > box.x + 15 && x < box.x + 15 + 74 && y > ay && y < ay + 47
            val inBand = x > box.x + 6 && x < box.x + 96 && y > ay && y < box.hitTop
            if (action == TouchRouter.DOWN && (inAuto || inBand)) {
                if (inAuto) autofirePressed = true else autofireBandFinger = true
                startX = x
                startY = y
                return true
            }
            if (autofirePressed || autofireBandFinger) {
                // Right of AUTO FIRE's drawer, within 30 px of its middle, more across than up or down since the finger
                // came down: the drag is that drawer's.
                val auto = box.autofireDrawer
                if (action == TouchRouter.MOVE && auto.lines.isNotEmpty() && x > auto.state.x && abs(y - auto.state.y) < 30 &&
                    abs(y - startY) < abs(x - startX)) {
                    autofirePressed = false
                    autofireBandFinger = false
                    beginDrawerDrag(auto, x, startX)
                    return true
                }
                if (action == TouchRouter.UP && inAuto && autofirePressed) ui.toggleAutofire()
                if (action == TouchRouter.UP || action == TouchRouter.CANCEL) {
                    autofirePressed = false
                    autofireBandFinger = false
                }
                return true
            }
        }
        fun slotAt(px: Int, py: Int): Int {
            for (i in 0 until slotCount(box)) {
                val sy = slotY(box, i)
                if (px > lx && px < lx + 68 && py > sy && py < sy + 76) return i
            }
            return -1
        }
        fun powerAt(px: Int, py: Int): Int {
            for (i in 0 until slotCount(box)) {
                if (!slotPowered(box, i)) continue
                val sy = slotY(box, i)
                if (px > lx - 78 && px < lx + 3 && py > sy - 2 && py < sy + 79) return i
            }
            return -1
        }
        when (action) {
            TouchRouter.DOWN -> {
                pressedPower = powerAt(x, y)
                if (pressedPower >= 0) return true
                pressedSlot = slotAt(x, y)
                if (pressedSlot >= 0 && slotEmpty(box, pressedSlot)) pressedSlot = -1
                if (pressedSlot >= 0) {
                    draggedSlot = -1
                    reorderOff = false
                    slotInside = true
                    dragAnchorY = y
                    slotDragY = y
                    startX = x
                    startY = y
                    return true
                }
                return false
            }
            TouchRouter.MOVE -> {
                if (pressedPower >= 0) return true
                if (pressedSlot < 0) return false
                slotDragY = y
                if (draggedSlot < 0) {
                    // Within the column's 69 px a move of over 20 px up or down reorders; out of it, never again.
                    if (x - lx !in 0 until 69) reorderOff = true
                    else if (!reorderOff && abs(y - startY) > 20) draggedSlot = pressedSlot
                }
                if (draggedSlot < 0) {
                    // Out of the slot's box to the right, more across than up or down: the drag is the slot's drawer's.
                    val inside = slotAt(x, y) == pressedSlot
                    if (slotInside && !inside && x > startX && abs(y - startY) < x - startX) {
                        val d = box.slotDrawer(pressedSlot)
                        d.refresh()
                        if (d.lines.isNotEmpty()) {
                            beginDrawerDrag(d, x, startX)
                            pressedSlot = -1
                            return true
                        }
                    }
                    slotInside = inside
                }
                if (draggedSlot >= 0) {
                    // Only a filled slot takes the dragged one's place.
                    val over = slotAt(x, y)
                    if (over >= 0 && over != draggedSlot && !slotEmpty(box, over)) {
                        val moved = when (val s = box.system) {
                            is Weapons -> s.swapSlots(draggedSlot, over)
                            is Drones -> s.swapSlots(draggedSlot, over)
                            else -> false
                        }
                        if (moved) {
                            dragAnchorY += slotY(box, over) - slotY(box, draggedSlot)
                            draggedSlot = over
                        }
                    }
                }
                return true
            }
            TouchRouter.UP -> {
                if (pressedPower >= 0) {
                    if (powerAt(x, y) == pressedPower) ui.touchSlotPower(box.system, pressedPower, false)
                    pressedPower = -1
                    return true
                }
                val slot = pressedSlot
                val wasDrag = draggedSlot >= 0
                pressedSlot = -1
                draggedSlot = -1
                if (slot < 0) return false
                if (!wasDrag && slotAt(x, y) == slot) slotTapped(box, slot)
                return true
            }
            else -> {
                pressedSlot = -1
                pressedPower = -1
                draggedSlot = -1
                return false
            }
        }
    }

    // A weapon refused for want of missiles, or a drone for want of drone parts, shows an icon on its slot for 2 s
    // while the column stays open and no slot is dragged, in place of the control's text message.
    private var refusedSystem: AbstractSystem? = null
    private var refusedSlot = -1
    private var refusedTime = 0f

    private fun slotTapped(box: Box, slot: Int) {
        val weapons = box.system is Weapons
        val refused = ui.touchRefusedStamp(weapons)
        val text = ui.touchControlTextStamp(weapons)
        ui.touchSlotClick(box.system, slot)
        if (ui.touchRefusedStamp(weapons) != refused) {
            refusedSystem = box.system
            refusedSlot = slot
            refusedTime = REFUSED_ICON_TIME
            ui.touchStopControlText(weapons)
        } else if (ui.touchControlTextStamp(weapons) != text && refusedSystem === box.system) {
            refusedTime = 0f
        }
    }

    private fun updateRefusedIcon(dt: Float) {
        refusedTime = (refusedTime - dt).coerceAtLeast(0f)
        if (selected?.system !== refusedSystem || draggedSlot >= 0) refusedTime = 0f
    }

    /** The weapon and drone controls' messages, and a refused slot's icon, over the open column. */
    private fun drawArmamentWarnings(g: Graphics) {
        val all = boxes()
        val weapons = all.firstOrNull { it.system is Weapons }
        val drones = all.firstOrNull { it.system is Drones }
        shifted(g, HudLayout.Group.SYSTEMS) {
            val open = selected
            if (refusedTime > 0f && open != null && open.system === refusedSystem && refusedSlot in 0 until slotCount(open)) {
                val icon = if (open.system is Weapons) "ipad/warnings/warning_icon_missile.png" else "ipad/warnings/warning_icon_drones.png"
                img(icon).draw(panelX(open) + 9f, slotY(open, refusedSlot) + 14f)
            }
            ui.touchDrawArmamentWarnings(g, weapons?.let { ConstPoint(panelX(it), panelY(it)) },
                drones?.let { ConstPoint(panelX(it), panelY(it)) })
        }
    }

    /** Where a refused slot's icon is drawn on the canvas' HUD block, or null when none shows (checks). */
    internal val diagnosticRefusedIcon: IntArray? get() {
        val open = selected ?: return null
        if (refusedTime <= 0f || open.system !== refusedSystem) return null
        return intArrayOf(hudX + panelX(open) + 9 + sx(HudLayout.Group.SYSTEMS), slotY(open, refusedSlot) + 14 + sy(HudLayout.Group.SYSTEMS))
    }

    private fun drawArmamentClosed(g: Graphics, box: Box) {
        val n = slotCount(box)
        if (n <= 0) return
        val x = panelX(box) + 30f
        img("systemUI/weapbox_box_bottom.png").draw(x, 659f)
        for (i in 1 until n - 1) img("systemUI/weapbox_box_mid.png").draw(x, 659f - 35 * i)
        if (n > 1) img("systemUI/weapbox_box_top.png").draw(x, 659f - 35 * (n - 2) - 42)
        val isWeapon = box.system is Weapons
        val ix = panelX(box) + 43f
        for (i in 0 until n) {
            val iy = 665f - 35 * i
            if (slotEmpty(box, i)) {
                img("systemUI/weapbox_inner_droneoff.png").draw(ix, iy, EMPTY_SLOT_ALPHA)
                continue
            }
            val colour = slotColour(box, i)
            img("systemUI/weapbox_inner_dronebox.png").draw(ix, iy, colour)
            slotIcon(box, i)?.draw(ix, iy)
            val weapon = if (isWeapon) ship.hardpoints.getOrNull(i)?.weapon else null
            if (weapon != null) {
                val icon = chargeIcon(i, weapon, colour)
                g.colour = SLOT_BLACK
                g.fillRect(ix + icon.left.f, iy + icon.top.f, icon.width.f, icon.height.f)
                g.colour = icon.barColour
                g.fillRect(ix + icon.barLeft.f, iy + icon.barBottom.f - icon.bar, icon.barWidth.f, icon.bar.f)
            }
        }
    }

    private fun slotColour(box: Box, i: Int): Colour {
        val isWeapon = box.system is Weapons
        val weapon = if (isWeapon) ship.hardpoints.getOrNull(i)?.weapon else null
        val drone = if (!isWeapon) ship.drones?.drones?.getOrNull(i) else null
        return when {
            slotEmpty(box, i) -> SLOT_LIGHT
            box.system.isHackActive -> Constants.SYSTEM_HACKED
            !slotPowered(box, i) -> Constants.WEAPONS_ITEM_DESELECTED
            isWeapon && ui.touchArmedSlot == i && ui.isAimingAutofire() -> Constants.WEAPONS_ITEM_AUTOFIRE
            isWeapon && ui.touchArmedSlot == i -> Constants.WEAPONS_ITEM_TARGETING
            weapon?.isCharged == true || drone != null -> Constants.WEAPONS_ITEM_CHARGED
            else -> SLOT_LIGHT
        }
    }

    private fun slotIcon(box: Box, i: Int): Image? {
        if (box.system is Weapons) {
            val w = ship.hardpoints.getOrNull(i)?.weapon ?: return null
            val name = when {
                w is BeamBlueprint.BeamInstance -> "beam"
                w is xyz.znix.xftl.weapons.BombBlueprint.BombInstance -> "bomb"
                w is xyz.znix.xftl.weapons.MissileBlueprint.MissileInstance -> "missile"
                w is xyz.znix.xftl.weapons.FlakBlueprint.FlakInstance -> "flak"
                else -> "laser"
            }
            return img("systemUI/weapbox_icon_W_$name.png")
        }
        val d = ship.drones?.drones?.getOrNull(i) ?: return null
        val name = when {
            d.type.typeName.contains("BOARDER") -> "boarder"
            d.type.typeName.contains("REPAIR") -> "repair"
            d.type.typeName.contains("DEFENSE") -> "defense"
            d.type.typeName.contains("SHIELD") -> "shield"
            else -> "combat"
        }
        return img("systemUI/weapbox_icon_D_$name.png")
    }

    private fun drawSlot(g: Graphics, box: Box, i: Int, offsetY: Int) {
        val x = panelX(box)
        val y = slotY(box, i) + offsetY
        val empty = slotEmpty(box, i)
        val isWeapon = box.system is Weapons
        val weapon = if (isWeapon) ship.hardpoints.getOrNull(i)?.weapon else null
        val drone = if (!isWeapon) ship.drones?.drones?.getOrNull(i) else null
        val armed = isWeapon && ui.touchArmedSlot == i
        val powered = slotPowered(box, i)
        val colour = slotColour(box, i)
        if (armed || i == pressedSlot) {
            val glow = img(if (isWeapon) "ipad/systemUI/weaponbox_glow.png" else "ipad/systemUI/dronebox_glow.png")
            glow.draw(x - 14f, y - 16f)
            glow.draw(x - 14f, y - 16f)
        }
        g.colour = SLOT_BLACK
        g.fillRect(x.f, y.f, 68f, 76f)
        if (armed || box.system.isHackActive) {
            g.colour = colour
            g.drawRect(x + 1f, y + 1f, 65f, 73f)
        }
        if (empty) return

        // The power tab to the left: the octagon turns the slot off.
        val slide = box.tabSlide[i] ?: 0f
        if (slide > 0f) {
            // The tab comes out from behind the slot.
            val hidden = 64 - (slide * 64).toInt()
            val state = if (i == pressedPower) "select2" else "on"
            Utils.drawStenciled(Utils.StencilMode.MASKING, { g.colour = Colour.white; g.fillRect(x - 75f, y + 1f, 64f, 75f) }) {
                img("ipad/systemUI/tabs_drones_leftbox.png").draw(x - 75f + hidden, y + 1f)
                img("ipad/systemUI/button_weaponpower_$state.png").draw(x - 62f + hidden, y + 14f)
            }
        }

        // The top half is the slot's state colour, with the weapon's picture on it.
        g.colour = colour
        g.fillRect(x + 1f, y + 1f, 66f, 38f)
        slotIcon(box, i)?.let { icon ->
            icon.draw(x + 18f, y - 7f, x + 18f + icon.width * 2, y - 7f + icon.height * 2, 0f, 0f, icon.width.f, icon.height.f)
        }

        val cellsX = if (isWeapon) x + 14 else x + 6
        if (weapon != null) {
            val column = chargeColumn(i, weapon, colour)
            g.colour = SLOT_BLACK
            g.fillRect(x + 4f, y + column.top.f, 6f, column.height.f)
            g.colour = column.barColour
            g.fillRect(x + 5f, y + 36f - column.bar, 4f, column.bar.f)
        }
        val required = weapon?.type?.power ?: drone?.type?.power ?: 0
        g.colour = SLOT_BLACK
        g.fillRect(cellsX - 2f, y + 3f, 20f, 34f)
        for (bar in 0 until required) {
            val by = y + 28 - bar * 8
            g.colour = if (powered) colour else Constants.WEAPONS_ITEM_ENERGY_UNPOWERED
            if (powered) g.fillRect(cellsX.f, by.f, 16f, 7f) else g.drawRect(cellsX.f, by.f, 15f, 6f)
        }
        val name = weapon?.type?.translateShort(game) ?: drone?.type?.translateShort(game) ?: ""
        var lineY = y + 54f
        for (line in slotFont.wrapString(name, 60).take(2)) {
            slotFont.drawString(x + 5f, lineY, line, colour)
            lineY += 14f
        }
        // Hyperspace <showNumericalWeaponCooldown> (on under More Info): the cooldown above the slot.
        if (weapon != null && xyz.znix.xftl.hs.weapons.HsCooldownNumbers.enabled()) {
            val weapons = ship.weapons!!
            xyz.znix.xftl.hs.weapons.HsCooldownNumbers.drawTouch(game, g, weapon, weapons.selectedTargets.getTarget(i) != null,
                weapons.isAutofire(i), x, y, 68)
        }
    }

    /** A closed weapon column's charge frame (left, top, size in the icon) and the bar in it (left, bottom, width, height). */
    internal class ChargeIcon(val left: Int, val top: Int, val width: Int, val height: Int, val fullBar: Int,
                              val barLeft: Int, val barBottom: Int, val barWidth: Int, val bar: Int, val barColour: Colour)

    /**
     * The closed column shows each box's icon view, which draws the weapon box's charge frame at its small size: the full
     * bar is [Weapons.chargeBarHeight] out of 22 px, 2 px wide inside a 6 px frame of 1 px lines, its bottom 24 px down
     * the icon, so a quicker weapon's frame is shorter as in the open slot. The bar takes the box's status colour, or the
     * aiming colours once the weapon has a target.
     */
    internal fun chargeIcon(i: Int, weapon: AbstractWeaponInstance, slotColour: Colour): ChargeIcon {
        val weapons = ship.weapons!!
        val fullBar = weapons.chargeBarHeight(weapon, 22)
        val colour = when {
            weapons.selectedTargets.getTarget(i) != null -> if (weapons.isAutofire(i)) Constants.WEAPONS_ITEM_AUTOFIRE else Constants.WEAPONS_ITEM_TARGETING
            else -> slotColour
        }
        return ChargeIcon(1, 23 - fullBar, 4, fullBar + 2, fullBar, 2, 24, 2,
            (fullBar * weapon.chargeProgress).toInt().coerceIn(0, fullBar), colour)
    }

    /** An open weapon slot's charge column: its black frame (top and height in the slot) and the bar in it. */
    internal class ChargeColumn(val top: Int, val height: Int, val fullBar: Int, val bar: Int, val barColour: Colour)

    /**
     * The weapon box's charge frame at its large size, as the iPad's open slot draws it: the full bar is
     * [Weapons.chargeBarHeight] out of 33 px, so a quicker weapon's frame is shorter, and the frame holds that bar with
     * a pixel above it and below it, its bottom 36 px down the slot. The bar takes the box's status colour, or the aiming
     * colours once the weapon has a target (WeaponBox::RenderBox).
     */
    internal fun chargeColumn(i: Int, weapon: AbstractWeaponInstance, slotColour: Colour): ChargeColumn {
        val weapons = ship.weapons!!
        val fullBar = weapons.chargeBarHeight(weapon, 33)
        val colour = when {
            weapons.selectedTargets.getTarget(i) != null -> if (weapons.isAutofire(i)) Constants.WEAPONS_ITEM_AUTOFIRE else Constants.WEAPONS_ITEM_TARGETING
            else -> slotColour
        }
        return ChargeColumn(35 - fullBar, fullBar + 2, fullBar, (fullBar * weapon.chargeProgress).toInt().coerceIn(0, fullBar), colour)
    }

    private fun drawArmamentOpen(g: Graphics, box: Box) {
        val n = slotCount(box)
        // The column and the box below it are one frame.
        if (n > 0) {
            val top = slotY(box, n - 1) - 5
            g.colour = SLOT_LIGHT
            Buttons.drawChamfer(g, panelX(box) - 6, top, 80, autofireY(box) + 47 - top, 6)
        }
        for (i in 0 until n) if (i != draggedSlot) drawSlot(g, box, i, 0)
        if (box.system is Weapons && ship.hardpoints.any { it.weapon != null }) {
            val y = autofireY(box)
            val on = ship.weapons?.autofire == true
            g.colour = SLOT_BLACK
            Buttons.drawChamfer(g, box.x + 12, y - 3, 80, 53, 5)
            g.colour = if (autofirePressed) BUTTON_PRESSED else if (on) Constants.TEXT_BUTTON_SELECTED else Constants.TEXT_BUTTON_NORMAL
            Buttons.drawChamfer(g, box.x + 15, y, 74, 47, 4)
            autofireFont.printButtonLabel(box.x + 15, y, 74, 47, game.translator["button_autofire_ipad"], AUTOFIRE_TEXT)
        }
        if (draggedSlot >= 0) drawSlot(g, box, draggedSlot, slotDragY - dragAnchorY)
    }

    private fun drawSystems(g: Graphics) {
        // The rest of the bar dims while a box is open.
        val open = selected
        val tint = Graphics.tint
        if (open != null) Graphics.tint = Colour(tint.r * 0.75f, tint.g * 0.75f, tint.b * 0.75f, tint.a)
        shifted(g, HudLayout.Group.SYSTEMS) { drawWires(true) }
        shifted(g, HudLayout.Group.PAUSE) { drawWires(false) }
        shifted(g, HudLayout.Group.SYSTEMS) { drawReactor(g) }
        for (b in boxes()) {
            if (b.wide && b !== open) shifted(g, b.group) { drawArmamentClosed(g, b) }
        }
        for (b in boxes()) if (b !== open) shifted(g, b.group) { drawBox(g, b) }
        Graphics.tint = tint
    }

    private fun drawOpenSystem(g: Graphics) {
        val open = selected ?: return
        shifted(g, open.group) {
            drawDrawers(g, drawersOf(open))
            drawBox(g, open)
            if (open.wide) drawArmamentOpen(g, open)
        }
    }

    private fun drawReactor(g: Graphics) {
        val total = ship.purchasedReactorPower + (ship.backupBattery?.contributedPower ?: 0)
        val available = ship.powerAvailable
        val shown = minOf(total, 30)
        ui.touchDrawNoPower(g, 729 - 9 * (shown - 1))
        // The column's content is SystemControl::RenderPowerBar's (1.6.9 0x4bb6a0), as the desktop's: the battery's
        // unused bars at the bottom in their own look, then the reactor's unused ones, the bars the reactor cannot give
        // now (an ion storm, a Hyperspace reactor status) crossed out in blue at the top; the bars in use are the white
        // outline, as on the desktop.
        val battery = ship.powerAvailableTypes[xyz.znix.xftl.systems.BatteryEnergySource] ?: 0
        val lostFrom = ReactorBars.lostFrom(ship, total)
        for (i in 0 until shown) {
            val y = 729f - i * 9
            if (i < battery) {
                xyz.znix.xftl.systems.BatteryEnergySource.drawReactorPowerBar(g, 16, y.toInt(), 28, 7)
            } else if (i >= lostFrom) {
                ReactorBars.drawLost(g, 16, y.toInt())
            } else if (i < available) {
                g.colour = Constants.SYS_ENERGY_ACTIVE
                g.fillRect(16f, y, 28f, 7f)
            } else {
                g.colour = Constants.SYS_ENERGY_DEPOWERED
                g.drawRect(16f, y, 27f, 6f)
            }
        }
    }

    private fun overSystems(x: Int, y: Int): Boolean = selected != null || boxes().any { it.hit(x - sx(it.group), y - sy(it.group)) }

    // ---- doors ----------------------------------------------------------------------------------------------------
    private var doorLatchSet = false
    private var doorLatchOpen = false

    private fun doorTouch(action: Int, canvasX: Int, canvasY: Int) {
        if (!ship.areDoorsOperable) return
        if (action == TouchRouter.DOWN) doorLatchSet = false
        if (action != TouchRouter.DOWN && action != TouchRouter.MOVE) return
        val p = Point(canvasX, canvasY)
        game.convertScreenToPlayerShip(p)
        var best: xyz.znix.xftl.layout.Door? = null
        var bestDist = Int.MAX_VALUE
        for (door in ship.doors) {
            var cx = door.offsetX
            var cy = door.offsetY
            if (door.isVertical) cy += Constants.ROOM_SIZE / 2 else cx += Constants.ROOM_SIZE / 2
            val halfLong = 45
            val halfShort = 24
            val dx = abs(p.x - cx)
            val dy = abs(p.y - cy)
            val inside = if (door.isVertical) dx <= halfShort && dy <= halfLong else dx <= halfLong && dy <= halfShort
            if (!inside) continue
            val d = dx * dx + dy * dy
            if (d < bestDist) {
                bestDist = d
                best = door
            }
        }
        val door = best ?: return
        if (door.isHacked) return
        if (!doorLatchSet) {
            doorLatchSet = true
            doorLatchOpen = !door.open
        }
        if (door.open != doorLatchOpen) door.open = doorLatchOpen
    }

    // ---- combat: aiming a weapon, teleporter, hacking or mind control -----------------------------------------------
    private var activeTargeting = false
    private var targetInvalid = false

    private fun combatTouch(action: Int, canvasX: Int, canvasY: Int): Boolean {
        val armed = isTargeting
        if (action == TouchRouter.DOWN) {
            activeTargeting = armed
            targetInvalid = false
        }
        if (!activeTargeting && !armed) return false
        val room = if (focusOnPlayer) ui.touchRoomOnPlayer(canvasX, canvasY) else ui.touchRoomOnEnemy(canvasX, canvasY) ?: ui.touchRoomOnPlayer(canvasX, canvasY)
        val valid = room?.takeIf { game.clickEvent == null || game.clickEvent.canTargetRoom(it) }
        game.hoverRoomForTouch(if (action == TouchRouter.UP || action == TouchRouter.CANCEL) null else valid)
        if (ui.touchArmedBeam) {
            when (action) {
                TouchRouter.DOWN -> if (valid != null) ui.touchClickRoom(valid) else targetInvalid = true
                TouchRouter.MOVE -> if (extraFingers.size == 1 && lastBeamX != Int.MIN_VALUE) ui.touchSlideBeam(canvasX - lastBeamX, canvasY - lastBeamY) else ui.touchMoveBeam(canvasX, canvasY)
                TouchRouter.UP -> if (!targetInvalid && !ui.touchFireBeam()) ui.touchCancelTargeting()
                // The system took the finger back: the player did not choose this line, so it goes and the weapon stays armed.
                TouchRouter.CANCEL -> ui.touchAbortBeam()
            }
            lastBeamX = canvasX
            lastBeamY = canvasY
            if (action == TouchRouter.UP || action == TouchRouter.CANCEL) lastBeamX = Int.MIN_VALUE
            return true
        }
        if (action == TouchRouter.UP) {
            if (valid != null) ui.touchClickRoom(valid)
            else if (!ui.touchNearEnemyRoom(canvasX, canvasY)) ui.touchCancelTargeting()
        }
        return true
    }

    private var lastBeamX = Int.MIN_VALUE
    private var lastBeamY = 0

    /** This finger started on a beam aim and has not lifted: it keeps the aim wherever it goes on the screen. */
    private val beamGesture get() = lastBeamX != Int.MIN_VALUE && ui.touchArmedBeam

    // ---- the finger -------------------------------------------------------------------------------------------------
    private var primary = -1
    /** The first finger has done its work (a focus change) and only waits to lift; it still owns the gesture. */
    private var primarySpent = false
    private var hudConsumed = false
    private var tutorialFinger = false
    private var pendingRedown = false
    private var redownFlag = false
    private val extraFingers = ArrayList<Int>()

    /**
     * Whether a new finger is this HUD's; otherwise the open window takes it as the mouse. With an event box up, the
     * options and pause buttons still work.
     */
    override fun takesFinger(canvasX: Int, canvasY: Int): Boolean {
        if (HudLayout.editor.isOpen) return true
        if (!ui.isWindowOpen) return true
        val x = canvasX - hudX
        if (moreInfoOverWindow(x, canvasY)) return true
        return ui.isEventOpen && (optionsButton.contains(x, canvasY) || pauseButton.contains(x, canvasY))
    }

    /**
     * Hyperspace's More Info button over an open window (HUD coordinates): the desktop's takes clicks over every window
     * but the menu, the options and game over ([PlayerShipUI.moreInfoBlocked]), so the touch one takes the finger there,
     * drawn over the window ([renderOverWindow]). The window gets nothing of that finger.
     */
    private fun moreInfoOverWindow(x: Int, y: Int): Boolean =
        ui.isWindowOpen && !ui.moreInfoBlocked && extras.at(x, y) is TouchExtras.MoreInfoPiece

    /** A finger that came down on More Info over an open window ([moreInfoOverWindow]), until it lifts. */
    private var infoOverWindow = false

    /** After the windows: More Info over the open window, lit, where it takes the finger. */
    fun renderOverWindow(g: Graphics) {
        if (!ui.isWindowOpen || ui.moreInfoBlocked || extras.piece("more-info") == null) return
        val tint = Graphics.tint
        Graphics.tint = xyz.znix.xftl.rendering.Colour.white
        g.pushTransform()
        g.translate(hudX.f, 0f)
        extras.renderAgain(g, "more-info")
        g.popTransform()
        Graphics.tint = tint
    }

    /** A new gesture starts (TouchRouter): whatever this HUD still held from an earlier one, the system has ended. */
    override fun newGesture() {
        primary = -1
        primarySpent = false
        extraFingers.clear()
        reorderCrew = null
        reorderBox = -1
        if (beamGesture) ui.touchAbortBeam()
        lastBeamX = Int.MIN_VALUE
        shipHold.up()
        for (b in hudButtons) b.release()
    }

    /** Called only while no focus window has the finger (TouchRouter). */
    override fun touch(action: Int, id: Int, canvasX: Int, canvasY: Int, time: Long) {
        when (action) {
            TouchRouter.DOWN -> {
                if (primary != -1) {
                    extraFingers += id
                    return
                }
                primary = id
                primarySpent = false
                hudConsumed = false
                extraFingers.clear()
            }
            TouchRouter.MOVE -> if (id != primary) return
            else -> {
                if (id != primary) {
                    extraFingers -= id
                    return
                }
                primary = -1
                extraFingers.clear()
                shipHold.up()
                if (primarySpent) {
                    primarySpent = false
                    return
                }
            }
        }
        if (primarySpent) return
        // Settings > Screen > Custom's arranger has the HUD to itself.
        if (HudLayout.editor.isOpen) {
            HudArranger.touch(action, canvasX, canvasY)
            return
        }
        val x = canvasX - hudX
        val y = canvasY

        pendingRedown = redownFlag
        redownFlag = false

        if (game.isPlayerJumping) {
            primarySpent = primary != -1
            return
        }

        val down = action == TouchRouter.DOWN
        if (down) crewListFinger = false
        // The tutorial's panel and Continue button come before everything else.
        val overlay = game.mainGame?.tutorialOverlay
        if (down && overlay != null && overlay.hitTest(game, canvasX, canvasY)) tutorialFinger = true
        if (tutorialFinger) {
            if (action == TouchRouter.UP) overlay?.click(game, Input.MOUSE_LEFT_BUTTON, canvasX, canvasY)
            if (action == TouchRouter.UP || action == TouchRouter.CANCEL) tutorialFinger = false
            return
        }
        if (down) infoOverWindow = moreInfoOverWindow(x, y)
        if (infoOverWindow) {
            extras.touch(action, x, y)
            if (action == TouchRouter.UP || action == TouchRouter.CANCEL) infoOverWindow = false
            return
        }
        // A window came up under an aiming finger (an event, or Back's menu): the aim is not what the player is on now.
        if (ui.isWindowOpen && beamGesture) ui.touchAbortBeam()
        if (ui.isWindowOpen && (action == TouchRouter.UP || action == TouchRouter.CANCEL)) lastBeamX = Int.MIN_VALUE
        if (ui.isEventOpen) {
            optionsButton.touch(action, x, y)
            pauseButton.touch(action, x, y)
            doButtons()
            return
        }
        if (down || hudConsumed || pendingRedown || hudButtons.any { it.held }) {
            var consumed = false
            for (b in hudButtons) if (b.touch(action, x, y)) consumed = true
            if (extras.touch(action, x, y)) consumed = true
            hudConsumed = consumed
        }
        if (!hudConsumed && !down && beamGesture) {
            combatTouch(action, canvasX, canvasY)
            doButtons()
            return
        }
        if (!hudConsumed) {
            if (down) {
                val station = stationButtonAt(x, y)
                assignPressed = station == 1
                returnPressed = station == 2
            } else if (action == TouchRouter.UP) {
                val station = stationButtonAt(x, y)
                if (assignPressed && station == 1) {
                    ui.saveCrewPositions()
                    stationMessage = 1f
                    stationMessageKey = "stations_saved"
                } else if (returnPressed && station == 2) {
                    stationMessageKey = if (ui.touchReturnToStations()) "return_stations" else "no_stations"
                    stationMessage = 1f
                }
                assignPressed = false
                returnPressed = false
            }

            // A held crew member goes with the finger wherever it is, until it lifts.
            if (reorderCrew != null && reorderTouch(action, x, y)) {
                doButtons()
                return
            }
            if (crewPanelTouch(action, x, y)) {
                doButtons()
                return
            }
            val wasTargeting = isTargeting
            val holdingSystem = selected != null && (boxDragging || pressedExtra != null || pressedSlot >= 0 || pressedPower >= 0 || autofirePressed || autofireBandFinger || drawerOwner != null)
            if (holdingSystem) {
                systemTouch(action, x, y, time)
            } else {
                val over = overSystemsForFinger(x, y)
                val onPlayer = !over && ui.touchNearPlayerRoom(canvasX, canvasY)
                val onEnemy = !over && !doorMode && hasTarget && (if (focusOnPlayer) targetBoxContains(x, y) else ui.touchNearEnemyRoom(canvasX, canvasY))
                val onShip = onPlayer || onEnemy
                if (down || pendingRedown) {
                    shipHit = onShip
                    crewListFinger = !onShip && overCrewArea(x, y)
                }
                // A finger resting on a ship shows the crew under it (the desktop's crew hover tooltip).
                when {
                    !onShip || (action != TouchRouter.DOWN && action != TouchRouter.MOVE) -> shipHold.up()
                    down || !shipHold.down -> shipHold.down(canvasX, canvasY, System.nanoTime())
                    action == TouchRouter.MOVE -> shipHold.move(canvasX, canvasY, System.nanoTime())
                }
                if (down && hasTarget && onShip) {
                    val touchedPlayer = onPlayer && (focusOnPlayer || !onEnemy)
                    if (touchedPlayer != focusOnPlayer) {
                        toggleFocus()
                        primarySpent = true
                        return
                    }
                }
                if (onShip || (dragging && !over)) {
                    when {
                        doorMode -> doorTouch(action, canvasX, canvasY)
                        isTargeting || activeTargeting -> {
                            if (!combatTouch(action, canvasX, canvasY)) crewControl(action, x, y, canvasX, canvasY)
                        }
                        else -> crewControlRedown(action, x, y, canvasX, canvasY)
                    }
                    followCrew()
                } else if (over && selected?.wide == true) {
                    // The open column comes before aiming: its slots and drawers keep working with a weapon armed.
                    systemTouch(action, x, y, time)
                } else if (!combatTouch(action, canvasX, canvasY)) {
                    if (overCrewArea(x, y) || dragging) {
                        crewControlRedown(action, x, y, canvasX, canvasY)
                        followCrew()
                    } else if (!systemTouch(action, x, y, time)) {
                        // Nothing took the finger: if it goes on to a ship or the crew list, it comes down there anew.
                        redownFlag = true
                        statusTip = if (action == TouchRouter.DOWN || action == TouchRouter.MOVE) statusAt(x, y) else null
                    }
                }
            }
            if (doorMode && hasTarget && !focusOnPlayer) toggleFocus()
            if (!wasTargeting && isTargeting && hasTarget && focusOnPlayer) toggleFocus()
        }
        doButtons()
    }

    // ---- SpaceStatus on the touch layout: the hazard row beside the top row, its messages under the status bar ----------
    /**
     * The hazard row (icons and DANGER!), the hazard countdown and the flagship's power surge message. The game's places
     * (Original): the row at the top, in the middle of the gap between the top row and the options button; the countdown
     * centred at x 243 with its top at y 124 and the surge message at (255, 130), both under the status bar. Wide and
     * Custom keep these relations to the status bar wherever it stands (docs/HUD_LAYOUT.md): the row in the bar's strip,
     * in the middle of the free stretch beside the top row ([stripEnd]; the stretch on the bar's left when the right one
     * is too narrow for the icons and the left one wider); the two messages under the bar, over it when the screen has no
     * room under it.
     */
    private fun drawHazards(g: Graphics) {
        val statusX = sx(HudLayout.Group.STATUS)
        val right = maxOf(if (storeHere) storeButton.x + storeButton.w else shipButton.x + shipButton.w - 10, topRowEnd.roundToInt()) + statusX
        val spot: Int
        val rowY: Int
        if (!HudLayout.on) {
            spot = (right + optionsButton.x) / 2
            rowY = 0
        } else {
            val end = stripEnd(right, true)
            val start = stripEnd(statusX, false)
            val need = HAZARD_ICON_W * maxOf(ui.touchHazardIcons, 2)
            spot = if (end - right >= need || end - right >= statusX - start) (right + end) / 2 else (start + statusX) / 2
            rowY = sy(HudLayout.Group.STATUS).coerceIn(0, TouchMode.HUD_H - HAZARD_ROW_H)
        }
        ui.touchDrawHazards(g, spot, rowY, 255 + statusX, underStatus(130, ui.touchSurgeHeight))
        ui.touchDrawHazardCountdown(g, 243 + statusX, underStatus(124, ui.touchCountdownHeight))
    }

    /**
     * The top of a message the game puts [nativeTop] down, under the status bar: moved with the bar, or as far over the
     * bar's top as it was under its strip when a message [height] tall would leave the screen there.
     */
    private fun underStatus(nativeTop: Int, height: Int): Int {
        val top = sy(HudLayout.Group.STATUS)
        val y = top + nativeTop
        return if (y + height <= TouchMode.HUD_H) y else top - (nativeTop - STATUS_STRIP_H) - height
    }

    /**
     * Wide and Custom: where the free stretch of the status bar's strip (its top [STATUS_STRIP_H] rows, as moved) ends
     * right of [from] ([right]), or starts left of it, block coordinates: at the options button or another group standing
     * in the strip, else at the screen's safe edge. With the options button in its own place (Original, Wide) that is the
     * options button, as in the game.
     */
    private fun stripEnd(from: Int, right: Boolean): Int {
        val top = sy(HudLayout.Group.STATUS)
        val bottom = top + STATUS_STRIP_H
        var bound = if (right) HudLayout.frameW - HudLayout.safeRight - hudX else HudLayout.safeLeft - hudX
        fun near(x0: Int, y0: Int, x1: Int, y1: Int) {
            if (y1 <= top || y0 >= bottom) return
            if (right && x0 >= from && x0 < bound) bound = x0
            if (!right && x1 <= from && x1 > bound) bound = x1
        }
        val ox = optionsButton.x + sx(HudLayout.Group.OPTIONS)
        val oy = optionsButton.y + sy(HudLayout.Group.OPTIONS)
        near(ox, oy, ox + optionsButton.w, oy + optionsButton.h)
        for (g in HudLayout.groups()) {
            if (g == HudLayout.Group.STATUS || g == HudLayout.Group.OPTIONS) continue
            val r = HudLayout.placed(g)
            near(r[0] - hudX, r[1], r[0] + r[2] - hudX, r[1] + r[3])
        }
        return bound
    }

    // ---- a finger held on the status bar or the reactor shows what it is ------------------------------------------
    private var statusTip: xyz.znix.xftl.rendering.ITooltipProvider? = null

    /** The tooltip a finger held on the status bar, the reactor or a hazard icon shows now, for the checks. */
    internal val diagnosticStatusTip: xyz.znix.xftl.rendering.ITooltipProvider? get() = statusTip

    private fun statusAt(bx: Int, by: Int): xyz.znix.xftl.rendering.ITooltipProvider? {
        // A hazard icon: its tooltip hangs under the icons (SpaceStatus's touch rule).
        ui.touchHazardTipAt(bx + hudX, by)?.let { return it }
        val layers = ship.shields?.selectedShieldBars ?: 0
        when (TouchStatusRules.holdBox(bx - sx(HudLayout.Group.STATUS), by - sy(HudLayout.Group.STATUS), layers)) {
            "hull" -> return ui.touchStatusHull
            "droneCount" -> return ui.touchStatusDrones
            "missileCount" -> return ui.touchStatusMissiles
            "fuelCount" -> return ui.touchStatusFuel
            "scrapCount" -> return ui.touchStatusScrap
            "shieldDisplay" -> return ui.touchStatusShields
            "evadeDisplay" -> return ui.touchStatusEvade
            "oxygenDisplay" -> return ui.touchStatusOxygen
            "energyShieldDisplay" -> return ui.touchStatusEnergyShield
        }
        val x = bx - sx(HudLayout.Group.SYSTEMS)
        val y = by - sy(HudLayout.Group.SYSTEMS)
        val bars = minOf(ship.purchasedReactorPower + (ship.backupBattery?.contributedPower ?: 0), 30)
        if (x in 12 until 48 && y in 729 - 9 * (bars - 1) until 736) return ui.touchStatusReactor
        return null
    }

    // ---- per frame -----------------------------------------------------------------------------------------------
    private var lastScrapTimer = 0f

    fun update(dt: Float) {
        ui.touchDropBeamIfTargetGone()
        updateFocus(dt)
        reportExtents()
        updateButtons()
        extras.update()
        updateAutoPause()
        // The banners' pulse moves only while they show.
        if (TouchStatusRules.bannerPulseMoves(pausedLook())) advancePulse(dt)
        ftlPulse.update(dt)
        pullout.update(dt, out = !(pilotWorks() && enginesWork()))
        // A refused purchase restarts the scrap counter's red flash.
        val scrapTimer = ui.touchScrapTimer
        if (scrapTimer > lastScrapTimer) statusFlash.refused()
        lastScrapTimer = scrapTimer
        statusFlash.update(dt)
        updateRefusedIcon(dt)
        advanceDrawers(dt)
        updateReorder()
    }

    /** Where each HUD group stands in the block, for HudLayout's places and the arranger. */
    private fun reportExtents() {
        if (!HudLayout.on) return
        val statusRight = maxOf(if (storeHere) storeButton.x + storeButton.w else shipButton.x + shipButton.w, topRowEnd.roundToInt(), 513)
        HudLayout.extent(HudLayout.Group.STATUS, 0, 0, statusRight, 64)
        val crewBottom = if (boxCrew.isEmpty()) CREW_TOP + CREW_H else stationButtonsY + 49
        HudLayout.extent(HudLayout.Group.CREW, 0, CREW_TOP - 10, CREW_X + CREW_W + 90, crewBottom - CREW_TOP + 10)
        fun top(b: Box) = b.barsTop - (if (b.mannable) 16 else 0) - b.cooldownRows * 20 + 16
        val mains = boxes().filter { it.isMain }
        // a box's cooldown bar (drawCooldownBar) reaches past the box on its right
        fun right(b: Box): Int {
            val n = b.cooldownLevel
            val bar = if (n > 0) b.x + 43 + (if (b.raised) 19 else 0) + img("ipad/systemUI/bar_${n}_box.png").width else 0
            return maxOf(b.x + (if (b.wide) 96 else 58), bar)
        }
        val mainRight = mains.maxOfOrNull { right(it) } ?: 60
        val mainTop = minOf(mains.minOfOrNull { top(it) } ?: BOX_Y, 729 - 9 * 29)
        HudLayout.extent(HudLayout.Group.SYSTEMS, 0, mainTop, mainRight, TouchMode.HUD_H - mainTop)
        val subs = boxes().filter { !it.isMain }
        val pauseLeft = minOf(subs.minOfOrNull { it.x + 4 } ?: pauseButton.x, pauseButton.x)
        val pauseTop = minOf(subs.minOfOrNull { top(it) } ?: pauseButton.y, pauseButton.y)
        HudLayout.extent(HudLayout.Group.PAUSE, pauseLeft, pauseTop, TouchMode.HUD_W - pauseLeft, TouchMode.HUD_H - pauseTop)
        val e = targetBoxLargest(game.enemy?.isUsingBossUI == true)
        HudLayout.extent(HudLayout.Group.ENEMY, e[0], e[1], e[2], e[3])
        HudLayout.extent(HudLayout.Group.OPTIONS, optionsButton.x, 0, optionsButton.w, optionsButton.h)
    }

    /**
     * The HUD elements in both layouts (TouchPointers), HUD block coordinates: the crew boxes (with the strip of
     * Hyperspace's power buttons to their right), the jump, ship, store and options buttons, the player's ship and the
     * target box. TouchExtras adds its pieces.
     */
    fun anchors(): List<TouchPointers.Anchor> {
        val out = ArrayList<TouchPointers.Anchor>()
        // PlayerShipUI's desktop crew list: boxes from y 155 (the oxygen box's 96 + 59), 30 apart, at x 10, 86 x 27,
        // Hyperspace's power buttons up to 83 px right of them; the touch list has the same boxes from CREW_TOP.
        for (i in boxCrew.indices) {
            val y = DESK_CREW_TOP + CREW_SPACING * i
            out += TouchPointers.Anchor.shift("crew:$i", floatArrayOf(CREW_X.f, y.f, CREW_X + CREW_W + 83f, y + CREW_H.f),
                sx(HudLayout.Group.CREW).f, (crewBoxY(i) - y + sy(HudLayout.Group.CREW)).f)
        }
        val desk = ui.touchDesktopButtons
        for ((i, b) in listOf(jumpButton, shipButton, storeButton, optionsButton).withIndex()) {
            val d = desk.getOrNull(i) ?: continue
            if (i == 2 && !storeHere) continue
            val dr = floatArrayOf(d.pos.x.f, d.pos.y.f, d.pos.x + d.size.x * d.renderScale, d.pos.y + d.size.y * d.renderScale)
            val bx = b.x + sx(b.group)
            val by = b.y + sy(b.group)
            out += TouchPointers.Anchor.fit(listOf("button:jump", "button:ship", "button:store", "button:options")[i], dr,
                floatArrayOf(bx.f, by.f, (bx + b.w).f, (by + b.h).f))
        }
        // The player's ship: InGameState's desktop origin (350, 200 beside an enemy, 150 beside a boss, y 170, plus the
        // layout's shift), the touch one scaled by the focus.
        val player = game.player
        if (player.rooms.isNotEmpty()) {
            val shift = player.type.layoutShift
            val enemy = game.enemy
            val dx = (if (enemy == null) 350 else if (enemy.isUsingBossUI) 150 else 200) + shift.x
            val dy = 170 + shift.y
            val off = player.offset
            val x0 = player.rooms.minOf { it.x + off.x } * Constants.ROOM_SIZE + dx
            val y0 = player.rooms.minOf { it.y + off.y } * Constants.ROOM_SIZE + dy
            val x1 = player.rooms.maxOf { it.x + it.width + off.x } * Constants.ROOM_SIZE + dx
            val y1 = player.rooms.maxOf { it.y + it.height + off.y } * Constants.ROOM_SIZE + dy
            val s = game.playerShipRenderScale
            val o = game.playerShipOffsetPoint
            out += TouchPointers.Anchor("ship:player", floatArrayOf(x0.f, y0.f, x1.f, y1.f), s, s, o.x - hudX - dx * s, o.y - dy * s)
        }
        if (game.enemy != null) game.enemyShipUI?.touchAnchor?.let { out += it }
        return out
    }

    /** The HUD proper, over the world; the top buttons and target box were drawn before. */
    fun render(gc: GameContainer, g: Graphics) {
        g.pushTransform()
        g.translate(hudX.f, 0f)
        shifted(g, HudLayout.Group.CREW) { drawCrew(g) }
        drawSystems(g)
        drawHazards(g)
        // The banners sit over the open box, except door control's: its panel and drawer stay readable.
        if (commandMode && commandReason != REASON_DOORS) {
            drawOpenSystem(g)
            drawArmamentWarnings(g)
            drawBanners()
        } else {
            drawBanners()
            drawOpenSystem(g)
            drawArmamentWarnings(g)
        }
        drawCrystal()
        shifted(g, HudLayout.Group.STATUS) { drawStatus(g) }
        TouchPointers.beginFrame()
        extras.hudAnchors = anchors()
        extras.render(g)
        if (primary == -1) statusTip = null
        statusTip?.let { g.tooltip = it }
        if (!jumpTipText().isNullOrEmpty()) g.tooltip = jumpTip
        drawCrewHoldTip(g)
        g.popTransform()
    }

    // ---- a finger held on a crew member on either ship shows the crew tooltip ----------------------------------------
    // The desktop shows it while the mouse rests on the crew member (CrewControl::OnLoop, ShipManager::GetTooltip): its
    // health, and under Hyperspace the advanced lines with, while More Info is on, the race's powers. The touch layout
    // has no hover, so as with its other tooltips (a crew box, the status bar, the iPad's long press on the enemy's system
    // icons) a finger held still shows it until it lifts; what the finger does on lift is unchanged.
    private val shipHold = TouchHold(SHIP_TIP_HOLD, REORDER_SLOP)
    private var crewHoldTipText = ""
    private val crewHoldTip = object : StandardTooltip(tooltipFont) {
        override fun getText(): String = crewHoldTipText

        // The box's edge rules are the desktop's 1280 x 720: on a narrower canvas a box right of the finger is kept on
        // the canvas by putting it left of the finger, as the desktop does at its own edge.
        override fun drawTooltip(g: Graphics, mouseX: Int, mouseY: Int, firstFrame: Boolean, screenWidth: Int, screenHeight: Int) {
            val (w, h) = xyz.znix.xftl.rendering.NativeTooltip.measure(null, tooltipFont, null, crewHoldTipText)
            if (mouseX + 16 + w <= TouchMode.canvasW) return super.drawTooltip(g, mouseX, mouseY, firstFrame, screenWidth, screenHeight)
            val y = if (mouseY + 22 + h > 758) maxOf(0, mouseY - h - 10) else mouseY + 22
            xyz.znix.xftl.rendering.NativeTooltip.draw(g, null, tooltipFont, mouseX, mouseY, null, crewHoldTipText, null,
                maxOf(0, mouseX - w - 15), y, true)
        }
    }

    /** The crew tooltip text the resting finger shows now ("" when it shows none); also for the checks. */
    fun crewHoldText(): String =
        if (primary != -1 && shipHold.held(System.nanoTime()) && !beamGesture) ui.touchCrewTooltipText(shipHold.x, shipHold.y) else ""

    private fun drawCrewHoldTip(g: Graphics) {
        if (g.tooltip != null) return
        val text = crewHoldText()
        if (text.isEmpty()) return
        crewHoldTipText = text
        g.tooltip = crewHoldTip
    }

    private companion object {
        const val FOCUS_TIME = 0.1f
        const val SHIP_X = 606
        const val SHIP_STEP = 84f
        const val STORE_STEP = 95f
        const val REFUSED_ICON_TIME = 2f
        const val BOX_Y = 689
        const val PANEL_BASE = BOX_Y + 50
        const val SECTION_STEP = 68
        const val TAB_SLIDE_TIME = 0.1f
        const val EMPTY_SLOT_ALPHA = 0.5f
        const val CREW_X = 10
        const val CREW_TOP = 116
        const val DESK_CREW_TOP = 155
        const val CREW_SPACING = 30

        /** The status bar's strip (its height in the block), which the hazard row stands beside. */
        const val STATUS_STRIP_H = 64

        /** One hazard icon's step and the row's height (icons and DANGER! under them). */
        const val HAZARD_ICON_W = 72
        const val HAZARD_ROW_H = 100

        /** How long a finger stays still on a crew box to pick it up for reordering (Android's long press is 0.4-0.5 s). */
        const val REORDER_HOLD = 0.5f

        /** How far (HUD px) a finger may wander and still be held still. */
        const val REORDER_SLOP = 8.0

        /** How long a finger rests on a ship before the crew tooltip under it shows (the same long press). */
        const val SHIP_TIP_HOLD = 0.5f
        const val CREW_W = 86
        const val CREW_H = 27
        const val REASON_CREW_DRAG = 0
        const val REASON_ROOM = 1
        const val REASON_DOORS = 2
        const val REASON_MIND = 4
        const val REASON_TARGET = 5
        const val REASON_TELE_ARRIVE = 6
        const val REASON_TELE_LEAVE = 7
        val BUTTON_TEXT = Colour(235 / 255f, 245 / 255f, 229 / 255f, 1f)

        // The game makes its HUD once and keeps it for as long as it runs: the banners' pulse, the FTL button's pulse
        // and pullout, and the status bar's flash carry over from one run to the next.
        private var pulseT = 0f
        private var pulseDir = 1f
        private val ftlPulse = TouchStatusRules.Bounce()
        private val pullout = TouchStatusRules.Pullout()
        private val statusFlash = TouchStatusRules.StatusFlash()
        val BUTTON_PRESSED = Colour(0.243f, 0.490f, 0.514f, 1f)
        val PAUSE_FLASH = Colour(1f, 230 / 255f, 94 / 255f, 1f)
        val AUTOFIRE_TEXT = Colour(11 / 255f, 3 / 255f, 6 / 255f, 1f)
        val ICON_GREEN = Colour(120 / 255f, 1f, 120 / 255f, 1f)
        val ICON_RED = Colour(1f, 70 / 255f, 70 / 255f, 1f)
        val ICON_ORANGE = Colour(1f, 150 / 255f, 50 / 255f, 1f)
        val ICON_GREY = Colour(0.5f, 0.5f, 0.5f, 1f)
        val SLOT_BLACK = Colour(0.06f, 0.02f, 0.03f, 1f)
        val SLOT_LIGHT = Constants.TEXT_BUTTON_NORMAL
    }
}

/**
 * The touch status bar's hull colour, the desktop bar's rule (ShipStatus::RenderHealth): above 19 points green, above
 * 9 yellow, else red; under Hyperspace its playerHpColorFix by the hull fraction (HullNumbers.cpp).
 */
fun hullBarColour(health: Int, maxHealth: Int): Colour {
    val vanilla = when {
        health < 10 -> Constants.SHIP_HEALTH_LOW
        health < 20 -> Constants.SHIP_HEALTH_MED
        else -> Constants.SHIP_HEALTH_HIGH
    }
    return if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.render.HsHullNumbers.playerBarColour(health, maxHealth, vanilla) else vanilla
}

/**
 * The first row of the cooldown mask the touch system box shows, for a box of [level] (1-4) whose timer stands at
 * [fraction], or -1 for none. The iPad box splits each level into five segments of four rows; it shows the mask from row
 * 20 * level + 10 - 4k down to the picture's bottom, k being the whole segments of the fraction (rounded down), so a
 * segment is shown whole or not at all.
 */
fun touchCooldownMaskTop(level: Int, fraction: Float, maskHeight: Int): Int =
    if (fraction <= 0f) -1 else (20 * level + 10 - 4 * (fraction * 5 * level).toInt()).coerceIn(0, maskHeight)

/**
 * The touch artillery box's charge bar level for [power] bars: 5 - power, so the bar is tallest at one bar (the
 * slowest charge) and shortest at four; unpowered it stays (five levels) only while [charge] drains, then goes (-1).
 * The picture is that level kept within 1..4.
 */
fun touchArtilleryBarLevel(power: Int, charge: Float): Int = if (power > 0 || charge > 0f) 5 - power else -1

/**
 * A panel button whose press can be refused by the enemy's super shield (hacking, mind control, the teleporter): the
 * touch HUD draws that warning over the box's buttons, the frame's left + [TouchShieldWarning.dx] and 86 above its top,
 * centred and flashing, for [TIME] s.
 */
interface TouchShieldWarning {
    val superShieldWarning: WarningFlasher

    companion object {
        const val TIME = 2.31f
        const val DY = -86

        /** Across from the buttons' frame: the teleporter's 31, the others' 28. */
        fun dx(system: AbstractSystem): Int = if (system is xyz.znix.xftl.systems.Teleporter) 31 else 28
    }
}
