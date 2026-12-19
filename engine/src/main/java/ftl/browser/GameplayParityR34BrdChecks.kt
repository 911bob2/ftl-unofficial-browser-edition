package ftl.browser

import xyz.znix.xftl.Ship
import xyz.znix.xftl.ai.FriendlyCrewAI
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.crew.CrewBlueprint
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.crew.LivingCrewInfo
import xyz.znix.xftl.drones.BoardingDrone
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.hangar.EditableShip
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.crew.CustomCrewManager
import xyz.znix.xftl.hs.crew.DroneAI
import xyz.znix.xftl.hs.crew.HsCrew
import xyz.znix.xftl.hs.crew.HsDroneAI
import xyz.znix.xftl.hs.lua.HsLua
import xyz.znix.xftl.hs.lua.LuaAdaptersWP5Systems
import xyz.znix.xftl.layout.Door
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.Drones
import xyz.znix.xftl.weapons.DroneBlueprint

/**
 * Enemy boarding on the combat stream:
 *
 * A. The AI's send room (sendRoom). ShipAI's teleport command (1.6.14 0x6257d0; Hyperspace's GetTeleportCommand hook)
 *    is a send only while TeleportSystem::CanSend (0x6483d0) holds, which needs crew on the pads (iPreparedCrew), an
 *    unlocked powered teleporter and no super shield without Zoltan Shield Bypass, and the target is not cloaked; then
 *    CompleteShip::InitiateTeleport (0x409ae0) picks the room, random32() % RoomCount.
 *    Checked on the Engi cruiser A (16 rooms): a pirate's opening send with nobody
 *    on its pads draws nothing; the pick draws once for rooms[random32() % 16] from a seed whose low and top bits differ;
 *    a locked teleporter makes no pick; with a crew member on the pads the opening send draws once and sends it.
 * B. A boarding drone's rooms (boardingDrone). CrewAI::OnLoop (0x629d80) lists every Functional intruder aboard
 *    (CrewDrone::Functional 0x775af0: deployed and powered; GetIntruder 0x775b50), drone bodies included, and its
 *    intruder pass (0x628690) moves them with ChoosePriorityRoom (0x628490): list[random32() % size] of the rooms ranked
 *    best. Neither BoarderDrone nor IonDrone picks a room itself.
 *    Checked: an enemy's BOARDER landed on the Kestrel and set in an empty room without a
 *    system beside system rooms: unpowered, the Kestrel's crew AI leaves it and draws nothing; powered, it draws once and
 *    sends it to best[random32() % size] of the adjacent system rooms.
 * C. The boarding party's room (partySize). PrioritizeIntruderRoom (0x626570) adds 5 unless the room's slot count
 *    (ShipGraph::GetNumSlots) equals the size of the whole intruder list (CrewAI +0x18).
 *    Checked: two boarders in an empty room of a player ship beside a working two-cell system room
 *    and a working system room of another size go, both, to best[random32() % size] of the two-cell ones, one draw.
 * D. A room out of reach (roomPath). ChoosePriorityRoom takes only rooms CrewMember::CheckRoomPath (0x47ab70) finds a
 *    path to (ShipGraph::FindPath has no distance when no chain of doors between rooms leads there).
 *    Checked on the Kestrel with an airlock room's
 *    inner doors left out of the layout: a boarder in an airless room beside working system rooms, that room the only
 *    one with air, goes to best[random32() % size] of the reachable rooms, one draw. With Hyperspace, Lua
 *    CrewMember:CheckRoomPath gives the original's answer there (FindSlot 0x47a950: Ship::FullRoom 0x48f350 for the
 *    boarder's side, an id out of range full; then the path): false for the cut-off room, true for a reachable room with
 *    a free slot and false once its boarder slots are filled, false for -1 and the room count.
 * E. The ion intruder's last pulsed room (blockRoom). PrioritizeIntruderRoom adds 100 for the room CrewMember::BlockRoom
 *    names (IonDrone::BlockRoom 0x439890: lastRoom, which IonDrone::GetRoomDamage 0x4398a0 sets at each pulse) and gives
 *    no -10 there. Checked: an enemy's BOARDER_ION set in a working system room that no other room
 *    beats stays there while lastRoom is -1, and with lastRoom that room goes to best[random32() % size], one draw. With
 *    Hyperspace, Lua CrewMember:BlockRoom (the virtual: Hyperspace's CrewDrone::_HS_BlockRoom returns lastRoom for its
 *    ion drones) gives -1, then that room's id; a crew member's is -1.
 * F. The ion intruder's ranking (ionGoal). The IonDrone constructor (0x43f2f0) sets BoardingGoal::damageType to 1, and
 *    PrioritizeIntruderRoom then ranks a room without a system 1000 and a system that is ShipSystem::Ioned(4) as not
 *    working. Checked: the ion intruder in a room without a system,
 *    every system beside it ioned, goes to best[random32() % size] of the working system rooms further away.
 * G. Boarders that cannot sabotage (noSabotage, Hyperspace). Hyperspace's PrioritizeIntruderRoom hook (CustomCrew.cpp)
 *    ranks a room 1000 for a boarder that cannot sabotage (not an ion drone) while no living crew member of the other side
 *    (ShipManager::CountCrewShipId, 1.6.9 0x491100) stands in it. Checked: such a boarder goes to best[random32() % size]
 *    of the rooms with the ship's crew.
 * H. Drone bodies aboard the other ship (droneAi, Hyperspace). Hyperspace's CrewAI::UpdateDrones hook (CustomDrones.cpp)
 *    runs a race's droneAI only for drones that are not intruders.
 *    Checked: an enemy's BOARDER_ION on the Engi cruiser A, its race given droneAI returnToDroneRoom, is not sent to the
 *    drone room by it.
 * I. A crew member's room damage as scripts see it (roomDamage). CrewMember::GetRoomDamage is virtual and returns a Damage
 *    by value: CrewMember's (0x7555a0) the default (ownerId and selfId -1, bFriendlyFire set, the rest 0); IonDrone's
 *    (0x4398a0) takes a ready pulse (IonDroneAnimation::FireShot 0x43a4c0), sets lastRoom and gives 3 ion and a 6 s stun.
 *    Hyperspace's ShipManager::UpdateCrewmembers hook runs the original crew loop with blockDamageArea set (its hooks then
 *    answer the default) and takes every crew member's room damage in a pass right after it, so a script gets the
 *    default and never the pulse.
 *    Checked: the enemy's
 *    BOARDER_ION set in a working system room with its pulse armed; with Hyperspace, Lua GetRoomDamage of it and of a
 *    crew member is the default Damage, keeps a script's writes, a second call is the default again, and the pulse is
 *    left; the crew loop takes it (lastRoom its room, 3 ion units on the system), right after the intruder's update and
 *    with Hyperspace in the pass after the loop; afterwards GetRoomDamage is the default, and given 1 ion
 *    ShipManager:DamageArea at the intruder adds a unit.
 */
