// Ported from FTL-Hyperspace (GPL-3.0-or-later) 1b05a07 src/game/Ship/CustomCrew.cpp (ShipManager::UpdateCrewmembers
// pass, blockDamageArea, shipFriendlyFire, the GetRoomDamage hooks, ShipManager::DamageArea hooks of priority -1000, 200
// and 9999), src/game/Gameplay/CustomDamage.cpp (ShipManager::DamageArea: DAMAGE_AREA, DAMAGE_AREA_HIT),
// src/game/Ship/CustomShips.cpp (ShipManager::DamageArea: the room's hull resist).
// FTL-Hyperspace is GPL-3.0-or-later; this engine is AGPL-3.0-or-later.
package xyz.znix.xftl.hs.crew

import xyz.znix.xftl.Ship
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.weapons.HsDamage
import xyz.znix.xftl.hs.weapons.HsWeaponsLua
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.math.ConstFPoint
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.weapons.Damage

/**
 * A crew member's room damage with Hyperspace. Its ShipManager::UpdateCrewmembers hook runs the original crew loop with
 * [blockDamageArea] set (the GetRoomDamage hooks then answer the default Damage and every DamageArea is refused), and
 * after it asks each crew member of the ship's list for its room damage itself ([pass]): the ion intruder's pulse, the
 * EnergyAlien's death blast, a race's death explosion. Those, and an activated power's damage, go through
 * ShipManager::DamageArea and its hooks ([damageArea]), so scripts get DAMAGE_AREA and DAMAGE_AREA_HIT for them and can
 * change the Damage. Without Hyperspace the 1.6.14 crew loop (0x4aa670) deals each crew member's room damage right after
 * its own loop, in its update (BoardingDrone, CrewZoltan).
 */
object HsCrewRoomDamage {
    /** CustomCrew.cpp `blockDamageArea`: set while the original crew loop runs ([crewLoop]). */
    @JvmField var blockDamageArea = false

    /**
     * CustomCrew.cpp `shipFriendlyFire`: false when the next DamageArea is a death explosion or a power without
     * shipFriendlyFire. DAMAGE_AREA hands it to scripts and takes theirs back; the priority 200 hook ([ownShipCrewOnly])
     * sets it back to true.
     */
    @JvmField var shipFriendlyFire = true

    /** The original crew loop as Hyperspace's UpdateCrewmembers hook runs it: [blockDamageArea] set around it. */
    inline fun crewLoop(block: () -> Unit) {
        val old = blockDamageArea
        blockDamageArea = true
        try {
            block()
        } finally {
            blockDamageArea = old
        }
    }

    /**
     * The UpdateCrewmembers hook after the original loop: every crew member of [ship]'s list (its crew and the boarders
     * aboard, the dying ones too), by index so that crew spawned during the pass are reached as well, gives its room
     * damage ([roomDamage]), which goes through [damageArea] at its position, forced, with the current lockdown its race's
     * death effect lockdown; then a crew member of a race gives its room auras ([HsCrewEffects.roomAuras], at its room's
     * time dilation) and each activated power's damage ([powerDamageArea]).
     */
    @JvmStatic
    fun pass(ship: Ship, dt: Float) {
        var i = 0
        while (i < ship.crew.size) {
            val crew = ship.crew[i++]
            val dmg = roomDamage(crew)
            val race = CustomCrewManager.isRace(crew.hsSpecies)
            if (dmg != null) {
                val lockdown = if (race) HsCrew.ex(crew).deathEffectChange.customLockdown else null
                damageArea(ship, ConstFPoint(crew.hsCentreX, crew.hsCentreY), dmg, true, lockdown)
            }
            if (!race) continue
            HsCrewEffects.roomAuras(crew, dt * xyz.znix.xftl.hs.systems.HsTemporal.crewFactor(crew, ship))
            for (p in ArrayList(HsCrew.ex(crew).crewPowers)) powerDamageArea(ship, p)
        }
    }

