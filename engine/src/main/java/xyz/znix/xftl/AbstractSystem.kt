package xyz.znix.xftl

import org.jdom2.Element
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.crew.Skill
import xyz.znix.xftl.crew.SkillLevel
import xyz.znix.xftl.game.*
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.Direction
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.ITooltipProvider
import xyz.znix.xftl.savegame.ObjectRefs
import xyz.znix.xftl.savegame.RefLoader
import xyz.znix.xftl.savegame.SaveUtil
import xyz.znix.xftl.systems.*
import xyz.znix.xftl.weapons.Damage
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.reflect.KProperty

abstract class AbstractSystem(val blueprint: SystemBlueprint) {
    val codename: String get() = blueprint.type

    // The title and description of the system shown in the game window.
    // The Artillery system uses this to copy it's weapon's title/desc.
    open val title: GameText? get() = blueprint.title
    open val description: GameText? get() = blueprint.desc

    lateinit var configuration: SystemInstallConfiguration
    var room: Room? = null

    protected val ship: Ship get() = room!!.ship

    /**
     * The number of purchased power bars.
     */
    var energyLevels: Int = 1

    var damagedEnergyLevels: Int = 0
    val damaged: Boolean get() = damagedEnergyLevels > 0
    val broken: Boolean get() = damagedEnergyLevels >= energyLevels

    private val onInitValues = ArrayList<OnInitWrapper<*>>()

    val info: SystemInfo = blueprint.info ?: error("System $codename doesn't have system info set!")

    /** Hyperspace: a script's write of ShipSystem.maxLevel (the field itself; the blueprint's again after a reload). */
    @JvmField var hsMaxLevel: Int? = null

    /**
     * ShipSystem::maxLevel, the level upgrades stop at: the system blueprint's maxPower; under Hyperspace the ship
     * blueprint's `max` attribute when it is above zero (getTrueSystemMaxPower, CustomSystems.cpp), as the
     * original shows for the Multiverse ships.
     */
    val maxLevel: Int
        get() {
            hsMaxLevel?.let { return it }
            if (xyz.znix.xftl.hs.HS.active && this::configuration.isInitialized) {
                val max = configuration.spec.aiMaxPower
                if (max != null && max > 0) return max
            }
            return blueprint.maxPower
        }

    /**
     * The power limit applied by a <status/> effect at the current beacon,
     * or null if no limit is imposed.
     */
    var scriptedPowerLimit: Int? = null
        set(value) {
            scriptedPowerCap = value
            field = value?.coerceIn(0..energyLevels)
            powerLimitChanged()
        }

    /**
     * ShipSystem::iTempPowerCap (+0x11c) as the status effect wrote it: SetPowerCap (1.6.14 0x63d220) keeps the
     * amount unclamped, while [scriptedPowerLimit] is clamped to the level. Read by [statusBlocksBoost].
     */
    var scriptedPowerCap: Int? = null
        private set

    /**
     * ShipSystem +0x120, the `loss` status (ShipManager 0x49e3f0 -> 0x63d300): levels subtracted from the
     * system on top of its damage, kept apart from [scriptedPowerLimit] (+0x11c) so a loss and a limit
     * stack and a loss adds to damage instead of overlapping with it. Zero when no loss is applied.
     */
    var scriptedPowerLoss: Int = 0
        set(value) {
            field = value.coerceAtLeast(0)
            powerLimitChanged()
        }

    /**
     * The first power bar a status effect locks (the bars from here up are shown as event locked), or null.
     */
    val scriptedLockFrom: Int?
        get() {
            val totalLoss = scriptedPowerLoss + (hsExt?.appliedLoss ?: 0)
            val loss = if (totalLoss > 0) energyLevels - totalLoss else null
            val limit = scriptedPowerLimit
            return if (loss != null && limit != null) min(loss, limit) else loss ?: limit
        }

    /**
     * The time remaining until the ion effect wears off.
     */
    var ionTimer: Float = 0f
        set(value) {
            // The UI can't display more than nine levels since there isn't
            // an image for that long.
            field = min(value, 9 * TIME_PER_ION)
        }

    /**
     * If non-null, this is the ion-induced limit for how much
     * power this system can use.
     *
     * This is based on the power selected when the ion first hit.
     */
    var ionPowerLimit: Int? = null

    open val effectiveIonPowerLimit: Int? get() = ionPowerLimit

    /**
     * True while the system would hold the native permanent lock (lock count
     * -1, ShipSystem+0x128): an active cloak, mind control, hacking pulse or
     * backup battery. LockSystem(-1) at activation, see [permanentLockOverridden].
     */
    open val holdsPermanentLock: Boolean get() = false

    /**
     * ShipSystem::IonDamage (0x63d830) writes its lock over a lock count of -1
     * (and over any lock while a hacking pulse is on the system) instead of
     * adding to it, so an ion hit on an active cloak, mind control, hacking
     * pulse or battery ends the permanent lock for good: the activity carries
     * on, but the power is only locked for the ion's own units. Set by
     * [dealDamage]; cleared once the activity ends.
     */
    var permanentLockOverridden: Boolean = false
        internal set

    /**
     * Hyperspace Lua: ShipSystem::AddLock(-1) / LockSystem(-1) / iLockCount = -1 lock the system until a script (or
     * an ion hit, as IonDamage overwrites the count) unlocks it. Off in vanilla play.
     */
    @JvmField
    var hsLuaPermanentLock: Boolean = false

    /** The native lock count is -1: [holdsPermanentLock] and not overwritten by an ion hit. */
    val hasPermanentLock: Boolean get() = (holdsPermanentLock && !permanentLockOverridden) || hsLuaPermanentLock

    // Note that system cooldowns set the ion timer without adding
    // any ion damage, to lock in the power. Hence we need to check
    // the timer instead of the damage.
    val isIonised: Boolean get() = ionTimer > 0

    /**
     * If non-null, this is the hacking system that's attacking this system.
     */
    var hackedBy: Hacking? = null

    /**
     * True if this system is being hacked by a hacking system currently
     * running its hacking pulse.
     */
    val isHackActive: Boolean get() = hackedBy?.active == true || hsHackLevel >= 2

    /**
     * Hyperspace: ShipSystem::iHackEffect set from Lua with SetHackingLevel (0 none, 1 drone attached, 2 pulse)
     * without a hacking system; a level of 2 runs the hack pulse's effects. Never set by the vanilla engine.
     */
    @JvmField
    var hsHackLevel: Int = 0

    /**
     * The hack level the system hands its weapons and drones each loop: bUnderAttack ? iHackEffect : 0
     * (WeaponSystem::OnLoop 1.6.14 0x637277 through ProjectileFactory::SetHacked 0x40cc80, ArtillerySystem::OnLoop
     * 0x634f20, DroneSystem::OnLoop 0x639a50 through Drone::SetHacked). Above 1 a weapon drains instead of charging
     * (ProjectileFactory::Update 0x40dcf7) and a drone is stunned (Drone::GetStunned 0x76a4c0). A script's
     * SetHackingLevel without a hacking drone or bUnderAttack leaves it 0.
     */
    val armamentHackLevel: Int
        get() = if (xyz.znix.xftl.hs.lua.LuaAdaptersWP5Systems.underAttack(this))
            xyz.znix.xftl.hs.lua.LuaAdaptersWP5Systems.hackEffect(this) else 0

