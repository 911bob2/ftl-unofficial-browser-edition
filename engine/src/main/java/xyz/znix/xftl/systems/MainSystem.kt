package xyz.znix.xftl.systems

import org.jdom2.Element
import xyz.znix.xftl.AbstractSystem
import xyz.znix.xftl.Constants
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.game.EnergySource
import xyz.znix.xftl.game.ReactorEnergySource
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.savegame.ObjectRefs
import xyz.znix.xftl.savegame.RefLoader
import xyz.znix.xftl.savegame.SaveUtil
import kotlin.math.max
import kotlin.math.min

abstract class MainSystem(blueprint: SystemBlueprint) : AbstractSystem(blueprint) {
    /**
     * The amount of power this system is drawing from the reactor, and other sources.
     *
     * It's the amount 'selected' because it's the value you change by
     * adjusting the system's power level.
     *
     * This is simply the sum of all the power in [selectedPowerSources].
     */
    // Note: this is cached since it's used *everywhere*
    var powerSelected: Int = 0
        protected set

    /**
     * The amount of power this system is forced to use, and can't decrease below.
     *
     * This is set by Zoltan power sources.
     */
    var forcedPower: Int = 0
        private set

    /**
     * The amount of power the player wants the system to have.
     *
     * After the system is damaged and repaired, or when an ion wears off, this
     * is what's used to determine whether to increase the system's power.
     */
    // TODO implement for weapons and drones
    var targetPower: Int = 0

    /**
     * The power this system is supplied with, broken down by where it's coming from.
     */
    private val selectedPowerSources = HashMap<EnergySource, Int>()

    /** Hyperspace: powerState.first written by a script. */
    fun hsWritePowerSupplied(v: Int) {
        val delta = v - powerSupplied
        powerSupplied = v
        powerSelected += delta
        targetPower += delta
    }

    /**
     * The power this system is actually running at: the sum of everything in
     * [selectedPowerSources]. This is at most [powerSelected] - the two differ
     * when a source can't keep up (damage, a Zoltan leaving, a battery running
     * out), where the demand keeps the player's selection and only the
     * supplied power functions. A plasma storm is not one of those cases: the
     * storm status {divide reactor by 2} (PowerManager::SetDividePower 0x647940)
     * makes ShipManager::UpdateReactor (0x49c6d0) take power from random
     * systems for good, see [Ship.updateAvailablePower].
     *
     * All gameplay behaviour must read THIS, not [powerSelected] - that's the
     * demand, used for button state, power-bar highlights and re-powering.
     */
    var powerSupplied: Int = 0
        protected set

    /**
     * ShipSystem::Powered (vtable +0xac, 0x00756980): GetEffectivePower (reactor, battery and Zoltan bars) above
     * zero; Shields::Powered (0x00630850) needs two. 0x0063b8a0 gates both the crew slot icon and manning
     * (CrewMember 0x0047b190) on it.
     */
    protected open val minimumPoweredLevel: Int get() = 1
    val isNativePowered: Boolean get() = powerSupplied >= minimumPoweredLevel

    /**
     * ShipSystem::RenderPowerBoxes (1.6.14 0x0063c310) draws a main system's crew slot only while
     * BlockedBoosted(true) does not block it: powered, and no status cap below the level or power loss.
     */
    override val manningIconPowered: Boolean get() = isNativePowered && !statusBlocksBoost(true)

    /**
     * The power sources that were in use before [consumePowerFirst] was called.
     *
     * This must only be used by [consumePowerFirst] and [consumePowerSecond].
     */
    private val previousPowerSources = HashMap<EnergySource, Int>()

    val powerAvailable: Int get() = min(undamagedEnergy, ship.powerAvailable + powerSelected)

    val powerUnused: Int get() = min(undamagedEnergy - powerSelected, ship.powerAvailable)

    open val isPowerLocked: Boolean
        get() = !forcingPowerDecrease && (isIonised || isHackActive || hasPermanentLock)

    private var forcingPowerDecrease = false

    /**
     * Hyperspace Lua ShipSystem::SetBonusPower(amount, permanentPower 0): the bonus (Zoltan) power instead of the
     * crew's until HS's ShipManager::OnLoop sets the crew's count again at the start of the next frame
     * (CustomCrew.cpp; cleared by [Ship.update]). In the original a bonus that displaces reactor bars
     * leaves them off once it goes. (Natively the weapons it powered then stay powered on the reactor; here
     * WeaponPowerManager switches them off with the bonus: a known difference.)
     */
    @JvmField var hsLuaBonusPower: Int? = null

