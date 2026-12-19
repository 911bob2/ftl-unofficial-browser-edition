package xyz.znix.xftl.systems

import org.jdom2.Element
import xyz.znix.xftl.*
import xyz.znix.xftl.crew.Skill
import xyz.znix.xftl.game.ShipBlueprint
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.math.Point
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.savegame.ObjectRefs
import xyz.znix.xftl.savegame.RefLoader
import xyz.znix.xftl.savegame.SaveUtil
import xyz.znix.xftl.utils.WeaponPowerManager
import xyz.znix.xftl.weapons.AbstractWeaponInstance
import xyz.znix.xftl.weapons.BeamBlueprint
import xyz.znix.xftl.weapons.IRoomTargetingWeapon
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

class Weapons(blueprint: SystemBlueprint) : MainSystem(blueprint) {
    override val sortingType: SortingType get() = SortingType.WEAPONS

    val selectedTargets = TargetList()

    // Is autofire globally enabled for this ship's weapons? Toggled by the
    // autofire button / hotkey; individual weapons can override it (see
    // [AbstractWeaponInstance.autofireOverride]).
    var autofire: Boolean = false
        private set

    // Ship isn't set when constructed, and this reads the number of
    // hardpoints when it's constructed, so lazy-init it.
    val powerManager by lazy { WeaponPowerManager(this, WeaponPowerAccess(), requeueOnLostForcedPower = true) }

    override fun update(dt: Float) {
        super.update(dt)

        var chargeMult = when (ship.sys.debugFlags.fastWeaponCharge.set) {
            true -> 10f
            false -> 1f
        }

        // WeaponSystem::OnLoop (0x637190) scales every weapon's cooldown by
        // the manning bonus (0x603ac0) and keeps the charged fraction, which
        // is the same as dividing the charge rate by it - for draining too.
        val manningChargeSub = getBoostSkillLevel(Skill.WEAPONS)?.let { SKILL_BONUSES[it.ordinal] / 100f } ?: 0f
        chargeMult /= 1f - manningChargeSub

        // A hacking pulse drains the weapons at the normal charge speed
        // (ProjectileFactory::Update 0x40dc80); a negative charge time
        // tells the weapon so. The test is the weapon's iHackLevel above 1 (0x40dcf7), which WeaponSystem::OnLoop
        // (0x637277) has just set to bUnderAttack ? iHackEffect : 0: a script's SetHackingLevel(2) without a hacking
        // drone (or bUnderAttack) leaves the weapons charging.
        if (armamentHackLevel > 1) {
            chargeMult *= -1
        }

        val chargeTime = dt * chargeMult

        for (hp in ship.hardpoints) {
            val weapon = hp.weapon ?: continue
            weapon.bindToWeaponsSystem(this)
            var weaponChargeTime = chargeTime
            if (xyz.znix.xftl.hs.HS.luaActive) {
                // Hyperspace ProjectileFactory::SetCooldownModifier (InternalEvents.cpp): WEAPON_COOLDOWN_MOD may
                // replace this frame's modifier (1 - manning bonus); a pre-empt keeps the weapon's previous one.
                val base = 1f - manningChargeSub
                val m = xyz.znix.xftl.hs.weapons.HsWeaponsLua.cooldownMod(weapon, base, false)
                if (m != null) weapon.hsCooldownMod = m
                if (weapon.hsCooldownMod != base)
                    weaponChargeTime = chargeTime * base / weapon.hsCooldownMod.coerceAtLeast(1e-4f)
            }
            weapon.hsLuaHackLevel = null // WeaponSystem::OnLoop: SetHacked(the system's hack level) every frame
            // ProjectileFactory::SetHacked also sets the launcher's level (WeaponAnimation::SetHacked 0x460d60), before
            // the weapon's Update (0x63727d), which ends with the launcher's (WeaponAnimation::Update 0x4609e0). A ship
            // that has lost its hull stops them (ShipManager::OnLoop's SetHacked(0)). A zero-time loop runs neither.
            if (dt > 0f) weapon.hackSparks.setHacked(if (ship.nativeDestroyed) 0 else armamentHackLevel)
            weapon.update(dt, weaponChargeTime, !ship.opponentCloakActive)
            if (dt > 0f) weapon.hackSparks.update(dt)
            // without Hyperspace ProjectileFactory::Update takes one target of a volley leaving a frame
            weapon.browserTakeTarget()

            // WeaponSystem::OnLoop (1.6.14 0x637190), after the weapon's Update: a missile launcher is switched off once
            // the ship has no missile left and the volley's last shot is out (QueuedShots 0x40d110), before
            // SpendMissiles takes what this frame's last target set: the last missile still leaves.
            if (weapon.browserOutOfMissiles && weapon.isPowered)
                setWeaponPower(weapon, false)
            weapon.browserSpendMissiles()

            // Hyperspace WeaponSystem::OnLoop (after super): an enemy weapon past its <shotLimit> with nothing
            // left to fire is depowered.
            if (xyz.znix.xftl.hs.HS.active && !ship.isPlayerShip && weapon.isPowered && !weapon.isFiring &&
                xyz.znix.xftl.hs.weapons.HsWeapons.hitShotLimit(weapon))
                setWeaponPower(weapon, false)

            // Update the weapon slide
            val slideSpeed = dt * 2
            if (weapon.isPowered) {
                weapon.slide = (weapon.slide + slideSpeed).coerceAtMost(1f)
            } else {
                weapon.slide = (weapon.slide - slideSpeed).coerceAtLeast(0f)
            }
        }

        selectedTargets.update()

        powerManager.update()
    }

