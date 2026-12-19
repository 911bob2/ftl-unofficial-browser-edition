package xyz.znix.xftl.systems

import org.jdom2.Element
import xyz.znix.xftl.*
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.game.*
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.savegame.ObjectRefs
import xyz.znix.xftl.savegame.RefLoader
import xyz.znix.xftl.savegame.SaveUtil
import xyz.znix.xftl.sys.Input

class BackupBattery(blueprint: SystemBlueprint) : SubSystem(blueprint) {
    override val sortingType: SortingType get() = SortingType.BATTERY

    var timeRemaining: Float? = null
        private set

    /**
     * The amount of power this system contributes to the ship's reactor.
     */
    val contributedPower: Int
        get() = when (timeRemaining) {
            null -> 0
            else -> undamagedEnergy * 2
        }

    /**
     * The battery's start (1.6.14 0x62e410) locks it with LockSystem(-1) until it stops, like an active cloak: GetLocked
     * (0x63bc00) is true while it runs, so its box takes no key or click (BatteryBox::KeyDown 0x4bc260, MouseClick 0x4bc1b0)
     * and keeps its selection, its room icon blinks blue (ShipSystem::OnRender 0x63a310) and its power bars get the white
     * lock box and padlock (0x63c310: lock count -1). An ion hit overwrites the lock (dealDamage). A script's write of
     * bTurnedOn does not lock it.
     */
    override val holdsPermanentLock: Boolean get() = runLock && timeRemaining != null

    /** The start's LockSystem(-1) stands (until the stop's AddLock or the jump's LockSystem(0)). */
    private var runLock = false

    override val hasWhiteLockingBox: Boolean get() = hasPermanentLock

    override fun update(dt: Float) {
        // The power as the frame starts: the original lifts a safe place's locks (ShipManager::SetSafe) after the ships'
        // loops and gives an ion's power back in the loop after that, where the engine does both before this one.
        val poweredBefore = undamagedEnergy > 0
        super.update(dt)

        if (timeRemaining != null) {
            // BatterySystem::OnLoop (1.6.14 0x62e750) stops a battery that no longer functions (0x63a960: its power is
            // gone, broken or taken by an ion hit) or is under a hacking pulse, as at its end (native Hyperspace: a
            // level 1 battery hit by an ion is off the next frame, in a safe place too).
            if (!poweredBefore || !functioning || isHackActive) {
                timeRemaining = 0f
            }

            val newTime = timeRemaining!! - dt
            timeRemaining = newTime.coerceAtLeast(0f)

            if (newTime <= 0f) {
                timeRemaining = null
                enterCooldown()
            }
        }
    }

    private fun enterCooldown() {
        // The battery's stop (0x62e410): AddLock(4 x BATTERY_BOOSTER value,
        // or 4 without it), i.e. 20 s, or 10 s with the 0.5 booster, and the
        // batteryStop sound.
        val booster = if (ship.hasAugment(AugmentBlueprint.BATTERY_CHARGER))
            ship.getAugmentValue(AugmentBlueprint.BATTERY_CHARGER) else 1f
        runLock = false
        addLockUnits((booster * 4f).toInt())
        ship.sys.sounds.getSampleOrWarn("batteryStop")?.play()

        // Update all the systems, to pull power from them as required.
        for (system in ship.systems) {
            system.powerStateChanged()
        }
    }

    // BatterySystem::Jump (0x62e1d0): an active battery stops the way it does when it runs out, then
    // LockSystem(0) clears any lock, so the battery is off and ready at the next beacon.
    override fun onJump() {
        super.onJump()
        if (timeRemaining != null) {
            timeRemaining = null
            enterCooldown()
        }
        runLock = false
        lockUnits(0)
        for (system in ship.systems) {
            system.powerStateChanged()
        }
    }

    /** Hyperspace: BatterySystem::bTurnedOn written by a script. */
    fun hsWriteTurnedOn(on: Boolean) {
        timeRemaining = if (on) (timeRemaining ?: Float.MAX_VALUE) else null
        for (system in ship.systems) system.powerStateChanged()
    }