    /**
     * Hyperspace: the bonus power the last ShipSystem::SetBonusPower that went through SET_BONUS_POWER set (the loop's
     * of [xyz.znix.xftl.hs.systems.HsSystemsLua.loopBonusPower], or a Lua call's), used instead of the crew's count while
     * a script listens to the event (HS's ShipManager::OnLoop sets the bonus once per loop and blocks the original's
     * own calls). Null until the first one.
     */
    @JvmField var hsLoopBonus: Int? = null

    /**
     * Hyperspace Lua ShipSystem::ForceBatteryPower(power) (0x7568f0; WeaponSystem 0x635630 also sets
     * iStartingBatteryPower): only the battery field (+0x1a4) is written, so GetEffectivePower adds it, unclamped,
     * until the next ShipManager loop reconciles the battery bars with the ship's battery (0 on a ship without one). Not one of the engine's power sources; cleared by [Ship.update].
     */
    @JvmField var hsLuaBatteryPower: Int? = null

    /** Power this system holds from the shared non-reactor sources (the backup battery). */
    internal val sharedPowerInUse: Int
        get() = selectedPowerSources.entries
            .filter { !it.key.isPerSystem && it.key !== ReactorEnergySource }
            .sumOf { it.value }

    /**
     * The reactor power this system asks for: its demand minus what the
     * other shared sources (batteries) already supply.
     */
    internal val reactorPowerDemand: Int
        get() {
            // The Zoltan bars are not reactor power either (PowerManager's used count only holds the reactor part).
            return max(0, powerSelected - sharedPowerInUse - forcedPower)
        }

    /**
     * ShipSystem::ForceDecreasePower (vtable +0x84, 0x63a590): take one step of
     * power away - a weapon or drone, a shield bubble, or a power bar - even
     * while the system is ionised or hacked. Like a manual decrease it also
     * forgets the previous level, so nothing restores the power afterwards.
     */
    internal fun forceDecreasePower() {
        forcingPowerDecrease = true
        try {
            decreasePower()
        } finally {
            forcingPowerDecrease = false
        }
    }

    abstract val sortingType: SortingType

    /**
     * Use a 54-pixel gap in the power bar, to allow a button (eg cloaking)
     * to fit in next to the power icon.
     */
    open val insertButtonSpace: Boolean get() = false

    private val powerBarGlow: Image by onInit { it.getImg("img/icons/bar_backgroundglow.png") }

    override val effectiveIonPowerLimit: Int?
        get() {
            val limit = ionPowerLimit ?: return null
            val zoltanPower = EnergySource.PER_SYSTEM_TYPES
                .sumOf { if (it.isIonProof) it.getSystemPower(this) else 0 }
            return max(zoltanPower, limit)
        }

    init {
        check(!blueprint.info!!.isSubSystem)
    }