    /**
     * ShipManager::IsSystemHacked2 (0x49fc80): the system's iHackEffect while bUnderAttack is set, else 0. The hacking
     * system's loop (0x62dc80) sets both on its landed drone's system while it has power: 1, or 2 during the pulse
     * (unpowered, ShipSystem::StopHacking clears both). ShipManager::OnLoop hands it to the system's room each loop
     * (iHackLevel, and fHacked above 1: RoomHackSparks).
     */
    val underAttackHackLevel: Int
        get() {
            if (hackedBy?.isPoweredUp == true) return if (isHackActive) 2 else 1
            // Hyperspace: a script's SetHackingLevel with the system's bUnderAttack set.
            return if (hsHackLevel > 0 && xyz.znix.xftl.hs.lua.LuaAdaptersWP5Systems.underAttack(this)) hsHackLevel else 0
        }

    /** Hyperspace: interiorImage, On, Manned, MannedFancy written by a script (null until the first write). */
    @JvmField var hsLuaInterior: Array<xyz.znix.xftl.hs.lua.LuaPrimitive?>? = null

    /** Hyperspace: ShipSystem_Extend (System_Extend.h), null until used. */
    @JvmField
    var hsExt: xyz.znix.xftl.hs.systems.HsSysExt? = null

    /**
     * Hyperspace Lua: the native ShipSystem/Repairable fields the engine does not keep itself (HsSystemState), made
     * at construction while scripts run (CONSTRUCT_SHIP_SYSTEM) or on first use.
     */
    @JvmField
    var hsState: xyz.znix.xftl.hs.systems.HsSystemState? = null

    /**
     * The number of intact energy bars in the system. Ion damage is subtracted from this.
     */
    open val undamagedEnergy: Int
        get() {
            var available = energyLevels

            // Subtract of normal damage *before* applying the power limit,
            // since the unavailable levels act as buffer points.
            available -= damagedEnergyLevels

            // ShipSystem::SetPowerLoss (0x63d300): the loss is taken off with the damage.
            available -= scriptedPowerLoss
            // Hyperspace: ShipSystem_Extend::additionalPowerLoss joins iTempPowerLoss (CustomCrew.cpp CheckMaxPower).
            hsExt?.let { available -= it.appliedLoss }

            scriptedPowerLimit?.let { limit ->
                available = min(limit, available)
            }

            // If ion damage is applied, we can't increase the amount
            // of power beyond the limit it set.
            effectiveIonPowerLimit?.let { available = min(available, it) }

            return max(available, 0)
        }

    /**
     * ShipSystem::GetMaxPower (1.6.14 0x63c0c0): the level less the damage and the power loss, under the power cap. Unlike
     * [undamagedEnergy] an ion lock does not lower it.
     */
    val nativeMaxPower: Int
        get() {
            var available = energyLevels - damagedEnergyLevels - scriptedPowerLoss
            hsExt?.let { available -= it.appliedLoss }
            scriptedPowerLimit?.let { available = min(it, available) }
            return max(available, 0)
        }

    var repairProgress: Float = 0f
        private set(value) {
            field = if (damaged) value else 0f
        }

    var damageProgress: Float = 0f
        private set(value) {
            field = if (broken) 0f else value
        }

    /**
     * Get the crewmember that's currently manning this system.
     */
    val manningCrew: LivingCrew?
        get() {
            return room!!.crew.firstOrNull { it.currentAction == AbstractCrew.Action.MANNING } as? LivingCrew
        }

    /**
     * An automated ship mans its own systems: ShipManager::UpdateCrewMembers (1.6.14 0x4aa670) writes the ship's automated
     * flag (+0x4d9) into every system's bManned (+0x45) and active-manning level (+0x48) before its crew loop, and
     * IsMannedBoost (0x63bbc0) counts that level for a system with the mannable flag (+0x4c) and full health. The
     * player's ship too (Multiverse's Auto-Cruiser mans piloting and engines with no crew aboard).
     */
    val mannedByAutomation: Boolean get() = (ship.isAutoScout || ship.isAutomated) && !damaged && info.canBeManned

    /**
     * True if there should be a white locking box around the system's power,
     * which is shown in hacking/cloaking/mind control when those systems
     * are active.
     */
    open val hasWhiteLockingBox: Boolean get() = false

    open fun update(dt: Float) {
        // Hyperspace Lua: ShipSystem::OnLoop restarts the per-frame fields scripts may have written (HsSystemState).
        hsState?.onLoop()

        if (!damaged) {
            repairProgress = 0f
        } else if (ship.isAutoScout || ship.isAutomated) {
            // ShipManager::OnLoop: automated ships (ShipManager+0x4d9, auto
            // scouts and the crewless flagship) call PartialRepair(1, true) on
            // every damaged system: a third of the 8%/s crew speed, whatever
            // is burning or breached in the room.
            // Hyperspace: PartialRepair(autoRepair) runs at the room's temporal dilation (TemporalSystem.cpp).
            repair(0.08f / 3 * dt * (if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.systems.HsTemporal.factor(room) else 1f))
        } else if (room?.crew?.none { it.mode == AbstractCrew.SlotType.CREW } == true) {
            // No-one is in the room
            repairProgress = 0f
        }

        // Damage is shared between fires and boarders, we can undo it
        // if there's neither of them here.
        val hasIntruders = room?.crew?.any { it.mode == AbstractCrew.SlotType.INTRUDER } == true
        val hasFire = room?.fires?.any { it != null } == true
        // Hyperspace erosion (ErosionEffect.cpp) also builds up the damage progress.
        val hsEroding = xyz.znix.xftl.hs.HS.active && xyz.znix.xftl.hs.systems.HsErosionRoom.active(room)
        if (broken || !(hasIntruders || hasFire || hsEroding))
            damageProgress = 0f

        if (!holdsPermanentLock)
            permanentLockOverridden = false

        // Check both the damage and timer to avoid somehow getting stuck where
        // one of them is zero and the other isn't.
        if (ionPowerLimit != null || ionTimer > 0f) {
            if (ship.sys.debugFlags.noIon.set)
                ionTimer = 0f

            ionTimer -= dt
            if (ionTimer <= 0) {
                ionPowerLimit = null
                ionTimer = 0f
                powerLimitChanged()
            }
        }

        // Check if the hacking probe is still in place.
        // This is checked here rather than the hacking system
        // un-setting hackedBy to make the game more robust
        // if one of the ships jumps away or something similar.
        hackedBy?.let {
            if (!it.checkStillAttacking(this))
                hackedBy = null
        }

        val pulse = isHackActive
        if (pulse != browserHackPulseSeen) {
            browserHackPulseSeen = pulse
            hackPulseChanged(pulse)
        }

        // Hacking Stun (HACKING_STUN, ShipManager::OnLoop 0x4abd40): every
        // crewmember in a room under the hacker's pulse stays stunned for at
        // least 0.2 s more.
        if (pulse && hackedBy?.ship?.hasAugment(AugmentBlueprint.HACKING_STUN) == true) {
            for (crew in room?.crew?.toList() ?: emptyList())
                crew.stun(0.2f)
        }
    }

    open fun drawBackground(g: Graphics) {
    }

    open fun drawForeground(g: Graphics) {
    }

    open fun initialise(ship: Ship) {
        for (item in onInitValues) {
            item.doInit(ship.sys)
        }
        // Hyperspace: ShipSystem::constructor (System_Extend.cpp) fires CONSTRUCT_SHIP_SYSTEM.
        if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.systems.HsSystemState.constructed(this)
        else xyz.znix.xftl.hs.systems.HsSystemState.vanillaInstalled(this)
    }

    /** Hyperspace Lua (ShipSystem::fRepairOverTime / PartialRepair): the repair progress, 0..1 (cleared if undamaged). */
    fun hsSetRepairProgress(value: Float) { repairProgress = value }

    /** Hyperspace Lua (ShipSystem::fDamageOverTime / DamageOverTime): the damage progress, 0..1 (cleared if broken). */
    fun hsSetDamageProgress(value: Float) { damageProgress = value }

