package xyz.znix.xftl.game

import xyz.znix.xftl.*
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.math.Point
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.PlatformSpecific
import kotlin.math.roundToInt

class HostileShipUI(private val game: InGameState, private val enemy: Ship) {
    companion object {
        // The escaping ship's JumpLeave starts the same 2 s jump tracker as the player's (InGameState).
        private const val FLY_OUT_TIME = InGameState.JUMP_TRACKER_TIME

        /**
         * How much smaller than vanilla the enemy ship box is drawn on
         * touch layouts - see [boxScale].
         */
        private const val TOUCH_BOX_SCALE = 0.9f

        private val HS_BOX_TEXT = Colour(0f, 0f, 0f, 0.5f)

        /**
         * The touch box's Hyperspace hull number: the gap between the HULL label's art and the number. No original draws
         * this box with a number (the iPad game has no Hyperspace), so this is the port's layout (docs/HYPERSPACE.md).
         */
        private const val TOUCH_HULL_NUMBER_GAP = 4

        /**
         * The HULL label's tab: the rows of box_hostiles_smallbar_middle.png and _right.png that are drawn, the top 12 of
         * their 19 (only the left piece's foot reaches lower, beside the hull bar). The touch box's number is centred on
         * these rows; a font whose digits are taller than the tab stands over both edges alike.
         */
        private const val HULL_LABEL_TAB_ROWS = 12

        /** CombatControl's origin on the 1280x720 canvas (as in the original). */
        private const val COMBAT_ORIGIN_X = 747
    }


    private val mutableShipPos = Point(0, 0)
    val shipPos: IPoint get() = mutableShipPos

    /**
     * The scale the enemy's box - frame, labels, bars and the ship drawn
     * inside it - is rendered at. Vanilla is 1; on touch layouts the box
     * is drawn slightly smaller ([TOUCH_BOX_SCALE]) and anchored to the
     * vanilla content top/right edges, so it clears the scaled systems
     * strip while leaving the FTL escape warning (drawn above the box)
     * its vanilla headroom. While any touch targeting mode is active
     * (weapon targeting or one of the teleporter/hacking/mind-control
     * room pickers) it returns to full size ("scaled slightly up" from
     * the shrunken default), making the rooms easier to tap. Hit-testing
     * code must convert through [convertScreenToShipRender] /
     * [shipRenderToScreen].
     */
    internal val boxScale: Float
        get() = when {
            game.shipUI.touch != null -> game.shipUI.touch!!.enemyScale
            enemy.isUsingBossUI -> 1f
            game.isTouchTargeting() -> 1f
            PlatformSpecific.INSTANCE.isTouchUi -> TOUCH_BOX_SCALE
            else -> 1f
        }

    // Pocket Wormhole issue #4: the jump-away animation state (goes from 1 to 0). Started
    // by [startFlyOut] when the ship's escape timer expires; InGameState
    // removes the ship once [isFlyOutDone] is true.
    private var flyOut = 0f
    val isFlyOutDone: Boolean get() = flyOut <= 0f

    /** [progress] below 1: a reloaded save's enemy goes on leaving from where it was (InGameState.loadGameState). */
    @JvmOverloads
    fun startFlyOut(progress: Float = 1f) {
        flyOut = progress
    }

    /**
     * Convert a screen-space position to the enemy ship's render space
     * (mouse - shipPos when the box is not scaled), accounting for the touch
     * layout's scaled box. Complements [getShipPos]. Only valid while
     * the enemy ship is displayed.
     */
    fun convertScreenToShipRender(point: Point) {
        point.x = ((point.x - mutableShipPos.x) / boxScale).roundToInt()
        point.y = ((point.y - mutableShipPos.y) / boxScale).roundToInt()
    }

    /**
     * Convert a position in the enemy ship's render space (e.g. a
     * crewmember's screenX/screenY) to screen space, for hit-testing
     * things on the enemy ship - your boarding party, mainly.
     */
    fun shipRenderToScreen(x: Int, y: Int): IPoint = Point(
        (mutableShipPos.x + boxScale * x).roundToInt(),
        (mutableShipPos.y + boxScale * y).roundToInt()
    )

    private val font = game.getFont("HL2")
    private val titleFont = game.getFont("HL2", 2f)
    private val statusFont = game.getFont("JustinFont8")
    private val jumpWarningFont = game.getFont("HL1", 2f)

    private val shieldIconStandard = game.getImg("img/combatUI/box_hostiles_shield1.png")
    private val shieldIconBroken = game.getImg("img/combatUI/box_hostiles_shield2.png")
    private val shieldIconStandardHacked = game.getImg("img/combatUI/box_hostiles_shield2_hacked_charged.png")
    private val shieldIconBrokenHacked = game.getImg("img/combatUI/box_hostiles_shield2_hacked.png")

    private val superShieldBar = game.getImg("img/combatUI/box_hostiles_shield_super5.png")
    private val superShieldBarBoss = game.getImg("img/combatUI/box_hostiles_shield_super12.png")
    private val shieldChargeBar = game.getImg("img/combatUI/box_hostiles_shield_charge.png")

    private val systemTooltips = HashMap<String, xyz.znix.xftl.rendering.FixedStandardTooltip>()

    // Hyperspace <hullNumbers>: the boxes with a number field (ResourceControl::GetImageId hook).
    private val boxNormal = game.getImg(hsBox("img/combatUI/box_hostiles2.png"))
    private val boxBoss = game.getImg(hsBox("img/combatUI/box_hostiles_boss.png"))

    private fun hsBox(path: String) = if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.render.HsHullNumbers.imagePath(path) else path

    private val maskNormal = game.getImg("img/combatUI/box_hostiles_mask.png")
    private val maskBoss = game.getImg("img/combatUI/box_hostiles_boss_mask.png")