    override fun drawPowerBars(g: Graphics, x: Int, yOfBottom: Int, hoverGlow: Boolean): Int {
        // The top of the bottom bar
        val baseY = yOfBottom - 6

        // Need to grab this as a local so the compiler knows it won't change
        val scriptedPowerLimit = this.scriptedLockFrom

        var nextLevel = 0
        var nextBarY = baseY
        var prevBarY = nextBarY

        var repairY = 0
        var sabotageY = 0

        fun nextBar() {
            // The repair bar
            if (nextLevel == energyLevels - damagedEnergyLevels) {
                repairY = nextBarY
            }

            // The sabotage bar
            if (nextLevel == energyLevels - damagedEnergyLevels - 1) {
                sabotageY = nextBarY
            }

            prevBarY = nextBarY
            nextBarY -= 6 + getPowerBarSpacing(nextLevel)
            nextLevel++
        }

        // ShipSystem::RenderPowerBoxes (1.6.14 0x63c310; Hyperspace's CustomSystems.cpp rewrite the same): while the box
        // is hovered and no hacking pulse runs, each bar below the cap and the damage has icons/bar_backgroundglow.png
        // twice behind it, the primitive ShipSystem's constructor (0x642370) makes at (-10, -12) from the bar, 35 x 32;
        // a damaged or capped bar has none (as in native 1.6.14).
        fun drawGlow() {
            if (!hoverGlow || isHackActive) {
                return
            }

            repeat(2) { powerBarGlow.draw(x - 10f, nextBarY - 12f, 35f, 32f) }
        }

        // ShipSystem's bar render (0x0063c310) stacks the reactor's bars first, then the battery's, then the
        // bonus (Zoltan) power on top.
        for (type in EnergySource.GLOBAL_TYPES + EnergySource.PER_SYSTEM_TYPES) {
            val amount = selectedPowerSources[type] ?: 0
            if (amount == 0)
                continue

            for (i in 0 until amount) {
                drawGlow()

                // Use the generic power bar visuals
                type.drawSystemPowerBar(g, this, x, nextBarY, 16, 6)

                nextBar()
            }
        }

        // Draw the remaining, non-powered bars
        while (nextLevel < energyLevels) {
            val y = nextBarY

            when {
                nextLevel >= energyLevels - damagedEnergyLevels -> {
                    // System damaged/broken
                    g.colour = Constants.SYS_ENERGY_BROKEN
                    g.drawRect(x, y, 16 - 1, 6 - 1)
                    g.drawLine(x, y + 6, x + 16, y)
                }

                scriptedPowerLimit != null && nextLevel >= scriptedPowerLimit -> {
                    // System power limited by a scripted event
                    g.colour = Constants.SYS_ENERGY_EVENT_LOCKED
                    g.drawRect(x, y, 16 - 1, 6 - 1)
                    g.drawLine(x, y + 6, x + 16, y)
                }

                else -> {
                    // System depowered
                    drawGlow()
                    g.colour = Constants.SYS_ENERGY_DEPOWERED
                    g.drawRect(x, y, 16 - 1, 6 - 1)
                }
            }

            nextBar()
        }

        // The repair bar
        g.colour = Constants.SYS_ENERGY_REPAIR
        val repairWidth = (16 * repairProgress).toInt()
        g.fillRect(x + 16 - repairWidth, repairY, repairWidth, 6)

        // The sabotage bar
        g.colour = Constants.SYS_ENERGY_SABOTAGE
        val sabotageWidth = (16 * damageProgress).toInt()
        g.fillRect(x, sabotageY, sabotageWidth, 6)

        return prevBarY
    }

    override fun isMannableBy(crew: AbstractCrew): Boolean {
        if (!isNativePowered)
            return false

        return super.isMannableBy(crew)
    }

    /**
     * Get the spacing (in pixels) between a power bar and the one above it.
     *
     * This is used to separate the shield power into blocks of two.
     */
    protected open fun getPowerBarSpacing(powerLevel: Int): Int {
        return 2
    }

    override fun powerLimitChanged() = limitChanged(true)

    override fun powerCapChanged() = limitChanged(false)

    override fun checkMaxPower() {
        // consumePower takes the bars over the maximum off (see [limitChanged])
        if (undamagedEnergy < powerSelected) ship.updateAvailablePower()
    }

    /** [repower]: the change runs ShipSystem::CheckForRepower1 (0x63ac40) natively, so [checkFullRepower] applies. */
    private fun limitChanged(repower: Boolean) {
        if (undamagedEnergy < powerSelected) {
            // This ultimately calls consumePower, which will reduce our selected
            // power if there isn't enough, in turn calling powerStateChanged.
            ship.updateAvailablePower()
        }

        if (powerSelected < targetPower && powerSelected < undamagedEnergy) {
            // We've been repaired (or the ion wore off), try and return to
            // our original power level.
            val systemRequested = min(targetPower, undamagedEnergy)
            val reachable = repowerReach(systemRequested)
            // ShipSystem::CheckForRepower1 (0x63ac40) only overwrites the player's power (lastUserPower +0x16c) when
            // the reactor refuses a step. A cap below it, or a shield step that does not fit under the cap, ends the
            // climb and keeps the player's power, so a later repair (PartialRepair) or the end of an ion lock climbs
            // the rest of the way (in Hyperspace shields 8 damaged to 7 run 6 and come back to 8 when repaired).
            // A system whose bonus or battery bars take the rest of the room is the exception, see [checkFullRepower].
            val nextValue = repowerClimb(reachable)
            val shortOfReactor = nextValue < reachable
            // A climb that starts on an odd shield total and gets no bar keeps that total (see [Shields.repowerClimb]).
            if (shortOfReactor && nextValue % 2 == 1) keptPowerAfterLoss = nextValue
            if (!setSystemPower(nextValue) || shortOfReactor) {
                // We didn't have enough reactor power to restore this level.
                // TODO show a not-enough-power warning here.
                forgetPowerAboveReactor()
            }
        }
        if (repower) checkFullRepower()
    }