internal object GameplayParityR34BrdChecks {
    private const val MASK = (1L shl 48) - 1

    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val stream = BrowserRandom.nativeStream
        // one seed for every run: the fixture's draws are the same each time
        BrowserRandom.restore("3434")
        NativeRandom.restore("3434")
        BrowserRandom.nativeStream = false
        val results = ArrayList<String>()
        val failures = ArrayList<String>()
        fun case(name: String, block: () -> String) {
            try {
                results += block()
            } catch (e: Throwable) {
                failures += "$name: " + (e.message ?: e::class.simpleName)
            }
        }
        try {
            case("send room") { sendRoom(main, container) }
            case("boarding drone") { boardingDrone(main, container) }
            case("party size") { partySize(main, container) }
            case("room path") { roomPath(main, container) }
            case("block room") { blockRoom(main, container) }
            case("room damage") { roomDamage(main, container) }
            case("ion goal") { ionGoal(main, container) }
            case("no sabotage") { noSabotage(main, container) }
            case("drone ai") { droneAi(main, container) }
        } finally {
            BrowserRandom.nativeStream = stream
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "boarding ok: " + results.joinToString("; ")
    }

    /** How many BrowserRandom draws lead from the state [from] to [to] (both from [BrowserRandom.snapshot]). */
    private fun draws(from: String, to: String, limit: Int = 100_000): Int {
        var s = from.toLong() and MASK
        val end = to.toLong() and MASK
        var n = 0
        while (s != end) {
            s = (s * 0x5DEECE66DL + 11) and MASK
            check(++n <= limit) { "more than $limit draws apart" }
        }
        return n
    }

    private fun drawsOf(block: () -> Unit): Int {
        val before = BrowserRandom.snapshot()
        block()
        return draws(before, BrowserRandom.snapshot())
    }

    /** The combat stream's LCG from a [BrowserRandom.restore] value: [next] is random32() (nextBits(31)). */
    private class Lcg(seed: Long) {
        var s = seed and MASK
        fun next(): Int { s = (s * 0x5DEECE66DL + 11) and MASK; return (s ushr 17).toInt() }
        /** Kotlin's nextBits([bits]) of the state the last [next] left: the top bits. */
        fun top(bits: Int): Int = (s ushr (48 - bits)).toInt()
    }

    private fun firstDraw(seed: Long): Int = Lcg(seed).next()

    /** A seed (1, 2, ...) whose first draw picks differently as random32() % [n] and as Kotlin's top bits (n a power of two). */
    private fun lowTopSeed(n: Int): Long {
        val bits = if (n > 1 && n and (n - 1) == 0) Integer.numberOfTrailingZeros(n) else 0
        for (seed in 1L..500_000L) {
            val l = Lcg(seed)
            val r = l.next()
            if (bits == 0 || r % n != l.top(bits)) return seed
        }
        error("no seed for $n in 500000")
    }

    private fun sendRoom(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, "PLAYER_SHIP_CIRCLE")
        val player = state.player
        val n = player.rooms.size
        check(n > 1 && n and (n - 1) == 0) { "the Engi cruiser has $n rooms, not a power of two" }
        // a pirate with a powered teleporter, nobody on its pads and crew enough to send (a budget above zero)
        val pirate = state.eventManager.getShip("PIRATE")
        var found = -1
        for (seed in 0 until 400) {
            state.debugSpawnShip(pirate, Difficulty.NORMAL, 5, 3400 + seed)
            val e = state.enemy!!
            val tp = e.teleporter ?: continue
            if (tp.powerSelected > 0 && !tp.isPowerLocked && e.boardingStrategy != FriendlyCrewAI.BoardingStrategy.NONE &&
                e.crewAI.initialCrewCount >= 2 && tp.room!!.crew.none { it.mode == AbstractCrew.SlotType.CREW }
            ) {
                found = 3400 + seed
                break
            }
        }
        check(found >= 0) { "no pirate with a powered teleporter and empty pads in 400 seeds" }
        val empty = state.enemy!!
        val emptyDraws = drawsOf { empty.crewAI.update() }
        check(emptyDraws == 0) {
            "a pirate's opening send with nobody on its pads drew $emptyDraws times; ShipAI's command needs TeleportSystem::CanSend " +
                "(0x6483d0: crew on the pads), so the original picks no room"
        }

        // the same pirate again, a crew member on its pads
        state.debugSpawnShip(pirate, Difficulty.NORMAL, 5, found)
        val enemy = state.enemy!!
        val teleporter = enemy.teleporter!!
        val pads = teleporter.room!!
        val human = state.blueprintManager["human"] as CrewBlueprint
        val boarder = enemy.addCrewMemberInRoom(LivingCrewInfo.generateRandom(human, state), pads, false)
        val slot = enemy.findSpaceForCrew(pads, AbstractCrew.SlotType.CREW)
        check(slot.room === pads) { "no free pad on the teleporter" }
        boarder.jumpTo(slot)
        boarder.nextTargetPos = null
        pads.updateCrewInRoom(); enemy.updateCrewReservedSlots()
        check(teleporter.isSendAvailable) { "the teleporter cannot send with a crew member on its pads" }

        val seed = lowTopSeed(n)
        BrowserRandom.restore(seed.toString())
        var room: Room? = null
        val pickDraws = drawsOf { room = enemy.crewAI.sendRoom(teleporter, player) }
        val want = player.rooms[firstDraw(seed) % n]
        check(pickDraws == 1 && room === want) {
            "the AI's send room drew $pickDraws times for room ${room?.id}; CompleteShip::InitiateTeleport (0x409ae0) draws " +
                "once: room ${want.id} (random32() % $n)"
        }

        // a locked teleporter (CanSend false): no pick
        val timer = teleporter.ionTimer
        teleporter.ionTimer = 5f
        try {
            check(teleporter.isPowerLocked) { "an ion timer of 5 s does not lock the teleporter" }
            var locked: Room? = null
            val lockedDraws = drawsOf { locked = enemy.crewAI.sendRoom(teleporter, player) }
            check(lockedDraws == 0 && locked == null) {
                "a locked teleporter's send drew $lockedDraws times for room ${locked?.id}; TeleportSystem::CanSend fails, so no command and no draw"
            }
        } finally {
            teleporter.ionTimer = timer
        }