    override fun onJump() {
        super.onJump()

        // Targets do not survive travel to another beacon.
        selectedTargets.clear()
    }

    /**
     * ProjectileFactory::cooldownModifier, which WeaponSystem::OnLoop sets each frame: 1 minus the weapons manning
     * bonus, or what Hyperspace's WEAPON_COOLDOWN_MOD gave it.
     */
    fun cooldownModifier(weapon: AbstractWeaponInstance): Float {
        val manning = getBoostSkillLevel(Skill.WEAPONS)?.let { SKILL_BONUSES[it.ordinal] / 100f } ?: 0f
        return if (xyz.znix.xftl.hs.HS.luaActive && xyz.znix.xftl.hs.lua.HsLua.hasInt[xyz.znix.xftl.hs.lua.LuaApi.EV_WEAPON_COOLDOWN_MOD])
            weapon.hsCooldownMod else 1f - manning
    }

    /**
     * The height of a weapon box's charge bar when full, out of [full] pixels. The box frame (WeaponBox, 1.6.14
     * 0x00507590; the iPad box draws the same frame) is `full * cooldown.second / the longest cooldown.second of the
     * ship's weapons * cooldownModifier`, at least 1, where cooldown.second is the charge time scaled by the
     * modifier (ProjectileFactory::SetCooldownModifier). So a quicker weapon's frame, and its full bar, is shorter.
     */
    fun chargeBarHeight(weapon: AbstractWeaponInstance, full: Int): Int {
        val second = weapon.chargeTime * cooldownModifier(weapon)
        val longest = ship.hardpoints.mapNotNull { hp -> hp.weapon?.let { it.chargeTime * cooldownModifier(it) } }.maxOrNull() ?: second
        if (longest <= 0f) return 1
        return (second / longest * full * cooldownModifier(weapon)).toInt().coerceAtLeast(1)
    }

    /**
     * Is the weapon in the given hardpoint slot set to fire automatically
     * when charged?
     */
    fun isAutofire(slot: Int): Boolean {
        val weapon = ship.hardpoints.getOrNull(slot)?.weapon ?: return false
        return weapon.autofireOverride ?: autofire
    }

    fun toggleAutofire() {
        setAutofire(!autofire)
    }

    fun setAutofire(on: Boolean) {
        autofire = on
        for (hp in ship.hardpoints) hp.weapon?.autofireOverride = null
        ftl.browser.BrowserDebug.record("weapons", "autofire.toggle", "{\"enabled\":$on}")
    }

    /** Swap the existing instances: charge, shots in flight and aim remain owned by each weapon. */
    fun swapSlots(from: Int, to: Int): Boolean {
        val count = ship.weaponSlots ?: return false
        if (from !in 0 until count || to !in 0 until count || from == to || ship.hardpoints[from].weapon == null) return false
        val first = ship.hardpoints[from].weapon
        ship.hardpoints[from].weapon = ship.hardpoints[to].weapon
        ship.hardpoints[to].weapon = first
        selectedTargets.reindex()
        powerManager.powerStateChanged()
        ship.sys.shipUI.weaponSlotsChanged(from, to)
        ftl.browser.BrowserDebug.record("weapons", "slots.swap", "{\"from\":$from,\"to\":$to}")
        return true
    }

    /**
     * Reverses the effective autofire setting of one weapon slot, like
     * vanilla's ctrl + aim. If the new setting matches the ship's global one
     * the override is cleared, keeping the state tidy.
     */
    fun toggleAutofireSlot(slot: Int) {
        val weapon = ship.hardpoints.getOrNull(slot)?.weapon ?: return
        val effective = weapon.autofireOverride ?: autofire
        val newEffective = !effective
        weapon.autofireOverride = if (newEffective == autofire) null else newEffective
    }

    override fun drawBackground(g: Graphics) {
        clearChargeBars(this)
        for (shipHardpoint in ship.hardpoints) {
            val weapon = shipHardpoint.weapon ?: continue
            val hp = shipHardpoint.spec

            g.pushTransform()

            run {
                val anim = weapon.animation

                // Apply the slide
                translateSlide(g, hp, weapon)

                // We start in ship space - x and y are relative to the hull

                // Ship::shipImage's corner is where the mounts draw from, ahead of the mount's own rotation.
                g.translate(ship.hsHullShiftX.f, ship.hsHullShiftY.f)
                translateHardpoint(g, hp)

                // We are now in image space - any given XY value here will line up to the pixel
                // with the same XY on the launcher image.

                g.translate(-anim.mountPoint.x.f - weapon.hsMountShiftX, -anim.mountPoint.y.f - weapon.hsMountShiftY)

                weapon.renderOnShip(g, hp.mirror)

                queueEnemyChargeBar(g, this@Weapons, ship, weapon, hp.mirror)
            }

            g.popTransform()
        }
    }

