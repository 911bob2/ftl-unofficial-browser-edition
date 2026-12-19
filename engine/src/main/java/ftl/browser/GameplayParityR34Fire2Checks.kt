package ftl.browser

import xyz.znix.xftl.AbstractSystem
import xyz.znix.xftl.Ship
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.lua.HsShipLuaState
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.sector.EventHullDamage
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.Artillery
import xyz.znix.xftl.systems.SelectedTarget
import xyz.znix.xftl.weapons.AbstractProjectileWeaponInstance
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.AbstractWeaponInstance
import kotlin.math.abs
import kotlin.random.Random

/**
 * What a volley leaving one target a frame means for the player,
 * the missiles, the artillery and the systems picked by id.
 *
 * A. An aim while the volley leaves (reaim, without Hyperspace). ProjectileFactory::Update (1.6.14 0x40dc80) takes one
 *    target a frame; while some are left ProjectileFactory::Fire (0x40d9a0) returns at once. The player's click is
 *    WeaponControl::Fire (0x56bd40): SetAutoFire from the click, Fire, disarm. So the new aim neither draws nor
 *    changes the volley or lastTargets: autofire fires at the volley's aim again, without autofire nothing is left.
 *    Checked with a Burst Laser on its volley's first frame, autofire on, off and
 *    reversed by the modifier, and after the last target has gone (the aim draws and holds again).
 * B. The missiles (last missile, missile spend). Update sets iSpendMissile when it takes a volley's last target and
 *    WeaponSystem::OnLoop (0x637190) runs SpendMissiles (0x40d4d0) after it, with the Explosive Replicator's draw; it
 *    switches a launcher off for want of missiles only once the ship has none and QueuedShots (0x40d110) is false.
 *    Checked: an Artemis with one missile launches it, then goes off; a Pegasus spends on its
 *    second frame (Hyperspace, whose Update builds the volley at once, when it starts).
 * C. The artillery's missiles (artillery missiles). ArtillerySystem::OnLoop (0x634f20) fires when ReadyToFire (0x40d000:
 *    the blueprint's missiles at most iAmmo) is true; the artillery's factory has iAmmo 0 from its constructor and only
 *    WeaponSystem::OnLoop writes it, and SpendMissiles has no other caller.
 *    Checked: a Federation cruiser artillery given an Artemis holds its charged shot; with iAmmo
 *    written it fires and the ship keeps its missiles.
 * D. The artillery by id (artillery by id). GetSystem / SystemRoom (0x49e7c0, 0x49e8e0) read systemKey[11], which
 *    AddSystem (0x4a8370) sets to every artillery it adds: the last one. Hard's candidate test reads
 *    artillerySystems[0] (0x62b541), the first. Checked on the flagship: the
 *    system of id 11 (the AI's aim and hacking target) and Hard's candidate pick are its last artillery, while the
 *    candidate test follows the first one's charge.
 * E. An event's random system (event damage). The player's event damage (0x612d90) takes GetSystemList (0x49e1d0)
 *    [random32() % size]: vSystemList, not the rooms' order. Checked on the Kestrel with a draw where the two differ.
 * F. A shot's dodge on a cloaked ship (cloaked dodge). ShipManager::DamageArea (0x4a6100) adds the Damage's iDamage to
 *    damageCloaked (+0x890) when it misses a cloaked ship (Hyperspace's DAMAGE_AREA MISS and its rewrite do the same).
 *    Projectile::CollisionCheck's handling of a dodge response adds nothing (the dodge at the shield is counted by
 *    ShipManager::CollisionMoving 0x4a5250 itself: GameplayParityR34Fire3Checks).
 *    Checked on the cloaked Stealth cruiser: the response's handling adds nothing, a shot missing the
 *    jumping ship at the hull adds its iDamage to both.
 * G. The hull number of a shot (hit number). DamageArea shows the hull number (or RESIST) at its location, the shot's
 *    target point (1.6.14 0x4a6100, Hyperspace's rewrite the same). Checked
 *    with a forced hit away from the centre of a two-by-two room.
 * H. A script's damageCloaked (lua damageCloaked, Hyperspace). ShipManager::OnLoop (0x4abd40) earns ACH_STEALTH_AVOID
 *    from the field itself, so a script's write is the counter.
 */
