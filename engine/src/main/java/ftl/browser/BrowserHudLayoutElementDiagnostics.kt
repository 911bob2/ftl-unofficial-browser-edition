package ftl.browser

import xyz.znix.xftl.game.HudLayout
import xyz.znix.xftl.game.HudLayout.Group
import xyz.znix.xftl.game.HudLuaMap
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.lua.HsLua
import xyz.znix.xftl.hs.render.HsHullNumbers
import xyz.znix.xftl.hs.render.HsOverlay
import xyz.znix.xftl.sys.GameContainer
import kotlin.math.abs

/**
 * Settings > Layout's elements that Hyperspace and the mods add (docs/HUD_LAYOUT.md, "Mods"), on the mouse layout's
 * frames, found by their pixels (what changes when the element is left out of a frame), the game paused:
 *
 * - Hyperspace's target hull number lies in the target box's top strip wherever the box is drawn;
 * - Hyperspace's version label stands at the frame's top right corner;
 * - a script's drawing in each HUD render stage (a test script: a marker per stage, in five groups and in none) is drawn
 *   where its group is, the one in no group where the script put it; the mouse a script reads on a drawn marker is the
 *   marker's own point (MouseControl::position and a click's x, y), and where a moved marker was it is not; a
 *   TutorialArrow moves with what its tip points into, not with its middle; a rectangle over the 1280 x 720 frame covers
 *   the whole frame;
 * - Multiverse: its speed buttons (FTL_BUTTON) are drawn with the status bar and its own click on the drawn button works
 *   (FPS.speedLevel), every piece of its drawing lies in its group's place.
 */
internal object BrowserHudLayoutElementDiagnostics {
    /** The test markers: x, y on the 1280 x 720 frame, the stage, the colour, the group expected. */
    private class Mark(val x: Int, val y: Int, val stage: String, val r: Int, val g: Int, val b: Int, val group: Group?)

    private val marks = listOf(
        Mark(440, 100, "FTL_BUTTON", 255, 0, 0, Group.STATUS),
        Mark(1100, 300, "SHIP_STATUS", 0, 255, 0, Group.ENEMY),
        Mark(600, 112, "SPACE_STATUS", 0, 0, 255, Group.STATUS),
        Mark(40, 650, "SHIP_STATUS", 255, 0, 255, Group.SYSTEMS),
        Mark(1200, 680, "MOUSE_CONTROL", 255, 255, 0, Group.SUBSYSTEMS),
        Mark(600, 400, "SHIP_STATUS", 0, 255, 255, null),
    )
    private const val SIZE = 14

    /** The arrow: its top left corner before turning, turned 90 degrees (down): its middle in the target box's place, its tip at the subsystems. */
    private const val ARROW_X = 1060
    private const val ARROW_Y = 530

    private val script: String get() = """
        HLT = HLT or {}
        if not HLT.installed then
          HLT.installed = true
          HLT.on = false; HLT.hide = false; HLT.fade = false; HLT.arrowOn = false; HLT.arrowHide = false
          HLT.marks = {${marks.joinToString(",") { "{${it.x},${it.y},Defines.RenderEvents.${it.stage},${it.r / 255},${it.g / 255},${it.b / 255}}" }}}
          HLT.hov = {}; HLT.mx = 0; HLT.my = 0; HLT.cx = -1; HLT.cy = -1; HLT.tx = 0; HLT.ty = 0
          HLT.arrow = Hyperspace.TutorialArrow(Hyperspace.Pointf($ARROW_X, $ARROW_Y), 90)
          local function draw(ev)
            if not HLT.on then return end
            local m = Hyperspace.Mouse.position
            for i, p in ipairs(HLT.marks) do
              if p[3] == ev then
                HLT.hov[i] = m.x >= p[1] and m.x < p[1] + $SIZE and m.y >= p[2] and m.y < p[2] + $SIZE
                if not HLT.hide then Graphics.CSurface.GL_DrawRect(p[1], p[2], $SIZE, $SIZE, Graphics.GL_Color(p[4], p[5], p[6], 1)) end
              end
            end
            if ev == Defines.RenderEvents.SHIP_STATUS then
              HLT.mx = m.x; HLT.my = m.y
              if HLT.arrowOn and not HLT.hide and not HLT.arrowHide then HLT.arrow:OnRender() end
            end
            if ev == Defines.RenderEvents.MOUSE_CONTROL and HLT.fade and not HLT.hide then
              Graphics.CSurface.GL_DrawRect(0, 0, 1280, 720, Graphics.GL_Color(0, 0, 0, 0.5))
            end
          end
          for _, ev in ipairs({Defines.RenderEvents.FTL_BUTTON, Defines.RenderEvents.SPACE_STATUS, Defines.RenderEvents.SHIP_STATUS, Defines.RenderEvents.MOUSE_CONTROL}) do
            script.on_render_event(ev, function() end, function() draw(ev) end)
          end
          script.on_internal_event(Defines.InternalEvents.ON_TICK, function() local m = Hyperspace.Mouse.position; HLT.tx = m.x; HLT.ty = m.y end)
          script.on_internal_event(Defines.InternalEvents.ON_MOUSE_L_BUTTON_DOWN, function(x, y) HLT.cx = x; HLT.cy = y; return Defines.Chain.CONTINUE end)
        end
    """.trimIndent()

