package ftl.browser

import xyz.znix.xftl.Ship
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.RealSoundManager
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input
import xyz.znix.xftl.systems.Artillery
import xyz.znix.xftl.systems.SelectedTarget
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.AbstractWeaponInstance

/**
 * What a click or hotkey on a weapon box does.
 * WeaponControl::SelectArmament (1.6.14 0x569290) is reached by ArmamentControl::KeyDown (0x56ee50, the box's hotkey
 * without Shift) and the box's release (0x56fab0); DeselectArmament (0x569180) by the hotkey with Shift and the box's
 * right click (0x56edd0). Hyperspace's hook (CustomWeapons.cpp) runs before the original.
 *
 * A. A hacked weapons system (hacked box). On a powered box SelectArmament returns while the weapon's iHackLevel is
 *    above 1 (0x5692f9); on an unpowered box it first disarms, then a missile weapon with no missile starts NO MISSILES,
 *    then a locked system (SystemLocked 0x49e860: ion, a held lock, the hacking pulse) plays powerUpFail. Deselect on a
 *    locked system plays powerUpFail too.
 * B. An ionised weapons system (locked deselect). DeselectArmament plays powerUpFail and keeps the power.
 * C. The missile test (missile test). The unpowered box's test is (missiles != 0) > GetMissileCount (0x5693b7..0x5693cd):
 *    a weapon using two missiles with one left goes on to the power checks.
 * D. The box messages (box messages). WarningMessage::Start (0x5d7a50) leaves a running message alone and SetText
 *    (0x5d7890) restarts it only for another text; NO MISSILES stops the system message and the system message stops
 *    NO MISSILES (0x569454 / 0x569672).
 * E. Ctrl (force_autofire) at the box (ctrl at the box). Neither the hotkey nor the box's release reads it; the key
 *    counts while held at the aim (CApp::OnKeyDown 0x402010 / OnKeyUp 0x401f50 set and clear it; CombatControl's click
 *    reads it, WeaponControl::OnLoop 0x56c1a0 shows it on the boxes).
 * F. The shot limit (shot limit, Hyperspace). The hook stops the shot-limit message at every SelectArmament before
 *    anything else.
 * G. An empty box's hotkey (empty box). ArmamentControl::KeyDown skips an empty box, so CombatControl::KeyDown (0x5818f0)
 *    keeps the beam being drawn.
 * H. An armed artillery (artillery disarm, Hyperspace's aimed artillery). The unpowered box's disarm clears armedWeapon,
 *    which the artillery is while armed (CombatControl::ArmArtillery).
 * I. The weapon's hack level (weapon hack level, Hyperspace scripts). The powered box tests the weapon's iHackLevel, which
 *    WeaponSystem::OnLoop (0x637190) sets through SetHacked (0x40cc80) to iHackEffect only while bUnderAttack, else 0;
 *    a script's SetHacked holds until then.
 */
internal object GameplayParityR34Fire4Checks {
    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val stream = BrowserRandom.nativeStream
        BrowserRandom.restore("3438")
        NativeRandom.restore("3438")
        BrowserRandom.nativeStream = false
        val results = ArrayList<String>()
        val failures = ArrayList<String>()
        fun case(name: String, block: () -> String) {
            try {
                results += block()
            } catch (e: Throwable) {
                failures += "$name: " + (e.message ?: e::class.simpleName)
            } finally {
                BrowserEngine.resetInput()
            }
        }
        try {
            case("hacked box") { hackedBox(main, container) }
            case("locked deselect") { lockedDeselect(main, container) }
            case("missile test") { missileTest(main, container) }
            case("box messages") { boxMessages(main, container) }
            case("ctrl at the box") { ctrlAtTheBox(main, container) }
            case("shot limit") { shotLimit(main, container) }
            case("empty box") { emptyBox(main, container) }
            case("artillery disarm") { artilleryDisarm(main, container) }
            case("weapon hack level") { weaponHackLevel(main, container) }
        } finally {
            BrowserRandom.nativeStream = stream
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "weapon box ok: " + results.joinToString("; ")
    }

    private fun fixture(main: MainGame, container: GameContainer): InGameState {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        state.debugFlags.noEnemyFire.set = true
        state.debugFlags.noCrewDamage.set = true
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        return state
    }

