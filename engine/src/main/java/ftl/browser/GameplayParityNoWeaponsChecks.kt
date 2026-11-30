package ftl.browser

import xyz.znix.xftl.Ship
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.ResourceSet
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.DroneBlueprint

/**
 * A player ship without a weapon system (or drone system) that gains a weapon (or drone). Equipment::AddWeapon (1.6.14
 * 0x53f180) gives a weapon its own slot only with a weapon system (HasSystem(3)) and a free slot; otherwise its box loop
 * finds no weapon box that takes it (WeaponEquipBox::CanHoldWeapon 0x762610 is "has a WeaponSystem") and it goes to the
 * first free cargo box, else to the over-capacity box. Equipment::AddDrone (0x53d500) is the same with HasSystem(4).
 * Every way the player gains one goes there: an event's reward (WorldManager 0x615930 -> AddWeapon(bp, 1, 0)), the store,
 * the console, Hyperspace's Lua Equipment:AddWeapon. Equipment::OnRender and Equipment::ValidBox (0x53a9f0, 0x53d790)
 * neither draw nor use the weapon boxes without the system. Oracle session r30nw-flag (Multiverse's PLAYER_SHIP_FLAGSHIP,
 * no weapon or drone system): console WEAPON / DRONE and an event's weapon land in the cargo, the full hold's next weapon
 * in the over-capacity box, the equipment screen shows "System not installed".
 * Ship.addBlueprint used to put the weapon on the first hardpoint whatever the systems.
 *
 * A save written before the fix may hold such a weapon on a hardpoint: loading moves it to the cargo.
 * A step of its own in BrowserGameplayParityDiagnostics, so it runs under a mod's data too.
 */