    private fun lua(code: String) {
        HsLua.runString("hud-layout-test", code)?.let { error("Lua: $it") }
    }

    /** Values the script prints, as numbers: [expr] is a comma list of Lua expressions. */
    private fun luaRead(expr: String): List<Double> {
        val lines = ArrayList<String>()
        val was = HsLua.sink
        HsLua.sink = { k, t -> if (t.startsWith("HLTV ")) lines += t.trim(); was?.invoke(k, t) }
        // read here, not left on the game's screen (PrintHelper), where it would change the frames compared
        val print = xyz.znix.xftl.hs.lua.LuaPrint
        val queued = ArrayList(print.messages); val timer = print.timer
        try {
            lua("print('HLTV ' .. table.concat({${expr.split(',').joinToString(",") { "tostring($it)" }}}, ' '))")
        } finally {
            HsLua.sink = was
            print.messages.clear(); print.messages.addAll(queued); print.timer = timer
        }
        val l = lines.lastOrNull() ?: error("Lua printed nothing for $expr")
        return l.removePrefix("HLTV ").split(' ').map { if (it == "true") 1.0 else if (it == "false" || it == "nil") 0.0 else it.toDouble() }
    }

    private fun render(main: MainGame, container: GameContainer) {
        main.render(container, BrowserEngine.diagnosticGraphics())
        xyz.znix.xftl.rendering.DrawQueue.drain()
    }

    private fun frames(main: MainGame, container: GameContainer, n: Int) {
        // CApp::OnLoop's ON_TICK after the step (BrowserEngine.step), where scripts hit-test their buttons
        repeat(n) { main.update(container, 0f); if (HS.luaActive) xyz.znix.xftl.hs.lua.LuaEvents.onTick(); render(main, container) }
    }

    /**
     * The pixels that change when [hide] leaves something out, in the whole frame: left, top, right, bottom, count, or
     * null; [pick] (r, g, b of the shown pixel) chooses which changed pixels count. Drawn shown, hidden, shown, hidden:
     * only pixels the same in both shown and in both hidden renders count, so a mod's drawing that moves from one render
     * to the next (a script's animation counted per frame) is left out.
     */
    private fun changed(main: MainGame, container: GameContainer, hide: (Boolean) -> Unit, pick: (Int, Int, Int) -> Boolean = { _, _, _ -> true }): IntArray? {
        val w = HudLayout.frameW
        val h = HudLayout.frameH
        // each state drawn twice: a script's drawing is placed by the last frame's pieces (HudLuaMap), so the second
        // draw is the state's own
        fun state(off: Boolean): ByteArray { hide(off); render(main, container); render(main, container); return BrowserPixels.read(0, 0, w, h) }
        val shown = state(false)
        val hidden = state(true)
        val shown2 = state(false)
        val hidden2 = state(true)
        hide(false); render(main, container); render(main, container)
        fun c(a: ByteArray, i: Int) = a[i].toInt() and 255
        fun d(a: ByteArray, b: ByteArray, i: Int) = abs(c(a, i) - c(b, i)) + abs(c(a, i + 1) - c(b, i + 1)) + abs(c(a, i + 2) - c(b, i + 2))
        var l = Int.MAX_VALUE; var t = Int.MAX_VALUE; var r = -1; var b = -1; var n = 0
        for (i in shown.indices step 4) {
            if (d(shown, hidden, i) <= 6 || d(shown, shown2, i) > 6 || d(hidden, hidden2, i) > 6) continue
            if (!pick(shown[i].toInt() and 255, shown[i + 1].toInt() and 255, shown[i + 2].toInt() and 255)) continue
            val p = i / 4
            val x = p % w; val y = p / w
            if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y; n++
        }
        return if (n == 0) null else intArrayOf(l, t, r, b, n)
    }

