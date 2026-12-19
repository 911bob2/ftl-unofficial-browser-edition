package xyz.znix.xftl.utils

import xyz.znix.xftl.systems.MainSystem
import kotlin.math.min

/**
 * This class is responsible for managing the power to weapons-like systems,
 * namely weapons and drones (and it's also usable for mods).
 *
 * These weapons/drones/whatever are referred to as 'items' here.
 */
class WeaponPowerManager(
    private val system: MainSystem,
    private val items: ItemAccess,
    /**
     * Weapons only: an item that lost some of its Zoltan power while on is
     * switched off and queued for one re-power attempt, see [update].
     */
    private val requeueOnLostForcedPower: Boolean = false
) {
    /**
     * The amount of Zoltan power each item receives.
     *
     * This is effectively just for caching, as it can be found purely
     * from the current [forcedPower] value, and iterating through
     * all the weapons.
     */
    private val forcedPower: IntArray = IntArray(items.count)

    /** Items to try powering on again at the next [update]. Not saved. */
    private val repowerQueue = BooleanArray(items.count)

    /**
     * Shows how much power the currently-powered items are using.
     *
     * This should match [MainSystem.powerSelected], except when weapons are being
     * turned on and off, hence why this is only used for power management.
     */
    val currentPower: Int
        get() {
            // Only add up the non-forced power, so we don't have to account
            // for power that's put into powered-off weapons.
            var reactorPower = 0
            for (slot in forcedPower.indices) {
                if (items.isItemPowered(slot))
                    reactorPower += items.getItemPowerDraw(slot) - forcedPower[slot]
            }

            // And add the forced power back on at the end.
            return (reactorPower + hsBarOffset).coerceAtLeast(0) + system.forcedPower
        }

    /**
     * WeaponSystem::iStartingBatteryPower (+0x20c): battery bars a script forced (ForceBatteryPower 0x635630) that
     * PowerWeapon (0x636230) spends before the reactor. Only Hyperspace scripts set it. Not saved.
     */
    var hsBatteryPool: Int = 0

    /**
     * The native system's reactor bars minus the ones its powered items account for here. Natively the bar count
     * (powerState.first) and the powered flags are separate: a weapon powered from [hsBatteryPool] holds no bar
     * (negative), and [hsRemoveBatteryPower] can take a weapon's bars from the battery, leaving its reactor bars
     * with the system (positive); a destroyed ship's items go off with their bars kept ([shipDestroyed]). Zero unless
     * a script used the battery calls or the ship is destroyed. Not saved.
     */
    var hsBarOffset: Int = 0
        private set

    /** The native powerState.first: the reactor bars this system holds. */
    private val reactorBars: Int get() = currentPower - system.forcedPower

    /** Hyperspace: powerState.first written by a script. */
    fun hsWriteBars(bars: Int) { hsBarOffset += bars - reactorBars }


    /**
     * Update the powered weapons, to accommodate the system's new power state.
     */
    fun powerStateChanged() {
        // Work out how the Zoltan power is split over the items. Natively the
        // bonus is handed out in item order, each item taking up to its cost
        // (WeaponSystem per-frame hook 0x6363a0).
        val previousForced = forcedPower.copyOf()
        forcedPower.fill(0)
        var remainingForcedPower = system.forcedPower
        for (slot in forcedPower.indices) {
            if (!items.hasItem(slot))
                continue
            val powerDraw = items.getItemPowerDraw(slot)

            forcedPower[slot] = remainingForcedPower.coerceAtMost(powerDraw)

            // Multiverse adds 'battery' weapons, which use a negative amount
            // of power, which powers the next weapon in the list.
            // This mostly 'just works', but we need to make sure we don't
            // stop the loop as soon as we run out of zoltan power - otherwise
            // battery weapons in any slot other than the first (assuming no
            // Zoltans in the room) wouldn't do anything, as this check would
            // always be skipped.
            remainingForcedPower -= forcedPower[slot]
        }

        // A powered weapon whose Zoltan share shrank is switched off, handing
        // back the reactor power it held, and queued so that [update] tries to
        // power it again (0x6363a0 sets the +0x210 repower bit). Without this
        // some other, later, weapon would be the one to go dark.
        if (requeueOnLostForcedPower) {
            for (slot in forcedPower.indices) {
                if (items.hasItem(slot) && items.isItemPowered(slot) && forcedPower[slot] < previousForced[slot]) {
                    items.setItemPowered(slot, false)
                    repowerQueue[slot] = true
                }
            }
        }

        // Turn on any items that are fully powered by Zoltans.
        // These ones can't be powered off by the player.
        for (slot in forcedPower.indices) {
            if (!items.hasItem(slot))
                continue
            if (forcedPower[slot] != items.getItemPowerDraw(slot))
                continue

            // Items fully covered by Zoltan power stay on even while the
            // system is ionised: the per-frame hook powers them with the force
            // flag, and only the ion's own power decrease (0x635980) can
            // briefly switch one off. The ion lock only stops the player and
            // AI powering weapons from the reactor (0x637190).
            items.setItemPowered(slot, true)
        }

        // The items are arranged in order of priority, so turn the last ones off if possible.
        // WeaponSystem::CheckMaxPower (0x637540) / DroneSystem::CheckMaxPower (0x639fd0): from the last item, each
        // one goes off with its own bars while the power is over the maximum; bars held without an item
        // ([hsBarOffset]) are cut only after that, by ShipSystem's clamp (0x63b430).
        for (slot in items.count - 1 downTo 0) {
            if (!items.isItemPowered(slot))
                continue

            if (system.powerSupplied >= currentPower)
                break

            // Force-turn-off the item, even if we have ion damage.
            // This is required since otherwise we could end up powering
            // more items than we're allowed to, for example if
            // we took damage while ion-locked.
            items.setItemPowered(slot, false)
        }

        if (hsBarOffset > 0 && system.powerSupplied < currentPower)
            hsBarOffset = (hsBarOffset - (currentPower - system.powerSupplied)).coerceAtLeast(0)

        // If the system has too much power - more than the items are
        // using - then get rid of that excess.
        if (system.powerSupplied != currentPower) {
            items.setSystemPower(currentPower)
        }
    }

    /**
     * The step of WeaponSystem::OnLoop's bonus pass (0x637190 calls 0x6363a0) that powers an item which is off when its
     * share of the bonus bars covers its whole cost, always so for a 0-power weapon (PowerWeapon 0x636230 with the force
     * flag). [powerStateChanged] does this with the rest of the pass; this alone takes no bars and changes no other item.
     */
    fun powerCoveredItems() {
        forcedPower.fill(0)
        var remainingForcedPower = system.forcedPower
        for (slot in forcedPower.indices) {
            if (!items.hasItem(slot))
                continue
            val powerDraw = items.getItemPowerDraw(slot)
            forcedPower[slot] = remainingForcedPower.coerceAtMost(powerDraw)
            remainingForcedPower -= forcedPower[slot]
            if (forcedPower[slot] == powerDraw && !items.isItemPowered(slot))
                items.setItemPowered(slot, true)
        }
    }

    /**
     * WeaponSystem::OnLoop (0x637190): the weapons queued by [powerStateChanged]
     * get exactly one chance to power on again - unless the system is locked
     * by then - and the queue is emptied either way.
     */
    fun update() {
        for (slot in repowerQueue.indices) {
            if (!repowerQueue[slot])
                continue
            repowerQueue[slot] = false

            if (!items.hasItem(slot) || items.isItemPowered(slot) || system.isPowerLocked)
                continue
            setItemPower(slot, true)
        }
    }

    fun increasePower() {
        if (system.isPowerLocked)
            return

        for (slot in 0 until items.count) {
            if (items.isItemPowered(slot) || !items.hasItem(slot))
                continue

            val powerRequired = items.getItemPowerDraw(slot) - forcedPower[slot]
            if (powerRequired > system.powerUnused)
                continue

            setItemPower(slot, true)
            return
        }
    }

    fun decreasePower() {
        if (system.isPowerLocked)
            return

        for (slot in items.count - 1 downTo 0) {
            if (!items.isItemPowered(slot))
                continue

            // Purely Zoltan-powered, can't disable manually.
            if (forcedPower[slot] == items.getItemPowerDraw(slot) && items.getOwnBonusPower(slot) == 0)
                continue

            setItemPower(slot, false)
            return
        }
    }

    /**
     * Turns an item on or off, as requested by the player or AI.
     *
     * Returns true if successful.
     */
    fun setItemPower(slot: Int, newPower: Boolean): Boolean {
        if (!items.hasItem(slot))
            return false

        if (items.isItemPowered(slot) == newPower)
            return true

        // Can't power weapons on or off with ion damage.
        if (system.isPowerLocked)
            return false

        val powerDraw = items.getItemPowerDraw(slot)

        // Purely Zoltan-powered, can't disable manually. Except where the item's own crew drone body gives part of the
        // cover: DroneSystem::DePowerDrone (1.6.9 0x611630) always succeeds and UpdateBonusPower (0x612f80) powers
        // again only a drone the bonus still fully covers, and the body's bonus ends with its drone (Functional), so the
        // original's off switch holds for a drone powered by its own body (Multiverse's DIRECTOR and MANNING_ENEMY
        // stay off).
        val nonZoltanPower = powerDraw - forcedPower[slot]
        if (!newPower && nonZoltanPower == 0 && items.getOwnBonusPower(slot) == 0)
            return false

        if (newPower) {
            // PowerWeapon (0x636230) with script battery bars in play: the weapon must fit under the system's
            // maximum beside the reactor bars already held, and the pool pays first (all of it when it is short).
            var fromPool = 0
            if (hsBatteryPool > 0 || hsBarOffset != 0) {
                if (nonZoltanPower > system.undamagedEnergy - reactorBars)
                    return false
                fromPool = min(hsBatteryPool, nonZoltanPower)
                hsBatteryPool = if (hsBatteryPool >= nonZoltanPower) hsBatteryPool - nonZoltanPower else 0
                hsBarOffset -= fromPool
            }

            // Try to increase the system power to accommodate this weapon.
            // This increase will be instantly reverted by powerStateChanged,
            // as the weapon isn't actually turned on yet, but it lets us
            // check if we have the available power or not.
            if (fromPool < nonZoltanPower && !items.setSystemPower(currentPower + nonZoltanPower)) {
                hsBarOffset += fromPool
                return false
            }
        }

        if (!newPower)
            repowerQueue[slot] = false

        items.setItemPowered(slot, newPower)
        items.setSystemPower(currentPower)
        return true
    }

    /**
     * WeaponSystem::RemoveBatteryPower (0x636660), for the [battery] bars a script forced on this system: from the
     * last powered item, take at least one bar (each item's own bars, the battery's first, then the reactor's;
     * PowerManager 0x6476c0), switching the item off, then power again, from the last one, every item that was on
     * before ([setItemPower]: the pool, then the reactor). Returns the battery bars left.
     */
    fun hsRemoveBatteryPower(battery: Int): Int {
        val wasOn = BooleanArray(items.count) { items.isItemPowered(it) }
        var need = 1
        var left = battery
        for (slot in items.count - 1 downTo 0) {
            if (!items.isItemPowered(slot))
                continue
            val cost = items.getItemPowerDraw(slot) - forcedPower[slot]
            need -= cost
            var fromBattery = 0
            var fromReactor = 0
            var failed = false
            for (bar in 0 until cost) {
                when {
                    left > 0 -> { left--; fromBattery++ }
                    reactorBars - fromReactor > 0 -> fromReactor++
                    else -> { failed = true; break }
                }
            }
            if (failed) {
                // The bars taken so far are gone, the item stays on.
                hsBarOffset -= fromReactor
                if (need > 0) continue else break
            }
            // Switching it off here gives back all its bars; natively only the reactor ones went.
            items.setItemPowered(slot, false)
            hsBarOffset += fromBattery
            if (need < 1)
                break
        }
        if (system.powerSupplied != currentPower)
            items.setSystemPower(currentPower)
        for (slot in items.count - 1 downTo 0) {
            if (wasOn[slot] && !items.isItemPowered(slot))
                setItemPower(slot, true)
        }
        return left
    }

    /**
     * WeaponSystem::ShipDestroyed (1.6.9 0x60f670: every ProjectileFactory::SetPowered(false)) and
     * DroneSystem::ShipDestroyed (0x611590: every drone's powered flag cleared, a deployed one stays out), which
     * ShipManager::OnLoop (1.6.9 0x4a05b0) calls every frame the hull is below 1: each item goes off but the system keeps
     * its bars (powerState.first), so the enemy window still shows them (as in Hyperspace: the
     * weapons' and drones' bars kept, every weapon and drone unpowered).
     */
    fun shipDestroyed() {
        for (slot in 0 until items.count) {
            if (!items.isItemPowered(slot))
                continue
            hsBarOffset += items.getItemPowerDraw(slot) - forcedPower[slot]
            repowerQueue[slot] = false
            items.setItemPowered(slot, false)
        }
    }

    /**
     * After a save is loaded. ShipManager::ImportShip (0x4b3ce6) restores every other system's saved power, but not
     * the weapons' or drones' (system ids 3 and 4 skip that IncreasePower loop): their bars come only from powering
     * each saved-powered item again (PowerWeapon force=1; the saved battery bars, given back by ForceBatteryPower as
     * the pool, pay first). So held bars are not kept, the browser's battery source already holds the battery bars,
     * and the system holds what its powered items need.
     */
    fun afterSaveLoad() {
        hsBarOffset = 0
        hsBatteryPool = 0
        if (system.powerSupplied != currentPower)
            items.setSystemPower(currentPower)
    }

    /**
     * Get the amount of Zoltan (or similar) power being forced into
     * a weapon, which can't be disabled.
     */
    fun getForcedPower(slot: Int): Int {
        return forcedPower[slot]
    }

    /**
     * Interface for reading and setting the power state of items.
     */
    interface ItemAccess {
        /**
         * Returns the maximum possible number of items in this system.
         */
        val count: Int

        /**
         * Returns true if there's an item in the given slot.
         */
        fun hasItem(slot: Int): Boolean

        /**
         * Get the power draw of an item in a given slot, or 0 if there isn't one.
         */
        fun getItemPowerDraw(slot: Int): Int

        /**
         * Check if an item is turned on, or false if that item doesn't exist.
         */
        fun isItemPowered(slot: Int): Boolean

        /**
         * Turns an item on/off, does nothing if that item isn't there.
         *
         * This is a no-op if the item is already powered as specified.
         */
        fun setItemPowered(slot: Int, powered: Boolean)

        /**
         * Calls [MainSystem.setSystemPower]
         */
        fun setSystemPower(level: Int): Boolean

        /** The bonus power the item's own crew drone body gives this system (drones), 0 for other items. */
        fun getOwnBonusPower(slot: Int): Int = 0
    }
}
