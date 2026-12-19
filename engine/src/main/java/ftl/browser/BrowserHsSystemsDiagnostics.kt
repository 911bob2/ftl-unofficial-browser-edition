package ftl.browser

import xyz.znix.xftl.Ship
import xyz.znix.xftl.ai.nativeSystemId
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.ReactorEnergySource
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.lua.HsLua
import xyz.znix.xftl.hs.systems.HsPower
import xyz.znix.xftl.hs.systems.HsArtillery
import xyz.znix.xftl.hs.systems.HsSystemBox
import xyz.znix.xftl.hs.systems.HsSystemInstall
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.systems.Artillery
import xyz.znix.xftl.systems.SelectedTarget
import xyz.znix.xftl.weapons.BeamBlueprint
import xyz.znix.xftl.weapons.IRoomTargetingWeapon
import xyz.znix.xftl.hs.systems.HsSystems
import xyz.znix.xftl.hs.systems.HsTemporal
import xyz.znix.xftl.hs.systems.Temporal
import xyz.znix.xftl.sector.EventStatus
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.MainSystem
import kotlin.math.abs

/**
 * HS systems checks (`BrowserEngine.hsSystemsProbe(part)`) for a Hyperspace (Multiverse) session. Test-only.
 * `units`: the customSystems tables as MV sets them; the temporal manipulator on PLAYER_SHIP_CEL (install, power,
 * speed own room, save/load while running, duration and cooldown, slow an enemy room); the clonebay jump heal; the
 * PowerManager status (reactor limit/divide/clear statuses, their beacon save, Lua iTempPowerCap); and with Lua the
 * ShipSystem members, additionalPowerLoss from SHIP_LOOP, SET_BONUS_POWER, SetHackingLevel and iTempPowerCap.
 * Leaves the engine at the main menu.
 */
object BrowserHsSystemsDiagnostics {
    private const val DT = .05f

    fun run(main: MainGame, container: GameContainer, part: String): String {
        check(HS.active) { "hs-systems needs a Hyperspace session" }
        if (part.startsWith("shot:")) return shot(main, container, part.substring(5).split(':'))
        if (part == "menu") { main.switchToMainMenu(); return "PASS menu" }
        if (part == "tai") { val r = BrowserRandom.snapshot(); try { return temporalAi(main, container) } finally { BrowserRandom.restore(r); main.switchToMainMenu() } }
        val rng = BrowserRandom.snapshot()
        try {
            if (part.startsWith("ships:")) return ships(main, container, part.substring(6).split(',').filter { it.isNotEmpty() })
            return when (part) {
                "units" -> {
                    val out = ArrayList<String>()
                    try { units(main, container, out) } catch (e: Throwable) { throw IllegalStateException("after [" + out.joinToString("; ") + "]: " + e, e) }
                }
                "round3" -> {
                    val out = ArrayList<String>()
                    try { round3(main, container, out) } catch (e: Throwable) { throw IllegalStateException("after [" + out.joinToString("; ") + "]: " + e, e) }
                }
                "round2" -> {
                    val out = ArrayList<String>()
                    try { round2(main, container, out) } catch (e: Throwable) { throw IllegalStateException("after [" + out.joinToString("; ") + "]: " + e, e) }
                }
                else -> error("unknown part $part")
            }
        } finally {
            BrowserRandom.restore(rng)
            main.switchToMainMenu()
        }
    }

    /**
     * `ships:A,B,...`: each ship's systems right after the start of a new run (compared with a recorded run of the
     * original), one JSON line per ship: id, name, level, maxLevel, power (reactor), battery, bonus, health, room.
     */
    private fun ships(main: MainGame, container: GameContainer, names: List<String>): String {
        val sb = StringBuilder()
        for (name in names) {
            try {
                main.startDiagnosticGame(name, Difficulty.EASY)
                repeat(2) { main.update(container, DT); dismiss(main) }
                val player = (main.currentState as InGameState).player
                sb.append("{\"ship\":\"").append(name).append("\",\"reactor\":").append(player.purchasedReactorPower).append(",\"systems\":[")
                player.systems.forEachIndexed { i, s ->
                    if (i > 0) sb.append(',')
                    sb.append("{\"id\":").append(nativeSystemId(s)).append(",\"name\":\"").append(s.codename)
                        .append("\",\"level\":").append(s.energyLevels).append(",\"maxLevel\":").append(s.maxLevel)
                        .append(",\"power\":").append(xyz.znix.xftl.hs.systems.HsSystemsLua.reactorPower(s))
                        .append(",\"battery\":").append((s as? MainSystem)?.sharedPowerInUse ?: 0)
                        .append(",\"bonus\":").append((s as? MainSystem)?.forcedPower ?: 0)
                        .append(",\"health\":").append(s.energyLevels - s.damagedEnergyLevels)
                        .append(",\"room\":").append(s.room?.id ?: -1).append('}')
                }
                sb.append("]}").append('\n')
            } catch (e: Throwable) {
                sb.append("{\"ship\":\"").append(name).append("\",\"error\":").append(BrowserDebug.quote(e.toString())).append("}").append('\n')
            }
        }
        return sb.toString()
    }

    private fun dismiss(main: MainGame) {
        if ((main.currentState as InGameState).shipUI.isWindowOpen) {
            BrowserEngine.key(49, '1'.code, true); BrowserEngine.step(0f)
            BrowserEngine.key(49, '1'.code, false); BrowserEngine.step(0f)
        }
    }

    private fun fight(main: MainGame, container: GameContainer, ship: String): InGameState {
        main.startDiagnosticGame(ship, Difficulty.EASY)
        repeat(60) { main.update(container, DT); dismiss(main) }
        var state = main.currentState as InGameState
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        state = main.currentState as InGameState
        state.debugFlags.noEnemyFire.set = true
        state.player.purchasedReactorPower = 25
        return state
    }

    /**
     * `shot:SHIP:AUG:TEMPORAL`: a new run on SHIP, the start windows
     * closed, augment AUG added ("-" for none), the temporal system powered by TEMPORAL; the run stays open for the
     * test's screenshot (then `menu`). Mouse moved off the bar.
     */
    private fun shot(main: MainGame, container: GameContainer, args: List<String>): String {
        main.startDiagnosticGame(args[0], Difficulty.EASY)
        repeat(60) { main.update(container, DT); dismiss(main) }
        val state = main.currentState as InGameState
        closeWindows(main, container, state)
        val player = state.player
        args.getOrNull(1)?.takeIf { it != "-" }?.let { player.addBlueprint(state.blueprintManager[it] as xyz.znix.xftl.Blueprint, true) }
        val t = player.systems.firstOrNull { it is Temporal } as Temporal?
        repeat(args.getOrNull(2)?.toIntOrNull() ?: 0) { t?.increasePower() }
        args.getOrNull(3)?.let { ev ->
            state.debugSpawnShip(state.eventManager.getShip(ev), Difficulty.NORMAL, 0, 71)
            state.debugFlags.noEnemyFire.set = true
        }
        val st = main.currentState as InGameState
        repeat(20) { main.update(container, DT) }
        closeWindows(main, container, st)
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        state.shipUI.updateButtons()
        return "PASS shot ${args[0]} window ${state.shipUI.diagnosticWindow}"
    }

    /**
     * `tai`: a temporal-AI fight (MV Kestrel at the start beacon, SHIP_CONTINUITY_PROBE_EARLY (temporal 2) hostile,
     * 100 s), compared with a recorded run of the original; one line per change of the rooms' dilations and the
     * temporal system's power/lock (as a recorded run of the original lists them).
     */
    private fun temporalAi(main: MainGame, container: GameContainer): String {
        main.startDiagnosticGame("PLAYER_SHIP_MVKESTREL", Difficulty.NORMAL)
        repeat(60) { main.update(container, DT); dismiss(main) }
        var state = main.currentState as InGameState
        closeWindows(main, container, state)
        state.debugSpawnShip(state.eventManager.getShip("SHIP_CONTINUITY_PROBE_EARLY"), Difficulty.NORMAL, 0, 71)
        state = main.currentState as InGameState
        closeWindows(main, container, state)
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        fun dil(ship: Ship?) = ship?.rooms?.filter { HsTemporal.dilation(it) != 0 }?.joinToString(" ") { "${it.id}:${HsTemporal.dilation(it)}" } ?: ""
        val sb = StringBuilder("PASS tai").append('\n')
        var prev = ""
        var t = 0f
        while (t < 100f) {
            state.updateGameState(DT); t += DT
            val e = state.enemy
            val ts = e?.systems?.firstOrNull { it is Temporal } as Temporal?
            val sys = if (ts == null) "-" else "${ts.powerSupplied}/${ts.energyLevels - ts.damagedEnergyLevels} lock ${xyz.znix.xftl.hs.systems.HsSystemsLua.lockCount(ts)}"
            val key = "player '${dil(state.player)}' enemy '${dil(e)}' sys $sys"
            if (key != prev) { sb.append(Math.round(t * 100) / 100f).append(' ').append(key).append('\n'); prev = key }
        }
        sb.append("player room 0: ").append(state.player.rooms[0].system?.codename ?: "none")
        return sb.toString()
    }

    /** Answers dialogues with their last choice (MV: leave) and closes the other windows (the pause menu stays shut). */
    private fun closeWindows(main: MainGame, container: GameContainer, state: InGameState) {
        repeat(40) {
            if (!state.shipUI.isWindowOpen) return
            val d = state.shipUI.diagnosticDialogue
            if (d != null) d.selectOption(maxOf(0, d.optionCount - 1))
            else state.shipUI.escapePressed()
            main.update(container, DT)
        }
    }

    private fun step(state: InGameState, n: Int) { repeat(n) { state.updateGameState(DT) } }

    private fun lua(name: String, code: String) {
        val err = HsLua.runString(name, code)
        check(err == null) { "lua $name: $err" }
    }

    /** The reactor power the ship can use this frame (used by the systems plus still free). */
    private fun reactorTotal(ship: Ship): Int =
        (ship.powerAvailableTypes[ReactorEnergySource] ?: 0) + ship.systems.sumOf { (it as? MainSystem)?.reactorPowerDemand ?: 0 }

    private fun near(a: Float, b: Float, eps: Float = 0.06f) = abs(a - b) <= eps

