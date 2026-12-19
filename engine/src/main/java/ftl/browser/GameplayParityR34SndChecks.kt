package ftl.browser

import org.jdom2.Element
import xyz.znix.xftl.AbstractSystem
import xyz.znix.xftl.Ship
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.drones.AbstractExternalDrone
import xyz.znix.xftl.environment.PulsarEnvironment
import xyz.znix.xftl.environment.SunEnvironment
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.RealSoundManager
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.math.ConstFPoint
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.Drones
import xyz.znix.xftl.weapons.AbstractProjectile
import xyz.znix.xftl.weapons.AbstractProjectileWeaponInstance
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.Damage
import xyz.znix.xftl.weapons.DroneBlueprint
import xyz.znix.xftl.weapons.FlakBlueprint
import xyz.znix.xftl.weapons.LaserBlueprint
import xyz.znix.xftl.weapons.MissileBlueprint
import xyz.znix.xftl.weapons.ProjectileRuntime
import xyz.znix.xftl.weapons.VengeanceShardProjectile

/**
 * The combat stream's draws at a shield hit:
 *
 * A. Crystal Vengeance's shard (shardDraws). ShipManager::CheckCrystalAugment (1.6.14 0x4a5df0) draws the roll
 *    (random32() % 100), the room (the target's GetRandomTargettingPoint(false) 0x49b450, random32() % RoomCount) and
 *    the heading (random32() % 360), then builds a native Missile from CRYSTAL_1 (constructor 0x451900), whose
 *    Projectile::Initialize (0x45a430) picks the hit, shield and miss sounds (random32() % size each, nothing for an
 *    empty list), then plays one of CRYSTAL_1's launch sounds (random32() % size). The shard flies as any missile:
 *    EnterDestinationSpace (0x456650) draws its entry angle, and Projectile::CollisionCheck (0x459550) plays the
 *    hitShieldSound Initialize picked when a shield stops it, with no draw.
 *    Checked: a roll that makes no shard draws
 *    once; a shard costs the original's count of draws and plays one launch sound; it is a native-motion body with
 *    Initialize's picks; flown into the target's super shield, its whole flight draws once (the entry angle), the
 *    step that hits the shield draws nothing and plays the shard's own hitShieldSound once.
 *
 * B. A hull hit and a dodge (hitSounds). Projectile::CollisionCheck (1.6.14 0x459550, 1.6.9 0x4505a0) plays the body's
 *    own sound fields, the names Projectile::Initialize picked: hitSolidSound (+0x224) when ShipManager::DamageArea
 *    (0x4a6100) reports a hit, missSound (+0x254) for a dodge at the shield (response 3) or at the target point;
 *    BombProjectile::CollisionCheck plays hitSolidSound when the bomb goes off. None of them draws.
 *    Checked: an Artemis (shield piercing 5) flown at the pirate twice,
 *    dodged (dodge factor 100) and hit (dodge factor 0), with three-name hull and miss lists, and again from the same
 *    seed and fixture with one-name lists: each flight draws as often with three names as with one, and plays only
 *    the shot's own pick.
 *
 * C. Fake flak pieces (fakePieces). A fake piece is a LaserBlast with zero damage; ShipManager::DamageArea (1.6.14
 *    0x4a6100; Hyperspace's CustomCrew.cpp rewrite) has no fake test, so its hull hit draws the fire roll and (no
 *    fire) the breach roll, and Projectile::CollisionCheck (0x459550) plays its own hitSolidSound, or its
 *    hitShieldSound when raised shields stop it.
 *    Checked with Adv. Flak volleys, pieces landing in an uncrewed pirate room, no dodge: the hull-hit step
 *    draws exactly twice (vanilla); with Hyperspace (whose DamageArea calls DamageSystem, and its hook's two resist
 *    rolls, for every room) at least four, one fewer than a real piece's (CustomShips.cpp's hull resist roll needs
 *    iDamage > 0); it starts no fire or breach and plays the piece's hitSolidSound once; behind one layer the stopping
 *    step draws nothing and plays its hitShieldSound once.
 * D. DamageArea's rolls (areaRolls): random32() % 10 against the 0-10 chance, and a fire is Spreader_Fire::
 *    StartInRoom(room, 2) (0x76cc20: per fire a cell at column random32() % width, row random32() % height).
 *    ShipManager::DamageSystem, with its draws (the ion armour roll; Hyperspace's two resist rolls), comes after
 *    these rolls. Checked on an empty room of the player's from seeds where the two digits disagree: chance 5
 *    lights fire exactly on the native cells with 1 + 2 * 2 draws; with no fire the breach roll breaches cell
 *    random32() % cells (3 draws); Hyperspace two more each.
 * E. One-entry lists (listPicks). The original picks `random32() % size` (one draw for every size, the low bits);
 *    Kotlin's random() would draw nothing for one entry and take the top bits for a power of two. Checked: SoundList
 *    randomName() and get() with 1-4 names draw once and pick names[random32() % n]; Room.spawnFire draws column then
 *    row; spawnBreach draws once, cell random32() % cells.
 * F. Hazards (hazards). ShipManager::SunDamage (0x4a4e80): a first draw always (no shields: % 4 + 3 fires; shields:
 *    a second draw % 2 + 1), chunks of random32() % 2 + 1 (one, undrawn, for the last) each to room random32() %
 *    rooms, StartInRoom(room, chunk), then a % 100 < fires * 33 roll for every room. ShipManager::PulsarDamage
 *    (0x4a36b0, 1.6.9 0x498c40): the Reverse Ion Field roll only with the augment, super shields lose random32() % 2
 *    + 3, each system pick random32() % systems over all systems, re-drawn while it is the one hit before. Checked
 *    against that model run on the same stream: the end state, the lit cells, the hull taken, the ionised systems and
 *    the super shield left.
 * G. Artillery targets (artilleryVolley). ArtillerySystem::OnLoop (0x634f20) draws GetRandomTargettingPoint(false)
 *    (random32() % rooms) until it holds as many distinct points as shots, a repeat taking the earlier one's place.
 *    Checked: from a seed whose second point repeats the first, a burst laser's
 *    volley draws one more than from a seed without repeats.
 * H. Collisions (collisionSounds). Projectile::CollisionCheck (0x459550) plays the checking shot's own
 *    hitSolidSound when another projectile (Projectile::CollisionMoving 0x4564e0) or a drone (SpaceDrone::
 *    CollisionMoving 0x420c90) answers 1. Checked: a missile meeting another and an enemy
 *    laser meeting the player's combat drone each die drawing nothing and play their own hitSolidSound once.
 * I. A destroyed ship's drones (deadShipDrones). ShipManager::OnLoop1 (0x4ada30) runs only Ship::OnLoop once the
 *    ship is destroyed, so DroneSystem::OnLoop (0x639a50), which recalls dead drones, never runs again: a drone that
 *    dies then is marked dead (SetDestroyed, rebuild timer 10) and stays deployed. Checked: the
 *    player's combat drone destroyed on a destroyed ship stays deployed, dead, with the timer at 10.
 * J. Crew sounds (crewSounds). CrewAnimation::GetDeathSound (1.6.9 0x475bb0) draws random32() % 3 + 1 for a woman and
 *    % 2 + 1 for a man; GetShootingSound % 3 + 1 (0x475d00, Mantis 0x475df0, Rock 0x475ee0); the Mantis and Rock death
 *    sounds (0x46daf0, 0x46db30) draw nothing. Hyperspace's hooks (CustomCrew.cpp) call super() and then pick
 *    random32() % size from the race's list.
 *    Checked: one draw each without a list, the man's from a seed whose low and top bits differ;
 *    Hyperspace: two with a one-name list, none for a mantis-based race's own death sound.
 * K. A crew fight's target (fightTarget). ShipManager::UpdateCrewMembers (1.6.14 0x4aa670), after every crew member's
 *    loop, gives each one its target in a second pass over the crew list: with any valid target of the other side in
 *    its room it draws targets[random32() % count] (crew-list order) whatever it is doing; one on its slot replaces
 *    the draw when both stand there; a crew member ready to fight (AtFinalGoal) takes it through SetCurrentTarget
 *    (0x47d350), which keeps a target it has unless the new one shares the slot (every crew member's priority is 100).
 *    Checked: three stunned crew in one room (one crew member, two boarders)
 *    draw three times a frame, the crew member's first target is the draw's pick and stays while its later draws
 *    would pick the other, and a boarder moved onto its slot takes over.
 * M. Death sounds (deathSounds). CrewAnimation::OnUpdate (1.6.14 0x482420, 1.6.9 0x473600), in the loop a crew member
 *    starts dying, plays sysExplosion for a drone's animation (bDrone: the races repair, battle and boarder_ion, set
 *    when the animation is made, 0x483d70), on either side and without a draw; any other animation's GetDeathSound
 *    only when its iShipId is 0 (the player's crew): the enemy's crew die silent, without the draw. RepairAnimation
 *    keeps CrewAnimation's GetShootingSound and GetDeathSound (vtable slots 9 and 10: 1.6.14 0x47f3e0 and 0x47f280,
 *    1.6.9 0x475d00 and 0x475bb0). Checked: the player's
 *    crew member draws and plays its pick, the pirate's plays nothing and draws nothing, a repair drone of the player's
 *    and an anti-personnel drone of the pirate's play sysExplosion without a draw.
 * L. Crew health in a save (healthSave). The browser build's Float holds a double, and its Float.toString keeps too
 *    few digits: a reloaded crew member's health could differ in the last digits.
 *    Checked: two crew healths worked out at run time, set 30 frames before
 *    the save, come back from it within 1e-9. Under Multiverse its own SHIP_LOOP script (the profile option
 *    prof_instant_clone_heal, set by its new-run event) heals the player's crew to full in every loop at a safe beacon
 *    with a healer aboard, so the case shows that heal and then switches the option off for the save it checks; the
 *    healths must not be float32 values.
 */
