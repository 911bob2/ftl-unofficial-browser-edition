package xyz.znix.xftl.systems

import org.jdom2.Element
import xyz.znix.xftl.SystemInfo
import xyz.znix.xftl.Translator
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.crew.Skill
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.savegame.ObjectRefs
import xyz.znix.xftl.savegame.RefLoader
import xyz.znix.xftl.savegame.SaveUtil
import kotlin.math.max

class Shields(blueprint: SystemBlueprint) : MainSystem(blueprint) {
    override val sortingType: SortingType get() = SortingType.SHIELD
    override val minimumPoweredLevel: Int get() = 2

    val selectedShieldBars: Int get() = powerSelected / 2

    /**
     * The bubbles this system is actually running at: half the supplied
     * power, rounded down (a lone bar runs nothing). It drops below
     * [selectedShieldBars] when damage or a departing Zoltan takes power away,
     * popping the excess bubbles until it comes back.
     */
    val suppliedShieldBars: Int get() = powerSupplied / 2

    var activeShields: Int = 0
        set(value) {
            val old = field
            field = value.coerceIn(0..selectedShieldBars)

            if (value < old && !hsSilent) {
                xyz.znix.xftl.game.GameHaptics.shieldLayerLost(ship)
            }
        }

    /**
     * "shieldsDown" goes with the last layer only: Shields::CollisionReal (0x6336f0) plays it after a hit that leaves
     * no layer up (a super shield hit included), Shields::OnLoop (0x6342b0) when the power under the shields falls
     * below one layer while one was up; a hit or a power loss that leaves a layer, and a hack's drain, are silent.
     * So a crystal shard taking one of two layers plays hitShield alone.
     */
    fun playShieldsDown() {
        shieldsDownSound.play()
    }

    /** Hyperspace Lua writes Shields::shields.power.first directly (no sound, as a field write in FTL). */
    @JvmField var hsSilent = false

    var rechargeTimer: Float = 0f
        private set

    /** Hyperspace Lua: Shields::shields.charger written by a script. */
    fun hsSetRechargeTimer(value: Float) { rechargeTimer = value }

    // Used for hacking - the charge bar runs backwards
    // and then drops a shield level when it hits zero.
    var discharging: Boolean = false
        private set

    val rechargeDelay: Float get() = 2f

    val hackDrainTime: Float get() = 2f

    /** An AnimationTracker of a shield effect. */
    class ShieldTracker(@JvmField var time: Float, @JvmField var current: Float = 0f, private val stops: Boolean = true) {
        @JvmField var running = false
        @JvmField var finished = true
        fun start() { running = true; finished = false; current = 0f }
        fun update(dt: Float) {
            if (!running || finished) return
            current += dt
            if (current >= time) { current = time; finished = true; if (stops) running = false }
        }
        val progress: Float get() = if (time > 0f) current / time else 1f
    }

    /** Shields::shieldsDown: a hole opening from where a layer was lost. */
    @JvmField val downTracker = ShieldTracker(0.5f, 0f, false)
    /** Shields::shieldsUp: the bubble growing when the first layer charges (full from the start). */
    @JvmField val upTracker = ShieldTracker(0.15f, 0.15f, false).also { it.running = true }
    /** Shields::superShieldUp: a drone's super shield opening from where it was hit. */
    @JvmField val superUpTracker = ShieldTracker(0.5f)
    @JvmField var downX = 0
    @JvmField var downY = 0
    @JvmField var superUpX = 0
    @JvmField var superUpY = 0
    /** Shields::superShieldDown: what the hole shows, a super shield or a layer. */
    @JvmField var superShieldDown = false

    /** Shields::CollisionReal: a hit that took something off starts the hole there. */
    fun startDown(x: Int, y: Int, superShield: Boolean) {
        downTracker.start()
        downX = x; downY = y
        superShieldDown = superShield
        hsOut()
    }

    /** What the engine started or stopped reaches the members scripts read. */
    fun hsOut() { if (xyz.znix.xftl.hs.HS.luaActive) xyz.znix.xftl.hs.lua.LuaAdaptersWritesPictures.shieldsOut(this) }

