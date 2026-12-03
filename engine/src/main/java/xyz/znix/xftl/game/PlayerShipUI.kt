package xyz.znix.xftl.game

import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.render.HsHullNumbers

import org.jdom2.Element
import org.newdawn.slick.geom.Rectangle
import xyz.znix.xftl.*
import xyz.znix.xftl.Constants.*
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.crew.Skill
import xyz.znix.xftl.crew.SkillLevel
import xyz.znix.xftl.drones.AbstractDrone
import xyz.znix.xftl.environment.PulsarEnvironment
import xyz.znix.xftl.environment.SunEnvironment
import xyz.znix.xftl.game.InGameState.RoomClickListener
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.math.Point
import xyz.znix.xftl.rendering.*
import xyz.znix.xftl.savegame.ObjectRefs
import xyz.znix.xftl.savegame.RefLoader
import xyz.znix.xftl.sector.Beacon
import xyz.znix.xftl.sector.Event
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input
import xyz.znix.xftl.sys.PlatformSpecific
import xyz.znix.xftl.systems.*
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.BeamBlueprint
import xyz.znix.xftl.weapons.IRoomTargetingWeapon
import java.util.*
import kotlin.math.*

class PlayerShipUI(val ship: Ship, private val game: InGameState) {
    private val font = game.getFont("HL2", 2f)
    private val weaponNameText = game.getFont("JustinFont8")
    private val crewNameText = game.getFont(CREW_NAME_FONT)
    private val crewNameEnglish = xyz.znix.xftl.rendering.NativeFonts.english(crewNameText)
    // the slot numbers keep the English font in every language (GetFontData ignoreLanguage); 1.6.9, which
    // Hyperspace runs on, prints them in the language's font 5 (its GetFontData has no such caller; oracle
    // swl-mv, Japanese)
    private val weaponNumberFont = game.getFont("c&c").let {
        if (xyz.znix.xftl.hs.HS.active) it else xyz.znix.xftl.rendering.NativeFonts.english(it)
    }
    private val numberFont = game.getFont("num_font")
    private val oxygenEvadeFont = game.getFont("JustinFont10")
    // ShipStatus::RenderEvadeOxygen prints the percentages with font 10 ignoring the language
    private val evadeNumberFont = xyz.znix.xftl.rendering.NativeFonts.english(oxygenEvadeFont)
    private val tooltipFont = game.getFont("JustinFont11Bold")


    private val powerUpSound = game.sounds.getSample("powerUpSystem")
    private val powerUpFailSound = game.sounds.getSample("powerUpFail")
    private val powerDownSound = game.sounds.getSample("powerDownSystem")
    private val autofireOnSound = game.sounds.getSample("autofireOn")
    private val autofireOffSound = game.sounds.getSample("autofireOff")

    private val cursorNormal = game.getCursor("img/mouse/pointerInvalid.png")
    private val cursorHover = game.getCursor("img/mouse/pointerValid.png")
    private val cursorTeleRetrieveInvalid = game.getCursor("img/mouse/mouse_teleport_in2.png")
    private val cursorTeleRetrieveValid = game.getCursor("img/mouse/mouse_teleport_in1.png")
    private val cursorTeleSendInvalid = game.getCursor("img/mouse/mouse_teleport_out2.png")
    private val cursorTeleSendValid = game.getCursor("img/mouse/mouse_teleport_out1.png")
    private val cursorMindInvalid = game.getCursor("img/mouse/mouse_mind_valid.png")
    private val cursorMindValid = game.getCursor("img/mouse/mouse_mind.png") // Valid doesn't have the _valid path
    private val cursorHacking = game.getCursor("img/mouse/mouse_hacking.png")

    private var selectWeaponClickEvent: RoomClickListener? = null
    private var targetingSelectedWeapon: Int? = null

    private val selectedCrew: MutableList<AbstractCrew> = ArrayList()

    /**
     * The iPad port's touch affordance: while crew are selected the game
     * auto-pauses and shows the ROOM SELECTION prompt; tapping a room then
     * sends the selected crew there and unpauses. Only active on touch
     * platforms (PlatformSpecific.isTouchUi).
     */
    var roomSelectionMode: Boolean = false
        private set

    /**
     * True while the touch power popup is open: manipulating power
     * auto-pauses the game until the popup is closed.
     */
    val powerPopupOpen: Boolean
        get() = powerPopup != null

    /**
     * How much selected crew are scaled up by while [roomSelectionMode] is
     * active (1 = normal size). Used by Ship.drawInterior.
     */
    fun crewEnlargeScale(crew: AbstractCrew): Float {
        touch?.let { return it.crewScale(crew) }
        return if (roomSelectionMode && crew in selectedCrew) ENLARGED_CREW_SCALE else 1f
    }

    /** The touch layout's HUD and controls (TouchMode); null with the desktop HUD. */
    val touch: TouchHud? = if (TouchMode.enabled) TouchHud(this, game) else null

    internal val touchSelected: MutableList<AbstractCrew> get() = selectedCrew
    internal val touchPotential: MutableList<AbstractCrew> get() = hoveredCrew
    internal var touchSkillsCrew: AbstractCrew?
        get() = skillsHoveredCrew
        set(value) { skillsHoveredCrew = value }
    internal val touchBoxCrew: List<LivingCrew> get() = hsVisibleCrew()
    internal val touchControllableCrew: List<AbstractCrew>
        get() {
            val all = ArrayList(currentFriendlyCrew())
            game.enemy?.let { all.addAll(it.intruders) }
            return all
        }

    /**
     * The ship's own crew as the crew list sees them this frame. Ship.friendlyCrew is rebuilt by a game tick only, so
     * crew who joined while the game was paused (a store, an event, the console) had boxes that took no hover, skills
     * panel or selection until it ran again; the original rebuilds its crew boxes from the ship's crew at once
     * (CrewControl::UpdateCrewBoxes; frame pair u1v-d d-h-crew5: paused, a new crew member's box shows its skills).
     */
    private fun currentFriendlyCrew(): List<AbstractCrew> = ship.crew.filter { it.mode == AbstractCrew.SlotType.CREW }
    internal val touchIsTargeting: Boolean get() = game.clickEvent != null || beamTargeting != null
    /** CrewControl::MouseMove has a selected door only without selected crew and with nothing armed. */
    private val doorSelectable: Boolean get() = selectedCrew.isEmpty() && game.clickEvent == null && beamTargeting == null
    internal val touchArmedIsBeam: Boolean get() = beamTargeting != null ||
        targetingSelectedWeapon?.let { ship.hardpoints.getOrNull(it)?.weapon is BeamBlueprint.BeamInstance } == true
    internal val isEventOpen: Boolean get() = currentWindow is DialogueWindow

    /** The window on top: the pause menu, else the open window. */
    val touchTopWindow: Window? get() = pauseWindow ?: currentWindow
    internal val touchEnginesWarningRed: Boolean get() = ftlButtonRed
    internal val touchHullWarningRed: Boolean get() = hullWarning.isFlashingHigh
    internal val touchScrapRed: Boolean get() = insufficientScrapTimer != 0f && (insufficientScrapTimer / INSUFFICIENT_SCRAP_FLASH_TIME).toInt() % 2 == 0

    internal fun touchClearPowerButtons() = hsPowerButtons.clear()
    internal fun touchDrawCrewBox(g: Graphics, crew: LivingCrew, x: Int, y: Int) = drawCrewBox(g, crew, x, y)

    /** Hyperspace's crew list reorder from the touch layout: [crew] takes the place of the [index]th visible box. */
    internal fun touchCrewMoveToSpot(crew: LivingCrew, index: Int): Boolean = hsCrewMoveToSpot(crew, index)
    internal fun touchChangePower(system: MainSystem, up: Boolean) = changeSystemPower(system, up)
    internal val touchArmedSlot: Int? get() = targetingSelectedWeapon?.takeIf { game.clickEvent === selectWeaponClickEvent || beamTargeting != null }
    internal val touchArmedBeam: Boolean get() = beamTargeting != null ||
        (game.clickEvent === selectWeaponClickEvent && touchArmedIsBeam) || touchArtilleryDrawsLine

    /** An armed beam artillery takes its line in one drag, as a beam weapon does; a pinpoint beam or a room weapon takes a tap. */
    private val touchArtilleryDrawsLine: Boolean get() {
        val weapon = (game.clickEvent as? HsArtilleryRoomListener)?.art?.browserWeapon
        return weapon is BeamBlueprint.BeamInstance && !xyz.znix.xftl.hs.weapons.HsWeapons.isPinpoint(weapon.type)
    }

    /** A tap on a weapon or drone: arm, then aim to fire by itself, then disarm (the same weapon again). */
    internal fun touchSlotClick(system: AbstractSystem, slot: Int) {
        if (system is Drones) {
            droneHotkeyPressed(slot, false)
            return
        }
        // A weapon that lost its power since the last frame is no longer armed (WeaponControl::OnLoop), so the tap powers it.
        disarmUnusableWeapon()
        if (targetingSelectedWeapon == slot && game.clickEvent === selectWeaponClickEvent) {
            if (targetingModifier) onJump() else targetingModifier = true
            return
        }
        weaponHotkeyPressed(slot, false, false)
    }

    internal fun touchSlotPower(system: AbstractSystem, slot: Int, on: Boolean) {
        if (system is Drones) droneHotkeyPressed(slot, !on)
        else weaponHotkeyPressed(slot, !on)
    }

    internal fun touchClickRoom(room: Room) {
        val event = game.clickEvent ?: return
        game.clickEvent = null
        event.roomClicked(room, game.mainGame.gameContainer)
    }

    internal fun touchCancelTargeting() = onJump()

    internal fun touchMoveBeam(canvasX: Int, canvasY: Int) = updateBeamTargeting(canvasX, canvasY)

    /** A second finger down: the placed line slides with the first one. */
    internal fun touchSlideBeam(dx: Int, dy: Int) {
        val beam = beamTargeting ?: return
        val start = beam.startShipPoint as? Point ?: return
        val target = beam.targetShip
        val rooms = target.rooms
        if (!beam.visible || rooms.isEmpty()) return
        val endX = start.x + (beam.length * cos(beam.angle)).roundToInt()
        val endY = start.y + (beam.length * sin(beam.angle)).roundToInt()
        val moveX = TouchBeamSlide.clampAxis(dx, start.x, endX, (rooms.minOf { it.x } + target.offset.x) * ROOM_SIZE, (rooms.maxOf { it.x + it.width } + target.offset.x) * ROOM_SIZE)
        val moveY = TouchBeamSlide.clampAxis(dy, start.y, endY, (rooms.minOf { it.y } + target.offset.y) * ROOM_SIZE, (rooms.maxOf { it.y + it.height } + target.offset.y) * ROOM_SIZE)
        beamTargetingStartPos.x += moveX; beamTargetingStartPos.y += moveY
        start.x += moveX; start.y += moveY
        beam.updateHitRooms()
    }

    internal fun touchFireBeam(): Boolean {
        val beam = beamTargeting ?: return false
        if (!beam.visible || beam.hitRooms.isEmpty() || beam.targetShip.isDead) return false
        targetBeamWeapon()
        return true
    }

    /** Takes back the line being drawn; the weapon stays armed, waiting for a new press. */
    internal fun touchAbortBeam() {
        if (beamTargeting == null) return
        if (hsArtilleryBeam != null) {
            hsArtilleryBeam = null
            onJump()
            return
        }
        beamTargeting = null
        game.clickEvent = selectWeaponClickEvent
    }

    /** The ship being aimed at has gone (it jumped away, or an event replaced it): so has the aim. */
    internal fun touchDropBeamIfTargetGone() {
        val beam = beamTargeting ?: return
        if (beam.targetShip !== game.enemy) {
            hsArtilleryBeam = null
            onJump()
        }
    }

    /** Where the crew member's centre is on the canvas. */
    internal fun touchCrewCentre(crew: AbstractCrew): Point {
        val p = crewScreenPos(crew, game.playerShipOffsetPoint)
        val s = if (crew.room.ship == ship) game.playerShipRenderScale else (touch?.enemyScale ?: 1f)
        return Point(p.x + (ROOM_SIZE / 2 * s).roundToInt(), p.y + (ROOM_SIZE / 2 * s).roundToInt())
    }

    /** The room's centre on the canvas. */
    internal fun touchRoomCentre(room: Room): IPoint {
        val px = (room.x + room.ship.offset.x) * ROOM_SIZE + room.width * ROOM_SIZE / 2
        val py = (room.y + room.ship.offset.y) * ROOM_SIZE + room.height * ROOM_SIZE / 2
        return if (room.ship === ship) game.playerShipRenderToScreen(px, py) else game.enemyShipRenderToScreen(px, py)
    }

    internal fun touchPowerButtonClick(x: Int, y: Int): Boolean = hsPowerButtonClick(x, y)

    /** The lockdown button on a crystal's side panel, at the top of the panel beside its box at [boxY]. */
    internal fun touchLockdownClick(crew: AbstractCrew?, boxX: Int, boxY: Int, x: Int, y: Int): Boolean {
        val crystal = crew as? xyz.znix.xftl.crew.CrewCrystal ?: return false
        if (xyz.znix.xftl.hs.HS.active) return false
        if (x !in boxX + 97 until boxX + 97 + 64 || y !in boxY + 7 until boxY + 7 + 14) return false
        return crystal.activateLockdown()
    }

    internal val touchStatusHull: ITooltipProvider get() = hullTooltip
    internal val touchStatusShields: ITooltipProvider get() = shieldTooltip
    internal val touchStatusFuel: ITooltipProvider get() = fuelTooltip
    internal val touchStatusMissiles: ITooltipProvider get() = missileTooltip
    internal val touchStatusDrones: ITooltipProvider get() = droneTooltip
    internal val touchStatusEvade: ITooltipProvider get() = evasionTooltip
    internal val touchStatusOxygen: ITooltipProvider get() = oxygenTooltip
    internal val touchStatusScrap: ITooltipProvider get() = scrapTooltip
    internal val touchStatusReactor: ITooltipProvider get() = reactorTooltip

    /** Whether any crew member has a station to go back to. */
    internal fun touchReturnToStations(): Boolean = ship.loadCrewPositions()

    /**
     * The hazard icons and DANGER! at the touch layout's spot, centred on [centreX] with their top at [rowY] (block
     * coordinates): the row and the text under it stand in the middle of the spot however many icons there are (a
     * storm's nebula and storm icons either side of it). The flagship's power surge message comes with them, WARNING!'s
     * top at ([surgeX], [surgeY]).
     */
    internal fun touchDrawHazards(g: Graphics, centreX: Int, rowY: Int, surgeX: Int, surgeY: Int) {
        val shift = xyz.znix.xftl.hs.sector.HsSpaceStatus.rowCentreOffset(spaceIconTips().size)
        touchHazardFrameX = TouchMode.hudX + centreX - 690 - shift
        touchHazardRowY = rowY
        touchHazardShift = shift
        g.pushTransform()
        g.translate((centreX - 690 - shift).f, (rowY - 72).f)
        // Hyperspace SPACE_STATUS render event, in the same frame: a script's own hazard icons (Multiverse's
        // environments) follow the touch spot
        val luaSpace = if (HS.luaActive) xyz.znix.xftl.hs.render.HsRenderEvents.pre(xyz.znix.xftl.hs.lua.LuaApi.RE_SPACE_STATUS) else 0
        if (luaSpace >= 0) {
            if (!diagnosticNoHazardRow) drawSpaceIcons(g)
            g.pushTransform()
            g.translate((690 + shift - centreX).f, (72 - rowY).f)
            drawPowerSurge(g, surgeX, surgeY)
            g.popTransform()
        }
        if (HS.luaActive) xyz.znix.xftl.hs.render.HsRenderEvents.post(xyz.znix.xftl.hs.lua.LuaApi.RE_SPACE_STATUS, luaSpace)
        g.popTransform()
    }

    /**
     * The touch layout's hazard countdown (SOLAR FLARE / ION PULSE IMMINENT, ASB TARGET LOCKED): centred on [x], its top
     * at [y] (block coordinates; the game's own spot is (243, 124), under the status bar).
     */
    internal fun touchDrawHazardCountdown(g: Graphics, x: Int, y: Int) = drawHazardCountdown(g, x, y)

    /** How tall the touch countdown and the power surge message are drawn (WARNING! included), for placing them. */
    internal val touchCountdownHeight: Int get() = sunWarning.drawnHeight
    internal val touchSurgeHeight: Int get() = powerSurgeWarning.drawnHeight

    /** How many hazard icons SpaceStatus draws now. */
    internal val touchHazardIcons: Int get() = spaceIconTips().size

    /** Canvas x of the touch hazard row's desktop frame (where the desktop's x 0 is), the row's top and centring shift. */
    private var touchHazardFrameX = 0
    private var touchHazardRowY = 0
    private var touchHazardShift = 0

    /**
     * The tooltip of the hazard icon a finger holds at canvas ([canvasX], [canvasY]) on the touch layout, or null: the
     * icon's hit box (70 x 73 from 5 px left of and 3 px over the icon), and the box hangs still from 20 px under the hit
     * boxes' bottom, 80 px left of the middle of the box the icon had before the row was centred.
     */
    internal fun touchHazardTipAt(canvasX: Int, canvasY: Int): xyz.znix.xftl.rendering.ITooltipProvider? {
        val tips = spaceIconTips()
        val n = tips.size
        if (n == 0) return null
        val x = canvasX - touchHazardFrameX
        val y = canvasY + 72 - touchHazardRowY
        val left = if (n > 2) (2 - n) * 72 else 0
        for ((i, name) in tips.withIndex()) {
            val boxX = 655 + 72 * i + left
            if (x > boxX && x < boxX + 70 && y > 69 && y < 69 + 73) {
                val tip = touchHazardTips.getOrPut(name) { StaticTooltip(game, "tooltip_$name") }
                tip.x = touchHazardFrameX + boxX + 35 + touchHazardShift - 80
                tip.y = 69 + 73 - 72 + 20 + touchHazardRowY
                return tip
            }
        }
        return null
    }

    private val touchHazardTips = HashMap<String, StaticTooltip>()

    /** Checks only: leaves the hazard row (icons and DANGER!) out, to see what it adds to a frame. */
    internal var diagnosticNoHazardRow = false

    /** The touch hazard row's middle on the canvas (the spot the row and DANGER! are centred on), for the checks. */
    internal val diagnosticTouchHazardSpot: Int get() = touchHazardFrameX + 690 + touchHazardShift

    /** The touch hazard row's top on the canvas, for the checks. */
    internal val diagnosticTouchHazardRowY: Int get() = touchHazardRowY

    /** A translated string in a tooltip box held still at ([x], [y]) on the canvas, kept on the screen. */
    internal class StaticTooltip(private val game: InGameState, private val key: String) : StandardTooltip(game) {
        var x = 0
        var y = 0

        /** Where the box was last drawn (x, y, w, h), for the checks. */
        internal val drawn = IntArray(4)

        override fun getText(): String = game.translator[key]

        override fun drawTooltip(g: Graphics, mouseX: Int, mouseY: Int, firstFrame: Boolean, screenWidth: Int, screenHeight: Int) {
            val font = game.getFont("JustinFont11Bold")
            val text = game.translator[key]
            val (w, h) = xyz.znix.xftl.rendering.NativeTooltip.measure(null, font, null, text)
            val bx = x.coerceIn(0, maxOf(0, screenWidth - w))
            val by = y.coerceIn(0, maxOf(0, screenHeight - h))
            drawn[0] = bx; drawn[1] = by; drawn[2] = w; drawn[3] = h
            xyz.znix.xftl.rendering.NativeTooltip.draw(g, null, font, mouseX, mouseY, null, text, null, bx, by, true)
        }
    }

    internal fun touchMoveSelected(room: Room) {
        for (crew in selectedCrew) {
            if (!crew.canBeOrderedToMove) continue
            if (crew.room.ship == room.ship) crew.commandMoveRoom(room)
        }
    }

    internal fun touchHighlightRoom(room: Room?) { game.hoverRoomForTouch(room) }

    internal fun touchRoomOnPlayer(canvasX: Int, canvasY: Int): Room? {
        val p = Point(canvasX, canvasY)
        game.convertScreenToPlayerShip(p)
        ship.screenPosToShipPos(p)
        return ship.shipToRoomPos(p)?.room
    }

    internal fun touchRoomOnEnemy(canvasX: Int, canvasY: Int): Room? {
        val enemy = game.enemy ?: return null
        val p = Point(canvasX, canvasY)
        game.convertScreenToEnemyShip(p)
        enemy.screenPosToShipPos(p)
        return enemy.shipToRoomPos(p)?.room
    }

    private fun nearRoom(s: Ship, p: Point): Boolean = s.rooms.any { r ->
        val x = (r.x + s.offset.x) * ROOM_SIZE
        val y = (r.y + s.offset.y) * ROOM_SIZE
        p.x > x - 40 && p.x < x + r.width * ROOM_SIZE + 40 && p.y > y - 40 && p.y < y + r.height * ROOM_SIZE + 40
    }

    internal fun touchNearPlayerRoom(canvasX: Int, canvasY: Int): Boolean {
        val p = Point(canvasX, canvasY)
        game.convertScreenToPlayerShip(p)
        return nearRoom(ship, p)
    }

    /** The crew hover tooltip's text ([CrewHoverTooltip]) at a canvas point: the player's ship first, then the enemy's. */
    internal fun touchCrewTooltipText(canvasX: Int, canvasY: Int): String {
        val p = Point(canvasX, canvasY)
        game.convertScreenToPlayerShip(p)
        val text = crewTooltipText(ship, p)
        if (text.isNotEmpty()) return text
        val enemy = game.enemy ?: return ""
        p.set(canvasX, canvasY)
        game.convertScreenToEnemyShip(p)
        return crewTooltipText(enemy, p)
    }

    internal fun touchNearEnemyRoom(canvasX: Int, canvasY: Int): Boolean {
        val enemy = game.enemy ?: return false
        val p = Point(canvasX, canvasY)
        game.convertScreenToEnemyShip(p)
        return nearRoom(enemy, p)
    }

    internal fun openUpgrades() = showShipWindow(ShipWindow.Tab.UPGRADES)
    internal fun openStore() = showStoreWindow()

    /** NOT ENOUGH POWER over the touch layout's reactor. */
    internal fun touchDrawNoPower(g: Graphics, reactorTop: Int) {
        noPowerWarning.placeNative(6, reactorTop - 73)
        noPowerWarning.draw(g)
    }

    /** The ship button in a fight: IN DANGER under it, as a click on the desktop's disabled button shows. */
    internal fun touchShipRefused() = inDangerWarning.startFor(WARNING_TIME)

    internal fun touchDrawInDanger(g: Graphics) {
        inDangerWarning.placeNative(647, 66)
        inDangerWarning.draw(g)
    }

    /**
     * A status message of the touch layout's top bar with its pointer line, as the desktop's: [origin] the message's
     * place, [line] the line's points from there, [text] where the top middle of WARNING! sits from there; the message's
     * first line comes 23 px under WARNING!'s baseline (the desktop's hull warning: origin (340, 28), text (97, 33),
     * centre (437, 100)). The touch layout keeps the line short and leads it down past the evade and oxygen box.
     */
    private fun touchPlaceWithLine(w: WarningFlasher, origin: ConstPoint, line: List<ConstPoint>, text: ConstPoint) {
        w.linePoints = line.map { ConstPoint(origin.x + it.x, origin.y + it.y) }
        val lines = w.text.split("\n").size
        w.centre = ConstPoint(origin.x + text.x, origin.y + text.y + 16 + 23 + 18 * (lines - 1))
    }

    /**
     * Starts and stops the hull warning as the status bar does, at the touch layout's spot: under the scrap counter,
     * its line from the hull bar's right end. The status bar draws it last, over its other boxes.
     */
    internal fun touchUpdateHullWarnings(g: Graphics) {
        updateHullWarning()
        touchPlaceWithLine(hullWarning, ConstPoint(366, 4), TOUCH_HULL_LINE, ConstPoint(73, 48))
        hullWarning.draw(g)
    }

    /** The shields warning under the shields box, its line from the box's left edge. */
    internal fun touchUpdateShieldWarning(broken: Boolean, hasShields: Boolean, g: Graphics) {
        if (!hasShields) return
        if (broken) shieldsWarning.startFor(1f) else shieldsWarning.stop()
        touchPlaceWithLine(shieldsWarning, ConstPoint(5, 63), TOUCH_SHIELDS_LINE, ConstPoint(74, 7))
        shieldsWarning.draw(g)
    }

    /**
     * The intruders warning on the touch layout, while intruders are aboard as on the desktop: over the player's ship,
     * at a spot chosen per stock ship (by its blueprint name) so it stays clear of the ship's rooms' middle; other
     * ships get the top left of the ship area.
     */
    internal fun touchUpdateIntrudersWarning(g: Graphics) {
        if (ship.intruders.isNotEmpty()) intrudersWarning.startFor(1f) else intrudersWarning.stop()
        val name = ship.type.name
        val at = TOUCH_INTRUDERS_PLACES.firstOrNull { name.contains(it.first) }?.second ?: TOUCH_INTRUDERS_DEFAULT
        intrudersWarning.placeNative(at.x, at.y)
        intrudersWarning.draw(g)
    }

    /** The touch status bar's messages by name (device checks). */
    internal val touchStatusWarnings: Map<String, WarningFlasher>
        get() = mapOf("hull" to hullWarning, "shields" to shieldsWarning, "oxygen" to oxygenWarning, "intruders" to intrudersWarning)

    /** Whether the low-oxygen warning is at its bright phase (the evade and oxygen box flashes with it). */
    internal fun touchOxygenWarningRed(): Boolean = oxygenWarning.isFlashingHigh

    /** The low-oxygen warning under the evade and oxygen box, drawn over it, its line from the oxygen row. */
    internal fun touchDrawOxygenWarning(g: Graphics) {
        touchPlaceWithLine(oxygenWarning, ConstPoint(222, 50), TOUCH_OXYGEN_LINE, ConstPoint(71, 19))
        oxygenWarning.draw(g)
    }

    /** The auto-pause reason of the running targeting mode (TouchHud). */
    internal fun touchTargetingReason(): Int = when {
        game.clickEvent is MindControlRoomListener -> 4
        teleportMode == true -> 7
        teleportMode == false -> 6
        else -> 5
    }

    private fun updateRoomSelectionMode() {
        if (!PlatformSpecific.INSTANCE.isTouchUi)
            return

        // Leave the mode when there's nothing left to move, or when
        // something else takes over the input (windows, weapon targeting,
        // the teleporter's room picker). Crew stay selected in that case.
        if (selectedCrew.isEmpty() || pauseWindow != null || currentWindow != null ||
            game.clickEvent != null || beamTargeting != null
        ) {
            roomSelectionMode = false
            return
        }

        // Engage whenever crew are selected otherwise - selecting a
        // crewmember is always the start of a move gesture on touch.
        roomSelectionMode = true
    }

    /**
     * The touch power popup (iPad-style): tap a system icon and a small
     * panel opens next to it with big +/- power buttons (and, for weapons
     * and drones, a per-item on/off toggle row). Built from the iPad UI
     * kit art that ships in ftl.dat (img/ipad/systemUI/...).
     */
    private var powerPopup: PowerPopup? = null

    /**
     * The buttons of the systems strip (system icons, weapon/drone boxes
     * and their extra buttons). These live in the strip's own coordinate
     * space, which is scaled up on touch (see [systemsBarScale]) - input
     * for them must go through [toBarSpace].
     */
    private val systemsBarButtons = ArrayList<Button>()

    /** MouseControl's valid flag on the last frame (see the hover beep in the mouse update). */
    private var pointerWasValid = false

    /**
     * The subsystems' buttons: in [buttons] for input, drawn by render with the system boxes, under the weapon and
     * drone boxes.
     */
    private val subSystemButtons = ArrayList<Button>()
    private var subSystemsLabelOrigin: ConstPoint? = null
    private val subSystemsLabelTooltip = FixedDelayedTooltip(game, "subsystems")

    /**
     * How much the systems strip is scaled up. 1 on desktop; on touch the
     * strip grows as far as the widest ship layout allows (see
     * [computeSystemsBarScale]) so the buttons are easier to tap.
     */
    private var systemsBarScale = 1f

    // The subsystems panel's last drawn position - functional state: a
    // change triggers a button rebuild (see render).
    private var lastSubSysBoxX = -1
    private var lastSubSysBoxY = -1

    private fun computeSystemsBarScale() {
        if (!PlatformSpecific.INSTANCE.isTouchUi) {
            systemsBarScale = 1f
            return
        }

        // Replicate the strip walk's advances to find its natural width,
        // then scale up as far as it fits the screen.
        var px = 58
        for (system in ship.mainSystems) {
            px += systemBoxAdvance(system)
        }

        systemsBarScale = 1.5f.coerceAtMost(1250f / px).coerceAtLeast(1f)
    }

    /**
     * The bar's step from this system box to the next. Hyperspace (CreateSystemBoxes, CustomSystems.cpp): the armament
     * slots plus ShipSystem_Extend::xOffset, which scripts may change (defaults 48 weapons/drones, 54 button systems, 36).
     */
    private fun systemBoxAdvance(system: MainSystem): Int {
        val slots = when (system) {
            is Weapons -> ship.weaponSlots!! * 97
            is Drones -> ship.droneSlots!! * 97
            else -> 0
        }
        if (xyz.znix.xftl.hs.HS.active) return slots + xyz.znix.xftl.hs.systems.HsSysExt.of(system).xOffset
        return when {
            system is Weapons || system is Drones -> 48 + slots
            system.insertButtonSpace -> 54
            else -> 36
        }
    }

    private fun toBarSpace(x: Int, y: Int): Pair<Int, Int> = Pair(
        ((x - gdx(HudLayout.Group.SYSTEMS)) / systemsBarScale).toInt(),
        ((y - gdy(HudLayout.Group.SYSTEMS) - height * (1 - systemsBarScale)) / systemsBarScale).toInt()
    )

    private fun barToScreen(x: Int, y: Int): Pair<Int, Int> = Pair(
        (gdx(HudLayout.Group.SYSTEMS) + x * systemsBarScale).toInt(),
        (gdy(HudLayout.Group.SYSTEMS) + height * (1 - systemsBarScale) + y * systemsBarScale).toInt()
    )

    /**
     * Settings > Screen's layout (HudLayout) on the mouse layout: how far [group] is drawn from its own place (zero in
     * Original and on the touch layout, whose TouchHud moves its own groups). The top bar's drawing is moved by it; the
     * buttons, the crew boxes, the system bar and the subsystems are built or mapped at the moved place.
     */
    private fun gdx(group: HudLayout.Group): Int = if (touch == null) HudLayout.dx(group) else 0
    private fun gdy(group: HudLayout.Group): Int = if (touch == null) HudLayout.dy(group) else 0

    /** Hyperspace's More Info button: from its place on the 1280 x 720 frame to the subsystems' corner of this one. */
    private val moreInfoX: Int get() = if (touch == null && HudLayout.on) width - 1280 + gdx(HudLayout.Group.SUBSYSTEMS) else 0
    private val moreInfoY: Int get() = if (touch == null && HudLayout.on) height - 720 + gdy(HudLayout.Group.SUBSYSTEMS) else 0

    /** Where the crew list and the subsystem panel were last drawn (base frame: x, y, w, h), for [reportLayoutExtents]. */
    private val crewListExtent = intArrayOf(0, 140, 120, 200)
    private val subSystemsExtent = intArrayOf(1015, 633, 265, 87)

    /** The mouse layout's groups tell the layout (HudLayout) what they take, on the 1280 x 720 frame. */
    private fun reportLayoutExtents() {
        // the bar space is the frame's height: its bottom is the 1280 x 720 frame's
        val toBase = height - 720
        var right = 300
        // the reactor's bars and each system's bars above its box (9 px a bar), the weapon box's top
        var totalPower = ship.purchasedReactorPower
        ship.backupBattery?.let { totalPower += it.contributedPower }
        var top = minOf(height - 34 - 9 * (totalPower - 1) - 1, weaponBoxY) - 12
        for (b in systemsBarButtons) {
            right = maxOf(right, b.pos.x + b.size.x + 12)
            if (b is SystemPowerButton) top = minOf(top, b.pos.y - 9 * b.system.energyLevels - 12)
        }
        top = (top - toBase).coerceIn(150, 650)
        HudLayout.extent(HudLayout.Group.SYSTEMS, 0, top, right.coerceAtMost(1280), 720 - top)
        val optionsRight = settingsButtonRef?.let { it.pos.x + it.size.x + 7 - gdx(HudLayout.Group.STATUS) } ?: 860
        HudLayout.extent(HudLayout.Group.STATUS, 0, 0, maxOf(510, optionsRight), 140)
        val c = crewListExtent
        HudLayout.extent(HudLayout.Group.CREW, c[0], c[1], c[2], c[3])
        val u = subSystemsExtent
        HudLayout.extent(HudLayout.Group.SUBSYSTEMS, u[0], u[1], u[2], u[3])
        // What Hyperspace adds, by the group it moves with (the arranger tags them; the scripts' drawing: HudLuaMap)
        if (HS.active) {
            val sx = gdx(HudLayout.Group.STATUS); val sy = gdy(HudLayout.Group.STATUS)
            for (b in buttons) if (xyz.znix.xftl.hs.render.HsEventButtons.defOf(b) != null)
                HudLayout.member("event", HudLayout.Group.STATUS, b.pos.x - sx, b.pos.y - sy, b.pos.x - sx + b.size.x, b.pos.y - sy + b.size.y)
            val m = xyz.znix.xftl.hs.render.HsMoreInfo.rect(game)
            // the subsystems' base corner is the 1280 x 720 frame's
            HudLayout.member("more-info", HudLayout.Group.SUBSYSTEMS, m[0], m[1], m[2], m[3])
        }
    }

    /**
     * Test-only (BrowserHudLayoutProbe): the mouse layout's controls by group, each one's hit rectangle in frame
     * coordinates (x, y, w, h) and whether it has the mouse now.
     */
    internal fun diagnosticControls(): List<Triple<String, IntArray, Boolean>> {
        val out = ArrayList<Triple<String, IntArray, Boolean>>()
        fun add(name: String, b: Button) {
            out += Triple(name, intArrayOf(b.pos.x, b.pos.y, (b.size.x * b.renderScale).roundToInt(), (b.size.y * b.renderScale).roundToInt()), b.rawHovered)
        }
        jumpButtonRef?.let { add("status:jump", it) }
        shipButtonRef?.let { add("status:ship", it) }
        storeButtonRef?.let { if (it in buttons) add("status:store", it) }
        settingsButtonRef?.let { add("status:options", it) }
        for (b in systemsBarButtons) {
            if (b is SystemPowerButton) {
                // SystemBox::MouseMove's icon square, pos + 3..22 (bar space)
                val (x, y) = barToScreen(b.pos.x + 3, b.pos.y + 3)
                out += Triple("systems:" + b.system.codename, intArrayOf(x, y, 20, 20), b.rawHovered)
            } else if (b is WeaponDroneButton && !b.empty) {
                val (x, y) = barToScreen(b.pos.x, b.pos.y)
                out += Triple("systems:slot" + b.slotNumber + ":" + (b.ownerSystem?.codename ?: ""), intArrayOf(x, y, b.size.x, b.size.y), b.rawHovered)
            }
        }
        for (b in subSystemButtons) if (b is SystemPowerButton)
            out += Triple("subsystems:" + b.system.codename, intArrayOf(b.pos.x + 3, b.pos.y + 3, 20, 20), b.rawHovered)
        for ((i, crew) in hsVisibleCrew().withIndex())
            out += Triple("crew:$i", intArrayOf(crewX + 1, crewBaseY + i * CREW_BOX_SPACING + 1, CREW_BOX_WIDTH - 1, CREW_BOX_HEIGHT - 1), crew in hoveredCrew)
        return out
    }

