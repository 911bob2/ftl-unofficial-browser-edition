package xyz.znix.xftl.systems

import org.jdom2.Element
import xyz.znix.xftl.*
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.game.Button
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.hs.systems.HsArtillery
import xyz.znix.xftl.hs.systems.HsArtilleryButton
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.savegame.ObjectRefs
import xyz.znix.xftl.savegame.RefLoader
import xyz.znix.xftl.savegame.SaveUtil
import xyz.znix.xftl.weapons.AbstractProjectileWeaponInstance
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.AbstractWeaponInstance
import xyz.znix.xftl.weapons.BeamBlueprint
import xyz.znix.xftl.weapons.BombBlueprint
import kotlin.math.max

class Artillery(blueprint: SystemBlueprint) : MainSystem(blueprint) {
    /** The ship being fought when a script added this system: it isn't this system's target. */
    @JvmField var hsAddedAgainst: xyz.znix.xftl.Ship? = null


    private lateinit var weapon: AbstractWeaponInstance

    /** Hyperspace Lua: ArtillerySystem::projectileFactory. */
    internal val hsWeapon: AbstractWeaponInstance get() = weapon
    /** Hyperspace Lua: ArtillerySystem::projectileFactory written by a script. */
    fun hsSetWeapon(w: AbstractWeaponInstance) { weapon = w }
    val browserWeapon: AbstractWeaponInstance get() = weapon

    // Charging appears to work in vanilla based on preserving your charge
    // progress fraction while changing power. This means that if you charge
    // the bar to half way on one power then finish it on four power, it's
    // going to take the average of 50 and 20 seconds.
    private var chargeProgress: Float = 0f
        set(value) {
            field = value.coerceIn(0f..1f)
        }

    override val sortingType: SortingType get() = SortingType.ARTILLERY

    override val title: GameText? get() = weapon.type.title
    override val description: GameText? get() = weapon.type.desc

    // The blueprint's cooldown is correct for a level-2 artillery system.
    internal val touchCharge: Float get() = chargeProgress
    private val cooldown: Float
        get() = weapon.chargeTime * if (xyz.znix.xftl.hs.HS.luaActive) weapon.hsCooldownMod else 1.5f - powerSupplied * 0.25f

    /** What the last frame left in the weapon's charge: a different value there is a script's write. */
    private var hsLastCharged = Float.NaN

    /**
     * Without Hyperspace, the frames left of a laser, missile or bomb volley still leaving: ProjectileFactory::Update
     * (1.6.14 0x40dc80) takes one target a frame and keeps the charge level until the last one is gone, so for its
     * shots - 1 frames ArtillerySystem::OnLoop (0x634f20), which runs Update first, finds the factory ready again
     * and picks its points once more (GetRandomTargettingPoint until as many distinct ones are held) for
     * ProjectileFactory::Fire, which returns at once while some targets are gone. A beam's two targets and a flak
     * volley's pieces go in one frame.
     */
    private var leavingFrames = 0
    val browserSecondsUntilShot: Float get() = if (powerSupplied > 0) cooldown * (1f - chargeProgress) / (1f + ship.getAugmentValue(AugmentBlueprint.AUTOMATED_RELOADERS)) else Float.POSITIVE_INFINITY

    private val hardpoint by lazy {
        // Find out what our index is, in all the artillery systems specified
        // in the ship's XML.
        // Note we can't use the ship's list of artillery systems, in case
        // (in a mod) there's a ship where some artillery systems have to be
        // purchased, in which case the index in the purchased systems might
        // not match that in the XML.
        val allSystemSlots = ship.rooms.flatMap { it.systemSlots }
        val artillerySlots = allSystemSlots.filter { it.system.type == INFO.name }.sortedBy { it.spec.systemIndex }
        val index = artillerySlots.indexOf(configuration)
        require(index != -1) { "Artillery system is not in ship systems list!" }

        // Hardpoints 4 and up (zero-indexed) are used for artillery.
        // If there's more than four regular weapons however, it starts
        // after the last weapon hardpoint.
        // A mod's ship can name more artillery than its layout has mounts (Multiverse's Cealaformer: five with room for
        // four): the extra ones have an empty mount at the layout's origin.
        ship.hardpoints.getOrNull(max(4, ship.weaponSlots ?: 4) + index)?.spec ?: ship.type.emptyHardpoint
    }