    private fun blueprint(state: InGameState, name: String): AbstractWeaponBlueprint =
        state.blueprintManager.getOrNull(name) as? AbstractWeaponBlueprint ?: error("no $name blueprint")

    /**
     * The player's first four weapon slots hold [names] (null: empty), all off, nothing armed, the reactor ample and the
     * weapons system at 8 bars; then [powered] are switched on.
     */
    private fun equip(state: InGameState, names: List<String?>, powered: List<Int>): List<AbstractWeaponInstance?> {
        val ship = state.player
        val weapons = ship.weapons ?: error("fixture: the ship has no weapons system")
        check((ship.weaponSlots ?: 0) >= names.size) { "fixture: ${ship.weaponSlots} weapon slots" }
        for (hp in ship.hardpoints) hp.weapon?.let { weapons.setWeaponPower(it, false) }
        ship.purchasedReactorPower = maxOf(ship.purchasedReactorPower, 25)
        ship.updateAvailablePower()
        weapons.energyLevels = 8
        val out = names.mapIndexed { i, n ->
            val w = n?.let { blueprint(state, it).buildInstance(ship) }
            ship.hardpoints[i].weapon = w
            w?.bindToWeaponsSystem(weapons)
            w
        }
        ship.cargoUpdated()
        for (hp in ship.hardpoints) hp.weapon?.let { if (it.isPowered) weapons.setWeaponPower(it, false) }
        ship.updateAvailablePower()
        for (i in powered) {
            val w = out[i] ?: error("fixture: slot $i is empty")
            check(weapons.setWeaponPower(w, true) && w.isPowered) { "fixture: ${w.type.name} in slot $i did not power" }
        }
        state.shipUI.onJump()
        state.clickEvent = null
        val warnings = state.shipUI.diagnosticWarnings
        for (name in listOf("noMissiles", "weaponPower", "noPower", "shotLimit")) warnings[name]?.let { if (it.isRunning) it.stop() }
        return out
    }

    /** The sound manager's played samples ("play <name>") while [block] runs. */
    private fun sounds(state: InGameState, block: (ArrayList<String>) -> String): String {
        val sounds = state.content.sounds as? RealSoundManager ?: error("fixture: no sound manager")
        val log = ArrayList<String>()
        sounds.traceSink = { kind, name -> if (kind == "play") log += name }
        try {
            return block(log)
        } finally {
            sounds.traceSink = null
        }
    }

    private fun hackedBox(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val ship = state.player
        val weapons = ship.weapons!!
        val (on, off, missile) = equip(state, listOf("LASER_BURST_1", "LASER_BURST_1", "MISSILES_1", null), listOf(0))
        if (ship.hacking == null) {
            val slot = ship.systemSlots.firstOrNull { it.system.name == "hacking" && it.room.system == null }
                ?: return "hacked box: no free hacking slot"
            slot.room.setSystem(slot)
        }
        val hacking = ship.hacking ?: error("fixture: no hacking system")
        val noMissiles = state.shipUI.diagnosticWarnings.getValue("noMissiles")
        return sounds(state) { log ->
            try {
                weapons.hackedBy = hacking
                hacking.hsSetHacking(true)
                check(weapons.isHackActive && weapons.isPowerLocked) { "fixture: the weapons system is not in a hacking pulse" }
                state.shipUI.weaponHotkeyPressed(0, false)
                check(state.clickEvent == null) { "a powered weapon in the hacking pulse was armed; SelectArmament returns (iHackLevel 2)" }

                log.clear()
                state.shipUI.weaponHotkeyPressed(1, false)
                check(!off!!.isPowered && "powerUpFail" in log) {
                    "an unpowered weapon's box in the hacking pulse played $log (powered ${off.isPowered}); SelectArmament: " +
                        "SystemLocked, powerUpFail"
                }

                ship.missilesCount = 0
                log.clear()
                state.shipUI.weaponHotkeyPressed(2, false)
                check(!missile!!.isPowered && noMissiles.isRunning && "powerUpFail" in log) {
                    "a missile weapon without missiles in the hacking pulse: NO MISSILES ${noMissiles.isRunning}, sounds $log; " +
                        "SelectArmament tests the missiles before the lock"
                }

                log.clear()
                state.shipUI.weaponHotkeyPressed(0, true)
                check(on!!.isPowered && "powerUpFail" in log) {
                    "Shift on a weapon in the hacking pulse played $log (powered ${on.isPowered}); DeselectArmament: powerUpFail"
                }
                "hacked box: powered box ignored, unpowered box powerUpFail, NO MISSILES first, Shift powerUpFail"
            } finally {
                weapons.hackedBy = null
                hacking.hsSetHacking(false)
            }
        }
    }

