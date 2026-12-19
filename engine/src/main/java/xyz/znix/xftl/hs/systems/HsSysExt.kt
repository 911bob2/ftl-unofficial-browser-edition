// Ported from FTL-Hyperspace (GPL-3.0-or-later) 1b05a07 src/game/Ship/ShipSystems/System_Extend.h (ShipSystem_Extend)
// and src/game/Ship/CustomCrew.cpp (ShipManager::OnLoop resetting additionalPowerLoss; ShipSystem::CheckMaxPower /
// GetMaxPower adding it to iTempPowerLoss). FTL-Hyperspace is GPL-3.0-or-later; this engine is AGPL-3.0-or-later.
package xyz.znix.xftl.hs.systems

import xyz.znix.xftl.AbstractSystem
import xyz.znix.xftl.Ship
import xyz.znix.xftl.hs.lua.LuaApi
import xyz.znix.xftl.hs.lua.LuaTyped

/**
 * ShipSystem_Extend: `additionalPowerLoss` (power drain of HS crew and Lua scripts, restarted at zero every ship loop)
 * and the system box's `xOffset`. The engine takes [appliedLoss] off the system's levels next to the event loss
 * (AbstractSystem.undamagedEnergy); it follows [additionalPowerLoss] at each CheckMaxPower ([commit]).
 */
class HsSysExt(@JvmField val system: AbstractSystem) : LuaTyped {
    override val luaType: Int get() = LuaApi.T_ShipSystem_Extend

    @JvmField var additionalPowerLoss = 0
    @JvmField var xOffset = 0
    /** The loss in effect (iTempPowerLoss's additional part at the last CheckMaxPower). */
    @JvmField var appliedLoss = 0

    /**
     * iTempPowerLoss as the GetMaxPower hook (CustomCrew.cpp) sets it when read: the event loss plus the current
     * [additionalPowerLoss], at most the undamaged levels.
     */
    fun liveLoss(): Int {
        val s = system
        return (s.scriptedPowerLoss + additionalPowerLoss).coerceIn(0, (s.energyLevels - s.damagedEnergyLevels).coerceAtLeast(0))
    }

    /**
     * ShipSystem::CheckMaxPower (CustomCrew.cpp hook): the loss takes effect, capped at the undamaged levels. With
     * [repower] false only the power over the new maximum goes ([AbstractSystem.checkMaxPower], the original's
     * CheckMaxPower 0x63b430 that the hook calls); the every-frame loop ([commit]) climbs back with CheckForRepower.
     */
    fun checkMaxPower(repower: Boolean = true) {
        val s = system
        val cap = (s.energyLevels - s.damagedEnergyLevels - s.scriptedPowerLoss).coerceAtLeast(0)
        val loss = additionalPowerLoss.coerceIn(0, cap)
        if (loss != appliedLoss) {
            appliedLoss = loss
            if (repower) s.powerLimitChanged() else s.checkMaxPower()
        }
    }

    /** ShipSystem_Extend::usingDefaultOffset: false once a script wrote xOffset (the bar then skips the default wires). */
    @JvmField var usingDefaultOffset = true

    companion object {
        @JvmStatic
        fun of(s: AbstractSystem): HsSysExt = s.hsExt ?: HsSysExt(s).also { s.hsExt = it; it.xOffset = defaultOffset(xyz.znix.xftl.ai.nativeSystemId(s)) }

        /** System_Extend.cpp: the system box offset from the previous box, by system id. */
        @JvmStatic
        fun defaultOffset(id: Int): Int = when (id) {
            3, 4 -> 48
            14, 15, 10, 9, HsSystems.SYS_TEMPORAL, 12 -> 54
            8 -> 51
            else -> 36
        }

        /**
         * ShipManager::OnLoop (CustomCrew.cpp), after the original: every system's additionalPowerLoss restarts at
         * the crew's POWER_DRAIN in its room (hs.crew's HsPowerDrain, computed earlier in the same ship loop).
         */
        @JvmStatic
        fun resetLoop(ship: Ship) {
            for (s in ship.systems) {
                val drain = xyz.znix.xftl.hs.crew.HsPowerDrain.of(s)
                if (drain != 0) of(s).additionalPowerLoss = drain else s.hsExt?.additionalPowerLoss = 0
            }
        }

        /**
         * The OnLoop's tail over every system, before SHIP_LOOP (Hyperspace 1.23.2 CustomCrew.cpp ShipManager::OnLoop
         * hook: the virtual CheckMaxPower and ShipSystem::CheckForRepower for each system of vSystemList, every
         * frame): the crew's drain (scripts call CheckMaxPower themselves), then both checks. The engine also runs the
         * checks at the events that change their inputs (damage, repair, locks, power loss), as the original does;
         * this loop is what a script's raw write meets (a `healthState.first` write runs no AddDamage or
         * PartialRepair, as SWIG hands Lua the native pair; a `lastUserPower` write or ForceDecreasePower runs no
         * repower): in Hyperspace a system set whole by a script has its power back one frame
         * later. A climb the reactor refuses makes the reactor bars the player's power, so it does not climb again
         * when bars free up later (in the original: shields stay on 0 bars).
         */
        @JvmStatic
        fun commit(ship: Ship) {
            for (s in ship.systems) {
                s.hsExt?.checkMaxPower()
                if (s is xyz.znix.xftl.systems.MainSystem) checkPower(s)
            }
        }

        /**
         * ShipSystem::CheckMaxPower and CheckForRepower on [s], when they would change its power: power above what
         * the level less damage and power loss allows (GetMaxPower, 1.6.14 0x63c0c0, which an ion lock does not lower;
         * CheckMaxPower 0x63b430, the weapons' 0x637540 and the drones' 0x639fd0) goes; a system under the player's
         * power (lastUserPower +0x16c) climbs back. CheckForRepower (0x63db20) skips the weapons and drones (system
         * types 3 and 4); CheckForRepower1 (0x63ac40) skips a locked (iLockCount > 0 or -1) or hacked (iHackEffect > 1)
         * system and climbs only while the level has room. [MainSystem.powerLimitChanged] is that climb (with the
         * shields' own step, [xyz.znix.xftl.systems.Shields.repowerClimb]); with no room left and bonus or battery bars
         * in it, the player's power becomes the reactor bars (as in Hyperspace).
         */
        private fun checkPower(s: xyz.znix.xftl.systems.MainSystem) {
            if (s.nativeMaxPower < s.powerSelected) {
                s.powerLimitChanged()
                return
            }
            if (s is xyz.znix.xftl.systems.Weapons || s is xyz.znix.xftl.systems.Drones) return
            if (s.isIonised || s.hasPermanentLock || s.isHackActive) return
            if (s.powerSelected < s.targetPower) s.powerLimitChanged()
        }
    }
}