    private fun inside(b: IntArray, r: IntArray, slack: Int = 0) =
        b[0] >= r[0] - slack && b[1] >= r[1] - slack && b[2] < r[0] + r[2] + slack && b[3] < r[1] + r[3] + slack

    private fun box(b: IntArray) = "${b[0]}..${b[2]} x ${b[1]}..${b[3]}"
    private fun rect(r: IntArray) = "${r[0]},${r[1]} ${r[2]}x${r[3]}"

    private var installed = false

    /** Before a run: the test script is loaded again by the next [check] (a new page has none). */
    fun reset() { installed = false }

    /** One mouse-layout case (the layout already configured and drawn); failures through [fail]. */
    fun check(main: MainGame, container: GameContainer, state: InGameState, fail: (String) -> Unit): String {
        val out = ArrayList<String>()
        if (!state.isPaused) state.toggleQuickPause()
        frames(main, container, 2)
        if (HS.active) {
            out += hullNumber(main, container, state, fail)
            out += versionLabel(main, container, fail)
            out += timers(main, container, state, fail)
        }
        if (HS.luaActive) {
            if (!installed) { lua(script); installed = true }
            try {
                out += markers(main, container, state, fail)
                if (luaRead("(mods and mods.multiverse) and 1 or 0")[0] == 1.0) out += multiverse(main, container, state, fail)
            } finally {
                lua("HLT.on = false; HLT.hide = false; HLT.fade = false; HLT.arrowOn = false")
                BrowserEngine.diagnosticMouse(2, 2, 0, 0)
                frames(main, container, 1)
            }
        }
        return out.joinToString(", ")
    }

    /**
     * Test-only (tests/hud-layout.mjs, the page's own canvas): where Hyperspace's target hull number and version label are
     * drawn now, found by their pixels, JSON {hull: [l, t, r, b] or null, label: [...] or null}.
     */
    fun pixels(main: MainGame, container: GameContainer, state: InGameState): String {
        if (!HS.active) return "{}"
        state.enemy?.let { it.health = minOf(it.maxHealth, 12) }
        val hull = if (state.enemy != null) changed(main, container, { HsHullNumbers.diagnosticHide = it }) else null
        val label = changed(main, container, { HsOverlay.diagnosticHide = it })
        fun arr(b: IntArray?) = b?.let { "[${it[0]},${it[1]},${it[2]},${it[3]}]" } ?: "null"
        return "{\"hull\":${arr(hull)},\"label\":${arr(label)}}"
    }

    /** Hyperspace's number in the target box: in the drawn box's top strip, the TARGET field (CombatControl's box). */
    private fun hullNumber(main: MainGame, container: GameContainer, state: InGameState, fail: (String) -> Unit): String {
        val e = state.enemy ?: return "no enemy"
        e.health = minOf(e.maxHealth, 12)
        val b = changed(main, container, { HsHullNumbers.diagnosticHide = it }) ?: run { fail("no hull number drawn"); return "" }
        val box = HudLayout.placed(Group.ENEMY)
        // the title strip: the box's top 60 rows
        val strip = intArrayOf(box[0], box[1], box[2], 60)
        if (!inside(b, strip)) fail("the hull number ${box(b)} is not in the target box's top strip ${rect(strip)}")
        return "hull number at ${b[0]},${b[1]}"
    }