    private fun lockedDeselect(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val weapons = state.player.weapons!!
        val on = equip(state, listOf("LASER_BURST_1", null, null, null), listOf(0))[0]!!
        return sounds(state) { log ->
            try {
                weapons.ionTimer = 5f
                check(weapons.isPowerLocked) { "fixture: the ionised weapons system is not locked" }
                state.shipUI.weaponHotkeyPressed(0, true)
                check(on.isPowered && "powerUpFail" in log && "powerDownSystem" !in log) {
                    "Shift on an ionised weapons system played $log (powered ${on.isPowered}); DeselectArmament: powerUpFail, power kept"
                }
                weapons.ionTimer = 0f
                log.clear()
                state.shipUI.weaponHotkeyPressed(0, true)
                check(!on.isPowered && "powerDownSystem" in log && "powerUpFail" !in log) { "Shift unlocked played $log (powered ${on.isPowered})" }
                "locked deselect: powerUpFail, then powerDownSystem"
            } finally {
                weapons.ionTimer = 0f
            }
        }
    }

    private fun missileTest(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val ship = state.player
        val weapons = ship.weapons!!
        val t = state.translator
        val (_, _, missile) = equip(state, listOf("LASER_BURST_2", null, "MISSILES_1", null), listOf(0))
        val full = weapons.powerSelected
        weapons.energyLevels = full
        val bp = missile!!.type
        val uses = bp.missilesUsed
        val warnings = state.shipUI.diagnosticWarnings
        val noMissiles = warnings.getValue("noMissiles")
        val box = warnings.getValue("weaponPower")
        try {
            bp.missilesUsed = 2
            ship.missilesCount = 1
            check(weapons.powerSelected == full) { "fixture: the weapons system holds ${weapons.powerSelected} of $full" }
            state.shipUI.weaponHotkeyPressed(2, false)
            check(!missile.isPowered && !noMissiles.isRunning && box.isRunning && box.text == t["warning_no_system_power"]) {
                "a weapon using 2 missiles with 1 left in a full system: NO MISSILES ${noMissiles.isRunning}, system message " +
                    "${box.isRunning} '${box.text}'; SelectArmament's test is (missiles != 0) > missile count, then the power"
            }
            return "missile test: 2 used, 1 left goes on to the system message"
        } finally {
            bp.missilesUsed = uses
        }
    }

    private fun boxMessages(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val ship = state.player
        val (_, off, missile) = equip(state, listOf("LASER_BURST_2", "LASER_BURST_1", "MISSILES_1", null), listOf(0))
        ship.weapons!!.energyLevels = ship.weapons!!.powerSelected
        val warnings = state.shipUI.diagnosticWarnings
        val noMissiles = warnings.getValue("noMissiles")
        val box = warnings.getValue("weaponPower")
        // the messages' clock, half a second between the clicks
        val base = System.nanoTime()
        try {
            xyz.znix.xftl.game.WarningFlasher.diagnosticClock = base
            state.shipUI.weaponHotkeyPressed(1, false)
            check(!off!!.isPowered && box.isRunning) { "fixture: the full system's refusal showed no message" }
            val first = box.stopNanos
            xyz.znix.xftl.game.WarningFlasher.diagnosticClock = base + 500_000_000L
            state.shipUI.weaponHotkeyPressed(1, false)
            check(box.isRunning && box.stopNanos == first) {
                "the same refusal 0.5 s later moved the message's end by ${(box.stopNanos - first) / 1_000_000} ms; " +
                    "WarningMessage::Start leaves a running message alone"
            }
            ship.missilesCount = 0
            state.shipUI.weaponHotkeyPressed(2, false)
            check(!missile!!.isPowered && noMissiles.isRunning && !box.isRunning) {
                "NO MISSILES ${noMissiles.isRunning} with the system message still ${box.isRunning}; SelectArmament stops it (0x56945f)"
            }
            state.shipUI.weaponHotkeyPressed(1, false)
            check(box.isRunning && !noMissiles.isRunning) {
                "the system message ${box.isRunning} with NO MISSILES still ${noMissiles.isRunning}; SelectArmament stops it (0x569680)"
            }
        } finally {
            xyz.znix.xftl.game.WarningFlasher.diagnosticClock = 0L
        }
        return "box messages: time kept, each stops the other"
    }

