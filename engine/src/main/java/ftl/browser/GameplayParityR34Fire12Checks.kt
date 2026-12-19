package ftl.browser

import xyz.znix.xftl.AbstractSystem
import xyz.znix.xftl.ai.nativeSystemId
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.lua.HsLua
import xyz.znix.xftl.hs.systems.HsSystemBox
import xyz.znix.xftl.hs.systems.HsSystemsLua
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input
import xyz.znix.xftl.systems.BackupBattery
import xyz.znix.xftl.systems.Cloaking
import xyz.znix.xftl.systems.Doors
import xyz.znix.xftl.systems.Teleporter

/**
 * Hyperspace's SystemBox events once a frame, for every key, not
 * for the clicks the original's boxes keep to themselves, and for the hangar's boxes; the running battery's lock.
 *
 * CommandGui::MouseMove (1.6.9 0x5217c0) has one caller, CommandGui::OnLoop (0x5220b0; 1.6.14 0x536770): GUI_MOUSE_MOVE
 * and every box's SYSTEM_BOX_MOUSE_MOVE come once a frame, the enemy's boxes first, a mouse move or a click in the frame
 * or not.
 *
 * CommandGui::KeyDown (1.6.14 0x534820) hands SystemControl::OnKeyDown every key that no focus window, the menu, the
 * jump or the window keys took, bound or not; Escape after it closed a window or the menu, not after it opened the menu;
 * the upgrades key returns once its window opened. The shift is CApp's shift_held, which CApp::OnLoop (0x402350) reads
 * once a frame after the events.
 *
 * SYSTEM_BOX_MOUSE_CLICK is SystemBox::MouseClick's (0x4da860) hook. TeleportBox (0x4da8e0), CloakingBox (0x4dab10) and
 * DoorBox (0x4d8c00) never call it; BatteryBox (0x4bc1b0) and HackBox (0x4bdcf0) not while their system is locked. The
 * battery's start (0x62e410) locks it, LockSystem(-1): GetLocked (0x63bc00) true, the white lock box and padlock
 * (0x63c310), the blue icon (0x63a310), its box shut to keys and clicks; the stop's AddLock(4) is lifted where it is
 * safe (ShipManager::SetSafe 0x49b5b0).
 *
 * ShipBuilder::CreateSystemBoxes (Hyperspace CustomSystems.cpp 897-958) gives the hangar's ship a SystemCustomBox per
 * system at (360 + 38 i, 425), bPlayerUI false (CONSTRUCT_SYSTEM_BOX), each drawn with SystemBox::OnRender(true)
 * (RenderEvents.SYSTEM_BOX); SystemCustomBox::MouseMove (0x4e5a30) raises no move.
 *
 * Compared with a recorded run of the original (1.6.9 + Hyperspace 1.23.2): one GUI_MOUSE_MOVE and one move per box
 * each tick, with mouse moves and clicks; KEY_DOWN for v, F5, Shift alone (304, shift false), Escape closing the
 * upgrades or the menu (27), none for the upgrades key or the Escape that opened the menu; clicks raise MOUSE_CLICK for
 * every box but the teleporter's, cloaking's and doors' (and the running battery's); the running battery's system is
 * locked, and its stop in a safe place lifts the lock; the hangar's eight Kestrel boxes at (360 + 38 i, 425), not
 * player UI, drawn with the status ignored, again for each ship shown.
 *
 * A. once a frame: GUI_MOUSE_MOVE and each box's move once a frame, the enemy's first; still, moved and clicked.
 * B. keys: an unbound key, Shift alone, Shift held, the upgrades key, Escape closing the upgrades, opening and closing
 *    the menu.
 * C. clicks: no MOUSE_CLICK for the teleporter's, cloaking's and doors' boxes, or the running battery's.
 * D. battery: locked while it runs (all modes): the box, the white padlock, the lock count -1 and Lua's GetLocked; the
 *    stop in a safe place unlocks it.
 * E. hangar: the shown ship's boxes constructed, drawn and constructed again for another ship; none for a hangar that
 *    only lists ships.
 */