    /** Diagnostics: the mount this artillery fires from. */
    internal val browserMount get() = hardpoint

    /**
     * Where this artillery's shots and beam start, in its ship's space: its launcher's fire point on its own mount
     * (ProjectileFactory::Update 1.6.14 0x40dc80: WeaponAnimation::GetFireLocation + localPosition, the mount set by
     * ShipManager::RenderWeapons 1.6.9 0x49a960), as for a weapon on that mount.
     */
    internal val firePosition: IPoint get() = Weapons.spawnPosAt(hardpoint, weapon, weapon.animation.firePoint)

    override fun initialise(ship: Ship) {
        super.initialise(ship)

        // ArtillerySystem's GetWeaponBlueprint (0x60a9a0): a blueprint list (MV's LIST_ARTILLERY_GUARD) gives one of
        // its members, `random32() % n`. Vanilla artillery always names a weapon.
        val manager = ship.sys.blueprintManager
        val ref = configuration.spec.weapon?.let { manager.getOrNull(it) }
        val picked = if (ref is BlueprintList && ref.names.isNotEmpty())
            manager.getOrNull(ref.names[ftl.browser.NativeRandom.nextInt(ref.names.size)]) else ref
        val weaponBlueprint = picked as? AbstractWeaponBlueprint ?: manager.inertWeapon
        weapon = weaponBlueprint.buildInstance(ship)
        weapon.bindToArtillery(this)
    }

    override fun update(dt: Float) {
        super.update(dt)

        // Hyperspace OnLoop_HS_ManualTarget: the player's targetable artillery drops an aim at a non-hostile enemy.
        val hsManual = xyz.znix.xftl.hs.HS.active && HsArtillery.manual(ship)
        if (hsManual) HsArtillery.validAim(this, ship)

        val hsLua = xyz.znix.xftl.hs.HS.luaActive
        if (hsLua) {
            if (!hsLastCharged.isNaN() && weapon.timeCharged != hsLastCharged)
                chargeProgress = weapon.timeCharged / weapon.chargeTime
            // ProjectileFactory::SetCooldownModifier with WEAPON_COOLDOWN_MOD; a pre-empt keeps the previous modifier.
            xyz.znix.xftl.hs.weapons.HsWeaponsLua.cooldownMod(weapon, 1.5f - powerSupplied * 0.25f, true)
                ?.let { weapon.hsCooldownMod = it.coerceAtLeast(1e-4f) }
        }

        // ArtillerySystem::OnLoop (0x634f20) runs its weapon through
        // ProjectileFactory::Update with a cooldown of 1.5 - 0.25 * power
        // times the blueprint's: unpowered it drains six charge seconds a
        // second, and a hacking pulse drains one.
        if (powerSupplied <= 0) {
            // ProjectileFactory::Update unpowered: the targets are dropped.
            leavingFrames = 0
            chargeProgress = (chargeProgress - dt * UNPOWERED_DRAIN / cooldown).coerceAtLeast(0f)

            // Make the beam disappear if we were shooting when we were turned off.
            weapon.forceSetPowered(false)
            weapon.update(dt, dt, false)
            hackSparksLoop(dt)
            if (hsLua) {
                weapon.timeCharged = weapon.chargeTime * chargeProgress
                hsLastCharged = weapon.timeCharged
            }

            return
        }

        var amount = dt / cooldown
        if (ship.sys.debugFlags.fastWeaponCharge.set)
            amount *= 5
        // ProjectileFactory::Update's drain tests the weapon's iHackLevel, which ArtillerySystem::OnLoop (0x634f20) sets to
        // bUnderAttack ? iHackEffect : 0 (a script's SetHackingLevel alone does not drain it).
        if (armamentHackLevel > 1)
            chargeProgress = (chargeProgress - amount).coerceAtLeast(0f)
        else if (!ship.opponentCloakActive)
            chargeProgress += amount * (1f + ship.getAugmentValue(AugmentBlueprint.AUTOMATED_RELOADERS))

        if (leavingFrames > 0) {
            leavingFrames--
            val targetShip = ship.sys.getEnemyOf(ship)
            if (targetShip != null) aimAgain(targetShip)
        }

        if (chargeProgress >= 1f && hsManual) {
            // Fires only at the player's aim (WeaponControl arms it like a weapon); the charge waits for one.
            if (missilesReady) hsFireAtAim()
        } else if (chargeProgress >= 1f && missilesReady) {
            val targetShip = ship.sys.getEnemyOf(ship)
            // ArtillerySystem::OnLoop (0x634f20): a charged artillery holds its shot while the target is cloaked.
            if (targetShip != null && !targetShip.isCloakActive) {
                fireAt(targetShip)
                browserShots++
                chargeProgress = 0f
            }
        }

        weapon.forceSetPowered(true)
        weapon.update(dt, dt, true)
        hackSparksLoop(dt)

        // Set the weapon's time charged to match our charge progress. This is
        // so the flagship's weapons show their usual charging animation.
        weapon.timeCharged = weapon.chargeTime * chargeProgress
        if (hsLua) hsLastCharged = weapon.timeCharged
    }