    fun render(gc: GameContainer, g: Graphics, hoveredRoom: Room?, interiorVisible: Boolean, isHostile: Boolean) {
        // Tick the jump-away animation (Pocket Wormhole issue #4). Ticked from render so it
        // keeps playing while the game is frozen for the animation.
        if (flyOut > 0) {
            flyOut = (flyOut - game.renderingDeltaTime / FLY_OUT_TIME).coerceAtLeast(0f)
        }

        game.shipUI.touch?.let {
            renderTouch(gc, g, it, hoveredRoom, interiorVisible, isHostile)
            return
        }

        // The mouse layout's box is laid out on the 1280 x 720 frame and drawn moved by [frameX], [frameY]: to the
        // right edge of a wider frame, plus where Settings > Screen's layout (HudLayout) puts the enemy
        // group. Everything in it, Hyperspace's screen positions included, moves with it.
        val frameX = gc.width - 1280 + HudLayout.dx(HudLayout.Group.ENEMY)
        val frameY = HudLayout.dy(HudLayout.Group.ENEMY)
        val mouseX = gc.input.mouseX - frameX
        val mouseY = gc.input.mouseY - frameY
        g.pushTransform()
        g.translate(frameX.f, frameY.f)
        renderDesktop(gc, g, hoveredRoom, interiorVisible, isHostile, mouseX, mouseY)
        g.popTransform()
        mutableShipPos.x += frameX
        mutableShipPos.y += frameY
        HudLayout.extent(HudLayout.Group.ENEMY, desktopExtent[0], desktopExtent[1], desktopExtent[2], desktopExtent[3])
    }

    /** The mouse layout box's drawn rectangle on the 1280 x 720 frame (x, y, w, h), as last drawn. */
    private val desktopExtent = IntArray(4)

