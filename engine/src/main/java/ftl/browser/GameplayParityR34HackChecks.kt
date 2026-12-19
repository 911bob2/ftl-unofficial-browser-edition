package ftl.browser

import org.jdom2.Element
import xyz.znix.xftl.LazyShipBlueprint
import xyz.znix.xftl.Ship
import xyz.znix.xftl.ai.ShipAI
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.systems.HsTemporal
import xyz.znix.xftl.hs.systems.Temporal
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.shipgen.EnemyShipSpec
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.MindControl
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.AbstractWeaponInstance
import kotlin.random.Random

/**
 * The enemy AI's own draws on the combat stream (CombatAI::OnLoop 1.6.14 0x62c510, 1.6.9 0x606c80,
 * and the end of ShipAI::OnLoop 0x625c50). Every pick there is `random32() % n`: one draw also for n = 1, the low bits
 * for a power of two (Kotlin's nextInt(n) would draw nothing for n = 1 and take the top bits for a power of two).
 *
 * A. The hacking probe's target (hackTarget). CombatAI::OnLoop draws random32() % 16 until ShipManager::HasSystem
 *    (0x49e8c0) is true on the target, then calls StartHacking with GetSystem (0x49e7c0) of that id, every frame the
 *    probe is not out and a drone part is left.
 *    Checked against the Kestrel (8 of the 16 ids) from a pirate with a hacking system: from a seed whose first draw
 *    is an id the Kestrel lacks, the frame draws until an id it has, on the combat stream only, and queues that
 *    system; from a seed whose first draw is accepted it draws once and queues GetSystem(r % 16).
 * B. Mind control (mindControlPick). CombatAI::UpdateMindControl (0x62ad50) takes crew[random32() % count]. Checked
 *    with one crew member left aboard the Kestrel (one draw) and with two in different rooms from
 *    a seed whose low and top bits disagree (the low bit's crew member's room is the one queued).
 * C. The cloak coin (cloakCoin). ShipManager::CanCloak (0x49bbd0, 0x62ee30) is a cloaking system neither locked nor
 *    on; SetCloaked(true) (0x62ee60) starts it only when it works, and firingWhileCloaked = ~random32() & 1 is drawn
 *    either way. Checked: a destroyed cloaking
 *    system (not locked) draws once a frame and stays off; a powered one starts and sets the flag to (r & 1) == 0
 *    from a seed whose top bit says otherwise.
 * D. A volley (volleyDraws). After a weapon fires, ProjectileFactory::SelectChargeGoal (0x40cc10) draws random32() %
 *    chargeLevels + 1, also for a single charge level. 0x62c000 draws the early-fire
 *    roll only for a partly charged multi-level weapon and the room after the system pick (0x62b200) every time;
 *    Hyperspace's CombatAI::UpdateWeapons rewrite (CustomWeapons.cpp) draws the roll for every weapon that reaches it
 *    and the room (GetRandomRoomCenter) only when the system pick found no system. Checked: a Basic Laser volley of an
 *    AI given its own recorded stream draws exactly the model's values (the system pick's, the room, ProjectileFactory::
 *    Fire's entry angle (0x40d9a0), the goal; with Hyperspace the roll first and no room after a chosen system), from
 *    seeds that do and do not choose a system.
 * E. The first goal (constructionGoal). ProjectileFactory's constructor (0x40bff0) draws goalChargeLevel, random32()
 *    % chargeLevels + 1, on the stream that builds the weapon, and the AI starts from it.
 *    Checked: a multi-level weapon added to the pirate gets the
 *    goal from the generation stream's draw, and the AI holds it at one charge below that goal without drawing.
 * F. The temporal pick (temporalPick, Hyperspace). TemporalSystem_Wrapper::AISelectTarget (TemporalSystem.cpp) takes
 *    targets[random32() % size]. Checked with a single target (an own system room with two fires): one draw,
 *    that room queued to slow down.
 * G. Order (order, Hyperspace). Hyperspace's temporal hook runs at the end of CombatAI::OnLoop, UpdateMindControl at
 *    the end of ShipAI::OnLoop after the escape countdown. Checked
 *    on a ship with both systems: the temporal pick takes the frame's first draw and the mind control pick the second
 *    (a seed whose two draws pick different crew), when the loaded data has a ship listing both.
 */
