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
 * The hangar's ShipManager lives as the original's does.
 *
 * ShipBuilder builds each ship it shows as a ShipManager, with its constructor events where it happens, and loops and
 * draws it every frame; the run then keeps the last one as the player's ship. The original raises its internal and
 * render events in this order (compared with recorded runs of Hyperspace's Kestrel and Multiverse's Rhyme A):
 *  - each build: CONSTRUCT_SHIP_MANAGER, every room's CONSTRUCT_ROOM, CONSTRUCT_SHIP_SYSTEM in CreateSystems' order,
 *    the weapons' CONSTRUCT_PROJECTILE_FACTORY, the crew's CONSTRUCT_CREWMEMBER with the ids the build draws (101..103,
 *    the next build 104..106), one ShipManager::OnLoop (SET_BONUS_POWER per system in vSystemList's order, CREW_LOOP,
 *    SHIP_LOOP), then the boxes' CONSTRUCT_SYSTEM_BOX and the frame's loop;
 *  - every frame: MAIN_MENU around SHIP_MANAGER (SHIP_HULL with SHIP_ENGINES inside, SHIP_FLOOR, SHIP_BREACHES,
 *    SHIP_SPARKS, CREW_MEMBER_HEALTH per crew member), then the boxes' SYSTEM_BOX; and the loop as above;
 *  - the run's start: no constructor event; ship.table, every system's and crew member's table hold what the last
 *    build's handlers and the hangar's SHIP_LOOP handlers wrote.
 *
 * A. builds: the open's and a switch's events in order, as native.
 * B. frame: one hangar frame's render and loop events, as native.
 * C. run: the run's start raises no constructor event, its ship is the hangar ship's userdata, with its tables.
 * D. streams: hangar frames whose SHIP_LOOP draws Hyperspace.random32 leave the run's streams as they were.
 * E. draw (Multiverse): Rhyme A's thrusters, chaos room floors and Multiverse's preview of uninstalled systems draw as
 *    the original's.
 */