internal object GameplayParityR34Fire12Checks {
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
                if (HS.luaActive) HsLua.runString("system-box-check-off", "if f12 then f12.on = false; f12.log = {} end")
            }
        }
        try {
            TouchMode.enabled = false
            BrowserEngine.viewSize(1280, 720)
            if (HS.luaActive) register()
            case("battery") { battery(main, container) }
            if (!HS.luaActive) {
                results += "no Hyperspace Lua: the event cases do not apply"
            } else {
                case("once a frame") { onceAFrame(main, container) }
                case("keys") { keys(main, container) }
                case("clicks") { clicks(main, container) }
                case("hangar") { hangar(main, container) }
            }
        } finally {
            TouchMode.enabled = touchWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserRandom.nativeStream = stream
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "system box events ok: " + results.joinToString("; ")
    }

    /** The frame step these checks run at: 50125 / 3e6 s (about 1/60 s). */
    private const val CAPTURE_STEP = 50125f / 3000000f

    private const val AWAY_X = 1000
    private const val AWAY_Y = 140

    /** An empty spot of space with no enemy (a click at (1000, 300)). */
    private const val SPACE_X = 1000
    private const val SPACE_Y = 300

    /** The Kestrel, the game running, autofire off, the reactor ample; against a pirate with [enemy]. */
    private fun fixture(main: MainGame, container: GameContainer, enemy: Boolean): InGameState {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, "PLAYER_SHIP_HARD")
        if (enemy) state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        state.debugFlags.noEnemyFire.set = true
        state.debugFlags.noCrewDamage.set = true
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        state.player.weapons?.setAutofire(false)
        state.player.purchasedReactorPower = maxOf(state.player.purchasedReactorPower, 25)
        state.player.updateAvailablePower()
        state.setRenderingDeltaTime(CAPTURE_STEP)
        frame(main, container, BrowserEngine.diagnosticGraphics())
        return state
    }

    /** [fixture] with a teleporter, cloaking and battery, their boxes in the bar. */
    private fun systemsFixture(main: MainGame, container: GameContainer, enemy: Boolean): InGameState {
        val state = fixture(main, container, enemy)
        val ship = state.player
        if (HS.luaActive) {
            if (ship.teleporter == null) xyz.znix.xftl.hs.lua.LuaAdaptersWP5Ship.luaAddSystem(ship, 9)
            if (ship.cloaking == null) xyz.znix.xftl.hs.lua.LuaAdaptersWP5Ship.luaAddSystem(ship, 10)
            if (ship.backupBattery == null) xyz.znix.xftl.hs.lua.LuaAdaptersWP5Ship.luaAddSystem(ship, 12)
        } else if (ship.backupBattery == null) {
            ship.systemSlots.firstOrNull { it.system.type == "battery" }?.let { it.room.setSystem(it) }
        }
        ship.updateAvailablePower()
        state.shipUI.updateButtons()
        move(AWAY_X, AWAY_Y)
        frames(main, container, 3)
        if (HS.luaActive) for (s in listOfNotNull(ship.teleporter, ship.cloaking, ship.backupBattery))
            check(HsSystemBox.existing(s) != null) { "fixture: no box for the added ${s.codename}" }
        return state
    }

    private fun move(x: Int, y: Int) = BrowserEngine.diagnosticMouse(x, y, 0, 0)

    private fun frame(main: MainGame, container: GameContainer, graphics: Graphics) {
        BrowserEngine.step(CAPTURE_STEP)
        main.render(container, graphics)
        xyz.znix.xftl.rendering.DrawQueue.drain()
    }

    private fun frames(main: MainGame, container: GameContainer, n: Int) {
        val graphics = BrowserEngine.diagnosticGraphics()
        repeat(n) { frame(main, container, graphics) }
    }

    /** [glfw] pressed in one frame and let go in the next. */
    private fun press(main: MainGame, container: GameContainer, glfw: Int, char: Int = 0) {
        BrowserEngine.key(glfw, char, true)
        frames(main, container, 1)
        BrowserEngine.key(glfw, char, false)
        frames(main, container, 1)
    }

    /** A left click at ([x], [y]): pressed in one frame, let go in the next. */
    private fun click(main: MainGame, container: GameContainer, x: Int, y: Int) {
        move(x, y)
        frames(main, container, 1)
        BrowserEngine.diagnosticMouse(x, y, 1, 0)
        frames(main, container, 1)
        BrowserEngine.diagnosticMouse(x, y, 2, 0)
        frames(main, container, 1)
    }

    // ---- Lua ---------------------------------------------------------------------------------------------------------

    private fun lua(code: String) {
        HsLua.runString("system-box-check", code)?.let { error("lua: $it") }
    }

    /**
     * The handlers, once a Lua session (f12.on gates them): "g x y" (GUI_MOUSE_MOVE), "m <box>" (SYSTEM_BOX_MOUSE_MOVE),
     * "c <box> shift", "k <box> key shift", "n <box> x y pui" (CONSTRUCT_SYSTEM_BOX with the location), "r <box>
     * ignoreStatus" (a render of a box not the player's), <box> p or e (bPlayerUI) and the system's id.
     */
    private fun register() = lua("""
if not f12_reg then
  f12_reg = true
  f12 = { on = false, log = {} }
  local function tag(box) return (box.bPlayerUI and 'p' or 'e') .. box.pSystem.iSystemType end
  local function add(s) f12.log[#f12.log + 1] = s end
  script.on_internal_event(Defines.InternalEvents.GUI_MOUSE_MOVE, function(x, y)
    if f12.on then add('g ' .. x .. ' ' .. y) end
    return Defines.Chain.CONTINUE
  end)
  script.on_internal_event(Defines.InternalEvents.SYSTEM_BOX_MOUSE_MOVE, function(box, x, y)
    if f12.on then add('m ' .. tag(box)) end
    return Defines.Chain.CONTINUE
  end)
  script.on_internal_event(Defines.InternalEvents.SYSTEM_BOX_MOUSE_CLICK, function(box, shift)
    if f12.on then add('c ' .. tag(box) .. ' ' .. tostring(shift)) end
    return Defines.Chain.CONTINUE
  end)
  script.on_internal_event(Defines.InternalEvents.SYSTEM_BOX_KEY_DOWN, function(box, key, shift)
    if f12.on then add('k ' .. tag(box) .. ' ' .. key .. ' ' .. tostring(shift)) end
    return Defines.Chain.CONTINUE
  end)
  script.on_internal_event(Defines.InternalEvents.CONSTRUCT_SYSTEM_BOX, function(box)
    if f12.on then add('n ' .. tag(box) .. ' ' .. box.location.x .. ' ' .. box.location.y .. ' ' .. tostring(box.bPlayerUI)) end
  end)
  script.on_render_event(Defines.RenderEvents.SYSTEM_BOX, function(box, ignoreStatus)
    if f12.on and not box.bPlayerUI then add('r ' .. tag(box) .. ' ' .. tostring(ignoreStatus)) end
    return Defines.Chain.CONTINUE
  end, function(box, ignoreStatus) end)
end
""")

    private fun start() = lua("f12.log = {}; f12.on = true")

    /** The log since [start], numbers without a ".0"; logging stops. */
    private fun log(): List<String> {
        lua("f12.on = false")
        val out = ArrayList<String>()
        HsLua.sink = { _, t -> if (t.startsWith("F12 ")) out += t.trim().removePrefix("F12 ") }
        try {
            lua("for _, l in ipairs(f12.log) do print('F12 ' .. l) end; f12.log = {}")
        } finally {
            HsLua.sink = null
        }
        return out.map { l -> l.split(' ').joinToString(" ") { it.removeSuffix(".0") } }
    }

    private fun tag(sys: AbstractSystem, player: Boolean) = (if (player) "p" else "e") + nativeSystemId(sys)

    /** SystemControl's boxes in bar order: the powered systems, then the subsystems. */
    private fun bar(state: InGameState): List<AbstractSystem> =
        state.player.mainSystems + HsSystemBox.subLayout(state.player, HsSystemBox.subSpacing).boxes.map { it.first }

    /** The boxes whose KeyDown or MouseClick reaches SystemBox's: all but the teleporter's, cloaking's and doors'. */
    private fun reaching(state: InGameState, batteryOn: Boolean): List<String> =
        bar(state).filter { it !is Teleporter && it !is Cloaking && it !is Doors && !(batteryOn && it is BackupBattery) }
            .map { tag(it, true) }

    // ---- A: once a frame ---------------------------------------------------------------------------------------------

    private fun onceAFrame(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container, enemy = true)
        val players = bar(state).map { tag(it, true) }
        val enemies = HsSystemBox.enemyBoxList().size
        check(enemies > 0) { "fixture: no enemy boxes" }
        move(AWAY_X, AWAY_Y)
        frames(main, container, 2)
        fun one(what: String, act: () -> Unit): String {
            start()
            act()
            val events = log()
            val g = events.count { it.startsWith("g ") }
            val moves = events.filter { it.startsWith("m ") }.map { it.removePrefix("m ") }
            val kinds = moves.joinToString("") { if (it.startsWith("e")) "E" else "P" }
            val runs = Regex("(.)\\1*").findAll(kinds).joinToString(" ") { "${it.value.length}${it.value[0]}" }
            check(g == 1 && moves.filter { it.startsWith("p") } == players && Regex("E+P+").matches(kinds)) {
                "one frame $what: $g GUI_MOUSE_MOVE and the moves $runs (E enemy, P player: ${moves.filter { it.startsWith("p") }}); " +
                    "the original (CommandGui::OnLoop's one CommandGui::MouseMove) raises one " +
                    "GUI_MOUSE_MOVE and each box's move once, the enemy's first: ${enemies}E ${players.size}P"
            }
            return runs
        }
        val still = one("with the mouse still") { frames(main, container, 1) }
        one("with the mouse moved") { move(AWAY_X + 7, AWAY_Y + 3); frames(main, container, 1) }
        BrowserEngine.diagnosticMouse(AWAY_X + 7, AWAY_Y + 3, 1, 0)
        one("with the button pressed") { frames(main, container, 1) }
        BrowserEngine.diagnosticMouse(AWAY_X + 7, AWAY_Y + 3, 2, 0)
        one("with the button let go") { frames(main, container, 1) }
        return "once a frame: one GUI_MOUSE_MOVE, the moves $still, still, moved and clicked"
    }

    // ---- B: keys -----------------------------------------------------------------------------------------------------

    private fun keys(main: MainGame, container: GameContainer): String {
        val state = systemsFixture(main, container, enemy = false)
        val ui = state.shipUI
        val want = reaching(state, batteryOn = false)
        fun keyEvents(events: List<String>) = events.filter { it.startsWith("k ") }.map { it.split(' ') }
        fun expect(what: String, sdl: Int, shift: Boolean, events: List<String>) {
            val k = keyEvents(events)
            check(k.map { it[1] } == want && k.all { it[2] == "$sdl" && it[3] == "$shift" }) {
                "$what: SYSTEM_BOX_KEY_DOWN ${k.map { it.drop(1).joinToString(" ") }}; the original " +
                    "raises it for ${want.joinToString(" ")} with $sdl and shift $shift"
            }
        }
        // F9, bound to nothing
        start(); press(main, container, Input.KEY_F9)
        expect("F9, bound to nothing (CommandGui::KeyDown hands SystemControl every key)", 290, false, log())
        // Shift alone, then held over a frame
        start()
        BrowserEngine.key(Input.KEY_LSHIFT, 0, true)
        frames(main, container, 1)
        expect("Shift alone (shift_held is the frame before's)", 304, false, log())
        start(); press(main, container, Input.KEY_F9)
        expect("F9 with Shift held since the frame before", 290, true, log())
        BrowserEngine.key(Input.KEY_LSHIFT, 0, false)
        frames(main, container, 1)

        // the upgrades key opens its window and goes no further
        start(); press(main, container, Input.KEY_U, 'u'.code)
        val upgrades = log()
        check(ui.diagnosticWindow == "ShipWindow") { "fixture: the upgrades key opened ${ui.diagnosticWindow}" }
        check(keyEvents(upgrades).isEmpty()) {
            "the upgrades key: SYSTEM_BOX_KEY_DOWN ${keyEvents(upgrades).map { it[1] }}; the original " +
                "opens the window and returns (CommandGui::KeyDown 0x534820)"
        }
        // Escape closes it and goes on
        start(); press(main, container, Input.KEY_ESCAPE, 27)
        val closed = log()
        check(ui.diagnosticWindow == "game") { "Escape over the upgrades: ${ui.diagnosticWindow} still open" }
        expect("Escape closing the upgrades", 27, false, closed)
        // Escape opens the menu, which takes it
        start(); press(main, container, Input.KEY_ESCAPE, 27)
        val opened = log()
        check(ui.diagnosticPauseWindow != null) { "Escape with nothing open: no menu (${ui.diagnosticWindow})" }
        check(keyEvents(opened).isEmpty()) {
            "Escape opening the menu: SYSTEM_BOX_KEY_DOWN ${keyEvents(opened).map { it[1] }}; the original " +
                "has the menu take it in the focus windows' loop"
        }
        // Escape closes the menu and goes on
        start(); press(main, container, Input.KEY_ESCAPE, 27)
        val shut = log()
        check(ui.diagnosticPauseWindow == null) { "Escape over the menu: still open" }
        expect("Escape closing the menu", 27, false, shut)
        return "keys: F9 290, Shift 304 false, Shift held true, upgrades none, Escape 27 closing, none opening the menu"
    }

    // ---- C: clicks ---------------------------------------------------------------------------------------------------

    private fun clicks(main: MainGame, container: GameContainer): String {
        val state = systemsFixture(main, container, enemy = false)
        val tele = state.player.teleporter ?: error("fixture: no teleporter")
        val battery = state.player.backupBattery ?: error("fixture: no battery")
        fun clickEvents(events: List<String>) = events.filter { it.startsWith("c ") }.map { it.split(' ')[1] }
        start(); click(main, container, SPACE_X, SPACE_Y)
        val space = clickEvents(log())
        val want = reaching(state, batteryOn = false)
        check(space == want) {
            "a click in space: SYSTEM_BOX_MOUSE_CLICK $space; the original $want: TeleportBox, " +
                "CloakingBox and DoorBox::MouseClick never reach SystemBox::MouseClick"
        }
        val tb = HsSystemBox.existing(tele) ?: error("fixture: no teleporter box")
        // the box's middle (natively its location + 31)
        start(); click(main, container, tb.screenX + 31, tb.screenY + 31)
        val onTele = clickEvents(log())
        check(onTele == want) { "a click on the teleporter's box: SYSTEM_BOX_MOUSE_CLICK $onTele; the original $want" }
        move(AWAY_X, AWAY_Y)
        frames(main, container, 1)
        battery.startBattery()
        frames(main, container, 2)
        check(battery.timeRemaining != null) { "fixture: the battery did not start" }
        start(); click(main, container, SPACE_X, SPACE_Y)
        val running = clickEvents(log())
        val wantOn = reaching(state, batteryOn = true)
        check(running == wantOn) {
            "a click with the battery on: SYSTEM_BOX_MOUSE_CLICK $running; the original $wantOn: " +
                "BatteryBox::MouseClick (0x4bc1b0) returns while the battery is locked"
        }
        return "clicks: ${want.size} boxes, none for the teleporter, cloaking and doors, the running battery's not"
    }

    // ---- D: the running battery's lock -------------------------------------------------------------------------------

    private fun battery(main: MainGame, container: GameContainer): String {
        val state = systemsFixture(main, container, enemy = false)
        val battery = state.player.backupBattery ?: return "battery: no battery slot on this ship"
        val graphics = BrowserEngine.diagnosticGraphics()
        val padlock = state.getImg("img/icons/locking/s_lock_white.png")
        fun same(a: Image, b: Image) = a.texture === b.texture && a.textureOffsetX == b.textureOffsetX && a.textureOffsetY == b.textureOffsetY
        fun padlocks(): Int {
            var n = 0
            graphics.diagnosticDrawLog = { image, _ -> if (same(image, padlock)) n++ }
            try {
                frames(main, container, 1)
            } finally {
                graphics.diagnosticDrawLog = null
            }
            return n
        }
        fun luaLock(): String {
            if (!HS.luaActive) return "-"
            val out = ArrayList<String>()
            HsLua.sink = { _, t -> if (t.startsWith("F12B ")) out += t.trim().removePrefix("F12B ") }
            try {
                lua("local s = Hyperspace.ships.player:GetSystem(12); print('F12B ' .. tostring(s:GetLocked()) .. ' ' .. s.iLockCount)")
            } finally {
                HsLua.sink = null
            }
            return out.joinToString(" ").replace(".0", "")
        }
        check(!battery.boxLocked && padlocks() == 0) { "fixture: the battery locked before it ran" }
        if (HS.luaActive) start()
        press(main, container, Input.KEY_B, 'b'.code)
        check(battery.timeRemaining != null) { "fixture: the battery key did not start it" }
        val count = HsSystemsLua.lockCount(battery)
        val drawn = padlocks()
        val lua = luaLock()
        check(battery.boxLocked && count == -1 && battery.hasWhiteLockingBox && drawn > 0 && (!HS.luaActive || lua == "true -1")) {
            "the battery on: locked ${battery.boxLocked}, lock count $count, white padlock drawn $drawn, Lua GetLocked and " +
                "iLockCount $lua; the original's start (0x62e410) is LockSystem(-1): GetLocked true, -1, the white lock " +
                "box and padlock (0x63c310)"
        }
        if (HS.luaActive) {
            log()
            start()
            press(main, container, Input.KEY_B, 'b'.code)
            val again = log().filter { it.startsWith("k ${tag(battery, true)} ") }
            check(again.isEmpty()) { "the battery key with the battery on: $again; BatteryBox::KeyDown (0x4bc260) returns while it is locked" }
        }
        var guard = 0
        while (battery.timeRemaining != null && guard++ < 2400) state.update(container, 1 / 60f)
        frames(main, container, 2)
        val after = HsSystemsLua.lockCount(battery)
        check(battery.timeRemaining == null && !battery.boxLocked && after == 0 && padlocks() == 0 && (!HS.luaActive || luaLock() == "false 0")) {
            "the battery stopped with nothing hostile around: locked ${battery.boxLocked}, lock count $after, Lua ${luaLock()}; " +
                "the original's stop adds 4 and ShipManager::SetSafe (0x49b5b0) lifts it (not locked, lock count 0)"
        }
        return "battery: locked while on (-1, the white padlock${if (HS.luaActive) ", GetLocked true" else ""}), unlocked after"
    }

    // ---- E: the hangar -----------------------------------------------------------------------------------------------

    /** CustomSystems.cpp's systemIds order (ShipBuilder::CreateSystemBoxes). */
    private val HS_ORDER = listOf(0, 1, 2, 3, 4, 5, 9, 10, 11, 13, 14, 15, 20, 6, 7, 8, 12)

    private fun hangar(main: MainGame, container: GameContainer): String {
        // a hangar made only to list ships (the statistics screen's) has no boxes
        start()
        xyz.znix.xftl.hangar.SelectShipState(main.gameContent.datafile, main)
        val listOnly = log().filter { it.startsWith("n ") }
        check(listOnly.isEmpty()) { "a hangar never shown: CONSTRUCT_SYSTEM_BOX $listOnly" }

        start()
        val hangar = xyz.znix.xftl.hangar.SelectShipState(main.gameContent.datafile, main)
        main.setCurrentState(hangar)
        val graphics = BrowserEngine.diagnosticGraphics()
        main.render(container, graphics)
        xyz.znix.xftl.rendering.DrawQueue.drain()
        val events = log()
        fun expected(): List<String> {
            val ids = hangar.hangarPresentation.diagnosticSystemBoxes.map { xyz.znix.xftl.hs.systems.HsSystems.nameToId(it) }
            val sorted = ids.sortedBy { HS_ORDER.indexOf(it).let { i -> if (i < 0) 100 + it else i } }
            check(ids == sorted) { "the hangar's boxes ${ids}: CreateSystemBoxes goes by $HS_ORDER" }
            return ids.mapIndexed { i, id -> "n e$id ${360 + 38 * i} 425 false" }
        }
        val want = expected()
        val made = events.filter { it.startsWith("n ") }
        check(want.isNotEmpty() && made == want) {
            "the hangar opened: CONSTRUCT_SYSTEM_BOX $made; the original (CreateSystemBoxes) $want"
        }
        val renders = events.filter { it.startsWith("r ") }
        check(renders == want.map { "r " + it.split(' ')[1] + " true" }) {
            "one hangar frame: RenderEvents.SYSTEM_BOX $renders; the original (SystemCustomBox::OnRender) " +
                "draws each box once with ignoreStatus true"
        }
        // the mouse over the first box: no move event (SystemCustomBox::MouseMove 0x4e5a30)
        start()
        move(373 + 19, 425 + 31)
        repeat(2) { BrowserEngine.step(CAPTURE_STEP); main.render(container, graphics); xyz.znix.xftl.rendering.DrawQueue.drain() }
        val hover = log().filter { it.startsWith("m ") || it.startsWith("g ") || it.startsWith("c ") }
        check(hover.isEmpty()) { "the mouse over a hangar box: $hover; SystemCustomBox::MouseMove raises none" }
        // another ship shown (the Engi cruiser's drones among its systems): its boxes, constructed anew
        val other = hangar.ships.firstOrNull { it.name == "PLAYER_SHIP_CIRCLE" } ?: hangar.ships.first { it.name != hangar.selectedShipId }
        start()
        hangar.previewShip(other)
        val next = log().filter { it.startsWith("n ") }
        val wantNext = expected()
        check(next == wantNext) { "${other.name} shown: CONSTRUCT_SYSTEM_BOX $next; the original (SwitchShip) $wantNext" }
        return "hangar: ${want.size} boxes at (360 + 38 i, 425), bPlayerUI false, drawn with ignoreStatus true, ${wantNext.size} for ${other.name}"
    }

    // ---- shots for the pixel comparisons ---------------------------------------------------------------------------

    /**
     * Frames to compare with recorded runs (rows of JSON with a PNG each): "battery", the subsystem boxes with the
     * battery on; "flagship", the flagship's target box at stage 1 (Multiverse);
     * "hangar", the hangar's system boxes.
     */
    fun shots(main: MainGame, container: GameContainer): String {
        val rows = ArrayList<String>()
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val touchWas = TouchMode.enabled
        val viewWas = BrowserEngine.diagnosticView()
        val shotWas = intArrayOf(BrowserCanvasShot.width(), BrowserCanvasShot.height())
        try {
            BrowserRandom.restore("3442")
            NativeRandom.restore("3442")
            TouchMode.enabled = false
            BrowserEngine.viewSize(1280, 720)
            BrowserCanvasShot.size(1280, 720)
            fun shot(name: String, x: Int, y: Int, w: Int, h: Int, extra: String = "") {
                rows += "{\"shot\":${BrowserDebug.quote(name)},\"region\":[$x,$y,$w,$h]$extra,\"png\":${BrowserDebug.quote(BrowserCanvasShot.pngRegion(x, y, w, h))}}"
            }
            runCatching {
                val state = systemsFixture(main, container, enemy = false)
                move(SPACE_X, SPACE_Y)
                frames(main, container, 2)
                shot("battery-off", 1020, 590, 260, 130)
                state.player.backupBattery?.startBattery()
                frames(main, container, 30)
                shot("battery-on", 1020, 590, 260, 130)
            }.onFailure { rows += "{\"shot\":\"battery\",\"error\":${BrowserDebug.quote(it.toString())}}" }
            if (HS.active) runCatching {
                main.startDiagnosticGame("PLAYER_SHIP_MVKESTREL", Difficulty.NORMAL)
                main.update(container, 0f)
                val game = main.currentState as InGameState
                val sector = game.gameMap.generateSector(game.gameMap.sectors.last().first(), game)
                val boss = sector.bosses.filterIsInstance<xyz.znix.xftl.game.FlagshipBoss>().firstOrNull() ?: error("no flagship in the last sector")
                boss.stage = 1
                game.currentBeacon = boss.beacon
                check(game.browserSpawnBossHere()) { "the flagship did not spawn" }
                repeat(60) { game.shipUI.diagnosticDialogue?.selectOption(0); main.update(container, 0.05f) }
                BrowserDiagnostics.closeBoxes(main, container)
                game.setRenderingDeltaTime(CAPTURE_STEP)
                move(640, 700)
                frames(main, container, 2)
                val enemy = game.enemy
                shot("flagship", 760, 0, 520, 720, ",\"systems\":${enemy?.systems?.size ?: -1},\"boss\":${enemy?.isUsingBossUI}")
            }.onFailure { rows += "{\"shot\":\"flagship\",\"error\":${BrowserDebug.quote(it.toString())}}" }
            if (HS.active) runCatching {
                val hangar = xyz.znix.xftl.hangar.SelectShipState(main.gameContent.datafile, main)
                main.setCurrentState(hangar)
                move(1070, 366)
                main.render(container, BrowserEngine.diagnosticGraphics())
                xyz.znix.xftl.rendering.DrawQueue.drain()
                shot("hangar", 340, 370, 360, 110, ",\"boxes\":${BrowserDebug.quote(hangar.hangarPresentation.diagnosticSystemBoxes.joinToString(" "))}")
            }.onFailure { rows += "{\"shot\":\"hangar\",\"error\":${BrowserDebug.quote(it.toString())}}" }
        } finally {
            TouchMode.enabled = touchWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserCanvasShot.size(shotWas[0], shotWas[1])
            BrowserEngine.resetInput()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        return rows.joinToString(",", "[", "]")
    }
}