    /** The shifts the buttons were last built with. */
    private val builtShifts = IntArray(8)

    private fun layoutShiftsChanged(): Boolean {
        var changed = false
        for ((i, group) in LAYOUT_GROUPS.withIndex()) {
            val x = gdx(group)
            val y = gdy(group)
            if (builtShifts[2 * i] != x || builtShifts[2 * i + 1] != y) changed = true
            builtShifts[2 * i] = x
            builtShifts[2 * i + 1] = y
        }
        return changed
    }

    /** Draws [body] moved by [group]'s shift, the mouse moved back to match (the top bar's own hover checks). */
    private inline fun inGroup(g: Graphics, group: HudLayout.Group, body: () -> Unit) {
        val sx = gdx(group)
        val sy = gdy(group)
        if (sx == 0 && sy == 0) {
            body()
            return
        }
        g.pushTransform()
        g.translate(sx.f, sy.f)
        mousePos.x -= sx
        mousePos.y -= sy
        try {
            body()
        } finally {
            mousePos.x += sx
            mousePos.y += sy
            g.popTransform()
        }
    }

    private fun togglePowerPopup(system: MainSystem, anchor: IPoint) {
        powerPopup = when {
            powerPopup?.system === system -> null
            else -> {
                // The button's position is in the scaled bar space; the
                // popup draws in screen space.
                val (sx, sy) = barToScreen(anchor.x, anchor.y)
                PowerPopup(system, ConstPoint(sx, sy))
            }
        }
    }

    private fun updatePowerPopup() {
        // An armed weapon's room-tap listener also lives in game.clickEvent,
        // but it must NOT dismiss the popup - otherwise the popup closes
        // instantly whenever a weapon is armed. The popup is modal while
        // open, so the weapon simply can't fire until it's closed.
        val weaponArmedClickEvent =
            game.clickEvent != null && game.clickEvent === selectWeaponClickEvent

        if (powerPopup != null && (pauseWindow != null || currentWindow != null ||
            (game.clickEvent != null && !weaponArmedClickEvent) || beamTargeting != null)
        ) {
            powerPopup = null
        }
    }

    /**
     * Route a mouse click to the open popup. Returns false if no popup is
     * open. Any click while a popup is open is consumed: inside it hits
     * the +/- or item toggle buttons, outside it just closes the popup.
     */
    private fun popupClick(button: Int, x: Int, y: Int): Boolean {
        val popup = powerPopup ?: return false

        if (!popup.contains(x, y)) {
            powerPopup = null
            return true
        }

        popup.clickAt(button, x, y)
        return true
    }

    private data class PopupRect(val x: Int, val y: Int, val w: Int, val h: Int) {
        fun contains(px: Int, py: Int) = x <= px && px < x + w && y <= py && py < y + h
    }

    private inner class PowerPopup(val system: MainSystem, anchor: IPoint) {
        private val scale = 1.5f
        private val pad = (8 * scale).toInt()
        private val bigButton = (56 * scale).toInt()
        private val barScale = 1f
        private val barSize = (26 * barScale).toInt()
        private val toggleSize = (48 * scale).toInt()
        private val itemGap = (6 * scale).toInt()
        private val rowGap = (8 * scale).toInt()

        private val itemButtons: List<WeaponDroneButton> =
            buttons.filterIsInstance<WeaponDroneButton>()
                .filter { it.ownerSystem === system && !it.empty }
                .sortedBy { it.pos.x }

        private val hasItems = system is Weapons || system is Drones

        // Layout, top to bottom: the +/- buttons, then the energy bar at
        // 2x, then (weapons/drones only) the per-item power toggles.
        //
        // drawIconAndPower draws its icon from (x-19, y-19) and stacks the
        // power bars UPWARD from (x+5, y-5) at ~9px per bar, so the row is
        // sized for the system's full bar stack and the draw call is offset
        // to land everything inside the panel.
        private val barStack = system.energyLevels * 10
        private val barContentH = 39 + barStack
        private val barRowHeight = barContentH * 2
        private val barRowWidth = 80
        private val buttonsWidth = bigButton * 2 + (8 * scale).toInt()
        private val itemsWidth =
            if (hasItems) itemButtons.size * (toggleSize + itemGap) - itemGap else 0
        private val contentWidth = maxOf(buttonsWidth, barRowWidth, itemsWidth)
        private val width = contentWidth + pad * 2
        private val height = pad + bigButton + rowGap + barRowHeight +
                (if (hasItems) rowGap + toggleSize else 0) + pad

        private val x = (anchor.x + 26 + 10).coerceAtMost(1280 - width - 4)
        private val y = anchor.y.coerceIn(4, 720 - height - 4)

        private val buttonsStartX = x + (width - buttonsWidth) / 2
        private val downRect = PopupRect(buttonsStartX, y + pad, bigButton, bigButton)
        private val upRect = PopupRect(buttonsStartX + bigButton + (8 * scale).toInt(), y + pad, bigButton, bigButton)
        private val barX = x + (width - barRowWidth) / 2
        private val barY = y + pad + bigButton + rowGap
        private val itemRects = itemButtons.mapIndexed { i, _ ->
            PopupRect(
                x + (width - itemsWidth) / 2 + i * (toggleSize + itemGap),
                barY + barRowHeight + rowGap, toggleSize, toggleSize
            )
        }

        fun contains(px: Int, py: Int) =
            x <= px && px < x + width && y <= py && py < y + height

        fun clickAt(button: Int, px: Int, py: Int) {
            when {
                upRect.contains(px, py) -> changeSystemPower(system, true)
                downRect.contains(px, py) -> changeSystemPower(system, false)
                else -> itemRects.forEachIndexed { i, rect ->
                    if (!rect.contains(px, py))
                        return@forEachIndexed

                    // Tap toggles: powered items switch off, off items on.
                    itemButtons.getOrNull(i)?.popupTogglePower()
                }
            }
        }

        fun draw(g: Graphics) {
            // Panel background + border (tooltip style)
            g.colour = Colour(0f, 0f, 0f, 0.85f)
            g.fillRect(x.f, y.f, width.f, height.f)
            g.colour = Colour(1f, 1f, 1f, 0.5f)
            g.drawRect(x.f, y.f, width.f, height.f)

            // +/- buttons from the iPad UI kit; dimmed at the limits
            val upImg = game.getImg(
                if (system.powerSelected < system.powerAvailable) "img/ipad/systemUI/button_tele_up_on.png"
                else "img/ipad/systemUI/button_tele_up_off.png"
            )
            val downImg = game.getImg(
                if (system.powerSelected > 0) "img/ipad/systemUI/button_tele_down_on.png"
                else "img/ipad/systemUI/button_tele_down_off.png"
            )
            upImg.draw(upRect.x.f, upRect.y.f, upRect.w.f, upRect.h.f)
            downImg.draw(downRect.x.f, downRect.y.f, downRect.w.f, downRect.h.f)

            // The system's own icon + power bars, scaled up 2x. The draw
            // call is offset so the icon (drawn from x-19,y-19) and the
            // upward-stacking bars land inside the row.
            g.pushTransform()
            g.translate(barX.f, barY.f)
            g.scale(barScale, barScale)
            system.drawIconAndPower(game, g, true, true, false, 19, barStack + 24)
            g.popTransform()

            // Per-item power toggles for weapons/drones
            itemRects.forEachIndexed { i, rect ->
                val item = itemButtons.getOrNull(i) ?: return@forEachIndexed
                val img = game.getImg(
                    if (item.isPowered) "img/ipad/systemUI/button_weaponpower_on.png"
                    else "img/ipad/systemUI/button_weaponpower_off.png"
                )
                img.draw(rect.x.f, rect.y.f, rect.w.f, rect.h.f)
            }
        }
    }
    private val hoveredCrew: MutableList<AbstractCrew> = ArrayList()
    private var skillsHoveredCrew: AbstractCrew? = null

    private val buttons = ArrayList<Button>()

    /**
     * The mouse layout's top row in [buttons]: the jump button (with the FTL_BUTTON render event), Hyperspace's event
     * buttons, the ship, store and options buttons, which [renderTopRow] draws before the target box.
     */
    private val topRow = ArrayList<Button>()

    /** Diagnostics (round 14 UI probe): the open windows and the Hyperspace event queue. */
    val diagnosticWindows: String get() = "window=${currentWindow?.javaClass?.simpleName} pause=${pauseWindow?.javaClass?.simpleName} queue=${xyz.znix.xftl.hs.events.HsEvents.eventQueue.joinToString(",") { it.event }}"

    /** Diagnostics (round 14 UI probe): the HUD buttons as class@x,y,w,h/disabled/hovered/obstructed. */
    val diagnosticButtons: String get() = buttons.joinToString(" ") {
        "${it.javaClass.simpleName}@${it.pos.x},${it.pos.y},${it.size.x},${it.size.y}/${it.disabled}/${it.hovered}/${it.mouseObstructed}"
    }

    /**
     * The currently shown window. When a window is shown, the main UI is darkened, buttons are locked
     * and all input is sent to the window.
     */
    private var currentWindow: Window? = null
        set(value) {
            field = value
            value?.let { positionMenuWindow(it) }
        }

    /**
     * The currently-open pause or options menu.
     *
     * This is handled separately from all other windows, since it can
     * be opened on top of them.
     */
    private var pauseWindow: Window? = null
        set(value) {
            field = value
            value?.let { positionMenuWindow(it) }
        }

    /** False while a confirmation prompt is open over the pause menu (Hyperspace's MenuScreen hook checks confirmDialog.bOpen). */
    fun isPauseWindowOnTop(w: Window) = pauseWindow === w

    private fun positionMenuWindow(window: Window) {
        val container = game.mainGame?.gameContainer ?: return
        InfoStack.screenOverride?.let { window.placeIn(it[0], it[1]); return }
        window.placeIn(container.width, container.height)
    }

    private val hullWarningLines = listOf(
        ConstPoint(361, 51),
        ConstPoint(393, 82),
        ConstPoint(482, 82)
    )
    // ShipStatus::OnInit (1.6.14 0x552c50): one hull WarningMessage, 6 s, flashing, its text set by ShipStatus::OnLoop.
    private val hullWarning = WarningFlasher(game, ConstPoint(437, 100), "warning_hull_25", true, hullWarningLines, sound = "warning")
    private var hullWarningLoops = false

    /**
     * ShipStatus::OnLoop (HS 1.6.9 0x53a3d0): a hull falling to 75 %, 50 % or 25 % of its maximum or below sets the
     * message's text and starts it; WarningMessage::Start (1.6.14 0x5d7a50) does nothing while it runs, so a second
     * fall within the 6 s only changes the text (native frame pair u1v-e e-hull10: nothing shown 6 s after the fall
     * below 75 %, though the hull fell below 50 % on the way). Below 25 % it loops until a repair lifts the hull above
     * 25 %, which stops whatever message runs.
     */
    private fun updateHullWarning() {
        val last = lastHealth
        val now = ship.health
        lastHealth = now
        val max = ship.maxHealth.f
        fun crossed(t: Float) = now <= t * max && last > t * max
        fun start(key: String) {
            hullWarning.setText(key)
            if (!hullWarning.isRunning) hullWarning.startFor(HULL_WARNING_TIME)
        }
        if (last < 0) {
            // The first frame of a ship already below a quarter keeps the critical warning, as before
            if (now <= 0.25f * max) { hullWarningLoops = true; start("warning_hull_25") }
        } else if (now < last) {
            when {
                crossed(0.25f) -> { start("warning_hull_25"); hullWarningLoops = true }
                crossed(0.5f) -> { hullWarningLoops = false; start("warning_hull_50") }
                crossed(0.75f) -> { hullWarningLoops = false; start("warning_hull_75") }
            }
        } else if (last < now && now > 0.25f * max) {
            hullWarningLoops = false
            hullWarning.stop()
        }
        if (hullWarningLoops) hullWarning.loopWhile(true)
    }

    private val oxygenWarningLines = listOf(
        ConstPoint(99, 137),
        ConstPoint(116, 170),
        ConstPoint(216, 170)
    )
    private val oxygenWarning = WarningFlasher(
        game, ConstPoint(167, 188),
        "warning_oxygen", true, oxygenWarningLines, alwaysOn = true, sound = "warning"
    )

    private val shieldsWarning = WarningFlasher(
        game, ConstPoint(204, 132), "warning_shields", true,
        listOf(
            ConstPoint(129, 93),
            ConstPoint(151, 114),
            ConstPoint(250, 114)
        ),
        sound = "warning"
    )

    // ShipStatus's looping intruder WarningMessage (0x00552c50): red, centred, drawn
    // 120px further left while an enemy ship is present (0x005579a0).
    private val intrudersWarning = WarningFlasher(game, ConstPoint(851, 270), "warning_intruders", true, underline = true, sound = "warning")

    private val sunWarning = WarningFlasher(
        game, ConstPoint(825, 64), "warning_solar_flare", false, alwaysOn = true
    )
    private val pulsarWarning = WarningFlasher(
        game, ConstPoint(825, 64), "warning_ion_pulse", false, alwaysOn = true
    )
    // SpaceStatus's environment message also reads ASB TARGET LOCKED! (0x005017f0), at the same spot.
    private val asbWarning = WarningFlasher(
        game, ConstPoint(825, 64), "warning_pds_locked", false, alwaysOn = true
    )

    // SpaceStatus's power surge message (0x005005d0): at its position (690, 72) plus (2, 12), with
    // WARNING!, looping while the flagship's surge is under 5 s away (BossShip::IncomingFire 0x00406140).
    private val powerSurgeWarning =
        WarningFlasher.atNative(game, 692, 84, "warning_power_surge", true, GlowColour.RED, flash = true, sound = "surgeWarning")

    // SystemControl's NOT ENOUGH POWER (0x004c9380, drawn by 0x004c7530): left-aligned 6 px in and 73 px
    // over the top reactor bar, flashing for 2.31 s after a power-up the reactor can't supply.
    private val noPowerWarning =
        WarningFlasher.atNative(game, 6, 0, if (TouchMode.enabled) "warning_no_power_ipad" else "warning_no_power", false, GlowColour.WHITE, flash = true, centred = false)

    // SystemBox's REQUIRES SYSTEM UPGRADE (0x004dad30): the shields box, 5 px right of it and 111 px over its
    // power button, for 2 s after a click on the last bar of an odd level (0x004da730).
    private val shieldUpgradeWarning =
        WarningFlasher.atNative(game, 0, 0, "warning_needs_upgrade", false, GlowColour.WHITE, flash = false, centred = false)
    private var shieldBoxPos: IPoint? = null

    // WeaponControl's (0x00569b30) and DroneControl's (0x0054e9e0) messages, centred around a spot relative to
    // their box, for 2 s. The system-power one is re-texted for the reason (0x0054e080).
    private val noMissilesWarning =
        WarningFlasher.atNative(game, 0, 0, "warning_no_missiles", false, GlowColour.WHITE, flash = false)
    private val weaponPowerWarning =
        WarningFlasher.atNative(game, 0, 0, "warning_no_system_power", false, GlowColour.WHITE, flash = false)
    private val noDronesWarning =
        WarningFlasher.atNative(game, 0, 0, "warning_no_drones", false, GlowColour.WHITE, flash = false)
    private val noEnemyShipWarning =
        WarningFlasher.atNative(game, 0, 0, "warning_no_enemy_ship", false, GlowColour.WHITE, flash = false)
    private val dronePowerWarning =
        WarningFlasher.atNative(game, 0, 0, "warning_no_system_power", false, GlowColour.WHITE, flash = false)
    private var weaponBoxXForWarnings: Int? = null

    // Hyperspace (CustomWeapons.cpp, WeaponControl constructor): "warning_shot_limit" at (203, -25) from the weapon
    // box, shown by SelectArmament for a powered weapon past its <shotLimit>. Built only in Hyperspace sessions.
    private val shotLimitWarning: WarningFlasher? =
        if (xyz.znix.xftl.hs.HS.active) WarningFlasher.atNative(game, 0, 0, "warning_shot_limit", false, GlowColour.WHITE, flash = false) else null
    private var droneBoxXForWarnings: Int? = null

    // CommandGui's IN DANGER (0x00532090): centred over the ship button, for 2 s after a click on it while
    // it's disabled outside the tutorial (0x00535a20).
    private val inDangerWarning =
        WarningFlasher.atNative(game, 662, 6, "warning_in_danger", false, GlowColour.RED, flash = false)

    // FTLButton's ENGINES CRITICAL (0x00558690): a lined message from the button's spot plus (78, 86), looping
    // while the engines have no health left (0x00559650).
    private val enginesWarningLines = listOf(Point(0, 0), Point(0, 0), Point(0, 0))
    private val enginesWarning = WarningFlasher(game, ConstPoint(0, 0), "warning_engine", true, enginesWarningLines, sound = "warning")
    private var jumpButtonRef: Buttons.JumpButton? = null
    internal val jumpButton: Buttons.JumpButton? get() = jumpButtonRef
    private var shipButtonRef: Buttons.ShipButton? = null
    private var storeButtonRef: Button? = null
    private var settingsButtonRef: Button? = null

    /**
     * The buttons of the desktop HUD the touch layout has no control of its own for (TouchExtras): Hyperspace's event
     * buttons, the crew list's page arrows, anything a later feature adds to the top bar.
     */
    /** The desktop HUD's jump, ship, store and options buttons (null where there is none), for the touch layout's pointers. */
    internal val touchDesktopButtons: List<Button?> get() = listOf(jumpButtonRef, shipButtonRef, storeButtonRef, settingsButtonRef)

    internal val touchForeignButtons: List<Button>
        get() = buttons.filter { it !== jumpButtonRef && it !== shipButtonRef && it !== storeButtonRef && it !== settingsButtonRef }

    private var touchCrewMaxPage = 0
    // The crew list's state is not set up yet while the first list is built (init).
    private var touchButtonsReady = false
    /** HsEventButtons.version the top bar was built for. */
    private var hsEventButtonsVersion = 0
    private var hsEventHideSig = 0

    /** The HUD warnings by name, for the parity checks. */
    internal val diagnosticWarnings: Map<String, WarningFlasher>
        get() = mapOf(
            "noPower" to noPowerWarning, "shieldUpgrade" to shieldUpgradeWarning,
            "noMissiles" to noMissilesWarning, "weaponPower" to weaponPowerWarning,
            "noDrones" to noDronesWarning, "noEnemyShip" to noEnemyShipWarning, "dronePower" to dronePowerWarning,
            "inDanger" to inDangerWarning, "engines" to enginesWarning, "powerSurge" to powerSurgeWarning
        )

    /** True while the FTL button shows its red base: the engine warning is running and in its bright half. */
    val ftlButtonRed: Boolean get() = enginesWarning.isFlashingHigh

    // SpaceStatus's hazard icons: their hover rectangles (0x00501df0) show these tooltips.
    private val hazardTooltips = HashMap<String, FixedDelayedTooltip>()
    private val dangerFont by lazy { xyz.znix.xftl.rendering.NativeFonts.font(game::getFont, 52) }

    private val hullTooltip = FixedStandardTooltip(game, "tooltip_hull")
    private val scrapTooltip = FixedStandardTooltip(game, "tooltip_scrapCount")
    private val fuelTooltip = FixedStandardTooltip(game, "tooltip_fuelCount")
    private val missileTooltip = FixedStandardTooltip(game, "tooltip_missileCount")
    private val droneTooltip = FixedStandardTooltip(game, "tooltip_droneCount")
    private val shieldTooltip = FixedStandardTooltip(game, "tooltip_shieldDisplay")
    private val evasionTooltip = FixedStandardTooltip(game, "tooltip_evadeDisplay")
    private val oxygenTooltip = FixedStandardTooltip(game, "tooltip_oxygenDisplay")

    private var lastHealth: Int = -1

    val isWindowOpen: Boolean get() = currentWindow != null || pauseWindow != null
    val isGameOverOpen: Boolean get() = currentWindow is GameOverWindow

    /** The arrival's event box, open but not shown until the fly-in is over (see InGameState's location switch). */
    private val arrivalHidden: Boolean get() = game.isArrivalHold && currentWindow is DialogueWindow

    /**
     * CommandGui::RenderStatic (0x00535070) tints the whole scene by 0.15 while a
     * full-focus window is open (not the event ChoiceBox), then lifts the tint for
     * ShipStatus unless the menu, options, game over or leave-crew dialog is open.
     */
    val sceneTint: Colour
        get() = if (pauseWindow != null || (currentWindow != null && currentWindow !is DialogueWindow))
            FOCUS_TINT else Colour.white
    val statusTint: Colour
        get() = if (pauseWindow != null || currentWindow is GameOverWindow || currentWindow is ConfirmationWindow)
            FOCUS_TINT else Colour.white
    val tutorialSelectedCrewCount: Int get() = selectedCrew.size
    val tutorialMapOpen: Boolean get() = currentWindow is JumpWindow
    val tutorialJumpWindow: JumpWindow? get() = currentWindow as? JumpWindow
    val tutorialShipWindow: ShipWindow? get() = currentWindow as? ShipWindow
    private val tutorialVisuals get() = game.mainGame?.takeIf { it.currentState === game }?.tutorialAdapter?.visuals
    val tutorialWeaponFlashSlot: Int get() = tutorialVisuals?.weaponSlot ?: -1
    fun tutorialWeaponFlashAlpha(slot: Int): Float = tutorialVisuals?.weaponAlpha(slot) ?: 0f
    /** An event box on screen (the arrival's, opened at the location switch, shows after the fly-in). */
    val tutorialDialogueOpen: Boolean get() = currentWindow is DialogueWindow && !arrivalHidden
    val diagnosticDialogue: DialogueWindow? get() = currentWindow as? DialogueWindow
    val hsDiagnosticWindow: Window? get() = currentWindow
    val tutorialOverlayOpen: Boolean get() = pauseWindow != null
    val pendingUpgradeActions: Set<ftl.browser.BrowserAchievementProgress.Action>
        get() = (currentWindow as? ShipWindow)?.pendingUpgradeActions ?: emptySet()
    // the arrival's box is not on screen until the fly-in is over (arrivalHidden)
    private val diagnosticActiveWindow: Window? get() = (pauseWindow ?: currentWindow?.takeUnless { arrivalHidden }).let {
        (it as? OptionsWindow)?.diagnosticActiveWindow ?: it
    }
    val diagnosticNotice: String get() = ((pauseWindow ?: currentWindow) as? OptionsWindow)?.diagnosticNotice ?: "null"
    val diagnosticWindow: String get() = if ((pauseWindow as? PauseWindow)?.helpOpen == true) "ControlsHelp"
        else diagnosticActiveWindow?.javaClass?.simpleName ?: "game"
    val diagnosticPauseWindow: Window? get() = pauseWindow

    /** Tests (HudLayout checks): the pause menu closed as its Continue would. */
    internal fun diagnosticClosePause() { pauseWindow = null }
    val diagnosticOpenShipWindow: ShipWindow? get() = currentWindow as? ShipWindow
    val diagnosticWindowBounds: String get() = diagnosticActiveWindow?.let {
        "{\"x\":${it.position.x},\"y\":${it.position.y},\"width\":${it.size.x},\"height\":${it.size.y},\"scale\":${it.renderScale}}"
    } ?: "null"
    val diagnosticConfirmation: String get() = ((pauseWindow ?: currentWindow) as? ConfirmationWindow)?.diagnosticState ?: "null"
    /** The open window's buttons and the top bar's Ship and Options buttons, where they take a click, whether a weapon or system waits for a room, the enemy rooms' centres (tests/click-through.mjs). */
    val diagnosticClickTargets: String get() {
        fun bounds(button: Button?) = if (button == null) "null"
            else "{\"x\":${button.pos.x},\"y\":${button.pos.y},\"width\":${button.size.x},\"height\":${button.size.y}}"
        val window = (pauseWindow ?: currentWindow)?.buttons.orEmpty().joinToString(",", "[", "]") { bounds(it) }
        return "{\"windowButtons\":$window,\"shipButton\":${bounds(shipButtonRef)},\"settingsButton\":${bounds(settingsButtonRef)}," +
            "\"armed\":${game.clickEvent != null},\"enemyRooms\":" + (game.enemy?.rooms.orEmpty().joinToString(",", "[", "]") {
                val p = game.enemyShipRenderToScreen(it.pixelCentre.x, it.pixelCentre.y)
                "{\"id\":${it.id},\"x\":${p.x},\"y\":${p.y}}"
            }) + "}"
    }
    val diagnosticArmaments: String get() {
        fun bounds(button: Button) = "{\"x\":${button.pos.x},\"y\":${button.pos.y},\"width\":${button.size.x},\"height\":${button.size.y}}"
        val autofire = buttons.filterIsInstance<AutofireButton>().firstOrNull()
        val slots = systemsBarButtons.filterIsInstance<WeaponDroneButton>()
            .filter { it.ownerSystem === ship.weapons }.joinToString(",") { bounds(it) }
        return "{\"autofire\":${autofire?.let { bounds(it) } ?: "null"},\"tooltip\":${ftl.browser.BrowserDebug.quote(if (autofire?.hovered == true) autofire.tooltipText else null)},\"slots\":[$slots]}"
    }
    val confirmationWindow get() = (pauseWindow ?: currentWindow) as? ConfirmationWindow
    val gameOverWindow get() = currentWindow as? GameOverWindow
    val strandedPlayerCrewCount: Int get() = game.enemy?.crew?.count {
        it is LivingCrew && it.ownerShip === ship && it.health > 0f
    } ?: 0
    // ArmamentControl's drag (+0x70 index, +0x78 dragging, 0x56ef40/0x56f750/0x56fab0): the
    // weapon or drone slot being dragged, the system it belongs to, where the press was, and
    // the anchor the dragged box is drawn relative to (box position + mouse - anchor).
    private var weaponDragSource: Int? = null
    private var weaponDragSystem: MainSystem? = null
    private var weaponDragStart = ConstPoint.ZERO
    private var weaponDragAnchor = ConstPoint.ZERO
    private var weaponDragMoved = false
    private var targetingModifier = false

    private fun armamentButtonAt(x: Int, y: Int): WeaponDroneButton? {
        val (bx, by) = toBarSpace(x, y)
        return systemsBarButtons.filterIsInstance<WeaponDroneButton>().firstOrNull {
            it.ownerSystem != null && (it.ownerSystem === ship.weapons || it.ownerSystem === ship.drones) && it.contains(bx, by)
        }
    }

    /** Hyperspace Lua ArmamentBox::mouseHover / selected of player weapon box [slot]. */
    fun hsWeaponBoxHovered(slot: Int): Boolean = armamentButton(ship.weapons, slot)?.hovered == true
    fun hsWeaponBoxSelected(slot: Int): Boolean = targetingSelectedWeapon == slot

    /** WeaponControl::armedSlot: the weapon slot being aimed, -1 for none. */
    val hsArmedSlot: Int get() = targetingSelectedWeapon ?: -1

    private fun armamentButton(system: MainSystem?, slot: Int): WeaponDroneButton? =
        systemsBarButtons.filterIsInstance<WeaponDroneButton>().firstOrNull { it.ownerSystem === system && it.slotNumber == slot }

    fun cancelDrag() { weaponDragSource = null; weaponDragSystem = null; weaponDragMoved = false }

    /**
     * ArmamentControl's mouse move (0x56f750): the drag starts once the mouse is 7px (Point::Distance)
     * from the press, and while dragging the box swaps places at once with any other filled slot the
     * mouse enters; empty slots are never drop targets. The anchor moves with the swap so the box
     * keeps following the mouse.
     */
    private fun updateArmamentDrag(x: Int, y: Int) {
        val source = weaponDragSource ?: return
        val system = weaponDragSystem ?: return
        if (!weaponDragMoved) {
            val dx = x - weaponDragStart.x
            val dy = y - weaponDragStart.y
            if (dx * dx + dy * dy < 49)
                return
            weaponDragMoved = true
        }
        val target = armamentButtonAt(x, y) ?: return
        if (target.ownerSystem !== system || target.slotNumber == source || target.empty)
            return
        val from = armamentButton(system, source) ?: return
        val fromPos = from.pos
        val targetPos = target.pos
        val targetSlot = target.slotNumber
        val swapped = when (system) {
            is Weapons -> system.swapSlots(source, targetSlot)
            is Drones -> system.swapSlots(source, targetSlot)
            else -> false
        }
        if (!swapped)
            return
        weaponDragAnchor = ConstPoint(
            weaponDragAnchor.x + ((targetPos.x - fromPos.x) * systemsBarScale).toInt(),
            weaponDragAnchor.y + ((targetPos.y - fromPos.y) * systemsBarScale).toInt()
        )
        weaponDragSource = targetSlot
    }

    /** True while [button] is the armament box being dragged (drawn under the mouse, not in its slot). */
    private fun isDraggedArmament(button: Button): Boolean =
        weaponDragMoved && button is WeaponDroneButton && button.ownerSystem === weaponDragSystem &&
            button.slotNumber == weaponDragSource

    fun dronesSlotsChanged() {
        updateButtons()
    }

    fun weaponSlotsChanged(from: Int, to: Int) {
        val armed = targetingSelectedWeapon
        if (armed == from || armed == to) {
            val replacement = if (armed == from) to else from
            targetingSelectedWeapon = replacement
            if (beamTargeting != null) beamTargeting!!.weaponNumber = replacement
            else if (game.clickEvent === selectWeaponClickEvent) weaponHotkeyPressed(replacement, false, targetingModifier)
        }
        updateButtons()
    }

    // ShipStatus::LinkShip (native 1.6.14 0x550330) caches the counters when linking a ship.
    private val lastResources = ResourceSet().apply {
        fuel = ship.fuelCount
        missiles = ship.missilesCount
        droneParts = ship.dronesCount
        scrap = ship.scrap
    }
    private val resourceDeltaAnimations = ArrayList<ResourceDeltaText>()

    private var crewSelectionRectangle: Pair<ConstPoint, Point>? = null

    /**
     * CrewControl's mouse points, as Hyperspace's Lua reads and writes them (firstMouse, currentMouse, worldFirstMouse,
     * worldCurrentMouse). The constructor starts the screen points at (-1,-1) and the ship ones at
     * Point() (INT_MIN + 1 twice); a left press on the game sets the first and current points ([mouseClick]), each frame
     * the current ones to the mouse ([updateUI]). Ship points are the screen point less the player ship's position
     * (CommandGui::GetWorldCoordinates).
     */
    @JvmField val hsFirstMouse = xyz.znix.xftl.hs.lua.PointValue(-1, -1)
    @JvmField val hsCurrentMouse = xyz.znix.xftl.hs.lua.PointValue(-1, -1)
    @JvmField val hsWorldFirstMouse = xyz.znix.xftl.hs.lua.PointValue(Int.MIN_VALUE + 1, Int.MIN_VALUE + 1)
    @JvmField val hsWorldCurrentMouse = xyz.znix.xftl.hs.lua.PointValue(Int.MIN_VALUE + 1, Int.MIN_VALUE + 1)

    /**
     * DroneControl's boxes as its last OnLoop left them: DroneControl::OnLoop hands box i the drone
     * system's i-th drone, and SelectArmament works on the box's drone, so a drone added since the last UI
     * loop has no box yet and a script's SelectArmament for it does nothing (sweep-crew oracle o9-o11).
     */
    private var hsDroneBoxes: List<Drones.DroneInfo> = emptyList()
    private val isCrewSelectionPoint: Boolean
        get() = crewSelectionRectangle?.let { it.first.distToSq(it.second) < SELECTION_BOX_SIZE } ?: false

    // Non-null when the player is aiming a beam weapon
    private var beamTargeting: SelectedTarget.BeamAim? = null
        set(value) {
            field = value

            // Show the aiming-in-progress beam on the enemy ship
            ship.weapons?.selectedTargets?.beamAiming = value
        }
    private val beamTargetingStartPos = Point(0, 0)

    // Set by render
    private var width: Int = 500
    private var height: Int = 500

    // The last position of the cursor. Try to avoid using this if possible, there's
    // usually a better way to do stuff with a button.
    private val mousePos = Point(0, 0)
    private val reactorTooltip = FixedDelayedTooltip(game, "tooltip_powerTotal")
    private val crewTooltip = CrewHoverTooltip()

    // The time remaining on the insufficient scrap flash animation
    private var insufficientScrapTimer: Float = 0f

    // If true, buttons that are tightly intertwined with the rest of the UI
    // (for example, the weapon and drone buttons) will be re-populated.
    private var updatingButtons = false

    // The longest time it takes to charge a weapon - this is used for drawing
    // the weapon charge bars.
    private var maxWeaponChargeTime: Float = 1f

    // The position of the weapons box
    val weaponBoxY get() = height - 113

    // Whether or not we've previously seen a store UI at this sector.
    // This is used to auto-open the store when the dialogue is finished.
    private var storeAlreadyOpened = false

    private val crewX: Int get() = 10 + gdx(HudLayout.Group.CREW)
    private var crewBaseY: Int = 0 // Set while rendering
    private var lastCrewCount: Int = 0

    // Set when the player has selected the AUTOFIRE button: the next
    // weapon taps toggle that weapon's autofire (touch-friendly flow).

    // These time the message that shows up for a second when you save/restore
    // your crew positions.
    private var saveCrewPosMessageTimer: Float = 0f
    private var saveCrewPosMessageText: String = ""
    val diagnosticCrewMessage: String get() = saveCrewPosMessageText

    /**
     * If the user is selecting a room to teleport to/from, this is non-null.
     * True if sending crew to an enemy ship, false if receiving.
     */
    val teleportMode: Boolean? get() = (game.clickEvent as? TeleportRoomListener)?.send

    val isSelectingHackingTarget: Boolean get() = game.clickEvent is HackingRoomListener
    val isSelectingMindControlTarget: Boolean get() = game.clickEvent is MindControlRoomListener

    /**
     * The touch room-picker targeting mode (iPad-style): while the
     * teleporter (send or recall), hacking or mind-control picker is
     * waiting for a room tap, the game auto-pauses, the player's ship is
     * drawn shrunken and the enemy ship box returns to full size - the
     * same treatment as weapon targeting, since all of these pick rooms
     * on the ENEMY ship. The iPad port auto-paused for these too; the
     * banner art (img/pause_teleport_leave.png, pause_teleport_arrive.png,
     * pause_mind.png, pause_hacking.png) ships in ftl.dat.
     */
    val systemTargetingMode: Boolean
        get() = PlatformSpecific.INSTANCE.isTouchUi &&
                (teleportMode != null || isSelectingHackingTarget ||
                        isSelectingMindControlTarget)

    init {
        updateButtons()
    }