    /**
     * ArtillerySystem::OnLoop (0x634f20) runs ProjectileFactory::Update (0x634f9b, which ends with WeaponAnimation::Update)
     * before SetHacked(bUnderAttack ? iHackEffect : 0) (0x634fd5): the launcher's sparks follow the level a loop late.
     */
    private fun hackSparksLoop(dt: Float) {
        if (dt <= 0f) return
        weapon.hackSparks.update(dt)
        weapon.hackSparks.setHacked(armamentHackLevel)
    }

    /** Hyperspace artilleryGibMountFix: the layout's gib this artillery's mount sits on (0 for none). */
    internal val hsMountGib: Int get() = hardpoint.gib
    internal val hsHardpoint get() = hardpoint

    /**
     * Hyperspace artilleryGibMountFix (CustomShips.cpp ExplosionAnimation::OnRender): ArtillerySystem's
     * projectileFactory->weaponVisual.OnRender(1.f) inside a gib's matrix, the launcher alone (no charge bar).
     */
    internal fun renderOnGib(g: Graphics) {
        g.pushTransform()
        val anim = weapon.animation
        Weapons.translateHardpoint(g, hardpoint)
        g.translate(-anim.mountPoint.x.f, -anim.mountPoint.y.f)
        weapon.renderOnGib(g, hardpoint.mirror)
        g.popTransform()
    }

    override fun drawBackground(g: Graphics) {
        super.drawBackground(g)
        Weapons.clearChargeBars(this)
        // A wrecked ship's artillery rides its gib instead when Hyperspace's artilleryGibMountFix is on (Ship.renderDestruction)
        if (ship.hsArtilleryOnGibs()) return

        // Draw the weapon launcher animation
        g.pushTransform()

        val anim = weapon.animation

        g.translate(ship.hsHullShiftX.f, ship.hsHullShiftY.f)
        Weapons.translateHardpoint(g, hardpoint)
        g.translate(-anim.mountPoint.x.f, -anim.mountPoint.y.f)

        weapon.renderOnShip(g, hardpoint.mirror)

        Weapons.queueEnemyChargeBar(g, this, ship, weapon, hardpoint.mirror)

        g.popTransform()
    }

    override fun drawIconAndPower(
        game: InGameState,
        g: Graphics,
        isPlayer: Boolean,
        drawPower: Boolean,
        hoverGlow: Boolean,
        x: Int,
        y: Int
    ) {
        super.drawIconAndPower(game, g, isPlayer, drawPower, hoverGlow, x, y)

        if (!isPlayer)
            return

        val boxX = x + 22 - 6
        val boxY = y - 53 - 6

        // The box shrinks as power goes up: it is as tall as the charge takes seconds at that power, and the bar fills
        // it from the bottom.
        browserBarDrawn = if (xyz.znix.xftl.hs.HS.active) {
            // Hyperspace ArtilleryBarFix (any power with a box image, purple while hacked). The bar box stays put with
            // the targetable artillery's button (as in the original, with and without ARTILLERY_ORDER).
            HsArtillery.drawBar(game, g, powerSupplied, chargeProgress, barHacked, boxX, boxY)
        } else {
            // ArtilleryBox::OnRender (1.6.14 0x4d9ec0): systemUI/button_artillery_<p>.png, p the effective power (1
            // while unpowered), and the bar (int)(charge * (1.5 - 0.25 p) * the weapon's base cooldown) high: one pixel
            // a second, 50 px at one power down to 20 at four for vanilla's 40 s artillery. The hack colour while a
            // hacking pulse runs, as ArtilleryBarFix keeps it.
            val p = if (powerSupplied == 0) 1 else powerSupplied
            val height = (chargeProgress * (1.5f - 0.25f * p) * weapon.chargeTime).toInt()
            HsArtillery.drawBox(game, g, p, height, barHacked, boxX, boxY)
        }
    }