    /**
     * CheckForRepower1 (0x63ac40) on a system under the player's power (lastUserPower) with no room left under its cap
     * (GetMaxPower: the level less damage and power loss, under the power cap): when bonus (Zoltan) or battery bars
     * take part of that room, the reactor bars alone are under the cap, so the loop gets past its
     * `cap <= powerState.first` exit to the default ForceIncreasePower's room check (cap < powerState.first + 1 +
     * iBonusPower + iBatteryPower), which ends it by making powerState.first the player's power. A damaged system that a
     * Zoltan fills therefore does not climb back when it is repaired (as in Hyperspace). Shields stop
     * at their own step check before that and keep it; a locked or hacked system returns first; the weapons and drones
     * have their own ForceIncreasePower (vtable +0x88).
     */
    private fun checkFullRepower() {
        if (this is Shields || this is Weapons || this is Drones) return
        if (powerSelected >= targetPower) return
        if (isIonised || hasPermanentLock || isHackActive) return
        val cap = nativeMaxPower
        if ((selectedPowerSources[ReactorEnergySource] ?: 0) >= cap || powerSelected < cap) return
        forgetPowerAboveReactor()
    }

    /**
     * CheckForRepower1 (0x63ac40) giving the climb up: lastUserPower (+0x16c) = powerState.first, the reactor bars
     * without the bonus and battery bars, so a bonus bar that leaves later takes its bar with it (as in
     * Hyperspace). ShipManager::OnLoop (0x4abd40) calls SetBonusPower (0x63b180) every frame with the bonus
     * of the crew standing at their final goal as permanentPower, and SetBonusPower makes the whole power (reactor,
     * battery and bonus bars) the player's whenever the power without the other bonus bars is above it: with such a
     * crew member or battery bars that is the next frame, after which every bar is climbed back when its source goes.
     */
    private fun forgetPowerAboveReactor() {
        if (this is Weapons || this is Drones) {
            targetPower = powerSelected
            return
        }
        val battery = hsLuaBatteryPower ?: sharedPowerInUse
        if (battery + min(forcedPower, permanentBonusPower()) > 0) {
            targetPower = powerSelected
            bonusOnTop = 0
        } else {
            targetPower = selectedPowerSources[ReactorEnergySource] ?: 0
            bonusOnTop = forcedPower
        }
    }

    /** ShipSystem::lastBonus (+0x174): the bonus bars at the last [bonusLoop]. */
    private var lastBonus = 0

    /**
     * Once per frame, after the power update ([xyz.znix.xftl.Ship.update]): ShipManager::OnLoop's SetBonusPower
     * (0x63b180) makes the whole power (reactor, battery and bonus bars) the player's power (lastUserPower +0x16c)
     * when the power without the bonus bars of crew still walking is above it, then ShipSystem::OnLoop (0x63aff0) runs
     * CheckForRepower1 (0x63ac40) when the bonus fell since the last frame (lastBonus +0x174; not the weapons and
     * drones, which have their own SetBonusPower). So a Zoltan that stood on top of the reactor bars leaves its bar to
     * the reactor (in Hyperspace: engines on 2 bars and a Zoltan, the player's power 3; 3 reactor
     * bars once it left), and one that walked into a damaged system and stopped there does too.
     * Shields::OnLoop (0x6342b0) then takes an odd player's power down by one, so a Zoltan's bar on top of the shields
     * is not climbed back (2 bars and a Zoltan: power 2; after SetBonusPower 3;
     * later 2 again).
     */
    internal fun bonusLoop() {
        val bonus = forcedPower
        if (this is Weapons || this is Drones || hsState?.bNeedsPower == false) {
            lastBonus = bonus
            return
        }
        raiseToBonus(permanentBonusPower())
        val dropped = bonus < lastBonus
        lastBonus = bonus
        if (dropped && !isIonised && !hasPermanentLock && !isHackActive) powerLimitChanged()
        if (this is Shields && targetPower % 2 == 1) targetPower -= 1
    }