    fun updateButtons() {
        buttons.clear()
        topRow.clear()
        systemsBarButtons.clear()
        subSystemButtons.clear()
        computeSystemsBarScale()
        updatingButtons = true

        // On touch layouts the top-bar buttons (JUMP / ship / store /
        // menu) are shifted right and scaled up, anchored at each
        // button's position, so they're easier to tap. While an enemy
        // ship is displayed the row has to end left of the enemy box
        // (its art edge is at x~911 on touch), so the scale is reduced
        // from 1.25 until the whole row fits. Vanilla stores never
        // coexist with an enemy (the store events spawn no ships, quests
        // skip store beacons, and the fleet overtaking a beacon strips
        // its store), so store rows get the full scale - only a modded
        // store-with-fight compresses.
        var startX = 531
        var buttonScale = 1f
        if (PlatformSpecific.INSTANCE.isTouchUi) {
            startX = 531 + 40
            val hasStore = game.currentBeacon?.hasStore == true
            val widths = if (hasStore) 74 + 60 + 88 + 41 else 74 + 60 + 41
            val gaps = if (hasStore) 27 + 17 + 17 else 27 + 17
            val rightBound = if (game.enemy != null) 905 else Int.MAX_VALUE
            buttonScale = min(
                1.25f,
                (rightBound - startX - gaps).toFloat() / widths
            ).coerceAtLeast(1f)
        }

        // Vanilla increments: the gap after each button is 101-74, 77-60
        // and 105-88; with a scale factor the WIDTH grows but the gaps
        // stay vanilla.
        fun step(width: Int, gap: Int) = (width * buttonScale).roundToInt() + gap

        var nextPos = ConstPoint(startX, 29)
        // the mouse layout's top row moves with the status group (HudLayout); the row is laid out at its own place
        val statusShift = ConstPoint(gdx(HudLayout.Group.STATUS), gdy(HudLayout.Group.STATUS))

        val jump = Buttons.JumpButton(nextPos + statusShift, ship, game, { ftlButtonRed }) {
            openJumpMap()
        }.apply { renderScale = buttonScale }
        jumpButtonRef = jump
        nextPos += ConstPoint(step(74, 27), 0)

        // Hyperspace event buttons move the ship, store and options buttons along (ShipStatus::OnLoop, HsEventButtons)
        val hsButtons = if (xyz.znix.xftl.hs.HS.active && xyz.znix.xftl.hs.render.HsEventButtons.buttons().isNotEmpty())
            xyz.znix.xftl.hs.render.HsEventButtons.layout(game, nextPos.x, game.currentBeacon?.hasStore == true) else null
        hsEventButtonsVersion = xyz.znix.xftl.hs.render.HsEventButtons.version
        hsEventHideSig = if (hsButtons != null) xyz.znix.xftl.hs.render.HsEventButtons.hideSignature(game) else 0
        if (hsButtons != null) nextPos = ConstPoint(hsButtons.shipX, nextPos.y)

        val ship = Buttons.ShipButton(nextPos + statusShift, game) {
            showShipWindow(ShipWindow.Tab.UPGRADES)
        }.apply { renderScale = buttonScale }
        shipButtonRef = ship
        nextPos += ConstPoint(step(60, 17), 0)

        if (game.currentBeacon?.hasStore == true) {
            if (hsButtons != null) nextPos = ConstPoint(hsButtons.storeX, nextPos.y)
            val store = Buttons.StoreButton(nextPos + statusShift, game) {
                showStoreWindow()
            }.apply { renderScale = buttonScale }
            nextPos += ConstPoint(step(88, 17), 0)
            buttons += store
            topRow += store
            storeButtonRef = store
        }
        if (hsButtons != null) {
            nextPos = ConstPoint(hsButtons.optionsX, nextPos.y)
            for ((def, at) in hsButtons.positions) {
                val b = xyz.znix.xftl.hs.render.HsEventButtons.button(game, def, at + statusShift) { !ship.disabled }
                buttons += b
                topRow += b
            }
        }

        val settings = SimpleButton(
            game, nextPos + statusShift, ConstPoint(41, 41), ConstPoint(7, 7),
            game.getImg("img/statusUI/top_optionswrench_on.png"),
            game.getImg("img/statusUI/top_optionswrench_select2.png"),
            FixedDelayedTooltip(game, "open_options")
        ) {
            showPauseWindow()
        }
        settings.renderScale = buttonScale
        settingsButtonRef = settings

        buttons += jump
        buttons += ship
        buttons += settings
        topRow += jump
        topRow += ship
        topRow += settings

        // The touch layout draws no desktop HUD, which is where the rest of the list is built: the crew list's page
        // arrows join here, and the list counts as built, so a change of the event buttons builds it again.
        if (touch != null) {
            if (touchButtonsReady) {
                if (HS.active) hsCrewPageButtons()
                touchCrewMaxPage = hsCrewMaxPage()
            }
            updatingButtons = false
        }
    }

    /**
     * The touch weapon-targeting mode (iPad-style): while a weapon is
     * armed and waiting for a room to be clicked (or a beam is being
     * drawn), the game auto-pauses, the player's ship is drawn shrunken
     * (see InGameState.getPlayerShipRenderScale) and the enemy ship box
     * returns to full size, making its rooms easier to tap. Picking a
     * target (or cancelling) returns everything to normal.
     */
    var weaponTargetingMode: Boolean = false
        private set

    private fun updateWeaponTargetingMode() {
        if (!PlatformSpecific.INSTANCE.isTouchUi) {
            weaponTargetingMode = false
            return
        }

        // Only while a weapon is armed and waiting for a target - the
        // teleporter/hacking/mind-control room pickers get the same
        // treatment via systemTargetingMode. The null guard matters:
        // clickEvent is null most of the time, and null === null would
        // engage the mode permanently.
        weaponTargetingMode = beamTargeting != null ||
                (selectWeaponClickEvent != null &&
                        game.clickEvent === selectWeaponClickEvent)
    }

    /**
     * Convert a screen-space position to the player ship's render space.
     * While the touch weapon-targeting mode is active the ship is drawn
     * shrunken (InGameState.getPlayerShipRenderScale), so the plain
     * subtraction of [playerShipPosition] is only right at scale 1.
     */
    private fun screenToShipRender(x: Int, y: Int, playerShipPosition: IPoint): Point {
        val s = game.playerShipRenderScale
        return Point(
            ((x - playerShipPosition.x) / s).roundToInt(),
            ((y - playerShipPosition.y) / s).roundToInt()
        )
    }

    /**
     * The press of each mouse button went to a window (CommandGui +0x4375): CommandGui::LButtonDown clears it, sets it
     * when the ChoiceBox or an open focus window takes the press, and CommandGui::LButtonUp, with no window open any
     * more, then ends that release there instead of handing it to the crew and combat controls. So a click that closes a
     * window never also selects, moves crew or fires at what was under it.
     */
    private val windowTookPress = BooleanArray(3)

    /**
     * Hyperspace's More Info button takes no hover, and so no click, under the menu, the options or game over (its
     * CommandGui::MouseMove hook); over any other window it does (CommandGui::LButtonDown hook, before the windows).
     */
    val moreInfoBlocked: Boolean get() = pauseWindow != null || currentWindow is GameOverWindow

    /** What a finger taps at ([x], [y]) (TouchRouter.LiftTargets): the pause menu's, else the open window's button. */
    fun liftTarget(x: Int, y: Int): Any? {
        pauseWindow?.let { return it.liftTarget(x, y) }
        if (arrivalHidden) return null
        return currentWindow?.liftTarget(x, y)
    }

    /** True while [button]'s current press is one a window took (see [windowTookPress]). */
    fun windowHasPress(button: Int) = windowTookPress.getOrElse(button) { false }

    /** Diagnostics: the tooltip text of a filled weapon ([drones] false) or drone slot, as the last frame built it. */
    internal fun diagnosticSlotTooltip(drones: Boolean, slot: Int): String? = systemsBarButtons
        .filterIsInstance<WeaponDroneButton>()
        .firstOrNull { (it.ownerSystem is Drones) == drones && it.slotNumber == slot }
        ?.tooltip?.let { (it as? xyz.znix.xftl.rendering.StandardTooltip)?.getText() }

    /** The hull warning's text, running state and stop time. */
    internal fun diagnosticHullWarning(): Triple<String, Boolean, Long> =
        Triple(hullWarning.text, hullWarning.isRunning, hullWarning.stopNanos)

    /** A screen point inside both a subsystem box and a drone box with a drone, and that drone box's tooltip. */
    internal fun diagnosticSubsystemUnderDrone(): Pair<ConstPoint, ITooltipProvider>? {
        for (box in systemsBarButtons.filterIsInstance<WeaponDroneButton>()) {
            if (box.ownerSystem !is Drones) continue
            val tip = box.tooltip ?: continue
            for (sub in subSystemButtons) {
                val x0 = maxOf(box.pos.x, sub.pos.x); val x1 = minOf(box.pos.x + box.size.x, sub.pos.x + sub.size.x)
                val y0 = maxOf(box.pos.y, sub.pos.y); val y1 = minOf(box.pos.y + box.size.y, sub.pos.y + sub.size.y)
                val p = ConstPoint((x0 + x1) / 2, (y0 + y1) / 2)
                if (x0 < x1 && y0 < y1 && sub.contains(p) && box.contains(p)) return p to tip
            }
        }
        return null
    }

    /** Set by InGameState around a right press that dropped an armed target ([mouseClick]). */
    var rightPressDisarmed = false

    fun mouseClick(button: Int, x: Int, y: Int, playerShipPosition: IPoint) {
        if (button in windowTookPress.indices) windowTookPress[button] = false
        // Hyperspace More Info button (CommandGui::LButtonDown hook; it does not take the click from the rest)
        if (HS.active && touch == null && button == Input.MOUSE_LEFT_BUTTON) xyz.znix.xftl.hs.render.HsMoreInfo.click(game)
        pauseWindow?.let { win ->
            if (button in windowTookPress.indices) windowTookPress[button] = true
            win.mouseClick(button, x, y)
            return
        }

        currentWindow?.let { win ->
            if (button in windowTookPress.indices) windowTookPress[button] = true
            if (!arrivalHidden) win.mouseClick(button, x, y)
            return
        }

        // When we're in beam targeting mode, block other mouse input.
        if (beamTargeting != null) {
            if (button == Input.MOUSE_LEFT_BUTTON) {
                targetBeamWeapon()
            } else if (button == Input.MOUSE_RIGHT_BUTTON) {
                beamTargeting = null
            }
            return
        }

        // The touch power popup floats above the systems strip and is modal
        // while open: every tap is consumed by it - taps on the +/- or item
        // toggles act, taps anywhere else close it. This must run BEFORE the
        // button loops below, otherwise the strip buttons underneath the
        // panel would swallow its taps.
        if (popupClick(button, x, y))
            return

        // CommandGui::RButtonDown (1.6.14 0x5334f0): when CombatControl::MouseRClick (0x581520) dropped an armed weapon,
        // teleporter, mind control or hacking target (Hyperspace adds temporal and overclocker), the press goes no
        // further: its WeaponControl::RButton and ArmamentControl::RButton still depower the slot under the mouse, but
        // CrewControl::RButton (crew orders, doors, the crew list drag) and SystemControl::RButton never see it (frame
        // pair u1v-a a-shields-down: the right click that drops an armed weapon over the shields leaves them powered).
        if (button == Input.MOUSE_RIGHT_BUTTON && rightPressDisarmed) {
            val (bx, by) = toBarSpace(x, y)
            for (btn in systemsBarButtons)
                if (btn is WeaponDroneButton && btn.mouseDown(button, bx, by)) return
            return
        }

        // CrewControl::LButton: CommandGui::LButtonDown reaches it past the focus windows and
        // the top bar's buttons, ahead of the system and weapon bars, unless a teleport, mind control, hacking or weapon
        // target is being picked
        if (button == Input.MOUSE_LEFT_BUTTON && HS.active && game.clickEvent == null && buttons.none { it.contains(x, y) }) {
            val w = screenToShipRender(x, y, playerShipPosition)
            hsFirstMouse.x = x; hsFirstMouse.y = y
            hsCurrentMouse.x = x; hsCurrentMouse.y = y
            hsWorldFirstMouse.x = w.x; hsWorldFirstMouse.y = w.y
        }

        if (button == Input.MOUSE_RIGHT_BUTTON) hsCrewDragStart(x, y)

        // ArmamentControl's press (0x56ef40): only a filled weapon or drone slot can be dragged.
        if (button == Input.MOUSE_LEFT_BUTTON) {
            val slot = armamentButtonAt(x, y)
            if (slot != null && !slot.empty) {
                weaponDragSource = slot.slotNumber
                weaponDragSystem = slot.ownerSystem
                weaponDragStart = ConstPoint(x, y)
                weaponDragAnchor = ConstPoint(x, y)
                weaponDragMoved = false
                return
            }
        }

        // Hyperspace SystemBox::MouseClick hook: SystemControl hands every left click to every box, hovered or not
        // (oracle sweep-world-ex1: the example absorber's callback sees the click on a room); SYSTEM_BOX_MOUSE_CLICK
        // runs for each box, a pre-empting callback cancels that box's own click.
        if (HS.luaActive && button == Input.MOUSE_LEFT_BUTTON) {
            val shift = isShiftDown()
            for (btn in systemsBarButtons) if (btn is SystemPowerButton) btn.hsClickPreempted = btn.hsMouseClick(shift)
        }

        // System-strip buttons are in the scaled bar space on touch; hit
        // them first (they're drawn on top of the strip art).
        for (btn in systemsBarButtons) {
            val (bx, by) = toBarSpace(x, y)
            if (btn.mouseDown(button, bx, by)) return
        }

        // CommandGui's click (0x535a20) opens the ship screen from its button only while no weapon is armed
        // (CommandGui +0x2fe4); otherwise the click carries on as an ordinary click.
        val weaponArmed = selectWeaponClickEvent != null && game.clickEvent === selectWeaponClickEvent
        for (btn in buttons) {
            if (button == Input.MOUSE_LEFT_BUTTON && btn === shipButtonRef && weaponArmed)
                continue
            if (button == Input.MOUSE_LEFT_BUTTON && btn === shipButtonRef && btn.contains(x, y) &&
                game.isInDanger && game.mainGame?.isTutorialRunning != true
            ) {
                inDangerWarning.startFor(WARNING_TIME)
            }
            if (btn.mouseDown(button, x, y)) return
        }

        // Hyperspace crew power buttons (CrewBox::MouseClick, before the crew selection).
        if (button == Input.MOUSE_LEFT_BUTTON && xyz.znix.xftl.hs.HS.active && hsPowerButtonClick(x, y)) return

        // Check if we're clicking on a door. CrewControl::RButton (0x502b10) toggles the selected door on a right
        // click too (when the doors work) and then orders no crew. A door is only selected while no crew is
        // (native capture wp3-rclick: with a crew member selected the right click orders it to the room instead).
        // Hyperspace's rightClickDoorOpening off drops the door first (TileBasedCrewMovement.cpp).
        // A left click toggles only the selected door, and CrewControl::MouseMove selects none while a crew member is
        // selected or something is armed: the click then only drops the crew selection (CrewControl::LButtonUp 0x502dd0;
        // native capture ps-u5 u5-x4: crew selected, the airlock's first click leaves it shut, the second opens it).
        if ((button == Input.MOUSE_LEFT_BUTTON && doorSelectable) || (button == Input.MOUSE_RIGHT_BUTTON && selectedCrew.isEmpty() &&
                xyz.znix.xftl.hs.crew.HsTileMovement.rightClickOpensDoors())
        ) {
            val doorPos = screenToShipRender(x, y, playerShipPosition)
            for (door in ship.doors) {
                val hit = door.click(doorPos.x, doorPos.y)
                if (hit)
                    return
            }
        }

        // Hyperspace background objects (the CombatControl::MouseClick hook)
        if (HS.active && button == Input.MOUSE_LEFT_BUTTON)
            xyz.znix.xftl.hs.render.HsBackgroundObjects.mouseClick(game, x, y, playerShipPosition)

        // Select players
        if (button == Input.MOUSE_LEFT_BUTTON) {
            crewSelectionRectangle = Pair(ConstPoint(x, y), Point(x, y))
        }

        // Move players if they're right-clicking somewhere
        val shipMousePos = screenToShipRender(x, y, playerShipPosition)

        val roomPoint = Point(shipMousePos)
        roomPoint.divideFloor(ROOM_SIZE)
        roomPoint -= ship.offset
        for (room in ship.rooms) {
            if (!room.containsAbsolute(roomPoint))
                continue

            if (button == Input.MOUSE_RIGHT_BUTTON) {
                // Hyperspace alternateCrewMovement: the tile step runs before the room order.
                if (xyz.znix.xftl.hs.crew.HsTileMovement.enabled())
                    xyz.znix.xftl.hs.crew.HsTileMovement.rButton(ship, room, roomPoint - room.position, selectedCrew)

                for (crew in selectedCrew) {
                    // Skip mind-controlled crew that remained selected.
                    if (!crew.canBeOrderedToMove)
                        continue

                    // Exclude crew that are boarding an enemy ship, as
                    // this could cause a crash.
                    if (crew.room.ship == ship)
                        crew.commandMoveRoom(room)
                }
                if (HS.active) xyz.znix.xftl.hs.crew.HsCustomTeleport.rButton(ship, room, if (xyz.znix.xftl.hs.crew.HsTileMovement.enabled()) room.pointToSlot(roomPoint - room.position) else -1, selectedCrew)

                return
            }
        }
    }

    fun mouseUp(button: Int, x: Int, y: Int, playerShipPosition: IPoint) {
        // Hyperspace CApp::OnRButtonUp -> SystemControl::RButtonUp (Input.cpp): the clone queue drops what it carries.
        if (HS.active && button == Input.MOUSE_RIGHT_BUTTON) xyz.znix.xftl.hs.crew.HsCloneQueue.rButtonUp(ship)
        if (button == Input.MOUSE_RIGHT_BUTTON) hsCrewDragging = null
        weaponDragSource?.let {
            if (button != Input.MOUSE_LEFT_BUTTON) return@let
            updateArmamentDrag(x, y)
            val source = weaponDragSource ?: return
            val moved = weaponDragMoved
            val system = weaponDragSystem
            cancelDrag()
            // ArmamentControl's release (0x56fab0): the swaps already happened while dragging;
            // a release without a drag selects the weapon or powers the drone.
            if (!moved) {
                if (system is Drones) changeDronePower(source, true)
                else weaponHotkeyPressed(source, false, isCtrlDown())
            }
            return
        }
        pauseWindow?.let { win ->
            win.mouseReleased(button, x, y)
            return
        }

        currentWindow?.let { win ->
            if (!arrivalHidden) win.mouseReleased(button, x, y)
            return
        }

        // CommandGui::LButtonUp: the press went to a window that has closed since; its release ends here.
        if (windowHasPress(button)) {
            windowTookPress[button] = false
            return
        }

        // Issue #11: releasing a drawn beam path fires the beam, like
        // vanilla's auto-fire behaviour. The port previously required a
        // second press after drawing, which made beams awkward to fire
        // from touch input (draw, lift, tap again).
        val beam = beamTargeting
        if (beam != null && beam.visible && beam.hitRooms.isNotEmpty() &&
            button == Input.MOUSE_LEFT_BUTTON
        ) {
            targetBeamWeapon()
            return
        }

        // Touch room-selection mode: a tap on a room sends the selected
        // crew there and unpauses. Taps that don't land on a room fall
        // through to the normal select/deselect handling below (tap a
        // crewmember to re-select and stay in the mode, tap empty space
        // to deselect and leave it).
        if (roomSelectionMode && button == Input.MOUSE_LEFT_BUTTON) {
            if (handleRoomSelectionTap(x, y, playerShipPosition)) {
                // The move action is complete: deselect and unpause.
                selectedCrew.clear()
                roomSelectionMode = false
                crewSelectionRectangle = null
                return
            }
        }

        crewSelectionRectangle?.let {
            if (button != Input.MOUSE_LEFT_BUTTON) return@let

            updateHoveredCrew(x, y, playerShipPosition)

            // CrewControl's mouse up (0x502c00): shift keeps the current selection and adds to it.
            if (!isShiftDown())
                selectedCrew.clear()
            for (crew in hoveredCrew) {
                if (crew !in selectedCrew)
                    selectedCrew += crew
            }

            crewSelectionRectangle = null
        }
    }

    /**
     * Handle a tap in room-selection mode: if it lands on a room (on
     * either ship), send every selected crewmember that can walk there
     * and return true. Walking only - boarding is done through the
     * teleporter UI, as on desktop.
     */
    private fun handleRoomSelectionTap(x: Int, y: Int, playerShipPosition: IPoint): Boolean {
        // Rooms on our own ship
        val shipMousePos = Point(x, y)
        shipMousePos -= playerShipPosition

        val roomPoint = Point(shipMousePos)
        roomPoint.divideFloor(ROOM_SIZE)
        roomPoint -= ship.offset
        for (room in ship.rooms) {
            if (!room.containsAbsolute(roomPoint))
                continue

            for (crew in selectedCrew) {
                if (!crew.playerControllable)
                    continue

                // Crew boarding the enemy ship can't walk home.
                if (crew.room.ship == ship)
                    crew.commandMoveRoom(room)
            }

            return true
        }

        // Rooms on the enemy ship - these move crew already boarding.
        val enemy = game.enemy ?: return false

        val enemyPoint = Point(x, y)
        game.convertScreenToEnemyShip(enemyPoint)
        enemy.screenPosToShipPos(enemyPoint)
        val roomPos = enemy.shipToRoomPos(enemyPoint) ?: return false

        enemyRoomRightClicked(roomPos.room, enemy)
        return true
    }

    fun mouseScroll(change: Int) {
        // Without Hyperspace too, a tooltip taller than the screen scrolls (with it, InGameState asks the tooltip first).
        if (!xyz.znix.xftl.hs.HS.active && xyz.znix.xftl.rendering.NativeTooltip.HsScroll.wheel(change)) return
        // A box of text lower than its text takes the wheel first, as Hyperspace's scrolling tooltip does (InfoStack).
        if (pauseWindow == null && !arrivalHidden && currentWindow?.infoScrollWheel(change) == true) return
        // Hyperspace Input.cpp OnScrollWheel (after a scrolling tooltip): the event box, then the ship window's crew or
        // equipment tab; otherwise the crew list page turns, whatever other window is open.
        if (xyz.znix.xftl.hs.HS.active) {
            val win = currentWindow
            if (win is DialogueWindow) { if (!arrivalHidden) win.mouseScroll(change); return }
            if (win is ShipWindow && win.hsTakesWheel) { win.mouseScroll(change); return }
            hsTurnCrewPage(change)
            return
        }
        pauseWindow?.let { win ->
            win.mouseScroll(change)
            return
        }

        currentWindow?.let { win ->
            if (!arrivalHidden) win.mouseScroll(change)
            return
        }

        if (xyz.znix.xftl.hs.HS.active) hsTurnCrewPage(change)
    }

    /** CustomCommandGui::OnScrollWheel: the wheel turns the crew list page (down = next). */
    private fun hsTurnCrewPage(change: Int) {
        val page = hsCrewPageNow()
        val next = if (change < 0) page + 1 else if (change > 0) page - 1 else page
        if (next in 0..hsCrewMaxPage() && next != page) {
            hsCrewPage = next
            updateButtons()
        }
    }

    // ---- Hyperspace crew list paging (CustomCommandGui.cpp: CrewControl::UpdateCrewBoxes, OnRender, MouseMove, LButtonDown)

    private var hsCrewPage = 0
    val diagnosticHsCrewPage: Int get() = hsCrewPageNow()
    private var lastCrewPage = 0

    /**
     * The crew the list shows (CrewControl::UpdateCrewBoxes hook): the player's crew in CrewMemberFactory order, then, while
     * the player has MIND_ORDER, the enemy crew under the player's mind control (SetMindControl moves them to the factory's
     * end). A right-drag reorder ([hsCrewOrder], MoveCrewMemberToSpot) keeps its order; crew that are new to the list come
     * last, as the factory appends them. Vanilla: the player's crew as they are.
     */
    private fun hsBoxCrew(): List<LivingCrew> {
        val own = game.playerCrew
        if (!xyz.znix.xftl.hs.HS.active) return own
        val all = ArrayList<LivingCrew>(own)
        if (game.player?.hasAugment("MIND_ORDER") == true) {
            for (s in listOfNotNull(game.player, game.enemy)) for (c in s.crew) {
                if (c is LivingCrew && c.isMindControlled && c.health > 0f && c !in all &&
                    xyz.znix.xftl.hs.crew.HsCrew.shipId(c) == 1) all += c
            }
        }
        if (hsCrewOrder.isEmpty()) return all
        hsCrewOrder.retainAll(all.toSet())
        val known = hsCrewOrder.toSet()
        return hsCrewOrder + all.filter { it !in known }
    }

    /** Some of the listed crew are enemies under the player's mind control (the ninth box). */
    private fun hsHasMindCrew(list: List<LivingCrew>): Boolean = list.any { it.ownerShip !== game.player }

    /** Eight boxes per page, nine on one page when a mind-controlled enemy makes the ninth; vanilla shows them all. */
    private fun hsCrewMaxPage(): Int {
        if (!xyz.znix.xftl.hs.HS.active) return 0
        val list = hsBoxCrew()
        if (hsHasMindCrew(list) && list.size <= 9) return 0
        return (list.size - 1).coerceAtLeast(0) / HS_CREW_PAGE
    }

    private fun hsCrewPageNow(): Int {
        hsCrewPage = hsCrewPage.coerceIn(0, hsCrewMaxPage())
        return hsCrewPage
    }

    private fun hsVisibleCrew(): List<LivingCrew> {
        val all = hsBoxCrew()
        if (!xyz.znix.xftl.hs.HS.active) return all
        val boxes = if (hsHasMindCrew(all) && all.size <= 9) 9 else HS_CREW_PAGE
        return all.drop(hsCrewPageNow() * HS_CREW_PAGE).take(boxes)
    }

    /** The box position of [crew] on screen, or -1 when it is not in the visible page. */
    private fun crewSlot(crew: AbstractCrew): Int {
        if (!xyz.znix.xftl.hs.HS.active) return game.playerCrew.indexOf(crew)
        return hsVisibleCrew().indexOf(crew)
    }

    /** The crew list's page arrows (the touch layout gives them their own place). */
    internal interface CrewPage {
        val down: Boolean
    }

    private inner class CrewPageButton(private val base: String, pos: ConstPoint, override val down: Boolean) :
        Button(game, pos, ConstPoint(game.getImg("${base}_on.png").width, game.getImg("${base}_on.png").height)), CrewPage {
        override val makesHoverNoise: Boolean get() = true

        private fun applies() = if (down) hsCrewPageNow() < hsCrewMaxPage() else hsCrewPageNow() > 0

        private val tooltip = object : StandardTooltip(game) {
            override fun getText(): String = game.translator[if (down) "tooltip_crew_page_down" else "tooltip_crew_page_up"]
        }

        override fun contains(x: Int, y: Int): Boolean = applies() && super.contains(x, y)

        override fun draw(g: Graphics) {
            if (!applies()) return
            game.getImg("${base}_${if (hovered) "select2" else "on"}.png").draw(pos.x, pos.y)
            if (hovered) g.tooltip = tooltip
        }

        override fun click(button: Int) {
            if (button != Input.MOUSE_LEFT_BUTTON || !applies()) return
            hsCrewPage = hsCrewPageNow() + if (down) 1 else -1
            updateButtons()
        }
    }

    // ---- Hyperspace crew list reorder (CustomCommandGui.cpp: CrewControl::RButton / MouseMove, CApp::OnRButtonUp)

    /** The crew member a right press picked up in the crew list; the box follows the mouse until the button comes up. */
    private var hsCrewDragging: LivingCrew? = null

    /** The list order after a right-drag reorder (CrewMemberFactory::crewMembers as MoveCrewMemberToSpot left it). */
    private val hsCrewOrder = ArrayList<LivingCrew>()

    /** CrewControl::RButton hook: a right press on a crew box (strict on every edge) picks that crew member up. */
    private fun hsCrewDragStart(x: Int, y: Int) {
        if (!xyz.znix.xftl.hs.HS.active) return
        for ((index, crew) in hsVisibleCrew().withIndex()) {
            val boxY = crewBaseY + index * CREW_BOX_SPACING
            if (x > crewX && y > boxY && x < crewX + CREW_BOX_WIDTH && y < boxY + CREW_BOX_HEIGHT) hsCrewDragging = crew
        }
    }

    /**
     * CrewControl::MouseMove hook: the dragged crew member takes the place of the box under the mouse.
     * CrewMemberFactory::MoveCrewMemberToSpot (CustomCrewManifest.cpp): the range between the two rotates by one, so the
     * dragged member lands at the other's index and the ones between shift towards its old place.
     */
    private fun hsCrewDragUpdate(mouseX: Int, mouseY: Int) {
        val dragging = hsCrewDragging ?: return
        val visible = hsVisibleCrew()
        if (visible.isEmpty() || game.input?.isMouseButtonDown(Input.MOUSE_RIGHT_BUTTON) != true) { hsCrewDragging = null; return }
        // (mY - 155) / 30 truncates towards zero, then clamps to the boxes
        hsCrewMoveToSpot(dragging, (mouseY - crewBaseY) / CREW_BOX_SPACING)
    }

    /** [dragging] takes the place of the visible box [index] (clamped to the boxes); false when it is there already. */
    private fun hsCrewMoveToSpot(dragging: LivingCrew, index: Int): Boolean {
        val visible = hsVisibleCrew()
        if (visible.isEmpty()) return false
        val target = visible[index.coerceIn(0, visible.size - 1)]
        if (target === dragging) return false
        val all = ArrayList(hsBoxCrew())
        val from = all.indexOf(dragging)
        val to = all.indexOf(target)
        if (from < 0 || to < 0) return false
        all.removeAt(from)
        all.add(to, dragging)
        hsCrewOrder.clear()
        hsCrewOrder.addAll(all)
        return true
    }

    /**
     * The order the save writes [ship]'s crew in. Native writes them in CrewMemberFactory order, so a right-drag reorder
     * survives Save and Quit or Main Menu, then Continue (oracle sessions ro-main, ro-sq, ro-sq2: the save's crew records
     * and the reloaded list follow the dragged order). The reordered crew take the places the ship's list holds them in,
     * in [hsCrewOrder]'s order; the other crew and drones keep theirs.
     */
    fun hsSaveCrewOrder(ship: Ship): List<AbstractCrew> {
        val crew = ship.crew
        if (!xyz.znix.xftl.hs.HS.active || ship !== this.ship || hsCrewOrder.isEmpty()) return crew
        val listed = crew.toSet()
        val ordered = hsCrewOrder.filter { it in listed }
        val moved = ordered.toSet()
        val next = ordered.iterator()
        return crew.map { if (it in moved) next.next() else it }
    }

    private fun hsCrewPageButtons() {
        if (hsCrewMaxPage() == 0) return
        val crewShift = ConstPoint(gdx(HudLayout.Group.CREW), gdy(HudLayout.Group.CREW))
        buttons += CrewPageButton("img/statusUI/button_crew_down", ConstPoint(39, 140) + crewShift, true)
        buttons += CrewPageButton("img/statusUI/button_crew_up", ConstPoint(55, 140) + crewShift, false)
    }

    fun crewScreenPos(crew: AbstractCrew, playerShipPosition: IPoint): IPoint {
        if (crew.room.ship == ship) {
            // Scale the crew's position too - the touch weapon-targeting
            // mode draws the ship shrunken (InGameState
            // .getPlayerShipRenderScale).
            val s = game.playerShipRenderScale
            return Point(
                (playerShipPosition.x + s * crew.screenX).roundToInt(),
                (playerShipPosition.y + s * crew.screenY).roundToInt()
            )
        }

        // The crewmember must be on the enemy ship, convert their
        // position over (the touch layout draws the enemy box scaled).
        return game.enemyShipRenderToScreen(crew.screenX, crew.screenY)
    }

    fun isCrewHovered(crew: AbstractCrew, mouseX: Int, mouseY: Int, crewPos: IPoint): Boolean {
        // Check if the crewmember's box is being hovered
        val index = crewSlot(crew)
        if (index != -1) {
            val boxY = crewBaseY + index * CREW_BOX_SPACING
            if (mouseX in crewX..crewX + CREW_BOX_WIDTH && mouseY in boxY..boxY + CREW_BOX_HEIGHT) {
                skillsHoveredCrew = crew
                return true
            }
            // Hyperspace power boxes stay expanded while the mouse is on their skill panel, where the power
            // buttons are (not verified against the original's CrewBox::GetSelected).
            if (xyz.znix.xftl.hs.HS.active && crew === hsLastSkillsHovered) {
                val l = xyz.znix.xftl.hs.crew.HsCrewUi.layout(crew, crewX, boxY, CREW_BOX_HEIGHT)
                if (l != null && l.buttons.isNotEmpty() && mouseX in crewX + CREW_BOX_WIDTH - 2 until crewX + CREW_BOX_WIDTH + 83 &&
                    mouseY in boxY until boxY + 146 + l.skillOffset
                ) {
                    skillsHoveredCrew = crew
                    return true
                }
            }
        }

        // Check if the physical crewmember is being hovered
        return mouseX in crewPos.x..crewPos.x + crew.icon.width &&
                mouseY in crewPos.y..crewPos.y + crew.icon.height
    }

    // Called by SlickGame, used for controlling boarders.
    fun enemyRoomRightClicked(room: Room, enemyShip: Ship) = enemyRoomRightClicked(room, enemyShip, null)

    /** [tile]: the clicked cell of [room], for Hyperspace's tile movement (null: room order only). */
    fun enemyRoomRightClicked(room: Room, enemyShip: Ship, tile: IPoint?) {
        if (tile != null && xyz.znix.xftl.hs.crew.HsTileMovement.enabled())
            xyz.znix.xftl.hs.crew.HsTileMovement.rButton(enemyShip, room, tile, selectedCrew)

        for (crew in selectedCrew) {
            // Skip mind-controlled crew that remained selected.
            if (!crew.canBeOrderedToMove)
                continue

            if (crew.room.ship == enemyShip)
                crew.commandMoveRoom(room)
        }
        if (HS.active) xyz.znix.xftl.hs.crew.HsCustomTeleport.rButton(enemyShip, room, if (tile != null && xyz.znix.xftl.hs.crew.HsTileMovement.enabled()) room.pointToSlot(tile) else -1, selectedCrew)
    }

    fun weaponHotkeyPressed(id: Int, shiftPressed: Boolean, ctrlPressed: Boolean = false) {
        if (pauseWindow != null || currentWindow != null || ship.weapons == null) return
        // HS InternalEvents.cpp wraps SelectArmament, while Shift uses DeselectArmament.
        if (shiftPressed || !xyz.znix.xftl.hs.HS.active) {
            selectWeaponArmament(id, shiftPressed, ctrlPressed)
            return
        }
        val slot = xyz.znix.xftl.hs.weapons.HsWeaponHooks.selectArmamentPre(id) ?: return
        if (ship.hardpoints.getOrNull(slot)?.weapon == null) return
        try {
            selectWeaponArmament(slot, false, ctrlPressed)
        } finally {
            xyz.znix.xftl.hs.weapons.HsWeaponHooks.selectArmamentPost(slot)
        }
    }

