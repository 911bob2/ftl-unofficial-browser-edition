package ftl.browser

import xyz.znix.xftl.Ship
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.events.HsReq
import xyz.znix.xftl.hs.lua.HsShipLuaState
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.Artillery
import xyz.znix.xftl.systems.SelectedTarget
import xyz.znix.xftl.systems.SystemBlueprint
import xyz.znix.xftl.weapons.AbstractProjectileWeaponInstance
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.AbstractWeaponInstance
import xyz.znix.xftl.weapons.Damage
import xyz.znix.xftl.weapons.ShieldCollisionRules

/**
 * More weapon-fire rules.
 *
 * A. A missile used (used missile). WeaponSystem::OnLoop (1.6.14 0x637190) sets the achievement flag "used_missile",
 *    which ACH_NO_MISSILES tests (0x4368e0), only when ProjectileFactory::SpendMissiles (0x40d4d0; Hyperspace's
 *    AugmentValues.cpp and CustomWeapons.cpp hooks) returns more than 0 for ship 0; no other code sets it.
 *    Checked: with the augment, a kept missile records nothing and a spent one records the flag.
 * B. A drone's weapon (drone missile, Hyperspace). SpendMissiles runs only for the weapon system's weapons; a drone
 *    fires its blueprint without a ProjectileFactory.
 *    Checked: a weapon outside the hardpoints with iSpendMissile set spends and records nothing.
 * C. A dodge at a cloaked ship's shield (cloaked shield dodge). ShipManager::CollisionMoving (0x4a5250; 1.6.9 0x499990)
 *    ends, whatever path it took, by adding the Damage's iDamage to damageCloaked (+0x890, at 0x4a5591) when the
 *    response is a dodge (type 3, CollisionShield 0x4a32b0's MISS) and the ship is cloaked (0x49b100). The write is
 *    not SunDamage's (0x4a4e80 ends at 0x4a51d7 and never touches the field).
 *    Checked on the cloaked
 *    Stealth cruiser with a shield layer: a dodge adds the iDamage (Lua's damageCloaked too), a shield hit adds nothing.
 * D. Arming a weapon while its volley leaves (arm while leaving). WeaponControl::SelectArmament (0x569290) arms a
 *    powered weapon and calls ProjectileFactory::ClearAiming (0x40cf00, Hyperspace's rewrite the same), which returns
 *    at once while 0 < targets < NumTargetsRequired.
 *    Checked with a Burst Laser II: armed while leaving it keeps the
 *    volley's aim (vanilla), armed after the volley it loses it (and with Hyperspace, whose Update takes the volley at
 *    once, always).
 * E. An "artillery" requirement (artillery req). ShipManager::OnLoop (0x4abd40) writes each system's equipment entry
 *    (0x469c10: `equipList[name] = powerState.second`) from vSystemList in turn, so ShipObject::HasEquipment (0x46d350)
 *    and Hyperspace's HasItem read the last artillery's level; Hyperspace's HasEquipment hook (CustomEvents.cpp) then
 *    takes the highest of all. Checked on the flagship with its artillery at different levels.
 */