    /** What the system draws on its room's floor while the room is in sight, under breaches and walls (Room.renderSystemPart). */
    open fun drawRoomFloor(g: Graphics) {}

    /**
     * ShipSystem::iHackEffect (+0x1a8) as the icon reads it: a landed hacking drone's 1, or 2 in its pulse, while its
     * hacking system has power (HackingSystem::OnLoop 1.6.14 0x62dc80; ShipSystem::StopHacking 0x63a2c0 clears it
     * otherwise), else a Hyperspace script's SetHackingLevel.
     */
    internal val iconHackEffect: Int
        get() = if (hackedBy?.isPoweredUp == true) (if (isHackActive) 2 else 1) else hsHackLevel

    /** ShipSystem::bUnderAttack (+0x1ac): set with the drone's level while its hacking system has power, else a script's. */
    internal val iconUnderAttack: Boolean
        get() = hackedBy?.isPoweredUp == true || hsState?.underAttack == true

    /**
     * The system's selectedState (Selectable +4, ShipSystem::GetSelected 1.6.14 0x77a710), which its system box keeps: the
     * room icon's yellow outline (ShipSystem::OnRender 0x63a310), the box icon's glow (RenderSystemSymbol 0x63e030) and
     * the power bars' (0x63c310). SystemBox::MouseMove (0x4e2d20) sets it every frame while the system is not locked
     * ([boxLocked]): the box's icon square under the mouse, or a power hotkey in the last 0.15 s, for a box the player can
     * click (Clickable 0x7569a0: bNeedsPower) or any box of the enemy's. Nothing else sets it on the mouse layout:
     * hovering the room selects the Room, not the system (Ship::HighlightRoom 0x48ed20).
     */
    var boxSelected = false
        private set

    /** SystemBox::keyPressed (+0x1bc): 0.15 s from a power hotkey (SystemBox::KeyDown 0x4dc9e0, SystemControl's 0x4dd1e0). */
    private var boxKeyPressed = 0f

    /** ShipSystem::GetLocked (0x63bc00): an ion or cooldown lock, a permanent lock, or iHackEffect >= 2. */
    internal val boxLocked: Boolean
        get() = isIonised || hasPermanentLock || iconHackEffect >= 2

    /** ShipSystem::Clickable (0x7569a0) is GetNeedsPower: bNeedsPower, false for piloting, sensors, doors and the battery. */
    internal val boxClickable: Boolean
        get() = hsState?.bNeedsPower ?: (this is MainSystem)

    /**
     * SystemBox::MouseMove (0x4e2d20) after its hover test, once a frame: nothing while the system is locked (the hotkey's
     * time stands too); else the hotkey's time runs down by the frame's [dt] (CFPS::GetSpeedFactor, paused too) and the
     * system is selected by [hover] or the time left, for a box the player can click or an enemy's ([playerBox] false).
     */
    internal fun boxMouseMove(hover: Boolean, playerBox: Boolean, dt: Float) {
        if (boxLocked) return
        if (boxKeyPressed > 0f) boxKeyPressed -= dt
        boxSelected = (boxClickable || !playerBox) && (hover || boxKeyPressed > 0f)
    }

    /** A power hotkey reached the system's box (SystemBox::KeyDown, SystemControl::OnKeyDown's power_<n>): 0.15 s. */
    internal fun boxHotkey() {
        boxKeyPressed = 0.15f
    }

    /** The system icon, after the ship's walls (ShipSystem::OnRender 1.6.14 0x63a310; Room.renderSystemIcon). */
    open fun drawRoom(g: Graphics) {
        // Draw the system icon
        val room = room!!
        val img = room.ship.sys.getImg(blueprint.roomIconPath)

        // ShipSystem::OnRender first advances the system's flash tracker (+0x184: 0.75 s, looping, started by the
        // constructor 0x642370) every rendered frame, paused too.
        roomIconBlink = flashStep(roomIconBlink, room.ship.sys.renderingDeltaTime)
        val alpha = flashAlpha(roomIconBlink)

        // The icon: blue while the tracker's alpha is above 0.5 for an ion lock, a permanent lock or iHackEffect >= 2
        // (bUnderAttack or not), else by health.
        val colour = when {
            (isIonised || hasPermanentLock || iconHackEffect >= 2) && alpha > 0.5f -> Constants.SYSTEM_IONISED
            damagedEnergyLevels == energyLevels -> Constants.SYSTEM_BROKEN
            damagedEnergyLevels > 0 -> Constants.SYSTEM_DAMAGED
            else -> Constants.SYSTEM_NORMAL
        }

        val iconX = (room.offsetX + (room.pixelWidth / 2f - img.width / 2f).toInt()).f
        val iconY = (room.offsetY + (room.pixelHeight / 2f - img.height / 2f).toInt()).f
        img.draw(iconX, iconY, colour)

        // The outline (s_<name>_overlay2.png): purple and steady while iHackEffect >= 1; bUnderAttack without a level
        // draws it while the alpha is below 0.5. Otherwise it is yellow while the system is selected ([boxSelected]).
        val outline = when {
            iconHackEffect >= 1 || (iconUnderAttack && alpha < 0.5f) -> Constants.SYSTEM_HACKED
            boxSelected -> Constants.SYSTEM_SELECTED
            else -> null
        }
        if (outline != null) {
            room.ship.sys.getImgIfExists(blueprint.roomIconPath.removeSuffix(".png") + "2.png")?.draw(iconX, iconY, outline)
        }
    }

    private var roomIconBlink = 0f

    /**
     * The system box icon's blue half of the same blink: ShipSystem::RenderSystemSymbol (1.6.14 0x63e030) reads the
     * system's flashTracker (0.75 s loop, advanced by the room render) and draws s_<name>_blue1.png while its alpha is
     * above 0.5, for a permanent lock or iHackEffect >= 2 (and an ion lock where no lock ring replaces the icon).
     */
    protected val boxIconBlue: Boolean
        get() {
            if (!(isIonised || hasPermanentLock || iconHackEffect >= 2)) return false
            return flashAlpha(roomIconBlink) > 0.5f
        }

    open fun dealDamage(damage: Int, ionDamage: Int) {
        // Add the specified amount of damage, but avoid having more damage than we have power (which
        // would come to a negative amount of available power)
        if (damage != 0) addDamage(damage, false)

        // Apply ion damage. If we're not already ion-locked, use
        // the current power (don't mind the ugly hack to get it).
        // Otherwise, reduce relative to the current ion limit which
        // is included in undamagedEnergy.
        // The reason we don't always use powerSelected is because
        // of things like weapons and shields, where ions would otherwise
        // always take down multiple power worth of stuff.
        var basePower = undamagedEnergy
        if (ionPowerLimit == null && this is MainSystem) {
            basePower = min(basePower, this.powerSelected)
        }
        ionPowerLimit = basePower - ionDamage

        // ShipSystem::IonDamage (0x63d830) locks the system like AddLock, but
        // overwrites a permanent lock rather than adding to it.
        if (ionDamage > 0 && holdsPermanentLock)
            permanentLockOverridden = true
        if (ionDamage > 0) hsLuaPermanentLock = false
        addLockUnits(ionDamage)

        powerCapChanged()
        xyz.znix.xftl.game.GameHaptics.systemDamage(ship, broken, damage, ionDamage)
    }

    /** Native ShipSystem::AddDamage (1.6.9 0x614e50): clamp health, then constrain power to the remaining bars. */
    fun addDamage(amount: Int, updatePower: Boolean = true) {
        val applied = if (xyz.znix.xftl.hs.HS.active)
            xyz.znix.xftl.hs.weapons.HsWeaponHooks.systemAddDamage(this, amount) ?: return else amount
        damagedEnergyLevels = (damagedEnergyLevels + applied).coerceIn(0, energyLevels)
        if (updatePower) powerCapChanged()
    }