    /**
     * SetBonusPower (0x63b180) with [permanent] of the bonus bars permanent: when the reactor and battery bars with the
     * permanent bonus bars are above the player's power (lastUserPower +0x16c), the whole power with every bonus bar
     * becomes it. Also a Lua SetBonusPower call (as in Hyperspace: a permanent bonus bar on engines with 1 bar makes
     * the player's power 2, so the reactor climbs to 2 once the bonus goes).
     */
    internal fun raiseToBonus(permanent: Int) {
        val reactor = selectedPowerSources[ReactorEnergySource] ?: 0
        val battery = hsLuaBatteryPower ?: sharedPowerInUse
        val bonus = forcedPower
        val boost = levelBoostBar()
        if (reactor + battery + min(bonus, permanent) + boost > targetPower)
            targetPower = reactor + battery + bonus + boost
    }

    /**
     * SetBonusPower's manning bar (0x63b180): a system with iActiveManned >= 1, bBoostable and no damage counts
     * bLevelBoostable (+0x1ad) as one more bar, in the test and in the player's power it sets. Only the sensors and the
     * doors have the flag, and they need no power (bNeedsPower 0: SetBonusPower returns first), so only a Hyperspace
     * script that sets ShipSystem.bLevelBoostable on a powered system meets it: the every-frame CheckForRepower then
     * climbs the reactor to the system's level (as in Hyperspace). ShipSystem::GetEffectivePower (0x63b750) adds
     * the same bar under the same test.
     */
    internal fun levelBoostBar(): Int {
        val state = hsState ?: return 0
        if (!state.bLevelBoostable || !state.bBoostable || damagedEnergyLevels != 0) return 0
        return if (xyz.znix.xftl.hs.systems.HsSystemsLua.activeManned(this) > 0) 1 else 0
    }

    /**
     * The bonus power of the crew standing at their final goal in the room (CrewMember::AtFinalGoal), the
     * permanentPower ShipManager::OnLoop (0x4abd40) passes to SetBonusPower; Hyperspace's hook (CustomCrew.cpp) counts
     * the same, without crew drones.
     */
    private fun permanentBonusPower(): Int {
        val room = room ?: return 0
        return room.crew.sumOf {
            if (it is xyz.znix.xftl.crew.LivingCrew && it.ownerShip == room.ship && it.pathingTarget == null &&
                it.standingPosition != null) it.bonusSystemPower else 0
        }
    }

    /**
     * The power the native repower loop (ShipSystem::CheckForRepower1 0x63ac40) can climb to when it is after
     * [requested]: it adds one bar at a time and gives up as soon as the room left under the system's cap is
     * smaller than its step. Most systems have a step of 1; see [Shields].
     */
    protected open fun repowerReach(requested: Int): Int = requested

    /**
     * The power the climb towards [reachable] ends on with the reactor and battery bars that are free: CheckForRepower1
     * asks ShipSystem::ForceIncreasePower (vtable +0x88; the default 0x63aa80) for one bar at a time
     * (PowerManager::IncreasePower 0x647760), so it gets as many as are free. See [Shields] for its own step.
     */
    protected open fun repowerClimb(reachable: Int): Int = min(powerAvailable, reachable)

    /**
     * Increase this system's consumed power.
     *
     * This remembers the power value, which is set as the player's selected
     * target value to be restored after the system is damaged and repaired,
     * so it shouldn't be called without the player's input.
     */
    open fun increasePower() {
        if (isPowerLocked)
            return

        setSystemPower(powerSelected + 1)

        targetPower = powerSelected
    }

    /**
     * Increase this system's consumed power.
     *
     * This remembers the power value, which is set as the player's selected
     * target value to be restored after the system is damaged and repaired,
     * so it shouldn't be called without the player's input.
     */
    open fun decreasePower() {
        if (isPowerLocked)
            return

        setSystemPower(powerSelected - 1)

        targetPower = powerSelected
    }

    /**
     * Hyperspace Lua (ShipSystem::IncreasePower / DecreasePower / ForceIncreasePower / ForceDecreasePower): the power
     * goes to [level] by the engine's rules; [user] also makes it the player's target (ShipSystem::lastUserPower).
     */
    fun hsSetPower(level: Int, user: Boolean): Boolean {
        if (this is Shields) hsScriptPower = if (level % 2 == 1) level else -1
        val ok = setSystemPower(level)
        // A script that takes bars without changing the demand leaves the player's power above them: Hyperspace's
        // ShipManager::OnLoop tail climbs back at the next loop while the reactor has the bars (HsSysExt.commit).
        if (ok && user) targetPower = powerSelected
        return ok
    }