internal object GameplayParityR34Fire3Checks {
    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val stream = BrowserRandom.nativeStream
        BrowserRandom.restore("3437")
        NativeRandom.restore("3437")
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
            case("used missile") { usedMissile(main, container) }
            case("drone missile") { droneMissile(main, container) }
            case("cloaked shield dodge") { cloakedShieldDodge(main, container) }
            case("arm while leaving") { armWhileLeaving(main, container) }
            case("artillery req") { artilleryReq(main, container) }
        } finally {
            BrowserRandom.nativeStream = stream
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "weapon fire ok: " + results.joinToString("; ")
    }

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

    private fun usedMissile(main: MainGame, container: GameContainer): String {
        var kept = 0
        var spent = 0
        var tries = 0
        var value = 0f
        while ((kept == 0 || spent == 0) && tries < 16) {
            val state = fixture(main, container)
            val player = state.player
            val enemy = state.enemy ?: error("fixture: no enemy")
            val weapons = player.weapons!!
            val artemis = mount(state, player, "MISSILES_1")
            check(artemis.type.missilesUsed == 1) { "fixture: MISSILES_1 uses ${artemis.type.missilesUsed} missiles" }
            val aug = state.blueprintManager.getOrNull(AugmentBlueprint.EXPLOSIVE_REPLICATOR) as? AugmentBlueprint
                ?: error("no EXPLOSIVE_REPLICATOR blueprint")
            player.addBlueprint(aug, true)
            check(player.hasAugment(AugmentBlueprint.EXPLOSIVE_REPLICATOR)) { "fixture: the augment did not install" }
            value = player.getAugmentValue(AugmentBlueprint.EXPLOSIVE_REPLICATOR)
            // Hyperspace's rewrite keeps the missiles with chance floor(value * 100) %: none with no value
            if (HS.active && value <= 0f) return "used missile: Hyperspace's EXPLOSIVE_REPLICATOR has no value, nothing kept"
            weapons.setAutofire(false)
            weapons.selectedTargets.targetRoom(0, enemy.rooms.first())
            artemis.timeCharged = artemis.chargeTime
            player.missilesCount = 10
            check(!state.browserAchievements.has(BrowserAchievementProgress.Action.USED_MISSILE)) { "fixture: a missile is used already" }
            BrowserRandom.restore((5000 + 7 * tries).toString())
            weapons.selectedTargets.fireChargedWeapons()
            check(artemis.isFiring) { "fixture: the Artemis did not fire" }
            // without Hyperspace its one target leaves on the next weapons loop, which spends (or keeps) the missile
            repeat(3) { weapons.update(0f) }
            val left = player.missilesCount
            val used = state.browserAchievements.has(BrowserAchievementProgress.Action.USED_MISSILE)
            tries++
            if (left == 10) {
                kept++
                check(!used) {
                    "a missile volley the Explosive Replicator made free recorded a missile used; WeaponSystem::OnLoop " +
                        "(0x637190) sets \"used_missile\" only when SpendMissiles (0x40d4d0) returns more than 0"
                }
            } else {
                check(left == 9) { "fixture: $left of 10 missiles left after one Artemis volley" }
                spent++
                check(used) { "a spent missile was not recorded as used" }
            }
        }
        check(kept > 0 && spent > 0) { "fixture: in $tries volleys $kept kept and $spent spent their missile (value $value)" }
        return "used missile: $kept free volley(s) recorded nothing, $spent spent one recorded it"
    }

    private fun droneMissile(main: MainGame, container: GameContainer): String {
        if (!HS.active) return "drone missile: Hyperspace only (vanilla's spend follows the weapons loop's targets)"
        val state = fixture(main, container)
        val player = state.player
        player.missilesCount = 10
        val w = blueprint(state, "MISSILES_1").buildInstance(player)
        check(player.hardpoints.none { it.weapon === w }) { "fixture: the weapon is on a hardpoint" }
        w.hsSpendMissile = 1
        w.hsSpendMissiles()
        check(player.missilesCount == 10) {
            "a weapon outside the weapon system spent a missile (${player.missilesCount} of 10 left); SpendMissiles' only " +
                "caller is WeaponSystem::OnLoop (0x637190) for its own weapons, and a drone has no ProjectileFactory"
        }
        check(!state.browserAchievements.has(BrowserAchievementProgress.Action.USED_MISSILE)) {
            "a weapon outside the weapon system recorded a missile used"
        }
        return "drone missile: a weapon off the hardpoints spends nothing"
    }

    private fun luaRead(expr: String): String {
        val err = xyz.znix.xftl.hs.lua.HsLua.runString("r34-f3-read", "error('@@' .. tostring($expr), 0)")
            ?: error("lua read of $expr gave nothing")
        return err.substringAfter("@@")
    }

    private const val LUA_CLOAKED = "string.format('%d', Hyperspace.ships.player.damageCloaked)"

    private fun cloakedShieldDodge(main: MainGame, container: GameContainer): String {
        if ("PLAYER_SHIP_STEALTH" !in main.gameContent.blueprintManager.blueprints.keys) return "cloaked shield dodge: no Stealth cruiser"
        val state = fixture(main, container, "PLAYER_SHIP_STEALTH")
        val player = state.player
        // a shield system in the blueprint's slot, one layer up
        if (player.shields == null) {
            val bp = state.blueprintManager["shields"] as SystemBlueprint
            val slot = player.systemSlots.firstOrNull { it.system == bp } ?: error("fixture: the Stealth cruiser has no shields slot")
            slot.room.setSystem(slot)
        }
        val shields = player.shields ?: error("fixture: no shields installed")
        player.purchasedReactorPower = maxOf(player.purchasedReactorPower, 25)
        player.updateAvailablePower()
        shields.energyLevels = maxOf(shields.energyLevels, 2)
        repeat(4) { if (shields.selectedShieldBars < 1) shields.increasePower() }
        shields.activeShields = 1
        check(shields.activeShields == 1) { "fixture: no shield layer up (power ${shields.powerSelected})" }
        val cloak = player.cloaking ?: error("fixture: the Stealth cruiser has no cloak")
        if (cloak.powerSelected == 0) cloak.increasePower()
        cloak.activateCloak()
        check(cloak.active && player.isCloakActive) { "fixture: the cloak did not start" }

        val origin = player.shieldOrigin
        val half = player.shieldHalfSize
        val outside = xyz.znix.xftl.math.ConstFPoint(origin.x + half.x * 2f, origin.y.toFloat())
        val inside = xyz.znix.xftl.math.ConstFPoint(origin.x.toFloat(), origin.y.toFloat())
        val damage = Damage.regular(2)
        val counter = state.browserAchievements.cloakedDamageAvoided
        val lua = if (HS.luaActive) luaRead(LUA_CLOAKED).toInt() else 0

        val dodge = ShieldCollisionRules.moving(player, outside, inside, damage) { true }
        check(dodge.type == 3) { "fixture: a forced dodge at the shield answered type ${dodge.type}" }
        val added = state.browserAchievements.cloakedDamageAvoided - counter
        val luaAdded = if (HS.luaActive) luaRead(LUA_CLOAKED).toInt() - lua else added
        check(added == 2 && luaAdded == 2) {
            "a shot of iDamage 2 dodged at the cloaked ship's shield added $added to ACH_STEALTH_AVOID's counter and " +
                "$luaAdded to Lua's damageCloaked; ShipManager::CollisionMoving adds the iDamage of a type 3 response on a " +
                "cloaked ship (1.6.14 0x4a5591)"
        }

        // a shield hit (type 2) adds nothing
        val hit = ShieldCollisionRules.moving(player, outside, inside, damage) { false }
        check(hit.type == 2) { "fixture: an undodged shot at the shield answered type ${hit.type}" }
        val afterHit = state.browserAchievements.cloakedDamageAvoided - counter
        check(afterHit == 2) { "a shield hit on the cloaked ship added ${afterHit - 2} to damageCloaked" }
        return "cloaked shield dodge: +2 for a dodge" + (if (HS.luaActive) " (Lua the same)" else "") + ", 0 for a hit"
    }

    private fun armWhileLeaving(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val player = state.player
        val enemy = state.enemy ?: error("fixture: no enemy")
        val weapons = player.weapons!!
        val t = weapons.selectedTargets
        val laser = mount(state, player, "LASER_BURST_2") as AbstractProjectileWeaponInstance
        val n = laser.hsNumShots
        check(n >= 2 && laser.maxTotalCharges == 1) { "fixture: LASER_BURST_2 has $n shots, ${laser.maxTotalCharges} charge levels" }
        val a = enemy.rooms.first()
        fun aimed(): xyz.znix.xftl.layout.Room? = (t.getTarget(0) as? SelectedTarget.RoomAim)?.room

        weapons.setAutofire(true)
        laser.autofireOverride = null
        t.targetRoom(0, a)
        laser.timeCharged = laser.chargeTime
        t.fireChargedWeapons()
        check(laser.isFiring) { "fixture: the Burst Laser did not fire" }
        weapons.update(0f)
        // the click on the weapon's box (or its hotkey): WeaponControl::SelectArmament
        state.shipUI.weaponHotkeyPressed(0, false)
        if (HS.active) {
            check(aimed() == null && laser.hsLastAim == null) {
                "with Hyperspace (whose Update takes the volley at once) arming after the shot kept aim ${aimed()?.id}; " +
                    "ClearAiming clears targets and lastTargets"
            }
            return "arm while leaving: Hyperspace clears the aim (no volley leaving)"
        }
        check(laser.browserTargetsLeft > 0) { "fixture: the volley has no target left on its first frame" }
        check(aimed() === a && laser.hsLastAim != null) {
            "arming the Burst Laser while its $n-shot volley leaves left aim ${aimed()?.id} (lastTargets " +
                "${laser.hsLastAim != null}), not the volley's room ${a.id}; ClearAiming (0x40cf00) returns at once while " +
                "0 < targets < NumTargetsRequired"
        }
        repeat(n - 1) { weapons.update(0f) }
        check(laser.browserTargetsLeft == 0) { "fixture: ${laser.browserTargetsLeft} targets left after $n frames" }
        state.shipUI.weaponHotkeyPressed(0, false)
        check(aimed() == null && laser.hsLastAim == null) {
            "arming the Burst Laser after its volley left aim ${aimed()?.id}; ClearAiming clears it then"
        }
        return "arm while leaving: the volley's aim stays while it leaves, goes after"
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

    private fun artilleryReq(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val boss = flagship(state) ?: return "artillery req: no ship with two artillery"
        val arts = HsShipLuaState.systemList(boss).filterIsInstance<Artillery>()
        check(arts.size >= 2) { "fixture: the flagship lists ${arts.size} artillery" }
        for (a in arts) a.energyLevels = 3
        arts.first().energyLevels = 4
        arts.last().energyLevels = 2
        val list = HsReq.equipList(state, boss, "artillery")
        val item = HsReq.hasItem(state, boss, "artillery")
        check(list == 2 && item == 2) {
            "with its artillery at ${arts.map { it.energyLevels }} (vSystemList order) the flagship's \"artillery\" " +
                "equipment is $list (HasItem $item), not the last one's 2: ShipManager::OnLoop (0x4abd40) writes each " +
                "system's entry in vSystemList's order"
        }
        if (HS.active) {
            val has = HsReq.hasEquipment(state, boss, "artillery")
            check(has == 4) { "Hyperspace's HasEquipment(\"artillery\") is $has, not the highest level 4 (CustomEvents.cpp)" }
        }
        return "artillery req: the last artillery's level" + if (HS.active) ", Hyperspace's HasEquipment the highest" else ""
    }
}
