// Ported from FTL-Hyperspace (GPL-3.0-or-later) 1b05a07 src/Global.cpp (Global::GetShipManager's ShipBuilder branch),
// src/game/Systems/CustomSystems.cpp (ShipBuilder::CreateSystemBoxes), src/game/UserInterface/CustomShipSelect.cpp
// (ShipBuilder::OnRender: currentShip->OnRender(true, false) under the (365, 30) shift) and lua/RenderEvents.cpp.
// FTL-Hyperspace is GPL-3.0-or-later; this engine is AGPL-3.0-or-later.
package xyz.znix.xftl.hs.ship

import ftl.browser.BrowserRandom
import ftl.browser.NativeRandom
import xyz.znix.xftl.Ship
import xyz.znix.xftl.crew.CrewBlueprint
import xyz.znix.xftl.crew.LivingCrewInfo
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.ShipBlueprint
import xyz.znix.xftl.game.StartingCrew
import xyz.znix.xftl.hangar.EditableShip
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.crew.HsCrew
import xyz.znix.xftl.hs.crew.HsHangarIds
import xyz.znix.xftl.hs.lua.Handles
import xyz.znix.xftl.hs.lua.HsLua
import xyz.znix.xftl.hs.lua.LuaCrewEvents
import xyz.znix.xftl.hs.render.HsRenderEvents
import xyz.znix.xftl.rendering.Graphics

/**
 * The hangar's ShipManager (ShipBuilder::currentShip) as Hyperspace's scripts see it. The original's hangar builds the
 * shown ship as a ShipManager: its systems are the pSystem of the hangar's boxes (ShipBuilder::CreateSystemBoxes) and
 * Global::GetShipManager answers it for every id but 1 while the hangar is open (Global.cpp), so Hyperspace.ships.player
 * is that ship (natively, with its crew, systems and power). The engine's hangar shows blueprints, so each shown ship is also built here, as a ship of
 * its own in [InGameState.hangarHost], with the hangar's crew in their starting rooms, Hyperspace's crew list and the
 * starting power.
 *
 * As the original's, each build runs its constructor events where it happens (natively, on opening the
 * hangar and on each Right: CONSTRUCT_SHIP_MANAGER, a CONSTRUCT_ROOM per room, a CONSTRUCT_SHIP_SYSTEM per system, a
 * CONSTRUCT_PROJECTILE_FACTORY per weapon, the crew's CONSTRUCT_CREWMEMBER with the ids the build draws), then one ShipManager::OnLoop before
 * the boxes are made; while the hangar is shown the ship loops every frame (SET_BONUS_POWER per system, CREW_LOOP per
 * crew member, SHIP_LOOP) and draws inside ShipBuilder::OnRender (SHIP_MANAGER around SHIP_HULL with SHIP_ENGINES,
 * SHIP_FLOOR, SHIP_BREACHES, SHIP_SPARKS and each crew member's CREW_MEMBER_HEALTH). Nothing of it draws from the run's
 * streams or keeps a space id: the original seeds its run after the hangar.
 *
 * The original's run keeps the hangar's last ShipManager as the player's ship (natively: at the
 * run's start the ship's, every system's and every crew member's `.table` hold what the hangar's constructor and loop events put
 * there, and no constructor event runs). The engine builds the run's ship as for any run; [keepForRun] and [adopt] then make
 * the hangar's objects' Lua userdata and `.table`s the run ship's, and the run ship's own constructor events are not
 * raised ([quiet]).
 */
object HsHangarShip {
    private var host: InGameState? = null
    private var ship: Ship? = null
    /** The hangar that built [ship]: GetShipManager answers it only while that hangar is the screen shown. */
    private var owner: Any? = null
    /** [ship] ran its constructor events: it draws its render events and the run may adopt it. */
    private var live = false
    /** [ship] loops while shown (until a loop fails). */
    private var looping = false
    private var warned = false
    /** The last build's or loop's failure (diagnostics), null after a build that worked. */
    @JvmStatic var lastError: String? = null
        private set

    /**
     * A run's player ship being built that adopts the hangar's: its constructor events ran in the hangar
     * (CONSTRUCT_SHIP_MANAGER, CONSTRUCT_ROOM, CONSTRUCT_SHIP_SYSTEM, CONSTRUCT_PROJECTILE_FACTORY, CONSTRUCT_SPACEDRONE,
     * CONSTRUCT_CREWMEMBER are not raised again).
     */
    @JvmStatic var quiet = false
        private set