    private fun units(main: MainGame, container: GameContainer, out: ArrayList<String>): String {

        // customSystems as MV 5.5.1 writes them (hyperspace.xml <customSystems>)
        run {
            val speed = (1..4).map { HsSystems.dilationDuration(it) to HsSystems.dilationStrength(it) }
            check(speed == listOf(10 to 2f, 7 to 4f, 5 to 8f, 2 to 16f)) { "temporal speed levels $speed" }
            val slow = (1..4).map { HsSystems.dilationDuration(-it) to HsSystems.dilationStrength(-it) }
            check(slow.map { it.first } == listOf(10, 17, 25, 33)) { "temporal slow durations $slow" }
            check(slow.map { it.second }.zip(listOf(.25f, .12f, .06f, .03f)).all { (a, b) -> near(a, b, 1e-4f) }) { "temporal slow strengths $slow" }
            val clone = (1..4).map { HsSystems.cloneLevel(it).let { l -> listOf(l.jumpHP, l.jumpHPPercent, l.cloneSpeed.toInt(), l.skillLossPercent) } }
            check(clone == listOf(listOf(0, 11, 13, 10), listOf(0, 16, 10, 10), listOf(0, 25, 8, 10), listOf(0, 100, 0, 10))) { "clone levels $clone" }
            val mind = (1..4).map { HsSystems.mindLevel(it).let { l -> listOf(l.duration, l.healthBoost, l.damageBoost, l.lock.toFloat(), l.count.toFloat()) } }
            check(mind == listOf(listOf(14f, 0f, 1f, 4f, 1f), listOf(20f, 15f, 1.25f, 4f, 1f), listOf(28f, 30f, 2f, 4f, 1f), listOf(28f, 30f, 2f, 4f, 2f))) { "mind levels $mind" }
            check(HsSystems.areExclusive(HsSystems.nameToId("medbay"), HsSystems.nameToId("clonebay")) && !HsSystems.areExclusive(HsSystems.nameToId("shields"), HsSystems.nameToId("engines"))) { "exclusivity" }
            check(HsSystems.nameToId("temporal") == 20 && HsSystems.idToName(20) == "temporal" && HsSystems.nameToId("reactor") == 17) { "system ids" }
            out += "customSystems tables"
        }

        out += "start"
        var state = fight(main, container, "PLAYER_SHIP_CEL")
        out += "fight"
        var player = state.player
        var t = player.systems.firstOrNull { it is Temporal } as Temporal? ?: error("PLAYER_SHIP_CEL has no temporal system")
        check(nativeSystemId(t) == 20 && t.energyLevels == 2) { "temporal id ${nativeSystemId(t)} level ${t.energyLevels}" }
        repeat(2) { t.increasePower() }
        step(state, 2)
        check(t.powerSupplied == 2 && t.isReady) { "temporal power ${t.powerSupplied} ready ${t.isReady}" }

        // speed up the player's weapons room: level 2 -> x4 for 7 s, then a 2-unit lock
        val own = player.weapons!!.room!!
        t.selectRoom(own, true)
        step(state, 1)
        check(t.turnedOn && t.currentRoom === own && HsTemporal.dilation(own) == 2) { "speed start: on ${t.turnedOn} room ${t.currentRoom?.id} dilation ${HsTemporal.dilation(own)}" }
        check(HsTemporal.factor(own) == 4f && t.timerGoal == 7f) { "speed factor ${HsTemporal.factor(own)} goal ${t.timerGoal}" }
        check(t.hasPermanentLock) { "running temporal not locked" }
        if (HS.luaActive) {
            lua("hs-systems-temporal", """
local s = Hyperspace.ships(0):GetSystem(20)
assert(s ~= nil, 'GetSystem(20)')
assert(s:GetId() == 20 and s.iSystemType == 20, 'GetId')
assert(s.powerState.second == 2 and s.healthState.first == 2 and s.healthState.second == 2, 'powerState/healthState')
assert(s:GetEffectivePower() == 2 and s.powerState.first == 2, 'effective power ' .. s:GetEffectivePower())
assert(s.iLockCount == -1 and s:GetLocked(), 'iLockCount ' .. s.iLockCount)
assert(Hyperspace.ShipSystem.NameToSystemId('temporal') == 20, 'NameToSystemId')
assert(Hyperspace.ShipSystem.SystemIdToName(20) == 'temporal', 'SystemIdToName')
assert(Hyperspace.ships(0).ship.vRoomList[${own.id}].extend.timeDilation == 2, 'room timeDilation')
""")
            out += "Lua ShipSystem members on the temporal system"
        }
        step(state, 20)
        main.loadSavedGame(BrowserXml.parse(BrowserXml.write(state.saveGameState())))
        state = main.currentState as InGameState
        player = state.player
        t = player.systems.firstOrNull { it is Temporal } as Temporal? ?: error("no temporal system after load: ${player.systems.map { it.codename }}")
        val ownLoaded = player.rooms[own.id]
        check(t.turnedOn && t.currentRoom === ownLoaded && HsTemporal.dilation(ownLoaded) == 2 && near(t.timerTime, 21 * DT)) {
            "after load: on ${t.turnedOn} room ${t.currentRoom?.id} dilation ${HsTemporal.dilation(ownLoaded)} timer ${t.timerTime}"
        }
        var frames = 0
        while (t.turnedOn && frames < 400) { step(state, 1); frames++ }
        val ran = (21 + frames) * DT
        check(!t.turnedOn && near(ran, 7f, 0.11f)) { "speed ran $ran s (on ${t.turnedOn})" }
        check(HsTemporal.dilation(ownLoaded) == 0 && near(t.ionTimer, 10f, 0.11f)) { "after speed: dilation ${HsTemporal.dilation(ownLoaded)} lock ${t.ionTimer}" }
        out += "temporal speed own room x4 for ${"%.2f".format(ran)} s, survives save/load, 2-unit cooldown"

        // slow an enemy room: level 2 -> x0.12 for 17 s
        t.lockUnits(0)
        step(state, 2)
        val enemyRoom = state.enemy!!.rooms.first()
        check(t.isReady) { "temporal not ready after unlock" }
        t.selectRoom(enemyRoom, false)
        step(state, 1)
        check(t.turnedOn && HsTemporal.dilation(enemyRoom) == -2 && near(HsTemporal.factor(enemyRoom), .12f, 1e-4f) && t.timerGoal == 17f) {
            "slow: on ${t.turnedOn} dilation ${HsTemporal.dilation(enemyRoom)} factor ${HsTemporal.factor(enemyRoom)} goal ${t.timerGoal}"
        }
        // TemporalSystem_Wrapper::OnLoop stops only once the target's ShipManager is gone, not at a hull of 0.
        val enemyHull = state.enemy!!.health
        state.enemy!!.health = 0
        t.update(0f)
        check(t.turnedOn && HsTemporal.dilation(enemyRoom) == -2) { "temporal stopped on a destroyed hull: on ${t.turnedOn}" }
        state.enemy!!.health = enemyHull
        t.stopTimeDilation()
        check(HsTemporal.dilation(enemyRoom) == 0) { "stop left dilation ${HsTemporal.dilation(enemyRoom)}" }
        out += "temporal slow enemy room x0.12 goal 17 s, kept on a destroyed hull"

        // ShipSystem::GetLocked (1.6.9 0x615930) counts a hacking pulse (iHackEffect > 1): IsReady is false, a queued
        // target does not start (StartTimeDilation returns at GetLocked) and no cooldown lock follows
        run {
            t.lockUnits(0)
            step(state, 2)
            check(t.isReady && t.ionTimer == 0f) { "temporal before the pulse: ready ${t.isReady} lock ${t.ionTimer}" }
            t.hsHackLevel = 2
            check(!t.isReady && t.isLocked) { "temporal under a hacking pulse: ready ${t.isReady} locked ${t.isLocked}" }
            t.selectRoom(ownLoaded, true)
            step(state, 1)
            check(!t.turnedOn && t.queuedRoom == null && t.ionTimer == 0f && HsTemporal.dilation(ownLoaded) == 0) {
                "hacked temporal started: on ${t.turnedOn} queued ${t.queuedRoom?.id} lock ${t.ionTimer} dilation ${HsTemporal.dilation(ownLoaded)}"
            }
            t.hsHackLevel = 0
            step(state, 1)
            check(t.isReady) { "temporal not ready after the pulse" }
            out += "temporal under a hacking pulse: not ready, a queued target does not start, no cooldown"
        }

        // PowerManager status: reactor statuses and Lua iTempPowerCap reach the reactor
        run {
            step(state, 2)
            check(reactorTotal(player) == 25) { "reactor before ${reactorTotal(player)}" }
            HsPower.status(player, true, EventStatus.Operation.LIMIT, 3); step(state, 2)
            check(reactorTotal(player) == 3) { "reactor limit 3 -> ${reactorTotal(player)}" }
            main.loadSavedGame(BrowserXml.parse(BrowserXml.write(state.saveGameState())))
            state = main.currentState as InGameState; player = state.player
            step(state, 2)
            check(reactorTotal(player) == 3) { "reactor limit after load -> ${reactorTotal(player)}" }
            HsPower.status(player, true, EventStatus.Operation.CLEAR, 100); step(state, 2)
            check(reactorTotal(player) == 25) { "reactor clear -> ${reactorTotal(player)}" }
            HsPower.status(player, true, EventStatus.Operation.DIVIDE, 2); step(state, 2)
            check(reactorTotal(player) == 13 && HsPower.of(player).cap == 13) { "reactor divide 2 -> ${reactorTotal(player)} cap ${HsPower.of(player).cap}" }
            HsPower.status(player, true, EventStatus.Operation.CLEAR, 100)
            HsPower.status(player, true, EventStatus.Operation.LOSS, 4); step(state, 2)
            check(reactorTotal(player) == 21) { "reactor loss 4 -> ${reactorTotal(player)}" }
            HsPower.status(player, true, EventStatus.Operation.CLEAR, 100); step(state, 2)
            if (HS.luaActive) {
                lua("hs-systems-power", "local p = Hyperspace.PowerManager.GetPowerManager(0); assert(p.iTempPowerCap == 1000 and p.iTempDividePower == 1, 'defaults'); p.iTempPowerCap = 4")
                step(state, 2)
                check(reactorTotal(player) == 4) { "Lua iTempPowerCap 4 -> ${reactorTotal(player)}" }
                lua("hs-systems-power2", "local p = Hyperspace.PowerManager.GetPowerManager(0); assert(p.iTempPowerCap == 4); assert(p.currentPower.second == 25); p.iTempPowerCap = 1000")
                step(state, 2)
                check(reactorTotal(player) == 25) { "Lua iTempPowerCap 1000 -> ${reactorTotal(player)}" }
            }
            out += "reactor limit/divide/loss/clear statuses (limit saved), Lua iTempPowerCap"
        }

        if (HS.luaActive) {
            val engines = player.engines!!
            repeat(8) { engines.increasePower() }
            step(state, 2)
            val levels = engines.undamagedEnergy
            lua("hs-systems-loop", """
script.on_internal_event(Defines.InternalEvents.SHIP_LOOP, function(s)
  if HSSYS_LOSS and s.iShipId == 0 then
    local e = s:GetSystem(1); e.extend.additionalPowerLoss = e.extend.additionalPowerLoss + HSSYS_LOSS
    HSSYS_MAX = e:GetMaxPower()
    if HSSYS_CHECK then e:CheckMaxPower(); e:CheckForRepower() end
  end
end)
script.on_internal_event(Defines.InternalEvents.SET_BONUS_POWER, function(sys, amount)
  if HSSYS_BONUS and sys:GetId() == 20 then return Defines.Chain.CONTINUE, amount + HSSYS_BONUS end
end)
HSSYS_LOSS = 1
""")
            // ShipManager::OnLoop (CustomCrew.cpp) runs CheckMaxPower before SHIP_LOOP: an addition alone only lowers
            // GetMaxPower (as in HS); with the script's own CheckMaxPower (Multiverse sys-limit.lua) it takes
            // the bar until the script stops.
            step(state, 3)
            val powered = engines.powerSupplied
            lua("hs-systems-loop-max", "assert(HSSYS_MAX == $levels - 1, 'GetMaxPower ' .. tostring(HSSYS_MAX))")
            check(engines.undamagedEnergy == levels && engines.powerSupplied == powered) {
                "additionalPowerLoss alone: levels ${engines.undamagedEnergy} (was $levels) power ${engines.powerSupplied}"
            }
            lua("hs-systems-loop-check", "HSSYS_CHECK = true")
            step(state, 3)
            check(engines.undamagedEnergy == levels - 1 && engines.powerSupplied <= levels - 1) { "additionalPowerLoss with CheckMaxPower: levels ${engines.undamagedEnergy} (was $levels) power ${engines.powerSupplied}" }
            lua("hs-systems-loop2", "HSSYS_LOSS = nil; HSSYS_CHECK = nil")
            step(state, 3)
            check(engines.undamagedEnergy == levels && engines.powerSupplied == powered) { "additionalPowerLoss gone: ${engines.undamagedEnergy} want $levels, power ${engines.powerSupplied} want $powered" }
            out += "additionalPowerLoss from SHIP_LOOP: alone only GetMaxPower ${levels - 1}, with CheckMaxPower $levels -> ${levels - 1} and back"

            val t2 = player.systems.firstOrNull { it is Temporal } as Temporal? ?: error("no temporal system (bonus)")
            t2.lockUnits(0)
            repeat(2) { t2.decreasePower() }
            step(state, 2)
            lua("hs-systems-bonus", "HSSYS_BONUS = 1")
            step(state, 2)
            check(t2.forcedPower == 1 && t2.powerSupplied == 1) { "SET_BONUS_POWER: bonus ${t2.forcedPower} power ${t2.powerSupplied}" }
            lua("hs-systems-bonus2", "HSSYS_BONUS = nil")
            step(state, 2)
            check(t2.forcedPower == 0) { "SET_BONUS_POWER gone: bonus ${t2.forcedPower}" }
            out += "SET_BONUS_POWER +1 on the temporal system"

            lua("hs-systems-hack", "local e = Hyperspace.ships(0):GetSystem(1); e:SetHackingLevel(2); assert(e.iHackEffect == 2); e.bUnderAttack = true; assert(e.bUnderAttack)")
            step(state, 1)
            check(engines.isHackActive) { "SetHackingLevel(2) did not start a pulse" }
            lua("hs-systems-hack2", "local e = Hyperspace.ships(0):GetSystem(1); e:SetHackingLevel(0); e.bUnderAttack = false; e.iTempPowerCap = 1")
            step(state, 2)
            check(!engines.isHackActive && engines.scriptedPowerLimit == 1 && engines.powerSupplied <= 1) { "hack end ${engines.isHackActive}, cap ${engines.scriptedPowerLimit} power ${engines.powerSupplied}" }
            lua("hs-systems-hack3", "local e = Hyperspace.ships(0):GetSystem(1); assert(e.iTempPowerCap == 1); e.iTempPowerCap = 1000; assert(e.iTempPowerCap == 1000)")
            out += "SetHackingLevel pulse, bUnderAttack, ShipSystem.iTempPowerCap"
        } else out += "SKIP Lua checks (no Lua runtime)"

        // augment super shields (CustomSuperShield.cpp): SYLVAN_SHIELD_REWARD value 12, UPG_AETHER_SHIELDS add 3
        run {
            out += "CEL super shield value ${xyz.znix.xftl.hs.systems.HsSuperShield.value(player)} (${player.superShield}/${player.maxSuperShield})"
            state = fight(main, container, "PLAYER_SHIP_KESTREL_3"); player = state.player
            val bm = state.blueprintManager
            player.augments.clear(); player.cargoUpdated()   // room for the two test augments
            check(xyz.znix.xftl.hs.systems.HsSuperShield.value(player) == 0) { "super shield value before: ${xyz.znix.xftl.hs.systems.HsSuperShield.value(player)}" }
            player.superShield = 0; player.maxSuperShield = 5
            player.addBlueprint(bm["SYLVAN_SHIELD_REWARD"] as xyz.znix.xftl.Blueprint, true)
            check(xyz.znix.xftl.hs.systems.HsSuperShield.value(player) == 12) { "SYLVAN_SHIELD_REWARD value ${xyz.znix.xftl.hs.systems.HsSuperShield.value(player)}" }
            step(state, 2)
            check(player.maxSuperShield == 12 && player.superShield == 12) { "super shield after OnLoop ${player.superShield}/${player.maxSuperShield}" }
            player.addBlueprint(bm["UPG_AETHER_SHIELDS"] as xyz.znix.xftl.Blueprint, true)
            step(state, 2)
            check(xyz.znix.xftl.hs.systems.HsSuperShield.value(player) == 15 && player.maxSuperShield == 15) { "with UPG_AETHER_SHIELDS ${xyz.znix.xftl.hs.systems.HsSuperShield.value(player)} max ${player.maxSuperShield}" }
            player.superShield = 3
            check(xyz.znix.xftl.hs.systems.HsSuperShield.addSuperShield(player) && player.superShield == 4) { "AddSuperShield ${player.superShield}" }
            main.loadSavedGame(BrowserXml.parse(BrowserXml.write(state.saveGameState())))
            state = main.currentState as InGameState; player = state.player
            step(state, 2)
            check(player.maxSuperShield == 15 && player.superShield == 4) { "super shield after load ${player.superShield}/${player.maxSuperShield}" }
            (player.shields ?: error("no shields system")).instantCharge()
            check(player.superShield == 15) { "InstantCharge ${player.superShield}" }
            out += "augment super shield 12 (+3 add = 15), AddSuperShield, InstantCharge, saved"
        }

        // clonebay jump heal at power 1: +11% of the maximum health
        run {
            state = fight(main, container, "PLAYER_SHIP_KESTREL_3"); player = state.player
            val cb = player.clonebay ?: error("PLAYER_SHIP_KESTREL_3 has no clonebay")
            val crew = player.crew.filterIsInstance<LivingCrew>().firstOrNull { it.ownerShip === player } ?: error("no own crew: ${player.crew.filterIsInstance<LivingCrew>().map { it.codename + "/" + (it.ownerShip === player) }}")
            crew.health = crew.maxHealth / 2
            val before = crew.health
            cb.onJump()
            val pct = HsSystems.cloneLevel(cb.energyLevels - cb.damagedEnergyLevels).jumpHPPercent
            val want = minOf(crew.maxHealth, before + crew.maxHealth * pct / 100f)
            check(near(crew.health, want, 0.01f)) { "jump heal ${crew.health} want $want (max ${crew.maxHealth}, clonebay health ${cb.energyLevels - cb.damagedEnergyLevels})" }
            out += "clonebay jump heal +$pct% (${before} -> ${crew.health})"
        }

        // ShipSystem::IncreasePower(1) goes to the system's ForceIncreasePower (vtable +0x88), and the shields' own
        // (1.6.14 0x630940, 1.6.9 0x60afb0) ignores the amount: a whole step, 2 bars from an even total and 1 from an odd
        // one, all or none (in the original, from an even 2 with 1 bar free it stays on 2, with 3 free 2 -> 4; from an odd 5 + 1
        // bonus with 2 free -> 6 + 1; ForceIncreasePower(1) 6 + 1 -> 8 + 1). So five calls from 0 of 8 give 8 bars and
        // the fifth fails. The weapons' (Hyperspace's rewrite) powers the first unpowered weapon and
        // the drones' (1.6.14 0x637f30) the first drone.
        if (HS.luaActive) run {
            // PLAYER_SHIP_CEL has no shield system: a Kestrel's fight for this one.
            val kestrel = fight(main, container, "PLAYER_SHIP_HARD")
            val p = kestrel.player
            val shields = p.shields!!
            p.purchasedReactorPower = 25
            shields.energyLevels = 8
            shields.powerLimitChanged()
            repeat(8) { shields.decreasePower() }
            step(kestrel, 2)
            check(shields.powerSupplied == 0) { "shields before: ${shields.powerSupplied}" }
            lua("hs-systems-incpower", "local s = Hyperspace.ships.player:GetSystem(0); for i = 1, 4 do assert(s:IncreasePower(1, true), 'call ' .. i) end; " +
                "assert(s.powerState.first == 8, 'bars ' .. s.powerState.first); assert(not s:IncreasePower(1, true), 'fifth call'); " +
                "assert(s.lastUserPower == 8, 'lastUserPower ' .. s.lastUserPower)")
            step(kestrel, 2)
            check(shields.powerSupplied == 8 && shields.selectedShieldBars == 4) { "four IncreasePower(1): ${shields.powerSupplied} bars, ${shields.selectedShieldBars} layers" }
            // from an even 2 with one bar free: refused; from an odd total (a Lua bonus bar) one bar; ForceIncreasePower(1)
            // from an even total a pair
            fun freeBars(n: Int) {
                p.purchasedReactorPower = p.purchasedReactorPower - (p.powerAvailableTypes[ReactorEnergySource] ?: 0) + n
                p.updateAvailablePower()
                check((p.powerAvailableTypes[ReactorEnergySource] ?: 0) == n) { "free reactor bars: ${p.powerAvailableTypes[ReactorEnergySource]}, want $n" }
            }
            repeat(3) { shields.decreasePower() }
            step(kestrel, 2)
            check(shields.powerSupplied == 2) { "shields on 2: ${shields.powerSupplied}" }
            freeBars(1)
            lua("hs-systems-incpower2", "local s = Hyperspace.ships.player:GetSystem(0); assert(not s:IncreasePower(1, false), 'a pair from 2 with one bar free'); " +
                "assert(s.powerState.first == 2, 'bars ' .. s.powerState.first); s:SetBonusPower(1, 0); assert(s:IncreasePower(1, false), 'one bar from an odd total'); " +
                "assert(s.powerState.first == 3, 'odd step ' .. s.powerState.first)")
            freeBars(3)
            lua("hs-systems-incpower3", "local s = Hyperspace.ships.player:GetSystem(0); assert(s:ForceIncreasePower(1), 'ForceIncreasePower'); " +
                "assert(s.powerState.first == 5, 'force step ' .. s.powerState.first)")
            // A script's reactor level write counts at once: set to the bars in use, it leaves no bar free and the
            // shields' next step is refused; two bars over them leave 2 free.
            lua("hs-systems-reactorwrite", "local p = Hyperspace.PowerManager.GetPowerManager(0); local s = Hyperspace.ships.player:GetSystem(0); " +
                "p.currentPower.second = p.currentPower.first; assert(p:GetAvailablePower() == 0, 'free ' .. p:GetAvailablePower()); " +
                "assert(not s:IncreasePower(1, false), 'a step with no bar free'); p.currentPower.second = p.currentPower.first + 2; " +
                "assert(p:GetAvailablePower() == 2, 'free ' .. p:GetAvailablePower())")
            // PowerManager::GetMaxPower (0x647830) = min(iTempPowerCap, second - (iHacked + iTempPowerLoss)) and
            // GetAvailablePower (0x647820) = second - first, read as they stand: a cap one bar over the bars in use lets
            // one more bar on and holds the next, and a power loss of 1 takes one bar off the maximum.
            lua("hs-systems-pmgetters", "local p = Hyperspace.PowerManager.GetPowerManager(0); local e = Hyperspace.ships.player:GetSystem(1); " +
                "e:ForceDecreasePower(8); p.currentPower.second = p.currentPower.first + 2; p.iTempPowerCap = p.currentPower.first + 1; " +
                "assert(p:GetMaxPower() == p.currentPower.first + 1, 'cap ' .. p:GetMaxPower()); " +
                "assert(e:IncreasePower(1, false), 'one bar under the cap'); assert(not e:IncreasePower(1, false), 'the cap holds'); " +
                "assert(p:GetAvailablePower() == 1, 'available ' .. p:GetAvailablePower()); p.iTempPowerCap = 1000; p.iTempPowerLoss = 1; " +
                "assert(p:GetMaxPower() == p.currentPower.second - 1, 'loss ' .. p:GetMaxPower()); p.iTempPowerLoss = 0")
            // A Lua cap written over the used bars counts for the next increase at once too: the shields on 0 bars,
            // 8 bars free and the cap one bar over the used ones refuse the pair.
            lua("hs-systems-capwrite", "local p = Hyperspace.PowerManager.GetPowerManager(0); local s = Hyperspace.ships.player:GetSystem(0); " +
                "s:SetBonusPower(0, 0); s:ForceDecreasePower(8); p.currentPower.second = p.currentPower.first + 8; p.iTempPowerCap = p.currentPower.first + 1; " +
                "local ok = s:IncreasePower(1, false); local bars = s.powerState.first; p.iTempPowerCap = 1000; " +
                "assert(not ok and bars == 0, 'a shield pair over the cap: ' .. tostring(ok) .. ', ' .. bars .. ' bars')")
            out += "Lua IncreasePower(1) on shields: a whole step (2 from even, 1 from odd), all or none; a reactor write counts at once; " +
                "PowerManager GetMaxPower and GetAvailablePower as they stand"
            freeBars(6)
            lua("hs-systems-incweapon", "local w = Hyperspace.ships.player.weaponSystem; w:ForceDecreasePower(8); assert(w.powerState.first == 0, 'weapons ' .. w.powerState.first); " +
                "assert(w:IncreasePower(1, true)); assert(w.weapons[0].powered, 'first weapon'); assert(w.powerState.first == w.weapons[0].requiredPower, 'bars ' .. w.powerState.first)")
            lua("hs-systems-incdrone", "local sm = Hyperspace.ships.player; if not sm:HasSystem(4) then sm:AddSystem(4) end; assert(sm:HasSystem(4), 'no drone system'); " +
                "sm:ModifyDroneCount(5); sm:AddDrone(Hyperspace.Blueprints:GetDroneBlueprint('REPAIR'), 0)")
            step(kestrel, 2)
            freeBars(3)
            lua("hs-systems-incdrone2", "local ds = Hyperspace.ships.player.droneSystem; assert(ds:IncreasePower(1, false), 'drone'); assert(ds.drones[0].powered, 'first drone'); " +
                "assert(ds.powerState.first == 1, 'drones ' .. ds.powerState.first)")
            out += "weapons' and drones' IncreasePower(1): the first weapon, the first drone"
        }

        // ShipSystem::CheckForRepower1 (0x63ac40) on a system a bonus bar fills: engines of 4 bars on 4, one bar of
        // damage and a Lua bonus bar (SetBonusPower(1, 0) cuts a reactor bar under the cap of 3), then CheckForRepower:
        // the reactor bars alone are under the cap, the default ForceIncreasePower's room check fails, and
        // powerState.first (2) becomes the player's power. When the bonus goes at the next ShipManager::OnLoop the
        // engines stay on 2, and stay there once repaired (as in the original).
        if (HS.luaActive) run {
            val kestrel = fight(main, container, "PLAYER_SHIP_HARD")
            val p = kestrel.player
            val engines = p.engines!!
            p.purchasedReactorPower = 25
            engines.energyLevels = 4
            engines.powerLimitChanged()
            repeat(4) { engines.increasePower() }
            step(kestrel, 2)
            check(engines.powerSupplied == 4 && engines.targetPower == 4) { "engines before: ${engines.powerSupplied}/${engines.targetPower}" }
            lua("hs-systems-zfill", "local e = Hyperspace.ships.player:GetSystem(1); e:AddDamage(1); e:SetBonusPower(1, 0); " +
                "assert(e.iBonusPower == 1 and e.powerState.first == 2, 'bonus ' .. e.iBonusPower .. ' bars ' .. e.powerState.first); e:CheckForRepower(); " +
                "assert(e.lastUserPower == 2, 'lastUserPower ' .. e.lastUserPower)")
            step(kestrel, 2)
            check(engines.powerSupplied == 2 && engines.targetPower == 2) { "engines after the bonus went: ${engines.powerSupplied}/${engines.targetPower}, want 2 and 2" }
            lua("hs-systems-zfill2", "local e = Hyperspace.ships.player:GetSystem(1); e.healthState.first = e.healthState.second")
            step(kestrel, 2)
            check(engines.powerSupplied == 2) { "engines repaired: ${engines.powerSupplied} bars, want 2" }
            out += "CheckForRepower on engines a bonus bar fills: the reactor bars become the player's power"
        }

        // The same with a Zoltan standing in the room, through Hyperspace's every-frame CheckForRepower alone: engines of
        // 4 bars on 4, two bars of damage and a Zoltan. CheckForRepower1 makes the reactor bar (1) the player's power and
        // SetBonusPower (0x63b180, the Zoltan at its final goal is permanentPower) raises it to the 2 bars the engines
        // have, so a repair does not climb: 1 bar + 1 bonus, the player's power 2, and still 1 + 1 after the repair
        // (= original).
        if (HS.luaActive) run {
            val kestrel = fight(main, container, "PLAYER_SHIP_HARD")
            val p = kestrel.player
            val engines = p.engines!!
            p.purchasedReactorPower = 25
            engines.energyLevels = 4
            engines.powerLimitChanged()
            repeat(4) { engines.increasePower() }
            step(kestrel, 2)
            check(engines.powerSupplied == 4 && engines.targetPower == 4) { "engines before: ${engines.powerSupplied}/${engines.targetPower}" }
            lua("hs-systems-zcrew", "local sm = Hyperspace.ships.player; local e = sm:GetSystem(1); e:AddDamage(2); " +
                "sm:AddCrewMemberFromString('zed', 'energy', false, e.roomId, true, true)")
            step(kestrel, 3)
            check(engines.powerSupplied == 2 && engines.forcedPower == 1 && engines.targetPower == 2) {
                "Zoltan on the damaged engines: ${engines.powerSupplied} bars, bonus ${engines.forcedPower}, player's power ${engines.targetPower} (want 2, 1 and 2)"
            }
            lua("hs-systems-zcrew2", "local e = Hyperspace.ships.player:GetSystem(1); e.healthState.first = e.healthState.second")
            step(kestrel, 2)
            check(engines.powerSupplied == 2 && engines.forcedPower == 1) { "engines repaired with the Zoltan in: ${engines.powerSupplied} bars, want 2" }
            out += "Zoltan filling damaged engines: no climb when repaired"
        }

        // A Zoltan walking into damaged engines (4 of 4 bars, the player's power 4, two bars of damage): while it walks
        // its bar is not permanentPower, so Hyperspace's every-frame CheckForRepower makes the one reactor bar left the
        // player's power; once it stands, ShipManager::OnLoop's SetBonusPower (0x63b180) raises that to the 2 bars the
        // engines have, and when it walks out again ShipSystem::OnLoop (0x63aff0, the bonus fell) runs CheckForRepower1 (0x63ac40),
        // which climbs the reactor to 2.
        if (HS.luaActive) run {
            val kestrel = fight(main, container, "PLAYER_SHIP_HARD")
            val p = kestrel.player
            val engines = p.engines!!
            p.purchasedReactorPower = 25
            engines.energyLevels = 4
            engines.powerLimitChanged()
            repeat(4) { engines.increasePower() }
            step(kestrel, 2)
            check(engines.powerSupplied == 4 && engines.targetPower == 4) { "engines before: ${engines.powerSupplied}/${engines.targetPower}" }
            // the Zoltan is made in the oxygen room and sent on a later frame; it is the first
            // 'energy' crew member of the run there, so the one Hyperspace makes an EnergyAlien (see zoltanRegistry in
            // GameplayParityPsB3Checks): earlier units of this suite made others, so the registry starts afresh
            if (HS.active) xyz.znix.xftl.hs.crew.CustomCrewManager.forgetImplicit("energy")
            lua("hs-systems-zwalk", "local sm = Hyperspace.ships.player; " +
                "R34U_ZED = sm:AddCrewMemberFromString('zed', 'energy', false, sm:GetSystem(2).roomId, true, true)")
            step(kestrel, 5)
            val zed = p.crew.filterIsInstance<LivingCrew>().first { it.info.name == "zed" }
            check(zed.bonusSystemPower == 1) { "the Zoltan made for the walk gives ${zed.bonusSystemPower} bonus bars, want 1" }
            lua("hs-systems-zwalk1", "local e = Hyperspace.ships.player:GetSystem(1); e:AddDamage(2); assert(R34U_ZED:MoveToRoom(e.roomId, -1, true), 'MoveToRoom')")
            check(zed.pathingTarget?.room === engines.room) { "the Zoltan in room ${zed.room.id} is not sent to the engines (${engines.room?.id}): ${zed.pathingTarget}" }
            var n = 0
            while (n++ < 600 && !(zed.room === engines.room && zed.pathingTarget == null)) step(kestrel, 1)
            step(kestrel, 2)
            check(zed.room === engines.room && engines.forcedPower == 1 && engines.targetPower == 2 && engines.powerSupplied == 2) {
                "Zoltan standing in the damaged engines: ${engines.powerSupplied} bars, bonus ${engines.forcedPower}, player's power ${engines.targetPower} " +
                    "(want 2, 1 and 2; ${if (zed.pathingTarget == null) "standing" else "walking"} after $n frames)"
            }
            lua("hs-systems-zwalk2", "R34U_ZED:MoveToRoom(Hyperspace.ships.player:GetSystem(2).roomId, -1, true)")
            n = 0
            while (n++ < 600 && zed.room === engines.room) step(kestrel, 1)
            step(kestrel, 2)
            check(engines.forcedPower == 0 && engines.powerSupplied == 2) {
                "after the Zoltan walked out: ${engines.powerSupplied} reactor bars, want 2"
            }
            lua("hs-systems-zwalk3", "R34U_ZED = nil")
            out += "Zoltan that walked into damaged engines: its bar goes to the reactor when it leaves"
        }

        // Lua ShipSystem::CheckMaxPower: Hyperspace's hook (CustomCrew.cpp) sets the power loss and calls the original
        // (0x63b430), which only takes off the power above GetMaxPower. Engines (level 4) on 2 bars under the player's 4 with
        // 4 reactor bars free stay on 2; on 4 bars with one bar of damage and a Lua bonus bar they stay on 2 + 1 and keep the
        // player's 4, as in the original.
        if (HS.luaActive) run {
            val kestrel = fight(main, container, "PLAYER_SHIP_HARD")
            val p = kestrel.player
            val engines = p.engines!!
            p.purchasedReactorPower = 25
            engines.energyLevels = 4
            engines.powerLimitChanged()
            step(kestrel, 2)
            lua("hs-systems-checkmax", "local p = Hyperspace.PowerManager.GetPowerManager(0); local e = Hyperspace.ships.player:GetSystem(1); " +
                "e:ForceDecreasePower(8); p.currentPower.second = p.currentPower.first + 8; for i = 1, 2 do e:IncreasePower(1, true) end; " +
                "e.lastUserPower = 4; p.currentPower.second = p.currentPower.first + 4; e:CheckMaxPower(); " +
                "assert(e.powerState.first == 2, 'CheckMaxPower climbed to ' .. e.powerState.first); assert(e.lastUserPower == 4, 'lastUserPower ' .. e.lastUserPower); " +
                "for i = 1, 2 do e:IncreasePower(1, true) end; e:AddDamage(1); e:SetBonusPower(1, 0); e:CheckMaxPower(); " +
                "assert(e.powerState.first == 2 and e.iBonusPower == 1, 'full: ' .. e.powerState.first .. ' + ' .. e.iBonusPower); " +
                "assert(e.lastUserPower == 4, 'full: lastUserPower ' .. e.lastUserPower)")
            // A Lua SetBonusPower(amount, permanentPower) raises the player's power as ShipManager::OnLoop's does (0x63b180:
            // the reactor bars and the permanent bars above it make the whole power the player's), and the every-frame
            // CheckForRepower then climbs the reactor to it once the bonus is gone (engines on 1 bar with one permanent
            // bonus bar make 2 the player's power; then a second reactor bar is used).
            lua("hs-systems-bonusraise", "local e = Hyperspace.ships.player:GetSystem(1); local p = Hyperspace.PowerManager.GetPowerManager(0); " +
                "e.healthState.first = e.healthState.second; e:SetBonusPower(0, 0); e:ForceDecreasePower(8); e:IncreasePower(1, true); " +
                "e.lastUserPower = 1; p.currentPower.second = p.currentPower.first + 4; e:SetBonusPower(1, 1); " +
                "assert(e.lastUserPower == 2, 'SetBonusPower(1, 1): lastUserPower ' .. e.lastUserPower)")
            step(kestrel, 3)
            check(engines.forcedPower == 0 && engines.powerSupplied == 2) { "after a Lua SetBonusPower(1, 1): ${engines.powerSupplied} bars, want 2" }
            out += "Lua CheckMaxPower only takes power off"
        }

        // Hyperspace's WorldManager::CreateShip hook (CustomShips.cpp, after super): shields of more than 10 levels take
        // IncreasePower(1, false) until it fails, then InstantCharge, so the levels a GENERATOR_CREATE_SHIP_POST script
        // added are powered; with 10 levels or fewer those levels start unpowered (so MU_JUDGES' shields, raised
        // from 12 to 14 there, start on 14 bars and 7 layers; MU_REBEL_ARTILLERY_SELITE's, from 8 to 10, on 8 bars
        // and 4 layers). In the POST callback PowerManager::GetPowerManager(1) is the new ship's.
        if (HS.luaActive) run {
            val game = fight(main, container, "PLAYER_SHIP_HARD")
            lua("hs-systems-shieldpost", "script.on_internal_event(Defines.InternalEvents.GENERATOR_CREATE_SHIP_POST, function(name, sector, event, bp, ret) " +
                "if R34U_UP and ret.shieldSystem then R34U_FIRST = ret.shieldSystem.powerState.first; R34U_LEVELS = ret.shieldSystem.powerState.second; " +
                "local pm = Hyperspace.PowerManager.GetPowerManager(1); R34U_PM = pm and pm.currentPower.second or -1; " +
                "ret.shieldSystem:UpgradeSystem(R34U_UP); R34U_UP = nil end; return Defines.Chain.CONTINUE end)")
            for ((bp, level, over) in listOf(Triple("MU_REBEL_ARTILLERY_SELITE", 7, false), Triple("MU_JUDGES", 4, true))) {
                val elem = org.jdom2.Element("ship")
                elem.setAttribute("name", "R34U_$bp")
                elem.setAttribute("auto_blueprint", bp)
                val spec = xyz.znix.xftl.shipgen.EnemyShipSpec(elem, game.blueprintManager, game.eventManager)
                lua("hs-systems-shieldpost-up", "R34U_UP = 2; R34U_LEVELS = nil")
                game.debugSpawnShip(spec, Difficulty.NORMAL, level, 7301)
                val s = (main.currentState as InGameState).enemy!!.shields!!
                // over 10 the loop powers every level (both ships' reactors have room), else the generator's bars stay
                lua("hs-systems-shieldpost-check", "assert(R34U_LEVELS, 'no POST'); local s = Hyperspace.ships.enemy.shieldSystem; local n = R34U_LEVELS + 2; " +
                    "assert((n > 10) == $over, '$bp: ' .. n .. ' levels'); assert(s.powerState.second == n, 'levels ' .. s.powerState.second); " +
                    "local want = n > 10 and n or R34U_FIRST; assert(want < n or n > 10, 'the generator powered every level'); " +
                    "assert(s.powerState.first == want, '$bp: ' .. s.powerState.first .. ' of ' .. n .. ' bars, want ' .. want); " +
                    "local pm = Hyperspace.PowerManager.GetPowerManager(1).currentPower.second; assert(R34U_PM == pm, 'PowerManager 1 in the POST callback: ' .. R34U_PM .. ', the ship has ' .. pm)")
                check(s.activeShields == s.powerSupplied / 2 && s.activeShields == s.selectedShieldBars) {
                    "$bp: ${s.activeShields} layers charged on ${s.powerSupplied} bars"
                }
            }
            lua("hs-systems-shieldpost-off", "R34U_UP = nil; R34U_LEVELS = nil; R34U_FIRST = nil; R34U_PM = nil")
            out += "new AI shields: a POST script's levels powered over 10 levels, unpowered up to 10"
        }

        // A script's healthState.first write (SWIG hands Lua the native pair by pointer, so neither AddDamage nor
        // PartialRepair runs) gives the power back at the next ShipManager::OnLoop: Hyperspace's hook (CustomCrew.cpp)
        // runs CheckMaxPower and CheckForRepower on every system each frame. So a system the enemy hit that is set
        // whole again has its power back in the next frame, also when the write comes after a stale ion limit from the
        // hit has run out (= original).
        if (HS.luaActive) run {
            val kestrel = fight(main, container, "PLAYER_SHIP_HARD")
            val oxygen = kestrel.player.systems.first { it is xyz.znix.xftl.systems.Oxygen } as MainSystem
            oxygen.energyLevels = 2
            oxygen.powerLimitChanged()
            repeat(2) { oxygen.increasePower() }
            step(kestrel, 2)
            check(oxygen.powerSupplied == 2) { "oxygen before: ${oxygen.powerSupplied}" }
            oxygen.dealDamage(2, 0)
            step(kestrel, 3)
            check(oxygen.powerSupplied == 0) { "oxygen after the hit: ${oxygen.powerSupplied}" }
            lua("hs-systems-rawhealth", "local s = Hyperspace.ships.player:GetSystem(2); s.healthState.first = s.healthState.second")
            step(kestrel, 1)
            check(oxygen.powerSupplied == 2) { "oxygen after a Lua healthState.first write: ${oxygen.powerSupplied} bars, want 2 at the next loop" }
            out += "Lua healthState.first write: the power back at the next loop"
        }

        // That loop runs CheckForRepower on every system every frame, not only after the engine's repower events: a
        // system under the player's power (lastUserPower) climbs at the next loop with nothing else happening. The
        // shields climb a pair at a time (Shields::ForceIncreasePower 0x630940): with one reactor bar free the climb is
        // refused and their power becomes the player's (CheckForRepower1 0x63ac40), so bars freed later stay free and
        // shields pushed off their bars stay on 0 bars (= original).
        if (HS.luaActive) run {
            val kestrel = fight(main, container, "PLAYER_SHIP_HARD")
            val p = kestrel.player
            val engines = p.engines!!
            val shields = p.shields!!
            engines.energyLevels = 4
            engines.powerLimitChanged()
            repeat(4) { engines.decreasePower() }
            engines.increasePower()
            step(kestrel, 2)
            check(engines.powerSupplied == 1 && engines.targetPower == 1) { "engines before: ${engines.powerSupplied}/${engines.targetPower}" }
            lua("hs-systems-lastuser", "local e = Hyperspace.ships.player:GetSystem(1); e.lastUserPower = 4; assert(e.powerState.first == 1, 'bars ' .. e.powerState.first)")
            step(kestrel, 1)
            check(engines.powerSupplied == 4) { "engines after a Lua lastUserPower write of 4: ${engines.powerSupplied} bars, want 4 at the next loop" }

            check(shields.powerSupplied == 2 && shields.targetPower == 2) { "shields before: ${shields.powerSupplied}/${shields.targetPower}" }
            lua("hs-systems-shieldoff", "local s = Hyperspace.ships.player:GetSystem(0); assert(s:ForceDecreasePower(1)); assert(s.powerState.first == 0, 'bars ' .. s.powerState.first)")
            p.purchasedReactorPower = p.purchasedReactorPower - (p.powerAvailableTypes[ReactorEnergySource] ?: 0) + 1
            p.updateAvailablePower()
            check((p.powerAvailableTypes[ReactorEnergySource] ?: 0) == 1) { "free reactor bars: ${p.powerAvailableTypes[ReactorEnergySource]}" }
            step(kestrel, 1)
            check(shields.powerSupplied == 0 && shields.targetPower == 0) { "shields with one bar free: ${shields.powerSupplied} bars, player's power ${shields.targetPower}; want 0 and 0" }
            p.purchasedReactorPower += 4
            step(kestrel, 2)
            check(shields.powerSupplied == 0) { "shields climbed to bars freed after the refusal: ${shields.powerSupplied}" }
            lua("hs-systems-shieldlast", "local s = Hyperspace.ships.player:GetSystem(0); assert(s.lastUserPower == 0, 'lastUserPower ' .. s.lastUserPower)")
            out += "every-frame CheckForRepower: a lastUserPower write climbs at the next loop; shields refused a pair keep 0"
        }

        // ShipSystem::AddDamage (1.6.14 0x63ab30), and DamageOverTime's inline copy of it (0x63d990) that PartialDamage
        // runs, only lower healthState.first: the bars over the new maximum go at the next ship loop's CheckMaxPower
        // (engines on 4 bars still have 4 right after AddDamage(2) and 2 one frame later, the player's power still 4).
        if (HS.luaActive) run {
            val kestrel = fight(main, container, "PLAYER_SHIP_HARD")
            val p = kestrel.player
            val engines = p.engines!!
            p.purchasedReactorPower = 25
            engines.energyLevels = 4
            engines.powerLimitChanged()
            repeat(4) { engines.increasePower() }
            step(kestrel, 2)
            check(engines.powerSupplied == 4 && engines.targetPower == 4) { "engines before: ${engines.powerSupplied}/${engines.targetPower}" }
            lua("hs-systems-adddamage", "local e = Hyperspace.ships.player:GetSystem(1); e:AddDamage(2); " +
                "assert(e.healthState.first == 2, 'health ' .. e.healthState.first); " +
                "assert(e.powerState.first == 4 and e:GetEffectivePower() == 4, 'in the AddDamage call: ' .. e.powerState.first .. ' bars, effective ' .. e:GetEffectivePower())")
            step(kestrel, 1)
            check(engines.powerSupplied == 2 && engines.targetPower == 4) {
                "a frame after AddDamage(2): ${engines.powerSupplied} bars, player's power ${engines.targetPower}; want 2 and 4"
            }
            lua("hs-systems-partialdamage", "local e = Hyperspace.ships.player:GetSystem(1); assert(e:PartialDamage(1000), 'no bar of damage'); " +
                "assert(e.healthState.first == 1 and e.powerState.first == 2, 'in the PartialDamage call: health ' .. e.healthState.first .. ', ' .. e.powerState.first .. ' bars')")
            step(kestrel, 1)
            check(engines.powerSupplied == 1) { "a frame after PartialDamage: ${engines.powerSupplied} bars, want 1" }
            out += "Lua AddDamage and PartialDamage: the bars over the new maximum go at the next loop"
        }

        // ShipSystem::SetBonusPower's manning bar (0x63b180): a system with iActiveManned >= 1, bBoostable and no damage
        // counts bLevelBoostable (+0x1ad) as one bar more, in its test and in the player's power it sets. Only the sensors
        // and the doors have the flag, and they need no power, so a script has to set it on a powered system: the manned
        // engines on 2 bars of 4 then make 3 the player's power at once, and Hyperspace's every-frame CheckForRepower
        // climbs a bar a frame up to the level, the player's power one over it.
        // GetEffectivePower (0x63b750) counts the same bar:
        // 3 on 2 bars, 5 on 4, and 4 once the flag is cleared.
        if (HS.luaActive) run {
            val kestrel = fight(main, container, "PLAYER_SHIP_HARD")
            val p = kestrel.player
            val engines = p.engines!!
            p.purchasedReactorPower = 25
            engines.energyLevels = 4
            engines.powerLimitChanged()
            // to 2 bars without passing 0, so the crew member at the console keeps manning it
            repeat(4) { if (engines.powerSelected > 2) engines.decreasePower() else if (engines.powerSelected < 2) engines.increasePower() }
            step(kestrel, 2)
            check(engines.powerSupplied == 2 && engines.targetPower == 2) { "engines before: ${engines.powerSupplied}/${engines.targetPower}" }
            check(xyz.znix.xftl.hs.systems.HsSystemsLua.activeManned(engines) > 0) { "the engines are not manned: ${engines.room?.crew?.map { it.currentAction }}" }
            lua("hs-systems-levelboost", "local e = Hyperspace.ships.player:GetSystem(1); e.bLevelBoostable = true; e:SetBonusPower(0, 0); " +
                "assert(e.lastUserPower == 3 and e.powerState.first == 2, 'SetBonusPower(0, 0): lastUserPower ' .. e.lastUserPower .. ', ' .. e.powerState.first .. ' bars'); " +
                "assert(e:GetEffectivePower() == 3, 'GetEffectivePower on 2 bars with bLevelBoostable: ' .. e:GetEffectivePower() .. ', want 3')")
            step(kestrel, 4)
            check(engines.powerSupplied == 4 && engines.targetPower == 5) {
                "manned engines with bLevelBoostable, 4 frames on: ${engines.powerSupplied} bars, player's power ${engines.targetPower}; want 4 and 5"
            }
            lua("hs-systems-levelboost-eff", "local e = Hyperspace.ships.player:GetSystem(1); " +
                "assert(e:GetEffectivePower() == 5, 'GetEffectivePower on 4 bars with bLevelBoostable: ' .. e:GetEffectivePower() .. ', want 5')")
            lua("hs-systems-levelboost-off", "local e = Hyperspace.ships.player:GetSystem(1); e.bLevelBoostable = false; " +
                "assert(e:GetEffectivePower() == 4, 'GetEffectivePower once bLevelBoostable is cleared: ' .. e:GetEffectivePower() .. ', want 4')")
            out += "SetBonusPower's and GetEffectivePower's manning bar of a script's bLevelBoostable: the reactor climbs to the level"
        }

        // Hyperspace's WorldManager::CreateShip hook (CustomShips.cpp; Multiverse turns <enemyPreigniterFix> on): an AI
        // ship with WEAPON_PREIGNITE powers its weapons and pre-ignites them, and nothing takes that power off before its
        // AI runs, under a hostile="false" event too. MV's STARGROVE_HIGHWAYMAN_INITIAL (seed 7311, level 5), as in the
        // original: when the generator returns the ship, of its four weapons only the 0-power ION_INSTANT is on
        // (ShipManager::OnInit 0x4b1bf0 ends with one ShipManager::OnLoop, whose WeaponSystem::OnLoop bonus pass 0x6363a0
        // powers a weapon its share covers); all four are on (8 bars) and charged once the event has loaded.
        if (HS.luaActive) run {
            main.startDiagnosticGame("PLAYER_SHIP_HARD", Difficulty.EASY)
            repeat(60) { main.update(container, DT); dismiss(main) }
            check(HS.cfg().enemyPreigniterFix) { "Multiverse's enemyPreigniterFix is off" }
            check((main.currentState as InGameState).enemy == null) { "a ship at the start beacon" }
            lua("hs-systems-preigniter", "R34U_PRE = {}; " +
                "script.on_internal_event(Defines.InternalEvents.GENERATOR_CREATE_SHIP, function(name, sector, event, bp, ret) " +
                "if R34U_PRE == nil or R34U_PRE.seeded or name ~= 'MU_PIRATE_STARGROVE_HIGHWAYMAN' then return Defines.Chain.CONTINUE, sector, event, bp, ret end; " +
                "R34U_PRE.seeded = true; Hyperspace.setRandomSeed(7311); return Defines.Chain.CONTINUE, 5, event, bp, ret end); " +
                "script.on_internal_event(Defines.InternalEvents.GENERATOR_CREATE_SHIP_POST, function(name, sector, event, bp, ret) " +
                "if R34U_PRE ~= nil and R34U_PRE.post == nil and name == 'MU_PIRATE_STARGROVE_HIGHWAYMAN' then local ws = ret.weaponSystem.weapons; " +
                "R34U_PRE.post = ws:size(); local on = {}; for i = 0, ws:size() - 1 do on[#on + 1] = ws[i].blueprint.name .. ':' .. tostring(ws[i].powered) end; " +
                "R34U_PRE.on = table.concat(on, ',') end; " +
                "return Defines.Chain.CONTINUE end); " +
                "Hyperspace.CustomEventsParser.GetInstance():LoadEvent(Hyperspace.App.world, 'STARGROVE_HIGHWAYMAN_INITIAL', false, 7311); " +
                "local post, on = R34U_PRE.post, R34U_PRE.on; R34U_PRE = nil; assert(post == 4, 'weapons in the list at GENERATOR_CREATE_SHIP_POST: ' .. tostring(post)); " +
                "assert(on == 'ION_INSTANT:true,SHOTGUN_3:false,BEAM_2:false,ENERGY_2:false', 'powered at GENERATOR_CREATE_SHIP_POST: ' .. tostring(on))")
            val enemy = (main.currentState as InGameState).enemy ?: error("STARGROVE_HIGHWAYMAN_INITIAL made no ship")
            check(enemy.getAugmentValueOrNull(xyz.znix.xftl.augments.AugPreigniter.NAME) != null) { "the highwayman has no pre-igniter" }
            val weapons = enemy.hardpoints.mapNotNull { it.weapon }
            val desc = weapons.joinToString { "${it.type.name} on=${it.isPowered} ${it.timeCharged}/${it.chargeTime}" }
            check(weapons.size == 4 && weapons.all { it.isPowered }) { "a weapon of the new highwayman off: $desc" }
            check(weapons.all { it.timeCharged >= it.chargeTime }) { "a weapon not charged: $desc" }
            check(enemy.weapons!!.powerSupplied == 8) { "weapon bars ${enemy.weapons!!.powerSupplied}, want 8: $desc" }
            out += "AI pre-igniter under a hostile=\"false\" event: the weapons the CreateShip hook powered stay on and charged"
        }

        // An event's fixed-blueprint ship goes through the same ShipManager::OnInit (0x4b1bf0) as a generated one:
        // WorldManager::CreateShip (0x6149c0) calls CompleteShip::OnInit (0x4081e0), whose OnInit ends with one
        // ShipManager::OnLoop. Its WeaponSystem::OnLoop bonus pass (0x6363a0) powers the blueprint's 0-power weapons and
        // Hyperspace's SHIP_LOOP fires (InternalEvents.cpp, after the original), before CreateShip draws the escape and
        // surrender thresholds and AddShip (0x613d00) makes the ship the opponent, so Global::GetShipManager(1) is still
        // nil (the generated path's loop powers ION_INSTANT). MV's MT_BOSS_SLUG_CHAOS (ION_INSTANT and
        // BEAM_FIRE_INSTANT first, no pre-igniter) built from its blueprint: the first SHIP_LOOP sees both on and no
        // enemy yet.
        if (HS.luaActive) run {
            main.startDiagnosticGame("PLAYER_SHIP_HARD", Difficulty.EASY)
            repeat(60) { main.update(container, DT); dismiss(main) }
            val state = main.currentState as InGameState
            check(state.enemy == null) { "a ship at the start beacon" }
            lua("hs-systems-fixedloop", "R34U_FIX = {}; " +
                "script.on_internal_event(Defines.InternalEvents.SHIP_LOOP, function(ship) " +
                "if R34U_FIX == nil or R34U_FIX.first ~= nil or ship.iShipId ~= 1 or ship.myBlueprint.blueprintName ~= 'MT_BOSS_SLUG_CHAOS' then return end; " +
                "local ws = ship.weaponSystem.weapons; local on = {}; for i = 0, ws:size() - 1 do on[#on + 1] = ws[i].blueprint.name .. ':' .. tostring(ws[i].powered) end; " +
                "R34U_FIX.first = table.concat(on, ',') .. '|' .. tostring(Hyperspace.ships.enemy == nil) end)")
            val spec = xyz.znix.xftl.shipgen.EnemyShipSpec(org.jdom2.Element("ship").setAttribute("name", "R34U_FIXED")
                .setAttribute("blueprint", "MT_BOSS_SLUG_CHAOS"), state.blueprintManager, state.eventManager)
            check(spec.fixedBlueprint) { "R34U_FIXED is not a fixed blueprint" }
            state.debugSpawnShip(spec, Difficulty.NORMAL, 4, 71)
            val enemy = state.enemy ?: error("MT_BOSS_SLUG_CHAOS made no ship")
            val desc = enemy.hardpoints.mapNotNull { it.weapon }.joinToString { "${it.type.name} on=${it.isPowered}" }
            lua("hs-systems-fixedloop-first", "local f = R34U_FIX.first; R34U_FIX = nil; " +
                "assert(f == 'ION_INSTANT:true,BEAM_FIRE_INSTANT:true,BEAM_ADAPT_2:false,SHOTGUN_4:false|true', 'the fixed ship\\'s first SHIP_LOOP: ' .. tostring(f))")
            check(listOf("ION_INSTANT", "BEAM_FIRE_INSTANT").all { n -> enemy.hardpoints.any { it.weapon?.type?.name == n && it.weapon?.isPowered == true } }) {
                "a 0-power weapon of the fixed MT_BOSS_SLUG_CHAOS off once made: $desc"
            }
            out += "a fixed-blueprint ship's OnInit loop: SHIP_LOOP before it is the enemy, its 0-power weapons on"
        }

        return "PASS hs-systems units: " + out.joinToString("; ")
    }

