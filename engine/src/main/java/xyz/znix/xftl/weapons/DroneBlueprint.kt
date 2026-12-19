package xyz.znix.xftl.weapons

import org.jdom2.Element
import xyz.znix.xftl.Animations
import xyz.znix.xftl.Blueprint
import xyz.znix.xftl.Constants
import xyz.znix.xftl.drones.*
import xyz.znix.xftl.f
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Image

class DroneBlueprint(xml: Element) : Blueprint(xml) {
    val type: DroneType = DroneType.valueOf(xml.getChildTextTrim("type"))
    // Numbers are read as ProcessDroneBlueprint reads them (atoi; NativeNumbers), so `<cooldown>0.05</cooldown>` is 0.
    private val xmlCost: Int? = xml.nativeInt("cost")
    override val cost: Int? get() = hsCost ?: xmlCost
    val power: Int = xml.nativeInt("power") ?: 0
    val speed: Int? = xml.nativeInt("speed")
    val droneImage: String? = xml.getChildTextTrim("droneImage")
    val iconImage: String? = xml.getChildTextTrim("iconImage")

    // For defence drones (which includes anti-drones)
    val cooldown: Int? = xml.nativeInt("cooldown") // In milliseconds
    val defenceTarget: String? = xml.getChildTextTrim("target") // Either DRONES or LASERS

    // For external drones, a 0-10 chance that this drone will dodge projectiles that hit it.
    // Nothing in vanilla uses it, but it's easy to implement.
    val dodge: Int? = xml.nativeInt("dodge")

    val weaponBlueprintName: String? = xml.getChildTextTrim("weaponBlueprint")

    /** DroneBlueprint::typeName: the `<type>` text. */
    val typeName: String = xml.getChildTextTrim("type") ?: ""

    /**
     * DroneBlueprint::level: always the constructor's 1 (1.6.9 0x72bf30). ProcessDroneBlueprint (1.6.9 0x5de790) reads
     * `<level>` only to set targetType 4 for a 2; it never stores it.
     */
    val level: Int = 1

    private val xmlTargets: List<String> = xml.getChildren("target").map { it.textTrim }

    /**
     * ProcessDroneBlueprint (1.6.9 0x5de790) on the children in file order, from the constructor's 1: `<level>` 2 gives 4,
     * `<target>` LASERS 4, MISSILES 1, DRONES 3 (any other text keeps it), so the last of them wins.
     */
    private val nativeTargetType: Int = xml.children.fold(1) { t, child ->
        when (child.name) {
            "level" -> if (NativeNumbers.atoi(child.text) == 2) 4 else t
            "target" -> when (child.text) { "LASERS" -> 4; "MISSILES" -> 1; "DRONES" -> 3; else -> t }
            else -> t
        }
    }

    /**
     * DroneBlueprint::targetType: [nativeTargetType] (as in Hyperspace 1.6.9 with MV, `<level>` too).
     * Hyperspace's ProcessDroneBlueprint hook (CustomDrones.cpp) then goes through every `<target>`: ASTEROIDS 2,
     * SOLID 5, ALL 6.
     */
    val targetType: Int
        get() {
            var t = nativeTargetType
            if (xyz.znix.xftl.hs.HS.active) for (text in xmlTargets) when (text) {
                "ASTEROIDS" -> t = 2
                "SOLID" -> t = 5
                "ALL" -> t = 6
            }
            return t
        }
    var weaponBlueprint: AbstractWeaponBlueprint? = null
        private set

    // The size of the icon, as it should appear in the UI. This is for roughly
    // positioning them, and obviously different drones are different sizes.
    // These are mostly guessed, I couldn't find anywhere to measure them and
    // looking for this in the original's UI code seems a bit excessive.
    val iconSize: ConstPoint = when (type) {
        // TODO find some logic behind this - is it the laser arm
        //  in defence drones that make them taller?
        // DEFENSE_1 drones use 46 pixels of Y in the event option UI, while COMBAT_1 uses 38.
        DroneType.DEFENSE -> ConstPoint(29, 37)
        DroneType.COMBAT -> ConstPoint(29, 29)

        // TODO fill in all the drones properly
        else -> ConstPoint(25, 25)
    }

    fun drawIconUI(game: InGameState, pos: IPoint) {
        drawIconUI(game.animations, pos, game::getImg)
    }