    /**
     * Attempt to set the power to a given level.
     *
     * When increasing the power, this is atomic - the power will either be
     * increased to [level], or it will be left the same - it won't be partially
     * increased if it's not possible to increase it all the way.
     *
     * This does NOT check [isPowerLocked] - that must be checked by the caller
     * if appropriate.
     *
     * Returns true if the change was made, or false if that was not possible.
     */
    protected fun setSystemPower(level: Int): Boolean {
        // Are we already there?
        if (level == powerSelected)
            return true

        // Increasing power is atomic, eg for shields we need to increase or
        // decrease it by 2, or do nothing.
        val available = powerAvailable
        if (level > available && level > powerSelected)
            return false

        if (level < 0 || level > undamagedEnergy)
            return false

        // Decreasing power is not atomic, to avoid getting stuck in a state
        // where we can neither increase nor decrease power.
        val clamped = level.coerceAtLeast(forcedPower)

        // Already clamped.
        if (clamped == powerSelected)
            return false

        val raised = clamped > powerSelected
        powerSelected = clamped

        // This indirectly calls powerStateChanged. The extra demand of a raise has no source yet when the
        // update starts, see [Ship.removeExcessReactorPower].
        ship.updateAvailablePower(raised)

        return true
    }

    /**
     * Deduct this system's power usage from the ship's available power, and reduce
     * this system's power usage if there's not enough left.
     *
     * This function must not take more power than the system was previously using
     * from any source, as that may deprive other systems of power.
     *
     * This should only be called by Ship.updateAvailablePower.
     */
    fun consumePowerFirst(powerAvailable: HashMap<EnergySource, Int>) {
        previousPowerSources.clear()
        previousPowerSources.putAll(selectedPowerSources)
        selectedPowerSources.clear()

        // How much more power we can accept until the system is fully powered.
        var remainingUntilFull = undamagedEnergy

        // First grab per-room power, eg from Zoltans, since it can't be
        // turned on or off.
        val previousBonus = forcedPower
        var bonus = 0
        for (type in EnergySource.PER_SYSTEM_TYPES) {
            var systemPower = type.getSystemPower(this)
            // Hyperspace: a Lua SetBonusPower call's bars, else while a script listens to SET_BONUS_POWER the bonus the
            // ship's loop set through it (HsSystemsLua.loopBonusPower). A negative result counts as none here.
            if (type === xyz.znix.xftl.crew.ZoltanEnergySource) {
                val lua = hsLuaBonusPower
                    ?: (if (xyz.znix.xftl.hs.HS.luaActive && xyz.znix.xftl.hs.systems.HsSystemsLua.bonusEvent) hsLoopBonus else null)
                if (lua != null) systemPower = max(0, lua)
            }
            val bonusPower = min(systemPower, remainingUntilFull)
            if (bonusPower == 0)
                continue

            remainingUntilFull -= bonusPower
            bonus += bonusPower
            selectedPowerSources[type] = bonusPower

            require(bonusPower >= 0)
            require(remainingUntilFull >= 0)
        }

        // ShipSystem::SetBonusPower (0x63b180): the Zoltan bars come on top of the reactor and battery power
        // (GetEffectivePower 0x63b750 adds +0x170); only what no longer fits under the capacity is taken off the
        // reactor (vtable +0x78), and the target power (+0x16c) is left alone. So a bonus bar that fits raises the
        // demand here and goes again with the Zoltan; one that displaced a reactor bar keeps the demand, and the
        // reactor bar is climbed back when the Zoltan leaves (CheckForRepower1).
        val selected = powerSelected.coerceIn(0, undamagedEnergy)
        if (bonus > previousBonus) {
            val nonBonus = (selected - previousBonus).coerceAtLeast(0)
            val displaced = (nonBonus - remainingUntilFull).coerceAtLeast(0)
            val onTop = ((bonus - previousBonus) - displaced).coerceAtLeast(0)
            powerSelected = (selected + onTop).coerceAtMost(undamagedEnergy)
            when {
                hsLuaBonusPower == null -> bonusOnTop += onTop
                // A Lua call (no permanent bars): the displaced reactor bars are not taken back when it goes.
                this !is Weapons -> bonusOnTop += bonus - previousBonus
                // WeaponSystem::SetBonusPower (0x636630): the bars it powered stay demanded after it.
                else -> Unit
            }
        } else if (bonus < previousBonus) {
            // The drop comes off the demand as it was: when damage took the bars, [selected] is already clamped to the
            // bars left, and taking the drop from that as well would leave the demand below the Zoltan bars still there.
            val drop = min(previousBonus - bonus, bonusOnTop)
            powerSelected = (powerSelected - drop).coerceIn(0, undamagedEnergy)
            bonusOnTop -= drop
        }

        var totalRemaining = (powerSelected.coerceIn(0, undamagedEnergy) - bonus).coerceIn(0, remainingUntilFull)

        // TYPES is in order of priority, so we'll use stuff like the reactor
        // before battery power.
        for (type in EnergySource.GLOBAL_TYPES) {
            var remaining = previousPowerSources[type] ?: 0

            // If we've got some new power from one source (eg a Zoltan), that
            // should reduce the amount of power we pull from the
            // lowest-priority source.
            remaining = min(remaining, totalRemaining)

            if (remaining == 0)
                continue

            // If that's not enough, pull this type of power from the ship.
            val available = powerAvailable[type] ?: continue
            val toDeduct = min(available, remaining)
            powerAvailable[type] = available - toDeduct

            remaining -= toDeduct

            selectedPowerSources[type] = toDeduct
            totalRemaining -= toDeduct

            // These shouldn't be negative
            require(toDeduct >= 0)
            require(remaining >= 0)
            require(available >= 0)
            require(totalRemaining >= 0)
        }
    }

