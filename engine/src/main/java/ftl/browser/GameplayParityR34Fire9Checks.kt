package ftl.browser

import xyz.znix.xftl.AbstractSystem
import xyz.znix.xftl.Constants
import xyz.znix.xftl.Ship
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.hs.systems.HsSystemState
import xyz.znix.xftl.layout.Door
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.Hacking
import kotlin.math.abs

/**
 * The doors beside a hacked room and the hacked system's icon.
 *
 * A. Doors beside a hacked room (hacked doors). ShipManager::OnLoop (1.6.14 0x4abd40) clears every door's iHacked each loop,
 *    then for each system with bUnderAttack and iHackEffect >= 1 (a powered hacking drone's 1 or 2, or a Hyperspace script's
 *    SetHackingLevel) sets that level on the doors and airlocks of its room (0x48c570, Door::IsConnected 0x470b70), the doors
 *    system at 2 on every door first. Door::OnLoop (0x471380) shuts a door with iHacked > 0 every loop with the level-3
 *    health, 0x471100 draws its purple row, Door::IsSealed (0x4705c0) hands it to the other ship (sealed for its own crew,
 *    which the path search counts) and CrewControl::OnTouch (0x503a60) ignores clicks on it, on either ship. Hyperspace's
 *    HACK_DOORS crew (CustomCrew.cpp, Ship::OnLoop hook) set or clear it after that and before Door::OnLoop.
 * B. The icon's outline (icon outline). ShipSystem::OnRender (0x63a310) draws s_<name>_overlay2.png purple and steady while
 *    iHackEffect >= 1, and for bUnderAttack alone while the flash tracker's alpha is below 0.5 (GetAlphaLevel 0x5bc000).
 *    HackingSystem::OnLoop (0x62dc80) sets both on its drone's system only while it has power (1, 2 in the pulse);
 *    ShipSystem::StopHacking (0x63a2c0) clears both.
 * C. The icon's colour (icon outline): blue while the alpha is above 0.5 for an ion lock, a permanent lock or
 *    iHackEffect >= 2.
 * D. The flash tracker (icon flash). ShipSystem +0x184: 0.75 s, looping, started by the constructor (0x642370), advanced by
 *    AnimationTracker::Update (0x5ba8e0) in every OnRender, paused too, never restarted by a hack. At the end it holds the
 *    end for one frame, then goes back to 0 and adds the frame's time, dropping what ran past the end: at the checks' frame step
 *    (50125 / 3e6 s) 45 frames a loop, 22 blue.
 */