    /**
     * ShipBuilder::SwitchShip: [blueprint] with the hangar's [crew] becomes the hangar's ship, for [hangar] (the screen
     * the scripts must be on to see it); [first]: the ship Open built before hideFirstShipPage's switch. Null without
     * Hyperspace's Lua or when the build fails (the boxes then keep a system of their own).
     */
    @JvmStatic
    fun build(main: MainGame, blueprint: ShipBlueprint, crew: List<StartingCrew>, hangar: Any, first: Boolean = false): Ship? {
        ship = null
        owner = hangar
        live = false
        looping = false
        dropKept()
        if (!HS.luaActive) return null
        val counter = HsCrew.spaceIdState()
        try {
            quietly {
                // a new host when the content changed (the AE toggle replaces it and frees the old one's resources)
                val game = host?.takeIf { it.content === main.gameContent }
                    ?: InGameState.hangarHost(main, main.gameContent).also { host = it }
                val bp = game.blueprintManager.getShip(blueprint.name).let {
                    if (it.isPlayerShip) it else ShipBlueprint(it.sourceElement, game.datafile, true)
                }
                // the build draws the ids HsHangarIds counted for it
                HsHangarIds.baseOf(blueprint.name, first)?.let { HsCrew.resetIds(it) }
                // the last ship shown is gone: the new one is the player's (iShipId 0) from its constructor on
                game.setHangarShip(null)
                val s = Ship(bp, game, null, null, null)
                s.startSoundsMuted = true
                game.setHangarShip(s)
                ship = s
                s.loadDefaultContents()
                val reactor = s.browserStartingReactorPower()
                val rooms = HsShipState.startingCrewRooms(bp, crew.size)
                for ((i, c) in crew.withIndex()) {
                    val race = game.blueprintManager.getOrNull(c.species) as? CrewBlueprint ?: game.blueprintManager.crewOrHuman(c.species)
                    val info = LivingCrewInfo(game, race, c.name, c.colour, c.male)
                    val room = rooms.getOrNull(i)?.takeIf { it >= 0 && it < s.rooms.size }
                    if (room != null) s.addInitialCrewInRoom(info, s.rooms[room]) else s.addCrewMember(info, true, false)
                }
                crewList(s, game)
                // the start's power, settled by zero-time updates of the engine's own: no ShipManager::OnLoop of the
                // original's build, so no script sees them (native: the build's one loop comes after)
                HS.luaActive = false
                try {
                    s.browserApplyStartingPower(reactor)
                } finally {
                    HS.luaActive = true
                }
            }
        } catch (e: Throwable) {
            fail("${blueprint.name}: $e")
            ship = null
            return null
        } finally {
            HsCrew.resetIds(counter)
        }
        lastError = null
        live = true
        looping = true
        HsHangarIds.builtLive(blueprint.name, first)
        // the build's ShipManager::OnLoop, before CreateSystemBoxes (native: SHIP_LOOP, then the boxes)
        loop(hangar, 0f)
        return ship
    }

    /**
     * ShipManager_Extend::Initialize: the definition's crew list, its races drawn as [HsShipState.drawStartingCrew] draws
     * them, without names (a drawn name would mark the content's name list the run draws from).
     */
    private fun crewList(s: Ship, game: InGameState) {
        val def = HsShips.def(s.type.name)
        if (def.crewList.isEmpty()) return
        val manager = game.blueprintManager
        for (p in def.crewList) {
            var species = p.species
            if (p.isList) {
                val list = (manager.getOrNull(p.species) as? xyz.znix.xftl.BlueprintList)?.names ?: emptyList()
                species = if (list.isNotEmpty()) list[NativeRandom.nextInt(list.size)] else "human"
            }
            val male = NativeRandom.next31() % 2 == 1
            val race = xyz.znix.xftl.hs.crew.HsCrewContent.crewBlueprint(manager, species, NativeRandom)
            s.addCrewMemberInRoom(LivingCrewInfo(game, race, p.name, 0, male), s.rooms.getOrNull(p.roomId) ?: s.rooms[0], false)
            s.isAutomated = false
        }
        def.forceAutomated?.let { s.isAutomated = it }
    }

    private fun fail(what: String) {
        lastError = what
        if (!warned) {
            warned = true
            println("[WARN] hangar ship $what")
        }
    }

    /** [block] with the run's streams and the space id counter as they were (the hangar comes before the run's seed). */
    internal fun <T> quietly(block: () -> T): T {
        val browser = BrowserRandom.snapshot()
        val counter = HsCrew.spaceIdState()
        try {
            return NativeRandom.isolated { block() }
        } finally {
            BrowserRandom.restore(browser)
            HsCrew.resetIds(counter)
        }
    }

    /** Global::GetShipManager([id]) while a hangar is the screen shown: its ship for every id but 1. */
    @JvmStatic
    fun global(id: Int, shown: Any?): Ship? {
        val s = ship ?: return null
        if (shown == null || shown !== owner || id == 1) return null
        return s
    }

