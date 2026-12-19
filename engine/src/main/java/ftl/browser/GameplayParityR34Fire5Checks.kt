package ftl.browser

import xyz.znix.xftl.Ship
import xyz.znix.xftl.game.Button
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.Hotkey
import xyz.znix.xftl.game.HudLayout
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.RealSoundManager
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.game.VanillaHotkeys
import xyz.znix.xftl.game.WarningFlasher
import xyz.znix.xftl.hangar.EditableShip
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.lua.HsLua
import xyz.znix.xftl.hs.systems.HsSystemState
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.rendering.StandardTooltip
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input
import xyz.znix.xftl.systems.Drones
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.AbstractWeaponInstance
import xyz.znix.xftl.weapons.DroneBlueprint

/**
 * More weapon UI rules.
 *
 * A. A weapon in a hacking pulse (pulse fire). ProjectileFactory::Update (1.6.14 0x40dc80) fires through its FireNextShot
 *    test (0x40cfa0) before the drain, with no hack test: a charged weapon with a target fires.
 * B. The hack level the systems hand down (script hack level). WeaponSystem::OnLoop (0x637190, its call at 0x637277), ArtillerySystem::OnLoop
 *    (0x634f20) and DroneSystem::OnLoop (0x639a50) call SetHacked(bUnderAttack ? iHackEffect : 0); the drain (0x40dcf7)
 *    and Drone::GetStunned (0x76a4c0) test it above 1.
 * C. NOT ENOUGH POWER (no power time). SystemControl::OnLoop (0x4c9d70) calls its WarningMessage::Start (0x5d7a50), which
 *    leaves a running message alone, from a system box and from a weapon box.
 * D. The drone box messages (drone messages). DroneControl::SelectArmament (0x54e080): NO DRONE PARTS stops the no-target
 *    and system messages, the no-target one stops NO DRONE PARTS and the system message, the system message stops NO DRONE
 *    PARTS; each Start leaves a running message alone.
 * E. The autofire key (autofire key). WeaponControl::KeyDown (0x56d460) ignores it on a ship with two weapon slots
 *    (0x56d508); Hyperspace's KeyDown hook (CustomWeapons.cpp) toggles it again on a ship of one or two slots.
 * F. Hyperspace's small autofire button (small button): at location + (97 * slots - 10, 61), a 28 x 28 hit box, its
 *    _off image, _select2 with tooltip_autofire under the mouse, a click toggling autofire and the art; LinkShip sets the
 *    art before a save's setting is loaded, so it starts Off.
 * G. A key the weapon or drone boxes take (key cancels). CombatControl::KeyDown (0x5818f0) disarms mind control and the
 *    teleporter; Hyperspace's rewrite (CustomSystems.cpp) mind control, hacking and the temporal aim, not the teleporter.
 *    The autofire key is no box's key.
 * H. SELECT_ARMAMENT_PRE (pre cancel, Hyperspace Lua). A cancelled select still drops the aim being drawn, since
 *    ArmamentControl::KeyDown took the key; an empty box's key never reaches the hook.
 * I. A swap of the armed weapon (swap keeps arm). WeaponControl::SwapArmaments (0x5683f0) swaps the weapons, armedSlot
 *    follows and armedWeapon stays: no SelectArmament, no Lua hook.
 * J. The box's release (release select, desktop). ArmamentControl::MouseUp (0x56fab0) selects the filled box under the
 *    mouse unless its control's box was dragged 7 px: a press elsewhere then a release on a box selects it, a release just
 *    off the pressed box selects nothing, one on the next box within 7 px selects that one.
 */