internal object GameplayParityR34Fire2Checks {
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
            case("reaim") { reaim(main, container) }
            case("last missile") { lastMissile(main, container) }
            case("missile spend") { missileSpend(main, container) }
            case("artillery missiles") { artilleryMissiles(main, container) }
            case("artillery by id") { artilleryById(main, container) }
            case("event damage") { eventDamage(main, container) }
            case("cloaked dodge") { cloakedDodge(main, container) }
            case("hit number") { hitNumber(main, container) }
            case("lua damageCloaked") { luaDamageCloaked(main, container) }
        } finally {
            BrowserRandom.nativeStream = stream
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "volleys leaving ok: " + results.joinToString("; ")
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

    /** The combat stream's generator as a random source, keeping every random32() it gave. */
    private class Rec(seed: Long) : Random() {
        private var s = seed and MASK
        override fun nextBits(bitCount: Int): Int {
            if (bitCount == 0) return 0
            s = (s * 0x5DEECE66DL + 11) and MASK
            return (s ushr (48 - bitCount)).toInt()
        }
    }

    /** The first seed whose first [count] random32() values (combat stream) [ok] accepts. */
    private fun seedWhere(count: Int, what: String, ok: (List<Int>) -> Boolean): Long {
        for (seed in 1L..200_000L) {
            var s = seed and MASK
            val values = List(count) { s = (s * 0x5DEECE66DL + 11) and MASK; (s ushr 17).toInt() }
            if (ok(values)) return seed
        }
        error("no seed in 200000 where $what")
    }

    /** NativeRandom's next31() from a [NativeRandom.restore] value. */
    private fun native31(state: Long): Int = ((state * 0x5851F42D4C957F2DL + 1L) ushr 33).toInt()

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

    /** Frames of the whole game until [weapon]'s volley is over; the projectiles [ship] launched meanwhile. */
    private fun untilIdle(main: MainGame, container: GameContainer, ship: Ship, weapon: AbstractWeaponInstance): Int {
        val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Any, Boolean>())
        seen.addAll(ship.projectiles)
        var launched = 0
        var frames = 0
        while (frames++ < 600) {
            main.update(container, 1f / 60f)
            for (p in ship.projectiles) if (seen.add(p)) launched++
            if (frames > 3 && !weapon.isFiring) break
        }
        check(!weapon.isFiring) { "fixture: the volley never ended" }
        return launched
    }

    private fun reaim(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val player = state.player
        val enemy = state.enemy ?: error("fixture: no enemy")
        val weapons = player.weapons!!
        val t = weapons.selectedTargets
        val laser = mount(state, player, "LASER_BURST_2") as AbstractProjectileWeaponInstance
        val n = laser.hsNumShots
        check(n >= 2 && laser.maxTotalCharges == 1) { "fixture: LASER_BURST_2 has $n shots, ${laser.maxTotalCharges} charge levels" }
        val a = enemy.rooms.first()
        val b = enemy.rooms.last()
        fun aimed(): Room? = (t.getTarget(0) as? SelectedTarget.RoomAim)?.room

        /** A volley at a, then on its first frame a click at b: the click's draws. */
        fun clickWhileLeaving(autofire: Boolean, modifier: Boolean): Int {
            weapons.setAutofire(autofire)
            laser.autofireOverride = null
            t.targetRoom(0, a)
            laser.timeCharged = laser.chargeTime
            t.fireChargedWeapons()
            check(laser.isFiring) { "fixture: the Burst Laser did not fire" }
            weapons.update(0f)
            // the UI sets the click's autofire (the modifier reverses the ship's) before it aims
            laser.autofireOverride = if (modifier) !autofire else null
            val before = BrowserRandom.snapshot()
            t.targetRoom(0, b)
            return draws(before, BrowserRandom.snapshot())
        }

        if (HS.active) {
            // Hyperspace's Update takes the whole volley at once: the click is an aim like any other
            val got = clickWhileLeaving(autofire = true, modifier = false)
            check(got == 1 && aimed() === b) { "with Hyperspace a click after the volley started drew $got times, aim ${aimed()?.id}" }
            untilIdle(main, container, player, laser)
            return "reaim: Hyperspace takes the click (no volley leaving)"
        }

        var angle0 = 0f
        run {
            val got = clickWhileLeaving(autofire = true, modifier = false)
            check(got == 0) {
                "a click while the $n-shot volley leaves drew $got times; ProjectileFactory::Fire (0x40d9a0) returns at once " +
                    "while 0 < targets < NumTargetsRequired"
            }
            check(aimed() === a) { "autofire: after a click at room ${b.id} while the volley leaves the aim is room ${aimed()?.id}, not the volley's ${a.id}" }
            angle0 = laser.currentEntryAngle
            // the rest of the volley's targets go; then the weapon takes aims again
            repeat(n - 1) { weapons.update(0f) }
            val before = BrowserRandom.snapshot()
            t.targetRoom(0, b)
            val again = draws(before, BrowserRandom.snapshot())
            check(again == 1 && aimed() === b) {
                "once the volley's last target has gone a click drew $again times and aims at room ${aimed()?.id}, not one draw and ${b.id}"
            }
            untilIdle(main, container, player, laser)
        }
        run {
            val got = clickWhileLeaving(autofire = false, modifier = false)
            check(got == 0 && aimed() == null) {
                "no autofire: a click while the volley leaves drew $got times and left aim ${aimed()?.id}; the click is dropped " +
                    "and nothing refills the targets"
            }
            repeat(n - 1) { weapons.update(0f) }
            untilIdle(main, container, player, laser)
        }
        run {
            val got = clickWhileLeaving(autofire = false, modifier = true)
            check(got == 0 && aimed() === a) {
                "a click reversing autofire while the volley leaves drew $got times and left aim ${aimed()?.id}; WeaponControl::Fire " +
                    "(0x56bd40) sets the autofire, the volley's aim (lastTargets) stays"
            }
            repeat(n - 1) { weapons.update(0f) }
            untilIdle(main, container, player, laser)
        }
        return "reaim: a click while a $n-shot volley leaves draws nothing and keeps the volley's aim (angle ${angle0.toInt()})"
    }

    /** The last missile leaves, then the launcher goes off. */
    private fun lastMissile(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val player = state.player
        val enemy = state.enemy ?: error("fixture: no enemy")
        val weapons = player.weapons!!
        val t = weapons.selectedTargets
        player.missilesCount = 1
        val artemis = mount(state, player, "MISSILES_1")
        check(artemis.type.missilesUsed == 1 && artemis.hsNumShots == 1) { "fixture: MISSILES_1 is no one-shot, one-missile launcher" }
        check(artemis.isPowered) { "fixture: the Artemis is not powered" }
        weapons.setAutofire(false)
        t.targetRoom(0, enemy.rooms.first())
        artemis.timeCharged = artemis.chargeTime
        val launched = untilIdle(main, container, player, artemis)
        check(launched == 1) {
            "with one missile the Artemis launched $launched; WeaponSystem::OnLoop (0x637190) switches it off only once its " +
                "shot is out (QueuedShots 0x40d110), before SpendMissiles takes the missile"
        }
        check(player.missilesCount == 0) { "${player.missilesCount} missiles left after the last one" }
        repeat(3) { main.update(container, 1f / 60f) }
        check(!artemis.isPowered) { "the Artemis stays powered with no missile left" }
        return "last missile: launched, then the Artemis goes off"
    }

    /** A two-shot launcher spends when its second target goes (Hyperspace: when the volley is built). */
    private fun missileSpend(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val player = state.player
        val enemy = state.enemy ?: error("fixture: no enemy")
        val weapons = player.weapons!!
        val t = weapons.selectedTargets
        player.missilesCount = 5
        val name = twoShotLauncher(state) ?: return "missile spend: no launcher of two shots for one missile"
        val pegasus = mount(state, player, name)
        val n = pegasus.hsNumShots
        check(n >= 2 && pegasus.type.missilesUsed == 1) { "fixture: $name has $n shots, ${pegasus.type.missilesUsed} missiles" }
        check(pegasus.isPowered) { "fixture: the $name is not powered" }
        weapons.setAutofire(false)
        t.targetRoom(0, enemy.rooms.first())
        pegasus.timeCharged = pegasus.chargeTime
        t.fireChargedWeapons()
        check(pegasus.isFiring) { "fixture: the $name did not fire" }
        val seen = ArrayList<Int>()
        seen += player.missilesCount
        repeat(n) { weapons.update(0f); seen += player.missilesCount }
        val want = if (HS.active) List(n + 1) { 4 } else List(n) { 5 } + 4
        check(seen == want) {
            "a $n-shot Pegasus with 5 missiles: $seen at its start and over its frames, not $want (" + (if (HS.active)
                "Hyperspace's Update builds the volley at once and SpendMissiles follows" else "Update sets iSpendMissile " +
                "when it takes the last target, one a frame") + ")"
        }
        untilIdle(main, container, player, pegasus)
        return "missile spend: a $n-shot $name spends ${if (HS.active) "at its start" else "on frame $n"}"
    }

    /** The Pegasus, else the data's first missile launcher of two or more shots for one missile. */
    private fun twoShotLauncher(state: InGameState): String? {
        fun fits(bp: Any?) = bp is xyz.znix.xftl.weapons.MissileBlueprint && bp.shots >= 2 && bp.missilesUsed == 1 &&
            (bp.chargeLevels ?: 1) <= 1
        if (fits(state.blueprintManager.getOrNull("MISSILES_BURST"))) return "MISSILES_BURST"
        return state.blueprintManager.blueprints.entries.firstOrNull { fits(it.value) }?.key
    }

    private fun artilleryMissiles(main: MainGame, container: GameContainer): String {
        if ("PLAYER_SHIP_FED" !in main.gameContent.blueprintManager.blueprints.keys) return "artillery missiles: no Federation cruiser"
        val state = fixture(main, container, "PLAYER_SHIP_FED")
        val player = state.player
        val art = player.artillery.firstOrNull() ?: error("fixture: the Federation cruiser has no artillery")
        val w = blueprint(state, "MISSILES_1").buildInstance(player)
        w.bindToArtillery(art)
        art.hsSetWeapon(w)
        player.purchasedReactorPower = 25
        player.updateAvailablePower()
        art.energyLevels = 4
        repeat(6) { art.increasePower() }
        check(art.powerSupplied > 0) { "fixture: the artillery is not powered" }
        player.missilesCount = 10
        // Hyperspace's targetable artillery (OnLoop_HS_ManualTarget) fires only at the player's aim: give it one
        val manual = xyz.znix.xftl.hs.systems.HsArtillery.manual(player)
        if (manual) {
            val enemy = state.enemy ?: error("fixture: no enemy")
            val aim = SelectedTarget.RoomAim(enemy.rooms.first(), w as xyz.znix.xftl.weapons.IRoomTargetingWeapon, -1)
            xyz.znix.xftl.hs.systems.HsArtillery.setAim(art, aim)
        }
        // charged: with Lua the artillery takes its charge from the weapon's timeCharged when that changed
        w.timeCharged = w.chargeTime
        art.browserSetCharge(1f)
        val shots = art.browserShots
        val before = BrowserRandom.snapshot()
        art.update(0f)
        val n = draws(before, BrowserRandom.snapshot())
        check(art.browserShots == shots && n == 0) {
            "an artillery with a missile weapon fired (${art.browserShots - shots} volleys, $n draws); ReadyToFire (0x40d000) " +
                "needs the blueprint's missiles at most iAmmo, 0 on an artillery's factory"
        }
        check(player.missilesCount == 10) { "the artillery took missiles: ${player.missilesCount} of 10 left" }
        // a script's write of iAmmo lets it fire; SpendMissiles never runs for it
        w.hsLuaAmmo = 1
        art.update(0f)
        check(art.browserShots == shots + 1) {
            "with iAmmo 1 the artillery did not fire" + if (manual) " (aim ${xyz.znix.xftl.hs.systems.HsArtillery.aim(art) != null})" else ""
        }
        check(player.missilesCount == 10) { "the artillery's volley took the ship's missiles: ${player.missilesCount} of 10 left" }
        return "artillery missiles: held at iAmmo 0, fired at 1, no missile spent"
    }

    /** The Stealth cruiser, cloaked, its shields down: null without it in the data. */
    private fun cloaked(main: MainGame, container: GameContainer): InGameState? {
        if ("PLAYER_SHIP_STEALTH" !in main.gameContent.blueprintManager.blueprints.keys) return null
        val state = fixture(main, container, "PLAYER_SHIP_STEALTH")
        val player = state.player
        val cloak = player.cloaking ?: error("fixture: the Stealth cruiser has no cloak")
        if (cloak.powerSelected == 0) cloak.increasePower()
        cloak.activateCloak()
        check(cloak.active && player.isCloakActive) { "fixture: the cloak did not start" }
        check((player.shields?.activeShields ?: 0) == 0) { "fixture: the Stealth cruiser's shields are up" }
        return state
    }

    /** An enemy's Burst Laser shot in [room]'s ship's space, at [at] already. */
    private fun shotAt(state: InGameState, room: Room, at: xyz.znix.xftl.math.IPoint): xyz.znix.xftl.weapons.LaserBlastProjectile {
        val shot = xyz.znix.xftl.weapons.LaserBlastProjectile(blueprint(state, "LASER_BURST_1"), room)
        shot.hsOwnerId = 1
        shot.hsCurrentSpace = room.ship
        shot.setInitialPath(at, at)
        return shot
    }

    private fun luaRead(expr: String): String {
        val err = xyz.znix.xftl.hs.lua.HsLua.runString("r34-f2-read", "error('@@' .. tostring($expr), 0)")
            ?: error("lua read of $expr gave nothing")
        return err.substringAfter("@@")
    }

    private const val LUA_CLOAKED = "string.format('%d', Hyperspace.ships.player.damageCloaked)"

    private fun cloakedDodge(main: MainGame, container: GameContainer): String {
        val state = cloaked(main, container) ?: return "cloaked dodge: no Stealth cruiser"
        val player = state.player
        val room = player.rooms.firstOrNull { it.system == null } ?: player.rooms.first()
        val counter = state.browserAchievements.cloakedDamageAvoided
        val lua = if (HS.luaActive) luaRead(LUA_CLOAKED).toInt() else 0

        // Projectile::CollisionCheck's handling of a dodge response: nothing counted there (CollisionMoving counts it)
        val shielded = shotAt(state, room, room.pixelCentre)
        val response = xyz.znix.xftl.weapons.ProjectileCollisionResponse().also { it.type = 3 }
        shielded.applyNativeShieldResponse(response, shielded.computeDamage())
        val atShield = state.browserAchievements.cloakedDamageAvoided - counter
        check(atShield == 0) {
            "handling a dodge response added $atShield to damageCloaked; only CollisionMoving (0x4a5591) and DamageArea's " +
                "miss (0x4a6100) add to it"
        }

        // DamageArea's miss: the jumping ship dodges before any roll (GetDodged 0x4a00d0)
        val shot = shotAt(state, room, room.pixelCentre)
        val iDamage = shot.computeDamage().hullDamage
        player.browserJumping = true
        try {
            shot.nativeUpdate(1f / 64f, player)
        } finally {
            player.browserJumping = false
        }
        check(shot.diagnosticMissed()) { "fixture: the shot did not miss the jumping ship" }
        val counted = state.browserAchievements.cloakedDamageAvoided - counter
        val luaCounted = if (HS.luaActive) luaRead(LUA_CLOAKED).toInt() - lua else counted
        check(counted == iDamage && luaCounted == iDamage) {
            "a shot of iDamage $iDamage missing the cloaked ship at the hull added $counted to ACH_STEALTH_AVOID's counter " +
                "and $luaCounted to Lua's damageCloaked; DamageArea's miss (0x4a6100) adds iDamage to the one field (+0x890)"
        }
        return "cloaked dodge: the shield's dodge 0, the hull's miss $iDamage" + if (HS.luaActive) " (Lua the same)" else ""
    }

    private fun hitNumber(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val player = state.player
        val room = player.rooms.firstOrNull { it.system == null && it.width >= 2 && it.height >= 2 }
            ?: player.rooms.firstOrNull { it.width >= 2 && it.height >= 2 } ?: error("fixture: no room of two by two")
        val centre = room.pixelCentre
        val at = xyz.znix.xftl.math.ConstPoint(centre.x - 17, centre.y - 17)
        check(room.containsShipSpace(at)) { "fixture: (${at.x}, ${at.y}) is not in room ${room.id}" }
        val shot = shotAt(state, room, at)
        shot.diagnosticForceHit()
        // no shield in the way: the shot's last position may lie outside the bubble (Hyperspace keeps its own)
        player.shields?.activeShields = 0
        val hull = player.health
        player.damageNumbers.clear()
        shot.nativeUpdate(1f / 64f, player)
        val numbers = player.damageNumbers.map { "(${it.x.toInt()}, ${it.y.toInt()})" }
        val atHit = player.damageNumbers.any { abs(it.y - (at.y - 30)) < 0.5f && abs(it.x - at.x) <= 10f }
        val atCentre = player.damageNumbers.any { abs(it.y - (centre.y - 30)) < 0.5f && abs(it.x - centre.x) <= 10f }
        player.damageNumbers.clear()
        check(player.health < hull) {
            "fixture: the forced shot did not hit (hull $hull, now ${player.health}, missed ${shot.diagnosticMissed()}, " +
                "dying ${shot.deathAnimationRunning})"
        }
        check(atHit && !atCentre) {
            "a shot hitting (${at.x}, ${at.y}) in room ${room.id} showed its number at $numbers; DamageArea (0x4a6100) shows " +
                "the hull number at its location (${at.x} +-10, ${at.y - 30}), not at the room's centre (${centre.x}, ${centre.y - 30})"
        }
        return "hit number: at the hit point ${numbers.joinToString()}"
    }

    private fun luaDamageCloaked(main: MainGame, container: GameContainer): String {
        if (!HS.active) return "lua damageCloaked: Hyperspace only"
        check(HS.luaActive) { "Lua is not running in a Hyperspace session" }
        val state = cloaked(main, container) ?: return "lua damageCloaked: no Stealth cruiser"
        val err = xyz.znix.xftl.hs.lua.HsLua.runString("r34-f2-write", "Hyperspace.ships.player.damageCloaked = 5")
        check(err == null) { "lua write: $err" }
        val counter = state.browserAchievements.cloakedDamageAvoided
        val read = luaRead(LUA_CLOAKED)
        check(counter == 5 && read == "5") {
            "a script's write of 5 to the cloaked player's damageCloaked left ACH_STEALTH_AVOID's counter at $counter " +
                "(Lua reads $read); ShipManager::OnLoop (0x4abd40) earns it from that field (+0x890)"
        }
        return "lua damageCloaked: a write of 5 is the achievement's counter"
    }

    /** The flagship's first stage (or another blueprint with several artillery), as the boss fight builds it. */
    private fun flagship(state: InGameState): Ship? {
        val names = listOf("BOSS_1_NORMAL_DLC", "BOSS_1_NORMAL", "BOSS_1_EASY_DLC", "BOSS_1_EASY", "BOSS_1")
        for (name in names) {
            val bp = (state.blueprintManager.blueprints[name] as? xyz.znix.xftl.LazyShipBlueprint)?.real ?: continue
            if (bp.systems.count { it.systemName == "artillery" } < 2) continue
            return Ship(bp, state, null, null, null).also { it.loadDefaultContents() }
        }
        return null
    }

    private fun artilleryById(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val boss = flagship(state) ?: return "artillery by id: no ship with two artillery"
        val arts = HsShipLuaState.systemList(boss).filterIsInstance<Artillery>()
        check(arts.size >= 2) { "fixture: the flagship lists ${arts.size} artillery" }
        val first = arts.first()
        val last = arts.last()
        check(BrowserEnemyTargeting.system(boss, 11) === last) {
            "the flagship's system of id 11 is the artillery in room ${BrowserEnemyTargeting.system(boss, 11)?.room?.id}, not the last " +
                "added (room ${last.room?.id}): GetSystem reads systemKey[11], which AddSystem (0x4a8370) sets to each one it adds"
        }

        // Hard: the candidate test reads the first artillery's charge, the room aimed at is SystemRoom(11)'s
        for (a in arts) a.browserWeapon.timeCharged = if (a === first) 0f else 10f
        val candidates = BrowserEnemyTargeting.hardCandidates(state.player, boss)
        val at = candidates.indexOf(11)
        check(at >= 0) { "the flagship's first artillery charged below 4 s is no Hard candidate ($candidates)" }
        val seed = seedWhere(2, "Hard takes the artillery candidate") { v -> v[0] % 100 < 25 && v[1] % candidates.size == at }
        val got = BrowserEnemyTargeting.chooseSystem(state.player, boss, Difficulty.HARD, Rec(seed))
        check(got === last) {
            "Hard's artillery candidate aims at the artillery in room ${got?.room?.id}, not SystemRoom(11)'s (the last added, " +
                "room ${last.room?.id}; system pick 0x62b200)"
        }
        for (a in arts) a.browserWeapon.timeCharged = if (a === first) 10f else 0f
        check(11 !in BrowserEnemyTargeting.hardCandidates(state.player, boss)) {
            "the artillery is a Hard candidate though the first one is charged past 4 s (the test reads artillerySystems[0])"
        }
        return "artillery by id: the flagship's last artillery (room ${last.room?.id}) for id 11 and Hard's candidate"
    }

    private fun eventDamage(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val player = state.player
        val list: List<AbstractSystem> = HsShipLuaState.systemList(player).toList()
        val rooms: List<AbstractSystem> = player.systems.toList()
        check(list.size == rooms.size) { "fixture: vSystemList has ${list.size} systems, the ship ${rooms.size}" }
        var seed = 0L
        for (s in 1L..100_000L) {
            val v = native31(s)
            val a = list[v % list.size]
            val b = rooms[v % rooms.size]
            if (a !== b && a.room != null && a.room !== b.room) { seed = s; break }
        }
        check(seed != 0L) { "fixture: no draw where vSystemList and the rooms' order differ" }
        val v = native31(seed)
        val want = list[v % list.size]
        val before = list.associateWith { it.damagedEnergyLevels }
        NativeRandom.restore(seed.toString())
        state.applyEventDamage(EventHullDamage(1, "random", false, false))
        val hit = list.filter { it.damagedEnergyLevels > before.getValue(it) }
        check(hit == listOf(want)) {
            "random32() = $v: an event's damage to a random system hit ${hit.map { it.blueprint.name }}, not " +
                "${want.blueprint.name} (GetSystemList 0x49e1d0 [r % ${list.size}], vSystemList's order)"
        }
        return "event damage: ${want.blueprint.name} from vSystemList"
    }
}