    /**
     * `round2`: store system replacement (a medbay bought over the clonebay takes its level, the per-ship limit),
     * temporal sold in stores, door lockdown shards under dilation (and saved), the targetable artillery (beam on
     * PLAYER_SHIP_FED, flak on PLAYER_SHIP_FED_3) and, with Lua, the SystemBox events.
     */
    private fun round2(main: MainGame, container: GameContainer, out: ArrayList<String>): String {
        // store replacement: a medbay replaces the clonebay and takes its level (dualMedical off in MV)
        run {
            var state = fight(main, container, "PLAYER_SHIP_KESTREL_3"); var player = state.player
            val cb = player.clonebay ?: error("PLAYER_SHIP_KESTREL_3 has no clonebay")
            val slot = player.systemSlots.firstOrNull { it.system.name == "medbay" && !it.isInstalled }
                ?: error("no medbay slot: ${player.systemSlots.map { it.system.name + "/" + it.isInstalled }}")
            check(!HS.cfg().dualMedical) { "dualMedical on" }
            cb.energyLevels = 2; cb.powerLimitChanged()
            check(HsSystemInstall.willReplace(player, "medbay") === cb) { "medbay does not replace the clonebay" }
            check(HsSystemInstall.canFit(player, slot)) { "replacing medbay does not fit" }
            val med = HsSystemInstall.install(player, slot) ?: error("install returned null")
            check(player.clonebay == null && player.medbay === med && med.energyLevels == 2) { "after install: clonebay ${player.clonebay} medbay ${player.medbay?.energyLevels}" }
            main.loadSavedGame(BrowserXml.parse(BrowserXml.write(state.saveGameState())))
            state = main.currentState as InGameState; player = state.player
            check(player.clonebay == null && player.medbay?.energyLevels == 2) { "after load: clonebay ${player.clonebay} medbay ${player.medbay?.energyLevels}" }
            out += "medbay over clonebay keeps level 2 (saved)"
            // per-ship limit: a ship at its systemLimit cannot fit a new, non-replacing main system
            val def = xyz.znix.xftl.hs.ship.HsShips.def(player.type.name)
            val free = player.systemSlots.firstOrNull { !it.isInstalled && it.system.info?.isSubSystem != true &&
                HsSystemInstall.willReplace(player, it.system.name) == null }
            if (free != null) {
                val fits = HsSystemInstall.canFit(player, free)
                check(fits == (player.mainSystems.size < def.systemLimit)) { "canFit ${free.system.name} = $fits with ${player.mainSystems.size}/${def.systemLimit}" }
                out += "limit ${player.mainSystems.size}/${def.systemLimit}: ${free.system.name} fits $fits"
            }
        }

        // temporal in stores
        val hook = xyz.znix.xftl.hs.ship.HsStores.customSystemSupported ?: error("HsStores.customSystemSupported not set")
        check(hook("temporal") && !hook("nosuchsystem")) { "customSystemSupported" }
        out += "stores sell temporal"

        // door lockdown under dilation: a shard ticks at its locking room's factor
        run {
            var state = fight(main, container, "PLAYER_SHIP_KESTREL_3"); var player = state.player
            val door = player.doors.firstOrNull { it.left != null && it.right != null } ?: error("no inner door")
            val a = door.left!!
            HsTemporal.roomState(a).timeDilation = 2
            check(HsTemporal.factor(a) == 4f && HsTemporal.factor(door.right) == 1f) { "factors ${HsTemporal.factor(a)} ${HsTemporal.factor(door.right)}" }
            door.lockdown(a)
            step(state, 20) // 1 s at x4
            check(near(door.lockdownTimer, 8f, 0.11f)) { "dilated shard ${door.lockdownTimer}" }
            door.lockdown(door.right)
            step(state, 20)
            check(near(door.lockdownTimer, 11f, 0.11f)) { "two shards: ${door.lockdownTimer}" }
            main.loadSavedGame(BrowserXml.parse(BrowserXml.write(state.saveGameState())))
            state = main.currentState as InGameState; player = state.player
            val d2 = player.doors.first { it.position == door.position }
            check(near(d2.lockdownTimer, 11f, 0.11f)) { "after load ${d2.lockdownTimer}" }
            step(state, 20 * 11 + 4)
            check(d2.lockdownTimer <= 0f) { "lockdown not over: ${d2.lockdownTimer}" }
            out += "lockdown shards 12 s at x4 / x1, saved"
        }

        // crew repair in a dilated room (a recorded run of the original shows the same on the MV Kestrel)
        run {
            val state = fight(main, container, "PLAYER_SHIP_MVKESTREL"); val player = state.player
            val w = player.weapons ?: error("no weapons")
            val room = w.room!!
            check(player.crew.any { it.room === room }) { "nobody in the weapons room" }
            fun rate(): Float {
                if (!w.damaged) w.dealDamage(1, 0)
                step(state, 4)
                val a = w.repairProgress
                step(state, 10)
                return (w.repairProgress - a) / (10 * DT)
            }
            val r0 = rate()
            HsTemporal.roomState(room).timeDilation = 2
            val r2 = rate()
            HsTemporal.roomState(room).timeDilation = -2
            val rm = rate()
            HsTemporal.roomState(room).timeDilation = 0
            check(r0 > 0f && near(r2 / r0, 4f, 0.05f) && near(rm / r0, xyz.znix.xftl.hs.systems.HsSystems.dilationStrength(-2), 0.01f)) { "repair rates $r0 $r2 $rm" }
            fun r(v: Float) = Math.round(v * 10000f) / 10000f
            out += "crew repair ${r(r0)}/s (x${r(r2 / r0)} at +2, x${r(rm / r0)} at -2)"
        }

        // targetable artillery: beam (FED) and flak (FED_3)
        for (ship in listOf("PLAYER_SHIP_FED", "PLAYER_SHIP_FED_3")) {
            val state = fight(main, container, ship); val player = state.player
            val art = player.systems.filterIsInstance<Artillery>().firstOrNull() ?: error("$ship has no artillery")
            val w = art.browserWeapon
            repeat(art.energyLevels) { art.increasePower() }
            check(!HsArtillery.manual(player)) { "$ship manual without the augment" }
            player.augments.clear(); player.cargoUpdated()
            player.addBlueprint(state.blueprintManager[HsArtillery.AUGMENT] as xyz.znix.xftl.Blueprint, true)
            check(HsArtillery.manual(player)) { "$ship not manual with ARTILLERY_ORDER" }
            check(state.isEnemyHostile) { "enemy not hostile" }
            var n = 0
            while (!w.isCurrentCharged && n < 2000) { step(state, 1); n++ }
            check(w.isCurrentCharged) { "$ship artillery never charged (${w.timeCharged}/${w.chargeTime}, power ${art.powerSupplied})" }
            step(state, 40)
            check(w.isCurrentCharged) { "$ship artillery fired without an aim" }
            val enemy = state.enemy ?: error("no enemy")
            val room = enemy.rooms.first()
            fun aimAt(): SelectedTarget = when (w) {
                is BeamBlueprint.BeamInstance -> xyz.znix.xftl.hs.weapons.HsWeapons.pinpointAim(w, room, -1, null)
                is IRoomTargetingWeapon -> SelectedTarget.RoomAim(room, w, -1)
                else -> error("weapon $w")
            }
            closeWindows(main, container, state)
            val windowOpen = state.shipUI.diagnosticWindow
            if (!state.shipUI.isWindowOpen) {
                state.shipUI.hsArmArtillery(art)
                check(state.shipUI.hsArmedArtillery() === art) { "arming (click ${state.clickEvent})" }
                out += "armed through the button path"
            } else out += "arming not checked (window $windowOpen open)"
            state.clickEvent = null
            player.weapons?.setAutofire(false)
            HsArtillery.setAim(art, aimAt())
            step(state, 2)
            check(!w.isCurrentCharged && HsArtillery.aim(art) == null) { "$ship aimed shot: charged ${w.isCurrentCharged} aim ${HsArtillery.aim(art)}" }
            player.weapons?.setAutofire(true)
            HsArtillery.setAim(art, aimAt())
            n = 0
            while (!w.isCurrentCharged && n < 2000) { enemy.health = enemy.maxHealth; step(state, 1); n++ }
            enemy.health = enemy.maxHealth
            step(state, 2)
            check(!w.isCurrentCharged && HsArtillery.aim(art) != null) { "$ship autofire shot: charged ${w.isCurrentCharged} aim ${HsArtillery.aim(art)} hostile ${state.isEnemyHostile}" }
            art.onJump()
            check(HsArtillery.aim(art) == null) { "aim survived the jump" }
            out += "$ship ${w.type.name}: waits charged, fires at the aim, autofire keeps it, jump clears"
        }

        // SystemBox Lua events
        if (HS.luaActive) {
            val state = fight(main, container, "PLAYER_SHIP_KESTREL_3"); val player = state.player
            lua("hs-systems-box-reg", """
hss_on = true; hss_moves = {}; hss_built = 0
script.on_internal_event(Defines.InternalEvents.CONSTRUCT_SYSTEM_BOX, function(box) if hss_on then hss_built = hss_built + 1 end end)
script.on_internal_event(Defines.InternalEvents.SYSTEM_BOX_MOUSE_MOVE, function(box, x, y)
  if hss_on and box.bPlayerUI then hss_moves[box.pSystem.iSystemType] = {box.location.x, box.location.y, x, y} end
end)
script.on_internal_event(Defines.InternalEvents.SYSTEM_BOX_KEY_DOWN, function(box, key, shift)
  if hss_on and box.pSystem.iSystemType == 1 then hss_key = key; return Defines.Chain.PREEMPT end
end)
""")
            closeWindows(main, container, state)
            check(!state.shipUI.isWindowOpen) { "window ${state.shipUI.diagnosticWindow} stays open (event ${state.shipUI.diagnosticDialogue?.hsOpenEvent}, options ${state.shipUI.diagnosticDialogue?.optionCount})" }
            state.shipUI.updateButtons()
            BrowserEngine.render()
            state.shipUI.updateUI(100, 600, ConstPoint(0, 0))
            val first = player.mainSystems.first()
            val box = HsSystemBox.existing(first) ?: error("no box for ${first.codename}")
            check(box.location.x == 58 && box.location.y == 269) { "first box location ${box.location.x},${box.location.y}" }
            lua("hs-systems-box-check", """
assert(hss_built > 0, 'CONSTRUCT_SYSTEM_BOX not fired')
local m = hss_moves[${nativeSystemId(first)}]
assert(m ~= nil, 'no SYSTEM_BOX_MOUSE_MOVE for the first box')
assert(m[1] == 58 and m[2] == 269, 'location ' .. m[1] .. ',' .. m[2])
assert(m[3] == 100 - 58 and m[4] == 600 - 651, 'relative ' .. m[3] .. ',' .. m[4])
""")
            val engines = player.engines ?: error("no engines")
            val before = engines.powerSelected
            if (before < engines.undamagedEnergy) {
                val hk = state.hotkeyManager.byID["sys_power_engines"] ?: error("no engines hotkey")
                state.shipUI.hotkeyPressed(hk, container.input)
                check(engines.powerSelected == before) { "pre-empted engines key changed power $before -> ${engines.powerSelected}" }
                lua("hs-systems-box-key", "assert(hss_key == string.byte('s'), 'key ' .. tostring(hss_key))")
                out += "SYSTEM_BOX_KEY_DOWN pre-empts the engines hotkey"
            }
            lua("hs-systems-box-off", "hss_on = false")
            out += "CONSTRUCT_SYSTEM_BOX, SYSTEM_BOX_MOUSE_MOVE location (58,269), relative mouse"
        } else out += "SKIP SystemBox (no Lua runtime)"

        return "PASS hs-systems round2: " + out.joinToString("; ")
    }