internal object GameplayParityR34Fire5Checks {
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
                WarningFlasher.diagnosticClock = 0L
            }
        }
        try {
            case("pulse fire") { pulseFire(main, container) }
            case("script hack level") { scriptHackLevel(main, container) }
            case("no power time") { noPowerTime(main, container) }
            case("drone messages") { droneMessages(main, container) }
            case("autofire key") { autofireKey(main, container) }
            case("small button") { smallButton(main, container) }
            case("key cancels") { keyCancels(main, container) }
            case("pre cancel") { preCancel(main, container) }
            case("swap keeps arm") { swapKeepsArm(main, container) }
            case("release select") { releaseSelect(main, container) }
        } finally {
            BrowserRandom.nativeStream = stream
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "weapon UI ok: " + results.joinToString("; ")
    }

    /**
     * Frames of the weapon bar for the small autofire button (`hsRuntimeProbe("r34-fire5-shots")`): the Kestrel given
     * 2, 1 and 4 weapon slots, in the 1280 x 720 mouse layout (the button away from the mouse, under it, then after a
     * click turned autofire on) and in the phone layout; one JSON line per frame with the button's corner (null: none)
     * and the PNG.
     */
    fun shots(main: MainGame, container: GameContainer): String {
        val graphics = BrowserEngine.diagnosticGraphics()
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val touchWas = TouchMode.enabled
        val canvasWas = TouchMode.canvasW
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        val rows = ArrayList<String>()
        fun frames(n: Int) = repeat(n) { main.update(container, 0f); main.render(container, graphics) }
        try {
            for (touch in listOf(false, true)) {
                TouchMode.enabled = touch
                HudLayout.reset()
                BrowserEngine.diagnosticFrameW = 0
                if (touch) {
                    val w = TouchMode.canvasWidthFor(2000, 900)
                    TouchMode.canvasW = w
                    BrowserEngine.diagnosticFrameW = w
                    BrowserEngine.diagnosticFrameH = TouchMode.HUD_H
                    BrowserCanvasShot.size(w, TouchMode.HUD_H)
                } else {
                    BrowserEngine.viewSize(1280, 720)
                    BrowserCanvasShot.size(1280, 720)
                }
                val layout = if (touch) "touch-phone" else "mouse-1280"
                for (slots in listOf(2, 1, 4)) {
                    val state = fixture(main, container, slots)
                    if (!state.isPaused) state.toggleQuickPause()
                    state.player.weapons?.setAutofire(false)
                    BrowserEngine.mouse(2, 2, 0, 0)
                    frames(3)
                    val b = state.shipUI.touchForeignButtons.firstOrNull { it.size.x == 28 && it.size.y == 28 }
                    fun shot(case: String) {
                        main.render(container, graphics)
                        xyz.znix.xftl.rendering.DrawQueue.drain()
                        rows += "{\"layout\":\"$layout\",\"slots\":$slots,\"case\":\"$case\",\"hs\":${HS.active}," +
                            "\"button\":${if (b == null) "null" else "[${b.pos.x},${b.pos.y}]"},\"art\":${BrowserDebug.quote(b?.toString() ?: "")}," +
                            "\"frame\":[${BrowserCanvasShot.width()},${BrowserCanvasShot.height()}]," +
                            "\"png\":${BrowserDebug.quote(BrowserCanvasShot.png())}}"
                    }
                    shot("off")
                    if (b == null) continue
                    val x = b.pos.x + 10
                    val y = b.pos.y + 10
                    BrowserEngine.mouse(x, y, 0, 0)
                    frames(2)
                    shot("hover")
                    BrowserEngine.mouse(x, y, 1, 0)
                    main.update(container, 0f)
                    BrowserEngine.mouse(x, y, 2, 0)
                    main.update(container, 0f)
                    BrowserEngine.mouse(2, 2, 0, 0)
                    frames(2)
                    shot("on")
                    BrowserEngine.mouse(x, y, 0, 0)
                    frames(2)
                    shot("on-hover")
                    BrowserEngine.mouse(2, 2, 0, 0)
                    frames(1)
                }
            }
        } finally {
            BrowserEngine.diagnosticFrameW = 0
            HudLayout.reset()
            TouchMode.enabled = touchWas
            TouchMode.canvasW = canvasWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserCanvasShot.size(shotWas[0], shotWas[1])
            BrowserEngine.resetInput()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        return rows.joinToString("\n")
    }

    /** The Kestrel against a pirate; with [slots], its blueprint given that many weapon slots and no more weapons. */
    private fun fixture(main: MainGame, container: GameContainer, slots: Int? = null, enemy: Boolean = true): InGameState {
        val custom = slots?.let { n ->
            val plain = BrowserGameplayParityDiagnostics.fresh(main, container)
            EditableShip.fromBlueprint(plain.blueprintManager.getShip("PLAYER_SHIP_HARD")).also { e ->
                e.weaponSlots = n
                while (e.weapons.size > n) e.weapons.removeAt(e.weapons.size - 1)
            }
        }
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, customised = custom)
        if (enemy) state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        state.debugFlags.noEnemyFire.set = true
        state.debugFlags.noCrewDamage.set = true
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        state.player.weapons?.setAutofire(false)
        return state
    }

    private fun blueprint(state: InGameState, name: String): AbstractWeaponBlueprint =
        state.blueprintManager.getOrNull(name) as? AbstractWeaponBlueprint ?: error("no $name blueprint")

    /**
     * The player's first weapon slots hold [names] (null: empty), all off, nothing armed, the reactor ample and the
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

    /** The player's [name] system ([get]), installed in its free slot when the ship has none; null without a slot. */
    private fun <T> install(state: InGameState, name: String, get: (Ship) -> T?): T? {
        val ship = state.player
        get(ship)?.let { return it }
        val slot = ship.systemSlots.firstOrNull { it.system.name == name && it.room.system == null } ?: return null
        slot.room.setSystem(slot)
        state.shipUI.updateButtons()
        return get(ship)
    }

    /** The drone system with its slots emptied, the reactor ample, then [names] in the first slots, off. */
    private fun droneFixture(state: InGameState, names: List<String>): Drones? {
        val ship = state.player
        val drones = install(state, "drones") { it.drones } ?: return null
        ship.purchasedReactorPower = maxOf(ship.purchasedReactorPower, 25)
        ship.updateAvailablePower()
        drones.energyLevels = 8
        drones.drones.indices.forEach { drones.setDronePower(it, false); drones.drones[it]?.instance?.removeInstance(); drones.drones[it] = null }
        check(drones.drones.size >= names.size) { "fixture: ${drones.drones.size} drone slots" }
        for ((i, n) in names.withIndex())
            drones.drones[i] = Drones.DroneInfo(state.blueprintManager[n] as? DroneBlueprint ?: error("no $n blueprint"))
        state.shipUI.updateButtons()
        return drones
    }

    /** The sound manager's played samples ("play <name>") while [block] runs. */
    private fun <T> sounds(state: InGameState, block: (ArrayList<String>) -> T): T {
        val sounds = state.content.sounds as? RealSoundManager ?: error("fixture: no sound manager")
        val log = ArrayList<String>()
        sounds.traceSink = { kind, name -> if (kind == "play") log += name }
        try {
            return block(log)
        } finally {
            sounds.traceSink = null
        }
    }

    private fun keyOf(state: InGameState, hotkey: Hotkey?): Int {
        val hk = hotkey ?: error("fixture: no such hotkey")
        return state.reverseHotkeyBindings[hk]?.keyID ?: error("fixture: ${hk.id} is unbound")
    }

    private fun autofireKeyCode(state: InGameState): Int = keyOf(state, state.hotkeyManager.byID[VanillaHotkeys.WEAPON_AUTOFIRE_TOGGLE])

    /** A key pressed and let go through the game's input (InGameState's hotkey dispatch), with Shift held for [shift]. */
    private fun press(main: MainGame, container: GameContainer, key: Int, shift: Boolean = false) {
        fun frame() = main.update(container, 0f)
        if (shift) { BrowserEngine.key(Input.KEY_LSHIFT, 0, true); frame() }
        BrowserEngine.key(key, 0, true); frame()
        BrowserEngine.key(key, 0, false); frame()
        if (shift) { BrowserEngine.key(Input.KEY_LSHIFT, 0, false); frame() }
    }

    private fun ms(nanos: Long) = nanos / 1_000_000L

    private fun pulseFire(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val weapons = state.player.weapons!!
        val laser = equip(state, listOf("LASER_BURST_1", null, null, null), listOf(0))[0]!!
        val hacking = install(state, "hacking") { it.hacking } ?: return "pulse fire: no hacking slot"
        val t = weapons.selectedTargets
        try {
            weapons.hackedBy = hacking
            hacking.hsSetHacking(true)
            check(weapons.isHackActive) { "fixture: the weapons system is not in a hacking pulse" }
            t.targetRoom(0, state.enemy!!.rooms.first())
            laser.timeCharged = laser.chargeTime
            t.fireChargedWeapons()
            check(laser.isFiring) {
                "a charged Burst Laser aimed at a room did not fire in a hacking pulse; ProjectileFactory::Update (0x40dc80) " +
                    "fires through FireNextShot before its drain, with no hack test"
            }
        } finally {
            weapons.hackedBy = null
            hacking.hsSetHacking(false)
            t.unTarget(0)
        }
        return "pulse fire: a charged, aimed weapon fires"
    }

    private fun scriptHackLevel(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val weapons = state.player.weapons!!
        val laser = equip(state, listOf("LASER_BURST_1", null, null, null), listOf(0))[0]!!
        val st = HsSystemState.of(weapons)
        val half = laser.chargeTime / 2
        try {
            weapons.hsHackLevel = 2
            laser.timeCharged = half
            weapons.update(0.5f)
            check(laser.timeCharged > half) {
                "SetHackingLevel(2) without bUnderAttack took the charge from $half to ${laser.timeCharged}; the weapon's " +
                    "iHackLevel is bUnderAttack ? iHackEffect : 0 (WeaponSystem::OnLoop 0x637277), so it charges"
            }
            st.underAttack = true
            laser.timeCharged = half
            weapons.update(0.5f)
            check(laser.timeCharged < half) { "with bUnderAttack too the charge went from $half to ${laser.timeCharged}; it drains" }
        } finally {
            weapons.hsHackLevel = 0
            st.underAttack = null
        }
        val drones = droneFixture(state, listOf("DEFENSE_1")) ?: return "script hack level: weapons charge, drain with bUnderAttack; no drone slot"
        check(drones.setDronePower(0, true)) { "fixture: the defence drone did not launch" }
        val drone = drones.drones[0]?.instance ?: error("fixture: no defence drone")
        val dst = HsSystemState.of(drones)
        try {
            // the drone reads the level the system's loop handed it (Drone::GetStunned 0x76a4c0 reads its own)
            drones.hsHackLevel = 2
            drones.update(0.05f)
            check(!drone.isStunned) {
                "SetHackingLevel(2) on the drone system without bUnderAttack stunned its drone; Drone::GetStunned (0x76a4c0) " +
                    "reads iHackLevel, which DroneSystem::OnLoop (0x639a50) sets to bUnderAttack ? iHackEffect : 0"
            }
            dst.underAttack = true
            drones.update(0.05f)
            check(drone.isStunned) { "with bUnderAttack too the drone is not stunned" }
        } finally {
            drones.hsHackLevel = 0
            dst.underAttack = null
            drones.update(0.05f)
        }
        return "script hack level: weapons charge and drones fly, drain and stun with bUnderAttack"
    }

    private fun noPowerTime(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val ship = state.player
        val ui = state.shipUI
        val weapons = ship.weapons!!
        equip(state, listOf("LASER_BURST_1", null, null, null), emptyList())
        val noPower = ui.diagnosticWarnings.getValue("noPower")
        val box = ui.diagnosticWarnings.getValue("weaponPower")
        val base = System.nanoTime()
        WarningFlasher.diagnosticClock = base
        // a weapon box: the weapons system has room for the weapon, the reactor is short
        ui.armamentPowerFailed(weapons, 1, box)
        check(noPower.isRunning) { "fixture: the weapon box showed no NOT ENOUGH POWER" }
        val first = noPower.stopNanos
        WarningFlasher.diagnosticClock = base + 500_000_000L
        ui.armamentPowerFailed(weapons, 1, box)
        check(noPower.stopNanos == first) {
            "a weapon box's refusal 0.5 s later moved NOT ENOUGH POWER's end by ${ms(noPower.stopNanos - first)} ms; " +
                "SystemControl::OnLoop (0x4c9d70) calls WarningMessage::Start, which leaves a running message alone"
        }
        noPower.stop()
        // a system box: the shields have room for a layer, the reactor has nothing left
        val shields = ship.shields ?: return "no power time: weapon box kept; no shields"
        shields.energyLevels = 8
        ship.purchasedReactorPower = 0
        ship.updateAvailablePower()
        WarningFlasher.diagnosticClock = base + 1_000_000_000L
        ui.systemPowerHotkeyPressed(shields.javaClass, true)
        check(noPower.isRunning) {
            "fixture: the shields' refused layer showed no NOT ENOUGH POWER (power ${shields.powerSelected} of ${shields.undamagedEnergy})"
        }
        val second = noPower.stopNanos
        WarningFlasher.diagnosticClock = base + 1_500_000_000L
        ui.systemPowerHotkeyPressed(shields.javaClass, true)
        check(noPower.stopNanos == second) {
            "a system box's refusal 0.5 s later moved NOT ENOUGH POWER's end by ${ms(noPower.stopNanos - second)} ms; Start leaves it"
        }
        return "no power time: kept from a weapon box and a system box"
    }

    private fun droneMessages(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container, enemy = false)
        if (state.enemy != null) return "drone messages: a ship at the start beacon"
        val ship = state.player
        val ui = state.shipUI
        state.debugFlags.infiniteDrones.set = false
        val drones = droneFixture(state, listOf("DEFENSE_1", "COMBAT_1")) ?: return "drone messages: no drone slot"
        val need = drones.drones[0]!!.type.power
        if (need < 2) return "drone messages: DEFENSE_1 needs $need bars"
        check(drones.drones[1]!!.type.type.needsHostileShip) { "fixture: COMBAT_1 does not need a hostile ship" }
        val w = ui.diagnosticWarnings
        val noDrones = w.getValue("noDrones")
        val noTarget = w.getValue("noEnemyShip")
        val box = w.getValue("dronePower")
        val base = System.nanoTime()
        fun at(ms: Long) { WarningFlasher.diagnosticClock = base + ms * 1_000_000L }

        // NO DRONE PARTS
        at(0)
        ship.dronesCount = 0
        noTarget.startFor(2f); box.startFor(2f)
        ui.droneHotkeyPressed(0, false)
        check(noDrones.isRunning && !noTarget.isRunning && !box.isRunning) {
            "NO DRONE PARTS ${noDrones.isRunning}, the no-target message ${noTarget.isRunning}, the system message " +
                "${box.isRunning}; DroneControl::SelectArmament starts it and stops the other two (0x54e29c)"
        }
        val parts = noDrones.stopNanos
        at(500)
        ui.droneHotkeyPressed(0, false)
        check(noDrones.stopNanos == parts) {
            "the same refusal 0.5 s later moved NO DRONE PARTS' end by ${ms(noDrones.stopNanos - parts)} ms; " +
                "WarningMessage::Start (0x5d7a50) leaves a running message alone"
        }

        // the system message: one bar short of the drone
        ship.dronesCount = 5
        drones.energyLevels = need - 1
        at(1000)
        ui.droneHotkeyPressed(0, false)
        check(box.isRunning && !noDrones.isRunning) {
            "the system message ${box.isRunning} with NO DRONE PARTS still ${noDrones.isRunning}; it stops NO DRONE PARTS (0x54e53f)"
        }
        val sys = box.stopNanos
        at(1500)
        ui.droneHotkeyPressed(0, false)
        check(box.stopNanos == sys) {
            "the same system message 0.5 s later moved its end by ${ms(box.stopNanos - sys)} ms; SetText (0x5d7890) keeps the " +
                "same text running and Start leaves it"
        }

        // no ship to deploy against
        drones.energyLevels = 8
        at(2000)
        noDrones.startFor(2f)
        ui.droneHotkeyPressed(1, false)
        check(noTarget.isRunning && !noDrones.isRunning && !box.isRunning) {
            "the no-target message ${noTarget.isRunning}, NO DRONE PARTS ${noDrones.isRunning}, the system message " +
                "${box.isRunning}; it stops the other two (0x54e5dd)"
        }
        val none = noTarget.stopNanos
        at(2500)
        ui.droneHotkeyPressed(1, false)
        check(noTarget.stopNanos == none) {
            "the same no-target refusal 0.5 s later moved its end by ${ms(noTarget.stopNanos - none)} ms; Start leaves it"
        }
        return "drone messages: time kept, each stops the others"
    }

    private fun autofireKey(main: MainGame, container: GameContainer): String {
        val out = ArrayList<String>()
        for (slots in listOf(2, 1, 4)) {
            val state = if (slots == 4) fixture(main, container) else fixture(main, container, slots)
            val weapons = state.player.weapons ?: error("fixture: no weapons system")
            check(state.player.weaponSlots == slots) { "fixture: ${state.player.weaponSlots} weapon slots, not $slots" }
            weapons.setAutofire(false)
            val key = autofireKeyCode(state)
            val heard = sounds(state) { log ->
                press(main, container, key)
                log.filter { it.startsWith("autofire") }.joinToString(",")
            }
            val (want, wantSounds) = when {
                slots > 2 -> true to "autofireOn"
                HS.active && slots == 1 -> false to "autofireOn,autofireOff"
                HS.active -> true to "autofireOn"
                slots == 2 -> false to ""
                else -> true to "autofireOn"
            }
            check(weapons.autofire == want && heard == wantSounds) {
                "$slots weapon slots: the autofire key left autofire ${weapons.autofire} with [$heard], not $want with " +
                    "[$wantSounds]; WeaponControl::KeyDown ignores it with two slots (0x56d508)" +
                    (if (HS.active) " and Hyperspace's KeyDown hook toggles it again with one or two" else "")
            }
            out += "$slots ${weapons.autofire}"
        }
        return "autofire key: " + out.joinToString(", ")
    }

    /** The tooltip text [b] sets with the mouse at ([x], [y]), or null. */
    private fun tooltipOf(b: Button, x: Int, y: Int): String? {
        val graphics = BrowserEngine.diagnosticGraphics()
        b.update(x, y)
        graphics.tooltip = null
        b.draw(graphics)
        graphics.flushAll()
        val t = graphics.tooltip
        graphics.tooltip = null
        return (t as? StandardTooltip)?.getText()
    }

    private fun smallButton(main: MainGame, container: GameContainer): String {
        var state = fixture(main, container, 2)
        val ui = state.shipUI
        if (ui.touch != null) return "small button: the touch layout keeps its own control"
        val weapons = state.player.weapons!!
        weapons.setAutofire(false)
        BrowserEngine.renderFrame(1f / 60f)
        fun small(s: InGameState): Button? = s.shipUI.touchForeignButtons.firstOrNull { it.size.x == 28 && it.size.y == 28 }
        val b = small(state)
        if (!HS.active) {
            check(b == null) { "a 28 x 28 button at ${b!!.pos} on a two-slot ship without Hyperspace" }
            return "small button: none without Hyperspace"
        }
        check(b != null) {
            "no small autofire button on a two-slot ship; Hyperspace's WeaponControl::OnRender hook draws one at " +
                "location + (97 * slots - 10, 61) (CustomWeapons.cpp)"
        }
        // weapon box 1 is at WeaponControl's location + (24, 16)
        val box = ui.diagnosticArmamentBoxes.firstOrNull() ?: error("fixture: no weapon box")
        val wantX = box.pos.x - 24 + 97 * 2 - 10
        val wantY = box.pos.y - 16 + 61
        check(b.pos.x == wantX && b.pos.y == wantY) { "the small button at ${b.pos}, not ($wantX, $wantY)" }
        val x = b.pos.x
        val y = b.pos.y
        check(b.contains(x + 1, y + 1) && b.contains(x + 27, y + 27) && !b.contains(x, y + 5) && !b.contains(x + 28, y + 5) &&
            !b.contains(x + 5, y + 28)) { "the small button's hit box isn't strictly inside ($x, $y) 28 x 28" }

        val off = "img/button_small_autofireOff_off.png"
        b.update(-1, -1)
        check(b.toString() == off) { "the small button away from the mouse draws ${b}, not $off" }
        val tip = tooltipOf(b, x + 10, y + 10)
        val wantTip = state.translator["tooltip_autofire"]
            .replace("\\1", state.getButtonNameForHotkey(VanillaHotkeys.WEAPON_AUTOFIRE_TOGGLE, ""))
            .replace("\\2", state.getButtonNameForHotkey(VanillaHotkeys.WEAPON_AUTOFIRE_TARGET, ""))
        check(tip == wantTip && b.toString() == "img/button_small_autofireOff_select2.png") {
            "under the mouse the small button draws $b with tooltip '${tip?.replace("\n", "/")}'; the hook sets bRenderSelected " +
                "(_select2) and forces tooltip_autofire"
        }

        ui.mouseClick(Input.MOUSE_LEFT_BUTTON, x + 10, y + 10, ConstPoint.ZERO)
        ui.mouseUp(Input.MOUSE_LEFT_BUTTON, x + 10, y + 10, ConstPoint.ZERO)
        check(weapons.autofire) { "a click on the small button left autofire off" }
        b.update(-1, -1)
        check(b.toString() == "img/button_small_autofireOn_off.png") { "after the click turned autofire on the button draws $b" }

        press(main, container, autofireKeyCode(state))
        check(!weapons.autofire && b.toString() == off) { "the autofire key on two slots left autofire ${weapons.autofire}, art $b" }

        // a save with autofire on: LinkShip sets the art before LoadState sets the setting
        weapons.setAutofire(true)
        state = BrowserGameplayParityDiagnostics.reload(main, state)
        if (state.player.weaponSlots != 2) return "small button: placed, art, hover, click and key; the reload lost the slots"
        BrowserEngine.renderFrame(1f / 60f)
        val loaded = small(state) ?: error("no small button after loading")
        loaded.update(-1, -1)
        check(state.player.weapons!!.autofire && loaded.toString() == off) {
            "loaded with autofire ${state.player.weapons!!.autofire}, the small button draws $loaded; WorldManager::LoadGame links " +
                "the ship (WeaponControl::LinkShip sets the art) before CombatControl::LoadState sets autofire"
        }
        return "small button: placed, 28 x 28, art, hover and tooltip, click, key, Off after loading"
    }

    private fun keyCancels(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val ui = state.shipUI
        equip(state, listOf("LASER_BURST_1", "LASER_BURST_1", null, null), listOf(0))
        install(state, "teleporter") { it.teleporter } ?: return "key cancels: no teleporter slot"
        install(state, "mind") { it.mindControl } ?: return "key cancels: no mind control slot"
        install(state, "hacking") { it.hacking } ?: return "key cancels: no hacking slot"
        val key1 = keyOf(state, ui.armamentHotkey(true, 0))
        val key2 = keyOf(state, ui.armamentHotkey(true, 1))
        val hs = HS.active
        val out = ArrayList<String>()
        fun expect(what: String, armed: Any?, kept: Boolean, why: String) {
            val now = state.clickEvent
            check(if (kept) now === armed else now == null) {
                "$what: the aim was ${if (now === armed) "kept" else if (now == null) "dropped" else "replaced"}; $why"
            }
            out += "$what ${if (kept) "kept" else "dropped"}"
            state.clickEvent = null
        }

        // Shift on a powered weapon's key (DeselectArmament) with the teleporter armed
        ui.teleportSelected(true)
        var armed = state.clickEvent
        press(main, container, key1, shift = true)
        check(state.player.hardpoints[0].weapon?.isPowered == false) { "fixture: Shift did not power weapon 1 down" }
        expect("Shift, teleporter", armed, hs,
            if (hs) "Hyperspace's CombatControl::KeyDown rewrite leaves the teleporter" else "CombatControl::KeyDown disarms the teleporter (0x5818f0)")

        // an unpowered weapon's key (SelectArmament powers it) with mind control armed
        ui.mindControlSelected()
        armed = state.clickEvent
        press(main, container, key2)
        check(state.player.hardpoints[1].weapon?.isPowered == true) { "fixture: the key did not power weapon 2" }
        expect("power, mind control", armed, false, "CombatControl::KeyDown disarms mind control")

        // the same with the hacking drone's aim
        ui.hackSelected()
        armed = state.clickEvent
        press(main, container, key1)
        expect("power, hacking", armed, !hs,
            if (hs) "Hyperspace's rewrite clears the hacking system's bArmed" else "the original leaves hacking armed")

        // the autofire key is no box's key: the teleporter stays
        ui.teleportSelected(true)
        armed = state.clickEvent
        val before = state.player.weapons!!.autofire
        press(main, container, autofireKeyCode(state))
        check(state.player.weapons!!.autofire != before) { "fixture: the autofire key did not toggle autofire" }
        expect("autofire key, teleporter", armed, true, "SetAutofiring disarms only the armed weapon, and KeyDown answers false")

        // a drone box's key with the teleporter armed
        val drones = droneFixture(state, listOf("DEFENSE_1"))
        if (drones != null) {
            ui.teleportSelected(true)
            armed = state.clickEvent
            press(main, container, keyOf(state, ui.armamentHotkey(false, 0)))
            check(drones.drones[0]?.instance?.isPowered == true) { "fixture: the drone key did not launch the defence drone" }
            expect("drone key, teleporter", armed, hs,
                if (hs) "Hyperspace's rewrite leaves the teleporter" else "a key DroneControl took disarms the teleporter")
        }
        return "key cancels: " + out.joinToString(", ")
    }

    private fun lua(code: String) {
        HsLua.runString("weapon-ui-check", code)?.let { error("lua: $it") }
    }

    /** SELECT_ARMAMENT_PRE's calls since [luaSetup], and a cancel while R34F5.cancel is set. */
    private fun luaSetup() = lua(
        """
        if R34F5 == nil then
          R34F5 = {}
          script.on_internal_event(Defines.InternalEvents.SELECT_ARMAMENT_PRE, function(slot)
            if R34F5.on then
              R34F5.calls = R34F5.calls + 1
              if R34F5.cancel then return Defines.Chain.PREEMPT end
            end
          end)
        end
        R34F5.on = true; R34F5.cancel = false; R34F5.calls = 0
        """.trimIndent()
    )

    private fun luaCalls(): Int {
        val lines = ArrayList<String>()
        HsLua.sink = { _, t -> if (t.startsWith("R34F5 ")) lines += t.trim() }
        try {
            lua("print('R34F5 ' .. R34F5.calls)")
        } finally {
            HsLua.sink = null
        }
        return lines.lastOrNull()?.substringAfter(' ')?.toDouble()?.toInt() ?: error("no SELECT_ARMAMENT_PRE count")
    }

    private fun preCancel(main: MainGame, container: GameContainer): String {
        if (!HS.luaActive) return "pre cancel: no Hyperspace Lua"
        val state = fixture(main, container)
        val ui = state.shipUI
        val weapons = state.player.weapons!!
        equip(state, listOf("BEAM_1", "LASER_BURST_1", null, null), listOf(0, 1))
        luaSetup()
        try {
            ui.weaponHotkeyPressed(0, false)
            val listener = state.clickEvent ?: error("fixture: the beam was not armed")
            state.clickEvent = null
            listener.roomClicked(state.enemy!!.rooms.first(), container)
            lua("R34F5.cancel = true")
            press(main, container, keyOf(state, ui.armamentHotkey(true, 1)))
            lua("R34F5.cancel = false")
            // the click that would end the beam being drawn
            ui.mouseClick(Input.MOUSE_LEFT_BUTTON, 0, 0, ConstPoint.ZERO)
            ui.mouseUp(Input.MOUSE_LEFT_BUTTON, 0, 0, ConstPoint.ZERO)
            check(weapons.selectedTargets.getTarget(0) == null) {
                "a weapon key whose SELECT_ARMAMENT_PRE cancelled the select kept the beam being drawn (the click aimed it); " +
                    "ArmamentControl::KeyDown took the key, so CombatControl::KeyDown clears aimingPoints"
            }
            val calls = luaCalls()
            press(main, container, keyOf(state, ui.armamentHotkey(true, 2)))
            check(luaCalls() == calls) { "an empty weapon box's key ran SELECT_ARMAMENT_PRE; ArmamentControl::KeyDown skips an empty box" }
        } finally {
            lua("R34F5.on = false; R34F5.cancel = false")
        }
        return "pre cancel: the aim drawn goes, no hook for an empty box"
    }

    private fun swapKeepsArm(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val ui = state.shipUI
        val weapons = state.player.weapons!!
        val moved = equip(state, listOf("LASER_BURST_1", "LASER_BURST_2", null, null), listOf(0, 1))[0]!!
        val lua = HS.luaActive
        if (lua) luaSetup()
        try {
            ui.weaponHotkeyPressed(0, false)
            val listener = state.clickEvent ?: error("fixture: weapon box 1 was not armed")
            val calls = if (lua) luaCalls() else 0
            check(weapons.swapSlots(0, 1) && state.player.hardpoints[1].weapon === moved) { "fixture: the swap did not move the weapon" }
            check(state.clickEvent === listener) {
                "swapping the armed weapon armed it again; WeaponControl::SwapArmaments (0x5683f0) moves armedSlot with it " +
                    "and keeps armedWeapon, without SelectArmament"
            }
            if (lua) check(luaCalls() == calls) { "swapping the armed weapon ran SELECT_ARMAMENT_PRE again" }
            state.clickEvent = null
            listener.roomClicked(state.enemy!!.rooms.first(), container)
            val t = weapons.selectedTargets
            check(t.getTarget(1) != null && t.getTarget(0) == null) {
                "the aim after the swap went to slot ${if (t.getTarget(0) != null) 1 else if (t.getTarget(1) != null) 2 else 0}, " +
                    "not slot 2 where the armed weapon is"
            }
        } finally {
            if (lua) lua("R34F5.on = false")
        }
        return "swap keeps arm: same aim, slot follows" + (if (lua) ", no Lua hook" else "")
    }

    private fun releaseSelect(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val ui = state.shipUI
        if (ui.touch != null) return "release select: the touch layout keeps its own rule"
        val weapons = state.player.weapons!!
        equip(state, listOf("LASER_BURST_1", "LASER_BURST_1", null, null), listOf(0, 1))
        BrowserEngine.renderFrame(1f / 60f)
        val boxes = ui.diagnosticArmamentBoxes
        val b0 = boxes.getOrNull(0) ?: error("fixture: no weapon box 1")
        val b1 = boxes.getOrNull(1) ?: error("fixture: no weapon box 2")
        val room = state.enemy!!.rooms.first()
        val t = weapons.selectedTargets
        fun armedSlot(): Int? {
            val listener = state.clickEvent ?: return null
            state.clickEvent = null
            listener.roomClicked(room, container)
            val slot = (0..1).firstOrNull { t.getTarget(it) != null }
            t.unTarget(0); t.unTarget(1)
            ui.onJump()
            return slot
        }
        fun click(px: Int, py: Int, rx: Int, ry: Int) {
            ui.mouseClick(Input.MOUSE_LEFT_BUTTON, px, py, ConstPoint.ZERO)
            ui.mouseUp(Input.MOUSE_LEFT_BUTTON, rx, ry, ConstPoint.ZERO)
        }
        val cy = b1.pos.y + 20
        val c1 = b1.pos.x + 40

        // pressed off the bar, released on box 2
        val px = 1270
        val py = b1.pos.y + 20
        check(boxes.none { it.contains(px, py) }) { "fixture: ($px, $py) is on a box" }
        click(px, py, c1, cy)
        val fromElsewhere = armedSlot()
        check(fromElsewhere == 1) {
            "a press at ($px, $py) released on weapon box 2 armed ${fromElsewhere?.let { "box ${it + 1}" } ?: "nothing"}; " +
                "ArmamentControl::MouseUp (0x56fab0) selects the filled box under the mouse"
        }

        // pressed on box 1, released 3 px above it
        val c0 = b0.pos.x + 40
        check(b0.contains(c0, b0.pos.y + 1) && !b0.contains(c0, b0.pos.y - 2)) { "fixture: box 1's top edge isn't at y ${b0.pos.y}" }
        click(c0, b0.pos.y + 1, c0, b0.pos.y - 2)
        val off = armedSlot()
        check(off == null) { "a release 3 px off the pressed box armed box ${off!! + 1}; MouseUp selects only a box under the mouse" }

        // pressed at box 1's right edge, released in box 2 within 7 px
        val edge = (b0.pos.x + 95 downTo b0.pos.x).first { b0.contains(it, cy) }
        val into = (edge + 1..edge + 6).firstOrNull { b1.contains(it, cy) && !b0.contains(it, cy) }
            ?: return "release select: elsewhere arms the box, off the box nothing; the boxes are 7 px apart or more"
        click(edge, cy, into, cy)
        val next = armedSlot()
        check(next == 1) {
            "a press at box 1's edge ($edge) released ${into - edge} px on in box 2 armed ${next?.let { "box ${it + 1}" } ?: "nothing"}; " +
                "MouseUp selects the box under the mouse"
        }
        return "release select: elsewhere arms the box, off the box nothing, the next box within 7 px"
    }
}