    /** Hyperspace's version label: its last glyph near the frame's right edge (it ends in a space), on the top row. */
    private fun versionLabel(main: MainGame, container: GameContainer, fail: (String) -> Unit): String {
        val b = changed(main, container, { HsOverlay.diagnosticHide = it }) ?: run { fail("no version label drawn"); return "" }
        val right = HudLayout.frameW - HudLayout.safeRight
        if (b[2] >= right || b[2] < right - 14 || b[1] > 4) fail("the version label ${box(b)} is not at the frame's top right corner (x $right)")
        return "label to ${b[2]}"
    }

    /**
     * Hyperspace's triggered-event boxes (TriggeredEventGui::CreateBoxes): a "default" box below the resources in the
     * status bar's drawn place, a "topright" one against the frame's top right corner. Two test events, taken away after.
     */
    private fun timers(main: MainGame, container: GameContainer, state: InGameState, fail: (String) -> Unit): String {
        val ev = xyz.znix.xftl.hs.events.HsTriggeredEvents
        fun event(name: String, pos: String): xyz.znix.xftl.hs.events.HsTriggeredEvent {
            val box = xyz.znix.xftl.hs.events.TriggeredEventBoxDefinition().apply {
                boxPosition = pos; textType = "JUMPS"; w = 40; h = 20; textX = 20; textY = 4
            }
            val def = xyz.znix.xftl.hs.events.TriggeredEventDefinition().apply { this.name = name; this.box = box; triggerMinJumps = 7; triggerMaxJumps = 7 }
            return xyz.znix.xftl.hs.events.HsTriggeredEvent.create(state, def)
        }
        val out = ArrayList<String>()
        for ((pos, want) in listOf("DEFAULT" to HudLayout.placed(Group.STATUS),
            "TOPRIGHT" to (HudLayout.frameW - HudLayout.safeRight).let { intArrayOf(it - 60, 0, 60, 30) })) {
            val name = "hud-layout-$pos"
            val e = event(name, pos)
            try {
                val b = changed(main, container, { hide ->
                    if (hide) ev.eventList.remove(name) else { ev.eventList.remove(name); ev.eventList.emplace(name, e) }
                    ev.guiReset = true
                }) ?: run { fail("no $pos triggered-event box drawn"); null }
                if (b != null) {
                    if (!inside(b, want)) fail("the $pos triggered-event box ${box(b)} is not in ${rect(want)}")
                    out += "$pos box at ${b[0]},${b[1]}"
                }
            } finally {
                ev.eventList.remove(name); ev.guiReset = true
            }
        }
        return out.joinToString(", ")
    }

    private fun offset(g: Group?): IntArray = if (g == null) intArrayOf(0, 0) else {
        // where the group is drawn less its place on the 1280 x 720 frame
        val p = HudLayout.placed(g); val e = HudLayout.baseExtent(g)
        intArrayOf(p[0] - e[0], p[1] - e[1])
    }

