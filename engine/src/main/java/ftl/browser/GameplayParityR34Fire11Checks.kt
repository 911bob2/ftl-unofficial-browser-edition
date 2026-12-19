package ftl.browser

import xyz.znix.xftl.AbstractSystem
import xyz.znix.xftl.ai.nativeSystemId
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.HotkeyButton
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.lua.HsLua
import xyz.znix.xftl.hs.systems.HsSystemBox
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input
import xyz.znix.xftl.systems.MainSystem

/**
 * Hyperspace's SystemBox events for the enemy's boxes, and the
 * order of the system hotkeys against SYSTEM_BOX_KEY_DOWN.
 *
 * The enemy's boxes are CombatControl's (1.6.14 0x580d30, 1.6.9 0x567790): CommandGui::MouseMove (1.6.9 0x5217c0) hands
 * them the mouse before SystemControl's boxes, every frame, (-1, -1) under a focus window. Each gets
 * SystemBox::MouseMove(x - 747, y), which Hyperspace's hook turns into SYSTEM_BOX_MOUSE_MOVE(box, x - location.x,
 * y - location.y) and a pre-empt skips (the hover and the selection stand). CombatControl::RenderTarget (0x578950) draws
 * them with OnRender(true): RenderEvents.SYSTEM_BOX(box, true), a pre callback's pre-empt skipping the box. They get no
 * MouseClick or KeyDown. CombatControl::UpdateSysBoxes (0x57ff60) puts box i of vSystemList at (165 + 30 i, 515).
 *
 * SystemControl::OnKeyDown (1.6.9 0x4b9020) handles power_<n> first (SystemBox::ForceMouseClick 0x4ce5c0: the n-th box's
 * MouseClick(true), so SYSTEM_BOX_MOUSE_CLICK, which SYSTEM_BOX_KEY_DOWN cannot stop), then every box's KeyDown in bar
 * order. SYSTEM_BOX_KEY_DOWN is SystemBox::KeyDown's hook: a pre-empt stops its power keys and keyPressed only.
 * TeleportBox, CloakingBox and DoorBox never call it (no event; their power keys, the cloak and the doors go on);
 * BatteryBox calls it only while not locked, after its action; Hack and Mind boxes act first.
 *
 * Compared with a recorded run of the original (1.6.9 + Hyperspace 1.23.2): the enemy's boxes get their MOUSE_MOVE each
 * frame before the player's, with the mouse relative to the box, also under the event box; a pre-empt freezes its
 * selection; the enemy boxes' render events ignore the status; KEY_DOWN for every player box but the teleporter's,
 * cloaking's and doors' (and the battery's while on), each box's click right after its own KEY_DOWN; with every
 * KEY_DOWN pre-empted the shields' and medbay's keys do nothing, the teleporter's and cloaking's add a bar and select,
 * the cloak and battery start; power_1 clicks first.
 *
 * A. enemy hover (all modes): the enemy's shields box still selects its system from the frame's input.
 * B. enemy events: every enemy box's SYSTEM_BOX_MOUSE_MOVE once a frame before the player's, native arguments and
 *    locations, (-1, -1) under the event box; no click or key events for them.
 * C. enemy pre-empt: a pre-empted move keeps the selection until the script lets go.
 * D. enemy render: RenderEvents.SYSTEM_BOX with ignoreStatus true for the enemy's boxes; a pre-empt skips the icon.
 * E. keys pre-empted: shields and medbay blocked (power and selection); teleporter and cloaking powered and selected,
 *    without an event; the cloak and the battery start.
 * F. power_1: its click before every KEY_DOWN, not stopped by them; a MOUSE_CLICK pre-empt stops the power only.
 * G. order: the medbay key's events box by box, the click right after the medbay's KEY_DOWN.
 */