    /**
     * ShipSystem::AddLock (0x63bd80) and IonDamage (0x63d830): a system that
     * isn't locked (or is under a hacking pulse) is locked for [units]
     * five-second units; a locked one gains units, at most five in all,
     * without restarting the unit already running. The ion bar shows it.
     */
    fun addLockUnits(units: Int) {
        if (units <= 0)
            return
        if (ionTimer <= 0f || isHackActive) {
            ionTimer = TIME_PER_ION * units
            return
        }
        val current = ceil(ionTimer / TIME_PER_ION).toInt()
        ionTimer += TIME_PER_ION * (min(current + units, 5) - current).coerceAtLeast(0)
    }

    /**
     * ShipSystem::LockSystem: replaces any lock with [units] five-second
     * units. Zero unlocks the system, lifting its ion limit too.
     */
    fun lockUnits(units: Int) {
        ionTimer = TIME_PER_ION * units.coerceAtLeast(0)
    }

    private var browserHackPulseSeen = false

    /**
     * ShipSystem::SetHackingLevel: an enemy hacking pulse on this system
     * started ([active]) or ended.
     */
    internal open fun hackPulseChanged(active: Boolean) {
    }

    open fun onJump() {
    }

    /**
     * Something - anything - happened to the system's power level.
     * Systems should generally override this rather than dealDamage,
     * to include stuff like ionisation or a Zoltan leaving the room.
     */
    open fun powerStateChanged() {
    }

    /**
     * Called when this system's maximum power limit changed, such
     * as from taking damage.
     */
    open fun powerLimitChanged() {
        powerStateChanged()
    }

    /**
     * [powerLimitChanged] for a change the original follows with CheckMaxPower alone, not ShipSystem::CheckForRepower1
     * (0x63ac40): AddDamage (1.6.14 0x63ab30), an ion hit (IonDamage locks the system first, and CheckForRepower1 returns
     * for a locked one), a loaded game.
     */
    open fun powerCapChanged() = powerLimitChanged()

    /**
     * ShipSystem::CheckMaxPower (1.6.14 0x63b430; the weapons' 0x637540, the drones' 0x639fd0): the power above
     * GetMaxPower goes, and nothing climbs back (in Hyperspace engines on 2 bars under the player's 4
     * with 4 reactor bars free stay on 2).
     */
    open fun checkMaxPower() = powerStateChanged()

    /**
     * Hyperspace erosion's system part (ShipManager::UpdateEnvironment, ErosionEffect.cpp), [amount] in the engine's
     * 0..1 progress units: it first counters repair progress, then (if the system is not fully broken) adds to the
     * damage progress and runs PartialDamage(0)'s check. Returns the amount left for the room's breaches.
     */
    fun hsErode(amount: Float): Float {
        var left = amount
        if (repairProgress >= left) {
            repairProgress -= left
            left = 0f
        } else {
            if (repairProgress > 0f) {
                left -= repairProgress
                repairProgress = 0f
            }
            if (!broken) {
                attack(left)
                left = 0f
            }
        }
        return left
    }

    /**
     * Contributes some progress towards repairing this system.
     *
     * Returns true if the system was repaired by a level, and
     * some repair experience should be awarded.
     */
    fun repair(progress: Float): Boolean {
        var modifiedProgress = progress

        // If a system is hacked, repairs run at half-speed
        if (hackedBy?.isPoweredUp == true) {
            modifiedProgress /= 2f
        }
        // Hyperspace ShipSystem::PartialRepair (ErosionEffect.cpp): an eroding room repairs at systemRepairMultiplier.
        if (xyz.znix.xftl.hs.HS.active) modifiedProgress *= xyz.znix.xftl.hs.systems.HsErosionRoom.repairMultiplier(room)

        repairProgress += modifiedProgress

        if (repairProgress < 1f)
            return false

        repairProgress = 0f

        damagedEnergyLevels--
        powerLimitChanged()
        xyz.znix.xftl.game.GameHaptics.systemRepaired(ship)

        return true
    }

    /**
     * Attack this room with sabotage or fire damage.
     *
     * Returns true if this bit of damage broke the system, and experience should be awarded.
     */
    fun attack(damage: Float): Boolean {
        if (broken) {
            damageProgress = 0f
            return false
        }

        damageProgress += damage

        if (damageProgress < 1f)
            return false

        damageProgress = 0f

        // This bar of the system is broken.
        // Don't use ship.damage, as that'd spawn a damage popup number which
        // we don't want unless the system is fully broken.
        if (!ship.sys.debugFlags.noDmg.set) {
            dealDamage(1, 0)
        }

        if (!broken) {
            return true
        }

        // When the system breaks it explodes (ShipManager::OnLoop 0x4abd40):
        // a point of hull damage straight off the hull, with no armour roll,
        // the explosion1 animation and the sysExplosion sound.
        if (!ship.sys.debugFlags.noDmg.set) {
            ship.health -= 1
            room!!.showDamageText(1, Colour.white)
        }

        // Play the explosion animation
        val animation = ship.sys.animations["explosion1"]
        ship.playCentredAnimation(animation, room!!.pixelCentre)
        ship.sys.sounds.getSampleOrWarn("sysExplosion")?.play()

        return true
    }

    open val iconColourName: String
        get() = when {
            damagedEnergyLevels == energyLevels -> "red"
            damagedEnergyLevels > 0 -> "orange"
            this is MainSystem && powerSupplied == 0 -> "grey"
            else -> "green"
        }

    /** The top bar's y as [drawIconAndPower] last drew it (PlayerShipUI's tooltip column over the bars). */
    var drawnPowerBarsTop: Int = Int.MAX_VALUE
        private set

    /**
     * The top of the box's tooltip column as [drawIconAndPower] last drew it: ShipSystem::RenderPowerBoxes (1.6.14
     * 0x63c310; Hyperspace's CustomSystems.cpp rewrite the same) returns the top bar - 20, raised by each icon it stacks
     * over the bars (the crew slot 16, or 24 for a green or yellow one, a subsystem's crew bar 8; the lock box 3 and its
     * padlock 21; the hacking laptop 22; sabotage 24; fire 22), and SystemBox::OnRender (0x4d8eb0) puts the hit box's top
     * 16 below that, so the first row is the top bar - 3 without icons (frames of the original: 19 px higher over a crew slot).
     */
    var drawnTooltipTop: Int = Int.MAX_VALUE
        private set

    /** What the crew-slot icon [drawManningIcon] just drew adds to the tooltip column (see [drawnTooltipTop]). */
    protected var manningIconLift = 0