    /** The hangar's ship, while a hangar built one (diagnostics). */
    @JvmStatic
    fun current(): Ship? = ship

    /**
     * ShipBuilder::OnLoop -> ShipManager::OnLoop for [hangar]'s ship: the systems' bonus power, the crew's loop and
     * SHIP_LOOP, as a zero-time loop (nothing on the ship moves; the crew's AI is ShipAI's, which the hangar has not).
     * The layout's thrusters and the rooms' animations run on with the frame's [dt], as Ship::OnLoop and
     * ShipManager::OnLoop advance them.
     */
    @JvmStatic
    fun loop(hangar: Any, dt: Float) {
        val s = ship ?: return
        if (!looping || hangar !== owner || !HS.luaActive) return
        try {
            quietly { s.statusLoop() }
            xyz.znix.xftl.hs.render.HsThrusters.update(s, dt)
            xyz.znix.xftl.hs.render.HsRoomAnims.update(s, dt)
        } catch (e: Throwable) {
            fail("loop ${s.type.name}: $e")
            looping = false
        }
    }

    /** The hangar ship's render stages for [hangar], drawn by [EditableShip.draw]; null when there is none. */
    @JvmStatic
    fun stages(hangar: Any, g: Graphics, layoutOffsetX: Int, layoutOffsetY: Int): Stages? {
        val s = ship ?: return null
        if (!live || hangar !== owner || !HS.luaActive) return null
        return Stages(s, g, -layoutOffsetX.toFloat(), -layoutOffsetY.toFloat())
    }

    /**
     * ShipManager::OnRender(true, false) of the hangar's ship around the hangar's drawing of it. The hangar draws the
     * blueprint in a frame without the layout's room offset; FTL's ship frame (the one the callbacks draw in) has it, so
     * each call is made ([dx], [dy]) from the hangar's frame.
     */
    class Stages internal constructor(private val ship: Ship, private val g: Graphics, private val dx: Float, private val dy: Float) :
        EditableShip.Stages {
        private var hull = 0
        /**
         * The engine's own thrusters are to draw: no layout thrusters, and SHIP_ENGINES let them (the hangar draws them
         * after the ship).
         */
        var engines = true
            private set

        private fun <T> call(block: () -> T): T {
            val prev = HsLua.graphics
            HsLua.graphics = g
            g.translate(dx, dy)
            try {
                return quietly { block() }
            } finally {
                g.translate(-dx, -dy)
                HsLua.graphics = prev
            }
        }

        fun managerPre(): Int = call { HsRenderEvents.preShipManager(ship, true, false) }
        fun managerPost(i: Int) = call { HsRenderEvents.postShipManager(ship, i) }

        override fun hullPre(): Boolean {
            hull = call { HsRenderEvents.preShipHull(ship, 0f) }
            engines = hull >= 0
            return hull >= 0
        }

        override fun hullPost() {
            if (hull >= 0) {
                var vanilla = false
                call { ship.renderHangarEngines(g) { vanilla = true } }
                engines = vanilla
            }
            call { HsRenderEvents.postShipHull(ship, hull) }
        }

        /** The room's Hyperspace animations of [layer] (0 after its floor, 1 after its system image, 2 at the sparks). */
        override fun roomAnims(room: Int, layer: Int) {
            val r = ship.rooms.getOrNull(room) ?: return
            call { xyz.znix.xftl.hs.render.HsRoomAnims.renderRoom(g, r, layer) }
        }

        /** Layers 3 and 4 of the rooms' animations, after the ship (the hangar shows its interior). */
        fun shipAnims() = call { xyz.znix.xftl.hs.render.HsRoomAnims.renderShip(g, ship, true) }

        override fun floorPre(): Int = call { HsRenderEvents.preShip(xyz.znix.xftl.hs.lua.LuaApi.RE_SHIP_FLOOR, ship) }
        override fun floorPost(i: Int) = call { HsRenderEvents.postShip(xyz.znix.xftl.hs.lua.LuaApi.RE_SHIP_FLOOR, ship, i) }

        override fun breaches() {
            val i = call { HsRenderEvents.preShip(xyz.znix.xftl.hs.lua.LuaApi.RE_SHIP_BREACHES, ship) }
            call { HsRenderEvents.postShip(xyz.znix.xftl.hs.lua.LuaApi.RE_SHIP_BREACHES, ship, i) }
        }

        override fun sparksPre(): Int = call { HsRenderEvents.preShip(xyz.znix.xftl.hs.lua.LuaApi.RE_SHIP_SPARKS, ship) }
        override fun sparksPost(i: Int) = call { HsRenderEvents.postShip(xyz.znix.xftl.hs.lua.LuaApi.RE_SHIP_SPARKS, ship, i) }

        /** CrewMember::OnRenderHealth of each crew member after the crew (the hangar draws no bars). */
        fun crewHealth() {
            for (c in ship.crew.toTypedArray()) {
                val i = call { LuaCrewEvents.crewHealthPre(c) }
                call { LuaCrewEvents.crewHealthPost(i) }
            }
        }
    }