internal object GameplayParityR34Fire11Checks {
    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val stream = BrowserRandom.nativeStream
        BrowserRandom.restore("3441")
        NativeRandom.restore("3441")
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
                if (HS.luaActive) HsLua.runString("system-box-check-off", "if f11 then f11.on = false; f11.pm = false; f11.rpre = false; f11.kd = false; f11.mc = false; f11.log = {} end")
            }
        }
        try {
            TouchMode.enabled = false
            BrowserEngine.viewSize(1280, 720)
            case("enemy hover") { enemyHover(main, container) }
            if (!HS.luaActive) {
                results += "no Hyperspace Lua: the event cases do not apply"
            } else {
                register()
                case("enemy events") { enemyEvents(main, container) }
                case("enemy pre-empt") { enemyPreempt(main, container) }
                case("enemy render") { enemyRender(main, container) }
                case("keys pre-empted") { keysPreempted(main, container) }
                case("power_1") { slotKey(main, container) }
                case("order") { keyOrder(main, container) }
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

    /** A power hotkey's frames of selection at [CAPTURE_STEP] (GameplayParityR34Fire10Checks). */
    private const val KEY_FRAMES = 8

    private const val AWAY_X = 1000
    private const val AWAY_Y = 140

    /** The Kestrel against a pirate; the game running, autofire off, the reactor ample. */
    private fun fixture(main: MainGame, container: GameContainer): InGameState {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, "PLAYER_SHIP_HARD")
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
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

    // ---- Lua ---------------------------------------------------------------------------------------------------------

    private fun lua(code: String) {
        HsLua.runString("system-box-check", code)?.let { error("lua: $it") }
    }

    /**
     * The handlers, once a Lua session (f11.on gates them): every SystemBox event logged as "m <box> x y lx ly",
     * "c <box> shift", "k <box> key shift", "r <box> ignoreStatus" (an enemy box's render, pre) and "R <box>" (post), <box>
     * p or e (bPlayerUI) and the system's id. f11.pm pre-empts the enemy shields box's move, f11.rpre its render, f11.kd
     * every player box's KEY_DOWN, f11.mc every player box's MOUSE_CLICK.
     */
    private fun register() = lua("""
if not f11_reg then
  f11_reg = true
  f11 = { on = false, log = {}, pm = false, rpre = false, kd = false, mc = false }
  local function tag(box) return (box.bPlayerUI and 'p' or 'e') .. box.pSystem.iSystemType end
  local function add(s) f11.log[#f11.log + 1] = s end
  script.on_internal_event(Defines.InternalEvents.SYSTEM_BOX_MOUSE_MOVE, function(box, x, y)
    if not f11.on then return Defines.Chain.CONTINUE end
    add('m ' .. tag(box) .. ' ' .. x .. ' ' .. y .. ' ' .. box.location.x .. ' ' .. box.location.y)
    if f11.pm and not box.bPlayerUI and box.pSystem.iSystemType == 0 then return Defines.Chain.PREEMPT end
    return Defines.Chain.CONTINUE
  end)
  script.on_internal_event(Defines.InternalEvents.SYSTEM_BOX_MOUSE_CLICK, function(box, shift)
    if not f11.on then return Defines.Chain.CONTINUE end
    add('c ' .. tag(box) .. ' ' .. tostring(shift))
    if f11.mc and box.bPlayerUI then return Defines.Chain.PREEMPT end
    return Defines.Chain.CONTINUE
  end)
  script.on_internal_event(Defines.InternalEvents.SYSTEM_BOX_KEY_DOWN, function(box, key, shift)
    if not f11.on then return Defines.Chain.CONTINUE end
    add('k ' .. tag(box) .. ' ' .. key .. ' ' .. tostring(shift))
    if f11.kd and box.bPlayerUI then return Defines.Chain.PREEMPT end
    return Defines.Chain.CONTINUE
  end)
  script.on_render_event(Defines.RenderEvents.SYSTEM_BOX, function(box, ignoreStatus)
    if f11.on and not box.bPlayerUI then
      add('r ' .. tag(box) .. ' ' .. tostring(ignoreStatus))
      if f11.rpre and box.pSystem.iSystemType == 0 then return Defines.Chain.PREEMPT end
    end
    return Defines.Chain.CONTINUE
  end, function(box, ignoreStatus)
    if f11.on and not box.bPlayerUI then add('R ' .. tag(box)) end
  end)
end
""")

    private fun set(flags: String) = lua("f11.log = {}; $flags")

    /** The log since the last [set], numbers without a ".0". */
    private fun log(): List<String> {
        val out = ArrayList<String>()
        HsLua.sink = { _, t -> if (t.startsWith("F11 ")) out += t.trim().removePrefix("F11 ") }
        try {
            lua("for _, l in ipairs(f11.log) do print('F11 ' .. l) end; f11.log = {}")
        } finally {
            HsLua.sink = null
        }
        return out.map { l -> l.split(' ').joinToString(" ") { it.removeSuffix(".0") } }
    }

    private fun tag(sys: AbstractSystem, player: Boolean) = (if (player) "p" else "e") + nativeSystemId(sys)

    // ---- A: the enemy's hover without events -------------------------------------------------------------------------

    private fun enemyHover(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val ui = state.enemyShipUI ?: error("fixture: no target box")
        val shields = state.enemy?.shields ?: error("fixture: the enemy has no shields")
        frames(main, container, 2)
        val sp = ui.diagnosticBoxPoint(shields) ?: error("fixture: the enemy shields box not drawn")
        move(sp[0], sp[1]); frames(main, container, 3)
        check(shields.boxSelected) { "the mouse on the enemy's shields box: not selected (SystemBox::MouseMove 0x4e2d20 selects it)" }
        move(AWAY_X, AWAY_Y); frames(main, container, 2)
        check(!shields.boxSelected) { "the mouse away: the enemy's shields still selected" }
        return "enemy hover: the shields box selects, away deselects"
    }

    // ---- B: the enemy's MOUSE_MOVE -----------------------------------------------------------------------------------

    private fun enemyEvents(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val enemy = state.enemy ?: error("fixture: no enemy")
        val ui = state.enemyShipUI ?: error("fixture: no target box")
        val shields = enemy.shields ?: error("fixture: the enemy has no shields")
        frames(main, container, 2)
        val drawn = enemy.systems.sortedBy { it.configuration.spec.systemIndex }
        val boxes = HsSystemBox.enemyBoxList()
        check(boxes.size == drawn.size) { "${boxes.size} enemy boxes for ${drawn.size} systems" }
        val sp = ui.diagnosticBoxPoint(shields) ?: error("fixture: the enemy shields box not drawn")
        move(sp[0], sp[1]); frames(main, container, 2)

        set("f11.on = true")
        frames(main, container, 1)
        lua("f11.on = false")
        val moves = log().filter { it.startsWith("m ") }.map { it.split(' ') }
        val kinds = moves.joinToString("") { if (it[1].startsWith("e")) "E" else "P" }
        check(Regex("P*E+P+").matches(kinds)) {
            "one frame's SYSTEM_BOX_MOUSE_MOVE order $kinds (E enemy, P player); the original moves the " +
                "enemy's boxes first in CommandGui::MouseMove, then SystemControl's"
        }
        val enemyMoves = moves.filter { it[1].startsWith("e") }
        val wantOrder = boxes.map { tag(it.system, false) }
        check(enemyMoves.map { it[1] } == wantOrder) {
            "the enemy's boxes moved ${enemyMoves.map { it[1] }}; CombatControl's order (vSystemList) is $wantOrder"
        }
        for ((slot, sys) in drawn.withIndex()) {
            val m = enemyMoves.firstOrNull { it[1] == tag(sys, false) } ?: error("no SYSTEM_BOX_MOUSE_MOVE for the enemy's ${sys.codename}")
            check(m[4] == "${165 + 30 * slot}" && m[5] == "515") {
                "the enemy's ${sys.codename} box at ${m[4]}, ${m[5]}; CombatControl::UpdateSysBoxes puts box $slot at (${165 + 30 * slot}, 515)"
            }
        }
        val sh = enemyMoves.first { it[1] == tag(shields, false) }
        check(sh[2] == "31" && sh[3] == "31") {
            "the mouse in the middle of the enemy's shields box: SYSTEM_BOX_MOUSE_MOVE(${sh[2]}, ${sh[3]}); the original " +
                "has 31, 31: the mouse less (747, 0) less the location"
        }

        // under the event box: (-1, -1)
        state.shipUI.showEventDialogue(state.eventManager["GHOST_BOARDED"].resolve(), 77)
        check(state.shipUI.diagnosticDialogue != null) { "fixture: no event box" }
        frames(main, container, 1)
        set("f11.on = true")
        frames(main, container, 1)
        lua("f11.on = false")
        val under = log().filter { it.startsWith("m e") }.map { it.split(' ') }
        check(under.size == boxes.size) { "under the event box ${under.size} enemy moves a frame; the original keeps all ${boxes.size}" }
        for (m in under) {
            val wx = -1 - 747 - m[4].toInt()
            val wy = -1 - m[5].toInt()
            check(m[2] == "$wx" && m[3] == "$wy") {
                "under the event box the enemy's box at ${m[4]}, ${m[5]} gets ${m[2]}, ${m[3]}; the original (" +
                    "-973, -516 for (225, 515)) $wx, $wy: (-1, -1) less (747, 0) less the location"
            }
        }
        state.shipUI.diagnosticCloseWindow()
        val runs = Regex("(.)\\1*").findAll(kinds).joinToString(" ") { "${it.value.length}${it.value[0]}" }
        return "enemy events: ${boxes.size} boxes a frame ($runs) before the player's, (31, 31) hovered, (-1, -1) under the event box"
    }

    // ---- C: a pre-empted enemy move --------------------------------------------------------------------------------

    private fun enemyPreempt(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val ui = state.enemyShipUI ?: error("fixture: no target box")
        val shields = state.enemy?.shields ?: error("fixture: the enemy has no shields")
        frames(main, container, 2)
        val sp = ui.diagnosticBoxPoint(shields) ?: error("fixture: the enemy shields box not drawn")
        move(sp[0], sp[1]); frames(main, container, 3)
        check(shields.boxSelected) { "fixture: the enemy's shields not selected under the mouse" }
        set("f11.on = true; f11.pm = true")
        move(AWAY_X, AWAY_Y)
        val held = (1..6).joinToString("") { frames(main, container, 1); if (shields.boxSelected) "Y" else "." }
        check(held == "YYYYYY") {
            "the enemy shields box's SYSTEM_BOX_MOUSE_MOVE pre-empted, the mouse away: selected $held; the original " +
                "keeps it (the hook skips SystemBox::MouseMove)"
        }
        lua("f11.pm = false")
        val after = (1..2).joinToString("") { frames(main, container, 1); if (shields.boxSelected) "Y" else "." }
        check(after == "..") { "the pre-empt lifted with the mouse away: $after; the original clears it the next frame" }
        return "enemy pre-empt: the selection stands while pre-empted"
    }

    // ---- D: the enemy's render events --------------------------------------------------------------------------------

    private fun enemyRender(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container)
        val enemy = state.enemy ?: error("fixture: no enemy")
        val ui = state.enemyShipUI ?: error("fixture: no target box")
        val shields = enemy.shields ?: error("fixture: the enemy has no shields")
        val graphics = BrowserEngine.diagnosticGraphics()
        move(AWAY_X, AWAY_Y)
        frames(main, container, 2)
        val icons = listOf("green", "white", "red", "orange", "grey", "blue", "purple").flatMap { c ->
            (1..2).mapNotNull { n -> state.getImgIfExists("img/icons/s_shields_${c}$n.png") }
        }
        fun same(a: Image, b: Image) = a.texture === b.texture && a.textureOffsetX == b.textureOffsetX && a.textureOffsetY == b.textureOffsetY
        fun drawnIcons(): Int {
            var n = 0
            graphics.diagnosticDrawLog = { image, _ -> if (icons.any { same(it, image) }) n++ }
            try {
                ui.render(container, graphics, null, true, true)
                xyz.znix.xftl.rendering.DrawQueue.drain()
            } finally {
                graphics.diagnosticDrawLog = null
            }
            return n
        }
        set("f11.on = true")
        val plain = drawnIcons()
        val events = log()
        val pre = events.filter { it.startsWith("r ") }.map { it.split(' ') }
        val post = events.filter { it.startsWith("R ") }.map { it.split(' ')[1] }
        val count = HsSystemBox.enemyBoxList().size
        check(pre.size == count && post.size == count) {
            "one target box drawn: ${pre.size} RenderEvents.SYSTEM_BOX pre and ${post.size} post callbacks for the enemy's boxes; " +
                "the original (CombatControl::RenderTarget 0x578950) draws all $count"
        }
        check(pre.all { it[2] == "true" }) { "the enemy's boxes rendered with ignoreStatus ${pre.map { it[2] }}; RenderTarget calls OnRender(true)" }
        check(plain >= 1) { "fixture: the enemy's shields icon not drawn ($plain)" }
        set("f11.rpre = true")
        val skipped = drawnIcons()
        val after = log()
        check(skipped == 0) { "the enemy shields box's render pre-empted: its icon drawn $skipped times; the pre callback's pre-empt skips SystemBox::OnRender" }
        check(after.count { it == "R ${tag(shields, false)}" } == 1) { "the pre-empted box's post callback: ${after.filter { it.startsWith("R ") }}; it still runs" }
        return "enemy render: $count boxes, ignoreStatus true, a pre-empt skips the icon"
    }

    // ---- E: every player box's KEY_DOWN pre-empted -------------------------------------------------------------------

    /** The fixture with a teleporter, cloaking (two bars each, unpowered) and a battery; shields and medbay unpowered. */
    private fun keysFixture(main: MainGame, container: GameContainer): InGameState {
        val state = fixture(main, container)
        val ship = state.player
        if (ship.teleporter == null) xyz.znix.xftl.hs.lua.LuaAdaptersWP5Ship.luaAddSystem(ship, 9)
        if (ship.cloaking == null) xyz.znix.xftl.hs.lua.LuaAdaptersWP5Ship.luaAddSystem(ship, 10)
        if (ship.backupBattery == null) xyz.znix.xftl.hs.lua.LuaAdaptersWP5Ship.luaAddSystem(ship, 12)
        for (s in listOfNotNull(ship.teleporter, ship.cloaking, ship.shields, ship.medbay)) {
            if (s.energyLevels < 2) s.energyLevels = 2
            while (s.powerSelected > 0) { val was = s.powerSelected; s.decreasePower(); if (s.powerSelected == was) break }
        }
        ship.updateAvailablePower()
        state.shipUI.updateButtons()
        move(AWAY_X, AWAY_Y)
        frames(main, container, 3)
        for (s in listOfNotNull(ship.teleporter, ship.cloaking, ship.backupBattery))
            check(HsSystemBox.existing(s) != null) { "fixture: no box for the added ${s.codename}" }
        return state
    }

    /** [glfw] pressed and let go: the selection of [sys] in the key's frame and [KEY_FRAMES] + 2 more. */
    private fun press(main: MainGame, container: GameContainer, glfw: Int, char: Int, sys: AbstractSystem): String {
        BrowserEngine.key(glfw, char, true)
        val out = StringBuilder()
        trace.setLength(0)
        fun look() {
            out.append(if (sys.boxSelected) 'Y' else '.')
            trace.append(if (sys.boxLocked) 'L' else '-').append((sys as? MainSystem)?.powerSelected ?: 0)
        }
        frames(main, container, 1)
        look()
        BrowserEngine.key(glfw, char, false)
        repeat(KEY_FRAMES + 2) { frames(main, container, 1); look() }
        return out.toString()
    }

    /** The last [press]'s frames: L while the system is locked, its power. */
    private val trace = StringBuilder()

    private val SELECTED = "Y".repeat(KEY_FRAMES) + "..."
    private val NONE = ".".repeat(KEY_FRAMES + 3)

    private fun keysPreempted(main: MainGame, container: GameContainer): String {
        val state = keysFixture(main, container)
        val ship = state.player
        val shields = ship.shields ?: error("fixture: no shields")
        val medbay = ship.medbay ?: error("fixture: no medbay")
        val tele = ship.teleporter ?: error("fixture: no teleporter")
        val cloak = ship.cloaking ?: error("fixture: no cloaking")
        val battery = ship.backupBattery ?: error("fixture: no battery")
        set("f11.on = true; f11.kd = true")
        fun power(what: String, glfw: Int, char: Char, sys: MainSystem, gains: Int, sel: String) {
            val before = sys.powerSelected
            val frames = press(main, container, glfw, char.code, sys)
            // The cloaking's power change rebuilds the engine's bar (Cloaking.powerStateChanged), which lays its buttons
            // out at the next draw: the boxes' move skips the key's frame, and the 8 frames start one later.
            val late = sys is xyz.znix.xftl.systems.Cloaking && frames == "." + sel.dropLast(1)
            check(sys.powerSelected == before + gains && (frames == sel || late)) {
                "every player box's SYSTEM_BOX_KEY_DOWN pre-empted, the $what key: power $before -> ${sys.powerSelected}, " +
                    "selection $frames (lock and power by frame $trace); the original " +
                    "${if (gains == 0) "changes nothing" else "adds a bar"}, $sel"
            }
        }
        power("shields", Input.KEY_A, 'a', shields, 0, NONE)
        power("medbay", Input.KEY_D, 'd', medbay, 0, NONE)
        power("teleporter (TeleportBox::KeyDown has no event)", Input.KEY_G, 'g', tele, 1, SELECTED)
        power("cloaking (CloakingBox::KeyDown has no event)", Input.KEY_H, 'h', cloak, 1, SELECTED)
        val events = log()
        val stray = events.filter { it.startsWith("k ${tag(tele, true)} ") || it.startsWith("k ${tag(cloak, true)} ") ||
            it.startsWith("c ${tag(tele, true)} ") || it.startsWith("c ${tag(cloak, true)} ") || it.startsWith("k e") || it.startsWith("c e") }
        check(stray.isEmpty()) {
            "events $stray: the teleporter's and cloaking's boxes never reach SystemBox::KeyDown or MouseClick, the enemy's boxes get no keys"
        }
        check(events.any { it.startsWith("k ${tag(medbay, true)} ") }) { "no SYSTEM_BOX_KEY_DOWN for the medbay box" }

        set("")
        press(main, container, Input.KEY_C, 'c'.code, cloak)
        check(cloak.active) { "every box's KEY_DOWN pre-empted, the cloak key: no cloak; CloakingBox::KeyDown (0x4dcbd0) has no event (native: the cloak starts)" }
        press(main, container, Input.KEY_B, 'b'.code, battery)
        check(battery.timeRemaining != null) { "every box's KEY_DOWN pre-empted, the battery key: not on; BatteryBox::KeyDown (0x4bc260) acts before SystemBox::KeyDown (native: it starts)" }
        return "keys pre-empted: shields and medbay blocked, teleporter and cloaking powered and selected without events, cloak and battery start"
    }

    // ---- F: power_1 --------------------------------------------------------------------------------------------------

    private fun slotKey(main: MainGame, container: GameContainer): String {
        val state = keysFixture(main, container)
        val first = state.player.mainSystems.first() as? MainSystem ?: error("fixture: no first box")
        val action = state.hotkeyManager.byID["power_1"] ?: error("fixture: no power_1 hotkey")
        val bindings = main.profile.snapshot()
        try {
            main.profile.setKeybind(action, HotkeyButton.BY_NAME.getValue("home"))
            state.updateHotkeyBindings()
            return slotKeyBound(main, container, first)
        } finally {
            main.profile.restore(bindings)
            state.updateHotkeyBindings()
        }
    }

    private fun slotKeyBound(main: MainGame, container: GameContainer, first: MainSystem): String {
        set("f11.on = true; f11.kd = true")
        val before = first.powerSelected
        val sel = press(main, container, Input.KEY_HOME, 0, first)
        val events = log().filter { it.startsWith("k ") || it.startsWith("c ") }
        check(events.firstOrNull() == "c ${tag(first, true)} true" && events.drop(1).none { it.startsWith("c ") }) {
            "power_1: events $events; the original clicks the first box (SYSTEM_BOX_MOUSE_CLICK true) " +
                "before any box's SYSTEM_BOX_KEY_DOWN (SystemControl::OnKeyDown, SystemBox::ForceMouseClick)"
        }
        check(first.powerSelected > before && sel == SELECTED) {
            "power_1 with every KEY_DOWN pre-empted: ${first.codename} $before -> ${first.powerSelected}, selection $sel; the " +
                "original adds power and selects ($SELECTED)"
        }
        set("f11.on = true; f11.mc = true")
        val mid = first.powerSelected
        val sel2 = press(main, container, Input.KEY_HOME, 0, first)
        check(first.powerSelected == mid && sel2 == SELECTED) {
            "power_1 with every MOUSE_CLICK pre-empted: ${first.codename} $mid -> ${first.powerSelected}, selection $sel2; the " +
                "original adds nothing and still selects ($SELECTED)"
        }
        return "power_1: its click first, KEY_DOWN cannot stop it, a MOUSE_CLICK pre-empt stops the bar only"
    }

    // ---- G: the order of a key's events ------------------------------------------------------------------------------

    private fun keyOrder(main: MainGame, container: GameContainer): String {
        val state = keysFixture(main, container)
        val ship = state.player
        val medbay = ship.medbay ?: error("fixture: no medbay")
        set("f11.on = true")
        press(main, container, Input.KEY_D, 'd'.code, medbay)
        val events = log().filter { it.startsWith("k ") || it.startsWith("c ") }.map { it.split(' ').take(2).joinToString(" ") }
        // the bar's boxes in order (natively, the Kestrel with teleporter, cloaking, battery, mind and hacking: shields,
        // engines, medbay, oxygen, teleporter, cloaking, mind, hacking, weapons, then piloting, sensors, doors, battery),
        // each its KEY_DOWN but the teleporter's, cloaking's and doors', the medbay's click right after its own
        val bar = ship.mainSystems + HsSystemBox.subLayout(ship, HsSystemBox.subSpacing).boxes.map { it.first }
        val want = bar.filter { it !is xyz.znix.xftl.systems.Teleporter && it !is xyz.znix.xftl.systems.Cloaking && it !is xyz.znix.xftl.systems.Doors }
            .flatMap { if (it === medbay) listOf("k ${tag(it, true)}", "c ${tag(it, true)}") else listOf("k ${tag(it, true)}") }
        check(bar.any { it is xyz.znix.xftl.systems.Teleporter } && bar.any { it is xyz.znix.xftl.systems.Cloaking } && bar.any { it is xyz.znix.xftl.systems.Doors }) {
            "fixture: the bar lacks the teleporter, cloaking or doors (${bar.map { it.codename }})"
        }
        check(events == want) {
            "the medbay key's events $events; the original $want: SystemControl::OnKeyDown calls each box's " +
                "KeyDown in turn, the medbay's click right after its own KEY_DOWN, none for the teleporter's, cloaking's and doors' boxes"
        }
        return "order: ${events.joinToString(" ")}"
    }
}