    fun findHardpoint(weapon: AbstractWeaponInstance): Ship.Hardpoint {
        for (hp in ship.hardpoints) {
            if (hp.weapon == weapon)
                return hp
        }

        throw IllegalArgumentException("No matching hardpoint for weapon $weapon")
    }

    fun getWeaponForcedPower(slot: Int): Int {
        return powerManager.getForcedPower(slot)
    }

    fun getProjectileSpawnPos(weapon: AbstractWeaponInstance, firePoint: IPoint): IPoint =
        spawnPosAt(findHardpoint(weapon).spec, weapon, firePoint)

    override fun powerStateChanged() {
        super.powerStateChanged()

        // Don't adjust the power if the weapons haven't yet been loaded.
        if (ship.sys.isCurrentlyLoadingSave)
            return

        powerManager.powerStateChanged()
    }

    override fun increasePower() {
        powerManager.increasePower()
    }

    override fun decreasePower() {
        powerManager.decreasePower()
    }

    override fun drawManningIcon(g: Graphics, x: Int, y: Int) {
        drawManningSkillIcon(x, y, getSkillLevel(Skill.WEAPONS))
    }

    /**
     * Turns a weapon on or off.
     *
     * Returns true if successful.
     */
    fun setWeaponPower(weapon: AbstractWeaponInstance, newPower: Boolean): Boolean {
        val idx = ship.hardpoints.indexOfFirst { it.weapon == weapon }
        return powerManager.setItemPower(idx, newPower)
    }

    private fun onWeaponFired() {
        // ProjectileFactory::OnLoop (0x40f6a6) raises event 9 for the player's
        // ship once the last queued shot is out; see Ship.checkSkills.
        if (ship.isPlayerShip)
            ship.skillEvents.weapon++
    }

    // The weapons are all serialised individually by the ship, we only
    // have to serialise the selected targets (and autofire state).
    override fun saveSystem(elem: Element, refs: ObjectRefs) {
        elem.addContent(Element("autofire").setText(autofire.toString()))

        for ((slot, hp) in ship.hardpoints.withIndex()) {
            val override = hp.weapon?.autofireOverride ?: continue
            val overrideElem = Element("autofireOverride")
            overrideElem.setAttribute("slot", slot.toString())
            overrideElem.setText(override.toString())
            elem.addContent(overrideElem)
        }

        for (target in selectedTargets) {
            if (!refs.isRegistered(target.targetShip))
                continue
            val targetElem = Element("target")
            target.saveToXML(targetElem, refs)
            elem.addContent(targetElem)
        }
    }

    override fun loadSystem(elem: Element, refs: RefLoader) {
        val getWeapon: (Int) -> AbstractWeaponInstance = { ship.hardpoints[it].weapon!! }

        elem.getChildText("autofire")?.let { autofire = it.toBoolean() }

        for (overrideElem in elem.getChildren("autofireOverride")) {
            val slot = overrideElem.getAttributeValue("slot").toInt()
            val value = overrideElem.text.toBoolean()
            // Systems load before the hardpoint instances. Apply after all references exist.
            refs.addOnResolveFunction { ship.hardpoints.getOrNull(slot)?.weapon?.autofireOverride = value }
        }

        for (targetElem in elem.getChildren("target")) {
            SelectedTarget.loadFromXML(targetElem, refs, getWeapon) { target ->
                when (target) {
                    is SelectedTarget.RoomAim -> selectedTargets.targetRoom(target.weaponNumber, target.room, aimDraw = false)
                    is SelectedTarget.BeamAim -> selectedTargets.targetBeam(target.weaponNumber, target, aimDraw = false)
                }
            }
        }
    }

