package xyz.znix.xftl.hangar

import org.jdom2.Element
import xyz.znix.xftl.Constants
import xyz.znix.xftl.Constants.ROOM_SIZE
import xyz.znix.xftl.ISystemConfiguration
import xyz.znix.xftl.f
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.ShipBlueprint
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.Direction
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.savegame.SaveUtil
import xyz.znix.xftl.systems.SystemBlueprint
import xyz.znix.xftl.systems.Weapons
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint

// The hangar preview of uninstalled systems (see [EditableShip.uninstalled]): the room darkened by black at 0.3, a 2 px
// outline (0.8, 0, 0) at 0.5 alpha two pixels in, the system icons at 0.5 alpha (the walls
// stay black; a door under it is darkened too).
private val PREVIEW_SHADE = xyz.znix.xftl.rendering.Colour(0f, 0f, 0f, 0.3f)
private val PREVIEW_OUTLINE = xyz.znix.xftl.rendering.Colour(0.8f, 0f, 0f, 0.5f)
private val PREVIEW_ICON = xyz.znix.xftl.rendering.Colour(1f, 1f, 1f, 0.5f)

/** The systems whose console is lit in the hangar (ConsoleGlow.level with the start's power and no crew skill). */
private val HANGAR_GLOW = setOf("shields", "engines", "pilot", "sensors")

/** The glow image placed and turned as Room.drawConsoleGlow does. */
private fun drawGlow(g: Graphics, img: xyz.znix.xftl.rendering.Image, glow: xyz.znix.xftl.systems.ConsoleGlow.Glow, x: Int, y: Int) {
    var gx = (x + glow.x).toFloat(); var gy = (y + glow.y).toFloat()
    val angle = glow.angle
    if (angle == 90f || angle == 270f) {
        val shift = (img.width - img.height) / 2f
        gx -= shift; gy += shift
    }
    val ix = gx.toInt(); val iy = gy.toInt()
    if (angle == 0f) { img.draw(ix, iy, 0.75f); return }
    g.pushTransform()
    g.rotate(ix + img.width / 2f, iy + img.height / 2f, angle)
    img.draw(ix, iy, 0.75f)
    g.popTransform()
}

/**
 * A ship that can be rendered in the hangar.
 *
 * This is kept separate from [xyz.znix.xftl.Ship], since what's desirable
 * in-game (room locations etc being immutable) isn't suitable for ship that
 * can be edited.
 *
 * Note this doesn't reference any blueprints or images, so it's safe to use
 * after changing mods or otherwise re-creating the blueprint manager.
 */