    private fun selectWeaponArmament(id: Int, shiftPressed: Boolean, ctrlPressed: Boolean) {
        if (pauseWindow != null) return

        if (currentWindow != null) return

        // Note that modded ships might not have a weapons system
        val weapons = ship.weapons ?: return

        // Block interactions with hacked weapons
        if (weapons.isHackActive)
            return

        // If the user was previously targeting a beam, cancel that.
        beamTargeting = null

        val weapon = ship.hardpoints.getOrNull(id)?.weapon ?: return

        if (shiftPressed) {
            // Holding shift turns a weapon off
            if (weapon.isPowered && weapons.setWeaponPower(weapon, false)) {
                weapon.hsUserPowered = false
                powerDownSound.play()
            }
            return
        }

        if (!weapon.isPowered) {
            // WeaponControl::SelectArmament (1.6.14 0x569290): an unpowered weapon's box first disarms whatever
            // weapon was armed, then tries to power this one.
            disarmWeapon()
            // A weapon without missiles is accepted by the power manager but switched straight back off.
            if (weapons.setWeaponPower(weapon, true) && weapon.isPowered) {
                weapon.hsUserPowered = true
                powerUpSound.play()
            } else {
                powerUpFailSound.play()
                if (!weapon.hasEnoughMissiles) {
                    noMissilesWarning.startFor(WARNING_TIME)
                } else {
                    val required = weapon.hsRequiredPower - weapons.powerManager.getForcedPower(id)
                    armamentPowerFailed(weapons, required, weaponPowerWarning)
                }
            }
            return
        }

        // Hyperspace WeaponControl::SelectArmament: a powered weapon past its <shotLimit> shows the warning instead.
        if (shotLimitWarning != null) {
            shotLimitWarning.stop()
            if (xyz.znix.xftl.hs.weapons.HsWeapons.hitShotLimit(weapon)) {
                shotLimitWarning.startFor(WARNING_TIME)
                noMissilesWarning.stop()
                weaponPowerWarning.stop()
                return
            }
        }

        weapons.selectedTargets.unTarget(id)

        targetingSelectedWeapon = id
        targetingModifier = ctrlPressed
        selectWeaponClickEvent = RoomClickListener { room, gc ->
            // Prevent the player from shooting at the enemy ship once
            // their crew is dead.
            if (room.ship != ship && room.ship != game.getEnemyOf(ship)) {
                return@RoomClickListener
            }

            if (room.ship == ship && !weapon.canTargetOwnShip) {
                return@RoomClickListener
            }

            // Desktop FTL applies the modifier when the aim is assigned.
            weapon.autofireOverride = if (targetingModifier || isCtrlDown()) !weapons.autofire else null

            if (weapon is IRoomTargetingWeapon) {
                weapons.selectedTargets.targetRoom(id, room)
            } else if (weapon is BeamBlueprint.BeamInstance && xyz.znix.xftl.hs.HS.active &&
                xyz.znix.xftl.hs.weapons.HsWeapons.isPinpoint(weapon.type)) {
                // Hyperspace pinpoint beam: one click aims it (NumTargetsRequired 1); Fire snaps the point to the
                // clicked tile of the enemy ship, or a random slot of a room of the own ship.
                val mousePos = ConstPoint(gc.input.mouseX, gc.input.mouseY)
                val shipPos = Point(mousePos.x, mousePos.y)
                game.convertScreenToEnemyShip(shipPos)
                val click = if (room.ship == game.enemy) shipPos else null
                beamTargeting = xyz.znix.xftl.hs.weapons.HsWeapons.pinpointAim(weapon, room, id, click)
                targetBeamWeapon()
            } else if (weapon is BeamBlueprint.BeamInstance) {
                val mousePos = ConstPoint(gc.input.mouseX, gc.input.mouseY)
                val shipPos = Point(mousePos.x, mousePos.y)
                game.convertScreenToEnemyShip(shipPos)
                beamTargeting = SelectedTarget.BeamAim(weapon, id, game.enemy, shipPos)
                beamTargetingStartPos.set(mousePos)
            }
        }
        game.clickEvent = selectWeaponClickEvent
    }

    /**
     * The ship has jumped: cancel any pending weapon targeting (GitHub
     * issue #55). The armed weapon's click event, the aimed slot and any
     * beam being drawn all refer to the fight we just left - without this
     * the targeting UI would stay stuck on after arriving.
     */
    fun onJump() {
        targetingSelectedWeapon = null
        selectWeaponClickEvent = null
        beamTargeting = null
        game.clickEvent = null
    }

    /** WeaponControl's armedSlot = -1, armedWeapon = null: the armed weapon (and a beam line being drawn) goes. */
    private fun disarmWeapon() {
        if (targetingSelectedWeapon == null) return
        val armed = selectWeaponClickEvent
        targetingSelectedWeapon = null
        selectWeaponClickEvent = null
        beamTargeting = null
        if (armed != null && game.clickEvent === armed) game.clickEvent = null
    }

    /**
     * WeaponControl::OnLoop (1.6.14 0x56c1a0, every frame, paused too): the armed weapon is disarmed as soon as its box
     * is not powered (WeaponBox::Powered, the weapon's powered flag: ion, damage, a Zoltan leaving or a storm can take
     * it) or its weapon is hacked (iHackLevel above 1). Without this, a weapon that lost its power while armed stayed
     * armed, and on touch the next tap on it went to the armed weapon's autofire/disarm steps instead of powering it.
     */
    private fun disarmUnusableWeapon() {
        val slot = targetingSelectedWeapon ?: return
        if (game.clickEvent !== selectWeaponClickEvent && beamTargeting == null) return
        val weapon = ship.hardpoints.getOrNull(slot)?.weapon
        val hacked = ship.weapons?.isHackActive == true || (weapon?.hsLuaHackLevel ?: 0) > 1
        if (weapon != null && weapon.isPowered && !hacked) return
        disarmWeapon()
    }

    /** The artillery whose beam the player is drawing (Hyperspace targetable artillery). */
    private var hsArtilleryBeam: Artillery? = null

    /**
     * Hyperspace CombatControl::ArmArtillery: ClearAiming, then the artillery is the armed weapon (armed slot -1)
     * and the next room click aims it as WeaponControl aims a weapon.
     */
    fun hsArmArtillery(art: Artillery) {
        if (pauseWindow != null || currentWindow != null) return
        beamTargeting = null
        hsArtilleryBeam = null
        targetingSelectedWeapon = null
        xyz.znix.xftl.hs.systems.HsArtillery.clearAim(art)
        game.clickEvent = HsArtilleryRoomListener(art)
    }

    /** The armed artillery (ArtilleryBox's button shows selected), if any. */
    fun hsArmedArtillery(): Artillery? =
        (game.clickEvent as? HsArtilleryRoomListener)?.art ?: hsArtilleryBeam?.takeIf { beamTargeting != null }

    private inner class HsArtilleryRoomListener(val art: Artillery) : RoomClickCursor {
        override fun roomClicked(room: Room, gc: GameContainer) {
            if (room.ship != ship && room.ship != game.getEnemyOf(ship)) return
            val weapon = art.browserWeapon
            if (room.ship == ship && !weapon.canTargetOwnShip) return

            if (weapon is IRoomTargetingWeapon) {
                xyz.znix.xftl.hs.systems.HsArtillery.setAim(art, SelectedTarget.RoomAim(room, weapon, -1))
            } else if (weapon is BeamBlueprint.BeamInstance && xyz.znix.xftl.hs.weapons.HsWeapons.isPinpoint(weapon.type)) {
                val shipPos = Point(gc.input.mouseX, gc.input.mouseY)
                game.convertScreenToEnemyShip(shipPos)
                val click = if (room.ship == game.enemy) shipPos else null
                xyz.znix.xftl.hs.systems.HsArtillery.setAim(art, xyz.znix.xftl.hs.weapons.HsWeapons.pinpointAim(weapon, room, -1, click))
            } else if (weapon is BeamBlueprint.BeamInstance) {
                val enemy = game.enemy ?: return
                val mousePos = ConstPoint(gc.input.mouseX, gc.input.mouseY)
                val shipPos = Point(mousePos.x, mousePos.y)
                game.convertScreenToEnemyShip(shipPos)
                beamTargeting = SelectedTarget.BeamAim(weapon, -1, enemy, shipPos)
                beamTargetingStartPos.set(mousePos)
                hsArtilleryBeam = art
            }
        }

        override fun getCursor(): Cursor {
            val room = game.hoveredRoom
            val valid = room != null && (room.ship != ship || art.browserWeapon.canTargetOwnShip)
            return game.getCursor(when {
                valid -> "img/mouse/mouse_crosshairs.png"
                xyz.znix.xftl.hs.systems.HsArtillery.autofire(ship) -> "img/mouse/mouse_crosshairs_valid2.png"
                else -> "img/mouse/mouse_crosshairs_valid.png"
            })
        }
    }

    /** Desktop global autofire changes immediately; enabling it clears pending aim selection. */
    fun toggleAutofire() {
        if (pauseWindow != null || currentWindow != null) return
        val weapons = ship.weapons ?: return
        weapons.toggleAutofire()
        if (weapons.autofire) onJump()
        if (weapons.autofire) autofireOnSound.play() else autofireOffSound.play()
    }

    private fun isCtrlDown(): Boolean = isTargetingModifierDown()

    /**
     * Will the weapon being aimed fire by itself once it has a target? That is the
     * ship's autofire setting reversed by the modifier, as at the click which sets the
     * aim (WeaponControl::OnLoop 0x56c1a0 keeps it in each weapon box, 0x56bd40 applies it).
     * The cursor, the weapon box and the beam being drawn show it before the click.
     */
    fun isAimingAutofire(): Boolean {
        val weapons = ship.weapons ?: return false
        return weapons.autofire != (targetingModifier || isCtrlDown())
    }

    private fun isShiftDown(): Boolean {
        val input = game.input ?: return false
        return input.isKeyDown(Input.KEY_LSHIFT) || input.isKeyDown(Input.KEY_RSHIFT)
    }

    fun isTargetingModifierDown(): Boolean {
        val input = game.input ?: return false
        val action = game.hotkeyManager.byID[VanillaHotkeys.WEAPON_AUTOFIRE_TARGET] ?: return false
        val binding = game.reverseHotkeyBindings[action] ?: return false
        // Treat the two physical Ctrl keys alike only for the default Ctrl
        // binding. A remapped modifier must use its configured physical key.
        return input.isKeyDown(binding.keyID) ||
            (binding.keyID == Input.KEY_LCTRL && input.isKeyDown(Input.KEY_RCTRL)) ||
            (binding.keyID == Input.KEY_RCTRL && input.isKeyDown(Input.KEY_LCTRL))
    }

    fun droneHotkeyPressed(slot: Int, powerDown: Boolean) {
        if (pauseWindow != null || currentWindow != null) return
        changeDronePower(slot, !powerDown)
    }

    /** DroneControl::SelectArmament / DeselectArmament from Lua: the drone box click (toggle) and power-off. */
    fun luaSelectDrone(index: Int) {
        val slot = luaDroneBoxSlot(index) ?: return
        changeDronePower(slot, ship.drones?.drones?.get(slot)?.powered != true)
    }

    fun luaDeselectDrone(index: Int) {
        val slot = luaDroneBoxSlot(index) ?: return
        changeDronePower(slot, false)
    }

    /** The drone system slot of the drone in DroneControl's box [index] ([hsDroneBoxes]), if it is still on the ship. */
    private fun luaDroneBoxSlot(index: Int): Int? {
        val drones = ship.drones ?: return null
        val info = hsDroneBoxes.getOrNull(index) ?: return null
        return drones.drones.indexOfFirst { it === info }.takeIf { it >= 0 }
    }

