package ftl.browser

import xyz.znix.xftl.AbstractSystem
import xyz.znix.xftl.Constants
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.hs.systems.HsSystemState
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.sys.GameContainer
import kotlin.math.abs

/**
 * The system icon's yellow outline while the system is selected.
 *
 * ShipSystem::OnRender (1.6.14 0x63a310) draws s_<name>_overlay2.png yellow (255, 255, 50) over the room's icon while
 * the system's selectedState (Selectable +4, GetSelected 0x77a710) is set and no purple outline applies (iHackEffect >= 1,
 * or bUnderAttack with the flash alpha below 0.5). The same state glows the box's icon (RenderSystemSymbol 0x63e030) and
 * its bars (0x63c310). Only the system boxes set it (SystemBox::MouseMove 0x4e2d20, every frame from CommandGui::OnLoop
 * 0x536770 through CommandGui::MouseMove 0x535e00): unless the system is locked (GetLocked 0x63bc00: an ion or
 * cooldown lock, lockCount -1, or iHackEffect >= 2), keyPressed (+0x1bc) runs down by the frame's time, paused too, and
 * the system is selected while its icon square has the mouse or keyPressed is above 0, for a box the player can click
 * (Clickable 0x7569a0: bNeedsPower) or any box of the enemy's. A power hotkey sets keyPressed to 0.15 s (SystemBox::KeyDown
 * 0x4dc9e0, SystemControl's power_<n> 0x4dd1e0), the change made or not. A focus window (the event box too) or a target
 * being picked (CombatControl::MouseMove 0x580d30's result) gives the player's boxes (-1, -1); the enemy's boxes get the
 * mouse before the target picking. Hovering a room selects the Room (Ship::HighlightRoom 0x48ed20), not the system.
 *
 * Compared with a recorded run of the original (1.6.9 + Hyperspace 1.23.2): the shields box hovered selects, the
 * piloting box and the weapons room do not; the shields hotkey with the mouse away selects for 8 frames, paused or not;
 * locked, the selection stands through a mouse move and the hotkey's time waits for the unlock (8 frames after it);
 * the event box opened over the hovered box deselects it the next frame; the enemy's shields and piloting boxes select.
 *
 * A. box hover: the shields box selects the shields (yellow outline), the piloting box, a room and empty space nothing.
 * B. hotkey: 8 frames of the outline at [CAPTURE_STEP] from the frame of the key, running or paused.
 * C. locked: a permanent lock keeps the selection through mouse moves and holds the hotkey's time until the unlock.
 * D. precedence: purple over yellow for iHackEffect >= 1, the two alternating for bUnderAttack alone.
 * E. windows: the event box and an armed weapon deselect the player's box.
 * F. enemy boxes: the enemy's shields and piloting boxes select their systems, an armed weapon or not.
 * G. touch: on the touch layout the finger on an enemy box (the target box at full size, where its glow and tooltip
 *    already followed the finger) selects its system as the mouse does; the player's boxes there take no hover.
 */