class EditableShip(
    val baseBlueprint: String // ShipBlueprint name
) {
    val rooms = ArrayList<EditableRoom>()

    /**
     * Hyperspace preview only: the rooms whose systems all start uninstalled, with those systems' types in blueprint
     * order. Multiverse draws them from a SHIP_SPARKS render callback while no game has started (its "system preview"
     * script); when the hangar has no ShipManager for the Lua ([Stages]), [draw] draws the same marks after the doors.
     */
    val uninstalled = LinkedHashMap<EditableRoom, List<String>>()
    val doors = ArrayList<EditableDoor>()

    val weapons = ArrayList<String>() // AbstractWeaponBlueprint names
    val drones = ArrayList<String>() // DroneBlueprint names

    var weaponSlots: Int = 4
    var droneSlots: Int = 2

    /**
     * Hyperspace: the render events of the hangar's ShipManager (xyz.znix.xftl.hs.ship.HsHangarShip.Stages) around the
     * stages of [draw], as ShipManager::OnRender raises them: SHIP_HULL (with SHIP_ENGINES inside), SHIP_FLOOR,
     * SHIP_BREACHES and, after the doors, SHIP_SPARKS. A negative pre result skips the stage's drawing.
     */
    interface Stages {
        fun hullPre(): Boolean
        fun hullPost()
        fun floorPre(): Int
        fun floorPost(i: Int)
        fun breaches()
        fun sparksPre(): Int
        fun sparksPost(i: Int)
        /** The room's Hyperspace room animations of [layer] (0 after its floor, 1 after its system image, 2 at the sparks). */
        fun roomAnims(room: Int, layer: Int)
    }

    /**
     * [visible] marks the rooms the player can see and [airless] those drawn at zero
     * oxygen.
     */
    fun draw(
        g: Graphics, state: SelectShipState, renderAll: Boolean,
        visible: (EditableRoom) -> Boolean = { true }, airless: (EditableRoom) -> Boolean = { false },
        stages: Stages? = null
    ) {
        val blueprint = state.blueprints.getShip(baseBlueprint)

        val hullImage = blueprint.hullImage.firstNotNullOf { state.getImgOrNull(it) }
        val floorImage = blueprint.floorImage?.let { state.getImg(it) }
        val hullOffset = blueprint.hullOffset
        val floorOffset = blueprint.floorOffset

        // Draw the weapons behind the hull images, so it covers up the edge of the texture.
        drawWeapons(g, state, blueprint)

        if (stages?.hullPre() != false) hullImage.draw(hullOffset.x, hullOffset.y)
        stages?.hullPost()
        if (!state.roomsVisible) return
        val floor = stages?.floorPre() ?: 0
        if (floor >= 0) {
            floorImage?.draw(floorOffset.x + hullOffset.x, floorOffset.y + hullOffset.y)

            // Draw the rooms
            for ((index, room) in rooms.withIndex()) {
                drawRoom(g, state, room, renderAll, visible(room), airless(room), index, stages)
            }
        }
        stages?.floorPost(floor)
        stages?.breaches()

        // Draw the doors, in their door system level's colour as in game.
        val doorImage = state.getImg("img/effects/door_sheet.png")
        // No doors system at the start is level 0, drawn as a broken door (Door.level and its filter in game; native
        // Rock B hangar frame, whose doors system is not installed).
        val doorLevel = rooms.firstNotNullOfOrNull { it.system?.takeIf { s -> s.type == "doors" } }
            ?.startingPower ?: 0
        if (renderAll) {
            for (door in doors) {
                door.draw(g, doorImage, doorLevel)
            }
            if (stages == null) for ((room, types) in uninstalled) if (visible(room)) drawPreview(g, state, room, types)
        }
        if (stages != null) {
            val sparks = stages.sparksPre()
            if (sparks >= 0) for (index in rooms.indices) stages.roomAnims(index, 2)
            stages.sparksPost(sparks)
        }
    }

    /** One room of [uninstalled]: the shade over the room (walls and doors too), its outline and up to four icons. */
    private fun drawPreview(g: Graphics, state: SelectShipState, room: EditableRoom, types: List<String>) {
        val x = room.pixelX; val y = room.pixelY; val w = room.pixelWidth; val h = room.pixelHeight
        g.colour = PREVIEW_SHADE
        g.fillRect(x.f, y.f, w.f, h.f)
        g.colour = PREVIEW_OUTLINE
        g.fillRect(x + 2f, y + 2f, w - 4f, 2f)
        g.fillRect(x + 2f, y + h - 4f, w - 4f, 2f)
        g.fillRect(x + 2f, y + 4f, 2f, h - 8f)
        g.fillRect(x + w - 4f, y + 4f, 2f, h - 8f)
        // The room's shape: 1 one tile, 2 wide, 3 tall, 4 both; at most 3 icons in a wide room, else its shape's count,
        // the first page of them (the preview pages through more on a timer), spaced 22 px around the centre.
        val size = when { w >= 70 && h >= 70 -> 4; w >= 70 -> 2; h >= 70 -> 3; else -> 1 }
        val max = if (size == 2) 3 else size
        val shown = types.take(max)
        val n = shown.size
        for ((i, type) in shown.withIndex()) {
            val k = i + 1
            var dx = 0f; var dy = 0f
            if (n == max) when {
                size == 2 && k == 2 -> dx = -22f
                size == 2 && k == 3 -> dx = 22f
                size == 3 && k == 2 -> dy = -22f
                size == 3 && k == 3 -> dy = 22f
                size == 4 -> { dx = if (k % 2 == 1) -11f else 11f; dy = if (k <= 2) -11f else 11f }
            } else if (n == max - 1) when {
                size == 2 -> dx = if (k == 1) -11f else 11f
                size == 3 -> dy = if (k == 1) -11f else 11f
                size == 4 && k == 2 -> dx = -22f
                size == 4 && k == 3 -> dx = 22f
            } else if (n == max - 2 && size == 4) dx = if (k == 1) -11f else 11f
            val icon = state.getImgOrNull("img/icons/s_${type}_overlay.png") ?: continue
            icon.draw(x + w / 2 - 16 + dx, y + h / 2 - 16 + dy, PREVIEW_ICON)
        }
    }

    private fun drawWeapons(g: Graphics, state: SelectShipState, shipBlueprint: ShipBlueprint) {
        for ((index, weapon) in weapons.withIndex()) {
            val weaponBp = state.blueprints.getOrNull(weapon) as? AbstractWeaponBlueprint ?: continue
            val hp = shipBlueprint.hardpoints.getOrNull(index) ?: continue

            val anim = state.animations.weaponAnimations[weaponBp.launcher] ?: continue
            val spriteSheet = state.getImg(anim.sheet.sheetPath)
            val launcher = anim.spriteAt(spriteSheet, anim.chargedFrame) ?: state.missingImage

            g.pushTransform()
            g.translate(-shipBlueprint.roomOffset.x.f * ROOM_SIZE, -shipBlueprint.roomOffset.y.f * ROOM_SIZE)
            Weapons.translateHardpoint(g, hp)
            g.translate(-anim.mountPoint.x.f, -anim.mountPoint.y.f)
            launcher.draw(0f, 0f)
            g.popTransform()
        }
    }

    private fun drawWalls(g: Graphics, room: EditableRoom) {
        val x = room.pixelX
        val y = room.pixelY
        g.colour = Constants.ROOM_BORDER_COLOUR
        g.fillRect(x.f, y.f, room.pixelWidth.f, 2f)
        g.fillRect(x.f, (y + room.pixelHeight - 2).f, room.pixelWidth.f, 2f)
        g.fillRect(x.f, y.f, 2f, room.pixelHeight.f)
        g.fillRect((x + room.pixelWidth - 2).f, y.f, 2f, room.pixelHeight.f)
    }

    private fun drawRoom(
        g: Graphics, state: SelectShipState, room: EditableRoom, drawSystems: Boolean,
        visible: Boolean, airless: Boolean, index: Int = -1, stages: Stages? = null
    ) {
        val x = room.pixelX
        val y = room.pixelY

        if (visible) {
            EditableRoom.drawFloor(g, x, y, room.w, room.h, airless, grid = false)
            if (airless)
                state.getImg("img/effects/low_o2_stripes_${room.w}x${room.h}.png").draw(x + 0f, y + 0f, 0.5f)
            stages?.roomAnims(index, 0)
            // the grid over the layer 0 animations, as in game (Room.renderFloorPart)
            EditableRoom.drawFloorGrid(g, x, y, room.w, room.h)
        } else {
            // Like an unseen room in game: dark, with only its walls and icon.
            g.colour = Constants.ROOM_BORDER_COLOUR
            g.fillRect(x.f, y.f, room.pixelWidth.f, room.pixelHeight.f)
            g.colour = Constants.FLOOR_COLOUR_NO_VISION
            g.fillRect(x + 2f, y + 2f, room.pixelWidth - 4f, room.pixelHeight - 4f)
        }

        // Draw the room image
        val system = room.system
        if (visible && system != null && (!drawSystems || system.startingPower>0)) {
            val img = system.interiorImage?.let { state.getImg(it) }
            // The hangar preview is the game's own ship render (ShipBuilder::OnRender calls ShipManager's), which
            // draws room images at 0.75 alpha, as Room.renderSystemStuff does in game.
            if (drawSystems) img?.draw(x, y, 0.75f) else img?.draw(x, y)
            // ShipSystem::OnRenderFloor's console light, as Room.drawConsoleGlow draws it in game: the boostable
            // systems with power at the start (weapons start with none, doors are level boostable) show level 1, the
            // hangar's crew having no skill.
            val path = system.interiorImage
            if (drawSystems && path != null && system.type in HANGAR_GLOW) {
                xyz.znix.xftl.systems.ConsoleGlow.of(state.datafile, path)?.let { glow ->
                    state.getImgOrNull("img/ship/interior/" + glow.name + "1.png")?.let { drawGlow(g, it, glow, x, y) }
                }
            }
            // The systems' own floor drawings, as their drawRoomFloor in game: the clone bay's tub on its slot and the
            // teleporter's pads, lit when it has power (as in the original's Mantis C hangar).
            // Without a blueprint slot the tub stands on slot 1 (slot 0 in a one-tile room), AbstractSystem's default.
            val tub = system.computerPoint ?: (if (room.w * room.h > 1) 1 else 0).let { ConstPoint(it % room.w, it / room.w) }
            if (drawSystems && system.type == "clonebay") tub.let { p ->
                val px = x + p.x * ROOM_SIZE; val py = y + p.y * ROOM_SIZE
                state.getImgOrNull("img/ship/interior/clone_bottom.png")?.draw(px, py)
                state.getImgOrNull("img/ship/interior/clone_top.png")?.draw(px, py)
            }
            // Lit is the teleporter's power as the hangar's ShipManager has it: the hangar's ship when one is built, else
            // the start's power of the blueprint. A reactor spent on the systems before it leaves the pads off (native
            // Rhyme A hangar frame: 7 bars, none left for the teleporter).
            if (drawSystems && system.type == "teleporter") {
                val lit = stages?.let { xyz.znix.xftl.hs.ship.HsHangarShip.current()?.teleporter?.let { it.powerSupplied > 0 } }
                    ?: state.hangarPresentation.poweredAtStart("teleporter")
                state.getImgOrNull("img/ship/interior/" + (if (lit) "teleporter_selected" else "teleporter_off") + ".png")?.let { pad ->
                    for (cx in 0 until room.w) for (cy in 0 until room.h)
                        pad.drawAlignedCentred(x + cx * ROOM_SIZE + ROOM_SIZE / 2, y + cy * ROOM_SIZE + ROOM_SIZE / 2)
                }
            }
            stages?.roomAnims(index, 1)
            // The walls go over the room image (Ship::OnRenderWalls after the floors, as Room.render does in game):
            // an image wider than its room (the Kestrel's engines) does not cover the wall.
            if (drawSystems) drawWalls(g, room)
        } else if (visible && stages != null) {
            // the room's animations go under its walls, as in game
            stages.roomAnims(index, 1)
            drawWalls(g, room)
        }

        // Draw the system icon.
        // Note that when using the editor, it draws the system icons instead.
        if (system != null && system.startingPower>0 && drawSystems) {
            val icon = state.getImg(system.getBP(state).roomIconPath)
            icon.draw(
                x + (room.pixelWidth - icon.width) / 2,
                y + (room.pixelHeight - icon.height) / 2,
                Constants.SYSTEM_NORMAL
            )
        }
    }

    fun saveToXML(elem: Element) {
        SaveUtil.addAttr(elem, "baseBlueprint", baseBlueprint)

        SaveUtil.addAttrInt(elem, "weaponSlots", weaponSlots)
        SaveUtil.addAttrInt(elem, "droneSlots", droneSlots)

        val roomsElem = Element("room")
        for (room in rooms) {
            roomsElem.addContent("${room.x},${room.y},${room.w},${room.h} ")
        }
        elem.addContent(roomsElem)

        val doorElem = Element("door")
        for (door in doors) {
            val orientation = when (door.isVertical) {
                true -> 'v'
                false -> 'h'
            }
            doorElem.addContent("${door.x},${door.y},$orientation ")
        }
        elem.addContent(doorElem)

        for ((roomId, room) in rooms.withIndex()) {
            val system = room.system ?: continue

            val systemElem = Element("system")
            SaveUtil.addAttrInt(systemElem, "roomId", roomId)
            system.saveToXML(systemElem)
            elem.addContent(systemElem)
        }

        for (weapon in weapons) {
            val weaponElem = Element("startingWeapon")
            SaveUtil.addAttr(weaponElem, "name", weapon)
            elem.addContent(weaponElem)
        }
        for (drone in drones) {
            val droneElem = Element("startingDrone")
            SaveUtil.addAttr(droneElem, "name", drone)
            elem.addContent(droneElem)
        }
    }

    companion object {
        fun fromBlueprint(blueprint: ShipBlueprint): EditableShip {
            val ship = EditableShip(blueprint.name)

            val rooms = blueprint.rooms.map { EditableRoom(it.pos.x, it.pos.y, it.size.x, it.size.y) }
            ship.rooms.addAll(rooms)

            val doors = blueprint.doors.map { EditableDoor(it.pos.x, it.pos.y, it.isVertical) }
            ship.doors.addAll(doors)

            for (system in blueprint.systems) {
                val room = ship.rooms[system.room.id]
                val type = system.systemName
                val computerPos = system.slotNumber?.let { idx ->
                    ConstPoint(
                        idx % room.w,
                        idx / room.w
                    )
                }

                // If this room already has a system, don't replace it with a non-default system.
                // This is specifically to handle the case of medbays/clonebays.
                if (room.system != null && !system.availableByDefault) {
                    continue
                }

                room.system = EditableSystem(
                    type, system.interiorImage,
                    computerPos, system.slotDirection,
                    if (system.availableByDefault) system.startingPower else 0
                )

                // If this is an artillery system, set its weapon.
                if (system.weapon != null) {
                    val weapon = system.weapon
                    room.system!!.artilleryWeapon = weapon
                }
            }

            ship.weapons += blueprint.initialWeapons
            ship.drones += blueprint.initialDrones

            blueprint.weaponSlots?.let { ship.weaponSlots = it }
            blueprint.droneSlots?.let { ship.droneSlots = it }

            return ship
        }

        @JvmStatic
        fun loadFromXML(elem: Element): EditableShip {
            val ship = EditableShip(SaveUtil.getAttr(elem, "baseBlueprint"))

            ship.weaponSlots = SaveUtil.getAttrInt(elem, "weaponSlots")
            ship.droneSlots = SaveUtil.getAttrInt(elem, "droneSlots")

            val roomsElem = elem.getChild("room")
            for (roomStr in roomsElem.textTrim.split(' ', '\t', '\n')) {
                val parts = roomStr.split(',')
                require(parts.size == 4)
                val x = parts[0].toInt()
                val y = parts[1].toInt()
                val w = parts[2].toInt()
                val h = parts[3].toInt()
                ship.rooms += EditableRoom(x, y, w, h)
            }

            val doorElem = elem.getChild("door")
            for (doorStr in doorElem.textTrim.split(' ', '\t', '\n')) {
                val parts = doorStr.split(',')
                require(parts.size == 3)
                val x = parts[0].toInt()
                val y = parts[1].toInt()
                val isVertical = when (parts[2]) {
                    "v" -> true
                    "h" -> false
                    else -> error("Invalid door orientation: '${parts[2]}'")
                }
                ship.doors.add(EditableDoor(x, y, isVertical))
            }

            for (systemElem in elem.getChildren("system")) {
                val roomId = SaveUtil.getAttrInt(systemElem, "roomId")
                ship.rooms[roomId].system = EditableSystem.loadFromXML(systemElem)
            }

            for (weaponElem in elem.getChildren("startingWeapon")) {
                val name = SaveUtil.getAttr(weaponElem, "name")
                ship.weapons.add(name)
            }
            for (droneElem in elem.getChildren("startingDrone")) {
                val name = SaveUtil.getAttr(droneElem, "name")
                ship.drones.add(name)
            }

            return ship
        }
    }
}