    // ---- the run keeps the hangar's ShipManager -----------------------------------------------------------------

    /** The hangar's ship a starting run takes over, with the `.table` ids of its objects held out of the run's end. */
    private class Kept(val ship: Ship, val tables: java.util.IdentityHashMap<Any, Int>)

    private var kept: Kept? = null

    /** The objects of [s] Lua can hold, in the order [adopt] pairs them with the run ship's. */
    private fun parts(s: Ship): List<Any> {
        val out = ArrayList<Any>()
        out.add(s)
        out.addAll(s.rooms)
        out.addAll(s.systems)
        for (hp in s.hardpoints) hp.weapon?.let { out.add(it) }
        s.drones?.drones?.forEach { if (it != null) out.add(it) }
        out.addAll(s.crew)
        return out
    }

    /**
     * The hangar is left for a run of [blueprint] (WorldManager::CreateNewGame takes ShipBuilder's ship): the shown ship
     * is kept for [adopt] when it ran its constructor events and the run starts it unedited; its objects' tables are held
     * so the run's start (which drops the last run's) leaves them. Any other way out of the hangar is [close].
     */
    @JvmStatic
    fun keepForRun(blueprint: String, edited: Boolean) {
        val s = ship
        dropKept()
        if (s != null && live && !edited && s.type.name == blueprint) kept = Kept(s, Handles.holdTables(parts(s)))
        close()
    }

    /** The run's ship is about to be built; [quiet] while it adopts the kept hangar ship of [blueprint]. */
    @JvmStatic
    fun beginRunShip(blueprint: String, customised: Boolean) {
        val k = kept
        quiet = k != null && !customised && k.ship.type.name == blueprint
        if (k != null && !quiet) dropKept()
    }

    /**
     * The run's player ship [run] has all its objects (before its first loop): the kept hangar ship's objects become its
     * (userdata and `.table`), pairing the ship, rooms by index, systems by type and order, weapons by slot, drones by
     * slot and crew by index with the same race. Returns what was paired (diagnostics).
     */
    @JvmStatic
    fun adopt(run: Ship?): String {
        val k = kept
        quiet = false
        if (k == null) return "none"
        if (run == null) { dropKept(); return "none" }
        kept = null
        val from = k.ship
        var paired = 0
        fun pair(a: Any?, b: Any?) {
            if (a == null || b == null) return
            if (Handles.adopt(a, b, k.tables)) paired++
        }
        pair(from, run)
        for (i in 0 until minOf(from.rooms.size, run.rooms.size)) pair(from.rooms[i], run.rooms[i])
        val left = ArrayList(run.systems)
        var systems = 0
        for (s in from.systems) {
            val t = left.firstOrNull { it.codename == s.codename && it.javaClass == s.javaClass } ?: continue
            left.remove(t)
            pair(s, t)
            systems++
        }
        for (i in 0 until minOf(from.hardpoints.size, run.hardpoints.size)) {
            val a = from.hardpoints[i].weapon; val b = run.hardpoints[i].weapon
            if (a != null && b != null && a.type.name == b.type.name) pair(a, b)
        }
        val da = from.drones?.drones; val db = run.drones?.drones
        if (da != null && db != null) for (i in 0 until minOf(da.size, db.size)) {
            val a = da[i]; val b = db[i]
            if (a != null && b != null && a.type.name == b.type.name) pair(a, b)
        }
        var crew = 0
        for (i in 0 until minOf(from.crew.size, run.crew.size)) {
            val a = from.crew[i]; val b = run.crew[i]
            if (a.codename == b.codename) { pair(a, b); crew++ }
        }
        // what found no partner goes as the original's destroyed objects would
        val unheld = k.tables.size
        Handles.dropHeld(k.tables)
        lastAdopt = "$paired carried; systems $systems of ${from.systems.size}/${run.systems.size}, crew $crew of " +
            "${from.crew.map { it.codename }}/${run.crew.map { it.codename }}, $unheld tables without a partner"
        return lastAdopt
    }

    /** What the last [adopt] carried (diagnostics). */
    @JvmStatic var lastAdopt = ""
        private set

    private fun dropKept() {
        val k = kept ?: return
        kept = null
        quiet = false
        Handles.dropHeld(k.tables)
    }

    /** The hangar was left for a run or the menu. */
    @JvmStatic
    fun close() {
        ship = null
        owner = null
        live = false
        looping = false
        host?.setHangarShip(null)
    }
}