internal object GameplayParityR34Fire14Checks {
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
            if (HS.luaActive) results += hangar(main, container)
            else results += "no Hyperspace Lua: the hangar's ShipManager raises no events"
        } finally {
            BrowserEngine.resetInput()
            TouchMode.enabled = touchWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserRandom.nativeStream = stream
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        return "hangar ShipManager ok: " + results.joinToString("; ")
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

    /**
     * A first start while [block] runs: the profile of one (only the first ship unlocked) and
     * the hangar of a new process (no ship shown before, so Open builds Kestrel A first).
     */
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
        HsLua.runString("hangar-ship-events", code)?.let { error("lua: $it") }
    }

    private val INTERNAL = listOf("CONSTRUCT_ROOM", "CONSTRUCT_PROJECTILE_FACTORY")
    private val RENDER = listOf("MAIN_MENU", "SHIP_MANAGER", "SHIP_HULL", "SHIP_ENGINES", "SHIP_FLOOR", "SHIP_BREACHES",
        "SHIP_SPARKS", "CREW_MEMBER_HEALTH", "SYSTEM_BOX")

    /**
     * The recorder: the events above as words (C_ for a constructor; the system type, crew id or ship id after it), and
     * while in the hangar the last build's mark in ship.table, every system's and crew member's table and the loops in
     * ship.table.
     */
    private fun register() {
        val sb = StringBuilder()
        sb.append("""
if not hsev_reg then
  hsev_reg = true
  hsev = { on = false, log = {}, build = 0, loops = 0, keep = nil, hangar = false, rnd = false, errs = {} }
  local function add(s) if hsev.on then hsev.log[#hsev.log + 1] = s end end
  local function g(f) local ok, v = pcall(f); if ok then return tostring(v) else return 'ERR' end end
  local I = Defines.InternalEvents
  local R = Defines.RenderEvents
  script.on_internal_event(I.CONSTRUCT_SHIP_MANAGER, function(sm)
    if hsev.on and hsev.hangar then
      hsev.build = hsev.build + 1
      sm.table.hsev = 'build' .. hsev.build
      hsev.keep = sm
    end
    add('C_SHIP_MANAGER ' .. g(function() return sm.iShipId end))
  end)
  script.on_internal_event(I.CONSTRUCT_SHIP_SYSTEM, function(s)
    if hsev.on and hsev.hangar then s.table.hsev = 'build' .. hsev.build end
    add('C_SHIP_SYSTEM ' .. g(function() return s.iSystemType end))
  end)
  script.on_internal_event(I.CONSTRUCT_CREWMEMBER, function(c)
    if hsev.on and hsev.hangar then c.table.hsev = 'build' .. hsev.build end
    add('C_CREWMEMBER ' .. g(function() return c.extend.selfId end))
  end)
  script.on_internal_event(I.CONSTRUCT_SYSTEM_BOX, function(b)
    if b.bPlayerUI then return end
    add('C_SYSTEM_BOX ' .. g(function() return b.pSystem.iSystemType end))
  end)
  script.on_internal_event(I.SHIP_LOOP, function(sm)
    if hsev.on and hsev.hangar then
      hsev.loops = hsev.loops + 1
      sm.table.hsevLoops = hsev.loops
      if hsev.rnd then Hyperspace.random32() end
    end
    add('SHIP_LOOP ' .. g(function() return sm.iShipId end))
  end)
  script.on_internal_event(I.CREW_LOOP, function(c) add('CREW_LOOP ' .. g(function() return c.extend.selfId end)) end)
  script.on_internal_event(I.SET_BONUS_POWER, function(s) add('SET_BONUS_POWER ' .. g(function() return s.iSystemType end)) end)
""")
        for (e in INTERNAL) sb.append("  script.on_internal_event(I.$e, function() add('${e.replace("CONSTRUCT_", "C_")}') end)\n")
        for (e in RENDER) sb.append("  script.on_render_event(R.$e, function() add('$e>') end, function() add('$e<') end)\n")
        sb.append("end\n")
        lua(sb.toString())
    }

    /** The recorded words since the last call. */
    private fun take(): List<String> {
        val out = ArrayList<String>()
        HsLua.sink = { _, t -> if (t.startsWith("HSEV ")) out += t.trim().removePrefix("HSEV ") }
        try {
            lua("for _, l in ipairs(hsev.log) do print('HSEV ' .. l) end; hsev.log = {}")
        } finally {
            HsLua.sink = null
        }
        // Lua 5.3 prints whole floats as 101.0
        return out.map { it.replace(Regex("(\\d)\\.0$"), "$1") }
    }

    // ---- native sequences (constructors, the loop's events and the boxes) -------------------------------------

    private fun build(ship: Int, rooms: Int, systems: List<Int>, factories: List<Int>, crew: List<Int>, bonus: List<Int>,
                      boxes: List<Int>): List<String> {
        val out = ArrayList<String>()
        out += "C_SHIP_MANAGER $ship"
        repeat(rooms) { out += "C_ROOM" }
        // a factory follows the system it belongs to (factories: the systems' indices after which one is made, -1 at the end)
        for ((i, s) in systems.withIndex()) {
            out += "C_SHIP_SYSTEM $s"
            repeat(factories.count { it == i }) { out += "C_PROJECTILE_FACTORY" }
        }
        repeat(factories.count { it == -1 }) { out += "C_PROJECTILE_FACTORY" }
        for (c in crew) out += "C_CREWMEMBER $c"
        out += loop(ship, crew, bonus)
        for (b in boxes) out += "C_SYSTEM_BOX $b"
        return out
    }

    /**
     * The loop's CREW_LOOP and SHIP_LOOP. Its SET_BONUS_POWER ([bonus], native vSystemList's order, subsystems too) is
     * compared by [GameplayParityR34Fire15Checks]; [bonusNote] reports it here.
     */
    private fun loop(ship: Int, crew: List<Int>, @Suppress("UNUSED_PARAMETER") bonus: List<Int>): List<String> =
        crew.map { "CREW_LOOP $it" } + "SHIP_LOOP $ship"

    private val KESTREL_SYSTEMS = listOf(0, 6, 8, 7, 5, 2, 1, 3)
    private val KESTREL_BONUS = listOf(6, 8, 7, 5, 2, 0, 1, 3)
    private val KESTREL_BOXES = listOf(0, 1, 2, 3, 5, 6, 7, 8)

    /** In the original (Hyperspace and Multiverse): Kestrel A built on the open, crew 101..103. */
    private val KESTREL_OPEN = build(0, 17, KESTREL_SYSTEMS, listOf(-1, -1), listOf(101, 102, 103), KESTREL_BONUS, KESTREL_BOXES)
    /** In the original (Hyperspace): Right builds it again, crew 104..106. */
    private val KESTREL_RIGHT = build(0, 17, KESTREL_SYSTEMS, listOf(-1, -1), listOf(104, 105, 106), KESTREL_BONUS, KESTREL_BOXES)
    /** In the original (Multiverse): then Multiverse's Kestrel, crew 104..106. */
    private val MV_KESTREL_OPEN = KESTREL_OPEN + build(0, 21, listOf(0, 8, 1, 5, 2, 6, 7, 3), listOf(-1, -1), listOf(104, 105, 106),
        listOf(8, 1, 5, 2, 6, 7, 0, 3), KESTREL_BOXES)
    private val MV_KESTREL_LOOP = loop(0, listOf(104, 105, 106), listOf(8, 1, 5, 2, 6, 7, 0, 3))
    /** In the original (Multiverse): Right after Rhyme A's unlock builds it, its two artillery systems each with a factory. */
    private val RHYME_RIGHT = build(0, 23, listOf(0, 11, 11, 20, 12, 8, 1, 5, 14, 2, 6, 7, 9), listOf(1, 2), listOf(107, 108, 109),
        listOf(11, 11, 20, 12, 8, 1, 5, 14, 2, 6, 7, 0, 9), listOf(0, 1, 2, 5, 9, 11, 11, 14, 20, 6, 7, 8, 12))
    private val RHYME_LOOP = loop(0, listOf(107, 108, 109), listOf(11, 11, 20, 12, 8, 1, 5, 14, 2, 6, 7, 0, 9))

    /** In the original: one hangar frame's render events with 3 crew and [boxes] boxes (CHOICE_BOX left out). */
    private fun frameRender(boxes: Int): List<String> = listOf("MAIN_MENU>", "SHIP_MANAGER>", "SHIP_HULL>", "SHIP_ENGINES>",
        "SHIP_ENGINES<", "SHIP_HULL<", "SHIP_FLOOR>", "SHIP_FLOOR<", "SHIP_BREACHES>", "SHIP_BREACHES<", "SHIP_SPARKS>",
        "SHIP_SPARKS<") + List(3) { listOf("CREW_MEMBER_HEALTH>", "CREW_MEMBER_HEALTH<") }.flatten() + "SHIP_MANAGER<" +
        List(boxes) { listOf("SYSTEM_BOX>", "SYSTEM_BOX<") }.flatten() + "MAIN_MENU<"

    private fun isLoop(w: String) = w.startsWith("CREW_LOOP") || w.startsWith("SHIP_LOOP")
    private fun isBuild(w: String) = w.startsWith("C_") || isLoop(w)
    private fun isRender(w: String) = w.endsWith(">") || w.endsWith("<")

    /** From the first CONSTRUCT_SHIP_MANAGER (a first ship of the process brings the dummy crew member before it). */
    private fun builds(words: List<String>): List<String> {
        val b = words.filter { isBuild(it) }
        val i = b.indexOfFirst { it.startsWith("C_SHIP_MANAGER") }
        return if (i < 0) b else b.subList(i, b.size)
    }

    private fun diff(got: List<String>, want: List<String>): String {
        val i = (0 until minOf(got.size, want.size)).firstOrNull { got[it] != want[it] } ?: minOf(got.size, want.size)
        return "at $i of ${want.size}: got ${got.subList(i, minOf(got.size, i + 6))} (${got.size} words), native " +
            "${want.subList(i, minOf(want.size, i + 6))}; got ${squeeze(got)}"
    }

    /** Repeated words as one with a count. */
    private fun squeeze(words: List<String>): String {
        val out = ArrayList<String>()
        var i = 0
        while (i < words.size) {
            var j = i
            while (j < words.size && words[j] == words[i]) j++
            out += if (j - i > 1) "${words[i]}*${j - i}" else words[i]
            i = j
        }
        return out.joinToString(",")
    }

    /** The port's SET_BONUS_POWER words of [frame] against the original's per-frame order (reported, not compared). */
    private fun bonusNote(frame: List<String>, native: List<Int>): String =
        "SET_BONUS_POWER ${frame.filter { it.startsWith("SET_BONUS_POWER") }.map { it.substringAfter(' ') }} (native $native)"

    private fun hangar(main: MainGame, container: GameContainer): String = firstProfile(main) {
        register()
        lua("hsev.log = {}; hsev.build = 0; hsev.loops = 0; hsev.keep = nil; hsev.hangar = true; hsev.on = true")
        val out = ArrayList<String>()
        try {
            // A: the open (ShipBuilder::Open) and the first frame's loop
            main.switchToShipSelect()
            val hangar = main.currentState as SelectShipState
            move(1000, 600)
            val opened = take()
            frames(main, container, 1)
            val first = take()
            val mv = hangar.selectedShipId == "PLAYER_SHIP_MVKESTREL"
            if (!mv && hangar.selectedShipId != "PLAYER_SHIP_HARD") return@firstProfile "the hangar opens on ${hangar.selectedShipId} here"
            val openWant = if (mv) MV_KESTREL_OPEN + MV_KESTREL_LOOP else KESTREL_OPEN + loop(0, listOf(101, 102, 103), KESTREL_BONUS)
            val openGot = builds(opened + first.filter { isLoop(it) })
            check(openGot == openWant) {
                "the hangar's open: ${diff(openGot, openWant)}; ShipBuilder builds the shown ship as a ShipManager with its " +
                    "constructor events, loops it once, then makes the boxes; last build error " +
                    xyz.znix.xftl.hs.ship.HsHangarShip.lastError
            }
            out += "open: ${openWant.count { it.startsWith("C_") }} constructor events and the loop as native"

            // B: a steady frame
            frames(main, container, 2)
            take()
            frames(main, container, 1)
            val frame = take()
            val renderWant = frameRender(generateSequence(0) { it + 1 }.takeWhile { HsSystemBox.hangarBox(it) != null }.count())
            val renderGot = frame.filter { isRender(it) }
            check(renderGot == renderWant) {
                "a hangar frame's render events: ${diff(renderGot, renderWant)}; ShipBuilder::OnRender draws its ShipManager " +
                    "inside MAIN_MENU"
            }
            val loopWant = if (mv) MV_KESTREL_LOOP else loop(0, listOf(101, 102, 103), KESTREL_BONUS)
            val loopGot = frame.filter { isLoop(it) }
            check(loopGot == loopWant) {
                "a hangar frame's loop: ${diff(loopGot, loopWant)}; ShipBuilder::OnLoop runs its ShipManager's OnLoop"
            }
            out += "frame: ${renderWant.size} render and ${loopWant.size} loop events as native, " +
                bonusNote(frame, if (mv) listOf(8, 1, 5, 2, 6, 7, 0, 3) else KESTREL_BONUS)

            // D: the hangar's Lua draws leave the run's streams
            lua("hsev.rnd = true")
            val streams = NativeRandom.snapshot() + "/" + BrowserRandom.snapshot()
            frames(main, container, 3)
            lua("hsev.rnd = false")
            val after = NativeRandom.snapshot() + "/" + BrowserRandom.snapshot()
            take()
            check(after == streams) {
                "three hangar frames whose SHIP_LOOP draws random32 moved the streams $streams -> $after; the original seeds the run after the hangar"
            }

            // A: a switch builds again (Right with only the Kestrel; Multiverse: Rhyme A unlocked, then Right)
            val switchWant: List<String>
            val loopAfter: List<String>
            if (mv) {
                lua("Hyperspace.CustomShipUnlocks.instance:UnlockShip('PLAYER_SHIP_RHYME', true, false, false)")
                frames(main, container, 1)
                take()
                switchWant = RHYME_RIGHT; loopAfter = RHYME_LOOP
            } else {
                switchWant = KESTREL_RIGHT; loopAfter = loop(0, listOf(104, 105, 106), KESTREL_BONUS)
            }
            press(main, container, Input.KEY_RIGHT)
            val switched = take()
            val switchGot = builds(switched).let { b -> b.subList(0, minOf(b.size, switchWant.size + loopAfter.size)) }
            check(switchGot == switchWant + loopAfter) {
                "Right in the hangar (${hangar.selectedShipId}): ${diff(switchGot, switchWant + loopAfter)}; the switch builds a ShipManager " +
                    "with its constructor events"
            }
            out += "Right: ${hangar.selectedShipId} built with its constructor events as native"

            // E: what the hangar's ShipManager draws of Rhyme A (Multiverse)
            if (mv) {
                frames(main, container, 1)
                take()
                val drawn = rhymeDrawn()
                check(drawn == null) { drawn!! }
                out += "draw: Rhyme A's thrusters, room animations and Multiverse's preview as native"
            }

            // C: the run keeps the hangar's ship
            frames(main, container, 2)
            take()
            val builds = runString("hsev.build")
            lua("hsev.hangar = false")
            hangar.startGame(Difficulty.NORMAL)
            val state = main.currentState as? InGameState ?: error("the run did not start: ${main.currentState}")
            state.setRenderingDeltaTime(CAPTURE_STEP)
            frames(main, container, 1)
            val started = take().filter { it.startsWith("C_") && !it.startsWith("C_SYSTEM_BOX") }
            check(started.isEmpty()) {
                "the run's start raised $started; the original's run keeps the hangar's ShipManager and raises no constructor " +
                    "event"
            }
            val row = runString("""(function()
  local p = Hyperspace.ships.player
  local sys, crew = {}, {}
  for i = 0, p.vSystemList:size() - 1 do local s = p.vSystemList[i]; sys[#sys + 1] = s.iSystemType .. '=' .. tostring(s.table.hsev) end
  for i = 0, p.vCrewList:size() - 1 do local c = p.vCrewList[i]; crew[#crew + 1] = c.extend.selfId .. '=' .. tostring(c.table.hsev) end
  return table.concat({ tostring(p.table.hsev), tostring(p.table.hsevLoops ~= nil and p.table.hsevLoops > 0), tostring(hsev.keep == p),
    p.myBlueprint.blueprintName }, ' ') .. ' | ' .. table.concat(sys, ' ') .. ' | ' .. table.concat(crew, ' ')
end)()""").replace(Regex("(\\d)\\.0(?=\\D|$)"), "$1")
            val last = "build$builds"
            val parts = row.split(" | ")
            val head = parts[0].split(' ')
            val sysOk = parts.getOrNull(1)?.split(' ')?.all { it.endsWith("=$last") } == true
            val crewOk = parts.getOrNull(2)?.split(' ')?.filter { it.isNotEmpty() }?.let { c -> c.isNotEmpty() && c.all { it.endsWith("=$last") } } == true
            check(head.getOrNull(0) == last && head.getOrNull(1) == "true" && head.getOrNull(2) == "true" && sysOk && crewOk) {
                "the run's ship reads $row; the original's run keeps the hangar's last ShipManager: ship.table, every system's and " +
                    "crew member's table from $last, the hangar's loops, the same userdata; " +
                    "the adoption: ${xyz.znix.xftl.hs.ship.HsHangarShip.lastAdopt}"
            }
            out += "run: no constructor event, the hangar's $last userdata and tables ($row)"
        } finally {
            lua("hsev.on = false; hsev.hangar = false; hsev.rnd = false; hsev.log = {}")
        }
        out.joinToString(", ")
    }

    /** The mean RGB of a rectangle of the frame just drawn. */
    private fun mean(x: Int, y: Int, w: Int, h: Int): List<Int> {
        val px = BrowserPixels.read(x, y, w, h)
        val sum = IntArray(3)
        for (i in 0 until w * h) for (c in 0..2) sum[c] += px[i * 4 + c].toInt() and 0xff
        return sum.map { it / (w * h) }
    }

    /**
     * Rhyme A shown in Multiverse's hangar (1280 x 720), compared with a recorded run of the original: the main thruster's red glow
     * (the layout's `<thrusters>`), a room's chaos floor (the rooms' `<roomAnim>`) and the chaos floor under the shade of
     * Multiverse's preview of uninstalled systems (its SHIP_SPARKS callback). Null when all three are as native.
     */
    private fun rhymeDrawn(): String? {
        val bad = ArrayList<String>()
        val glow = mean(332, 185, 40, 30)
        if (glow[0] < 200 || glow[0] - glow[1] < 60) bad += "the main thruster at (332, 185) is $glow (native red: R 233..237, G 50..121)"
        fun near(what: String, x: Int, y: Int, w: Int, h: Int, want: List<Int>) {
            val got = mean(x, y, w, h)
            if ((0..2).any { kotlin.math.abs(got[it] - want[it]) > 10 }) bad += "$what at ($x, $y) is $got (native $want)"
        }
        near("a room's chaos floor", 560, 40, 24, 20, listOf(155, 119, 122))
        near("the preview's shaded room", 456, 234, 14, 14, listOf(171, 120, 124))
        if (bad.isEmpty()) return null
        return "Rhyme A in the hangar: " + bad.joinToString("; ") + "; ShipManager::OnRender draws the layout's thrusters, " +
            "the rooms' animations and Multiverse's preview from SHIP_SPARKS"
    }

    private fun runString(expr: String): String {
        var got = ""
        HsLua.sink = { _, t -> if (t.startsWith("HSVAL ")) got = t.trim().removePrefix("HSVAL ") }
        try {
            lua("print('HSVAL ' .. tostring($expr))")
        } finally {
            HsLua.sink = null
        }
        return got
    }

    // ---- the session's scripts on the hangar's ShipManager, the run started from it and a fight ----------------------

    /**
     * Every Lua error the session's scripts raise while the hangar shows each of its ships, while a run started from
     * the hangar plays, and while a run fights a few enemies with the mouse over their boxes and the player's: JSON of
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
        val listed = HS.config?.scripts?.toSet() ?: emptySet()
        val extra = HS.scripts.filter { it !in listed }
        for (path in extra) HsLua.runScript(path)
        if (extra.isNotEmpty()) HsLua.refreshRegistrations()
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
            var hangar = main.currentState as SelectShipState
            move(640, 450)
            frames(main, container, 3)
            for (key in listOf(Input.KEY_RIGHT, Input.KEY_LEFT)) { press(main, container, key); frames(main, container, 1) }
            for (ship in hangar.ships.take(400)) {
                hangar.previewShip(ship)
                frames(main, container, 1)
                shown++
            }
            where = "hangar run"
            main.switchToShipSelect()
            hangar = main.currentState as SelectShipState
            frames(main, container, 3)
            if (hangar.canStart) {
                hangar.startGame(Difficulty.NORMAL)
                (main.currentState as? InGameState)?.let { s ->
                    s.setRenderingDeltaTime(CAPTURE_STEP)
                    frames(main, container, 30)
                }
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
            "},\"extra\":${extra.size},\"ships\":$shown,\"fights\":$fights}"
    }

    /** SHIP_ENGINES of the shown ship: its arguments and frame, and the translations and turns its callbacks make. */
    private const val ENGINES_TRACE = """
if not hsdg then
  hsdg = { n = 0, s = '', tr = {}, on = false }
  local C = Graphics.CSurface
  pcall(function()
    local tr0, ro0 = C.GL_Translate, C.GL_Rotate
    C.GL_Translate = function(...) local a = {...}; if hsdg.on then hsdg.tr[#hsdg.tr + 1] = tostring(a[1]) .. ',' .. tostring(a[2]) end; return tr0(...) end
    C.GL_Rotate = function(...) local a = {...}; if hsdg.on then hsdg.tr[#hsdg.tr + 1] = 'R' .. tostring(a[1]) end; return ro0(...) end
  end)
  local R = Defines.RenderEvents
  script.on_render_event(R.SHIP_ENGINES, function() hsdg.tr = {}; hsdg.on = true end, function(ship, vis, alpha)
    hsdg.n = hsdg.n + 1
    local ok, v = pcall(function()
      local gr = Hyperspace.ShipGraph.GetShipInfo(ship.iShipId)
      return table.concat({ ship.iShipId, tostring(vis), tostring(alpha), ship.shipImage.x, ship.shipImage.y, gr.shipBox.x, gr.shipBox.y }, ' ')
    end)
    hsdg.s = ok and v or ('ERR ' .. tostring(v))
  end)
  script.on_render_event(R.SHIP_HULL, function() end, function() hsdg.on = false end)
end
"""

    private const val ENGINES_SUMMARY = """(function() local ok, v = pcall(function()
  local sm = Hyperspace.ships(0)
  local l = sm and sm.myBlueprint.layoutFile
  local d = RapidXML.xml_document('data/' .. tostring(l) .. '.xml')
  local f = d:first_node('FTL') or d
  local h = f:first_node('mv-hullAnims')
  local n = 0
  if h then local c = h:first_node(); while c do n = n + 1; c = c:next_sibling() end end
  local a = Hyperspace.Animations:GetAnimation('rhyme_cruiser_column_1')
  return 'engines ' .. hsdg.n .. ' [' .. hsdg.s .. '] ' .. tostring(l) .. ' hullAnims ' .. tostring(h ~= nil) .. ' ' .. n ..
    ' column ' .. a.info.numFrames .. ' ' .. a.info.frameWidth .. ' calls ' .. table.concat(hsdg.tr, ' ')
end); return ok and v or ('ERR ' .. tostring(v)) end)()"""

    /**
     * The hangar as Multiverse opens it and with Rhyme A shown, as PNG data URLs (compared with a recorded
     * run of the original: the preview of uninstalled systems and the hull animations draw from the hangar ship's render events,
     * the layout's thrusters and the rooms' animations with it), and what Rhyme A's SHIP_ENGINES callbacks got and did.
     */
    fun shots(main: MainGame, container: GameContainer): String {
        val touchWas = TouchMode.enabled
        val viewWas = BrowserEngine.diagnosticView()
        val rows = ArrayList<String>()
        try {
            TouchMode.enabled = false
            BrowserEngine.viewSize(1280, 720)
            firstProfile(main) {
                if (HS.luaActive) lua(ENGINES_TRACE)
                main.switchToShipSelect()
                move(1075, 375)
                frames(main, container, 20)
                rows += "\"h0\":" + BrowserDebug.quote(BrowserCanvasShot.png())
                if (HS.luaActive) {
                    lua("Hyperspace.CustomShipUnlocks.instance:UnlockShip('PLAYER_SHIP_RHYME', true, false, false)")
                    frames(main, container, 1)
                    press(main, container, Input.KEY_RIGHT)
                    frames(main, container, 20)
                    rows += "\"ship\":" + BrowserDebug.quote((main.currentState as SelectShipState).selectedShipId)
                    rows += "\"rhyme0\":" + BrowserDebug.quote(BrowserCanvasShot.png())
                    frames(main, container, 7)
                    rows += "\"rhyme1\":" + BrowserDebug.quote(BrowserCanvasShot.png())
                    rows += "\"engines\":" + BrowserDebug.quote(runString(ENGINES_SUMMARY))
                }
            }
        } finally {
            BrowserEngine.resetInput()
            TouchMode.enabled = touchWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
        }
        return "{" + rows.joinToString(",") + "}"
    }
}