    /**
     * Draw the system icon and it's power bars.
     *
     * [isPlayer] is true if the system is being rendered as part of the
     * player's ship. This should be used to hide stuff like the clonebay
     * queue on an enemy ship.
     *
     * [drawPower] is false for enemy ships without top-level sensors,
     * otherwise it's true.
     *
     * [hoverGlow] is set when the player is hovering over one of their
     * main systems, and the system icon should be highlighted with a glow.
     *
     * [x] and [y] specify the top-left corner of the box that contains
     * the system icon, NOT including the 19-pixel glow around the icon.
     */
    open fun drawIconAndPower(
        game: InGameState,
        g: Graphics,
        isPlayer: Boolean,
        drawPower: Boolean,
        hoverGlow: Boolean,
        x: Int, y: Int
    ) {
        // Account for the 19px of padding
        val iconX = x - 19
        val iconY = y - 19

        // Hovered, the original draws the icon's "2" variant (its strokes filled) three
        // times, so the small amount of glow around the image becomes a lot stronger.
        // RenderSystemSymbol has only one blue picture (blue1), drawn three times as well.
        fun drawIcon() {
            val blue = boxIconBlue
            val colour = if (blue) "blue" else iconColourName
            if (hoverGlow) {
                val icon = game.getImg("img/icons/s_${codename}_${colour}${if (blue) 1 else 2}.png")
                icon.draw(iconX, iconY)
                icon.draw(iconX, iconY)
                icon.draw(iconX, iconY)
            } else {
                game.getImg("img/icons/s_${codename}_${colour}1.png").draw(iconX, iconY)
            }
        }

        if (!drawPower) {
            drawIcon()
            return
        }

        // SystemBox::OnRender (1.6.14 0x4d8eb0) draws the power boxes with their marks first (RenderPowerBoxes
        // 0x63c310), then the icon, or the ion lock ring in its place: the icon's glow lies over the bottom bar.
        fun drawIconOrLock() {
            if (!isIonised) {
                drawIcon()
                return
            }
            // Levels are rounded up, so <5s shows 1, <10s shows 2, etc.
            val levels = min(9, ceil(ionTimer / TIME_PER_ION).toInt())

            // Use the appropriate image to match whether this is a subsystem or not
            val imgType = if (this is MainSystem) "ring" else "octa"

            game.getImg("img/icons/locking/s_${imgType}_${levels}_base.png").draw(iconX, iconY)

            // Draw the ring around the outside.
            drawLockRing(g, game.getImg("img/icons/locking/s_${imgType}_timer.png"), iconX.f, iconY.f, ionTimer)
        }

        val barX = x + 5

        // Draw the power bars, so that systems can override this relatively easily.
        val bottomBarBaseY = y - 11 + 6
        val topBarY = drawPowerBars(g, barX, bottomBarBaseY, hoverGlow)
        drawnPowerBarsTop = topBarY
        var tooltipLift = 0

        // If a status icon (ion or hacking) is drawn, this is the Y of it's base.
        var statusIconY = topBarY - 3

        fun drawIonOrHackBar() {
            val barsHeight = bottomBarBaseY - topBarY

            // Two-pixel-wide rectangle around the energy bars
            g.drawRect(barX - 3f, topBarY - 3f, 3f + 16f + 2f, 3f + barsHeight + 2f)
            g.drawRect(barX - 2f, topBarY - 2f, 2f + 16f + 1f, 2f + barsHeight + 1f)

            statusIconY -= 3
        }

        var showManning = false

        if (isHackActive) {
            // When this system is actively being hacked, draw a purple
            // outline around it.
            g.colour = Constants.SYSTEM_HACKED
            drawIonOrHackBar()
            tooltipLift += 3
        } else if (hasWhiteLockingBox) {
            tooltipLift += 3 + 21
            g.colour = Colour.white
            drawIonOrHackBar()

            // Draw the padlock icon at the top
            val lockImg = game.getImg("img/icons/locking/s_lock_white.png")
            lockImg.draw(barX + 2f - 6f, statusIconY - 21f)

            // If we've got ion damage and a hacking probe connected,
            // the latter is shifted upwards.
            statusIconY -= 21
        } else if (isIonised) {
            tooltipLift += 3 + 21
            // If the system is ionised, draw the 'locked' bar around it
            g.colour = Constants.SYSTEM_IONISED
            drawIonOrHackBar()

            // Draw the padlock icon at the top
            val lockImg = game.getImg("img/icons/locking/s_lock.png")
            lockImg.draw(barX + 2f - 6f, statusIconY - 21f)

            // If we've got ion damage and a hacking probe connected,
            // the latter is shifted upwards.
            statusIconY -= 21
        } else {
            // ShipSystem's power-bar render only shows the crew slot while the
            // system works: undamaged and powered (0x0063b8a0).
            showManning = !damaged && manningIconPowered
        }

        // If this room has a hacking probe attached and turned on - whether
        // or not it's in a hacking pulse - then draw the hacking laptop icon.
        if (hackedBy?.isPoweredUp == true) {
            // Draw the hacking icon at the top
            val lockImg = game.getImg("img/icons/s_hacked.png")
            lockImg.draw(barX + 1f - 9f, statusIconY - 24f)
            // RenderPowerBoxes moves up by 22 after the laptop, so sabotage and fire go above it.
            statusIconY -= 22
            showManning = false
            tooltipLift += 22
        }

        // If the system is being burnt or sabotaged, draw the fist above it
        val hasIntruders = room!!.crew.any { it.mode == AbstractCrew.SlotType.INTRUDER }
        val hasFires = room!!.fires.any { it != null }

        // ShipSystem::BlockedBoosted (1.6.14 0x63b8a0), which the power-bar render (0x63c310) asks before it draws the
        // crew-slot icon, is true while bOccupied (+0x141) is set, and ShipManager::OnLoop (0x4abd40) sets that for a
        // system whose room holds intruders: no icon at all while boarders stand in the room, sabotaging or not.
        if (hasIntruders)
            showManning = false

        if (damageProgress != 0f && hasIntruders) {
            val sabotageIcon = game.getImg("img/icons/s_sabatoge.png") // (sic)
            sabotageIcon.draw(barX - 9, statusIconY - 26)
            statusIconY -= 24
            showManning = false
            tooltipLift += 24
        }

        if (hasFires) {
            val fireIcon = game.getImg("img/icons/s_fire2.png")
            fireIcon.draw(barX - 9, statusIconY - 24)
            showManning = false
            tooltipLift += 22
        }

        // Only draw the manning icon if there isn't another status icon
        if (showManning) {
            manningIconLift = 0
            drawManningIcon(g, barX, statusIconY)
            tooltipLift += manningIconLift
        }
        drawnTooltipTop = topBarY - tooltipLift

        drawIconOrLock()
    }

    open fun createTooltip(): ITooltipProvider {
        return SystemButtonTooltip(ship.sys, this)
    }

    protected open fun drawManningIcon(g: Graphics, x: Int, y: Int) {
    }

    /** Whether the system has power for its crew-slot icon; subsystems always do. */
    protected open val manningIconPowered: Boolean get() = true

    /** Diagnostics: whether the box would draw the crew-slot icon (see [manningIconPowered]). */
    internal val boxCrewSlotShown: Boolean get() = manningIconPowered

    /** Diagnostics: whether the desktop box draws its crew-slot icon now (the choice the box render makes above). */
    internal val boxCrewSlotIconDrawn: Boolean
        get() = !isHackActive && !hasWhiteLockingBox && !isIonised && !damaged && manningIconPowered &&
            hackedBy?.isPoweredUp != true && room!!.crew.none { it.mode == AbstractCrew.SlotType.INTRUDER } &&
            room!!.fires.none { it != null }

    /** Hyperspace custom systems: the person icon of [drawManningSkillIcon]. */
    internal fun hsDrawManningSkillIcon(x: Int, y: Int, level: SkillLevel?) = drawManningSkillIcon(x, y, level)

    protected fun drawManningSkillIcon(x: Int, y: Int, level: SkillLevel?) {
        val iconPath = when (level) {
            SkillLevel.BASE -> "img/systemUI/manning_white.png"
            SkillLevel.PARTIAL -> "img/systemUI/manning_green.png"
            SkillLevel.MAX -> "img/systemUI/manning_yellow.png"
            null -> "img/systemUI/manning_outline.png"
        }

        val img = ship.sys.getImg(iconPath)
        img.draw(x + 1, y + 3 - img.height)
        // RenderPowerBoxes: the outline and the white crew slot (iActiveManned 0 or 1) lift by 16, green and yellow by 24
        manningIconLift = if (level == SkillLevel.PARTIAL || level == SkillLevel.MAX) 24 else 16
    }