    private fun ctrlAtTheBox(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val weapons = state.player.weapons!!
        val laser = equip(state, listOf("LASER_BURST_1", null, null, null), listOf(0))[0]!!
        weapons.setAutofire(false)
        val room = state.enemy!!.rooms.first()
        val ui = state.shipUI
        val hk = ui.armamentHotkey(true, 0) ?: error("fixture: weapon box 1 has no hotkey")
        val key = state.reverseHotkeyBindings[hk]?.keyID ?: error("fixture: weapon box 1's hotkey is unbound")
        fun frame() = main.update(container, 0f)
        fun ctrl(down: Boolean) { BrowserEngine.key(Input.KEY_LCTRL, 0, down); frame() }
        fun aim() {
            val listener = state.clickEvent ?: error("no weapon is armed")
            state.clickEvent = null
            listener.roomClicked(room, container)
        }
        ctrl(true)
        if (!ui.isTargetingModifierDown()) { ctrl(false); return "ctrl at the box: force_autofire is not on Ctrl here" }
        BrowserEngine.key(key, 0, true); frame(); BrowserEngine.key(key, 0, false); frame()
        ctrl(false)
        check(state.clickEvent != null) { "fixture: the hotkey did not arm weapon box 1" }
        val shown = ui.isAimingAutofire()
        aim()
        val target = weapons.selectedTargets.getTarget(0)
        check(!shown && laser.autofireOverride == null && target != null && !target.isAutofire) {
            "hotkey with Ctrl, Ctrl let go before the aim: box showed autofire $shown, override ${laser.autofireOverride}, " +
                "target autofire ${target?.isAutofire}; the force_autofire key counts only while held at the aim"
        }
        weapons.selectedTargets.unTarget(0)

        // the box's release with Ctrl (ArmamentControl 0x56fab0); the HUD builds its boxes while it draws
        BrowserEngine.renderFrame(1f / 60f)
        val box = ui.diagnosticArmamentBoxes.firstOrNull() ?: error("fixture: no weapon box")
        val x = box.pos.x + box.size.x / 2
        val y = box.pos.y + box.size.y / 2
        ctrl(true)
        ui.mouseClick(Input.MOUSE_LEFT_BUTTON, x, y, ConstPoint.ZERO)
        ui.mouseUp(Input.MOUSE_LEFT_BUTTON, x, y, ConstPoint.ZERO)
        ctrl(false)
        check(state.clickEvent != null) { "fixture: the click at ($x, $y) did not arm weapon box 1" }
        val shownClick = ui.isAimingAutofire()
        aim()
        val clicked = weapons.selectedTargets.getTarget(0)
        check(!shownClick && laser.autofireOverride == null && clicked != null && !clicked.isAutofire) {
            "box clicked with Ctrl, Ctrl let go before the aim: box showed autofire $shownClick, override " +
                "${laser.autofireOverride}, target autofire ${clicked?.isAutofire}; the release does not read the key"
        }
        weapons.selectedTargets.unTarget(0)

        // held at the aim it counts
        ui.weaponHotkeyPressed(0, false)
        ctrl(true)
        check(ui.isAimingAutofire()) { "Ctrl held before the aim did not show autofire" }
        aim()
        ctrl(false)
        check(laser.autofireOverride == true && weapons.selectedTargets.getTarget(0)?.isAutofire == true) {
            "Ctrl held at the aim: override ${laser.autofireOverride}"
        }
        return "ctrl at the box: not kept from the hotkey or the click, read at the aim"
    }