class EditableRoom(
    // Position
    var x: Int,
    var y: Int,

    // Width/height
    var w: Int,
    var h: Int
) {
    var system: EditableSystem? = null

    val pixelX: Int get() = x * ROOM_SIZE
    val pixelY: Int get() = y * ROOM_SIZE

    val pixelWidth: Int get() = w * ROOM_SIZE
    val pixelHeight: Int get() = h * ROOM_SIZE

    val pixelRight get() = pixelX + pixelWidth
    val pixelBottom get() = pixelY + pixelHeight

    fun containsPixel(px: Int, py: Int): Boolean {
        return px in pixelX..pixelRight && py in pixelY..pixelBottom
    }

    fun findSuitableInteriorImages(editor: ShipEditor): List<String> {
        val system = system?.getBP(editor.state) ?: return emptyList()
        val images = editor.state.roomImageMeta

        val suitable = ArrayList<String>()

        outer@ for (image in images.roomImages) {
            if (!image.matchesSystem(system))
                continue

            if (image.size.x != w || image.size.y != h)
                continue

            // Make sure there's space in the image for all the doors
            for (door in editor.ship.doors) {
                if (!door.isRoomNeighbour(this)) {
                    continue
                }

                val doorX = door.x - x
                val doorY = door.y - y
                if (image.doorways.none { it.pos.x == doorX && it.pos.y == doorY && it.isVertical == door.isVertical }) {
                    continue@outer
                }
            }

            suitable += image.path
        }

        return suitable
    }

    fun pickBestInteriorImage(editor: ShipEditor): String? {
        val suitable = findSuitableInteriorImages(editor)

        // No suitable images?
        if (suitable.isEmpty())
            return null

        // Pick one of the suitable images
        return suitable.random(ftl.browser.BrowserRandom)
    }

    companion object {
        /** The room's floor; [grid]: with its grid ([drawFloorGrid]). */
        fun drawFloor(g: Graphics, x: Int, y: Int, width: Int, height: Int, airless: Boolean = false, grid: Boolean = true) {
            val pixelWidth = width * ROOM_SIZE
            val pixelHeight = height * ROOM_SIZE

            g.colour = Constants.ROOM_BORDER_COLOUR
            g.fillRect(
                x.f,
                y.f,
                pixelWidth.f,
                pixelHeight.f
            )

            val wallThickness = 2
            g.colour = if (airless) Constants.FLOOR_COLOUR_NO_OXYGEN else Constants.FLOOR_COLOUR
            g.fillRect(
                x + wallThickness.f,
                y + wallThickness.f,
                pixelWidth - 2f * wallThickness,
                pixelHeight - 2f * wallThickness
            )
            if (grid) drawFloorGrid(g, x, y, width, height)
        }

        fun drawFloorGrid(g: Graphics, x: Int, y: Int, width: Int, height: Int) {
            val pixelWidth = width * ROOM_SIZE
            val pixelHeight = height * ROOM_SIZE
            val wallThickness = 2
            g.colour = Constants.FLOOR_GRID_COLOUR
            for (i in 1 until width) {
                val lineX = x + i * ROOM_SIZE - 1
                g.drawLine(
                    lineX.f,
                    y + wallThickness.f,
                    lineX.f,
                    y + pixelHeight - wallThickness - 1f
                )
            }

            for (i in 1 until height) {
                val lineY = y + ROOM_SIZE * i - 1
                g.drawLine(
                    x + wallThickness.f,
                    lineY.f,
                    (x + pixelWidth - 1) - wallThickness - 1f,
                    lineY.f
                )
            }
        }
    }
}