    private fun renderDesktop(gc: GameContainer, g: Graphics, hoveredRoom: Room?, interiorVisible: Boolean,
                              isHostile: Boolean, mouseX: Int, mouseY: Int) {

        val box = when (enemy.isUsingBossUI) {
            true -> boxBoss
            false -> boxNormal
        }
        val mask = when (enemy.isUsingBossUI) {
            true -> maskBoss
            false -> maskNormal
        }

        val filter = when (isHostile) {
            true -> Constants.SHIP_BOX_HOSTILE
            false -> Constants.SHIP_BOX_NEUTRAL
        }
        val textColour = when {
            // Hyperspace sessions: the label colour is half-transparent black, so it keeps half of whatever box image
            // the mod supplies (MV's white box gives 127,89,89 hostile in the original; vanilla's box gives the
            // two constants below, which are that colour over the vanilla box).
            xyz.znix.xftl.hs.HS.active -> HS_BOX_TEXT
            isHostile -> Constants.SHIP_BOX_TEXT_HOSTILE
            else -> Constants.SHIP_BOX_TEXT_NEUTRAL
        }

        val leftGlow: Int
        val rightGlow: Int
        val topGlow: Int
        val bottomGlow: Int
        // The vanilla gap between the box's content edge and the screen's
        // right edge, and the vanilla y of the content box's top.
        val rightMargin: Int
        val vanillaBoxY: Int
        if (enemy.isUsingBossUI) {
            leftGlow = 4
            rightGlow = 4
            topGlow = 4
            bottomGlow = 4
            rightMargin = 10
            vanillaBoxY = 11
        } else {
            leftGlow = 10
            rightGlow = 20
            topGlow = 9
            bottomGlow = 17
            rightMargin = 18
            vanillaBoxY = 54
        }

        // On touch layouts the whole box - frame, text, bars and the ship
        // inside it - is drawn scaled down by [boxScale], anchored to the
        // vanilla content top/right position. The full-size box's bottom
        // (content bottom y = 583) collides with the scaled systems
        // strip's weapon/drone boxes (y~541), and lifting the box
        // instead would push the FTL escape warning - drawn at
        // boxY - 10 - off the top of the screen. Drawing everything
        // slightly smaller keeps the warning's vanilla headroom while
        // the content bottom rises to ~530, clearing the strip. The boss
        // frame stays full-size: even scaled it can't clear the strip,
        // and it rarely overlaps one that long.
        val scale = boxScale

        // The screen-space position of the box image's top-left corner,
        // keeping the vanilla content top and right edges.
        val anchorX = 1280 - (box.width - rightGlow) - rightMargin +
                ((box.width - rightGlow) * (1 - scale)).roundToInt()
        val anchorY = vanillaBoxY - (topGlow * scale).roundToInt()

        // Everything from here to the escape warning is drawn through a
        // translate+scale transform, in coordinates local to the box
        // image (the vanilla layout with the image's top-left corner at
        // the origin). At a scale of 1 every element lands exactly where
        // vanilla draws it.
        val boxX = leftGlow
        val boxY = topGlow
        val boxRightX = box.width - rightGlow
        val boxBottomY = box.height - bottomGlow

        // CombatControl::AddEnemyShip (0x0057ce70): from the combat origin (747,0) the
        // ship sits at x = 328 - shipBox width / 2 and y = its layout's VERTICAL + 130;
        // the boss frame has its own branch (below).
        val layoutLocalX: Int
        val layoutLocalY: Int
        val hsBoss = enemy.hsBossShip
        if (hsBoss != null && enemy.boss?.useBossShipUI != true) {
            // Ported from FTL-Hyperspace (GPL-3.0-or-later) 1b05a07 src/game/Gameplay/World/CustomEvents.cpp
            // (CombatControl::AddEnemyShip hook): boxPosition (5, 7), targetPosition = (boxPosition.x + 261 -
            // shipBox.w / 2, boxPosition.y + yOffset) from the combat origin.
            val shipBoxWidth = (enemy.rooms.maxOf { it.x + it.width } - enemy.rooms.minOf { it.x }) * Constants.ROOM_SIZE
            layoutLocalX = COMBAT_ORIGIN_X + 5 + 261 - shipBoxWidth / 2 - anchorX
            layoutLocalY = 7 + hsBoss.yOffset - anchorY
        } else if (enemy.isUsingBossUI) {
            // CombatControl::AddEnemyShip (0x57ce70), boss branch (CompleteShip::IsBoss): boxPosition (5, 7), the ship
            // at (boxPosition.x + 261 + 3 - shipBox.w / 2, boxPosition.y + 120) from the combat origin, no layout shift
            // (1.6.14 code; Hyperspace places the flagship there at all three stages).
            val shipBoxWidth = (enemy.rooms.maxOf { it.x + it.width } - enemy.rooms.minOf { it.x }) * Constants.ROOM_SIZE
            layoutLocalX = COMBAT_ORIGIN_X + 5 + 261 + 3 - shipBoxWidth / 2 - anchorX
            layoutLocalY = 7 + 120 - anchorY
        } else {
            val shipBoxWidth = (enemy.rooms.maxOf { it.x + it.width } - enemy.rooms.minOf { it.x }) * Constants.ROOM_SIZE
            layoutLocalX = COMBAT_ORIGIN_X + 328 - shipBoxWidth / 2 - anchorX
            layoutLocalY = enemy.type.layoutShift.y + 130 - anchorY
        }
        mutableShipPos.x = (anchorX + scale * layoutLocalX).roundToInt()
        mutableShipPos.y = (anchorY + scale * layoutLocalY).roundToInt()
        desktopExtent[0] = anchorX; desktopExtent[1] = anchorY - 14
        desktopExtent[2] = (scale * box.width).roundToInt(); desktopExtent[3] = (scale * box.height).roundToInt() + 14

        // CombatControl::UpdateSysBoxes (0x57ff60) places the boxes 30 px apart at boxPosition + (40, 470), with the
        // boss frame at boxPosition + (80, 535), both 45 px further left with more than twelve systems. In the boss
        // frame that is 47 px right and 9 px down of the normal row's offsets from the box (the same in Hyperspace,
        // for the Laboratory Delta <bossShip> and the flagship).
        val sortedSystems = enemy.systems.sortedBy { it.configuration.spec.systemIndex }
        var rowX = if (enemy.isUsingBossUI) 47 else 0
        val rowY = if (enemy.isUsingBossUI) 9 else 0
        if (sortedSystems.size > 12) rowX -= 45
        boxTouchLast = false
        boxGeometry[0] = (gc.input.mouseX - mouseX + anchorX).f
        boxGeometry[1] = (gc.input.mouseY - mouseY + anchorY).f
        boxGeometry[2] = scale
        boxGeometry[3] = (boxX + 49 + rowX).f
        boxGeometry[4] = (boxBottomY - 49 + rowY).f
        // the boxes' corners (the icon 19 px in): CombatControl::MouseMove (boxesMouseMove) finds the mouse from these
        boxCornerX = boxX + 30 + rowX
        boxCornerY = boxBottomY - 68 + rowY
        boxDrawn = true

        g.pushTransform()
        g.translate(anchorX.f, anchorY.f)
        g.scale(scale, scale)

        box.draw(0, 0, filter)

        Utils.drawStenciled(Utils.StencilMode.MASKING, {
            mask.draw(0, 0)
        }) {
            g.pushTransform()
            g.translate(layoutLocalX.f, layoutLocalY.f)

            // Jumping away: ShipManager::OnRender (0x4a3c00) draws only the shield bubble and Ship::OnRenderJump
            // (0x48cad0) with the shared jump fade (InGameState.browserJumpFade): the interior and the weapon
            // mounts are gone from the first frame, the hull keeps its size and fades out (alpha 1 - fade) while
            // the flash climbs the middle of the hull image from the bottom to the top.
            if (flyOut > 0) {
                enemy.renderJump(g, InGameState.browserJumpFade((1f - flyOut) * FLY_OUT_TIME))
            } else {
                enemy.render(g, interiorVisible, hoveredRoom)
            }

            val playerWeapons = game.shipUI.ship.weapons
            if (playerWeapons != null) {
                enemy.renderTargeting(g, playerWeapons.selectedTargets)
            }

            g.popTransform()
        }
        // ShipManager::RenderChargeBars (0x4a6e80), right after the ship with the stencil off
        xyz.znix.xftl.systems.Weapons.drawChargeBars(g, enemy, flyOut <= 0, floatArrayOf(anchorX.f, anchorY.f, scale))

        // The boss frame's bars and its TARGET label sit where the original draws them
        // (1.6.14 and Hyperspace: both at the same place;
        // CombatControl::RenderTarget 0x578950 draws the bars from boxPosition + (17, 45)).
        val textX = boxX + if (enemy.isUsingBossUI) 4 else 2

        // Draw the title
        // Placed as the original's TARGET label.
        val titleX = textX + 3
        titleFont.drawString(titleX.f, boxY + 16f, game.translator["target_window"], textColour)

        // Draw the class and relationship text
        val statusTextX = boxRightX - 11
        val classY = boxY + 38
        drawStatus(statusTextX, classY, isHostile)

        // Hyperspace places the hull number in screen coordinates of the 1280-wide frame, where the box image's corner
        // is fixed: that frame's (0,0) is at -(that corner) here, so the number keeps to the box wherever it is drawn.
        val stripBottom = drawHullAndShields(g, textX, boxY, filter, textColour, isHostile,
            floatArrayOf(-(1280 - (box.width - rightGlow) - rightMargin).f, -(vanillaBoxY - topGlow).f))
        noteLabelStrip(g, boxX.f, boxY.f, boxRightX.f, stripBottom.f)

        // The original's target box shows the enemy's power bars with level 3 sensors, but never the flagship's. Hyperspace
        // (CustomBoss.cpp RenderTarget hook) draws a boss's boxes again afterwards, with the bars when the sensors show them.
        val flagshipHidesPower = !xyz.znix.xftl.hs.HS.active && enemy.boss is FlagshipBoss
        val powerVisible = (game.player.sensors?.showsEnemyPowerLevels == true && !flagshipHidesPower)
                || game.debugFlags.showEverything.set

        // Draw the enemy's systems, in the order of the blueprint's systemList (the
        // original's vSystemList order).
        // The box's hover shows its tooltip_<system>_enemy text; the glow is the system's selection.
        for ((i, sys) in sortedSystems.withIndex()) {
            // a Hyperspace script may move the box (its location)
            val hsBox = xyz.znix.xftl.hs.systems.HsSystemBox.enemyBox(sys)
            val y = boxBottomY - 49 + rowY + (hsBox?.shiftY ?: 0)
            val x = boxX + i * 30 + 49 + rowX + (hsBox?.shiftX ?: 0)

            val roomPowerVisible = powerVisible || sys.hackedBy?.isPoweredUp == true

            // CombatControl::RenderTarget (0x578950) draws each box with OnRender(true): Hyperspace's
            // RenderEvents.SYSTEM_BOX(box, true) in the box's frame
            xyz.znix.xftl.hs.systems.HsSystemBox.renderAt(hsBox, g, true, (x - 19).f, (y - 19).f) {
                sys.drawIconAndPower(game, g, false, roomPowerVisible, sys.boxSelected, x, y)
            }
            // The enemy's tooltip follows the box's hover (WeaponSystemBox::OnLoop 0x4e3090: tooltip_<system>_enemy).
            if (boxHover[sys] == true && !game.shipUI.isWindowOpen)
                g.tooltip = systemTooltips.getOrPut(sys.codename) { xyz.znix.xftl.rendering.FixedStandardTooltip(game, "tooltip_${sys.codename}_enemy") }
        }

        g.popTransform()

        // Hyperspace enemy ship icons (EnemyShipIcons.cpp: CombatControl::RenderTarget, after the original)
        if (xyz.znix.xftl.hs.HS.active) {
            xyz.znix.xftl.hs.render.HsShipIcons.render(game, g, enemy, enemy.isUsingBossUI, filter, mouseX, mouseY)
            // TriggeredEvents.cpp: CombatControl::RenderTarget hook (the combat boxes of triggered events)
            xyz.znix.xftl.hs.events.HsTriggeredGui.renderCombat(game, g, enemy.isUsingBossUI, mouseX, mouseY)
        }

        // Draw the FTL charging warning, if relevant. It sits above the
        // box and is drawn in screen space at the vanilla position, so
        // it keeps its full size and headroom even when the box itself
        // is scaled down on touch layouts.
        val centreX = (anchorX + scale * box.width / 2).roundToInt()
        // CombatControl::RenderTarget (0x578950): only for a hostile ship that is escaping and not dying.
        if (isHostile && !enemy.isDead)
            drawEscapeWarning(centreX, vanillaBoxY - 10)
    }