    private val shieldsUpSound by onInit { it.sounds.getSample("shieldsUp") }
    private val shieldsDownSound by onInit { it.sounds.getSample("shieldsDown") }

    override fun update(dt: Float) {
        super.update(dt)
        if (xyz.znix.xftl.hs.HS.luaActive) xyz.znix.xftl.hs.lua.LuaAdaptersWritesPictures.shieldsIn(this)
        downTracker.update(dt); upTracker.update(dt); superUpTracker.update(dt)
        if (xyz.znix.xftl.hs.HS.luaActive) xyz.znix.xftl.hs.lua.LuaAdaptersWritesPictures.shieldsOut(this)

        // Shields::OnLoop (1.6.14 0x6342b0, 1.6.9 0x60e310): with ENERGY_SHIELD, a ship whose super.second is 0 gets
        // super.first 5, and super.second is 5; so an augment gained anywhere (store, event, console, Lua) fills the
        // shield once, and an emptied one stays empty until Shields::Jump. Hyperspace's hook looks at super.second before it.
        // A save from before super.second was saved: an ENERGY_SHIELD ship had it.
        if (ship.hsSuperShieldSet < 0) ship.hsSuperShieldSet = if (ship.hasAugment(AugmentBlueprint.ENERGY_SHIELD_NAME)) 1 else 0
        val hsNoSuper = ship.hsSuperShieldSet == 0
        if (ship.hasAugment(AugmentBlueprint.ENERGY_SHIELD_NAME)) {
            if (ship.hsSuperShieldSet == 0) ship.nativeSetSuperShield(5)
            ship.maxSuperShield = 5
            ship.hsSuperShieldSet = 1
        }
        if (ship.superShield < 0) ship.nativeSetSuperShield(0)

        // Hyperspace: Shields::OnLoop keeps an augment super shield's maximum (CustomSuperShield.cpp).
        if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.systems.HsSuperShield.onLoop(ship, hsNoSuper)

        if (isHackActive) {
            updateHacked(dt)
            return
        }

        // Check if our power has been reduced - damage, or an ion storm
        // cutting the reactor's output.
        val layersBefore = activeShields
        if (activeShields > selectedShieldBars) {
            activeShields = selectedShieldBars
        }
        if (activeShields > suppliedShieldBars) {
            activeShields = suppliedShieldBars
        }
        if (layersBefore > 0 && activeShields == 0) playShieldsDown()

        if (activeShields >= minOf(selectedShieldBars, suppliedShieldBars)) {
            rechargeTimer = 0f
            return
        }

        // Leave discharge mode immediately without
        // resetting the progress or anything like that.
        if (discharging) {
            discharging = false

            // If we were very, very close to discharging
            // this shield, assume it was an off-by-one-frame
            // error. Without this, a level-1 hack can't
            // take down two shields.
            if (rechargeTimer < dt * 2 + 0.02) {
                rechargeTimer = 0f
                activeShields--
            }
        }

        // Shields::OnLoop (0x6342b0): the charge speeds up by a sixth for
        // each layer beyond the first already up, times the charge booster
        // and the manning bonus.
        val boosterRate = 1f + ship.getAugmentValue(AugmentBlueprint.SHIELD_CHARGE_BOOSTER)
        val manningBonus = getBoostSkillLevel(Skill.SHIELDS)?.let { SKILL_BONUSES[it.ordinal] } ?: 0
        val manningRate = 1f + manningBonus / 100f
        val layerRate = 1f + (activeShields - 1).coerceAtLeast(0) / 6f
        val chargeRate = boosterRate * manningRate * layerRate

        rechargeTimer += dt * chargeRate
        if (rechargeTimer < rechargeDelay)
            return

        if (activeShields == 0) {
            shieldsUpSound.play()
            upTracker.start()
        }
        // A charged layer ends the hole (as in the original).
        downTracker.running = false
        hsOut()

        rechargeTimer = 0f
        activeShields++
        xyz.znix.xftl.game.GameHaptics.shieldLayerBack(ship)
    }