internal object GameplayParityR34Fire9Checks {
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
            case("hacked doors") { hackedDoors(main, container) }
            case("icon outline") { iconOutline(main, container) }
            case("icon flash") { iconFlash(main, container) }
        } finally {
            TouchMode.enabled = touchWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserRandom.nativeStream = stream
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "hacked doors and icons ok: " + results.joinToString("; ")
    }

    private const val STEP = 1 / 60f

    /** The frame step these checks run at: 50125 / 3e6 s (about 1/60 s). */
    private const val CAPTURE_STEP = 50125f / 3000000f

    /** The flash tracker's loop at [CAPTURE_STEP] and its blue part (alpha above 0.5), in frames. */
    private const val LOOP = 45
    private const val BLUE = 22

    /** The Kestrel, against a pirate for [enemy]; the game running, autofire off. */
    private fun fixture(main: MainGame, container: GameContainer, enemy: Boolean = false): InGameState {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, "PLAYER_SHIP_HARD")
        if (enemy) state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        state.debugFlags.noEnemyFire.set = true
        state.debugFlags.noCrewDamage.set = true
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        state.player.weapons?.setAutofire(false)
        return state
    }

    /** iHackEffect [level] on [sys], bUnderAttack set when [underAttack], as a script's SetHackingLevel leaves them. */
    private fun hack(sys: AbstractSystem, level: Int, underAttack: Boolean) {
        sys.hsHackLevel = level
        HsSystemState.of(sys).underAttack = if (underAttack) true else null
    }

    private fun clear(sys: AbstractSystem) {
        sys.hsHackLevel = 0
        sys.hsState?.underAttack = null
    }

    /** The player's hacking system, installed in its free slot and given power. */
    private fun hacking(state: InGameState): Hacking {
        val ship = state.player
        if (ship.hacking == null) {
            val slot = ship.systemSlots.firstOrNull { it.system.name == "hacking" && it.room.system == null }
                ?: error("fixture: no free hacking slot")
            slot.room.setSystem(slot)
            state.shipUI.updateButtons()
        }
        val hacking = ship.hacking ?: error("fixture: no hacking system")
        power(ship, hacking, true)
        return hacking
    }

    private fun power(ship: Ship, hacking: Hacking, on: Boolean) {
        ship.updateAvailablePower()
        if (on) {
            if (hacking.powerSelected == 0) hacking.increasePower()
            ship.updateAvailablePower()
            if (hacking.powerSupplied == 0) {
                ship.weapons?.let { w -> repeat(8) { w.decreasePower() } }
                ship.updateAvailablePower()
                hacking.increasePower()
                ship.updateAvailablePower()
            }
            check(hacking.isPoweredUp) { "fixture: the hacking system has no power" }
        } else {
            repeat(8) { hacking.decreasePower() }
            ship.updateAvailablePower()
            check(!hacking.isPoweredUp) { "fixture: the hacking system kept its power" }
        }
    }

    // ---- A: the doors ------------------------------------------------------------------------------------------------

    private fun touching(ship: Ship, r: Room) = ship.doors.filter { it.left === r || it.right === r }

    private fun names(ship: Ship, doors: Collection<Door>) =
        doors.map { d -> ship.doors.indexOfFirst { it === d } }.sorted().joinToString(",", "[", "]")

    /** The doors of [ship] hacked now, checked shut with the purple picture's level. */
    private fun hacked(ship: Ship): List<Door> {
        val out = ship.doors.filter { it.isHacked }
        for (d in out) {
            check(!d.open && d.level == 5) {
                "hacked door ${names(ship, listOf(d))} open ${d.open}, level ${d.level}; Door::OnLoop (0x471380) shuts it every loop " +
                    "and 0x471100 draws the purple row"
            }
        }
        return out
    }

    private fun expectDoors(ship: Ship, what: String, want: Collection<Door>) {
        val got = hacked(ship)
        check(got.size == want.size && want.all { w -> got.any { it === w } }) {
            "$what: hacked doors ${names(ship, got)}, the original's ${names(ship, want)} (ShipManager::OnLoop 0x4abd40: bUnderAttack " +
                "with iHackEffect >= 1 hacks its room's doors and airlocks, the doors system at 2 every door)"
        }
    }

    private fun centre(d: Door): IntArray =
        if (d.isVertical) intArrayOf(d.offsetX, d.offsetY + Constants.ROOM_SIZE / 2)
        else intArrayOf(d.offsetX + Constants.ROOM_SIZE / 2, d.offsetY)

    private fun hackedDoors(main: MainGame, container: GameContainer): String {
        val state = fixture(main, container, enemy = true)
        val ship = state.player
        val enemy = state.enemy ?: error("fixture: no enemy")
        val weapons = ship.weapons ?: error("fixture: no weapons")
        val doorsSys = ship.doorsSystem ?: error("fixture: no doors system")
        val wRoom = weapons.room!!
        val dRoom = doorsSys.room!!
        val theirs = enemy.rooms.firstOrNull { it.system != null && touching(enemy, it).isNotEmpty() } ?: error("fixture: no enemy system room with doors")
        val airlocked = ship.rooms.firstOrNull { r -> r.system != null && touching(ship, r).any { it.isAirlock } }
        val out = ArrayList<String>()
        val all = listOf(weapons, doorsSys, theirs.system!!) + listOfNotNull(airlocked?.system)
        fun step() = state.update(container, STEP)
        try {
            step()
            expectDoors(ship, "no hack", emptyList())

            hack(weapons, 1, true)
            step()
            expectDoors(ship, "the weapons at 1 with bUnderAttack", touching(ship, wRoom))
            expectDoors(enemy, "the enemy with the player's weapons hacked", emptyList())
            // Door::IsSealed: the door is the other ship's now, sealed for the Kestrel's own crew (the path search's
            // 1000 pixel detour); CrewControl::OnTouch ignores a click on it
            val door = touching(ship, wRoom).first()
            val own = ship.crew.firstOrNull { it.mode == AbstractCrew.SlotType.CREW } ?: error("fixture: no crew")
            check(door.isSealedFor(own)) { "a door of the hacked weapons room lets the ship's own crew through; Door::IsSealed (0x4705c0) hands it to the other ship" }
            val c = centre(door)
            check(!door.click(c[0], c[1])) { "a click opened a door of the hacked weapons room; CrewControl::OnTouch (0x503a60) ignores hacked doors" }
            out += "level 1: its room's ${touching(ship, wRoom).size} doors, sealed for the crew, no clicks"

            // HACK_DOORS after the hack, before Door::OnLoop: a negative balance frees a hacked door, a positive one hacks
            val other = ship.doors.first { d -> d.left !== wRoom && d.right !== wRoom }
            door.hsHackDoors = -1
            other.hsHackDoors = 1
            door.update(0f)
            other.update(0f)
            check(!door.isHacked && other.isHacked) {
                "HACK_DOORS: the freed door hacked ${door.isHacked}, the hacked one ${other.isHacked}; Hyperspace's Ship::OnLoop hook " +
                    "runs after ShipManager::OnLoop's hack levels"
            }
            door.hsHackDoors = 0
            other.hsHackDoors = 0
            out += "HACK_DOORS after it"

            hack(weapons, 1, false)
            step()
            expectDoors(ship, "the weapons at 1 without bUnderAttack", emptyList())
            hack(weapons, 0, true)
            step()
            expectDoors(ship, "the weapons with bUnderAttack at 0", emptyList())
            clear(weapons)
            out += "none without both"

            hack(doorsSys, 2, true)
            step()
            expectDoors(ship, "the doors system at 2 with bUnderAttack", ship.doors)
            hack(doorsSys, 2, false)
            step()
            expectDoors(ship, "the doors system at 2 without bUnderAttack", emptyList())
            hack(doorsSys, 1, true)
            step()
            expectDoors(ship, "the doors system at 1 with bUnderAttack", touching(ship, dRoom))
            clear(doorsSys)
            out += "doors system: every door at 2, its room's at 1, none without bUnderAttack"

            if (airlocked != null) {
                hack(airlocked.system!!, 1, true)
                step()
                expectDoors(ship, "room ${airlocked.id} with an airlock at 1", touching(ship, airlocked))
                clear(airlocked.system!!)
                out += "airlocks"
            }

            hack(theirs.system!!, 1, true)
            step()
            expectDoors(enemy, "the enemy's ${theirs.system!!.blueprint.name} at 1", touching(enemy, theirs))
            expectDoors(ship, "the player with the enemy's room hacked", emptyList())
            val mine = enemy.crew.firstOrNull { it.mode == AbstractCrew.SlotType.CREW }
            if (mine != null) check(touching(enemy, theirs).first().isSealedFor(mine)) { "the enemy's hacked door lets its own crew through" }
            clear(theirs.system!!)
            out += "the enemy's"

            // a hacking drone: the doors system's pulse hacks every door only while the hacking system has power
            val hacking = hacking(state)
            fun doorsNow() { for (d in ship.doors) d.update(0f) }
            doorsSys.hackedBy = hacking
            hacking.hsSetHacking(true)
            doorsNow()
            expectDoors(ship, "a powered hacking pulse on the doors system", ship.doors)
            hacking.hsSetHacking(false)
            power(ship, hacking, false)
            hacking.hsSetHacking(true)
            doorsNow()
            expectDoors(ship, "a hacking pulse on the doors system, the hacking system unpowered (StopHacking)", emptyList())
            hacking.hsSetHacking(false)
            doorsSys.hackedBy = null
            out += "a drone's pulse only with power"
        } finally {
            for (s in all) clear(s)
            ship.doorsSystem?.hackedBy = null
            ship.hacking?.hsSetHacking(false)
            for (d in ship.doors + enemy.doors) d.hsHackDoors = 0
        }
        return "hacked doors: " + out.joinToString(", ")
    }

    // ---- B, C: the icon ----------------------------------------------------------------------------------------------

    private fun sameColour(a: Colour, b: Colour) = abs(a.r - b.r) < 0.01f && abs(a.g - b.g) < 0.01f && abs(a.b - b.b) < 0.01f

    private fun same(a: Image, b: Image) =
        a.texture === b.texture && a.textureOffsetX == b.textureOffsetX && a.textureOffsetY == b.textureOffsetY

    /** One drawing of the system's icon: its fill colour, and whether the outline was drawn (with its colour). */
    private class Icon(val fill: Colour?, val outline: Colour?) {
        val blue get() = fill != null && sameColour(fill, Constants.SYSTEM_IONISED)
    }

    private fun images(state: InGameState, sys: AbstractSystem): Pair<Image, Image> {
        val fill = state.getImg(sys.blueprint.roomIconPath)
        val outline = state.getImgIfExists(sys.blueprint.roomIconPath.removeSuffix(".png") + "2.png") ?: error("fixture: no outline picture")
        return fill to outline
    }

    /** Draws [sys]'s icon once, by its room alone or by the whole frame for [whole]. */
    private fun icon(main: MainGame, container: GameContainer, state: InGameState, graphics: Graphics, sys: AbstractSystem, whole: Boolean): Icon {
        val (fillImg, outlineImg) = images(state, sys)
        val fills = ArrayList<Colour>()
        val outlines = ArrayList<Colour>()
        graphics.diagnosticTintLog = { image, c ->
            val copy = Colour(c.r, c.g, c.b, c.a)
            if (same(image, fillImg)) fills += copy else if (same(image, outlineImg)) outlines += copy
        }
        try {
            if (whole) {
                main.render(container, graphics)
            } else {
                graphics.pushTransform()
                try { sys.room!!.renderSystemIcon(graphics) } finally { graphics.popTransform() }
            }
            xyz.znix.xftl.rendering.DrawQueue.drain()
        } finally {
            graphics.diagnosticTintLog = null
        }
        check(fills.size == 1 && outlines.size <= 1) { "fixture: the ${sys.blueprint.name} icon drawn ${fills.size} times, its outline ${outlines.size}" }
        return Icon(fills[0], outlines.firstOrNull())
    }

    private fun iconOutline(main: MainGame, container: GameContainer): String {
        val graphics = BrowserEngine.diagnosticGraphics()
        val state = fixture(main, container)
        val ship = state.player
        val weapons = ship.weapons ?: error("fixture: no weapons")
        val hacking = hacking(state)
        state.setRenderingDeltaTime(CAPTURE_STEP)
        val out = ArrayList<String>()
        fun frames(n: Int = LOOP * 2) = List(n) { icon(main, container, state, graphics, weapons, false) }
        fun steady(what: String, f: List<Icon>) {
            val bad = f.indexOfFirst { it.outline == null || !sameColour(it.outline, Constants.SYSTEM_HACKED) }
            check(bad < 0) {
                "$what: the outline missing or not purple in frame $bad of ${f.size} (drawn in ${f.count { it.outline != null }}); " +
                    "ShipSystem::OnRender (0x63a310) draws it purple and steady while iHackEffect >= 1"
            }
        }
        fun none(what: String, f: List<Icon>) {
            check(f.none { it.outline != null || it.blue }) {
                "$what: the outline drawn in ${f.count { it.outline != null }} and the icon blue in ${f.count { it.blue }} of ${f.size} " +
                    "frames; ShipSystem::OnRender (0x63a310) draws neither with iHackEffect 0 and no bUnderAttack (StopHacking 0x63a2c0)"
            }
        }
        fun blinks(f: List<Icon>) = f.count { it.blue } in 1 until f.size
        try {
            none("not hacked", frames())
            check(frames().all { it.fill != null && sameColour(it.fill, Constants.SYSTEM_NORMAL) }) { "fixture: the weapons icon is not grey" }

            hack(weapons, 1, true)
            frames().let { steady("a script's level 1 with bUnderAttack", it); check(it.none { f -> f.blue }) { "level 1 turned the icon blue" } }
            hack(weapons, 1, false)
            steady("a script's level 1 without bUnderAttack", frames())
            hack(weapons, 2, false)
            frames().let { steady("a script's level 2 without bUnderAttack", it); check(blinks(it)) { "level 2 without bUnderAttack: the icon does not blink blue; ShipSystem::OnRender takes iHackEffect >= 2" } }
            clear(weapons)
            out += "a script's level: steady at 1 and 2, bUnderAttack or not, blue at 2"

            // a landed drone: HackingSystem::OnLoop gives level 1 (2 in the pulse) only while it has power
            weapons.hackedBy = hacking
            steady("a landed drone, its hacking system powered", frames())
            hacking.hsSetHacking(true)
            frames().let { steady("a drone's pulse", it); check(blinks(it)) { "a powered drone's pulse: the icon does not blink blue" } }
            hacking.hsSetHacking(false)
            power(ship, hacking, false)
            none("a landed drone, its hacking system unpowered", frames())
            hacking.hsSetHacking(true)
            none("a drone's pulse, its hacking system unpowered", frames())
            out += "a drone: steady with power, nothing without"
        } finally {
            clear(weapons)
            weapons.hackedBy = null
            hacking.hsSetHacking(false)
        }
        return "icon outline: " + out.joinToString(", ")
    }

    // ---- D: the flash tracker ----------------------------------------------------------------------------------------

    private fun iconFlash(main: MainGame, container: GameContainer): String {
        val graphics = BrowserEngine.diagnosticGraphics()
        val state = fixture(main, container)
        val weapons = state.player.weapons ?: error("fixture: no weapons")
        state.setRenderingDeltaTime(CAPTURE_STEP)
        // the segments: level 2 with bUnderAttack, bUnderAttack alone, nothing, level 2 again, level 2 with the game paused
        val plan = listOf(3 to LOOP * 3, 1 to LOOP * 2, 0 to LOOP, 3 to LOOP * 3, 4 to LOOP * 2)
        val seen = ArrayList<Pair<Int, Icon>>()
        try {
            for ((mode, n) in plan) {
                when (mode) {
                    3, 4 -> hack(weapons, 2, true)
                    1 -> hack(weapons, 0, true)
                    else -> clear(weapons)
                }
                if (mode == 4 && !state.isPaused) state.toggleQuickPause()
                repeat(n) {
                    if (mode == 4) state.update(container, CAPTURE_STEP)
                    seen += mode to icon(main, container, state, graphics, weapons, mode == 4)
                }
            }
        } finally {
            clear(weapons)
            if (state.isPaused) state.toggleQuickPause()
        }
        check(state.player.weapons === weapons) { "fixture: the weapons system changed" }
        // the first frame the icon turns blue starts a loop: from there every frame follows the 45 frame loop
        val start = (1 until LOOP + 1).firstOrNull { seen[it].second.blue && !seen[it - 1].second.blue }
            ?: error("the icon at level 2 never turned blue in the first ${LOOP + 1} frames")
        for (i in start until seen.size) {
            val (mode, f) = seen[i]
            val k = (i - start) % LOOP
            val blueNow = k < BLUE
            val wantBlue = (mode == 3 || mode == 4) && blueNow
            val wantOutline = mode == 3 || mode == 4 || (mode == 1 && !blueNow)
            check(f.blue == wantBlue && (f.outline != null) == wantOutline) {
                val what = listOf("nothing", "bUnderAttack alone", "", "level 2", "level 2, paused")[mode]
                "frame $i ($what, ${k + 1} of the loop from frame $start): blue ${f.blue}, outline ${f.outline != null}; the original's " +
                    "tracker (AnimationTracker::Update 0x5ba8e0, 0.75 s held at its end for a frame, then from 0 again) gives blue " +
                    "$wantBlue, outline $wantOutline: $LOOP frames a loop, $BLUE blue, through a pause and the hack's end"
            }
        }
        return "icon flash: ${seen.size - start} frames in the $LOOP frame loop from frame $start, $BLUE blue, through bUnderAttack alone, " +
            "no hack, a new hack and a pause"
    }
}