internal object GameplayParityR34HackChecks {
    private const val MASK = (1L shl 48) - 1

    /** CombatAI's priority vector (+0x20) for Easy and Normal: shields, engines, weapons, oxygen, drones. */
    private val PRIORITY = intArrayOf(0, 1, 3, 2, 4)

    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val stream = BrowserRandom.nativeStream
        // one seed for every run: the fixture's draws (the pirate, the crew) are the same each time
        BrowserRandom.restore("3435")
        NativeRandom.restore("3435")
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
            case("hack target") { hackTarget(main, container) }
            case("mind control pick") { mindControlPick(main, container) }
            case("cloak coin") { cloakCoin(main, container) }
            case("volley draws") { volleyDraws(main, container) }
            case("construction goal") { constructionGoal(main, container) }
            if (HS.active) {
                case("temporal pick") { temporalPick(main, container) }
                case("order") { order(main, container) }
            }
        } finally {
            BrowserRandom.nativeStream = stream
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "enemy ai draws ok: " + results.joinToString("; ")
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

    /** The combat stream's LCG from a [BrowserRandom.restore] value: [next] is random32() (nextBits(31)). */
    private class Lcg(seed: Long) {
        var s = seed and MASK
        fun next(): Int { s = (s * 0x5DEECE66DL + 11) and MASK; return (s ushr 17).toInt() }
        /** Kotlin's nextBits([bits]) of the state the last [next] left: the top bits. */
        fun top(bits: Int): Int = (s ushr (48 - bits)).toInt()
    }

    /** The combat stream's generator as an AI's own random source, keeping every random32() it gave. */
    private class Rec(seed: Long) : Random() {
        private var s = seed and MASK
        val values = ArrayList<Int>()
        override fun nextBits(bitCount: Int): Int {
            if (bitCount == 0) return 0
            s = (s * 0x5DEECE66DL + 11) and MASK
            values += (s ushr 17).toInt()
            return (s ushr (48 - bitCount)).toInt()
        }
    }

    /** The first seed (1, 2, ...) whose first [count] random32() values [ok] accepts. */
    private fun seedWhere(count: Int, what: String, ok: (List<Int>) -> Boolean): Long {
        for (seed in 1L..200_000L) {
            val l = Lcg(seed)
            if (ok(List(count) { l.next() })) return seed
        }
        error("no seed in 200000 where $what")
    }

    /** The systems that draw in the AI pass, other than [keep], locked or idle: no draw comes from them. */
    private fun quiet(enemy: Ship, keep: String) {
        if (keep != "hacking") enemy.dronesCount = 0
        if (keep != "cloaking") enemy.cloaking?.lockUnits(8)
        if (keep != "mind") enemy.mindControl?.lockUnits(8)
        if (keep != "temporal") enemy.systems.forEach { if (it is Temporal) it.lockUnits(8) }
    }

    /**
     * A pirate with a [type] system: the generator's when one of 300 seeds has it, else one with a slot for it where
     * the system is installed.
     */
    private fun pirateWith(state: InGameState, from: Int, type: String, has: (Ship) -> Boolean): Ship {
        val bp = state.eventManager.getShip("PIRATE")
        var slotted = -1
        for (seed in from until from + 300) {
            state.debugSpawnShip(bp, Difficulty.NORMAL, 5, seed)
            val e = state.enemy!!
            if (has(e)) return e
            if (slotted < 0 && e.systemSlots.any { it.system.type == type }) slotted = seed
        }
        check(slotted >= 0) { "no pirate with a $type system or a slot for one in 300 seeds" }
        state.debugSpawnShip(bp, Difficulty.NORMAL, 5, slotted)
        val e = state.enemy!!
        e.systemSlots.first { it.system.type == type }.let { it.room.setSystem(it) }
        check(has(e)) { "the $type system did not install on the pirate" }
        return e
    }

    private fun power(enemy: Ship) {
        enemy.purchasedReactorPower = maxOf(enemy.purchasedReactorPower, 30)
        enemy.updateAvailablePower()
    }

    private fun hackTarget(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        val enemy = pirateWith(state, 3500, "hacking") { it.hacking != null }
        state.debugFlags.noEnemyFire.set = true
        quiet(enemy, "hacking")
        enemy.dronesCount = 5
        val hacking = enemy.hacking!!
        check(!hacking.droneLaunched && ShipAI.hackingAllowed(enemy, player)) { "fixture: the pirate cannot send a probe" }
        val ids = (0 until 16).filter { BrowserEnemyTargeting.system(player, it) != null }
        check(ids.size in 2..15) { "fixture: the Kestrel has the ids $ids" }
        val ai = ShipAI(enemy, player)

        // The model: random32() % 16 until the Kestrel has that id.
        fun model(seed: Long): Pair<Int, Int> {
            val l = Lcg(seed)
            var n = 0
            while (true) {
                n++
                val id = l.next() % 16
                if (id in ids) return Pair(n, id)
            }
        }
        val redraw = seedWhere(1, "the first draw is an id the Kestrel lacks") { it[0] % 16 !in ids }
        val first = seedWhere(1, "the first draw is an id the Kestrel has") { it[0] % 16 in ids }
        val seen = ArrayList<String>()
        for (seed in listOf(redraw, first)) {
            val (n, id) = model(seed)
            BrowserRandom.restore(seed.toString())
            val native = NativeRandom.snapshot()
            val before = BrowserRandom.snapshot()
            ai.update(0f)
            val got = draws(before, BrowserRandom.snapshot())
            check(NativeRandom.snapshot() == native) { "the AI pass drew on the generation stream" }
            check(got == n) {
                "seed $seed: the probe's target took $got draws; CombatAI::OnLoop (0x62c510) draws random32() % 16 until " +
                    "the target has that id: $n draws, id $id"
            }
            val want = BrowserEnemyTargeting.system(player, id)
            check(hacking.hsQueuedSystem === want) {
                "seed $seed: the probe was sent at ${hacking.hsQueuedSystem?.codename}, not GetSystem($id) ${want?.codename}"
            }
            check(!hacking.droneLaunched) { "fixture: the probe left during the AI pass" }
            seen += "$n draws id $id"
        }
        return "hack target: ${seen.joinToString(", ")}"
    }

    private fun mindControlPick(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        val enemy = pirateWith(state, 3600, "mind") { it.mindControl != null }
        state.debugFlags.noEnemyFire.set = true
        quiet(enemy, "mind")
        val mind: MindControl = powerMind(enemy)

        // Two of the Kestrel's crew in different rooms stay aboard.
        val crew = player.crew.filterIsInstance<LivingCrew>()
        val a = crew.first()
        val b = crew.firstOrNull { it.room !== a.room } ?: error("fixture: the Kestrel's crew share one room")
        player.crew.toList().forEach { if (it !== a && it !== b) it.removeFromShip() }

        fun picked(): Room? {
            if (HS.active) return player.rooms.getOrNull(mind.hsQueuedTarget)
            mind.update(0f)
            return mind.controlledCrew?.room
        }

        // two candidates: crew[random32() % 2], the low bit
        val two = seedWhere(1, "the low and top bits of the first draw differ") { v -> (v[0] and 1) != ((v[0] ushr 30) and 1) }
        val rec2 = Rec(two)
        ShipAI(enemy, player, rec2).update(0f)
        check(rec2.values.size == 1) { "two candidates: the mind control pick drew ${rec2.values.size} times, not once" }
        val candidates = listOf(a, b)
        val want = candidates[rec2.values[0] % 2]
        val room = picked()
        check(room === want.room) {
            "two candidates: queued room ${room?.id}, not crew[random32() % 2]'s room ${want.room.id} (0x62ad50)"
        }

        // one candidate: still one draw
        b.removeFromShip()
        val enemy1 = pirateWith(state, 3600, "mind") { it.mindControl != null }
        quiet(enemy1, "mind")
        powerMind(enemy1)
        val rec1 = Rec(7)
        ShipAI(enemy1, player, rec1).update(0f)
        check(rec1.values.size == 1) {
            "one candidate: the mind control pick drew ${rec1.values.size} times; UpdateMindControl draws random32() % 1"
        }
        return "mind control pick: one draw for one or two crew, the low bit"
    }

    /** The pirate's mind control system with a bar of power, ready (the AI's power pass leaves it so). */
    private fun powerMind(enemy: Ship): MindControl {
        power(enemy)
        val mind = enemy.mindControl!!
        if (mind.powerSelected == 0) mind.increasePower()
        enemy.updateAvailablePower()
        check(mind.ready) { "fixture: the pirate's mind control is not ready (power ${mind.powerSelected}, locked ${mind.isPowerLocked})" }
        return mind
    }

    private fun cloakCoin(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        val enemy = pirateWith(state, 3700, "cloaking") { it.cloaking != null }
        state.debugFlags.noEnemyFire.set = true
        quiet(enemy, "cloaking")
        power(enemy)
        val cloak = enemy.cloaking!!

        // a powered cloak starts: one draw, the flag is ~random32() & 1
        val seed = seedWhere(1, "the top bit and the inverted low bit of the first draw disagree") { v ->
            ((v[0] and 1) == 0) != (((v[0] ushr 30) and 1) != 0)
        }
        val rec = Rec(seed)
        val ai = ShipAI(enemy, player, rec)
        ai.update(0f)
        check(cloak.active) { "fixture: the pirate's cloak did not start (power ${cloak.powerSupplied})" }
        check(rec.values.size == 1) { "the cloak start drew ${rec.values.size} times, not once" }
        check(ai.fireWhileCloaked == ((rec.values[0] and 1) == 0)) {
            "firingWhileCloaked ${ai.fireWhileCloaked} from ${rec.values[0]}; 0x62c510 sets it to ~random32() & 1"
        }

        // destroyed, not locked: CanCloak holds, SetCloaked fails, the coin is drawn each frame
        val enemy2 = pirateWith(state, 3700, "cloaking") { it.cloaking != null }
        quiet(enemy2, "cloaking")
        val cloak2 = enemy2.cloaking!!
        cloak2.dealDamage(cloak2.energyLevels, 0)
        check(cloak2.broken && !cloak2.isPowerLocked && !cloak2.active) { "fixture: the cloak is not destroyed and unlocked" }
        val rec2 = Rec(11)
        val ai2 = ShipAI(enemy2, player, rec2)
        repeat(3) { ai2.update(0f) }
        check(!cloak2.active) { "a destroyed cloak started" }
        check(rec2.values.size == 3) {
            "a destroyed, unlocked cloak drew ${rec2.values.size} times in 3 frames; ShipManager::CanCloak holds, so the " +
                "coin is drawn each frame (0x62c510)"
        }
        return "cloak coin: ~r & 1 at the start, one draw a frame for a destroyed cloak"
    }

    /**
     * A pirate with [bp] in its first weapon slot ([add]: through Ship.addBlueprint, as an event or a store adds one),
     * charged, its other weapons emptied of charge so that none of them gets to aim.
     */
    private fun armed(
        state: InGameState, from: Int, bp: AbstractWeaponBlueprint, add: Boolean, nativeSeed: Long = 0L,
    ): Pair<Ship, AbstractWeaponInstance> {
        val enemy = pirateWith(state, from, "weapons") { it.weapons != null && it.hardpoints.isNotEmpty() }
        quiet(enemy, "")
        power(enemy)
        enemy.hardpoints[0].weapon = null
        val weapon = if (add) {
            NativeRandom.restore(nativeSeed.toString())
            check(enemy.addBlueprint(bp, false)) { "fixture: ${bp.name} not added" }
            enemy.hardpoints[0].weapon ?: error("fixture: ${bp.name} not in the first weapon slot")
        } else {
            bp.buildInstance(enemy).also { enemy.hardpoints[0].weapon = it }
        }
        for (hp in enemy.hardpoints) hp.weapon?.let { if (it !== weapon) { it.timeCharged = 0f; it.extraCharges = 0 } }
        weapon.timeCharged = weapon.chargeTime
        return Pair(enemy, weapon)
    }

    private fun volleyDraws(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        val difficulty = state.difficulty
        check(difficulty != Difficulty.HARD) { "fixture: hard difficulty" }
        val threshold = if (difficulty == Difficulty.EASY) 20 else 33
        val laser = state.blueprintManager.getOrNull("LASER_BURST_1") as? AbstractWeaponBlueprint
            ?: error("no LASER_BURST_1 blueprint")
        val hs = HS.active
        val start = if (hs) 1 else 0

        /** The values one Basic Laser volley draws, from the front of [v]: the model's count, and whether a system was chosen. */
        fun model(v: List<Int>): Pair<Int, Boolean> {
            var i = start
            var chosen = false
            if (v[i++] % 100 < threshold) chosen = BrowserEnemyTargeting.system(player, PRIORITY[v[i++] % PRIORITY.size]) != null
            if (!(hs && chosen)) i++ // the room
            return Pair(i + 2, chosen) // ProjectileFactory::Fire's entry angle, and the goal
        }

        val seen = ArrayList<String>()
        for (wantChosen in listOf(true, false)) {
            val seed = seedWhere(6, "a volley ${if (wantChosen) "chooses" else "does not choose"} a system") { model(it).second == wantChosen }
            val (enemy, weapon) = armed(state, 3800, laser, false)
            check(weapon.maxTotalCharges == 1) { "fixture: LASER_BURST_1 has ${weapon.maxTotalCharges} charge levels" }
            val rec = Rec(seed)
            val ai = ShipAI(enemy, player, rec)
            ai.update(0f)
            check(weapon.isPowered) { "fixture: the Basic Laser is not powered" }
            check(rec.values.isEmpty()) { "fixture: the settling frame drew ${rec.values.size} times" }
            state.debugFlags.noEnemyFire.set = false
            check(weapon.totalReadyCharges == 1) { "fixture: the Basic Laser is not charged" }
            ai.update(0f)
            state.debugFlags.noEnemyFire.set = true
            check(weapon.totalReadyCharges == 0 || weapon.isFiring) { "fixture: the Basic Laser did not fire" }
            val (want, chosen) = model(rec.values + List(6) { 0 })
            check(rec.values.size == want) {
                "seed $seed: a Basic Laser volley drew ${rec.values.size} times, the model $want (" +
                    (if (hs) "the early-fire roll, " else "") + "the system pick, " +
                    (if (hs && chosen) "no room after a system, " else "the room, ") + "Fire's entry angle, SelectChargeGoal's draw)"
            }
            check(ai.chargeGoalOf(weapon) == 1) { "the Basic Laser's goal is ${ai.chargeGoalOf(weapon)}" }
            seen += "$want draws (${if (chosen) "system" else "room"})"
        }
        return "volley draws: ${seen.joinToString(", ")}"
    }

    private fun constructionGoal(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        val bp = state.blueprintManager.blueprints.values.filterIsInstance<AbstractWeaponBlueprint>()
            .filter { (it.chargeLevels ?: 1) >= 2 && it.power in 1..3 && it.missilesUsed == 0 }
            .minByOrNull { it.name } ?: error("no weapon with charge levels in the data")
        val levels = bp.chargeLevels!!
        // a generation-stream seed whose first draw gives a goal of two or more
        var nativeSeed = -1L
        for (s in 1L..10_000L) {
            NativeRandom.restore(s.toString())
            if (NativeRandom.isolated { NativeRandom.next31() } % levels + 1 >= 2) { nativeSeed = s; break }
        }
        check(nativeSeed > 0) { "no generation seed for a goal of 2 or more" }
        NativeRandom.restore(nativeSeed.toString())
        val first = NativeRandom.isolated { NativeRandom.next31() }
        val (enemy, weapon) = armed(state, 3900, bp, true, nativeSeed)
        val want = first % levels + 1
        check(weapon.constructionChargeGoal == want) {
            "${bp.name}: the built goal is ${weapon.constructionChargeGoal}, not the constructor's random32() % $levels + 1 = $want (0x40bff0)"
        }
        val rec = Rec(5)
        val ai = ShipAI(enemy, player, rec)
        ai.update(0f)
        check(weapon.isPowered) { "fixture: ${bp.name} is not powered" }
        state.debugFlags.noEnemyFire.set = false
        check(weapon.totalReadyCharges == 1) { "fixture: ${bp.name} has ${weapon.totalReadyCharges} charges ready" }
        ai.update(0f)
        state.debugFlags.noEnemyFire.set = true
        check(ai.chargeGoalOf(weapon) == want) { "${bp.name}: the AI's goal is ${ai.chargeGoalOf(weapon)}, not the built $want" }
        check(rec.values.isEmpty()) {
            "${bp.name}: one charge below its built goal the AI drew ${rec.values.size} times; the goal comes from the " +
                "constructor, CombatAI draws no goal before the first volley"
        }
        check(weapon.totalReadyCharges == 1 && !weapon.isFiring) { "${bp.name} fired below its goal" }
        return "construction goal: ${bp.name} $want of $levels"
    }

    /** An enemy built from the blueprint [name] (an auto-blueprint, as the temporal checks spawn one). */
    private fun spawnBlueprint(state: InGameState, name: String, seed: Int): Ship {
        val elem = Element("ship")
        elem.setAttribute("name", "PROBE_$name")
        elem.setAttribute("auto_blueprint", name)
        state.debugSpawnShip(EnemyShipSpec(elem, state.blueprintManager, state.eventManager), Difficulty.NORMAL, 4, seed)
        return state.enemy ?: error("no enemy from $name")
    }

    private fun temporalOf(ship: Ship): Temporal? = ship.systems.firstOrNull { it is Temporal } as Temporal?

    private fun install(ship: Ship, type: String): Boolean {
        val slot = ship.systemSlots.firstOrNull { it.system.type == type } ?: return false
        slot.room.setSystem(slot)
        return true
    }

    /** One own system room of [enemy] (not [except]'s) set with two fires and nobody in it: the temporal AI's only target. */
    private fun fireRoom(enemy: Ship, vararg except: Room?): Room {
        val room = enemy.rooms.firstOrNull { r ->
            r.system != null && r.cellCount >= 2 && r.crew.isEmpty() && except.none { it === r } && r.system!!.let { !it.broken }
        } ?: error("fixture: no empty system room of two cells")
        room.spawnFireAt(0)
        room.spawnFireAt(1)
        return room
    }

    private fun temporalPick(main: MainGame, container: GameContainer): String {
        val names = main.gameContent.blueprintManager.blueprints.values.filterIsInstance<LazyShipBlueprint>()
            .filter { it.listsSystem("temporal") && !it.name.startsWith("PLAYER_SHIP_") }.map { it.name }.sorted()
        if (names.isEmpty()) return "temporal pick: no enemy ship lists the system"
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        var enemy: Ship? = null
        for ((i, name) in names.withIndex()) {
            val e = spawnBlueprint(state, name, 4100 + i)
            if (temporalOf(e) != null || install(e, "temporal")) { enemy = e; break }
        }
        val ship = enemy ?: error("no enemy built with the temporal system")
        state.debugFlags.noEnemyFire.set = true
        quiet(ship, "temporal")
        power(ship)
        val t = temporalOf(ship)!!
        val settle = Rec(3)
        ShipAI(ship, player, settle).update(0f)
        check(t.isReady) { "fixture: the temporal system is not ready (power ${t.powerSupplied})" }
        val room = fireRoom(ship, t.room)
        val rec = Rec(13)
        HsTemporal.aiUpdate(ship, player, rec)
        check(rec.values.size == 1) {
            "one target: the temporal pick drew ${rec.values.size} times; AISelectTarget draws random32() % 1"
        }
        check(t.queuedRoom === room && !t.queuedSpeedUp) {
            "one target: queued ${t.queuedRoom?.id} speed-up ${t.queuedSpeedUp}, not room ${room.id} slowed"
        }
        return "temporal pick: one draw for one target"
    }

    private fun order(main: MainGame, container: GameContainer): String {
        val names = main.gameContent.blueprintManager.blueprints.values.filterIsInstance<LazyShipBlueprint>()
            .filter { it.listsSystem("temporal") && it.listsSystem("mind") && !it.name.startsWith("PLAYER_SHIP_") }
            .map { it.name }.sorted()
        if (names.isEmpty()) return "order: no enemy ship lists both temporal and mind control"
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        var enemy: Ship? = null
        for ((i, name) in names.withIndex()) {
            val e = spawnBlueprint(state, name, 4200 + i)
            if ((temporalOf(e) != null || install(e, "temporal")) && (e.mindControl != null || install(e, "mind"))) { enemy = e; break }
        }
        val ship = enemy ?: error("no enemy built with both systems")
        state.debugFlags.noEnemyFire.set = true
        ship.dronesCount = 0
        ship.cloaking?.lockUnits(8)
        power(ship)
        val t = temporalOf(ship)!!
        val mind = ship.mindControl!!

        val crew = player.crew.filterIsInstance<LivingCrew>()
        val a = crew.first()
        val b = crew.firstOrNull { it.room !== a.room } ?: error("fixture: the Kestrel's crew share one room")
        player.crew.toList().forEach { if (it !== a && it !== b) it.removeFromShip() }

        // the settling frame may already pick: let it, then clear both picks
        val settle = Rec(3)
        val ai0 = ShipAI(ship, player, settle)
        ai0.update(0f)
        mind.hsQueuedTarget = -1
        check(t.isReady && mind.ready) { "fixture: temporal ready ${t.isReady}, mind control ready ${mind.ready}" }
        fireRoom(ship, t.room, mind.room)

        // the temporal pick (one target) first, the mind control pick second; a seed whose two draws pick different crew
        val seed = seedWhere(2, "the first two draws differ in the low bit") { v -> (v[0] and 1) != (v[1] and 1) }
        val rec = Rec(seed)
        ShipAI(ship, player, rec).update(0f)
        check(rec.values.size == 2) { "the frame drew ${rec.values.size} times, not twice (the temporal and the mind control pick)" }
        val want = listOf(a, b)[rec.values[1] % 2]
        val got = player.rooms.getOrNull(mind.hsQueuedTarget)
        check(got === want.room) {
            "the mind control pick queued room ${got?.id}, not the second draw's ${want.room.id}: UpdateMindControl comes after " +
                "the temporal hook (end of CombatAI::OnLoop) and the escape countdown"
        }
        check(t.queuedRoom != null) { "the temporal system queued nothing" }
        return "order: temporal before mind control"
    }
}