    /**
     * Like [consumePowerFirst], but this function can grab extra power since
     * it won't steal it from other systems.
     *
     * This should only be called by Ship.updateAvailablePower.
     */
    fun consumePowerSecond(powerAvailable: HashMap<EnergySource, Int>) {
        // Separately track how much power to add, so we can switch between
        // sources should one run out.
        // This comes from powerSelected, so that setSystemPower can use that
        // to indicate how much power we actually want.
        val previousDemand = powerSelected.coerceIn(0, undamagedEnergy)
        val currentAmount = selectedPowerSources.values.sum()
        var totalRemaining = previousDemand - currentAmount

        // Maybe one or more power sources couldn't supply as much as they
        // used to, or setSystemPower is demanding a bit more.
        // In either case, grab as much of it as we can in order of priority.
        for (type in EnergySource.GLOBAL_TYPES) {
            if (totalRemaining <= 0)
                break

            val prevAmount = selectedPowerSources[type] ?: 0

            val available = powerAvailable[type] ?: continue
            val toDeduct = min(available, totalRemaining)
            powerAvailable[type] = available - toDeduct

            totalRemaining -= toDeduct
            selectedPowerSources[type] = prevAmount + toDeduct

            require(toDeduct >= 0)
        }

        // A source other than the reactor that dried up (the backup battery
        // running out, a Zoltan leaving) and that the reactor couldn't replace
        // right now: natively the power is gone for good. ShipSystem::CheckForRepower1
        // (0x63ac40, run after DecreasePower 0x63ae60 and SetBonusPower 0x63b180)
        // tries to climb back to the target power once, and when that fails
        // it overwrites the target with the reactor power, so a reactor bar
        // that frees up later is not taken back. Without this the demand
        // would keep the system waiting for it.
        if (totalRemaining > 0 && droppedNonReactorSource()) {
            powerSelected = (previousDemand - totalRemaining).coerceAtLeast(0)
            keptPowerAfterLoss = powerSelected
            val reactorOnly = selectedPowerSources[ReactorEnergySource] ?: 0
            targetPower = min(targetPower, reactorOnly + forcedPowerNow())
        }

        updateCachedSelectedPower()

        // Alert the subclass if anything has changed.
        if (selectedPowerSources != previousPowerSources) {
            powerStateChanged()
        }
    }

    /**
     * The demand a lost source left behind (-1 for none). CheckForRepower1 only climbs back in whole
     * steps (shields: pairs, from an even total), so when a battery or Zoltan loss leaves a shield system on an odd
     * total, the native system just keeps that odd bar powered and idle; [Shields] leaves exactly this demand odd.
     */
    internal var keptPowerAfterLoss: Int = -1
        private set