    // This version is used by the ship editor, since it doesn't have an InGameState instance.
    /**
     * DroneBlueprint::RenderIcon (0x006047a0), centred on [pos]. Indoor drones
     * show the first walk-down frame with the green layer; the others show the
     * charged hull, defence drones with their gun_on art, and defence drones and
     * COMBAT_BEAM_2 sit 4px lower.
     */
    fun drawIconUI(animations: Animations, pos: IPoint, getImg: (String) -> Image) {
        val indoor = when (type) {
            DroneType.REPAIR -> "repair"
            DroneType.BATTLE, DroneType.BOARDER -> if (name == "BOARDER_ION") "boarder_ion" else "battle"
            else -> null
        }
        if (indoor != null && xyz.znix.xftl.hs.weapons.HsDrones.hasCustomDefinition(name)) {
            drawHsCustomIcon(animations, pos, getImg)
            return
        }
        if (indoor != null) {
            val anim = animations.animations["${indoor}_walk_down"] ?: return
            val path = anim.sheet.sheetPath
            val base = anim.sheet.getSprite(getImg(path), anim.x, anim.y)
            val x = pos.x - base.width / 2
            val y = pos.y - base.height / 2
            base.draw(x.f, y.f)
            val layer = anim.sheet.getSprite(getImg(path.replace("_base.png", "_layer1.png")), anim.x, anim.y)
            layer.draw(x.f, y.f, ICON_LAYER_COLOUR)
            return
        }

        // Special-case the hacking drone, though obviously it's probably
        // not great if the player is seeing this outside a debug menu.
        val base = when {
            name == "DRONE_HACKING" -> getImg("img/ship/drones/drone_hack_base.png")
            droneImage != null -> getImg("img/ship/drones/${droneImage}_charged.png")
            else -> getImg(Constants.MISSING_FILE_PATH)
        }

        val imgX = pos.x - base.width / 2
        val imgY = pos.y - base.height / 2 + if (type == DroneType.DEFENSE || name == "COMBAT_BEAM_2") 4 else 0
        base.draw(imgX.f, imgY.f)

        // Defence drones (anti-drones included) add only the unlit gun.
        if (type == DroneType.DEFENSE) {
            getImg("img/ship/drones/${droneImage}_gun_on.png").draw(imgX.f, imgY.f)
        }
    }

    /**
     * Hyperspace's DroneBlueprint::RenderIcon hook (CustomDrones.cpp 182-219): a repair, anti-personnel or boarding
     * drone with a hyperspace.xml `<drones><drone>` definition shows its crewBlueprint race (that race's
     * `<animSheet>` if it has one): frame 0 of `<race>_walk_down` drawn from people/<race>_base.png and
     * _layer1.png, the layer tinted (128,255,141), its top left at floor(-w/2)+1, floor(-h/2)+1 from [pos].
     */
    private fun drawHsCustomIcon(animations: Animations, pos: IPoint, getImg: (String) -> Image) {
        var race = xyz.znix.xftl.hs.weapons.HsDrones.customDrones()[name]?.crewBlueprint ?: ""
        xyz.znix.xftl.hs.crew.CustomCrewManager.definitionOrNull(race)?.animSheet?.get(1)?.ifEmpty { null }?.let { race = it }
        // An unknown animation draws nothing (Animation::OnRender cannot set up its primitives).
        val anim = animations.animations["${race}_walk_down"] ?: return
        val x = pos.x + kotlin.math.floor(-anim.sheet.frameWidth / 2.0).toInt() + 1
        val y = pos.y + kotlin.math.floor(-anim.sheet.frameHeight / 2.0).toInt() + 1
        anim.sheet.getSprite(getImg("img/people/${race}_base.png"), anim.x, anim.y).draw(x.f, y.f)
        anim.sheet.getSprite(getImg("img/people/${race}_layer1.png"), anim.x, anim.y).draw(x.f, y.f, HS_ICON_LAYER_COLOUR)
    }

    fun makeInstance(): AbstractDrone {
        return when (type) {
            DroneType.REPAIR -> RepairDrone(this)
            DroneType.BOARDER -> BoardingDrone(this)
            DroneType.COMBAT -> CombatDrone(this)
            DroneType.DEFENSE -> DefenceDrone(this)
            DroneType.SHIP_REPAIR -> HullRepairDrone(this)
            DroneType.BATTLE -> AntiPersonnelDrone(this)
            DroneType.SHIELD -> ShieldDrone(this)
            DroneType.HACKING -> error("Hacking drones are launched by the hacking system, not drone control")
        }
    }

    override fun finishSetup(content: InGameState.GameContent) {
        super.finishSetup(content)

        if (weaponBlueprintName != null) {
            weaponBlueprint = content.blueprintManager.getOrNull(weaponBlueprintName) as? AbstractWeaponBlueprint
        }
    }

    companion object {
        /** RenderIcon's tint for the indoor drones' colour layer (the global at 0x0091a590). */
        private val ICON_LAYER_COLOUR = Colour(100, 255, 100)

        /** Hyperspace's custom drone icon layer tint, GL_Color(128/255, 1, 141/255) (CustomDrones.cpp 212). */
        private val HS_ICON_LAYER_COLOUR = Colour(128, 255, 141)
    }

    enum class DroneType(val needsHostileShip: Boolean) {
        COMBAT(true),
        SHIP_REPAIR(false),
        DEFENSE(false),
        REPAIR(false),
        BATTLE(false),
        BOARDER(true),
        HACKING(true),
        SHIELD(false),
    }

}