    /**
     * The HULL label's tab (left, top, right, bottom: the art's right end and the row below the tab) as last drawn, in
     * the frame the box was drawn in (the touch layout: the HUD block's moved by its layout group, [TouchMode.hudX] plus
     * HudLayout's ENEMY shift left of the screen's). Test-only.
     */
    var diagnosticHullLabel: IntArray? = null
        private set

    /**
     * The box's labels and bars as last drawn: from the box's top edge across its width down to the shield row's bottom
     * (the title, class and relationship, the HULL label, number and bar, the SHIELDS label and bubbles), framebuffer
     * pixels x0, y0, x1, y1. What no other HUD element may cover. Test-only.
     */
    var diagnosticLabelStrip: IntArray? = null
        private set

    private val stripPoint = FloatArray(2)

    /** [diagnosticLabelStrip] from the box-local rectangle ([x0], [y0]) - ([x1], [y1]) under [g]'s transform. */
    private fun noteLabelStrip(g: Graphics, x0: Float, y0: Float, x1: Float, y1: Float) {
        g.map(x0, y0, stripPoint)
        val ax = stripPoint[0]
        val ay = stripPoint[1]
        g.map(x1, y1, stripPoint)
        diagnosticLabelStrip = intArrayOf(Math.floor(minOf(ax, stripPoint[0]).toDouble()).toInt(), Math.floor(minOf(ay, stripPoint[1]).toDouble()).toInt(),
            Math.ceil(maxOf(ax, stripPoint[0]).toDouble()).toInt(), Math.ceil(maxOf(ay, stripPoint[1]).toDouble()).toInt())
    }

