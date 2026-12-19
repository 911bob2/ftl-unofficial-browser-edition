package ftl.browser

import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.SaveProfile
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.hangar.SelectShipState
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.lua.HsLua
import xyz.znix.xftl.hs.systems.HsSystemBox
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input

/**
 * What the scripts see of every ShipManager's loop and of the
 * hangar's frame, and two details of the hangar's drawing.
 *
 * A. SET_BONUS_POWER in the hangar: Hyperspace's ShipManager::OnLoop hook (CustomCrew.cpp) calls SetBonusPower with
 *    the room's crew bonus for every system of vSystemList in its order, the subsystems too, before the original's loop,
 *    whose own calls it blocks; the event (Misc.cpp's SetBonusPower hooks) runs nowhere else. The systems in Hyperspace's
 *    order: Kestrel A 6, 8, 7, 5, 2, 0, 1, 3 in the build's loop and each frame, before the crew's CREW_LOOP and
 *    SHIP_LOOP; Multiverse's Kestrel 8, 1, 5, 2, 6, 7, 0, 3 and Rhyme A 11, 11, 20, 12, 8, 1, 5, 14, 2, 6, 7, 0, 9.
 * B. SET_BONUS_POWER in flight: each loop of each ship raises it once per system in vSystemList's order; a power change
 *    raises none; a Lua SetBonusPower call raises it once, with the amount called, and its result is the bonus.
 * C. CHOICE_BOX: ShipBuilder::OnRender ends with introScreen.OnRender, which Hyperspace wraps in CHOICE_BOX: one in each
 *    hangar frame after the system boxes.
 * D. Rhyme A in Multiverse's hangar (as the original's recording shows): the teleporter's pads are off, as its
 *    ShipManager's 7 reactor bars are spent on the systems before it, and the floor grid lies over the rooms' layer 0
 *    animations (a line is the chaos floor at 3/4: 243,210,211 -> 182,157,158).
 *    In vanilla data the grid lies over the low oxygen stripes of a room the Lanius
 *    left airless (the original's 1.6.14 hangar frame of Lanius A).
 */