class EditableDoor(
    var x: Int,
    var y: Int,
    var isVertical: Boolean
) {
    /**
     * The offset from the grid position to the centre of the door image, in the X axis.
     */
    val centreOffsetX: Int get() = if (isVertical) 0 else ROOM_SIZE / 2

    /**
     * The offset from the grid position to the centre of the door image, in the Y axis.
     */
    val centreOffsetY: Int get() = if (isVertical) ROOM_SIZE / 2 else 0

    fun draw(g: Graphics, doorsImage: Image, level: Int = 1) {
        draw(
            g, doorsImage,
            x * ROOM_SIZE + centreOffsetX,
            y * ROOM_SIZE + centreOffsetY,
            isVertical, null, level
        )
    }

    fun findNeighbourRoom(ship: EditableShip, exclude: EditableRoom?): EditableRoom? {
        return findNeighbourRoom(ship, x, y, isVertical, exclude)
    }

    fun isRoomNeighbour(room: EditableRoom): Boolean {
        return Companion.isRoomNeighbour(x, y, isVertical, room)
    }

    companion object {
        fun draw(
            g: Graphics, doorsImage: Image, centreX: Int, centreY: Int, isVertical: Boolean, highlight: Image?,
            level: Int = 1
        ) {
            // Broken and level 1 doors use the same sprite, but broken doors
            // have a colour filter applied to them.
            val sheetY = ROOM_SIZE * (level - 1).coerceAtLeast(0)

            // This is used to animate the door opening and closing, selecting the
            // correct frame for its motion.
            val sheetX = 0

            g.pushTransform()

            // Door::OnRender (1.6.14 0x471870): the sprite's corner at the centre less (17, 17); a horizontal door
            // 35 px further right, then turned 90 degrees, so it covers the wall's cell as an upright one does (turned
            // round its centre it would land 1 px left).
            g.translate((centreX - ROOM_SIZE / 2).f, (centreY - ROOM_SIZE / 2).f)

            if (!isVertical) {
                g.translate(ROOM_SIZE.f, 0f)
                g.rotate(0f, 0f, 90f)
            }

            highlight?.draw(0, 0)

            doorsImage.drawSection(
                0, 0, ROOM_SIZE, ROOM_SIZE,
                sheetX, sheetY, colour = if (level == 0) Constants.DOOR_BROKEN_FILTER else null
            )

            g.popTransform()
        }

        fun findNeighbourRoom(
            ship: EditableShip,
            cellX: Int, cellY: Int,
            vertical: Boolean,
            exclude: EditableRoom?
        ): EditableRoom? {
            for (room in ship.rooms) {
                if (room == exclude)
                    continue

                if (isRoomNeighbour(cellX, cellY, vertical, room))
                    return room
            }

            return null
        }

        fun isRoomNeighbour(cellX: Int, cellY: Int, vertical: Boolean, room: EditableRoom): Boolean {
            // Filter out rooms that we aren't in.
            if (cellX !in room.x..room.x + room.w)
                return false
            if (cellY !in room.y..room.y + room.h)
                return false

            // Check we're on a suitable edge.
            if (vertical) {
                if (cellY == room.y + room.h)
                    return false
                if (cellX == room.x || cellX == room.x + room.w)
                    return true
            } else {
                if (cellX == room.x + room.w)
                    return false
                if (cellY == room.y || cellY == room.y + room.h)
                    return true
            }

            return false
        }
    }
}