    /**
     * The bar's hack colour: the system's iHackEffect above 1 with bUnderAttack (ArtilleryBox::OnRender 1.6.14 0x4d9ec0, its read at 0x4da441,
     * Hyperspace ArtilleryBarFix.cpp), the level ArtillerySystem::OnLoop hands its weapon. A script's SetHackingLevel(2)
     * without bUnderAttack leaves it white.
     */
    internal val barHacked: Boolean get() = armamentHackLevel > 1

    /** Tests: what the last frame drew in this artillery's mouse-layout box (picture, bar height and colour). */
    internal var browserBarDrawn: HsArtillery.BarDrawn? = null

    /** Tests: sets the charge (0 to 1) the box shows. */
    internal fun browserSetCharge(fraction: Float) { chargeProgress = fraction }

    /** Tests: ProjectileFactory::cooldown as the original keeps it, (charge seconds so far, seconds for a full charge). */
    internal val browserCooldown: Pair<Float, Float> get() = Pair(chargeProgress * cooldown, cooldown)

    /** Tests: the volleys this artillery has fired by itself or at the player's aim. */
    internal var browserShots = 0

    override fun onJump() {
        super.onJump()

        chargeProgress = 0f
        // Hyperspace ArtillerySystem::Jump: ClearAiming.
        if (xyz.znix.xftl.hs.HS.active) HsArtillery.clearAim(this)
    }

    override fun makeExtraButtons(powerPos: IPoint): List<Button> {
        // Hyperspace ArtilleryBox: the aim button of the targetable artillery (shown only while it is targetable).
        if (xyz.znix.xftl.hs.HS.active && ship.isPlayerShip)
            return listOf(HsArtilleryButton(ship.sys, this, powerPos))
        return super.makeExtraButtons(powerPos)
    }

    /** OnLoop_HS_ManualTarget's charged factory: fire at the player's aim, which autofire keeps. */
    private fun hsFireAtAim() {
        val tgt = HsArtillery.validAim(this, ship) ?: return
        when (val weapon = this.weapon) {
            is BeamBlueprint.BeamInstance -> {
                if (tgt !is SelectedTarget.BeamAim) { HsArtillery.clearAim(this); return }
                weapon.fire(tgt)
            }

            is AbstractProjectileWeaponInstance -> {
                if (tgt !is SelectedTarget.RoomAim) { HsArtillery.clearAim(this); return }
                weapon.fireFromArtillery(List(max(1, weapon.hsNumShots)) { tgt.room }, firePosition, aimed = true)
            }

            is BombBlueprint.BombInstance -> {
                if (tgt !is SelectedTarget.RoomAim) { HsArtillery.clearAim(this); return }
                weapon.fireFromArtillery(List(max(1, weapon.hsNumShots)) { tgt.room }, firePosition, aimed = true)
            }

            else -> { HsArtillery.clearAim(this); return }
        }
        chargeProgress = 0f
        browserShots++
        if (!HsArtillery.autofire(ship)) HsArtillery.clearAim(this)
    }

    /**
     * ProjectileFactory::ReadyToFire's (0x40d000) and Update's missile test, blueprint missiles <= iAmmo: the
     * artillery's iAmmo stays 0 ([AbstractWeaponInstance.browserArtilleryAmmo]), so an artillery weapon that uses
     * missiles never fires (Hyperspace's FireNextShot tests the same), and none spends the ship's missiles.
     */
    private val missilesReady: Boolean get() = weapon.type.missilesUsed <= weapon.browserArtilleryAmmo

    private fun leaving(shots: Int) {
        leavingFrames = if (xyz.znix.xftl.hs.HS.active) 0 else max(0, shots - 1)
    }

