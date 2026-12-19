package ftl.browser

import xyz.znix.xftl.Ship
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.events.HsEventDamage
import xyz.znix.xftl.hs.events.HsEventEffects
import xyz.znix.xftl.hs.lua.HsShipLuaState
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.sector.EventHullDamage
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.weapons.Damage
import xyz.znix.xftl.weapons.VengeanceShardProjectile
import kotlin.math.abs

/**
 * The order of a hit's effects, vanilla 1.6.14 and Hyperspace 1.23.2.
 *
 * A. Crew before Rock Plating (crewBeforeRock). ShipManager::DamageArea (1.6.14 0x4a6100; Hyperspace's rewrite,
 *    CustomCrew.cpp DamageArea) runs ShipManager::DamageCrew (0x49cf80) for the room's crew first, each drawing its
 *    stun roll (random32() % 10, always), and rolls Rock Plating (ResistDamage 0x49c770, random32() % 100 + 1) after
 *    them. Checked with Rock Plating alone and a crewed room: from a seed whose first
 *    draw would stop the hull damage and whose draw after the crew's would not, the hull loses the point; from the
 *    reverse seed it does not.
 * B. Reverse Ion Field (ionArmourDraws). DamageSystem (0x4a4ab0), Shields::CollisionReal (0x6336f0, the super shield)
 *    and PulsarDamage ask HasAugmentation("ION_ARMOR") before the roll. Checked: an
 *    ion hit on an empty room draws as often as the same hit without ion, an ion hit on the super shield draws nothing;
 *    with the augment each draws once more.
 * C. DamageSystem's numbers (systemNumbers). DamageArea calls DamageSystem after the casing roll and before the hull
 *    strike; DamageSystem shows the ion and system numbers at the room's centre (GetRoomCenter), whatever location the
 *    hit came with. Checked with a system room hit from a point 200 px
 *    away: both numbers at the room's centre, the system took the damage.
 * D. Two systems in a room (twoSystemsInARoom, Hyperspace). DamageSystem walks vSystemList and damages every system
 *    whose room it is: a second AddSystem(0) pushes the Shields object again (HsSystemInstall.duplicate), so a hit
 *    on the shield room damages it twice and shows two numbers.
 * E. A breached cell (breachedCell). Ship::BreachRandomHull (0x493be0) leaves a cell that already needs repairing as it
 *    is (OuterHull::NeedsRepairing, vtable +0x28).
 *    Checked: a breach at half health on the cell the draw picks keeps its health and stays alone.
 * F. Crystal Vengeance before the lockdown (crystalBeforeLockdown). DamageArea calls CheckCrystalAugment (0x4a5df0)
 *    from its hull path with the hit's location, before Ship::LockdownRoom (0x494f50; Hyperspace's rewrite the same);
 *    so the crystal roll comes before the lockdown's shard draws. Checked from a
 *    seed whose draw at the crystal roll makes a shard and whose next 60 draws do not: a lockdown hit makes the shard,
 *    at the hit's location.
 * G. Event damage on the player (eventDamage). The event damage function (0x612d90) calls ShipManager::DamageHull
 *    (0x49ba00) and DamageSystem, not DamageArea: no Rock Plating, System Casing, crew, fire or breach rolls.
 *    Checked with both augments, from a seed whose first draw would proc Rock Plating: the hull and the shields lose
 *    the event's amount, DamageSystem shows the system number and no hull number, and the event's fire draws only its
 *    two cells (and Hyperspace's two resist rolls).
 * H. Hyperspace's enemy event damage (hsEventDamage). EventDamageEnemy (CustomEvents.cpp 4040-4123): DamageSystem,
 *    not DamageArea; a fire is ShipManager::StartFire (0x4a1ef0: StartInRoom(room, 2)); effect 8 is AddDamage with a
 *    number in (255, 100, 100); "random" picks from vSystemList.
 *    Checked: a fire on a random room
 *    lights the two cells drawn after the resist rolls; effect 8 shows its number; a random system pick follows
 *    vSystemList (when the pirate's order differs from the rooms').
 * I. Ion through the shields (ionThroughShields). ShipManager::CollisionMoving (1.6.14 0x4a5250, 1.6.9 0x499990) calls
 *    DamageSystem for the shield room with the hit minus its iDamage, then DamageCrew for the crew standing there (iDamage
 *    and iPersDamage 0).
 *    Checked with Rock Plating fitted: the hit draws only the resist rolls (Hyperspace) and one stun roll per crew
 *    member, keeps iLastDamage, ionises the shields and shows one ion number.
 */