    /**
     * `round3`: the HS oxygen environment (a breach drains 8 %/s; CALCULATE_LEAK_MODIFIER -1 turns it into a source;
     * a drained room ends the frame below 0 like FTL's) and, with Lua, Shields:CollisionReal.
     */
    private fun round3(main: MainGame, container: GameContainer, out: ArrayList<String>): String {
        val state = fight(main, container, "PLAYER_SHIP_MVKESTREL"); val player = state.player
        val room = player.rooms.firstOrNull { r -> r.crew.isEmpty() && r.doors.none { it.open } } ?: error("no empty closed room")
        room.oxygen = 0.5f
        room.spawnBreachAt(0)
        step(state, 1)
        val mod0 = xyz.znix.xftl.hs.systems.HsOxygen.leakModifier(player)
        val refill = player.oxygen?.refillRate?.minus(xyz.znix.xftl.systems.Oxygen.ROOM_DRAIN_RATE) ?: 0f
        fun rate(): Float { room.oxygen = 0.5f; val o0 = room.oxygen; step(state, 20); return room.oxygen - o0 }
        val r0 = rate()
        check(near(r0, -0.08f * mod0 + refill, 0.004f)) { "breach change ${r0}/s with leak modifier $mod0 (refill $refill)" }
        out += "breach ${Math.round(r0 * 1000) / 10f} %/s net at leak modifier $mod0 (MV atmosphere beacon: -1)"
        if (HS.luaActive) {
            lua("hs-systems-leak", "hss_leak = true script.on_internal_event(Defines.InternalEvents.CALCULATE_LEAK_MODIFIER, function(ship, mod) if hss_leak then return Defines.Chain.CONTINUE, hss_force or mod * 3 end end)")
            val r3 = rate()
            val mod3 = xyz.znix.xftl.hs.systems.HsOxygen.leakModifier(player)
            check(mod3 == mod0 * 3 && near(r3, -0.08f * mod3 + refill, 0.006f)) { "leak modifier $mod3: ${r3}/s" }
            out += "CALCULATE_LEAK_MODIFIER x3 -> $mod3: ${Math.round(r3 * 1000) / 10f} %/s"
            lua("hs-systems-leak-off", "hss_leak = false")
        }
        // a drained room with a leak: refill clamps, the drain leaves it below 0 every other frame (FTL)
        if (HS.luaActive || mod0 > 0f) {
            if (HS.luaActive) lua("hs-systems-leak-on", "hss_leak = true hss_force = 1")
            room.oxygen = 0f
            var minO = 1f
            repeat(10) { step(state, 1); minO = minOf(minO, room.oxygen) }
            if (HS.luaActive) lua("hs-systems-leak-off2", "hss_leak = false hss_force = nil")
            check(minO < 0f && minO > -0.01f) { "drained room minimum $minO" }
            out += "drained room dips to ${minO * 100f}"
        }
        room.breaches.indices.forEach { room.breaches[it] = null }

        if (HS.luaActive) {
            val shields = player.shields ?: error("no shields")
            shields.instantCharge()
            val before = shields.activeShields
            lua("hs-systems-collision", """
local sm = Hyperspace.ships(0)
local r = sm.shieldSystem:CollisionReal(100, 100, Hyperspace.Damage(), true)
assert(r.collision_type == 2, 'collision type ' .. tostring(r.collision_type))
""")
            check(shields.activeShields == before) { "zero-damage CollisionReal took a layer: $before -> ${shields.activeShields}" }
            out += "Shields:CollisionReal zero damage: type 2, layers kept ($before)"
        }
        return "PASS hs-systems round3: " + out.joinToString("; ")
    }
}