    /**
     * Can this system be manned by the given crewmember. This checks whether
     * the system is mannable at all, not just whether the given crewmember
     * can man it.
     *
     * If true, then [configuration].computerPoint must be non-null.
     */
    open fun isMannableBy(crew: AbstractCrew): Boolean {
        // Note we have to check canBeManned, in case the ship has a manually
        // configured computer location for an un-mannable system.
        // (canBeManned enables automatic computer placement)
        return configuration.computerPoint != null
                && hackedBy?.isPoweredUp != true
                // ShipSystem::BlockedBoosted (1.6.9 0x6155f0), which CrewMember::SetCurrentSystem asks before manning:
                // blocked while iHackEffect > 1, or > 0 with bUnderAttack; a script's SetHackingLevel counts too.
                && !isHackActive
                && !(hsHackLevel >= 1 && xyz.znix.xftl.hs.lua.LuaAdaptersWP5Systems.underAttack(this))
                && undamagedEnergy > 0
                && info.canBeManned
                // Hyperspace: a Lua-defined system is manned while its bBoostable is (a script may clear it)
                && (info !is xyz.znix.xftl.hs.systems.HsCustomSystemInfo || xyz.znix.xftl.hs.systems.HsSystemState.of(this).bBoostable)
                && !isIonised
                && !statusBlocksBoost(true)
    }

    /** iTempPowerLoss: the event's power loss plus Hyperspace's additionalPowerLoss in effect (CheckMaxPower hook). */
    val totalPowerLoss: Int get() = scriptedPowerLoss + (hsExt?.appliedLoss ?: 0)

    /**
     * bBoostable && bLevelBoostable: the sensors and the doors, whose manning adds a bar (Hyperspace: as a script
     * set the flags).
     */
    val levelBoostable: Boolean
        get() = hsState?.let { it.bBoostable && it.bLevelBoostable }
            ?: (this is xyz.znix.xftl.systems.Sensors || this is xyz.znix.xftl.systems.Doors)

    /**
     * The status part of ShipSystem::BlockedBoosted(countLimit) (1.6.14 0x63b8a0, 1.6.9 0x6155f0): any power loss
     * (iTempPowerLoss) blocks the manning boost; with [countLimit] so does a power cap (iTempPowerCap) below the
     * level, or below the level plus one for a [levelBoostable] system (a cap equal to the sensors' level blocks).
     * CrewMember::SetCurrentSystem (1.6.14 0x47b190, 1.6.9 0x46e210) asks with countLimit before it sets
     * bActiveManning and iActiveManned, so a crew member at a capped console stands idle there: no typing
     * (CrewAnimation bTyping is bActiveManning), no bonus (IsMannedBoost 0x63bbc0) and no skill gain
     * (CrewMember::CheckSkills); only bManned is set.
     */
    fun statusBlocksBoost(countLimit: Boolean): Boolean {
        if (totalPowerLoss >= 1) return true
        if (!countLimit) return false
        val cap = scriptedPowerCap ?: return false
        return cap < energyLevels + (if (levelBoostable) 1 else 0)
    }

    /**
     * The marks over a system's bars on the touch HUD, stacked bottom up as ShipSystem::RenderPowerBoxes (1.6.14
     * 0x63c310) stacks them over the touch box's bars (30 x 12, 4 apart), the same marks and rules as the mouse
     * layout's [drawIconAndPower]. [x] is the box's left edge (the bars start 17 to its right), [top] the top bar's
     * top, [bottom] the bottom bar's bottom and [lift] the box's height modifier (the clone bay's queue).
     * - The crew slot, only while nothing else is shown (BlockedBoosted hides it for a lock, a hack, boarders, fire).
     * - The lock box: a two-pixel outline four pixels around the bars, in the lock's colour; 4 up; the padlock at
     *   (20, -24), except under a hacking pulse; 21 up.
     * - The hacking laptop at (16, -27) while a probe hacks the system; 22 up.
     * - Sabotage at (15, -29); 24 up. Fire at (15, -27); 22 up.
     * Returns the marks drawn with their top-left corners, bottom up.
     */
    internal fun touchDrawStatus(g: Graphics, game: InGameState, x: Int, top: Int, bottom: Int, lift: Int): List<Pair<String, IPoint>> {
        val hasIntruders = room!!.crew.any { it.mode == AbstractCrew.SlotType.INTRUDER }
        val hasFires = room!!.fires.any { it != null }
        val lockColour = when {
            isHackActive -> Constants.SYSTEM_HACKED
            hasWhiteLockingBox -> Colour.white
            isIonised -> Constants.SYSTEM_IONISED
            else -> null
        }
        val hackMark = hackedBy?.isPoweredUp == true
        val sabotage = damageProgress != 0f && hasIntruders
        val drawn = ArrayList<Pair<String, IPoint>>()
        if (lockColour == null && !hackMark && !hasIntruders && !hasFires) {
            if (damagedEnergyLevels == 0 && manningIconPowered) {
                touchDrawManning(g, x + 24, top - 3)
                drawn += "manning" to ConstPoint(x, top)
            }
            return drawn
        }
        var y = top - lift
        if (lockColour != null) {
            g.colour = lockColour
            val left = x + 17
            g.drawRect(left - 4f, top - 4f, 30f + 8f - 1f, bottom - top + 8f - 1f)
            g.drawRect(left - 3f, top - 3f, 30f + 6f - 1f, bottom - top + 6f - 1f)
            drawn += "lock box" to ConstPoint(left - 4, top - 4)
            y -= 4
            if (!isHackActive) {
                val name = if (hasWhiteLockingBox) "s_lock_white" else "s_lock"
                game.getImg("img/icons/locking/$name.png").draw(x + 20, y - 24)
                drawn += name to ConstPoint(x + 20, y - 24)
                y -= 21
            }
        }
        if (hackMark) {
            game.getImg("img/icons/s_hacked.png").draw(x + 16, y - 27)
            drawn += "s_hacked" to ConstPoint(x + 16, y - 27)
            y -= 22
        }
        if (sabotage) {
            game.getImg("img/icons/s_sabatoge.png").draw(x + 15, y - 29)
            drawn += "s_sabatoge" to ConstPoint(x + 15, y - 29)
            y -= 24
        }
        if (hasFires) {
            game.getImg("img/icons/s_fire2.png").draw(x + 15, y - 27)
            drawn += "s_fire2" to ConstPoint(x + 15, y - 27)
        }
        return drawn
    }

    /** The crew slot over the touch box's bars: [x], [y] as [drawManningIcon] takes them (24 right of the box, top bar's top - 3). */
    protected open fun touchDrawManning(g: Graphics, x: Int, y: Int) = drawManningIcon(g, x, y)

    /** The power bars at the origin, for the touch HUD (which scales them to its own size). */
    internal fun touchDrawBars(g: Graphics) { drawPowerBars(g, 0, 0, false) }

    /**
     * Draw the power bars themselves, returning the Y of the top of the top bar.
     *
     * @param yOfBottom The Y of the bottom of the lowest bar in the stack.
     */
    protected abstract fun drawPowerBars(g: Graphics, x: Int, yOfBottom: Int, hoverGlow: Boolean): Int

    /**
     * Create any system-specific buttons that go next to the power button in the main UI.
     *
     * For example, this is for stuff like the cloak and teleport buttons on those systems.
     */
    open fun makeExtraButtons(powerPos: IPoint): List<Button> {
        return emptyList()
    }

    /**
     * The buttons on the touch layout's open system panel, the top one first, each in its own section: by default the
     * mouse layout's [makeExtraButtons] (one button a section).
     */
    open fun makeTouchPanelButtons(): List<Button> = makeExtraButtons(ConstPoint.ZERO)

    fun addSkillPoint(skill: Skill) {
        manningCrew?.addSkillPoint(skill)
    }

