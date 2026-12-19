package ftl.browser

import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.RealSoundManager
import xyz.znix.xftl.game.SaveProfile
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.hangar.SelectShipState
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.lua.HsLua
import xyz.znix.xftl.hs.render.HsMoreInfo
import xyz.znix.xftl.hs.systems.HsSystemBox
import xyz.znix.xftl.hs.systems.HsSystemsLua
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input
import xyz.znix.xftl.systems.BackupBattery

/**
 * The hangar's keys with one ship, its reactor box, its
 * ShipManager under the boxes, and the battery after an ion hit.
 *
 * Hyperspace's ShipBuilder::OnKeyDown (CustomShipSelect.cpp 3860-3910) calls CycleShipNext/Previous for Right and Left
 * whatever the next ship is, and for a ship of the original's list they end in the original SwitchShip, which builds the
 * shown ship again: new crew names, new boxes (natively, Hyperspace with the Kestrel: a ShipManager, eight
 * systems, three crew and eight boxes for each of Right and Left; Up, Down, the arrows and the layout buttons build
 * none). The original's OnKeyDown (1.6.14 0x4f1bd0) switches only to another ship (natively the names stay).
 * With one custom ship (Multiverse's first start) Hyperspace's CycleShipNext destroys the shown ShipManager before
 * CustomShipSelect::SwitchShip returns for that ship, and the original runs no frame after it (natively); the
 * port keeps the ship.
 *
 * Hyperspace's reactor box in the hangar follows showReactor, false in hyperspace.xml, until CommandGui::OnLoop's
 * altMode applies it in flight (MoreInfoButton.cpp): natively there is none in the hangar it opens on and one in the
 * hangar after a run.
 *
 * ShipBuilder::CreateSystemBoxes gives each box the hangar ShipManager's system, and Global::GetShipManager answers that
 * ship for every id but 1 while the hangar is open (Global.cpp): in the original the boxes' ship is the hangar's
 * Kestrel, ship 0, with 3 crew and no enemy, shields 2 of 2, engines 1 of 2, weapons 0 of 3; under Multiverse
 * Kestrel A's eight boxes come first, then its own Kestrel's.
 *
 * BatterySystem::OnLoop (1.6.14 0x62e750) stops a battery that no longer functions, and its start (0x62e410), which the
 * enemy's AI calls every frame, turns a running one on again once it is not locked: natively, a level 1 battery
 * hit by an ion is off the next frame (lock lifted in a safe place); a level 2 one runs through the ion at
 * half power, the player's key after it leaves the 30 s as they were, and the enemy's battery
 * is locked again when its ion wears off and runs 30 s from then.
 *
 * A. hangar keys: Right and Left build the shown ship again in Hyperspace (names, boxes), not in the original, and keep
 *    a custom ship that is the only one; Up and Down with one layout build nothing.
 * B. hangar ship: the boxes' pSystem on the hangar's ship, ships.player that ship, ships.enemy nil.
 * C. reactor box: none in a fresh hangar (Hyperspace), one after flight.
 * D. battery: a level 1 battery hit by an ion stops; a level 2 one is restarted by the start the AI calls, not by the
 *    key; a broken one is not started.
 */
