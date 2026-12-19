package xyz.znix.xftl.sector

import org.jdom2.Element
import xyz.znix.xftl.Ship
import xyz.znix.xftl.VisualRandom
import xyz.znix.xftl.environment.*
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.StoreData
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.savegame.ISerialReferencable
import xyz.znix.xftl.savegame.ObjectRefs
import xyz.znix.xftl.savegame.RefLoader
import xyz.znix.xftl.savegame.SaveUtil
import kotlin.random.Random

/**
 * Represents a single beacon on the star map.
 */
class Beacon(
    /**
     * The beacon's position on the sector map
     */
    var pos: ConstPoint,

    /**
     * The event at this beacon, as the sector generation created it. Even
     * empty beacons have events, which set stuff like the background and
     * flavour text.
     */
    createdEvent: CreatedEvent,

    /**
     * True if this is the exit beacon to progress to the next sector (Location::beacon; Hyperspace scripts write it).
     */
    var isExit: Boolean,

    /**
     * True if this is the location of the rebel base, in the last stand.
     */
    val isBase: Boolean,

    /**
     * The seed used for this beacon to generate the seeds for everything
     * else (environment, store, etc).
     */
    private val masterSeed: Int,
) : ISerialReferencable {

    /** A beacon whose event is only known by its template (saves from before events were created eagerly). */
    constructor(pos: ConstPoint, event: Event, isExit: Boolean, isBase: Boolean, masterSeed: Int) :
            this(pos, CreatedEvent.fromTemplate(event), isExit, isBase, masterSeed)

    /**
     * The event at this beacon. Setting it replaces the created event with
     * the bare template (console and test paths, vanilla imports).
     */
    var createdEvent: CreatedEvent = createdEvent
        set(value) {
            // A new LocationEvent starts with an empty ShipEvent::actualBlueprint (see [shipSaved]).
            if (value !== field) {
                shipSaved = false
                hazardKept = false
            }
            field = value
        }

    var event: Event
        get() = createdEvent.template
        set(value) {
            createdEvent = CreatedEvent.fromTemplate(value)
        }

    /**
     * This beacon's position on the 6x4 grid that all the sectors fit within.
     */
    val gridPos: ConstPoint = pos.divideTruncate(Sector.CELL_SIZE).const

    /**
     * Without long-range scanners, what should this beacon be displayed as?
     *
     * This stores the state of the beacon as the player left it, so they can see if they've previously visited
     * a beacon and if so whether they jumped out of a fight.
     */
    val state: State
        get() = when {
            isOvertaken -> State.OVERTAKEN
            !visited -> State.UNVISITED
            ship != null -> State.VISITED_DANGER
            else -> State.VISITED_CLEAR
        }

    /**
     * StarMap location flag +0x1e: the beacon lies inside a map nebula
     * cloud. The fleet slows down there and quests aren't placed there.
     */
    var inNebula: Boolean = false

    /**
     * A cloud covered a beacon that already had its event (the start, exit
     * or a quest); the original then sets that event's environment to a
     * nebula (0x5f5b40).
     */
    var forcedNebula: Boolean = false

    /**
     * LocationEvent::ClearEvent (0x6119f0) wiped the beacon's event: the hazard is gone (a nebula or ion storm
     * is left as a plain nebula), as are the store/reveal/distress/repair flags. The original does it when the
     * player jumps away (ClearLocation 0x614d00, via 0x619fc8) and on every load for visited beacons other
     * than the current one (StarMap::LoadGame 0x5fb9a0), and the flagship's step forces it at the current
     * beacon (0x5f5630). Fleet encounters and the exit beacon keep their event.
     */
    var eventCleared: Boolean = false

    /**
     * The event's ShipEvent::actualBlueprint has a name (LocationEvent +0x1cc, its length +0x1d0): ClearLocation
     * (0x614d00) saved a hostile ship still here into the event (ShipManager::SaveToBlueprint), and WorldManager::
     * CreateShip (0x6149c0) builds the ship from it on a return. Nothing empties it again while the event stays (the
     * ship being destroyed later only clears ShipEvent::present), so it outlives the ship.
     */
    @JvmField var shipSaved: Boolean = false

    /**
     * ClearEvent ran with [shipSaved]: its +0x1d0 branch keeps the location's environment (an ion storm stays a storm
     * and gets the storm's effect, no nebula sensors cap; asteroids, a sun, a pulsar or an ASB stay too) instead of
     * leaving only a nebula. Set by the first clear; a hazard already gone stays gone.
     */
    @JvmField var hazardKept: Boolean = false

    /**
     * ClearEvent (0x6119f0) for a beacon whose LocationEvent is [force]d or not: a fleet event (+0x610) survives
     * an unforced clear, and the exit beacon (+0x614) keeps its hazard. [dropLive] also drops the running
     * environment (the player left); the flagship's step leaves the one already active.
     */
    fun clearEvent(force: Boolean, dropLive: Boolean) {
        if (hasFleetEvent && !force)
            return
        // ClearEvent first empties the event's status effects (LocationEvent +0x644), so a later arrival (CreateLocation
        // 0x6183a0 applies them again with 0x613a10, after ClearLocation's ClearStatusAll 0x49e2b0) has none of them.
        powerLimitEffects.clear()
        powerLossEffects.clear()
        if (isExit)
            return
        if (!eventCleared)
            hazardKept = shipSaved
        eventCleared = true
        if (dropLive)
            actualEnvironment = null
        // ... then, with no ship saved in the event (+0x1d0 empty), a nebula or ion storm location (+0x604 3 or 4)
        // becomes a plain nebula and gets StatusEffect::GetNebulaEffect back (exe data 0x8848f0: limit, sensors, 0,
        // both ships): the sensors stay capped on a return (as in native 1.6.14); any other hazard goes. With a
        // ship saved the environment stays: a nebula gets the nebula's effect, a storm the storm's (0x884900, which
        // the storm's environment applies here), anything else none.
        val type = nativeEnvironmentType
        if (if (hazardKept) type == EnvironmentType.NEBULA else type.isNebula)
            powerLimitEffects["sensors"] = 0
    }

    /** Nebula for map purposes: in a cloud, or a nebula event (older saves). */
    val isMapNebula: Boolean get() = inNebula || environmentTypes.any { it.isNebula }

    /** Every hazard the scene has up: the environment's type, then the ones later events stacked on it (Hyperspace). */
    val environmentTypes: List<EnvironmentType>
        get() = actualEnvironment?.let { env -> env.layers.map { it.type } } ?: listOf(environmentType)

    val environmentType: EnvironmentType
        get() {
            actualEnvironment?.let { return it.type }
            val type = nativeEnvironmentType
            return when {
                // Hyperspace <removeNebula> (bNebula and the storm off) and <removeHazards> (only a nebula stays).
                hsNebulaRemoved && type.isNebula -> EnvironmentType.NORMAL
                hsHazardsRemoved -> if (type.isNebula) EnvironmentType.NEBULA else EnvironmentType.NORMAL
                else -> type
            }
        }

    /** Hyperspace: the secretSectorWarp of the last event shown here that named one (Location::event's name). */
    @JvmField var hsSecretWarp: String? = null

    /** Hyperspace: the scene's hazards and nebula were removed by an event (see [environmentType]). */
    @JvmField var hsHazardsRemoved = false
    @JvmField var hsNebulaRemoved = false

    /**
     * The beacon's own event is a nebula location: its environment is a nebula or an ion storm before any Hyperspace
     * removal. Every native path that makes one also adds StatusEffect::GetNebulaEffect to the event (1.6.9
     * EventGenerator::CreateEvent 0x5b8940 for environment 3 or 4, StarMap::GenerateNebulas 0x5d17e0,
     * TurnIntoFleetLocation 0x5d0940, SetupNoFuel 0x5d0250); see DialogueWindow.applyStatuses.
     */
    val nebulaLocation: Boolean get() = nativeEnvironmentType.isNebula

    private val nativeEnvironmentType: EnvironmentType
        get() {
            var type = if (forcedNebula) EnvironmentType.NEBULA else event.environment ?: EnvironmentType.NORMAL
            // The fleet takeover (StarMap 0x5f4ca0) gave the beacon a fresh fleet event, never cleared since, whose own
            // environment is the hazard (WorldManager::CreateLocation 0x6183a0 -> ModifyEnvironment 0x613640): the ASB
            // for FLEET_EASY[_DLC], FLEET_EASY_BEACON_DLC and NO_FUEL_FLEET_DLC, an ion storm for FLEET_EASY_NEBULA,
            // none for the easy exit's FLEET_EASY_BEACON and NO_FUEL_FLEET, a nebula for an exit in a cloud (+0x604 = 3).
            if (isOvertaken && hasFleetEvent)
                return type
            if (eventCleared && !hazardKept)
                type = if (type.isNebula) EnvironmentType.NEBULA else EnvironmentType.NORMAL
            return when {
                !isOvertaken -> type

                // Overtaken in an older save, with the old event still in place: clear any special events,
                // though preserving the nebula-ness of this beacon.
                type == EnvironmentType.NEBULA || type == EnvironmentType.ION_STORM -> EnvironmentType.NEBULA
                isExit && sector.browserDifficulty == xyz.znix.xftl.game.Difficulty.EASY -> EnvironmentType.NORMAL
                else -> EnvironmentType.PDS
            }
        }

    /**
     * The sector this beacon resides within.
     *
     * It can only be set once, via [bindSector], and will throw an exception if used before it is set.
     */
    lateinit var sector: Sector
        private set

    /** Whether [sector] is set (test beacons may have none). */
    val hasSector: Boolean get() = this::sector.isInitialized

    /**
     * The beacons connected this beacon on the star map, to which the player can jump from here.
     */
    lateinit var neighbours: List<Beacon>
        private set

    val environmentSeed: Int
    val storeSeed: Int
    val eventSeed: Int

    /**
     * The ship remaining here. Either the player jumped off while fighting it, or it was/became
     * neutral from an event. Currently only the former is supported, when coming back the ship
     * will be gone.
     */
    var ship: Ship? = null
        set(value) {
            field = value

            // Bosses aren't saved at a beacon, since if you jump away and back again they're re-created.
            require(value?.boss == null) { "Cannot save the flagship at a beacon!" }
        }

    /** Hyperspace: Location::visited as a count (revisit seeds), and the renameBeacon name (null: the event's). */
    @JvmField var hsVisits: Int = 0
    @JvmField var hsName: String? = null
    /** Hyperspace: Location::spaceImage after a changeBackground (null: the event's own image list). */
    @JvmField var hsSpaceImage: String? = null

    /**
     * Has this beacon been previously visited?
     *
     * Arriving is StarMap::TravelToLocation (1.6.9 0x5c8760): the beacon and every connected one become known
     * (Location::known), which also drops a Hyperspace script's [hsKnown].
     */
    var visited: Boolean = false
        set(value) {
            field = value
            if (value) {
                hsKnown = null
                if (this::neighbours.isInitialized) for (n in neighbours) n.hsKnown = null
            }
        }

    /** Hyperspace: Location::known as a script last wrote it, until the next arrival here or next door. */
    @JvmField var hsKnown: Boolean? = null

    /**
     * Location::known: set for the beacon arrived at and its neighbours (TravelToLocation), so visited or next to a
     * visited beacon; a Hyperspace script may set or clear it ([hsKnown]).
     */
    val known: Boolean
        get() = hsKnown ?: (visited || (this::neighbours.isInitialized && neighbours.any { it.visited }))

    /** Hyperspace: Location::boss as a script last wrote it (null: the flagship's position, see [Sector.bosses]). */
    @JvmField var hsBoss: Boolean? = null

    /** Hyperspace Lua: the scene CreateLocation stored on the Location (image list, backdrop, planet desc). */
    class HsScene(@JvmField val list: String, @JvmField val back: String?, @JvmField val planet: Pair<String?, IntArray>)
    @JvmField var hsScene: HsScene? = null

    /**
     * The scene WorldManager::CreateLocation stored on this Location at the first arrival (backdrop, planet, fleet):
     * null until then ([xyz.znix.xftl.environment.BeaconScene.create]).
     */
    @JvmField var scene: xyz.znix.xftl.environment.BeaconScene? = null

    /** Hyperspace Lua: Location::spaceImage / planet / space as the arrival's [scene] set them (later events leave them). */
    fun hsSceneFrom(game: InGameState, s: xyz.znix.xftl.environment.BeaconScene) {
        if (hsScene != null) return
        val planet = s.planet?.removePrefix("img/") to intArrayOf(s.planetW, s.planetH, s.planetX, s.planetY, if (s.planetTurned) 180 else 0)
        hsScene = HsScene(s.backList, s.backdrop?.removePrefix("img/"), if (s.planet == null) null to IntArray(5) else planet)
    }

    /** SpaceManager's current backdrop and planet when the ship leaves (they stay for the next arrival's picks). */
    fun captureSpace(map: GameMap) {
        val env = actualEnvironment ?: return
        map.spaceBack = env.spaceBackdropId ?: map.spaceBack
        map.spacePlanet = env.spacePlanetId
    }

    /**
     * Is a store available at this beacon? This isn't the same as event.isStore, as events
     * where a store becomes available as a result of player actions (eg a quest to save
     * a store from the rebels, or saving a merchant that was under attack by pirates) can
     * reveal a store.
     */
    var hasStore: Boolean = event.isStore

    private var internalStore: StoreData? = null

    /**
     * True if the event at this beacon was created by an event.
     *
     * This is used to display the quest label in the map screen,
     * if this beacon is unvisited.
     */
    var hasQuest: Boolean = false

    /** The name AddQuest (0x5f8920) was given for this beacon's quest event, saved to vanilla saves. */
    var questName: String? = null

    /**
     * For all the status effects applied at this beacon, this states what
     * the final power limit is for each system by name.
     *
     * Enemy ship effects are left in place and never cleared, while the player
     * can jump between beacons and these need to be preserved.
     */
    val powerLimitEffects = HashMap<String, Int>()

    /** The `loss` statuses (ShipSystem +0x120) applied at this beacon, by system name; kept apart from the limits. */
    val powerLossEffects = HashMap<String, Int>()

    /**
     * Location::flashTracker (Location +0x80): a 2 s looping tracker the Location constructor (1.6.9 0x5c6ad0) starts
     * at (random32 % 2001) / 1000 s; StarMap::OnLoop advances it while the map is open. Its alpha level (rising to 1
     * at 1 s and back) flashes the overtake warning, and the labels pulse between half and full alpha with it
     * (StarMap::RenderLabels 1.6.14 0x5ef050). The generator sets the drawn start; a loaded map starts anywhere.
     */
    var flashTime: Float = VisualRandom.nextFloat() * 2f

    /** AnimationTracker::Update (1.6.9 0x59ade0) for the 2 s loop: a finished loop restarts at 0, the end is held a frame. */
    fun advanceFlash(seconds: Float) {
        if (flashTime == 2f)
            flashTime = 0f
        flashTime = (flashTime + seconds).coerceAtMost(2f)
    }

    /** AnimationTracker::GetAlphaLevel (1.6.9 0x59c490) of [flashTime]: 0 at the ends of the loop, 1 halfway. */
    val flashAlpha: Float get() = (1f - kotlin.math.abs(flashTime - 1f)).coerceIn(0f, 1f)

    var browserFleetThreatened = false

    /**
     * The event is the fleet encounter that the fleet takeover (StarMap 0x5f4ca0) created when the fleet took this
     * beacon; arriving shows it. False for beacons overtaken in older saves, which build one on arrival.
     */
    var hasFleetEvent = false

    var isOvertaken: Boolean = false
        set(value) {
            field = value
            if (value) {
                hasStore = false
                hasQuest = false
            }
        }

    private var actualEnvironment: AbstractEnvironment? = null

    /** The scene if it was built (visited or shown), without building it (Hyperspace Location::planet / space). */
    val hsEnvironmentOrNull: AbstractEnvironment? get() = actualEnvironment

    init {
        val rand = Random(masterSeed)
        environmentSeed = rand.nextInt()
        storeSeed = rand.nextInt()
        eventSeed = rand.nextInt()
    }

    /**
     * Set the store contents directly - used by the vanilla save loader,
     * which restores a store's stock from the save.
     */
    fun setStoreData(data: StoreData?) {
        internalStore = data
    }

    /**
     * WorldManager::CreateStore (0x613010): the store is made when an event
     * with a store is applied, drawing from the global stream, and stays
     * with the beacon; a revisit finds the same store.
     */
    @JvmOverloads
    fun createStore(game: InGameState, event: CreatedEvent? = null) {
        if (!hasStore || internalStore != null)
            return

        // Hyperspace Seeds.cpp Store::OnInit (1b05a07) calls the CRT srand(), not srandom32: random32 is the
        // game's own generator (its rand() hooks are commented out), so it does not reseed the stores: two
        // stores made at the same beacon differ.

        // Hyperspace: an event's custom store replaces Store::OnInit (StoreComplete::OnInit).
        val hsDef = xyz.znix.xftl.hs.ship.HsStores.definitionFor(game, event)
        if (hsDef != null) {
            xyz.znix.xftl.hs.ship.HsStores.diagnosticScan?.invoke(game, hsDef, game.eventCreator.currentLevel())
            internalStore = StoreData().also { it.hs = xyz.znix.xftl.hs.ship.HsStores.generate(game, hsDef, game.eventCreator.currentLevel()) }
            return
        }
        internalStore = StoreData().also { it.generateRandomContents(game) }
    }

    /**
     * CommandGui::CreateNewStore(level) (the HS console's STORE): a new store here, drawn from the global stream
     * (an event's custom store or the console's FORCE_STORE one replaces the random contents).
     */
    fun hsCreateNewStore(game: InGameState, level: Int) {
        hasStore = true
        val hsDef = xyz.znix.xftl.hs.ship.HsStores.definitionFor(game, createdEvent)
        internalStore = StoreData().also {
            if (hsDef != null) it.hs = xyz.znix.xftl.hs.ship.HsStores.generate(game, hsDef, level)
            else it.generateRandomContents(game, level = level)
        }
    }

    /** The store, made now (from the global stream) if the event that carries it never created it. */
    fun getStore(game: InGameState): StoreData? {
        createStore(game, createdEvent)
        return internalStore
    }

    fun bindSector(sector: Sector, neighbours: List<Beacon>) {
        synchronized(this) {
            check(!this::sector.isInitialized) { "Sector already set!" }
            this.sector = sector
            this.neighbours = neighbours
        }
    }

    /**
     * Whether the beacon's hazard is dangerous right now, without creating
     * the environment if it doesn't exist yet.
     */
    val isEnvironmentDangerous: Boolean
        get() = actualEnvironment?.let { env -> env.layers.any { it.isDangerous } } ?: environmentType.isDangerous

    /** Location::boss: the flagship waits here (a script may write it, Hyperspace Lua). */
    val holdsFlagship: Boolean
        get() = hsBoss ?: (hasSector && sector.bosses.any { it.beacon === this })

    fun getEnvironment(game: InGameState): AbstractEnvironment {
        actualEnvironment?.let { return it }

        // WorldManager::CreateLocation (1.6.9 0x5f2be0): a location holding the flagship takes BossShip::GetEvent's event
        // (1.6.14 0x407580: BOSS_TEXT_<stage>, ship and rebel fleet set, no environment) instead of its own, and
        // ModifyEnvironment reads that one: the fleet's ASB (or storm) of a beacon it holds is not up during the fight.
        // Hyperspace's CreateLocation hook calls the original first and keeps it.
        val type = if (holdsFlagship) EnvironmentType.NORMAL else environmentType
        val env = type.create(game, this)
        actualEnvironment = env
        return env
    }

    /**
     * The environment a ship's power reads. Only an ion storm takes power, and it is the only hazard this may make:
     * the others draw from the global stream when they start, which ModifyEnvironment does after the event's ship is
     * built, and building that ship reads the power.
     */
    fun powerEnvironment(game: InGameState): AbstractEnvironment? =
        actualEnvironment ?: if (environmentType == EnvironmentType.ION_STORM) getEnvironment(game) else null

    /**
     * Remove the current environment associated with the beacon, so it'll be
     * re-created next time it's used.
     *
     * This should be called after changing the beacon's event, so it reflects
     * the new event's environment.
     */
    fun clearEnvironment() {
        actualEnvironment = null
    }

    /**
     * Put back the scene the ship is in after the fleet's step ([Sector.overtake] rebuilds a beacon's scene):
     * The fleet takeover (StarMap 0x5f4ca0) never touches the SpaceManager scene, so the location being left
     * keeps its ambience and hazard until ClearLocation (0x614d00) ends the jump-out.
     */
    fun restoreEnvironment(environment: AbstractEnvironment) {
        actualEnvironment = environment
    }

    /**
     * Hyperspace (WorldManager::ModifyEnvironment): the hazard of a later event at the beacon is added to the ones the
     * scene has up. [env] of the same family as the scene's own (nebula / ion storm) replaces it, keeping the stack;
     * on a plain scene it is the scene.
     */
    fun addEnvironment(env: AbstractEnvironment) {
        fun family(e: AbstractEnvironment) = if (e.type.isNebula) EnvironmentType.NEBULA else e.type
        val cur = actualEnvironment
        when {
            cur == null || cur.type == EnvironmentType.NORMAL -> actualEnvironment = env
            family(cur) == family(env) -> { env.stacked += cur.stacked; actualEnvironment = env }
            else -> cur.stack(env)
        }
    }

    /**
     * FOR USE WITH THE DEBUG CONSOLE ONLY!
     */
    fun debugSetEnvironment(environment: AbstractEnvironment) {
        actualEnvironment = environment
    }

    fun saveToXML(elem: Element, refs: ObjectRefs) {
        SaveUtil.addObjectId(elem, refs, this)

        SaveUtil.addAttrInt(elem, "x", pos.x)
        SaveUtil.addAttrInt(elem, "y", pos.y)

        SaveUtil.addAttrBool(elem, "visited", visited)
        if (inNebula)
            elem.setAttribute("browserInNebula", "true")
        if (forcedNebula)
            elem.setAttribute("browserForcedNebula", "true")
        if (eventCleared)
            elem.setAttribute("browserEventCleared", "true")
        elem.setAttribute("browserShipSaved", shipSaved.toString())
        if (hazardKept)
            elem.setAttribute("browserHazardKept", "true")
        elem.setAttribute("browserOvertaken", isOvertaken.toString())
        elem.setAttribute("browserFleetThreatened", browserFleetThreatened.toString())
        if (hasFleetEvent)
            elem.setAttribute("browserFleetEvent", "true")
        SaveUtil.addTagBoolIfTrue(elem, "isExit", isExit)
        SaveUtil.addTagBoolIfTrue(elem, "isBase", isBase)
        SaveUtil.addTagBoolIfTrue(elem, "hasStore", hasStore)
        SaveUtil.addTagBoolIfTrue(elem, "hasQuest", hasQuest)
        questName?.let { elem.setAttribute("browserQuestName", it) }
        // Hyperspace: Location::visited and the changeBackground image (absent in vanilla saves).
        if (hsVisits != 0) elem.setAttribute("hsVisits", hsVisits.toString())
        hsSpaceImage?.let { elem.setAttribute("hsSpaceImage", it) }
        if (hsHazardsRemoved) elem.setAttribute("hsHazardsRemoved", "true")
        if (hsNebulaRemoved) elem.setAttribute("hsNebulaRemoved", "true")
        hsKnown?.let { elem.setAttribute("hsKnown", it.toString()) }
        hsBoss?.let { elem.setAttribute("hsBoss", it.toString()) }
        scene?.let { elem.addContent(it.save()) }
        hsScene?.let { s -> elem.setAttribute("hsScene", listOf(s.list, s.back ?: "", s.planet.first ?: "", s.planet.second.joinToString(",")).joinToString("|")) }

        // Save the event by name - events are immutable and are
        // loaded from the game's XML, so we only need to uniquely
        // identify them, not store all their data. What its creation drew
        // goes in a child element.
        SaveUtil.addAttr(elem, "eventId", event.deserialisationId)
        if (createdEvent.eager) {
            val createdElem = Element("createdEvent")
            createdEvent.saveToXML(createdElem)
            elem.addContent(createdElem)
        }

        // Save the master seed, so we can regenerate all the other seeds
        // without storing them separately.
        SaveUtil.addAttrInt(elem, "seed", masterSeed)

        // This both marks the set environment, and whether the environment
        // object needs to be deserialised.
        if (actualEnvironment != null) {
            SaveUtil.addAttr(elem, "env", actualEnvironment!!.type.name)
            actualEnvironment!!.saveToXML(elem)
            // Hyperspace: the hazards later events stacked on the scene
            for (extra in actualEnvironment!!.stacked) {
                val stackElem = Element("stackedEnv")
                SaveUtil.addAttr(stackElem, "env", extra.type.name)
                extra.saveToXML(stackElem)
                elem.addContent(stackElem)
            }
        }

        if (internalStore != null) {
            val storeElem = Element("storeData")
            internalStore!!.saveToXML(storeElem)
            elem.addContent(storeElem)
        }

        // Save the power limits
        for ((system, limit) in powerLimitEffects) {
            val powerLimit = Element("powerLimit")
            powerLimit.setAttribute("system", system)
            powerLimit.setAttribute("limit", limit.toString())
            elem.addContent(powerLimit)
        }
        for ((system, loss) in powerLossEffects) {
            val powerLoss = Element("powerLoss")
            powerLoss.setAttribute("system", system)
            powerLoss.setAttribute("loss", loss.toString())
            elem.addContent(powerLoss)
        }

        // If there's a ship at this beacon, save it.
        // This is how the ship the player is fighting is loaded.
        if (ship != null) {
            val shipElem = Element("enemyShip")
            ship!!.saveToXML(shipElem, refs)
            elem.addContent(shipElem)
        }

        // Note we don't save the neighbours - the sector does that using a more
        // compact encoding than what we can easily use.
    }

    companion object Deserialiser {
        fun loadFromXML(elem: Element, refs: RefLoader, game: InGameState): Beacon {
            // To create our beacon, we need to load a few things first.
            // Everything else goes in mutable variables, so we can set them later.
            val eventId = SaveUtil.getAttr(elem, "eventId")
            val seed = SaveUtil.getAttrInt(elem, "seed")
            val event = game.eventManager.getSavedEvent(eventId)
            val isExit = SaveUtil.getOptionalTagBool(elem, "isExit") ?: false
            val isBase = SaveUtil.getOptionalTagBool(elem, "isBase") ?: false

            val pos = ConstPoint(
                SaveUtil.getAttrInt(elem, "x"),
                SaveUtil.getAttrInt(elem, "y")
            )

            // This gets us all the information we need to create and start
            // populating our beacon.
            val beacon = Beacon(pos, event, isExit, isBase, seed)
            elem.getChild("createdEvent")?.let { beacon.createdEvent = CreatedEvent.loadFromXML(it, game) }
            SaveUtil.registerObjectId(elem, refs, beacon)

            beacon.visited = SaveUtil.getAttrBool(elem, "visited")
            beacon.inNebula = elem.getAttributeValue("browserInNebula") == "true"
            beacon.forcedNebula = elem.getAttributeValue("browserForcedNebula") == "true"
            beacon.eventCleared = elem.getAttributeValue("browserEventCleared") == "true"
            beacon.hasStore = SaveUtil.getOptionalTagBool(elem, "hasStore") ?: false
            beacon.hasQuest = SaveUtil.getOptionalTagBool(elem, "hasQuest") ?: false
            beacon.questName = elem.getAttributeValue("browserQuestName")
            beacon.hsVisits = elem.getAttributeValue("hsVisits")?.toIntOrNull() ?: 0
            beacon.hsSpaceImage = elem.getAttributeValue("hsSpaceImage")
            beacon.hsHazardsRemoved = elem.getAttributeValue("hsHazardsRemoved") == "true"
            beacon.hsNebulaRemoved = elem.getAttributeValue("hsNebulaRemoved") == "true"
            beacon.hsKnown = elem.getAttributeValue("hsKnown")?.toBooleanStrictOrNull()
            elem.getAttributeValue("hsScene")?.split('|')?.takeIf { it.size == 4 }?.let { p ->
                beacon.hsScene = HsScene(p[0], p[1].ifEmpty { null }, p[2].ifEmpty { null } to p[3].split(',').map { it.toInt() }.toIntArray())
            }
            beacon.hsBoss = elem.getAttributeValue("hsBoss")?.toBooleanStrictOrNull()
            elem.getChild("scene")?.let { beacon.scene = xyz.znix.xftl.environment.BeaconScene.load(it) }
            beacon.isOvertaken = elem.getAttributeValue("browserOvertaken") == "true"
            beacon.browserFleetThreatened = elem.getAttributeValue("browserFleetThreatened") == "true"
            beacon.hasFleetEvent = elem.getAttributeValue("browserFleetEvent") == "true"

            // Load environment-specific data, if we've visited this beacon.
            val envName = elem.getAttributeValue("env")
            val envType = envName?.let { EnvironmentType.valueOf(it) }
            if (envType != null) {
                beacon.actualEnvironment = envType.create(game, beacon)
                beacon.actualEnvironment!!.loadFromXML(elem)
                for (stackElem in elem.getChildren("stackedEnv")) {
                    val extraType = stackElem.getAttributeValue("env")?.let { EnvironmentType.valueOf(it) } ?: continue
                    beacon.actualEnvironment!!.stacked += extraType.create(game, beacon).also { it.loadFromXML(stackElem) }
                }
            }

            val storeElem = elem.getChild("storeData")
            if (storeElem != null) {
                beacon.internalStore = StoreData()
                beacon.internalStore!!.loadFromXML(game, storeElem)
            }

            // Deserialise the enemy ship, if present
            val shipElem = elem.getChild("enemyShip")
            beacon.ship = shipElem?.let { game.deserialiseSingleShip(it, refs, null) }
            // Saves from before this flag: a ship left here is the one saved in the event.
            beacon.shipSaved = elem.getAttributeValue("browserShipSaved")?.toBoolean() ?: (beacon.ship != null)
            beacon.hazardKept = elem.getAttributeValue("browserHazardKept") == "true"

            for (powerLimit in elem.getChildren("powerLimit")) {
                val system = powerLimit.getAttributeValue("system")
                val limit = powerLimit.getAttributeValue("limit").toInt()
                beacon.powerLimitEffects[system] = limit
            }
            for (powerLoss in elem.getChildren("powerLoss")) {
                beacon.powerLossEffects[powerLoss.getAttributeValue("system")] = powerLoss.getAttributeValue("loss").toInt()
            }

            return beacon
        }
    }

    enum class State {
        UNVISITED,
        VISITED_CLEAR,
        VISITED_DANGER,

        /**
         * Overtaken by the rebel fleet.
         */
        OVERTAKEN,
    }

    enum class EnvironmentType(
        val isDangerous: Boolean,
        val create: (InGameState, Beacon) -> AbstractEnvironment
    ) {
        NORMAL(false, ::NormalEnvironment),
        ASTEROID(true, ::AsteroidEnvironment),
        SUN(true, ::SunEnvironment),
        PULSAR(true, ::PulsarEnvironment),
        NEBULA(false, { game, beacon -> NebulaEnvironment(game, beacon, false) }),
        ION_STORM(false, { game, beacon -> NebulaEnvironment(game, beacon, true) }),
        PDS(true, { game, beacon -> xyz.znix.xftl.environment.AsbEnvironment(game, beacon) });

        // TODO how should we represent PDS/ABSes, given they can be targed at the player or enemy (or both?)

        val isNebula: Boolean get() = this == NEBULA || this == ION_STORM
    }
}
