package ftl.browser

import xyz.znix.xftl.Ship
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.crew.CrewBlueprint
import xyz.znix.xftl.crew.CrewZoltan
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.crew.LivingCrewInfo
import xyz.znix.xftl.drones.BoardingDrone
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.crew.ActivatedPower
import xyz.znix.xftl.hs.crew.ActivatedPowerDefinition
import xyz.znix.xftl.hs.crew.CustomCrewManager
import xyz.znix.xftl.hs.crew.HsCrew
import xyz.znix.xftl.hs.crew.HsCrewRoomDamage
import xyz.znix.xftl.hs.crew.LockdownDefinition
import xyz.znix.xftl.hs.lua.HsLua
import xyz.znix.xftl.hs.stat.CrewStat
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.Drones
import xyz.znix.xftl.weapons.Damage
import xyz.znix.xftl.weapons.DroneBlueprint
import kotlin.math.abs

/**
 * A crew member's room damage goes through ShipManager::DamageArea:
 *
 * A. The Zoltan's death blast without Hyperspace (zoltanBlast). EnergyAlien::OnLoop (1.6.14 0x483d10) arms it when the
 *    death animation starts, and ShipManager::UpdateCrewMembers (0x4aa670) takes it right after the Zoltan's loop
 *    (GetRoomDamage, vtable +0xd8, 0x478c20: one personnel damage owned by the Zoltan's ship, no friendly fire) and hands
 *    it to DamageArea at the Zoltan's position, forced: DamageCrew (0x49cf80) for the room's crew, where each crew
 *    member of the other ship draws its stun roll, then the fire roll and the breach roll.
 *    Checked: a Zoltan boarder dies in a room without a
 *    system beside a crew member of the ship; its loop draws 1 + 2 times and the crew member loses 15.
 * B. With Hyperspace (ionPulse, explosion, energyBlast). Its ShipManager::UpdateCrewmembers hook (CustomCrew.cpp) runs
 *    the original crew loop with blockDamageArea set (DamageArea is refused, the GetRoomDamage hooks answer the default
 *    Damage) and then hands each crew member's room damage to DamageArea at its position, forced, with the current
 *    lockdown its race's. That DamageArea's hooks fire DAMAGE_AREA (ship, projectile nil, location, Damage, HIT,
 *    shipFriendlyFire) and DAMAGE_AREA_HIT (CustomDamage.cpp), and the room takes the Damage the callbacks leave.
 *    Checked with callbacks of both
 *    events that record what they get, the first setting iDamage 1, around one crew loop of the player's ship:
 *    - the enemy's BOARDER_ION in a working system room with its pulse armed: one DAMAGE_AREA at its position, after the
 *      CREW_LOOP of every crew member of the ship, with ion 3, iStun 6, bFriendlyFire false, ownerId 1, selfId -1,
 *      forceHit 1 (HIT) and shipFriendlyFire true (the player's ion intruder aboard the enemy does the same, owned
 *      by the player); one DAMAGE_AREA_HIT with iDamage 1; the hull one lower. A
 *      ShipManager:DamageArea from a CREW_LOOP callback is refused (false) and fires nothing.
 *    - a boarder of a race with a death explosion (Hyperspace's energy, Multiverse's zoltan) dies beside a crew member
 *      of the ship: one DAMAGE_AREA at its position with the explosion's Damage (ownerId 1, selfId the boarder's,
 *      iShieldPiercing 0), forceHit 1 and the explosion's shipFriendlyFire; DAMAGE_AREA_HIT with iDamage 1; the crew
 *      member loses (1 + iPersDamage) x 15 and the hull one.
 *    - where energy is not a race (Multiverse), a Zoltan boarder's blast (EnergyAlien's GetRoomDamage): DAMAGE_AREA with
 *      persDamage 1, ownerId 1, selfId -1, bFriendlyFire false, forceHit 1 and shipFriendlyFire true; the crew member
 *      loses 30 and the hull one.
 * C. Lua CrewMember:GetRoomDamage while the pass runs (luaRoomDamage, Hyperspace). The binding is the virtual call: in the
 *    crew loop (blockDamageArea) the hooks answer the default, but a DAMAGE_AREA callback of the pass that asks a later
 *    crew member gets its armed room damage (CustomCrew.cpp's CrewMember hook takes the death explosion), and the pass
 *    then finds nothing left for it. Checked: two boarders of a race with a death
 *    explosion die in one loop; the CREW_LOOP callback of the second gets the default, the DAMAGE_AREA callback of the
 *    first's explosion gets the second's explosion (ownerId 1, its selfId), and no DAMAGE_AREA follows at the second.
 * D. A crew member's room damage that misses a cloaked ship (cloakedMiss, Hyperspace). DamageArea's miss adds the
 *    Damage's iDamage to damageCloaked on a cloaked ship (1.6.14 0x4a6100; CustomDamage.cpp's DAMAGE_AREA MISS and the
 *    rewrite's dodge in CustomCrew.cpp), which ShipManager::OnLoop (0x4abd40) turns into ACH_STEALTH_AVOID at 9.
 *    Checked on the cloaked Stealth cruiser: a race boarder's death explosion, its iDamage set to 3 by
 *    the DAMAGE_AREA callback, while the ship jumps (GetDodged answers "dodged"), then one with iDamage 4 that the callback
 *    answers MISS: no DAMAGE_AREA_HIT, the boarder beside the first and the hull untouched, the player's damageCloaked (the
 *    achievement's counter and Lua's) 7 higher.
 * E. Room damage on a jumping ship without Hyperspace (jumping). UpdateCrewMembers hands it to DamageArea forced, and
 *    DamageArea rolls GetDodged for a jumping ship, which answers "dodged" before any roll: nothing happens.
 *    Checked: a Zoltan boarder dies beside a crew member of the jumping ship: no draw, no health lost; the enemy's
 *    BOARDER_ION with its pulse armed in a system room: the pulse is taken (lastRoom) and the system gets no ion.
 * F. Where a DamageArea lockdown starts (lockdownCentre). 1.6.14 DamageArea (0x4a6100) calls Ship::LockdownRoom (0x494f50)
 *    with Ship::GetRoomCenter (0x48c4d0), as Hyperspace's rewrite does (CustomCrew.cpp: GetRoomCenter).
 *    Checked: a lockdown DamageArea at a room's corner starts every shard at the room's centre.
 * G. A race's custom lockdown (explosionLockdown, Hyperspace). The pass sets CustomLockdownDefinition::currentLockdown to
 *    the race's death effect lockdown around its DamageArea, which Ship::LockdownRoom (CustomLockdowns.cpp) applies.
 *    Checked: a race boarder whose death explosion locks down with a 3 s custom lockdown dies: its room's shards start at
 *    the centre with 3 s to live.
 * H. Room auras of drone bodies (droneAura, Hyperspace). The pass gives every crew member of a race in the ship's list its
 *    room auras, drone bodies too (the list holds them: in Hyperspace the ion drone's pulse comes
 *    from that pass). Checked: the enemy's BOARDER_ION, its race given
 *    healCrewAmount 2, heals the enemy's boarder in its room by 2 a second.
 * I. An activated power without damage (zeroPower, Hyperspace). The pass hands every activated power's damage to
 *    DamageArea, all zero too (CustomCrew.cpp). Checked: a boarder's power of
 *    zero damage activated aboard: DAMAGE_AREA and DAMAGE_AREA_HIT with the zero Damage (ownerId 1, the user's selfId,
 *    shipFriendlyFire false), and the rewrite's fire and breach rolls and DamageSystem's two resist rolls (CustomShips.cpp):
 *    4 draws.
 */