    /**
     * A frame of a volley still leaving ([leavingFrames]): unless the target ship is cloaked (the same hold as
     * [fireAt]'s), the points are picked again; Fire draws nothing then.
     */
    internal fun aimAgain(targetShip: Ship) {
        if (ship.sys.debugFlags.noEnemyFire.set && !ship.isPlayerShip) return
        if (!missilesReady || targetShip.isCloakActive) return
        when (val weapon = this.weapon) {
            is BombBlueprint.BombInstance -> weapon.artilleryPoints(targetShip.rooms)
            is AbstractProjectileWeaponInstance -> weapon.artilleryPoints(targetShip.rooms)
            else -> {}
        }
    }

    /** Diagnostics: the frames left of the volley leaving. */
    internal val browserLeavingFrames: Int get() = leavingFrames

    internal fun fireAt(targetShip: Ship) {
        if (ship.sys.debugFlags.noEnemyFire.set && !ship.isPlayerShip)
            return

        when (val weapon = this.weapon) {
            is BeamBlueprint.BeamInstance -> {
                // ArtillerySystem::OnLoop (1.6.14 0x634f20): a beam starts at GetRandomTargettingPoint(false).
                val startRoom = ftl.browser.BrowserRandom.pick(targetShip.rooms)
                // Hyperspace ProjectileFactory::Fire: an artillery pinpoint beam hits a random slot of the room.
                val aim = if (xyz.znix.xftl.hs.HS.active && xyz.znix.xftl.hs.weapons.HsWeapons.isPinpoint(weapon.type))
                    xyz.znix.xftl.hs.weapons.HsWeapons.pinpointAim(weapon, startRoom, -1, null)
                else weapon.buildLongestAim(startRoom)

                // then ProjectileFactory::Fire: its entry angle draw
                weapon.aimDraw()
                weapon.fire(aim)
            }

            // This handles flak, missiles, and lasers.
            is AbstractProjectileWeaponInstance -> {
                weapon.fireFromArtillery(targetShip.rooms, firePosition)
                if (weapon !is xyz.znix.xftl.weapons.FlakBlueprint.FlakInstance) leaving(weapon.hsNumShots)
            }

            // A mod's artillery can name a bomb (Multiverse's Ancient Dreadnought).
            is BombBlueprint.BombInstance -> {
                weapon.fireFromArtillery(targetShip.rooms, firePosition)
                leaving(max(1, weapon.hsNumShots))
            }

            else -> error("Artillery system doesn't support weapon ${weapon.type.name} instance $weapon")
        }
    }

    override fun saveSystem(elem: Element, refs: ObjectRefs) {
        SaveUtil.addAttrFloat(elem, "charge", chargeProgress)

        val weaponElem = Element("weapon")
        weapon.saveToXML(weaponElem, refs)
        // The weapon a list picked (absent for a named weapon).
        if (weapon.type.name != configuration.spec.weapon) weaponElem.setAttribute("listPick", weapon.type.name)
        elem.addContent(weaponElem)
    }

    override fun loadSystem(elem: Element, refs: RefLoader) {
        chargeProgress = SaveUtil.getAttrFloat(elem, "charge")

        val weaponElem = elem.getChild("weapon")
        weaponElem.getAttributeValue("listPick")?.let { name ->
            val saved = ship.sys.blueprintManager.getOrNull(name) as? AbstractWeaponBlueprint
            if (weapon.type.name != name && saved != null) {
                weapon = saved.buildInstance(ship)
                weapon.bindToArtillery(this)
            }
        }
        weapon.loadFromXML(weaponElem, refs)
        // ArtillerySystem's ProjectileFactory::LoadState (1.6.9 0x40eab0) restores the queued volley; its shots leave from
        // the artillery's mount (fireAt), which a burst saved between two shots needs again.
        (weapon as? AbstractProjectileWeaponInstance)?.restoreArtilleryOrigin(firePosition)
    }

    companion object {
        private const val UNPOWERED_DRAIN = 6f

        val INFO: SystemInfo = ArtilleryInfo
    }
}

private object ArtilleryInfo : SystemInfo("artillery") {
    override val canBeManned: Boolean get() = false

    override fun create(blueprint: SystemBlueprint) = Artillery(blueprint)

    override fun getLevelName(level: Int, translator: Translator): String {
        return when (level) {
            0 -> translator["artillery_1"]
            1 -> translator["artillery_2"]
            2 -> translator["artillery_3"]
            3 -> translator["artillery_4"]
            4 -> translator["artillery_5"]
            else -> "INVALID LEVEL ${level + 1}"
        }
    }
}