internal object GameplayParityR34Fire15Checks {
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
        try {
            TouchMode.enabled = false
            BrowserEngine.viewSize(1280, 720)
            if (HS.luaActive) {
                register()
                results += hangar(main, container)
                results += flight(main, container)
            } else {
                results += "no Hyperspace Lua: no SET_BONUS_POWER or CHOICE_BOX"
            }
            results += grid(main, container)
        } finally {
            if (HS.luaActive) lua("f15.on = false; f15.log = {}; f15.pre = nil")
            BrowserEngine.resetInput()
            TouchMode.enabled = touchWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserRandom.nativeStream = stream
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        return "bonus power and hangar frame ok: " + results.joinToString("; ")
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

    private fun press(main: MainGame, container: GameContainer, key: Int) {
        BrowserEngine.key(key, 0, true)
        frames(main, container, 1)
        BrowserEngine.key(key, 0, false)
    }

    /** A first start: a profile with only the first ship and the hangar of a new process. */
    private fun <T> firstProfile(main: MainGame, block: () -> T): T {
        val saved = main.profile.save()
        main.profile.load(SaveProfile.createBlank().save())
        try {
            return xyz.znix.xftl.hs.crew.HsHangarIds.asNewProcess(block)
        } finally {
            main.profile.load(saved)
        }
    }

    private fun lua(code: String) {
        HsLua.runString("bonus-power-events", code)?.let { error("lua: $it") }
    }

    /**
     * The recorder, as words: "B ship type amount" for SET_BONUS_POWER (f15.pre: the system type whose event pre-empts),
     * "CL id" for CREW_LOOP, "SL ship" for SHIP_LOOP, "C ship" for CONSTRUCT_SHIP_MANAGER and the hangar's render events
     * MAIN_MENU, SYSTEM_BOX and CHOICE_BOX as "NAME>" and "NAME<".
     */
    private fun register() {
        lua("""
if not f15_reg then
  f15_reg = true
  f15 = { on = false, log = {}, pre = nil }
  local function add(s) if f15.on then f15.log[#f15.log + 1] = s end end
  local function g(f) local ok, v = pcall(f); if ok then return tostring(v) else return 'ERR' end end
  local I = Defines.InternalEvents
  local R = Defines.RenderEvents
  script.on_internal_event(I.SET_BONUS_POWER, function(s, amount)
    add('B ' .. g(function() return s._shipObj.iShipId end) .. ' ' .. g(function() return s.iSystemType end) .. ' ' .. tostring(amount))
    if f15.on and f15.pre ~= nil and s.iSystemType == f15.pre then return Defines.Chain.PREEMPT end
  end)
  script.on_internal_event(I.CREW_LOOP, function(c) add('CL ' .. g(function() return c.extend.selfId end)) end)
  script.on_internal_event(I.SHIP_LOOP, function(sm) add('SL ' .. g(function() return sm.iShipId end)) end)
  script.on_internal_event(I.CONSTRUCT_SHIP_MANAGER, function(sm) add('C ' .. g(function() return sm.iShipId end)) end)
  for _, e in ipairs({ 'MAIN_MENU', 'SYSTEM_BOX', 'CHOICE_BOX' }) do
    script.on_render_event(R[e], function() add(e .. '>') end, function() add(e .. '<') end)
  end
end
""")
    }

    /** The recorded words since the last call (whole floats as integers). */
    private fun take(): List<String> {
        val out = ArrayList<String>()
        HsLua.sink = { _, t -> if (t.startsWith("F15 ")) out += t.trim().removePrefix("F15 ") }
        try {
            lua("for _, l in ipairs(f15.log) do print('F15 ' .. l) end; f15.log = {}")
        } finally {
            HsLua.sink = null
        }
        return out.map { w -> w.split(' ').joinToString(" ") { it.replace(Regex("^(-?\\d+)\\.0$"), "$1") } }
    }

    private fun runString(expr: String): String {
        var got = ""
        HsLua.sink = { _, t -> if (t.startsWith("F15V ")) got = t.trim().removePrefix("F15V ") }
        try {
            lua("print('F15V ' .. tostring($expr))")
        } finally {
            HsLua.sink = null
        }
        return got
    }

    private fun diff(got: List<String>, want: List<String>): String {
        val i = (0 until minOf(got.size, want.size)).firstOrNull { got[it] != want[it] } ?: minOf(got.size, want.size)
        return "at $i of ${want.size}: got ${got.subList(i, minOf(got.size, i + 6))} (${got.size} words), native " +
            "${want.subList(i, minOf(want.size, i + 6))}; got ${got.joinToString(",")}"
    }

    // ---- A and C: the hangar ---------------------------------------------------------------------------------------

    private val KESTREL_BONUS = listOf(6, 8, 7, 5, 2, 0, 1, 3)
    private val MV_KESTREL_BONUS = listOf(8, 1, 5, 2, 6, 7, 0, 3)
    private val RHYME_BONUS = listOf(11, 11, 20, 12, 8, 1, 5, 14, 2, 6, 7, 0, 9)

    /** One ShipManager::OnLoop of the hangar's ship (iShipId 0): the bonus per system, the crew's loop, SHIP_LOOP. */
    private fun loop(bonus: List<Int>, crew: List<Int>): List<String> =
        bonus.map { "B $it" } + crew.map { "CL $it" } + "SL 0"

    /** The loop's words, the amounts left out (a recorded run of the original has the systems only). */
    private fun loopWords(words: List<String>): List<String> = words.mapNotNull { w ->
        when {
            w.startsWith("B ") -> w.split(' ').let { "B ${it[2]}" }
            w.startsWith("CL ") || w.startsWith("SL ") || w.startsWith("C ") -> w
            else -> null
        }
    }

    /** From the first CONSTRUCT_SHIP_MANAGER. */
    private fun fromBuild(words: List<String>): List<String> {
        val i = words.indexOfFirst { it.startsWith("C ") }
        return if (i < 0) words else words.subList(i, words.size)
    }

    private fun frameRender(boxes: Int): List<String> =
        listOf("MAIN_MENU>") + List(boxes) { listOf("SYSTEM_BOX>", "SYSTEM_BOX<") }.flatten() +
            listOf("CHOICE_BOX>", "CHOICE_BOX<", "MAIN_MENU<")

    private fun isRender(w: String) = w.endsWith(">") || w.endsWith("<")

    private fun hangar(main: MainGame, container: GameContainer): String = firstProfile(main) {
        val out = ArrayList<String>()
        lua("f15.log = {}; f15.on = true")
        try {
            main.switchToShipSelect()
            val hangar = main.currentState as SelectShipState
            move(1000, 600)
            val opened = take()
            frames(main, container, 1)
            val first = take()
            val mv = hangar.selectedShipId == "PLAYER_SHIP_MVKESTREL"
            if (!mv && hangar.selectedShipId != "PLAYER_SHIP_HARD") return@firstProfile "the hangar opens on ${hangar.selectedShipId} here"
            // A: the open's builds, each with its loop, and the first frame's loop
            val openWant = if (mv) listOf("C 0") + loop(KESTREL_BONUS, listOf(101, 102, 103)) + "C 0" +
                loop(MV_KESTREL_BONUS, listOf(104, 105, 106)) + loop(MV_KESTREL_BONUS, listOf(104, 105, 106))
            else listOf("C 0") + loop(KESTREL_BONUS, listOf(101, 102, 103)) + loop(KESTREL_BONUS, listOf(101, 102, 103))
            val openGot = fromBuild(loopWords(opened + first))
            check(openGot == openWant) {
                "the hangar's open: ${diff(openGot, openWant)}; ShipManager::OnLoop gives every system of vSystemList its " +
                    "SetBonusPower, so SET_BONUS_POWER, before the crew's loop"
            }
            // A and C: a steady frame
            frames(main, container, 2)
            take()
            frames(main, container, 1)
            val frame = take()
            val boxes = generateSequence(0) { it + 1 }.takeWhile { HsSystemBox.hangarBox(it) != null }.count()
            val renderWant = frameRender(boxes)
            val renderGot = frame.filter { isRender(it) }
            check(renderGot == renderWant) {
                "a hangar frame's MAIN_MENU, SYSTEM_BOX and CHOICE_BOX: ${diff(renderGot, renderWant)}; ShipBuilder::OnRender " +
                    "ends with introScreen.OnRender inside CHOICE_BOX"
            }
            val loopWant = if (mv) loop(MV_KESTREL_BONUS, listOf(104, 105, 106)) else loop(KESTREL_BONUS, listOf(101, 102, 103))
            val loopGot = loopWords(frame)
            check(loopGot == loopWant) { "a hangar frame's loop: ${diff(loopGot, loopWant)}" }
            out += "hangar: ${if (mv) "Multiverse's Kestrel" else "Kestrel A"}'s open and frame loops with SET_BONUS_POWER " +
                "${if (mv) MV_KESTREL_BONUS else KESTREL_BONUS}, a frame's CHOICE_BOX after its $boxes system boxes"

            if (mv) {
                // A: Rhyme A, its 13 systems with both artillery systems
                lua("Hyperspace.CustomShipUnlocks.instance:UnlockShip('PLAYER_SHIP_RHYME', true, false, false)")
                frames(main, container, 1)
                take()
                press(main, container, Input.KEY_RIGHT)
                val switched = fromBuild(loopWords(take()))
                val switchWant = listOf("C 0") + loop(RHYME_BONUS, listOf(107, 108, 109))
                val switchGot = switched.subList(0, minOf(switched.size, switchWant.size))
                check(switchGot == switchWant) { "Right to Rhyme A: ${diff(switchGot, switchWant)}" }
                frames(main, container, 1)
                take()
                frames(main, container, 1)
                val rhyme = loopWords(take())
                val rhymeWant = loop(RHYME_BONUS, listOf(107, 108, 109))
                check(rhyme == rhymeWant) { "Rhyme A's frame loop: ${diff(rhyme, rhymeWant)}" }
                out += "Rhyme A: SET_BONUS_POWER $RHYME_BONUS in its build and each frame"
                // D: its teleporter's pads
                move(1075, 375)
                frames(main, container, 20)
                val pad = mean(527, 166, 8, 8)
                val padWant = listOf(182, 180, 170)
                check((0..2).all { kotlin.math.abs(pad[it] - padWant[it]) <= 10 }) {
                    "Rhyme A's teleporter pad at (527, 166) is $pad, native $padWant (teleporter_off: the hangar's ShipManager " +
                        "spends its 7 reactor bars on the systems before the teleporter; lit 202,194,158)"
                }
                out += "Rhyme A's teleporter pads off ($pad)"
            }
        } finally {
            lua("f15.on = false; f15.log = {}")
        }
        out.joinToString(", ")
    }

    // ---- B: in flight ------------------------------------------------------------------------------------------------

    /** Each ship's bonus words, split at its SHIP_LOOP: one list of system types per loop. */
    private fun perLoop(words: List<String>, ship: Int): List<List<Int>> {
        val loops = ArrayList<List<Int>>()
        var cur = ArrayList<Int>()
        for (w in words) {
            val p = w.split(' ')
            if (p[0] == "B" && p[1] == "$ship") cur += p[2].toInt()
            if (p[0] == "SL" && p[1] == "$ship") { loops += cur; cur = ArrayList() }
        }
        if (cur.isNotEmpty()) loops += cur
        return loops
    }

    private fun types(ship: xyz.znix.xftl.Ship): List<Int> =
        xyz.znix.xftl.hs.lua.HsShipLuaState.systemList(ship).map { xyz.znix.xftl.hs.systems.HsSystems.nameToId(it.codename) }

    private fun flight(main: MainGame, container: GameContainer): String {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, "PLAYER_SHIP_HARD")
        state.debugFlags.noEnemyFire.set = true
        state.debugFlags.noCrewDamage.set = true
        state.setRenderingDeltaTime(CAPTURE_STEP)
        val spec = listOf("PIRATE", "REBEL", "AUTO_ASSAULT").firstNotNullOfOrNull { runCatching { state.eventManager.getShip(it) }.getOrNull() }
            ?: error("no enemy to spawn")
        state.debugSpawnShip(spec, Difficulty.NORMAL, 0, 71)
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        frames(main, container, 3)
        val player = state.player
        val enemy = state.enemy ?: error("no enemy")
        val out = ArrayList<String>()
        lua("f15.log = {}; f15.on = true")
        try {
            // each loop of each ship: every system once, in vSystemList's order (the Kestrel's as the original's hangar ship)
            frames(main, container, 4)
            val words = take()
            // the player's Kestrel A in vSystemList's order as the original's hangar ship has it
            check(types(player) == KESTREL_BONUS) { "the player's vSystemList is ${types(player)}, native $KESTREL_BONUS" }
            for ((ship, want) in listOf(player to KESTREL_BONUS, enemy to types(enemy))) {
                val id = if (ship === player) 0 else 1
                val loops = perLoop(words, id)
                check(loops.size >= 3 && loops.all { it == want }) {
                    "ship $id's loops raised SET_BONUS_POWER $loops; ShipManager::OnLoop (CustomCrew.cpp) raises it once per " +
                        "system of vSystemList, subsystems too, each loop: $want"
                }
            }
            out += "flight: each loop of both ships raises SET_BONUS_POWER once per system (player $KESTREL_BONUS, enemy ${types(enemy)})"

            // a power change raises none
            val engines = player.engines ?: error("no engines")
            take()
            engines.decreasePower()
            engines.increasePower()
            player.updateAvailablePower()
            val changed = take().filter { it.startsWith("B ") }
            check(changed.isEmpty()) { "a power change raised $changed; only ShipManager::OnLoop and SetBonusPower calls raise SET_BONUS_POWER" }

            // a Lua SetBonusPower call raises it once, with the amount called, and its result is the bonus
            lua("Hyperspace.ships.player:GetSystem(1):SetBonusPower(1, 0)")
            val called = take().filter { it.startsWith("B ") }
            check(called == listOf("B 0 1 1")) {
                "SetBonusPower(1, 0) on the engines raised $called; Hyperspace's SetBonusPower hook raises SET_BONUS_POWER once (B 0 1 1)"
            }
            check(engines.forcedPower == 1) { "SetBonusPower(1, 0): the engines' bonus is ${engines.forcedPower}, want 1" }
            // a PREEMPT leaves the bonus as it was
            lua("f15.pre = 1")
            lua("Hyperspace.ships.player:GetSystem(1):SetBonusPower(0, 0)")
            val kept = engines.forcedPower
            lua("f15.pre = nil")
            take()
            check(kept == 1) { "a pre-empted SetBonusPower(0, 0): the engines' bonus is $kept, want 1 (the original's is not called)" }
            frames(main, container, 2)
            take()
            out += "a power change raises none; SetBonusPower raises it once and a PREEMPT keeps the bonus"
        } finally {
            lua("f15.on = false; f15.log = {}; f15.pre = nil")
        }
        return out.joinToString(", ")
    }

