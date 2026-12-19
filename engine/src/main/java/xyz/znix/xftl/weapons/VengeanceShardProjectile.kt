package xyz.znix.xftl.weapons

import org.jdom2.Element
import xyz.znix.xftl.Ship
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.math.ConstFPoint
import xyz.znix.xftl.math.FPoint
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.savegame.RefLoader
import xyz.znix.xftl.savegame.SaveUtil

/**
 * The counterattack shard fired by Crystal Vengeance (CRYSTAL_SHARDS).
 *
 * ShipManager::CheckCrystalAugment (1.6.14 0x4a5df0) builds a native Missile (constructor 0x451900, speed 35) at
 * the hit, aimed at a room of the ship being fought, initialises it from the CRYSTAL_1 weapon blueprint
 * (Projectile::Initialize 0x45a430: its hit, shield and miss sounds picked there, so its shield and hull hits draw
 * nothing), marks its damage as a crystal shard (+0x65) and gives it owner -1: a neutral projectile, like asteroids,
 * which every defence drone may shoot down, friendly ones too. Hyperspace's crystalShardFix (ShipManager::
 * CheckCrystalAugment hook, CustomCrystalShard.cpp) gives it the hit ship's id instead, so that ship's own defence
 * drones leave it alone.
 */
class VengeanceShardProjectile(target: Room) : MissileBody(blueprintFor(target), target) {
    private val neutral: Boolean
        get() = !(xyz.znix.xftl.hs.HS.active && xyz.znix.xftl.hs.HS.cfg().crystalShardFix)

    override val antiDroneExemption: Ship?
        get() = if (neutral) null else ship.sys.getEnemyOf(ship)

    init {
        // CheckCrystalAugment after Initialize: damage.crystalShard = true (Hyperspace's ForceRenderLayer reads it:
        // layer 1), ownerId = -1. A body owned by neither space draws over the ship in both (OnRenderProjectiles 0x41a8b0).
        hsCrystalShard = true
        hsExt?.damage?.hsCrystalShard = true
        if (neutral) {
            hsOwnerId = -1
            hsNeutral = true
        }
        drawUnderShip = false
    }

    /**
     * The flight CheckCrystalAugment gives the Missile: from [from] (the hit) on [heading] degrees out of the hit
     * ship's space, then at its target room's centre in the other one.
     */
    fun launch(from: IPoint, heading: Float) {
        val radians = Math.toRadians(heading.toDouble())
        val x = if (from is FPoint) from.xf else from.x.toFloat()
        val y = if (from is FPoint) from.yf else from.y.toFloat()
        setInitialPath(ConstFPoint(x, y), ConstFPoint(x + kotlin.math.cos(radians).toFloat() * 5000f, y + kotlin.math.sin(radians).toFloat() * 5000f))
        hsSetHeading(heading)
        // Native keeps the destination target separately from the outgoing heading.
        if (xyz.znix.xftl.hs.HS.active) targetPos = calculateTargetPosition()
    }

    override fun hitHull() {
        val previousHull = ship.health
        super.hitHull()
        ship.sys.browserAchievements.crystalShardHit(ship, previousHull)
    }

    override fun hsHullHit(space: Ship, hullBefore: Int) {
        space.sys.browserAchievements.crystalShardHit(space, hullBefore)
    }

    // We need a custom serialisation type, since our fake blueprint isn't
    // in the blueprint manager and thus can't otherwise be deserialised.
    override val serialisationType: String get() = SERIALISATION_TYPE

    companion object {
        const val SERIALISATION_TYPE = "vengeance_shard"

        private val TYPE: AbstractWeaponBlueprint

        init {
            fun addElem(elem: Element, name: String, value: String) {
                val content = Element(name)
                content.text = value
                elem.addContent(content)
            }

            // A copy of CRYSTAL_1's stats, for when the data lacks it.
            // Chances are on the blueprint's 0-10 scale.
            val elem = Element("weaponBlueprint")
            elem.setAttribute("name", "!!INTERNAL Crystal Vengeance Shard")
            addElem(elem, "explosion", "explosion_crystal_2")
            addElem(elem, "weaponArt", "<<CRYSTAL SHARD - NONE>>")
            addElem(elem, "image", "crystal_shard")
            addElem(elem, "damage", "1")
            addElem(elem, "breachChance", "1")
            addElem(elem, "stunChance", "2")
            addElem(elem, "sp", "5")

            TYPE = MissileBlueprint(elem)
        }

        private fun blueprintFor(target: Room): AbstractWeaponBlueprint {
            val blueprint = target.ship.sys.blueprintManager.getOrNull("CRYSTAL_1")
            return blueprint as? AbstractWeaponBlueprint ?: TYPE
        }

        fun loadFromXML(elem: Element, refs: RefLoader, callback: ProjectileLoadCallback) {
            SaveUtil.getRoomRef(elem, "target", refs) { target ->
                val projectile = VengeanceShardProjectile(target)
                projectile.loadPropertiesFromXML(elem, refs)
                callback(projectile)
            }
        }
    }
}