internal object GameplayParityR34Fire13Checks {
    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val stream = BrowserRandom.nativeStream
        BrowserRandom.restore("3442")
        NativeRandom.restore("3442")
        BrowserRandom.nativeStream = false
        val touchWas = TouchMode.enabled
        val viewWas = BrowserEngine.diagnosticView()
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
            TouchMode.enabled = false
            BrowserEngine.viewSize(1280, 720)
            case("battery") { battery(main, container) }
            case("hangar keys") { hangarKeys(main, container) }
            if (HS.active) case("reactor box") { reactor(main, container) }
            if (HS.luaActive) case("hangar ship") { hangarShip(main, container) }
            else results += "no Hyperspace Lua: no hangar ship"
        } finally {
            TouchMode.enabled = touchWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserRandom.nativeStream = stream
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "hangar and battery ok: " + results.joinToString("; ")
    }

    /** The frame step these checks run at: 50125 / 3e6 s (about 1/60 s). */
    private const val CAPTURE_STEP = 50125f / 3000000f

    private fun move(x: Int, y: Int) = BrowserEngine.diagnosticMouse(x, y, 0, 0)

    private fun frames(main: MainGame, container: GameContainer, n: Int) {
        val graphics = BrowserEngine.diagnosticGraphics()
        repeat(n) {
            BrowserEngine.step(CAPTURE_STEP)
            main.render(container, graphics)
            xyz.znix.xftl.rendering.DrawQueue.drain()
        }
    }

    /** [key] pressed in one frame and let go in the next. */
    private fun press(main: MainGame, container: GameContainer, key: Int, char: Int = 0) {
        BrowserEngine.key(key, char, true)
        frames(main, container, 1)
        BrowserEngine.key(key, char, false)
        frames(main, container, 1)
    }

    // ---- D: the battery ----------------------------------------------------------------------------------------------

    private fun battery(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, "PLAYER_SHIP_HARD")
        state.debugFlags.noEnemyFire.set = true
        state.debugFlags.noCrewDamage.set = true
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        val ship = state.player
        if (HS.luaActive) {
            if (ship.backupBattery == null) xyz.znix.xftl.hs.lua.LuaAdaptersWP5Ship.luaAddSystem(ship, 12)
        } else if (ship.backupBattery == null) {
            ship.systemSlots.firstOrNull { it.system.type == "battery" }?.let { it.room.setSystem(it) }
        }
        ship.purchasedReactorPower = maxOf(ship.purchasedReactorPower, 25)
        ship.updateAvailablePower()
        state.shipUI.updateButtons()
        state.setRenderingDeltaTime(CAPTURE_STEP)
        move(1000, 300)
        frames(main, container, 3)
        val battery = ship.backupBattery ?: return "battery: no battery slot on this ship"
        val sounds = main.gameContent.sounds as? RealSoundManager
        val played = ArrayList<String>()
        sounds?.traceSink = { kind, name -> if (kind == "play" && name.startsWith("battery")) played += name }
        try {
            // a level 1 battery hit by an ion: off the next frame, as at its end (as natively)
            press(main, container, Input.KEY_B, 'b'.code)
            check(battery.timeRemaining != null && HsSystemsLua.lockCount(battery) == -1) { "fixture: the battery key did not start it" }
            played.clear()
            battery.dealDamage(0, 1)
            frames(main, container, 2)
            check(battery.timeRemaining == null && battery.contributedPower == 0) {
                "a level 1 battery hit by an ion: on ${battery.timeRemaining != null}, power ${battery.contributedPower}; " +
                    "BatterySystem::OnLoop (0x62e750) stops a battery that no longer functions (off the next frame)"
            }
            check(sounds == null || played == listOf("batteryStop")) { "the ion's stop played $played; the stop plays batteryStop (0x62e410)" }
            frames(main, container, 2)
            check(HsSystemsLua.lockCount(battery) == 0) {
                "after the ion's stop in a safe place: lock ${HsSystemsLua.lockCount(battery)}; ShipManager::SetSafe lifts it (lock 0)"
            }

            // a level 2 battery: through the ion at half power, not restarted by the key, restarted by the start
            battery.energyLevels = 2
            ship.updateAvailablePower()
            frames(main, container, 2)
            press(main, container, Input.KEY_B, 'b'.code)
            check(battery.timeRemaining != null && battery.contributedPower == 4) {
                "fixture: the level 2 battery on ${battery.timeRemaining != null}, power ${battery.contributedPower}"
            }
            frames(main, container, 20)
            battery.dealDamage(0, 1)
            val ionPower = battery.contributedPower
            frames(main, container, 4)
            check(battery.timeRemaining != null && ionPower == 2 && battery.contributedPower == 4 && HsSystemsLua.lockCount(battery) == 0) {
                "a level 2 battery hit by an ion: on ${battery.timeRemaining != null}, power $ionPower then ${battery.contributedPower}, " +
                    "lock ${HsSystemsLua.lockCount(battery)}; the original keeps it on, 2 then 4, lock 0"
            }
            played.clear()
            val left = battery.timeRemaining!!
            press(main, container, Input.KEY_B, 'b'.code)
            val afterKey = battery.timeRemaining ?: -1f
            check(afterKey >= 0f && afterKey < left && HsSystemsLua.lockCount(battery) == 0 && played.isEmpty()) {
                "the battery key while it runs unlocked: ${left}s left, then $afterKey, lock ${HsSystemsLua.lockCount(battery)}, $played; " +
                    "its button is off while it runs (BatteryBox::OnRender 0x4bb860; the first 30 s kept)"
            }
            battery.startBattery()
            check(battery.timeRemaining == 30f && HsSystemsLua.lockCount(battery) == -1 && battery.contributedPower == 4 && played.isEmpty()) {
                "the start the AI calls (0x62e410) on the running, unlocked battery: ${battery.timeRemaining}s, lock " +
                    "${HsSystemsLua.lockCount(battery)}, power ${battery.contributedPower}, $played; the original starts the 30 s again, " +
                    "LockSystem(-1), no batteryStart (the enemy's -1 again and off 30 s later)"
            }

            // a broken battery: neither the key nor the start turns it on
            battery.onJump()
            frames(main, container, 2)
            battery.addDamage(battery.energyLevels)
            frames(main, container, 2)
            played.clear()
            press(main, container, Input.KEY_B, 'b'.code)
            battery.startBattery()
            frames(main, container, 1)
            check(battery.timeRemaining == null && played.isEmpty()) {
                "a broken battery after its key and the start: on ${battery.timeRemaining != null}, $played; the original's start " +
                    "turns on only a battery that functions (0x62e410)"
            }
            battery.addDamage(-battery.energyLevels)
        } finally {
            sounds?.traceSink = null
        }
        return "battery: an ion stops a level 1 battery, the AI's start restarts a level 2 one, the key does not, a broken one stays off"
    }

    // ---- A: hangar keys ----------------------------------------------------------------------------------------------

    /** The profile of a first start (only the Kestrel unlocked) while [block] runs. */
    private fun <T> firstProfile(main: MainGame, block: () -> T): T {
        val saved = main.profile.save()
        main.profile.load(SaveProfile.createBlank().save())
        try {
            return block()
        } finally {
            main.profile.load(saved)
        }
    }

    private fun hangarKeys(main: MainGame, container: GameContainer): String = firstProfile(main) {
        val hangar = SelectShipState(main.gameContent.datafile, main)
        main.setCurrentState(hangar)
        move(640, 450)
        frames(main, container, 2)
        fun names() = hangar.hangarPresentation.crew.map { it.name }
        if (HS.active && xyz.znix.xftl.hs.ship.HsShips.hideFirstPage) {
            // the one custom ship unlocked: Hyperspace's CycleShipNext/Previous destroy the shown ShipManager and
            // CustomShipSelect::SwitchShip returns for the ship already shown, so the original goes on with a destroyed
            // ship (natively, Multiverse: no frame after Right); the port keeps the ship as it is
            val id = hangar.selectedShipId
            for ((key, label) in listOf(Input.KEY_RIGHT to "Right", Input.KEY_LEFT to "Left")) {
                val names = names()
                press(main, container, key)
                check(hangar.selectedShipId == id && names() == names) {
                    "$label with the one custom ship $id: ${hangar.selectedShipId}, names $names -> ${names()}; kept"
                }
            }
            return@firstProfile "hangar keys: Right and Left with the one custom ship keep it"
        }
        check(hangar.selectedShipId == "PLAYER_SHIP_HARD") { "fixture: the hangar opened on ${hangar.selectedShipId}" }
        val rebuilds = HS.active
        val out = ArrayList<String>()
        for ((key, label) in listOf(Input.KEY_RIGHT to "Right", Input.KEY_LEFT to "Left")) {
            val names = names()
            val box = HsSystemBox.hangarBox(0)
            press(main, container, key)
            val after = names()
            val boxAfter = HsSystemBox.hangarBox(0)
            check(hangar.selectedShipId == "PLAYER_SHIP_HARD") { "$label with one ship: ${hangar.selectedShipId} shown" }
            if (rebuilds) {
                check(after != names && (!HS.luaActive || (box != null && boxAfter != null && boxAfter !== box))) {
                    "$label with only the Kestrel: names $names -> $after, boxes rebuilt ${boxAfter !== box}; Hyperspace's " +
                        "CycleShipNext/Previous end in SwitchShip, which builds it again (new names, eight new boxes)"
                }
            } else {
                check(after == names) {
                    "$label with only the Kestrel: names $names -> $after; the original's OnKeyDown (0x4f1bd0) switches only to " +
                        "another ship (the names stay)"
                }
            }
            out += label
        }
        for ((key, label) in listOf(Input.KEY_UP to "Up", Input.KEY_DOWN to "Down")) {
            val names = names()
            press(main, container, key)
            check(names() == names && hangar.selectedShipId == "PLAYER_SHIP_HARD") {
                "$label with one layout: names $names -> ${names()}, ${hangar.selectedShipId}; CycleTypeNext (0x4f1ab0) and the Down " +
                    "loop switch only to another layout (nothing changes)"
            }
        }
        "hangar keys: Right and Left with one ship ${if (rebuilds) "build it again" else "do nothing"}, Up and Down nothing"
    }

    // ---- C: reactor box ----------------------------------------------------------------------------------------------

    private fun reactorDraws(main: MainGame, container: GameContainer): Int {
        val hangar = SelectShipState(main.gameContent.datafile, main)
        main.setCurrentState(hangar)
        move(640, 450)
        val graphics = BrowserEngine.diagnosticGraphics()
        val icon = hangar.getImg("img/icons/s_reactor_green1.png")
        fun same(a: Image, b: Image) = a.texture === b.texture && a.textureOffsetX == b.textureOffsetX && a.textureOffsetY == b.textureOffsetY
        var n = 0
        graphics.diagnosticDrawLog = { image, _ -> if (same(image, icon)) n++ }
        try {
            BrowserEngine.step(CAPTURE_STEP)
            main.render(container, graphics)
            xyz.znix.xftl.rendering.DrawQueue.drain()
        } finally {
            graphics.diagnosticDrawLog = null
        }
        return n
    }

    private fun reactor(main: MainGame, container: GameContainer): String {
        val was = HsMoreInfo.applied
        val altMode = xyz.znix.xftl.hs.render.HsOverlay.altMode
        val altModeChanged = xyz.znix.xftl.hs.render.HsOverlay.altModeChanged
        try {
            // as at a start (HS.init): the mode on and not yet applied
            HsMoreInfo.reset()
            val configured = HsMoreInfo.showReactor()
            val fresh = reactorDraws(main, container)
            check(fresh == if (configured) 1 else 0) {
                "a fresh hangar draws the reactor box $fresh times, showReactor $configured; it follows hyperspace.xml's showReactor " +
                    "until a flight frame applies altMode (none with the default false)"
            }
            val state = BrowserGameplayParityDiagnostics.fresh(main, container, "PLAYER_SHIP_HARD")
            state.setRenderingDeltaTime(CAPTURE_STEP)
            frames(main, container, 2)
            val after = reactorDraws(main, container)
            check(after == 1) {
                "the hangar after flight draws the reactor box $after times; CommandGui::OnLoop's altMode shows it, as " +
                    "in the original"
            }
            return "reactor box: ${if (configured) "shown" else "none"} in a fresh hangar (showReactor $configured), shown after flight"
        } finally {
            HsMoreInfo.applied = was
            xyz.znix.xftl.hs.render.HsOverlay.altMode = altMode
            xyz.znix.xftl.hs.render.HsOverlay.altModeChanged = altModeChanged
        }
    }

    // ---- B: the hangar's ship ----------------------------------------------------------------------------------------

    private fun lua(code: String) {
        HsLua.runString("hangar-ship-check", code)?.let { error("lua: $it") }
    }

    /** Per hangar box: type, shipObj id, GetEffectivePower, powerState, healthState, ships.player's name and crew, no enemy. */
    private fun register() = lua("""
if not hsbox_reg then
  hsbox_reg = true
  hsbox = { on = false, log = {} }
  local function g(f) local ok, v = pcall(f); if ok then return tostring(v) else return 'ERR' end end
  script.on_internal_event(Defines.InternalEvents.CONSTRUCT_SYSTEM_BOX, function(b)
    if not hsbox.on or b.bPlayerUI then return end
    local s = b.pSystem
    hsbox.log[#hsbox.log + 1] = table.concat({
      g(function() return s.iSystemType end),
      g(function() return s._shipObj.iShipId end),
      g(function() return s:GetEffectivePower() end),
      g(function() return s.powerState.first .. '/' .. s.powerState.second end),
      g(function() return s.healthState.first .. '/' .. s.healthState.second end),
      g(function() return Hyperspace.ships(s._shipObj.iShipId):GetSystem(s.iSystemType).roomId == s.roomId end),
      g(function() return Hyperspace.ships.player.myBlueprint.blueprintName end),
      g(function() return Hyperspace.ships.player.vCrewList:size() end),
      g(function() return Hyperspace.ships.enemy == nil end),
    }, ' ') .. ' | ' .. g(function() return s.iActiveManned end) .. ' ' .. g(function() return s.computerLevel end)
  end)
end
""")

    /** The Kestrel's eight hangar boxes as the original shows them (type: id, eff, power, health); 3 crew. */
    private val KESTREL = linkedMapOf(
        0 to "0 2 2/2 2/2", 1 to "0 1 1/2 2/2", 2 to "0 1 1/1 1/1", 3 to "0 0 0/3 3/3",
        5 to "0 1 1/1 1/1", 6 to "0 1 1/1 1/1", 7 to "0 1 1/1 1/1", 8 to "0 1 1/1 1/1",
    )

    /** Natively (Multiverse): its Kestrel's boxes, piloting at 2. */
    private val MV_KESTREL = LinkedHashMap(KESTREL).apply { put(6, "0 2 2/2 2/2") }

    private fun rows(bp: String, boxes: Map<Int, String>) = boxes.map { (type, v) -> "$type $v true $bp 3 true" }

    private fun hangarShip(main: MainGame, container: GameContainer): String = firstProfile(main) {
        register()
        lua("hsbox.log = {}; hsbox.on = true")
        val rows = ArrayList<String>()
        try {
            // the hangar the menu opens (ShipBuilder::Open)
            main.switchToShipSelect()
            val hangar = main.currentState as SelectShipState
            move(640, 450)
            frames(main, container, 2)
            // Multiverse (hideFirstShipPage): Open builds Kestrel A, then its first custom ship (natively 16 boxes)
            val want = when (hangar.selectedShipId) {
                "PLAYER_SHIP_HARD" -> rows("PLAYER_SHIP_HARD", KESTREL)
                "PLAYER_SHIP_MVKESTREL" -> rows("PLAYER_SHIP_HARD", KESTREL) + rows("PLAYER_SHIP_MVKESTREL", MV_KESTREL)
                else -> return@firstProfile "hangar ship: the hangar opens on ${hangar.selectedShipId} here"
            }
            lua("hsbox.on = false")
            HsLua.sink = { _, t -> if (t.startsWith("HSBOX ")) rows += t.trim().removePrefix("HSBOX ") }
            try {
                lua("for _, l in ipairs(hsbox.log) do print('HSBOX ' .. l) end; hsbox.log = {}")
            } finally {
                HsLua.sink = null
            }
            val clean = rows.map { r -> r.split(' ').joinToString(" ") { w -> w.replace(Regex("(\\d)\\.0(?=\\D|$)"), "$1") } }
            val got = clean.map { it.split(' ').take(9).joinToString(" ") }
            check(got == want) {
                "the hangar's boxes read $got; the original's boxes sit on the hangar ShipManager (CreateSystemBoxes, " +
                    "Global::GetShipManager: $want); last hangar ship build error: " +
                    xyz.znix.xftl.hs.ship.HsHangarShip.lastError
            }
            "hangar ship: ${want.size} boxes on the hangar's ${hangar.selectedShipId} (shipObj 0, ships.player with 3 crew, no enemy; " +
                "manned and computer " + clean.joinToString(",") { it.substringAfter("| ") } + ")"
        } finally {
            lua("hsbox.on = false")
        }
    }

    // ---- the scripts' handlers on the hangar's and an enemy's boxes ------------------------------------------------

    /**
     * Every Lua error the session's scripts raise while the hangar shows each of its ships (Right and Left once, then each
     * ship of the list) and while a run fights a few enemies with the mouse over their boxes and the player's: JSON of
     * {"errors": {where and the error's first two lines: count}, "ships": shown, "fights": enemies}.
     */
    fun mods(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val touchWas = TouchMode.enabled
        val viewWas = BrowserEngine.diagnosticView()
        val errors = LinkedHashMap<String, Int>()
        var where = "hangar"
        var shown = 0
        var fights = 0
        // a test session's scripts that hyperspace.xml doesn't list, run as the start runs its own (no on_load among them)
        val listed = HS.config?.scripts?.toSet() ?: emptySet()
        val extra = HS.scripts.filter { it !in listed }
        for (path in extra) HsLua.runScript(path)
        if (extra.isNotEmpty()) HsLua.refreshRegistrations()
        val before = HsLua.profileJson(false)
        HsLua.sink = { kind, t ->
            if (kind == 2) {
                val k = where + ": " + t.trim().lines().take(2).joinToString(" | ") { it.trim() }.take(400)
                errors[k] = (errors[k] ?: 0) + 1
            }
        }
        try {
            BrowserRandom.restore("3442")
            NativeRandom.restore("3442")
            TouchMode.enabled = false
            BrowserEngine.viewSize(1280, 720)
            main.switchToShipSelect()
            val hangar = main.currentState as SelectShipState
            move(640, 450)
            frames(main, container, 3)
            for (key in listOf(Input.KEY_RIGHT, Input.KEY_LEFT)) press(main, container, key)
            for (ship in hangar.ships.take(400)) {
                hangar.previewShip(ship)
                frames(main, container, 1)
                shown++
            }
            where = "fight"
            val state = BrowserGameplayParityDiagnostics.fresh(main, container, "PLAYER_SHIP_HARD")
            state.debugFlags.noEnemyFire.set = true
            state.debugFlags.noCrewDamage.set = true
            if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
            state.setRenderingDeltaTime(CAPTURE_STEP)
            for (name in listOf("PIRATE", "REBEL", "AUTO_ASSAULT", "MANTIS_FIGHT", "ENGI_FIGHT")) {
                val spec = runCatching { state.eventManager.getShip(name) }.getOrNull() ?: continue
                state.debugSpawnShip(spec, Difficulty.NORMAL, 0, 71 + fights)
                frames(main, container, 5)
                for (box in HsSystemBox.enemyBoxList()) {
                    move(box.screenX + 15, box.screenY + 20)
                    frames(main, container, 1)
                }
                for (x in listOf(60, 100, 140, 180, 220, 1020, 1060, 1100)) {
                    move(x, 680)
                    frames(main, container, 1)
                }
                move(1000, 300)
                frames(main, container, 30)
                fights++
            }
        } finally {
            HsLua.sink = null
            TouchMode.enabled = touchWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserEngine.resetInput()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        return "{\"errors\":{" + errors.entries.joinToString(",") { BrowserDebug.quote(it.key) + ":" + it.value } +
            "},\"extra\":${extra.size},\"ships\":$shown,\"fights\":$fights,\"before\":$before}"
    }
}