    inner class TargetList {
        /**
         * For a weapon that's aimed at a specific room (notably not beams),
         * target it onto a given room.
         */
        fun targetRoom(weaponId: Int, room: Room, aimDraw: Boolean = true) {
            val weapon = ship.hardpoints[weaponId].weapon!!
            check(weapon is IRoomTargetingWeapon)
            if (aimDraw && aimWhileLeaving(weaponId, weapon)) return

            targets[weaponId] = SelectedTarget.RoomAim(room, weapon, weaponId)
            weapon.asWeaponInstance().hsLastAim = targets[weaponId]
            // The aim is WeaponControl::Fire's ProjectileFactory::Fire (0x40d9a0): its entry angle draw, now and not when
            // the volley goes off ([aimDraw] false: an aim restored from a save).
            if (aimDraw) weapon.aimDraw()
        }

        fun targetBeam(weaponId: Int, beam: SelectedTarget.BeamAim, aimDraw: Boolean = true) {
            val weapon = ship.hardpoints[weaponId].weapon!!
            require(weapon == beam.weapon)
            if (aimDraw && aimWhileLeaving(weaponId, weapon)) return

            targets[weaponId] = beam
            beam.weapon.asWeaponInstance().hsLastAim = beam
            if (aimDraw) weapon.aimDraw()
        }

        /**
         * A player's aim while the weapon's volley is still leaving ([AbstractWeaponInstance.browserTargetsLeft], without
         * Hyperspace): WeaponControl::Fire (1.6.14 0x56bd40) sets the weapon's autofire from the click (the ship's
         * autofire, reversed by the modifier) and calls ProjectileFactory::Fire (0x40d9a0), which returns at once while
         * 0 < targets < NumTargetsRequired: no entry angle is drawn and the volley and lastTargets stay. The new aim is
         * dropped; afterwards autofire fires at the volley's aim again, and without autofire the weapon waits for one.
         */
        private fun aimWhileLeaving(weaponId: Int, weapon: AbstractWeaponInstance): Boolean {
            if (weapon.browserTargetsLeft <= 0) return false
            val kept = weapon.browserVolleyAim as? SelectedTarget
            if (isAutofire(weaponId) && kept != null && kept.weapon === weapon) {
                kept.weaponNumber = weaponId
                targets[weaponId] = kept
                weapon.hsLastAim = kept
            } else unTarget(weaponId)
            return true
        }

        /** Also ClearAiming: the weapon's lastTargets go too (in the original a manual shot leaves none). */
        fun unTarget(weaponId: Int) {
            targets.remove(weaponId)?.weapon?.asWeaponInstance()?.hsLastAim = null
        }

        fun reindex() {
            val previous = targets.values.toList()
            targets.clear()
            for (target in previous) {
                val index = ship.hardpoints.indexOfFirst { it.weapon === target.weapon }
                if (index < 0) continue
                target.weaponNumber = index
                targets[index] = target
            }
            beamAiming?.let { aim -> aim.weaponNumber = ship.hardpoints.indexOfFirst { it.weapon === aim.weapon } }
        }

        /**
         * Forget every target, e.g. when the ship jumps away.
         */
        fun clear() {
            targets.clear()
        }

        operator fun iterator(): MutableIterator<SelectedTarget> {
            return targets.values.iterator()
        }

        fun getTarget(weaponId: Int): SelectedTarget? {
            return targets[weaponId]
        }

        fun update() {
            // Un-target all unpowered weapons
            // WeaponControl::OnLoop (1.6.14 0x56c1a0, 1.6.9 0x553da0) clears an aim at a ship that is jumping away or
            // not hostile only when the weapon box's check (vtable +8) fails, which a powered weapon passes: it keeps
            // its aim at an escaping ship through the jump and fires at it (as in the original, a weapon that
            // charges after the jump started still fires its volley at the ship).
            val enemy = ship.sys.getEnemyOf(ship)
            selectedTargets.targets.values.removeIf {
                val drop = !it.weapon.isPowered || (it.targetShip !== ship && it.targetShip !== enemy)
                if (drop) it.weapon.asWeaponInstance().hsLastAim = null
                drop
            }
        }

        fun fireChargedWeapons() {
            val readyBefore = ship.hardpoints.mapNotNull { hp -> hp.weapon?.takeIf { isChargedGoal(it) } }
            var fired: MutableList<SelectedTarget>? = null

            for (tgt in this) {
                // There's some weapons (eg the charge laser) that will be ready
                // before they've finished firing when the fast weapon charge
                // debug flag is set. Thus block them here to avoid crashing.
                val weapon = tgt.weapon.asWeaponInstance()
                if (!weapon.isCharged || weapon.isFiring)
                    continue
                // ProjectileFactory::Update (1.6.14 0x40dc80) fires through its FireNextShot test (0x40cfa0: a charge,
                // powered, the missiles, fireWhenReady or autoFiring, a target) before the hack drain: no hack test,
                // so a weapon keeping a stored charge through a hacking pulse still fires at its target.
                if (!weapon.isPowered || !weapon.hasEnoughMissiles) continue
                // Hyperspace ProjectileFactory::FireNextShot: no new volley past the <shotLimit>.
                if (xyz.znix.xftl.hs.HS.active && xyz.znix.xftl.hs.weapons.HsWeapons.hitShotLimit(weapon)) continue

                if (fired == null)
                    fired = ArrayList()

                fired.add(tgt)
                ftl.browser.BrowserDebug.record("weapons", "weapon.fire", "{\"slot\":${tgt.weaponNumber},\"weapon\":${ftl.browser.BrowserDebug.quote(weapon.type.name)},\"autofire\":${isAutofire(tgt.weaponNumber)}}")

                when (tgt) {
                    is SelectedTarget.BeamAim -> tgt.beamWeapon.fire(tgt)
                    is SelectedTarget.RoomAim -> tgt.roomTargetingWeapon.fire { tgt.room }
                }
                weapon.browserVolleyAim = tgt

                this@Weapons.onWeaponFired()
            }

            fired?.forEach { tgt ->
                // Autofire remembers where this weapon was aimed so it can
                // fire here again when it recharges.
                if (!isAutofire(tgt.weaponNumber)) unTarget(tgt.weaponNumber)
                // Hyperspace ProjectileFactory::GetProjectile: ClearAiming once the shot limit is reached.
                else if (xyz.znix.xftl.hs.HS.active && xyz.znix.xftl.hs.weapons.HsWeapons.hitShotLimit(tgt.weapon.asWeaponInstance()))
                    unTarget(tgt.weaponNumber)
                // Ported from FTL-Hyperspace (GPL-3.0-or-later) 1b05a07 src/game/Gameplay/CustomWeapons.cpp
                // (ProjectileFactory::Fire): a player weapon with a negative cooldown (cooldown.second < 0, the
                // preemptive weapons) is untargeted once it has fired, autofire or not.
                else if (xyz.znix.xftl.hs.HS.active && ship.isPlayerShip && tgt.weapon.asWeaponInstance().chargeTime < 0f)
                    unTarget(tgt.weaponNumber)
            }

            // WeaponBox::OnLoop (0x509dd0): a player weapon that has just charged
            // to its goal plays weaponReady, unless it fired at its target instead.
            if (!ship.isPlayerShip)
                return
            val weapons = ship.hardpoints.mapNotNull { it.weapon }
            for (weapon in weapons) {
                val firedNow = fired?.any { it.weapon.asWeaponInstance() === weapon } == true
                if (weapon in readyBefore && weapon !in readyWeapons && !firedNow) {
                    ship.sys.sounds.getSampleOrWarn("weaponReady")?.play()
                    xyz.znix.xftl.game.GameHaptics.moment(xyz.znix.xftl.game.GameHaptics.WEAPON_CHARGED)
                }
                if (isChargedGoal(weapon)) readyWeapons.add(weapon) else readyWeapons.remove(weapon)
            }
            readyWeapons.retainAll(weapons.toSet())
        }

        /** The player's weapons that were charged to their goal last frame. */
        private val readyWeapons = HashSet<AbstractWeaponInstance>()

        // ProjectileFactory 0x40d000: powered, with every charge stored.
        private fun isChargedGoal(weapon: AbstractWeaponInstance): Boolean {
            val charges = weapon.extraCharges + if (weapon.isCurrentCharged) 1 else 0
            return weapon.isPowered && charges >= weapon.maxTotalCharges
        }

        private val targets = HashMap<Int, SelectedTarget>()

        // If the user is currently aiming a beam, this marks it so the ship being targeted
        // can draw it. It's a bit ugly, but keeps all the target-drawing stuff in one place.
        var beamAiming: SelectedTarget.BeamAim? = null

        /**
         * Will the beam being aimed fire repeatedly? That is the ship's autofire
         * setting reversed by the modifier (CombatControl +0xa8 XOR the
         * force_autofire key, see CombatControl::RenderTarget 0x578950).
         */
        val aimingAutofire: Boolean
            get() = ship.sys.shipUI.isAimingAutofire()
    }