internal object GameplayParityR34Fire10Checks {
    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val stream = BrowserRandom.nativeStream
        BrowserRandom.restore("3440")
        NativeRandom.restore("3440")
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
            case("box hover") { boxHover(main, container) }
            case("hotkey") { hotkey(main, container) }
            case("locked") { locked(main, container) }
            case("precedence") { precedence(main, container) }
            case("windows") { windows(main, container) }
            case("enemy boxes") { enemyBoxes(main, container) }
            case("touch") { touchEnemyBox(main, container) }
        } finally {
            TouchMode.enabled = touchWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserRandom.nativeStream = stream
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "selected icons ok: " + results.joinToString("; ")
    }

    /** The frame step these checks run at: 50125 / 3e6 s (about 1/60 s). */
    private const val CAPTURE_STEP = 50125f / 3000000f

    /** The hotkey's frames at [CAPTURE_STEP]: 0.15 s less one step a frame from the key's own frame, above 0 for 8. */
    private const val KEY_FRAMES = 8

    /** Where nothing takes the mouse: (1000, 300). */
    private const val AWAY_X = 1000
    private const val AWAY_Y = 300

    private const val GLFW_KEY_A = 65

    /** The Kestrel, against a pirate for [enemy]; the game running, autofire off. */
    private fun fixture(main: MainGame, container: GameContainer, enemy: Boolean = false): InGameState {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, "PLAYER_SHIP_HARD")
        if (enemy) state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        state.debugFlags.noEnemyFire.set = true
        state.debugFlags.noCrewDamage.set = true
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        state.player.weapons?.setAutofire(false)
        state.setRenderingDeltaTime(CAPTURE_STEP)
        // a frame drawn: the HUD's buttons and the target box are laid out
        frame(main, container, BrowserEngine.diagnosticGraphics())
        return state
    }

    private fun sameColour(a: Colour, b: Colour) = abs(a.r - b.r) < 0.01f && abs(a.g - b.g) < 0.01f && abs(a.b - b.b) < 0.01f

    private fun same(a: Image, b: Image) =
        a.texture === b.texture && a.textureOffsetX == b.textureOffsetX && a.textureOffsetY == b.textureOffsetY

    /** The outline [sys]'s room icon draws now (its room alone): null for none. */
    private fun outline(state: InGameState, graphics: Graphics, sys: AbstractSystem): Colour? {
        val outlineImg = state.getImgIfExists(sys.blueprint.roomIconPath.removeSuffix(".png") + "2.png") ?: error("fixture: no outline picture")
        val outlines = ArrayList<Colour>()
        graphics.diagnosticTintLog = { image, c -> if (same(image, outlineImg)) outlines += Colour(c.r, c.g, c.b, c.a) }
        try {
            graphics.pushTransform()
            try { sys.room!!.renderSystemIcon(graphics) } finally { graphics.popTransform() }
            xyz.znix.xftl.rendering.DrawQueue.drain()
        } finally {
            graphics.diagnosticTintLog = null
        }
        check(outlines.size <= 1) { "fixture: the ${sys.blueprint.name} outline drawn ${outlines.size} times" }
        return outlines.firstOrNull()
    }

    private fun name(c: Colour?): String = when {
        c == null -> "none"
        sameColour(c, Constants.SYSTEM_SELECTED) -> "yellow"
        sameColour(c, Constants.SYSTEM_HACKED) -> "purple"
        else -> "(${c.r}, ${c.g}, ${c.b})"
    }

    private fun yellow(c: Colour?) = c != null && sameColour(c, Constants.SYSTEM_SELECTED)

    private fun purple(c: Colour?) = c != null && sameColour(c, Constants.SYSTEM_HACKED)

    private fun move(x: Int, y: Int) = BrowserEngine.diagnosticMouse(x, y, 0, 0)

    /** One frame: the input so far, the update (the player's boxes) and the whole frame drawn (the enemy's boxes). */
    private fun frame(main: MainGame, container: GameContainer, graphics: Graphics) {
        BrowserEngine.step(CAPTURE_STEP)
        main.render(container, graphics)
        xyz.znix.xftl.rendering.DrawQueue.drain()
    }

    private fun boxPoint(state: InGameState, name: String): IntArray {
        val r = state.shipUI.diagnosticControls().firstOrNull { it.first == name }?.second ?: error("fixture: no control $name")
        return intArrayOf(r[0] + r[2] / 2, r[1] + r[3] / 2)
    }

    /** The shields hotkey pressed and let go: the outline in the key's frame and [KEY_FRAMES] + 6 more. */
    private fun key(main: MainGame, container: GameContainer, graphics: Graphics, sys: AbstractSystem, state: InGameState): List<Colour?> {
        BrowserEngine.key(GLFW_KEY_A, 'a'.code, true)
        val out = ArrayList<Colour?>()
        frame(main, container, graphics)
        out += outline(state, graphics, sys)
        BrowserEngine.key(GLFW_KEY_A, 'a'.code, false)
        repeat(KEY_FRAMES + 6) {
            frame(main, container, graphics)
            out += outline(state, graphics, sys)
        }
        return out
    }

    private fun runs(f: List<Colour?>) = f.joinToString("") { if (yellow(it)) "Y" else if (purple(it)) "P" else if (it == null) "." else "?" }

    // ---- A: the player's boxes --------------------------------------------------------------------------------------

    private fun boxHover(main: MainGame, container: GameContainer): String {
        val graphics = BrowserEngine.diagnosticGraphics()
        val state = fixture(main, container)
        val ship = state.player
        val shields = ship.shields ?: error("fixture: no shields")
        val weapons = ship.weapons ?: error("fixture: no weapons")
        val pilot = ship.piloting ?: error("fixture: no piloting")
        val all = listOf(shields, weapons, pilot)
        fun look(): String = all.joinToString(" ") { "${it.codename} ${name(outline(state, graphics, it))}" }
        fun at(what: String, x: Int, y: Int, want: AbstractSystem?) {
            move(x, y)
            repeat(3) { frame(main, container, graphics) }
            for (s in all) {
                val c = outline(state, graphics, s)
                check(if (s === want) yellow(c) else c == null) {
                    "$what: ${look()}; the original outlines ${want?.codename ?: "nothing"} yellow " +
                        "(ShipSystem::OnRender 0x63a310 for a selected system, SystemBox::MouseMove 0x4e2d20 selects it)"
                }
                check(s.boxSelected == (s === want)) { "$what: ${s.codename} selected ${s.boxSelected}" }
            }
        }
        val sh = boxPoint(state, "systems:shields")
        val pi = boxPoint(state, "subsystems:pilot")
        at("the shields box", sh[0], sh[1], shields)
        at("the piloting box (Clickable: bNeedsPower false)", pi[0], pi[1], null)
        // the weapons room, by its middle on the screen
        val room = weapons.room!!
        val scale = state.playerShipRenderScale
        val off = state.playerShipOffsetPoint
        val rx = (off.x + scale * (room.offsetX + room.pixelWidth / 2f)).toInt()
        val ry = (off.y + scale * (room.offsetY + room.pixelHeight / 2f)).toInt()
        val probe = xyz.znix.xftl.math.Point(rx, ry)
        state.convertScreenToPlayerShip(probe)
        ship.screenPosToShipPos(probe)
        check(ship.shipToRoomPos(probe)?.room === room) { "fixture: the point ($rx, $ry) is not on the weapons room" }
        at("the weapons room (Ship::HighlightRoom selects the Room)", rx, ry, null)
        at("empty space", AWAY_X, AWAY_Y, null)
        return "box hover: shields box yellow; piloting box, weapons room, empty space none"
    }

    // ---- B: the hotkey ----------------------------------------------------------------------------------------------

    private fun hotkey(main: MainGame, container: GameContainer): String {
        val graphics = BrowserEngine.diagnosticGraphics()
        val state = fixture(main, container)
        val shields = state.player.shields ?: error("fixture: no shields")
        val want = "Y".repeat(KEY_FRAMES) + ".".repeat(7)
        move(AWAY_X, AWAY_Y)
        repeat(3) { frame(main, container, graphics) }
        val running = runs(key(main, container, graphics, shields, state))
        check(running == want) {
            "the shields hotkey, running: frames $running from the key's frame; the original (8 frames) " +
                "$want (SystemBox::KeyDown 0x4dc9e0: keyPressed 0.15 s, MouseMove takes the frame's time off first)"
        }
        repeat(10) { frame(main, container, graphics) }
        state.toggleQuickPause()
        check(state.isPaused) { "fixture: not paused" }
        frame(main, container, graphics)
        val paused = runs(key(main, container, graphics, shields, state))
        check(paused == want) {
            "the shields hotkey, paused: frames $paused; the original (paused: 8 frames) $want " +
                "(CFPS::GetSpeedFactor runs paused)"
        }
        // the shields hold their two bars: the key changed nothing and still selected them
        return "hotkey: $KEY_FRAMES frames running and paused"
    }

    // ---- C: the lock ------------------------------------------------------------------------------------------------

    private fun locked(main: MainGame, container: GameContainer): String {
        val graphics = BrowserEngine.diagnosticGraphics()
        val state = fixture(main, container)
        val shields = state.player.shields ?: error("fixture: no shields")
        val sh = boxPoint(state, "systems:shields")
        fun frames(n: Int) = List(n) { frame(main, container, graphics); outline(state, graphics, shields) }
        try {
            // selected, locked, the mouse away: the state stands until the unlock
            move(sh[0], sh[1]); frames(3)
            shields.hsLuaPermanentLock = true
            move(AWAY_X, AWAY_Y)
            val held = runs(frames(30))
            check(held == "Y".repeat(30)) {
                "selected, then locked and the mouse moved away: $held; the original keeps it " +
                    "(SystemBox::MouseMove does nothing while GetLocked 0x63bc00)"
            }
            shields.hsLuaPermanentLock = false
            val after = runs(frames(3))
            check(after == "...") { "unlocked with the mouse away: $after; the original clears it the next frame" }

            // locked, the mouse onto the box: nothing until the unlock
            shields.hsLuaPermanentLock = true
            frames(2)
            move(sh[0], sh[1])
            val none = runs(frames(30))
            check(none == ".".repeat(30)) { "locked, the mouse onto the box: $none; the original leaves it unselected" }
            shields.hsLuaPermanentLock = false
            val on = runs(frames(3))
            check(on == "YYY") { "unlocked under the mouse: $on; the original selects it the next frame" }
            move(AWAY_X, AWAY_Y); frames(3)

            // locked, the hotkey: its time waits for the unlock
            shields.hsLuaPermanentLock = true
            frames(2)
            val keyed = runs(key(main, container, graphics, shields, state)) + runs(frames(20))
            check(!keyed.contains('Y')) { "locked, the hotkey: $keyed; the original shows nothing while locked" }
            shields.hsLuaPermanentLock = false
            val later = runs(frames(KEY_FRAMES + 4))
            val want = "Y".repeat(KEY_FRAMES) + "...."
            check(later == want) {
                "the hotkey's time after the unlock: $later; the original (8 frames after the unlock) $want"
            }
        } finally {
            shields.hsLuaPermanentLock = false
        }
        return "locked: held through a move, none under the mouse, the hotkey's $KEY_FRAMES frames after the unlock"
    }

    // ---- D: precedence ----------------------------------------------------------------------------------------------

    private fun precedence(main: MainGame, container: GameContainer): String {
        val graphics = BrowserEngine.diagnosticGraphics()
        val state = fixture(main, container)
        val shields = state.player.shields ?: error("fixture: no shields")
        val sh = boxPoint(state, "systems:shields")
        fun frames(n: Int) = List(n) { frame(main, container, graphics); outline(state, graphics, shields) }
        try {
            move(sh[0], sh[1]); frames(3)
            check(shields.boxSelected) { "fixture: the shields are not selected" }
            shields.hsHackLevel = 1
            HsSystemState.of(shields).underAttack = true
            val one = runs(frames(90))
            check(one == "P".repeat(90)) { "selected and iHackEffect 1: $one; ShipSystem::OnRender draws the purple outline over the yellow" }
            shields.hsHackLevel = 0
            val alone = runs(frames(90))
            check(alone.all { it == 'P' || it == 'Y' } && alone.contains('P') && alone.contains('Y')) {
                "selected with bUnderAttack alone: $alone; the original draws purple while the flash alpha is below 0.5, else yellow"
            }
            HsSystemState.of(shields).underAttack = null
            val back = runs(frames(3))
            check(back == "YYY") { "the hack cleared, still hovered: $back" }
        } finally {
            shields.hsHackLevel = 0
            shields.hsState?.underAttack = null
        }
        return "precedence: purple at level 1, purple and yellow by the flash for bUnderAttack alone"
    }

    // ---- E: windows and the armed weapon ----------------------------------------------------------------------------

    private fun windows(main: MainGame, container: GameContainer): String {
        val graphics = BrowserEngine.diagnosticGraphics()
        val state = fixture(main, container, enemy = true)
        val shields = state.player.shields ?: error("fixture: no shields")
        val sh = boxPoint(state, "systems:shields")
        fun frames(n: Int) = List(n) { frame(main, container, graphics); outline(state, graphics, shields) }
        move(sh[0], sh[1]); frames(3)
        check(shields.boxSelected) { "fixture: the shields are not selected" }
        state.shipUI.showEventDialogue(state.eventManager["GHOST_BOARDED"].resolve(), 77)
        check(state.shipUI.diagnosticDialogue != null) { "fixture: no event box" }
        val ev = runs(frames(5))
        check(ev == ".....") {
            "the event box opened over the hovered box: $ev; the original deselects it the next frame " +
                "(the ChoiceBox is a focus window: CommandGui::MouseMove gives the boxes (-1, -1))"
        }
        state.shipUI.diagnosticCloseWindow()
        val closed = runs(frames(3))
        check(closed == "YYY") { "the event box closed, still hovered: $closed" }

        // a weapon armed: CombatControl::MouseMove picks a target, the player's boxes get (-1, -1)
        var tries = 0
        while (state.clickEvent == null && tries++ < 4) { state.shipUI.weaponHotkeyPressed(0, false); frames(1) }
        check(state.clickEvent != null) { "fixture: no weapon armed" }
        val armed = runs(frames(5))
        check(armed == ".....") { "a weapon armed over the hovered shields box: $armed; CommandGui::MouseMove gives the boxes (-1, -1)" }
        state.clickEvent = null
        val disarmed = runs(frames(3))
        check(disarmed == "YYY") { "disarmed, still hovered: $disarmed" }
        return "windows: the event box and an armed weapon deselect"
    }

    // ---- F: the enemy's boxes ---------------------------------------------------------------------------------------

    private fun enemyBoxes(main: MainGame, container: GameContainer): String {
        val graphics = BrowserEngine.diagnosticGraphics()
        val state = fixture(main, container, enemy = true)
        val enemy = state.enemy ?: error("fixture: no enemy")
        val ui = state.enemyShipUI ?: error("fixture: no target box")
        val shields = enemy.shields ?: error("fixture: the enemy has no shields")
        val pilot = enemy.piloting ?: error("fixture: the enemy has no piloting")
        val all = listOf(shields, pilot)
        fun frames(n: Int) = repeat(n) { frame(main, container, graphics) }
        frames(2)
        fun at(what: String, sys: AbstractSystem?) {
            for (s in all) {
                val c = outline(state, graphics, s)
                check(if (s === sys) yellow(c) else c == null) {
                    "$what: the enemy's ${s.codename} outline ${name(c)}; the original selects the enemy's " +
                        "${sys?.codename ?: "nothing"} (CombatControl::MouseMove 0x580d30 hands the enemy's boxes the mouse)"
                }
            }
        }
        val sp = ui.diagnosticBoxPoint(shields) ?: error("fixture: the enemy shields box not drawn")
        val pp = ui.diagnosticBoxPoint(pilot) ?: error("fixture: the enemy piloting box not drawn")
        move(sp[0], sp[1]); frames(3)
        at("the enemy's shields box", shields)
        move(pp[0], pp[1]); frames(3)
        at("the enemy's piloting box (any box of the enemy's)", pilot)
        move(AWAY_X, 140); frames(3)
        at("away from the boxes", null)
        var tries = 0
        while (state.clickEvent == null && tries++ < 4) { state.shipUI.weaponHotkeyPressed(0, false); frames(1) }
        check(state.clickEvent != null) { "fixture: no weapon armed" }
        move(sp[0], sp[1]); frames(3)
        at("a weapon armed, the enemy's shields box", shields)
        state.clickEvent = null
        return "enemy boxes: shields and piloting boxes select theirs, armed too"
    }

    // ---- G: the touch layout ----------------------------------------------------------------------------------------

    private fun touchEnemyBox(main: MainGame, container: GameContainer): String {
        TouchMode.enabled = true
        try {
            val graphics = BrowserEngine.diagnosticGraphics()
            val state = fixture(main, container, enemy = true)
            val hud = state.shipUI.touch ?: error("fixture: no touch HUD")
            val enemy = state.enemy ?: error("fixture: no enemy")
            val ui = state.enemyShipUI ?: error("fixture: no target box")
            val shields = enemy.shields ?: error("fixture: the enemy has no shields")
            val mine = state.player.shields ?: error("fixture: no shields")
            hud.diagnosticFocus(false)
            repeat(60) { frame(main, container, graphics) }
            val sp = ui.diagnosticBoxPoint(shields) ?: error("fixture: the target box is not at full size")
            move(sp[0], sp[1])
            repeat(3) { frame(main, container, graphics) }
            val c = outline(state, graphics, shields)
            check(yellow(c)) {
                "touch, the finger on the enemy's shields box: outline ${name(c)}; as the mouse, SystemBox::MouseMove selects it " +
                    "(the box's glow already followed the finger)"
            }
            check(!mine.boxSelected) { "touch: the player's shields selected without a hover" }
        } finally {
            TouchMode.enabled = false
        }
        return "touch: the finger on an enemy box selects its system"
    }
}
