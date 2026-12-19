package ftl.browser

import xyz.znix.xftl.Ship
import xyz.znix.xftl.ai.ShipAI
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.systems.HsArtillery
import xyz.znix.xftl.hs.systems.Temporal
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.SelectedTarget
import xyz.znix.xftl.weapons.AbstractProjectileWeaponInstance
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.AbstractWeaponInstance
import xyz.znix.xftl.weapons.BeamBlueprint
import xyz.znix.xftl.weapons.BombBlueprint
import xyz.znix.xftl.weapons.FlakBlueprint
import xyz.znix.xftl.weapons.IRoomTargetingWeapon
import kotlin.math.abs
import kotlin.random.Random

/**
 * A weapon's own draws on the combat stream when it is aimed and fired.
 *
 * A. The player's aim (playerAim, beamAim). ProjectileFactory::Fire (1.6.14 0x40d9a0) sets currentEntryAngle (+0x13c)
 *    to random32() % 360 for every weapon given targets, beams and bombs too. The player's click is that call
 *    (CombatControl::SelectTarget -> WeaponControl::Fire 0x56bd40); the volley later fires from the targets
 *    (ProjectileFactory::Update 0x40dc80) without drawing, and autofire's next volleys refill them from lastTargets,
 *    without Fire either.
 *    Checked: a Defense Laser's aim draws once and takes r % 360,
 *    its volley and autofire's next one draw nothing for it and fly at that angle (with Hyperspace, whose Update builds
 *    the volley's projectiles at once, only their Projectile::Initialize sound names); a Mini Beam's aim draws once.
 * B. The enemy's volley (aiFire). CombatAI::UpdateWeapons (0x62c000, Hyperspace's rewrite too) calls Fire with the
 *    aim points, then SelectChargeGoal: the entry angle is drawn between the points and the goal, for a beam and a
 *    bomb as for a laser. Checked: an AI given its own recorded stream draws the system pick's values and the room for
 *    every aim point, the angle, the goal (with Hyperspace the early-fire roll first), and keeps the angle.
 * C. The artillery (artillery, artilleryAim). ArtillerySystem::OnLoop (0x634f20) picks its points and calls Fire: one
 *    draw after the picks. Hyperspace's targetable
 *    artillery is aimed through WeaponControl (CombatControl::ArmArtillery), so the click draws. Checked: a laser, a
 *    flak and a bomb fired as artillery take the draw after their picks; the Federation cruiser's beam artillery the
 *    one after its room; with Hyperspace an aim given to the artillery draws once.
 * D. The Explosive Replicator (replicator, without Hyperspace). ProjectileFactory::SpendMissiles (0x40d4d0) draws only
 *    for a ship with the augment (HasEquipment 0x46d350) and keeps the missile when random32() & 1 is 0.
 *    Checked: no draw without it;
 *    with it one draw, the low bit deciding, from seeds whose top bit says otherwise.
 * E. Hard's random system (hardSystemList). The CombatAI system pick (0x62b200) on Hard indexes GetSystemList (0x49e1d0,
 *    a copy of vSystemList): the blueprint's systemList order (CreateSystems 0x4a96f0), a system added later at the
 *    end (AddSystem 0x4a8370); after a load the ones added during the run follow in id order (the load, 0x4b22f0,
 *    adds them id by id). Checked on the Kestrel, whose two orders differ,
 *    with a system installed afterwards, and on a ship listing two later systems against their id order, reloaded.
 * F. A volley still leaving (aiLeaving, artilleryLeaving, without Hyperspace). ProjectileFactory::Update (0x40dc80)
 *    takes one target a frame and resets the charge level only when the last is gone, so on the shots - 1 frames after
 *    a volley CombatAI::UpdateWeapons finds the weapon ready again: the system pick and the room for every point, Fire
 *    returning at once (no angle), SelectChargeGoal; ArtillerySystem::OnLoop picks its points again. A recorded run of
 *    the original shows it for the Impossible Pirate's two-shot weapons (one more aim, no Fire draw, between the two
 *    shots).
 *    Checked: a Dual Shot Laser's (LASER_BURST_2) volley from an AI with its own recorded
 *    stream, and the flagship's three-shot laser artillery on the Federation cruiser; with Hyperspace (its Update takes
 *    the volley at once) nothing is drawn on those frames.
 */