    /**
     * [numberOrigin]: the mouse layout's box, where Hyperspace's hull number takes its place from the 1280 x 720 frame
     * (that frame's (0,0) in the box-local frame); null for the touch layout's box, where it follows the HULL label.
     * Answers the bottom of what it drew (the shield row's, or the hull bar's for a ship without shields).
     */
    private fun drawHullAndShields(g: Graphics, textX: Int, boxY: Int, filter: Colour, textColour: Colour,
                                   isHostile: Boolean, numberOrigin: FloatArray?): Int {
        // Draw the hull level
        val hullY = boxY + 20 + 4
        val labelRight = renderSmallbar(textX, hullY, "status_hull", filter, textColour)
        val labelHeight = HULL_LABEL_TAB_ROWS
        diagnosticHullLabel = intArrayOf(textX, hullY, labelRight, hullY + labelHeight)
        var hpWidth = 11 * enemy.health
        val hpX = textX + 5
        val hpY = hullY + 12
        val hull = game.getImg("img/combatUI/box_hostiles_hull2.png")
        if (xyz.znix.xftl.hs.HS.active) {
            // Hyperspace <hullBars> (CachedImage::SetPartial during CombatControl::RenderTarget): the bar's texture
            // fraction for hulls above maxHull; vanilla's 1/22 of the bar per point otherwise.
            val boss = enemy.isUsingBossUI
            val fraction = xyz.znix.xftl.hs.render.HsHullNumbers.enemyBarFraction(-1f, enemy.health, enemy.maxHealth, boss)
            if (fraction >= 0f) hpWidth = (fraction * hull.width).roundToInt()
        }
        hull.draw(
            hpX.f, hpY.f, hpX.f + hpWidth, hpY.f + hull.height,
            0f, 0f, hpWidth.f, hull.height.f,
            1f, Constants.SHIP_HEALTH_HIGH
        )
        if (xyz.znix.xftl.hs.HS.active) {
            val boss = enemy.isUsingBossUI
            // Type 1: a full bar in the colour of the layer below, then the top layer (RenderTarget, after super).
            xyz.znix.xftl.hs.render.HsHullNumbers.layers(enemy.health, boss)?.let { l ->
                for ((colourIndex, frac) in listOf(l[0] to l[2], l[1] to l[3])) {
                    val w = (frac * hull.width).roundToInt()
                    hull.draw(hpX.f, hpY.f, hpX.f + w, hpY.f + hull.height, 0f, 0f, w.f, hull.height.f, 1f,
                        xyz.znix.xftl.hs.render.HsHullNumbers.barColour(colourIndex.toInt()))
                }
            }
            val language = xyz.znix.xftl.Languages.current
            if (numberOrigin != null) {
                xyz.znix.xftl.hs.render.HsHullNumbers.drawEnemy(game.content, enemy.health, isHostile, boss, language,
                    numberOrigin[0], numberOrigin[1])
            } else {
                // One gap after the HULL label's art, centred on its tab's drawn rows (clear of the hull bar below).
                xyz.znix.xftl.hs.render.HsHullNumbers.drawEnemyBesideLabel(game.content, enemy.health, isHostile, boss,
                    language, (labelRight + TOUCH_HULL_NUMBER_GAP).f, hullY.f, labelHeight.f)
            }
        }

        var bottom = hpY + hull.height
        enemy.shields?.let { shields ->
            // Draw the shield bubbles
            val shieldsY = hullY + 27
            bottom = shieldsY + 15 + shieldIconStandard.height
            renderSmallbar(textX, shieldsY, "status_shields", filter, textColour)

            var bubbleX = textX + 8

            for (i in 0 until shields.selectedShieldBars) {
                val intact = i < shields.activeShields
                val hacked = shields.isHackActive
                val img = when {
                    hacked && intact -> shieldIconStandardHacked
                    hacked && !intact -> shieldIconBrokenHacked
                    intact -> shieldIconStandard
                    else -> shieldIconBroken
                }
                img.draw(bubbleX, shieldsY + 15)
                bubbleX += 23
            }

            if (enemy.superShield != 0) {
                // TODO support ships with a super-shield but no shields system
                bubbleX += 10
                val superShieldY = shieldsY + 15 + 5

                if (xyz.znix.xftl.hs.HS.active) {
                    // Hyperspace CombatControl::RenderShipStatus: the 5- or 12-point box or a drawn one, ten pixels per point.
                    xyz.znix.xftl.hs.systems.HsSuperShield.drawEnemyBar(g, enemy, bubbleX, superShieldY, superShieldBar, superShieldBarBoss)
                } else {
                superShieldBar.draw(bubbleX, superShieldY)

                val width = 50f * enemy.superShield / enemy.maxSuperShield
                g.colour = Constants.SYS_ENERGY_ACTIVE
                g.fillRect(bubbleX + 3f, superShieldY + 3f, width, 7f)
                }
            } else if (shields.rechargeTimer != 0f) {
                // Draw the charge bar
                shieldChargeBar.draw(textX + 5, shieldsY + 39)
                bottom = maxOf(bottom, shieldsY + 39 + shieldChargeBar.height)

                val progress = shields.rechargeTimer / shields.rechargeDelay
                val colour = when {
                    shields.isHackActive -> Constants.SHIELD_BAR_HACKED
                    else -> Constants.SHIELD_BAR_NORMAL
                }

                val width = (56 * progress)
                g.colour = colour
                g.fillRect(textX.f + 5 + 3, shieldsY.f + 39 + 3, width, 6f)
            }
        }
        return bottom
    }

    private fun faded(colour: Colour, alpha: Float) = Colour(colour.r, colour.g, colour.b, colour.a * alpha)

    /**
     * The touch layout's target box: a window that grows when the enemy's ship has the focus, with the ship scaled
     * inside it about its centre. Its rooms are reached through [convertScreenToShipRender] as on the desktop.
     */
    private val touchSystemTooltips = HashMap<String, xyz.znix.xftl.rendering.AboveFingerTooltip>()

    /** The target box in both layouts, from the last drawn touch frame (TouchPointers). */
    var touchAnchor: TouchPointers.Anchor? = null
        private set