internal object GameplayParityR34SndChecks {
    private const val MASK = (1L shl 48) - 1
    private const val DT = 1f / 60f
    private val HULL = listOf("flakImpact1", "flakImpact2", "flakImpact3")
    private val MISS = listOf("miss", "ionHit1", "ionHit2")

    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val stream = BrowserRandom.nativeStream
        // one seed for every run: the fixture's draws (the pirate, the rolls) are the same each time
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
            case("shard draws") { shardDraws(main, container) }
            case("hit sounds") { hitSounds(main, container) }
            case("fake pieces") { fakePieces(main, container) }
            case("area rolls") { areaRolls(main, container) }
            case("list picks") { listPicks(main, container) }
            case("hazards") { hazards(main, container) }
            case("artillery volley") { artilleryVolley(main, container) }
            case("collision sounds") { collisionSounds(main, container) }
            case("dead ship drones") { deadShipDrones(main, container) }
            case("crew sounds") { crewSounds(main, container) }
            case("fight target") { fightTarget(main, container) }
            case("death sounds") { deathSounds(main, container) }
            case("health save") { healthSave(main, container) }
        } finally {
            BrowserRandom.nativeStream = stream
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "r34-snd ok: " + results.joinToString("; ")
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

    private fun size(list: AbstractWeaponBlueprint.SoundList?): Int = list?.sounds?.size ?: 0

    private fun shardDraws(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        var seed = 71
        do {
            state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 4, seed++)
            check(seed < 150) { "no crewed fixture pirate" }
        } while (state.enemy!!.isAutoScout || state.enemy!!.isAutomated)
        state.debugFlags.noEnemyFire.set = true
        val enemy = state.enemy!!

        // Crystal Vengeance alone: no custom augment's <crystalShard> adds its own rolls
        val crystal = state.blueprintManager.getOrNull(AugmentBlueprint.CRYSTAL_SHARDS) as? AugmentBlueprint
            ?: error("no CRYSTAL_SHARDS augment in the data")
        player.augments.clear()
        player.augments += crystal
        player.hs?.hiddenAugs?.clear()
        player.cargoUpdated()
        xyz.znix.xftl.hs.ship.HsAugments.updateAugments(player)
        val chance = player.getAugmentValue(AugmentBlueprint.CRYSTAL_SHARDS)
        check(chance > 0f) { "Crystal Vengeance gives the Kestrel a shard chance of $chance" }

        val bp = state.blueprintManager.getOrNull("CRYSTAL_1") as? AbstractWeaponBlueprint ?: error("no CRYSTAL_1 blueprint")
        val picks = listOf(bp.hitShipSounds, bp.hitShieldSounds, bp.missSounds).count { size(it) > 0 }
        val launch = if (size(bp.launchSounds) > 0) 1 else 0
        val want = 3 + picks + launch

        val sounds = state.content.sounds as? xyz.znix.xftl.game.RealSoundManager
        val plays = ArrayList<String>()
        sounds?.traceSink = { kind, name -> if (kind == "play") plays.add(name) }
        // the shield that stops the shard whatever its piercing; no dodge roll at the shield line
        enemy.superShield = enemy.maxSuperShield
        enemy.browserDiagnosticDodge = 0
        var shard: VengeanceShardProjectile? = null
        try {
            // from inside the Kestrel's own shield: leaving it is no hit
            val at = player.rooms.first().pixelCentre
            var misses = 0
            var creation = 0
            var launchPlays = emptyList<String>()
            while (shard == null) {
                check(misses < 400) { "no shard in 400 rolls at chance $chance" }
                val had = player.projectiles.toSet()
                plays.clear()
                val before = BrowserRandom.snapshot()
                player.checkCrystalAugment(at)
                val n = draws(before, BrowserRandom.snapshot())
                shard = player.projectiles.firstOrNull { it !in had } as? VengeanceShardProjectile
                if (shard == null) {
                    check(n == 1) { "a roll that made no shard drew $n times; the original draws the roll alone (random32() % 100)" }
                    misses++
                } else {
                    creation = n
                    launchPlays = plays.toList()
                }
            }
            val s = shard!!
            check(creation == want) {
                "making a shard drew $creation times; the original draws $want: the roll, the room, the heading, " +
                    "Initialize's $picks sound picks and $launch launch sound pick"
            }
            if (sounds != null) check(launchPlays.size == launch) { "making a shard played $launchPlays; the original plays $launch launch sound" }
            check(ProjectileRuntime.nativeMotion(s)) { "the shard is no native-motion body (${s::class.simpleName})" }
            val shieldSound = s.nativeFields.hitShieldSound
            check(size(bp.hitShieldSounds) == 0 || shieldSound.isNotEmpty()) { "the shard holds no hitShieldSound from Initialize" }

            // its flight, as SpaceManager::OnLoop moves it
            val superBefore = enemy.superShield
            var space: Ship = player
            var steps = 0
            var flight = 0
            var hitStep = -1
            var hitDraws = -1
            var hitPlays = emptyList<String>()
            while (!s.deathAnimationRunning && !s.hsDead && steps < 4000) {
                steps++
                val first = plays.size
                val before = BrowserRandom.snapshot()
                space = s.nativeCheckBounds(space)
                ProjectileRuntime.update(s, DT, space)
                val n = draws(before, BrowserRandom.snapshot())
                flight += n
                if (hitStep < 0 && enemy.superShield < superBefore) {
                    hitStep = steps
                    hitDraws = n
                    hitPlays = plays.subList(first, plays.size).toList()
                }
            }
            check(hitStep > 0 && s.deathAnimationRunning && space === enemy) {
                "the shard did not stop at the enemy's super shield in $steps steps (super shield $superBefore -> ${enemy.superShield}, " +
                    "dying ${s.deathAnimationRunning}, in the ${if (space === enemy) "enemy's" else "player's"} space)"
            }
            check(hitDraws == 0) { "the step the shield stopped the shard drew $hitDraws times; Projectile::CollisionCheck plays Initialize's pick, no draw" }
            check(flight == 1) { "the shard's flight drew $flight times; the original draws its entry angle alone" }
            if (sounds != null && shieldSound.isNotEmpty()) check(hitPlays.count { it == shieldSound } == 1) {
                "the shield hit played $hitPlays; the original plays the shard's own $shieldSound once"
            }
            return "shard draws: $misses misses, a shard $creation draws (launch ${launchPlays.joinToString()}), " +
                "the shield at step $hitStep with 0 draws playing ${hitPlays.joinToString()}"
        } finally {
            sounds?.traceSink = null
            enemy.browserDiagnosticDodge = null
            shard?.let { player.projectiles.remove(it); enemy.projectiles.remove(it) }
        }
    }

    /** One shot's flight: its draws after it was made, the sounds it played and the pick it should have played. */
    private class Flight(val draws: Int, val plays: List<String>, val pick: String, val steps: Int)

    private fun hitSounds(main: MainGame, container: GameContainer): String {
        val (manyDodge, manyHit) = flights(main, container, true)
        val (oneDodge, oneHit) = flights(main, container, false)
        check(manyDodge.draws == oneDodge.draws) {
            "a dodged Artemis drew ${manyDodge.draws} times with three miss sounds, ${oneDodge.draws} with one; " +
                "Projectile::CollisionCheck plays the missSound Initialize picked, no draw"
        }
        check(manyHit.draws == oneHit.draws) {
            "an Artemis hull hit drew ${manyHit.draws} times with three hit sounds, ${oneHit.draws} with one; " +
                "Projectile::CollisionCheck plays the hitSolidSound Initialize picked, no draw"
        }
        val dodgePlays = manyDodge.plays.filter { it in MISS }
        check(dodgePlays == listOf(manyDodge.pick)) { "the dodged Artemis played $dodgePlays; the original plays its own ${manyDodge.pick} once" }
        val hitPlays = manyHit.plays.filter { it in HULL }
        check(hitPlays == listOf(manyHit.pick)) { "the Artemis hull hit played $hitPlays; the original plays its own ${manyHit.pick} once" }
        return "hit sounds: dodged after ${manyDodge.steps} steps, ${manyDodge.draws} draws, ${dodgePlays.joinToString()}; " +
            "hit after ${manyHit.steps} steps, ${manyHit.draws} draws, ${hitPlays.joinToString()} (one-name lists: the same draws)"
    }

    /** From a fixed seed and a fresh fixture: an Artemis dodged by the pirate, then one hitting it. */
    private fun flights(main: MainGame, container: GameContainer, many: Boolean): Pair<Flight, Flight> {
        BrowserRandom.restore("3402")
        NativeRandom.restore("3402")
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 4, 71)
        state.debugFlags.noEnemyFire.set = true
        val player = state.player
        val enemy = state.enemy ?: error("no enemy ship")
        val bp = (state.blueprintManager.getOrNull("MISSILES_2_PLAYER") as? MissileBlueprint)?.takeIf { it.shieldPiercing >= 5 }
            ?: state.blueprintManager.blueprints.values.filterIsInstance<MissileBlueprint>().firstOrNull { it.shieldPiercing >= 5 }
            ?: error("no missile blueprint with shield piercing 5")
        val hull = bp.hitShipSounds
        val miss = bp.missSounds
        // lists a Hyperspace script could write (EffectsBlueprint hitShipSounds / missSounds)
        bp.hitShipSounds = AbstractWeaponBlueprint.SoundList(if (many) HULL else HULL.take(1), state.content)
        bp.missSounds = AbstractWeaponBlueprint.SoundList(if (many) MISS else MISS.take(1), state.content)
        val sounds = state.content.sounds as? RealSoundManager
        val plays = ArrayList<String>()
        sounds?.traceSink = { kind, name -> if (kind == "play") plays.add(name) }
        enemy.superShield = 0
        enemy.shields?.instantCharge()
        try {
            return fly(player, enemy, bp, 100, plays, false) to fly(player, enemy, bp, 0, plays, true)
        } finally {
            sounds?.traceSink = null
            enemy.browserDiagnosticDodge = null
            bp.hitShipSounds = hull
            bp.missSounds = miss
        }
    }

    private fun fly(player: Ship, enemy: Ship, bp: MissileBlueprint, dodge: Int, plays: List<String>, hit: Boolean): Flight {
        enemy.browserDiagnosticDodge = dodge
        val room = enemy.rooms.maxByOrNull { it.width * it.height } ?: error("the pirate has no rooms")
        val shot = bp.MissileProjectile(room)
        val at = player.rooms.first().pixelCentre
        shot.setInitialPath(ConstFPoint(at.x.toFloat(), at.y.toFloat()), ConstFPoint(at.x + 5000f, at.y.toFloat()))
        shot.hsSetHeading(0f)
        if (HS.active) shot.targetPos = shot.calculateTargetPosition()
        player.projectiles.add(shot)
        val hullBefore = enemy.health
        val first = plays.size
        val start = BrowserRandom.snapshot()
        var space: Ship = player
        var steps = 0
        try {
            while (!shot.deathAnimationRunning && !shot.hsDead && !shot.nativeMissed && steps < 4000) {
                steps++
                space = shot.nativeCheckBounds(space)
                ProjectileRuntime.update(shot, DT, space)
            }
        } finally {
            player.projectiles.remove(shot)
            enemy.projectiles.remove(shot)
        }
        val n = draws(start, BrowserRandom.snapshot())
        if (hit) check(shot.deathAnimationRunning && !shot.nativeMissed && enemy.health < hullBefore) {
            "the Artemis at dodge factor 0 did not hit the pirate's hull in $steps steps (dying ${shot.deathAnimationRunning}, " +
                "missed ${shot.nativeMissed}, hull $hullBefore -> ${enemy.health})"
        } else check(shot.nativeMissed && !shot.deathAnimationRunning) {
            "the Artemis at dodge factor 100 was not dodged in $steps steps (missed ${shot.nativeMissed}, dying ${shot.deathAnimationRunning})"
        }
        val fields = shot.nativeFields
        return Flight(n, plays.subList(first, plays.size).toList(), if (hit) fields.hitSolidSound else fields.missSound, steps)
    }


    /** The combat stream's LCG from a [BrowserRandom.restore] value: [next] is random32() (nextBits(31)). */
    private class Lcg(seed: Long) {
        var s = seed and MASK
        fun next(): Int { s = (s * 0x5DEECE66DL + 11) and MASK; return (s ushr 17).toInt() }
        /** Kotlin's nextBits([bits]) of the state the last [next] left: the top bits. */
        fun top(bits: Int): Int = (s ushr (48 - bits)).toInt()
    }

    private fun firstDraws(seed: Long, n: Int): IntArray { val l = Lcg(seed); return IntArray(n) { l.next() } }

    /** The first seed (1, 2, ...) whose stream passes [test]. */
    private fun seedWhere(test: (Lcg) -> Boolean): Long {
        for (seed in 1L..500_000L) if (test(Lcg(seed))) return seed
        error("no seed for the case in 500000")
    }

    private fun drawsOf(block: () -> Unit): Int {
        val before = BrowserRandom.snapshot()
        block()
        return draws(before, BrowserRandom.snapshot())
    }

    private fun clearRoom(room: Room) {
        for (i in room.fires.indices) room.fires[i] = null
        for (i in room.breaches.indices) room.breaches[i] = null
    }

    private fun lit(room: Room): Set<Int> = room.fires.indices.filter { room.fires[it] != null }.toSet()

    private fun pirate(main: MainGame, container: GameContainer, ship: String = "PLAYER_SHIP_HARD"): InGameState {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, ship)
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 4, 71)
        val fight = main.currentState as InGameState
        fight.debugFlags.noEnemyFire.set = true
        return fight
    }

    private fun traced(state: InGameState): Pair<RealSoundManager, ArrayList<String>> {
        val sounds = state.content.sounds as? RealSoundManager ?: error("no sound trace")
        val plays = ArrayList<String>()
        sounds.traceSink = { kind, name -> if (kind == "play") plays.add(name) }
        return sounds to plays
    }

    private fun fakePieces(main: MainGame, container: GameContainer): String {
        BrowserRandom.restore("3403")
        NativeRandom.restore("3403")
        val state = pirate(main, container)
        val player = state.player
        val enemy = state.enemy ?: error("no enemy ship")
        val bp = (state.blueprintManager.getOrNull("SHOTGUN_PLAYER") as? FlakBlueprint)?.takeIf { b -> b.miniProjectiles.any { it.second } }
            ?: state.blueprintManager.blueprints.values.filterIsInstance<FlakBlueprint>().firstOrNull { b -> b.miniProjectiles.any { it.second } }
            ?: error("no flak blueprint with fake pieces")
        val weapon = bp.buildInstance(player) as FlakBlueprint.FlakInstance
        player.hardpoints[0].weapon?.let { player.weapons!!.setWeaponPower(it, false) }
        player.hardpoints[0].weapon = weapon
        weapon.bindToWeaponsSystem(player.weapons!!)
        enemy.superShield = 0
        enemy.browserDiagnosticDodge = 0
        val (sounds, plays) = traced(state)
        try {
            val crewed = enemy.crew.map { it.room }.toSet()
            val open = enemy.rooms.filter { it !in crewed }
            check(open.isNotEmpty()) { "the pirate has no uncrewed room" }
            /**
             * A piece ([fake] or real) of a volley landing in an uncrewed room, flown with [layers] shield layers up:
             * the draws and sounds of the step it stops in. A system in the room adds no draw: Hyperspace's DamageArea
             * calls DamageSystem for every room, and the original's draws there need the Ion Armor augment.
             */
            fun fly(layers: Int, fake: Boolean = true): Triple<Int, List<String>, AbstractProjectile> {
                for (attempt in 0 until 200) {
                    val room = open[attempt % open.size]
                    enemy.health = enemy.maxHealth
                    val before = player.projectiles.size
                    val pieces = weapon.diagnosticVolley(room)
                    val bodies = player.projectiles.drop(before).filterIsInstance<AbstractProjectile>()
                    while (player.projectiles.size > before) player.projectiles.removeAt(player.projectiles.size - 1)
                    val index = pieces.indices.firstOrNull { i ->
                        val at = bodies[i].calculateTargetPosition()
                        (pieces[i][4] > 0f) == fake && enemy.rooms.firstOrNull { it.containsShipSpace(at) }?.let { it in open } == true
                    } ?: continue
                    val piece = bodies[index]
                    enemy.rooms.forEach { clearRoom(it) }
                    enemy.shields?.activeShields = layers
                    player.projectiles.add(piece)
                    var space: Ship = player
                    var steps = 0
                    try {
                        while (!piece.deathAnimationRunning && !piece.hsDead && steps < 4000) {
                            steps++
                            val mark = plays.size
                            val before2 = BrowserRandom.snapshot()
                            space = piece.nativeCheckBounds(space)
                            ProjectileRuntime.update(piece, DT, space)
                            if (piece.deathAnimationRunning || piece.hsDead)
                                return Triple(draws(before2, BrowserRandom.snapshot()), plays.subList(mark, plays.size).toList(), piece)
                        }
                    } finally {
                        player.projectiles.remove(piece)
                        enemy.projectiles.remove(piece)
                    }
                    error("the piece did not stop in $steps steps (layers $layers)")
                }
                error("no ${if (fake) "fake" else "real"} piece landing in an uncrewed room (${open.size} of them) in 200 volleys (layers $layers)")
            }
            val (hullDraws, hullPlays, hullPiece) = fly(0)
            val solid = hullPiece.nativeFields.hitSolidSound
            check(enemy.rooms.all { r -> r.fires.all { it == null } && r.breaches.all { it == null } }) { "a fake piece's zero chances started a fire or breach" }
            var realDraws = -1
            if (!HS.active) {
                // exactly the two rolls (no dodge roll at dodge factor 0; no Ion Armor on the pirate)
                check(hullDraws == 2) {
                    "a fake piece's hull hit drew $hullDraws times; ShipManager::DamageArea (0x4a6100) has no fake test: the fire roll and the breach roll"
                }
            } else {
                // Hyperspace: the rewrite's rolls and its DamageSystem hook's two resist rolls for both alike; a real
                // piece's hit draws one more, the hull resist roll of CustomShips.cpp's DamageArea (iDamage > 0 only).
                for (tries in 0 until 10) {
                    val (n, _, _) = fly(0, fake = false)
                    if (enemy.rooms.all { r -> r.fires.all { it == null } && r.breaches.all { it == null } }) { realDraws = n; break }
                }
                check(realDraws >= 0) { "no real piece's hull hit without a fire or breach" }
                check(hullDraws >= 4 && realDraws == hullDraws + 1) {
                    "a fake piece's hull hit drew $hullDraws times, a real piece's $realDraws; the rewritten DamageArea runs alike for both " +
                        "(fire and breach rolls, DamageSystem's two resist rolls), the real one adding the hull resist roll"
                }
            }
            if (solid.isNotEmpty()) check(hullPlays.count { it == solid } == 1) { "the fake piece's hull hit played $hullPlays; the original plays its own $solid once" }
            val (shieldDraws, shieldPlays, shieldPiece) = fly(1)
            val shieldSound = shieldPiece.nativeFields.hitShieldSound
            check(shieldDraws == 0) { "the step a shield stopped a fake piece drew $shieldDraws times; the original draws nothing there" }
            if (shieldSound.isNotEmpty()) check(shieldPlays.count { it == shieldSound } == 1) {
                "the fake piece stopped by a shield played $shieldPlays; the original plays its own $shieldSound once"
            }
            return "fake pieces (${bp.name}): the hull hit draws $hullDraws (a real piece's $realDraws; ${hullPlays.joinToString()}), " +
                "the shield stop $shieldDraws (${shieldPlays.joinToString()})"
        } finally {
            sounds.traceSink = null
            enemy.browserDiagnosticDodge = null
        }
    }

    private fun areaRolls(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val ship = state.player
        check(!ship.hasAugment(AugmentBlueprint.ROCK_ARMOR)) { "the fixture ship has Rock Plating" }
        val crewed = ship.crew.map { it.room }.toSet()
        val room = ship.rooms.firstOrNull { it.system == null && it !in crewed && it.cellCount >= 2 } ?: error("no empty room of two cells or more")
        val w = room.width
        val h = room.height
        val cells = room.cellCount
        // Hyperspace's DamageSystem hook (CustomShips.cpp) draws its two resist rolls after DamageArea's rolls
        val resist = if (HS.active) 2 else 0
        fun hit(seed: Long, fire: Int, breach: Int): Int {
            clearRoom(room)
            BrowserRandom.restore(seed.toString())
            val damage = Damage.regular(0)
            damage.fireChance = fire * 10
            damage.breachChance = breach * 10
            return drawsOf { ship.damage(room, damage) }
        }
        try {
            // random32() % 10 < 5 lights a fire where random32() % 100 < 50 would not
            val fireSeed = seedWhere { val r = it.next(); r % 10 < 5 && r % 100 / 10 >= 5 }
            val fireDraws = hit(fireSeed, 5, 0)
            val r = firstDraws(fireSeed, 5)
            val want = (0 until minOf(2, cells)).map { (r[2 + 2 * it] % h) * w + r[1 + 2 * it] % w }.toSet()
            check(lit(room) == want) {
                "fire chance 5 at a units digit ${r[0] % 10} lit cells ${lit(room)}; the original (random32() % 10 < 5, StartInRoom(room, 2)) lights $want"
            }
            check(fireDraws == 1 + 2 * minOf(2, cells) + resist) { "the fire drew $fireDraws times; the original draws the roll and a column and a row per fire" }
            // no fire on the units digit where the tens digit would light one; then the breach roll the same way
            val breachSeed = seedWhere { l ->
                val a = l.next(); val b = l.next()
                a % 10 >= 5 && a % 100 / 10 < 5 && b % 10 < 5 && b % 100 / 10 >= 5
            }
            val breachDraws = hit(breachSeed, 5, 5)
            val rb = firstDraws(breachSeed, 3)
            val breached = room.breaches.indices.filter { room.breaches[it] != null }
            check(lit(room).isEmpty() && breached == listOf(rb[2] % cells)) {
                "chances 5/5 at units digits ${rb[0] % 10}/${rb[1] % 10} gave fires ${lit(room)} and breaches $breached; " +
                    "the original gives no fire and a breach on cell ${rb[2] % cells}"
            }
            check(breachDraws == 3 + resist) { "the breach drew $breachDraws times; the original draws both rolls and the cell" }
            return "area rolls: fire on cells $want in $fireDraws draws, breach on ${breached.joinToString()} in $breachDraws"
        } finally {
            clearRoom(room)
        }
    }

    private fun listPicks(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val names = listOf("miss", "ionHit1", "ionHit2", "flakImpact1")
        val out = ArrayList<String>()
        for (n in 1..4) {
            val list = AbstractWeaponBlueprint.SoundList(names.take(n), state.content)
            val bits = if (n == 2) 1 else if (n == 4) 2 else 0
            // for a power of two, a seed where the low bits and Kotlin's top bits pick differently
            val seed = seedWhere { l -> val r = l.next(); bits == 0 || r % n != l.top(bits) }
            BrowserRandom.restore(seed.toString())
            var name = ""
            val nameDraws = drawsOf { name = list.randomName() }
            val want = names[firstDraws(seed, 1)[0] % n]
            check(nameDraws == 1 && name == want) { "a $n-name list's randomName() drew $nameDraws times for $name; the original draws once for $want" }
            BrowserRandom.restore(seed.toString())
            val getDraws = drawsOf { list.get() }
            check(getDraws == 1) { "a $n-name list's get() drew $getDraws times; the original's random32() % $n draws once" }
            out += "$n: $name"
        }
        val ship = state.player
        val room = ship.rooms.firstOrNull { it.width == 2 && it.height == 2 } ?: error("no 2x2 room")
        try {
            clearRoom(room)
            val fireSeed = seedWhere { true }
            BrowserRandom.restore(fireSeed.toString())
            val fireDraws = drawsOf { room.spawnFire() }
            val r = firstDraws(fireSeed, 2)
            val cell = (r[1] % 2) * 2 + r[0] % 2
            check(fireDraws == 2 && lit(room) == setOf(cell)) { "one fire drew $fireDraws times on cells ${lit(room)}; the original draws a column and a row: cell $cell" }
            clearRoom(room)
            val breachSeed = seedWhere { l -> val b = l.next(); b % 4 != l.top(2) }
            BrowserRandom.restore(breachSeed.toString())
            val breachDraws = drawsOf { room.spawnBreach() }
            val slot = firstDraws(breachSeed, 1)[0] % 4
            val breached = room.breaches.indices.filter { room.breaches[it] != null }
            check(breachDraws == 1 && breached == listOf(slot)) { "a breach drew $breachDraws times on $breached; the original draws once: cell $slot" }
            out += "fire cell $cell, breach cell $slot"
        } finally {
            clearRoom(room)
        }
        return "list picks: " + out.joinToString(", ")
    }

    private fun hazards(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val beacon = state.currentBeacon
        val ships = listOfNotNull(state.player, state.enemy)
        val sun = SunEnvironment(state, beacon)
        val pulsar = PulsarEnvironment(state, beacon)
        val out = ArrayList<String>()
        for (layers in listOf(0, 1)) {
            for (ship in ships) {
                ship.rooms.forEach { clearRoom(it) }
                ship.shields?.activeShields = layers
                ship.superShield = 0
            }
            val e = Element("beacon")
            e.setAttribute("sunTimer", "10.0")
            e.setAttribute("nextFlare", "10.01")
            e.setAttribute("lastFlare", "-100.0")
            sun.loadFromXML(e)
            BrowserRandom.restore((3410 + layers).toString())
            val model = Lcg(3410L + layers)
            val litWant = HashMap<Room, MutableSet<Int>>()
            val hullWant = HashMap<Ship, Int>()
            for (ship in ships) {
                if (ship.browserJumping) continue
                val first = model.next()
                val shields = ship.superShield > 0 || (ship.shields?.activeShields ?: 0) > 0
                val count = if (shields) model.next() % 2 + 1 else first % 4 + 3
                val fires = IntArray(ship.rooms.size)
                var placed = 0
                while (placed < count) {
                    val chunk = if (placed != count - 1) model.next() % 2 + 1 else 1
                    val index = model.next() % ship.rooms.size
                    placed += chunk
                    fires[index] += chunk
                    val room = ship.rooms[index]
                    repeat(minOf(chunk, room.cellCount)) {
                        val x = model.next() % room.width
                        val y = model.next() % room.height
                        litWant.getOrPut(room) { HashSet() }.add(y * room.width + x)
                    }
                }
                hullWant[ship] = ship.rooms.indices.count { model.next() % 100 < fires[it] * 33 }
            }
            model.next() // the next flare's timer
            val hull = ships.associateWith { it.health }
            sun.update(0.05f)
            for (ship in ships) for (room in ship.rooms) check(lit(room) == (litWant[room] ?: emptySet<Int>())) {
                "a flare (shield layers $layers) lit cells ${lit(room)} of room ${room.id}; the original (SunDamage 0x4a4e80) lights ${litWant[room] ?: emptySet<Int>()}"
            }
            for (ship in ships) check(hull.getValue(ship) - ship.health == (hullWant[ship] ?: 0)) {
                "a flare (shield layers $layers) took ${hull.getValue(ship) - ship.health} hull; the original's room rolls take ${hullWant[ship] ?: 0}"
            }
            check(BrowserRandom.snapshot().toLong() == model.s) { "a flare (shield layers $layers) left the stream elsewhere than SunDamage's draws" }
            out += "flare at $layers layers: ${litWant.values.sumOf { it.size }} fires, ${hullWant.values.sum()} hull"
        }
        for (ship in ships) ship.rooms.forEach { clearRoom(it) }

        // the pulse: no Reverse Ion Field (no roll), the shields hit first while powered, then one or two picks
        val player = state.player
        check(!player.hasAugment(AugmentBlueprint.ION_ARMOR)) { "the fixture ship has a Reverse Ion Field" }
        fun pulse(seed: Long): Lcg {
            val e = Element("beacon")
            e.setAttribute("nextPulse", "0.01")
            pulsar.loadFromXML(e)
            BrowserRandom.restore(seed.toString())
            pulsar.update(0.05f)
            return Lcg(seed)
        }
        for (ship in ships) for (sys in ship.systems) check(!sys.isIonised && sys.ionPowerLimit == null) { "the fixture starts ionised" }
        val model = Lcg(3420L)
        val hitWant = HashMap<Ship, MutableSet<AbstractSystem>>()
        for (ship in ships) {
            if (ship.browserJumping || ship.systems.isEmpty()) continue
            if (ship.superShield > 0) { model.next(); continue }
            check(!ship.hasAugment(AugmentBlueprint.ION_ARMOR)) { "a fixture ship has a Reverse Ion Field" }
            val hits = hitWant.getOrPut(ship) { HashSet() }
            var last: AbstractSystem? = null
            var picks = 2
            val shields = ship.shields
            if (shields != null && shields.powerSupplied > 0) { hits += shields; last = shields; picks = 1 }
            repeat(picks) {
                var sys: AbstractSystem
                do sys = ship.systems[model.next() % ship.systems.size] while (sys === last && ship.systems.size > 1)
                hits += sys
                last = sys
            }
        }
        model.next() // the next pulse's timer
        pulse(3420L)
        for (ship in ships) {
            val got = ship.systems.filter { it.isIonised || it.ionPowerLimit != null }.toSet()
            val want = hitWant[ship] ?: emptySet<AbstractSystem>()
            check(got == want) { "a pulse ionised ${got.map { it::class.simpleName }}; the original (PulsarDamage 0x4a36b0) ${want.map { it::class.simpleName }}" }
        }
        check(BrowserRandom.snapshot().toLong() == model.s) { "a pulse left the stream elsewhere than PulsarDamage's draws" }
        out += "pulse: ${hitWant.values.sumOf { it.size }} systems"

        // super shields: random32() % 2 + 3, from a seed where the top bit says the other
        val maxWas = ships.associateWith { it.maxSuperShield }
        try {
            val seed = seedWhere { l -> val r = l.next(); r % 2 != l.top(1) }
            for (ship in ships) { ship.maxSuperShield = 10; ship.superShield = 10 }
            val l = Lcg(seed)
            val want = ships.associateWith { if (it.browserJumping) 10 else 10 - (3 + l.next() % 2) }
            pulse(seed)
            for (ship in ships) check(ship.superShield == want.getValue(ship)) {
                "a pulse left ${ship.superShield} of 10 super shield; the original (Shields::PulsarDamage 0x6329c0) leaves ${want.getValue(ship)}"
            }
            out += "super shield ${want.getValue(player)}"
        } finally {
            for (ship in ships) { ship.superShield = 0; ship.maxSuperShield = maxWas.getValue(ship) }
        }
        return "hazards: " + out.joinToString(", ")
    }

    private fun artilleryVolley(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val player = state.player
        val bp = (state.blueprintManager.getOrNull("LASER_BURST_2") as? LaserBlueprint)?.takeIf { it.shots >= 2 }
            ?: state.blueprintManager.blueprints.values.filterIsInstance<LaserBlueprint>().firstOrNull { it.shots >= 2 }
            ?: error("no burst laser")
        val rooms = player.rooms
        val k = (bp.buildInstance(player) as AbstractProjectileWeaponInstance).hsNumShots
        check(k in 2 until rooms.size) { "a volley of $k at ${rooms.size} rooms" }
        /** ArtillerySystem::OnLoop's picks from [l]: how many draws until [k] distinct rooms. */
        fun picks(l: Lcg): Int {
            val points = ArrayList<Int>()
            var n = 0
            while (points.size < k) { val p = l.next() % rooms.size; n++; points.remove(p); points.add(p) }
            return n
        }
        val plain = seedWhere { picks(it) == k }
        val repeat = seedWhere { l ->
            val copy = Lcg(0).also { it.s = l.s }
            l.next() % rooms.size == l.next() % rooms.size && picks(copy) == k + 1
        }
        fun volley(seed: Long): Int {
            val weapon = bp.buildInstance(player) as AbstractProjectileWeaponInstance
            BrowserRandom.restore(seed.toString())
            return drawsOf { weapon.fireFromArtillery(rooms, ConstPoint(0, 0)) }
        }
        val a = volley(plain)
        val b = volley(repeat)
        check(b - a == 1) {
            "a volley whose second point repeats the first drew ${b - a} more than one without repeats; ArtillerySystem::OnLoop " +
                "(0x634f20) draws GetRandomTargettingPoint again for the repeat, once more"
        }
        return "artillery volley: $k shots, $a draws, ${b - a} more with a repeat"
    }

    private fun collisionSounds(main: MainGame, container: GameContainer): String {
        BrowserRandom.restore("3404")
        NativeRandom.restore("3404")
        val state = pirate(main, container, "PLAYER_SHIP_CIRCLE")
        val player = state.player
        val enemy = state.enemy ?: error("no enemy ship")
        val (sounds, plays) = traced(state)
        try {
            // two missiles meeting in the enemy's space: the checking one dies with its own hitSolidSound
            val missile = (state.blueprintManager.getOrNull("MISSILES_2_PLAYER") as? MissileBlueprint)
                ?: state.blueprintManager.blueprints.values.filterIsInstance<MissileBlueprint>().first()
            val at = enemy.rooms.first().pixelCentre
            val from = ConstFPoint(at.x.toFloat(), at.y.toFloat())
            val far = ConstFPoint(at.x + 5000f, at.y.toFloat())
            val a = missile.MissileProjectile(enemy.rooms.first())
            val b = missile.MissileProjectile(player.rooms.first())
            a.hsOwnerId = 0
            b.hsOwnerId = 1
            a.hsCurrentSpace = enemy
            b.hsCurrentSpace = enemy
            a.setInitialPath(from, far)
            b.setInitialPath(from, far)
            plays.clear()
            val n = drawsOf { ProjectileRuntime.collisionCheck(a, b) }
            val own = a.nativeFields.hitSolidSound
            check(a.deathAnimationRunning && b.deathAnimationRunning) { "the missiles did not both die (${a.deathAnimationRunning}, ${b.deathAnimationRunning})" }
            check(n == 0) { "the collision drew $n times; Projectile::CollisionCheck plays the picked sound, no draw" }
            if (own.isNotEmpty()) check(plays == listOf(own)) { "the collision played $plays; the original plays the checking missile's own $own" }
            val first = "a missile at a missile: ${plays.joinToString()}"

            // an enemy laser meeting the player's combat drone in the enemy's space
            val droneBp = state.blueprintManager["COMBAT_1"] as DroneBlueprint
            val drone = deploy(state, droneBp) as? AbstractExternalDrone ?: error("no combat drone deployed")
            val laser = (state.blueprintManager.getOrNull("LASER_BURST_1") as? LaserBlueprint)
                ?: state.blueprintManager.blueprints.values.filterIsInstance<LaserBlueprint>().first()
            val shot = laser.LaserProjectile(player.rooms.first())
            shot.hsOwnerId = 1
            shot.hsCurrentSpace = enemy
            val p = drone.flightController.position
            shot.setInitialPath(ConstFPoint(p.xf, p.yf), ConstFPoint(p.xf + 5000f, p.yf))
            enemy.projectiles.add(shot)
            plays.clear()
            val m: Int
            try {
                m = drawsOf { ProjectileRuntime.update(shot, 0.0001f, enemy) }
            } finally {
                enemy.projectiles.remove(shot)
            }
            val sound = shot.nativeFields.hitSolidSound
            check(shot.deathAnimationRunning) { "the enemy laser flew through the player's combat drone" }
            if (sound.isNotEmpty()) check(plays.count { it == sound } == 1) { "the laser hitting the drone played $plays; the original plays its own $sound once" }
            return "collision sounds: $first; a laser at a drone ($m draws): ${plays.joinToString()}"
        } finally {
            sounds.traceSink = null
        }
    }

    /** The player's first drone slot holds [bp], powered (BrowserHsWeaponsDiagnostics' deployDrone). */
    private fun deploy(state: InGameState, bp: DroneBlueprint): xyz.znix.xftl.drones.AbstractDrone? {
        val drones = state.player.drones ?: error("the fixture ship has no drone system")
        state.player.dronesCount = 99
        drones.energyLevels = 8
        drones.drones.indices.forEach { drones.setDronePower(it, false); drones.drones[it]?.instance?.removeInstance(); drones.drones[it] = null }
        repeat(8) { drones.increasePower() }
        drones.drones[0] = Drones.DroneInfo(bp)
        if (!drones.setDronePower(0, true)) return null
        return drones.drones[0]?.instance
    }

    private fun deadShipDrones(main: MainGame, container: GameContainer): String {
        val state = pirate(main, container, "PLAYER_SHIP_CIRCLE")
        val player = state.player
        val drone = deploy(state, state.blueprintManager["COMBAT_1"] as DroneBlueprint) ?: error("no combat drone deployed")
        val info = player.drones!!.drones[0]!!
        check(info.deployed) { "the combat drone is not deployed" }
        try {
            player.nativeDestroyed = true
            drone.destroy()
            check(info.deployed && info.bDead && info.destroyedTimer == 10f) {
                "a combat drone destroyed on a destroyed ship: deployed ${info.deployed}, dead ${info.bDead}, timer ${info.destroyedTimer}; " +
                    "the original marks it dead (timer 10) and, its DroneSystem::OnLoop no longer running, leaves it deployed"
            }
        } finally {
            player.nativeDestroyed = false
        }
        return "dead ship drones: deployed ${info.deployed}, dead ${info.bDead}, timer ${info.destroyedTimer}"
    }

    private fun crewSounds(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val crew = (state.blueprintManager["human"] as xyz.znix.xftl.crew.CrewBlueprint)
            .spawn(state.player.rooms.first(), xyz.znix.xftl.crew.AbstractCrew.SlotType.CREW)
        val hs = crew as? xyz.znix.xftl.hs.crew.HsCrewMember
        check(HS.active == (hs != null)) { "a human is ${crew::class.simpleName} with Hyperspace ${if (HS.active) "on" else "off"}" }
        val def = hs?.def
        val saved = def?.let { listOf(ArrayList(it.shootingSounds), ArrayList(it.deathSounds), ArrayList(it.deathSoundsFemale)) }
        val savedBase = def?.animBase
        val out = ArrayList<String>()
        /** [pick] from a seed whose first draw's low bit and Kotlin's top bit differ: its draws and name. */
        fun sample(pick: () -> String?): Pair<Int, String?> {
            val seed = seedWhere { l -> l.next() % 2 != l.top(1) }
            BrowserRandom.restore(seed.toString())
            var name: String? = null
            val n = drawsOf { name = pick() }
            return n to name
        }
        val r = firstDraws(seedWhere { l -> l.next() % 2 != l.top(1) }, 2)
        try {
            def?.let { it.shootingSounds.clear(); it.deathSounds.clear(); it.deathSoundsFemale.clear(); it.animBase = "human" }
            crew.info.male = true
            val (n, name) = sample { crew.deathSoundName() }
            check(n == 1 && name == "death${1 + r[0] % 2}") {
                "a man's death sound drew $n times for $name; CrewAnimation::GetDeathSound draws once, death${1 + r[0] % 2} (random32() % 2 + 1)"
            }
            out += "man $name"
            crew.info.male = false
            sample { crew.deathSoundName() }.let { (n2, name2) ->
                check(n2 == 1 && name2 == "femaleDeath${1 + r[0] % 3}") { "a woman's death sound drew $n2 times for $name2; the original draws once, femaleDeath${1 + r[0] % 3}" }
                out += "woman $name2"
            }
            sample { crew.shootingSoundName() }.let { (n2, name2) ->
                check(n2 == 1 && name2 == "crewLaser${1 + r[0] % 3}") { "a shot sound drew $n2 times for $name2; the original draws once, crewLaser${1 + r[0] % 3}" }
            }
            if (def != null) {
                // the Hyperspace hooks call super() (its draw) and then pick random32() % size from the race's list
                def.shootingSounds += "hsShot"; def.deathSounds += "hsDeath"; def.deathSoundsFemale += "hsDeathFemale"
                sample { crew.shootingSoundName() }.let { (n2, name2) ->
                    check(n2 == 2 && name2 == "hsShot") { "a one-name <shootingSounds> drew $n2 times for $name2; the hook draws super()'s pick and then the list's: 2" }
                }
                sample { crew.deathSoundName() }.let { (n2, name2) ->
                    check(n2 == 2 && name2 == "hsDeathFemale") { "a woman's one-name <deathSounds> drew $n2 times for $name2; the hook draws super()'s pick and then the list's: 2" }
                }
                crew.info.male = true
                sample { crew.deathSoundName() }.let { (n2, name2) ->
                    check(n2 == 2 && name2 == "hsDeath") { "a man's one-name <deathSounds> drew $n2 times for $name2; the hook draws super()'s pick and then the list's: 2" }
                }
                // animBase mantis: MantisAnimation::GetDeathSound (1.6.9 0x46daf0) draws nothing
                def.animBase = "mantis"
                sample { crew.deathSoundName() }.let { (n2, name2) ->
                    check(n2 == 1 && name2 == "hsDeath") { "a mantis-based race's <deathSounds> drew $n2 times for $name2; MantisAnimation's death sound draws nothing, the list once" }
                }
                def.deathSounds.clear()
                sample { crew.deathSoundName() }.let { (n2, name2) ->
                    check(n2 == 0 && name2 == "mantisDeath") { "a mantis-based race's death sound drew $n2 times for $name2; MantisAnimation::GetDeathSound draws nothing: mantisDeath" }
                }
                sample { crew.shootingSoundName() }.let { (n2, name2) ->
                    check(n2 == 2 && name2 == "hsShot") { "a mantis-based race's <shootingSounds> drew $n2 times for $name2; MantisAnimation's shot sound draws too: 2" }
                }
                out += "Hyperspace lists 2 draws, mantis base death 0"
            }
        } finally {
            if (def != null && saved != null) {
                def.shootingSounds.clear(); def.shootingSounds += saved[0]
                def.deathSounds.clear(); def.deathSounds += saved[1]
                def.deathSoundsFemale.clear(); def.deathSoundsFemale += saved[2]
                def.animBase = savedBase!!
            }
        }
        return "crew sounds: " + out.joinToString(", ")
    }

    private fun fightTarget(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val ship = state.player
        val human = state.blueprintManager["human"] as xyz.znix.xftl.crew.CrewBlueprint
        val room = ship.rooms.firstOrNull { it.cellCount >= 4 } ?: error("Fixture: no room of four cells")
        for (c in ship.crew.toList()) c.removeFromShip()
        // stunned, so nobody walks or fights: the crew loop's pass is the only thing that draws for them
        fun put(mode: xyz.znix.xftl.crew.AbstractCrew.SlotType, cell: Int): xyz.znix.xftl.crew.LivingCrew {
            val c = human.spawn(room, mode)
            ship.crew.add(c)
            c.jumpTo(room, room.slotToPoint(cell))
            c.stun(1000f)
            return c
        }
        val crew = put(xyz.znix.xftl.crew.AbstractCrew.SlotType.CREW, 0)
        state.updatePlayerCrew()
        val quiet = drawsOf { repeat(10) { state.updateGameState(DT) } }
        check(quiet == 0) { "Fixture: ten frames with the crew member alone drew $quiet times" }
        val boarders = listOf(put(xyz.znix.xftl.crew.AbstractCrew.SlotType.INTRUDER, 1),
            put(xyz.znix.xftl.crew.AbstractCrew.SlotType.INTRUDER, 2))
        state.updatePlayerCrew()
        check(ship.crew == listOf(crew) + boarders) { "Fixture: the crew list is ${ship.crew}" }

        /** One frame; the pick of the crew member's draw, the frame's first ([crew] is first in the list). */
        fun frame(): xyz.znix.xftl.crew.AbstractCrew {
            val before = BrowserRandom.snapshot()
            val d = drawsOf { state.updateGameState(DT) }
            check(d == 3) {
                "a frame with a crew member and two boarders in one room drew $d times; ShipManager::UpdateCrewMembers " +
                    "(0x4aa670) draws once for each of the three (targets[random32() % count]), stunned or not"
            }
            return boarders[Lcg(before.toLong()).next() % 2]
        }

        val first = frame()
        check(crew.enemyToAttack === first) {
            "the crew member's target is #${boarders.indexOf(crew.enemyToAttack)}, not #${boarders.indexOf(first)} (its draw, random32() % 2)"
        }
        val other = boarders.first { it !== first }
        var otherDraws = 0
        repeat(20) {
            if (frame() === other) otherDraws++
            check(crew.enemyToAttack === first) {
                "the crew member left its target for #${boarders.indexOf(crew.enemyToAttack)}; SetCurrentTarget (0x47d350) keeps it (same priority)"
            }
        }
        check(otherDraws > 0) { "Fixture: no later draw picked the other boarder" }
        other.jumpTo(room, room.slotToPoint(0))
        other.stun(1000f)
        frame()
        check(crew.enemyToAttack === other) { "a boarder moved onto the crew member's slot did not become its target" }
        return "fight target: 3 draws a frame, #${boarders.indexOf(first)} kept through $otherDraws draws of the other, the slot's boarder taken"
    }

    private fun deathSounds(main: MainGame, container: GameContainer): String {
        val state = pirate(main, container)
        val enemy = state.enemy ?: error("Fixture: no pirate")
        val (sounds, plays) = traced(state)
        try {
            return deathSoundCases(state, enemy, plays)
        } finally {
            sounds.traceSink = null
        }
    }

    private fun deathSoundCases(state: InGameState, enemy: Ship, plays: ArrayList<String>): String {
        /** [crew] starts dying: its draws and the sounds played. */
        fun dying(crew: xyz.znix.xftl.crew.AbstractCrew): Pair<Int, List<String>> {
            plays.clear()
            val n = drawsOf { crew.onStartedDying() }
            return n to plays.toList()
        }
        val out = ArrayList<String>()
        // the player's crew member: its GetDeathSound, with its draw (the same pick deathSoundName makes from this state)
        val mine = state.player.crew.filterIsInstance<xyz.znix.xftl.crew.LivingCrew>().first()
        val before = BrowserRandom.snapshot()
        var want: String? = null
        val wantDraws = drawsOf { want = mine.deathSoundName() }
        BrowserRandom.restore(before)
        dying(mine).let { (n, played) ->
            check(n == wantDraws && played == listOfNotNull(want)) {
                "the player's crew member died drawing $n times and playing $played; its GetDeathSound draws $wantDraws, $want"
            }
            out += "player's crew $played"
        }
        // the enemy's crew member: silent
        val theirs = enemy.crew.filterIsInstance<xyz.znix.xftl.crew.LivingCrew>().first { it.ownerShip === enemy }
        dying(theirs).let { (n, played) ->
            check(n == 0 && played.isEmpty()) {
                "an enemy crew member died drawing $n times and playing $played; CrewAnimation::OnUpdate (0x482420) plays a " +
                    "crew member's death sound only on the player's side (CrewAnimation iShipId 0), and draws nothing for the enemy's"
            }
            out += "enemy's crew silent"
        }
        // drones (bDrone): sysExplosion, either side, no draw
        for ((name, ship) in listOf("REPAIR" to state.player, "BATTLE" to enemy)) {
            val bp = state.blueprintManager.getOrNull(name) as? DroneBlueprint ?: error("Fixture: no $name drone")
            val drone = when (name) {
                "REPAIR" -> xyz.znix.xftl.drones.RepairDrone(bp)
                else -> xyz.znix.xftl.drones.AntiPersonnelDrone(bp)
            }
            val pawn = drone.hsIdlePawn(ship.rooms.first()) ?: error("Fixture: no $name body")
            dying(pawn).let { (n, played) ->
                check(n == 0 && played == listOf("sysExplosion")) {
                    "a ${pawn.codename} drone (${if (ship === enemy) "enemy" else "player"}) died drawing $n times and playing $played; " +
                        "its animation is a drone's (bDrone) and plays sysExplosion, drawing nothing"
                }
            }
            out += "${pawn.codename} drone sysExplosion"
        }
        return "death sounds: " + out.joinToString(", ")
    }

    private fun healthSave(main: MainGame, container: GameContainer): String {
        // Multiverse's own SHIP_LOOP script heals the player's crew to full (DirectModifyHealth(9999)) in every loop
        // at a safe beacon (no event open, no projectile, no fire, no breached system) with a healer aboard (the
        // medbay), while the profile option prof_instant_clone_heal is 1, which its new-run event sets. So this
        // fixture's crew are back at full health by the save. The case first shows that heal, then switches
        // the option off for the save it checks.
        val meta = xyz.znix.xftl.hs.lua.LuaVariables.meta
        val option = "prof_instant_clone_heal"
        var restore: Int? = null
        try {
            val healed = if (HS.luaActive) {
                val state = BrowserGameplayParityDiagnostics.fresh(main, container)
                if (meta[option] == 1) {
                    val crew = wounded(state)
                    state.updateGameState(.05f)
                    val back = crew.map { it.health.toDouble() }
                    check(crew.all { it.health == it.maxHealth }) {
                        "Fixture: with Multiverse's $option on, the wounded crew's health is $back after a loop, not full"
                    }
                    " (with Multiverse's $option on: full after one loop, $back)"
                } else ""
            } else ""
            val state = BrowserGameplayParityDiagnostics.fresh(main, container)
            restore = meta[option]
            if (restore != null) meta[option] = 0
            val crew = wounded(state)
            repeat(30) { state.updateGameState(.05f) }
            val wanted = crew.map { it.health }
            val float32 = wanted.all { java.lang.Float.intBitsToFloat(java.lang.Float.floatToIntBits(it)).toDouble() == it.toDouble() }
            check(!float32) { "Fixture: the crew healths ${wanted.map { it.toDouble() }} are float32 values, nothing a save could lose" }
            val xml = BrowserXml.write(state.saveGameState())
            main.loadSavedGame(BrowserXml.parse(xml))
            // each value is looked for in the whole loaded crew list, whatever its order
            val back = (main.currentState as InGameState).player.crew.filterIsInstance<xyz.znix.xftl.crew.LivingCrew>()
                .map { it.health.toDouble() }
            val found = wanted.map { w -> back.minByOrNull { kotlin.math.abs(it - w.toDouble()) } ?: Double.NaN }
            check(wanted.indices.all { kotlin.math.abs(found[it] - wanted[it].toDouble()) < 1e-9 }) {
                val written = Regex("health=\"([^\"]*)\"").findAll(xml).map { it.groupValues[1] }.take(8).toList()
                "crew health ${wanted.map { it.toDouble() }} came back from a save as $found (all: $back; saved $written)"
            }
            return "health save: $found$healed"
        } finally {
            restore?.let { meta[option] = it }
        }
    }

    /** Two of the player's crew wounded to values worked out at run time, so the browser build holds every digit. */
    private fun wounded(state: InGameState): List<xyz.znix.xftl.crew.LivingCrew> {
        val crew = state.player.crew.filterIsInstance<xyz.znix.xftl.crew.LivingCrew>().take(2)
        check(crew.size == 2) { "the fixture ship has ${crew.size} crew" }
        crew[0].health = crew[0].maxHealth / 3f
        crew[1].health = crew[1].maxHealth * 0.9364500427f
        return crew
    }
}