    private fun updateHacked(dt: Float) {
        // Note that if we were recharging a shield layer,
        // then we have to undo that progress before we can
        // get started on the first bubble.
        // This happens (which is intended) because rechargeTimer
        // starts at a non-zero value in that case, and we have
        // to drain it before we switch to discharge mode.

        if (activeShields == 0) {
            rechargeTimer = 0f
            return
        }

        rechargeTimer = max(rechargeTimer - dt, 0f)
        if (rechargeTimer <= 0f && activeShields > 0) {
            rechargeTimer = hackDrainTime

            // This implements the above-mentioned system,
            // and is what sets rechargeTimer when we're
            // hacking fully-charged shields.
            if (!discharging) {
                discharging = true
                return
            }

            activeShields--

            // Without this, rechargeTimer would jump back to 2s for
            // one frame, which is very visible on the shield charge bar.
            if (activeShields == 0) {
                rechargeTimer = 0f
            }
        }
    }

    /**
     * Shields::InstantCharge (0x631870): every bubble the powered system can
     * run is up at once, and a Zoltan shield is topped up to five.
     *
     * The original only calls this through ShipManager::InstantPowerShields
     * (0x49d710), see [xyz.znix.xftl.Ship.instantPowerShields].
     */
    fun instantCharge() {
        discharging = false
        rechargeTimer = 0f
        activeShields = minOf(selectedShieldBars, suppliedShieldBars)
        if (ship.hasAugment(AugmentBlueprint.ENERGY_SHIELD_NAME)) {
            ship.superShield = 5
        }
        // Hyperspace: Shields::InstantCharge fills an augment super shield (CustomSuperShield.cpp).
        if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.systems.HsSuperShield.fill(ship)
    }

    fun popShieldLayer() {
        if (activeShields == 0)
            return

        activeShields--

        // The shield skill is trained from Ship.skillEvents (event 8), which
        // Ship.damage raises when a bubble is lost; see Ship.checkSkills.
    }

    override fun increasePower() {
        if (isPowerLocked)
            return

        setSystemPower(selectedShieldBars * 2 + 2)
        targetPower = powerSelected
    }

    override fun decreasePower() {
        if (isPowerLocked)
            return

        // Clamp the power at 0, in case we have an odd number of power bars.
        setSystemPower((selectedShieldBars * 2 - 2).coerceAtLeast(0))
        targetPower = powerSelected
    }

    override fun updateCachedSelectedPower() {
        super.updateCachedSelectedPower()

        // Shield bars are only ever selected in whole bubbles. The cached
        // demand can still end up odd - damage clamping the allocation, or
        // the accounting around a Zoltan bar arriving or leaving - and an unpaired bar would keep drawing power while
        // doing nothing, since half a bubble primes nothing. Round down to
        // the whole-bubble count.
        // (ShipSystem::CheckForRepower1 0x63ac40 leaves the odd total a battery or Zoltan loss produced as it is.)
        // A Zoltan bar that came on top of an even reactor share is the odd one, and natively it stays (SetBonusPower
        // 0x63b180 leaves the reactor power alone while it fits).
        // A script's IncreasePower or ForceIncreasePower takes a whole step whatever the amount (Shields::ForceIncreasePower
        // 0x630940: 2 bars from an even total, 1 from an odd one, as in Hyperspace), so it never makes an even
        // total odd; the odd total a script's ForceDecreasePower leaves stays. A reactor total left odd by a bonus bar
        // leaving is rounded down (in Hyperspace 7 bars become 6 at the next frame).
        // An ion hit is not a cap: ShipSystem::IonDamage (0x63d830) takes its bars one at a time (ForceDecreasePower), so
        // the odd bar it leaves stays powered until the lock ends and CheckForRepower1 climbs back (in Hyperspace:
        // shields 8 hit by one ion run 7, by three run 5, and are back on 8 when the lock is over).
        // The Zoltan bars always count (GetEffectivePower 0x63b750 adds iBonusPower), so the rounding never goes below them.
        val ionOdd = ionPowerLimit != null && powerSelected == undamagedEnergy
        if (powerSelected.mod(2) == 1 && powerSelected != keptPowerAfterLoss && bonusOnTop == 0 && powerSelected != hsScriptPower && !ionOdd &&
            powerSelected > forcedPower)
            powerSelected -= 1
    }