    private fun renderTouch(gc: GameContainer, g: Graphics, hud: TouchHud, hoveredRoom: Room?, interiorVisible: Boolean, isHostile: Boolean) {
        val boss = enemy.isUsingBossUI
        val rect = hud.targetBox(boss)
        val x = rect[0]
        val y = rect[1]
        val w = rect[2]
        val h = rect[3]
        val s = hud.enemyScale
        // Settings > Screen's layout (HudLayout) moves the target box with its group; everything below follows.
        val hudX = TouchMode.hudX + HudLayout.dx(HudLayout.Group.ENEMY)
        val hudY = HudLayout.dy(HudLayout.Group.ENEMY)
        val filter = if (isHostile) Constants.SHIP_BOX_HOSTILE else Constants.SHIP_BOX_NEUTRAL
        val textColour = when {
            xyz.znix.xftl.hs.HS.active -> HS_BOX_TEXT
            isHostile -> Constants.SHIP_BOX_TEXT_HOSTILE
            else -> Constants.SHIP_BOX_TEXT_NEUTRAL
        }

        val graphWidth = (enemy.rooms.maxOf { it.x + it.width } - enemy.rooms.minOf { it.x }) * Constants.ROOM_SIZE
        // The ship's place at full size, from the combat origin (491, 0): in the boss frame 270 right of the box's left
        // edge less half the room graph and 95 under its top (the desktop's are 264 and 120), the layout's VERTICAL not
        // added; otherwise 295 less half the graph and the layout's VERTICAL + 85 under the box's top (as on the desktop).
        // A Hyperspace <bossShip> keeps its yOffset less the default 120 (CombatControl::AddEnemyShip hook). Its desktop
        // place is also 3 px left of the boss frame's own (CustomEvents.cpp: boxPosition.x + 261); that is left out here,
        // so the widest (Multiverse's MU_KYLE, 385 px of rooms) stays inside the box at the small focus.
        val hsBoss = enemy.hsBossShip?.takeIf { enemy.boss?.useBossShipUI != true }
        val originX = if (boss) 491 + 240 - graphWidth / 2f + (542 - w) / 2f
        else 491 + 295 - graphWidth / 2f + (432 - w) / 2f + 20 * (1 - s)
        val originY = if (boss) 72f + 95 + (hsBoss?.let { it.yOffset - 120 } ?: 0) else enemy.type.layoutShift.y + 157f
        val graphHeight = (enemy.rooms.maxOf { it.y + it.height } - enemy.rooms.minOf { it.y }) * Constants.ROOM_SIZE
        val shipX = originX + (1 - s) * graphWidth / 2f
        val shipY = originY + (1 - s) * graphHeight / 2f
        mutableShipPos.x = hudX + shipX.roundToInt()
        mutableShipPos.y = hudY + shipY.roundToInt()

        // The boxes' mouse move (as the desktop's, boxesMouseMove): the finger's position only counts with the box at
        // full size, 28 px squares from the box's corner + (18, 19).
        val sortedSystems = enemy.systems.sortedBy { it.configuration.spec.systemIndex }
        val fingerX = gc.input.mouseX - hudX
        val fingerY = gc.input.mouseY - hudY
        boxTouchLast = true
        boxGeometry[0] = hudX.f
        boxGeometry[1] = hudY.f
        boxGeometry[2] = if (hud.focusAmount == 0f) 1f else 0f
        boxCornerX = 491 + 80 - 7 + (432 - w)
        boxCornerY = 72 + 477 + (h - 534) / 2 - 1
        boxDrawn = true

        g.pushTransform()
        g.translate(hudX.f, hudY.f)
        game.windowRenderer.renderTinted(x, y, w, h, filter)

        Utils.drawStenciled(Utils.StencilMode.MASKING, {
            g.colour = Colour.white
            g.fillRect(x + 2f, y + 2f, w - 4f, h - 4f)
        }) {
            g.pushTransform()
            g.translate(shipX, shipY)
            g.scale(s, s)
            if (flyOut > 0) {
                enemy.renderJump(g, InGameState.browserJumpFade((1f - flyOut) * FLY_OUT_TIME))
            } else {
                enemy.render(g, interiorVisible, hoveredRoom)
            }
            val playerWeapons = game.shipUI.ship.weapons
            if (playerWeapons != null) enemy.renderTargeting(g, playerWeapons.selectedTargets)
            g.popTransform()
        }
        xyz.znix.xftl.systems.Weapons.drawChargeBars(g, enemy, flyOut <= 0)

        // The hull and shields sit at the same offset from the box's corner at every focus.
        val box = if (boss) boxBoss else boxNormal
        val rightGlow = if (boss) 4 else 20
        val leftGlow = if (boss) 4 else 10
        val rightMargin = if (boss) 10 else 18
        val vanillaBoxY = if (boss) 11 else 54
        val desktopLeft = 1280 - (box.width - rightGlow) - rightMargin + leftGlow
        // The touch box is the desktop's moved by this (TouchPointers): the hull, shields and icons keep their offsets.
        touchAnchor = TouchPointers.Anchor.shift("target", floatArrayOf(desktopLeft.f, vanillaBoxY.f,
            (desktopLeft + box.width - leftGlow - rightGlow).f, (vanillaBoxY + box.height).f),
            (x - desktopLeft + hudX - TouchMode.hudX).f, (y - vanillaBoxY + hudY).f)
        val stripBottom = drawHullAndShields(g, x + 4, y - 7, filter, textColour, isHostile, null)
        noteLabelStrip(g, x.f, y.f, (x + w).f, stripBottom.f)

        // The class and relationship fade out as the box shrinks.
        val labelAlpha = 1f - hud.focusAmount
        if (labelAlpha > 0f) drawStatus(x + w - 10, y + 18, isHostile, labelAlpha)

        val powerVisible = game.player.sensors?.showsEnemyPowerLevels == true || game.debugFlags.showEverything.set
        for ((i, sys) in sortedSystems.withIndex()) {
            val hsBox = xyz.znix.xftl.hs.systems.HsSystemBox.enemyBox(sys)
            val iconX = boxCornerX + 30 * i + 19 + (hsBox?.shiftX ?: 0)
            val iconY = boxCornerY + 19 + (hsBox?.shiftY ?: 0)
            val roomPowerVisible = powerVisible || sys.hackedBy?.isPoweredUp == true
            xyz.znix.xftl.hs.systems.HsSystemBox.renderAt(hsBox, g, true, (iconX - 19).f, (iconY - 19).f) {
                sys.drawIconAndPower(game, g, false, roomPowerVisible, sys.boxSelected, iconX, iconY)
            }
            if (boxHover[sys] == true && !game.shipUI.isWindowOpen)
                g.tooltip = touchSystemTooltips.getOrPut(sys.codename) { xyz.znix.xftl.rendering.AboveFingerTooltip(game, "tooltip_${sys.codename}_enemy") }.also {
                    it.centreX = hudX + iconX - 19 + 18 + 14
                    it.bottomY = 549 + hudY
                }
        }

        if (xyz.znix.xftl.hs.HS.active) {
            g.pushTransform()
            g.translate((x - desktopLeft).f, (y - vanillaBoxY).f)
            val mx = fingerX - (x - desktopLeft)
            val my = fingerY - (y - vanillaBoxY)
            xyz.znix.xftl.hs.render.HsShipIcons.render(game, g, enemy, boss, filter, mx, my)
            xyz.znix.xftl.hs.events.HsTriggeredGui.renderCombat(game, g, boss, mx, my)
            g.popTransform()
        }

        if (isHostile && !enemy.isDead) {
            // Two warnings cross-fade with the box's size: the short lines centred at (70, 97) in the big box, the
            // one-line text centred 22 above the small box.
            if (labelAlpha > 0f) drawEscapeWarning(x + 70, y + 97, labelAlpha, touchText = true)
            drawEscapeWarning(x + w / 2, y - 22, hud.focusAmount)
        }
        g.popTransform()
    }

    private fun drawStatus(x: Int, classY: Int, isHostile: Boolean, alpha: Float = 1f) {
        for ((i, line) in statusLines(isHostile).withIndex()) {
            val (text, colour) = line ?: continue
            statusFont.drawStringLeftAligned(x.f, classY + 15f * i, text, faded(colour, alpha))
        }
    }

