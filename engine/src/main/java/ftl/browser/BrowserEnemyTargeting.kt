package ftl.browser

import xyz.znix.xftl.AbstractSystem
import xyz.znix.xftl.Ship
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.ai.AIUtils
import xyz.znix.xftl.systems.Artillery
import xyz.znix.xftl.systems.MainSystem
import xyz.znix.xftl.systems.Piloting
import xyz.znix.xftl.systems.SubSystem
import kotlin.random.Random

/**
 * The enemy's choice of what to aim at: the CombatAI system pick (0x62b200) and the room draw around it in the weapon
 * pre-aim (0x62c000). System ids are the native ones (0 shields, 1 engines, 2 oxygen, 3 weapons, 4 drones, 5 medbay,
 * 6 piloting, 7 sensors, 8 doors, 9 teleporter, 10 cloaking, 11 artillery, 12 battery, 13 clonebay, 14 mind control,
 * 15 hacking).
 */
object BrowserEnemyTargeting {
    /** CombatAI's priority vector (+0x20): shields, engines, weapons, oxygen, drones. */
    private val PRIORITY = intArrayOf(0, 1, 3, 2, 4)

    /** The player-facing system for a native system id, or null if the ship doesn't have it. */
    @JvmStatic
    fun system(ship: Ship, id: Int): AbstractSystem? = when (id) {
        0 -> ship.shields
        1 -> ship.engines
        2 -> ship.oxygen
        3 -> ship.weapons
        4 -> ship.drones
        5 -> ship.medbay
        6 -> ship.piloting
        7 -> ship.sensors
        8 -> ship.doorsSystem
        9 -> ship.teleporter
        10 -> ship.cloaking
        11 -> lastArtillery(ship)
        12 -> ship.backupBattery
        13 -> ship.clonebay
        14 -> ship.mindControl
        15 -> ship.hacking
        else -> null
    }

    /**
     * ShipSystem::GetEffectivePower (0x63b750): the power level plus the bonus power (Zoltan, battery; all of it is
     * [MainSystem.powerSupplied]) plus the manned bonus. The bonus (+0x1ad) is only ever set for the sensors and the
     * doors system (ctor 0x642370, CheckDlcEnabled 0x63d530), and [SubSystem.effectivePower] already adds it, so the
     * main systems have none.
     */
    private fun effectivePower(system: AbstractSystem?): Int = when (system) {
        is SubSystem -> system.effectivePower
        is MainSystem -> system.powerSupplied
        else -> 0
    }

    /**
     * ShipSystem vtable slot 11 (Functioning, 0x63a960): the piloting system (id 6) also needs somebody manning it,
     * everything else only needs its effective power to be positive (Powered, 0x756980).
     */
    private fun functioning(system: AbstractSystem?): Boolean {
        if (system is Piloting && !AIUtils.isManned(system))
            return false
        return effectivePower(system) > 0
    }

    /**
     * The shields override Powered (0x630850): they work from two bars (one whole layer).
     */
    private fun shieldsFunctioning(system: AbstractSystem?): Boolean =
        system != null && shieldBarsFunction(effectivePower(system))

    /** Shields::Powered (0x630850): the shields count as working from two bars (one whole layer). */
    internal fun shieldBarsFunction(bars: Int): Boolean = bars >= 2

    /**
     * The Hard-mode candidate list (the `Hard` half of 0x62b200): every system the target has whose state makes it
     * worth shooting. [own] is the shooting ship, [target] the one being shot.
     */
    @JvmStatic
    fun hardCandidates(own: Ship, target: Ship): List<Int> {
        val list = ArrayList<Int>()
        for (id in 0..15) {
            val system = system(target, id) ?: continue
            val wanted = when (id) {
                0 -> shieldsFunctioning(system)
                4 -> functioning(system)
                // GetDodgeFactor (0x49fe90) is 0 whenever the ship lacks engines (slot table +4 is -1) or piloting
                // (+0x18 is -1: no path past the piloting checks), so 'dodge > 25' needs both systems; Ship.evasion
                // dereferences both, hence the explicit test.
                1, 6 -> target.piloting != null && target.engines != null && target.evasion > 25
                // ShipManager::GetOxygenPercentage (0x49f420) rounds the oxygen percentage (0x007458d0) instead of truncating it.
                2 -> Math.floor((target.averageOxygen * 100f + 0.5f).toDouble()).toInt() <= 49
                3 -> functioning(system)
                8 -> target.intruders.isNotEmpty() || target.rooms.any { room -> room.fires.any { it != null } }
                9 -> own.intruders.isNotEmpty()
                10 -> !(system as MainSystem).isPowerLocked
                // the candidate test reads artillerySystems[0], the first artillery added (AddSystem pushes each one),
                // while the room aimed at is SystemRoom(11): the last one added
                11 -> firstArtillery(target)!!.browserWeapon.timeCharged < 4f
                12 -> target.backupBattery?.timeRemaining != null
                // CloneSystem::GetTimeToClone (0x644e20) is the clone progress: it only runs while somebody is
                // being cloned with power, and resets to zero otherwise.
                13 -> (target.clonebay?.cloneProgress ?: 0f) > 0f
                14 -> target.mindControl?.active == true
                15 -> target.hacking?.droneLaunched == true
                else -> false
            }
            if (wanted)
                list.add(id)
        }
        return list
    }