    private fun markers(main: MainGame, container: GameContainer, state: InGameState, fail: (String) -> Unit): String {
        lua("HLT.on = true; HLT.hide = false; HLT.arrowOn = false; HLT.fade = false")
        frames(main, container, 3)
        var n = 0
        for ((i, m) in marks.withIndex()) {
            val what = "marker ${m.stage} (${m.group?.id ?: "no group"})"
            val o = offset(m.group)
            val b = changed(main, container, { lua("HLT.hide = $it") }) { r, g, b -> abs(r - m.r) < 8 && abs(g - m.g) < 8 && abs(b - m.b) < 8 }
            if (b == null) { fail("$what: not drawn"); continue }
            val want = intArrayOf(m.x + o[0], m.y + o[1], SIZE, SIZE)
            if (abs(b[0] - want[0]) > 1 || abs(b[1] - want[1]) > 1 || abs(b[2] - (want[0] + SIZE - 1)) > 1 || abs(b[3] - (want[1] + SIZE - 1)) > 1)
                fail("$what drawn at ${box(b)}, not at ${rect(want)} (its group's offset ${o[0]},${o[1]})")
            if (m.group != null && !inside(b, HudLayout.placed(m.group))) fail("$what ${box(b)} is outside its group's place ${rect(HudLayout.placed(m.group))}")
            // the mouse on the drawn marker: the script reads its own point, in the render and in ON_TICK
            val cx = want[0] + SIZE / 2; val cy = want[1] + SIZE / 2
            BrowserEngine.diagnosticMouse(cx, cy, 0, 0)
            frames(main, container, 2)
            val v = luaRead("HLT.hov[${i + 1}],HLT.mx,HLT.my,HLT.tx,HLT.ty")
            if (v[0] != 1.0) fail("$what: the mouse on it ($cx,$cy) does not reach it (the script reads ${v[1].toInt()},${v[2].toInt()})")
            if (abs(v[3] - (m.x + SIZE / 2)) > 1 || abs(v[4] - (m.y + SIZE / 2)) > 1) fail("$what: ON_TICK reads the mouse on it as ${v[3].toInt()},${v[4].toInt()}, not ${m.x + SIZE / 2},${m.y + SIZE / 2}")
            // where it was before the layout moved it: not there
            if (abs(o[0]) > SIZE || abs(o[1]) > SIZE) {
                BrowserEngine.diagnosticMouse(m.x + SIZE / 2, m.y + SIZE / 2, 0, 0)
                frames(main, container, 2)
                if (luaRead("HLT.hov[${i + 1}]")[0] == 1.0) fail("$what: the mouse where it was before the layout (${m.x + SIZE / 2},${m.y + SIZE / 2}) still reaches it")
            }
            n++
        }
        // a click on the target box's marker: the event's x, y is the marker's point
        run {
            val m = marks[1]; val o = offset(m.group)
            val cx = m.x + o[0] + SIZE / 2; val cy = m.y + o[1] + SIZE / 2
            BrowserEngine.diagnosticMouse(cx, cy, 0, 0); frames(main, container, 1)
            BrowserEngine.diagnosticMouse(cx, cy, 1, 0); BrowserEngine.diagnosticMouse(cx, cy, 2, 0); frames(main, container, 1)
            val v = luaRead("HLT.cx,HLT.cy")
            if (abs(v[0] - (m.x + SIZE / 2)) > 1 || abs(v[1] - (m.y + SIZE / 2)) > 1) fail("a click on the drawn target-box marker ($cx,$cy) reaches the script at ${v[0].toInt()},${v[1].toInt()}, not ${m.x + SIZE / 2},${m.y + SIZE / 2}")
        }
        // the arrow: its middle is in the target box's place, its tip at the subsystems; it moves with the subsystems
        val arrow = run {
            lua("HLT.arrowOn = true")
            frames(main, container, 2)
            // Original: no map, the arrow where the script put it
            val a = HudLuaMap.arrows.firstOrNull()
            if (HudLuaMap.active) {
                if (a == null) { fail("the arrow is not placed by its tip"); return@run "" }
                if (a.group != Group.SUBSYSTEMS) fail("the arrow pointing at the subsystems (tip ${a.tipX.toInt()},${a.tipY.toInt()}) went with ${a.group?.id}")
            } else if (a != null) fail("an arrow is placed with the layout off")
            val o = if (HudLuaMap.active) offset(Group.SUBSYSTEMS) else intArrayOf(0, 0)
            // its pixels: not a marker's colour
            // only the arrow left out: the markers' pieces stay as they are
            val b = changed(main, container, { lua("HLT.arrowHide = $it") }) { r, g, b -> marks.none { abs(r - it.r) < 8 && abs(g - it.g) < 8 && abs(b - it.b) < 8 } }
            lua("HLT.arrowOn = false; HLT.arrowHide = false")
            if (b == null) { fail("the arrow is not drawn"); return@run "" }
            // turned 90 degrees about its middle: 38 wide, 164 high, its middle at the corner + (82, 19)
            val mx = ARROW_X + 82 + o[0]; val my = ARROW_Y + 19 + o[1]
            val bx = (b[0] + b[2]) / 2; val by = (b[1] + b[3]) / 2
            if (abs(bx - mx) > 4 || abs(by - my) > 4) fail("the arrow is drawn around $bx,$by, not $mx,$my (with the subsystems)")
            "arrow with ${a?.group?.id ?: "none (Original)"}"
        }
        // a rectangle over the whole 1280 x 720 frame covers the whole frame
        val fade = run {
            val w = HudLayout.frameW; val h = HudLayout.frameH
            lua("HLT.fade = false"); render(main, container)
            val off = BrowserPixels.read(w - 3, h - 3, 1, 1)
            lua("HLT.fade = true"); render(main, container)
            val on = BrowserPixels.read(w - 3, h - 3, 1, 1)
            lua("HLT.fade = false"); render(main, container)
            val dark = (on[0].toInt() and 255) + (on[1].toInt() and 255) + (on[2].toInt() and 255) < (off[0].toInt() and 255) + (off[1].toInt() and 255) + (off[2].toInt() and 255) ||
                (off[0].toInt() and 255) + (off[1].toInt() and 255) + (off[2].toInt() and 255) < 12
            if (!dark) fail("a script's rectangle over the 1280 x 720 frame leaves the frame's corner ${w - 3},${h - 3} uncovered")
            "fade covers ${w}x$h"
        }
        lua("HLT.on = false")
        frames(main, container, 1)
        return "$n markers where their groups are, $arrow, $fade"
    }