    /**
     * Get the level this system is manned to, or null if there's no-one manning it.
     *
     * This accounts for manning auto-scouts.
     */
    fun getSkillLevel(skill: Skill): SkillLevel? {
        // Automated ships (auto-scouts, and the automated flagship: BOSS_AUTOMATED,
        // BossShip::GetSubEvent 0x4066d0) behave as if every undamaged system
        // were manned at the base level. The native rule: ShipManager::UpdateCrewMembers (0x4aa670) writes
        // ShipManager+0x4d9 into every system's active-manning level (+0x48), and IsMannedBoost
        // (0x63bbc0) / GetEffectivePower (0x63b750) honour it only for a system with the
        // mannable flag (+0x4c, set per type in the ShipSystem constructor) and full health.
        if (mannedByAutomation)
            return SkillLevel.BASE

        return manningCrew?.getSkillLevel(skill)
    }

    /**
     * The manning level that feeds the system's own rules (shield charge,
     * weapon cooldown, evasion, FTL charge). ShipSystem::IsMannedBoost
     * (0x63bbc0) reports no manning at all for a damaged system, so a
     * crewmember in a damaged room gives no bonus (the crew still train).
     */
    fun getBoostSkillLevel(skill: Skill): SkillLevel? {
        if (damaged)
            return null

        return getSkillLevel(skill)
    }

    /**
     * This is called whenever a hotkey is pressed. It's how systems should
     * implement all key-based input.
     */
    open fun hotkeyPressed(key: Hotkey) {
    }

    /**
     * This is used to create a delegated property that's initialised
     * when the system is initialised. This can be used to load stuff
     * from SlickGame, which is passed as the argument to the lambda.
     *
     * This is used very similarly to [lazy]:
     *
     * val myImage by onInit { it.getImg("...") }
     *
     * This should be preferred to loading images and sounds when
     * required, as this means missing resources will fail when
     * the ship is loaded rather than when the system is used.
     * Obviously this makes finding these issues a lot quicker.
     */
    protected fun <T> onInit(initializer: (InGameState) -> T): OnInitWrapper<T> {
        val wrapper = OnInitWrapper(initializer)
        onInitValues += wrapper
        return wrapper
    }

    open fun saveToXML(elem: Element, refs: ObjectRefs) {
        elem.setAttribute("name", blueprint.name)

        // Add the level as an attribute, since most of the other tags
        // are optional we might be able to collapse the element (when
        // it takes the form of <thing/> rather than <thing></thing>).
        elem.setAttribute("level", energyLevels.toString())

        SaveUtil.addAttrInt(elem, "damage", damagedEnergyLevels)
        SaveUtil.addTagInt(elem, "scriptedLimit", scriptedPowerLimit, null)
        SaveUtil.addTagInt(elem, "scriptedLoss", scriptedPowerLoss, 0)
        // Optional: the cap as the status gave it, when above the level (the limit above is clamped).
        SaveUtil.addTagInt(elem, "scriptedCap", scriptedPowerCap, scriptedPowerLimit)
        SaveUtil.addTagFloat(elem, "ionTimer", ionTimer, 0f)
        SaveUtil.addTagInt(elem, "ionPowerLimit", ionPowerLimit, null)
        SaveUtil.addTagFloat(elem, "repairProgress", repairProgress, 0f)
        SaveUtil.addTagFloat(elem, "damageProgress", damageProgress, 0f)

        // Optional (old saves don't have it): an ion hit has ended this system's permanent lock.
        SaveUtil.addTagBoolIfTrue(elem, "lockOverridden", permanentLockOverridden)

        // Don't save hackedBy, it'll be set by the enemy hacking system when it loads.

        saveSystem(elem, refs)
    }

    open fun loadFromXML(elem: Element, refs: RefLoader) {
        require(elem.getAttributeValue("name") == blueprint.name)

        energyLevels = elem.getAttributeValue("level")!!.toInt()

        damagedEnergyLevels = SaveUtil.getAttrInt(elem, "damage")
        scriptedPowerLimit = SaveUtil.getOptionalTagInt(elem, "scriptedLimit")
        scriptedPowerLoss = SaveUtil.getOptionalTagInt(elem, "scriptedLoss") ?: 0
        SaveUtil.getOptionalTagInt(elem, "scriptedCap")?.let { if (scriptedPowerLimit != null) scriptedPowerCap = it }
        ionTimer = SaveUtil.getOptionalTagFloat(elem, "ionTimer") ?: 0f
        ionPowerLimit = SaveUtil.getOptionalTagInt(elem, "ionPowerLimit")
        repairProgress = SaveUtil.getOptionalTagFloat(elem, "repairProgress") ?: 0f
        damageProgress = SaveUtil.getOptionalTagFloat(elem, "damageProgress") ?: 0f
        permanentLockOverridden = SaveUtil.getOptionalTagBool(elem, "lockOverridden") ?: false

        loadSystem(elem, refs)

        powerCapChanged()
    }

    /**
     * This is a version of [saveToXML] that saves the system-unique data.
     *
     * This is kept separate from [saveToXML] so it can be marked abstract
     * to force systems to implement it.
     */
    protected abstract fun saveSystem(elem: Element, refs: ObjectRefs)

    // Same thing as saveSystem
    protected abstract fun loadSystem(elem: Element, refs: RefLoader)

    protected class OnInitWrapper<T>(private val fn: (InGameState) -> T) {
        private var storedValue: T? = null

        operator fun getValue(thisRef: Any?, property: KProperty<*>): T {
            return storedValue ?: error("On-init property used before initialisation!")
        }

        fun doInit(game: InGameState) {
            storedValue = fn(game)
        }
    }

    companion object {
        /**
         * The time in seconds a system is locked per ion damage.
         */
        const val TIME_PER_ION = 5f
        private const val ROOM_ICON_BLINK_TIME = 0.75f

        /**
         * AnimationTracker::Update (1.6.14 0x5ba8e0) on a looping tracker: back to 0 from the end, add the frame's
         * time, and stop at the end; so each loop holds the end for one frame and drops what ran past it.
         */
        internal fun flashStep(time: Float, dt: Float): Float {
            val t = (if (time == ROOM_ICON_BLINK_TIME) 0f else time) + dt
            return if (t > ROOM_ICON_BLINK_TIME) ROOM_ICON_BLINK_TIME else t
        }

        /** AnimationTracker::GetAlphaLevel(false) (0x5bc000): up from 0 to 1 at half way and back down. */
        internal fun flashAlpha(time: Float): Float {
            val half = ROOM_ICON_BLINK_TIME / 2
            return (half - abs(time - half)) / half
        }

        /** The 30-degree segments of a lock's ring still shown at [ionTimer] (12 at the start of each 5 s, at least 1). */
        @JvmStatic
        fun lockRingSegments(ionTimer: Float): Int {
            val progress = (ionTimer / TIME_PER_ION).rem(1f) // How full the ring is, 0-1
            val segments = ceil(12 * progress).toInt()
            // An exact multiple of five seconds shows the whole ring.
            return if (segments == 0) 12 else segments
        }

        /**
         * The ring around a locked system's number. SystemBox::OnRender (1.6.14 0x4d8eb0) stencils the lock's timer
         * image with CSurface::GL_CreatePiePartialPrimitive from -85 to n * 30 - 85 degrees (screen angles, so from 5
         * degrees past the top, clockwise), n = 12 - 12 * the lock timer's fraction + 1, centred on the icon. The
         * touch layout's system box draws it the same way with the iPad's picture.
         */
        @JvmStatic
        fun drawLockRing(g: Graphics, timerImg: xyz.znix.xftl.rendering.Image, x: Float, y: Float, ionTimer: Float) {
            val segments = lockRingSegments(ionTimer)
            // In the pie's angles, 0 is right and positive is counter-clockwise: the ring ends at 85 degrees.
            val endAngle = TWO_PI + Math.toRadians(85.0).toFloat()
            val startAngle = endAngle - TWO_PI * segments / 12
            g.drawImagePieSlice(timerImg, x, y, startAngle, endAngle, Colour.white)
        }
    }
}