    /**
     * The CombatAI system pick (0x62b200): the system to aim a shot at, or null for a random room.
     *
     * Easy and Normal aim at a system 20% / 33% of the time, taken from the fixed priority list. Hard builds a
     * candidate list and uses it a quarter of the time, otherwise a random system or a random room. Every pick is
     * `random32() % n`: one draw also for a list of one, the low bits for a power of two.
     */
    @JvmStatic
    fun chooseSystem(own: Ship, target: Ship?, difficulty: Difficulty, rand: Random = BrowserRandom): AbstractSystem? {
        if (difficulty != Difficulty.HARD) {
            val threshold = if (difficulty == Difficulty.EASY) 20 else 33
            if (random32(rand) % 100 < threshold && target != null) {
                return system(target, PRIORITY[random32(rand) % PRIORITY.size])
            }
            return null
        }

        // The target is always set when we're shooting.
        if (target == null)
            return null

        val candidates = hardCandidates(own, target)
        val roll = random32(rand) % 100
        if (candidates.isEmpty() || roll >= 25) {
            if (roll < 50) {
                val systems = vSystemList(target)
                return if (systems.isEmpty()) null else systemOfId(target, systems, systems[random32(rand) % systems.size])
            }
            return null
        }
        return system(target, candidates[random32(rand) % candidates.size])
    }

    /**
     * One aim point of the weapon pre-aim (0x62c000): the room of the chosen system, or a random room. The original
     * draws the room (random32() % rooms) after the system pick every time; Hyperspace's CombatAI::UpdateWeapons rewrite
     * (CustomWeapons.cpp) only when no system was chosen (GetRandomRoomCenter 0x49dce0).
     */
    @JvmStatic
    fun pickRoom(own: Ship, target: Ship, rand: Random = BrowserRandom): Room {
        val system = chooseSystem(own, target, own.sys.difficulty, rand)
        val room = system?.room
        if (room != null && xyz.znix.xftl.hs.HS.active)
            return room
        val randomRoom = target.rooms[random32(rand) % target.rooms.size]
        return room ?: randomRoom
    }

    /**
     * ShipManager::GetSystemList (0x49e1d0): a copy of vSystemList, the order the system pick's random choice on Hard indexes.
     * CreateSystems (0x4a96f0) adds the blueprint's starting systems in the order of its `<systemList>`; a system added
     * later (AddSystem 0x4a8370: a store, an event) goes to the end. The rooms' order is another one on every player ship.
     */
    @JvmStatic
    fun vSystemList(ship: Ship): List<AbstractSystem> = xyz.znix.xftl.hs.lua.HsShipLuaState.systemList(ship)

    /**
     * The system pick gives the picked system's id (ShipSystem::GetId), and the room aimed at is SystemRoom(id): GetSystem's
     * system of that id (for the artillery the one added last), not necessarily the entry picked.
     */
    private fun systemOfId(target: Ship, list: List<AbstractSystem>, picked: AbstractSystem): AbstractSystem {
        val id = xyz.znix.xftl.ai.nativeSystemId(picked)
        if (id == 11) return list.lastOrNull { it is Artillery } ?: picked
        return system(target, id) ?: picked
    }

    /**
     * ShipManager::GetSystem / SystemRoom / GetSystemRoom (0x49e7c0, 0x49e8e0, 0x49e760) for the artillery (id 11):
     * systemKey[11], which AddSystem (0x4a8370) sets to every artillery it adds, so the one added last.
     */
    @JvmStatic
    fun lastArtillery(ship: Ship): Artillery? =
        vSystemList(ship).lastOrNull { s -> s is Artillery && ship.systems.any { it === s } } as Artillery? ?: ship.artillery.lastOrNull()

    /** ShipManager::artillerySystems[0]: AddSystem (0x4a8370) pushes every artillery it adds, so the first one added. */
    @JvmStatic
    fun firstArtillery(ship: Ship): Artillery? =
        vSystemList(ship).firstOrNull { s -> s is Artillery && ship.systems.any { it === s } } as Artillery? ?: ship.artillery.firstOrNull()

    /**
     * A system named in an event (ShipSystem::NameToSystemId, then GetSystem / GetSystemRoom by that id): systemKey's
     * entry, for a type the ship has more than once (the artillery) the one added last.
     */
    @JvmStatic
    fun systemNamed(ship: Ship, name: String): AbstractSystem? {
        val matches = ship.systems.filter { it.codename == name }
        if (matches.size <= 1) return matches.firstOrNull()
        return vSystemList(ship).lastOrNull { s -> matches.any { it === s } } ?: matches.last()
    }

    /** random32() (1.6.14 0x6569f0): the 31-bit value every pick here takes `% n` of. */
    private fun random32(rand: Random): Int = rand.nextBits(31)
}