    /**
     * CrewMember::GetRoomDamage as the pass asks for it: the IonDrone (1.6.14 0x4398a0) and EnergyAlien (0x478c20)
     * overrides take a ready pulse or an armed blast ([AbstractCrew.hsTakeRoomDamage]); every other crew member goes to
     * Hyperspace's CrewMember hook, which takes a race's armed death explosion ([HsCrew.explosion]). Null is the default
     * Damage, whose ownerId -1 the pass does not hand to DamageArea.
     */
    @JvmStatic
    fun roomDamage(crew: AbstractCrew): Damage? {
        if (crew.hsOverridesRoomDamage) return crew.hsTakeRoomDamage()
        if (!CustomCrewManager.isRace(crew.hsSpecies)) return null
        return HsCrew.explosion(crew, HsCrew.ex(crew))
    }

    /**
     * CrewMember::OnLoop (CustomCrew.cpp hook, after the original): a crew member of a race arms its death explosion
     * while it plays its death animation, and an alive one has it cleared.
     */
    @JvmStatic
    fun armExplosion(crew: AbstractCrew) {
        if (!CustomCrewManager.isRace(crew.hsSpecies)) return
        val e = HsCrew.ex(crew)
        if (crew.currentAction == AbstractCrew.Action.DYING) {
            if (!e.exploded && !e.triggerExplosion) e.triggerExplosion = true
        } else if (crew.health > 0f) {
            e.triggerExplosion = false
            e.exploded = false
        }
    }

    /**
     * The pass's activated power damage: a power activated this loop hits the ship it was used on (this ship, else the
     * other one) at its effect position through [damageArea] (ActivatedPower::GetPowerDamage: owner the power's owner,
     * selfId the user's, so DamageCrew spares the user), with shipFriendlyFire and the current lockdown the power's; then
     * powerActivated is cleared.
     */
    private fun powerDamageArea(ship: Ship, p: ActivatedPower) {
        if (!p.powerActivated) return
        val actual = if (p.powerShip == HsCrew.shipIdOf(ship)) ship else HsCrew.shipById(p.crew, p.powerShip)
        if (actual != null) {
            val hd = p.powerDamage()
            val dmg = HsCrew.toDamage(hd, HsCrew.shipById(p.crew, hd.ownerId))
            shipFriendlyFire = p.def.shipFriendlyFire
            damageArea(actual, ConstFPoint(p.effectWorldPosX, p.effectWorldPosY), dmg, true, p.def.customLockdown)
        }
        p.powerActivated = false
    }

    /** Ship::GetSelectedRoomId(x, y, true): the room whose rectangle, walls included, holds the point. */
    @JvmStatic
    fun roomAt(ship: Ship, location: IPoint): Room? = ship.rooms.firstOrNull { it.containsPixelInclusive(location.x, location.y) }