    private inner class WeaponPowerAccess : WeaponPowerManager.ItemAccess {
        override val count: Int get() = ship.hardpoints.size

        override fun hasItem(slot: Int): Boolean {
            return ship.hardpoints[slot].weapon != null
        }

        override fun getItemPowerDraw(slot: Int): Int {
            return ship.hardpoints[slot].weapon?.type?.power ?: 0
        }

        override fun isItemPowered(slot: Int): Boolean {
            return ship.hardpoints[slot].weapon?.isPowered ?: false
        }

        override fun setItemPowered(slot: Int, powered: Boolean) {
            val weapon = ship.hardpoints[slot].weapon ?: return

            // If a weapon runs out of missiles, it turns off even if Zoltan-powered (PowerWeapon 0x636230 refuses it
            // only once its last shot is out).
            if (!weapon.browserOutOfMissiles) {
                weapon.forceSetPowered(powered)
            } else {
                weapon.forceSetPowered(false)
            }
        }

        override fun setSystemPower(level: Int): Boolean {
            return this@Weapons.setSystemPower(level)
        }
    }

    companion object {
        val INFO: SystemInfo = WeaponsInfo
        val SKILL_BONUSES = listOf(10, 15, 20)

        /**
         * The ship-space point [weapon]'s [firePoint] sits at when its launcher is drawn on mount [hp]: the factory's
         * fire location, WeaponAnimation::GetFireLocation (the mount's render point plus the rotated, mirrored fire
         * offset) plus localPosition (ProjectileFactory::Update 1.6.14 0x40dc80). An artillery's factory gets its mount
         * the same way as a weapon's (ShipManager::RenderWeapons 1.6.9 0x49a960: the mounts after the weapons').
         */
        fun spawnPosAt(hp: ShipBlueprint.ParsedHardpoint, weapon: AbstractWeaponInstance, firePoint: IPoint): IPoint {
            val anim = weapon.animation

            // Fly off-screen, so it jumps over to the target ship.

            // Find the exact position to start at.
            // Take the difference between the fire and mounting positions
            // on the animation. The latter, when converted into ship-space,
            // is equal to hp.position.
            val startPos = Point(0, 0)
            startPos += firePoint
            startPos += ConstPoint(weapon.hsFireShiftX, weapon.hsFireShiftY)
            startPos -= anim.mountPoint

            // Convert from hardpoint-space to ship-space.
            // This does everything that translateHardpoint does, but backwards
            // since matrix transforms (which the Slick operations in
            // translateHardpoint are) apply the last operation first.
            if (hp.mirror) {
                startPos.x *= -1
            }
            if (hp.rotate) {
                // To rotate counter-clockwise, set:
                // Y to X (so a right-hand line points up)
                // X to -Y (so an upwards line points left)
                val tmp = startPos.x
                startPos.x = -startPos.y
                startPos.y = tmp
            }
            startPos += hp.position

            return startPos
        }

        /**
         * WeaponAnimation::GetSlide (FTLGame.exe 0x460600, used by OnRender and RenderChargeBar): a launcher short of
         * fully slid out (the 0.5 s slide tracker, progress p) sits back from its mount against the mount's slide
         * direction by round((1 - p) * half), half being the launcher frame's size across that axis halved: the
         * frame height for up and down, the width for left and right, swapped on a rotated mount. A 23 px wide burst
         * laser on the Kestrel's rotated lower mount (slide down) sits 11 px in while off.
         */
        fun translateSlide(g: Graphics, hp: ShipBlueprint.ParsedHardpoint, weapon: AbstractWeaponInstance) {
            val dir = hp.slide ?: return
            val sheet = weapon.animation.sheet
            val vertical = dir.x == 0
            val across = if (vertical == hp.rotate) sheet.frameWidth else sheet.frameHeight
            // 0x007458d0 rounds half away from zero; the distance itself is never negative
            val dist = kotlin.math.floor((across / 2) * (1f - weapon.slide) + 0.5f)
            g.translate(-dir.x * dist, -dir.y * dist)
        }

        fun translateHardpoint(g: Graphics, hp: ShipBlueprint.ParsedHardpoint) {
            g.translate(hp.position.x.f, hp.position.y.f)

            // We are now in hardpoint-xy space - x and y are relative to the hardpoint's xy,
            // but rotation is independant

            if (hp.rotate)
                g.rotate(0f, 0f, 90f)

            // We are now properly in hardpoint space, y+ is always forward and y- is always backwards

            if (hp.mirror) {
                g.scale(-1f, 1f)
            }
        }

        private class QueuedChargeBar(
            val owner: AbstractSystem, val ship: Ship, val transform: xyz.znix.xftl.math.Matrix3f,
            val weapon: AbstractWeaponInstance, val mirror: Boolean, val passiveHacking: Boolean, val activeHacking: Boolean
        )

        private val queuedChargeBars = ArrayList<QueuedChargeBar>()

        /** Keeps an enemy mount's bar at the mount's transform for [drawChargeBars]. */
        fun queueEnemyChargeBar(
            g: Graphics, owner: AbstractSystem, ship: Ship, weapon: AbstractWeaponInstance, mirror: Boolean,
            passiveHacking: Boolean, activeHacking: Boolean
        ) {
            if (ship.isPlayerShip) return
            queuedChargeBars += QueuedChargeBar(owner, ship, g.copyTransform(), weapon, mirror, passiveHacking, activeHacking)
        }

        /**
         * WeaponAnimation::RenderChargeBar (0x461b90, at 0x461cfa) shows an enemy bar without sensors while the weapon's
         * iHackLevel is above 0 and gives it the hacked colour while it is above 1 (0x461d4d). A hacking
         * system without power has called ShipSystem::StopHacking (0x63a2c0, from HackingSystem::OnLoop at 0x62dd31), so its target reads 0.
         */
        fun queueEnemyChargeBar(g: Graphics, owner: AbstractSystem, ship: Ship, weapon: AbstractWeaponInstance, mirror: Boolean) {
            val hacker = owner.hackedBy
            val level = if (hacker != null && !hacker.isPoweredUp && weapon.hsLuaHackLevel == null) 0 else weapon.hackLevel
            queueEnemyChargeBar(g, owner, ship, weapon, mirror, level >= 1, level > 1)
        }

        /** Drops [owner]'s bars from an earlier frame before it queues this frame's. */
        fun clearChargeBars(owner: AbstractSystem) {
            queuedChargeBars.removeAll { it.owner === owner }
        }

        /**
         * ShipManager::RenderChargeBars (1.6.14 0x4a6e80): CombatControl::RenderTarget (0x578950) draws the bars after
         * the whole ship with the box's stencil off, so they sit over the hull and past the box's edge; none for a
         * destroyed ship or while its jump animation runs ([visible] false). Takes the bars [ship]'s weapons and
         * artillery queued while drawing. [hsBox] (the box's corner x, y and scale in game pixels, the live transform
         * being that box's) turns on Hyperspace's move back onto the screen.
         */
        fun drawChargeBars(g: Graphics, ship: Ship, visible: Boolean, hsBox: FloatArray? = null) {
            val mine = queuedChargeBars.filter { it.ship === ship }
            if (mine.isEmpty()) return
            queuedChargeBars.removeAll { it.ship === ship }
            if (!visible || ship.nativeDestroyed) return
            val box = if (xyz.znix.xftl.hs.HS.active) hsBox else null
            val call = g.copyTransform()
            for (bar in mine) {
                g.pushTransform()
                g.loadTransform(if (box != null) hsOnScreen(bar, call, box) else bar.transform)
                drawEnemyChargeBar(ship, bar.weapon, bar.passiveHacking, bar.activeHacking)
                g.popTransform()
            }
        }

        /**
         * Hyperspace (CustomWeapons.cpp WeaponAnimation::RenderChargeBar): the box's corner from the mount in game
         * pixels, bar_x = mount x - mountPoint.x + frameWidth + 10 (mirrored: + mountPoint.x - frameWidth - 18), bar_y =
         * mount y - mountPoint.y; unless bar_x < 1274 and -1 < bar_y < 687 the bar moves by (1273 - bar_x when past
         * 1273, -bar_y above 0 or 686 - bar_y below 686).
         */
        private fun hsOnScreen(
            bar: QueuedChargeBar, call: xyz.znix.xftl.math.Matrix3f, box: FloatArray
        ): xyz.znix.xftl.math.Matrix3f {
            val m = bar.transform
            val anim = bar.weapon.animation
            val lx = anim.mountPoint.x + bar.weapon.hsMountShiftX
            val ly = anim.mountPoint.y + bar.weapon.hsMountShiftY
            val fx = m.m00 * lx + m.m01 * ly + m.m02
            val fy = m.m10 * lx + m.m11 * ly + m.m12
            // back through the box's transform to its own pixels, then to the game's
            val det = call.m00 * call.m11 - call.m01 * call.m10
            if (det == 0f) return m
            val dx = fx - call.m02
            val dy = fy - call.m12
            val mountX = (box[0] + box[2] * (call.m11 * dx - call.m01 * dy) / det).roundToInt()
            val mountY = (box[1] + box[2] * (-call.m10 * dx + call.m00 * dy) / det).roundToInt()
            val fw = anim.sheet.frameWidth
            val barX = if (bar.mirror) mountX + anim.mountPoint.x - fw - 18 else mountX - anim.mountPoint.x + fw + 10
            val barY = mountY - anim.mountPoint.y
            if (barX < 1274 && -1 < barY && barY < 687) return m
            val shiftX = if (barX > 1273) 1273 - barX else 0
            val shiftY = if (barY < 0) -barY else if (barY > 686) 686 - barY else 0
            val perGame = kotlin.math.sqrt(call.m00 * call.m00 + call.m10 * call.m10) / box[2]
            val out = xyz.znix.xftl.math.Matrix3f(m)
            out.m02 += shiftX * perGame
            out.m12 += shiftY * perGame
            return out
        }

        fun drawEnemyChargeBar(
            ship: Ship,
            weapon: AbstractWeaponInstance,
            passiveHacking: Boolean,
            activeHacking: Boolean
        ) {
            // The bars are only drawn on enemy weapons
            if (ship.isPlayerShip)
                return

            // If the weapon is off, it's charge bar is instantly hidden.
            if (!weapon.isPowered)
                return

            // Make sure the player has high enough level sensors to see the bar
            val game = ship.sys
            if (
                game.player.sensors?.showsEnemyWeaponCharge != true
                && !passiveHacking
                && !game.debugFlags.showEverything.set
            )
                return

            val enemyChargeBox = game.getImg("img/combatUI/box_hostiles_weapon_charge.png")
            val enemyChargeBar = game.getImg("img/combatUI/box_hostiles_weapon_chargebar.png")

            // Draw the charge bar on enemy ships when the player has
            // improved sensors.
            // These are level with the top of the weapon, and 10px out.
            val barX = weapon.animation.sheet.frameWidth + 10
            val barColour = when (activeHacking) {
                true -> Constants.SYSTEM_HACKED
                false -> Constants.SYS_ENERGY_REPAIR
            }
            enemyChargeBox.draw(barX, 0, barColour)

            // WeaponAnimation::RenderChargeBar (0x461b90): ceil(31 * charge), at most 31 rows, from (2, 33 - rows)
            if (weapon.chargeProgress <= 0f) return
            val height = kotlin.math.ceil(enemyChargeBar.height * weapon.chargeProgress).toInt().coerceAtMost(enemyChargeBar.height)
            val barY = 2 + enemyChargeBar.height - height
            enemyChargeBar.draw(barX + 2f, barY.f, enemyChargeBar.width.f, height.f, barColour)
        }
    }
}