/**
 * Information about how a system is installed into a room - this is both
 * the system and the location of its computer, along with any XML data
 * that's specified in the ship blueprint.
 *
 * This is based on [ShipBlueprint.ParsedSystem], but with information like
 * the computer position calculated based on the loaded ship.
 */
class SystemInstallConfiguration(
    val spec: ISystemConfiguration,
    game: InGameState,
    val room: Room
) {
    val system: SystemBlueprint = game.blueprintManager[spec.systemName] as SystemBlueprint

    var computerPoint: ConstPoint?
        private set
    var computerDirection: Direction?
        private set
    val obstructionPoint: ConstPoint?

    /**
     * The console an enemy ship's AddSystem chose when the blueprint gives no slot
     * ([xyz.znix.xftl.shipgen.ShipConstructionDraws]), kept in saves; null for the default.
     */
    var computerOverride: Pair<ConstPoint, Direction>? = null
        private set

    fun overrideComputer(point: ConstPoint, direction: Direction) {
        computerOverride = Pair(point, direction)
        computerPoint = point
        computerDirection = direction
    }

    val isInstalled: Boolean get() = room.system?.blueprint == system

    // Parse out the computer point and direction
    init {
        val defaultCompDir: Direction?
        var defaultCompSlot: Int?

        // Load defaults
        when (system.info) {
            Weapons.INFO -> {
                defaultCompDir = Direction.UP
                defaultCompSlot = 1
            }

            Engines.INFO -> {
                defaultCompDir = Direction.DOWN
                defaultCompSlot = 2
            }

            Shields.INFO -> {
                defaultCompDir = Direction.LEFT
                defaultCompSlot = 0
            }

            Piloting.INFO -> {
                defaultCompDir = Direction.RIGHT
                defaultCompSlot = 0
            }

            // For clonebay/medbay, this sets the position of the obstruction
            Clonebay.INFO -> {
                defaultCompSlot = 1
                defaultCompDir = null
            }

            Medbay.INFO -> {
                defaultCompSlot = 1
                defaultCompDir = null
            }

            else -> {
                defaultCompDir = null
                defaultCompSlot = null
            }
        }

        // If the default computer slot doesn't fit the room, move it to slot zero.
        if (defaultCompSlot != null && defaultCompSlot >= room.cellCount) {
            defaultCompSlot = 0
        }

        var compDir = spec.slotDirection ?: defaultCompDir
        var compPoint = (spec.slotNumber ?: defaultCompSlot)?.let {
            // -2 appears to be used for the medbay to indicate no obstruction in 2-cell medbays
            if (it == -2)
                return@let null
            // Modded layouts may name a slot the room does not have (MV Knight C's medbay, slot 3 of a 2x1 room): the
            // original indexes no tile, so an obstruction blocks nothing and a console falls back below.
            if (xyz.znix.xftl.hs.HS.modded && it !in 0 until room.cellCount)
                return@let if (system.info?.isComputerObstruction == true) null else ConstPoint(999, 999)
            room.slotToPoint(it).const
        }

        // Pick a room with the invalid computer position if it's a mannable system
        // and the computer is not set. Hyperspace custom systems: AddSystem gives a player system
        // without a blueprint slot no console (the default case of its switch); an enemy's is drawn later
        // (ShipConstructionDraws.addSystem).
        if (compPoint == null && system.info?.canBeManned == true && system.info !is xyz.znix.xftl.hs.systems.HsCustomSystemInfo) {
            compPoint = ConstPoint(999, 999)
        }

        // If the computer position is invalid (outside the room), just find a point
        // that makes sense (doesn't overlap a door).
        if (compPoint != null && !room.containsRelative(compPoint)) {
            // Take a range of the valid X values
            val allPlaces = (0 until room.width).asSequence().flatMap { x ->
                // Flatmap each of them to the valid positions in that column
                (0 until room.height).asSequence().map { y -> ConstPoint(x, y) }
            }.flatMap {
                // Expand each position into two valid edges
                // Note that in a 1x2/2x1 room this doesn't cover all edges - close enough though
                val horizontal = if (it.x == 0) Direction.LEFT else Direction.RIGHT
                val vertical = if (it.y == 0) Direction.UP else Direction.DOWN
                sequenceOf(Pair(it, horizontal), Pair(it, vertical))
            }
            val validPlaces = allPlaces.filter { pos ->
                // Filter out anything that intersects with a door
                room.doors.none { it.roomPos(room) posEq pos.first && it.dirFor(room) == pos.second }
            }.sortedBy { pos ->
                // Prefer things that aren't on the same tile as a door
                if (room.doors.none { it.roomPos(room) posEq pos.first }) 0 else 1
            }

            // A one-tile room with doors on both of its candidate edges (MV's MU_OUTCAST_GUARD doors room) has no
            // valid place: take the first edge anyway. An enemy console is chosen again when the system is added.
            val place = validPlaces.firstOrNull() ?: allPlaces.first()
            compPoint = place.first
            compDir = place.second
        }

        // The medbay/clonebay uses the computer to represent a cell that is obstructed.
        if (system.info?.isComputerObstruction == true && compPoint != null) {
            obstructionPoint = compPoint
            compPoint = null
        } else {
            obstructionPoint = null
        }

        // A slot given with a number but no direction keeps its console slot and no direction, as the original's
        // blueprint reader and AddSystem do (Outer Expansion's aea_clone_crime gives only <number>; its script then
        // makes the system unmannable). Nothing that needs a facing is drawn or played for such a console.

        // If the computer point isn't set, it doesn't make sense for the direction to be.
        // Some mods can set this, eg fed tanker C from Dyno's Hangar.
        if (compPoint == null && compDir != null) {
            println("[WARN] Cannot set the computer direction but not point for system ${system.type}")
            compDir = null
        }

        computerPoint = compPoint
        computerDirection = compDir
    }
}

/**
 * Describes this type of system, in a way that can be attached to the blueprint.
 *
 * This contains information that's coupled to the blueprint, but we don't want
 * to actually put into the [SystemBlueprint] class since it varies between systems.
 */
abstract class SystemInfo(
    val name: String
) {
    abstract val canBeManned: Boolean
    open val isComputerObstruction: Boolean get() = false
    open val isSubSystem: Boolean get() = false

    abstract fun create(blueprint: SystemBlueprint): AbstractSystem

    abstract fun getLevelName(level: Int, translator: Translator): String
}

/**
 * Describes how a system can be placed in a room.
 *
 * This either comes from the ship blueprint (via [ShipBlueprint.ParsedSystem])
 * or from the ship editor ([xyz.znix.xftl.hangar.FinalisedEditableSystem]).
 */
interface ISystemConfiguration {
    val systemName: String

    val slotNumber: Int?
    val slotDirection: Direction?

    val startingPower: Int

    /**
     * The index of this configuration within the ship's list of systems.
     *
     * This is for figuring out the order the artillery systems are specified
     * in, as that determines what hardpoint they fire from.
     */
    val systemIndex: Int

    val availableByDefault: Boolean

    /**
     * Used for calculations by the ship generator.
     * The flagship notably doesn't have it's maximum power set, so
     * use the maximum specified in the system blueprint in that case.
     */
    val aiMaxPower: Int?

    /**
     * The room interior image
     */
    val interiorImage: String?

    /**
     *  For artillery weapons, this is the weapon they're using internally.
     */
    val weapon: String?
}