    // ---- D: the floor grid over the rooms' layer 0 animations ---------------------------------------------------------

    /** The mean RGB of a rectangle of the frame just drawn. */
    private fun mean(x: Int, y: Int, w: Int, h: Int): List<Int> {
        val px = BrowserPixels.read(x, y, w, h)
        val sum = IntArray(3)
        for (i in 0 until w * h) for (c in 0..2) sum[c] += px[i * 4 + c].toInt() and 0xff
        return sum.map { it / (w * h) }
    }

    /**
     * Rhyme A shown (Multiverse): a vertical grid line of room 0's chaos floor (x 763, y 158..185) against the columns
     * beside it, red channel: native 0.749 (the line over the animation; 0.881 with the line under it). Elsewhere: the
     * order alone, a room with an animation of layer 0 drawn before its grid ([xyz.znix.xftl.layout.Room]).
     */
    private fun grid(main: MainGame, container: GameContainer): String {
        return firstProfile(main) {
            main.switchToShipSelect()
            val hangar = main.currentState as SelectShipState
            if (hangar.selectedShipId != "PLAYER_SHIP_MVKESTREL") return@firstProfile lanius(main, container, hangar)
            lua("Hyperspace.CustomShipUnlocks.instance:UnlockShip('PLAYER_SHIP_RHYME', true, false, false)")
            move(1075, 375)
            frames(main, container, 1)
            press(main, container, Input.KEY_RIGHT)
            frames(main, container, 20)
            check(hangar.selectedShipId == "PLAYER_SHIP_RHYME") { "Right showed ${hangar.selectedShipId}" }
            val line = mean(763, 158, 1, 28)
            val left = mean(762, 158, 1, 28)
            val right = mean(764, 158, 1, 28)
            val ratio = line[0].toFloat() / ((left[0] + right[0]) / 2f)
            check(kotlin.math.abs(ratio - 0.75f) < 0.05f) {
                "Rhyme A's grid line at x 763 is $line beside $left and $right: red ${"%.3f".format(ratio)} of its neighbours, " +
                    "native 0.749 (the grid over the chaos floor's animation; under it 0.881)"
            }
            "grid: Rhyme A's line over the chaos floor (${"%.3f".format(ratio)})"
        }
    }

    /**
     * Lanius A in the hangar (vanilla data): a grid line of a room its crew left airless (x 609, y 177..183) lies over the
     * low oxygen stripes, 3/4 of the stripe's 252,143,133 (the original: 189,107,100; stripes over the line would give
     * 219,121,112).
     */
    private fun lanius(main: MainGame, container: GameContainer, hangar: SelectShipState): String =
        BrowserGameplayParityDiagnostics.vanillaOnly("grid: Lanius A's airless room") {
            val ship = hangar.ships.firstOrNull { it.name == "PLAYER_SHIP_ANAEROBIC" } ?: return@vanillaOnly "grid: no Lanius A"
            move(1075, 375)
            hangar.previewShip(ship)
            frames(main, container, 5)
            val line = mean(609, 177, 1, 7)
            val want = listOf(189, 107, 100)
            check((0..2).all { kotlin.math.abs(line[it] - want[it]) <= 8 }) {
                "Lanius A's grid line over its airless room at (609, 177) is $line, native $want (the line over the low oxygen " +
                    "stripes, 3/4 of 252,143,133; under them 219,121,112)"
            }
            "grid: Lanius A's line over the low oxygen stripes ($line)"
        }
}