    /** The target box's two lines at its top right, each with its colour (null: not drawn). */
    internal fun statusLines(isHostile: Boolean): List<Pair<String, Colour>?> {
        // CombatControl::RenderTarget (0x578950): while the enemy's engines, piloting or oxygen is hacked
        // (ShipManager::IsSystemHacked2 0x49fc80) the two lines read "<system> Hacked" (engines first, then oxygen,
        // else piloting) and Current Evasion (GetNetDodgeFactor 0x4a0080), or Current Oxygen (0x49f420) for oxygen;
        // the second line turns red while any of the three is in a hacking pulse.
        val enginesHack = targetHackLevel(enemy.engines)
        val pilotHack = targetHackLevel(enemy.piloting)
        val oxygenHack = targetHackLevel(enemy.oxygen)
        if (enginesHack != 0 || pilotHack != 0 || oxygenHack != 0) {
            val title = when {
                enginesHack != 0 -> "engines_hacked"
                oxygenHack != 0 -> "oxygen_hacked"
                else -> "pilot_hacked"
            }
            val readout = if (oxygenHack != 0)
                game.translator["current_oxygen"].replaceArg(kotlin.math.round(enemy.averageOxygen * 100).toInt().toString())
            else game.translator["current_evasion"].replaceArg(enemy.evasion.toString())
            val pulse = enginesHack > 1 || pilotHack > 1 || oxygenHack > 1
            return listOf(game.translator[title] to Constants.SHIP_STATUS_PLAIN,
                readout to if (pulse) Constants.SHIP_STATUS_HOSTILE else Constants.SHIP_STATUS_PLAIN)
        }

        val classLine = enemy.type.shipClass?.let { enemyClass ->
            game.translator["combat_class"].replaceArg(game.translator[enemyClass]) to Constants.SHIP_STATUS_PLAIN
        }
        val relationText = if (isHostile) game.translator["hostile"] else game.translator["neutral"]
        val relationColour = if (isHostile) Constants.SHIP_STATUS_HOSTILE else Constants.SHIP_STATUS_PLAIN
        return listOf(classLine, game.translator["combat_relationship"].replaceArg(relationText) to relationColour)
    }

    /**
     * ShipManager::IsSystemHacked2 (0x49fc80): the system's iHackEffect while bUnderAttack is set, else 0. The hacking
     * system's loop (0x62dc80) sets both on its landed drone's system while it has power: 1, or 2 during the pulse.
     */
    internal fun targetHackLevel(sys: AbstractSystem?): Int = sys?.underAttackHackLevel ?: 0

    /**
     * CombatControl::MouseMove (1.6.14 0x580d30, 1.6.9 0x567790), from CommandGui::MouseMove (1.6.9 0x5217c0) before
     * SystemControl's boxes, while there is a target: each enemy box in CombatControl's order gets
     * SystemBox::MouseMove(x - position.x, y - position.y), before the target picking (an armed weapon leaves them their
     * hover; under a focus window the mouse is (-1, -1)). Hyperspace raises SYSTEM_BOX_MOUSE_MOVE(box, x - location.x,
     * y - location.y) first and a pre-empt skips the box's own part, which takes the hover (the icon square strictly between
     * location + 21 and + 42 both ways) and selects the system ([boxesLoop], [AbstractSystem.boxMouseMove]); the hover
     * and selection then stand. In Hyperspace the enemy's boxes get the event every frame, before the player's, and
     * under a focus window it carries (-1, -1) less the box's location. Not at all in a frame
     * without CommandGui::MouseMove ([PlayerShipUI.boxMouse]). [screenX], [screenY]: the mouse; the boxes are found where
     * the target box last drew them.
     */
    internal fun boxesMouseMove(screenX: Int, screenY: Int) {
        boxMoves.clear()
        boxMoveHover.clear()
        val mode = game.shipUI.boxMouse
        if (mode == PlayerShipUI.BOX_MOUSE_NONE) return
        val on = mode == PlayerShipUI.BOX_MOUSE_ON && boxDrawn
        val drawn = enemy.systems.sortedBy { it.configuration.spec.systemIndex }
        // the mouse in the frame the boxes were drawn in: the box image's on the mouse layout, the HUD block's on touch
        val mx: Int
        val my: Int
        if (!on) {
            mx = 0; my = 0
        } else if (boxTouchLast) {
            mx = screenX - boxGeometry[0].roundToInt(); my = screenY - boxGeometry[1].roundToInt()
        } else {
            mx = ((screenX - boxGeometry[0]) / boxGeometry[2]).roundToInt(); my = ((screenY - boxGeometry[1]) / boxGeometry[2]).roundToInt()
        }
        fun hover(relX: Int, relY: Int): Boolean = when {
            !on -> false
            // the touch layout: the finger counts with the target box at full size
            boxTouchLast -> boxGeometry[2] != 0f && relX in 18 until 46 && relY in 19 until 47
            // the icon is drawn 19 px in from the corner
            else -> enemySystemHovered(relX, relY, 19, 19)
        }
        val hsBoxes = xyz.znix.xftl.hs.systems.HsSystemBox.enemyBoxList()
        if (hsBoxes.isEmpty()) {
            for ((i, sys) in drawn.withIndex()) {
                boxMoves += sys
                boxMoveHover += hover(mx - (boxCornerX + 30 * i), my - boxCornerY)
            }
            return
        }
        for (box in hsBoxes.toList()) {
            val sys = box.shown ?: box.system
            val slot = drawn.indexOf(box.system)
            val relX: Int
            val relY: Int
            if (on && slot >= 0) {
                relX = mx - (boxCornerX + 30 * slot + box.shiftX); relY = my - (boxCornerY + box.shiftY)
            } else {
                // (-1, -1): CombatControl's (747, 0) and the location off it
                relX = -1 - xyz.znix.xftl.hs.systems.HsSystemBox.COMBAT_X - box.location.x; relY = -1 - box.location.y
            }
            if (xyz.znix.xftl.hs.systems.HsSystemBox.mouseMoveRel(box, relX, relY)) continue
            boxMoves += sys
            boxMoveHover += slot >= 0 && hover(relX, relY)
        }
    }