        // the opening send with the crew member on the pads: one draw, and it goes
        BrowserRandom.restore(seed.toString())
        val sendDraws = drawsOf { enemy.crewAI.update() }
        check(sendDraws == 1 && boarder.isTeleporting) {
            "the opening send with a crew member on the pads drew $sendDraws times, teleporting ${boarder.isTeleporting}; the original " +
                "draws the room once and sends it"
        }
        return "send room: empty pads 0 draws, room ${want.id} of $n, locked none, opening send 1 draw"
    }

    /**
     * A pirate or rebel with a drone system launches the drone [name] at the player; its body once it landed, the only
     * boarder aboard (a crew member the enemy teleported over meanwhile leaves). An enemy's drone body is never the
     * player's to control (Hyperspace's GetControllable), so the player's ship's crew AI is the one that moves it.
     */
    private fun landDrone(state: InGameState, name: String): Pair<BoardingDrone, AbstractCrew> {
        val player = state.player
        val specs = listOf("PIRATE", "REBEL").mapNotNull { runCatching { state.eventManager.getShip(it) }.getOrNull() }
        found@ for (seed in 3500 until 3700) for (spec in specs) {
            state.debugSpawnShip(spec, Difficulty.NORMAL, 6, seed)
            if (state.enemy?.drones != null) break@found
        }
        val enemy = state.enemy!!
        val drones = enemy.drones ?: error("no pirate or rebel with a drone system in 200 seeds")
        drones.drones.indices.forEach { drones.setDronePower(it, false); drones.drones[it]?.instance?.removeInstance() }
        enemy.purchasedReactorPower = 25
        drones.energyLevels = 8
        enemy.updateAvailablePower()
        enemy.dronesCount = 100
        if (drones.drones.isEmpty()) drones.drones.add(null)
        drones.drones[0] = Drones.DroneInfo(state.blueprintManager[name] as DroneBlueprint)
        check(drones.setDronePower(0, true)) { "the enemy's $name did not power" }
        val drone = drones.drones[0]!!.instance as BoardingDrone
        state.debugFlags.noCrewDamage.set = true
        try {
            repeat(600) { if (drone.pawn == null) state.updateGameState(.05f) }
        } finally {
            state.debugFlags.noCrewDamage.set = false
        }
        val pawn = checkNotNull(drone.pawn) { "the enemy's $name did not land" }
        check(pawn.room.ship === player) { "the enemy's $name landed on ${pawn.room.ship.name}" }
        check(!pawn.skippedByCrewAI) { "the enemy's $name body is left out of the crew AI" }
        player.crew.filter { it !== pawn && it.mode == AbstractCrew.SlotType.INTRUDER }.forEach { it.removeFromShip() }
        return drone to pawn
    }

    /** [crew] stands in a free boarder cell of [room], not walking, with nothing else to do. */
    private fun place(ship: Ship, crew: AbstractCrew, room: Room) {
        val spot = ship.findSpaceForCrew(room, AbstractCrew.SlotType.INTRUDER)
        check(spot.room === room) { "no free cell in room ${room.id}" }
        crew.jumpTo(spot)
        crew.nextTargetPos = null
        crew.hsClearFight()
        ship.rooms.forEach { it.updateCrewInRoom() }; ship.updateCrewReservedSlots()
        check(crew.pathingTarget == null && crew.room === room) { "the boarder is not set in room ${room.id}" }
    }

    private fun hasDoor(ship: Ship, r: Room) = ship.doors.any { it.left == r || it.right == r }

    /** The rooms a chain of doors between rooms leads to from [start]. */
    private fun reach(start: Room, skip: (Door) -> Boolean = { false }): Set<Room> {
        val seen = hashSetOf(start)
        val todo = ArrayDeque(listOf(start))
        while (todo.isNotEmpty()) {
            val r = todo.removeFirst()
            for (d in r.doors) if (!skip(d)) d.other(r)?.let { if (seen.add(it)) todo += it }
        }
        return seen
    }

    /** The lowest-ranked of [rooms] by [p] when that beats [p] of [current] (ChoosePriorityRoom 0x628490), else none. */
    private fun best(rooms: List<Room>, current: Room, p: (Room) -> Int): List<Room> {
        val min = rooms.minOfOrNull(p) ?: return emptyList()
        return if (min < p(current)) rooms.filter { p(it) == min } else emptyList()
    }

    /**
     * A seed (1, 2, ...) whose first draw picks differently from [want] and [before] (either modulo, as
     * [lowTopSeed]); [before] empty: any seed telling the low and top bits of [want]'s size apart.
     */
    private fun apartSeed(want: List<Room>, before: List<Room>): Long {
        if (before.isEmpty()) return lowTopSeed(want.size)
        return (1L..500_000L).firstOrNull { s ->
            val l = Lcg(s)
            val r = l.next()
            val w = want[r % want.size]
            val n = before.size
            before[r % n] !== w && (n and (n - 1) != 0 || before[l.top(Integer.numberOfTrailingZeros(n))] !== w)
        } ?: error("no seed tells ${want.map { it.id }} and ${before.map { it.id }} apart")
    }

    private fun boardingDrone(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        // an enemy launches a BOARDER at the player
        val (drone, pawn) = landDrone(state, "BOARDER")

        fun working(r: Room) = r.system?.broken == false
        fun hasDoor(r: Room) = player.doors.any { it.left == r || it.right == r }
        fun free(r: Room) = r.anySlotsFree(AbstractCrew.SlotType.INTRUDER, pawn)
        // an empty room without a system beside free system rooms; none of those of one cell, where the original's
        // "slots == intruders" term would rank it apart (a lone boarder)
        val a = player.rooms.firstOrNull { r ->
            r.system == null && hasDoor(r) && r.crew.none { it !== pawn } && free(r) &&
                player.rooms.any { it.connectedTo(r) && working(it) && hasDoor(it) && free(it) } &&
                player.rooms.none { it.connectedTo(r) && working(it) && it.cellCount == 1 }
        } ?: error("the player's ship has no empty room without a system beside a system room")
        val spot = player.findSpaceForCrew(a, AbstractCrew.SlotType.INTRUDER)
        check(spot.room === a) { "no free cell in room ${a.id}" }
        pawn.jumpTo(spot)
        pawn.nextTargetPos = null
        if (pawn.pathingTarget != null && pawn.pathingTarget!!.room !== a) check(pawn.setTargetRoom(a, spot)) { "the drone cannot stay in room ${a.id}" }
        player.rooms.forEach { it.updateCrewInRoom() }; player.updateCrewReservedSlots()
        check((pawn.pathingTarget?.room ?: pawn.room) === a) { "the drone is not set in room ${a.id}" }
        check(player.crew.none { it !== pawn && it.mode == AbstractCrew.SlotType.INTRUDER }) { "another boarder is aboard" }

        val best = player.rooms.filter { it !== a && it.connectedTo(a) && working(it) && hasDoor(it) && free(it) }
        val seed = lowTopSeed(best.size)

        // unpowered: not Functional, so not in the intruder list
        drone.isPowered = false
        try {
            BrowserRandom.restore(seed.toString())
            val offDraws = drawsOf { player.intruderAI.update() }
            check(offDraws == 0 && (pawn.pathingTarget?.room ?: pawn.room) === a) {
                "an unpowered boarding drone: the crew AI drew $offDraws times and sent it to ${pawn.pathingTarget?.room?.id}; " +
                    "CrewDrone::Functional is false, so the original leaves it"
            }
        } finally {
            drone.isPowered = true
        }

        BrowserRandom.restore(seed.toString())
        val d = drawsOf { player.intruderAI.update() }
        val want = best[firstDraw(seed) % best.size]
        val went = pawn.pathingTarget?.room
        check(d == 1 && went === want) {
            "the enemy's boarding drone in room ${a.id}: the player's ship's crew AI drew $d times and sent it to ${went?.id}; " +
                "the original's intruder pass (CrewAI 0x628690, 0x628490) draws once: room ${want.id} of ${best.map { it.id }}"
        }
        return "boarding drone: unpowered 0 draws, room ${a.id} -> ${want.id} of ${best.map { it.id }}"
    }

    private fun partySize(main: MainGame, container: GameContainer): String {
        val ships = listOf(
            "PLAYER_SHIP_HARD", "PLAYER_SHIP_HARD_2", "PLAYER_SHIP_HARD_3", "PLAYER_SHIP_CIRCLE", "PLAYER_SHIP_CIRCLE_2",
            "PLAYER_SHIP_CIRCLE_3", "PLAYER_SHIP_FED", "PLAYER_SHIP_FED_2", "PLAYER_SHIP_STEALTH", "PLAYER_SHIP_STEALTH_2",
            "PLAYER_SHIP_MANTIS", "PLAYER_SHIP_MANTIS_2", "PLAYER_SHIP_ENERGY", "PLAYER_SHIP_ENERGY_2", "PLAYER_SHIP_JELLY",
            "PLAYER_SHIP_ROCK", "PLAYER_SHIP_ANAEROBIC", "PLAYER_SHIP_CRYSTAL",
        )
        val first = BrowserGameplayParityDiagnostics.fresh(main, container, ships[0])
        for (id in ships) {
            if (first.blueprintManager.getOrNull(id) == null) continue
            val state = if (id == ships[0]) first else BrowserGameplayParityDiagnostics.fresh(main, container, id)
            val player = state.player
            fun working(r: Room) = r.system?.broken == false
            fun hasDoor(r: Room) = player.doors.any { it.left == r || it.right == r }
            fun free(r: Room) = r.anySlotsFree(AbstractCrew.SlotType.INTRUDER)
            // an empty corridor beside a working two-cell system room and a working system room of another size
            val a = player.rooms.firstOrNull { r ->
                r.system == null && hasDoor(r) && r.cellCount >= 2 && r.crew.isEmpty() &&
                    player.rooms.any { it.connectedTo(r) && working(it) && it.cellCount == 2 && free(it) } &&
                    player.rooms.any { it.connectedTo(r) && working(it) && it.cellCount != 2 && free(it) }
            } ?: continue
            check(player.rooms.all { r -> r.fires.all { it == null } && r.oxygen >= 0.1f }) { "$id: a fire or no air aboard" }

            // two boarders (no ship of their own) in it
            val human = state.blueprintManager["human"] as CrewBlueprint
            val party = List(2) {
                player.addCrewMember(LivingCrewInfo.generateRandom(human, state), false, true).also { c ->
                    val spot = player.findSpaceForCrew(a, AbstractCrew.SlotType.INTRUDER)
                    check(spot.room === a) { "$id: no free cell for a boarder in room ${a.id}" }
                    c.jumpTo(spot)
                    c.nextTargetPos = null
                }
            }
            player.rooms.forEach { it.updateCrewInRoom() }; player.updateCrewReservedSlots()
            check(party.all { it.mode == AbstractCrew.SlotType.INTRUDER && it.room === a && it.pathingTarget == null }) {
                "$id: the boarders are not set in room ${a.id}"
            }

            // PrioritizeIntruderRoom's terms here (no fire, air, fight or blocked room): +5 unless the room's slots equal
            // the size of the intruder list (the original) or the boarders standing in it (a wrong count), +10 not
            // beside the boarder's room, +20 no working system; ChoosePriorityRoom takes the lowest rooms with a door
            // and a free slot when they beat room A
            fun best(slotsTerm: (Room) -> Boolean): List<Room> {
                fun p(r: Room) = (if (slotsTerm(r)) 5 else 0) + (if (r !== a && !a.connectedTo(r)) 10 else 0) + (if (working(r)) 0 else 20)
                val rooms = player.rooms.filter { hasDoor(it) && free(it) }
                val min = rooms.minOf { p(it) }
                return if (min < p(a)) rooms.filter { p(it) == min } else emptyList()
            }
            val orig = best { it.cellCount != party.size }
            val before = best { r -> r.crew.count { it.mode == AbstractCrew.SlotType.INTRUDER } != r.cellCount }
            check(orig.isNotEmpty() && orig.all { it.cellCount == 2 } && before.any { it !in orig }) {
                "$id: room ${a.id}'s rooms to pick do not tell the two rules apart: ${orig.map { it.id }}, before ${before.map { it.id }}"
            }
            // a seed whose pick by the original lies outside a modulo-only pick (either modulo)
            val seed = (1L..500_000L).firstOrNull { s ->
                val l = Lcg(s)
                val r = l.next()
                val want = orig[r % orig.size]
                val n = before.size
                before[r % n] !== want && (n and (n - 1) != 0 || before[l.top(Integer.numberOfTrailingZeros(n))] !== want)
            } ?: error("$id: no seed tells the picks apart")

            BrowserRandom.restore(seed.toString())
            val d = drawsOf { player.intruderAI.update() }
            val want = orig[firstDraw(seed) % orig.size]
            val went = party.map { it.pathingTarget?.room }
            check(d == 1 && went.all { it === want }) {
                "$id: two boarders in room ${a.id}: the crew AI drew $d times and sent them to ${went.map { it?.id }}; the original " +
                    "(PrioritizeIntruderRoom 1.6.14 0x626570: +5 unless GetNumSlots equals the intruder list's size) draws once: " +
                    "room ${want.id} of ${orig.map { it.id }}"
            }
            return "party size: $id room ${a.id} -> ${want.id} of ${orig.map { it.id }} (before ${before.map { it.id }})"
        }
        error("no player ship has an empty room beside a two-cell system room and another system room")
    }

    private fun roomPath(main: MainGame, container: GameContainer): String {
        val id = "PLAYER_SHIP_HARD"
        // the Kestrel's layout without the inner doors of a room with an airlock, the other rooms still joined
        val plain = BrowserGameplayParityDiagnostics.fresh(main, container, id)
        val ship = plain.player
        val t = ship.rooms.firstOrNull { r ->
            r.doors.any { it.isAirlock } && r.doors.any { !it.isAirlock } &&
                (reach(r) - r).let { rest -> rest.isNotEmpty() && reach(rest.first()) { it.left === r || it.right === r } == rest }
        } ?: error("$id has no room with an airlock whose doors to other rooms can go")
        val inner = t.doors.filter { !it.isAirlock }.map { Triple(it.position.x, it.position.y, it.isVertical) }.toSet()
        val edited = EditableShip.fromBlueprint(plain.blueprintManager.getShip(id))
        check(edited.doors.removeAll { Triple(it.x, it.y, it.isVertical) in inner }) { "the edited layout keeps room ${t.id}'s doors" }

        val state = BrowserGameplayParityDiagnostics.fresh(main, container, id, customised = edited)
        val player = state.player
        val far = player.rooms[t.id]
        check(far.doors.isNotEmpty() && far.doors.all { it.isAirlock }) { "room ${far.id} has doors to other rooms in the edited layout" }
        player.crew.filter { it.mode == AbstractCrew.SlotType.INTRUDER }.forEach { it.removeFromShip() }

        val human = state.blueprintManager["human"] as CrewBlueprint
        val boarder = player.addCrewMember(LivingCrewInfo.generateRandom(human, state), false, true)
        fun working(r: Room) = r.system?.broken == false
        fun free(r: Room) = r.anySlotsFree(AbstractCrew.SlotType.INTRUDER, boarder)
        // a room without a system and without the ship's crew, beside a working system room
        val a = player.rooms.firstOrNull { r ->
            r !== far && r.system == null && hasDoor(player, r) && free(r) && r.crew.none { it.mode == AbstractCrew.SlotType.CREW } &&
                player.rooms.any { it.connectedTo(r) && working(it) && hasDoor(player, it) && free(it) }
        } ?: error("$id has no room without a system beside a working system room")
        place(player, boarder, a)
        check(player.rooms.all { r -> r.fires.all { it == null } }) { "a fire aboard" }
        // no air anywhere but the cut-off room, so it is the one the ranking puts first
        player.rooms.forEach { it.oxygen = if (it === far) 1f else 0f }

        // PrioritizeIntruderRoom's terms here: +70 no air, +5 unless one cell (the party is one), +10 not beside the
        // boarder's room, +20 no working system
        fun p(r: Room) = (if (r.oxygen < 0.1f) 70 else 0) + (if (r.cellCount != 1) 5 else 0) +
            (if (r !== a && !a.connectedTo(r)) 10 else 0) + (if (working(r)) 0 else 20)
        val rooms = player.rooms.filter { hasDoor(player, it) && free(it) }
        val reachable = reach(a)
        val orig = best(rooms.filter { it in reachable }, a, ::p)
        val before = best(rooms, a, ::p)
        check(far !in reachable && before == listOf(far) && orig.isNotEmpty()) {
            "room ${a.id}'s rooms to pick do not tell the rules apart: ${orig.map { it.id }}, before ${before.map { it.id }}"
        }

        val seed = lowTopSeed(orig.size)
        BrowserRandom.restore(seed.toString())
        val d = drawsOf { player.intruderAI.update() }
        val want = orig[firstDraw(seed) % orig.size]
        val went = boarder.pathingTarget?.room
        check(d == 1 && went === want) {
            "a boarder in room ${a.id}, room ${far.id} out of reach: the crew AI drew $d times and sent it to ${went?.id}; the " +
                "original (ChoosePriorityRoom 0x628490 with CrewMember::CheckRoomPath 0x47ab70) leaves room ${far.id} out and " +
                "draws once: room ${want.id} of ${orig.map { it.id }}"
        }
        return "room path: $id without room ${far.id}'s inner doors, room ${a.id} -> ${want.id} of ${orig.map { it.id }} " +
            "(before ${before.map { it.id }}); " + luaRoomPath(player, boarder, a, far, want, reachable)
    }

    /** Runs [code] in the session's Lua; a Lua error fails the case. */
    private fun lua(name: String, code: String) {
        val err = HsLua.runString(name, code)
        check(err == null) { "lua $name: $err" }
    }

    /** The Lua lines that pick [crew] from Hyperspace.ships.player.vCrewList (the ship's crew first, in order) as `c`. */
    private fun luaCrew(ship: Ship, crew: AbstractCrew): String {
        val i = ship.crew.indexOf(crew)
        check(i >= 0) { "the crew member is not aboard" }
        return "local c = Hyperspace.ships.player.vCrewList[$i]; " +
            "if c.iRoomId ~= ${crew.room.id} then error('vCrewList[$i] stands in room ' .. tostring(c.iRoomId)) end; "
    }

    /**
     * Lua CrewMember:CheckRoomPath of the boarder in [a] (the AI has sent it to [want]): CrewMember::CheckRoomPath
     * (0x47ab70) is FindSlot(room, -1, false), which fails when Ship::FullRoom (0x48f350) calls the room full for the
     * boarder's side (an id out of range counts as full), and then ShipGraph::FindPath to the slot's position, whose
     * distance is -1 without a chain of doors between rooms.
     */
    private fun luaRoomPath(ship: Ship, boarder: AbstractCrew, a: Room, far: Room, want: Room, reachable: Set<Room>): String {
        if (!HS.active) return "Lua: Hyperspace only"
        check(HS.luaActive) { "Lua is not running in a Hyperspace session" }
        val near = ship.rooms.firstOrNull {
            it !== a && it !== want && it in reachable && it.anySlotsFree(AbstractCrew.SlotType.INTRUDER)
        } ?: error("no other reachable room with a free boarder slot")
        val n = ship.rooms.size
        fun q(r: Int) = "tostring(c:CheckRoomPath($r))"
        lua("r34-brd-roompath", luaCrew(ship, boarder) + "R34BRD_PATH = ${q(far.id)} .. ' ' .. ${q(near.id)} .. ' ' .. ${q(-1)} .. ' ' .. ${q(n)}")
        // every boarder slot of the reachable room taken (Lua Room:FillSlot)
        repeat(near.cellCount) { near.hsFillSlot(it, true) }
        val expected = "false true false false false"
        lua("r34-brd-roompath2", luaCrew(ship, boarder) + "local got = R34BRD_PATH .. ' ' .. ${q(near.id)}; R34BRD_PATH = nil; " +
            "if got ~= '$expected' then error('CheckRoomPath of rooms ${far.id} (cut off), ${near.id}, -1, $n, ${near.id} with its " +
            "boarder slots filled: ' .. got .. '; the original (CrewMember::CheckRoomPath 0x47ab70: Ship::FullRoom, then " +
            "ShipGraph::FindPath through doors between rooms) gives $expected') end")
        return "Lua CheckRoomPath: room ${far.id} false, room ${near.id} true, -1 and $n false, room ${near.id} full false"
    }

    /** ShipSystem::Ioned(4) is false and the system is not completely destroyed: a system the ion intruder ranks working. */
    private fun ionWorks(r: Room): Boolean = r.system?.let { !it.broken && !LuaAdaptersWP5Systems.ioned(it, 4) } == true

    /** ShipSystem::iLockCount: -1 for a held lock, else the ion lock in five-second units. */
    private fun lockUnits(s: xyz.znix.xftl.AbstractSystem): Int =
        if (s.hasPermanentLock) -1 else kotlin.math.ceil(s.ionTimer / xyz.znix.xftl.AbstractSystem.TIME_PER_ION).toInt()

    private fun blockRoom(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        val (drone, pawn) = landDrone(state, "BOARDER_ION")
        fun free(r: Room) = r.anySlotsFree(AbstractCrew.SlotType.INTRUDER, pawn)
        // the ion intruder's ranking from [s] (no fire, air or fight): 1000 without a system, +5 unless one cell, +10 not
        // beside, +100 the blocked room, +20 not working
        fun p(s: Room, block: Room?, r: Room) = if (r.system == null) 1000 else (if (r.cellCount != 1) 5 else 0) +
            (if (r !== s && !s.connectedTo(r)) 10 else 0) + (if (r === block) 100 else 0) + (if (ionWorks(r)) 0 else 20)
        fun pick(s: Room, block: Room?) = best(player.rooms.filter { hasDoor(player, it) && free(it) }, s) { p(s, block, it) }
        // a working system room without the ship's crew that no room beats while nothing is blocked
        val s = player.rooms.firstOrNull { r ->
            ionWorks(r) && hasDoor(player, r) && free(r) && r.crew.none { it.mode == AbstractCrew.SlotType.CREW } &&
                pick(r, null).isEmpty() && pick(r, r).isNotEmpty()
        } ?: error("the player's ship has no working system room for the ion intruder to stay in")
        place(player, pawn, s)

        // lastRoom -1 (the constructor's): it stays
        drone.ionLastRoom = null
        check(pick(s, null).isEmpty()) { "room ${s.id} is beaten with nothing blocked" }
        BrowserRandom.restore(lowTopSeed(2).toString())
        val stayDraws = drawsOf { player.intruderAI.update() }
        check(stayDraws == 0 && pawn.pathingTarget == null) {
            "the ion intruder in room ${s.id}, lastRoom -1: the crew AI drew $stayDraws times and sent it to ${pawn.pathingTarget?.room?.id}; " +
                "no room ranks below its own"
        }
        val luaBefore = luaBlockRoom(player, pawn, -1)

        // lastRoom its room (its last pulse there): +100 there
        drone.ionLastRoom = s
        val orig = pick(s, s)
        val seed = lowTopSeed(orig.size)
        BrowserRandom.restore(seed.toString())
        val d = drawsOf { player.intruderAI.update() }
        val want = orig[firstDraw(seed) % orig.size]
        val went = pawn.pathingTarget?.room
        check(d == 1 && went === want) {
            "the ion intruder in room ${s.id}, its last pulsed room: the crew AI drew $d times and sent it to ${went?.id}; the " +
                "original (PrioritizeIntruderRoom 0x626570: +100 for CrewMember::BlockRoom, IonDrone::BlockRoom 0x439890 = " +
                "lastRoom) draws once: room ${want.id} of ${orig.map { it.id }}"
        }
        val luaAfter = luaBlockRoom(player, pawn, s.id)
        return "block room: ion intruder in room ${s.id}, lastRoom -1 stays (0 draws), lastRoom ${s.id} -> ${want.id} of ${orig.map { it.id }}" +
            if (luaBefore == null) "; Lua: Hyperspace only" else "; Lua BlockRoom $luaBefore then $luaAfter"
    }

    /**
     * Lua CrewMember:BlockRoom of the ion intruder [pawn] is [want] and that of a crew member of the ship -1: the binding
     * calls the virtual (vtable +0xd4), CrewMember's -1 (0x755860), and Hyperspace's CrewDrone::_HS_BlockRoom
     * (DroneVTable.cpp) answers lastRoom for its ion drones as IonDrone::BlockRoom (0x439890) does. Null without Hyperspace.
     */
    private fun luaBlockRoom(ship: Ship, pawn: AbstractCrew, want: Int): String? {
        if (!HS.active) return null
        check(HS.luaActive) { "Lua is not running in a Hyperspace session" }
        val crew = ship.crew.firstOrNull { it is LivingCrew && it.mode == AbstractCrew.SlotType.CREW } ?: error("the ship has no crew")
        lua("r34-brd-blockroom", luaCrew(ship, pawn) + "local got = c:BlockRoom(); if got ~= $want then error('BlockRoom of the " +
            "ion intruder: ' .. tostring(got) .. '; IonDrone::BlockRoom 0x439890 and Hyperspace CrewDrone::_HS_BlockRoom return " +
            "lastRoom, $want') end")
        lua("r34-brd-blockroom2", luaCrew(ship, crew) +
            "local got = c:BlockRoom(); if got ~= -1 then error('BlockRoom of a crew member: ' .. tostring(got) .. ', want -1') end")
        return "$want (a crew member -1)"
    }

    private fun roomDamage(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        val (drone, pawn) = landDrone(state, "BOARDER_ION")
        drone.ionLastRoom = null
        // a working system room without the ship's crew or an ion lock
        val s = player.rooms.firstOrNull { r ->
            val sys = r.system
            sys != null && !sys.broken && !sys.hasPermanentLock && sys.ionTimer <= 0f && hasDoor(player, r) &&
                r.anySlotsFree(AbstractCrew.SlotType.INTRUDER, pawn) && r.crew.none { it.mode == AbstractCrew.SlotType.CREW }
        } ?: error("the player's ship has no working system room for the ion intruder")
        place(player, pawn, s)
        val sys = s.system!!
        // its pulse armed (IonDroneAnimation's cadence: the 6 s timer, the charge, then 1.25 s of glow while sabotaging)
        val clock = drone.ionClock ?: error("the ion intruder has no pulse clock")
        check(!clock.hsMode) { "the enemy's ion intruder runs Hyperspace's controllable ion drone timer" }
        var n = 0
        while (!clock.isReady && n++ < 1000) clock.tick(.05f, true)
        check(clock.isReady) { "the ion intruder's pulse did not arm in ${n * .05f} s" }

        val luaBefore = luaRoomDamage(player, pawn, "before")
        check(clock.isReady && drone.ionLastRoom == null) {
            "Lua GetRoomDamage took the ion intruder's pulse (ready ${clock.isReady}, lastRoom ${drone.ionLastRoom?.id}); " +
                "Hyperspace's own pass after the crew loop takes it, a script never does"
        }
        // the crew loop takes the pulse right after its update (IonDrone::GetRoomDamage 0x4398a0: lastRoom, 3 ion on the
        // room); Hyperspace's UpdateCrewmembers hook in its pass after the loop
        val units = lockUnits(sys)
        if (HS.active) {
            xyz.znix.xftl.hs.crew.HsCrewRoomDamage.crewLoop { pawn.update(.01f) }
            xyz.znix.xftl.hs.crew.HsCrewRoomDamage.pass(player, .01f)
        } else {
            pawn.update(.01f)
        }
        val ion = lockUnits(sys) - units
        check(!clock.isReady && drone.ionLastRoom === s && ion == 3) {
            "the ion intruder's update in room ${s.id} with its pulse armed: ready ${clock.isReady}, lastRoom " +
                "${drone.ionLastRoom?.id}, ion ${lockUnits(sys)} from $units; IonDrone::GetRoomDamage 0x4398a0 " +
                "takes it: lastRoom ${s.id}, 3 ion"
        }
        val luaAfter = luaRoomDamage(player, pawn, "after")
        return "room damage: the ion intruder's pulse armed in room ${s.id} taken by the crew loop (lastRoom ${s.id}, ion $units -> " +
            "${units + ion})" + if (luaBefore == null) "; Lua: Hyperspace only" else "; Lua GetRoomDamage $luaBefore, then $luaAfter"
    }

    /**
     * Lua CrewMember:GetRoomDamage of the ion intruder [pawn] and of a crew member of [ship] is a new default Damage
     * (CrewMember::GetRoomDamage 1.6.14 0x7555a0: ownerId and selfId -1, bFriendlyFire set, the rest 0) that keeps a
     * script's writes: Hyperspace's hooks answer that inside the crew loop (blockDamageArea) and its pass right after the
     * loop takes every pulse (IonDrone::GetRoomDamage 0x4398a0) or death blast before a script could. [phase] "before"
     * runs with the pulse armed; "after" also hands a result, given 1 ion, to ShipManager:DamageArea at the intruder,
     * which locks the room's system one more unit. Null without Hyperspace.
     */
    private fun luaRoomDamage(ship: Ship, pawn: AbstractCrew, phase: String): String? {
        if (!HS.active) return null
        check(HS.luaActive) { "Lua is not running in a Hyperspace session" }
        val crew = ship.crew.firstOrNull { it is LivingCrew && it.mode == AbstractCrew.SlotType.CREW } ?: error("the ship has no crew")
        val keys = "iDamage iShieldPiercing fireChance breachChance stunChance iIonDamage iSystemDamage iPersDamage bHullBuster " +
            "ownerId selfId bLockdown crystalShard bFriendlyFire iStun"
        val want = "0 0 0 0 0 0 0 0 false -1 -1 false false true 0"
        val i = ship.crew.indexOf(crew)
        val fns = "local K = {}; for k in ('$keys'):gmatch('%S+') do K[#K + 1] = k end; " +
            "local W = {}; for v in ('$want'):gmatch('%S+') do W[#W + 1] = v end; " +
            "local function bad(d) local o = {}; for j, k in ipairs(K) do local v = d[k]; " +
            "local s = type(v) == 'number' and string.format('%d', v) or tostring(v); " +
            "if s ~= W[j] then o[#o + 1] = k .. ' ' .. s .. ' (want ' .. W[j] .. ')' end end; return table.concat(o, ', ') end; " +
            "local m = Hyperspace.ships.player.vCrewList[$i]; "
        val why = "CrewMember::GetRoomDamage 0x7555a0 gives the default Damage, and Hyperspace takes every pulse or death blast " +
            "in its own pass after the crew loop"
        lua("r34-brd-roomdamage-$phase", luaCrew(ship, pawn) + fns +
            "for _, x in ipairs({{'the ion intruder', c}, {'a crew member', m}}) do local b = bad(x[2]:GetRoomDamage()); " +
            "if b ~= '' then error('GetRoomDamage of ' .. x[1] .. ' ($phase its pulse): ' .. b .. '; $why') end end; " +
            "local d = c:GetRoomDamage(); d.iIonDamage = 2; d.ownerId = 1; d.bFriendlyFire = false; " +
            "if d.iIonDamage ~= 2 or d.ownerId ~= 1 or d.bFriendlyFire then error('writes to the Damage GetRoomDamage " +
            "returned did not hold: iIonDamage ' .. tostring(d.iIonDamage) .. ', ownerId ' .. tostring(d.ownerId) .. ', " +
            "bFriendlyFire ' .. tostring(d.bFriendlyFire) .. '; SWIG returns a copy the script owns') end; " +
            "local b = bad(c:GetRoomDamage()); if b ~= '' then error('GetRoomDamage after a write to an earlier result: ' .. b) end")
        if (phase != "after") return "the default Damage (ion intruder, crew member), a copy, the pulse left"
        val sys = pawn.room.system ?: error("the ion intruder's room has no system")
        val units = lockUnits(sys)
        lua("r34-brd-roomdamage-area", luaCrew(ship, pawn) +
            "local d = c:GetRoomDamage(); d.iIonDamage = 1; Hyperspace.ships.player:DamageArea(Hyperspace.Pointf(c.x, c.y), d, true)")
        val got = lockUnits(sys)
        check(got == minOf(units + 1, 5)) {
            "ShipManager:DamageArea at the ion intruder with GetRoomDamage's result given 1 ion: the room's system locked $got " +
                "units from $units; a Damage of 1 ion adds one (ShipSystem::IonDamage)"
        }
        return "the default Damage again, DamageArea with it given 1 ion: lock $units -> $got"
    }

    private fun ionGoal(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        val (drone, pawn) = landDrone(state, "BOARDER_ION")
        drone.ionLastRoom = null
        fun working(r: Room) = r.system?.broken == false
        fun free(r: Room) = r.anySlotsFree(AbstractCrew.SlotType.INTRUDER, pawn)
        // a room without a system beside system rooms, with a working system room further away
        val a = player.rooms.firstOrNull { r ->
            r.system == null && hasDoor(player, r) && free(r) && player.rooms.any { it.connectedTo(r) && it.system != null } &&
                player.rooms.any { it !== r && !it.connectedTo(r) && working(it) && hasDoor(player, it) && free(it) }
        } ?: error("the player's ship has no room without a system beside system rooms")
        place(player, pawn, a)
        // an ion hit of 8 on every system beside it: locked with no power, ShipSystem::Ioned(4)
        val beside = player.rooms.filter { it.connectedTo(a) && it.system != null }
        beside.forEach { it.system!!.dealDamage(0, 8) }
        check(beside.none { ionWorks(it) }) { "an ion hit of 8 leaves ${beside.filter { ionWorks(it) }.map { it.id }} not Ioned(4)" }

        // the original's ranking (BoardingGoal::damageType 1) and the one any boarder gets (a wrong ranking)
        fun p(r: Room, ion: Boolean) = if (ion && r.system == null) 1000 else (if (r.cellCount != 1) 5 else 0) +
            (if (r !== a && !a.connectedTo(r)) 10 else 0) + (if (if (ion) ionWorks(r) else working(r)) 0 else 20)
        val rooms = player.rooms.filter { hasDoor(player, it) && free(it) }
        val orig = best(rooms, a) { p(it, true) }
        val before = best(rooms, a) { p(it, false) }
        check(orig.isNotEmpty() && orig.none { it in before }) {
            "room ${a.id}'s rooms to pick do not tell the rules apart: ${orig.map { it.id }}, before ${before.map { it.id }}"
        }
        val seed = apartSeed(orig, before)
        BrowserRandom.restore(seed.toString())
        val d = drawsOf { player.intruderAI.update() }
        val want = orig[firstDraw(seed) % orig.size]
        val went = pawn.pathingTarget?.room
        check(d == 1 && went === want) {
            "the ion intruder in room ${a.id}, the systems beside it ioned: the crew AI drew $d times and sent it to ${went?.id}; " +
                "the original (PrioritizeIntruderRoom 0x626570 with BoardingGoal::damageType 1: no system 1000, Ioned(4) not " +
                "working) draws once: room ${want.id} of ${orig.map { it.id }}"
        }
        return "ion goal: room ${a.id} (${beside.map { it.id }} ioned) -> ${want.id} of ${orig.map { it.id }} (before ${before.map { it.id }})"
    }

    private fun noSabotage(main: MainGame, container: GameContainer): String {
        if (!HS.active) return "no sabotage: Hyperspace only"
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        player.crew.filter { it.mode == AbstractCrew.SlotType.INTRUDER }.forEach { it.removeFromShip() }
        // the human race made unable to sabotage while the case runs
        val def = CustomCrewManager.definitionOrNull("human") ?: error("no human race")
        val was = def.canSabotage
        def.canSabotage = false
        try {
            val human = state.blueprintManager["human"] as CrewBlueprint
            val boarder = player.addCrewMember(LivingCrewInfo.generateRandom(human, state), false, true)
            check(boarder.mode == AbstractCrew.SlotType.INTRUDER && !boarder.canSabotage) { "the human boarder can sabotage" }
            check(player.rooms.all { r -> r.fires.all { it == null } && r.oxygen >= 0.1f }) { "a fire or no air aboard" }
            fun working(r: Room) = r.system?.broken == false
            fun free(r: Room) = r.anySlotsFree(AbstractCrew.SlotType.INTRUDER, boarder)
            // ShipManager::CountCrewShipId(room, 0) above 0
            fun crewed(r: Room) = player.crew.any { it is LivingCrew && it.room === r && HsCrew.shipId(it) == 0 }
            fun normal(a: Room, r: Room) = (if (r.cellCount != 1) 5 else 0) + (if (r !== a && !a.connectedTo(r)) 10 else 0) +
                (if (working(r)) 0 else 20)
            fun pick(a: Room, hook: Boolean): List<Room> =
                best(player.rooms.filter { hasDoor(player, it) && free(it) }, a) { if (hook && !crewed(it)) 1000 else normal(a, it) }
            // a room without the ship's crew where the hook's pick and the original's differ
            val a = player.rooms.firstOrNull { r ->
                !crewed(r) && hasDoor(player, r) && free(r) && pick(r, true).let { it.isNotEmpty() && it != pick(r, false) }
            } ?: error("no room tells the hook apart")
            place(player, boarder, a)
            val orig = pick(a, true)
            val before = pick(a, false)
            check(orig.isNotEmpty() && orig.all { crewed(it) } && orig != before) {
                "room ${a.id}'s rooms to pick do not tell the rules apart: ${orig.map { it.id }}, before ${before.map { it.id }}"
            }
            val seed = apartSeed(orig, before)
            BrowserRandom.restore(seed.toString())
            val d = drawsOf { player.intruderAI.update() }
            val want = orig[firstDraw(seed) % orig.size]
            val went = boarder.pathingTarget?.room
            check(d == 1 && went === want) {
                "a boarder that cannot sabotage in room ${a.id}: the crew AI drew $d times and sent it to ${went?.id}; Hyperspace's " +
                    "PrioritizeIntruderRoom hook ranks rooms without the ship's crew 1000 and draws once: room ${want.id} of ${orig.map { it.id }}"
            }
            return "no sabotage: room ${a.id} -> ${want.id} of ${orig.map { it.id }} (before ${before.map { it.id }})"
        } finally {
            def.canSabotage = was
        }
    }

    private fun droneAi(main: MainGame, container: GameContainer): String {
        if (!HS.active) return "drone ai: Hyperspace only"
        val id = "PLAYER_SHIP_CIRCLE"
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, id)
        val player = state.player
        val home = player.rooms.firstOrNull { it.system is Drones } ?: error("$id has no drone system")
        val (drone, pawn) = landDrone(state, "BOARDER_ION")
        val def = CustomCrewManager.definitionOrNull(pawn.hsSpecies) ?: error("no race ${pawn.hsSpecies}")
        val was = def.droneAI
        def.droneAI = DroneAI().also { it.hasCustomAI = true; it.returnToDroneRoom = true }
        try {
            // a room away from the drone room, the drone room open to it
            val a = player.rooms.firstOrNull { r ->
                r !== home && hasDoor(player, r) && r.anySlotsFree(AbstractCrew.SlotType.INTRUDER, pawn) &&
                    r.crew.none { it.mode == AbstractCrew.SlotType.CREW }
            } ?: error("$id has no room for the ion intruder")
            place(player, pawn, a)
            check(home.anySlotsFree(AbstractCrew.SlotType.INTRUDER, pawn) && !home.isLockedDown) { "the drone room is full" }
            val took = HsDroneAI.update(drone, pawn)
            val went = pawn.pathingTarget?.room
            check(!took && went == null) {
                "the enemy's BOARDER_ION aboard in room ${a.id} (race ${pawn.hsSpecies}, droneAI returnToDroneRoom): the drone AI " +
                    "took it ($took) and sent it to ${went?.id}; Hyperspace's CrewAI::UpdateDrones hook runs droneAI only for " +
                    "drones that are not intruders"
            }
            return "drone ai: ion intruder (race ${pawn.hsSpecies}) in room ${a.id} not sent to the drone room ${home.id}"
        } finally {
            def.droneAI = was
        }
    }
}