internal object GameplayParityR34CrewAreaChecks {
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
            case("zoltan blast") { zoltanBlast(main, container) }
            case("ion pulse") { ionPulse(main, container) }
            case("death explosion") { explosion(main, container) }
            case("energy blast") { energyBlast(main, container) }
            case("lua room damage") { luaRoomDamage(main, container) }
            case("cloaked miss") { cloakedMiss(main, container) }
            case("jumping") { jumping(main, container) }
            case("lockdown centre") { lockdownCentre(main, container) }
            case("explosion lockdown") { explosionLockdown(main, container) }
            case("drone aura") { droneAura(main, container) }
            case("zero power") { zeroPower(main, container) }
        } finally {
            if (HS.luaActive) HsLua.runString("r34-ca-off", "if R34CA then R34CA.on = false; R34CA.setHull = nil; R34CA.peek = nil; R34CA.miss = nil end")
            BrowserRandom.nativeStream = stream
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "crew room damage ok: " + results.joinToString("; ")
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

    private fun lua(name: String, code: String) {
        val err = HsLua.runString(name, code)
        check(err == null) { "lua $name: $err" }
    }

    /** The value of the Lua expression [expr], as a string. */
    private fun luaRead(expr: String): String {
        val err = HsLua.runString("r34-ca-read", "error('@@' .. tostring($expr), 0)") ?: error("lua read of $expr gave nothing")
        return err.substringAfter("@@")
    }

    /**
     * Callbacks of CREW_LOOP, DAMAGE_AREA and DAMAGE_AREA_HIT, once per Lua state, that record what they get while
     * R34CA.on is set: each DAMAGE_AREA (with the number of CREW_LOOPs before it) and DAMAGE_AREA_HIT as a line; the
     * DAMAGE_AREA callback sets the Damage's iDamage to R34CA.setHull, and answers MISS (Evasion 2) while R34CA.miss is
     * set; the first CREW_LOOP after R34CA.try is set calls ShipManager:DamageArea at that point with a default Damage and
     * keeps its answer in R34CA.loopArea. With R34CA.peek a selfId of the player's ship, the CREW_LOOP of that crew member
     * keeps its GetRoomDamage in R34CA.loopPeek, and the first DAMAGE_AREA keeps that crew member's GetRoomDamage in
     * R34CA.peeked.
     */
    private const val REGISTER = """
if not R34CA then
  R34CA = {on = false, area = {}, hit = {}, loops = 0}
  local function D(d)
    return string.format('hull=%d ion=%d sys=%d pers=%d fire=%d breach=%d stun=%d stunTime=%d pierce=%d buster=%s owner=%d self=%d lockdown=%s friendly=%s',
      d.iDamage, d.iIonDamage, d.iSystemDamage, d.iPersDamage, d.fireChance, d.breachChance, d.stunChance, d.iStun,
      d.iShieldPiercing, tostring(d.bHullBuster), d.ownerId, d.selfId, tostring(d.bLockdown), tostring(d.bFriendlyFire))
  end
  local function W(ship, p, loc)
    return string.format('ship=%d proj=%s loc=%d,%d ', ship.iShipId, tostring(p ~= nil), math.floor(loc.x), math.floor(loc.y))
  end
  local function find(id)
    local l = Hyperspace.ships.player.vCrewList
    for i = 0, l:size() - 1 do if l[i].extend.selfId == id then return l[i] end end
  end
  function R34CA.reset(hull)
    R34CA.area = {}; R34CA.hit = {}; R34CA.loops = 0; R34CA.loopArea = nil; R34CA.setHull = hull; R34CA.on = true
    R34CA.peek = nil; R34CA.peeked = nil; R34CA.loopPeek = nil; R34CA.miss = nil
  end
  script.on_internal_event(Defines.InternalEvents.CREW_LOOP, function(crew)
    if not R34CA.on then return end
    R34CA.loops = R34CA.loops + 1
    local t = R34CA.try
    if t then
      R34CA.try = nil
      R34CA.loopArea = tostring(Hyperspace.ships.player:DamageArea(Hyperspace.Pointf(t[1], t[2]), Hyperspace.Damage(), true))
    end
    if R34CA.peek and crew.extend.selfId == R34CA.peek then R34CA.loopPeek = D(crew:GetRoomDamage()) end
  end)
  script.on_internal_event(Defines.InternalEvents.DAMAGE_AREA, function(ship, p, loc, dmg, forceHit, ff)
    if not R34CA.on then return end
    R34CA.area[#R34CA.area + 1] = W(ship, p, loc) .. D(dmg) .. ' forceHit=' .. tostring(forceHit) .. ' ff=' .. tostring(ff) ..
      ' loops=' .. string.format('%d', R34CA.loops)
    if R34CA.setHull then dmg.iDamage = R34CA.setHull end
    if R34CA.peek and not R34CA.peeked then
      local c = find(R34CA.peek)
      R34CA.peeked = c and D(c:GetRoomDamage()) or 'no crew member'
    end
    if R34CA.miss then return Defines.Chain.CONTINUE, 2 end
  end)
  script.on_internal_event(Defines.InternalEvents.DAMAGE_AREA_HIT, function(ship, p, loc, dmg, ff)
    if not R34CA.on then return end
    R34CA.hit[#R34CA.hit + 1] = W(ship, p, loc) .. D(dmg) .. ' ff=' .. tostring(ff)
  end)
end
"""

    /** The events the callbacks recorded at ship pixel ([x], [y]): DAMAGE_AREA lines and DAMAGE_AREA_HIT lines. */
    private fun recorded(x: Int, y: Int): Pair<List<String>, List<String>> {
        lua("r34-ca-stop", "R34CA.on = false")
        fun lines(t: String) = luaRead("table.concat(R34CA.$t, '|')").split("|").filter { it.contains("loc=$x,$y ") }
        return lines("area") to lines("hit")
    }

    /**
     * One crew loop of [ship] (ShipManager::UpdateCrewMembers) with the callbacks recording; [setHull] for iDamage (null
     * leaves it), [extra] Lua run after the reset.
     */
    private fun recordedLoop(ship: Ship, setHull: Int?, tryAt: Pair<Int, Int>? = null, extra: String = "") {
        recording(setHull, (if (tryAt != null) "R34CA.try = {${tryAt.first}, ${tryAt.second}}; " else "") + extra)
        ship.updateCrew(.01f)
    }

    /** The callbacks registered and recording from now; [setHull] for iDamage (null leaves it), [extra] Lua after it. */
    private fun recording(setHull: Int?, extra: String = "") {
        lua("r34-ca-register", REGISTER)
        lua("r34-ca-reset", "R34CA.reset(${setHull ?: "nil"}); $extra")
    }

    private fun damageLine(hull: Int, ion: Int, sys: Int, pers: Int, fire: Int, breach: Int, stun: Int, stunTime: Int,
                           buster: Boolean, owner: Int, self: Int, lockdown: Boolean, friendly: Boolean): String =
        "hull=$hull ion=$ion sys=$sys pers=$pers fire=$fire breach=$breach stun=$stun stunTime=$stunTime pierce=0 " +
            "buster=$buster owner=$owner self=$self lockdown=$lockdown friendly=$friendly"

    /** One DAMAGE_AREA and one DAMAGE_AREA_HIT, as [wantArea] and [wantHit], else an error naming [what]. */
    private fun checkEvents(what: String, area: List<String>, hit: List<String>, wantArea: String, wantHit: String) {
        check(area == listOf(wantArea)) {
            "$what: DAMAGE_AREA at its position $area, want [$wantArea] (Hyperspace's UpdateCrewmembers hook hands each crew " +
                "member's room damage to ShipManager::DamageArea after the crew loop; CustomDamage.cpp fires DAMAGE_AREA)"
        }
        check(hit == listOf(wantHit)) {
            "$what: DAMAGE_AREA_HIT $hit, want [$wantHit] (the Damage the DAMAGE_AREA callback left, iDamage 1)"
        }
    }

    /** A room of [ship] without a system, of two cells or more, emptied of crew. */
    private fun emptyRoom(ship: Ship): Room {
        val rooms = ship.rooms.sortedByDescending { it.cellCount }
        val room = rooms.firstOrNull { it.system == null && it.cellCount >= 2 } ?: error("the player's ship has no room without a system")
        val elsewhere = rooms.first { it !== room }
        room.crew.toList().forEach { it.jumpTo(ship.findSpaceForCrew(elsewhere, it.mode)) }
        return room
    }

    private fun recruit(state: InGameState, race: String, room: Room, intruder: Boolean): LivingCrew {
        val player = state.player
        val bp = state.blueprintManager.getOrNull(race) as? CrewBlueprint ?: error("no crew blueprint $race")
        val info = LivingCrewInfo.generateRandom(bp, state)
        if (!intruder) return player.addCrewMemberInRoom(info, room, false)
        return player.addCrewMember(info, false, true).also { it.jumpTo(player.findSpaceForCrew(room, AbstractCrew.SlotType.INTRUDER)) }
    }

    /** [crew] pinned to the first slots of [room], with nobody else there. */
    private fun pin(ship: Ship, room: Room, vararg crew: AbstractCrew) {
        crew.forEachIndexed { slot, c -> c.jumpTo(room, room.slotToPoint(slot)) }
        ship.rooms.forEach { it.updateCrewInRoom() }
        check(room.crew.toSet() == crew.toSet()) { "Fixture: room ${room.id} holds ${room.crew.map { it.codename }}" }
    }

    private fun zoltanBlast(main: MainGame, container: GameContainer): String {
        if (HS.active) return "zoltan blast: without Hyperspace (with it, the cases below)"
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        val room = emptyRoom(player)
        val own = recruit(state, "human", room, false)
        val zoltan = recruit(state, "energy", room, true)
        check(zoltan is CrewZoltan) { "Fixture: the energy race is ${zoltan::class.simpleName}" }
        pin(player, room, own, zoltan)
        val before = own.health
        zoltan.health = 0f
        val n = drawsOf { zoltan.update(.01f) }
        val lost = before - own.health
        check(n == 3 && lost == 15f) {
            "the Zoltan boarder's loop as it dies beside a crew member of the ship drew $n times and took $lost health; " +
                "UpdateCrewMembers (0x4aa670) hands EnergyAlien::GetRoomDamage (0x478c20) to DamageArea: the crew member's " +
                "stun roll (DamageCrew 0x49cf80), then the fire and breach rolls (3 draws), 15 health"
        }
        return "zoltan blast: DamageArea, 3 draws, crew member -15"
    }

    private fun ionPulse(main: MainGame, container: GameContainer): String {
        if (!HS.active) return "ion pulse: Hyperspace only"
        check(HS.luaActive) { "Lua is not running in a Hyperspace session" }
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
        val clock = drone.ionClock ?: error("the ion intruder has no pulse clock")
        var n = 0
        while (!clock.isReady && n++ < 1000) clock.tick(.05f, true)
        check(clock.isReady) { "the ion intruder's pulse did not arm in ${n * .05f} s" }

        val x = pawn.hsCentreX.toInt()
        val y = pawn.hsCentreY.toInt()
        val hull = player.health
        val loops = player.crew.size
        recordedLoop(player, 1, x to y)
        val (area, hit) = recorded(x, y)
        val loopArea = luaRead("R34CA.loopArea")
        val dmg = damageLine(0, 3, 0, 0, 0, 0, 0, 6, false, 1, -1, false, false)
        val hitDmg = damageLine(1, 3, 0, 0, 0, 0, 0, 6, false, 1, -1, false, false)
        checkEvents("the ion intruder's pulse", area, hit, "ship=0 proj=false loc=$x,$y $dmg forceHit=1 ff=true loops=$loops",
            "ship=0 proj=false loc=$x,$y $hitDmg ff=true")
        check(loopArea == "false") {
            "ShipManager:DamageArea from a CREW_LOOP callback answered $loopArea; Hyperspace's hook (priority -1000) refuses " +
                "every DamageArea while the original crew loop runs (blockDamageArea)"
        }
        check(player.health == hull - 1) { "the hull went from $hull to ${player.health}; the callback's iDamage 1 takes one" }
        check(drone.ionLastRoom === s) { "the pulse left lastRoom ${drone.ionLastRoom?.id}, want ${s.id}" }
        return "ion pulse: DAMAGE_AREA/_HIT after $loops crew loops (ion 3, iStun 6, owner 1, ff true), hull -1, " +
            "DamageArea refused in the loop"
    }

    /** A race whose death effect explodes with personnel damage and no transformation, with a crew blueprint. */
    private fun explodingRace(state: InGameState): String? = listOf("energy", "zoltan").firstOrNull { name ->
        val def = CustomCrewManager.definitionOrNull(name)
        def != null && !def.implicit && def.hasDeathExplosion && def.explosionDef.transformRace.isEmpty() &&
            def.explosionDef.damage.iPersDamage > 0 && state.blueprintManager.getOrNull(name) is CrewBlueprint
    }

    private fun explosion(main: MainGame, container: GameContainer): String {
        if (!HS.active) return "death explosion: Hyperspace only"
        check(HS.luaActive) { "Lua is not running in a Hyperspace session" }
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        val race = explodingRace(state) ?: error("Fixture: neither energy nor zoltan has a death explosion")
        val def = CustomCrewManager.definitionOrNull(race)!!.explosionDef
        val e = def.damage
        val room = emptyRoom(player)
        val own = recruit(state, "human", room, false)
        val boarder = recruit(state, race, room, true)
        check(CustomCrewManager.isRace(boarder.hsSpecies)) { "Fixture: the $race boarder is ${boarder::class.simpleName}" }
        pin(player, room, own, boarder)
        val self = HsCrew.ex(boarder).selfId
        val x = boarder.hsCentreX.toInt()
        val y = boarder.hsCentreY.toInt()
        val hull = player.health
        val before = own.health
        val loops = player.crew.size
        boarder.health = 0f
        recordedLoop(player, 1)
        val (area, hit) = recorded(x, y)
        fun line(hullDamage: Int) = damageLine(hullDamage, e.iIonDamage, e.iSystemDamage, e.iPersDamage, e.fireChance,
            e.breachChance, e.stunChance, e.iStun, e.bHullBuster, 1, self, e.bLockdown, e.bFriendlyFire)
        checkEvents("the $race boarder's death explosion", area, hit,
            "ship=0 proj=false loc=$x,$y ${line(e.iDamage)} forceHit=1 ff=${def.shipFriendlyFire} loops=$loops",
            "ship=0 proj=false loc=$x,$y ${line(1)} ff=${def.shipFriendlyFire}")
        val lost = before - own.health
        val want = (1 + e.iPersDamage) * 15f
        check(lost == want && player.health == hull - 1) {
            "after the $race boarder's death explosion with iDamage 1 the crew member beside it lost $lost (want $want) and " +
                "the hull went from $hull to ${player.health} (want one lower)"
        }
        return "death explosion ($race): DAMAGE_AREA/_HIT (pers ${e.iPersDamage}, owner 1, ff ${def.shipFriendlyFire}), " +
            "crew member -${lost.toInt()}, hull -1"
    }

    private fun energyBlast(main: MainGame, container: GameContainer): String {
        if (!HS.active) return "energy blast: Hyperspace only"
        val known = CustomCrewManager.definitionOrNull("energy")
        if (known != null && !known.implicit) return "energy blast: energy is a race here (the death explosion case)"
        check(HS.luaActive) { "Lua is not running in a Hyperspace session" }
        // GetDefinition inserts a default definition at its first lookup; a launched game starts without it
        CustomCrewManager.forgetImplicit("energy")
        try {
            val state = BrowserGameplayParityDiagnostics.fresh(main, container)
            val player = state.player
            val room = emptyRoom(player)
            val own = recruit(state, "human", room, false)
            CustomCrewManager.forgetImplicit("energy")
            val zoltan = recruit(state, "energy", room, true)
            check(zoltan is CrewZoltan) { "Fixture: the energy boarder is ${zoltan::class.simpleName}" }
            pin(player, room, own, zoltan)
            val x = zoltan.hsCentreX.toInt()
            val y = zoltan.hsCentreY.toInt()
            val hull = player.health
            val before = own.health
            val loops = player.crew.size
            zoltan.health = 0f
            recordedLoop(player, 1)
            val (area, hit) = recorded(x, y)
            checkEvents("the Zoltan boarder's death blast", area, hit,
                "ship=0 proj=false loc=$x,$y ${damageLine(0, 0, 0, 1, 0, 0, 0, 0, false, 1, -1, false, false)} forceHit=1 " +
                    "ff=true loops=$loops",
                "ship=0 proj=false loc=$x,$y ${damageLine(1, 0, 0, 1, 0, 0, 0, 0, false, 1, -1, false, false)} ff=true")
            val lost = before - own.health
            check(lost == 30f && player.health == hull - 1) {
                "after the Zoltan boarder's blast with iDamage 1 the crew member beside it lost $lost (want 30) and the hull " +
                    "went from $hull to ${player.health} (want one lower)"
            }
            return "energy blast: DAMAGE_AREA/_HIT (pers 1, owner 1, ff true), crew member -30, hull -1"
        } finally {
            CustomCrewManager.forgetImplicit("energy")
            if (known != null) CustomCrewManager.definition("energy")
        }
    }

    /** The Damage() a script gets for nothing armed (CrewMember::GetRoomDamage 0x7555a0), as the callbacks print it. */
    private val DEFAULT_DAMAGE get() = damageLine(0, 0, 0, 0, 0, 0, 0, 0, false, -1, -1, false, true)

    private fun luaRoomDamage(main: MainGame, container: GameContainer): String {
        if (!HS.active) return "lua room damage: Hyperspace only"
        check(HS.luaActive) { "Lua is not running in a Hyperspace session" }
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        val race = explodingRace(state) ?: error("Fixture: neither energy nor zoltan has a death explosion")
        val e = CustomCrewManager.definitionOrNull(race)!!.explosionDef.damage
        val room = emptyRoom(player)
        val first = recruit(state, race, room, true)
        val second = recruit(state, race, room, true)
        pin(player, room, first, second)
        check(player.crew.indexOf(first) < player.crew.indexOf(second)) { "Fixture: the boarders' order in the crew list" }
        val self = HsCrew.ex(second).selfId
        first.health = 0f
        second.health = 0f
        recordedLoop(player, null, extra = "R34CA.peek = $self")
        val (area1, _) = recorded(first.hsCentreX.toInt(), first.hsCentreY.toInt())
        val (area2, hit2) = recorded(second.hsCentreX.toInt(), second.hsCentreY.toInt())
        val loopPeek = luaRead("R34CA.loopPeek")
        val peeked = luaRead("R34CA.peeked")
        val want = damageLine(e.iDamage, e.iIonDamage, e.iSystemDamage, e.iPersDamage, e.fireChance, e.breachChance,
            e.stunChance, e.iStun, e.bHullBuster, 1, self, e.bLockdown, e.bFriendlyFire)
        check(loopPeek == DEFAULT_DAMAGE) {
            "GetRoomDamage of the second $race boarder from its CREW_LOOP callback: $loopPeek, want the default " +
                "[$DEFAULT_DAMAGE] (Hyperspace's hooks answer it while the crew loop runs with blockDamageArea set)"
        }
        check(area1.size == 1 && peeked == want) {
            "GetRoomDamage of the second $race boarder from the DAMAGE_AREA callback of the first's death explosion " +
                "(${area1.size} events there): $peeked, want its explosion [$want]; the binding is the virtual call, and " +
                "with blockDamageArea clear CustomCrew.cpp's CrewMember hook takes the armed explosion"
        }
        check(area2.isEmpty() && hit2.isEmpty() && HsCrew.ex(second).exploded) {
            "after a script took the second $race boarder's death explosion the pass still handed it to DamageArea " +
                "($area2, $hit2; exploded ${HsCrew.ex(second).exploded}); its GetRoomDamage then answers the default"
        }
        return "lua room damage ($race): CREW_LOOP gets the default, DAMAGE_AREA of the first gets the second's explosion, " +
            "the pass none for it"
    }

    private fun cloakedMiss(main: MainGame, container: GameContainer): String {
        if (!HS.active) return "cloaked miss: Hyperspace only (without it a crew member's room damage has iDamage 0)"
        check(HS.luaActive) { "Lua is not running in a Hyperspace session" }
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, "PLAYER_SHIP_STEALTH")
        val player = state.player
        val cloak = player.cloaking ?: error("Fixture: the Stealth cruiser has no cloak")
        if (cloak.powerSelected == 0) cloak.increasePower()
        cloak.activateCloak()
        check(cloak.active) { "Fixture: the cloak did not start" }
        val race = explodingRace(state) ?: error("Fixture: neither energy nor zoltan has a death explosion")
        val room = emptyRoom(player)
        val a = recruit(state, race, room, true)
        val b = recruit(state, race, room, true)
        pin(player, room, a, b)
        val luaCloaked = "string.format('%d', Hyperspace.ships.player.damageCloaked)"
        val counter = state.browserAchievements.cloakedDamageAvoided
        val luaBefore = luaRead(luaCloaked).toInt()
        val hull = player.health
        val health = b.health

        // the ship jumps: GetDodged answers "dodged" before any roll, the explosion's iDamage 3 (the callback's) is counted
        a.health = 0f
        player.browserJumping = true
        try {
            recordedLoop(player, 3)
        } finally {
            player.browserJumping = false
        }
        val (areaA, hitA) = recorded(a.hsCentreX.toInt(), a.hsCentreY.toInt())
        val lost = health - b.health
        // DAMAGE_AREA answers MISS for the explosion given iDamage 4
        b.health = 0f
        recordedLoop(player, 4, extra = "R34CA.miss = true")
        val (areaB, hitB) = recorded(b.hsCentreX.toInt(), b.hsCentreY.toInt())
        check(areaA.size == 1 && hitA.isEmpty() && areaB.size == 1 && hitB.isEmpty()) {
            "the $race boarders' death explosions on the cloaked ship, jumping and then answered MISS: DAMAGE_AREA $areaA / " +
                "$areaB, DAMAGE_AREA_HIT $hitA / $hitB; want one DAMAGE_AREA each and no hit"
        }
        check(lost == 0f && player.health == hull) {
            "the missed explosions took $lost health from the boarder beside the first and the hull went from $hull to " +
                "${player.health}"
        }
        val counted = state.browserAchievements.cloakedDamageAvoided - counter
        val luaCounted = luaRead(luaCloaked).toInt() - luaBefore
        check(counted == 7 && luaCounted == 7) {
            "the cloaked ship's damageCloaked rose by $counted (Lua $luaCounted) for misses of iDamage 3 and 4; DamageArea's " +
                "miss adds iDamage on a cloaked ship (1.6.14 0x4a6100, CustomDamage.cpp MISS, CustomCrew.cpp's dodge): 7"
        }
        return "cloaked miss ($race): jumping 3 + MISS 4 counted in damageCloaked (7), nothing hit"
    }

    private fun jumping(main: MainGame, container: GameContainer): String {
        if (HS.active) return "jumping: without Hyperspace (with it, the cloaked miss case)"
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        val room = emptyRoom(player)
        val own = recruit(state, "human", room, false)
        val zoltan = recruit(state, "energy", room, true)
        check(zoltan is CrewZoltan) { "Fixture: the energy race is ${zoltan::class.simpleName}" }
        pin(player, room, own, zoltan)
        val before = own.health
        zoltan.health = 0f
        player.browserJumping = true
        val n = try {
            drawsOf { zoltan.update(.01f) }
        } finally {
            player.browserJumping = false
        }
        val lost = before - own.health
        check(n == 0 && lost == 0f) {
            "the Zoltan boarder's blast on the jumping ship drew $n times and took $lost health; DamageArea (0x4a6100) " +
                "rolls GetDodged for a jumping ship, which answers \"dodged\" before any roll (0x4a00d0): nothing"
        }

        val state2 = BrowserGameplayParityDiagnostics.fresh(main, container)
        val ship = state2.player
        val (drone, pawn) = landDrone(state2, "BOARDER_ION")
        drone.ionLastRoom = null
        val s = ship.rooms.firstOrNull { r ->
            val sys = r.system
            sys != null && !sys.broken && !sys.hasPermanentLock && sys.ionTimer <= 0f && hasDoor(ship, r) &&
                r.anySlotsFree(AbstractCrew.SlotType.INTRUDER, pawn) && r.crew.none { it.mode == AbstractCrew.SlotType.CREW }
        } ?: error("the player's ship has no working system room for the ion intruder")
        place(ship, pawn, s)
        val sys = s.system!!
        val clock = drone.ionClock ?: error("the ion intruder has no pulse clock")
        var k = 0
        while (!clock.isReady && k++ < 1000) clock.tick(.05f, true)
        check(clock.isReady) { "the ion intruder's pulse did not arm in ${k * .05f} s" }
        val ion = sys.ionTimer
        ship.browserJumping = true
        try {
            pawn.update(.01f)
        } finally {
            ship.browserJumping = false
        }
        check(!clock.isReady && drone.ionLastRoom === s && sys.ionTimer == ion) {
            "the ion intruder's update with its pulse armed on the jumping ship: ready ${clock.isReady}, lastRoom " +
                "${drone.ionLastRoom?.id}, ion timer $ion -> ${sys.ionTimer}; the crew loop takes the pulse (lastRoom ${s.id}) " +
                "and DamageArea dodges it on a jumping ship: no ion"
        }
        return "jumping: Zoltan blast dodged (0 draws, no health), ion pulse taken and dodged (no ion)"
    }

    private fun lockdownCentre(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        val room = player.rooms.filter { it.doors.isNotEmpty() && it.cellCount >= 2 }.maxByOrNull { it.cellCount }
            ?: error("the player's ship has no room with doors")
        val hit = ConstPoint(room.offsetX + 5, room.offsetY + 5)
        check(HsCrewRoomDamage.roomAt(player, hit) === room) { "Fixture: the point (${hit.x}, ${hit.y}) is not in room ${room.id}" }
        player.lockdownShards.clear()
        val dmg = Damage().also { it.lockdown = true }
        if (HS.active) HsCrewRoomDamage.damageArea(player, hit, dmg, true) else player.crewDamageArea(hit, dmg)
        val shards = player.lockdownShards.filter { it.lockingRoom == room.id }
        player.lockdownShards.clear()
        val cx = room.offsetX + room.pixelWidth / 2f
        val cy = room.offsetY + room.pixelHeight / 2f
        val off = shards.filter { abs(it.x - cx) > .01f || abs(it.y - cy) > .01f }
        check(shards.isNotEmpty() && off.isEmpty()) {
            "a lockdown DamageArea at (${hit.x}, ${hit.y}) in room ${room.id}: ${shards.size} shards, ${off.size} not from the " +
                "room's centre ($cx, $cy)" + (off.firstOrNull()?.let { " (one from (${it.x}, ${it.y}))" } ?: "") +
                "; DamageArea (1.6.14 0x4a6100, Hyperspace's rewrite too) locks the room from Ship::GetRoomCenter"
        }
        return "lockdown centre: ${shards.size} shards from the room's centre, the hit at its corner"
    }

    private fun explosionLockdown(main: MainGame, container: GameContainer): String {
        if (!HS.active) return "explosion lockdown: Hyperspace only"
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        val race = explodingRace(state) ?: error("Fixture: neither energy nor zoltan has a death explosion")
        val effect = CustomCrewManager.definitionOrNull(race)!!.explosionDef
        val oldDamage = effect.damage
        val oldLockdown = effect.customLockdown
        effect.damage = oldDamage.copy(bLockdown = true)
        effect.customLockdown = LockdownDefinition(duration = 3f)
        try {
            val room = emptyRoom(player)
            val boarder = recruit(state, race, room, true)
            pin(player, room, boarder)
            HsCrew.ex(boarder).clearStatCache()
            player.lockdownShards.clear()
            boarder.health = 0f
            player.updateCrew(.01f)
            val shards = player.lockdownShards.filter { it.lockingRoom == room.id }
            player.lockdownShards.clear()
            val cx = room.offsetX + room.pixelWidth / 2f
            val cy = room.offsetY + room.pixelHeight / 2f
            val bad = shards.filter { abs(it.x - cx) > .01f || abs(it.y - cy) > .01f || abs(it.lifeTime - 3f) > .001f }
            check(shards.isNotEmpty() && bad.isEmpty()) {
                "the $race boarder's death explosion with a 3 s custom lockdown: ${shards.size} shards in room ${room.id}, " +
                    "${bad.size} not from the centre ($cx, $cy) with 3 s" +
                    (bad.firstOrNull()?.let { " (one from (${it.x}, ${it.y}) with ${it.lifeTime} s)" } ?: "") +
                    "; the pass sets currentLockdown to the race's death effect lockdown around its DamageArea"
            }
            return "explosion lockdown ($race): ${shards.size} shards from the centre, 3 s"
        } finally {
            effect.damage = oldDamage
            effect.customLockdown = oldLockdown
        }
    }

    private fun droneAura(main: MainGame, container: GameContainer): String {
        if (!HS.active) return "drone aura: Hyperspace only"
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        val (_, pawn) = landDrone(state, "BOARDER_ION")
        check(CustomCrewManager.isRace(pawn.hsSpecies)) { "Fixture: the ion intruder's species ${pawn.hsSpecies} is no race" }
        val room = emptyRoom(player)
        place(player, pawn, room)
        val boarder = recruit(state, "human", room, true)
        check(boarder.room === room && pawn.room === room) { "Fixture: the boarder or the ion intruder left room ${room.id}" }
        val defs = listOfNotNull(CustomCrewManager.definitionOrNull(pawn.hsSpecies), HsCrew.ex(pawn).definition()).distinct()
        val was = defs.map { it.healCrewAmount }
        defs.forEach { it.healCrewAmount = 2f }
        HsCrew.ex(pawn).clearStatCache()
        try {
            boarder.health = 50f
            val bx = HsCrew.ex(boarder)
            val mod = bx.definition()?.let { bx.calculateStat(CrewStat.HEAL_SPEED_MULTIPLIER, it) } ?: 1f
            val dt = .05f
            player.updateCrew(dt)
            val got = boarder.health - 50f
            val want = 2f * dt * mod
            check(abs(got - want) < 1e-3f) {
                "the enemy's ion intruder (race ${pawn.hsSpecies}, healCrewAmount 2) in room ${room.id} healed the enemy's " +
                    "boarder there by $got in $dt s, want $want; the pass gives every crew member of a race in the ship's " +
                    "list its room auras, drone bodies too"
            }
            return "drone aura: the ion intruder (race ${pawn.hsSpecies}) heals a boarder of its ship by $got in $dt s"
        } finally {
            defs.forEachIndexed { i, d -> d.healCrewAmount = was[i] }
            HsCrew.ex(pawn).clearStatCache()
        }
    }

    private fun zeroPower(main: MainGame, container: GameContainer): String {
        if (!HS.active) return "zero power: Hyperspace only"
        check(HS.luaActive) { "Lua is not running in a Hyperspace session" }
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        val race = explodingRace(state) ?: error("Fixture: neither energy nor zoltan is a race")
        val room = emptyRoom(player)
        val user = recruit(state, race, room, true)
        pin(player, room, user)
        val ex = HsCrew.ex(user)
        val power = ActivatedPower(ActivatedPowerDefinition(), ex)
        power.powerActivated = true
        power.powerShip = HsCrew.shipIdOf(player)
        power.effectWorldPosX = user.hsCentreX
        power.effectWorldPosY = user.hsCentreY
        ex.crewPowers.add(power)
        try {
            recording(null)
            val n = drawsOf { HsCrewRoomDamage.pass(player, 0f) }
            val x = user.hsCentreX.toInt()
            val y = user.hsCentreY.toInt()
            val (area, hit) = recorded(x, y)
            val zero = damageLine(0, 0, 0, 0, 0, 0, 0, 0, false, 1, ex.selfId, false, false)
            check(area == listOf("ship=0 proj=false loc=$x,$y $zero forceHit=1 ff=false loops=0") &&
                hit == listOf("ship=0 proj=false loc=$x,$y $zero ff=false")) {
                "the $race boarder's activated power of zero damage: DAMAGE_AREA $area, DAMAGE_AREA_HIT $hit; the pass hands " +
                    "every activated power's damage to DamageArea (CustomCrew.cpp), [$zero] forced, shipFriendlyFire false"
            }
            check(n == 4 && !power.powerActivated) {
                "the pass with the zero power drew $n times (powerActivated ${power.powerActivated}); want the rewrite's fire " +
                    "and breach rolls and DamageSystem's two resist rolls (CustomShips.cpp), 4, and the power cleared"
            }
            return "zero power ($race): DAMAGE_AREA/_HIT with the zero Damage (owner 1, ff false), 4 draws"
        } finally {
            ex.crewPowers.remove(power)
        }
    }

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
}