    /**
     * The battery's start (1.6.14 0x62e410 with start 1, force 0), which the enemy's ShipAI::OnLoop (0x625c50) calls every
     * frame of a fight: nothing while the battery is locked (GetLocked 0x63bc00: an ion's lock, its own LockSystem(-1)
     * while it runs, a hacking pulse). One that functions (vtable + 0x2c, 0x63a960: it has power) is turned on: the
     * batteryStart sound and event 11 only when it was off, then LockSystem(-1) and the 30 s timer from the start again.
     * So a running battery whose lock an ion hit overwrote (IonDamage 0x63d830) starts its 30 s again, locked again, at
     * the first call after the ion wears off (in Hyperspace an enemy's level 2 battery stays on through the ion, is
     * locked again 5 s after the hit and goes off 30 s after that). One that does not function stays off, a running one stopped as
     * at its end (the batteryStop sound and AddLock(4)). The box's key and click call it only while its button is
     * active ([buttonActive]; so in Hyperspace the player's key after the ion leaves the first 30 s as they were).
     */
    fun startBattery() {
        if (boxLocked || isHackActive)
            return
        if (!functioning) {
            if (timeRemaining != null) {
                timeRemaining = null
                enterCooldown()
            }
            return
        }

        if (timeRemaining == null) {
            ship.sys.sounds.getSampleOrWarn("batteryStart")?.play()
            BatteryEnergySource.startFlash()
        }
        timeRemaining = DURATION
        runLock = true
        permanentLockOverridden = false
    }

    /** ShipSystem::Functioning (vtable + 0x2c, 0x63a960) for the battery: it has power (GetEffectivePower above 0). */
    val functioning: Boolean get() = effectivePower > 0

    /**
     * BatteryBox's button is active (BatteryBox::OnRender 0x4bb860: SetActive of 0x62e6e0, neither locked nor on, and
     * Functioning): its key (BatteryBox::KeyDown 0x4bc260) and click (MouseClick 0x4bc1b0) start the battery only then,
     * so the player never restarts a running battery, whose button stays off until it stops.
     */
    val buttonActive: Boolean get() = !boxLocked && !isHackActive && timeRemaining == null && functioning

    override fun makeExtraButtons(powerPos: IPoint): List<Button> {
        return listOf(BatteryButton(powerPos))
    }

    override fun hotkeyPressed(key: Hotkey) {
        super.hotkeyPressed(key)

        if (key.id == VanillaHotkeys.SYS_ACTION_BATTERY && buttonActive) {
            startBattery()
        }
    }

    override fun saveSystem(elem: Element, refs: ObjectRefs) {
        SaveUtil.addAttrFloat(elem, "timeRemaining", timeRemaining)
    }

    override fun loadSystem(elem: Element, refs: RefLoader) {
        timeRemaining = SaveUtil.getAttrFloatOrNull(elem, "timeRemaining")
        runLock = timeRemaining != null
    }

    // BatteryBox's constructor (1.6.14 0x4b86d0) places the cloaking-style button at (36, -50) from the box like
    // CloakingBox, then moves it by (-1, +1); the base (button_battery3_base) is drawn at the button.
    // BatteryBox's constructor (0x4b86d0): the picture at (-1, 1) from buttonOffset, the hit box at (9, 22) 20 x 43
    private inner class BatteryButton(powerPos: IPoint) :
        SystemPowerButton(ship.sys, 3, powerPos, ConstPoint(-1, 1), ConstPoint(0, -2)) {

        // The battery base image is slightly different to properly fit the square subsystem icon.
        override val base = game.getImg("img/systemUI/button_battery3_base.png")

        override val timeRemaining: Float? get() = this@BackupBattery.timeRemaining
        override val duration: Float get() = DURATION
        override val isOff: Boolean get() = ionTimer != 0f || isHackActive || !functioning

        override fun click(button: Int) {
            if (button != Input.MOUSE_LEFT_BUTTON)
                return

            if (disabled || !buttonActive)
                return

            startBattery()
        }
    }