    /** The odd total a Hyperspace script set ([MainSystem.hsSetPower]), kept as it is; -1 for none. */
    internal var hsScriptPower = -1

    /**
     * CheckForRepower1 (0x63ac40) repowers shields with a step of 1 from an odd total and 2 from an even one, and
     * stops when the room under the cap is smaller than the step. With an odd cap (a damaged level) it therefore
     * stops one short, at the last even total, and never takes the bar that would sit idle.
     */
    override fun repowerReach(requested: Int): Int {
        if (requested >= undamagedEnergy && undamagedEnergy % 2 == 1)
            return (undamagedEnergy - 1).coerceAtLeast(0)
        return requested
    }

    /**
     * Shields::ForceIncreasePower (1.6.14 0x630940, vtable +0x88; 1.6.9 0x60afb0), which CheckForRepower1 calls
     * instead of the default one bar, ignores the amount and asks PowerManager::IncreasePower (0x647760) for a whole
     * step: 2 bars from an even total (GetEffectivePower 0x63b750), 1 from an odd one, all or none. A climb from an even
     * total with one bar free therefore gets nothing, and CheckForRepower1 makes what the shields have the player's
     * power (in Hyperspace shields that a bonus bar displaced stay on 0 bars with one reactor bar free). A step
     * of 2 from just under an odd goal ends one bar above it, as natively.
     */
    override fun repowerClimb(reachable: Int): Int {
        val free = powerAvailable
        var total = powerSelected
        while (total < reachable) {
            val step = if (total % 2 == 0) 2 else 1
            if (total + step > free) break
            total += step
        }
        return total
    }

    override fun getPowerBarSpacing(powerLevel: Int): Int {
        // Group the power bars into pairs
        if (powerLevel.mod(2) == 1) {
            return 6
        }
        return 2
    }

    override fun dealDamage(damage: Int, ionDamage: Int) {
        super.dealDamage(damage, ionDamage)

        // Native 1.6.9 and 1.6.14 keep the active layers after ion damage until Shields::OnLoop;
        // only physical damage takes the excess layers off here.
        if (damage != 0 && activeShields > selectedShieldBars) {
            activeShields = selectedShieldBars
            // the loss Shields::OnLoop would see: the last layer gone plays shieldsDown
            if (activeShields == 0) playShieldsDown()
        }
    }

    override fun drawManningIcon(g: Graphics, x: Int, y: Int) {
        drawManningSkillIcon(x, y, getSkillLevel(Skill.SHIELDS))
    }

    override fun saveSystem(elem: Element, refs: ObjectRefs) {
        SaveUtil.addAttrInt(elem, "active", activeShields)
        SaveUtil.addTagFloat(elem, "rechargeTimer", rechargeTimer, 0f)
        SaveUtil.addTagBoolIfTrue(elem, "discharging", discharging)
    }

    override fun loadSystem(elem: Element, refs: RefLoader) {
        activeShields = SaveUtil.getAttrInt(elem, "active")
        rechargeTimer = SaveUtil.getOptionalTagFloat(elem, "rechargeTimer") ?: 0f
        discharging = SaveUtil.getOptionalTagBool(elem, "discharging") ?: false
    }

    companion object {
        val INFO: SystemInfo = ShieldsInfo
        val SKILL_BONUSES = listOf(10, 20, 30)
    }
}

private object ShieldsInfo : SystemInfo("shields") {
    override val canBeManned: Boolean get() = true

    override fun create(blueprint: SystemBlueprint) = Shields(blueprint)

    override fun getLevelName(level: Int, translator: Translator): String {
        return when (level) {
            0, 2, 4, 6 -> ""
            1 -> translator["shields_0"]
            3 -> translator["shields_1"]
            5 -> translator["shields_2"]
            7 -> translator["shields_3"]
            else -> if (level > 7 && level % 2 == 1) translator["shields_${level / 2}"] else if (level > 7) "" else "INVALID LEVEL ${level + 1}" // HS over 8 levels (in the original: level 10 "Five Shield Barriers")
        }
    }
}