private object WeaponsInfo : SystemInfo("weapons") {
    override val canBeManned: Boolean get() = true

    override fun create(blueprint: SystemBlueprint) = Weapons(blueprint)

    override fun getLevelName(level: Int, translator: Translator): String {
        return translator["system_power"]
    }
}

sealed class SelectedTarget(val weapon: AbstractWeaponInstance, var weaponNumber: Int) {
    abstract val targetShip: Ship

    /**
     * True if the weapon fires at this target again each time it recharges
     * (ProjectileFactory::autoFiring, set from the ship's autofire and the
     * held modifier when the target was chosen).
     */
    val isAutofire: Boolean get() = weapon.ship.weapons?.isAutofire(weaponNumber) == true

    class RoomAim(val room: Room, weapon: IRoomTargetingWeapon, weaponNumber: Int) :
        SelectedTarget(weapon.asWeaponInstance(), weaponNumber) {

        val roomTargetingWeapon get() = weapon as IRoomTargetingWeapon
        override val targetShip: Ship get() = room.ship
    }

    class BeamAim(
        weapon: BeamBlueprint.BeamInstance,
        weaponId: Int,
        override val targetShip: Ship,
        val startShipPoint: IPoint
    ) : SelectedTarget(weapon, weaponId) {
        val hitRooms = ArrayList<Room>()
        var angle: Float = 0f

        /**
         * True if the beam is valid. This is only ever false for the beam
         * the player is currently aiming.
         */
        var visible: Boolean = false

        /**
         * The length of this beam swipe.
         *
         * This is lowered by AI-controlled attacks, which end before
         * the beam goes off the side of the screen.
         */
        var length = (weapon.type as BeamBlueprint).length

        val beamWeapon get() = weapon as BeamBlueprint.BeamInstance

        /**
         * Update the rooms the beam will hit, based on [angle].
         */
        fun updateHitRooms() {
            hitRooms.clear()
            visible = true

            // Loop over the pixels, marking whenever we cross one of the lines of the
            // grid all the enemy rooms are placed on.
            val lastPoint = Point(-100, -100)
            var lastRoom: Room? = null
            val tmpPoint = Point(ConstPoint.ZERO)
            for (i in 0 until length) {
                tmpPoint.x = startShipPoint.x + (i * cos(angle)).roundToInt()
                tmpPoint.y = startShipPoint.y + (i * sin(angle)).roundToInt()

                // This (among other things) divides the position by the size
                // of a room, so whenever the result changes we might
                // be in a new room.
                targetShip.screenPosToShipPos(tmpPoint)

                if (tmpPoint == lastPoint)
                    continue
                lastPoint.set(tmpPoint)

                val roomPoint = targetShip.shipToRoomPos(tmpPoint) ?: continue

                // We might still be inside the same room, however.
                if (roomPoint.room == lastRoom)
                    continue
                lastRoom = roomPoint.room

                hitRooms.add(roomPoint.room)
            }
        }
    }