internal object GameplayParityR34FireChecks {
    private const val MASK = (1L shl 48) - 1

    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val stream = BrowserRandom.nativeStream
        BrowserRandom.restore("3436")
        NativeRandom.restore("3436")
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
            case("player aim") { playerAim(main, container) }
            case("beam aim") { beamAim(main, container) }
            case("ai fire") { aiFire(main, container) }
            case("ai leaving") { aiLeaving(main, container) }
            case("artillery leaving") { artilleryLeaving(main, container) }
            case("artillery") { artillery(main, container) }
            if (HS.active) case("artillery aim") { artilleryAim(main, container) }
            else case("replicator") { replicator(main, container) }
            case("hard system list") { hardSystemList(main, container) }
            case("system list after a load") { systemListAfterLoad(main, container) }
        } finally {
            BrowserRandom.nativeStream = stream
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "weapon fire draws ok: " + results.joinToString("; ")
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

    private fun degrees(r: Int): Float = (r % 360).toFloat()
    private fun radians(r: Int): Float = Math.toRadians((r % 360).toDouble()).toFloat()

    /** A fresh run with a pirate to shoot at, holding its fire. */
    private fun fixture(main: MainGame, container: GameContainer, ship: String = "PLAYER_SHIP_HARD"): InGameState {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, ship)
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        state.debugFlags.noEnemyFire.set = true
        state.debugFlags.noCrewDamage.set = true
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        return state
    }

    private fun blueprint(state: InGameState, name: String): AbstractWeaponBlueprint =
        state.blueprintManager.getOrNull(name) as? AbstractWeaponBlueprint ?: error("no $name blueprint")

    /** [name] in [ship]'s first weapon slot, powered, its other weapons off. */
    private fun mount(state: InGameState, ship: Ship, name: String): AbstractWeaponInstance {
        val bp = blueprint(state, name)
        val weapons = ship.weapons ?: error("fixture: the ship has no weapons system")
        for (hp in ship.hardpoints) hp.weapon?.let { weapons.setWeaponPower(it, false) }
        ship.purchasedReactorPower = maxOf(ship.purchasedReactorPower, 25)
        ship.updateAvailablePower()
        weapons.energyLevels = 8
        repeat(8) { weapons.increasePower() }
        val w = bp.buildInstance(ship)
        ship.hardpoints[0].weapon = w
        w.bindToWeaponsSystem(weapons)
        if (!weapons.setWeaponPower(w, true)) w.forceSetPowered(true)
        return w
    }

    private fun playerAim(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val player = state.player
        val enemy = state.enemy ?: error("fixture: no enemy")
        val weapons = player.weapons!!
        val laser = mount(state, player, "LASER_BURST_1") as AbstractProjectileWeaponInstance
        val room = enemy.rooms.first()

        val seed = seedWhere(1, "the angle is not 0") { it[0] % 360 != 0 }
        val r = Lcg(seed).next()
        BrowserRandom.restore(seed.toString())
        var before = BrowserRandom.snapshot()
        weapons.selectedTargets.targetRoom(0, room)
        val aim = draws(before, BrowserRandom.snapshot())
        check(aim == 1) {
            "the aim drew $aim times; WeaponControl::Fire's ProjectileFactory::Fire (0x40d9a0) draws currentEntryAngle = " +
                "random32() % 360 once, at the click"
        }
        check(laser.currentEntryAngle == degrees(r)) { "the aim left the angle ${laser.currentEntryAngle}, not ${r % 360}" }

        weapons.setAutofire(true)
        laser.timeCharged = laser.chargeTime
        // Hyperspace's ProjectileFactory::Update builds the volley's projectiles at once, and each Projectile::Initialize
        // (0x45a430) picks a name from the hit, shield and miss sound lists: those draws, but no entry angle.
        val names = listOf(laser.type.hitShipSounds, laser.type.hitShieldSounds, laser.type.missSounds)
            .count { it != null && it.sounds.isNotEmpty() }
        val built = if (HS.active) laser.totalReadyCharges * laser.hsNumShots * names else 0
        before = BrowserRandom.snapshot()
        weapons.selectedTargets.fireChargedWeapons()
        check(laser.isFiring) { "fixture: the Defense Laser did not fire" }
        val volley = draws(before, BrowserRandom.snapshot())
        check(volley == built) {
            "the volley drew $volley times, not $built (the projectiles' sound names); it fires at the aim's targets " +
                "(ProjectileFactory::Update) without Fire"
        }
        check(abs(laser.entryAngle - radians(r)) < 1e-5f) {
            "the volley's entry angle is ${laser.entryAngle} rad, not the aim's ${r % 360} degrees"
        }

        // autofire: the next volley at the kept aim (lastTargets) draws nothing and keeps the angle
        var frames = 0
        while (laser.isFiring && frames++ < 600) main.update(container, 0.05f)
        check(!laser.isFiring) { "fixture: the volley never ended" }
        check(weapons.selectedTargets.getTarget(0) != null) { "fixture: autofire dropped the aim" }
        laser.timeCharged = laser.chargeTime
        before = BrowserRandom.snapshot()
        weapons.selectedTargets.fireChargedWeapons()
        check(laser.isFiring) { "fixture: autofire's volley did not go" }
        val again = draws(before, BrowserRandom.snapshot())
        check(again == built) {
            "autofire's next volley drew $again times, not $built; it refills the targets from lastTargets without Fire"
        }
        check(abs(laser.entryAngle - radians(r)) < 1e-5f) {
            "autofire's next volley flies at ${laser.entryAngle} rad, not the aim's ${r % 360} degrees"
        }
        return "player aim: one draw at the aim (${r % 360} degrees), $built at its volleys"
    }

    private fun beamAim(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val player = state.player
        val enemy = state.enemy ?: error("fixture: no enemy")
        val beam = mount(state, player, "BEAM_1") as BeamBlueprint.BeamInstance
        val rooms = enemy.rooms
        val aim = beam.buildAim(rooms.first(), rooms.last(), false).also { it.weaponNumber = 0 }
        val seed = seedWhere(1, "the angle is not 0") { it[0] % 360 != 0 }
        val r = Lcg(seed).next()
        BrowserRandom.restore(seed.toString())
        val before = BrowserRandom.snapshot()
        player.weapons!!.selectedTargets.targetBeam(0, aim)
        val n = draws(before, BrowserRandom.snapshot())
        check(n == 1) { "a beam's aim drew $n times; ProjectileFactory::Fire draws the entry angle for beams too" }
        check(beam.currentEntryAngle == degrees(r)) { "the beam's aim left the angle ${beam.currentEntryAngle}, not ${r % 360}" }
        return "beam aim: one draw"
    }

    /** The systems that draw in the AI pass, locked or idle: no draw comes from them. */
    private fun quiet(enemy: Ship) {
        enemy.dronesCount = 0
        enemy.cloaking?.lockUnits(8)
        enemy.mindControl?.lockUnits(8)
        enemy.systems.forEach { if (it is Temporal) it.lockUnits(8) }
    }

    /**
     * A pirate (one of 50 seeds from [from] with weapons) holding [name] in its first slot, charged, its other weapons
     * emptied of charge, the systems that draw in the AI pass quiet.
     */
    private fun armedPirate(state: InGameState, from: Int, name: String): Pair<Ship, AbstractWeaponInstance> {
        val bp = blueprint(state, name)
        var enemy: Ship? = null
        for (s in from until from + 50) {
            state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 5, s)
            val e = state.enemy!!
            if (e.weapons != null && e.hardpoints.isNotEmpty()) { enemy = e; break }
        }
        val ship = enemy ?: error("fixture: no pirate with weapons in 50 seeds")
        state.debugFlags.noEnemyFire.set = true
        quiet(ship)
        ship.purchasedReactorPower = maxOf(ship.purchasedReactorPower, 30)
        ship.updateAvailablePower()
        ship.missilesCount = 20
        ship.hardpoints[0].weapon = null
        val weapon = bp.buildInstance(ship).also { ship.hardpoints[0].weapon = it }
        for (hp in ship.hardpoints) hp.weapon?.let { if (it !== weapon) { it.timeCharged = 0f; it.extraCharges = 0 } }
        weapon.timeCharged = weapon.chargeTime
        return Pair(ship, weapon)
    }

    /**
     * Without Hyperspace a volley leaves one target a frame (ProjectileFactory::Update 0x40dc80) and keeps its charge
     * level until the last: on each of the shots - 1 frames after the volley CombatAI::UpdateWeapons aims once more
     * (the system pick and the room for every point, Fire without a draw, SelectChargeGoal). Hyperspace's Update takes
     * the volley at once: nothing then.
     */
    private fun aiLeaving(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        val hs = HS.active
        val (ship, weapon) = armedPirate(state, 4400, "LASER_BURST_2")
        val n = maxOf(1, weapon.hsNumShots)
        check(n >= 2 && weapon.maxTotalCharges == 1) { "fixture: LASER_BURST_2 has $n shots, ${weapon.maxTotalCharges} charge levels" }
        val seed = 4550L
        val rec = Rec(seed)
        val ai = ShipAI(ship, player, rec)
        ai.update(0f)
        check(weapon.isPowered) { "fixture: LASER_BURST_2 is not powered" }
        check(rec.values.isEmpty()) { "fixture: the settling frame drew ${rec.values.size} times" }
        state.debugFlags.noEnemyFire.set = false
        try {
            ai.update(0f)
            check(weapon.isFiring) { "fixture: LASER_BURST_2 did not fire" }
            // the model: the stream past the volley's draws
            val m = Rec(seed)
            repeat(rec.values.size) { m.nextBits(31) }
            val seen = ArrayList<Int>()
            for (f in 1..n) {
                val before = rec.values.size
                ai.update(0f)
                val got = rec.values.size - before
                val from = m.values.size
                if (!hs && f < n) {
                    ShipAI.aimPoints(n, player.rooms.size, false) { BrowserEnemyTargeting.pickRoom(ship, player, m) }
                    m.nextBits(31)
                }
                val want = m.values.size - from
                check(got == want) {
                    "frame $f after a $n-shot volley: the AI drew $got times, want $want (" + (if (hs) "Hyperspace's Update takes " +
                        "the volley at once" else "one target leaves a frame: the system pick and the room for $n points, " +
                        "SelectChargeGoal, on the ${n - 1} frames after") + ")"
                }
                seen += got
            }
            return "ai leaving: ${seen.joinToString("/")} draws on the frames after a $n-shot volley"
        } finally {
            state.debugFlags.noEnemyFire.set = true
        }
    }

    /**
     * The same for the artillery without Hyperspace: ArtillerySystem::OnLoop (0x634f20) runs Update, finds the factory
     * ready again and picks its points once more on the shots - 1 frames after a laser volley.
     */
    private fun artilleryLeaving(main: MainGame, container: GameContainer): String {
        val known = main.gameContent.blueprintManager.blueprints.keys
        if ("PLAYER_SHIP_FED" !in known || "ARTILLERY_BOSS_1" !in known) return "artillery leaving: no data"
        val state = fixture(main, container, "PLAYER_SHIP_FED")
        val enemy = state.enemy ?: error("fixture: no enemy")
        val player = state.player
        val art = player.artillery.firstOrNull() ?: error("fixture: the Federation cruiser has no artillery")
        val w = blueprint(state, "ARTILLERY_BOSS_1").buildInstance(player)
        w.bindToArtillery(art)
        art.hsSetWeapon(w)
        check(w is AbstractProjectileWeaponInstance && w !is FlakBlueprint.FlakInstance) { "fixture: ARTILLERY_BOSS_1 is no laser" }
        val n = w.hsNumShots
        check(n >= 2) { "fixture: ARTILLERY_BOSS_1 has $n shots" }
        player.purchasedReactorPower = 25
        player.updateAvailablePower()
        art.energyLevels = 4
        repeat(6) { art.increasePower() }
        check(art.powerSupplied > 0) { "fixture: the artillery is not powered" }
        val rooms = enemy.rooms
        BrowserRandom.restore("4900")
        art.fireAt(enemy)
        val seen = ArrayList<Int>()
        for (f in 1..n) {
            val before = BrowserRandom.snapshot()
            val l = Lcg(before.toLong())
            var want = 0
            if (!HS.active && f < n) ShipAI.aimPoints(n, rooms.size, false) { want++; rooms[l.next() % rooms.size] }
            art.update(0f)
            val got = draws(before, BrowserRandom.snapshot())
            check(got == want) {
                "frame $f after the artillery's $n-shot volley: $got draws, want $want (" + (if (HS.active) "Hyperspace's " +
                    "Update takes the volley at once" else "its points picked again while a target is left") + ")"
            }
            seen += got
        }
        return "artillery leaving: ${seen.joinToString("/")} draws on the frames after a $n-shot volley"
    }

    private fun aiFire(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        val hs = HS.active
        val seen = ArrayList<String>()
        for ((i, name) in listOf("BEAM_1", "BOMB_1").withIndex()) {
            val (ship, weapon) = armedPirate(state, 4300 + 50 * i, name)
            check(weapon.maxTotalCharges == 1) { "fixture: $name has ${weapon.maxTotalCharges} charge levels" }
            check(!(hs && xyz.znix.xftl.hs.weapons.HsWeapons.isPinpoint(weapon.type))) { "fixture: $name is a pinpoint beam" }
            val points = if (weapon is BeamBlueprint.BeamInstance) 2 else maxOf(1, weapon.hsNumShots)

            // The model: [the roll], the system pick's values and the room per aim point, Fire's angle, SelectChargeGoal.
            fun model(seed: Long): Int {
                val m = Rec(seed)
                if (hs) m.nextBits(31)
                ShipAI.aimPoints(points, player.rooms.size, hs) { BrowserEnemyTargeting.pickRoom(ship, player, m) }
                return m.values.size + 2
            }

            val seed = 4500L + i
            val rec = Rec(seed)
            val ai = ShipAI(ship, player, rec)
            ai.update(0f)
            check(weapon.isPowered) { "fixture: $name is not powered" }
            check(rec.values.isEmpty()) { "fixture: the settling frame drew ${rec.values.size} times" }
            state.debugFlags.noEnemyFire.set = false
            ai.update(0f)
            state.debugFlags.noEnemyFire.set = true
            check(weapon.totalReadyCharges == 0 || weapon.isFiring) { "fixture: $name did not fire" }
            val want = model(seed)
            check(rec.values.size == want) {
                "$name: the AI's volley drew ${rec.values.size} times, the model $want (" + (if (hs) "the early-fire roll, " else "") +
                    "the system pick and the room for $points aim points, ProjectileFactory::Fire's entry angle, SelectChargeGoal)"
            }
            check(weapon.currentEntryAngle == degrees(rec.values[want - 2])) {
                "$name: the AI's volley left the angle ${weapon.currentEntryAngle}, not the draw before the goal's (${rec.values[want - 2] % 360})"
            }
            seen += "$name $want draws"
        }
        return "ai fire: ${seen.joinToString(", ")}"
    }

    private fun artillery(main: MainGame, container: GameContainer): String {
        val seen = ArrayList<String>()
        run {
            val state = fixture(main, container)
            val player = state.player
            val rooms = (state.enemy ?: error("fixture: no enemy")).rooms
            // vanilla's Flak I is SHOTGUN_PLAYER, Multiverse's SHOTGUN_1
            val flak = listOf("SHOTGUN_PLAYER", "SHOTGUN_1").firstOrNull { state.blueprintManager.getOrNull(it) is FlakBlueprint }
                ?: error("no Flak I blueprint")
            for (name in listOf("LASER_BURST_1", flak, "BOMB_1")) {
                val w = mount(state, player, name)
                player.missilesCount = 20
                w.timeCharged = w.chargeTime
                val seed = 4600L
                val l = Lcg(seed)
                // ArtillerySystem::OnLoop's points first: a distinct room per shot, or a room per flak piece
                when (w) {
                    is FlakBlueprint.FlakInstance -> repeat((w.type as FlakBlueprint).miniProjectiles.size) { l.next() }
                    is BombBlueprint.BombInstance ->
                        ShipAI.aimPoints(maxOf(1, w.hsNumShots), rooms.size, false) { rooms[l.next() % rooms.size] }
                    else -> ShipAI.aimPoints(w.hsNumShots, rooms.size, false) { rooms[l.next() % rooms.size] }
                }
                val r = l.next()
                BrowserRandom.restore(seed.toString())
                when (w) {
                    is AbstractProjectileWeaponInstance -> w.fireFromArtillery(rooms, ConstPoint(0, 0))
                    is BombBlueprint.BombInstance -> w.fireFromArtillery(rooms, ConstPoint(0, 0))
                    else -> error("fixture: $name cannot fire as artillery")
                }
                check(w.currentEntryAngle == degrees(r)) {
                    "$name as artillery: the angle is ${w.currentEntryAngle}, not the draw after its points (${r % 360}); " +
                        "ArtillerySystem::OnLoop (0x634f20) calls ProjectileFactory::Fire once they are picked"
                }
                if (w is AbstractProjectileWeaponInstance) check(abs(w.entryAngle - radians(r)) < 1e-5f) {
                    "$name as artillery: the volley flies at ${w.entryAngle} rad, not ${r % 360} degrees"
                }
                seen += name
            }
        }
        if ("PLAYER_SHIP_FED" in main.gameContent.blueprintManager.blueprints.keys) {
            val state = fixture(main, container, "PLAYER_SHIP_FED")
            val enemy = state.enemy ?: error("fixture: no enemy")
            val art = state.player.artillery.firstOrNull() ?: error("fixture: the Federation cruiser has no artillery")
            val beam = art.browserWeapon
            if (beam is BeamBlueprint.BeamInstance && !(HS.active && xyz.znix.xftl.hs.weapons.HsWeapons.isPinpoint(beam.type))) {
                val seed = 4700L
                val l = Lcg(seed)
                l.next() // the beam's room
                val r = l.next()
                BrowserRandom.restore(seed.toString())
                art.fireAt(enemy)
                check(beam.currentEntryAngle == degrees(r)) {
                    "the beam artillery left the angle ${beam.currentEntryAngle}, not the draw after its room (${r % 360})"
                }
                seen += beam.type.name
            }
        }
        return "artillery: one draw after the points (${seen.joinToString(", ")})"
    }

    /** Hyperspace: an aim given to the targetable artillery is WeaponControl::Fire's: one draw. */
    private fun artilleryAim(main: MainGame, container: GameContainer): String {
        if ("PLAYER_SHIP_FED" !in main.gameContent.blueprintManager.blueprints.keys) return "artillery aim: no Federation cruiser"
        val state = fixture(main, container, "PLAYER_SHIP_FED")
        val enemy = state.enemy ?: error("fixture: no enemy")
        val art = state.player.artillery.firstOrNull() ?: error("fixture: the Federation cruiser has no artillery")
        val w = art.browserWeapon
        val aim: SelectedTarget = when (w) {
            is BeamBlueprint.BeamInstance -> w.buildAim(enemy.rooms.first(), enemy.rooms.last(), false)
            is IRoomTargetingWeapon -> SelectedTarget.RoomAim(enemy.rooms.first(), w, -1)
            else -> error("fixture: the artillery's ${w.type.name} cannot be aimed")
        }
        val seed = seedWhere(1, "the angle is not 0") { it[0] % 360 != 0 }
        val r = Lcg(seed).next()
        BrowserRandom.restore(seed.toString())
        val before = BrowserRandom.snapshot()
        HsArtillery.setAim(art, aim)
        val n = draws(before, BrowserRandom.snapshot())
        HsArtillery.clearAim(art)
        check(n == 1) { "the artillery's aim drew $n times; CombatControl::ArmArtillery aims it through WeaponControl::Fire" }
        check(w.currentEntryAngle == degrees(r)) { "the artillery's aim left the angle ${w.currentEntryAngle}, not ${r % 360}" }
        return "artillery aim: one draw"
    }

    private fun replicator(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val player = state.player
        val enemy = state.enemy ?: error("fixture: no enemy")
        val weapons = player.weapons!!
        val missile = mount(state, player, "MISSILES_1")
        check(missile.type.missilesUsed == 1) { "fixture: MISSILES_1 uses ${missile.type.missilesUsed} missiles" }
        val room = enemy.rooms.first()

        /** A volley from [seed] (after the aim): its draws and the missiles left of 10. */
        fun volley(seed: Long): Pair<Int, Int> {
            weapons.selectedTargets.targetRoom(0, room)
            missile.timeCharged = missile.chargeTime
            player.missilesCount = 10
            BrowserRandom.restore(seed.toString())
            val before = BrowserRandom.snapshot()
            weapons.selectedTargets.fireChargedWeapons()
            check(missile.isFiring) { "fixture: the Leto did not fire" }
            // its one target goes on the volley's first frame, and WeaponSystem::OnLoop's SpendMissiles follows
            weapons.update(0f)
            val result = Pair(draws(before, BrowserRandom.snapshot()), player.missilesCount)
            var frames = 0
            while (missile.isFiring && frames++ < 600) main.update(container, 0.05f)
            check(!missile.isFiring) { "fixture: the volley never ended" }
            return result
        }

        val (n0, left0) = volley(4800)
        check(n0 == 0) { "without the augment a missile volley drew $n0 times; SpendMissiles (0x40d4d0) draws only with EXPLOSIVE_REPLICATOR" }
        check(left0 == 9) { "without the augment $left0 of 10 missiles are left" }

        val aug = state.blueprintManager.getOrNull(AugmentBlueprint.EXPLOSIVE_REPLICATOR) as? AugmentBlueprint
            ?: error("no EXPLOSIVE_REPLICATOR blueprint")
        player.addBlueprint(aug, true)
        check(player.hasAugment(AugmentBlueprint.EXPLOSIVE_REPLICATOR)) { "fixture: the augment did not install" }
        val keep = seedWhere(1, "the low bit is 0 and the top bit 1") { v -> (v[0] and 1) == 0 && ((v[0] ushr 30) and 1) == 1 }
        val spend = seedWhere(1, "the low bit is 1 and the top bit 0") { v -> (v[0] and 1) == 1 && ((v[0] ushr 30) and 1) == 0 }
        for ((seed, kept) in listOf(keep to true, spend to false)) {
            val r = Lcg(seed).next()
            val (n, left) = volley(seed)
            check(n == 1) { "with the augment a missile volley drew $n times, not once" }
            check(left == if (kept) 10 else 9) {
                "random32() = $r: $left of 10 missiles left; the missile is kept when random32() & 1 is 0 (0x40d4d0)"
            }
        }
        return "replicator: no draw without it, the low bit with it"
    }

    /** Native system ids of the systems a player ship may add later (none of them shares a room with another). */
    private val LATER_IDS = mapOf("drones" to 4, "teleporter" to 9, "cloaking" to 10, "battery" to 12, "mind" to 14, "hacking" to 15)

    /**
     * ShipManager's load (1.6.14 0x4b22f0) builds the ship from its blueprint (CreateSystems: the starting systems in
     * the list's order), then calls AddSystem for every system id in turn that the save has and the ship lacks: after
     * a load the systems added during the run follow in id order, whatever order they were bought in and wherever
     * the blueprint lists them. Checked on a ship whose blueprint lists two such systems against their id order,
     * installed in the list's order: before the save they are in that order at the end, after it in id order, and
     * Hard's random pick of the last entry is the higher id.
     */
    private fun systemListAfterLoad(main: MainGame, container: GameContainer): String {
        val known = main.gameContent.blueprintManager.blueprints.keys
        for (name in listOf("PLAYER_SHIP_STEALTH", "PLAYER_SHIP_STEALTH_2", "PLAYER_SHIP_MANTIS", "PLAYER_SHIP_CIRCLE_2")) {
            if (name !in known) continue
            var state = fixture(main, container, name)
            val free = state.player.systemSlots.filter { c ->
                !c.spec.availableByDefault && c.spec.systemName in LATER_IDS && c.room.system == null &&
                    state.player.systemSlots.none { it !== c && it.room === c.room && it.room.system != null }
            }
            // a before b in the blueprint's list, b's id lower
            var pair: Pair<xyz.znix.xftl.SystemInstallConfiguration, xyz.znix.xftl.SystemInstallConfiguration>? = null
            for (a in free) for (b in free) {
                if (pair == null && a.spec.systemIndex < b.spec.systemIndex && LATER_IDS[a.spec.systemName]!! > LATER_IDS[b.spec.systemName]!!)
                    pair = Pair(a, b)
            }
            val (a, b) = pair ?: continue
            a.room.setSystem(a)
            b.room.setSystem(b)
            val before = xyz.znix.xftl.hs.lua.HsShipLuaState.systemList(state.player).takeLast(2).map { it.blueprint.name }
            check(before == listOf(a.spec.systemName, b.spec.systemName)) {
                "$name: ${a.spec.systemName} then ${b.spec.systemName} installed end vSystemList as $before (AddSystem 0x4a8370 adds to the end)"
            }
            state = BrowserGameplayParityDiagnostics.reload(main, state)
            val player = state.player
            val enemy = state.enemy ?: run {
                state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
                state.enemy ?: error("fixture: no enemy after the reload")
            }
            val list = xyz.znix.xftl.hs.lua.HsShipLuaState.systemList(player)
            val after = list.takeLast(2).map { it.blueprint.name }
            check(after == listOf(b.spec.systemName, a.spec.systemName)) {
                "$name after a reload: vSystemList ends $after, not ${listOf(b.spec.systemName, a.spec.systemName)}: the load adds the " +
                    "systems the blueprint does not start with by id (0x4b22f0)"
            }
            val seed = seedWhere(2, "the random system is the last one") { v -> v[0] % 100 in 25..49 && v[1] % list.size == list.size - 1 }
            val got = BrowserEnemyTargeting.chooseSystem(enemy, player, Difficulty.HARD, Rec(seed))
            check(got?.blueprint?.name == a.spec.systemName) {
                "$name after a reload: Hard's last random system is ${got?.blueprint?.name}, not ${a.spec.systemName}"
            }
            return "system list after a load: $name ${b.spec.systemName}, ${a.spec.systemName} by id"
        }
        error("no player ship lists two later systems against their id order")
    }

    private fun hardSystemList(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val player = state.player
        val enemy = state.enemy ?: error("fixture: no enemy")
        val names = player.type.systems.map { it.systemName }
        val list = player.systems.sortedBy { s -> names.indexOf(s.blueprint.name).let { if (it < 0) Int.MAX_VALUE else it } }
        val rooms = player.systems
        check(list.indices.any { list[it] !== rooms[it] }) { "fixture: the ship's systemList is in room order" }

        fun pick(seed: Long, systems: List<xyz.znix.xftl.AbstractSystem>): xyz.znix.xftl.AbstractSystem {
            val l = Lcg(seed)
            l.next()
            return systems[l.next() % systems.size]
        }

        // A roll of 25 to 49 takes the random system whatever the candidates.
        val seed = seedWhere(2, "the random system differs between the two orders") { v ->
            v[0] % 100 in 25..49 && list[v[1] % list.size] !== rooms[v[1] % list.size]
        }
        val got = BrowserEnemyTargeting.chooseSystem(enemy, player, Difficulty.HARD, Rec(seed))
        val want = pick(seed, list)
        check(got === want) {
            "seed $seed: Hard's random system is ${got?.blueprint?.name}, not GetSystemList()[random32() % ${list.size}] = " +
                "${want.blueprint.name} (vSystemList: the blueprint's systemList order; 0x62b200, 0x49e1d0)"
        }

        // A system installed later goes to the end of vSystemList.
        val slot = player.systemSlots.firstOrNull { c -> c.room.system == null && player.systems.none { it.blueprint === c.system } }
            ?: error("fixture: no free system slot")
        slot.room.setSystem(slot)
        val added = slot.room.system ?: error("fixture: ${slot.system.name} did not install")
        val list2 = list + added
        val seed2 = seedWhere(2, "the random system is the last one") { v -> v[0] % 100 in 25..49 && v[1] % list2.size == list2.size - 1 }
        val got2 = BrowserEnemyTargeting.chooseSystem(enemy, player, Difficulty.HARD, Rec(seed2))
        check(got2 === added) {
            "seed $seed2: Hard's last random system is ${got2?.blueprint?.name}, not ${added.blueprint.name}, installed after the " +
                "start (AddSystem 0x4a8370 adds it to the end)"
        }
        return "hard system list: ${want.blueprint.name} from the systemList order, ${added.blueprint.name} last"
    }
}