internal object GameplayParityNoWeaponsChecks {
    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val parts = ArrayList<String>()
        val failures = ArrayList<String>()
        try {
            for (case in listOf({ gains(main, container) }, { oldSave(main, container) })) {
                try {
                    parts += case()
                } catch (e: Throwable) {
                    failures += e.message ?: e::class.simpleName ?: "?"
                }
            }
        } finally {
            BrowserEngine.resetInput()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" || ") }
        return parts.joinToString(", ")
    }

    /** A fresh Kestrel without its weapon and drone systems and with an empty hold. */
    private fun systemless(main: MainGame, container: GameContainer): InGameState {
        val state = BrowserGameplayParityDiagnostics.fresh(main, container)
        val ship = state.player
        ship.weapons?.let { xyz.znix.xftl.hs.systems.HsSystemInstall.removeSystem(ship, it) }
        ship.drones?.let { xyz.znix.xftl.hs.systems.HsSystemInstall.removeSystem(ship, it) }
        check(ship.weapons == null && ship.drones == null) { "Fixture: ${ship.type.name} kept its weapon or drone system" }
        emptyHold(ship)
        return state
    }

    private fun emptyHold(ship: Ship) {
        for (slot in 0 until ship.cargoSlotCount) ship.setCargoAt(slot, null)
        ship.cargoBlueprints[4] = null
        ship.cargoBlueprints[5] = null
        if (ship.hs != null) xyz.znix.xftl.hs.ship.HsEquipment.onJump(ship)
        ship.cargoUpdated()
    }

    private fun slots(ship: Ship): List<String?> = ship.hardpoints.map { it.weapon?.type?.name }

    private fun gains(main: MainGame, container: GameContainer): String {
        val state = systemless(main, container)
        val ship = state.player
        val bm = state.blueprintManager
        val failures = ArrayList<String>()
        fun expect(ok: Boolean, what: () -> String) { if (!ok) failures += what() }
        fun weapon(name: String) = bm[name] as AbstractWeaponBlueprint

        // the console / an event's AddWeapon(bp, 1, 0)
        ship.addBlueprint(weapon("LASER_BURST_1"), true)
        expect(slots(ship).all { it == null } && ship.cargoAt(0)?.name == "LASER_BURST_1") {
            "a weapon without a weapon system: hardpoints ${slots(ship)}, hold ${(0 until ship.cargoSlotCount).map { ship.cargoAt(it)?.name }} (native: the first cargo box)"
        }
        // an event's reward
        state.givePlayerResources(ResourceSet().also { it.items += weapon("LASER_BURST_2") })
        expect(slots(ship).all { it == null } && ship.cargoAt(1)?.name == "LASER_BURST_2") {
            "an event's weapon without a weapon system: hardpoints ${slots(ship)}, hold ${(0 until ship.cargoSlotCount).map { ship.cargoAt(it)?.name }}"
        }
        // a drone without a drone system
        ship.addBlueprint(bm["COMBAT_1"] as DroneBlueprint, true)
        expect(ship.cargoAt(2)?.name == "COMBAT_1") { "a drone without a drone system: hold ${(0 until ship.cargoSlotCount).map { ship.cargoAt(it)?.name }}" }

        // the equipment screen: no weapon or drone boxes
        val boxes = xyz.znix.xftl.game.ShipEquipmentPanel(state, ship).also { it.diagnosticRelayout() }.diagnosticItemBoxes()
        expect(boxes.none { it.kind == "weapon" || it.kind == "drone" }) {
            "the equipment screen without the systems shows ${boxes.count { it.kind == "weapon" }} weapon and ${boxes.count { it.kind == "drone" }} drone boxes (native: none)"
        }

        // a full hold: the next weapon goes to the over-capacity box, never to a hardpoint
        var guard = 20
        while (!ship.cargoFull() && guard-- > 0) ship.addBlueprint(weapon("LASER_BURST_1"), false)
        expect(ship.cargoFull() && !ship.hasOverflow()) { "Fixture: the hold did not fill (${ship.allCargo().map { it.name }})" }
        ship.addBlueprint(weapon("ION_1"), true)
        expect(slots(ship).all { it == null } && ship.hasOverflow()) {
            "a weapon with a full hold and no weapon system: hardpoints ${slots(ship)}, over capacity ${ship.hasOverflow()} (native: the over-capacity box)"
        }
        // the store's own test: a weapon or drone box needs its system
        expect(!ship.addBlueprint(weapon("LASER_BURST_1"), false) && slots(ship).all { it == null }) {
            "a purchase with a full hold and no weapon system found room: hardpoints ${slots(ship)}"
        }

        // the systems installed later (ShipManager::AddSystem, as a store's system box): the hold stays as it is, the
        // empty weapon boxes appear, the next weapon and drone take their own boxes (oracle r30nw-install-rhyme)
        val hold = ship.allCargo().map { it.name }
        install(ship, "weapons")
        install(ship, "drones")
        expect(ship.weapons != null && ship.drones != null) { "Fixture: the weapon or drone system did not install" }
        expect(ship.allCargo().map { it.name } == hold && slots(ship).all { it == null }) {
            "installing the weapon system moved the hold: $hold -> ${ship.allCargo().map { it.name }}, hardpoints ${slots(ship)} (native: unchanged)"
        }
        val after = xyz.znix.xftl.game.ShipEquipmentPanel(state, ship).also { it.diagnosticRelayout() }.diagnosticItemBoxes()
        expect(after.count { it.kind == "weapon" } == (ship.weaponSlots ?: 4) && after.none { it.kind == "weapon" && it.item != null }) {
            "the equipment screen after the install: ${after.filter { it.kind == "weapon" }.map { it.item?.name }}"
        }
        ship.addBlueprint(weapon("LASER_BURST_3"), true)
        expect(slots(ship).firstOrNull() == "LASER_BURST_3") { "a weapon after the install: hardpoints ${slots(ship)} (native: the first weapon box)" }
        ship.addBlueprint(bm["COMBAT_1"] as DroneBlueprint, true)
        expect(ship.drones?.drones?.firstOrNull()?.type?.name == "COMBAT_1") { "a drone after the install: ${ship.drones?.drones?.map { it?.type?.name }}" }

        check(failures.isEmpty()) { "${failures.size} broken: " + failures.joinToString(" | ") }
        return "no weapon/drone system: weapons and drones to the hold, then the over-capacity box; no boxes on the equipment screen; installed later: hold kept, new items in their boxes"
    }

    /** ShipManager::AddSystem: Hyperspace's Lua path, else the room the layout has for it (HsConsole's SYS). */
    private fun install(ship: Ship, name: String) {
        if (xyz.znix.xftl.hs.HS.active) {
            xyz.znix.xftl.hs.lua.LuaAdaptersWP5Ship.luaAddSystem(ship, xyz.znix.xftl.hs.systems.HsSystems.nameToId(name))
            return
        }
        val slot = ship.systemSlots.firstOrNull { it.system.name == name && it.room.system == null } ?: return
        slot.room.setSystem(slot)
        slot.room.system?.let { ship.browserPowerNewSystem(it) }
    }

    /** A save holding a weapon on a hardpoint of a ship without a weapon system loads with the weapon in the hold. */
    private fun oldSave(main: MainGame, container: GameContainer): String {
        val state = systemless(main, container)
        val ship = state.player
        ship.hardpoints[0].weapon = (state.blueprintManager["LASER_BURST_1"] as AbstractWeaponBlueprint).buildInstance(ship)
        ship.cargoUpdated()
        val xml = BrowserXml.write(state.saveGameState())
        main.loadSavedGame(BrowserXml.parse(xml))
        val loaded = (main.currentState as InGameState).player
        check(loaded.weapons == null && slots(loaded).all { it == null } && loaded.cargoAt(0)?.name == "LASER_BURST_1") {
            "a saved hardpoint weapon without a weapon system: loaded hardpoints ${slots(loaded)}, hold ${(0 until loaded.cargoSlotCount).map { loaded.cargoAt(it)?.name }} (expected in the hold)"
        }
        return "an old save's hardpoint weapon without a weapon system loads into the hold"
    }
}