internal object GameplayParityR34DmgChecks {
    private const val MASK = (1L shl 48) - 1

    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val stream = BrowserRandom.nativeStream
        BrowserRandom.restore("34")
        NativeRandom.restore("34")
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
            case("crew before rock") { crewBeforeRock(main, container) }
            case("ion armour draws") { ionArmourDraws(main, container) }
            case("system numbers") { systemNumbers(main, container) }
            case("two systems in a room") { twoSystemsInARoom(main, container) }
            case("breached cell") { breachedCell(main, container) }
            case("crystal before lockdown") { crystalBeforeLockdown(main, container) }
            case("event damage") { eventDamage(main, container) }
            case("hs event damage") { hsEventDamage(main, container) }
            case("ion through shields") { ionThroughShields(main, container) }
        } finally {
            BrowserRandom.nativeStream = stream
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "r34-dmg ok: " + results.joinToString("; ")
    }

    /** The combat stream's LCG from a [BrowserRandom.restore] value: [next] is random32() (nextBits(31)). */
    private class Lcg(seed: Long) {
        var s = seed and MASK
        fun next(): Int { s = (s * 0x5DEECE66DL + 11) and MASK; return (s ushr 17).toInt() }
    }

    private fun firstDraws(seed: Long, n: Int): IntArray { val l = Lcg(seed); return IntArray(n) { l.next() } }

    /** The first seed (1, 2, ...) whose first [n] draws pass [test]. */
    private fun seedWhere(n: Int, test: (IntArray) -> Boolean): Long {
        for (seed in 1L..2_000_000L) if (test(firstDraws(seed, n))) return seed
        error("no seed for the case in 2000000")
    }

    private fun drawsOf(block: () -> Unit): Int {
        var s = BrowserRandom.snapshot().toLong() and MASK
        block()
        val end = BrowserRandom.snapshot().toLong() and MASK
        var n = 0
        while (s != end) {
            s = (s * 0x5DEECE66DL + 11) and MASK
            check(++n <= 100_000) { "more than 100000 draws apart" }
        }
        return n
    }

    private fun clearRoom(room: Room) {
        for (i in room.fires.indices) room.fires[i] = null
        for (i in room.breaches.indices) room.breaches[i] = null
    }

    private fun lit(room: Room): Set<Int> = room.fires.indices.filter { room.fires[it] != null }.toSet()

    private fun rgb(c: Colour) = "(${(c.r * 255).toInt()}, ${(c.g * 255).toInt()}, ${(c.b * 255).toInt()})"

    /** [ship] holds exactly these augments (no hidden ones). */
    private fun onlyAugments(state: InGameState, ship: Ship, vararg names: String) {
        ship.augments.clear()
        for (name in names) ship.augments += state.blueprintManager.getOrNull(name) as? AugmentBlueprint ?: error("no $name augment in the data")
        ship.hs?.hiddenAugs?.clear()
        ship.cargoUpdated()
        xyz.znix.xftl.hs.ship.HsAugments.updateAugments(ship)
    }

    private fun pirate(main: MainGame, container: GameContainer): InGameState {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 4, 71)
        val fight = main.currentState as InGameState
        fight.debugFlags.noEnemyFire.set = true
        return fight
    }

    private fun crewBeforeRock(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val ship = state.player
        onlyAugments(state, ship, AugmentBlueprint.ROCK_ARMOR)
        val value = (ship.getAugmentValue(AugmentBlueprint.ROCK_ARMOR) * 100).toInt()
        check(value in 1..99) { "Rock Plating's value ${ship.getAugmentValue(AugmentBlueprint.ROCK_ARMOR)}" }
        ship.rooms.forEach { it.updateCrewInRoom() }
        val room = ship.rooms.firstOrNull { it.crew.isNotEmpty() } ?: error("no crewed room")
        val n = room.crew.size
        fun proc(r: Int) = r % 100 + 1 <= value
        fun hullLost(seed: Long): Int {
            clearRoom(room)
            val before = ship.health
            BrowserRandom.restore(seed.toString())
            ship.damage(room, Damage.regular(1))
            return before - ship.health
        }
        val firstOnly = seedWhere(n + 1) { proc(it[0]) && !proc(it[n]) }
        val afterOnly = seedWhere(n + 1) { !proc(it[0]) && proc(it[n]) }
        val lost1 = hullLost(firstOnly)
        val lost2 = hullLost(afterOnly)
        clearRoom(room)
        check(lost1 == 1 && lost2 == 0) {
            "with $n crew in the room the hull lost $lost1 (Rock Plating procs on the first draw only) and $lost2 (only on draw ${n + 1}); " +
                "ShipManager::DamageArea (0x4a6100) draws each crew member's stun roll before Rock Plating's: 1 and 0"
        }
        return "crew before rock: $n crew, hull lost $lost1 and $lost2"
    }

    private fun ionArmourDraws(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val ship = state.player
        onlyAugments(state, ship)
        ship.rooms.forEach { it.updateCrewInRoom() }
        val room = ship.rooms.firstOrNull { it.system == null && it.crew.isEmpty() } ?: error("no empty room without a system")
        fun area(ion: Int): Int {
            clearRoom(room)
            return drawsOf { ship.damage(room, Damage().also { it.ionDamage = ion }) }
        }
        fun zoltan(): Int {
            ship.superShield = 4
            return drawsOf { ship.attackShields(Damage().also { it.ionDamage = 1 }, null) }
        }
        val plain = area(0)
        val ion = area(1)
        val superShield = zoltan()
        check(ion == plain && superShield == 0) {
            "without Reverse Ion Field an ion hit drew $ion times (the same hit without ion $plain) and an ion hit on the super shield " +
                "$superShield; ShipManager::DamageSystem (0x4a4ab0) and Shields::CollisionReal (0x6336f0) ask HasAugmentation first: $plain and 0"
        }
        onlyAugments(state, ship, AugmentBlueprint.ION_ARMOR)
        val armoured = area(1)
        val armouredShield = zoltan()
        clearRoom(room)
        check(armoured == plain + 1 && armouredShield == 1) {
            "with Reverse Ion Field an ion hit drew $armoured times and an ion hit on the super shield $armouredShield; one roll more each: ${plain + 1} and 1"
        }
        return "ion armour draws: $plain without ion, $ion with, ${armoured - ion} more with the augment, super shield $superShield/$armouredShield"
    }

    private fun systemNumbers(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val ship = state.player
        onlyAugments(state, ship)
        val room = ship.rooms.firstOrNull { it.system != null && it.system!!.energyLevels >= 2 } ?: error("no system room")
        val system = room.system!!
        clearRoom(room)
        val centre = room.pixelCentre
        val far = ConstPoint(centre.x + 200, centre.y + 200)
        ship.damageNumbers.clear()
        val before = system.damagedEnergyLevels
        ship.damage(room, Damage().also { it.pureSysDamage = 1; it.ionDamage = 1 }, far)
        val numbers = ship.damageNumbers.map { "(${it.x.toInt()}, ${it.y.toInt()})" }
        val atCentre = ship.damageNumbers.all { abs(it.y - (centre.y - 30)) < 0.5f && abs(it.x - centre.x) <= 10f }
        check(ship.damageNumbers.size == 2 && atCentre && system.damagedEnergyLevels == before + 1) {
            "a system and ion hit given the location (${far.x}, ${far.y}) showed $numbers and damaged ${system.codename} by " +
                "${system.damagedEnergyLevels - before}; ShipManager::DamageSystem (0x4a4ab0) shows the ion and system numbers at the room's " +
                "centre (${centre.x} +-10, ${centre.y - 30}) and damages the system by 1"
        }
        ship.damageNumbers.clear()
        return "system numbers: ${numbers.joinToString()} for the centre ${centre.x}, ${centre.y}"
    }

    private fun twoSystemsInARoom(main: MainGame, container: GameContainer): String {
        if (!HS.active) return "two systems in a room: Hyperspace only"
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val ship = state.player
        onlyAugments(state, ship)
        val shields = ship.shields ?: error("the fixture ship has no shields")
        check(shields.energyLevels >= 2) { "the shields have ${shields.energyLevels} levels" }
        val room = shields.room!!
        clearRoom(room)
        xyz.znix.xftl.hs.systems.HsSystemInstall.duplicate(ship, shields)
        val listed = HsShipLuaState.systemList(ship).count { it === shields }
        check(listed == 2) { "the shields are $listed times in vSystemList after a second AddSystem(0)" }
        val before = shields.damagedEnergyLevels
        ship.damageNumbers.clear()
        ship.damage(room, Damage().also { it.pureSysDamage = 1 })
        val taken = shields.damagedEnergyLevels - before
        val shown = ship.damageNumbers.size
        ship.damageNumbers.clear()
        check(taken == 2 && shown == 2) {
            "the shields, twice in vSystemList, took $taken damage from a 1-damage hit and showed $shown numbers; " +
                "ShipManager::DamageSystem (0x4a4ab0) damages every entry of the room: 2 and 2"
        }
        return "two systems in a room: shields listed twice took $taken, $shown numbers"
    }

    private fun breachedCell(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val ship = state.player
        val room = ship.rooms.firstOrNull { it.cellCount >= 2 } ?: error("no room of two cells or more")
        val cells = room.breaches.size
        clearRoom(room)
        room.spawnBreachAt(0)
        val breach = room.breaches[0] ?: error("no breach made")
        breach.health = 0.5f
        val seed = seedWhere(1) { it[0] % cells == 0 }
        BrowserRandom.restore(seed.toString())
        val n = drawsOf { room.spawnBreach() }
        val same = room.breaches[0] === breach
        val health = breach.health
        val count = room.breaches.count { it != null }
        clearRoom(room)
        check(n == 1 && same && health == 0.5f && count == 1) {
            "Ship::BreachRandomHull drawing the breached cell 0 of $cells: $n draws, the same breach $same, its health $health, $count breaches; " +
                "the original (0x493be0) skips a cell that needs repairing: 1 draw, the breach left at 0.5, alone"
        }
        return "breached cell: kept at $health"
    }

    private fun crystalBeforeLockdown(main: MainGame, container: GameContainer): String {
        val state = pirate(main, container)
        val ship = state.player
        onlyAugments(state, ship, AugmentBlueprint.CRYSTAL_SHARDS)
        val pct = (ship.getAugmentValue(AugmentBlueprint.CRYSTAL_SHARDS) * 100).toInt()
        check(pct in 1..99) { "Crystal Vengeance's chance $pct" }
        ship.rooms.forEach { it.updateCrewInRoom() }
        val room = ship.rooms.firstOrNull { it.crew.isEmpty() && it.doors.isNotEmpty() } ?: error("no empty room with doors")
        fun shard(r: Int) = r % 100 < pct
        fun shards() = ship.projectiles.filterIsInstance<VengeanceShardProjectile>()
        // the draws before the crystal roll: a hit from a seed without a shard for a long while, the roll its last draw
        val quiet = seedWhere(16) { d -> d.none { shard(it) } }
        clearRoom(room)
        BrowserRandom.restore(quiet.toString())
        val total = drawsOf { ship.damage(room, Damage.regular(1)) }
        check(shards().isEmpty() && total in 1..16) { "a hit from a seed without a shard in 16 draws drew $total times, ${shards().size} shards" }
        val k = total - 1
        val seed = seedWhere(k + 61) { d -> shard(d[k]) && (k + 1..k + 60).none { shard(d[it]) } }
        clearRoom(room)
        val hit = ConstPoint(room.offsetX + 5, room.offsetY + 5)
        BrowserRandom.restore(seed.toString())
        ship.damage(room, Damage.regular(1).also { it.lockdown = true }, hitPos = hit)
        val made = shards()
        val at = made.firstOrNull()?.position
        ship.projectiles.removeAll { it is VengeanceShardProjectile }
        clearRoom(room)
        check(made.size == 1 && at != null && abs(at.xf - hit.x) < 0.01f && abs(at.yf - hit.y) < 0.01f) {
            "a lockdown hit whose draw ${k + 1} (the crystal roll after $k) makes a shard and whose next 60 do not made ${made.size} shards" +
                (at?.let { " at (${it.xf}, ${it.yf})" } ?: "") + "; ShipManager::DamageArea (0x4a6100) rolls CheckCrystalAugment before " +
                "LockdownRoom, from the hit's location (${hit.x}, ${hit.y}): one there"
        }
        return "crystal before lockdown: roll at draw ${k + 1}, shard at (${hit.x}, ${hit.y})"
    }

    private fun eventDamage(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val ship = state.player
        onlyAugments(state, ship, AugmentBlueprint.ROCK_ARMOR, AugmentBlueprint.SYSTEM_CASING)
        val value = (ship.getAugmentValue(AugmentBlueprint.ROCK_ARMOR) * 100).toInt()
        val shields = ship.shields ?: error("the fixture ship has no shields")
        val room = shields.room!!
        clearRoom(room)
        val seed = seedWhere(1) { it[0] % 100 + 1 <= value }
        BrowserRandom.restore(seed.toString())
        ship.damageNumbers.clear()
        val hull = ship.health
        val damaged = shields.damagedEnergyLevels
        val nativeBefore = NativeRandom.snapshot()
        val n = drawsOf { state.applyEventDamage(EventHullDamage(1, "shields", true, false)) }
        val picks = NativeRandom.snapshot() != nativeBefore
        val lost = hull - ship.health
        val took = shields.damagedEnergyLevels - damaged
        val colours = ship.damageNumbers.map { rgb(it.colour) }
        ship.damageNumbers.clear()
        val fires = lit(room).size
        clearRoom(room)
        val want = 2 * minOf(2, room.cellCount) + (if (HS.active) 2 else 0)
        check(lost == 1 && took == 1 && n == want && !picks && colours == listOf(rgb(xyz.znix.xftl.Constants.DAMAGE_COLOUR_SYSTEM)) && fires in 1..2) {
            "a 1-damage event on the shields with Rock Plating and System Casing (a seed whose first draw procs the plating): hull lost $lost, " +
                "shields $took, $n combat draws, generation draws $picks, numbers $colours, $fires fires; the event damage (0x612d90) is " +
                "DamageHull and DamageSystem (no plating, casing, crew, fire or breach rolls): 1, 1, $want draws (the fire's cells" +
                (if (HS.active) " and the two resist rolls" else "") + "), none, one system number"
        }
        return "event damage: hull $lost, shields $took, $n draws, $fires fires"
    }

    private fun hsEventDamage(main: MainGame, container: GameContainer): String {
        if (!HS.active) return "hs event damage: Hyperspace only"
        val state = pirate(main, container)
        val enemy = state.enemy ?: error("no pirate")
        onlyAugments(state, enemy)
        enemy.rooms.forEach { it.updateCrewInRoom(); clearRoom(it) }

        // a fire in a random room (19): StartInRoom(room, 2) after DamageSystem's two resist rolls
        val nativeBefore = NativeRandom.snapshot()
        val pickRoom = NativeRandom.isolated { NativeRandom.restore(nativeBefore); NativeRandom.next31() % enemy.rooms.size }
        val room = enemy.rooms[pickRoom]
        val w = room.width
        val h = room.height
        fun cell(x: Int, y: Int) = (y % h) * w + x % w
        val seed = seedWhere(6) { d -> room.cellCount < 2 || cell(d[2], d[3]) != cell(d[4], d[5]) }
        val d = firstDraws(seed, 6)
        BrowserRandom.restore(seed.toString())
        val n = drawsOf { HsEventEffects.damageEnemy(state, HsEventDamage(19, 1, 1, "room")) }
        val fires = lit(room)
        enemy.rooms.forEach { clearRoom(it) }
        val want = if (room.cellCount < 2) setOf(cell(d[2], d[3])) else setOf(cell(d[2], d[3]), cell(d[4], d[5]))
        check(fires == want && n == 2 + 2 * minOf(2, room.cellCount)) {
            "an enemy event fire in room ${room.id} lit $fires in $n draws; EventDamageEnemy calls DamageSystem (two resist rolls) and " +
                "ShipManager::StartFire (0x4a1ef0: StartInRoom(room, 2)): $want in ${2 + 2 * minOf(2, room.cellCount)}"
        }

        // effect 8: AddDamage and its number
        val weapons = enemy.weapons ?: error("the pirate has no weapons")
        enemy.damageNumbers.clear()
        val before = weapons.damagedEnergyLevels
        HsEventEffects.damageEnemy(state, HsEventDamage(3, 1, 8 or 16, "weapons"))
        val colours = enemy.damageNumbers.map { rgb(it.colour) }
        enemy.damageNumbers.clear()
        check(weapons.damagedEnergyLevels == before + 1 && colours == listOf(rgb(Colour(255, 100, 100)))) {
            "effect 8 on the weapons: damage ${weapons.damagedEnergyLevels - before}, numbers $colours; AddDamage and one number in (255, 100, 100)"
        }

        // "random" (18): vSystemList[random32() % size]
        val list = HsShipLuaState.systemList(enemy).toList()
        val byRoom = enemy.systems
        val differ = list.indices.firstOrNull { list[it] !== byRoom.getOrNull(it) }
        var random = "the pirate's vSystemList is in room order"
        if (differ != null) {
            var s = 1
            while (NativeRandom.isolated { NativeRandom.seed(s); NativeRandom.next31() % list.size } != differ) s++
            NativeRandom.seed(s)
            val target = list[differ]
            val other = byRoom[differ]
            val t0 = target.damagedEnergyLevels
            val o0 = other.damagedEnergyLevels
            HsEventEffects.damageEnemy(state, HsEventDamage(18, 1, 16, "random"))
            val tookTarget = target.damagedEnergyLevels - t0
            val tookOther = other.damagedEnergyLevels - o0
            check(tookTarget == 1 && (other === target || tookOther == 0)) {
                "a random system pick at index $differ damaged ${target.codename} by $tookTarget and ${other.codename} by $tookOther; " +
                    "EventDamageEnemy picks vSystemList[random32() % size]: ${target.codename}"
            }
            random = "a random pick at $differ hit ${target.codename}"
        }
        return "hs event damage: fires $fires in $n draws, effect 8 numbers $colours, $random"
    }

    private fun ionThroughShields(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val ship = state.player
        onlyAugments(state, ship, AugmentBlueprint.ROCK_ARMOR)
        val shields = ship.shields ?: error("the fixture ship has no shields")
        val room = shields.room!!
        ship.rooms.forEach { it.updateCrewInRoom() }
        clearRoom(room)
        val n = room.crew.size
        ship.nativeLastDamage = 3
        ship.damageNumbers.clear()
        val draws = drawsOf { ship.attackShieldsIon(Damage().also { it.ionDamage = 1 }) }
        val last = ship.nativeLastDamage
        val ionised = shields.ionPowerLimit != null
        val fires = lit(room).size
        val breaches = room.breaches.count { it != null }
        val numbers = ship.damageNumbers.map { rgb(it.colour) }
        ship.damageNumbers.clear()
        clearRoom(room)
        val want = n + (if (HS.active) 2 else 0)
        check(draws == want && last == 3 && ionised && fires == 0 && breaches == 0 && numbers == listOf(rgb(xyz.znix.xftl.Constants.DAMAGE_COLOUR_ION))) {
            "an ion hit through the shields (Rock Plating fitted, $n crew in the room) drew $draws times, left iLastDamage $last, ionised " +
                "the shields $ionised, numbers $numbers; ShipManager::CollisionMoving (0x4a5250) calls DamageSystem and DamageCrew, not " +
                "DamageArea (no plating, fire, breach or casing roll): $want draws (" + (if (HS.active) "the two resist rolls and " else "") +
                "a stun roll per crew member), iLastDamage 3, the shields ionised, one ion number"
        }
        return "ion through shields: $draws draws with $n crew, iLastDamage kept"
    }
}