    /**
     * The boxes' SystemBox::MouseMove own part, after the frame's input as the player's (PlayerShipUI.systemBoxesLoop):
     * the hover [boxesMouseMove] found (the tooltip's, WeaponSystemBox::OnLoop 0x4e3090) and the systems' selection.
     */
    internal fun boxesLoop(dt: Float) {
        for (i in boxMoves.indices) {
            val sys = boxMoves[i]
            val hover = boxMoveHover[i]
            boxHover[sys] = hover
            sys.boxMouseMove(hover, false, dt)
        }
        boxMoves.clear()
        boxMoveHover.clear()
    }

    /** The boxes [boxesMouseMove] moved this frame (not pre-empted) and their hover, for [boxesLoop]. */
    private val boxMoves = ArrayList<AbstractSystem>()
    private val boxMoveHover = ArrayList<Boolean>()

    /** SystemBox::mouseHover (+0x58) of each box, by its system: it stands while a script pre-empts the box's move. */
    private val boxHover = java.util.IdentityHashMap<AbstractSystem, Boolean>()

    /**
     * The enemy boxes as last drawn. The mouse layout: the box's (0, 0) on the screen, its scale, the first box's place in
     * it; the touch layout ([boxTouchLast]): the HUD's shift, 1 while the finger counts (the box at full size).
     */
    private val boxGeometry = FloatArray(5)
    private var boxTouchLast = false

    /** The first box's corner (its icon at + 19) in the frame [boxGeometry] gives, as last drawn; [boxDrawn]: drawn once. */
    private var boxCornerX = 0
    private var boxCornerY = 0
    private var boxDrawn = false

    /** Test-only: the screen point in the middle of [sys]'s box's hover square, as last drawn; null where none counts. */
    internal fun diagnosticBoxPoint(sys: AbstractSystem): IntArray? {
        val i = enemy.systems.sortedBy { it.configuration.spec.systemIndex }.indexOf(sys)
        if (i < 0 || boxGeometry[2] == 0f) return null
        val box = xyz.znix.xftl.hs.systems.HsSystemBox.enemyBox(sys)
        val cx = boxCornerX + 30 * i + (box?.shiftX ?: 0)
        val cy = boxCornerY + (box?.shiftY ?: 0)
        if (boxTouchLast) return intArrayOf(boxGeometry[0].roundToInt() + cx + 32, boxGeometry[1].roundToInt() + cy + 33)
        val x = boxGeometry[0] + boxGeometry[2] * (cx + 31)
        val y = boxGeometry[1] + boxGeometry[2] * (cy + 31)
        return intArrayOf(x.roundToInt(), y.roundToInt())
    }

    /** The enemy system box drawn at ([x], [y]) is under the mouse at ([mx], [my]): x + 3..x + 22, y + 3..y + 22. */
    internal fun enemySystemHovered(mx: Int, my: Int, x: Int, y: Int): Boolean =
        mx in x + 3..x + 22 && my in y + 3..y + 22

    /**
     * The imminent warning's alpha at [nanos]: CombatControl's tracker at +0x1020 (constructor 0x575e00: 0.66 s), read
     * by RenderTarget (0x578950) through AnimationTracker::GetAlphaLevel (0x5bc000), up and down once per 0.66 s.
     */
    internal fun escapeFlashAlpha(nanos: Long): Float {
        var timeNS = nanos
        if (timeNS < 0) timeNS += Long.MAX_VALUE
        val period = 660_000_000L
        val progress = (timeNS % period).toFloat() / period
        // Fade up then down
        val alpha = progress * 2
        return if (alpha > 1) 2 - alpha else alpha
    }

    /** [fade]: the touch box's cross-fade; [touchText]: the touch layout's short-line text of the warning, each line centred. */
    private fun drawEscapeWarning(centreX: Int, y: Int, fade: Float = 1f, touchText: Boolean = false) {
        val timeRemaining = enemy.escapeTimer ?: return

        val warningKey = when {
            !enemy.canChargeFTL -> "warning_ftl_delayed"
            timeRemaining <= 5f -> "warning_ftl_imminent"
            else -> "warning_ftl_charging"
        }

        // Flash the alpha if a jump is imminent; run the flashing animation while paused.
        val alpha = if (warningKey == "warning_ftl_imminent") escapeFlashAlpha(System.nanoTime()) else 1f

        if (fade <= 0f) return
        if (touchText) {
            // Line by line downwards from [y], each line centred on [centreX].
            for ((n, part) in game.translator[warningKey + "_ipad"].split('\n').withIndex())
                UIUtils.drawStringWithGlow(game, jumpWarningFont, part, centreX - jumpWarningFont.getWidth(part) / 2, y + n * 19, GlowColour.RED, alpha * fade)
            return
        }
        // The text's own line breaks go downwards: Multiverse's warning opens with two, beside the box's title.
        val parts = game.translator[warningKey].split('\n')
        val partX = centreX - parts.maxOf { jumpWarningFont.getWidth(it) } / 2
        for ((n, part) in parts.withIndex())
            UIUtils.drawStringWithGlow(game, jumpWarningFont, part, partX, y + n * 19, GlowColour.RED, alpha * fade)
    }

    /** One of the box's labels (HULL, SHIELDS); returns the right end of its art. */
    private fun renderSmallbar(x: Int, y: Int, key: String, filter: Colour, textColour: Colour): Int {
        val text = game.translator[key]

        val textX = 2
        val textWidth = font.getWidth(text)

        val left = game.getImg("img/combatUI/box_hostiles_smallbar_left.png")
        left.draw(x, y, filter)
        val middle = game.getImg("img/combatUI/box_hostiles_smallbar_middle.png")
        val midWidth = textWidth + textX - left.width
        middle.draw(
            x.f + left.width, y.f,
            x.f + left.width + midWidth, y.f + middle.height,
            0f, 0f, middle.width.f, middle.height.f,
            1f, filter
        )

        val rightImg = game.getImg("img/combatUI/box_hostiles_smallbar_right.png")
        rightImg.draw(x + left.width + midWidth, y, filter)

        (if (xyz.znix.xftl.Languages.current == "ja") jaLabelFont else font).drawString(x + 2f, y + 9f, text, textColour)
        return x + left.width + midWidth + rightImg.width
    }

    private val jaLabelFont by lazy { game.getFont("HL1") }
}
