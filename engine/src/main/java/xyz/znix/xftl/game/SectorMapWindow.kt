package xyz.znix.xftl.game

import xyz.znix.xftl.Constants
import xyz.znix.xftl.f
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.math.Point
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.sector.GameMap
import xyz.znix.xftl.sys.PlatformSpecific
import org.newdawn.slick.geom.Rectangle

class SectorMapWindow(private val game: InGameState, private val selectedCallback: (GameMap.SectorInfo?) -> Unit) :
    Window() {

    override val size = ConstPoint(567, 327)

    // Touch ergonomics: scaled up and nudged up, like JumpWindow (the
    // sector icons and name boxes are small tap targets otherwise).
    override val renderScale = if (PlatformSpecific.INSTANCE.isTouchUi) 1.2f else 1f
    // Desktop: StarMap draws map/sector_box.png from (358,211) (0x005fdbf0).
    override val windowCentreOffset: IPoint =
        if (PlatformSpecific.INSTANCE.isTouchUi) ConstPoint(0, -15) else ConstPoint(9, 22)

    // Tap-to-arm, as JumpWindow (runtime-gated on isTouchUi).
    override val tapToArm = true

    private val titleFont = game.getFont("HL2", 3f)
    private val sectorColourFont = game.getFont("HL1", 2f)
    private val sectorNameFont = game.getFont("JustinFont8")
    private val legendFont = xyz.znix.xftl.rendering.NativeFonts.font(game::getFont, 52)

    private val backgroundImage = game.getImg("img/map/sector_box.png")
    private val closeButtonOutline = game.getImg("img/storeUI/store_close_base.png")
    private val targetBoxHover = game.getImg("img/map/map_targetbox_sector_g.png")
    private val targetBoxOption = game.getImg("img/map/map_targetbox_sector_y.png")

    private val playerShip = game.getImg("img/map/map_icon_ship.png")

    private val closeButton = Buttons.BasicButton(
        game, size + ConstPoint(-132, 7),
        ConstPoint(103, 32), game.translator["button_close"],
        4, titleFont, 25,
        this::escapePressed
    )

    private val actualSector = game.currentBeacon.sector.info
    private val currentSector = actualSector.secretOrigin ?: actualSector
    private val visitedSectors = game.visitedSectors

    // All the sectors we can reach from our current position (or from
    // the currently-hovered beacon, if there is one).
    private val accessible = HashSet<GameMap.SectorInfo>()

    // The potential beacons we can jump to, ordered by Y coordinate
    private val nextSectors = actualSector.nextSectors.sortedBy { it.columnIndex }

    private var hoveredSector: GameMap.SectorInfo? = null

    private val startingNanos = System.nanoTime()

    private val nextSectorNameBoxes = ArrayList<Rectangle>()
    /** Diagnostics: the name boxes as (x, y, width, height). */
    internal val diagnosticNameBoxes: List<IntArray> get() = nextSectorNameBoxes.map { intArrayOf(it.x.toInt(), it.y.toInt(), it.width.toInt(), it.height.toInt()) }
    /** Diagnostics: each name box's label text width (font of the labels). */
    internal fun diagnosticLabelWidth(index: Int): Int = sectorNameFont.getWidth("%d. %s".format(index + 1, game.translator[nextSectors[index].displayShortName]))

    // Touch layout: every press and move of a finger, on a button too, picks the nearest sector within 30 px of it; the
    // pick stays after it lifts and its name shows in the box at the map's lower right. A next sector is the selected
    // one (drawn like a hovered sector), which only the Jump button in that box goes to; any other pick clears the
    // selection. A finger from the map lifted on a button taps it.
    private var touchFingerDown = false
    private var touchPressOnButton = false
    private var touchSelected: GameMap.SectorInfo? = null
    private val touchBox = TouchMapBox(game, buttons)
    private val touchBoxFont = xyz.znix.xftl.rendering.NativeFonts.font(game::getFont, 14)

    /** StarMap::potentialSectorChoice (+0xa2c): the sector under the mouse for its name tooltip, or null. */
    private var potentialSector: GameMap.SectorInfo? = null

    /** The tooltip StarMap::MouseMove set (MouseControl::SetTooltip + InstantTooltip): the sector's name. */
    private var sectorTooltipText = ""
    private val sectorTooltip = object : xyz.znix.xftl.rendering.StandardTooltip(game) {
        override fun getText(): String = sectorTooltipText
    }

    init {
        buttons += closeButton

        // Figure out which sectors are possible to access
        updateAccessibleSectors(null)
    }

    override fun draw(g: Graphics) {
        // Subtract out the glow, so 0,0 is at the top-left pixel (if you got rid
        // of the bevel).
        // Hyperspace infinite mode (Infinite.cpp ResourceControl::RenderImageString hook): the wider box at x 268.
        if (game.gameMap.hsInfinite) game.getImg("img/map/sector_box_infinite.png").draw(if (TouchMode.enabled) position.x - 97 else 268, position.y - 7)
        else backgroundImage.draw(position.x - 7, position.y - 7)

        // Draw the window title
        titleFont.drawString(
            position.x + 13f, position.y + 25f,
            game.translator["sector_title"],
            Constants.JUMP_DISABLED_TEXT
        )

        // There's 149 pixels between the LHS of the button and the RHS
        // of the window, plus 6 pixels of glow on the button outline.
        closeButtonOutline.draw(position.x + size.x - 149 - 6, position.y + size.y)
        closeButton.draw(g)

        if (TouchMode.enabled) touchBox.beginFrame()
        // StarMap::sectors (infinite mode drops the columns 4 levels behind)
        for (sector in game.gameMap.hsVisibleSectors()) {
            drawSector(g, sector)
        }

        // Draw the labels naming the next sectors
        val updateBoxes = nextSectorNameBoxes.isEmpty()
        for (sector in nextSectors) {
            drawSectorLabel(g, sector, updateBoxes)
        }

        drawLegend(g)

        if (TouchMode.enabled) drawTouchSectorBox(g)
        else if (sectorTooltipText.isNotEmpty()) g.tooltip = sectorTooltip
    }

    /**
     * The touch layout's sector box once a sector is picked: its name (a far sector's kind, as the tooltip names it) in
     * font 14 from 5 px into a box ending 562 px right of the sector box art's corner and 243 px down, 10 px wider than
     * the name, the name centred on y 276; the Jump button's tab while a next sector is selected.
     */
    private fun drawTouchSectorBox(g: Graphics) {
        val sector = potentialSector
        if (sector == null) {
            touchBox.tabButton(null, 0, 0, position) {}
            return
        }
        val name = potentialSectorName(sector).ifEmpty { game.translator[sector.displayName] }
        val lines = touchBoxFont.font.wrapString(name, 1000)
        val w = lines.maxOfOrNull { touchBoxFont.measure(it) } ?: 0
        val h = lines.size * touchBoxFont.lineHeight
        val x0 = position.x - 7
        val y0 = position.y - 7
        val x = 562 - (w + 10)
        // The button's place is in the window's frame, 7 px left of and above the art's.
        val tab = touchBox.tabButton(if (touchSelected != null) "button_jump" else null, x - 7, 243 - 7, position) {
            touchSelected?.let(selectedCallback)
        }
        touchBox.draw(g, x0, y0, x, w + 10, 243, tab)
        touchBoxFont.print((x0 + x + 5).f, (y0 + 276 - h / 2).f, lines.joinToString("\n"), Colour.white)
    }

    /**
     * StarMap::GetPotentialSectorChoiceName (1.6.14 0x5eee90): for a sector that is neither visited nor a neighbour of
     * the current sector (0x5ea530) its kind (`sector_civilian`, `sector_hostile`, `sector_nebula`, `sector_unknown`);
     * empty otherwise (the description's name it reads first is dropped: the next sectors have their name boxes).
     * Native 1.6.14: a far sector shows "Unidentified Nebula Sector",
     * a neighbour, the current sector and a name box show no tooltip.
     * Hyperspace SECTOR_SCANNER (Augments.cpp): a sector more than one column ahead that lies within the augment's
     * value of jumps shows its description's name instead.
     */
    private fun potentialSectorName(sector: GameMap.SectorInfo?): String {
        sector ?: return ""
        if (xyz.znix.xftl.hs.HS.active && game.player.hasAugment(SECTOR_SCANNER) &&
            sector.columnNumber - currentSector.columnNumber > 1 &&
            sectorReachable(currentSector, sector, game.player.getAugmentValue(SECTOR_SCANNER).toInt()))
            return game.translator[sector.descriptionName]
        if (sector === currentSector || visitedSectors.contains(sector) || currentSector.nextSectors.contains(sector)) return ""
        val key = when {
            sector.hsType == xyz.znix.xftl.hs.sector.HsSectorMap.TYPE_UNKNOWN -> "sector_unknown"
            else -> when (sector.sectorClass) {
                GameMap.SectorClass.CIVILIAN -> "sector_civilian"
                GameMap.SectorClass.HOSTILE -> "sector_hostile"
                GameMap.SectorClass.NEBULA -> "sector_nebula"
            }
        }
        return game.translator[key]
    }

    /** Hyperspace SectorReachable(start, destination, range): within [range] jumps along the neighbours. */
    private fun sectorReachable(start: GameMap.SectorInfo, destination: GameMap.SectorInfo, range: Int): Boolean {
        if (range < 0) return false
        if (start === destination) return true
        return start.nextSectors.any { sectorReachable(it, destination, range - 1) }
    }

    /**
     * StarMap::OnRender's sector legend (0x005fdbf0), from the sector_box art's
     * origin: three 23px boxes from (20,306) sized to their font-52 labels (the
     * hostile one 33px past its text), 3px apart, with stepped ends; the
     * sector_legend art 3px into the first box and 6px into the others, the
     * labels at x+44 / +27 / +27 from y+308.
     */
    private fun drawLegend(g: Graphics) {
        val x0 = position.x - 7
        val y0 = position.y - 7
        val civilian = game.translator["sector_legend_civilian"]
        val hostile = game.translator["sector_legend_hostile"]
        val nebula = game.translator["sector_legend_nebula"]
        val civilianWidth = legendFont.measure(civilian)
        val hostileWidth = legendFont.measure(hostile) + 33
        val nebulaWidth = legendFont.measure(nebula)

        val hostileX = x0 + civilianWidth + 53
        val nebulaX = hostileX + hostileWidth + 3
        val rightEnd = nebulaX + nebulaWidth + 30

        g.colour = Constants.SECTOR_TYPE_CUTOUT
        for (i in 0 until 3) {
            g.fillRect((x0 + 17 + i).f, (y0 + 309 - i).f, 1f, 17f + 2 * i)
            g.fillRect((rightEnd + 2 - i).f, (y0 + 309 - i).f, 1f, 17f + 2 * i)
        }
        g.fillRect((x0 + 20).f, (y0 + 306).f, (civilianWidth + 30).f, 23f)
        g.fillRect(hostileX.f, (y0 + 306).f, hostileWidth.f, 23f)
        g.fillRect(nebulaX.f, (y0 + 306).f, (nebulaWidth + 30).f, 23f)

        game.getImg("img/map/sector_legend_civilian.png").draw(x0 + 23, y0 + 310)
        game.getImg("img/map/sector_legend_hostile.png").draw(hostileX + 6, y0 + 310)
        game.getImg("img/map/sector_legend_nebula.png").draw(nebulaX + 6, y0 + 310)

        legendFont.print((x0 + 44).f, (y0 + 308).f, civilian, Constants.SECTOR_TYPE_CUTOUT_TEXT)
        legendFont.print((hostileX + 27).f, (y0 + 308).f, hostile, Constants.SECTOR_TYPE_CUTOUT_TEXT)
        legendFont.print((nebulaX + 27).f, (y0 + 308).f, nebula, Constants.SECTOR_TYPE_CUTOUT_TEXT)
    }

    private fun getSectorPos(info: GameMap.SectorInfo, out: Point) {
        // Find the x,y of the top-left corner (if you filled the corner in)
        // of the sector icon.
        out.x = position.x + 43
        out.y = position.y + 75

        val sectorsInColumn = game.gameMap.sectors[info.columnNumber].size

        // Offset the first sector so they're all centred
        out.y += (4 - sectorsInColumn) * SECTOR_Y_SPACING / 2

        // And space them out appropriately
        out.x += (info.columnNumber - game.gameMap.hsInfinitePushes) * SECTOR_X_SPACING
        out.y += info.columnIndex * SECTOR_Y_SPACING
    }

    private fun drawSector(g: Graphics, info: GameMap.SectorInfo) {
        val pos = Point(0, 0)
        val other = Point(0, 0)

        getSectorPos(info, pos)

        var colour = when {
            // Hyperspace sector type 4 (a sector list other than CIVILIAN, HOSTILE or NEBULA): grey (as in Hyperspace)
            xyz.znix.xftl.hs.HS.active && info.hsType == xyz.znix.xftl.hs.sector.HsSectorMap.TYPE_UNKNOWN -> SECTOR_UNKNOWN
            else -> when (info.sectorClass) {
                GameMap.SectorClass.CIVILIAN -> Constants.SECTOR_CIVILIAN
                GameMap.SectorClass.HOSTILE -> Constants.SECTOR_HOSTILE
                GameMap.SectorClass.NEBULA -> Constants.SECTOR_NEBULA
            }
        }
        var branchColour = Constants.SECTOR_BRANCH

        if (hoveredSector == info) {
            // Make the hovered branch and beacon turn green
            branchColour = Constants.SECTOR_BRANCH_HOVER
        }

        if (visitedSectors.contains(info)) {
            // If we've already been to this sector, highlight it appropriately
            branchColour = Constants.SECTOR_BRANCH_PATH
        } else if (!accessible.contains(info)) {
            // Grey out this sector, it's impossible to reach
            colour = Colour(colour.r / 4, colour.g / 4, colour.b / 4)
            branchColour = Constants.SECTOR_BRANCH_GREYED
        }

        // First draw all the branches, since we'll later draw
        // the next sector on top so we don't have to care about
        // drawing over the sector circle here.
        g.lineWidth = 2f
        for (next in info.nextSectors) {
            getSectorPos(next, other)

            g.colour = when {
                hoveredSector == next && info == currentSector -> Constants.SECTOR_BRANCH_HOVER
                accessible.contains(next) && accessible.contains(info) -> Constants.SECTOR_BRANCH
                visitedSectors.contains(next) && visitedSectors.contains(info) -> Constants.SECTOR_BRANCH_PATH
                else -> Constants.SECTOR_BRANCH_GREYED
            }
            g.drawLine(
                pos.x.f + SECTOR_RADIUS, pos.y.f + SECTOR_RADIUS,
                other.x.f + SECTOR_RADIUS, other.y.f + SECTOR_RADIUS
            )
        }
        g.lineWidth = 1f

        drawSectorCircle(g, pos.x, pos.y, branchColour, colour)

        // Draw the player ship. Note this is duplicated from JumpWindow, though
        // the player ship offset was changed to move it closer in.
        if (info == currentSector) {
            val periodNS = 20_000_000_000
            val timerNS = (System.nanoTime() % periodNS).toFloat()
            val rotation = timerNS / periodNS * 360f

            val centreX = pos.x + SECTOR_RADIUS
            val centreY = pos.y + SECTOR_RADIUS

            // These offsets are approximate
            g.pushTransform()
            g.rotate(centreX.f, centreY.f, -rotation)
            playerShip.draw(centreX - 12, centreY - 32)
            g.popTransform()
        }

        // Draw the hover icon, if appropriate
        val isOption = nextSectors.contains(info)
        if (isOption) {
            // We need the centre point position
            pos.x += SECTOR_RADIUS
            pos.y += SECTOR_RADIUS

            when (hoveredSector) {
                info -> drawTargetBox(g, pos, true)
                null -> drawTargetBox(g, pos, false)
                else -> Unit // Don't draw the box if the other beacon is hovered
            }
        }
        else if (potentialSector === info) {
            // Any other sector the mouse is on (a far one, the current one) gets the hover box too (as in native 1.6.14)
            pos.x += SECTOR_RADIUS
            pos.y += SECTOR_RADIUS
            drawTargetBox(g, pos, true)
        }
    }

    private fun drawSectorCircle(g: Graphics, x: Int, y: Int, outer: Colour, inner: Colour) {
        val outerDiameter = SECTOR_RADIUS * 2f
        val innerDiameter = (SECTOR_RADIUS - 1) * 2f

        g.colour = outer
        g.fillOval(x.f, y.f, outerDiameter, outerDiameter)
        g.colour = inner
        g.fillOval(x + 1f, y + 1f, innerDiameter, innerDiameter)
    }

    private fun drawSectorLabel(g: Graphics, sector: GameMap.SectorInfo, updateBoxes: Boolean) {
        val pos = Point(0, 0)
        getSectorPos(sector, pos)

        val colour = when (hoveredSector) {
            sector -> Constants.SECTOR_NAME_TEXT_HOVER
            null -> Constants.SECTOR_NAME_TEXT
            else -> Constants.SECTOR_NAME_TEXT_GREYED
        }

        val index = nextSectors.indexOf(sector)

        // If the player has two options, that determines whether the box
        // goes above or below the beacon. Otherwise the label is always
        // above the sector.
        // Speedruns are a good way to find this kind of thing out, particularly
        // if they have the timer that shows what sector they're in - you can
        // seek through the video to find the jumps easily.
        if (index == 0) {
            pos.y -= 33
        } else {
            pos.y += 27
        }

        val name = game.translator[sector.displayShortName]
        val text = "%d. %s".format(index + 1, name)

        // StarMap::RenderSectorName (1.6.9 0x5cee20): the box is the font-7 measure plus 7 wide and plus 3 high
        // (constants 7 and 3 at 0x836738 / 0x836730; 18 px for the one-line height), its outline the box's own edge
        // pixels (GL_DrawRectOutline, thickness 1), the text 5 px in from its left.
        val textWidth = sectorNameFont.getWidth(text)
        val textX = pos.x + 47 - textWidth
        val width = textWidth + 7
        val height = 18

        pos.x = textX - 5

        // And the transparent background
        g.colour = Constants.SECTOR_NAME_BACKGROUND
        g.fillRect(pos.x + 1f, pos.y + 1f, width - 2f, height.f - 2f)

        // Draw the outline
        g.colour = colour
        g.drawRect(pos.x.f, pos.y.f, width - 1f, height - 1f)

        // Finally, draw the sector name
        sectorNameFont.drawString(textX.f, pos.y + 13f, text, colour)

        // If needed, register the bounds of this name box so it can be hovered
        if (updateBoxes) {
            val rect = Rectangle(pos.x.f, pos.y.f, width.f, height.f)
            nextSectorNameBoxes.add(rect)
        }
    }

    override fun updateUI(x: Int, y: Int) {
        super.updateUI(x, y)

        if (TouchMode.enabled) {
            if (touchFingerDown || TouchRouter.fingerDown) touchPick(x, y)
            return
        }

        val p = scaleWindowPoint(x, y)

        val pos = Point(0, 0)

        val oldHovered = hoveredSector
        hoveredSector = null

        // There's a debug flag that lets you jump to any beacon immediately,
        // and it's convenient to make it also apply to sectors.
        val clickable = when {
            game.debugFlags.anyJump.set -> game.gameMap.sectors.flatten()
            else -> nextSectors
        }

        // StarMap::MouseMove (0x5fb210) on the sector map: the name of the sector the previous move chose becomes the
        // tooltip, then the choice is redone: the nearest sector of the whole map whose centre is less than 10 px away
        // (Point::RelativeDistance 0x5a47a0, truncated), or the next sector whose name box holds the mouse.
        sectorTooltipText = potentialSectorName(potentialSector)
        var best: GameMap.SectorInfo? = null
        var bestDistance = 10
        for (column in game.gameMap.sectors) for (sector in column) {
            getSectorPos(sector, pos)
            val dx = p.x - (pos.x + SECTOR_RADIUS); val dy = p.y - (pos.y + SECTOR_RADIUS)
            val d = kotlin.math.sqrt((dx * dx + dy * dy).toFloat()).toInt()
            if (d < bestDistance) { best = sector; bestDistance = d }
        }
        for ((i, rect) in nextSectorNameBoxes.withIndex()) if (rect.contains(p.x.f, p.y.f)) best = nextSectors[i]
        potentialSector = best
        // The hovered sector is StarMap::MouseMove's choice (above) when it is one that can be picked: native
        // 1.6.14 selects a next sector 9 px from its centre, not 10.
        hoveredSector = potentialSector?.takeIf { it in clickable }

        if (oldHovered != hoveredSector) {
            updateAccessibleSectors(hoveredSector)
        }

    }

    /**
     * The sector whose centre is nearest to the finger and less than 30 px from it, wherever the finger is (the name
     * boxes take no part); with none the pick stays. A next sector becomes the selection, any other clears it.
     */
    private fun touchPick(x: Int, y: Int) {
        val pos = Point(0, 0)
        var best: GameMap.SectorInfo? = null
        var bestDistSq = TOUCH_PICK_DIST * TOUCH_PICK_DIST
        for (column in game.gameMap.sectors) for (sector in column) {
            getSectorPos(sector, pos)
            val dx = x - (pos.x + SECTOR_RADIUS)
            val dy = y - (pos.y + SECTOR_RADIUS)
            val distSq = dx * dx + dy * dy
            if (distSq < bestDistSq) {
                best = sector
                bestDistSq = distSq
            }
        }
        val picked = best ?: return

        potentialSector = picked
        val selected = picked.takeIf { game.debugFlags.anyJump.set || it in nextSectors }
        if (selected !== touchSelected) {
            touchSelected = selected
            hoveredSector = selected
            updateAccessibleSectors(selected)
        }
    }

    /** For the checks: a finger at ([x], [y]) on the screen picks; the picked sector and the selection after it. */
    internal fun diagnosticTouchPick(x: Int, y: Int): Pair<GameMap.SectorInfo?, GameMap.SectorInfo?> {
        touchPick(x, y)
        return potentialSector to touchSelected
    }

    /** For the checks: the screen centre of [sector]'s circle. */
    internal fun diagnosticSectorCentre(sector: GameMap.SectorInfo): IPoint {
        val p = Point(0, 0)
        getSectorPos(sector, p)
        return ConstPoint(p.x + SECTOR_RADIUS, p.y + SECTOR_RADIUS)
    }

    /** For the checks: the box's tab button (null while the Jump button cannot be used). */
    internal val diagnosticTab: Button? get() = touchBox.diagnosticTab

    /** For the checks: the target boxes the touch layout drew in the last frame. */
    internal val diagnosticTargetBoxes: List<TouchMapBox.TargetBoxDraw> get() = touchBox.diagnosticBoxes

    override fun clickTargetAt(x: Int, y: Int): Any? {
        super.clickTargetAt(x, y)?.let { return it }

        // Sectors aren't buttons - match the updateUI hit-test.
        return hoveredSector
    }

    override fun mouseReleased(button: Int, x: Int, y: Int) {
        if (button == xyz.znix.xftl.sys.Input.MOUSE_LEFT_BUTTON) {
            // Touch: the buttons take any finger's lift, so a finger from the map lifted on one taps it.
            if (TouchMode.enabled && touchFingerDown && !touchPressOnButton)
                ArrayList(buttons).lastOrNull { it.contains(x, y) }?.mouseDown(button, x, y)
            touchFingerDown = false
            touchPressOnButton = false
        }
        super.mouseReleased(button, x, y)
    }

    override fun mouseClick(button: Int, x: Int, y: Int) {
        if (TouchMode.enabled) {
            if (button != xyz.znix.xftl.sys.Input.MOUSE_LEFT_BUTTON) return
            touchFingerDown = true
            touchPressOnButton = buttons.any { it.contains(x, y) }
            super.mouseClick(button, x, y)
            touchPick(x, y)
            return
        }
        if (!tapArmGate(button, x, y))
            return

        super.mouseClick(button, x, y)

        // If a sector is hovered, jump to it.
        hoveredSector?.let(selectedCallback)
    }

    private fun updateAccessibleSectors(hovered: GameMap.SectorInfo?) {
        accessible.clear()

        val next = ArrayList<GameMap.SectorInfo>()

        // If we're hovering over a sector, grey out all the sectors
        // we couldn't reach after jumping to it. Don't grey out
        // the current sector, though.
        if (hovered != null) {
            next.add(hovered)
            accessible.add(currentSector)
        } else {
            next.add(currentSector)
        }

        // Perform a simple wavefront-style walk through all the accessible sectors
        while (next.isNotEmpty()) {
            accessible.addAll(next)
            val newNext = next.flatMap { it.nextSectors }
            next.clear()
            next.addAll(newNext)
        }
    }

    private fun drawTargetBox(g: Graphics, pos: IPoint, hover: Boolean) {
        val targetBox = if (hover) targetBoxHover else targetBoxOption

        // Touch: the beacon map's pulse on the same one-second loop.
        if (TouchMode.enabled) {
            touchBox.drawTargetBox(g, pos.x, pos.y, ((System.nanoTime() - startingNanos) % 1_000_000_000L) / 1e9f, targetBox)
            return
        }

        // We can re-use JumpWindow's implementation
        JumpWindow.drawTargetMarkers(g, targetBox, pos.x, pos.y)
    }

    // Draw one of the cutouts for the description of a beacon type
    private fun drawCutoutBevel(g: Graphics, x: Int, y: Int, leftSide: Boolean) {
        // TODO Consolidate this functionality and JumpWindow's drawCutout
        g.colour = Constants.SECTOR_TYPE_CUTOUT
        g.lineWidth = 1f

        for (i in 0..2) {
            val cutout = if (leftSide) 3 - i else i + 1
            val px = x + i
            g.drawLine(px.f, y.f + cutout, px.f, y.f + TYPE_WINDOW_HEIGHT - cutout - 1f)
        }
    }

    private fun drawCutoutLabel(
        g: Graphics, x: Int, y: Int,
        bevelledStart: Boolean, bevelledEnd: Boolean,
        colour: Colour, name: String
    ): Int {
        // For alignment purposes, the bevel counts as part of the padding
        val originX = if (bevelledStart) x - 3 else x

        val prePadding = 7
        val beaconToText = 8
        val textWidth = sectorColourFont.getWidth(name)
        val postTextPadding = if (bevelledEnd) 3 else 6
        var width = prePadding + SECTOR_RADIUS * 2 + beaconToText + textWidth + postTextPadding

        if (bevelledStart)
            width -= 3

        g.colour = Constants.SECTOR_TYPE_CUTOUT
        g.fillRect(x.f, y.f, width.f, TYPE_WINDOW_HEIGHT.f)

        drawSectorCircle(g, originX + prePadding, y + 5, Constants.SECTOR_BRANCH, colour)

        val textX = originX + prePadding + SECTOR_RADIUS * 2 + beaconToText
        sectorColourFont.drawString(textX.f, y + 18f, name, Constants.SECTOR_TYPE_CUTOUT_TEXT)

        return width
    }

    override fun escapePressed() {
        selectedCallback(null)
    }

    /**
     * StarMap::KeyDown (1.6.14 0x5ea590, 1.6.9 0x5c6440): while the next sector is being chosen, 1 and 2 choose the current sector's first
     * and second next sector, the ones labelled "1." and "2." (in the original, 1 at the sector choice entered the
     * sector labelled 1). Clicks choose as usual.
     */
    override fun onTextInput(key: Int, c: Char): Boolean {
        val index = when (key) { '1'.code -> 0; '2'.code -> 1; else -> return false }
        nextSectors.getOrNull(index)?.let(selectedCallback)
        return true
    }

    companion object {
        const val SECTOR_Y_SPACING = 50
        const val SECTOR_X_SPACING = 66

        const val SECTOR_RADIUS = 7
        const val SECTOR_SCANNER = "SECTOR_SCANNER"
        private const val TOUCH_PICK_DIST = 30
        private val SECTOR_UNKNOWN = Colour(66, 66, 66)

        // The height of the little window at the bottom that says what
        // each of the sector colours mean.
        const val TYPE_WINDOW_HEIGHT = 23
    }
}