    companion object {
        val INFO: SystemInfo = BatteryInfo

        const val DURATION: Float = 30f
    }
}

private object BatteryInfo : SystemInfo("battery") {
    override val canBeManned: Boolean get() = false
    override val isSubSystem: Boolean get() = true

    override fun create(blueprint: SystemBlueprint): AbstractSystem = BackupBattery(blueprint)

    override fun getLevelName(level: Int, translator: Translator): String {
        val power = 2 * (level + 1)
        return translator["battery_power"].replaceArg(power)
    }
}

object BatteryEnergySource : EnergySource {
    override val serialisationId: String get() = "battery"

    override fun adjustShipPower(ship: Ship, power: MutableMap<EnergySource, Int>) {
        val battery = ship.backupBattery ?: return

        when {
            battery.isHackActive -> {
                power[ReactorEnergySource] = power[ReactorEnergySource]!! - 2
            }

            else -> {
                power[BatteryEnergySource] = battery.contributedPower
            }
        }
    }

    override fun getSystemPower(system: MainSystem): Int {
        return 0
    }

    override fun drawSystemPowerBar(g: Graphics, system: AbstractSystem, x: Int, y: Int, width: Int, height: Int) {
        if (system.isHackActive || system.isIonised) {
            ReactorEnergySource.drawSystemPowerBar(g, system, x, y, width, height)
            return
        }

        drawBar(g, x, y, width, height, Constants.SYS_ENERGY_BATTERY_OUTLINE)
    }

    /**
     * SystemControl::RenderPowerBar (1.6.9 0x4bb6a0): an unused battery bar is GetPowerBars' "tiny" piece (inset 2 px:
     * 24 x 3 of a 28 x 7 bar, 0x4b9ca0) in the power green, and the "empty" outline in (230, 110, 30) (0x3f66e6e7,
     * 0x3edcdcdd, 0x3df0f0f1; Hyperspace's borderColour).
     */
    override fun drawReactorPowerBar(g: Graphics, x: Int, y: Int, width: Int, height: Int) =
        drawBar(g, x, y, width, height, REACTOR_OUTLINE, if (flashWhite) xyz.znix.xftl.rendering.Colour.white else Constants.SYS_ENERGY_ACTIVE)

    private fun drawBar(g: Graphics, x: Int, y: Int, width: Int, height: Int, outline: xyz.znix.xftl.rendering.Colour,
                        fill: xyz.znix.xftl.rendering.Colour = Constants.SYS_ENERGY_ACTIVE) {
        g.colour = outline
        g.drawRect(x, y, width - 1, height - 1)

        g.colour = fill
        g.fillRect(x + 2, y + 2, width - 4, height - 4)
    }

    /**
     * SystemControl's flashBatteryPower (2 s, once) and flashTracker (0.66 s, looping), started together by event 11,
     * which turning a battery on posts (1.6.14 0x62e410, with the batteryStart sound); while the first runs, the
     * battery's reactor bars are white in the second half of each 0.66 s (RenderPowerBar; SystemControl constructor
     * 1.6.9 0x4b85b0). The trackers run on frame time, paused or not. Seconds since the start, or -1.
     */
    @JvmField var flashTime = -1f

    fun startFlash() { flashTime = 0f }

    fun advanceFlash(dt: Float) {
        if (flashTime < 0f) return
        flashTime += dt
        if (flashTime >= FLASH_DURATION) flashTime = -1f
    }

    val flashWhite: Boolean get() = flashTime >= 0f && flashTime % FLASH_CYCLE / FLASH_CYCLE > 0.5f

    const val FLASH_DURATION = 2f
    const val FLASH_CYCLE = 0.66f

    @JvmField val REACTOR_OUTLINE = xyz.znix.xftl.rendering.Colour(230, 110, 30)
}