    /** Multiverse's speed buttons (core.lua, FTL_BUTTON): drawn with the status bar, its click works on the drawn button. */
    private fun multiverse(main: MainGame, container: GameContainer, state: InGameState, fail: (String) -> Unit): String {
        lua("HLT.speedWas = Hyperspace.metaVariables.speedui_setting; Hyperspace.metaVariables.speedui_setting = 1; Hyperspace.FPS.speedLevel = 0")
        try {
            frames(main, container, 3)
            // Original: no map (no pieces measured); the clicks below still take the buttons at their own place
            val pieces = HudLuaMap.clusters
            if (HudLuaMap.active) {
                val speed = pieces.firstOrNull { it.stage == xyz.znix.xftl.hs.lua.LuaApi.RE_FTL_BUTTON }
                if (speed == null) { fail("Multiverse's speed buttons are not drawn"); return "" }
                if (speed.group != Group.STATUS) fail("Multiverse's speed buttons went with ${speed.group?.id}, not the status bar")
            }
            // each piece goes with the group its middle lies in (its quads carry the images' clear margins): the middle in its place
            for (c in pieces) {
                val g = c.group ?: continue
                val p = c.placed()
                val r = HudLayout.placed(g)
                val mx = (p[0] + p[2]) / 2; val my = (p[1] + p[3]) / 2
                if (mx < r[0] || my < r[1] || mx >= r[0] + r[2] || my >= r[1] + r[3])
                    fail("a piece of Multiverse's drawing ${p.joinToString(",") { it.toInt().toString() }} is outside its group ${g.id}'s place ${rect(r)}")
            }
            val o = offset(Group.STATUS)
            // the slow button's hit box (core.lua: 8 + 530, 8 - 6, 20 x 20), then the normal one (8 + 555) back
            fun click(bx: Int, by: Int) {
                BrowserEngine.diagnosticMouse(bx, by, 0, 0); frames(main, container, 2)
                BrowserEngine.diagnosticMouse(bx, by, 1, 0); BrowserEngine.diagnosticMouse(bx, by, 2, 0); frames(main, container, 1)
            }
            click(548 + o[0], 12 + o[1])
            val slow = luaRead("Hyperspace.FPS.speedLevel")[0]
            if (slow != -2.0) fail("a click on Multiverse's drawn slow button (${548 + o[0]},${12 + o[1]}) leaves the speed at $slow")
            click(573 + o[0], 12 + o[1])
            val normal = luaRead("Hyperspace.FPS.speedLevel")[0]
            if (normal != 0.0) fail("a click on Multiverse's drawn normal button leaves the speed at $normal")
            if (abs(o[0]) > 20 || abs(o[1]) > 20) {
                click(548, 12)
                if (luaRead("Hyperspace.FPS.speedLevel")[0] == -2.0) fail("a click where Multiverse's slow button was before the layout still presses it")
            }
            return "Multiverse speed buttons with status, ${pieces.size} pieces in their groups"
        } finally {
            lua("Hyperspace.FPS.speedLevel = 0; Hyperspace.FPS.speedEnabled = false; Hyperspace.metaVariables.speedui_setting = HLT.speedWas or 0")
            BrowserEngine.diagnosticMouse(2, 2, 0, 0)
            frames(main, container, 2)
        }
    }
}
