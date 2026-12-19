package xyz.znix.xftl.ai

import xyz.znix.xftl.Ship
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.drones.AbstractIndoorsDrone
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.crew.HsCrew
import xyz.znix.xftl.hs.lua.LuaAdaptersWP5Systems
import xyz.znix.xftl.layout.PathFinder
import xyz.znix.xftl.layout.Room

class IntruderCrewAI(private val ship: Ship) {
    private val aiCrew = ArrayList<AbstractCrew>()
    private var hasWorkingDoors: Boolean = false

    fun update() {
        // The boarders on a ship are driven by that ship's CrewAI::OnLoop (0x629d80), which only runs while the ship
        // is hostile (see [AIUtils.crewAiRuns]).
        if (!AIUtils.crewAiRuns(ship))
            return

        // Update the list of AI-controllable crew
        aiCrew.clear()
        for (crew in ship.crew) {
            // CrewAI::OnLoop (0x629d80) lists every intruder aboard that is Functional (vtable +0x54) and
            // GetIntruder (+0x38), with no IsDrone test: a boarding drone's body (BOARDER and BOARDER_ION alike) is
            // one of them while deployed and powered (CrewDrone::Functional 0x775af0, GetIntruder 0x775b50), so this
            // AI picks its rooms as any boarder's; the drone has no room pick of its own.
            if (crew is AbstractIndoorsDrone.Pawn && !crew.drone.isPowered)
                continue

            if (crew.mode != AbstractCrew.SlotType.INTRUDER)
                continue

            if (crew.skippedByCrewAI)
                continue

            aiCrew += crew
        }

        if (aiCrew.isEmpty()) {
            return
        }

        // PrioritizeIntruderRoom (0x626570) reads ShipManager::GetSystemPower(8),
        // the doors' effective power, so any powered level of doors (not just
        // blast doors) stops crew from fighting in place; a manned or
        // auto-manned doors system counts one level higher.
        val doors = ship.doorsSystem
        hasWorkingDoors = doors?.let { it.effectivePower > 0 } ?: false

        // CrewAI 0x628690: the first boarder (whose room has a door) picks a room for itself (0x628490), and every
        // boarder after it in the list is ordered to that same room, whatever it would choose itself, until one of
        // them can't be moved there (the room is full). That one then picks for itself and leads the rest. A failure
        // on the leader itself ends the pass.
        var leader = 0
        while (leader < aiCrew.size) {
            if (!hasDoor(aiCrew[leader].room)) {
                leader++
                continue
            }

            val target = pickRoom(aiCrew[leader])
            var next = leader
            var failedAt = -1
            while (next < aiCrew.size) {
                val crew = aiCrew[next]
                if (currentTarget(crew) != target && !xyz.znix.xftl.hs.crew.HsCustomTeleport.aiMove(crew, target)) {
                    failedAt = next
                    break
                }
                next++
            }

            if (failedAt == -1 || failedAt == leader)
                return
            leader = failedAt
        }
    }

    /** The room this boarder is working on: where it's walking to, or where it stands. */
    private fun currentTarget(crew: AbstractCrew): Room {
        return crew.pathingTarget?.room ?: crew.room
    }

    private fun hasDoor(room: Room): Boolean = ship.doors.any { it.left == room || it.right == room }

    /**
     * CrewAI 0x628490: of the rooms with a door, a free boarder slot and a path from the boarder, the ones ranked lowest
     * by PrioritizeIntruderRoom - but only when that beats the room the boarder is already working on - one of them at
     * random (list[random32() % size]: one draw for any size, the low bits); otherwise the current room.
     */
    private fun pickRoom(crew: AbstractCrew): Room {
        val current = currentTarget(crew)
        val currentPriority = roomPriority(crew, current)
        val reachable = PathFinder.reachableRooms(crew.room)

        val best = ArrayList<Room>()
        var bestPriority = currentPriority
        for (room in ship.rooms) {
            if (!room.anySlotsFree(AbstractCrew.SlotType.INTRUDER, crew))
                continue
            if (!hasDoor(room))
                continue
            // CrewMember::CheckRoomPath (0x47ab70): ShipGraph::FindPath from the boarder to a free slot of the room
            // has a distance, which it has only through doors between rooms (an airlock leads nowhere).
            if (room !in reachable)
                continue

            val priority = roomPriority(crew, room)
            if (priority < bestPriority) {
                best.clear()
                best += room
                bestPriority = priority
            } else if (priority == bestPriority && priority != currentPriority) {
                best += room
            }
        }

        if (best.isEmpty())
            return current
        return ftl.browser.BrowserRandom.pick(best)
    }

    /**
     * Hyperspace's ShipManager::CountCrewShipId(room, shipId) (1.6.9 0x491100): the crew aboard in that room of that
     * side (iShipId) that are not dead (bDead: the engine drops them from the ship) and not drones.
     */
    private fun countCrewShipId(room: Room, shipId: Int): Int =
        ship.crew.count { it is LivingCrew && it.room === room && HsCrew.shipId(it) == shipId }

    private fun roomPriority(crew: AbstractCrew, room: Room): Int {
        // Hyperspace's PrioritizeIntruderRoom hook (CustomCrew.cpp): a boarder that cannot sabotage, unless it is an
        // ion drone, ranks every room without a living crew member of the other side last.
        if (HS.active && !crew.canSabotage && !HsCrew.ex(crew).isIonDrone &&
            countCrewShipId(room, if (HsCrew.shipId(crew) == 0) 1 else 0) == 0
        ) return 1000

        // CrewAI::PrioritizeIntruderRoom (0x626570): lower is more important. The third argument, BoardingGoal::target
        // (CrewMember +0x198), is 1 for every crew member (the constructor's), so a room without a working system ranks
        // lower; BoardingGoal::damageType (+0x19c, [AbstractCrew.ionBoardingGoal]) is 1 for the ion intruder only.

        // A room's system counts as working when it is not completely destroyed; for the ion intruder there must be a
        // system (else 1000) and it must not be ShipSystem::Ioned(4) already.
        val system = room.system
        var systemWorks = system != null && !system.broken
        if (crew.ionBoardingGoal) {
            if (system == null) return 1000
            if (systemWorks) systemWorks = !LuaAdaptersWP5Systems.ioned(system, 4)
        }

        val hasEnemies = room.crew.any { it.mode == AbstractCrew.SlotType.CREW }
        // CrewMember::BlockRoom: the ion intruder's last pulsed room
        val blocked = crew.blockRoom === room

        // -10: fight enemies in our own room while the doors are powered, unless it is the room we block.
        if (crew.canFight && room == crew.room && hasWorkingDoors && hasEnemies && !blocked) {
            return -10
        }

        val hasFireDanger = crew.fireDamageMult > 0f && room.fires.any { it != null }
        val hasAirDanger = crew.suffocationMultiplier > 0f && room.oxygen < 0.1f

        var priority = 0

        if (hasFireDanger)
            priority += 100
        if (hasAirDanger)
            priority += 70

        // +5 unless the room's slot count (ShipGraph::GetNumSlots) equals the size of the whole intruder list (CrewAI
        // +0x18), not the boarders in the room: a room that holds exactly the boarding party is preferred.
        if (aiCrew.size != room.width * room.height) {
            priority += 5
        }

        // Prefer adjacent rooms
        if (crew.room != room && !crew.room.connectedTo(room)) {
            priority += 10
        }

        // +100 for the room we block
        if (blocked) {
            priority += 100
        }

        // Strongly prefer rooms with a system we can attack
        if (!systemWorks) {
            priority += 20
        }

        return priority
    }
}