    fun saveToXML(elem: Element, refs: ObjectRefs) {
        SaveUtil.addAttrInt(elem, "hardpoint", weaponNumber)
        SaveUtil.addAttr(elem, "targetShip", refs[targetShip])

        when (this) {
            is RoomAim -> {
                SaveUtil.addAttr(elem, "type", "room")
                SaveUtil.addAttrInt(elem, "roomId", room.id)
            }

            is BeamAim -> {
                require(visible)
                SaveUtil.addAttr(elem, "type", "beam")
                SaveUtil.addPoint(elem, "startPos", startShipPoint)
                SaveUtil.addAttrFloat(elem, "angle", angle)
                SaveUtil.addAttrInt(elem, "length", length)
            }
        }
    }


    companion object {
        fun loadFromXML(
            elem: Element, refs: RefLoader,
            getWeapon: (Int) -> AbstractWeaponInstance,
            onLoaded: (SelectedTarget) -> Unit
        ) {
            val hardpointIndex = SaveUtil.getAttrInt(elem, "hardpoint")
            val targetShipRef = SaveUtil.getAttr(elem, "targetShip")

            val type = SaveUtil.getAttr(elem, "type")
            when (type) {
                "room" -> {
                    val roomId = SaveUtil.getAttrInt(elem, "roomId")

                    refs.asyncResolve(Ship::class.java, targetShipRef) { targetShip ->
                        val weapon = getWeapon(hardpointIndex)
                        require(weapon is IRoomTargetingWeapon)

                        val room = targetShip!!.rooms[roomId]
                        val target = RoomAim(room, weapon, hardpointIndex)
                        onLoaded(target)
                    }
                }

                "beam" -> {
                    val startPos = SaveUtil.getPoint(elem, "startPos")
                    val angle = SaveUtil.getAttrFloat(elem, "angle")
                    val length = SaveUtil.getAttrInt(elem, "length")

                    refs.asyncResolve(Ship::class.java, targetShipRef) { targetShip ->
                        val weapon = getWeapon(hardpointIndex)
                        require(weapon is BeamBlueprint.BeamInstance)

                        val target = BeamAim(weapon, hardpointIndex, targetShip!!, startPos)
                        target.angle = angle
                        target.length = length
                        target.updateHitRooms()
                        onLoaded(target)
                    }
                }

                else -> {
                    error("Unknown weapon target type '$type'")
                }
            }
        }
    }
}