    private fun shotLimit(main: MainGame, container: GameContainer): String {
        if (!HS.active) return "shot limit: no Hyperspace"
        val state = fixture(main, container)
        val (_, off) = equip(state, listOf("LASER_BURST_1", "LASER_BURST_1", null, null), listOf(0))
        val warning = state.shipUI.diagnosticWarnings["shotLimit"] ?: error("no shot-limit message")
        warning.startFor(2f)
        state.shipUI.weaponHotkeyPressed(1, false)
        check(off!!.isPowered && !warning.isRunning) {
            "an unpowered box left the shot-limit message running ${warning.isRunning} (powered ${off.isPowered}); " +
                "Hyperspace's SelectArmament hook stops it first"
        }
        return "shot limit: stopped by an unpowered box"
    }

    private fun emptyBox(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val weapons = state.player.weapons!!
        equip(state, listOf("BEAM_1", "LASER_BURST_1", null, null), listOf(0))
        val room = state.enemy!!.rooms.first()
        state.shipUI.weaponHotkeyPressed(0, false)
        val listener = state.clickEvent ?: error("fixture: the beam was not armed")
        state.clickEvent = null
        listener.roomClicked(room, container)
        state.shipUI.weaponHotkeyPressed(2, false)
        // the click that ends the beam being drawn
        state.shipUI.mouseClick(Input.MOUSE_LEFT_BUTTON, 0, 0, ConstPoint.ZERO)
        val aim = weapons.selectedTargets.getTarget(0)
        check(aim is SelectedTarget.BeamAim) {
            "an empty box's hotkey dropped the beam being drawn (target $aim); ArmamentControl::KeyDown skips an empty box"
        }
        return "empty box: the beam being drawn stays"
    }

    /** The flagship's first stage (or another blueprint with artillery), as the boss fight builds it. */
    private fun artilleryShip(state: InGameState): Ship? {
        for (name in listOf("BOSS_1_NORMAL_DLC", "BOSS_1_NORMAL", "BOSS_1_EASY_DLC", "BOSS_1_EASY", "BOSS_1")) {
            val bp = (state.blueprintManager.blueprints[name] as? xyz.znix.xftl.LazyShipBlueprint)?.real ?: continue
            if (bp.systems.none { it.systemName == "artillery" }) continue
            return Ship(bp, state, null, null, null).also { it.loadDefaultContents() }
        }
        return null
    }

    private fun artilleryDisarm(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val (_, off) = equip(state, listOf("LASER_BURST_1", "LASER_BURST_1", null, null), listOf(0))
        val boss = artilleryShip(state) ?: return "artillery disarm: no ship with artillery"
        val art = boss.systems.filterIsInstance<Artillery>().firstOrNull() ?: error("fixture: the flagship built no artillery")
        state.shipUI.hsArmArtillery(art)
        check(state.clickEvent != null) { "fixture: the artillery was not armed" }
        state.shipUI.weaponHotkeyPressed(1, false)
        check(state.clickEvent == null) {
            "an unpowered box left the artillery armed (powered ${off!!.isPowered}); SelectArmament clears armedWeapon"
        }
        return "artillery disarm: the unpowered box disarms it"
    }

    private fun weaponHackLevel(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val weapons = state.player.weapons!!
        val on = equip(state, listOf("LASER_BURST_1", null, null, null), listOf(0))[0]!!
        try {
            on.hsLuaHackLevel = 2
            state.shipUI.weaponHotkeyPressed(0, false)
            check(state.clickEvent == null) { "a weapon whose iHackLevel a script set to 2 was armed; SelectArmament tests it (0x5692f9)" }
            on.hsLuaHackLevel = null
            weapons.hsHackLevel = 2
            state.shipUI.weaponHotkeyPressed(0, false)
            check(state.clickEvent != null) {
                "a script's SetHackingLevel(2) without a hacking drone stopped the arming; the weapon's iHackLevel stays 0 " +
                    "without bUnderAttack (WeaponSystem::OnLoop 0x637277)"
            }
            return "weapon hack level: the weapon's own, bUnderAttack's"
        } finally {
            on.hsLuaHackLevel = null
            weapons.hsHackLevel = 0
            state.shipUI.onJump()
            state.clickEvent = null
        }
    }
}