data class EditableSystem(
    val type: String, // SystemBlueprint name
    var interiorImage: String? = null,
    var computerPoint: ConstPoint? = null,
    var computerDirection: Direction? = null,

    /**
     * The level this system starts at, or 0 for systems that aren't installed by default.
     */
    var startingPower: Int = 0,

    var artilleryWeapon: String? = null // AbstractWeaponBlueprint name
) {
    fun getBP(state: SelectShipState): SystemBlueprint = state.blueprints[type] as SystemBlueprint

    fun saveToXML(elem: Element) {
        SaveUtil.addAttr(elem, "type", type)
        SaveUtil.addAttrInt(elem, "startingPower", startingPower)
        interiorImage?.let { img -> SaveUtil.addAttr(elem, "interiorImage", img) }
        artilleryWeapon?.let { name -> SaveUtil.addAttr(elem, "artilleryWeapon", name) }
        computerPoint?.let { pos ->
            SaveUtil.addAttrInt(elem, "computerX", pos.x)
            SaveUtil.addAttrInt(elem, "computerY", pos.y)
        }
        computerDirection?.let { dir -> SaveUtil.addAttr(elem, "computerDir", dir.toString()) }
    }

    companion object {
        fun loadFromXML(elem: Element): EditableSystem {
            val type = SaveUtil.getAttr(elem, "type")
            val startingPower = SaveUtil.getAttrInt(elem, "startingPower")
            val interiorImage = elem.getAttributeValue("interiorImage")
            val artilleryWeapon = elem.getAttributeValue("artilleryWeapon")

            val computerPoint = if (elem.getAttribute("computerX") == null) null else ConstPoint(
                SaveUtil.getAttrInt(elem, "computerX"),
                SaveUtil.getAttrInt(elem, "computerY")
            )
            val computerDirection = elem.getAttributeValue("computerDir")?.let { Direction.valueOf(it) }

            return EditableSystem(type, interiorImage, computerPoint, computerDirection, startingPower, artilleryWeapon)
        }
    }
}

/**
 * An instance of [EditableSystem] that's been frozen in a ship,
 * with a fixed system index, and anything else that's only known
 * when the ship layout will no longer change.
 */
class FinalisedEditableSystem(
    private val editableSystem: EditableSystem,
    override val systemIndex: Int,
    game: InGameState,
    room: Room
) : ISystemConfiguration {
    private val system = game.blueprintManager[editableSystem.type] as SystemBlueprint

    override val systemName: String get() = system.type

    override val aiMaxPower: Int? get() = null
    override val weapon: String? get() = editableSystem.artilleryWeapon
    override val interiorImage: String? get() = editableSystem.interiorImage

    override val slotNumber: Int? = editableSystem.computerPoint?.let { room.pointToSlot(it) }
    override val slotDirection: Direction? get() = editableSystem.computerDirection

    override val startingPower: Int get() = editableSystem.startingPower
    override val availableByDefault: Boolean get() = editableSystem.startingPower != 0
}