    /**
     * ShipManager::DamageArea(location, dmg, forceHit) for everything but a projectile's hit (Hyperspace's crew pass, a
     * transformation's death explosion, a script), through Hyperspace's hooks in their order:
     * - CustomCrew.cpp (priority -1000): refused (false) while [blockDamageArea] is set;
     * - CustomDamage.cpp: DAMAGE_AREA(ship, the current projectile, location, damage, forceHit ? HIT : NONE,
     *   [shipFriendlyFire]) ([HsWeaponsLua.damageAreaEvent]); a pre-empt answers its Evasion (HIT true, MISS false, NONE
     *   the ship's dodge), MISS shows "miss" unless the ship is jumping and counts the Damage's iDamage in damageCloaked
     *   on a cloaked ship ([Ship.damageAreaMissed]);
     * - CustomShips.cpp: the room's hull resist roll, on a copy;
     * - CustomCrew.cpp (priority 200): [ownShipCrewOnly];
     * - CustomCrew.cpp's rewrite (priority 9999): no room, nothing; a dodge when jumping or not forced (counted in
     *   damageCloaked as a MISS is); then [Ship.damage] with [lockdown] as CustomLockdownDefinition::currentLockdown;
     * - after a hit, CustomDamage.cpp's weapon effects (none without a current weapon), DAMAGE_AREA_HIT with the
     *   shipFriendlyFire DAMAGE_AREA left (a pre-empt makes it a miss), and CustomShips.cpp's RESIST at the room's centre.
     * [dmg] is the Damage the callbacks see and change.
     */
    @JvmStatic
    @JvmOverloads
    fun damageArea(ship: Ship, location: IPoint, dmg: Damage, forceHit: Boolean,
                   lockdown: LockdownDefinition? = null): Boolean {
        if (blockDamageArea) return false
        val proj = HsDamage.currentProjectile
        val jumping = ship.browserJumping
        var force = forceHit
        if (HS.luaActive) {
            val event = HsWeaponsLua.damageAreaEvent(ship, proj, location, dmg, forceHit)
            val evasion = event and 3
            if (event and HsWeaponsLua.PREEMPTED != 0) return when (evasion) {
                1 -> true
                2 -> false
                else -> ship.pickMissed(0, false)
            }
            if (evasion == 2) {
                if (!jumping) ship.showDamageTextAt(location, "text_miss", Colour.white)
                ship.damageAreaMissed(dmg.hullDamage)
                return false
            }
            force = evasion == 1
        }
        val friendlyFire = shipFriendlyFire
        val room = roomAt(ship, location)
        var d = dmg
        var resist = false
        if (room != null && dmg.hullDamage > 0) {
            val copy = dmg.copy()
            resist = xyz.znix.xftl.weapons.BeamDamageRules.hsHullResist(room, copy)
            if (resist) d = copy
        }
        val crewOnly = ownShipCrewOnly(ship, room, d)
        if (crewOnly == false) return false
        if (crewOnly == null) {
            if (room == null) return false
            if ((jumping || !force) && ship.pickMissed(0, false)) {
                if (!jumping) ship.showDamageTextAt(location, "text_miss", Colour.white)
                ship.damageAreaMissed(d.hullDamage)
                return false
            }
            val oldLockdown = xyz.znix.xftl.hs.ship.HsLockdowns.current
            xyz.znix.xftl.hs.ship.HsLockdowns.current = lockdown
            try {
                ship.damage(room, d, location)
            } finally {
                xyz.znix.xftl.hs.ship.HsLockdowns.current = oldLockdown
            }
        }
        HsDamage.areaHit(ship, room, location, HsDamage.current?.sourceShipId ?: -1)
        val hit = !(HS.luaActive && HsWeaponsLua.damageAreaHit(ship, proj, location, d, friendlyFire))
        if (resist && hit && room != null) ship.showDamageTextAt(room.pixelCentre, "text_resist", Colour.white)
        return hit
    }

    /**
     * CustomCrew.cpp's ShipManager::DamageArea hook of priority 200 (after DAMAGE_AREA and the hull resist): with
     * [shipFriendlyFire] off it sets it back on, and damage that [ship] itself owns (Damage::ownerId its id) reaches only
     * the crew standing in the room, each through DamageCrew with the whole Damage ((max(0, iDamage) + iPersDamage) x 15
     * health; in the original an intruder loses 45 to damage 1 + persDamage 2), none while the ship jumps: no system,
     * hull, fire or breach, and no dodge. True when it did that, false for a point outside every room, null to go on to
     * the rewrite.
     */
    @JvmStatic
    fun ownShipCrewOnly(ship: Ship, room: Room?, dmg: Damage): Boolean? {
        if (shipFriendlyFire) return null
        shipFriendlyFire = true
        if (dmg.hsOwnerId != HsCrew.shipIdOf(ship)) return null
        if (room == null) return false
        if (!ship.browserJumping) {
            val hit = dmg.copy()
            val crewDamage = hit.effectiveCrewDamage.toFloat()
            hit.hullDamage = 0; hit.ionDamage = 0; hit.pureSysDamage = 0; hit.noSysDamage = true; hit.noCrewDamage = true
            hit.fireChance = 0; hit.breachChance = 0; hit.emptyRoomBonus = 0
            ship.crewWeaponDamage(room, crewDamage, hit)
        }
        return true
    }
}