    private fun changeDronePower(slot: Int, powered: Boolean) {
        val drones = ship.drones ?: return
        val info = drones.drones.getOrNull(slot) ?: return
        try {
            if (drones.isHackActive && info.instance != null) return
            val wasPowered = info.instance?.isPowered == true
            val accepted = drones.setDronePower(slot, powered)
            if (accepted) drones.hsUserPowered[slot] = powered
            val nowPowered = info.instance?.isPowered == true
            when {
                wasPowered && !nowPowered -> powerDownSound.play()
                !wasPowered && nowPowered -> powerUpSound.play()
                !wasPowered && powered -> {
                    powerUpFailSound.play()
                    dronePowerFailed(drones, slot, info)
                }
            }
            ftl.browser.BrowserDebug.record("drone", "power.request",
                "{\"slot\":$slot,\"type\":${ftl.browser.BrowserDebug.quote(info.type.name)},\"requested\":$powered,\"accepted\":$accepted,\"powered\":$nowPowered}")
        } finally {
            if (powered && xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.weapons.HsDroneControls.afterSelect(this, info)
        }
    }

    /** CrewControl::SelectPotentialCrew(false), then SelectCrew(false), native 1.6.9 0x4f2b90/0x4f2250. */
    fun hsSelectDroneCrew(pawn: xyz.znix.xftl.drones.AbstractIndoorsDrone.Pawn) {
        if (pawn.playerControllable && pawn.currentAction != AbstractCrew.Action.TELEPORTING && pawn !in hoveredCrew)
            hoveredCrew += pawn
        selectedCrew.clear()
        selectedCrew += hoveredCrew
    }

    fun systemPowerHotkeyPressed(type: Class<*>, powerUp: Boolean) {
        for (sys in ship.mainSystems) {
            if (sys.javaClass != type) continue

            changeSystemPower(sys, powerUp)
        }
    }

    private fun changeSystemPower(sys: MainSystem, increasePower: Boolean) {
        val prevPower = sys.powerSelected

        if (increasePower) {
            sys.increasePower()
        } else {
            sys.decreasePower()
        }

        if (sys.powerSelected > prevPower) {
            powerUpSound.play()
        } else if (sys.powerSelected < prevPower) {
            powerDownSound.play()
        } else if (increasePower) {
            powerUpFailSound.play()
            // PowerManager's failed power-up: the system had room for the step, so the reactor was short.
            val step = if (sys is Shields) 2 else 1
            if (!sys.isPowerLocked && prevPower + step <= sys.undamagedEnergy)
                noPowerWarning.startFor(NO_POWER_TIME)
        }
    }

    private fun updateBeamTargeting(mouseX: Int, mouseY: Int) {
        val beam = beamTargeting ?: return

        val point = Point(beamTargetingStartPos)

        val delta = ConstPoint(mouseX, mouseY) - point

        // If the mouse is too close to where the beam starts, no beam is drawn.
        beam.visible = delta.distToSq(ConstPoint.ZERO) > MIN_BEAM_LENGTH * MIN_BEAM_LENGTH
        if (!beam.visible)
            return

        beam.angle = atan2(delta.y.toDouble(), delta.x.toDouble()).toFloat()

        beam.updateHitRooms()
    }

    private fun targetBeamWeapon() {
        val beam = beamTargeting ?: error("Called targetBeamWeapon without beam")
        beamTargeting = null

        // Hyperspace targetable artillery: the drawn beam becomes the artillery's aim.
        val hsArt = hsArtilleryBeam
        hsArtilleryBeam = null
        if (hsArt != null && beam.weapon === hsArt.browserWeapon) {
            xyz.znix.xftl.hs.systems.HsArtillery.setAim(hsArt, beam)
            return
        }

        val weaponIndex = ship.hardpoints.indexOfFirst { it.weapon == beam.weapon }
        val weapons = ship.weapons!!
        beam.weapon.autofireOverride = if (targetingModifier || isCtrlDown()) !weapons.autofire else null
        ship.weapons!!.selectedTargets.targetBeam(weaponIndex, beam)
    }

    // Dispatch actions from the UI - this is only called when the game is not paused, so dispatch
    // everything from here so a player can cancel their actions if they remain paused.
    fun update() {
        ship.weapons?.selectedTargets?.fireChargedWeapons()
    }

    fun updateAlways(dt: Float) {
        // Always called, whether or not the player is paused.
        // This is therefore only to be used for UI stuff.
        xyz.znix.xftl.systems.BatteryEnergySource.advanceFlash(dt)
        if (touch != null && (!touchButtonsReady || touchCrewMaxPage != hsCrewMaxPage())) {
            touchButtonsReady = true
            updateButtons()
        }
        disarmUnusableWeapon()
        // Hyperspace CommandGui::OnLoop hook (MoreInfoButton.cpp): a toggled More Info mode reaches the options.
        if (HS.active) xyz.znix.xftl.hs.render.HsMoreInfo.onLoop()
        touch?.update(dt)
        if (xyz.znix.xftl.hs.HS.luaActive) xyz.znix.xftl.hs.systems.HsSystemBox.playerFrame(game)
        if (xyz.znix.xftl.hs.HS.luaActive) xyz.znix.xftl.hs.systems.HsSystemBox.enemyFrame(game)
        if (HS.luaActive) hsDroneBoxes = ship.drones?.drones?.filterNotNull() ?: emptyList()
        // Hyperspace CrewBox::OnLoop (CustomCrew.cpp): every crew box sets its power buttons from PowerReady each frame,
        // so POWER_READY (and POWER_REQ) run every frame (oracle ps-m1-ev ev|idle POWER_READY).
        if (HS.luaActive) for (crew in hsVisibleCrew()) for (p in xyz.znix.xftl.hs.crew.HsCrew.ex(crew).crewPowers)
            if (p.enabled && !p.def.hideButton) xyz.znix.xftl.hs.crew.HsCrewUi.buttonActive(crew, p)
        doorCursorTime += dt
        (currentWindow as? DialogueWindow)?.updateChoiceClock(dt)
        tutorialVisuals?.let { visuals ->
            visuals.update(dt)
            val slot = visuals.weaponSlot
            // Native ArmamentBox updates the shared tracker before its empty
            // box return; only a slot beyond the displayed capacity is absent.
            if (slot in 0 until (ship.weaponSlots ?: 0))
                visuals.updateWeapon(dt)
        }
        insufficientScrapTimer -= dt
        if (insufficientScrapTimer < 0)
            insufficientScrapTimer = 0f

        // The resource number animations run while paused
        for (anim in resourceDeltaAnimations) {
            anim.update(dt)
        }
        resourceDeltaAnimations.removeIf { it.finished }
    }

    private val deferredArmamentBoxes = ArrayList<() -> Unit>()

    /** How many [systemsBarButtons] belong to the systems themselves (before weapons/drones). */
    private var systemButtonCount = 0

    fun render(gc: GameContainer, g: Graphics) {
        width = gc.width
        height = gc.height

        touch?.let {
            prepareResourceMessages()
            it.render(gc, g)
            val sceneTint = Graphics.tint
            Graphics.tint = statusTint
            g.pushTransform()
            // the resource counters move with the status bar (HudLayout)
            g.translate((TouchMode.hudX + HudLayout.dx(HudLayout.Group.STATUS)).f, HudLayout.dy(HudLayout.Group.STATUS).f)
            for (anim in resourceDeltaAnimations) anim.draw(g)
            g.popTransform()
            Graphics.tint = sceneTint
            if (currentWindow == null && game.playerHasTooManyCrew()) showShipWindow(ShipWindow.Tab.CREW, true)
            return
        }

        // Update the buttons if crew have been added or removed, as this
        // moves around the save/load position buttons.
        // We have to do this here since we can't safely call updateButtons
        // mid-way through drawing.
        if (lastCrewCount != hsBoxCrew().size || lastCrewPage != hsCrewPageNow()) {
            updateButtons()
            lastCrewCount = hsBoxCrew().size
            lastCrewPage = hsCrewPageNow()
        }

        // The subsystems panel pops responsively (flush left vs right of
        // the reactor column); when it moves, its power buttons must be
        // rebuilt at the new spot. This has to happen BEFORE any drawing:
        // updateButtons() clears BOTH button lists, and
        // drawSystems/drawSubSystems only repopulate them while
        // updatingButtons is true (ie during this same frame).
        val (subBoxX, subBoxY) = computeSubSysBox(gc)
        if (subBoxX != lastSubSysBoxX || subBoxY != lastSubSysBoxY) {
            lastSubSysBoxX = subBoxX
            lastSubSysBoxY = subBoxY
            updateButtons()
        }
        // The layout (HudLayout) moved a group: its buttons are built again at the new place.
        if (layoutShiftsChanged()) updateButtons()

        // The systems strip draws in its own coordinate space, anchored to
        // the bottom-left, scaled up on touch so its buttons are easier to
        // tap. Input for its buttons is mapped back through toBarSpace.
        g.pushTransform()
        g.translate(gdx(HudLayout.Group.SYSTEMS).f, gdy(HudLayout.Group.SYSTEMS) + height * (1 - systemsBarScale))
        g.scale(systemsBarScale, systemsBarScale)
        drawSystems(g)
        // SystemControl::OnRender (1.6.14 0x4c7e80) draws the subsystem holder and its label before the system boxes,
        // the subsystem boxes with the others, and CommandGui::RenderStatic (0x535070) draws all of it before
        // CombatControl's weapon and drone boxes (0x580760): with ten systems the drone box covers the subsystem
        // icons (frame pair u1v-b b-all). Drawn in screen space, outside the strip's touch scale.
        g.popTransform()
        drawSubSystems(gc)
        g.pushTransform()
        g.translate(gdx(HudLayout.Group.SYSTEMS).f, gdy(HudLayout.Group.SYSTEMS) + height * (1 - systemsBarScale))
        g.scale(systemsBarScale, systemsBarScale)
        var subSystemsDrawn = false
        // CommandGui::MouseMove (HS 1.6.9 0x5217c0) hands the same point to CombatControl and then SystemControl, so a
        // subsystem box under a drone box past the fourth keeps its hover and its tooltip wins (oracle ps-u1-d5 d5-h4:
        // the fifth drone box glows, the tooltip is the sensors').
        var subSystemTooltip: ITooltipProvider? = null
        fun drawSubSystemBoxes() {
            if (subSystemsDrawn) return
            subSystemsDrawn = true
            g.pushTransform()
            g.scale(1f / systemsBarScale, 1f / systemsBarScale)
            g.translate(-gdx(HudLayout.Group.SYSTEMS).f, -gdy(HudLayout.Group.SYSTEMS) - height * (1 - systemsBarScale))
            val tooltipBefore = g.tooltip
            for (button in subSystemButtons) drawButton(g, button, button.renderScale)
            val label = subSystemsLabelOrigin
            if (label != null && currentWindow == null && pauseWindow == null &&
                mousePos.x in label.x + 8..label.x + 156 && mousePos.y in label.y + 45..label.y + 83)
                g.tooltip = subSystemsLabelTooltip
            if (g.tooltip !== tooltipBefore) subSystemTooltip = g.tooltip
            g.popTransform()
        }
        // CommandGui::RenderStatic draws SystemControl before CombatControl, so the
        // weapon and drone panels' glow lies over the system bars, under their slots.
        var draggedArmament: Button? = null
        for ((i, button) in systemsBarButtons.withIndex()) {
            if (i == systemButtonCount) {
                drawSubSystemBoxes()
                for (box in deferredArmamentBoxes) box()
                deferredArmamentBoxes.clear()
            }
            // ArmamentControl::OnRender (0x56fb70) leaves the dragged box's slot empty, and
            // RenderDragging (0x56ecf0) draws the box at its slot moved by mouse - anchor.
            if (isDraggedArmament(button)) {
                draggedArmament = button
                continue
            }
            button.draw(g)
        }
        drawSubSystemBoxes()
        for (box in deferredArmamentBoxes) box()
        deferredArmamentBoxes.clear()
        draggedArmament?.let {
            g.pushTransform()
            g.translate((mousePos.x - weaponDragAnchor.x) / systemsBarScale, (mousePos.y - weaponDragAnchor.y) / systemsBarScale)
            it.draw(g)
            g.popTransform()
        }
        subSystemTooltip?.let { g.tooltip = it }
        drawBarWarnings(g)
        g.popTransform()
        if (HudLayout.on) reportLayoutExtents()

        // Draw the buttons last, so they don't disappear for a frame
        // when they're updated. The top row was drawn before the target box (renderTopRow).
        for (button in buttons) {
            if (button in subSystemButtons) continue
            if (topRow.any { it === button }) continue
            val s = button.renderScale
            if (s == 1f) {
                button.draw(g)
                continue
            }

            // Touch-scaled buttons draw larger than vanilla, anchored at
            // their position - Button.contains() converts hit-testing to
            // match.
            g.pushTransform()
            g.translate(button.pos.x.f, button.pos.y.f)
            g.scale(s, s)
            g.translate(-button.pos.x.f, -button.pos.y.f)
            button.draw(g)
            g.popTransform()
        }

        // Hyperspace SPACE_STATUS render event around SpaceStatus::OnRender
        val luaSpace = if (HS.luaActive) xyz.znix.xftl.hs.render.HsRenderEvents.pre(xyz.znix.xftl.hs.lua.LuaApi.RE_SPACE_STATUS) else 0
        // SpaceStatus stands in the top strip of the status bar's group (between the hull and the options): it moves with
        // it (HudLayout), a script's hazard icons too (HudLuaMap)
        if (luaSpace >= 0) inGroup(g, HudLayout.Group.STATUS) { drawSpaceStatus(g) }
        if (HS.luaActive) xyz.znix.xftl.hs.render.HsRenderEvents.post(xyz.znix.xftl.hs.lua.LuaApi.RE_SPACE_STATUS, luaSpace)
        // Hyperspace SHIP_STATUS render event around ShipStatus::OnRender, which CommandGui::RenderStatic (0x535070)
        // draws after the FTL button, the systems and subsystems, the weapons and SpaceStatus: what a script draws
        // there (Multiverse's tutorial boxes) lies over the HUD below it (oracle bt-mv-tutorial4, 04-toggle-2).
        val luaStatus = if (HS.luaActive) xyz.znix.xftl.hs.render.HsRenderEvents.pre(xyz.znix.xftl.hs.lua.LuaApi.RE_SHIP_STATUS) else 0
        if (luaStatus >= 0) drawTopBar(g)
        if (HS.active) {
            // drawn inside ShipStatus::OnRender, so lit like the status above a window's dimming (oracle ib-mv-eq
            // map-on, equip-on: the magnifier stays bright over the map and the ship screen)
            val tint = Graphics.tint
            Graphics.tint = statusTint
            // Hyperspace places the button on the 1280 x 720 frame by the subsystems: it keeps to them (HudLayout)
            g.pushTransform()
            g.translate(moreInfoX.f, moreInfoY.f)
            xyz.znix.xftl.hs.render.HsMoreInfo.render(game, g)
            g.popTransform()
            Graphics.tint = tint
        }
        // Hyperspace TriggeredEvents.cpp: ShipStatus::OnRender hook (triggered event boxes and warnings), so lit like the
        // status over a window's dimming (oracle ps-u1-trig t-ship: the timer boxes stay bright over the ship screen)
        if (HS.active) {
            val tint = Graphics.tint
            Graphics.tint = statusTint
            val tg = xyz.znix.xftl.hs.events.HsTriggeredGui
            if (touch == null && HudLayout.on) {
                // the boxes below the resources and the scrap stand in the status bar's group; "topright" ones are put
                // against the 1280 x 720 frame's top right corner (TriggeredEventGui::CreateBoxes, x 1277): the flight
                // frame's top right corner, as the version label
                inGroup(g, HudLayout.Group.STATUS) {
                    val mx = gc.input.mouseX - gdx(HudLayout.Group.STATUS)
                    val my = gc.input.mouseY - gdy(HudLayout.Group.STATUS)
                    tg.renderPart(game, g, tg.PART_DEFAULT, mx, my)
                    tg.renderPart(game, g, tg.PART_SCRAP, mx, my)
                }
                val rx = xyz.znix.xftl.hs.render.HsOverlay.flightRight() - 1280f
                g.pushTransform()
                g.translate(rx, 0f)
                tg.renderPart(game, g, tg.PART_TOP_RIGHT, gc.input.mouseX - rx.toInt(), gc.input.mouseY)
                g.popTransform()
                inGroup(g, HudLayout.Group.STATUS) { tg.renderPart(game, g, tg.PART_WARNINGS, 0, 0) }
            } else inGroup(g, HudLayout.Group.STATUS) {
                tg.render(game, g, gc.input.mouseX - gdx(HudLayout.Group.STATUS), gc.input.mouseY - gdy(HudLayout.Group.STATUS))
            }
            Graphics.tint = tint
        }
        if (HS.luaActive) xyz.znix.xftl.hs.render.HsRenderEvents.post(xyz.znix.xftl.hs.lua.LuaApi.RE_SHIP_STATUS, luaStatus)
        if (g.tooltip == null && currentWindow == null && crewSelectionRectangle == null)
            crewTooltip.show(g)
        inGroup(g, HudLayout.Group.STATUS) { inDangerWarning.draw(g) }
        jumpButtonRef?.let { drawEnginesWarning(g, it) }

        // Draw the floating numbers that show a change in a resource
        val sceneTint = Graphics.tint
        Graphics.tint = statusTint
        inGroup(g, HudLayout.Group.STATUS) {
            for (anim in resourceDeltaAnimations) {
                anim.draw(g)
            }
        }
        Graphics.tint = sceneTint

        updatingButtons = false

        // If the player's ship is full of crew, open the window to dismiss one.
        // Don't override another window to do this, however.
        if (currentWindow == null && game.playerHasTooManyCrew()) {
            showShipWindow(ShipWindow.Tab.CREW, true)
        }
    }

    /** RenderReactorBar.cpp displayLevel: how many reactor bars show (27 and a "+N" text above 29 bars). */
    private fun hsReactorDisplayLevel(maxPower: Int) = if (maxPower > 29) 27 else 29

    private fun drawSystems(g: Graphics) {
        // The power tree's wire goes under its energy bars, which are drawn after it.
        var totalPower = ship.purchasedReactorPower
        ship.backupBattery?.let { totalPower += it.contributedPower }
        // Hyperspace (RenderReactorBar.cpp): the mask stops at displayLevel (27 above 29 bars, else 29)
        val maskedPower = if (xyz.znix.xftl.hs.HS.active) minOf(totalPower, hsReactorDisplayLevel(totalPower)) else totalPower
        val fullPowerHeight = (maskedPower - 1) * 9
        val availablePowerHeight = (ship.powerAvailable - 1) * 9

        val powerTreeX = 86 - 53
        val powerTreeY = height - 21 - 302
        val powerTreeMaskY = powerTreeY + 27
        val powerIsAvailable = ship.powerAvailable > 0
        val powerMaskImg = game.getImg("img/wire_left_mask.png")
        val powerWireImg = game.getImg("img/wireUI/wire_full.png")

        Utils.drawStenciled(Utils.StencilMode.BLOCKING, {
            powerMaskImg.draw(powerTreeX.f + 4, powerTreeMaskY.f - fullPowerHeight)
        }) {
            powerWireImg.draw(powerTreeX.f, powerTreeY.f, 0.5f)
        }

        // Have to check since this draws the first system's power wire too,
        // and it's not masked off.
        if (powerIsAvailable) {
            Utils.drawStenciled(Utils.StencilMode.BLOCKING, {
                powerMaskImg.draw(powerTreeX.f + 4, powerTreeMaskY.f - availablePowerHeight - 1)
            }) {
                // The power wire is taller than the mask (and way taller
                // than it needs to be), so the top shows if almost all
                // the ship's power is used.
                val maxHeight = powerMaskImg.height
                val exclusion = powerWireImg.height - maxHeight
                powerWireImg.draw(
                    powerTreeX.f, powerTreeY.f + exclusion,
                    powerTreeX.f + powerWireImg.width, powerTreeY.f + powerWireImg.height,
                    0f, exclusion.f,
                    powerWireImg.width.f, powerWireImg.height.f
                )
            }
        }

        drawReactorPower(g)

        // SystemControl::MouseMove (0x004c44a0) hovers the reactor's rect, strictly inside: 28 wide from x 12 and
        // 9 px per bar (set by the render, 0x004c7a8e). OnLoop (0x004c9d70) then shows tooltip_powerTotal.
        val (barMouseX, barMouseY) = toBarSpace(mousePos.x, mousePos.y)
        val reactorRectTop = height - 34 - 9 * (totalPower - 1) - 1
        if (barMouseX > 12 && barMouseX < 12 + 28 && barMouseY > reactorRectTop &&
            barMouseY < reactorRectTop + 9 * totalPower
        ) {
            g.tooltip = reactorTooltip
        }

        // Draw the systems and the wires under them
        var weaponPowerX: Int? = null
        var dronePowerX: Int? = null
        var powerX = 58
        val powerY = height - 69
        for ((i, system) in ship.mainSystems.withIndex()) {
            // Draw the power bar to the next item
            val wireX = powerX + 31
            val wireY = powerY +
                    45 + // Top of the power button image to the bottom
                    12 + // Distance between the power button and the main horizontal wire
                    -26 // Go back up to the top of the wire image

            // Save the position of the weapon and drone power icons, since
            // they're used to position the weapon and drone selection boxes.
            if (system is Shields)
                shieldBoxPos = ConstPoint(powerX, powerY)
            if (system is Weapons)
                weaponPowerX = wireX
            if (system is Drones)
                dronePowerX = wireX

            if (updatingButtons) {
                val powerPos = ConstPoint(powerX + 19, powerY + 19)
                systemsBarButtons += SystemPowerButton(powerPos, system)

                systemsBarButtons += system.makeExtraButtons(powerPos)
            }

            powerX += systemBoxAdvance(system)

            // Don't draw the bar under the last item - since each item draws the
            // wire to the next item, this would result in a wire sticking out.
            if (i == ship.mainSystems.size - 1)
                continue
            // Hyperspace's SystemControl::RenderPowerBar draws the system wires only with more than seven system
            // boxes (main systems and subsystems; oracle r2-ships: the Sylvan's seven boxes have none).
            if (xyz.znix.xftl.hs.HS.active && ship.mainSystems.size + ship.subSystems.size <= 7)
                continue

            val lastSystem = i == ship.mainSystems.size - 2
            // The wire is part of the box: a script's SystemBox.location moves it too.
            val movedBox = if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.systems.HsSystemBox.existing(system) else null
            val shownWireX = wireX + (movedBox?.shiftX ?: 0)
            val shownWireY = wireY + (movedBox?.shiftY ?: 0)

            // Hyperspace RenderPowerBar (RenderReactorBar.cpp): a custom system, a script-set xOffset and the drone
            // system get the stretched wire_custom (the box step minus the connector) and its connector, the cap before
            // the last powered box; drawn once, at full alpha while power is spare, else at half
            if (xyz.znix.xftl.hs.HS.active && (xyz.znix.xftl.ai.nativeSystemId(system) >= xyz.znix.xftl.hs.systems.HsSystems.SYS_CUSTOM_FIRST ||
                    !xyz.znix.xftl.hs.systems.HsSysExt.of(system).usingDefaultOffset || system is Drones)) {
                val connector = game.getImgIfExists(if (lastSystem) "img/wireUI/wire_custom_connector_cap.png" else "img/wireUI/wire_custom_connector.png")
                val wire = game.getImgIfExists("img/wireUI/wire_custom.png")
                val width = maxOf(0, systemBoxAdvance(system) - (connector?.width ?: 0))
                val alpha = if (powerIsAvailable) 1f else 0.5f
                wire?.draw(shownWireX.f, shownWireY.f, width.f, wire.height.f, Colour(1f, 1f, 1f, alpha))
                connector?.draw((shownWireX + width).f, shownWireY.f, alpha)
                continue
            }

            val wireWidth = when {
                // Remember that we'll only run this if this isn't the last system,
                // so we won't be drawing a wire under weapons if drones isn't installed.
                system is Weapons -> {
                    // Draw the wire that goes under the weapons to the drone system
                    when (ship.weaponSlots) {
                        4 -> "456"
                        else -> "456_${ship.weaponSlots!!}weapon"
                    }
                }

                system.insertButtonSpace -> "54"
                else -> "36"
            }
            val image = when (lastSystem) {
                true -> game.getImg("img/wireUI/wire_${wireWidth}_cap.png")
                false -> game.getImg("img/wireUI/wire_$wireWidth.png")
            }

            // The wire does indeed get drawn twice if power is available, the colours match vanilla.
            image.draw(shownWireX.f, shownWireY.f, 0.5f)
            if (powerIsAvailable) {
                image.draw(shownWireX.f, shownWireY.f)
            }
        }

        if (updatingButtons)
            systemButtonCount = systemsBarButtons.size

        // If a weapon is being targeted, check that our click event is still the game's active click
        // event. This ensures that if the click event is cancelled or overridden, targeting mode
        // is disabled.
        if (targetingSelectedWeapon != null && selectWeaponClickEvent != game.clickEvent) {
            targetingSelectedWeapon = null
            selectWeaponClickEvent = null
        }

        // Find the longest charge time of all equipped weapons
        maxWeaponChargeTime = ship.hardpoints.stream()
            .map { it.weapon }
            .filter { Objects.nonNull(it) }
            .map { it!!.chargeTime }
            .reduce { a, b -> Math.max(a, b) }
            .orElse(1f)

        // Draw the weapons box
        // Note that some modded ships don't have a weapons system
        val weapons = ship.weapons
        if (weapons != null) {
            val weaponBoxX = weaponPowerX!! + 1
            weaponBoxXForWarnings = weaponBoxX
            deferredArmamentBoxes += { drawWeaponBox(weaponBoxX, "weapons_label", ship.weaponSlots!!) }

            // Native WeaponControl only draws the toggle for three/four slots.
            if (updatingButtons && ship.weaponSlots!! > 2) {
                val autofire = AutofireButton(autofireButtonPos(weaponBoxX))
                autofire.renderScale = systemsBarScale
                buttons += autofire
            }

            for (i in 0 until ship.weaponSlots!!) {
                if (!updatingButtons)
                    continue

                // The origin position of the weapon button
                val wx = weaponBoxX + WEAPON_BOX_GLOW + 12 + i * 97
                val wy = weaponBoxY + 12 + 4

                val weapon = ship.hardpoints[i].weapon

                systemsBarButtons += object : WeaponDroneButton(ConstPoint(wx, wy), i, ConstPoint(87, 39)) {
                    override val ownerSystem: MainSystem? get() = ship.weapons
                    override val tutorialPowerFlashAlpha: Float get() = tutorialVisuals?.weaponAlpha(i) ?: 0f
                    override val empty: Boolean get() = weapon == null
                    override val name: String get() = weapon!!.type.translateShort(game)
                    override val requiredPower: Int get() = weapon!!.hsRequiredPower
                    override val chargeTime: Float get() = weapon!!.chargeTime
                    override val chargeProgress: Float get() = weapon!!.chargeProgress
                    override fun chargeBarSize(full: Int): Int = ship.weapons!!.chargeBarHeight(weapon!!, full)
                    override val zoltanPower: Int get() = ship.weapons!!.getWeaponForcedPower(i)
                    override val isPowered: Boolean get() = weapon!!.isPowered
                    override val isCharged: Boolean get() = weapon!!.isCharged
                    override val isTargeted: Boolean get() = ship.weapons!!.selectedTargets.getTarget(i) != null
                    override val isSelectingTarget: Boolean get() = targetingSelectedWeapon == i
                    override val isSelectingAutofire: Boolean get() = isAimingAutofire()
                    override val isTargetAutofire: Boolean get() = ship.weapons!!.isAutofire(i)
                    override val hasChargeBar: Boolean get() = true
                    override val isBeingHacked: Boolean get() = ship.weapons!!.isHackActive
                    override val droneCooldownProgress: Float? get() = null
                    override val tooltip: ITooltipProvider? get() = weapon?.weaponBarTooltip

                    override fun click(button: Int) {
                        when (button) {
                            Input.MOUSE_LEFT_BUTTON -> weaponHotkeyPressed(i, false, isCtrlDown())
                            Input.MOUSE_RIGHT_BUTTON -> weaponHotkeyPressed(i, true)
                        }
                    }

                    override fun draw(g: Graphics) {
                        // Hyperspace: a script moved ArmamentBox::location.
                        val moved = xyz.znix.xftl.hs.lua.LuaAdaptersArmament.boxWrites(ship, i)
                        if (moved != null) { g.pushTransform(); g.translate(moved.dx.f, moved.dy.f) }
                        super.draw(g)

                        // WeaponBox::RenderBox1: missile weapons show Missile.png at the box
                        // origin (8px left of the outline) + (39,10), 4px higher for
                        // weapons with two or more charge levels, in the slot colour.
                        if (weapon != null && weapon.type.missilesUsed != 0) {
                            val lift = if ((weapon.type.chargeLevels ?: 0) >= 2) 4 else 0
                            game.getImg("img/Missile.png").draw(pos.x + 31, pos.y + 10 - lift, mainColour)
                        }

                        if (weapon != null && weapon.type.chargeLevels != null) {
                            drawChargedShots()
                        }

                        if (weapon != null && weapon.type.boost != null) {
                            drawChainIcon()
                        }

                        // Hyperspace <showNumericalWeaponCooldown>: cooldown, boosted damage and shots left above the box.
                        if (weapon != null && xyz.znix.xftl.hs.weapons.HsCooldownNumbers.enabled())
                            xyz.znix.xftl.hs.weapons.HsCooldownNumbers.draw(game, g, weapon, i, isTargeted, isTargetAutofire, pos.x, pos.y, size.x)
                        if (moved != null) g.popTransform()
                    }

                    private fun drawChargedShots() {
                        requireNotNull(weapon)

                        val filter = mainColour
                        val max = weapon.maxTotalCharges
                        val ready = weapon.totalReadyCharges
                        val width = 11
                        val baseX = pos.x + (size.x - max * 11) / 2
                        val y = pos.y + 25

                        for (charge in 0 until max) {
                            val suffix = when {
                                charge < ready -> "use"
                                else -> "on"
                            }

                            val img = game.getImg("img/combatUI/icon_chain_$suffix.png")
                            val x = baseX + charge * width
                            img.draw(x, y, filter)
                        }
                    }

                    private fun drawChainIcon() {
                        requireNotNull(weapon)
                        val boost = weapon.type.boost
                        requireNotNull(boost)

                        val clockOn = when {
                            weapon.chainCount == 0 -> false
                            !isPowered -> false
                            else -> true
                        }

                        val mode = when (clockOn) {
                            true -> "on"
                            false -> "off"
                        }
                        val iconName = when (boost.type) {
                            AbstractWeaponBlueprint.BoostType.COOLDOWN -> "img/combatUI/icon_clock_$mode.png"
                            AbstractWeaponBlueprint.BoostType.DAMAGE -> "img/combatUI/icon_arrow_$mode.png"
                        }
                        val icon = game.getImg(iconName)

                        val filter = when (clockOn) {
                            true -> mainColour
                            false -> Colour.white // Don't filter the already-greyed image
                        }
                        icon.draw(pos.x + 32, pos.y + 20, filter)

                        if (clockOn) {
                            val text = "+" + weapon.chainCount
                            weaponNameText.drawString(pos.x + 50f, pos.y + 31f, text, filter)
                        }
                    }
                }
            }
        }

        // Draw the drone area, if it's installed
        val drones = ship.drones
        if (drones != null) {
            val droneBoxX = dronePowerX!! + 1
            droneBoxXForWarnings = droneBoxX
            deferredArmamentBoxes += { drawWeaponBox(droneBoxX, "drones_label", ship.droneSlots!!) }

            // Draw the in-operation drone boxes - this seems very similar to weapons
            for ((i, info) in drones.drones.withIndex()) {
                val drone = info?.type
                if (!updatingButtons)
                    break

                // The origin position of the drone button
                val pos = ConstPoint(
                    droneBoxX + WEAPON_BOX_GLOW + 4 + i * 97,
                    weaponBoxY + 12 + 4
                )

                systemsBarButtons += object : WeaponDroneButton(pos, i, ConstPoint(95, 39)) {
                    override val ownerSystem: MainSystem? get() = ship.drones
                    override val empty: Boolean get() = drone == null
                    override val name: String get() = drone!!.translateShort(game)
                    override val requiredPower: Int get() = drone!!.power
                    override val chargeTime: Float get() = error("Can't get charge time for drone")
                    override val chargeProgress: Float get() = error("Can't get charge progress for drone")
                    override val zoltanPower: Int get() = drones.getDroneForcedPower(i)
                    override val isPowered: Boolean get() = info!!.instance?.isPowered == true
                    override val isCharged: Boolean get() = isPowered // Always use the charged colour
                    override val isTargeted: Boolean get() = false
                    override val isSelectingTarget: Boolean get() = false
                    override val hasChargeBar: Boolean get() = false
                    override val isBeingHacked: Boolean get() = drones.isHackActive && info?.instance != null
                    override val droneCooldownProgress: Float?
                        get() = info?.cooldown?.let { it / AbstractDrone.DRONE_DESTROYED_COOLDOWN }
                    // DroneBox's tooltip text (1.6.14 0x56d960, shown by ArmamentBox::OnLoop like a weapon's): the
                    // description, a space and a blank line, the state (rebuilding while Drone::destroyedTimer runs,
                    // else undeployed, powered_deployed or unpowered_deployed), then the slot's hotkey and the rearrange
                    // line (frame pair u1v-c c-h-x1: box at the mouse + 16, 300 px wide at most like a weapon's).
                    private val slotTooltip = object : xyz.znix.xftl.weapons.AbstractWeaponInstance.WeaponButtonTooltip(game, "") {
                        override fun getText(): String {
                            val body = info ?: return ""
                            val tr = game.translator
                            val state = when {
                                body.cooldown != null -> "rebuilding"
                                !body.deployedRaw -> "undeployed"
                                body.powered -> "powered_deployed"
                                else -> "unpowered_deployed"
                            }
                            // Hyperspace's drone4..6 (drone_slot_4..6) name the boxes past three (oracle ps-u1-d5 d5-h3: "Hotkey: 8")
                            val key = armamentTooltipKey(false, i)
                            return (body.type.desc?.let { tr[it] } ?: "") + " \n\n" + tr[state] + "\n\n" +
                                    tr["hotkey"].replace("\\1", key) + "\n" + tr["rearrange"]
                        }
                    }
                    override val tooltip: ITooltipProvider? get() = if (info == null) null else slotTooltip

                    override fun click(button: Int) {
                        if (button == Input.MOUSE_LEFT_BUTTON) changeDronePower(i, true)
                        if (button == Input.MOUSE_RIGHT_BUTTON) changeDronePower(i, false)
                    }

                    override fun draw(g: Graphics) {
                        super.draw(g)

                        if (info?.instance != null) {
                            game.getImg("img/ui_icons/icon_drones.png").draw(pos.x + 43 - 9, pos.y + 18 - 8, mainColour)
                        }
                    }
                }
            }
        }

    }

    /** Hyperspace systemPositions subSystemOffset (default 1015) against the vanilla box x. */
    private fun hsSubSystemShift(): Int = if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.systems.HsSystems.subSystemOffset() - 1015 else 0

    /** SystemControl::sub_spacing: the extra room the subsystems label asks for ([drawSubSystems]). */
    private var subSystemSpacing = 0

    private fun computeSubSysBox(gc: GameContainer): Pair<Int, Int> {
        if (!PlatformSpecific.INSTANCE.isTouchUi)
            return Pair(gc.width - 252 + hsSubSystemShift() + gdx(HudLayout.Group.SUBSYSTEMS),
                gc.height - 47 + gdy(HudLayout.Group.SUBSYSTEMS))

        val reactorBars = ship.purchasedReactorPower +
                (ship.backupBattery?.contributedPower ?: 0)
        val boxX = if (reactorBars >= 12) 100 else 16
        val boxY = height - (119f * systemsBarScale).toInt() - 54
        return Pair(boxX, boxY)
    }

    /**
     * Hyperspace SystemControl::OnRender, dynamic subsystem layout: box_subsystems4.png cut around the boxes (at least four
     * places; missing ones step 36, 36, 51 from the last): the left edge and first pit at x + 7 (38 px), then per box the
     * stretched column 10 over the gap beyond 26 px and a pit (columns 12..38, 26 px) at x + 19, the last one with the
     * right edge (columns 135..end, 35 px). [frameX] moves SystemControl's 1280 px frame to the screen.
     */
    private fun drawHsSubSystemHolder(box: Image, layout: xyz.znix.xftl.hs.systems.HsSystemBox.Companion.SubLayout, frameX: Int, y: Float) {
        val gaps = intArrayOf(0, 36, 36, 51)
        val w = box.width.toFloat()
        val h = box.height.toFloat()
        val length = maxOf(4, layout.boxes.size)
        var prev = layout.origin
        fun blit(x: Float, sizeX: Float, from: Float, to: Float) = box.draw(x + frameX, y, x + frameX + sizeX, y + h, from, 0f, to, h)
        for (i in 0 until length) {
            val xPos = if (i < layout.boxes.size) layout.boxes[i].second else prev + gaps[i.coerceAtMost(3)]
            if (i == 0) {
                blit(xPos + 7f, 38f, 0f, 38f)
            } else {
                val gap = xPos - prev - 26
                if (gap > 0) blit(prev + 45f, gap.toFloat(), 10f, 11f)
                if (i == length - 1) blit(xPos + 19f, 35f, 135f, w) else blit(xPos + 19f, 26f, 12f, 38f)
            }
            prev = xPos
        }
    }

    private fun addSubSystemButtons(power: Button, extra: List<Button>) {
        buttons += power
        buttons += extra
        subSystemButtons += power
        subSystemButtons += extra
    }

    private fun drawSubSystems(gc: GameContainer) {
        val (boxX, boxY) = computeSubSysBox(gc)
        val label = game.translator["subsystems_label"]

        // SystemControl::CreateSystemBoxes: a label wider than 140px in font 62 (measurePrintLines,
        // rounded) gives sub_spacing = a third of the excess. The box art is then drawn in four pieces with the 1px
        // columns between its slots (x 43, 79, 122) stretched to sub_spacing + 1, and the i-th subsystem moves
        // sub_spacing * i to the right.
        // (the glyph extents, without the last glyph's trailing advance: native ru 155 px gives 5, fr 165 gives 8)
        val labelWidth = font.getExtentWidth(label)
        val spacing = if (labelWidth > 140) (labelWidth - 140) / 3 else 0
        subSystemSpacing = spacing
        val box = game.getImg("img/box_subsystems4.png")
        // Hyperspace CreateSystemBoxes / SystemControl::OnRender (CustomSystems.cpp): the subsystem boxes of the ship,
        // static (every one has a staticOffset) or the dynamic row, which redraws the holder art around them
        val hsLayout = if (xyz.znix.xftl.hs.HS.active && !PlatformSpecific.INSTANCE.isTouchUi)
            xyz.znix.xftl.hs.systems.HsSystemBox.subLayout(ship, spacing) else null
        val frameX = gc.width - 1280 + gdx(HudLayout.Group.SUBSYSTEMS)
        // SystemControl::MouseMove (HS 1.6.9 0x4b87d0): the label's tooltip ("subsystems") over the subsystem position
        // + 8..156, + 45..83; that position is the label centre - 87 and the boxes' location row (native frame pairs
        // u1v-h h-se-y680/y690, u1v-j)
        subSystemsLabelOrigin = if (PlatformSpecific.INSTANCE.isTouchUi) null
            else ConstPoint(if (hsLayout != null) hsLayout.origin + frameX else boxX - 13, boxY - 40)
        if (hsLayout != null && !hsLayout.static) {
            drawHsSubSystemHolder(box, hsLayout, frameX, (boxY - 6).toFloat())
        } else if (spacing <= 0) {
            box.draw(boxX - 6, boxY - 6)
        } else {
            var x = (boxX - 6).toFloat()
            val y = (boxY - 6).toFloat()
            val h = box.height.toFloat()
            for ((from, to) in listOf(0 to 43, 43 to 44, 44 to 79, 79 to 80, 80 to 122, 122 to 123, 123 to box.width)) {
                val w = if (to - from == 1) (spacing + 1).toFloat() else (to - from).toFloat()
                box.draw(x, y, x + w, y + h, from.toFloat(), 0f, to.toFloat(), h)
                x += w
            }
        }

        // The label is centred on the subsystem position + 87 + sub_spacing * 1.5 (Hyperspace's SystemControl::OnRender
        // rewrite keeps this: easy_printCenter(62, sub_spacing * 1.5 + 87 + subSystemPosition.x, ...)), in
        // COLOR_BUTTON_TEXT (25, 49, 51; oracle r2-ships) under Hyperspace.
        val centreX = if (hsLayout != null) hsLayout.origin + 87f + frameX + spacing * 1.5f else boxX + 74f + spacing * 1.5f
        // the panel's extent on the 1280 x 720 frame (HudLayout)
        val baseX = gc.width - 1280 + gdx(HudLayout.Group.SUBSYSTEMS)
        val baseY = gc.height - 720 + gdy(HudLayout.Group.SUBSYSTEMS)
        val panelLeft = minOf(subSystemsLabelOrigin?.x ?: (boxX - 13), boxX - 6)
        var panelRight = boxX - 6 + box.width + 3 * spacing
        for (b in subSystemButtons) panelRight = maxOf(panelRight, b.pos.x + b.size.x + 10)
        subSystemsExtent[0] = panelLeft - baseX
        subSystemsExtent[1] = boxY - 40 - baseY
        subSystemsExtent[2] = minOf(panelRight, gc.width) - panelLeft
        subSystemsExtent[3] = boxY - 6 + box.height - (boxY - 40)
        font.drawString(NativeFonts.centredStart(centreX - font.getWidth(label) / 2f, 0f), boxY + 23f, label,
            if (xyz.znix.xftl.hs.HS.active) TEXT_BUTTON_TEXT else UI_TEXT_COLOUR_1)

        // Add all the system buttons
        if (!updatingButtons) {
            return
        }

        fun addSubSys(x: Int, sys: SubSystem?) {
            if (sys == null)
                return

            val powerPos = ConstPoint(boxX + x, boxY - 21)
            addSubSystemButtons(SystemPowerButton(powerPos, sys), sys.makeExtraButtons(powerPos))
        }

        // Hyperspace: each box's icon 19 px in from its SystemControl location (x, 251), the frame 382 px down
        if (hsLayout != null) {
            for ((sys, x) in hsLayout.boxes) {
                val sub = sys as? SubSystem ?: continue
                val powerPos = ConstPoint(x + 19 + frameX, boxY - 21)
                addSubSystemButtons(SystemPowerButton(powerPos, sub), sub.makeExtraButtons(powerPos))
            }
            return
        }

        // Hyperspace systemPositions: staticOffset of each subsystem (defaults 0, 36, 72, 123), from the box + 6
        fun off(id: Int, vanilla: Int) = 6 + (if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.systems.HsSystems.staticOffset(id) ?: (vanilla - 6) else vanilla - 6)
        addSubSys(off(6, 6), ship.piloting)
        addSubSys(off(7, 42) + subSystemSpacing, ship.sensors)
        addSubSys(off(8, 78) + 2 * subSystemSpacing, ship.doorsSystem)
        addSubSys(off(12, 129) + 3 * subSystemSpacing, ship.backupBattery)
    }

    /**
     * Draw the stack of reactor power icons.
     *
     * Returns the height of the stack of power bars, and the height of the top
     * of the highest non-empty power bar.
     */
    private fun drawReactorPower(g: Graphics) {
        // Top-left corner of the bottom power bar
        val x = 12
        val baseY = height - 34

        val barHeight = 7
        val spacing = barHeight + 2

        var totalPower = ship.purchasedReactorPower
        ship.backupBattery?.let { totalPower += it.contributedPower }
        val hsCap = if (xyz.znix.xftl.hs.HS.active) hsReactorDisplayLevel(totalPower) else Int.MAX_VALUE
        var nextPowerIdx = 0
        // SystemControl::RenderPowerBar (1.6.9 0x4bb6a0; Hyperspace's RenderReactorBar.cpp rewrite keeps it): the
        // backup battery's unused bars come first, at the bottom, then the reactor's unused ones.
        for (type in EnergySource.REACTOR_COLUMN_ORDER) {
            val available = ship.powerAvailableTypes[type] ?: 0

            for (i in 0 until available) {
                if (nextPowerIdx >= hsCap) break
                val y = baseY - spacing * nextPowerIdx
                type.drawReactorPowerBar(g, x, y, 28, barHeight)

                nextPowerIdx++
            }
        }

        while (nextPowerIdx < totalPower && nextPowerIdx < hsCap) {
            val y = baseY - spacing * nextPowerIdx

            // A bar the reactor cannot give (an ion storm, a Hyperspace reactor status): crossed out in blue.
            if (nextPowerIdx >= ReactorBars.lostFrom(ship, totalPower)) {
                ReactorBars.drawLost(g, x, y)
            } else {
                g.colour = SYS_ENERGY_DEPOWERED
                g.drawRect(x, y, 28 - 1, 7 - 1)
            }

            nextPowerIdx++
        }

        // Hyperspace (RenderReactorBar.cpp): above 29 bars only 27 show, with "+N" for the unused power beyond them (green)
        // or a white "+", font 62 centred at (26, 48) of the system control frame (oracle wp7r-fix: height - 336 + 48)
        if (xyz.znix.xftl.hs.HS.active && totalPower > 29) {
            val text = hsReactorOverflowText()
            val colour = if (text != "+") Colour(100, 255, 100) else Colour.white
            hsReactorFont.printCenter(26f, (height - 336 + 48).toFloat(), text, colour)
        }
    }

    /**
     * Hyperspace's "+N" above a reactor column of more than 29 bars (RenderReactorBar.cpp): unusedPower is
     * GetAvailablePower() (currentPower.second - first, 1.6.14 0x647820) + the battery's spare - the bars above
     * GetMaxPower(), the spare power the reactor can give now, which [Ship.powerAvailable] already is (the limit taken
     * off once).
     */
    internal fun hsReactorOverflowText(): String {
        val overflow = ship.powerAvailable - 27
        return if (overflow > 0) "+$overflow" else "+"
    }

    fun renderMenus(container: GameContainer, g: Graphics) {
        // The power popup sits above the ship UI but under any windows.
        // Manipulating power auto-pauses the game, so show the AUTO-PAUSED
        // banner (the iPad port's own art) while it's open.
        powerPopup?.let { popup ->
            popup.draw(g)

            val autoPause = game.getImg("img/autopause.png")
            autoPause.draw(
                (container.width - autoPause.width) / 2,
                container.height - 16 - autoPause.height
            )
        }

        currentWindow?.let { if (!arrivalHidden) renderSingleMenu(container, g, it) }
        pauseWindow?.let { renderSingleMenu(container, g, it) }
        touch?.renderOverWindow(g)

        // The touch UI's room-selection overlay. Uses the iPad port's own
        // banner art from ftl.dat (img/autopause.png, img/
        // pause_roomselection.png), drawn centred like the vanilla pause
        // banner (img/Text_pause2.png) is in InGameState.render.
        if (roomSelectionMode) {
            val autoPause = game.getImg("img/autopause.png")
            val roomSelection = game.getImg("img/pause_roomselection.png")
            val centreX = container.width / 2

            // Anchored to the bottom of the screen (above the vanilla
            // pause banner's spot), AUTO-PAUSED block above ROOM SELECTION.
            val roomSelY = container.height - 16 - roomSelection.height
            val autoPauseY = roomSelY - 20 - autoPause.height

            autoPause.draw(centreX - autoPause.width / 2, autoPauseY)
            roomSelection.draw(centreX - roomSelection.width / 2, roomSelY)
        }

        // The touch weapon-targeting overlay, in the same bottom-anchored
        // banner style as the room-selection one, using the iPad port's
        // own art from ftl.dat (img/autopause.png + img/pause_target.png,
        // swapping to img/pause_target_beam.png while a beam is drawn).
        // The autofire arm mode pauses the game too (isPaused), so show
        // the auto-pause banner there as well - there's no iPad art for
        // "select a weapon", so it gets the single banner.
        if (PlatformSpecific.INSTANCE.isTouchUi && weaponTargetingMode) {
            val autoPause = game.getImg("img/autopause.png")
            val centreX = container.width / 2

            if (weaponTargetingMode) {
                val target = game.getImg(
                    if (beamTargeting != null) "img/pause_target_beam.png"
                    else "img/pause_target.png"
                )
                val targetY = container.height - 16 - target.height
                val autoPauseY = targetY - 20 - autoPause.height

                autoPause.draw(centreX - autoPause.width / 2, autoPauseY)
                target.draw(centreX - target.width / 2, targetY)
            } else {
                autoPause.draw(centreX - autoPause.width / 2, container.height - 16 - autoPause.height)
            }
        }

        // The touch room-picker overlay (teleporter send/recall, hacking
        // and mind control): same banner style, with the iPad port's art
        // for each picker. MIND THE ART'S FILE NAMING: 'arrive' is the
        // RECALL banner ("tap an enemy ship's room to retrieve any crew
        // inside" - the crew arrive back home) and 'leave' is the SEND
        // one ("tap an enemy ship's room to send your boarding team").
        if (PlatformSpecific.INSTANCE.isTouchUi && systemTargetingMode) {
            val autoPause = game.getImg("img/autopause.png")
            val banner = game.getImg(
                when (teleportMode) {
                    true -> "img/pause_teleport_leave.png"
                    false -> "img/pause_teleport_arrive.png"
                    null -> when {
                        isSelectingHackingTarget -> "img/pause_hacking.png"
                        else -> "img/pause_mind.png"
                    }
                }
            )
            val centreX = container.width / 2
            val bannerY = container.height - 16 - banner.height
            val autoPauseY = bannerY - 20 - autoPause.height

            autoPause.draw(centreX - autoPause.width / 2, autoPauseY)
            banner.draw(centreX - banner.width / 2, bannerY)
        }
    }

    private fun renderSingleMenu(container: GameContainer, g: Graphics, window: Window) {
        // Don't let tooltips show up through the tint
        g.tooltip = null

        // Centre the window. Touch-scaled windows (Window.renderScale)
        // are placed so the SCALED window is centred; the draw below
        // scales about the unscaled window's centre, which maps it
        // exactly onto that rectangle.
        val scale = window.renderScale
        positionMenuWindow(window)

        if (scale == 1f) {
            window.draw(g)
            return
        }

        val centreX = window.position.x + window.size.x / 2f
        val centreY = window.position.y + window.size.y / 2f
        g.pushTransform()
        g.translate(centreX, centreY)
        g.scale(scale, scale)
        g.translate(-centreX, -centreY)
        window.draw(g)
        g.popTransform()
    }

    fun drawWindowBackgroundTint(g: Graphics) {
        // Add the tint over all the regular game stuff to make the window clearer.
        g.colour = Colour(0f, 0f, 0f, 0.65f)
        g.fillRect(0, 0, width, height)
    }

    /**
     * The mouse layout's top row ([topRow]), drawn before the target box as CommandGui::RenderStatic (0x535070) does:
     * FTLButton::OnRender (0x559650, which Hyperspace's event buttons and the FTL_BUTTON render event go with), the ship,
     * store and options buttons, then CombatControl::OnRenderCombat (0x57c940). So the box lies over a top-row piece that
     * reaches it (HS oracle r31s-f3, Multiverse's boss frame over its storage button) instead of under it.
     */
    fun renderTopRow(g: Graphics) {
        if (touch != null) return
        for (button in buttons) {
            if (topRow.none { it === button }) continue
            val s = button.renderScale
            if (HS.luaActive && button is Buttons.JumpButton) {
                // Hyperspace FTL_BUTTON render event around FTLButton::OnRender
                val luaFtl = xyz.znix.xftl.hs.render.HsRenderEvents.pre(xyz.znix.xftl.hs.lua.LuaApi.RE_FTL_BUTTON)
                if (luaFtl >= 0) drawButton(g, button, s)
                xyz.znix.xftl.hs.render.HsRenderEvents.post(xyz.znix.xftl.hs.lua.LuaApi.RE_FTL_BUTTON, luaFtl)
                continue
            }
            drawButton(g, button, s)
        }
    }

    /** One HUD button at its touch scale (the loop in [render]). */
    private fun drawButton(g: Graphics, button: Button, s: Float) {
        if (s == 1f) { button.draw(g); return }
        g.pushTransform()
        g.translate(button.pos.x.f, button.pos.y.f)
        g.scale(s, s)
        g.translate(-button.pos.x.f, -button.pos.y.f)
        button.draw(g)
        g.popTransform()
    }

    private fun drawTopBar(g: Graphics) {
        val sceneTint = Graphics.tint
        Graphics.tint = statusTint
        // The ship's status moves with its group (HudLayout); the crew list below is drawn at its moved place.
        inGroup(g, HudLayout.Group.STATUS) { drawShipStatus(g) }
        Graphics.tint = sceneTint
        drawCrewList(g)
    }

    /** The hull, scrap, shields, resources, evade and oxygen of the top left (ShipStatus). */
    private fun drawShipStatus(g: Graphics) {
        val isHullBoxRed = hullWarning.isFlashingHigh
        val hullBoxPath = if (isHullBoxRed) "img/statusUI/top_hull_red.png" else "img/statusUI/top_hull.png"
        // Hyperspace <hullNumbers>: ShipStatus::OnInit loads the boxes with a number field.
        val hullBoxImage = game.getImg(if (HS.active) HsHullNumbers.imagePath(hullBoxPath) else hullBoxPath)
        hullBoxImage.draw(0f, 0f)

        val hullLabelImg = when {
            isHullBoxRed -> game.getImg("img/statusUI/top_hull_red_label.png")
            else -> game.getImg("img/statusUI/top_hull_label.png")
        }
        val hullText = game.translator["status_hull"]
        // ShipStatus's hull tab (0x005523a0): a 16px cap, the next column stretched
        // under the label, the 34px ramp, then the last column stretched to x=121,
        // sized from the label's rounded width (easy_measurePrintLines: the glyph extents, which take in a
        // Chinese outlined glyph's border); the label is (25,49,51) at (9,9).
        val textWidth = font.getExtentWidth(hullText).f
        fun slice(left: Float, width: Float, u0: Float, u1: Float) =
            hullLabelImg.draw(left, 0f, left + width, hullLabelImg.height.f, u0, 0f, u1, hullLabelImg.height.f)
        slice(0f, 16f, 0f, 16f)
        slice(16f, textWidth - 15f, 16f, 17f)
        slice(textWidth + 1f, 34f, 17f, 51f)
        slice(textWidth + 35f, 121f - (textWidth + 35f), 51f, 52f)
        font.drawString(9f, 25f, hullText, TEXT_BUTTON_TEXT)

        if (mousePos.x in 10..370 && mousePos.y in 20..45) {
            g.tooltip = hullTooltip
        }

        // Draw the hull bar

        // TODO support ships with more or less health

        var hpW = 12f * ship.health
        var healthColour = when {
            ship.health < 10 -> SHIP_HEALTH_LOW
            ship.health < 20 -> SHIP_HEALTH_MED
            else -> SHIP_HEALTH_HIGH
        }
        if (HS.active) {
            // Hyperspace's ShipStatus::RenderHealth: the bar is the hull fraction of 360 px (MV hulls are not 30),
            // coloured by fraction under playerHpColorFix.
            hpW = ship.health.toFloat() / ship.maxHealth.toFloat() * 360f
            healthColour = HsHullNumbers.playerBarColour(ship.health, ship.maxHealth, healthColour)
        }
        val mask = game.getImg("img/statusUI/top_hull_bar_mask.png")
        val hpH = mask.height.f
        mask.draw(11f, 0f, 11f + hpW, hpH, 0f, 0f, hpW, hpH, 1f, healthColour)
        if (HS.active) HsHullNumbers.drawPlayer(game.content, ship.health)

        updateHullWarning()
        hullWarning.draw(g)

        // Draw the scrap indicator
        val isScrapRed = insufficientScrapTimer != 0f &&
                (insufficientScrapTimer / INSUFFICIENT_SCRAP_FLASH_TIME).toInt() % 2 == 0
        val scrapPath = if (isScrapRed) "img/statusUI/top_scrap_red.png" else "img/statusUI/top_scrap.png"
        game.getImg(scrapPath).draw(374f + 8 - 5, 0f)
        numberFont.drawStringCentred(416f, 35f, 87f, ship.scrap.toString(), UI_SCRAP_TEXT_COLOUR)

        prepareResourceMessages()

        if (mousePos.x in 383..505 && mousePos.y in 11..46) {
            g.tooltip = scrapTooltip
        }

        // Going down the side, for the shields/oxygen
        val shieldY = 43
        val shields = ship.shields

        // Draw the shields indicator
        val broken = shields != null
                && shields.energyLevels >= 2 // Don't warn for Zoltan B, which starts on 1
                && shields.energyLevels - shields.damagedEnergyLevels < 2
        val shieldBox = when {
            broken -> game.getImg("img/statusUI/top_shields4_red.png")
            shields == null || shields.selectedShieldBars == 0 -> game.getImg("img/statusUI/top_shields4_off.png")
            else -> game.getImg("img/statusUI/top_shields4_on.png")
        }
        shieldBox.draw(0, shieldY)
        val hacked = shields?.isHackActive == true
        if (hacked) {
            game.getImg("img/statusUI/top_shields4_purple.png").draw(31 - 8, shieldY)
        }
        // The layer squares, then the super-shield or recharge bar over them, as the game orders them.
        if (shields != null) {
            ShieldSquares.render(game, g, shields.activeShields, shields.selectedShieldBars, hacked,
                30f, shieldY + 4f, 33f, shieldY + 34f + 2f)
        }

        if (ship.superShield != 0) {
            // Hyperspace: augment super shields draw their own bar count and colour (CustomSuperShield.cpp).
            if (xyz.znix.xftl.hs.HS.active && xyz.znix.xftl.hs.systems.HsSuperShield.drawPlayerBars(g, ship, shieldY + 34f + 2f)) {
                // drawn
            } else {
            // Draw the super-shield bar where the recharge
            // bar would normally go.
            g.colour = SYS_ENERGY_ACTIVE
            var x = 33
            for (i in 0 until ship.superShield) {
                // The middle bar is one pixel shorter to make everything
                // else line up properly.
                val width = if (i == 2) 16 else 17

                g.fillRect(x.f, shieldY + 34f + 2f, width.f, 6f)
                x += width + 2
            }
            }
        } else if (shields != null && shields.rechargeTimer != 0f) {
            // Draw the recharge bar
            val progress = (shields.rechargeTimer / shields.rechargeDelay).coerceIn(0f..1f)
            g.colour = when (hacked) {
                true -> SHIELD_BAR_HACKED
                false -> SHIELD_BAR_NORMAL
            }
            g.fillRect(
                33f, shieldY + 34f + 2f,
                92f * progress, 6f
            )
        }

        if (shields != null) {
            when {
                broken -> shieldsWarning.startFor(1f)
                else -> shieldsWarning.stop()
            }
            shieldsWarning.draw(g)
        }

        // Measured with an enemy present; the no-enemy spot (+120) is unverified.
        intrudersWarning.centre = ConstPoint(if (game.enemy != null) 731 else 851, 270)
        when {
            ship.intruders.isNotEmpty() -> intrudersWarning.startFor(1f)
            else -> intrudersWarning.stop()
        }
        // over the player's ship, wherever the layout (HudLayout) puts the status and the ship
        g.pushTransform()
        g.translate((HudLayout.shipShiftX(game.enemy != null) - gdx(HudLayout.Group.STATUS)).f,
            (HudLayout.shipShiftY() - gdy(HudLayout.Group.STATUS)).f)
        intrudersWarning.draw(g)
        g.popTransform()

        if (mousePos.x in 12..128 && mousePos.y in 50..77) {
            g.tooltip = shieldTooltip
        }

        fun drawSmallCounter(
            name: String,
            x: Int,
            numAreaOffset: Int,
            count: Int,
            redThreshold: Int,
            tooltip: ITooltipProvider
        ) {
            val suffix = when {
                count <= redThreshold -> "_red"
                else -> ""
            }
            game.getImg("img/statusUI/top_${name}_on$suffix.png").draw(x, shieldY)

            val areaWidth = 35
            val areaStart = x.f + 33 + numAreaOffset

            val textWidth = numberFont.getWidth(count.toString())
            val textInternalX = ceil((areaWidth - textWidth) / 2f).toInt()

            // The resource render (0x00555a40) prints every counter in the scrap colour, low or not.
            numberFont.drawString(areaStart + textInternalX, shieldY + 27f, count.toString(), UI_SCRAP_TEXT_COLOUR)

            if (mousePos.x in x + 7..x + 7 + 59 && mousePos.y in shieldY + 7..shieldY + 7 + 26) {
                g.tooltip = tooltip
            }
        }

        val shieldsEndX = 122

        // Draw the environmental hazard imminent warnings (eg 'ion pulse imminent'): SpaceStatus's warning message, which
        // moves with the status bar like the rest of SpaceStatus (HudLayout)
        drawHazardCountdown(g, 825, 30)

        // Fuel shows as red when there's three or less left; missiles/drones when empty.
        drawSmallCounter("fuel", shieldsEndX, 0, ship.fuelCount, 3, fuelTooltip)
        drawSmallCounter("missiles", shieldsEndX + 66, 1, ship.missilesCount, 0, missileTooltip)
        drawSmallCounter("drones", shieldsEndX + 66 + 70, -2, ship.dronesCount, 0, droneTooltip)

        // Oxygen and evasion indicator

        // Note we hide the oxygen critical warning if the player doesn't
        // have an oxygen system. This is Hyperspace behaviour, but it doesn't
        // affect vanilla, and it's hard to imagine a mod where this is a problem.
        // ShipStatus::RenderEvadeOxygen (0x00550ee0) never starts it for a ship whose blueprint name contains
        // ANAEROBIC (the Lanius cruisers).
        val avgOxygen = round(ship.averageOxygen * 100).toInt()
        val oxygenRed: Boolean
        if (avgOxygen < 25 && ship.oxygen != null && !ship.type.name.contains("ANAEROBIC")) {
            oxygenWarning.draw(g)
            oxygenRed = oxygenWarning.isFlashingHigh
        } else {
            oxygenRed = false
        }

        val evasion = ship.evasion
        val evasionRed = evasion == 0

        val evasionOxyPath = when {
            evasionRed && oxygenRed -> "img/statusUI/top_evade_oxygen_both_red.png"
            evasionRed -> "img/statusUI/top_evade_oxygen_up_red.png"
            oxygenRed -> "img/statusUI/top_evade_oxygen_down_red.png"
            else -> "img/statusUI/top_evade_oxygen.png"
        }
        val oxyY = 96
        game.getImg(evasionOxyPath).draw(1f, oxyY - 7f)

        val evadeTextRight = 92f

        // ShipStatus::RenderEvadeOxygen prints both in the UI text colour (235,245,229).
        // Evade
        evadeNumberFont.drawStringLeftAligned(evadeTextRight, oxyY + 15f, "$evasion%", Constants.TEXT_BUTTON_NORMAL)

        // Oxygen
        evadeNumberFont.drawStringLeftAligned(evadeTextRight, oxyY + 37f, "$avgOxygen%", Constants.TEXT_BUTTON_NORMAL)

        if (mousePos.x in 8..98 && mousePos.y in oxyY..oxyY + 20) {
            g.tooltip = evasionTooltip
        }
        if (mousePos.x in 8..98 && mousePos.y in oxyY + 22..oxyY + 42) {
            g.tooltip = oxygenTooltip
        }
    }

    /** The crew boxes and the station buttons under them (CrewControl), at the crew group's place (HudLayout). */
    private fun drawCrewList(g: Graphics) {
        // Draw all the crew boxes
        hsPowerButtons.clear()
        val oxyY = 96
        crewBaseY = oxyY + 59 + gdy(HudLayout.Group.CREW)
        hsCrewDragUpdate(mousePos.x, mousePos.y)
        val visibleCrew = hsVisibleCrew()
        for ((index, crew) in visibleCrew.withIndex()) {
            val crewY = crewBaseY + index * CREW_BOX_SPACING

            // CrewBox::OnRender hook: the dragged box is drawn centred on the mouse
            if (crew === hsCrewDragging) {
                g.pushTransform()
                g.translate((mousePos.x - crewX - CREW_BOX_WIDTH / 2).toFloat(), (mousePos.y - crewY - CREW_BOX_HEIGHT / 2).toFloat())
                drawCrewBox(g, crew, crewX, crewY)
                g.popTransform()
            } else
            drawCrewBox(g, crew, crewX, crewY)
        }

        // The crew selection rectangle, in screen space (its corners are raw input positions), over the crew boxes and
        // ending one pixel short of the mouse, 2 px wide (native frame pair u1v-a a-crewbox-drag: a drag from (8, 150) to
        // (100, 205) draws columns 8-9 and 98-99, rows 150-151 and 203-204, across the second crew box).
        val csr = crewSelectionRectangle
        if (csr != null && !isCrewSelectionPoint) {
            g.colour = Colour.white
            val size = csr.second - csr.first
            g.drawRect(csr.first.x.f, csr.first.y.f, size.x - 1f, size.y - 1f)
            g.drawRect(csr.first.x + 1f, csr.first.y + 1f, size.x - 3f, size.y - 3f)
        }

        // Add the save/restore crew position buttons
        val lastCrewBoxY = crewBaseY + (visibleCrew.size - 1).coerceAtLeast(0) * CREW_BOX_SPACING
        val crewSaveLoadY = lastCrewBoxY + 32
        if (updatingButtons) {
            val saveImg = ButtonImageSet.select2(game, "img/statusUI/button_station_assign")
            val loadImg = ButtonImageSet.select2(game, "img/statusUI/button_station_return")
            val base = game.getImg("img/statusUI/button_station_base.png")

            if (xyz.znix.xftl.hs.HS.active) hsCrewPageButtons()

            buttons += object : Button(game, ConstPoint(19 + 5 + gdx(HudLayout.Group.CREW), crewSaveLoadY + 5), saveImg.normal.imageSize) {
                val tooltip = HotkeyDelayedTooltip(game, "save_stations_tooltip", VanillaHotkeys.SAVE_CREW_POS)

                override fun draw(g: Graphics) {
                    // 7px glow, and the button is 5px inside the wrapper
                    base.draw(pos.x - 5 - 7, crewSaveLoadY - 7)

                    saveImg.pick(this).draw(pos)

                    if (hovered) {
                        g.tooltip = tooltip
                    }
                }

                override fun click(button: Int) {
                    if (button != Input.MOUSE_LEFT_BUTTON)
                        return

                    saveCrewPositions()
                    // CrewControl handles the click first: a click on either button also drops the selection.
                    selectedCrew.clear()
                }
            }

            buttons += object : Button(game, ConstPoint(58 + 5 + gdx(HudLayout.Group.CREW), crewSaveLoadY + 5), loadImg.normal.imageSize) {
                val tooltip = HotkeyDelayedTooltip(game, "ret_stations_tooltip", VanillaHotkeys.LOAD_CREW_POS)

                override fun draw(g: Graphics) {
                    // 7px glow, and the button is 5px inside the wrapper
                    base.draw(pos.x - 5 - 7, crewSaveLoadY - 7)

                    loadImg.pick(this).draw(pos)

                    if (hovered) {
                        g.tooltip = tooltip
                    }
                }

                override fun click(button: Int) {
                    if (button != Input.MOUSE_LEFT_BUTTON)
                        return

                    loadCrewPositions()
                    selectedCrew.clear()
                }
            }
        }

        // The save/load stations messages, which fade out after a second
        if (saveCrewPosMessageTimer > 0f) {
            saveCrewPosMessageTimer -= game.renderingDeltaTime

            val message = game.translator[saveCrewPosMessageText]
            oxygenEvadeFont.drawString(11f + gdx(HudLayout.Group.CREW), crewSaveLoadY + 55f, message, Colour.white)
        }
        // the page arrows (y 140) down to the station buttons, base frame
        crewListExtent[3] = crewSaveLoadY + 36 - gdy(HudLayout.Group.CREW) - crewListExtent[1]
    }

    private fun drawCrewBox(g: Graphics, crew: LivingCrew, x: Int, y: Int) {
        val clonebay = ship.clonebay

        val isMindControlled = crew.isMindControlled
        val isStunned = crew.stunTime > 0f
        val isFlashingHealth = false // TODO
        val isCloning = clonebay?.queue?.contains(crew) ?: false
        val cloneDyingProgress =
            if (clonebay?.queue?.lastOrNull() == crew)
                clonebay.dyingProgress
            else
                0f

        // Hyperspace MIND_ORDER: an enemy under the player's control has a red box (fill 255,0,0 at a quarter, border
        // 153,76,76: oracle sw2-mind pixels; the native CrewBox::OnRender branch is not decoded)
        val hsEnemy = xyz.znix.xftl.hs.HS.active && crew.ownerShip !== game.player
        val colour = when {
            hsEnemy -> HS_ENEMY_BOX_FILL
            isMindControlled -> CREW_BOX_MIND_CONTROLLED
            crew in selectedCrew -> CREW_BOX_SELECT
            isStunned -> CREW_BOX_STUNNED
            crew in hoveredCrew -> CREW_BOX_HOVER
            isFlashingHealth -> CREW_BOX_LOW_HEALTH
            isCloning -> CREW_BOX_CLONING
            else -> CREW_BOX_NORMAL
        }

        // CrewBox::OnRender hook: the dragged box is drawn with mouseHover off (no skills panel)
        val drawSkills = crew == skillsHoveredCrew && crew !== hsCrewDragging

        // CrewBox::constructor (0x00512750): a crew with a special power (CrewMember vtable +200, the crystal's
        // lockdown) gets a box 2 px wider behind and an outline 4 px further left, split 4 px in by a divider.
        val crystal = crew as? xyz.znix.xftl.crew.CrewCrystal
        val powerWidth = if (crystal != null) 4 else 0
        // Hyperspace crew with powers: ability bars left of the box, power buttons above the skills.
        val hsBox = if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.crew.HsCrewUi.layout(crew, x, y, CREW_BOX_HEIGHT) else null

        if (hsBox != null) {
            drawHsCrewBox(g, crew, x, y, colour, drawSkills, hsBox, if (hsEnemy) HS_ENEMY_BOX_BORDER else colour)
        } else if (!drawSkills) {
            // Draw the semi-transparent background
            g.colour = Colour(colour.r, colour.g, colour.b, CREW_BOX_BG_ALPHA)
            g.fillRect(x - powerWidth / 2f, y.f, CREW_BOX_WIDTH + powerWidth / 2f, CREW_BOX_HEIGHT.f)

            // Draw the solid outline, via two unfilled rectangles.
            g.colour = if (hsEnemy) HS_ENEMY_BOX_BORDER else colour
            g.drawRect(x.f - powerWidth, y.f, CREW_BOX_WIDTH + powerWidth - 1f, CREW_BOX_HEIGHT - 1f)
            g.drawRect(x + 1f - powerWidth, y + 1f, CREW_BOX_WIDTH + powerWidth - 3f, CREW_BOX_HEIGHT - 3f)
            if (crystal != null)
                g.fillRect(x + 4f, y.f, 2f, CREW_BOX_HEIGHT.f)

        } else {
            // Draw the semi-transparent background
            // The touch layout puts a crystal's lockdown button at the top of the panel, above the skills.
            val buttonRow = if (touch != null && crystal != null) 24 else 0
            g.colour = Colour(colour.r, colour.g, colour.b, 0.25f)
            g.fillRect(x.f, y.f, 89f, CREW_BOX_HEIGHT.f)
            g.fillRect(x + 89f, y.f, 80f, 146f + buttonRow)

            // Draw the outline, which we do with line drawing by rectangles.
            g.colour = if (hsEnemy) HS_ENEMY_BOX_BORDER else colour
            g.fillRect(x.f, y.f, 2f, CREW_BOX_HEIGHT.f)
            g.fillRect(x.f, y.f, 169f, 2f)
            g.fillRect(x.f, y + 25f, 91f, 2f)
            g.fillRect(x + 89f, y + 27f, 2f, 119f + buttonRow)
            g.fillRect(x + 167f, y.f, 2f, 146f + buttonRow)
            g.fillRect(x + 91f, y + 144f + buttonRow, 76f, 2f)

            drawSkillBar(g, x + 93, y + buttonRow, crew, Skill.PILOTING)
            drawSkillBar(g, x + 93, y + buttonRow, crew, Skill.ENGINES)
            drawSkillBar(g, x + 93, y + buttonRow, crew, Skill.SHIELDS)
            drawSkillBar(g, x + 93, y + buttonRow, crew, Skill.WEAPONS)
            drawSkillBar(g, x + 93, y + buttonRow, crew, Skill.REPAIRS)
            drawSkillBar(g, x + 93, y + buttonRow, crew, Skill.COMBAT)

            if (buttonRow != 0) {
                g.colour = if (crystal!!.lockdownReady && crystal.stunTime <= 0f) TEXT_BUTTON_NORMAL else TEXT_BUTTON_DISABLED
                Buttons.drawChamfer(g, x + 97, y + 7, 64, 14, 2)
                hsButtonFont.printButtonLabel(x + 97, y + 7, 64, 14, game.translator["button_lockdown"], TEXT_BUTTON_TEXT)
            }
        }

        if (!drawSkills) {
            // Vanilla shows which skill a crewmember is currently gaining
            // experience in: the skill's icon, tinted green, with an up
            // arrow beside it - drawn to the right of their crew box. The
            // hovered crewmember's expanded skill panel already shows all
            // the skills, so skip the indicator there.
            drawSkillUp(g, crew, x + CREW_BOX_WIDTH + 1, y)
        }

        // CrewBox::OnRender (0x00516aa0): the power's charge as a 4 px bar 1 px left of the box, rising from 3 px
        // above its bottom over (height - 6) px.
        if (crystal != null && crystal.lockdownChargeMax > 0f) {
            val h = (crystal.lockdownCharge / crystal.lockdownChargeMax * (CREW_BOX_HEIGHT - 6)).toInt()
            if (h >= 1) {
                g.colour = LOCKDOWN_CHARGE
                g.fillRect(x - 1f, y + CREW_BOX_HEIGHT - 3f - h, 4f, h.f)
            }
        }

        // Draw the health bar
        val maxHpWidth = 49
        val hpFraction = crew.health / crew.maxHealth
        var hpWidth = (maxHpWidth * hpFraction).toInt()

        // Don't go below one pixel of health unless they're dead.
        // This is particularly notable when the crew is cloning.
        if (hpFraction > 0 && hpWidth == 0) {
            hpWidth = 1
        }

        if (crew.health == crew.maxHealth) {
            g.colour = Colour.green
        } else {
            g.colour = Colour(
                1f,
                (2f * hpFraction).coerceIn(0f..1f),
                0f
            )
        }
        g.fillRect(x + 33f, y + 19f, hpWidth.f, 4f)

        // Draw the crew portrait, mostly so you can see what race they are.
        // CrewBox::RenderIcon places it at (0,-2) from the box (measured against the original).
        crew.drawPortrait(x + (hsBox?.crewPosDx ?: 0), y - 2, true)

        // Draw the crew name
        val name = crew.info.shortName
        (if (xyz.znix.xftl.rendering.NativeFonts.nameIgnoresLanguage(name)) crewNameEnglish else crewNameText)
            .drawString(x + 33f, y + 14f, name, CREW_BOX_NAME_COLOUR)

        // If the crew is dying in a clonebay, draw the red overlay
        if (cloneDyingProgress > 0f) {
            g.colour = CREW_BOX_CLONE_DYING_OVERLAY
            g.fillRect(x.f, y.f, CREW_BOX_WIDTH.f, CREW_BOX_HEIGHT * cloneDyingProgress)
        }

        // Add the tooltip
        if (drawSkills) {
            g.tooltip = object : ITooltipProvider {
                override fun drawTooltip(
                    g: Graphics,
                    mouseX: Int, mouseY: Int,
                    firstFrame: Boolean,
                    screenWidth: Int, screenHeight: Int
                ) {
                    val lines = listOf(
                        game.translator["health_tooltip"]
                            .replaceArg(crew.health.roundToInt())
                            .replaceArg(crew.maxHealth.roundToInt(), 2),
                        game.translator["hotkey"].replace(
                            "\\1",
                            game.getButtonNameForHotkey(VanillaHotkeys.SELECT_CREW.getOrNull(crewSlot(crew)), "")
                        )
                    )

                    val width = TooltipConstants.widthOf(lines, tooltipFont)
                    val height = TooltipConstants.heightOf(lines)

                    TooltipConstants.drawTooltip(g, tooltipFont, x + 181, y, width, height, lines)
                }
            }
        }
    }

    /** Power buttons drawn this frame (CrewBox::MouseClick hit test). */
    private class HsPowerButtonHit(val x: Int, val y: Int, val crew: AbstractCrew, val power: xyz.znix.xftl.hs.crew.ActivatedPower)
    private val hsPowerButtons = ArrayList<HsPowerButtonHit>()
    private val hsReactorFont by lazy { xyz.znix.xftl.rendering.NativeFonts.font(game::getFont, 62) }
    private val hsButtonFont by lazy { xyz.znix.xftl.rendering.NativeFonts.font(game::getFont, 61) }

    /** Hyperspace CrewBox::GetSelected: the hovered power button's tooltip (text set while hovered). */
    private val hsPowerTooltip = object : xyz.znix.xftl.rendering.DelayedTooltip(game) {
        @JvmField var current = ""
        override fun getText(): String = current
    }

    /** Hyperspace's CrewBox::OnRender for a crew member with powers (geometry from its CrewBox constructor hook). */
    private fun drawHsCrewBox(
        g: Graphics, crew: LivingCrew, x: Int, y: Int, colour: Colour, drawSkills: Boolean,
        box: xyz.znix.xftl.hs.crew.HsCrewUi.BoxLayout, border: Colour = colour
    ) {
        val sx = x + box.startX
        val w = CREW_BOX_WIDTH
        val h = CREW_BOX_HEIGHT
        // 2 px GL lines: a line on coordinate c covers c-1 and c.
        fun hLine(x0: Int, x1: Int, yc: Int) = g.fillRect(x0.f, yc - 1f, (x1 - x0).f, 2f)
        fun vLine(xc: Int, y0: Int, y1: Int) = g.fillRect(xc - 1f, y0.f, 2f, (y1 - y0).f)
        if (!drawSkills) {
            g.colour = Colour(colour.r, colour.g, colour.b, CREW_BOX_BG_ALPHA)
            g.fillRect(sx.f, y.f, (w - box.startX - 1).f, h.f)
            g.colour = border
            hLine(sx, x + w, y + 1)
            hLine(sx, x + w, y + h - 1)
            vLine(sx + 1, y, y + h)
            for (b in box.borders) vLine(x + b, y, y + h)
            vLine(x + w - 1, y, y + h)
        } else {
            val skillX = x + w - 2
            val skillW = 85
            val skillH = 146 + box.skillOffset
            g.colour = Colour(colour.r, colour.g, colour.b, 0.25f)
            g.fillRect(sx.f, y.f, (w - box.startX + 82).f, h.f)
            g.fillRect(x + w + 3f, y + h.f, 80f, (skillH - h).f)
            g.colour = border
            hLine(sx, skillX + skillW - 1, y + 1)
            hLine(sx, x + w + 5, y + h - 1)
            vLine(sx + 1, y, y + h)
            for (b in box.borders) vLine(x + b, y, y + h)
            vLine(x + w + 4, y + h, y + skillH)
            hLine(x + w + 3, skillX + skillW, y + skillH - 1)
            vLine(skillX + skillW - 1, y, y + skillH)

            for ((i, p) in box.buttons.withIndex()) {
                val bx = x + w + 11
                val by = y + 7 + i * 24
                val active = xyz.znix.xftl.hs.crew.HsCrewUi.buttonActive(crew, p)
                val inside = mousePos.x in bx until bx + 64 && mousePos.y in by until by + 14
                val hovered = active && inside
                if (inside) {
                    hsPowerTooltip.current = xyz.znix.xftl.hs.crew.HsCrewUi.powerTooltip(crew, p, { key -> game.translator[key] },
                        game.getButtonNameForHotkey(VanillaHotkeys.LOCKDOWN_ACTIVATE, "")) { id ->
                        (game.blueprintManager.getOrNull(xyz.znix.xftl.hs.systems.HsSystems.idToName(id)) as? xyz.znix.xftl.systems.SystemBlueprint)
                            ?.translateTitle(game)
                    }
                    g.tooltip = hsPowerTooltip
                }
                g.colour = when {
                    !active -> TEXT_BUTTON_DISABLED
                    hovered -> TEXT_BUTTON_HOVER
                    else -> TEXT_BUTTON_NORMAL
                }
                Buttons.drawChamfer(g, bx, by, 64, 14, 2)
                val label = xyz.znix.xftl.hs.crew.HsCrewUi.buttonLabel(p) { key -> game.translator[key] }
                hsButtonFont.printButtonLabel(bx, by, 64, 14, label, TEXT_BUTTON_TEXT)
                hsPowerButtons += HsPowerButtonHit(bx, by, crew, p)
            }
            for (skill in Skill.entries) drawSkillBar(g, x + 93, y + box.skillOffset, crew, skill)
        }
        for (b in box.cooldownBars) {
            val fill = xyz.znix.xftl.hs.crew.HsCrewUi.cooldownFill(b) ?: continue
            val r = fill.first
            val c = fill.second
            g.colour = Colour(c.r, c.g, c.b, c.a)
            g.fillRect(r[0].f, r[1].f, r[2].f, r[3].f)
        }
        for (b in box.chargesBars) {
            val fill = xyz.znix.xftl.hs.crew.HsCrewUi.chargesFill(b) ?: continue
            val c = fill.second
            g.colour = Colour(c.r, c.g, c.b, c.a)
            for (r in fill.first) g.fillRect(r[0].f, r[1].f, r[2].f, r[3].f)
        }
    }

    /** CrewBox::MouseClick (Hyperspace): a click on an active, hovered power button uses the power. */
    private fun hsPowerButtonClick(x: Int, y: Int): Boolean {
        for (b in hsPowerButtons) {
            if (x !in b.x until b.x + 64 || y !in b.y until b.y + 14) continue
            if (!xyz.znix.xftl.hs.crew.HsCrewUi.buttonActive(b.crew, b.power)) continue
            xyz.znix.xftl.hs.crew.HsCrewUi.clickButton(b.crew, b.power)
            return true
        }
        return false
    }

    private fun drawSkillBar(
        g: Graphics,
        x: Int, baseY: Int,
        crew: LivingCrew, skill: Skill
    ) {
        val y = baseY + skill.ordinal * 24 // Not 26, which is the icon height
        val skillLevel = crew.getSkillLevel(skill)

        // Draw the icon
        val icon = game.getImg(skill.iconPath)
        val iconColour = when (skillLevel) {
            SkillLevel.MAX -> SYS_ENERGY_REPAIR
            SkillLevel.PARTIAL -> SYS_ENERGY_ACTIVE
            else -> UI_BACKGROUND_GLOW_COLOUR
        }
        icon.draw(x, y, iconColour)

        // Draw the progress bar
        crew.info.drawSkillProgressBar(g, x + 30, y + 9, 40, 8, skill)
    }

    // Draw the box containing the weapon or drone selection buttons
    private fun drawWeaponBox(x: Int, label: String, size: Int) {
        val frameImg = game.getImg("img/box_weapons_bottom$size.png")

        frameImg.draw(x, weaponBoxY)

        val textX = x + 18
        val textY = weaponBoxY + 61

        // Draw the 'weapons' or 'drones' label
        val name = game.translator[label]
        val img = game.getImg("img/box_weapons_bottom_label.png")

        // ArmamentControl's label strip (0x00571760): five slices of the 53px art
        // along the whole frame - cap, stretched label, ramp, stretched bottom edge
        // and end cap - sized from the label's measured width (easy_measurePrintLines' glyph extents).
        val textWidth = font.getExtentWidth(name)
        fun slice(left: Int, width: Int, u0: Float, u1: Float) =
            img.draw((x + left).f, textY.f, (x + left + width).f, textY + img.height.f, u0, 0f, u1, img.height.f)
        slice(18, 3, 0f, 3f)
        slice(21, textWidth - 11, 3f, 4f)
        slice(textWidth + 10, 35, 4f, 39f)
        slice(textWidth + 45, frameImg.width - (textWidth + 45) - 13, 39f, 40f)
        slice(frameImg.width - 13, 13, 40f, 53f)

        font.drawString(textX + 1f, textY + 15f, name, UI_TEXT_COLOUR_1)
    }

    fun updateUI(x: Int, y: Int, playerShipPosition: IPoint) {
        updateArmamentDrag(x, y)
        updateWeaponTargetingMode()
        updateRoomSelectionMode()
        updatePowerPopup()

        // Hyperspace GUI_MOUSE_MOVE (CommandGui::MouseMove hook): a pre-empting callback skips the original's hover
        // update; the event box (ChoiceBox::MouseMove) and the confirmation windows have their own.
        if (HS.luaActive && currentWindow !is DialogueWindow && xyz.znix.xftl.hs.lua.LuaEvents.guiMouseMove(x, y)) return

        mousePos.set(x, y)
        // Hyperspace More Info button hover (CommandGui::MouseMove hook: not under the pause menu or game over)
        // The touch layout's More Info button is a TouchExtras piece, which moves its hover.
        if (HS.active && touch == null) xyz.znix.xftl.hs.render.HsMoreInfo.mouseMove(game, null, x - moreInfoX, y - moreInfoY, moreInfoBlocked)
        // Hyperspace event buttons created, cleared or loaded: rebuild the top bar (ShipStatus::OnLoop lays it out)
        if (HS.active && !updatingButtons && (xyz.znix.xftl.hs.render.HsEventButtons.version != hsEventButtonsVersion ||
                xyz.znix.xftl.hs.render.HsEventButtons.buttons().isNotEmpty() && xyz.znix.xftl.hs.render.HsEventButtons.hideSignature(game) != hsEventHideSig)) updateButtons()

        // The HUD under a focus window shows no hover (the original's STORE button is
        // idle while its store is open): CommandGui::MouseMove (0x535e00) gives the open
        // window the mouse and everything else (-1,-1), so doors and crew lose their hover too.
        if (pauseWindow != null || currentWindow != null) {
            for (button in systemsBarButtons) button.update(-1, -1)
            for (button in buttons) button.update(-1, -1)
            for (door in ship.doors) door.clearMouseHover()
            hoveredCrew.clear()
            skillsHoveredCrew = null
            if (HS.active) xyz.znix.xftl.hs.render.HsBackgroundObjects.mouseMove(game, -1, -1, playerShipPosition, false)
        }

        pauseWindow?.let { win ->
            positionMenuWindow(win)
            win.updateUI(x, y)
            return
        }

        currentWindow?.let { win ->
            positionMenuWindow(win)
            win.updateUI(x, y)
            return
        }

        // The touch layout's HUD has no hover: the finger goes to TouchHud.
        if (touch != null) return

        // CrewControl::MouseMove: CommandGui::MouseMove (every frame) hands it the mouse while
        // no focus window has it; the current points follow it, a script's write lasts until the next frame (oracle
        // sw5-cc: currentMouse.y written, read back as the mouse's)
        if (HS.active) {
            val w = screenToShipRender(x, y, playerShipPosition)
            hsCurrentMouse.x = x; hsCurrentMouse.y = y
            hsWorldCurrentMouse.x = w.x; hsWorldCurrentMouse.y = w.y
        }

        // CommandGui::MouseMove (1.6.14 0x535e00, 1.6.9 0x5217c0): while CombatControl::MouseMove reports a target being
        // picked (its UpdateTarget, 1.6.14 0x57dd70: a weapon, the teleporter, hacking or mind control armed) the system
        // boxes (SystemControl), the jump, ship, store and options buttons get (-1,-1): no hover and no tooltip, so a
        // click on them does nothing (native ps-fu4-van fu4-armed x-armed-hover, x-armed-click: the engines stay
        // unpowered). The weapon and drone boxes and autofire (CombatControl's own) and the crew boxes keep the mouse.
        val pickingTarget = game.clickEvent != null || beamTargeting != null
        for (button in systemsBarButtons) {
            val (bx, by) = toBarSpace(x, y)
            // While a weapon or drone is dragged its strip shows no hover (0x56f750).
            if (weaponDragMoved && button is WeaponDroneButton && button.ownerSystem === weaponDragSystem)
                button.update(-1, -1)
            else if (pickingTarget && button !is WeaponDroneButton && button !is AutofireButton)
                button.update(-1, -1, true)
            else
                button.update(bx, by)
        }

        for (button in buttons) {
            if (pickingTarget && (button === jumpButtonRef || button === shipButtonRef || button === storeButtonRef ||
                        button === settingsButtonRef)) button.update(-1, -1, true)
            else button.update(x, y)
        }

        if (beamTargeting != null) {
            updateBeamTargeting(x, y)
        }

        crewSelectionRectangle?.second?.set(x, y)

        updateHoveredCrew(x, y, playerShipPosition)

        // MouseControl::OnRender (1.6.14 0x4e6240) plays hoverBeep when the pointer's valid flag rises, or when a
        // GenericButton newly hovered forces it (GenericButton::MouseMove 0x58dd90: SetValid(1, !wasHovered)). A system
        // box or a filled weapon or drone box sets the flag without forcing it, so going from one box straight to the
        // next is silent (native sound trace ps-fu4-van fu4-beep: shields -> engines -> medbay and weapon 1 -> weapon 2
        // beep once). The crew boxes set it silently (MouseControl::SetSilentValid from CrewControl::OnLoop).
        val boxValid = systemsBarButtons.any { it.hovered && (it is SystemPowerButton || (it is WeaponDroneButton && !it.empty)) }
        if (boxValid && !pointerWasValid) game.sounds.getSample("hoverBeep").play()
        pointerWasValid = boxValid || buttons.any { it.hovered } || hoveredCrew.isNotEmpty()

        // Update the door hover markers. CrewControl::MouseMove (1.6.9 0x4f4380) selects a door only while no crew
        // member is selected and nothing is armed (CombatControl::WeaponsArmed); otherwise it has no selected door.
        for (door in ship.doors) {
            if (doorSelectable) door.updateMouseHover(x - playerShipPosition.x, y - playerShipPosition.y)
            else door.clearMouseHover()
        }

        // Hyperspace background objects (the CombatControl::MouseMove hook: the original took the mouse while a
        // weapon, the teleporter, mind control or hacking is being aimed)
        if (HS.active) xyz.znix.xftl.hs.render.HsBackgroundObjects.mouseMove(game, x, y, playerShipPosition,
            game.clickEvent != null || beamTargeting != null)
    }

    fun showEventDialogue(event: Event, seed: Int) {
        openEventDialogue(event, seed)
    }

    /** Show an event the sector or the game already created. */
    fun showEventDialogue(event: xyz.znix.xftl.sector.CreatedEvent) {
        openDialogueWindow { close -> DialogueWindow(game, ship, event, close) }
    }

    /**
     * The skill-up indicator beside a crew box (CrewMember::RenderSkillUpAnimation, also Lua's): the skill being trained,
     * tinted green, with an up arrow flush against its right edge, at [iconX], [y].
     */
    fun drawSkillUp(g: Graphics, crew: LivingCrew, iconX: Int, y: Int) {
        val trainedSkill = crew.lastTrainedSkill ?: return
        val icon = game.getImg(trainedSkill.iconPath)
        icon.draw(iconX.f, y.f, SYS_ENERGY_ACTIVE)

        // The arrow art points down; flip it to point up. It is
        // green too, and sits flush against the icon's right edge.
        val arrow = game.getImg("img/icons/arrow.png")
        g.pushTransform()
        g.translate(
            iconX + icon.width + arrow.width / 2f,
            y + CREW_BOX_HEIGHT / 2f
        )
        g.scale(1f, -1f)
        arrow.draw(-arrow.width / 2f, -arrow.height / 2f, SYS_ENERGY_ACTIVE)
        g.popTransform()
    }

    val diagnosticShipWindow: String get() = (currentWindow as? ShipWindow)?.diagnosticState ?: "null"

    /** Diagnostics only (render probes): drop the open window without its effects. */
    fun diagnosticCloseWindow() { currentWindow = null }
    internal val diagnosticJumpWindow: JumpWindow? get() = currentWindow as? JumpWindow

    /** Hyperspace Lua CrewControl::selectedCrew / potentialSelectedCrew (the live lists). */
    val luaSelectedCrew: MutableList<AbstractCrew> get() = selectedCrew
    val luaHoveredCrew: MutableList<AbstractCrew> get() = hoveredCrew

    /** Diagnostics: replace the crew selection. */
    /** A system's power box on the bar (desktop layout), for the checks. */
    internal fun diagnosticSystemBox(system: AbstractSystem): Button? =
        systemsBarButtons.firstOrNull { it is SystemPowerButton && it.system === system }

    fun diagnosticSelectCrew(crew: List<AbstractCrew>) { selectedCrew.clear(); selectedCrew += crew }

    /** Diagnostics: the crew hover tooltip of [target] at [point] (ship render pixels). */
    fun diagnosticCrewTooltip(target: Ship, point: IPoint): String = crewTooltipText(target, point)

    /** Hyperspace: an event choice box is open (ChoiceBox::bOpen). */
    fun hsChoiceBoxOpen(): Boolean = currentWindow is DialogueWindow

    /** Diagnostics: the HS name of the open choice box event. */
    fun hsOpenEventName(): String? = (currentWindow as? DialogueWindow)?.hsOpenEvent

    /**
     * Hyperspace: events HS loads with no window open show in a new one (UpdateLocation). One a script loads while a
     * choice box is showing its event (CustomEventsParser::LoadEvent from an on_game_event callback) goes into that box,
     * as WorldManager::UpdateLocation replaces the one choice box's event: the event shown after the callbacks then
     * replaces it in turn (Multiverse's tutorial: CLOBBER_ATLAS_MENU from LOAD_ATLAS_MARKER's callback, then ATLAS_MENU).
     */
    val hsHost = object : xyz.znix.xftl.hs.events.HsFlow.Host {
        override fun hsUpdateLocation(event: xyz.znix.xftl.sector.CreatedEvent) {
            val open = currentWindow as? DialogueWindow
            if (open != null && open.hsShowing) open.hsUpdateLocation(event) else showEventDialogue(event)
        }
    }

    /** Hyperspace: arrival at a beacon whose event is cleared (CreateLocation's revisit path). */
    fun showHsRevisit(beacon: xyz.znix.xftl.sector.Beacon) {
        openDialogueWindow { close -> DialogueWindow(game, ship, beacon, close) }
    }

    /** [arrival]: the beacon's own event on arrival (Hyperspace runs CreateLocation's hooks for it). */
    fun showEventDialogue(event: xyz.znix.xftl.sector.CreatedEvent, arrival: Boolean) {
        openDialogueWindow { close -> DialogueWindow(game, ship, event, arrival, close) }
    }

    private fun openEventDialogue(event: Event?, seed: Int) {
        openDialogueWindow { close -> DialogueWindow(game, ship, event, seed, close) }
    }

    private fun openDialogueWindow(create: (() -> Unit) -> DialogueWindow) {
        var hasImmediatelyClosed = false

        currentWindow = create {
            hasImmediatelyClosed = true
            eventDialogueClosed()
        }

        // It's possible for DialogueWindow to call close in its constructor,
        // in which case we have to close it not to avoid it being rendered
        // while in an invalid state.
        // (This is because the constructor would run before currentWindow
        //  is set).
        // This can be tested with the TRADER_LIST event, or any other
        // event list whose purpose is to pick one of several events and
        // close without any text set.
        if (hasImmediatelyClosed) {
            currentWindow = null
        }
    }

    fun showSyntheticDialogue(syntheticEvent: DialogueWindow.SyntheticEvent) {
        var dialogue = currentWindow as? DialogueWindow

        // Open a new, event-less window.
        // This would crash on the next render if we didn't add
        // the synthetic event.
        if (dialogue == null) {
            openEventDialogue(null, 0)
            dialogue = currentWindow as DialogueWindow
        }

        dialogue.addSyntheticEvent(syntheticEvent)
    }

    private fun eventDialogueClosed() {
        currentWindow = null
        if (ship.hasOverflow() && !game.isInDanger) showShipWindow(ShipWindow.Tab.EQUIPMENT, true)

        // The beacon's event has fully resolved (rewards, ships, stores) -
        // save so a process kill resumes after the event, not before it.
        game.mainGame?.writeRunSave()

        // If a store was made available by the dialogue, open it
        if (game.currentBeacon.hasStore && !storeAlreadyOpened) {
            updateButtons() // Make the store button show up
            showStoreWindow()
        }
    }

    private fun showShipWindow(initialTab: ShipWindow.Tab, force: Boolean = false) {
        if (game.mainGame?.tutorialAdapter?.controller?.shipOpeningAllowed == false) {
            ftl.browser.BrowserDebug.event("tutorial", "navigation.rejected", "window", "ship")
            return
        }
        if (!force && game.isInDanger)
            return

        currentWindow = ShipWindow(game, ship, initialTab) {
            currentWindow = null
        }
    }

    /**
     * Hyperspace Lua Equipment adders: Equipment::Open as soon as an item lands in the over-capacity box (the event
     * window's own path, [eventDialogueClosed], opens it once the event closes); an open ship window turns to the tab.
     */
    fun hsOpenEquipmentForOverflow() {
        if (!ship.hasOverflow() || currentWindow is DialogueWindow) return
        val w = currentWindow
        if (w is ShipWindow) w.selectTutorialEquipment() else showShipWindow(ShipWindow.Tab.EQUIPMENT, true)
    }

    /** Weapon or drone boxes the bar shows (ArmamentControl boxes): the system's slots, none without the system. */
    fun armamentBoxCount(weapon: Boolean): Int =
        if (weapon) (if (ship.weapons != null) ship.weaponSlots ?: 0 else 0) else (if (ship.drones != null) ship.droneSlots ?: 0 else 0)

    /** The hotkey of a weapon or drone box ([xyz.znix.xftl.hs.render.HsHotkeys.armamentHotkeyName]); null when none has that name. */
    fun armamentHotkey(weapon: Boolean, slot: Int): Hotkey? {
        val name = "hotkey_" + xyz.znix.xftl.hs.render.HsHotkeys.armamentHotkeyName(
            xyz.znix.xftl.hs.HS.active, armamentBoxCount(true), armamentBoxCount(false), weapon, slot)
        return game.hotkeyManager.groups.flatMap { it.hotkeys }.firstOrNull { it.uiName == name }
    }

    /**
     * The key a weapon or drone box's tooltip names ("Hotkey: \1"): the settings hotkey weapon<n> or drone<n> of the box's own
     * number, keycap_none ("None") without one. Hyperspace's ArmamentHotkey hooks move only the keys: with five weapon boxes the
     * fifth reads "None" and the drone boxes 5 and 6, though 5 and 6 fire the fifth weapon and the first drone (oracle ps-fu4-w5).
     */
    fun armamentTooltipKey(weapon: Boolean, slot: Int): String {
        val name = "hotkey_" + (if (weapon) "weapon" else "drone") + (slot + 1)
        val hk = game.hotkeyManager.groups.flatMap { it.hotkeys }.firstOrNull { it.uiName == name }
        return game.getButtonNameForHotkey(hk?.id, game.translator["keycap_none"])
    }

    /** The box's number (ArmamentBox::hotKey), Hyperspace's drone renumbering included. */
    fun armamentBoxNumber(weapon: Boolean, slot: Int): Int = xyz.znix.xftl.hs.render.HsHotkeys.armamentBoxNumber(
        xyz.znix.xftl.hs.HS.active, armamentBoxCount(true), armamentBoxCount(false), weapon, slot)

    /** The key a weapon or drone box shows: its slot hotkey's key text (printable keys upper case), "" while unbound. */
    fun armamentHotkeyLabel(weapon: Boolean, slot: Int): String {
        val hk = armamentHotkey(weapon, slot) ?: return armamentBoxNumber(weapon, slot).toString()
        val b = game.reverseHotkeyBindings[hk] ?: return ""
        val sdl = xyz.znix.xftl.hs.lua.LuaEvents.sdlKey(b.keyID)
        return if (sdl in 33..126) sdl.toChar().uppercaseChar().toString() else game.translator[b.text].uppercase()
    }

    /** Hyperspace `<removeStore>`: an open store window closes and the store button goes. */
    fun hsRemoveStore() {
        if (currentWindow is StoreWindow) currentWindow = null
        updateButtons()
    }

    private fun showStoreWindow() {
        if (game.isInDanger)
            return

        val store = game.currentBeacon.getStore(game) ?: return

        // the first opening since the ship came to this beacon
        val arrived = !storeAlreadyOpened
        storeAlreadyOpened = true

        currentWindow = StoreWindow(game, ship, store, arrived) {
            currentWindow = null
        }
    }

    /** CommandGui::CreateNewStore (the HS console's STORE): the new store opens at once, enemy or not. */
    fun hsOpenNewStore() {
        val store = game.currentBeacon.getStore(game) ?: return
        storeAlreadyOpened = true
        currentWindow = StoreWindow(game, ship, store, arrived = true) {
            currentWindow = null
        }
    }

    fun showPauseWindow() {
        pauseWindow = PauseWindow(game) { pauseWindow = null }
    }

    fun confirmEndRun(action: () -> Unit) {
        val previous = pauseWindow
        pauseWindow = ConfirmationWindow(SettingsContext(game), "confirm_end_game", accept = {
            if (game.mainGame.currentState === game) {
                pauseWindow = null
                action()
            }
        }, cancel = { if (game.mainGame.currentState === game) pauseWindow = previous },
            // CommandGui::KeyDown (0x534820): Escape with the menu open closes MenuScreen, prompt and all; NO
            // returns to the menu (MenuScreen::MouseClick 0x511d10). Captures vz-hangar-esc, vx-restart-esc.
            escape = { if (game.mainGame.currentState === game) pauseWindow = null }).also {
            it.backdrop = previous
            it.centre(game.mainGame.gameContainer.width, game.mainGame.gameContainer.height)
        }
        ftl.browser.BrowserDebug.event("ui", "confirmation.open", "message", "confirm_end_game")
    }

    fun showOptionsWindow() {
        // This uses the pause window slot, so it doesn't dismiss
        // a regular window, such as the dialogue or game-over windows.
        pauseWindow = OptionsWindow(game) { pauseWindow = null }
    }

    fun showKeybindWindow() {
        // Switch back to the options window when it's closed, that's how
        // vanilla behaves.
        pauseWindow = HotkeysWindow(game) { showOptionsWindow() }
    }

    // Hack used to draw the selected crew from the ship, rather than some cleaner solution
    fun isCrewHighlighted(crew: AbstractCrew): Boolean {
        return selectedCrew.contains(crew) || hoveredCrew.contains(crew)
    }

    /** CommandGui::ClearLocation's CrewControl step (1.6.14 0x503110): no crew selected or hovered. */
    fun clearCrewSelection() {
        selectedCrew.clear()
        hoveredCrew.clear()
    }

    /** CrewMember::selectionState 1 (CrewControl::OnLoop: selected; 2 is hovered only). */
    fun isCrewSelected(crew: AbstractCrew): Boolean = selectedCrew.contains(crew)

    fun escapePressed() {
        pauseWindow?.let { win ->
            win.escapePressed()
            return
        }

        currentWindow?.let { win ->
            // CommandGui::KeyDown (1.6.9 0x5201f0): while the tutorial runs, Escape over the ship window opens the menu
            // and the window still takes the key, closing where the lesson lets it (native capture ps-u5 u5-full s27e:
            // INVENTORY_2 with the beam fitted, the window closed under the menu).
            if (win is ShipWindow && game.mainGame?.isTutorialRunning == true) {
                win.escapePressed()
                showPauseWindow()
                return
            }
            if (!arrivalHidden) win.escapePressed()
            return
        }

        showPauseWindow()
    }

    fun playInsufficientScrapAnimation() {
        // Three flashes: on-off-on-off-on
        insufficientScrapTimer = INSUFFICIENT_SCRAP_FLASH_TIME * 5

        // I think this is the right sound?
        powerUpFailSound.play()
    }

    /** The warnings drawn in the systems strip's space: SystemControl's, SystemBox's and the armament boxes'. */
    private fun drawBarWarnings(g: Graphics) {
        var totalPower = ship.purchasedReactorPower
        ship.backupBattery?.let { totalPower += it.contributedPower }
        val reactorTop = height - 34 - 9 * (totalPower - 1)
        noPowerWarning.placeNative(6, reactorTop - 73)
        noPowerWarning.draw(g)

        shieldBoxPos?.let {
            shieldUpgradeWarning.placeNative(it.x + 5, it.y - 111)
            shieldUpgradeWarning.draw(g)
        }

        weaponBoxXForWarnings?.let { x ->
            noMissilesWarning.placeNative(x + 203, weaponBoxY - 25)
            noMissilesWarning.draw(g)
            shotLimitWarning?.let { it.placeNative(x + 203, weaponBoxY - 25); it.draw(g) }
            weaponPowerWarning.placeNative(x + 220, weaponBoxY - 45)
            weaponPowerWarning.draw(g)
        }

        droneBoxXForWarnings?.let { x ->
            noDronesWarning.placeNative(x + 112, weaponBoxY - 25)
            noDronesWarning.draw(g)
            noEnemyShipWarning.placeNative(x + 124, weaponBoxY - 60)
            noEnemyShipWarning.draw(g)
            dronePowerWarning.placeNative(x + 115, weaponBoxY - 45)
            dronePowerWarning.draw(g)
        }
    }

    /**
     * An armament the system can't power (DroneControl 0x0054e080; WeaponControl alike): when the system has
     * room for it only the reactor was short (SystemControl's NOT ENOUGH POWER); otherwise the box's message
     * says whether the level, the other items or the damage is in the way.
     */
    internal fun armamentPowerFailed(system: MainSystem, required: Int, warning: WarningFlasher) {
        if (system.isPowerLocked)
            return
        if (system.undamagedEnergy - system.powerSelected >= required) {
            noPowerWarning.startFor(NO_POWER_TIME)
            return
        }
        warning.setText(
            when {
                system.energyLevels < required -> "warning_needs_upgrade"
                system.energyLevels - system.powerSelected < required || system.damagedEnergyLevels == 0 ->
                    "warning_no_system_power"

                else -> "warning_system_broken"
            }
        )
        warning.startFor(WARNING_TIME)
    }

    /** 0x0054e080's checks before the power ones: drone parts, then (unlocked) a ship to deploy against. */
    private fun dronePowerFailed(drones: Drones, slot: Int, info: Drones.DroneInfo) {
        if (info.instance == null && ship.dronesCount <= 0 && !game.debugFlags.infiniteDrones.set) {
            noDronesWarning.startFor(WARNING_TIME)
            return
        }
        if (drones.isPowerLocked)
            return
        if (info.type.type.needsHostileShip && game.enemy == null) {
            noEnemyShipWarning.startFor(WARNING_TIME)
            return
        }
        // A drone being rebuilt is refused without a message, as is one with no target since it was equipped
        // (DroneSystem::PowerDrone's CanBeDeployed test, Drones.browserDroneEquipped).
        if (info.cooldown != null || (info.browserTargetless && info.instance == null))
            return
        armamentPowerFailed(drones, info.type.power - drones.getDroneForcedPower(slot), dronePowerWarning)
    }

    /**
     * SpaceStatus (OnLoop 0x005017f0, OnRender 0x00502090), placed at (690, 72): the hazard icon at (660, 72),
     * a storm adding its own 72 px on, and DANGER! - ALLIES! in green for an ASB on the player's side - in font
     * 52 centred 51 px below (36 px further right with two icons). Hovering an icon (0x00501df0) shows its
     * tooltip. The power surge message is SpaceStatus's too.
     */
    private fun drawSpaceStatus(g: Graphics) {
        drawPowerSurge(g, 692, 84)
        if (!diagnosticNoHazardRow) drawSpaceIcons(g)
    }

    /** SpaceStatus's power surge message, WARNING! at ([x], [y]), looping while the flagship's surge is under 5 s away. */
    private fun drawPowerSurge(g: Graphics, x: Int, y: Int) {
        val boss = game.enemy?.boss as? FlagshipBoss
        powerSurgeWarning.placeNative(x, y)
        powerSurgeWarning.loopWhile(boss?.incomingFire == true)
        powerSurgeWarning.draw(g)
    }

    /**
     * SpaceStatus's hazard message (warning_solar_flare, warning_ion_pulse or warning_pds_locked), shown while the flash
     * timer has under 5 s to go: its text centred on [x], its top at [y].
     */
    private fun drawHazardCountdown(g: Graphics, x: Int, y: Int) {
        for (env in game.currentBeacon.getEnvironment(game).layers) {
            val warning = when (env) {
                is SunEnvironment -> sunWarning.takeIf { env.showWarning }
                is PulsarEnvironment -> pulsarWarning.takeIf { env.showWarning }
                is xyz.znix.xftl.environment.AsbEnvironment -> asbWarning.takeIf { env.showWarning }
                else -> null
            } ?: continue
            warning.placeNative(x, y)
            warning.draw(g)
        }
    }

    private fun drawSpaceIcons(g: Graphics) {
        val beacon = game.currentBeacon
        // The touch layout has no hover: a finger held on an icon shows its tooltip there (touchHazardTipAt).
        val mouseX = if (touch != null) NO_HOVER else mousePos.x
        val mouseY = if (touch != null) NO_HOVER else mousePos.y
        val env = beacon.getEnvironment(game)
        // Hyperspace CustomSpaceStatus.cpp: every hazard of the scene, the neutral ASB, the per-target fleet tooltips.
        if (HS.active) {
            xyz.znix.xftl.hs.sector.HsSpaceStatus.render(game, g, env, hsSpaceTarget(env), env.diagnosticHasFleet, mouseX, mouseY)?.let { g.tooltip = it }
            return
        }
        val icons = vanillaSpaceIcons(env)
        if (icons.isEmpty())
            return
        val allies = env.type == Beacon.EnvironmentType.PDS && (env as? xyz.znix.xftl.environment.AsbEnvironment)?.pdsTarget == 1

        for ((i, icon) in icons.withIndex()) {
            game.getImg("img/warnings/${icon.first}.png").draw(660 + 72 * i, 72)
            val left = 655 + 72 * i
            if (mouseX > left && mouseX < left + 70 && mouseY > 69 && mouseY < 69 + 73) {
                g.tooltip = hazardTooltips.getOrPut(icon.second) { FixedDelayedTooltip(game, "tooltip_" + icon.second) }
            }
        }

        drawSpaceWarningText(allies, if (icons.size > 1) 36 else 0)
    }

    private fun hsSpaceTarget(env: xyz.znix.xftl.environment.AbstractEnvironment): Int =
        env.layers.firstNotNullOfOrNull { it as? xyz.znix.xftl.environment.AsbEnvironment }?.pdsTarget ?: 0

    /** SpaceStatus::OnLoop's icons without Hyperspace (one, two for a storm): image and tooltip name. */
    private fun vanillaSpaceIcons(env: xyz.znix.xftl.environment.AbstractEnvironment): List<Pair<String, String>> = when (env.type) {
        Beacon.EnvironmentType.ASTEROID -> listOf("danger_asteroids" to "asteroids")
        Beacon.EnvironmentType.SUN -> listOf("danger_star" to "sun")
        Beacon.EnvironmentType.PULSAR -> listOf("danger_pulsar" to "pulsar")
        Beacon.EnvironmentType.NEBULA -> listOf("danger_nebula" to "nebula")
        Beacon.EnvironmentType.ION_STORM -> listOf("danger_nebula" to "nebula", "danger_storm" to "storm")
        Beacon.EnvironmentType.PDS -> {
            val target = (env as? xyz.znix.xftl.environment.AsbEnvironment)?.pdsTarget ?: 0
            // SpaceStatus::MouseMove (0x501df0): PDS_FLEET while the fleet is behind the scene (SpaceManager +0xb4).
            val key = when {
                env.diagnosticHasFleet -> "PDS_FLEET"
                target == 0 -> "PDS_PLAYER"
                target == 1 -> "PDS_ENEMY"
                else -> "PDS_ALL"
            }
            listOf((if (target == 1) "danger_pds_green" else "danger_pds") to key)
        }

        else -> emptyList()
    }

    /** The tooltip names of the hazard icons SpaceStatus draws now, in their order. */
    private fun spaceIconTips(): List<String> {
        val env = game.currentBeacon.getEnvironment(game)
        return if (HS.active) xyz.znix.xftl.hs.sector.HsSpaceStatus.tips(env, hsSpaceTarget(env), env.diagnosticHasFleet)
        else vanillaSpaceIcons(env).map { it.second }
    }

    /**
     * SpaceStatus::RenderWarningText (0x501210, effect 9 = the allied ASB, [allies]): warning_pds_allies on the green
     * glow or warning_environment_danger on the red one, in font 52 centred at (690 + [textOffset], 72 + 51).
     * Hyperspace exposes it to Lua (CommandGui.spaceStatus:RenderWarningText).
     */
    fun drawSpaceWarningText(allies: Boolean, textOffset: Int) {
        val text = game.translator[if (allies) "warning_pds_allies" else "warning_environment_danger"]
        // MV empties warning_environment_danger; the original then draws neither text nor glow (oracle r2-ships,
        // MV's environments/icons.lua calls this at every atmosphere beacon).
        if (xyz.znix.xftl.hs.HS.active && text.isEmpty()) return
        val font = dangerFont.font
        val centreX = 690 + textOffset
        UIUtils.drawStringWithGlow(
            game, font, text, centreX - font.getWidth(text) / 2, 123 + dangerFont.spec.baseline,
            if (allies) GlowColour.GREEN else GlowColour.RED, 1f
        )
    }

    /**
     * CrewControl::OnLoop (0x00503400): the crew under the mouse on the player's ship (ShipManager 0x0049ec50),
     * or failing that on the targeted ship (CombatControl::GetCrewTooltip 0x0057dbf0).
     */
    private inner class CrewHoverTooltip : DelayedTooltip(game) {
        private var text = ""

        fun show(g: Graphics) {
            val point = Point(mousePos.x, mousePos.y)
            game.convertScreenToPlayerShip(point)
            text = crewTooltipText(ship, point)
            val enemy = game.enemy
            if (text.isEmpty() && enemy != null) {
                point.set(mousePos.x, mousePos.y)
                game.convertScreenToEnemyShip(point)
                text = crewTooltipText(enemy, point)
            }
            if (text.isNotEmpty())
                g.tooltip = this
        }

        override fun getText(): String = text
    }

    /**
     * ShipManager's crew tooltip (0x0049ec50): each crew member alive on [target] whose square holds [point]
     * (CrewMember::ContainsPoint 0x0047db30: 35 px around its centre, strictly) in a room that isn't blacked out
     * adds its own text, " \n" apart, and a mind-controlled one mind_controlled_tooltip. CrewMember 0x0047f6e0:
     * the name, then health_tooltip with the health rounded down (at least 1) and the maximum, or death_tooltip
     * while dying.
     */
    private fun crewTooltipText(target: Ship, point: IPoint): String {
        val out = StringBuilder()
        for (crew in target.crew) {
            val centre = crew.getPixelPositionCentre()
            if (point.x <= centre.x - 17 || point.x >= centre.x + 17 || point.y <= centre.y - 17 || point.y >= centre.y + 17)
                continue
            if (!crew.room.playerHasVision && !crew.providesPlayerVision)
                continue
            // Hyperspace (CustomCrew.cpp ShipManager::GetTooltip): insertNewlineForMultipleCrewTooltips puts a
            // blank line between crew members; advancedCrewTooltips rewrites each member's text.
            if (out.isNotEmpty())
                out.append(xyz.znix.xftl.hs.crew.HsCrewTooltips.separator())
            if (xyz.znix.xftl.hs.crew.HsCrewTooltips.advanced()) {
                out.append(xyz.znix.xftl.hs.crew.HsCrewTooltips.text(game, crew))
                if ((crew as? LivingCrew)?.isMindControlled == true)
                    out.append(" \n").append(game.translator["mind_controlled_tooltip"])
                continue
            }
            val name = (crew as? LivingCrew)?.info?.name ?: ""
            if (name.isNotEmpty())
                out.append(name).append(" \n")
            if (crew.currentAction == AbstractCrew.Action.DYING) {
                out.append(game.translator["death_tooltip"])
            } else {
                out.append(
                    game.translator["health_tooltip"].replaceArg(maxOf(1, crew.health.toInt()))
                        .replaceArg(crew.maxHealth.toInt(), 2)
                )
            }
            if ((crew as? LivingCrew)?.isMindControlled == true)
                out.append(" \n").append(game.translator["mind_controlled_tooltip"])
        }
        return out.toString()
    }

    /** FTLButton's ENGINES CRITICAL (0x00558690): origin at the button's spot plus (78, 86). */
    private fun drawEnginesWarning(g: Graphics, jump: Buttons.JumpButton) {
        val engines = ship.engines ?: return
        enginesWarning.loopWhile(engines.broken)
        // The jump button sits 10, 19 from the spot FTLButton is made at.
        val ox = jump.pos.x - 10 + 78
        val oy = jump.pos.y - 19 + 86
        for ((point, offset) in enginesWarningLines.zip(ENGINE_WARNING_LINES)) {
            point.x = ox + offset.x
            point.y = oy + offset.y
        }
        // The text is 110, 46 from the origin, and a lined message's WARNING! baseline is 23 over its text.
        enginesWarning.centre = ConstPoint(ox + 110, oy + 46 + 16 + 23)
        enginesWarning.draw(g)
    }

    fun shipModified() {
        updateButtons()
        currentWindow?.shipModified()
    }

    /**
     * Called by [Teleporter] when one of its buttons are clicked.
     *
     * When the 'send to enemy ship' button is clicked, [send] is true.
     * Otherwise it's false.
     */
    fun teleportSelected(send: Boolean) {
        game.clickEvent = TeleportRoomListener(send)
    }

    /**
     * Called by [Hacking] when we're supposed to select the room to hack.
     */
    fun hackSelected() {
        game.clickEvent = HackingRoomListener()
    }

    /**
     * Called by [MindControl] when we're supposed to select the room to
     * apply mind control to.
     */
    fun mindControlSelected() {
        game.clickEvent = MindControlRoomListener()
    }

    fun openJumpMap() {
        if (game.mainGame?.tutorialAdapter?.controller?.mapOpeningAllowed == false) {
            ftl.browser.BrowserDebug.event("tutorial", "navigation.rejected", "window", "map")
            return
        }
        if (!ship.isFtlReady || !ship.canChargeFTL)
            return
        // Hyperspace <noJump> enemy: the FTL button is inactive (CommandGui::OnLoop hook).
        if (xyz.znix.xftl.hs.ship.HsShipState.enemyNoJump(game, ship))
            return

        if (isWindowOpen) return
        // Native ShipManager::CountPlayerCrew excludes dead crew and drones,
        // using ownership rather than temporary mind-control allegiance.
        if (strandedPlayerCrewCount > 0) {
            currentWindow = ConfirmationWindow(SettingsContext(game), "confirm_leave_crew", accept = {
                if (game.mainGame.currentState === game) {
                    currentWindow = null
                    openJumpMapConfirmed()
                }
            }, cancel = { if (game.mainGame.currentState === game) currentWindow = null }).also {
                it.centre(game.mainGame.gameContainer.width, game.mainGame.gameContainer.height)
            }
            ftl.browser.BrowserDebug.event("ui", "confirmation.open", "message", "confirm_leave_crew")
            return
        }
        openJumpMapConfirmed()
    }

    private fun openJumpMapConfirmed() {
        if (!ship.isFtlReady || !ship.canChargeFTL) return

        // Hyperspace StarMap::Open: the jump events load first; one that opens a choice box keeps the map closed.
        if (game.eventManager.hs != null && xyz.znix.xftl.hs.events.HsFlow.openStarMap(game, hsHost, ::hsChoiceBoxOpen))
            return

        currentWindow = JumpWindow(game, ::openSectorMap) {
            if (it != null) {
                // Reset stuff after jumping
                storeAlreadyOpened = false
            }

            currentWindow = null
            updateButtons() // A store may now be available
        }

        // StarMap::Open (0x5ea3a0) picks the angles of the player's and the flagship's map markers (random32() % 360,
        // kept in StarMap +0x8c and +0x90) every time the map opens: they come from the global stream, between the
        // draws of events.
        val shipAngle = ftl.browser.NativeRandom.nextInt(360)
        val bossAngle = ftl.browser.NativeRandom.nextInt(360)
        (currentWindow as? JumpWindow)?.setMarkerAngles(shipAngle, bossAngle)
    }

    fun openSectorMap() {
        currentWindow = SectorMapWindow(game, ::sectorChosen)
    }

    /** The sector map's choice (null: the window was closed). Diagnostics choose through it too. */
    fun sectorChosen(sectorInfo: xyz.znix.xftl.sector.GameMap.SectorInfo?) {
        currentWindow = null

        // Null just means the window was closed
        if (sectorInfo == null)
            return

        game.gameMap.hsSelectSector(sectorInfo) // Hyperspace infinite mode: StarMap::SelectNewSector pushes a column
        val sector = game.gameMap.generateSector(sectorInfo, game)

        // Jump via the proper jump path (GitHub issue #63): the jump-out
        // animation plays, then arrival at the new sector's start beacon
        // runs setCurrentBeacon - which handles the sector music switch,
        // the arrival chime, spawning whatever's at the beacon, etc.
        // The run-save is written by the existing jump-out completion /
        // immediate-switch fallback sites, same as normal beacon jumps.
        game.beginJumpOut(sector.startBeacon)

        // In case we were at a store
        // TODO move this into an on-jump handler function
        updateButtons()
    }

    fun openAllDoors() {
        // Vanilla refuses every door command - buttons, hotkeys - while the
        // doors system is inoperable. See Ship.areDoorsOperable.
        if (!ship.areDoorsOperable)
            return

        val internalDoors = ship.doors.filter { !it.isAirlock }
        val allInternalDoorsOpen = internalDoors.all { it.open }

        // Pressing the open key with all the internal doors open
        // opens all the airlocks, otherwise only the internal
        // doors are opened.
        for (door in ship.doors) {
            if (!allInternalDoorsOpen && door.isAirlock)
                continue

            door.open = true
        }
    }

    fun closeAllDoors() {
        // Same gate as openAllDoors: no manual door control at all while the
        // doors system is broken, ionised, hacked or unpowered.
        if (!ship.areDoorsOperable)
            return

        for (door in ship.doors) {
            door.open = false
        }
    }

    /**
     * Called whenever a hotkey is pressed.
     *
     * This is the proper way to handle hotkey input, as it supports control rebinding.
     */
    fun hotkeyPressed(key: Hotkey, input: Input) {
        // If a window is open, it absorbs all the input.
        // This is particularly important for keybinds like the jump/ship
        // ones as they open a window - the user could otherwise use them
        // to replace the currently-open dialogue window, to avoid the
        // result of an undesirable event.
        pauseWindow?.let {
            it.hotkeyPressed(key)
            return
        }
        // CommandGui::KeyDown steps the event font size before any window takes the key, the event
        // box included (EventFontSize).
        when (key.id) {
            VanillaHotkeys.INCREASE_FONT -> { EventFontSize.increase(); return }
            VanillaHotkeys.DECREASE_FONT -> { EventFontSize.decrease(); return }
        }
        currentWindow?.let {
            if (!arrivalHidden) it.hotkeyPressed(key)
            return
        }

        // SystemControl::KeyDown: every box gets the key (SYSTEM_BOX_KEY_DOWN); a pre-empted box ignores its hotkeys.
        val hsKeyBlocked = if (xyz.znix.xftl.hs.HS.luaActive) hsSystemBoxKeyDown(key, input) else null

        // SystemControl::OnKeyDown (0x4c4ca0) first: power_<n> (Shift: down) and un_power_<n> act on the n-th box of the
        // bar, the powered systems in their order (the subsystems' boxes follow them and take no power).
        val slotPower = key.id.removePrefix("un_").removePrefix("power_").toIntOrNull()
        if (slotPower != null && key.id.removePrefix("un_").startsWith("power_")) {
            ship.mainSystems.getOrNull(slotPower - 1)?.let { system ->
                val shift = input.isKeyDown(Input.KEY_LSHIFT) || input.isKeyDown(Input.KEY_RSHIFT)
                changeSystemPower(system, !key.id.startsWith("un_") && !shift)
            }
        }

        for (system in ship.mainSystems) {
            if (hsKeyBlocked != null && system in hsKeyBlocked)
                continue
            if (key.id == "sys_power_${system.codename}") {
                val powerUp: Boolean = !input.isKeyDown(Input.KEY_LSHIFT) && !input.isKeyDown(Input.KEY_RSHIFT)
                // SystemBox::KeyDown (1.6.9 0x4cdf50): the power hotkey is the box's MouseClick(true), so Hyperspace's
                // SYSTEM_BOX_MOUSE_CLICK runs with true and a pre-empting callback stops it (oracle ps-m1-ev ev|ret)
                val preempted = powerUp && HS.luaActive && xyz.znix.xftl.hs.systems.HsSystemBox.existing(system)
                    ?.let { xyz.znix.xftl.hs.systems.HsSystemBox.mouseClick(it, true) } == true
                if (!preempted) changeSystemPower(system, powerUp)
            }
            if (key.id == "sys_power_${system.codename}_off") {
                changeSystemPower(system, false)
            }
        }

        for (system in ship.systems) {
            if (hsKeyBlocked != null && system in hsKeyBlocked)
                continue
            system.hotkeyPressed(key)
        }

        // The select-one-crewmember hotkeys
        for ((index, id) in VanillaHotkeys.SELECT_CREW.withIndex()) {
            if (key.id != id)
                continue

            val crew = (if (xyz.znix.xftl.hs.HS.active) hsVisibleCrew().getOrNull(index) else game.playerCrew.getOrNull(index)) ?: continue
            if (!crew.playerControllable)
                continue

            selectedCrew.clear()
            selectedCrew += crew
        }

        when (key.id) {
            VanillaHotkeys.FTL_JUMP -> openJumpMap()
            VanillaHotkeys.SHIP_UPGRADES -> showShipWindow(ShipWindow.Tab.UPGRADES)
            VanillaHotkeys.SHIP_CREW -> showShipWindow(ShipWindow.Tab.CREW)
            VanillaHotkeys.SHIP_INVENTORY -> showShipWindow(ShipWindow.Tab.EQUIPMENT)
            VanillaHotkeys.OPEN_STORE -> showStoreWindow()
            VanillaHotkeys.OPEN_OPTIONS -> showOptionsWindow()

            VanillaHotkeys.SYS_ACTION_DOOR_OPEN -> openAllDoors()
            VanillaHotkeys.SYS_ACTION_DOOR_CLOSE -> closeAllDoors()

            VanillaHotkeys.SELECT_CREW_ALL -> {
                // Should this include mind-controlled enemies?
                selectedCrew.clear()
                selectedCrew += game.playerCrew.filter { it.playerControllable }
            }

            // Hyperspace replaces the lockdown hotkey with its crew powers (CrewControl::KeyDown hook).
            VanillaHotkeys.LOCKDOWN_ACTIVATE -> if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.crew.HsCrewUi.lockdownHotkey(selectedCrew)
            else selectedCrew.filterIsInstance<xyz.znix.xftl.crew.CrewCrystal>().forEach { it.activateLockdown() }

            VanillaHotkeys.SAVE_CREW_POS -> saveCrewPositions()
            VanillaHotkeys.LOAD_CREW_POS -> loadCrewPositions()

            // These hotkey applies to both medbays and clonebays
            VanillaHotkeys.SYS_POWER_MEDICAL -> {
                val powerUp: Boolean = !input.isKeyDown(Input.KEY_LSHIFT) && !input.isKeyDown(Input.KEY_RSHIFT)
                ship.medbay?.let { changeSystemPower(it, powerUp) }
                ship.clonebay?.let { changeSystemPower(it, powerUp) }
            }

            VanillaHotkeys.SYS_POWER_MEDICAL_OFF -> {
                ship.medbay?.let { changeSystemPower(it, false) }
                ship.clonebay?.let { changeSystemPower(it, false) }
            }
        }
    }

    /** SYSTEM_BOX_KEY_DOWN for each box of the bar; the systems whose box pre-empted the key. */
    private fun hsSystemBoxKeyDown(key: Hotkey, input: Input): Set<AbstractSystem>? {
        val glfwKey = game.reverseHotkeyBindings[key]?.keyID ?: return null
        val shift = input.isKeyDown(Input.KEY_LSHIFT) || input.isKeyDown(Input.KEY_RSHIFT)
        var blocked: HashSet<AbstractSystem>? = null
        for (system in ship.systems) {
            val box = xyz.znix.xftl.hs.systems.HsSystemBox.existing(system) ?: continue
            if (xyz.znix.xftl.hs.systems.HsSystemBox.keyDown(box, glfwKey, shift))
                (blocked ?: HashSet<AbstractSystem>().also { blocked = it }).add(system)
        }
        return blocked
    }

    /**
     * FOR DEBUG USE ONLY!
     *
     * See [InGameState.debugContinuousSaveRestore] for more information.
     */
    fun debugContinuousSaveRestore(prev: PlayerShipUI) {
        crewSelectionRectangle = prev.crewSelectionRectangle

        // Copy over the selected crew, based on the index into the ship
        // crew list. This is hacky but it's fine for a debug flag.
        for (prevCrew in prev.selectedCrew) {
            val index = prev.ship.crew.indexOf(prevCrew)

            // Don't bother with crew on the enemy ship.
            if (index == -1)
                continue

            selectedCrew += ship.crew[index]
        }

        // Reloading should keep the store open, if it's run manually.
        val oldStore = prev.currentWindow as? StoreWindow
        if (oldStore != null) {
            showStoreWindow()
            val store = currentWindow as StoreWindow
            store.sellTab = oldStore.sellTab
            store.secondBuyTab = oldStore.secondBuyTab
        }
    }

    private var hsLastSkillsHovered: AbstractCrew? = null

    private fun updateHoveredCrew(mouseX: Int, mouseY: Int, playerShipPosition: IPoint) {
        hoveredCrew.clear()
        hsLastSkillsHovered = skillsHoveredCrew
        skillsHoveredCrew = null

        // Allow for smart-casting
        val csr = crewSelectionRectangle

        // If a rectangle is visible on screen (ie, the player isn't clicking a point) then build a rectangle
        val rect = if (csr != null && !isCrewSelectionPoint) {
            val pos = csr.first.min(csr.second)
            val size = (csr.second - csr.first).abs()
            Rectangle(pos.x.f, pos.y.f, size.x.f, size.y.f)
        } else null

        // Any intruders on the enemy ship should also be controllable,
        // including mind controlled enemies (once that's implemented).
        // Mind-controlled crew are then filtered out in the for loop.
        val controllableCrew = ArrayList(currentFriendlyCrew())
        game.enemy?.let { controllableCrew.addAll(it.intruders) }
        // Hyperspace MIND_ORDER: the mind-controlled enemies on their own ship take orders too (_HS_GetControllable)
        if (xyz.znix.xftl.hs.HS.active) for (c in hsBoxCrew()) if (c !in controllableCrew) controllableCrew += c

        for (crew in controllableCrew) {
            // Skip drones, mind controlled crew and the like which the
            // player isn't allowed to control.
            if (!crew.playerControllable)
                continue

            val crewPos = crewScreenPos(crew, playerShipPosition)

            @Suppress("IfThenToElvis")
            val hovered = if (rect != null) {
                // If we're in rectangle mode, check that it intersects the centre of the player's body
                // TODO also check if the player is selecting the crew name box
                rect.contains(crewPos.x + ROOM_SIZE / 2f, crewPos.y + ROOM_SIZE / 2f)
            } else {
                // Otherwise check the point overlaps the player
                isCrewHovered(crew, mouseX, mouseY, crewPos)
            }

            if (hovered) {
                hoveredCrew += crew
            }
        }

        // CrewControl's mouse move (0x5052c0) also selects the crew whose box in the crew list
        // the rectangle overlaps (CrewBox test 0x5122a0, strict on every edge).
        if (rect != null) {
            for ((index, crew) in hsVisibleCrew().withIndex()) {
                if (!crew.playerControllable || crew in hoveredCrew)
                    continue
                val boxY = crewBaseY + index * CREW_BOX_SPACING
                if (boxY < rect.y + rect.height && rect.x < crewX + CREW_BOX_WIDTH &&
                    crewX < rect.x + rect.width && rect.y < boxY + CREW_BOX_HEIGHT
                ) {
                    hoveredCrew += crew
                }
            }
        }
    }

    fun saveCrewPositions() {
        ship.saveCrewPositions()

        // Show the popup text
        saveCrewPosMessageTimer = 1f
        saveCrewPosMessageText = "stations_saved"
    }

    fun loadCrewPositions() {
        // CommandGui::KeyDown (0x534820): RestoreCrewPositions (0x4a7870) says whether any crew member had a saved
        // station; "no_stations" when none had.
        val any = ship.loadCrewPositions()

        // Show the popup text
        saveCrewPosMessageTimer = 1f
        saveCrewPosMessageText = if (any) "return_stations" else "no_stations"
    }

    fun saveToXML(elem: Element, refs: ObjectRefs) {
        val window = currentWindow

        // If the player is currently playing through an event, save that.
        if (window is DialogueWindow) {
            val dialogueElem = Element("dialogue")
            window.saveToXML(dialogueElem, refs)
            elem.addContent(dialogueElem)
        }
    }

    fun loadFromXML(elem: Element, refs: RefLoader) {
        val dialogueElem = elem.getChild("dialogue")
        if (dialogueElem != null) {
            currentWindow = DialogueWindow(game, ship, dialogueElem, refs, this::eventDialogueClosed)
        }
    }

    fun showGameOverScreen(outcome: GameOverWindow.Outcome) {
        game.browserProgress.finish(outcome)
        game.browserRunEnded = true
        game.mainGame.deleteRunSave()
        currentWindow = GameOverWindow(game, outcome)
    }

    // The door cursor's animation clock (see getCurrentCursor), restarted for each door hovered.
    private var doorCursorDoor: xyz.znix.xftl.layout.Door? = null
    private var doorCursorTime = 0f

    fun getCurrentCursor(): Cursor {
        // CommandGui::RenderStatic (0x535070) calls MouseControl::ResetArmed under an open focus
        // window, so no crosshair, room-click or door cursor shows over it; only the window's own
        // buttons and choices mark the pointer valid (GenericButton::MouseMove 0x58dd90,
        // ChoiceBox::MouseMove 0x4f6ab0).
        (pauseWindow ?: currentWindow)?.let { return if (it.cursorValid) cursorHover else cursorNormal }

        // Use the hacking/teleport/mind control cursor
        (game.clickEvent as? RoomClickCursor)?.getCursor()?.let { return it }
        // Hyperspace: the temporal arming cursor (MouseControl::OnRender, g_iTemporal).
        (game.clickEvent as? xyz.znix.xftl.hs.systems.TemporalRoomListener)?.let {
            return game.getCursor(it.cursorPath(game.hoveredRoom != null))
        }

        targetingSelectedWeapon?.let { id ->
            // MouseControl's valid flag: an own-ship room is only a target for a weapon that
            // can aim at its own ship (the CanTargetSelf check in CrewControl's mouse move 0x5052c0).
            val room = game.hoveredRoom
            val weapon = ship.hardpoints.getOrNull(id)?.weapon
            val valid = room != null && (room.ship != ship || weapon?.canTargetOwnShip == true)
            val autofire = isAimingAutofire()

            // Combine the cursor and crosshairs icon
            val baseName = when {
                valid -> "img/mouse/mouse_crosshairs.png"
                autofire -> "img/mouse/mouse_crosshairs_valid2.png"
                else -> "img/mouse/mouse_crosshairs_valid.png"
            }
            // Hyperspace (AdditionalWeaponSlots.cpp MouseControl::OnRender): slots past ten use the fallback cursor.
            val slotName = if (xyz.znix.xftl.hs.HS.active && id >= 10) "fallback" else "${id + 1}"
            val overlayName = when {
                autofire -> "img/mouse/mouse_crosshairs3_$slotName.png"
                else -> "img/mouse/mouse_crosshairs2_$slotName.png"
            }
            return game.getCursor("$baseName,$overlayName")
        }

        // CrewControl's mouse move (0x5052c0) hands MouseControl the door under the mouse when no
        // crew is selected, and MouseControl::SetDoor (0x4e7700) plays mouse_door_strip.png
        // (5 frames in 0.65s, looped with a 0.5s delay, 0x4e7780), backwards over an open door.
        val door = if (selectedCrew.isEmpty()) ship.doors.firstOrNull { it.isHovered } else null
        if (door != null) {
            if (door !== doorCursorDoor) {
                doorCursorDoor = door
                doorCursorTime = 0f
            }
            val cycle = doorCursorTime % 1.65f
            val forward = when {
                cycle < 0.65f -> (cycle / 0.13f).toInt().coerceAtMost(4)
                cycle < 1.15f -> 4
                else -> 0
            }
            val frame = if (door.open) 4 - forward else forward
            return game.getCursor("img/mouse/mouse_door_strip.png#$frame")
        }
        doorCursorDoor = null

        return when {
            buttons.any { it.hovered } -> cursorHover
            // SystemBox and ArmamentBox mark the pointer valid under the mouse too: a main system's box (not a
            // subsystem's) and a filled weapon or drone slot (not an empty one) (native frames u1v-a a-h-sys-shields,
            // a-h-weapon1, a-h-weapon3, u1v-b b-h-sub0, u1v-c c-h-x1: pointerValid over the first two only).
            systemsBarButtons.any { it.hovered && (it !is WeaponDroneButton || !it.empty) } -> cursorHover
            hoveredCrew.isNotEmpty() -> cursorHover
            else -> cursorNormal
        }
    }

    fun onTextInput(key: Int, c: Char): Boolean {
        pauseWindow?.let { return it.onTextInput(key, c) }
        currentWindow?.let { return !arrivalHidden && it.onTextInput(key, c) }

        return false
    }

    // WeaponControl::CreateAutofireButton (00568c70), relative to its frame: as wide as the label's extents
    // (easy_measurePrintLines 62, rounded) plus 8.
    private fun autofireButtonPos(weaponBoxX: Int): ConstPoint {
        var slots = ship.weaponSlots ?: return ConstPoint(1125, 600)
        // Hyperspace AdditionalWeaponSlots leaves the autofire button where four slots put it (its move is commented
        // out, AdditionalWeaponSlots.cpp 375; oracle sw2-switch s1: six slots, the button under the fourth)
        if (xyz.znix.xftl.hs.HS.active) slots = minOf(slots, 4)
        val barX = weaponBoxX + slots * 97 + 20 - font.getExtentWidth(game.translator["button_autofire"]) - 8
        val barY = weaponBoxY + 63

        if (!PlatformSpecific.INSTANCE.isTouchUi)
            return ConstPoint(barX + gdx(HudLayout.Group.SYSTEMS), barY + gdy(HudLayout.Group.SYSTEMS))

        val (screenX, screenY) = barToScreen(barX, barY)
        return ConstPoint(screenX, screenY)
    }

    private inner class AutofireButton(pos: ConstPoint) : Button(game, pos, ConstPoint(font.getExtentWidth(game.translator["button_autofire"]) + 8, 24)) {
        private val label = game.translator["button_autofire"]
        private val textWidth = font.getExtentWidth(label)
        private val labelFont = xyz.znix.xftl.rendering.NativeFonts.font(game::getFont, 62)

        private val tooltip = object : StandardTooltip(game) {
            override fun getText(): String {
                // Desktop uses the generic tooltip with both current bindings;
                // autofire_tooltip_on/off are the separate iPad strings.
                return game.translator["tooltip_autofire"]
                    .replace("\\1", game.getButtonNameForHotkey(VanillaHotkeys.WEAPON_AUTOFIRE_TOGGLE, ""))
                    .replace("\\2", game.getButtonNameForHotkey(VanillaHotkeys.WEAPON_AUTOFIRE_TARGET, ""))
            }
        }
        val tooltipText: String get() = tooltip.getText()

        override fun draw(g: Graphics) {
            val img = game.getImg("img/box_weapons_autofire_base.png")
            val x = pos.x.f
            val y = pos.y - 10f
            img.draw(x - 11f, y, x + 6f, y + 50f, 0f, 0f, 17f, 50f)
            img.draw(x + 6f, y, x + 6f + textWidth - 3f, y + 50f, 17f, 0f, 18f, 50f)
            img.draw(x + size.x - 5f, y, x + size.x + 14f, y + 50f, 18f, 0f, 37f, 50f)
            val idle = if (ship.weapons?.autofire == true) TEXT_BUTTON_SELECTED else TEXT_BUTTON_DISABLED
            // Hyperspace: WeaponControl::SetAutofiring's colours (HsColors, <colors><textButtons>). The original's
            // hover colour is the idle one moved 0.4 of the way to white (1.6.14 SetAutofiring 0x56ba10: off 200,205,198,
            // on 255,240,158, the defaults Hyperspace's CustomColors.cpp lists too).
            val fill = if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.render.HsColors.autofire(ship.weapons?.autofire == true, hovered)
                else if (hovered) Colour.lerp(idle, Colour.white, 0.4f) else idle
            // WeaponControl::OnLanguageChange: a TextButton in font 62, so the label sits by the font's
            // measured line height, not by its glyphs (Polish AUTOM. OSTRZAŁ, whose Ł descends)
            g.colour = fill
            Buttons.drawChamfer(g, pos.x, pos.y, size.x, size.y, 4)
            labelFont.printButtonLabel(pos.x, pos.y, size.x, size.y, label, xyz.znix.xftl.hs.render.HsColors.tbText())

            if (hovered)
                g.tooltip = tooltip
        }

        override fun click(button: Int) {
            // The desktop button changes the global firing mode immediately.
            toggleAutofire()
        }
    }

    private abstract inner class WeaponDroneButton(pos: IPoint, val slotNumber: Int, size: ConstPoint) :
        Button(game, pos, size) {

        /**
         * The system this item belongs to (weapons or drones), used by the
         * touch power popup to find the item toggles for the tapped system.
         */
        open val ownerSystem: MainSystem? = null
        open val tutorialPowerFlashAlpha: Float = 0f

        abstract val empty: Boolean
        abstract val name: String

        // The box's beep is the valid pointer's rise (see pointerWasValid), not its own hover.
        override val makesHoverNoise: Boolean get() = false
        abstract val chargeTime: Float
        abstract val chargeProgress: Float

        /** The charge bar's full height out of [full] pixels (the frame of a weapon's box). */
        open fun chargeBarSize(full: Int): Int = (full * chargeTime / maxWeaponChargeTime).toInt()
        abstract val requiredPower: Int
        abstract val zoltanPower: Int
        abstract val isPowered: Boolean
        abstract val isCharged: Boolean
        abstract val isTargeted: Boolean
        abstract val isSelectingTarget: Boolean

        /**
         * True if the weapon being aimed would be set to fire by itself: the
         * ship's autofire setting reversed while the modifier key is held
         * (WeaponBox +0x1c1, set by WeaponControl::OnLoop 0x56c1a0).
         */
        open val isSelectingAutofire: Boolean get() = false

        /**
         * True if the weapon already aimed at a target fires there by itself
         * (ProjectileFactory::autoFiring, read by WeaponBox::RenderBox1 0x507a00).
         */
        open val isTargetAutofire: Boolean get() = false

        abstract val hasChargeBar: Boolean
        abstract val isBeingHacked: Boolean
        abstract val droneCooldownProgress: Float?
        abstract val tooltip: ITooltipProvider?

        override val disabled: Boolean get() = empty

        /**
         * Toggle this item's power for the touch power popup - tap the
         * weaponpower toggle to switch it on/off. [click] is protected, so
         * the popup goes through this wrapper.
         */
        fun popupTogglePower() {
            click(
                if (isPowered) Input.MOUSE_RIGHT_BUTTON
                else Input.MOUSE_LEFT_BUTTON
            )
        }

        protected val mainColour: Colour
            get() = when {
                // ArmamentBox tints an empty slot's outline 0.745 (190 grey).
                empty -> WEAPONS_ITEM_EMPTY
                isBeingHacked -> SYSTEM_HACKED
                droneCooldownProgress != null -> WEAPONS_ITEM_DRONE_COOLDOWN
                !isPowered -> WEAPONS_ITEM_DESELECTED
                isSelectingTarget && isSelectingAutofire -> WEAPONS_ITEM_AUTOFIRE
                isSelectingTarget -> WEAPONS_ITEM_TARGETING
                isCharged -> WEAPONS_ITEM_CHARGED
                else -> WEAPONS_ITEM_SELECTED
            }

        private var hackingSparks: FTLAnimation? = null
        private var hackingOffsetX: Int = 0
        private var hackingMaskY: Int = 0
        private var hackingMirror: Boolean = false
        private var hackingLastNS: Long = 0

        // Move these out to save a few allocations
        // (it's probably well into paranoid territory, but why not)
        private val nameLines by lazy { weaponNameText.wrapString(name, if (ownerSystem is Weapons) 55 else 58) }
        // ArmamentBox: the box shows its hotkey's key (Settings::GetHotkeyName of weapon1-4 / drone1-3, by default 1-4
        // and 5-7; oracle sw3-drone d1: the drone boxes read 5 and 6), the slot number where no hotkey exists
        private val weaponNumberString: String get() = armamentHotkeyLabel(ownerSystem is Weapons, slotNumber)

        override fun draw(g: Graphics) {
            if (hovered) {
                g.tooltip = tooltip
            }

            // Draw the drone cooldown progress, if applicable
            val cooldownProgress = droneCooldownProgress
            if (cooldownProgress != null) {
                val height = (size.y * cooldownProgress).roundToInt()
                g.colour = DRONE_COOLDOWN_BACKGROUND
                g.fillRect(pos.x, pos.y + size.y - height, size.x, height)
            }

            // ArmamentBox's backing: (100,100,100) at 25% under the slot; an empty
            // weapon slot's backing starts 8px further left, over the charge bar's column (measured against the
            // original). A drone slot has no such column: its empty backing is the slot (frame pair u1v-b b-all: the
            // box's border and the divider left of an empty drone slot keep their colour).
            g.colour = WEAPONS_ITEM_BACKING
            if (empty && hasChargeBar) g.fillRect(pos.x - 8, pos.y, size.x + 8, size.y)
            else g.fillRect(pos.x, pos.y, size.x, size.y)

            // ArmamentBox::RenderBox (1.6.14 0x50ad10): a filled box under the mouse draws bar_weapon_minibox_glow at
            // (-10, -10) from the box after its backing and before its outline, in the box's status colour (frame pair
            // a-h-weapon1: an unpowered weapon's glow is tinted 150 grey). A weapon's slot starts 8 px into its box
            // (the charge bar's column); a drone's box is its slot.
            if (hovered && !empty)
                game.getImg("img/bar_weapon_minibox_glow.png").draw(pos.x - (if (hasChargeBar) 8 else 0) - 10, pos.y - 10, mainColour)

            // Draw the outline box
            g.colour = mainColour
            g.drawRect(pos.x.f, pos.y.f, (size.x - 1).f, (size.y - 1).f)
            g.drawRect((pos.x + 1).f, (pos.y + 1).f, (size.x - 3).f, (size.y - 3).f)

            if (empty)
                return

            if (hasChargeBar) {
                val maxBarSize = 35 - 2
                val barSize = chargeBarSize(maxBarSize)

                // The Y position of the inside of the charge bar, relative to the main weapons box
                val top = maxBarSize - barSize

                // The top point of the triangle
                val triangleTop = top - 7

                for (j in 8 downTo 1) {
                    val triangleY = j + triangleTop
                    if (triangleY < 0)
                        continue
                    val y = pos.y + triangleY
                    g.drawLine((pos.x - j).f, y.f, pos.x.f, y.f)
                }

                if (isTargeted)
                    g.colour = if (isTargetAutofire) WEAPONS_ITEM_AUTOFIRE else WEAPONS_ITEM_TARGETING

                val chargePx = (barSize * chargeProgress).toInt()
                g.fillRect((pos.x - 5).f, (pos.y + 36 - chargePx).f, 4f, chargePx.f)

                g.colour = mainColour

                g.lineWidth = 2f
                g.drawLine(pos.x - 7.5f, pos.y.f + top.f + 1.5f, pos.x - 7.5f, pos.y + 39 - 1.5f)
                g.drawLine(pos.x - 7.5f, pos.y + 39 - 1.5f, pos.x - 0.5f, pos.y + 39 - 1.5f)
                g.lineWidth = 1f
            }

            // Draw the weapon number box
            val numBoxX = pos.x + size.x - 12
            val numBoxY = pos.y + size.y - 15
            g.lineWidth = 2f
            g.drawLine(numBoxX + 0.5f, numBoxY + 0.5f, numBoxX + 0.5f, numBoxY + 12f + 0.5f)
            g.drawLine(numBoxX + 0.5f, numBoxY + 0.5f, numBoxX + 10f + 0.5f, numBoxY + 0.5f)
            g.lineWidth = 1f

            // Draw the weapon/drone number itself
            // It is printed from the left at a set offset by the box's 1-based number (ArmamentControl counts
            // them): 5 px for 1, 3 for 4 and 7, else 4, whatever the label and its font.
            val numberOffset = when (armamentBoxNumber(ownerSystem is Weapons, slotNumber)) { 1 -> 5; 4, 7 -> 3; else -> 4 }
            weaponNumberFont.drawString(
                (numBoxX + numberOffset).f,
                pos.y + size.y - 4f,
                weaponNumberString,
                mainColour
            )

            // Draw the item name, which is split across
            // multiple lines to fit in the box.
            // Hyperspace: ArmamentBox::nameOffset, nameWidth and xOffset written by a script.
            val written = if (ownerSystem is Weapons) xyz.znix.xftl.hs.lua.LuaAdaptersArmament.boxWrites(ship, slotNumber) else null
            var lineY = pos.y + 15 + (written?.nameDy ?: 0)
            val nameX = pos.x + 26f + (written?.nameDx ?: 0)
            for (line in if (written != null && written.nameWidth != 55) weaponNameText.wrapString(name, written.nameWidth) else nameLines) {
                weaponNameText.drawString(nameX, lineY.f, line, mainColour)
                lineY += 15
            }
            val barDx = written?.barDx ?: 0

            for (bar in 0 until requiredPower) {
                val y = pos.y + size.y - 11 - bar * 8

                // Native ArmamentBox renders the red pulse below ordinary power
                // indicators: unpowered outlines reveal it, powered bars cover it.
                val flash = tutorialPowerFlashAlpha
                if (flash > 0f) {
                    g.colour = Colour(1f, 0f, 0f, flash)
                    g.fillRect((pos.x + 4 + barDx).f, y.f, 16f, 7f)
                }

                if (zoltanPower > bar) {
                    g.colour = WEAPONS_ITEM_ENERGY_ZOLTAN
                } else if (droneCooldownProgress != null) {
                    g.colour = WEAPONS_ITEM_DRONE_COOLDOWN
                    g.drawRect((pos.x + 4 + barDx).f, y.f, (16 - 1).f, (7 - 1).f)
                    continue
                } else if (!isPowered) {
                    g.colour = WEAPONS_ITEM_ENERGY_UNPOWERED
                    g.drawRect((pos.x + 4 + barDx).f, y.f, (16 - 1).f, (7 - 1).f)
                    continue
                } else if (isBeingHacked) {
                    g.colour = SYSTEM_HACKED
                } else if (isSelectingTarget) {
                    g.colour = if (isSelectingAutofire) WEAPONS_ITEM_AUTOFIRE else WEAPONS_ITEM_TARGETING
                } else if (isCharged) {
                    g.colour = WEAPONS_ITEM_ENERGY_CHARGED
                } else {
                    g.colour = WEAPONS_ITEM_ENERGY_POWERED
                }
                g.fillRect((pos.x + 4 + barDx).f, y.f, 16f, 7f)
            }

            drawHackingSparks()
        }

        private fun drawHackingSparks() {
            if (!isBeingHacked) {
                hackingSparks = null
                return
            }

            val currentNS = System.nanoTime()
            val dt = (currentNS - hackingLastNS) / 1_000_000_000f
            hackingLastNS = currentNS

            if (hackingSparks == null || hackingSparks?.isStopped == true) {
                hackingSparks = ship.sys.animations["stun_spark_big"].startSingle(game)

                hackingOffsetX = VisualRandom.nextInt(25)
                hackingMaskY = VisualRandom.nextInt(31)
                hackingMirror = VisualRandom.nextBoolean()
            }

            // Update the animation regardless of whether we're paused.
            hackingSparks!!.update(dt)

            val frame = hackingSparks!!.currentFrame
            val cutoutWidth = 69
            val cutoutHeight = 39
            frame.draw(
                // Screen points
                pos.x.f + hackingOffsetX, pos.y.f,
                pos.x.f + hackingOffsetX + cutoutWidth, pos.y.f + cutoutHeight,

                // Image points
                if (hackingMirror) cutoutWidth.f else 0f, hackingMaskY.f,
                if (hackingMirror) 0f else cutoutWidth.f, hackingMaskY.f + cutoutHeight
            )
        }
    }

    /**
     * This is the button that adjusts a system's power.
     */
    private inner class SystemPowerButton(pos: IPoint, private val ownSystem: AbstractSystem) :
        Button(game, pos, ConstPoint(26, 26)) {

        // Subsystems can't be clicked, so don't play their hover noise.
        // This will also keep hovered set to false, since we don't want
        // to activate any hovering-related stuff for something you can't click.
        override val disabled: Boolean get() = system !is MainSystem

        // The box's beep is the valid pointer's rise (see pointerWasValid), not its own hover.
        override val makesHoverNoise: Boolean get() = false

        private val tooltip = ownSystem.createTooltip()

        /** Hyperspace's Lua SystemBox for this button (null without HS Lua); see HsSystemBox. */
        private val hsBoxMade = xyz.znix.xftl.hs.systems.HsSystemBox.of(ownSystem, pos)
        // the current box (CreateSystemBoxes may have replaced it since this button was made)
        private val hsBox: xyz.znix.xftl.hs.systems.HsSystemBox? get() = xyz.znix.xftl.hs.systems.HsSystemBox.existing(ownSystem) ?: hsBoxMade
        val system: AbstractSystem get() = hsBox?.shown ?: ownSystem
        private var hsMovePreempted = false
        /** This box's SYSTEM_BOX_MOUSE_CLICK of the current click was pre-empted. */
        var hsClickPreempted = false

        fun hsMouseClick(shift: Boolean): Boolean = hsBox?.let { xyz.znix.xftl.hs.systems.HsSystemBox.mouseClick(it, shift) } == true

        // SystemBox::MouseMove (1.6.14 0x4e2d20): the box takes the hover (glow, cursor, click) in its icon square,
        // location + 22..41 both ways (this button's pos is location + 19; native frame pairs u1v-h h-sh-x78/x80,
        // h-sh-y672/y676, h-sh-y692/y694). The touch layout keeps the whole button.
        override fun contains(x: Int, y: Int): Boolean {
            if (PlatformSpecific.INSTANCE.isTouchUi) return super.contains(x, y)
            return x in pos.x + 3..pos.x + 22 && y in pos.y + 3..pos.y + 22
        }

        private var mouseX = Int.MIN_VALUE
        private var mouseY = Int.MIN_VALUE

        /**
         * The tooltip also shows over the column of the bars (SystemBox::OnRender 0x4d8eb0 sets the hit box to
         * location.x + 24, 15 wide, from the power boxes' top to location.y + 31): x location + 25..38, y from the top
         * bar - 3 (RenderPowerBoxes 0x63c310 returns the top bar - 20 where it draws no status icon) to location.y + 30
         * (native frame pairs u1v-i i-sh-x82..x97 at the bars, h-sh-y682). Where the original draws an icon over the
         * bars (manning, fire) the column goes higher by what the icon lifts (u1v-i i-sh-y632; AbstractSystem.drawnTooltipTop).
         */
        private fun inTooltipColumn(x: Int, y: Int, drawX: Int, drawY: Int): Boolean {
            if (PlatformSpecific.INSTANCE.isTouchUi || mouseObstructed) return false
            val top = system.drawnTooltipTop
            return x in drawX + 6..drawX + 19 && top != Int.MAX_VALUE && y in top - 3..drawY + 11
        }

        override fun update(x: Int, y: Int, blockHover: Boolean) {
            mouseX = x; mouseY = y
            val box = hsBox
            if (box != null) {
                // CommandGui::OnLoop calls CommandGui::MouseMove every frame, which hands SystemControl::MouseMove the
                // mouse (-1, -1 under a window) and it every box (1.6.9 0x5217c0, 0x4b87d0; oracle ps-m1-ev ev|idle
                // SYSTEM_BOX_MOUSE_MOVE with the mouse still): a pre-empted move skips SystemBox's own.
                hsMovePreempted = xyz.znix.xftl.hs.systems.HsSystemBox.mouseMove(box, x, y)
                if (hsMovePreempted) return
                super.update(x - box.shiftX, y - box.shiftY, blockHover)
                return
            }
            super.update(x, y, blockHover)
        }

        override fun draw(g: Graphics) {
            val box = hsBox
            val drawX = pos.x + (box?.shiftX ?: 0)
            val drawY = pos.y + (box?.shiftY ?: 0)
            xyz.znix.xftl.hs.systems.HsSystemBox.render(hsBox, g, false) {
                system.drawIconAndPower(game, g, true, true, hovered, drawX, drawY)
            }

            if (rawHovered || inTooltipColumn(mouseX, mouseY, drawX, drawY)) {
                g.tooltip = tooltip
            }
        }

        override fun click(button: Int) {
            val system = this.system
            // You can't adjust the power of subsystems
            if (system !is MainSystem)
                return

            // SYSTEM_BOX_MOUSE_CLICK(box, shift) ran in mouseClick for every box: a pre-empted click does nothing.
            if (button == Input.MOUSE_LEFT_BUTTON && hsClickPreempted) { hsClickPreempted = false; return }

            if (button == Input.MOUSE_LEFT_BUTTON) {
                // Touch UI: tapping a system opens the iPad-style power
                // popup instead of directly adding a power bar. Weapons are
                // excluded - their individual boxes are already directly
                // tappable, which is the better way to manage them.
                if (PlatformSpecific.INSTANCE.isTouchUi && system !is Weapons) {
                    togglePowerPopup(system, pos)
                    return
                }
                // SystemBox::MouseClick1 (0x004da730): the last bar of an odd shield level needs an upgrade.
                if (system is Shields && system.powerSelected == system.undamagedEnergy - 1 && system.energyLevels % 2 == 1)
                    shieldUpgradeWarning.startFor(WARNING_TIME)
                changeSystemPower(system, true)
            } else if (button == Input.MOUSE_RIGHT_BUTTON) {
                changeSystemPower(system, false)
            }
        }
    }

    /**
     * A version of [RoomClickListener] that also sets the mouse cursor.
     */
    private interface RoomClickCursor : RoomClickListener {
        fun getCursor(): Cursor?
    }

    private inner class TeleportRoomListener(val send: Boolean) : RoomClickCursor {
        override fun roomClicked(room: Room, gc: GameContainer) {
            // Can't teleport to/from our own ship
            if (room.ship == ship)
                return

            ship.teleporter!!.selectTeleportAction(send, room)
        }

        override fun getCursor(): Cursor {
            val valid = game.hoveredRoom != null

            return when {
                send && valid -> cursorTeleSendValid
                send -> cursorTeleSendInvalid
                valid -> cursorTeleRetrieveValid
                else -> cursorTeleRetrieveInvalid
            }
        }

        override fun canTargetRoom(room: Room): Boolean {
            // We can only teleport to/from the enemy ship
            return room.ship != ship
        }
    }

    private inner class HackingRoomListener : RoomClickCursor {
        override fun roomClicked(room: Room, gc: GameContainer) {
            // Can't hack our own ship
            if (room.ship == ship)
                return

            ship.hacking!!.selectTarget(room)
        }

        override fun getCursor(): Cursor {
            return cursorHacking
        }
    }

    private inner class MindControlRoomListener : RoomClickCursor {
        override fun roomClicked(room: Room, gc: GameContainer) {
            ship.mindControl!!.selectRoom(room)
        }

        override fun getCursor(): Cursor {
            return when {
                game.hoveredRoom?.ship == game.enemy -> cursorMindValid
                else -> cursorMindInvalid
            }
        }
    }

    /**
     * ShipStatus::RenderResources (native 1.6.14 0x555a40; HS 1.6.9 0x53f1b0) creates
     * messages in fuel/missiles/drones/scrap order, once per render after a counter changes.
     * Kept separate so diagnostics that elide graphics can still perform this native render work.
     */
    fun prepareResourceMessages() {
        val fuel = ship.fuelCount
        val missiles = ship.missilesCount
        val drones = ship.dronesCount
        val scrap = ship.scrap
        if (fuel != lastResources.fuel)
            resourceDeltaAnimations.add(ResourceDeltaText(180f, 104f, fuel - lastResources.fuel))
        // The native replicator flag coalesces with a changed missile count into one message.
        if (missiles != lastResources.missiles || ship.replicatorProcPopups > 0)
            resourceDeltaAnimations.add(ResourceDeltaText(247f, 104f, missiles - lastResources.missiles))
        ship.replicatorProcPopups = 0
        if (drones != lastResources.droneParts)
            resourceDeltaAnimations.add(ResourceDeltaText(314f, 104f, drones - lastResources.droneParts))
        if (scrap != lastResources.scrap)
            resourceDeltaAnimations.add(ResourceDeltaText(465f, 70f, scrap - lastResources.scrap))
        lastResources.fuel = fuel
        lastResources.missiles = missiles
        lastResources.droneParts = drones
        lastResources.scrap = scrap
    }

    /**
     * DamageMessage(1 s, amount, x, y, signed) (HS) as ShipStatus::RenderResources
     * makes it: images, not text. The sign (numbers/Text_plus.png, Text_minus.png; none for 0) at (-50, -46) from the
     * point, the digits of the amount (numbers/Text_<d>_L.png, a zero amount its 0) from (-32, -46) 16 px apart, all white;
     * the point moves by random32() % 21 - 10 in x (even a zero (replicator) message makes that draw) and, signed, sinks
     * 10 px over the second (OnRender: progress x 10). Oracle sw5-pow r0.
     */
    private inner class ResourceDeltaText(var x: Float, var y: Float, amount: Int) {
        private var age: Float = 0f
        private val parts = ArrayList<Pair<Image, Float>>()

        val finished: Boolean get() = age >= 1f

        init {
            if (amount > 0) parts += game.getImg("img/numbers/Text_plus.png") to -50f
            else if (amount < 0) parts += game.getImg("img/numbers/Text_minus.png") to -50f
            kotlin.math.abs(amount).toString().forEachIndexed { i, c ->
                parts += game.getImg("img/numbers/Text_${c}_L.png") to (-32f + 16f * i)
            }
            x += ftl.browser.NativeRandom.nextInt(21) - 10
        }

        fun draw(g: Graphics) {
            for ((image, dx) in parts) image.draw(x + dx, y - 46f)
        }

        fun update(dt: Float) {
            y += 10f * dt
            age += dt
        }
    }

    companion object {
        /** A mouse place no hover rectangle holds. */
        private const val NO_HOVER = -100000

        /** CommandGui::RenderStatic's focus tint (0x0087d610). */
        @JvmField
        val FOCUS_TINT = Colour(0.15f, 0.15f, 0.15f, 1f)

        /**
         * How much selected crew are enlarged by in the touch UI's
         * room-selection mode (see [crewEnlargeScale]).
         */
        const val ENLARGED_CREW_SCALE = 2f

        /**
         * The diagonal distance (squared) that the crew selection box has to be before it appears. If the
         * player drags out an area smaller than this, it'll be treated as a click and select whoever is
         * standing underneath. CrewControl's mouse move (0x5052c0) keeps point selection below 82.
         */
        const val SELECTION_BOX_SIZE = 82

        /**
         * This is the font used for truncating crew names, so expose it here.
         */
        const val CREW_NAME_FONT = "JustinFont8"

        private const val INSUFFICIENT_SCRAP_FLASH_TIME = 0.35f
        private const val WEAPON_BOX_GLOW = 12

        /** ENGINES CRITICAL's line points from its origin (0x00558690). */
        private val ENGINE_WARNING_LINES = listOf(ConstPoint(9, 11), ConstPoint(64, 66), ConstPoint(155, 66))

        /** How long the click warnings (WarningMessage::InitText time 2.0) stay up. */
        private const val WARNING_TIME = 2f

        /** ShipStatus::OnInit (1.6.14 0x552c50): the hull warning's time. */
        private const val HULL_WARNING_TIME = 6f

        // The touch layout's status message lines, from each message's place (touchPlaceWithLine).
        private val TOUCH_HULL_LINE = listOf(ConstPoint(8, 10), ConstPoint(13, 10), ConstPoint(13, 54), ConstPoint(28, 69), ConstPoint(118, 69))
        private val TOUCH_SHIELDS_LINE = listOf(ConstPoint(15, 8), ConstPoint(15, 19), ConstPoint(24, 28), ConstPoint(119, 28))
        private val TOUCH_OXYGEN_LINE = listOf(ConstPoint(131, 8), ConstPoint(131, 30), ConstPoint(121, 40), ConstPoint(25, 40))

        // The touch layout's intruders warning (top middle of WARNING!) per stock ship: the first of these its blueprint
        // name contains.
        private val TOUCH_INTRUDERS_PLACES = listOf(
            "PLAYER_SHIP_HARD" to ConstPoint(449, 444),
            "PLAYER_SHIP_FED" to ConstPoint(449, 444),
            "PLAYER_SHIP_STEALTH" to ConstPoint(449, 444),
            "PLAYER_SHIP_CIRCLE" to ConstPoint(200, 182),
            "PLAYER_SHIP_ROCK" to ConstPoint(200, 182),
            "PLAYER_SHIP_ENERGY" to ConstPoint(461, 450),
            "PLAYER_SHIP_MANTIS" to ConstPoint(413, 206),
            "PLAYER_SHIP_JELLY" to ConstPoint(180, 209),
            "PLAYER_SHIP_CRYSTAL" to ConstPoint(420, 210),
            "PLAYER_SHIP_ANAEROBIC" to ConstPoint(182, 326),
        )
        private val TOUCH_INTRUDERS_DEFAULT = ConstPoint(256, 240)

        /** SystemControl's NOT ENOUGH POWER time (InitText 0x004c9380). */
        private const val NO_POWER_TIME = 2.31f

        private const val MIN_BEAM_LENGTH = 10f

        private val LAYOUT_GROUPS = arrayOf(HudLayout.Group.STATUS, HudLayout.Group.CREW, HudLayout.Group.SYSTEMS, HudLayout.Group.SUBSYSTEMS)
        private const val CREW_BOX_WIDTH = 86
        private const val CREW_BOX_HEIGHT = 27
        // CrewBox's power bar colour (runtime DAT_00915d00), as captured from the original.
        private val LOCKDOWN_CHARGE = Colour(133, 231, 237)
        private const val CREW_BOX_SPACING = 30
        private const val HS_CREW_PAGE = 8
        private val HS_ENEMY_BOX_FILL = Colour(255, 0, 0)
        private val HS_ENEMY_BOX_BORDER = Colour(153, 76, 76)
    }
}