    /** Zoltan bars that were added above the reactor power rather than displacing a reactor bar (see consumePowerFirst). */
    protected var bonusOnTop: Int = 0
        private set

    private fun droppedNonReactorSource(): Boolean {
        for (type in EnergySource.TYPES) {
            if (type === ReactorEnergySource)
                continue
            if ((previousPowerSources[type] ?: 0) > (selectedPowerSources[type] ?: 0))
                return true
        }
        return false
    }

    private fun forcedPowerNow(): Int {
        return selectedPowerSources.entries.filter { it.key.isPerSystem }.sumOf { it.value }
    }

    protected open fun updateCachedSelectedPower() {
        // The cached selection is our demand: what the player (or the AI)
        // asked for, clamped to what the system can still receive. It is
        // deliberately NOT the raw sum of selectedPowerSources - that would
        // let a Zoltan's per-room bonus bar leak into the selection when it
        // walks in, and leave the demand permanently inflated (a bar drawn
        // from the reactor while doing nothing) when it walks back out.
        val demand = selectedPowerSources.entries
            .filter { !it.key.isPerSystem }
            .sumOf { it.value }

        powerSelected = max(demand, powerSelected.coerceIn(0, undamagedEnergy))

        // The functional power level: everything we actually got allocated,
        // including per-system sources like Zoltan bars.
        powerSupplied = selectedPowerSources.values.sum()

        // Store our forced power value, which we can't decrease below
        forcedPower = selectedPowerSources.entries.filter { it.key.isPerSystem }.sumOf { it.value }
    }

    override fun saveToXML(elem: Element, refs: ObjectRefs) {
        super.saveToXML(elem, refs)

        // Put the reactor power in an attribute, since it's by far the most
        // common, and it lets most of the system elements collapse.
        val reactorPower = selectedPowerSources[ReactorEnergySource] ?: 0
        SaveUtil.addAttrInt(elem, "power", reactorPower)

        for (type in EnergySource.TYPES) {
            // Don't add reactor power in both an attribute and element
            if (type == ReactorEnergySource)
                continue

            val amount = selectedPowerSources[type] ?: 0
            if (amount == 0)
                continue

            val powerElem = Element("powerSource")
            SaveUtil.addAttrInt(powerElem, "amount", amount)
            SaveUtil.addAttr(powerElem, "type", type.serialisationId)
            elem.addContent(powerElem)
        }
        if (bonusOnTop > 0)
            SaveUtil.addAttrInt(elem, "browserBonusOnTop", bonusOnTop)
    }

    override fun loadFromXML(elem: Element, refs: RefLoader) {
        // Load the power sources, split into their different types.
        selectedPowerSources.clear()
        selectedPowerSources[ReactorEnergySource] = SaveUtil.getAttrInt(elem, "power")

        for (powerElem in elem.getChildren("powerSource")) {
            val amount = SaveUtil.getAttrInt(powerElem, "amount")
            val typeId = SaveUtil.getAttr(powerElem, "type")

            val type = EnergySource.TYPES.first { it.serialisationId == typeId }
            selectedPowerSources[type] = amount
        }

        updateCachedSelectedPower()
        // The Zoltan bars are part of the demand (forcedPower), as they are after an update.
        powerSelected = max(powerSelected, selectedPowerSources.values.sum())
        bonusOnTop = elem.getAttributeValue("browserBonusOnTop")?.toIntOrNull() ?: 0

        // Load our stuff before calling the super-method, so that when
        // the system loading code runs it has the correct power level.
        super.loadFromXML(elem, refs)
    }

    // List of the default systems, for sorting purposes
    // Modded systems can just use one of the vanilla systems, since if two
    // systems share the same sorting type they'll use the room ID as a tie-breaker.
    enum class SortingType {
        SHIELD,
        ENGINES,
        MEDBAY,
        CLONEBAY,
        OXYGEN,
        TELEPORTER,
        CLOAKING,
        ARTILLERY,
        MIND_CONTROL,
        HACKING,
        // Hyperspace's temporal system (SystemPositionManager position 10, between hacking and weapons).
        TEMPORAL,
        // Hyperspace's Lua-defined systems (HS sorts the boxes by SystemPositionManager position instead).
        CUSTOM,
        WEAPONS,
        DRONES;
    }
}
