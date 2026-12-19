package xyz.znix.xftl.crew

import xyz.znix.xftl.*
import xyz.znix.xftl.game.EnergySource
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.systems.MainSystem

class CrewZoltan(blueprint: CrewBlueprint, animations: Animations, room: Room, mode: SlotType) :
    LivingCrew(blueprint, animations, room, mode) {

    override val baseMaxHealth: Float get() = 70f

    // EnergyAlien's animation: the death is explosion_energy_death, its own 64 px sheet (CustomDeath), which
    // AbstractCrew.draw centres on the crew member without the race's layers.
    override val customDeath: Boolean get() = true

    /** EnergyAlien::bTriggerExplosion (+0x759): the death blast is armed and the crew loop has not taken it yet. */
    private var blastArmed = false

    override fun onStartedDying() {
        super.onStartedDying()

        // EnergyAlien::OnLoop (0x483d10) arms the death blast when the death animation starts, and its GetRoomDamage
        // (vtable +0xd8, 0x478c20) gives it once: one point of personnel damage (15 HP) owned by the Zoltan's ship
        // (iShipId), without friendly fire. ShipManager::UpdateCrewMembers (0x4aa670) hands it to DamageArea at the
        // Zoltan's position right after its loop ([takeDeathBlast]), so DamageCrew (0x49cf80) hits every crew member in
        // the room that belongs to the other ship (by ownership, whatever mind control has done to either side), with
        // its stun roll, and the area's fire and breach rolls follow. Hyperspace's crew pass takes it after the whole
        // crew loop (HsCrewRoomDamage.pass, [hsTakeRoomDamage]).
        blastArmed = true
    }

    override fun update(dt: Float) {
        super.update(dt)
        if (!xyz.znix.xftl.hs.HS.active) takeDeathBlast()
    }

    /**
     * ShipManager::UpdateCrewMembers (0x4aa670) right after the Zoltan's loop, without Hyperspace: an armed death blast
     * goes through DamageArea at its position, forced ([Ship.crewDamageArea]: a jumping ship dodges it).
     */
    fun takeDeathBlast() {
        if (!room.ship.crew.contains(this)) return
        val blast = hsTakeRoomDamage() ?: return
        room.ship.crewDamageArea(getPixelPositionCentre(), blast)
    }

    override val hsOverridesRoomDamage: Boolean get() = true

    override fun hsTakeRoomDamage(): xyz.znix.xftl.weapons.Damage? {
        if (!blastArmed) return null
        blastArmed = false
        // EnergyAlien::OnLoop clears it again in a crew member that is alive
        return if (health > 0f) null else deathBlast()
    }

    private fun deathBlast(): xyz.znix.xftl.weapons.Damage = xyz.znix.xftl.weapons.Damage().also {
        it.pureCrewDamage = 15
        // An event's boarders have no owner ship; they are ship 1 (DamageCrew compares iShipId with ownerId)
        it.ownerShip = ownerShip
        it.hsOwnerId = xyz.znix.xftl.hs.crew.HsCrew.shipId(this)
        it.friendlyFire = false
        it.hsFriendlyFire = false
    }
}

object ZoltanEnergySource : EnergySource {
    override val serialisationId: String get() = "zoltan"
    override val isPerSystem: Boolean get() = true
    override val isIonProof: Boolean get() = true

    override fun adjustShipPower(ship: Ship, power: MutableMap<EnergySource, Int>) {
        // No effect on whole-ship power
    }

    override fun getSystemPower(system: MainSystem): Int = roomPower(system.room!!)

    /** The bonus power of [room]'s crew for a system there (also a subsystem's, for Hyperspace's SET_BONUS_POWER). */
    fun roomPower(room: xyz.znix.xftl.layout.Room): Int {
        // Note: mind-controlled zoltan provide power to their owner ship,
        // not to whoever currently controls them. Hence check ownerShip
        // rather than the current mode.
        // Hyperspace's ShipManager::OnLoop (CustomCrew.cpp) counts every crew list member of the ship in the room, crew
        // drones too (the Multiverse Manager Drone's bonusPower 1 powers the room it stands in).
        return room.crew.sumOf {
            val owner = when (it) {
                is LivingCrew -> it.ownerShip
                is xyz.znix.xftl.drones.AbstractIndoorsDrone.Pawn -> it.drone.ownerShipOrNull
                else -> null
            }
            if (owner == room.ship) it.bonusSystemPower else 0
        }
    }

    override fun drawSystemPowerBar(g: Graphics, system: AbstractSystem, x: Int, y: Int, width: Int, height: Int) {
        // Always show the zoltan bar, regardless of ion/hacking/etc
        drawReactorPowerBar(g, x, y, width, height)
    }

    override fun drawReactorPowerBar(g: Graphics, x: Int, y: Int, width: Int, height: Int) {
        g.colour = Constants.SYS_ENERGY_ZOLTAN
        g.fillRect(x, y, width, height)
    }
}
